# IEY Rust 核心与桌面音频

- [iey-core](crates/iey-core/src/) 维护账号、曲库、音质选择、播放队列、双人房轮询和多人房协议。
- [iey-audio](crates/iey-audio/src/) 为两端提供频谱采样。只有桌面客户端启用 `playback` 功能，编译 Symphonia 解码和 miniaudio 输出。
- [iey-ffi](crates/iey-ffi/src/) 为 Android 提供 UniFFI 绑定。
- [iey-flutter](crates/iey-flutter/src/) 供 [Flutter 构建钩子](../flutter/hook/build.dart) 调用。一般请求和分类错误使用 MessagePack 编码。曲库和房间请求在 Tokio 上异步执行，文件、凭证和音频设备操作交给阻塞线程池。响应通过 Dart 原生端口返回。播放时钟按值传递，频谱直接写入调用方的 64 字节缓冲区。音量、五段均衡器和平衡通过定长 FFI 参数同步写入现有设备的原子状态。

在 Linux 上构建 `iey-flutter` 需要 `libsecret-1-dev`。安装 GNOME Keyring 和 D-Bus 后，可运行 [test-linux-keyring.sh](test-linux-keyring.sh) 验证无会话总线、总线地址失效、密钥环服务缺失和已解锁密钥环的读写行为。

从 `rust/` 运行以下命令。

```sh
cargo test --locked
cargo test --locked -p iey-core --test anonymous -- --ignored --nocapture
./generate-kotlin.sh
```

独立 JVM 测试无需 Android SDK。生成脚本先运行 `cargo build --release -p iey-ffi`，再用同版本 UniFFI CLI 从动态库提取元数据。macOS 产物是 `target/release/libiey_ffi.dylib`，Kotlin 文件是 `target/generated/uniffi/studio/iey/bindings/iey_ffi.kt`。JVM 测试依赖 JNA 5.18.1 和 kotlinx-coroutines-core。可用 `-Djna.library.path=/absolute/path/to/rust/target/release` 指定库目录。Android 使用同一份绑定、对应 ABI 的 `libiey_ffi.so` 和 JNA Android AAR。`IeyCore()` 不打开声卡，移动端可只用曲库并把音源交给 Media3。

可选的 Kotlin 联网测试验证曲库、音源解析和 Media3 频谱接口。将 `JNA_JAR` 和 `COROUTINES_JAR` 指向本地 JVM 依赖后运行以下命令。

