<p align="center"><img src=".github/images/iey.png" width="112" alt="IEY"></p>
<h1 align="center">IEY</h1>
<p align="center">一款采用 Material 3 Expressive 设计的跨平台第三方网易云音乐播放器<br>基于 Rust、Jetpack Compose 和 Flutter 构建</p>
<p align="center">
  <img alt="Rust" src="https://img.shields.io/badge/Rust-262626?logo=rust">
  <img alt="Kotlin" src="https://img.shields.io/badge/Kotlin-7F52FF?logo=kotlin&logoColor=white">
  <img alt="Jetpack Compose" src="https://img.shields.io/badge/Jetpack_Compose-346BC4?logo=jetpackcompose&logoColor=white">
  <img alt="Flutter" src="https://img.shields.io/badge/Flutter-02569B?logo=flutter&logoColor=white">
  <img alt="Material 3 Expressive" src="https://img.shields.io/badge/Material_3_Expressive-6750A4?logo=materialdesign&logoColor=white">
</p>

## 功能
- 支持 macOS/Android/Windows/Linux 平台
- 每日推荐、私人 FM、分类歌单；支持搜索歌曲、歌手、专辑和歌单。
- 管理曲库　整理音乐、收藏，编辑歌单，播放本地音乐和网易云云盘歌曲。
- 控制播放　切换音质、查看实际播放音质、拖动调整队列，支持均衡器和定时关闭。
- 一起听
- 自定义界面　切换浅色或深色外观，选择主题色，按使用习惯调整播放页的快捷操作。安卓端支持预测性返回手势

## 界面预览

<table>
<tr><th width="76%">macOS</th><th width="24%">Android</th></tr>
<tr><td><img width="100%" src=".github/images/mac-play.webp" alt="macOS · 播放 · 背景、夏に溺れる"></td><td><img width="100%" src=".github/images/phone-play.webp" alt="Android · 播放 · 背景、夏に溺れる"></td></tr>
<tr><td><img width="100%" src=".github/images/mac-lyrics.webp" alt="macOS · 歌词 · クズリ念 (Live in Studio_温蔵庫)"></td><td><img width="100%" src=".github/images/phone-lyrics.webp" alt="Android · 歌词 · クズリ念 (Live in Studio_温蔵庫)"></td></tr>
<tr><td><img width="100%" src=".github/images/mac-home.webp" alt="macOS · 首页"></td><td><img width="100%" src=".github/images/phone-home.webp" alt="Android · 首页"></td></tr>
<tr><td><img width="100%" src=".github/images/mac-playlist.webp" alt="macOS · 歌单详情"></td><td><img width="100%" src=".github/images/phone-playlist.webp" alt="Android · 歌单详情"></td></tr>
<tr><td><img width="100%" src=".github/images/mac-artist.webp" alt="macOS · 歌手详情"></td><td><img width="100%" src=".github/images/phone-artist.webp" alt="Android · 歌手详情"></td></tr>
</table>

<details>
<summary>更多界面 · 每日推荐、「我的」、待播队列与快捷按钮</summary>

<table>
<tr><th width="76%">macOS</th><th width="24%">Android</th></tr>
<tr><td><img width="100%" src=".github/images/mac-daily.webp" alt="macOS · 每日推荐"></td><td><img width="100%" src=".github/images/phone-daily.webp" alt="Android · 每日推荐"></td></tr>
<tr><td><img width="100%" src=".github/images/mac-library.webp" alt="macOS · 「我的」"></td><td><img width="100%" src=".github/images/phone-library.webp" alt="Android · 「我的」"></td></tr>
<tr><td><img width="100%" src=".github/images/mac-queue.webp" alt="macOS · 待播队列"></td><td><img width="100%" src=".github/images/phone-queue.webp" alt="Android · 待播队列"></td></tr>
<tr><td><img width="100%" src=".github/images/mac-editor.webp" alt="macOS · 编辑快捷按钮"></td><td><img width="100%" src=".github/images/phone-editor.webp" alt="Android · 编辑快捷按钮"></td></tr>
</table>

</details>

## 下载安装

前往 [GitHub Releases](https://github.com/ienone/IEY/releases/latest) 下载对应的安装包。

| 平台 | 架构 | 安装包 |
| --- | --- | --- |
| Android 10 及以上 | ARM64 | APK |
| macOS | Apple Silicon | DMG |
| Windows | x64 | MSI |
| Ubuntu | AMD64 | DEB |

## 本地开发

| 客户端 | 工程 | 从仓库根目录运行 |
| --- | --- | --- |
| Android 10 及以上 | [Jetpack Compose](android/) | `(cd android && ./gradlew -PieyAndroidAbis=arm64-v8a :app:assembleDebug)` |
| macOS、Windows、Linux | [Flutter](flutter/) | 在对应系统的 `flutter/` 下运行 `flutter run -d macos`、`flutter run -d windows` 或 `flutter run -d linux` |

两个客户端共用 [Rust 核心](rust/README.md)。[桌面开发说明](flutter/README.md) 包含平台依赖、运行与打包命令。从仓库根目录运行 `./scripts/package-trial.sh --version-only` 可查看下一次试包版本。

## 参与项目

遇到问题或有新想法，欢迎[提交 Issue](https://github.com/ienone/IEY/issues/new)

也欢迎提交 [Pull Request](https://github.com/ienone/IEY/pulls)，一起完善 IEY。如果你喜欢这个项目，欢迎点个 Star。

## 灵感与致谢

灵感源自 [Cirrus Music](https://github.com/Guang233/CirrusMusic)

| 项目 | 用途 |
| --- | --- |
| [ncm-api-rs](https://github.com/linyisu/ncm-api-rs) | 网易云音乐 API |
| [Symphonia](https://github.com/pdeljanov/Symphonia) | 桌面端音频解码 |
| [miniaudio](https://github.com/mackron/miniaudio) | 桌面端音频输出 |
| [AndroidX Media3](https://github.com/androidx/media) | Android 音频播放 |
| [Kotlin](https://kotlinlang.org/) 与 [Jetpack Compose](https://developer.android.com/compose) | Android 界面与交互 |
| [Flutter](https://flutter.dev/) | macOS、Windows 和 Linux 界面与交互 |
| [Coil](https://github.com/coil-kt/coil) | 图片加载与缓存 |
| [MaterialKolor](https://github.com/jordond/MaterialKolor) | 主题配色 |
| [Material Symbols](https://fonts.google.com/icons) | 界面图标 |

## 声明

IEY 是独立开发的第三方客户端，仅用于个人学习与技术研究，与网易云音乐官方无关联。音乐、歌词和封面等内容的版权归各自权利人所有。
