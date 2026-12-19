package studio.iey

import android.app.Instrumentation
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.PixelCopy
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.dp
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import studio.iey.feature.*

/**
 * With both profile APKs installed and system animation scale at 1x, run
 * adb shell am instrument -w -e reactions true studio.iey.test/studio.iey.HardwarePaletteTest
 * The fixture toggles local state without sending likes to an account.
 */
internal fun Instrumentation.checkReactions() {
    val activity = startActivitySync(Intent(targetContext, MainActivity::class.java)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
    runBlocking { (activity.application as IeyApplication).player.await() }
    waitForIdleSync()
    val ready = CountDownLatch(1)
    val rect = Rect()
    var liked by mutableStateOf(false)
    var reduced by mutableStateOf(false)
    var thumb by mutableStateOf(false)
    runOnMainSync {
        activity.setContent {
            MaterialTheme(colorScheme = lightColorScheme(error = Color.Magenta)) {
                CompositionLocalProvider(LocalReducedMotion provides reduced) {
                    Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
                        Box(Modifier.size(70.dp).onGloballyPositioned {
                            val b = it.boundsInWindow()
                            rect.set(b.left.toInt(), b.top.toInt(), b.right.toInt(), b.bottom.toInt())
                            ready.countDown()
                        }, contentAlignment = Alignment.Center) {
                            if (thumb) {
                                val reaction = rememberReaction(2, liked, Color.Magenta) { liked = !liked }
                                Box(Modifier.size(48.dp).then(reaction.effect).clickable(onClick = reaction.click),
                                    contentAlignment = Alignment.Center) {
                                    Symbol(Glyph.Thumb, Modifier.size(19.dp), Color.Magenta, filled = liked)
                                }
                            } else SongMetric(Glyph.Heart, null, "喜欢", { liked = !liked }, checked = liked, trackId = 1uL)
                        }
                    }
                }
            }
        }
    }
    check(ready.await(10, TimeUnit.SECONDS))
    val bitmap = Bitmap.createBitmap(rect.width(), rect.height(), Bitmap.Config.ARGB_8888)
    val handler = Handler(Looper.getMainLooper())
    // Count only tinted pixels outside the icon. A ripple or a fill toggle cannot pass this check.
    fun particles(): Int {
        val copied = CountDownLatch(1)
        var code = -1
        PixelCopy.request(activity.window, rect, bitmap, { code = it; copied.countDown() }, handler)
        check(copied.await(3, TimeUnit.SECONDS) && code == PixelCopy.SUCCESS)
        val limit = rect.width() * .2f
        var count = 0
        for (y in 0 until bitmap.height) for (x in 0 until bitmap.width) {
            val dx = x - bitmap.width / 2
            val dy = y - bitmap.height / 2
            if (dx * dx + dy * dy < limit * limit) continue
            val pixel = bitmap.getPixel(x, y)
            if (android.graphics.Color.red(pixel) - android.graphics.Color.green(pixel) > 30 &&
                android.graphics.Color.blue(pixel) > 50) count++
        }
        return count
    }
    fun tap() {
        val before = liked
        val now = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(now, SystemClock.uptimeMillis(), action, rect.exactCenterX(), rect.exactCenterY(), 0)
            sendPointerSync(event)
            event.recycle()
        }
        val until = SystemClock.uptimeMillis() + 850
        var peak = 0
        do {
            peak = maxOf(peak, particles())
            Thread.sleep(16)
        } while (SystemClock.uptimeMillis() < until)
        check(liked != before) { "Tap did not toggle state" }
        check((peak > 0) == !reduced) { "Unexpected particle count $peak, liked=$liked thumb=$thumb reduced=$reduced" }
        check(particles() == 0) { "Particles did not settle" }
    }
    Thread.sleep(300)
    check(particles() == 0)
    tap()
    tap()
    runOnMainSync { thumb = true }
    waitForIdleSync()
    tap()
    runOnMainSync { reduced = true }
    waitForIdleSync()
    tap()
    runOnMainSync { activity.finish() }
}
