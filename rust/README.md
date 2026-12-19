# IEY Rust 核心与桌面音频

从 `rust/` 运行：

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

安装 Android SDK 36、NDK `28.2.13676358` 后，在项目根目录运行

```sh
rustup target add aarch64-linux-android armv7-linux-androideabi x86_64-linux-android i686-linux-android
cd app
./gradlew :composeApp:assembleDebug
```

Gradle 会调用 Cargo，按 ABI 构建并打包 `libiey_ffi.so`。在 ARM64 手机上调试可用 `./gradlew -PieyAndroidAbis=arm64-v8a :composeApp:installDebug`，只需安装对应的 Rust target。修改导出的 Rust 接口后，从 `rust/` 运行 `./generate-kotlin.sh` 更新两端共用的 Kotlin 绑定。

## Compose 与 Rust 的职责

Android 和桌面端共用 `iey-core` 的业务规则，通过 `iey-ffi` 和生成的 Kotlin 绑定调用。修改导出接口后运行 `./generate-kotlin.sh`，将绑定与调用端一起提交。

| 业务 | Rust | Kotlin 与平台 |
| --- | --- | --- |
| 歌曲和历史 | `song_info`、`lyrics`、`history` 解析详情与本地歌词，计算有效收听时长和最近 100 首的归档顺序 | 提供播放器采样，保存历史记录 |
| 队列 | `queue` 计算随机顺序、越界切歌和恢复位置，按出现次序区分重复歌曲 | 保留分块列表，应用位置变化，执行拖动和撤销，保存队列 |
| 播放 | `intent`、`playback`、`stream` 处理播放指令、曲终、定时关闭、FM、试听、音质和预取 | 调度异步任务、驱动桌面播放引擎或 Android Media3 |
| 账号与内容 | `catalog`、`inbox`、`receipts` 处理分页去重、歌单创建结果核对、个人资料、消息和已读计数 | 持有可观察页面状态、收藏状态和安全存储 |
| 一起听与本地音乐 | `room` 处理邀请、成员选择、心跳和进度校准，`library` 读写兼容旧版的 `library.json` | 运行房间协程，处理平台文件访问、媒体标签及封面 |

队列顺序和房间名单跨语言传递的是位置。保留对应输入快照，按返回下标取出对象，才能区分同一 ID 的不同记录。预取音源和待核对的歌单创建请求跟随账号会话失效。

在仓库根目录运行离线回归。桌面测试中的 `CoreMigrationTest` 经实际原生库验证 Kotlin 调用和本地文件兼容性。

```sh
(cd rust && cargo test --offline --locked --workspace --lib)
(cd app && ./gradlew --offline :composeApp:desktopTest :composeApp:compileDebugKotlinAndroid)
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
