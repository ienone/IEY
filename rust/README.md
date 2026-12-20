# IEY Rust 核心与桌面音频

- [iey-core](crates/iey-core/src/) 维护账号、曲库、音质选择、播放队列、双人房轮询和多人房协议。
- [iey-audio](crates/iey-audio/src/) 负责桌面解码、音频输出和频谱采样。
- [iey-ffi](crates/iey-ffi/src/) 为 Android 和 CMP 桌面端提供 UniFFI 绑定。
- [iey-flutter](crates/iey-flutter/src/) 供 [Flutter 构建钩子](../flutter/hook/build.dart) 调用。一般请求通过 JSON 返回数据或分类错误。播放时钟按值传递，频谱直接写入调用方的 64 字节缓冲区。音量、五段均衡器和平衡通过定长 FFI 参数同步写入现有设备的原子状态。

从 `rust/` 运行以下命令。

```sh
cargo test --locked
cargo test --locked -p iey-core --test anonymous -- --ignored --nocapture
./generate-kotlin.sh
```

生成脚本先运行 `cargo build --release -p iey-ffi`，再用同版本 UniFFI CLI 从动态库提取元数据。macOS 产物是 `target/release/libiey_ffi.dylib`，Kotlin 文件是 `bindings/kotlin/studio/iey/bindings/iey_ffi.kt`。JVM 依赖 JNA（本机验收 5.17.0）和 kotlinx-coroutines-core；可用 `-Djna.library.path=/absolute/path/to/rust/target/release` 指定库目录。Android 使用同一份绑定、对应 ABI 的 `libiey_ffi.so` 和 JNA Android AAR。`IeyCore()` 不打开声卡，移动端可只用曲库并把音源交给 Media3。

可选的 Kotlin 端到端烟测需要网络和可用的音频设备，以静音实际播放试听流。将 `JNA_JAR` 和 `COROUTINES_JAR` 指向本地 JVM 依赖后运行：

```sh
kotlinc bindings/kotlin/studio/iey/bindings/iey_ffi.kt crates/iey-ffi/tests/kotlin/BindingSmoke.kt -jvm-target 17 -cp "$JNA_JAR:$COROUTINES_JAR" -include-runtime -d target/binding-smoke.jar
java -Djna.library.path="$PWD/target/release" -cp "target/binding-smoke.jar:$JNA_JAR:$COROUTINES_JAR" BindingSmokeKt
```

## Android 构建与调试

Android 与桌面端共用 Rust 曲库、登录和音源解析。播放由 Media3 前台服务负责，系统媒体控件与 IEY 操作同一条队列。Android 使用系统 Keystore 保护本机登录记录。

安装 Android SDK 37.2、NDK `28.2.13676358` 后，在项目根目录运行

```sh
rustup target add aarch64-linux-android armv7-linux-androideabi x86_64-linux-android i686-linux-android
cd android
./gradlew :app:assembleDebug
```

Gradle 会调用 Cargo，按 ABI 构建并打包 `libiey_ffi.so`。在 ARM64 手机上调试可用 `./gradlew -PieyAndroidAbis=arm64-v8a :app:installDebug`，只需安装对应的 Rust target。修改导出的 Rust 接口后，从 `rust/` 运行 `./generate-kotlin.sh` 更新两端共用的 Kotlin 绑定。

## 客户端与 Rust 的职责

Android 和桌面端共用 `iey-core`，通过 `iey-ffi` 和生成的 Kotlin 绑定调用。修改导出接口后在 `rust/` 运行 `./generate-kotlin.sh`，把绑定和调用端一起提交。

