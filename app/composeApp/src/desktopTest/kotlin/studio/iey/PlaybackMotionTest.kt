package studio.iey

import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.withFrameNanos
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import studio.iey.theme.WindowMotionClock

class PlaybackMotionTest {
    @Test
    fun mobileDecorationsDoNotRequestAnExtraDisplayFrame() = runBlocking {
        withTimeout(3000) {
            val display = BroadcastFrameClock()
            val scope = CoroutineScope(coroutineContext + display)
            val clock = WindowMotionClock(scope, mobile = true)
            val updates = Channel<Long>(Channel.UNLIMITED)
            val unsubscribe = clock.subscribe { updates.trySend(it) }
            try {
                val first = updates.receive()
                assertTrue(updates.receive() > first)
                assertFalse(display.hasAwaiters)
            } finally { unsubscribe() }
            assertTrue(scope.coroutineContext[Job]!!.children.none { it.isActive })
        }
    }

    @Test
    fun textSharesTheWaveFrameAndCanRestartAlone() = runBlocking {
        withTimeout(3000) {
            val requested = Channel<Unit>(Channel.UNLIMITED)
            val display = BroadcastFrameClock { requested.trySend(Unit) }
            val scope = CoroutineScope(coroutineContext + display)
            val clock = WindowMotionClock(scope)
            var wave = 0L
            val unsubscribe = clock.subscribe { wave = it }
            suspend fun textFrame(time: Long) {
                val frame = async(start = CoroutineStart.UNDISPATCHED) {
                    withContext(clock.textFrames) { withFrameNanos { it } }
                }
                requested.receive()
                display.sendFrame(time)
                assertEquals(time, frame.await())
            }
            textFrame(33_000_000L)
            assertEquals(33_000_000L, wave)
            unsubscribe()
            textFrame(66_000_000L)
            assertEquals(33_000_000L, wave)
            assertFalse(clock.textFrames.hasAwaiters)
            assertTrue(scope.coroutineContext[Job]!!.children.none { it.isActive })
        }
    }
}
