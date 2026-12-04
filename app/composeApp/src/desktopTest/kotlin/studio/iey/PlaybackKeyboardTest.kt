@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)

package studio.iey

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.*
import androidx.compose.ui.semantics.*
import androidx.navigationevent.compose.*
import kotlinx.coroutines.*
import kotlin.test.*
import studio.iey.feature.LocalRemoteArtwork
import studio.iey.navigation.*

class PlaybackKeyboardTest {
    @Test
    fun headerSwipeIgnoresJitterAndMomentum() {
        val swipe = HeaderSwipe()
        assertEquals(null, swipe.scroll(10, -1f))
        assertEquals(null, swipe.scroll(20, 1f))
        assertEquals(true, swipe.scroll(30, -4f))
        assertEquals(null, swipe.scroll(90, -9f))
        assertEquals(false, swipe.scroll(500, 5f))
    }

    @Test
    fun windowShortcutsRespectEditorsRepeatsAndFocusedButtons() = runBlocking {
        val keyboard = PlaybackKeyboard(mac = true)
        val focus = FocusRequester()
        val player = PlayerState()
        val scene = ImageComposeScene(1280, 850, coroutineContext = coroutineContext.minusKey(Job)) {
            CompositionLocalProvider(LocalRemoteArtwork provides false, LocalPlaybackKeyboard provides keyboard,
                LocalNavigationEventDispatcherOwner provides rememberNavigationEventDispatcherOwner(parent = null)) {
                Box(Modifier.fillMaxSize().onPreviewKeyEvent { keyboard.handle(it, player, true) }
                    .onKeyEvent { keyboard.handle(it, player, false) }.focusRequester(focus).focusable()) {
                    IeyApp(player, runClock = false)
                }
            }
        }
        suspend fun frame(ready: () -> Boolean = { true }) {
            withTimeout(5000) {
                do {
                    scene.render(System.nanoTime()).close()
                    if (ready()) break
                    delay(20)
                } while (true)
            }
        }
        fun find(predicate: (SemanticsNode) -> Boolean): SemanticsNode? {
            fun visit(node: SemanticsNode): SemanticsNode? =
                if (predicate(node)) node else node.children.firstNotNullOfOrNull(::visit)
            return scene.semanticsOwners.firstNotNullOfOrNull { visit(it.unmergedRootSemanticsNode) }
        }
        fun send(key: Key, type: KeyEventType, meta: Boolean = false, ctrl: Boolean = false) {
            scene.sendKeyEvent(KeyEvent(key, type, isMetaPressed = meta, isCtrlPressed = ctrl))
        }
        fun press(key: Key, meta: Boolean = false, ctrl: Boolean = false) {
            send(key, KeyEventType.KeyDown, meta, ctrl)
            send(key, KeyEventType.KeyUp, meta, ctrl)
        }
        AutoCloseable { scene.close() }.use {
            frame { player.daily.size > 2 && player.stream != null }
            focus.requestFocus()
            val song = player.daily[1]
            player.play(song, player.daily, "daily")
            frame { player.playing }
            send(Key.Spacebar, KeyEventType.KeyDown)
            send(Key.Spacebar, KeyEventType.KeyDown)
            send(Key.Spacebar, KeyEventType.KeyUp)
            assertFalse(player.playing)
            press(Key.DirectionRight, meta = true)
            assertEquals(player.daily[2], player.track)
            val before = player.track
            press(Key.K, ctrl = true)
            frame { find { SemanticsActions.SetText in it.config && it.config.getOrNull(SemanticsProperties.Focused) == true } != null }
            val wasPlaying = player.playing
            press(Key.Spacebar)
            press(Key.DirectionLeft, meta = true)
            assertEquals(wasPlaying, player.playing)
            assertEquals(before, player.track)
            press(Key.Comma, meta = true)
            frame { player.stack.last() == "settings" && find { it.config.getOrNull(SemanticsProperties.Text).orEmpty().any { text -> text.text == "键盘快捷键" } } != null }
            focus.requestFocus()
            press(Key.LeftBracket, meta = true)
            frame { player.stack.last() != "settings" }
            focus.requestFocus()
            press(Key.RightBracket, meta = true)
            frame { player.stack.last() == "settings" }
            focus.requestFocus()
            press(Key.DirectionDown, meta = true)
            assertEquals(.95f, player.volume, .001f)
            player.queue = true
            press(Key.Escape)
            assertFalse(player.queue)
            val buttons = find { it.config.getOrNull(SemanticsProperties.Text).orEmpty().any { value -> value.text == "键盘快捷键" } }!!
            val item = generateSequence(buttons) { it.parent }.first { SemanticsActions.OnClick in it.config }
            assertTrue(item.config[SemanticsActions.RequestFocus].action!!.invoke())
            press(Key.Spacebar)
            frame { find { it.config.getOrNull(SemanticsProperties.Text).orEmpty().any { text -> text.text == "播放控制" } } != null }
            assertEquals(wasPlaying, player.playing)
        }
    }
}
