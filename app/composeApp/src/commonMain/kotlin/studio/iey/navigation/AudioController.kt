package studio.iey.navigation

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import studio.iey.data.Availability
import studio.iey.data.StreamResolution
import studio.iey.data.TrialRange
import studio.iey.data.isDeviceSong

interface AudioController {
    fun play(id: ULong)
    fun playFrom(id: ULong, positionMs: Long) {
        play(id)
        seek(id, positionMs)
    }

    fun pause()

    fun stop()

    fun toggle(id: ULong)

    fun seek(id: ULong, positionMs: Long)

    /** Simultaneous frequency bands, ordered bass to treble (unsigned levels 0–255). */
    suspend fun waveform(id: ULong): ByteArray? = null

    fun setVolume(volume: Float)

    suspend fun synchronize(player: PlayerState)
}

/** A new selection owns each load, even when replaying the same song. Seeking and
 * pausing keep that identity so the decoder can apply them without reopening. */
abstract class RequestedAudioController internal constructor() : AudioController {
    internal class Selection(val id: ULong, private var initial: StreamResolution? = null) {
        // A decoder retry must fetch a fresh URL.
        fun takeInitial() = initial.also { initial = null }
    }

    internal fun replaceStream(previous: Request?, stream: StreamResolution, position: Long, playing: Boolean): Boolean {
        val current = requests.value
        if (current?.selection !== previous?.selection || current != null && current.selection.id != stream.songId) return false
        val at = if (current?.seekVersion != previous?.seekVersion) current?.seekMs ?: position else position
        update(Request(Selection(stream.songId, stream), current?.play ?: playing, at))
        return true
    }

    internal data class Request(val selection: Selection, val play: Boolean, val seekMs: Long? = null, val seekVersion: Long = 0)
    internal val requests = MutableStateFlow<Request?>(null)
    internal val selections = requests.map { it?.selection }.distinctUntilChanged()

    internal open fun update(request: Request?) { requests.value = request }
    override fun play(id: ULong) = update(Request(Selection(id), true))
    override fun playFrom(id: ULong, positionMs: Long) = update(Request(Selection(id), true, positionMs))
    override fun stop() = update(null)
    override fun pause() { requests.value?.let { update(it.copy(play = false)) } }
    override fun toggle(id: ULong) {
        val old = requests.value
        if (old?.selection?.id == id) update(old.copy(play = !old.play)) else play(id)
    }
    override fun seek(id: ULong, positionMs: Long) {
        val old = requests.value?.takeIf { it.selection.id == id } ?: Request(Selection(id), false)
        update(old.copy(seekMs = positionMs, seekVersion = old.seekVersion + 1))
    }

    internal suspend fun resolve(player: PlayerState, selection: Selection): Pair<StreamResolution, String>? {
        val id = selection.id
        val file = if (id.isDeviceSong) player.deviceMusic?.open()?.location(id) ?: error("找不到本地音乐文件") else null
        val stream = if (file == null) selection.takeInitial() ?: player.resolvePlayback(id)
            else StreamResolution(id, null, null, null, null, Availability.Playable)
        if (requests.value?.selection != selection) return null
        player.resolved(stream)
        check(stream.availability != Availability.Expired) { "播放链接已过期" }
        check(stream.availability != Availability.Unavailable) { "该曲目暂不可播" }
        return stream to checkNotNull(file ?: stream.url) { "音源缺少播放地址" }
    }
}

// A preview can be an excerpt whose decoder starts at zero, or a range in the full file.
internal fun TrialRange.isExcerpt(durationMs: Long?) =
    durationMs != null && durationMs >= 0 && durationMs < endMs && durationMs <= endMs - startMs + 1000

internal data class EqualizerSettings(val bands: List<Int> = List(5) { 0 }, val balance: Int = 0) {
    fun encode() = (bands + balance).joinToString(",")
    companion object {
        fun decode(text: String): EqualizerSettings {
            val values = text.split(',').map { it.toIntOrNull() ?: return EqualizerSettings() }
            if (values.size != 6 || values.take(5).any { it !in -12..12 } || values.last() !in -100..100)
                return EqualizerSettings()
            return EqualizerSettings(values.take(5), values.last())
        }
    }
}

internal interface EqualizerOutput {
    fun equalize(bands: List<Int>, balance: Int)
}
