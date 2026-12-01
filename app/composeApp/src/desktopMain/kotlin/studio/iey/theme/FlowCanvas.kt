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

@Composable
internal actual fun FlowCanvas(colors: List<Color>, time: () -> Float, modifier: Modifier) {
    val effect = remember { RuntimeEffect.makeForShader(mesh) }
    val builder = remember(effect) { RuntimeShaderBuilder(effect) }
    DisposableEffect(builder) {
        onDispose {
            builder.close()
            effect.close()
        }
    }
    Canvas(modifier) {
        builder.uniform("viewport", size.width, size.height)
        builder.uniform("time", time())
        colors.forEachIndexed { i, c -> builder.uniform("c$i", c.red, c.green, c.blue) }
        drawIntoCanvas { canvas ->
            builder.makeShader().use { shader ->
                Paint().use { paint ->
                    paint.shader = shader
                    canvas.skiaCanvas.drawRect(Rect.makeWH(size.width, size.height), paint)
                }
            }
        }
    }
}
