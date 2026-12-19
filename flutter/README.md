# IEY Flutter

同仓库的 macOS 迁移版。应用名为 IEY Flutter，标识为 `studio.iey.music.flutter`，可以和 CMP 版同时运行。当前使用游客会话，支持热门榜单、新歌推荐、搜索、本地文件、播放队列和音量控制。不会读取原桌面端的登录凭据或播放记录。仅可试听的曲目会提示换歌。

## 构建和验证

在本机安装 Flutter 3.47.8、Xcode 和 Rust 工具链后，从 `flutter/` 运行以下命令。Release 构建与现有 macOS 试包一样使用 Apple Silicon。

```sh
flutter pub get
flutter run -d macos
flutter analyze
flutter test
flutter test integration_test/catalog_test.dart -d macos
flutter build macos --release
```

集成测试会访问公开曲库，以播放器内部静音验证在线播放，再用临时生成的静音 WAV 验证本地解码、定位、切歌和播放栏。用 `⌘ K` 搜索，用 `⌘ O` 打开本地音乐。对比资源占用时使用 `build/macos/Build/Products/Release/IEY Flutter.app`，选择两端都能完整播放的同一首歌。

## 代码边界

- [构建钩子](hook/build.dart) 调用 Cargo，Flutter 将 [iey-flutter](../rust/crates/iey-flutter/) 动态库嵌入应用。Rust 复用 `iey-core` 和 `iey-audio`，持有网络会话和音频设备。
- [曲库与播放](lib/core/) 负责异步请求、当前队列和界面状态。网络和解码命令在后台 isolate 执行，播放时钟只更新进度条。
- [主题和界面](lib/ui/) 使用官方 `material_ui`。播放进度条沿用 Slider 的输入与无障碍支持，波形绘制封装在 [seek_bar.dart](lib/ui/seek_bar.dart)。官方支持可交互波形后可单独替换轨道。
