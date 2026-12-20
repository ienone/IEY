# IEY Flutter

macOS、Windows 和 Linux 共用一个 Flutter 客户端和 Rust 播放引擎。Android 使用独立的 Jetpack Compose 工程。应用名为 IEY Flutter，标识为 `studio.iey.music.flutter`，可与现有 CMP 版并行使用。macOS 关窗后可从 Dock 再次打开，按 `⌘ Q` 退出。

## 登录和音乐库

首次启动可扫码，或使用手机验证码、手机密码、网易邮箱登录。在 macOS 上，已在本机 CMP 版登录的用户可先启动一次 Flutter 版，用 `⌘ Q` 退出后从 `flutter/` 执行一次以下命令，再启动 Flutter 版。

```sh
./tool/import-cmp-session.sh
```

该脚本适用于默认的文件会话存储。它检查目录和文件权限，只复制会话到 Flutter 自己的应用沙箱，遇到已有登录会停止。两端各自保存登录文件，Flutter 退出登录只移除本端文件。导入时沿用同一个服务端会话，服务端使会话失效时两端都可能需要重新登录。喜欢、收藏和歌单归同一个网易云音乐账号，在任一端修改都会影响账号数据。

可选的 `python3 tool/import-cmp-playback.py` 适用于本机只有一个 CMP 在线队列的情况。它向 Flutter 沙箱暂存在线歌曲、进度、本机播放记录与每日时长。Flutter 只在登录同一账号后补充缺失数据，不覆盖已有队列或已记录日期，不复制本地文件授权。两端后续各自保存进度。

- 登录后首页可播放每日推荐、切换私人 FM 模式、查看最近播放、切换和预览推荐歌单。首页与完整的最近播放列表按播放时间合并本机和云端记录，同一首歌只显示最近一次。发现页提供官方榜单、歌单广场和新歌。侧栏可折叠，可直接打开自建和固定的歌单。
- `⌘ K` 支持热搜、建议、搜索历史、综合结果与歌词搜索。也可粘贴歌曲、歌手、专辑、歌单分享文本或一起听邀请。`⌘ [` 和 `⌘ ]` 后退、前进。
- 「我的」有本机按周统计、云盘和本地音乐预览、喜欢的音乐、心动模式、听歌排行、收藏、历史推荐和歌单管理。右键或长按歌曲可打开操作菜单。歌单内可查找、排序、批量复制和调整曲序。
- 点播放栏封面展开播放器。宽屏可并排显示封面和歌词，单栏可点封面切换到歌词。译文和音译可同时显示。手动翻阅停止 4 秒后回到当前句，点歌词跳转，右键可多选复制。每首歌可按 0.2 秒校时。宽窗口点播放栏队列按钮可打开队列、歌词和评论侧栏。
- `⌘ O` 打开音频文件。「我的 → 本地音乐」可导入文件夹。只读书签保存用户选择的路径，按同名 LRC 匹配歌词。从列表移除歌曲会保留原文件。
- 从推荐、最近播放或歌单开始听歌后，再点同一分区的播放按钮或当前曲目可以暂停和继续。待播列表左滑移除、右滑设为下一首，编辑模式下可拖动排序。清空待播会保留当前曲目。
- 播放设置包括四种队列模式、音质切换、五段均衡器、平衡、定时暂停、系统媒体键和按账号记忆队列。播放时长同步默认关闭。音质、试听区间和可播性由服务端返回。
- 耳机按钮可创建或恢复双人房间、创建多人房间、加入邀请和匹配。双人聊天使用私信。多人房间支持点歌、投票、成员与消息列表。关闭面板后继续同步，退出房间或切换账户后停止。客户端保留单窗口播放栏和歌词。

## 构建和验证

Flutter 3.47.8 和 Rust 是三端的共同依赖。在目标系统上从仓库根目录运行试包命令，先加 `--version-only` 核对版本。版本下限来自 [version.properties](../version.properties)，脚本根据已有试包递增。

| 目标 | 额外工具 | 本地试包 |
| --- | --- | --- |
| macOS arm64 | Xcode | `./scripts/package-trial.sh --macos` |
| Linux amd64 / arm64 | Clang、CMake、Ninja、pkg-config、GTK 3 开发包、dpkg | `./scripts/package-trial.sh --linux` |
| Windows x64 | Git Bash、Visual Studio C++、CMake、WiX 3 | `./scripts/package-trial.sh --windows` |