| 业务 | Rust | Compose 与平台 |
| --- | --- | --- |
| 队列 | `Timeline` 管理播放顺序、重复歌曲、随机播放、分页追加、编辑和撤销 | `PlayerState` 保留只读显示快照。拖动只更新跨过的列表分块 |
| 播放 | `Transport` 处理播放、暂停、定位、切换音源和请求序号。`playback` 与 `stream` 处理曲终、定时、FM、试听、音质和预取 | 运行协程与时钟，驱动桌面音频引擎或 Media3，接收系统媒体指令 |
| 账号和内容 | `IeyCore` 管理登录会话、歌单写入核对、收藏、消息和分页。会话变更时清空收藏、歌单页、待核对的创建请求及预取音源 | 凭据安全存储、页面快照、加载状态和用户提示 |
| 一起听 | `connect_pair` 先核对已有房间。`RoomSync` 管理输入顺序、回声过滤、心跳版本、试听结束和重新对齐。`Chat` 合并聊天记录、去重并计算新增未读数 | 调度请求、连接平台聊天 SDK，展示成员、队列、聊天和投票结果 |
| 持久化 | `Store` 读写各账号的队列、进度、历史和已读标记。`Journal` 记录播放次数、收听时长，保留最近 100 首的完整资料。`library` 管理本地曲库索引 | 选择数据目录、授予平台文件权限、获取歌曲标签和封面 |

### 无界面播放会话

新的客户端可直接使用 `iey_core::player::Player`，对应 UniFFI 对象为 `SessionPlayer`。现有 Compose 客户端分别调用相同的底层 `PlaybackQueue` 和 `PlaybackTransport`，保留已有的列表快照和平台播放器。一个播放会话只需选用一种接入方式。

1. 用 `start` 打开曲目列表，或把 `SessionFiles.load` 读出的检查点传给 `load`。恢复后默认暂停。队列行的 key 对应一次出现，同一首歌可有多个 key。
2. `command`、`select` 和 `step` 返回播放事件。客户端按 `revision` 区分更新，用 `selection` 标识本次解码。重新选择同一首歌也会更新标识。解码回调带原标识调用 `sample` 或 `finish`，过期结果会被丢弃。
3. 发起分页请求前记录 `generation` 和偏移，返回后传入 `append`。更换队列或清空待播会使旧请求失效。撤销时将 `remove` 返回的行 key 传给 `undo`。
4. 结构变动时调用 `checkpoint`，向 `SessionFiles.save` 传队列与进度。仅进度变化时在同一个文件会话内传空队列参数和新的游标。`.position` 只在修订号匹配时生效，否则使用 `.queue` 中的初始进度。
5. 用 `RoomSession.attach` 切换房间。发起轮询前取得 `ticket`，异步请求返回后用 `applicable` 判断能否应用。退出房间、更换账号或本地播放操作都会使旧轮询失效。

JVM 的 `QueueCommands` 为选择、切歌和拖动提供只传整数的 JNA 入口，使用 `PlaybackQueue.handle()` 取得的标识。它和 UniFFI 操作同一条队列。客户端在使用期间持有 `PlaybackQueue`，释放对象后标识失效。其他客户端可直接使用 UniFFI 方法。

磁盘错误通过 `BridgeError.Storage` 返回。Kotlin 文件适配器转换为既有的 `IOException`，业务错误和过期会话仍按 `BridgeError` 类型区分。

### 离线回归

从仓库根目录运行。第一条命令只用 Rust，在临时目录验证旧文件恢复、队列编辑、曲终切换、一起听校准和重启恢复。桌面端 `CoreMigrationTest` 另测 Kotlin 和 Rust 双向读写以及原生绑定。

```sh
(cd rust && cargo test --offline --locked -p iey-core --test session)
(cd rust && cargo test --offline --locked --workspace)
(cd app && ./gradlew --offline :composeApp:desktopTest)
(cd android && ./gradlew --offline -PieyAndroidAbis=arm64-v8a :app:compileDebugKotlin)
```

## Kotlin 接口

