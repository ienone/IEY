package studio.iey.data

import androidx.compose.runtime.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal const val DeviceIdBase = 0x4000000000000000uL
internal val ULong.isDeviceSong get() = this in DeviceIdBase until (DeviceIdBase shl 1)

data class DeviceTags(val title: String, val artist: String, val album: String, val duration: Long,
    val artwork: ByteArray? = null)

// A restored queue, lyrics and an import can all request the same index at once.
class DeviceMusicSource internal constructor(private val load: suspend () -> FileMusicLibrary) {
    private val lock = Mutex()
    internal var library by mutableStateOf<FileMusicLibrary?>(null)
        private set

    internal suspend fun open(): FileMusicLibrary = library ?: lock.withLock {
        library ?: load().also { library = it }
    }
}

internal val LocalImportMusic = staticCompositionLocalOf<(() -> Unit)?> { null }

internal val LocalImportLyrics = staticCompositionLocalOf<((ULong) -> Unit)?> { null }
