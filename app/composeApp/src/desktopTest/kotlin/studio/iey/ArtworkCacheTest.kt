package studio.iey

import coil3.ColorImage
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.decode.DataSource
import coil3.intercept.Interceptor
import coil3.memory.MemoryCache
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.size.Size
import java.nio.file.Files
import kotlin.test.*
import kotlinx.coroutines.runBlocking
import okio.Path.Companion.toOkioPath
import studio.iey.feature.artworkCacheUsage
import coil3.Uri
import coil3.fetch.Fetcher
import coil3.fetch.ImageFetchResult
import studio.iey.feature.NetEaseCoverKeyer
import studio.iey.feature.coverSize
import studio.iey.feature.NetEaseCoverThumbnail
import studio.iey.feature.formatCacheBytes
import studio.iey.feature.openArtworkDiskCache

class ArtworkCacheTest {
    @Test
    fun artworkRequestsUsePhysicalPixelVariantsAndRecoverTheOriginalIfNeeded() = runBlocking {
        val original = "https://p2.music.126.net/hash/cover.jpg"
        val fetched = mutableListOf<String>()
        var rejected: String? = null
        val context = PlatformContext.INSTANCE
        val loader = ImageLoader.Builder(context).components {
            add(NetEaseCoverThumbnail)
            add(Interceptor { chain ->
                val url = chain.request.data.toString()
                fetched += url
                if (url == rejected) ErrorResult(null, chain.request, java.io.IOException("missing variant"))
                else SuccessResult(ColorImage(0xff), chain.request, DataSource.DISK)
            })
        }.build()
        try {
            suspend fun requests(size: Size, url: String = original, cover: Boolean = true, player: Int? = null): List<String> {
                fetched.clear()
                val request = ImageRequest.Builder(context).data(url).size(size).apply {
                    extras[NetEaseCoverThumbnail.enabled] = cover
                    if (player != null) coverSize(player)
                }.build()
                assertIs<SuccessResult>(loader.execute(request))
                return fetched.toList()
            }
            assertEquals(listOf("$original?param=96y96"), requests(Size(80, 80)))
            assertEquals(listOf("$original?param=896y896"), requests(Size(830, 410)))
            assertEquals(listOf("$original?param=896y896"), requests(Size(830, 410), "$original?param=80y80"))
            assertEquals(listOf(original), requests(Size.ORIGINAL))
            assertEquals(listOf(original), requests(Size(400, 200), cover = false))
            for (url in listOf("$original?token=x", original.replace(".jpg", ".gif"), "https://example.org/cover.jpg")) {
                assertEquals(listOf(url), requests(Size(80, 80), url))
            }
            rejected = "$original?param=96y96"
            assertEquals(listOf("$original?param=96y96", original), requests(Size(80, 80)))
            val small = "$original?param=80y80"
            assertEquals(listOf(rejected, small), requests(Size.ORIGINAL, small, player = 90))
            rejected = null
            assertEquals(listOf("$original?param=96y96"), requests(Size.ORIGINAL, "$original?param=96y96", player = 90))
        } finally {
            loader.shutdown()
        }
    }