在 macOS 上省略平台参数可同时打包 Android 和 macOS，`--cmp` 仍可构建旧桌面版本。[桌面检查](../.github/workflows/flutter-desktop.yml) 可手动触发，在三个原生环境分别运行测试并生成试包。[主分支构建](../.github/workflows/release.yml) 复用这套流程，Flutter 桌面包和 Android APK 共用一次构建的版本号。推送正式版本标签时仍使用原有 CMP 安装包升级路径。

[平台适配](lib/core/desktop_platform.dart) 在 macOS 复用原有书签、偏好和播放检查点。Windows 和 Linux 使用应用数据目录中的文件，登录信息由 Rust 单独管理。Windows 使用当前用户的 DPAPI，Linux 沿用 Unix 文件权限约束。系统媒体控制共用同一播放状态和设置开关，分别连接 macOS 媒体中心、Windows SMTC 和 Linux MPRIS。关闭开关会移除当前系统媒体会话。在 Windows 和 Linux 上使用 Ctrl 代替上述快捷键中的 ⌘。

「设置 → 存储空间」可分别调整内存和封面磁盘缓存的上限。磁盘缓存默认 256 MB，只保存公开 CDN 的封面，头像和私信配图仅使用内存缓存。清理图片缓存会保留登录、偏好和播放队列。

从 `flutter/` 运行开发和测试命令。下面以 macOS 为例，其他平台将设备名替换成 `linux` 或 `windows`。

```sh
flutter pub get
flutter run -d macos
flutter analyze
flutter test
flutter test integration_test/catalog_test.dart -d macos
flutter test integration_test/media_test.dart -d macos
flutter test integration_test/storage_test.dart -d macos
flutter build macos --release
```

Linux 的系统媒体测试需要 `playerctl`、会话 D-Bus 和可用的音频输出。可在隔离会话中运行 `dbus-run-session -- flutter test -d linux integration_test/media_test.dart`。

公开曲库测试使用播放器内部静音验证在线播放，以临时 WAV 测试本地解码、定位与切歌，并验证二维码生成和取消。以下测试需要本机已有登录态、非空的收藏和播放记录。它检查首页、调频、歌单广场、个人音乐库与歌单批量选择，静音播放收藏歌曲并验证侧栏、校时、主题及搜索，不提交收藏、歌单、评论或私信修改。

```sh
flutter test -d macos --dart-define=IEY_TEST_ACCOUNT=true integration_test/signed_in_test.dart
```

## 代码边界

- [构建钩子](hook/build.dart) 调用 Cargo，将 [iey-flutter](../rust/crates/iey-flutter/) 动态库嵌入应用。Rust 复用 `iey-core` 和 `iey-audio`，管理会话存储、服务请求和音频设备。恢复会话时仅把显示所需的用户资料交给 Dart。
- [曲库与播放](lib/core/) 管理异步请求和界面状态。播放队列复用 CMP 的 Rust [Timeline](../rust/crates/iey-core/src/timeline.rs)，Dart 按队列条目标识持有歌曲信息和来源位置。网络和解码命令在后台 isolate 执行。macOS 通过 [Runner](macos/Runner/MainFlutterWindow.swift) 对接系统媒体键、正在播放和本地播放记忆。
- [主题和界面](lib/ui/) 优先使用官方 `material_ui`。播放进度条沿用 Slider 的输入与无障碍支持，波形绘制封装在 [seek_bar.dart](lib/ui/player/seek_bar.dart)，官方支持可交互波形后可单独替换轨道。
- [主题色](lib/ui/design/palette.dart) 和[滚动标题栏](lib/ui/design/scrolling_bars.dart) 分别对照 CMP 的 [PaletteColors.kt](../shared/kotlin/studio/iey/theme/PaletteColors.kt) 和 [ScrollingBars.kt](../shared/kotlin/studio/iey/feature/ScrollingBars.kt)。迁移页面时沿用原组件的状态来源、布局和插值公式，用运行截图与录屏检查结果。
- 修改 [MaterialSymbols.kt](../shared/kotlin/studio/iey/feature/MaterialSymbols.kt) 后，在仓库根目录运行 `uv run flutter/tool/generate_symbols.py`，一并提交生成的 [Glyph](lib/ui/design/glyph.dart)、图标字体和许可文本。正常构建直接读取 [assets](assets/) 里的文件。
