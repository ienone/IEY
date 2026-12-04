package studio.iey

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.snapshotFlow
import com.sun.jna.Callback
import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Platform
import java.awt.EventQueue
import kotlin.math.abs
import studio.iey.data.TrackSummary
import studio.iey.navigation.PlayerState

internal interface MacMediaApi : Library {
    fun interface Transport : Callback { fun invoke(command: Int, seconds: Double) }
    fun iey_media_listen(command: Transport)
    fun iey_media_update(title: String, artist: String, album: String, cover: String?, duration: Double,
                         position: Double, playing: Int)
    fun iey_media_clear()
}

private data class SystemTrack(val song: TrackSummary?, val playing: Boolean, val position: Long)

@Composable
internal fun MacMediaSession(s: PlayerState) {
    if (!Platform.isMac() || !s.systemMedia) return
    LaunchedEffect(s) {
        val api by lazy { Native.load("iey_ffi", MacMediaApi::class.java) }
        var listening = false
        var previous: SystemTrack? = null
        var publishedAt = 0L
        val callback = MacMediaApi.Transport { command, seconds ->
            EventQueue.invokeLater {
                if (listening && s.track != null) when (command) {
                    0 -> if (!s.playing) s.togglePlayback()
                    1 -> if (s.playing) s.togglePlayback()
                    2 -> s.togglePlayback()
                    3 -> s.skip(-1)
                    4 -> s.skip(1)
                    5 -> if (seconds.isFinite()) s.seekMs((seconds * 1000).toLong())
                }
            }
        }
        try {
            snapshotFlow { SystemTrack(s.track, s.playing, s.positionMs) }.collect { now ->
                val song = now.song
                if (song == null) {
                    if (listening) api.iey_media_clear()
                    previous = null
                    listening = false
                    return@collect
                }
                if (!listening) {
                    if (!now.playing) return@collect
                    api.iey_media_listen(callback)
                    listening = true
                }
                val clock = System.nanoTime()
                val last = previous
                val elapsed = if (last?.playing == true) (clock - publishedAt) / 1_000_000 else 0
                if (last?.song == song && last.playing == now.playing && abs(now.position - last.position - elapsed) < 1000) return@collect
                val artwork = song.coverUrl?.replaceFirst("http://", "https://")?.let { url ->
                    if ("?" in url) url else "$url?param=400y400"
                }
                api.iey_media_update(song.name, song.artists.joinToString(" / "), song.album, artwork,
                    song.durationMs / 1000.0, now.position / 1000.0, if (now.playing) 1 else 0)
                previous = now
                publishedAt = clock
            }
        } finally {
            if (listening) api.iey_media_clear()
            listening = false
            java.lang.ref.Reference.reachabilityFence(callback)
        }
    }
}
