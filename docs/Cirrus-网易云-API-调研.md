# Cirrus 的网易云音乐 API 实现与来源

Cirrus 的大部分接口源自社区项目 **NeteaseCloudMusicApiEnhanced/api-enhanced**。它把选中的接口和请求协议用 C++/Qt 实现在客户端内，运行时直接与网易云服务通信，无需用户部署 Node.js API 服务。以下以 Cirrus **v0.6.0**（`9b512d57`）为基准。[Cirrus 项目致谢](https://github.com/Guang233/CirrusMusic/blob/9b512d57a6fa471d5c572d067bcc9ad36241e6e2/README.md#L131-L138) · [接口来源声明](https://github.com/Guang233/CirrusMusic/blob/9b512d57a6fa471d5c572d067bcc9ad36241e6e2/third_party/api-enhanced/NOTICE.md#L5-L15)

## 接口的来历

| 项目 | 与 Cirrus 的关系 |
| --- | --- |
| Binaryify 的 NeteaseCloudMusicApi | Node.js API 项目的历史源头。Enhanced 声明自己从原版 4.28.0 之后开始独立维护，许可证保留 Binaryify 的版权声明。[Enhanced 包信息](https://github.com/NeteaseCloudMusicApiEnhanced/api-enhanced/blob/a8c781fd64faab17fedfd46e0615a2609307f163/package.json#L1-L5) · [版权声明](https://github.com/Guang233/CirrusMusic/blob/9b512d57a6fa471d5c572d067bcc9ad36241e6e2/third_party/api-enhanced/LICENSE) |
| NeteaseCloudMusicApiEnhanced/api-enhanced | Cirrus 直接对照的主参考，固定提交 `a8c781fd64faab17fedfd46e0615a2609307f163`，该提交的包版本为 **4.40.1**。查某个功能时，可以用这个快照的 `module/` 找上游接口定义，再对照 Cirrus 的原生实现。[上游接口目录](https://github.com/NeteaseCloudMusicApiEnhanced/api-enhanced/tree/a8c781fd64faab17fedfd46e0615a2609307f163/module) · [Cirrus 锁定记录](https://github.com/Guang233/CirrusMusic/blob/9b512d57a6fa471d5c572d067bcc9ad36241e6e2/third_party/api-enhanced/NOTICE.md#L5-L15) |
| SPlayer、ncm-api-rs | 局部交叉参考。Cirrus 记录了用 SPlayer 的歌曲百科页面和歌曲、艺人 API 核对字段，并在播客、声音与音轨标识的调查中列出这两个项目。主参考的固定提交没有因此改变。[字段来源](https://github.com/Guang233/CirrusMusic/blob/9b512d57a6fa471d5c572d067bcc9ad36241e6e2/third_party/api-enhanced/NOTICE.md#L25) · [播客调查记录](https://github.com/Guang233/CirrusMusic/blob/9b512d57a6fa471d5c572d067bcc9ad36241e6e2/third_party/api-enhanced/NOTICE.md#L35) |
| end-4/dots-hyprland（illogical-impulse） | Cirrus 作者单独致谢的界面控件设计来源。对 IEY 而言，Cirrus 是视觉与交互灵感，界面设计由 IEY 自己完成。[Cirrus 设计致谢](https://github.com/Guang233/CirrusMusic/blob/9b512d57a6fa471d5c572d067bcc9ad36241e6e2/README.md#L131-L134) |

**代码归属。** Cirrus 本体使用 MIT，署名 guang233；固定 Enhanced 材料也使用 MIT，保留 Binaryify 的原始版权声明。若 IEY 复制或移植其中实质性代码，应按来源保留相应版权和许可文本。Cirrus 也将 Enhanced 的通知列入安装包。音乐、歌词、封面及服务授权另属各自权利人。[Cirrus LICENSE](https://github.com/Guang233/CirrusMusic/blob/9b512d57a6fa471d5c572d067bcc9ad36241e6e2/LICENSE) · [Enhanced 许可副本](https://github.com/Guang233/CirrusMusic/blob/9b512d57a6fa471d5c572d067bcc9ad36241e6e2/third_party/api-enhanced/LICENSE) · [分发声明](https://github.com/Guang233/CirrusMusic/blob/9b512d57a6fa471d5c572d067bcc9ad36241e6e2/packaging/THIRD-PARTY-NOTICES.md) · [内容归属](https://github.com/Guang233/CirrusMusic/blob/9b512d57a6fa471d5c572d067bcc9ad36241e6e2/README.md#L124-L129)

## 沿着一次「播放歌曲」读源码

1. **播放器提出业务请求。** `StreamResolver::resolve` 接受当前会话、歌曲 ID 和期望音质，向共享的 `SessionApiClient` 提交 `SongStream` 操作。每个请求单独记录会话与起始时间，所以切换账号后，旧请求即使回来，也能识别为过期会话。[StreamResolver](https://github.com/Guang233/CirrusMusic/blob/9b512d57a6fa471d5c572d067bcc9ad36241e6e2/src/infrastructure/netease/music/stream_resolver.cpp#L122-L173)
2. **接口层确定请求方式。** Cirrus 给每个业务操作定义路径、协议和响应编码。同一张表里，歌词查询使用 EAPI，歌曲播放地址查询使用 XEAPI。共享会话客户端按操作组织请求，交给基于 Qt Network 的传输层直接发送。这样多个页面能复用会话、取消和错误处理。[操作定义](https://github.com/Guang233/CirrusMusic/blob/9b512d57a6fa471d5c572d067bcc9ad36241e6e2/src/infrastructure/netease/api/api_operation.cpp#L338-L343) · [会话客户端](https://github.com/Guang233/CirrusMusic/blob/9b512d57a6fa471d5c572d067bcc9ad36241e6e2/src/infrastructure/netease/api/session_api_client.cpp#L290) · [HTTP 传输](https://github.com/Guang233/CirrusMusic/blob/9b512d57a6fa471d5c572d067bcc9ad36241e6e2/src/infrastructure/netease/network/http_transport.cpp#L246)
3. **把服务端返回值变成播放器能用的对象。** `mapStreamResponse` 核对歌曲 ID、媒体地址、格式和大小，从地址有效期中扣除请求耗时，并保存实际音质和可选的试听区间。这样，用户选的音质、服务端实际给的音质、当前能播哪一段，各自都有明确含义。单测覆盖实际音质与试听、地址过期、异常返回等情形。[响应映射](https://github.com/Guang233/CirrusMusic/blob/9b512d57a6fa471d5c572d067bcc9ad36241e6e2/src/infrastructure/netease/music/stream_resolver.cpp#L41-L120) · [播放地址测试](https://github.com/Guang233/CirrusMusic/blob/9b512d57a6fa471d5c572d067bcc9ad36241e6e2/tests/unit/stream_test.cpp)

## 对 IEY 的启发

研究单个功能时，可以先读固定版本的上游 JS 模块，确认它向网易云请求什么，再读 Cirrus 对应的 C++ 操作、响应映射和测试，了解一个实际播放器怎样消费这个接口。两份代码解决的问题不同，尤其值得对照「请求成功但没有可用音源」「返回音质与请求不同」「试听地址已过期」这些场景。

按照 IEY 当前的 Rust + CMP 方向，适合由共享的 Rust 接口层输出歌曲 ID、播放地址、有效期、实际音质、试听区间等结构化数据，然后交给 Android Media3 或桌面 Symphonia + miniaudio 播放。这样可以复用网易云接口逻辑，同时让两端各用合适的播放内核。这是基于源码的架构建议，具体模块划分留到实现时决定。
