@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)

package studio.iey

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.*
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.navigationevent.NavigationEventInput
import androidx.navigationevent.compose.*
import kotlin.test.*
import kotlinx.coroutines.Dispatchers
import studio.iey.feature.*
import studio.iey.navigation.*
import studio.iey.theme.*

class SettingsResizeTest {
    @Test
    fun onlyExplicitSelectionsCollapseToDetailAndBackReturnsToTheIndex() {
        val state = PlayerState(root = Tab.Profile).apply { reduced = true; open("settings") }
        val input = object : NavigationEventInput() { fun back() = dispatchOnBackCompleted() }
        var width by mutableStateOf(1280.dp)
        val view = ImageComposeScene(1280, 420, coroutineContext = Dispatchers.Unconfined) {
            val owner = rememberNavigationEventDispatcherOwner(parent = null)
            DisposableEffect(owner) {
                owner.navigationEventDispatcher.addInput(input)
                onDispose { owner.navigationEventDispatcher.removeInput(input) }
            }
            CompositionLocalProvider(LocalNavigationEventDispatcherOwner provides owner,
                LocalMobileUi provides true, LocalRemoteArtwork provides false) {
                Box(Modifier.width(width)) { IeyApp(state, runClock = false) }
            }
        }
        var time = 0L
        fun settle() = repeat(10) { time += 100_000_000L; view.render(time).close() }
        fun tag(name: String) = view.semanticsOwners.flatMap { it.unmergedRootSemanticsNode.subtree() }
            .singleOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == name }
        fun detail() = assertNotNull(tag("settings-detail"))
        fun select(pane: SettingsPane) {
            val label = assertNotNull(tag("settings-list")).subtree().first { node ->
                node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == pane.title }
            }
            generateSequence(label) { it.parent }.first { SemanticsActions.OnClick in it.config }
                .config[SemanticsActions.OnClick].action!!.invoke()
            settle()
        }
        fun resize(wide: Boolean) { width = if (wide) 1280.dp else 390.dp; settle() }
        try {
            settle()
            detail()
            resize(false)
            assertNull(tag("settings-detail"))
            resize(true)
            select(SettingsPane.Appearance)
            detail().config[SemanticsActions.ScrollBy].action!!.invoke(0f, 80f)
            settle()
            fun offset() = detail().config[SemanticsProperties.VerticalScrollAxisRange].value()
            val scrolled = offset()
            assertTrue(scrolled > 0f)
            select(SettingsPane.Lyrics)
            assertEquals(0f, offset())
            select(SettingsPane.Appearance)
            resize(false)
            assertNull(tag("settings-list"))
            assertEquals(scrolled, offset())
            assertEquals(listOf(Tab.Profile.name, "settings"), state.stack.toList())
            input.back()
            settle()
            assertNull(tag("settings-detail"))
            select(SettingsPane.Player)
            assertEquals(SettingsPane.Player.route, state.stack.last())
            resize(true)
            select(SettingsPane.Lyrics)
            resize(false)
            assertTrue(detail().subtree().any { node ->
                node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == "歌词预览" }
            })
            input.back()
            settle()
            assertEquals("settings", state.stack.last())
            assertNotNull(tag("settings-list"))
            assertNull(tag("settings-detail"))
        } finally { view.close() }
    }
}
