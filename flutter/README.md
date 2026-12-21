# IEY 桌面客户端

macOS、Windows 和 Linux 共用一个 Flutter 客户端和 Rust 播放引擎。应用名为 IEY，标识为 `studio.iey.music`。Android 使用独立的 [Jetpack Compose 工程](../android/)。

## 登录和音乐库

首次启动可扫码，或使用手机验证码、手机密码、网易邮箱登录，也可进入游客模式。离线时会恢复独立的游客队列，可在当前页面重试登录。在 macOS 上关窗后可从 Dock 或搜索、设置菜单再次打开，按 `⌘ Q` 退出。下文快捷键以 macOS 为例，Windows 和 Linux 使用 Ctrl 代替 ⌘。

- 登录后首页可播放每日推荐、切换私人 FM 模式、查看最近播放、切换和预览推荐歌单。首页与完整的最近播放列表按播放时间合并本机和云端记录，同一首歌只显示最近一次。发现页提供官方榜单、歌单广场和新歌。侧栏可折叠，可直接打开自建和固定的歌单。
- `⌘ K` 支持热搜、建议、搜索历史、综合结果与歌词搜索。也可粘贴歌曲、歌手、专辑、歌单分享文本或一起听邀请。`⌘ [` 和 `⌘ ]` 后退、前进，也可在顶部空白处横滑。macOS 上可在这块区域拖动窗口，双击缩放。
- 「我的」有本机按周统计、云盘和本地音乐预览、喜欢的音乐、心动模式、听歌排行、收藏、历史推荐和歌单管理。右键或长按歌曲可打开操作菜单。歌单内可查找、排序、批量复制和调整曲序。
- 点播放栏封面展开播放器。宽屏可并排显示封面和歌词，单栏可点封面切换到歌词。译文和音译可同时显示。手动翻阅停止 4 秒后回到当前句，点歌词跳转，右键可多选复制。每首歌可按 0.2 秒校时。宽窗口点播放栏队列按钮可打开队列、歌词和评论侧栏。
- `⌘ O` 打开音频文件。「我的 → 本地音乐」可导入文件夹。导入时读取标签、时长和内嵌封面，损坏的文件会跳过。支持同名 UTF-8、UTF-16 和 GBK/GB18030 歌词。macOS 使用只读书签，选取整个文件夹可自动匹配同目录歌词，只选音频时可在歌词页点「打开 LRC」单独授权。从列表移除歌曲只清理索引与对应封面，保留原文件。
- 从推荐、最近播放或歌单开始听歌后，再点同一分区的播放按钮或当前曲目可以暂停和继续。待播列表左滑移除、右滑设为下一首，编辑模式下可拖动排序。清空待播会保留当前曲目。
- 播放设置包括四种队列模式、音质切换、五段均衡器、平衡、定时暂停、系统媒体键和按账号记忆队列。播放时长同步默认关闭。音质、试听区间和可播性由服务端返回。
- 耳机按钮可创建或恢复双人房间、创建多人房间、加入邀请和匹配。双人聊天使用私信。多人房间支持点歌、投票、成员与消息列表。关闭面板后继续同步，退出房间或切换账户后停止。

## 构建和验证

Flutter 3.47.8 和 Rust 是三端的共同依赖。在目标系统上从仓库根目录运行试包命令，先加 `--version-only` 核对版本。版本下限来自 [version.properties](../version.properties)，脚本根据已有试包递增。

| 目标 | 额外工具 | 本地试包 |
| --- | --- | --- |
| macOS arm64 | Xcode | `./scripts/package-trial.sh --macos` |
| Linux amd64 / arm64 | Clang、CMake、Ninja、pkg-config、GTK 3 和 libsecret 开发包、dpkg | `./scripts/package-trial.sh --linux` |
| Windows x64 | Git Bash、PowerShell 7.2+、Visual Studio C++、CMake、WiX 3 | `./scripts/package-trial.sh --windows` |

三端打包脚本都会按 `pubspec.lock` 校验依赖，构建时使用 `--no-pub` 避免重新解析。Windows 上在 `flutter/` 下执行 `pwsh -File windows/prepare.ps1` 准备开发依赖。系统未授予符号链接权限时，脚本用本地目录联接指向 Flutter 解析出的插件。试包和 CI 会自动执行这一步。

Windows 试包从本机已安装的 IEY 和 `dist/` 下的 MSI 读取升级编号。切换测试渠道时，安装器版本 `1.1.x` 继续递增。打包脚本按 CMake 安装清单收集本次构建的 DLL，用 WiX 解包，逐项核对安装路径、内容和版本。CI 还会用解出的文件启动游客窗口并正常关闭。

在 macOS 上省略平台参数可同时打包 Android 和 macOS。[桌面构建](../.github/workflows/flutter-desktop.yml) 可手动触发，在各自系统上运行测试并生成安装包。拉取请求按变更路径运行桌面检查和 [Android 调试构建](../.github/workflows/android-checks.yml)，不使用发布签名。[发布流程](../.github/workflows/release.yml) 在主分支和正式标签上复用桌面构建，桌面包和 Android APK 共用产品版本。推送 `v0.1.0` 这类正式标签后，四份安装包全部验证通过才发布。

