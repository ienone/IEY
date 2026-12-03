package studio.iey.feature

import coil3.Extras
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.intercept.Interceptor
import coil3.request.ErrorResult
import coil3.request.ImageResult
import coil3.size.Dimension
import coil3.size.Size
import coil3.toUri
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
            .components { add(NetEaseCoverThumbnail) }
            .memoryCache { coil3.memory.MemoryCache.Builder().maxSizeBytes(24L * 1024 * 1024).weakReferencesEnabled(false).build() }
            .diskCache { openArtworkDiskCache(artworkCacheDirectory(context)) }.build()
    }
}

internal object NetEaseCoverThumbnail : Interceptor {
    val enabled = Extras.Key(false)
    private val sizes = intArrayOf(64, 96, 128, 192, 256, 384, 512, 640, 768, 896, 1024, 1280, 1536, 2048)
    private val thumbnailQuery = Regex("param=\\d+y\\d+")

    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
        val request = chain.request
        val url = request.data as? String
        if (request.extras[enabled] != true || url == null) return chain.proceed()
        val thumbnail = thumbnailUrl(url, chain.size) ?: return chain.proceed()
        val result = chain.withRequest(request.newBuilder().data(thumbnail).build()).proceed()
        // Some covers are only available as originals, including older offline cache entries.
        return if (result is ErrorResult) chain.proceed() else result
    }

    private fun thumbnailUrl(data: String, size: Size): String? {
        val width = (size.width as? Dimension.Pixels)?.px ?: return null
        val height = (size.height as? Dimension.Pixels)?.px ?: return null
        val pixels = sizes.firstOrNull { it >= maxOf(width, height) } ?: return null
        val uri = data.toUri()
        if ((uri.scheme != "https" && uri.scheme != "http") || uri.authority?.endsWith(".music.126.net") != true ||
            uri.fragment != null || uri.path?.endsWith(".jpg", ignoreCase = true) != true) return null
        val query = uri.query
        if (query != null && !thumbnailQuery.matches(query)) return null
        val target = "param=${pixels}y${pixels}"
        return if (query == target) null else "${data.substringBefore('?')}?$target"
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