| 对象 | 同步 | `suspend` |
| --- | --- | --- |
| `IeyCore()` | `sessionEpoch`, `profile`, `exportCredentials`, `logout` | `startQrLogin`, `pollQrLogin`, `restore`, `searchTracks`, `searchPlaylists`, `playlistDetail`, `personalizedPlaylists`, `personalizedNewSongs`, `userPlaylists`, `dailyRecommendSongs`, `personalFm`, `toplists`, `recentSongs`, `userPlayRecord`, `likelist`, `likeTrack`, `albumDetail`, `artistTopSongs`, `lyrics`, `resolveStream`, `prepareStream`, `playbackStream`, `songContext`, `inbox`, `publicProfile`, `createPlaylist` |
| `QrChallenge` | `url` | — |
| `DesktopAudioEngine()` | `loadUrl`, `play`, `pause`, `seekMs`, `setVolume`, `snapshot` | — |

UniFFI 对象用 Kotlin `use` / `close()` 管理。`exportCredentials()` 返回可持久化的凭据，只存系统安全存储，不记录日志；`restore()` 会向上游验证。扫码轮询绕过固定版 SDK 的 `login_qr_check` 包装，用同一 SDK 请求同一端点：该包装会用响应头覆盖原始 `body.cookie`，导致没有 `Set-Cookie` 时无法回退。每日推荐无会话时抛 `BridgeException.LoginRequired`；试听、授权和过期状态以 `StreamResolution` 为准。

## 播放契约

- `loadUrl`、`seekMs` 等待解码线程确认；Kotlin 应在 `Dispatchers.IO` 调用。加载并解出首包后为 `Ready`，显式 `play` 才出声。暂停保留队列，不重开设备。播完后 `seekMs(0uL)` 再 `play()` 可重播。
- 每个引擎开一个固定 48 kHz、双声道 f32 设备。HTTP(S) 响应按需读取并写入自动清理的临时文件（每曲上限 1 GiB），已缓存部分可直接回读，跨过缓存的跳转需下载中间字节。无法提前确定总时长时 `durationMs` 为 `null`。
- 普通解码线程执行 Symphonia 解包/解码和 miniaudio 声道混合/重采样；有界 `rtrb` 存放内联双声道块。每次切歌或 seek 更新代际。设备回调仅访问自有状态、原子量与队列；缺数据补零，不推进位置，音量在约 5 ms 内平滑过渡。最后一帧被消费后进入 `Ended`，后续解码失败则进入 `Failed(message)`。
- C 只持有不透明设备和转换器。每个设备只有一个回调线程能解引用 Rust renderer；设备销毁并等待回调停止后才释放 renderer。设备句柄没有运行期共享修改接口。

## miniaudio 来源

`crates/iey-audio/vendor/miniaudio.h` 原样来自 `https://github.com/mackron/miniaudio`，2026-11-30 核对官方 `master` 与标签 `0.11.26` 均为 `877ea4a7c2601c7b0f2a44e83dfac42e6470fea6`。SHA-256：`6b376c7fbb1352ba1e0e432ab66069b335ea9405e45cb6c30b97ef0f3c9c3e0e`。`cc` 静态编译 `ma_shim.c`，不需要分发独立 miniaudio 动态库。

## Phase 2 文件清单

| 目录（相对于 `rust/`） | 新增或修改文件 |
| --- | --- |
| 根目录 | `Cargo.toml`、`Cargo.lock`、`.gitignore`、`generate-kotlin.sh`、`README.md` |
| `crates/iey-core/` | `src/catalog.rs`、`src/session.rs`、`src/lib.rs`、`tests/anonymous.rs` |
| `crates/iey-audio/`（新增） | `Cargo.toml`、`build.rs`、`ma_shim.c`、`vendor/miniaudio.h`、`src/lib.rs`、`src/source.rs`、`src/decoder.rs`、`src/native.rs`、`src/worker.rs`、`src/render.rs`、`src/tests.rs` |
| `crates/iey-ffi/`（新增） | `Cargo.toml`、`uniffi.toml`、`src/lib.rs`、`src/models.rs`、`src/bin/uniffi-bindgen.rs`、`tests/kotlin/BindingSmoke.kt` |
| `bindings/kotlin/`（生成） | `studio/iey/bindings/iey_ffi.kt` |
