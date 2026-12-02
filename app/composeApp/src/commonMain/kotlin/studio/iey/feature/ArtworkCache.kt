package studio.iey.feature

import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okio.Path

internal expect fun artworkCacheDirectory(context: PlatformContext): Path
internal expect fun openArtworkDiskCache(directory: Path): DiskCache?

internal fun buildArtworkDiskCache(directory: Path): DiskCache = DiskCache.Builder()
    .directory(directory).maxSizeBytes(256_000_000L).build()

internal fun configureArtworkCache() {
    SingletonImageLoader.setSafe { context ->
        ImageLoader.Builder(context)
            .memoryCache { coil3.memory.MemoryCache.Builder().maxSizeBytes(40L * 1024 * 1024).build() }
            .diskCache { openArtworkDiskCache(artworkCacheDirectory(context)) }.build()
    }
}

internal data class CacheUsage(val bytes: Long, val capacity: Long)
internal data class ArtworkCacheUsage(val disk: CacheUsage?, val memory: CacheUsage?)

internal suspend fun artworkCacheUsage(loader: ImageLoader, directory: Path, clear: Boolean = false) =
    withContext(Dispatchers.IO) {
        val disk = loader.diskCache?.takeIf { it.directory == directory }
        val memory = loader.memoryCache
        if (clear) {
            disk?.clear()
            memory?.clear()
        }
        ArtworkCacheUsage(disk?.let { CacheUsage(it.size, it.maxSize) }, memory?.let { CacheUsage(it.size, it.maxSize) })
    }
