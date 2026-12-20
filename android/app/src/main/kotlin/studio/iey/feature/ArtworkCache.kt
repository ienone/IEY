package studio.iey.feature

import coil3.Extras
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.Uri
import coil3.key.Keyer
import coil3.request.Options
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
import okio.Path.Companion.toOkioPath

internal enum class CacheLimit(val key: String, val title: String, val defaultBytes: Long, val rangeMB: IntRange) {
    Disk("disk", "磁盘缓存", 256_000_000L, 16..8192),
    Memory("memory", "内存缓存", 24L * 1024 * 1024, 4..256);

    fun bytes(input: String): Long? = input.toIntOrNull()?.takeIf { it in rangeMB }?.times(1_000_000L)
    fun restored(value: Long): Long = value.takeIf { it in rangeMB.first * 1_000_000L..rangeMB.last * 1_000_000L } ?: defaultBytes
}

internal fun artworkCacheDirectory(context: PlatformContext): Path =
    context.cacheDir.resolve("artwork").toOkioPath()

private fun cachePreferences(context: PlatformContext) = context.getSharedPreferences("artwork_limits", 0)

internal fun readCacheLimit(context: PlatformContext, limit: CacheLimit): Long =
    limit.restored(cachePreferences(context).getLong(limit.key, limit.defaultBytes))

internal fun saveCacheLimit(context: PlatformContext, limit: CacheLimit, bytes: Long) {
    check(cachePreferences(context).edit().putLong(limit.key, bytes).commit())
}

internal fun configureArtworkCache() {
    SingletonImageLoader.setSafe { context ->
        ImageLoader.Builder(context)
            .components {
                add(NetEaseCoverThumbnail)
                add(NetEaseCoverKeyer)
            }
            .memoryCache { coil3.memory.MemoryCache.Builder().maxSizeBytes(readCacheLimit(context, CacheLimit.Memory)).weakReferencesEnabled(false).build() }
            .diskCache {
                DiskCache.Builder()
                    .directory(artworkCacheDirectory(context))
                    .maxSizeBytes(readCacheLimit(context, CacheLimit.Disk))
                    .build()
            }.build()
    }
}

private val thumbnailSize = Regex("([?&])param=\\d+y\\d+(?=&|#|$)")

internal fun playerCoverUrl(url: String, pixels: Int): String {
    val host = url.substringAfter("://").substringBefore('/').lowercase()
    if (!host.endsWith(".music.126.net")) return url
    return thumbnailSize.replace(url) { "${it.groupValues[1]}param=${pixels}y${pixels}" }
}

// Share decoded pixels across public CDN mirrors. Keep size, transformations and
// disk URLs distinct so existing offline entries remain readable.
internal object NetEaseCoverKeyer : Keyer<Uri> {
    override fun key(data: Uri, options: Options): String? {
        val (protocol, path, size) = publicCover.matchEntire(data.toString())?.destructured ?: return null
        return if (path.endsWith(".jpg", ignoreCase = true)) "iey-cover:$protocol$path$size" else null
    }
}

internal object NetEaseCoverThumbnail : Interceptor {
    val pixels = Extras.Key(0)
    val enabled = Extras.Key(false)
    private val sizes = intArrayOf(64, 96, 128, 192, 256, 384, 512, 640, 768, 896, 1024, 1280, 1536, 2048)
    private val thumbnailQuery = Regex("param=\\d+y\\d+")

    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
        val request = chain.request
        val url = request.data as? String ?: return chain.proceed()
        val thumbnail = (if (request.extras[enabled] == true) thumbnailUrl(url, chain.size) else null)
            ?: request.extras[pixels]?.takeIf { it > 0 }?.let { playerCoverUrl(url, it) }
            ?: url
        if (thumbnail == url) return chain.proceed()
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
        return if (query == target) data else "${data.substringBefore('?')}?$target"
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
