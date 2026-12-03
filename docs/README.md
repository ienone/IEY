# IEY

IEY 是一款面向 Android、macOS 和 Windows 的第三方网易云音乐客户端。名字里的 **IE** 来自作者常用的昵称前缀，**IEY** 读起来也和网易云的缩写 **WYY** 呼应。

界面以 Material 3 Expressive 为设计方向。Cirrus 是视觉风格和完成度上的灵感来源，IEY 会根据自己的设备和使用场景设计布局、组件与交互。

## 首版底层选型

Android、macOS 和 Windows 共用 Rust 业务层，各平台使用自己的播放内核。

| 模块 | 选型与分工 |
| --- | --- |
| 网易云 API | 在客户端进程内调用 Rust 库 `linyisu/ncm-api-rs`，固定到 [Git 提交 `582f7b7`](https://github.com/linyisu/ncm-api-rs/tree/582f7b76b83ac8ce50e3ad760a074c16bf7a0af3)。 |
| 共享业务层 | IEY 用 Rust 管理账号会话，将网易云 API 返回的 JSON 转成歌曲、歌单、歌词和音源等业务类型。两端播放器都从这里取得播放地址、实际音质、地址有效期和试听区间。 |
| 桌面播放 | macOS 和 Windows 使用 Symphonia 解码音频，再由 miniaudio 将解码后的音频送到输出设备。 |
| Android 播放 | 当前方向是采用 Jetpack Media3 播放音源，并接入 Android 后台播放和系统媒体控制。 |

## 项目文档

- [macOS 本地签名](macOS本地签名.md)说明开发版签名配置和 Mac 登录状态的保存方式。
- [无窗口性能回归](../scripts/performance/README.md)说明如何在不占用桌面焦点的情况下复测冷启动、切页和播放转场。
- [前情提要](前情提要.pdf)记录了项目构想、平台取舍，以及选择 Symphonia 和 miniaudio 作为桌面播放内核的讨论。
- [Cirrus 网易云 API 调研](Cirrus-网易云-API-调研.md)梳理了接口来源、原生实现和可供 IEY 参考的代码路径。
- [Rust 网易云 API 复用评估](Rust-网易云-API-复用评估.md)对照两个 Rust 版本、api-enhanced 和 Cirrus，记录适合复用的接口和需要自行处理的客户端逻辑。

- [网易云功能支持清单](网易云功能支持清单.md)逐项记录当前 SDK 对云盘、歌单、推荐和听歌同步等功能的支持程度与取舍。
