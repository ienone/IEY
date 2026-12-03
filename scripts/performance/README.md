# 无窗口性能回归

日常回归使用下列入口。桌面探针在独立 JVM 中强制 AWT headless 和 macOS UIElement，只创建离屏 Metal 画布。它直接驱动 Compose 场景，不切换应用、不发送系统键鼠事件，也不调用系统保持唤醒。Android 使用单独的无窗口临时模拟器。两种测试仍会使用 CPU 和 GPU，建议串行运行。

[查看本轮前后对照和逐次数据](results/README.md)

## macOS

在仓库根目录执行，使用与项目一致的 JDK 和 Gradle 环境。

```sh
python3 scripts/performance/desktop.py qa_artifacts/performance/current --runs 3
python3 scripts/performance/desktop.py qa_artifacts/performance/base --checkout /path/to/baseline --runs 3
python3 scripts/performance/report.py qa_artifacts/performance/{base,current}
```

每次启动读取目标版本的打包 JVM 参数，独立进程使用输出目录下的 home 和测试封面。每个目录对应一个版本，同目录重复运行会追加样本。严谨对比时用 `--runs 1` 交替运行。探针通过 Gradle 初始化脚本临时加入 desktopTest，不随应用打包。升级 Compose 后若内部场景字段变动，需同步检查探针。

- 画布为 2200 × 1480 像素，密度 2。使用本地曲库和 48 个封面地址。每次依次执行三轮首页与发现往返、播放器展开收起、首页滚动。
- 动画时钟每步推进 8.33 ms。UI 耗时包括重组、布局和绘制指令录制。总耗时还包括回放并等待 Metal 完成。帧间休眠不计入耗时。没有窗口合成、显示同步和网络等待。
- `first_ms` 从配置图片缓存前开始，到首帧 GPU 完成为止。JVM 启动、Metal 初始化和真实账号恢复在计时范围外。启动阶段的帧统计另算后续 90 帧。
- `first` 取首次进入发现或首次展开，`rest` 包含第一次返回和后续往返。每个进程按最近秩算 P95、最大值及超过 8.33、11.11、16.67、50 ms 的帧数，再跨进程取中位数。超预算数用于定位慢帧，屏幕实际呈现率需要设备帧时间线。
- `active_cpu_ms` 是三轮操作的进程 CPU 时间。暂停并等待动画结束后，再观察两秒重绘和 CPU 时间。RSS 单位为 KiB，峰值取 macOS time 的 peak memory footprint。CPU 时间仅作耗电线索。

## Android

选用空白、中文、可安装 preview 包的专用 AVD。脚本会启动只读、无窗口的临时实例，断开模拟器网络，结束后关闭该进程。默认端口 5584，可用 IEY_EMULATOR_PORT 指定其他空闲偶数端口。每组覆盖安装、执行 ART speed 编译，先启动一次定位搜索文字，再强制结束应用进程并测四次。

```sh
AVD=你的测试设备名 scripts/performance/android-headless.sh base.apk current.apk current.apk base.apk
```

系统首帧取 am start -W 的 TotalTime。首页可见时间取截图中搜索文字区域首次匹配稳定画面的时间，包含 ADB 和截图采样延迟。两秒后读取 TOTAL PSS。模拟器用于启动对照。骁龙 8 Gen 2 的高刷验收应在真机上按相同操作采集 FrameTimeline，分别检查 60、90、120 Hz 下的实际呈现间隔、连续丢帧和热稳定性。
