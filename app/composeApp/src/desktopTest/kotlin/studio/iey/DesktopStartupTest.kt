@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package studio.iey

import androidx.compose.material3.Text
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.semantics.*
import kotlin.test.*
import kotlinx.coroutines.*
import studio.iey.navigation.PlayerState

class DesktopStartupTest {
    @Test
    fun restorationCanFinishBeforeComposition() = runBlocking {
        val state = PlayerState()
        val session = AccountRestoration(state, false, { "听众" }, {}, { error("unexpected unlock") })
        withTimeout(5000) { session.run() }
        assertTrue(state.sessionChecked)
        assertEquals("听众", state.nickname)
    }

    @Test
    fun closingDuringStartupCancelsTheLookup() = runBlocking {
        val state = PlayerState()
        val started = CompletableDeferred<Unit>()
        val session = AccountRestoration(state, false, {
            started.complete(Unit)
            awaitCancellation()
        }, {}, { null })
        val job = launch { session.run() }
        withTimeout(5000) { started.await() }
        job.cancelAndJoin()
        assertFalse(state.sessionChecked)
    }

    private class Window(restore: suspend () -> String?, discard: suspend () -> Unit = {},
        unlock: suspend () -> String? = restore) : AutoCloseable {
        val state = PlayerState()
        val scene = ImageComposeScene(720, 500, coroutineContext = Dispatchers.Unconfined) {
            AccountSessionGate(state, loginRequested = false, restore, discard, unlock) {
                Text(state.nickname ?: "访客浏览")
            }
        }
        private var nanos = 0L
        fun draw() {
            repeat(5) { scene.render(nanos).close(); nanos += 16_666_667L }
        }
        fun text(label: String) = scene.semanticsOwners.flatMap { it.unmergedRootSemanticsNode.subtree() }
            .firstOrNull { it.config.getOrNull(SemanticsProperties.Text).orEmpty().any { text -> text.text == label } }
        fun tap(label: String) {
            val button = generateSequence(checkNotNull(text(label))) { it.parent }.first { SemanticsActions.OnClick in it.config }
            check(button.config[SemanticsActions.OnClick].action!!.invoke())
            draw()
        }
        override fun close() = scene.close()
    }

    @Test
    fun protectedSessionPromptsOnlyAfterExplicitUnlock() {
        var prompts = 0
        Window(restore = { throw SessionUnlockRequired(Exception()) }, unlock = { prompts++; "听众" }).use { window ->
            window.draw()
            assertEquals(0, prompts)
            assertNotNull(window.text("需要授权才能恢复已保存的账号"))
            window.tap("授权恢复")
            assertEquals(1, prompts)
            assertNotNull(window.text("听众"))
        }
    }

    @Test
    fun windowIsInteractiveBeforeStoredSessionVerificationReturns() {
        val network = CompletableDeferred<String>()
        var requests = 0
        Window(restore = { requests++; network.await() }).use { window ->
            window.draw()
            assertNotNull(window.text("正在恢复网易云账号"))
            assertNotNull(window.text("先逛逛"))
            assertNull(window.text("访客浏览"))
            network.complete("听众")
            window.draw()
            assertNotNull(window.text("听众"))
            assertEquals(1, requests)
        }
    }

    @Test
    fun guestChoiceCancelsPendingVerificationBeforeOpeningLibrary() {
        val network = CompletableDeferred<String>()
        val events = mutableListOf<String>()
        Window(restore = {
            try { network.await() } finally { events += "verification finished" }
        }, discard = { events += "cleared in memory" }).use { window ->
            window.draw()
            window.tap("先逛逛")
            assertNotNull(window.text("访客浏览"))
            network.complete("已离开的会话")
            window.draw()
            assertNull(window.state.nickname)
            assertEquals(listOf("verification finished", "cleared in memory"), events)
        }
    }

    @Test
    fun temporaryFailureCanRetryWithoutGoingThroughLogin() {
        var attempts = 0
        Window(restore = { if (attempts++ == 0) throw java.io.IOException() else "听众" }).use { window ->
            window.draw()
            assertNotNull(window.text("暂时无法恢复网易云账号"))
            window.tap("重试")
            assertNotNull(window.text("听众"))
            assertFalse(window.state.loginVisible)
            assertEquals(2, attempts)
        }
    }
}
