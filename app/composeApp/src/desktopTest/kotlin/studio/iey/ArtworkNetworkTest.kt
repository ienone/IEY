@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package studio.iey

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.sun.net.httpserver.HttpServer
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicBoolean
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.test.fail
import studio.iey.feature.Artwork
import studio.iey.feature.Sleeve
import studio.iey.feature.artistCoverTop
import studio.iey.feature.playerCoverUrl

class ArtworkNetworkTest {
    @Test
    fun detailKeepsThumbnailWhileLargerCoverIsStillDownloading() = checkDetail(false)

    @Test
    fun detailKeepsThumbnailWhenLargerCoverFails() = checkDetail(true)

    private fun checkDetail(rejectLarge: Boolean) {
        val rejected = AtomicBoolean()
        val requests = java.util.concurrent.atomic.AtomicInteger()
        val release = java.util.concurrent.CountDownLatch(1)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/art") { exchange ->
            val large = requests.incrementAndGet() > 1
            if (large) release.await(8, java.util.concurrent.TimeUnit.SECONDS)
            if (large && rejectLarge) {
                exchange.sendResponseHeaders(404, -1)
                exchange.close()
                rejected.set(true)
                return@createContext
            }
            val bitmap = BufferedImage(128, 128, BufferedImage.TYPE_INT_RGB)
            val graphics = bitmap.createGraphics()
            graphics.color = if (large) java.awt.Color.BLUE else java.awt.Color.RED
            graphics.fillRect(0, 0, 128, 128)
            graphics.dispose()
            val bytes = ByteArrayOutputStream().also { ImageIO.write(bitmap, "png", it) }.toByteArray()
            exchange.responseHeaders.add("Content-Type", "image/png")
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        val pixels = mutableStateOf(32)
        val sleeve = Sleeve(1u, "http://127.0.0.1:${server.address.port}/art")
        val scene = ImageComposeScene(96, 96) {
            Artwork(sleeve, Modifier.fillMaxSize(), decodePixels = pixels.value)
        }
        fun center() = scene.render(System.nanoTime()).use { image ->
            image.encodeToData()!!.use { ImageIO.read(ByteArrayInputStream(it.bytes)).getRGB(48, 48) }
        }
        fun awaitColor(expected: Int) {
            repeat(300) {
                if (center() == expected) return
                Thread.sleep(10)
            }
            fail("Cover never reached ${expected.toUInt().toString(16)}")
        }
        try {
            awaitColor(java.awt.Color.RED.rgb)
            // Force a second network response while leaving the decoded thumbnail in memory.
            coil3.SingletonImageLoader.get(coil3.PlatformContext.INSTANCE).diskCache?.remove(requireNotNull(sleeve.url))
            pixels.value = 96
            repeat(20) {
                assertEquals(java.awt.Color.RED.rgb, center(), "Detail flashed a blank placeholder")
                Thread.sleep(10)
            }
            assertEquals(2, requests.get())
            if (rejectLarge) {
                // Simulate eviction while the smaller image is still painted on screen.
                val cache = requireNotNull(coil3.SingletonImageLoader.get(coil3.PlatformContext.INSTANCE).memoryCache)
                val key = cache.keys.single { it.key == sleeve.url }
                assertTrue(cache.remove(key))
            }
            release.countDown()
            if (rejectLarge) {
                repeat(60) {
                    assertEquals(java.awt.Color.RED.rgb, center(), "Failed upgrade discarded the thumbnail")
                    Thread.sleep(10)
                }
                assertTrue(rejected.get())
            } else awaitColor(java.awt.Color.BLUE.rgb)
        } finally {
            release.countDown()
            scene.close()
            server.stop(0)
        }
    }

    @Test
    fun trimsOnlyShortUniformMattesWithAnAbruptPhotographicEdge() {
        fun textured(x: Int) = if (x % 7 < 4) 0xd0a85c else 0x235c80
        fun top(rows: Int) = artistCoverTop(380, 308) { x, y -> if (y < rows) 0x405363 else textured(x) }
        assertTrue(top(23) in 23..24)
        assertEquals(0, top(0))
        assertEquals(0, top(120))
        assertEquals(0, artistCoverTop(380, 308) { _, y -> (0x304050 + y.coerceAtMost(65) * 0x010101) })
    }

