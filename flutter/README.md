# IEY Flutter

同仓库的 macOS 单窗口客户端。应用名为 IEY Flutter，标识为 `studio.iey.music.flutter`，可与现有 CMP 版并行使用。关窗后可从 Dock 再次打开，按 `⌘ Q` 退出。

## 登录和音乐库

首次启动可扫码，或使用手机验证码、手机密码、网易邮箱登录。已在本机 CMP 版登录的用户可先启动一次 Flutter 版，用 `⌘ Q` 退出后从 `flutter/` 执行一次以下命令，再启动 Flutter 版。

```sh
./tool/import-cmp-session.sh
```

该脚本适用于默认的文件会话存储。它检查目录和文件权限，只复制会话到 Flutter 自己的应用沙箱，遇到已有登录会停止。两端各自保存登录文件，Flutter 退出登录只移除本端文件。导入时沿用同一个服务端会话，服务端使会话失效时两端都可能需要重新登录。喜欢、收藏和歌单归同一个网易云音乐账号，在任一端修改都会影响账号数据。

- 首页包括每日推荐、私人 FM、推荐歌单和榜单。发现页可按分类浏览。用 `⌘ K` 搜索歌曲、歌手、专辑和歌单。
- 「我的」包括喜欢的音乐、心动模式、最近播放、音乐云盘、听歌统计、收藏的专辑和歌手、历史推荐、创建和收藏的歌单。歌曲菜单提供歌单管理、评论、相似歌曲和制作人员。
- 点播放栏封面打开同步歌词。用 `⌘ O` 打开本地文件。队列支持拖动、循环、随机播放。音效与设置包含音质、均衡器、平衡、定时暂停和播放记忆。登录后按账号保存在线队列与进度，重启默认暂停。本地文件的临时读取授权不随队列保存。
- 消息页支持私信历史和回复。耳机按钮用于创建、恢复或加入双人一起听。只有主动连接房间才启用房间同步。多人房间和房间实时聊天仍使用 CMP 版。

## 构建和验证

使用 Flutter 3.47.8、Xcode 和 Rust 工具链，从 `flutter/` 运行。Release 构建与现有 macOS 试包一样使用 Apple Silicon。

```sh
flutter pub get
flutter run -d macos
flutter analyze
flutter test
flutter test integration_test/catalog_test.dart -d macos
flutter build macos --release
```

公开曲库测试使用播放器内部静音验证在线播放，以临时 WAV 测试本地解码、定位与切歌，并验证二维码生成和取消。以下测试需要本机已有登录态、非空的收藏和播放记录。它浏览个人音乐库、静音播放收藏歌曲、跳转和打开歌词，不提交收藏、歌单、评论或私信修改。

```sh
flutter test -d macos --dart-define=IEY_TEST_ACCOUNT=true integration_test/signed_in_test.dart
```

## 代码边界

- [构建钩子](hook/build.dart) 调用 Cargo，将 [iey-flutter](../rust/crates/iey-flutter/) 动态库嵌入应用。Rust 复用 `iey-core` 和 `iey-audio`，管理会话存储、服务请求和音频设备。恢复会话时仅把显示所需的用户资料交给 Dart。
- [曲库与播放](lib/core/) 管理异步请求、当前队列和界面状态。网络和解码命令在后台 isolate 执行。macOS 通过 [Runner](macos/Runner/MainFlutterWindow.swift) 对接系统媒体键、正在播放和本地播放记忆。
- [主题和界面](lib/ui/) 优先使用官方 `material_ui`。播放进度条沿用 Slider 的输入与无障碍支持，波形绘制封装在 [seek_bar.dart](lib/ui/seek_bar.dart)，官方支持可交互波形后可单独替换轨道。
