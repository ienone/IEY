@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class, androidx.compose.runtime.tooling.ComposeToolingApi::class)
package studio.iey

import androidx.compose.runtime.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.navigationevent.compose.*
import studio.iey.feature.LocalRemoteArtwork
import studio.iey.data.*
import studio.iey.navigation.*
import java.io.File
import org.jetbrains.skia.*
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.graphics.asComposeCanvas
import androidx.compose.ui.unit.Density
import java.awt.EventQueue
import java.util.concurrent.Executor
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import com.sun.jna.NativeLibrary
import com.sun.jna.Pointer

private fun SemanticsNode.tree(): Sequence<SemanticsNode> = sequence { yield(this@tree); children.forEach { yieldAll(it.tree()) } }

private val queueSize = Integer.getInteger("iey.queueSize", 0)
private val catalogSize = Integer.getInteger("iey.newSongs", 0)

private val followLyrics = java.lang.Boolean.getBoolean("iey.followLyrics")

private object Covers : IeyRepository by LocalIeyRepository {
    private val directory = File(System.getProperty("user.home"), "iey-probe-covers")
    fun prepare() {
        directory.mkdirs()
        val names = listOf("thoughtless", "reappear", "divider", "cylinders", "neptuneflux", "dtv")
        repeat(48) { i ->
            val file = directory.resolve("$i.jpg")
            checkNotNull(javaClass.getResourceAsStream("/covers/${names[i % names.size]}.jpg")).use {
                file.writeBytes(it.readBytes())
            }
        }
    }
    fun url(id: ULong) = directory.resolve("${id % 48u}.jpg").toPath().toUri().toString()
    fun track(t: TrackSummary) = t.copy(coverUrl = url(t.id))
    fun list(p: PlaylistSummary) = p.copy(coverUrl = url(p.id))
    override suspend fun dailySongs() = LocalIeyRepository.dailySongs().map(::track)
    override suspend fun newSongs(): List<TrackSummary> {
        val songs = LocalIeyRepository.newSongs()
        if (catalogSize == 0) return songs.map(::track)
        return List(catalogSize) { track(songs[it % songs.size].copy(id = 100_000uL + it.toULong(), name = "Probe $it")) }
    }
    override suspend fun lyrics(id: ULong): LyricDocument {
        if (!followLyrics) return LocalIeyRepository.lyrics(id)
        return LyricDocument(List(120) { index ->
            val start = index * 1000L
            val words = listOf("夕暮れ", "の", "街を", "歩く").mapIndexed { i, text ->
                WordTiming(start + i * 250L, 250L, text)
            }
            LyricLine(start, 1000L, words.joinToString("") { it.text }, words,
                "走在黄昏的街道上", "yu u gu re no ma chi wo a ru ku")
        })
    }
    override suspend fun personalFm() = LocalIeyRepository.personalFm().map(::track)
    override suspend fun recentSongs() = LocalIeyRepository.recentSongs().map(::track)
    override suspend fun personalizedPlaylists(limit: Int) = LocalIeyRepository.personalizedPlaylists(limit).map(::list)
    override suspend fun userPlaylists() = LocalIeyRepository.userPlaylists().map(::list)
    override suspend fun chartCatalog() = LocalIeyRepository.chartCatalog().map(::list)
    override suspend fun playlistDetail(id: ULong, offset: Int, limit: Int): PlaylistDetail {
        val page = LocalIeyRepository.playlistDetail(id, offset, limit)
        return page.copy(summary = list(page.summary), coverUrl = url(id), tracks = page.tracks.map(::track))
    }
}

