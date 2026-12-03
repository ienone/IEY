package studio.iey.data

import androidx.compose.runtime.staticCompositionLocalOf

internal const val DeviceIdBase = 0x4000000000000000uL
internal val ULong.isDeviceSong get() = this in DeviceIdBase until (DeviceIdBase shl 1)

interface DeviceMusic {
    val songs: List<TrackSummary>
    suspend fun remove(id: ULong)
    fun location(id: ULong): String?
    suspend fun lyrics(id: ULong): LyricDocument
}

internal val LocalImportMusic = staticCompositionLocalOf<(() -> Unit)?> { null }
