package studio.iey.feature

import coil3.PlatformContext
import coil3.disk.DiskCache
import java.io.File
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.channels.OverlappingFileLockException
import java.nio.file.Files
import java.nio.file.StandardOpenOption
import okio.Path
import okio.Path.Companion.toOkioPath

internal fun artworkCacheDirectory(context: PlatformContext): Path {
    val userDirectory = File(System.getProperty("user.home"))
    val os = System.getProperty("os.name").lowercase()
    val root = when {
        os.startsWith("mac") -> userDirectory.resolve("Library/Caches")
        os.startsWith("windows") -> System.getenv("LOCALAPPDATA")?.let(::File) ?: userDirectory.resolve("AppData/Local")
        else -> System.getenv("XDG_CACHE_HOME")?.let(::File)?.takeIf(File::isAbsolute) ?: userDirectory.resolve(".cache")
    }
    return root.resolve("studio.iey/artwork").toOkioPath()
}

internal fun openArtworkDiskCache(directory: Path, capacity: Long = CacheLimit.Disk.defaultBytes): DiskCache? {
    val folder = directory.toFile().toPath()
    // Coil journals require a single writer, including when two desktop windows run in separate processes.
    return try {
        Files.createDirectories(folder.parent)
        val channel = FileChannel.open(folder.resolveSibling("artwork.lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE)
        try {
            if (channel.tryLock() == null) {
                channel.close()
                null
            } else {
                val cache = buildArtworkDiskCache(directory, capacity)
                object : DiskCache by cache {
                    override fun shutdown() {
                        try { cache.shutdown() } finally { channel.close() }
                    }
                }
            }
        } catch (error: Exception) {
            channel.close()
            throw error
        }
    } catch (_: OverlappingFileLockException) { null } catch (_: IOException) { null }
}

private val cachePreferences by lazy { java.util.prefs.Preferences.userRoot().node("studio/iey/artwork") }

internal fun readCacheLimit(context: PlatformContext, limit: CacheLimit): Long =
    limit.restored(cachePreferences.getLong(limit.key, limit.defaultBytes))

internal fun saveCacheLimit(context: PlatformContext, limit: CacheLimit, bytes: Long) {
    cachePreferences.putLong(limit.key, bytes)
    cachePreferences.flush()
}
