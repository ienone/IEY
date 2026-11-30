# IEY 的 Rust 网易云 API 选型

**建议优先采用 linyisu/ncm-api-rs 的固定 Git 提交作为内嵌 SDK，由 IEY 自己实现会话和播放器需要的业务模型。** 这个 fork 已有搜索、扫码、歌单、逐字歌词和 XEAPI 播放地址实现。直接依赖库即可，Axum HTTP 服务是可选 feature。建议先用下面的版本验证首版功能。两个仓库的包名、版本号都是 `ncm-api-rs 0.1.0`，只写版本号会取得较旧的 SPlayer-Dev 实现。[发布包](https://docs.rs/crate/ncm-api-rs/0.1.0) · [fork 的 Cargo 配置](https://github.com/linyisu/ncm-api-rs/blob/582f7b76b83ac8ce50e3ad760a074c16bf7a0af3/Cargo.toml)

```toml
[dependencies]
ncm-api-rs = { git = "https://github.com/linyisu/ncm-api-rs.git", rev = "582f7b76b83ac8ce50e3ad760a074c16bf7a0af3" }
```

## 实际验证

2026-11-30，在 Apple Silicon macOS 上以默认库模式编译两个版本，运行库内单测及 query、error 两组测试。原版 20 项通过，fork 42 项通过。随后在同一台机器、无账号 Cookie 的条件下，分别查询「海阔天空」及歌曲 ID 347230。两版均返回一条搜索结果，并拿到非空 LRC 歌词。请求 standard 播放地址时，原版返回 SDK 错误；fork 返回歌曲地址、实际音质 standard 和试听标记。此次验证到地址解析为止，没有取音频流。登录后完整播放、高音质权限和跨端打包仍需在接入时验证。

## 对照的项目及版本

| 对照对象 | 核查版本 | 对 IEY 的意义 |
| --- | --- | --- |
| SPlayer-Dev 原版 | 2026-04-07，`133b65bf`，与 crates.io 的 0.1.0 源码提交一致 | 已有 381 个接口模块。播放地址 v1 用默认 EAPI，协议枚举没有 XEAPI。[播放请求](https://github.com/SPlayer-Dev/ncm-api-rs/blob/133b65bfe482e41ebccf018870d3fce07bf58eb3/src/api/song_url_v1.rs) · [请求层](https://github.com/SPlayer-Dev/ncm-api-rs/blob/133b65bfe482e41ebccf018870d3fce07bf58eb3/src/request.rs) |
| linyisu fork | 2026-11-13，`582f7b76` | 有 455 个接口模块，播放地址 v1 显式走 XEAPI，并区分不同音质的请求参数。库模式默认关闭服务端，要求 Rust 1.89+。仓库声明 WTFPL，与 Enhanced 固定快照中的 MIT 声明应分别记录。[播放请求](https://github.com/linyisu/ncm-api-rs/blob/582f7b76b83ac8ce50e3ad760a074c16bf7a0af3/src/api/song_url_v1.rs) · [Cargo 配置](https://github.com/linyisu/ncm-api-rs/blob/582f7b76b83ac8ce50e3ad760a074c16bf7a0af3/Cargo.toml) · [来源说明](https://github.com/linyisu/ncm-api-rs/blob/582f7b76b83ac8ce50e3ad760a074c16bf7a0af3/README.md) |
| api-enhanced | Cirrus 对照 4.40.1，`a8c781fd`；本次另查 4.41.1，`23d9e9d7` | 用来核对 JS 模块的请求与返回约定。对照 4.41.1 的 459 个模块，fork 有 455 个名称可匹配。其余四项是 dislike_list、dj_category_list、mlog_mycollect、register_checktoken_v2。按文件名比较，统一大小写与分隔符，剔除 Rust 的 mod.rs。[Enhanced 模块目录](https://github.com/NeteaseCloudMusicApiEnhanced/api-enhanced/tree/23d9e9d7ee5dfeccfc3b15916ccd9da1f76d3ea4/module) · [fork 模块声明](https://github.com/linyisu/ncm-api-rs/blob/582f7b76b83ac8ce50e3ad760a074c16bf7a0af3/src/api/mod.rs) |
| Cirrus | v0.6.0，`9b512d57` | 给出了真实客户端怎样调用和消费接口的参考。它把过期会话、不可播放歌曲、试听片段和实际音质处理成播放器可识别的结果。[播放地址映射](https://github.com/Guang233/CirrusMusic/blob/9b512d57a6fa471d5c572d067bcc9ad36241e6e2/src/infrastructure/netease/music/stream_resolver.cpp) |

## 具体功能怎样分工

| 功能 | 可以直接用的部分 | IEY 需要负责的部分 |
| --- | --- | --- |
| 扫码登录 | 获取 key、生成二维码、轮询扫码状态。fork 会在确认时把凭据带入响应体。 | 区分等待扫描、待确认、已确认、过期；保存和恢复凭据；切换账号后丢弃旧响应。SDK 的部分协议会话状态是进程全局的，新建 ApiClient 不能证明账号已隔离。只向 CMP 暴露登录状态和用户资料。[扫码轮询](https://github.com/linyisu/ncm-api-rs/blob/582f7b76b83ac8ce50e3ad760a074c16bf7a0af3/src/api/login_qr_check.rs) · [会话状态和响应处理](https://github.com/linyisu/ncm-api-rs/blob/582f7b76b83ac8ce50e3ad760a074c16bf7a0af3/src/request.rs) |
| 搜索、歌单、歌词 | 有 cloudsearch、playlist_detail、song_detail、lyric_new 等方法，逐字歌词接口也已经接好。 | 从 JSON 提取歌曲、歌单和歌词时间轴。歌单分页有一个可定位的问题：请求下一页时若歌单已缩短，offset 可能大于 trackIds 长度，SDK 直接切片会 panic。可先用歌单详情的 ID 列表安全分页，再批取歌曲详情。[分页实现](https://github.com/linyisu/ncm-api-rs/blob/582f7b76b83ac8ce50e3ad760a074c16bf7a0af3/src/api/playlist_track_all.rs) · [歌词](https://github.com/linyisu/ncm-api-rs/blob/582f7b76b83ac8ce50e3ad760a074c16bf7a0af3/src/api/lyric_new.rs) |
| 播放地址 | fork 与 Cirrus 均为 Song URL v1 选择 XEAPI。 | 把响应映射成歌曲 ID、可用地址、实际音质、到期时间和试听区间，区分空地址、过期与不可播放。Android Media3 和桌面播放内核可以共用它。[fork](https://github.com/linyisu/ncm-api-rs/blob/582f7b76b83ac8ce50e3ad760a074c16bf7a0af3/src/api/song_url_v1.rs) · [Cirrus 测试](https://github.com/Guang233/CirrusMusic/blob/9b512d57a6fa471d5c572d067bcc9ad36241e6e2/tests/unit/stream_test.cpp) |
| 收藏歌单等写操作 | fork 有收藏和取消收藏的方法。 | 同名接口仍有差异，例如 Enhanced 4.41.1 的收藏使用 v2 校验，fork 使用 Static。另一个差异是 fork 的公共传输层对特定连接错误可重发一次，没有按读写操作区分；Cirrus 按操作决定能否重试。接入创建歌单等有副作用的操作时，要能处理结果未知，避免重复提交。[Enhanced 收藏](https://github.com/NeteaseCloudMusicApiEnhanced/api-enhanced/blob/23d9e9d7ee5dfeccfc3b15916ccd9da1f76d3ea4/module/playlist_subscribe.js) · [fork 收藏](https://github.com/linyisu/ncm-api-rs/blob/582f7b76b83ac8ce50e3ad760a074c16bf7a0af3/src/api/playlist_subscribe.rs) · [fork 重试](https://github.com/linyisu/ncm-api-rs/blob/582f7b76b83ac8ce50e3ad760a074c16bf7a0af3/src/request/transport.rs) · [Cirrus 重试](https://github.com/Guang233/CirrusMusic/blob/9b512d57a6fa471d5c572d067bcc9ad36241e6e2/src/infrastructure/netease/api/api_operation.cpp#L352) |
| 云盘上传 | 有上传检查、提交信息、发布等分步方法。 | 如果纳入产品，要串起文件传输、进度、取消与失败恢复。首版只听歌可以跳过这项。[云盘方法](https://github.com/linyisu/ncm-api-rs/blob/582f7b76b83ac8ce50e3ad760a074c16bf7a0af3/src/api/cloud.rs) |

## 哪些值得自己写

先做一层小的 Rust 适配，把 SDK 的 `Query` 和 `ApiResponse.body` 留在内部，对 CMP 暴露按功能定义的参数和结果。首版优先跑通「搜到歌曲 → 拿到实际可播音源 → 显示歌词」，再验证「扫码 → 重启恢复 → 切换账号」。登录和播放链路确认后，再决定要给 fork 补哪些接口。直接重写数百个端点或预先维护一个私有分支，都会把精力花在已经有实现的部分。

## 原仓库 PR 与推荐提交的关系

截至 2026-11-30，SPlayer-Dev 的 [PR #4](https://github.com/SPlayer-Dev/ncm-api-rs/pull/4) 仍待合并。它同步了 2026 年 10 月的 Enhanced 接口，并明确关联三个问题：HTTP 服务漏注册版本查询路由（#1）、歌单增删曲目的协议及请求失败（#2）、匿名注册返回值与 Node 版不同（#3）。另有 [#5 手机短信登录](https://github.com/SPlayer-Dev/ncm-api-rs/issues/5)，它未列入 PR 的自动关闭清单，但 PR 分支的手机号登录代码已有验证码和密码互斥的处理。

用 Git 提交祖先关系核对，PR 的分支头 `5a5ced0` 是 IEY 推荐的 linyisu 提交 `582f7b7` 的祖先。后者还包含后续同步 Enhanced 4.41.1 的 `69829da`。采用推荐提交即可获得这批改动。此前的匿名烟测验证的是搜索、歌词与播放地址，短信登录和歌单写操作的结论来自代码核对。[后续提交](https://github.com/linyisu/ncm-api-rs/commit/69829da) · [短信登录实现](https://github.com/linyisu/ncm-api-rs/blob/582f7b76b83ac8ce50e3ad760a074c16bf7a0af3/src/api/login_cellphone.rs)
