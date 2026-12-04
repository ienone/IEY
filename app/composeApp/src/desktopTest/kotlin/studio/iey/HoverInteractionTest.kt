@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package studio.iey

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.dp
import java.io.ByteArrayInputStream
import javax.imageio.ImageIO
import kotlin.test.*
import kotlinx.coroutines.Dispatchers
import studio.iey.feature.*
import studio.iey.data.LocalIeyRepository
import studio.iey.navigation.PlayerState
import studio.iey.theme.IeyDensityTokens

class HoverInteractionTest {
    @Test
    fun touchScrollSkipsSamplingAndTapReusesTheDisplayedCover() {
        val player = PlayerState()
        val url = checkNotNull(javaClass.getResource("/covers/divider.jpg")).toURI().toString()
        val sleeve = Sleeve(901u, url)
        val reads = java.util.concurrent.atomic.AtomicInteger()
        var clicks = 0
        var loaded = false
        val scroll = ScrollState(0)
        val scene = ImageComposeScene(180, 180, coroutineContext = Dispatchers.Unconfined) {
            CompositionLocalProvider(LocalListSampler provides {
                reads.incrementAndGet()
                androidx.compose.ui.graphics.painter.ColorPainter(Color.Red)
            }) {
                HoverHost(player) {
                    Column(Modifier.verticalScroll(scroll)) {
                        Box(Modifier.fillMaxWidth().height(240.dp).background(Color.White).artClickable(sleeve) { clicks++ }) {
                            Artwork(sleeve, Modifier.size(40.dp), listTint = true, onAspectRatio = { loaded = true })
                        }
                    }
                }
            }
        }
        var time = 0L
        fun draw() { time += 16_666_667; scene.render(time).close() }
        fun until(condition: () -> Boolean) {
            repeat(300) {
                draw()
                if (condition()) return
                Thread.sleep(10)
            }
            fail("Timed out waiting for artwork")
        }
        fun touch(type: PointerEventType, y: Float) {
            scene.sendPointerEvent(type, Offset(90f, y), type = PointerType.Touch)
            draw()
        }
        try {
            until { loaded }
            assertEquals(0, reads.get())
            touch(PointerEventType.Press, 130f)
            touch(PointerEventType.Move, 50f)
            touch(PointerEventType.Release, 50f)
            repeat(12) { draw() }
            assertEquals(0, reads.get())
            assertNull(player.trackPalette(sleeve))
            assertTrue(scroll.value > 0)
            assertEquals(0, clicks)
            touch(PointerEventType.Press, 90f)
            touch(PointerEventType.Release, 90f)
            until { player.trackPalette(sleeve) != null }
            assertEquals(1, clicks)
            touch(PointerEventType.Press, 90f)
            touch(PointerEventType.Release, 90f)
            // Material ripple also uses a real-time minimum press duration.
            until {
                scene.render(time).use { frame ->
                    frame.encodeToData()!!.use { data ->
                        ImageIO.read(ByteArrayInputStream(data.bytes)).getRGB(90, 90) == Color.White.toArgb()
                    }
                }
            }
            assertEquals(1, reads.get())
        } finally { scene.close() }
    }

