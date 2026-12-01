package studio.iey

import coil3.ColorImage
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.memory.MemoryCache
import java.nio.file.Files
import kotlin.test.*
import kotlinx.coroutines.runBlocking
import okio.Path.Companion.toOkioPath
import studio.iey.feature.artworkCacheUsage
import studio.iey.feature.formatCacheBytes
import studio.iey.feature.openArtworkDiskCache

class ArtworkCacheTest {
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
