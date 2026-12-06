package studio.iey

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.graphics.painter.Painter
import kotlin.test.*
import kotlinx.coroutines.runBlocking
import studio.iey.feature.*

class ArtworkPaletteTest {
    @Test fun displaySizeAndLoadOrderDoNotSelectTheSeed() = runBlocking {
        val small = Sleeve(1u, "https://p3.music.126.net/album.jpg?param=64y64")
        val large = Sleeve(2u, "https://p4.music.126.net/album.jpg")
        for (order in listOf(listOf(small, large), listOf(large, small))) {
            val requests = mutableListOf<String>()
            val cache = ArtworkPaletteCache { url -> requests.add(url); ColorPainter(Color.Green) }
            for (cover in order) {
                val display = ColorPainter(if (cover == small) Color.Red else Color.Blue)
                assertEquals(Color.Green, cache.sample(cover, display)?.c0)
            }
            assertEquals(listOf(order.first().url!!.substringBefore('?') + "?param=128y128"), requests)
        }
        assertNull(paletteUrl("https://p3.music.126.net/album.jpg?token=original"))
        assertNull(paletteUrl("file:///album.jpg"))
    }

    @Test fun failedThumbnailDoesNotPoisonTheCache() = runBlocking {
        var online = false
        val cache = ArtworkPaletteCache { if (online) ColorPainter(Color.Green) else null }
        val cover = Sleeve(1u, "https://p3.music.126.net/album.jpg")
        assertEquals(Color.Red, cache.sample(cover, ColorPainter(Color.Red))?.c0)
        online = true
        assertEquals(Color.Green, cache.sample(cover, ColorPainter(Color.Red))?.c0)
    }

    @Test fun thinStripesContributeTheirArea() {
        val stripes = object : Painter() {
            override val intrinsicSize = Size(128f, 128f)
            override fun DrawScope.onDraw() {
                drawRect(Color.Red)
                repeat(32) { drawRect(Color.Blue, Offset(it * 4f, 0f), Size(1f, 128f)) }
            }
        }
        val seed = assertNotNull(extractAmbientPalette(stripes)).c0
        assertEquals(.75f, seed.red, .02f)
        assertEquals(.25f, seed.blue, .02f)
    }
}
