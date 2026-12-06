package studio.iey.feature

import coil3.PlatformContext
import coil3.disk.DiskCache
import okio.Path
import okio.Path.Companion.toOkioPath

internal actual fun artworkCacheDirectory(context: PlatformContext): Path =
    context.cacheDir.resolve("artwork").toOkioPath()

internal actual fun openArtworkDiskCache(directory: Path, capacity: Long): DiskCache? = buildArtworkDiskCache(directory, capacity)

private fun cachePreferences(context: PlatformContext) = context.getSharedPreferences("artwork_limits", 0)

internal actual fun readCacheLimit(context: PlatformContext, limit: CacheLimit): Long =
    limit.restored(cachePreferences(context).getLong(limit.key, limit.defaultBytes))

internal actual fun saveCacheLimit(context: PlatformContext, limit: CacheLimit, bytes: Long) {
    check(cachePreferences(context).edit().putLong(limit.key, bytes).commit())
}
