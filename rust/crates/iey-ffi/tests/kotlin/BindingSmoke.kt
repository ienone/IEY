import studio.iey.bindings.*
import kotlinx.coroutines.*

fun main() = runBlocking {
    IeyCore().use { core ->
        check(core.profile() == null)
        check(runCatching { core.dailyRecommendSongs() }.exceptionOrNull() is BridgeException.LoginRequired)
        val list = core.personalizedPlaylists(1u).single()
        check(!list.coverUrl.isNullOrBlank())
        val detail = core.playlistDetail(list.id, 0u, 1u)
        check(detail.coverUrl == detail.summary.coverUrl && detail.tracks.isNotEmpty())
        val stream = core.resolveStream(347230uL, Quality.STANDARD)
        println("Kotlin/JNA: discovery + playlist detail + typed login error OK; stream=${stream.availability}")
        DesktopAudioEngine().use { engine ->
            engine.setVolume(0f)
            engine.loadUrl(checkNotNull(stream.url))
            check(engine.snapshot().state == PlaybackState.Ready)
            engine.play()
            withTimeout(6000) { while (engine.snapshot().positionMs < 120uL) delay(10) }
            engine.pause()
            val paused = engine.snapshot()
            delay(80)
            check(engine.snapshot().state == PlaybackState.Paused && engine.snapshot().positionMs == paused.positionMs)
            engine.seekMs(1200uL)
            check(engine.snapshot().positionMs == 1200uL)
            engine.play()
            withTimeout(6000) { while (engine.snapshot().positionMs <= 1320uL) delay(10) }
            engine.pause()
            println("Kotlin/JNA + CoreAudio: paused=${paused.positionMs}ms, after seek=${engine.snapshot().positionMs}ms, duration=${paused.durationMs}ms")
        }
    }
}