private fun metal(): DirectContext {
    val metal = NativeLibrary.getInstance("/System/Library/Frameworks/Metal.framework/Metal")
    val objc = NativeLibrary.getInstance("objc")
    val device = checkNotNull(metal.getFunction("MTLCreateSystemDefaultDevice").invokePointer(emptyArray()))
    val selector = objc.getFunction("sel_registerName").invokePointer(arrayOf("newCommandQueue"))
    val queue = checkNotNull(objc.getFunction("objc_msgSend").invokePointer(arrayOf(device, selector)))
    return DirectContext.makeMetal(Pointer.nativeValue(device), Pointer.nativeValue(queue)).apply {
        // This direct Metal context bypasses Skiko's window configuration.
        val limit = System.getProperty("skiko.gpu.resourceCacheLimit", "48M")
        resourceCacheLimit = limit.removeSuffix("M").toLong() * if (limit.endsWith("M")) 1024L * 1024 else 1L
    }
}

fun main(args: Array<String>) {
    check(java.awt.GraphicsEnvironment.isHeadless())
    // Compose also delivers delayed layout callbacks on the AWT event queue, even
    // headless. Drive frames there and yield between them so callbacks cannot race layout.
    Thread.setDefaultUncaughtExceptionHandler { _, error ->
        error.printStackTrace()
        kotlin.system.exitProcess(1)
    }
    val ui = Executor(EventQueue::invokeLater).asCoroutineDispatcher()
    runBlocking(ui) { measure(File(args.single()), ui) }
    kotlin.system.exitProcess(0)
}

