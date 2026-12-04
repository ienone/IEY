# 无窗口性能回归

日常回归使用下列入口。桌面探针在独立 JVM 中强制 AWT headless 和 macOS UIElement，只创建离屏 Metal 画布。它直接驱动 Compose 场景，不切换应用、不发送系统键鼠事件，也不调用系统保持唤醒。Android 使用单独的无窗口临时模拟器。两种测试仍会使用 CPU 和 GPU，建议串行运行。

[曲库、切页和手机加载](results/mobile-polish/README.md) · [播放器与 Android 真机对照](results/p0/README.md) · [上一轮无窗口对照](results/README.md)

## macOS

在仓库根目录执行，使用与项目一致的 JDK 和 Gradle 环境。

```sh
python3 scripts/performance/desktop.py qa_artifacts/performance/current --runs 3
python3 scripts/performance/desktop.py qa_artifacts/performance/base --checkout /path/to/baseline --runs 3
python3 scripts/performance/report.py qa_artifacts/performance/{base,current}
python3 scripts/performance/desktop.py /tmp/iey-artwork --artwork
python3 scripts/performance/desktop.py /tmp/iey-search --search
python3 scripts/performance/desktop.py /tmp/iey-artist --artist --runs 5
python3 scripts/performance/desktop.py /tmp/iey-selection --selection --runs 5
python3 scripts/performance/desktop.py /tmp/iey-lyrics --lyrics
python3 scripts/performance/desktop.py /tmp/iey-flow --lyrics --full-flow
python3 scripts/performance/desktop.py /tmp/iey-songs --new-songs 18
python3 scripts/performance/desktop.py /tmp/iey-queue --queue 10000 --cycles 2 --sample-memory
python3 scripts/performance/desktop.py /tmp/iey-drag --queue 10000 --drag --cycles 2 --sample-memory
python3 scripts/performance/desktop.py /tmp/iey-library --library 10000 --runs 1
python3 scripts/performance/desktop.py /tmp/iey-retina --runs 1 --pixels 3840 2100 --cycles 8 --sample-memory
# 复用上方 current 构建的 classpath。依次输出通知次数、保存耗时中位数、P95 和最大值（纳秒）。
java -Djava.awt.headless=true -cp "$(cat qa_artifacts/performance/current/classpath)" scripts/performance/AppearanceProbe.java
```

每次启动读取目标版本的打包 JVM 参数，独立进程使用输出目录下的 home 和测试封面。每个目录对应一个版本，同目录重复运行会追加样本。严谨对比时用 `--runs 1` 交替运行。探针通过 Gradle 初始化脚本临时加入 desktopTest，不随应用打包。升级 Compose 后若内部场景字段变动，需同步检查探针。

