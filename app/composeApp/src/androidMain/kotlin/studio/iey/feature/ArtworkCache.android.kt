package studio.iey.feature

import coil3.PlatformContext
import coil3.disk.DiskCache
import okio.Path
import okio.Path.Companion.toOkioPath

internal actual fun artworkCacheDirectory(context: PlatformContext): Path =
    context.cacheDir.resolve("artwork").toOkioPath()

internal actual fun openArtworkDiskCache(directory: Path): DiskCache? = buildArtworkDiskCache(directory)