    @Test
    fun externalPointerHighlightsOnlyTheCurrentRow() {
        val player = PlayerState()
        val first = Sleeve(1u, null)
        val second = Sleeve(2u, null)
        var requested = emptyList<Sleeve>()
        val scene = ImageComposeScene(140, 120, coroutineContext = Dispatchers.Unconfined) {
            HoverHost(player) {
                val pending = listOf(first, second).filter { needsListSample(it) }
                SideEffect { requested = pending }
                Column(Modifier.background(Color.White)) {
                    for (sleeve in listOf(first, second)) {
                        Spacer(Modifier.size(140.dp, 60.dp).artClickable(sleeve) {})
                    }
                }
            }
        }
        var time = 0L
        fun draw(ms: Long = 16) { time += ms * 1_000_000; scene.render(time).close() }
        fun pixel(y: Int) = scene.render(time).use { frame ->
            frame.encodeToData()!!.use { ImageIO.read(ByteArrayInputStream(it.bytes)).getRGB(70, y) }
        }
        try {
            draw()
            assertTrue(requested.isEmpty())
            scene.sendPointerEvent(PointerEventType.Move, Offset(70f, 30f), type = PointerType.Mouse)
            repeat(4) { draw() }
            assertEquals(listOf(first), requested)
            draw(120)
            val start = pixel(30)
            scene.sendPointerEvent(PointerEventType.Move, Offset(70f, 90f), type = PointerType.Mouse)
            repeat(3) { draw() }
            draw(45)
            val middle = pixel(61)
            assertEquals(listOf(second), requested)
            draw(200)
            val end = pixel(90)
            assertNotEquals(Color.White.toArgb(), middle)
            assertEquals(start, end)
            assertEquals(Color.White.toArgb(), pixel(30))
        } finally { scene.close() }
    }

    @Test
    fun songRowDrawsOneStableStateLayer() {
        val player = PlayerState()
        val song = kotlinx.coroutines.runBlocking { LocalIeyRepository.dailySongs() }.last()
        val scene = ImageComposeScene(600, 80, coroutineContext = Dispatchers.Unconfined) {
            MaterialTheme {
                HoverHost(player) {
                    TrackRow(0, player, IeyDensityTokens.at(840.dp), listOf(song), "test")
                }
            }
        }
        var time = 0L
        fun sample(): Int {
            repeat(12) { time += 16_666_667; scene.render(time).close() }
            return scene.render(time).use { frame ->
                frame.encodeToData()!!.use { ImageIO.read(ByteArrayInputStream(it.bytes)).getRGB(310, 8) }
            }
        }
        try {
            val base = Color(sample())
            scene.sendPointerEvent(PointerEventType.Move, Offset(310f, 25f), type = PointerType.Mouse)
            val actual = sample()
            val expected = androidx.compose.material3.lightColorScheme().onSurface.copy(alpha = .08f)
                .compositeOver(base).toArgb()
            for (shift in listOf(0, 8, 16)) {
                val difference = (actual shr shift and 255) - (expected shr shift and 255)
                assertTrue(kotlin.math.abs(difference) <= 2, "actual=${actual.toUInt().toString(16)} expected=${expected.toUInt().toString(16)}")
            }
        } finally { scene.close() }
    }

    @Test
    fun skippingRowsNeverHighlightsTheIntermediateRow() {
        val player = PlayerState()
        val scene = ImageComposeScene(160, 180, coroutineContext = Dispatchers.Unconfined) {
            HoverHost(player) {
                Box {
                    Column(Modifier.background(Color.White)) {
                        for (id in 1..3) {
                            Spacer(Modifier.size(120.dp, 50.dp).artHover(Sleeve(id.toULong(), null)))
                        }
                    }
                }
            }
        }
        var time = 0L
        fun advance(ms: Int) {
            time += ms * 1_000_000L
            scene.render(time).close()
        }
        fun move(y: Float) {
            scene.sendPointerEvent(PointerEventType.Move, Offset(60f, y), type = PointerType.Mouse)
            advance(16)
        }
        fun highlightCenter() = scene.render(time).use { frame ->
            frame.encodeToData()!!.use { data ->
                val image = ImageIO.read(ByteArrayInputStream(data.bytes))
                (0 until 150).filter { y -> image.getRGB(60, y) != Color.White.toArgb() }.average()
            }
        }
        try {
            advance(16)
            move(25f)
            repeat(3) { advance(16) }
            assertTrue(highlightCenter() in 23.0..26.0)
            move(125f)
            advance(65)
            advance(100)
            val midway = highlightCenter()
            assertTrue(midway in 123.0..126.0)
            move(25f)
            advance(16)
            advance(100)
            val reversed = highlightCenter()
            assertTrue(reversed in 23.0..26.0)
            advance(200)
            assertTrue(highlightCenter() in 23.0..26.0)
        } finally { scene.close() }
    }