- 默认画布为 2200 × 1480 像素，密度 2。使用本地曲库和 48 个封面地址。默认执行三轮首页与发现往返、播放器展开收起、首页滚动。
- `--artist` 在 390 × 800 和 1280 × 850 的 Compose 场景切换歌手的歌曲与专辑列表。每类预载 100 或 10,000 条，逐帧检查目标内容。每个方向预热三次、测九次，输出中位毫秒数和 UI 线程分配字节。只比较同规模、同尺寸、同标签的结果。
- `--selection` 在已建立的顺序歌单中交替点播末尾两首。每个 JVM 分别输出 100 首和 10,000 首的单次耗时中位数（纳秒），并检查队列复用和循环顺序。只测播放器状态更新，排除界面绘制、音频和网络。旧版点歌接口的参数差异见探针注释。
- `--queue N` 打开 N 首歌的队列，每轮在前面三个位置之间往返移动 80 次，检查最终顺序。计时从修改队列到 Metal 完成，不含指针输入和磁盘保存。日志分别记录建立队列和连续移动时 UI 线程的累计分配量。
- `--queue N --drag` 点击编辑按钮，向第一首待播歌曲的把手发送触摸事件。每轮用 80 帧往返拖到第三个位置两次，每到端点核对歌曲顺序和拖动状态，松手后检查结束状态。报告的 queue 阶段只统计移动帧，进入编辑和松手回弹另记为 edit 和 release。直接改顺序与触摸拖动的移动次数不同，应分别比较新旧版本。
- `--queue N --cycle-panel` 在排序前反复关闭、打开队列，每次各采 90 帧并核对面板是否仍在界面树中。日志的 panel_ui_bytes 是这些轮次合计的 UI 线程分配。可以同时加 `--drag`。
- `--queue N --replay-region panel` 或 `left` 仅在移动阶段裁剪绘制回放，用于判断不同区域的开销。每种场景使用独立输出目录。裁剪仍会清空整张画布，队列区也包含其下方的内容。
- Metal CSV 中 ui_ms 截止到 Compose 录制完成，replay_ms 包含清屏和 Skia 回放，submit_wait_ms 包含提交命令与同步等待。各阶段的 P95 可能来自不同帧，总耗时请直接看 total_ms。
- 曲库探针同时校验跨队尾移动、分散位置的短距离移动和整队首尾移动。每批恢复原顺序，比较耗时前先核对校验值。
- `--artwork` 用内存 JPEG 替代网络传输，保留实际解码和缓存。预热后分别测四个域名轮换和固定域名，输出 96 次请求的取图次数、内存命中次数、缓存字节和总耗时。另用同一张 600 像素封面模拟从缩略图展开、调整窗口再收起，记录实际解码尺寸和缓存占用。
- `--search` 在桌面 JVM 上用三种视口测综合搜索结果的首次布局和软件绘制。每次更换关键词，预先填入同一批四类结果，跳过网络、输入等待和图片加载。每进程预热三次，随后九次取中位数，同时报告当前线程分配字节和挂载分区数。
- `--lyrics` 展开播放器，每轮跟随两句带逐字时间、译文和音译的歌词。每句 120 帧，每 200 ms 更新进度，逐句核对高亮位置。
- `--new-songs N` 打开含 N 首歌的推荐页，记录 120 帧和末帧语义树中的歌名数。线上请求 18 首，可另用 300 首测试长列表。
- `--library N` 在临时目录生成 N 首本地曲目，分别测 2 万次定位、200 次切歌并取下一首、200 次跨队尾调序、同一曲库重新点播、单独切歌、沿用队列切歌并预读、播放队列存盘再读回、按歌手排序。每项预热两次后取五次中位数。分配量按当前线程统计，跨线程存取按整个 JVM 统计。用相同规模核对两版校验和。
- 用 `--pixels` 指定实际像素尺寸，`--cycles` 调整同一进程的重复轮数。`--sample-memory` 在每轮结束后调用 macOS vmmap，把当前和峰值物理占用写入 gpu 日志。不同尺寸、轮数和采样模式请分目录记录。
- 动画时钟每步推进 8.33 ms。UI 耗时包括重组、布局和绘制指令录制。总耗时还包括回放并等待 Metal 完成。帧间休眠不计入耗时。没有窗口合成、显示同步和网络等待。
- `first_ms` 从配置图片缓存前开始，到首帧 GPU 完成为止。JVM 启动、Metal 初始化和真实账号恢复在计时范围外。启动阶段的帧统计另算后续 90 帧。
- `first` 取首次进入发现或首次展开，`rest` 包含第一次返回和后续往返。播放器的 `expand` 和 `collapse` 分别统计所有展开和收起。每个进程按最近秩算 P95、最大值及超过 8.33、11.11、16.67、50 ms 的帧数，再跨进程取中位数。超预算数用于定位慢帧，屏幕实际呈现率需要设备帧时间线。
- `active_cpu_ms` 是三轮操作的进程 CPU 时间。暂停并等待动画结束后，再观察两秒重绘和 CPU 时间。RSS 单位为 KiB，峰值取 macOS time 的 peak memory footprint。CPU 时间仅作耗电线索。

## Android

选用空白、中文、可安装 preview 包的专用 AVD。脚本会启动只读、无窗口的临时实例，断开模拟器网络，结束后关闭该进程。默认端口 5584，可用 IEY_EMULATOR_PORT 指定其他空闲偶数端口。每组覆盖安装、执行 ART speed 编译，先启动一次定位搜索文字，再强制结束应用进程并测四次。

```sh
AVD=你的测试设备名 scripts/performance/android-headless.sh base.apk current.apk current.apk base.apk
```

系统首帧取 am start -W 的 TotalTime。首页可见时间取截图中搜索文字区域首次匹配稳定画面的时间，包含 ADB 和截图采样延迟。两秒后读取 TOTAL PSS。模拟器用于启动对照。骁龙 8 Gen 2 的高刷验收应在真机上按相同操作采集 FrameTimeline，分别检查 60、90、120 Hz 下的实际呈现间隔、连续丢帧和热稳定性。

默认在预热时定位搜索文字，计时期间只通过 ADB 传输对应像素行。与旧记录对照时给 `android.py` 加 `--full-capture`，恢复整屏传输。两种方式使用相同像素和阈值，但采样延迟不同，只在同一种方式内比较版本。

