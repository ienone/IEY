package studio.iey.navigation

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlin.time.TimeMark
import studio.iey.data.Availability
import studio.iey.data.StreamResolution
import studio.iey.data.isDeviceSong

/** A new selection owns each load, even when replaying the same song. Seeking and
 * pausing keep that identity so the decoder can apply them without reopening. */
abstract class AudioController internal constructor() {
    open val requestedPlayId: ULong? get() = null
    open suspend fun waveform(id: ULong): ByteArray? = null
    abstract fun setVolume(volume: Float)
    abstract suspend fun synchronize(player: PlayerState)

    private val commands = createTransport()
    internal class Selection(val id: ULong, private var initial: StreamResolution? = null, val token: ULong = 0uL) {
        // A decoder retry must fetch a fresh URL.
        fun takeInitial() = initial.also { initial = null }
    }

    internal fun replaceStream(previous: Request?, stream: StreamResolution, position: Long, playing: Boolean): Boolean {
        val current = requests.value
        if (current?.selection !== previous?.selection || current != null && current.selection.id != stream.songId) return false
        val next = commands.switchStream(current, previous, stream, position, playing) ?: return false
        update(next)
        return true
    }

    internal data class Request(
        val selection: Selection,
        val play: Boolean,
        val seekMs: Long? = null,
        val seekVersion: Long = 0,
        val roomStart: TimeMark? = null,
    ) {
        // Only a running room advances while the stream is resolving. Each
        // decoder reads this target once per seekVersion, just before seeking.
        fun targetMs(): Long? = seekMs?.let { it + (roomStart?.elapsedNow()?.inWholeMilliseconds ?: 0L) }
    }
    internal val requests = MutableStateFlow<Request?>(null)
    internal val selections = requests.map { it?.selection }.distinctUntilChanged()

    internal open fun update(request: Request?) { requests.value = request }
    private fun send(command: AudioCommand, id: ULong, seek: Long? = null, roomPlaying: Boolean = false) {
        update(commands.send(requests.value, command, id, seek, roomPlaying))
    }

    open fun play(id: ULong) = send(AudioCommand.PLAY, id)
    fun playFrom(id: ULong, positionMs: Long) = send(AudioCommand.PLAY, id, positionMs)
    fun stop() { commands.stop(); update(null) }
    internal fun followRoom(id: ULong, position: Long, playing: Boolean) =
        send(AudioCommand.FOLLOW_ROOM, id, position, playing)

    fun pause() {
        val current = requests.value ?: return
        update(commands.send(current, AudioCommand.PAUSE, current.selection.id, null, false))
    }

    fun toggle(id: ULong) = send(AudioCommand.TOGGLE, id)
    fun seek(id: ULong, positionMs: Long) = send(AudioCommand.SEEK, id, positionMs)

    internal suspend fun resolve(player: PlayerState, selection: Selection): Pair<StreamResolution, String>? {
        val id = selection.id
        val file = if (id.isDeviceSong) player.deviceMusic.open().location(id) ?: error("找不到本地音乐文件") else null
        val stream = if (file == null) selection.takeInitial() ?: player.resolvePlayback(id)
            else StreamResolution(id, null, null, null, null, Availability.Playable)
        if (requests.value?.selection != selection) return null
        player.resolved(stream)
        check(stream.availability != Availability.Expired) { "播放链接已过期" }
        check(stream.availability != Availability.Unavailable) { "该曲目暂不可播" }
        return stream to checkNotNull(file ?: stream.url) { "音源缺少播放地址" }
    }
}

// One estimator per open decoder. On Android the audio clock can stand still
// briefly even after READY. Measure the best progress of several samples to
// avoid treating the player's coarse position updates as extra startup time.
internal class RoomSeekTiming {
    private var estimate = 0L
    private var applied = 0L
    private var best = Long.MAX_VALUE
    private var samples = 0
    private var observed: AudioController.Request? = null

    fun begin(request: AudioController.Request, remaining: Long): Long {
        observed = request.takeIf { it.play && it.roomStart != null && remaining > 2000 }
        best = Long.MAX_VALUE
        samples = 0
        applied = if (observed == null) 0L else estimate
        return applied
    }

    fun observe(request: AudioController.Request, position: Long) {
        if (observed == null) return
        if (observed !== request) { observed = null; return }
        val delay = (request.targetMs() ?: return) + applied - position
        // Skip the immediate seek acknowledgement. Learn from the following
        // second only. Never chase a rebuffer or seek again during playback.
        if (samples++ == 0) return
        best = minOf(best, delay)
        if (samples >= 6) {
            estimate = if (best in 1..600) best.coerceAtMost(400L) else 0L
            observed = null
        }
    }
}

internal enum class AudioCommand { PLAY, PAUSE, TOGGLE, SEEK, FOLLOW_ROOM }
internal interface TransportCommands {
    fun send(current: AudioController.Request?, command: AudioCommand, id: ULong, seek: Long?,
             roomPlaying: Boolean): AudioController.Request
    fun switchStream(current: AudioController.Request?, previous: AudioController.Request?,
                     stream: StreamResolution, position: Long, playing: Boolean): AudioController.Request?
    fun stop()
}
