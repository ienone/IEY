@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package studio.iey

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import com.sun.net.httpserver.HttpServer
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicBoolean
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import studio.iey.feature.Artwork
import studio.iey.feature.Sleeve

class ArtworkNetworkTest {
    @Test
    fun coverDecodesOverHttpAndRevertsToLocalArtOnFailure() {
        val ink = 0xffee00aa.toInt()
        val bytes =
            ByteArrayOutputStream()
                .also { output ->
                    val cover = BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB)
                    repeat(8) { row -> repeat(8) { col -> cover.setRGB(col, row, ink) } }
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
        val scene =
            ImageComposeScene(
                64,
                64,
                content = { Artwork(Sleeve(6012uL, url.value), Modifier.fillMaxSize()) },
            )
        fun pixel() =
            scene.render(System.nanoTime()).use { image ->
                image.encodeToData()!!.use { data ->
                    ImageIO.read(ByteArrayInputStream(data.bytes)).getRGB(32, 32)
                }
            }
        fun awaitFrame(description: String, matches: (Int) -> Boolean) {
            val start = System.nanoTime()
            while (System.nanoTime() - start < 8_000_000_000L) {
                if (matches(pixel())) return
                Thread.sleep(16)
            }
            assertTrue(matches(pixel()), description)
        }
        try {
            val fallback = pixel()
            assertNotEquals(ink, fallback)
            url.value = "$origin/cover.png"
            awaitFrame("The real HTTP cover did not reach the canvas") { it == ink }
            url.value = "$origin/missing"
            awaitFrame("The failed request did not restore the vector cover") {
                missingRequested.get() && it == fallback
            }
        } finally {
            scene.close()
            server.stop(0)
        }
    }
}
