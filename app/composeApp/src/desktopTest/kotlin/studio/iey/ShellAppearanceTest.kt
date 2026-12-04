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
import studio.iey.data.LocalIeyRepository
import studio.iey.feature.Sleeve
import studio.iey.feature.sleeve
import studio.iey.feature.LocalRemoteArtwork
import studio.iey.navigation.*
import studio.iey.theme.AppPalette

class ShellAppearanceTest {
    @Test
    fun albumColorsSurviveSkipsAndCachePressureWithoutMixingOtherCovers() = runBlocking {
        val (a, b) = LocalIeyRepository.dailySongs()
        val first = a.copy(coverUrl = "https://p1.music.126.net/art.jpg?param=80y80")
        val next = b.copy(coverUrl = "https://p2.music.126.net/art.jpg")
        val player = PlayerState()
        player.play(first, listOf(first, next))
        val palette = first.sleeve.palette
        player.cacheTrackPalette(first.sleeve, palette)
        player.skip(1)
        assertEquals(next, player.track)
        assertEquals(palette, player.sampledPalette)
        assertNull(player.trackPalette(Sleeve(next.id, next.coverUrl + "?variant=2")))
        repeat(600) { player.cacheTrackPalette(Sleeve(it.toULong(), null), palette) }
        assertNull(player.trackPalette(Sleeve(0u, null)))
        assertEquals(palette, player.sampledPalette)
        assertEquals(palette, player.ambientPalette)
    }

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

            assertTrue(control("自定义颜色", Role.Button).config[SemanticsActions.OnClick].action!!.invoke())
            repeat(4) { frame() }
            val field = nodes().single { it.config.getOrNull(SemanticsProperties.TestTag) == "custom-hex" }
            assertTrue(field.config[SemanticsActions.SetText].action!!.invoke(androidx.compose.ui.text.AnnotatedString("#03AE96")))
            repeat(4) { frame() }
            System.getProperty("iey.qa")?.let { dir ->
                scene.render(time).use { image ->
                    image.encodeToData()!!.use { java.io.File(dir, "custom-color.png").writeBytes(it.bytes) }
                }
            }
            assertTrue(control("应用", Role.Button).config[SemanticsActions.OnClick].action!!.invoke())
            assertEquals(0x03ae96, state.customRgb)
            val detail = nodes().single { it.config.getOrNull(SemanticsProperties.TestTag) == "settings-detail" }
            detail.config[SemanticsActions.ScrollBy].action!!.invoke(0f, -2000f)
            repeat(8) { frame() }
            assertNotEquals(purpleColor, themeRowColor())
            assertTrue(control(AppPalette.Iris.label, Role.RadioButton).config[SemanticsActions.OnClick].action!!.invoke())
            assertEquals(purpleColor, themeRowColor())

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