    @Test
    fun maskedCardOnlyRespondsInsideItsRoundedVisibleSlice() {
        val player = PlayerState()
        var clicks = 0
        val scene = ImageComposeScene(140, 64, coroutineContext = Dispatchers.Unconfined) {
            HoverHost(player) {
                Box(Modifier.fillMaxSize().background(Color.White)) {
                    Spacer(Modifier.size(120.dp, 52.dp).visibleCarouselItem { Rect(70f, 0f, 120f, 52f) }
                        .clip(RoundedCornerShape(14.dp)).artClickable(Sleeve(1u, null)) { clicks++ })
                }
            }
        }
        var time = 0L
        fun draw() { time += 90_000_000L; scene.render(time).close() }
        fun press(x: Float) {
            val point = Offset(x, 26f)
            scene.sendPointerEvent(PointerEventType.Press, point)
            scene.sendPointerEvent(PointerEventType.Release, point)
            draw()
        }
        try {
            draw()
            scene.sendPointerEvent(PointerEventType.Move, Offset(95f, 26f), type = PointerType.Mouse)
            repeat(5) { draw() }
            scene.render(time).use { frame ->
                frame.encodeToData()!!.use { data ->
                    val image = ImageIO.read(ByteArrayInputStream(data.bytes))
                    assertNotEquals(Color.White.toArgb(), image.getRGB(95, 26))
                    assertEquals(Color.White.toArgb(), image.getRGB(69, 26))
                    assertEquals(Color.White.toArgb(), image.getRGB(71, 1))
                }
            }
            press(30f)
            assertEquals(0, clicks)
            press(95f)
            assertEquals(1, clicks)
        } finally { scene.close() }
    }

    @Test
    fun tooltipWaitsAgainAfterCrossingTheGap() {
        val player = PlayerState()
        val scene = ImageComposeScene(300, 150, coroutineContext = Dispatchers.Unconfined) {
            MaterialTheme {
                HoverHost(player) {
                    Box(Modifier.fillMaxSize().background(Color.White).padding(start = 20.dp, top = 65.dp)) {
                        Box {
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                for (label in listOf("上一首", "下一首")) {
                                    ControlHint(label) { Spacer(Modifier.size(64.dp, 48.dp).background(Color.Gray)) }
                                }
                            }
                        }
                    }
                }
            }
        }
        fun render() = scene.render(System.nanoTime()).close()
        fun move(x: Float) {
            scene.sendPointerEvent(PointerEventType.Move, Offset(x, 85f), type = PointerType.Mouse)
            render()
        }
        fun hints() = scene.semanticsOwners.flatMap { it.unmergedRootSemanticsNode.subtree() }
            .filter { it.config.getOrNull(SemanticsProperties.Text) != null }

        fun awaitHint(label: String): Float {
            val deadline = System.nanoTime() + 3_000_000_000L
            while (System.nanoTime() < deadline) {
                render()
                val hint = hints().singleOrNull()
                if (hint != null && hint.boundsInWindow.width > 0f) {
                    assertEquals(label, hint.config[SemanticsProperties.Text].single().text)
                    return hint.boundsInWindow.center.x
                }
                Thread.sleep(10)
            }
            fail("未显示悬停提示 $label")
        }

        try {
            render()
            move(52f)
            assertTrue(hints().isEmpty())
            val first = awaitHint("上一首")
            move(90f)
            render()
            assertTrue(hints().isEmpty())
            move(126f)
            // Pump real frames during the early part of the new hover delay.
            val early = System.nanoTime() + 75_000_000L
            do {
                render()
                assertTrue(hints().isEmpty())
                Thread.sleep(10)
            } while (System.nanoTime() < early)
            assertTrue(first < awaitHint("下一首"))
            move(230f)
            render()
            assertTrue(hints().isEmpty())
        } finally {
            scene.close()
        }
    }
}