    @Test
    fun expandingTheSamePlayerCoverRetainsFineDetail() {
        val url = "https://p2.music.126.net/hash/cover.jpg?param=80y80&v=2"
        assertEquals("https://p2.music.126.net/hash/cover.jpg?param=768y768&v=2", playerCoverUrl(url, 768))
        val original = "https://p2.music.126.net/hash/cover.jpg"
        assertEquals(original, playerCoverUrl(original, 768))
        val foreign = "https://example.test/cover?param=80y80"
        assertEquals(foreign, playerCoverUrl(foreign, 768))

        val image = BufferedImage(256, 256, BufferedImage.TYPE_INT_RGB)
        for (y in 0 until 256) for (x in 0 until 256) {
            image.setRGB(x, y, if ((x / 2) % 2 == 0) 0 else 0xffffff)
        }
        val directory = kotlin.io.path.createTempDirectory("iey-cover-detail").toFile()
        val cover = directory.resolve("texture.png")
        ImageIO.write(image, "png", cover)
        val expanded = mutableStateOf(false)
        val scene = ImageComposeScene(256, 256) {
            Box(Modifier.fillMaxSize()) {
                Artwork(Sleeve(6012uL, cover.toURI().toString()),
                    Modifier.size(if (expanded.value) 256.dp else 32.dp), radius = 0.dp, decodePixels = 256)
            }
        }
        try {
            fun pixels() = scene.render(System.nanoTime()).use { frame ->
                frame.encodeToData()!!.use { ImageIO.read(ByteArrayInputStream(it.bytes)) }
            }
            fun awaitGray(at: Int, expected: IntRange) {
                val until = System.nanoTime() + 5_000_000_000
                do {
                    val frame = pixels()
                    val color = frame.getRGB(at, at)
                    if ((color shr 16 and 255) in expected && (color shr 8 and 255) in expected &&
                        (color and 255) in expected) return
                    Thread.sleep(16)
                } while (System.nanoTime() < until)
                fail("封面未解析到预期的物理像素")
            }
            awaitGray(16, 120..140)
            expanded.value = true
            awaitGray(128, 0..8)
            val detail = pixels()
            for (x in 104..151) {
                val luminance = detail.getRGB(x, 128) and 255
                assertTrue(if ((x / 2) % 2 == 0) luminance < 12 else luminance > 243,
                    "封面展开后应能看清每两像素一条的纹理，x=$x 亮度=$luminance")
            }
        } finally {
            scene.close()
            cover.delete()
            directory.delete()
        }
    }

    @Test
    fun realCoversDecodeTransparentlyAndMissingArtworkNeverContributesFakeColors() {
        val paper = 0xff345678.toInt()
        val ink = 0xffee00aa.toInt()
        val bytes =
            ByteArrayOutputStream()
                .also { output ->
                    val cover = BufferedImage(8, 8, BufferedImage.TYPE_INT_ARGB)
                    for (row in 0..7) for (col in 3..7) cover.setRGB(col, row, ink)
                    ImageIO.write(cover, "png", output)
                }
                .toByteArray()
        val missingRequested = AtomicBoolean(false)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/cover.png") { exchange ->
            exchange.responseHeaders.add("Content-Type", "image/png")
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.createContext("/missing") { exchange ->
            exchange.sendResponseHeaders(404, -1)
            exchange.close()
            missingRequested.set(true)
        }
        server.start()
        val origin = "http://127.0.0.1:${server.address.port}"
        val url = mutableStateOf<String?>(null)
        val id = mutableStateOf(6012uL)
        val samples = java.util.concurrent.atomic.AtomicInteger()
        val scene =
            ImageComposeScene(
                64,
                64,
                content = {
                    Artwork(
                        Sleeve(id.value, url.value),
                        Modifier.fillMaxSize().background(Color(paper)),
                        onPalette = { samples.incrementAndGet() },
                    )
                },
            )
        fun frame() =
            scene.render(System.nanoTime()).use { image ->
                image.encodeToData()!!.use { data ->
                    ImageIO.read(ByteArrayInputStream(data.bytes))
                }
            }
        fun awaitFrame(description: String, matches: (BufferedImage) -> Boolean) {
            val start = System.nanoTime()
            while (System.nanoTime() - start < 8_000_000_000L) {
                if (matches(frame())) return
                Thread.sleep(16)
            }
            assertTrue(matches(frame()), description)
        }
        try {
            val fallback = frame().getRGB(32, 32)
            assertNotEquals(ink, fallback)
            id.value = 9999uL
            assertEquals(fallback, frame().getRGB(32, 32))
            assertEquals(0, samples.get())
            url.value = "$origin/cover.png"
            awaitFrame(
                "The decoded cover should replace the fallback, including its transparent area"
            ) {
                it.getRGB(32, 32) == ink && it.getRGB(10, 32) == paper && samples.get() == 1
            }
            url.value = "$origin/missing"
            awaitFrame("缺失图片应回到同一占位图形") {
                missingRequested.get() && it.getRGB(32, 32) == fallback
            }
            assertEquals(1, samples.get())
        } finally {
            scene.close()
            server.stop(0)
        }
    }
}
