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
import studio.iey.feature.NetEaseCoverThumbnail
import studio.iey.feature.formatCacheBytes
import studio.iey.feature.openArtworkDiskCache

class ArtworkCacheTest {
    @Test
    fun artworkRequestsUsePhysicalPixelVariantsAndRecoverTheOriginalIfNeeded() = runBlocking {
        val original = "https://p2.music.126.net/hash/cover.jpg"
        val fetched = mutableListOf<String>()
        var rejectThumbnail = false
        val context = PlatformContext.INSTANCE
        val loader = ImageLoader.Builder(context).components {
            add(NetEaseCoverThumbnail)
            add(Interceptor { chain ->
                val url = chain.request.data.toString()
                fetched += url
                if (rejectThumbnail && url != original) ErrorResult(null, chain.request, java.io.IOException("missing variant"))
                else SuccessResult(ColorImage(0xff), chain.request, DataSource.DISK)
            })
        }.build()
        try {
            suspend fun requests(size: Size, url: String = original, cover: Boolean = true): List<String> {
                fetched.clear()
                val request = ImageRequest.Builder(context).data(url).size(size).apply {
                    extras[NetEaseCoverThumbnail.enabled] = cover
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
            rejectThumbnail = true
            assertEquals(listOf("$original?param=96y96", original), requests(Size(80, 80)))
        } finally {
            loader.shutdown()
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