private suspend fun measure(output: File, dispatcher: kotlinx.coroutines.CoroutineDispatcher) {
    Covers.prepare()
    val gpu = metal()
    val w = Integer.getInteger("iey.width", 2200)
    val h = Integer.getInteger("iey.height", 1480)
    val cycles = Integer.getInteger("iey.cycles", 3)
    println("pixels=${w}x$h cycles=$cycles")
    val surface = Surface.makeRenderTarget(gpu, false, ImageInfo.makeN32Premul(w, h))
    val recorder = PictureRecorder()
    val bean = java.lang.management.ManagementFactory.getOperatingSystemMXBean() as com.sun.management.OperatingSystemMXBean
    val start = System.nanoTime()
    studio.iey.feature.configureArtworkCache()
    val state = PlayerState(repository = Covers)
    if (java.lang.Boolean.getBoolean("iey.fullFlow")) state.style = studio.iey.theme.BackgroundStyle.FullAmbientFlow
    println("background=${state.style}")
    val view = ImageComposeScene(w, h, Density(2f), coroutineContext = dispatcher) {
        val nav = rememberNavigationEventDispatcherOwner(parent = null)
        CompositionLocalProvider(LocalRemoteArtwork provides true, LocalNavigationEventDispatcherOwner provides nav) {
            IeyApp(state, runClock = false)
        }
    }

    // ImageComposeScene.render() targets a CPU bitmap. Access the underlying scene so we
    // can record UI work separately and replay it on Metal without a window or readback.
    fun field(name: String) = view.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(view)
    val scene = field("scene") as androidx.compose.ui.scene.ComposeScene
    val clock = field("frameRecomposer") as androidx.compose.ui.platform.FrameRecomposer
    val lines = mutableListOf("phase,step,frame,ui_ms,total_ms,replay_ms,submit_wait_ms")
    var replayClip: Rect? = null
    var ns = 0L
    fun frame(phase: String, step: Int, i: Int, edit: () -> Unit = {}) {
        ns += 8_333_333L
        val begin = System.nanoTime()
        edit()
        clock.performFrame(ns)
        scene.measureAndLayout()
        val canvas = recorder.beginRecording(Rect.makeWH(w.toFloat(), h.toFloat()))
        scene.draw(canvas.asComposeCanvas())
        recorder.finishRecordingAsPicture().use {
            val ui = System.nanoTime()
            surface.canvas.clear(0)
            val clip = replayClip.takeIf { phase == "queue" }
            if (clip != null) {
                surface.canvas.save()
                surface.canvas.clipRect(clip)
            }
            surface.canvas.drawPicture(it)
            if (clip != null) surface.canvas.restore()
            val replay = System.nanoTime()
            gpu.flushAndSubmit(surface, true)
            val end = System.nanoTime()
            lines.add("$phase,$step,$i,${(ui - begin) / 1e6},${(end - begin) / 1e6},${(replay - ui) / 1e6},${(end - replay) / 1e6}")
        }
    }

    fun node(tag: String) = view.semanticsOwners.asSequence()
        .flatMap { it.unmergedRootSemanticsNode.tree() }
        .first { it.config.getOrNull(SemanticsProperties.TestTag) == tag }

    suspend fun sample(phase: String, step: Int, count: Int, gap: Long = 6, first: Int = 0) {
        repeat(count) {
            frame(phase, step, first + it)
            delay(gap)
        }
    }

    frame("startup", 0, 0)
    println("first_ms=" + (System.nanoTime() - start) / 1e6)
    sample("startup", 0, 90, gap = 9, first = 1)
    check(node("home-scroll").boundsInRoot.width > 0)
    checkNotNull(state.track)
    println("covers=" + coil3.SingletonImageLoader.get(coil3.PlatformContext.INSTANCE).memoryCache!!.size)
    val cpu = bean.processCpuTime
    if (catalogSize > 0) {
        state.open("new")
        sample("catalog", 0, 120)
        check(state.newSongs.size == catalogSize)
        val titles = view.semanticsOwners.asSequence().flatMap { it.unmergedRootSemanticsNode.tree() }
            .flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() }
            .count { it.text.startsWith("Probe ") }
        check(titles > 0)
        println("mounted_titles=$titles")
    }
    if (queueSize > 0) {
        val seed = checkNotNull(state.track)
        val songs = List(queueSize) { if (it == 0) seed else seed.copy(id = 100_000uL + it.toULong(), name = "Queue $it") }
        val allocations = java.lang.management.ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        val before = allocations.currentThreadAllocatedBytes
        state.play(songs.first(), songs, "device")
        println("install_bytes=" + (allocations.currentThreadAllocatedBytes - before))
        state.syncPlayback(0, false)
        state.queue = true
        sample("open_queue", 0, 90)
        check(node("queue-list").boundsInRoot.height > 0)
        if (java.lang.Boolean.getBoolean("iey.cyclePanel")) {
            var allocated = 0L
            repeat(cycles) { cycle ->
                for (open in listOf(false, true)) {
                    val beforePanel = allocations.currentThreadAllocatedBytes
                    state.queue = open
                    sample(if (open) "reopen" else "dismiss", cycle, 90)
                    allocated += allocations.currentThreadAllocatedBytes - beforePanel
                    val mounted = view.semanticsOwners.any { owner ->
                        owner.unmergedRootSemanticsNode.tree().any {
                            it.config.getOrNull(SemanticsProperties.TestTag) == "queue-panel"
                        }
                    }
                    check(mounted == open)
                }
            }
            println("panel_ui_bytes=$allocated")
        }
        val drag = java.lang.Boolean.getBoolean("iey.dragQueue")
        if (drag) {
            val edit = node("queue-panel").tree().first { n ->
                "编辑待播队列" in n.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
            }.boundsInRoot.center
            view.sendPointerEvent(PointerEventType.Press, edit, type = PointerType.Touch)
            view.sendPointerEvent(PointerEventType.Release, edit, type = PointerType.Touch)
            sample("edit", 0, 60)
        }
        // Diagnostic only. Clipped replay changes the workload, never use it as a full-frame result.
        val panel = node("queue-panel").boundsInRoot
        replayClip = when (val region = System.getProperty("iey.replayRegion", "full")) {
            "full" -> null
            "panel" -> Rect.makeLTRB(panel.left, panel.top, panel.right, panel.bottom)
            "left" -> Rect.makeLTRB(0f, 0f, panel.left, h.toFloat())
            else -> error("Unknown replay region $region")
        }
        println("queue_panel=$panel replay_clip=$replayClip")
        var bytes = 0L
        repeat(cycles) { cycle ->
            val start = if (drag) node("queue-handle-${songs[1].id}").boundsInRoot.center else null
            val end = if (drag) node("queue-handle-${songs[3].id}").boundsInRoot.center else null
            if (start != null) view.sendPointerEvent(PointerEventType.Press, start, type = PointerType.Touch)
            val startBytes = allocations.currentThreadAllocatedBytes
            repeat(80) { i ->
                frame("queue", cycle, i) {
                    if (start != null && end != null) {
                        val fraction = (20 - kotlin.math.abs((i + 1) % 40 - 20)) / 20f
                        view.sendPointerEvent(PointerEventType.Move, start + (end - start) * fraction, type = PointerType.Touch)
                    } else if (i % 2 == 0) state.moveQueuedSong(0, 2) else state.moveQueuedSong(2, 0)
                }
                if (drag && i % 20 == 19) {
                    check(state.draggingQueue && state.nextInQueue[if (i % 40 == 19) 2 else 0] == songs[1])
                }
                delay(6)
            }
            bytes += allocations.currentThreadAllocatedBytes - startBytes
            if (start != null) {
                view.sendPointerEvent(PointerEventType.Release, start, type = PointerType.Touch)
                sample("release", cycle, 60)
                check(!state.draggingQueue)
            }
        }
        println("queue_ui_bytes=$bytes")
        check(state.upcoming == songs)
        check(node("queued-${songs[1].id}").boundsInRoot.height > 0)
    }
    if (followLyrics) {
        state.expansionTarget = 1f
        sample("expand", 0, 96)
        repeat(cycles * 2) { line ->
            repeat(120) { i ->
                if (i % 24 == 0) state.syncPlayback(line * 1000L + i * 1000L / 120, true)
                frame("lyrics", line, i)
                delay(6)
            }
            check(node("lyric-line-$line").config[SemanticsProperties.Selected])
        }
    }
    repeat(if (catalogSize > 0 || queueSize > 0 || followLyrics) 0 else cycles) { cycle ->
        for (step in 0..1) {
            state.selectTab(if (step == 0) Tab.Discover else Tab.Home)
            sample("tab", cycle * 2 + step, 60)
        }
        for (step in 0..1) {
            state.expansionTarget = if (step == 0) 1f else 0f
            sample("player", cycle * 2 + step, 72)
        }
        val scroll = node("home-scroll").config[SemanticsActions.ScrollBy].action!!
        check(scroll(0f, if (cycle % 2 == 0) 440f else -440f))
        sample("scroll", cycle, 60)
        if (java.lang.Boolean.getBoolean("iey.sampleMemory")) {
            val process = ProcessBuilder("/usr/bin/vmmap", "-summary", ProcessHandle.current().pid().toString())
                .redirectErrorStream(true).start()
            val footprint = process.inputStream.bufferedReader().useLines { lines ->
                lines.filter { it.trimStart().startsWith("Physical footprint") }.joinToString(" ") { it.trim() }
            }
            check(process.waitFor() == 0 && footprint.isNotEmpty()) { "Cannot read the probe's physical footprint" }
            println("cycle=${cycle + 1} $footprint")
        }
    }
    println("active_cpu_ms=" + (bean.processCpuTime - cpu) / 1e6)
    state.syncPlayback(0, false)
    sample("settle", 0, 90, gap = 9)
    val idle = bean.processCpuTime
    val until = System.nanoTime() + 2_000_000_000L
    var draws = 0
    while (System.nanoTime() < until) {
        if (view.hasInvalidations()) frame("idle", 0, draws++)
        delay(16)
    }
    println("idle_draws=$draws")
    println("idle_cpu_ms=" + (bean.processCpuTime - idle) / 1e6)
    val ps = ProcessBuilder("ps", "-o", "rss=", "-p", ProcessHandle.current().pid().toString()).start()
    println("rss=" + ps.inputStream.bufferedReader().use { it.readText().trim() })
    output.writeText(lines.joinToString("\n") + "\n")
    view.close()
    recorder.close()
    surface.close()
    gpu.close()
}
