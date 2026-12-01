package studio.iey.theme

import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import kotlin.math.*

@Composable
internal actual fun FlowCanvas(colors: List<Color>, time: () -> Float, modifier: Modifier) {
    if (Build.VERSION.SDK_INT >= 33) ShaderCanvas(colors, time, modifier)
    else
        Canvas(modifier) {
            drawRect(colors[3])
            colors.take(3).forEachIndexed { i, c ->
                val t = time() + i * 2.1f
                val center =
                    Offset(size.width * (.5f + .48f * cos(t)), size.height * (.5f + .46f * sin(t)))
                drawRect(
                    Brush.radialGradient(
                        listOf(c, c.copy(alpha = 0f)),
                        center,
                        size.maxDimension * .92f,
                    )
                )
            }
        }
}

@RequiresApi(33)
@Composable
private fun ShaderCanvas(colors: List<Color>, time: () -> Float, modifier: Modifier) {
    val shader = remember { RuntimeShader(mesh) }
    val brush = remember(shader) { ShaderBrush(shader) }
    Canvas(modifier) {
        shader.setFloatUniform("viewport", size.width, size.height)
        shader.setFloatUniform("time", time())
        colors.forEachIndexed { i, c -> shader.setFloatUniform("c$i", c.red, c.green, c.blue) }
        drawRect(brush)
    }
}