```sh
kotlinc target/generated/uniffi/studio/iey/bindings/iey_ffi.kt crates/iey-ffi/tests/kotlin/BindingSmoke.kt -jvm-target 17 -cp "$JNA_JAR:$COROUTINES_JAR" -include-runtime -d target/binding-smoke.jar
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

Gradle 会调用 Cargo，按 ABI 构建并打包 `libiey_ffi.so`。在 ARM64 手机上调试可用 `./gradlew -PieyAndroidAbis=arm64-v8a :app:installDebug`，只需安装对应的 Rust target。首次构建或 Rust 接口变化时，Gradle 从宿主机动态库自动生成 Kotlin 绑定，输出到 `android/app/build/generated/uniffi/`。只需生成绑定时运行 `./gradlew :app:generateKotlinBindings`。

## 客户端与 Rust 的职责

Android 和桌面端共用 `iey-core`。Android 通过 `iey-ffi` 和生成的 Kotlin 绑定调用，Flutter 通过 `iey-flutter` 和 Dart FFI 调用。提交导出接口和调用端的源码，生成的绑定由构建工具管理。

| 业务 | Rust | 界面与平台 |
| --- | --- | --- |
| 队列 | `Timeline` 管理播放顺序、重复歌曲、随机播放、分页追加、编辑和撤销 | `PlayerState` 保留只读显示快照。拖动只更新跨过的列表分块 |
| 播放 | `Transport` 处理播放、暂停、定位、切换音源和请求序号。`playback` 与 `stream` 处理曲终、定时、FM、试听、音质和预取 | 运行协程与时钟，驱动桌面音频引擎或 Media3，接收系统媒体指令 |
| 账号和内容 | `IeyCore` 管理登录会话、歌单写入核对、收藏、消息和分页。会话变更时清空收藏、歌单页、待核对的创建请求及预取音源 | 凭据安全存储、页面快照、加载状态和用户提示 |
| 一起听 | `connect_pair` 先核对已有房间。`RoomSync` 管理输入顺序、回声过滤、心跳版本、试听结束和重新对齐。`Chat` 合并聊天记录、去重并计算新增未读数 | 调度请求、连接平台聊天 SDK，展示成员、队列、聊天和投票结果 |
| 持久化 | `Store` 读写各账号的队列、进度、历史和已读标记。`Journal` 记录播放次数、收听时长，保留最近 100 首的完整资料。`library` 管理本地曲库索引 | 选择数据目录、授予平台文件权限、获取歌曲标签和封面 |

### 播放会话与恢复

- `Timeline` 的行标识对应队列中的一次出现。同一首歌排在多个位置时，恢复、切换顺序和撤销都按行处理。Android 通过 `PlaybackQueue` 接入，Flutter 通过 `timeline` 请求接入。
- Android 的 `PlaybackTransport` 生成 Media3 播放请求。桌面端的 `AudioOutput` 在选曲时同步取得新标识，撤销旧的音源解析和 HTTP 读取。旧请求晚到时无法控制新歌。
- `Store` 使用相同的修订号关联队列与进度。曲目结构变化时写入快照，单独的进度文件只在修订号匹配时生效。Flutter 的三个桌面平台都使用 `QueueCheckpoint`，按游客和登录账号分别保存。
- `RoomSession.attach` 切换房间。发起轮询前取得 `ticket`，异步请求返回后用 `applicable` 判断能否应用。退出房间、更换账号或本地播放操作都会使旧轮询失效。

JVM 的 `QueueCommands` 为选择、切歌和拖动提供只传整数的 JNA 入口，使用 `PlaybackQueue.handle()` 取得的标识。它和 UniFFI 操作同一条队列。客户端在使用期间持有 `PlaybackQueue`，释放对象后标识失效。

磁盘错误通过 `BridgeError.Storage` 返回。Kotlin 文件适配器转换为既有的 `IOException`，业务错误和过期会话仍按 `BridgeError` 类型区分。

### 离线回归

从仓库根目录运行。第一条命令只用 Rust，在临时目录验证旧文件恢复、队列编辑、曲终切换、一起听校准和重启恢复。Android 的 `CoreMigrationTest` 另测 Kotlin 和 Rust 双向读写以及原生绑定。

```sh
(cd rust && cargo test --offline --locked -p iey-core --test session)
(cd rust && cargo test --offline --locked --workspace)
(cd rust && cargo test --offline --locked -p iey-audio --no-default-features)
(cd android && ./gradlew --offline -PieyAndroidAbis=arm64-v8a :app:testProfileUnitTest :app:compileDebugKotlin)
(cd flutter && flutter test --no-pub)
```

## Kotlin 接口

| 对象 | 同步 | `suspend` |
| --- | --- | --- |
| `IeyCore()` | `sessionEpoch`, `profile`, `exportCredentials`, `logout` | `startQrLogin`, `pollQrLogin`, `restore`, `searchTracks`, `searchPlaylists`, `playlistDetail`, `personalizedPlaylists`, `personalizedNewSongs`, `userPlaylists`, `dailyRecommendSongs`, `personalFm`, `toplists`, `recentSongs`, `userPlayRecord`, `likelist`, `likeTrack`, `albumDetail`, `artistTopSongs`, `lyrics`, `resolveStream`, `prepareStream`, `playbackStream`, `songContext`, `inbox`, `publicProfile`, `createPlaylist` |
| `QrChallenge` | `url` | — |

UniFFI 对象用 Kotlin `use` / `close()` 管理。`exportCredentials()` 返回可持久化的凭据，只存系统安全存储，不记录日志；`restore()` 会向上游验证。扫码轮询绕过固定版 SDK 的 `login_qr_check` 包装，用同一 SDK 请求同一端点：该包装会用响应头覆盖原始 `body.cookie`，导致没有 `Set-Cookie` 时无法回退。每日推荐无会话时抛 `BridgeException.LoginRequired`；试听、授权和过期状态以 `StreamResolution` 为准。

## 桌面解码与播放契约

- `load_url`、`seek_ms` 等待解码线程确认，Rust 在阻塞线程池中执行，完成后通过原生端口通知 Dart。加载并解出首包后为 `Ready`，显式 `play` 才出声。暂停保留队列，不重开设备。播完后 `seek_ms(0)` 再 `play()` 可重播。
- 每个引擎开一个固定 48 kHz、双声道 f32 设备。HTTP(S) 响应按需读取并写入自动清理的临时文件（每曲上限 1 GiB），已缓存部分可直接回读，跨过缓存的跳转需下载中间字节。无法提前确定总时长时 `duration_ms` 为 `None`。
- 普通解码线程执行 Symphonia 解包/解码和 miniaudio 声道混合/重采样；有界 `rtrb` 存放内联双声道块。每次切歌或 seek 更新代际。设备回调仅访问自有状态、原子量与队列；缺数据补零，不推进位置，音量在约 5 ms 内平滑过渡。最后一帧被消费后进入 `Ended`，后续解码失败则进入 `Failed(message)`。
- C 只持有不透明设备和转换器。每个设备只有一个回调线程能解引用 Rust renderer；设备销毁并等待回调停止后才释放 renderer。设备句柄没有运行期共享修改接口。

## miniaudio 来源

`crates/iey-audio/vendor/miniaudio.h` 原样来自 `https://github.com/mackron/miniaudio`，2026-11-30 核对官方 `master` 与标签 `0.11.26` 均为 `877ea4a7c2601c7b0f2a44e83dfac42e6470fea6`。SHA-256：`6b376c7fbb1352ba1e0e432ab66069b335ea9405e45cb6c30b97ef0f3c9c3e0e`。`cc` 静态编译 `ma_shim.c`，不需要分发独立 miniaudio 动态库。
