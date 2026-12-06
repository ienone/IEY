<p align="center"><img src=".github/images/iey.png" width="112" alt="IEY"></p>
<h1 align="center">IEY</h1>
<p align="center">一款采用 Material 3 Expressive 设计的跨平台第三方网易云音乐播放器<br>基于 Rust 和 Compose Multiplatform 构建</p>
<p align="center">
  <img alt="Rust" src="https://img.shields.io/badge/Rust-262626?logo=rust">
  <img alt="Kotlin" src="https://img.shields.io/badge/Kotlin-7F52FF?logo=kotlin&logoColor=white">
  <img alt="Compose Multiplatform" src="https://img.shields.io/badge/Compose_Multiplatform-346BC4?logo=jetpackcompose&logoColor=white">
  <img alt="Material 3 Expressive" src="https://img.shields.io/badge/Material_3_Expressive-6750A4?logo=materialdesign&logoColor=white">
  <br>
  <a href="https://github.com/ienone/IEY/releases/latest"><img alt="Release" src="https://img.shields.io/github/v/release/ienone/IEY?color=537759"></a>
  <a href="https://github.com/ienone/IEY/releases"><img alt="Downloads" src="https://img.shields.io/github/downloads/ienone/IEY/total"></a>
  <a href="https://github.com/ienone/IEY/stargazers"><img alt="Stars" src="https://img.shields.io/github/stars/ienone/IEY"></a>
  <a href="https://github.com/ienone/IEY/issues"><img alt="Issues" src="https://img.shields.io/github/issues/ienone/IEY"></a>
</p>
<p align="center"><a href="https://github.com/ienone/IEY/releases/latest"><b>下载 IEY</b></a> · <a href="#界面预览">界面预览</a> · <a href="#功能">功能</a> · <a href="https://github.com/ienone/IEY/issues">反馈建议</a></p>

IEY 可以在 Android、macOS、Windows 和 Linux 上使用。网易云音乐接口内置于客户端，无需额外部署服务。

播放页会随专辑封面变换色彩。展开搜索框、滚动歌手页、从播放页回到歌单时，都有相应的动效衔接。Android 还支持预测性返回手势，可以在松手前预览返回的页面。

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

## 功能

- **发现音乐**　每日推荐、私人 FM、分类歌单，也可以搜索歌曲、歌手、专辑和歌单。
- **管理曲库**　整理喜欢的音乐和收藏，批量编辑歌单，播放本地音乐和网易云云盘歌曲。
- **控制播放**　切换音质、查看实际播放音质、拖动调整队列，支持均衡器和定时关闭。
- **跟着歌词听**　支持逐字歌词、译文和时间校准，可以选取多句歌词分享。桌面端还支持悬浮歌词。
- **一起听**　邀请好友一起听歌，也可以在评论区交流。
- **回顾听歌记录**　查看最近播放和本地听歌统计。
- **自定义界面**　切换浅色或深色外观，选择主题色，按使用习惯调整播放页的快捷操作。

## 下载安装

前往 [GitHub Releases](https://github.com/ienone/IEY/releases/latest) 下载对应的安装包。

| 平台 | 架构 | 安装包 |
| --- | --- | --- |
| Android | ARM64 | APK |
| macOS | Apple Silicon | DMG |
| Windows | x64 | MSI |
| Ubuntu | AMD64 | DEB |

Ubuntu 版本尚未进行功能实测，欢迎反馈使用情况。

## 参与项目

遇到问题或有新想法，欢迎[提交 Issue](https://github.com/ienone/IEY/issues/new)。反馈问题时，请附上系统版本、IEY 版本和复现步骤。

也欢迎提交 [Pull Request](https://github.com/ienone/IEY/pulls)，一起完善 IEY。如果你喜欢这个项目，欢迎点个 Star。

## 灵感与致谢

感谢 [Cirrus Music](https://github.com/Guang233/CirrusMusic) 为 IEY 的界面设计与交互提供灵感。

| 项目 | 在 IEY 中的用途 |
| --- | --- |
| [ncm-api-rs](https://github.com/linyisu/ncm-api-rs) | 网易云音乐 API，使用 0.1.0 的 [`582f7b7`](https://github.com/linyisu/ncm-api-rs/tree/582f7b76b83ac8ce50e3ad760a074c16bf7a0af3) 版本 |
| [Symphonia](https://github.com/pdeljanov/Symphonia) | 桌面端音频解码 |
| [miniaudio](https://github.com/mackron/miniaudio) | 桌面端音频输出 |
| [AndroidX Media3](https://github.com/androidx/media) | Android 音频播放 |
| [Kotlin](https://kotlinlang.org/) 与 [Compose Multiplatform](https://www.jetbrains.com/compose-multiplatform/) | 跨平台界面与交互 |
| [Coil](https://github.com/coil-kt/coil) | 图片加载与缓存 |
| [MaterialKolor](https://github.com/jordond/MaterialKolor) | 主题配色 |
| [Material Symbols](https://fonts.google.com/icons) | 界面图标 |

IEY 是独立开发的第三方客户端，与网易云音乐官方无关联。音乐、歌词和封面等内容的版权归各自权利人所有。
