@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)

package studio.iey

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.Dispatchers
import org.jetbrains.skia.Bitmap
import studio.iey.feature.lyricFade
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

class LyricFadeTest {
    private fun render(height: Int, mobile: Boolean): Bitmap {
        val scene = ImageComposeScene(60, height, coroutineContext = Dispatchers.Unconfined) {
            Canvas(Modifier.fillMaxSize().lyricFade(mobile)) {
                drawRect(Color.White.copy(alpha = .7f))
                drawLine(Color.Blue, Offset.Zero, Offset(size.width, size.height), 9f)
            }
        }
        return try {
            scene.render(0L).use { Bitmap.makeFromImage(it) }
        } finally {
            scene.close()
        }
    }

    @Test fun stripsMatchFullMaskAcrossBothSeams() {
        for (height in listOf(203, 960)) {
            render(height, mobile = true).use { full ->
                render(height, mobile = false).use { strips ->
                    var diff = 0
                    for (y in 0 until height) for (x in 0 until strips.width) {
                        val expected = full.getColor(x, y) ushr 24
                        val actual = strips.getColor(x, y) ushr 24
                        diff = maxOf(diff, abs(expected - actual))
                    }
                    assertTrue(diff <= 1, "Largest mask difference at height $height was $diff")
                    assertTrue((strips.getColor(0, height / 2) ushr 24) > 160)
                    assertTrue((strips.getColor(0, 0) ushr 24) < 10)
                }
            }
        }
    }
}
