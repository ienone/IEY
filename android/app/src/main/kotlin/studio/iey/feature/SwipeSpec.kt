package studio.iey.feature

import androidx.compose.foundation.gestures.Orientation
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.unit.Velocity
import kotlin.math.abs
import kotlin.math.sign

internal fun playerAxis(dx: Float, dy: Float, slop: Float): Orientation? {
    val x = abs(dx)
    val y = abs(dy)
    if (maxOf(x, y) < slop) return null
    // A diagonal close to 45° remains undecided. Small perpendicular drift is normal.
    return when {
        x > y * 1.22f -> Orientation.Horizontal
        y > x * 1.22f -> Orientation.Vertical
        else -> null
    }
}

private val speedsDp = floatArrayOf(200f, 400f, 700f, 1050f)

// Each curve is relative to the surface that moves. The compact dock has a
// fixed 54 dp hint instead of a full page, so its thresholds stay thumb-sized.
internal enum class SwipeSpec(
    private val minDp: Float,
    slow: Float,
    normal: Float,
    brisk: Float,
    fast: Float,
) {
    Song(96f, .48f, .43f, .35f, .24f),
    Page(26f, .26f, .21f, .13f, .07f),
    Dock(18f, 1f, .80f, .55f, 1f / 3f),
    Collapse(48f, .40f, .30f, .16f, .08f);

    private val fractions = floatArrayOf(slow, normal, brisk, fast)

    // Neighboring cubic segments share a slope at each interior point.
    // Both ends are flat where the speed stops affecting the threshold.
    private val slopes = FloatArray(fractions.size) { i ->
        if (i == 0 || i == fractions.lastIndex) 0f
        else (fractions[i + 1] - fractions[i - 1]) / (speedsDp[i + 1] - speedsDp[i - 1])
    }

    private fun threshold(speedDp: Float): Float {
        if (speedDp <= speedsDp.first()) return fractions.first()
        if (speedDp >= speedsDp.last()) return fractions.last()
        val i = speedsDp.indexOfFirst { it > speedDp } - 1
        val span = speedsDp[i + 1] - speedsDp[i]
        val t = (speedDp - speedsDp[i]) / span
        val blend = t * t * (3f - 2f * t)
        return fractions[i] + (fractions[i + 1] - fractions[i]) * blend +
            span * t * (1f - t) * ((1f - t) * slopes[i] - t * slopes[i + 1])
    }

    // During an interrupted animation, fraction includes the inherited offset
    // but only actual movement since this press counts toward the minimum.
    fun step(fraction: Float, velocityDp: Float, distanceDp: Float): Int {
        val direction = fraction.sign
        val speed = velocityDp * direction
        if (!speed.isFinite() || distanceDp * direction < minDp || speed < -260f) return 0
        return if (abs(fraction) >= threshold(speed)) direction.toInt() else 0
    }
}

internal class SwipeVelocity(down: PointerInputChange) {
    private val tracker = VelocityTracker().apply { addPosition(down.uptimeMillis, down.position) }
    private var lastMotion = down.uptimeMillis

    // A repeated position on lift can erase a flick. A deliberate pause
    // before release should still count as a slow drag.
    fun add(change: PointerInputChange) {
        if (change.position == change.previousPosition) return
        lastMotion = change.uptimeMillis
        tracker.addPosition(lastMotion, change.position)
    }

    fun release(up: PointerInputChange): Velocity {
        add(up)
        return if (up.uptimeMillis - lastMotion > 80L) Velocity.Zero else tracker.calculateVelocity()
    }
}