    @Test
    fun onlyEquivalentPublicMirrorsShareDecodedPixels() = runBlocking {
        val context = PlatformContext.INSTANCE
        val loader = ImageLoader.Builder(context).components { add(NetEaseCoverKeyer) }.build()
        val fixture = Fetcher.Factory<Uri> { _, _, _ ->
            Fetcher { ImageFetchResult(ColorImage(0xff, width = 96, height = 96, size = 36864), false, DataSource.DISK) }
        }
        suspend fun fetch(host: Int, suffix: String, pixels: Int = 96): DataSource {
            val request = ImageRequest.Builder(context).data("https://p$host.music.126.net/hash/$suffix")
                .fetcherFactory(fixture).apply { coverSize(pixels) }.build()
            return assertIs<SuccessResult>(loader.execute(request)).dataSource
        }
        try {
            val cover = "a.jpg?param=96y96"
            assertEquals(DataSource.DISK, fetch(1, cover))
            assertEquals(DataSource.MEMORY_CACHE, fetch(2, cover))
            assertEquals(DataSource.MEMORY_CACHE, fetch(2, cover, 64))
            assertEquals(DataSource.DISK, fetch(2, "a.jpg?param=80y80"))
            assertEquals(DataSource.DISK, fetch(2, "b.jpg?param=96y96"))
            for (suffix in listOf("a.jpg?token=x", "a.jpg#fragment", "a.gif")) {
                assertEquals(DataSource.DISK, fetch(1, suffix))
                assertEquals(DataSource.DISK, fetch(2, suffix))
            }
        } finally {
            loader.shutdown()
        }
    }

    @Test
    fun resizeUpgradesSamplesButKeepsOnlyOneNativeResolutionCover() = runBlocking {
        val file = Files.createTempFile("iey-resize", ".jpg").toFile()
        val context = PlatformContext.INSTANCE
        val loader = ImageLoader.Builder(context).build()
        try {
            val image = java.awt.image.BufferedImage(600, 600, java.awt.image.BufferedImage.TYPE_INT_RGB)
            javax.imageio.ImageIO.write(image, "jpg", file)
            suspend fun load(size: Int): SuccessResult = assertIs(loader.execute(
                ImageRequest.Builder(context).data(file.toURI().toString()).apply { coverSize(size) }.build()
            ))
            val small = load(96)
            assertEquals(96, small.image.width)
            val full = load(768)
            assertEquals(600, full.image.width)
            for (size in listOf(1024, 512, 896, 96)) {
                val resized = load(size)
                assertEquals(DataSource.MEMORY_CACHE, resized.dataSource)
                assertSame(full.image, resized.image)
            }
            assertEquals(1, assertNotNull(loader.memoryCache).keys.size)
        } finally {
            loader.shutdown()
            file.delete()
        }
    }

    @Test
    fun settingsMeasuresAndClearsTheImageCacheWithoutTouchingAnotherDirectory() = runBlocking {
        val temp = Files.createTempDirectory("iey-artwork-storage").toFile()
        try {
            val directory = temp.resolve("artwork").toOkioPath()
            val disk = assertNotNull(openArtworkDiskCache(directory))
            val marker = temp.resolve("preferences").apply { writeText("keep") }
            assertNull(openArtworkDiskCache(directory))
            val loader = ImageLoader.Builder(PlatformContext.INSTANCE).diskCache(disk).build()
            try {
                val editor = assertNotNull(disk.openEditor("cover"))
                disk.fileSystem.write(editor.data) { write(ByteArray(12_500)) }
                editor.commit()
                val memory = assertNotNull(loader.memoryCache)
                val key = MemoryCache.Key("cover")
                memory[key] = MemoryCache.Value(ColorImage(0xff, width = 16, height = 16, size = 1024))
                val used = artworkCacheUsage(loader, directory)
                assertEquals(12_500L, used.disk?.bytes)
                assertEquals(256_000_000L, used.disk?.capacity)
                assertTrue(assertNotNull(used.memory).bytes >= 1024L)
                assertEquals("12.5 KB", formatCacheBytes(used.disk!!.bytes))
                assertNull(artworkCacheUsage(loader, temp.resolve("other").toOkioPath(), clear = true).disk)
                assertEquals(12_500L, disk.size)
                val empty = artworkCacheUsage(loader, directory, clear = true)
                assertEquals(0L, empty.disk?.bytes)
                assertEquals(0L, empty.memory?.bytes)
                assertEquals("keep", marker.readText())
            } finally {
                loader.shutdown()
                disk.shutdown()
            }
            assertNotNull(openArtworkDiskCache(directory)).shutdown()
        } finally {
            temp.deleteRecursively()
        }
    }
}
