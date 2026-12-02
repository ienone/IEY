package studio.iey

import coil3.size.Size
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Color
import org.jetbrains.skia.IRect
import studio.iey.feature.captionArtworkTransformation
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class CaptionArtworkTest {
    @Test
    fun captionCropsToItsSlotAndSoftensOnlyTheLowerPart() = runBlocking {
        Bitmap().use { original ->
            original.allocN32Pixels(144, 80)
            original.erase(Color.RED)
            for (x in 12 until 132) {
                original.erase(if (x % 4 < 2) Color.WHITE else Color.BLACK, IRect.makeXYWH(x, 0, 1, 80))
            }
            original.setImmutable()
            for (radius in listOf(12f, 24f)) {
                val transform = assertNotNull(captionArtworkTransformation(radius, null))
                transform.transform(original, Size(120, 80)).use { result ->
                    assertEquals(120, result.width)
                    assertEquals(80, result.height)
                    assertEquals(original.getColor(12, 2), result.getColor(0, 2))
                    fun contrast(y: Int) = abs(Color.getR(result.getColor(40, y)) - Color.getR(result.getColor(42, y)))
                    assertTrue(contrast(8) > 245)
                    assertTrue(contrast(74) < 30)
                    assertEquals(255, Color.getA(result.getColor(0, 79)))
                    assertEquals(Color.BLACK, original.getColor(54, 74))
                }
            }
        }
    }
}
