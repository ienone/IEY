package studio.iey

import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.Uri
import coil3.decode.DataSource
import coil3.decode.ImageSource
import coil3.fetch.Fetcher
import coil3.fetch.SourceFetchResult
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import kotlin.system.measureNanoTime
import kotlinx.coroutines.runBlocking
import okio.Buffer
import okio.FileSystem
import studio.iey.feature.NetEaseCoverThumbnail
import studio.iey.feature.configureArtworkCache
import studio.iey.feature.coverSize

// Replace transport only. Coil still selects the URL, decodes JPEGs and manages its real cache.
fun main() = runBlocking {
    val context = PlatformContext.INSTANCE
    configureArtworkCache()
    val loader = SingletonImageLoader.get(context)
    val cache = checkNotNull(loader.memoryCache)
    fun jpeg(size: Int) = ByteArrayOutputStream().also {
        ImageIO.write(BufferedImage(size, size, BufferedImage.TYPE_INT_RGB), "jpg", it)
    }.toByteArray()
    var bytes = jpeg(192)
    var fetches = 0
    val fixture = Fetcher.Factory<Uri> { _, _, _ ->
        Fetcher {
            fetches++
            SourceFetchResult(ImageSource(Buffer().write(bytes), FileSystem.SYSTEM), "image/jpeg", DataSource.NETWORK)
        }
    }
    suspend fun measure(mirrors: Int): Long {
        cache.clear()
        fetches = 0
        var hits = 0
        val elapsed = measureNanoTime {
            repeat(96) { i ->
                val host = 1 + (i / 24) % mirrors
                val url = "https://p$host.music.126.net/fixture/${i % 24}.jpg"
                val request = ImageRequest.Builder(context).data(url).size(192, 192).fetcherFactory(fixture)
                    .apply { extras[NetEaseCoverThumbnail.enabled] = true }.build()
                val result = loader.execute(request) as SuccessResult
                check(result.image.width == 192 && result.image.height == 192)
                if (result.dataSource == DataSource.MEMORY_CACHE) hits++
            }
        }
        check(hits + fetches == 96)
        return elapsed
    }
    try {
        // Warm both the decoder and memory-hit paths equally, regardless of alias support.
        repeat(12) { measure(1) }
        for (mirrors in listOf(1, 4)) {
            val median = List(11) { measure(mirrors) }.sorted()[5]
            println("mirrors=$mirrors fetches=$fetches hits=${96 - fetches} bytes=${cache.size} ms=${median / 1e6}")
        }
        // A fixed source URL, as used by local artwork, stays the same across resizes.
        bytes = jpeg(600)
        cache.clear()
        fetches = 0
        val widths = listOf(96, 768, 1024, 512, 896, 96).map { size ->
            val request = ImageRequest.Builder(context).data("https://example.org/fixture.jpg")
                .fetcherFactory(fixture).apply { coverSize(size) }.build()
            (loader.execute(request) as SuccessResult).image.width
        }
        println("resize widths=$widths fetches=$fetches entries=${cache.keys.size} bytes=${cache.size}")
    } finally {
        loader.shutdown()
    }
}
