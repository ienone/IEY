package studio.iey.theme

import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import kotlin.math.*

@Composable
internal actual fun FlowCanvas(colors: (Int) -> Color, time: () -> Float, modifier: Modifier) {
    if (Build.VERSION.SDK_INT >= 33) ShaderCanvas(colors, time, modifier)
    else
        Canvas(modifier) {
            drawRect(colors(3))
            repeat(3) { i ->
                val c = colors(i)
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
private fun ShaderCanvas(colors: (Int) -> Color, time: () -> Float, modifier: Modifier) {
    val shader = remember { RuntimeShader(mesh) }
    val brush = remember(shader) { ShaderBrush(shader) }
    // This layer contains only the slow, smooth colour field. Rasterise a
    // quarter-size texture before scaling, never the artwork, text or controls.
    Canvas(modifier.layout { child, bounds ->
        if (bounds.hasFixedWidth && bounds.hasFixedHeight && bounds.maxWidth >= 640 && bounds.maxHeight >= 640) {
            val width = bounds.maxWidth
            val height = bounds.maxHeight
            val field = child.measure(Constraints.fixed((width + 3) / 4, (height + 3) / 4))
            layout(width, height) {
                field.placeWithLayer(0, 0) {
                    transformOrigin = TransformOrigin(0f, 0f)
                    scaleX = width.toFloat() / field.width
                    scaleY = height.toFloat() / field.height
                    compositingStrategy = CompositingStrategy.Offscreen
                }
            }
        } else {
            val field = child.measure(bounds)
            layout(field.width, field.height) { field.place(0, 0) }
        }
    }) {
        shader.setFloatUniform("viewport", size.width, size.height)
        shader.setFloatUniform("time", time())
        repeat(4) { i ->
            val c = colors(i)
            shader.setFloatUniform("c$i", c.red, c.green, c.blue)
        }
        drawRect(brush)
    }
}