[平台适配](lib/core/desktop_platform.dart) 在各系统的应用数据目录保存偏好和本地曲库。三端共用 Rust 播放检查点，队列和进度按账号分开存储，恢复时校验修订号。macOS 把登录凭据保存在钥匙串，应用目录只保存随机引用。钥匙串锁定时可解锁后重试，或继续以游客身份使用。Windows 使用当前用户的 DPAPI。Linux 通过 libsecret 访问系统密钥环。仅当 D-Bus 确认未安装 Secret Service 且没有密钥环登录记录时，才使用权限为 `0600` 的私有文件。系统媒体控制共用同一播放状态和设置开关，分别连接 macOS 媒体中心、Windows SMTC 和 Linux MPRIS。关闭开关会移除当前系统媒体会话。

「设置 → 关于」会按当前系统和 CPU 架构匹配正式版安装包。缺少匹配包时可从对应的 GitHub 发布页查看其他下载。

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
flutter test integration_test/artwork_test.dart -d macos
flutter build macos --release
```

Linux 的系统密钥环测试使用临时用户目录与独立 D-Bus 会话，见 [test-linux-keyring.sh](../rust/test-linux-keyring.sh)。Linux 的系统媒体测试需要 `playerctl`、会话 D-Bus 和可用的音频输出。可在隔离会话中运行 `dbus-run-session -- flutter test -d linux integration_test/media_test.dart`。

Linux 的图片测试还会用桌面主题绘制汉字，需安装 `fonts-noto-cjk`。生成 DEB 后，在仓库根目录运行 `./scripts/check-linux-package.sh <DEB 路径>`，用 Docker 在干净的 Ubuntu 24.04 中安装同架构的包，检查证书、字体、首帧、窗口缩放和关窗前的音量保存。

公开曲库测试使用播放器内部静音验证在线播放，以临时 WAV 测试本地解码、定位与切歌，并验证二维码生成和取消。以下测试需要本机已有登录态、非空的收藏和播放记录。它检查首页、调频、歌单广场、个人音乐库与歌单批量选择，静音播放收藏歌曲并验证侧栏、校时、主题及搜索，不提交收藏、歌单、评论或私信修改。

```sh
flutter test -d macos --dart-define=IEY_TEST_ACCOUNT=true integration_test/signed_in_test.dart
```

## 代码边界

- [构建钩子](hook/build.dart) 调用 Cargo，将 [iey-flutter](../rust/crates/iey-flutter/) 动态库嵌入应用。Rust 复用 `iey-core` 和 `iey-audio`，管理会话存储、服务请求和音频设备。恢复会话时仅把显示所需的用户资料交给 Dart。
- [曲库与播放](lib/core/) 管理异步请求和界面状态。[播放会话](lib/core/playback_session.dart) 负责账号切换、续播、播放记录和系统媒体控制。[工作区](lib/ui/shell/workspace_viewport.dart) 让导航栏、页面与播放栏随窗口和侧栏共同调整。两个客户端共用 Rust [Timeline](../rust/crates/iey-core/src/timeline.rs)，Dart 按队列条目标识持有歌曲信息和来源位置。网络和解码命令由 Rust 后台线程执行，Dart 通过原生端口接收 MessagePack 响应。系统媒体适配分别见 [macOS](macos/Runner/MainFlutterWindow.swift)、[Windows](windows/runner/media_controls.cpp) 和 [Linux](lib/core/media/mpris.dart)。
- [主题和界面](lib/ui/) 优先使用官方 `material_ui`。播放进度条沿用 Slider 的输入与无障碍支持，波形绘制封装在 [seek_bar.dart](lib/ui/player/seek_bar.dart)，官方支持可交互波形后可单独替换轨道。
- [主题色](lib/ui/design/palette.dart) 和[滚动标题栏](lib/ui/design/scrolling_bars.dart) 分别对照 Android 的 [PaletteColors.kt](../android/app/src/main/kotlin/studio/iey/theme/PaletteColors.kt) 和 [ScrollingBars.kt](../android/app/src/main/kotlin/studio/iey/feature/ScrollingBars.kt)。原桌面界面可在 [CMP 源码与界面截图](https://github.com/ienone/IEY/tree/4c97584ee07d441e13e2a5f4d95a1fad5cbc2ebf) 中对照。
- 修改 [MaterialSymbols.kt](../android/app/src/main/kotlin/studio/iey/feature/MaterialSymbols.kt) 后，在仓库根目录运行 `uv run flutter/tool/generate_symbols.py`，一并提交生成的 [Glyph](lib/ui/design/glyph.dart)、图标字体和许可文本。正常构建直接读取 [assets](assets/) 里的文件。
