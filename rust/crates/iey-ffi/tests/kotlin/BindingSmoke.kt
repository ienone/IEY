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
        check(spectrumFromPcm16(48_000u, ByteArray(2048 * 4)).contentEquals(ByteArray(64)))
        println("Kotlin/JNA: Media3 spectrum bridge OK")
    }
}
