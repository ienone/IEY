@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package studio.iey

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
    fun songRowDrawsOnlyOneArtworkTint() {
        val player = PlayerState()
        val song = kotlinx.coroutines.runBlocking { LocalIeyRepository.dailySongs() }.last()
        for (grouped in listOf(false, true)) {
            val scene = ImageComposeScene(600, 80, coroutineContext = Dispatchers.Unconfined) {
                MaterialTheme {
                    HoverHost(player) {
                        val row: @Composable () -> Unit = {
                            TrackRow(song, player, IeyDensityTokens.at(840.dp), listOf(song), "test", true, true)
                        }
                        if (grouped) HoverRowGroup(row) else row()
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
                val expected = player.artworkPalette(song.sleeve).c0.copy(alpha = if (grouped) .15f else .12f)
                    .compositeOver(base).toArgb()
                for (shift in listOf(0, 8, 16)) {
                    val difference = (actual shr shift and 255) - (expected shr shift and 255)
                    assertTrue(kotlin.math.abs(difference) <= 2, "grouped=$grouped actual=${actual.toUInt().toString(16)} expected=${expected.toUInt().toString(16)}")
                }
            } finally { scene.close() }
        }
    }

    @Test
    fun listHighlightCanReverseBetweenTwoRows() {
        val player = PlayerState()
        val scene = ImageComposeScene(160, 180, coroutineContext = Dispatchers.Unconfined) {
            HoverHost(player) {
                HoverRowGroup {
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
            val midway = highlightCenter()
            assertTrue(midway in 30.0..115.0, "向下移动到 $midway")
            move(25f)
            val reversed = highlightCenter()
            assertTrue(reversed in 30.0..120.0, "折返由 $reversed 开始")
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
    fun tooltipStaysAcrossTheGapAndMovesFromItsCurrentPosition() {
        val player = PlayerState()
        val scene = ImageComposeScene(300, 150, coroutineContext = Dispatchers.Unconfined) {
            MaterialTheme(colorScheme = lightColorScheme(inverseSurface = Color.Magenta)) {
                HoverHost(player) {
                    Box(Modifier.fillMaxSize().background(Color.White).padding(start = 20.dp, top = 65.dp)) {
                        HintStrip {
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
        var time = 0L
        fun render(ms: Long = 16) {
            time += ms * 1_000_000
            scene.render(time).close()
        }
        fun move(x: Float, y: Float = 85f) {
            scene.sendPointerEvent(PointerEventType.Move, Offset(x, y), type = PointerType.Mouse)
            render()
        }
        fun bubbleX(): Int? = scene.render(time).use { frame ->
            frame.encodeToData()!!.use { data ->
                val image = ImageIO.read(ByteArrayInputStream(data.bytes))
                (0 until image.width).firstOrNull { x ->
                    (0 until 65).any { y -> image.getRGB(x, y) == 0xffff00ff.toInt() }
                }
            }
        }
        try {
            render()
            move(52f)
            assertNull(bubbleX())
            Thread.sleep(240)
            repeat(3) { render() }
            val first = assertNotNull(bubbleX())
            move(90f)
            Thread.sleep(200)
            render()
            assertEquals(first, bubbleX())
            move(126f)
            render(75)
            val mid = assertNotNull(bubbleX())
            render(240)
            val end = assertNotNull(bubbleX())
            assertTrue(first < mid && mid < end, "气泡位置 $first → $mid → $end")
            move(230f, 120f)
            Thread.sleep(150)
            repeat(2) { render() }
            assertNull(bubbleX())
        } finally {
            scene.close()
        }
    }
}
