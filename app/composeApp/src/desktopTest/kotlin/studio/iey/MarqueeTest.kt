@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)

package studio.iey

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.runtime.*
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.unit.dp
import javax.imageio.ImageIO
import kotlin.test.*
import kotlinx.coroutines.Dispatchers
import studio.iey.feature.*
import studio.iey.theme.*
import studio.iey.navigation.PlayerState

class MarqueeTest {
    private val title = "很长的歌单名称 Live Version 2026"

    private class Frames(content: @Composable () -> Unit) : AutoCloseable {
        val scene = ImageComposeScene(144, 96, coroutineContext = Dispatchers.Unconfined, content = content)
        private var ms = 0L
        fun advance(delta: Int): List<Int> {
            ms += delta
            val image = scene.render(ms * 1_000_000).use { frame ->
                ImageIO.read(frame.encodeToData()!!.use { it.bytes }.inputStream())
            }
            return listOf(0, 48).map { y -> image.getRGB(0, y, 144, 48, null, 0, 144).contentHashCode() }
        }
        fun settle(): List<Int> {
            repeat(6) { advance(32) }
            return advance(32)
        }
        override fun close() = scene.close()
    }

    @Test fun collapsedPlaylistToolbarScrollsOnlyAfterSettling() {
        val list = LazyListState(2)
        val player = PlayerState()
        Frames {
            CompositionLocalProvider(LocalMobileUi provides true, LocalToolbarNavigation provides true) {
                CollectionFrame(player, IeyDensityTokens.at(144.dp), list, null, title) {
                    LazyColumn(state = list) { items(12) { Spacer(Modifier.height(48.dp)) } }
                }
            }
        }.use { frames ->
            val pinned = frames.settle()
            assertEquals(pinned, frames.advance(800))
            assertNotEquals(pinned[0], frames.advance(2000)[0])
            list.requestScrollToItem(0)
            val expanded = frames.settle()
            assertEquals(expanded, frames.advance(2500))
            list.requestScrollToItem(3)
            assertEquals(pinned, frames.settle())
            assertEquals(pinned, frames.advance(800))
        }
    }

    @Test fun mobileTitlesWaitAndTakeTurns() {
        Frames {
            CompositionLocalProvider(LocalMobileUi provides true) {
                MarqueeGroup {
                    Column {
                        MovingLabel(title, modifier = Modifier.height(48.dp))
                        MovingLabel("Several artists and featured musicians", modifier = Modifier.height(48.dp))
                    }
                }
            }
        }.use { frames ->
            val still = frames.settle()
            assertEquals(still, frames.advance(900))
            val first = frames.advance(1500)
            assertNotEquals(still[0], first[0])
            assertEquals(still[1], first[1])
            frames.advance(20000)
            frames.settle()
            val second = frames.advance(2500)
            assertEquals(still[0], second[0])
            assertNotEquals(still[1], second[1])
        }
    }

    @Test fun desktopHoverResetsAndShortTextStaysStill() {
        Frames {
            Column {
                HoverLabel(title.repeat(3), modifier = Modifier.height(48.dp), maxLines = 2)
                MovingLabel("短歌", modifier = Modifier.height(48.dp))
            }
        }.use { frames ->
            val still = frames.settle()
            assertEquals(still, frames.advance(2500))
            fun move(y: Float) = frames.scene.sendPointerEvent(PointerEventType.Move, Offset(12f, y), type = PointerType.Mouse)
            move(10f)
            frames.settle()
            val moving = frames.advance(2500)
            assertNotEquals(still[0], moving[0])
            assertEquals(still[1], moving[1])
            move(75f)
            assertEquals(still, frames.settle())
        }
    }

    @Test fun resizingAndChangingTracksResetTheReadingPause() {
        var width by mutableStateOf(48.dp)
        var name by mutableStateOf("Live Version")
        Frames {
            Box { MovingLabel(name, modifier = Modifier.width(width)) }
        }.use { frames ->
            val initial = frames.settle()
            assertNotEquals(initial, frames.advance(2500))
            width = 144.dp
            val wide = frames.settle()
            assertEquals(wide, frames.advance(2500))
            width = 48.dp
            assertEquals(initial, frames.settle())
            assertNotEquals(initial, frames.advance(2500))
            name = title
            val changed = frames.settle()
            assertEquals(changed, frames.advance(700))
            assertNotEquals(changed, frames.advance(1800))
        }
    }

    @Test fun reducedMotionAndMobileListsStayStatic() {
        Frames {
            Column {
                IeyTheme(AmbientPalette(Color.Blue), dark = false, reducedMotion = true) {
                    MovingLabel(title, modifier = Modifier.height(48.dp))
                }
                CompositionLocalProvider(LocalMobileUi provides true) {
                    HoverLabel(title, modifier = Modifier.height(48.dp))
                }
            }
        }.use { frames ->
            val still = frames.settle()
            frames.scene.sendPointerEvent(PointerEventType.Move, Offset(12f, 60f), type = PointerType.Mouse)
            frames.settle()
            assertEquals(still, frames.advance(2500))
        }
    }
}
