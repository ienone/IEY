package studio.iey.theme

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Rect
import org.jetbrains.skia.RuntimeEffect
import org.jetbrains.skia.RuntimeShaderBuilder

private val flowProgram by lazy { RuntimeEffect.makeForShader(mesh) }

@Composable
internal actual fun FlowCanvas(colors: (Int) -> Color, time: () -> Float, modifier: Modifier) {
    val builder = remember { RuntimeShaderBuilder(flowProgram) }
    val paint = remember { Paint() }
    DisposableEffect(builder) { onDispose { builder.close() } }
    DisposableEffect(paint) { onDispose { paint.close() } }
    Canvas(modifier) {
        repeat(4) { i ->
            val c = colors(i)
            builder.uniform("c$i", c.red, c.green, c.blue)
        }
        builder.uniform("viewport", size.width, size.height)
        builder.uniform("time", time())
        drawIntoCanvas { canvas ->
            builder.makeShader().use { shader ->
                paint.shader = shader
                canvas.skiaCanvas.drawRect(Rect.makeWH(size.width, size.height), paint)
            }
        }
    }
}
