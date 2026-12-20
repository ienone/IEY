package studio.iey.feature

import androidx.compose.foundation.particles.ParticlesState
import androidx.compose.foundation.particles.particles
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.buildTextureAtlas
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

internal val LocalReducedMotion = compositionLocalOf { false }

internal class Reaction(val effect: Modifier, val click: () -> Unit)

// Two small, tintable sprites shared by all rows, independent of the target display density.
private val sprites by lazy {
    buildTextureAtlas(Density(1f), LayoutDirection.Ltr) {
        addSprite(DpSize(24.dp, 24.dp)) {
            drawPath(Path().apply {
                moveTo(12f, 0f)
                quadraticTo(13f, 11f, 24f, 12f)
                quadraticTo(13f, 13f, 12f, 24f)
                quadraticTo(11f, 13f, 0f, 12f)
                quadraticTo(11f, 11f, 12f, 0f)
                close()
            }, Color.White)
        }
        addSprite(DpSize(16.dp, 16.dp)) { drawCircle(Color.White) }
    }
}

private class Spark {
    var age = 0f
    var dx = 0f
    var dy = 0f
    var radius = 0f
}

@Composable
internal fun rememberReaction(
    id: Any, selected: Boolean, color: Color, offset: Dp = 0.dp, click: () -> Unit,
): Reaction {
    if (LocalReducedMotion.current) return Reaction(Modifier, click)
    // Arm only the tapped control. A recycled row, an initial load or a second view of the
    // same track must not animate when the repository publishes its state.
    var target by remember(id) { mutableStateOf<Boolean?>(null) }
    val effect = when (target) {
        null -> Modifier
        selected -> key(id, selected) { burst(selected, color, offset) { target = null } }
        else -> {
            LaunchedEffect(id, target) {
                delay(3000)
                target = null
            }
            Modifier
        }
    }
    return Reaction(effect) {
        target = !selected
        click()
    }
}

@Composable
private fun burst(adding: Boolean, color: Color, offset: Dp, finished: () -> Unit): Modifier {
    val particles = remember { ParticlesState(10) { Spark() } }
    var bounds by remember { mutableStateOf(IntSize.Zero) }
    val unit = LocalDensity.current.density
    LaunchedEffect(particles) {
        val size = snapshotFlow { bounds }.first { it != IntSize.Zero }
        particles.spawn(if (adding) 8 else 10) { p, spark ->
            val angle = (spawnIndex * 2 * PI / spawnCount - 1.35).toFloat()
            spark.dx = cos(angle)
            spark.dy = sin(angle)
            spark.radius = unit * (if (adding) 16f else 10f) * (1f + .14f * (spawnIndex % 3))
            p.spriteIndex = if (adding && spawnIndex % 2 == 0) 0 else 1
            p.color = color
            p.width = unit * (if (p.spriteIndex == 0) 6f else 3f)
            p.height = p.width
            p.centerX = size.width * .5f + offset.value * unit + spark.dx * (if (adding) 8f else 3f) * unit
            p.centerY = size.height * .5f + spark.dy * (if (adding) 8f else 3f) * unit
        }
        snapshotFlow { particles.activeCount }.first { it == 0 }
        finished()
    }
    return Modifier.onSizeChanged { bounds = it }.particles(particles, sprites) { p, spark ->
        val old = spark.age
        val t = (old + deltaTimeNanos / 380_000_000f).coerceAtMost(1f)
        spark.age = t
        val travel = (t - old) * (2f - t - old) * spark.radius
        p.centerX += travel * spark.dx
        p.centerY += travel * spark.dy + (t * t - old * old) * unit * (if (adding) 2f else 13f)
        p.rotationDegrees = t * 85f
        p.alpha = 1f - t * t
        if (t >= 1f) deactivate()
    }
}