Android 启动探针另记 `reported_draw_ms`，取当前 Activity 的系统 Fully drawn 事件，缺失时显示 `-`。应用在首个 Compose 界面就绪时报告。恢复账号时这个界面可能是可操作的恢复页。截图指标还包含系统启动动画、取样间隔和 ADB 传输，两者不能直接相减推算渲染耗时。

## Android 真机与业务 Baseline Profile

使用已授权的专用测试机，保持解锁。以下操作会覆盖同包名、同签名的安装，反复停止并启动 IEY。测试期间停在首页，确认底部有迷你播放器。将 Android SDK 的 platform-tools 加入 PATH，设置 SERIAL 为 adb devices 中的设备编号。

### 采集业务路径

在 app 目录构建 arm64 测试包。profile 保留原始方法名，preview 和 release 均启用 R8。独立测试 APK 用真实 HARDWARE 位图调用应用取色代码，检查颜色和原图所有权，并验证跨域名复用封面时，取色请求仍能得到可读位图。

```sh
./gradlew -PieyAndroidAbis=arm64-v8a :composeApp:assembleProfile :composeApp:assembleProfileAndroidTest
adb -s "$SERIAL" install -r composeApp/build/outputs/apk/profile/composeApp-profile.apk
adb -s "$SERIAL" install -r composeApp/build/outputs/apk/androidTest/profile/composeApp-profile-androidTest.apk
adb -s "$SERIAL" shell am instrument -w studio.iey.test/studio.iey.HardwarePaletteTest
```

确认输出 result=passed。回到仓库根目录，运行下面的真机流程，覆盖启动、发现、首页和播放器。使用 ART 导出的实际执行路径更新规则。脚本只保留 IEY 类和方法，合并标志并去除依赖具体 DEX 的内联缓存。依赖自身的 Profile 继续由 AGP 合并。

```sh
adb -s "$SERIAL" shell am broadcast -a androidx.profileinstaller.action.SAVE_PROFILE -n studio.iey/androidx.profileinstaller.ProfileInstallReceiver
sleep 2
adb -s "$SERIAL" shell pm dump-profiles --dump-classes-and-methods studio.iey
adb -s "$SERIAL" pull /data/misc/profman/studio.iey-primary.prof.txt /tmp/iey-art.txt
python3 scripts/performance/profile.py /tmp/iey-art.txt
(cd app && ./gradlew -PieyAndroidAbis=arm64-v8a :composeApp:assemblePreview :composeApp:assembleRelease)
adb -s "$SERIAL" install -r app/composeApp/build/outputs/apk/preview/composeApp-preview.apk
adb -s "$SERIAL" shell dumpsys package studio.iey | grep -A5 'Dexopt state'
```

### 真机流程

以下坐标来自 1440 × 3200 测试机。其他分辨率、字体或布局需重新确认。省略 --points 时尝试读取无障碍节点。--screenshots 可选，会将整屏截图保存在本地输出目录。Perfetto 原始文件也留在本地，仅分享按 IEY 窗口汇总的数据。

```sh
python3 scripts/performance/device.py "$SERIAL" /tmp/iey-start --startup-only --runs 5 --search 1440 237 259 260 90
python3 scripts/performance/device.py "$SERIAL" /tmp/iey-frames --runs 3 --trace --points '548,3140 202,3140 490,2840 120,281'
python3 scripts/performance/timeline.py /path/to/trace_processor /tmp/iey-frames
python3 scripts/performance/device.py "$SERIAL" /tmp/iey-panels --queue-panel --runs 4
```

`--queue-panel` 从已暂停的播放页开始，要求工具栏能直接看到“待播队列”。按无障碍标签依次打开和关闭，每次触摸前重置 gfxinfo，保存原始帧记录。模拟器的 DisplayPresentTime 可能为空，因此此模式单独报告 Flags 为零的帧从 FrameStartTime 到 SyncQueued 的 UI 线程耗时。

启动测量包含系统首帧和首页搜索文字出现时间。后者使用真实屏幕采样，允许系统窗口轻微平移，包含截图与 ADB 延迟。先采集已显示的搜索文字作为参照，再逐轮结束进程并启动。保留应用数据和系统正常编译状态。记录安装方式和 Dexopt 状态，不执行 ART speed 全量编译。

帧测量同时记录 gfxinfo 的 DisplayPresentTime 和 SurfaceFlinger FrameTimeline。静止期间应用可以停止提交帧，因此最长呈现间隔需结合时间线判断。使用 Perfetto 官方 trace_processor 的 query 子命令汇总 MainActivity 图层的 present_type 和 jank_type。
