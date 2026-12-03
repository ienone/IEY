package studio.iey.data

import androidx.compose.runtime.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal const val DeviceIdBase = 0x4000000000000000uL
internal val ULong.isDeviceSong get() = this in DeviceIdBase until (DeviceIdBase shl 1)

data class DeviceTags(val title: String, val artist: String, val album: String, val duration: Long,
    val artwork: ByteArray? = null)

interface DeviceMusic {
    suspend fun add(locations: List<String>, read: (String) -> DeviceTags): Int
    val songs: List<TrackSummary>
    suspend fun remove(id: ULong)
    fun location(id: ULong): String?
    suspend fun lyrics(id: ULong): LyricDocument
}

// A restored queue, lyrics and an import can all request the same index at once.
class DeviceMusicSource(private val load: suspend () -> DeviceMusic) {
    private val lock = Mutex()
    internal var library by mutableStateOf<DeviceMusic?>(null)
        private set

    internal suspend fun open(): DeviceMusic = library ?: lock.withLock {
        library ?: load().also { library = it }
    }
}

internal val LocalImportMusic = staticCompositionLocalOf<(() -> Unit)?> { null }
