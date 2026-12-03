@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)

package studio.iey

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.semantics.*
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import androidx.navigationevent.compose.rememberNavigationEventDispatcherOwner
import java.io.ByteArrayInputStream
import javax.imageio.ImageIO
import kotlin.test.*
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import studio.iey.feature.LocalRemoteArtwork
import studio.iey.navigation.*
import studio.iey.theme.AppPalette

class ShellAppearanceTest {
    @Test
    fun onlyChangesShellColorsForThemeSettings() = runBlocking {
        val state = PlayerState(root = Tab.Profile).apply { open("settings") }
        // Resume artwork callbacks on the same thread that renders and detaches the scene.
        val scene = ImageComposeScene(1180, 800, coroutineContext = coroutineContext.minusKey(Job)) {
            CompositionLocalProvider(
                LocalRemoteArtwork provides false,
                LocalNavigationEventDispatcherOwner provides rememberNavigationEventDispatcherOwner(parent = null),
            ) {
                IeyApp(state, runClock = false)
            }
        }
        var time = 0L
        suspend fun frame() {
            yield()
            time += 250_000_000L
            scene.render(time).close()
        }
        fun nodes() = scene.semanticsOwners.flatMap { it.unmergedRootSemanticsNode.subtree() }
        fun control(label: String, role: Role) = nodes().single { node ->
            node.config.getOrNull(SemanticsProperties.Role) == role &&
                node.subtree().any {
                    label in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() ||
                        it.config.getOrNull(SemanticsProperties.Text).orEmpty().any { text -> text.text == label }
                }
        }
        suspend fun themeRowColor(): Int {
            repeat(8) { frame() }
            val bounds = nodes().single { it.config.getOrNull(SemanticsProperties.TestTag) == "theme-mode-row" }.boundsInRoot
            return scene.render(time).use { image ->
                image.encodeToData()!!.use { data ->
                    ImageIO.read(ByteArrayInputStream(data.bytes))
                        .getRGB(bounds.left.toInt() + 8, bounds.center.y.toInt())
                }
            }
        }
        suspend fun coverPalette() = run {
            val deadline = System.nanoTime() + 5_000_000_000L
            while (state.sampledPalette == null && System.nanoTime() < deadline) {
                frame()
                delay(10)
            }
            assertNotNull(state.sampledPalette)
        }
        try {
            val firstColor = themeRowColor()
            val firstCover = coverPalette()
            val second = state.daily[1]
            state.play(second, state.daily)
            val secondCover = coverPalette()
            assertNotEquals(firstCover, secondCover)
            assertEquals(firstColor, themeRowColor())

            val purple = control(AppPalette.Iris.label, Role.RadioButton)
            assertTrue(purple.config[SemanticsActions.RequestFocus].action!!.invoke())
            scene.sendKeyEvent(KeyEvent(Key.Enter, KeyEventType.KeyDown))
            scene.sendKeyEvent(KeyEvent(Key.Enter, KeyEventType.KeyUp))
            assertEquals(AppPalette.Iris, state.appPalette)
            val purpleColor = themeRowColor()
            assertTrue(control(AppPalette.Iris.label, Role.RadioButton).config[SemanticsProperties.Selected])
            assertNotEquals(firstColor, purpleColor)

            val toggle = control("浅色", Role.RadioButton).boundsInRoot.center
            scene.sendPointerEvent(PointerEventType.Press, toggle)
            scene.sendPointerEvent(PointerEventType.Release, toggle)
            assertFalse(state.dark)
            assertNotEquals(purpleColor, themeRowColor())
        } finally {
            scene.close()
        }
    }
}
