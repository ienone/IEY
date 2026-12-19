package studio.iey

import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import studio.iey.data.StreamResolution
import studio.iey.data.artist
import studio.iey.navigation.RequestedAudioController
import studio.iey.navigation.RoomSeekTiming
import studio.iey.navigation.isExcerpt
import studio.iey.navigation.PlayerState

/** The service owns the decoder. Requests, MediaSession commands and player callbacks share the main looper. */
internal class AndroidAudioController(private val app: IeyApplication) : RequestedAudioController() {
    private val device = MutableStateFlow<ExoPlayer?>(null)
    private val changes = Channel<Unit>(Channel.CONFLATED)
    private var volume = 1f
    private var model: PlayerState? = null
    private var loaded: Selection? = null
    internal val envelope = AndroidWaveform()
    override suspend fun waveform(id: ULong): ByteArray? {
        val selection = loaded ?: return null
        if (selection.id != id || selection != requests.value?.selection) return null
        // Keep player state on the main looper. Only the PCM copy and FFT run on a worker.
        val bands = withContext(Dispatchers.Default) { envelope.read() }
        return bands.takeIf { loaded == selection && requests.value?.selection == selection }
    }

    private val listener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (!isPlaying) app.listening.flush()
        }
        override fun onEvents(player: Player, events: Player.Events) { changes.trySend(Unit) }
        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (!playWhenReady && reason != Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST) {
                pause()
            }
        }
    }

    fun attach(engine: ExoPlayer) {
        engine.volume = volume
        engine.addListener(listener)
        device.value = engine
    }

    fun detach(engine: ExoPlayer) {
        if (device.value !== engine) return
        engine.removeListener(listener)
        model?.syncPlayback(model?.positionMs ?: 0, false)
        update(null)
        device.value = null
    }

    override var requestedPlayId by mutableStateOf<ULong?>(null)
        private set

    internal override fun update(request: Request?) {
        super.update(request)
        requestedPlayId = request?.takeIf { it.play }?.selection?.id
        changes.trySend(Unit)
    }

    override fun play(id: ULong) = playFrom(id, 0L)

    override fun setVolume(volume: Float) {
        this.volume = volume
        device.value?.volume = volume
    }

    fun systemPlayback(play: Boolean) {
        val request = requests.value
        if (request != null) {
            if (request.play != play) model?.let { state ->
                state.together?.record(if (play) "PLAY" else "PAUSE", request.selection.id, play, state.positionMs)
            }
            update(request.copy(play = play, roomStart = null))
        }
        else if (play) model?.togglePlayback()
    }
    fun systemSeek(position: Long) { model?.seekMs(position) }
    fun systemSkip(direction: Int) { model?.skip(direction) }
    fun systemStop() {
        model?.let { it.syncPlayback(it.positionMs, false) }
        stop()
    }

    override suspend fun synchronize(player: PlayerState) {
        model = player
        selections.collectLatest { selection ->
            loaded = null
            envelope.reset()
            device.value?.let { engine ->
                engine.pause()
                engine.stop()
                if (selection == null) engine.clearMediaItems()
            }
            if (selection == null) return@collectLatest
            try {
                if (device.value == null) app.startService(Intent(app, PlaybackService::class.java))
                val engine = withTimeout(12_000) { device.filterNotNull().first() }
                val (stream, url) = resolve(player, selection) ?: return@collectLatest
                val song = player.track?.takeIf { it.id == selection.id } ?: return@collectLatest
                val media = MediaItem.Builder().setMediaId(song.id.toString()).setUri(url.replaceFirst("http://", "https://"))
                    .setMediaMetadata(MediaMetadata.Builder().setTitle(song.name).setArtist(song.artist).setAlbumTitle(song.album)
                        .setArtworkUri(song.coverUrl?.let(Uri::parse)).build()).build()
                engine.setMediaItem(media)
                engine.prepare()
                loaded = selection
                follow(engine, player, media, selection, stream)
            } catch (error: Exception) {
                if (error is CancellationException && error !is kotlinx.coroutines.TimeoutCancellationException) throw error
                if (requests.value?.selection == selection) {
                    update(null)
                    player.playbackFailed("播放失败：" + (error.localizedMessage ?: "音源无法打开"))
                }
            }
        }
    }

    private suspend fun follow(engine: ExoPlayer, player: PlayerState, item: MediaItem, selection: Selection, stream: StreamResolution) {
        val trial = stream.trialRange
        var clipped = trial == null
        var seekVersion = -1L
        val roomTiming = RoomSeekTiming()
        while (true) {
            val request = requests.value?.takeIf { it.selection == selection } ?: return
            engine.playerError?.let { throw it }
            if (engine.playbackState == Player.STATE_READY && !clipped && trial != null) {
                val duration = engine.duration
                val excerpt = trial.isExcerpt(duration)
                val start = if (excerpt) 0L else trial.startMs
                val end = start + trial.endMs - trial.startMs
                val clip = MediaItem.ClippingConfiguration.Builder().setStartPositionMs(start).setEndPositionMs(end).build()
                engine.setMediaItem(item.buildUpon().setClippingConfiguration(clip).build())
                engine.prepare()
                clipped = true
                continue
            }
            if (clipped && engine.playbackState == Player.STATE_READY) {
                if (request.seekVersion != seekVersion) {
                    val origin = trial?.startMs ?: 0L
                    val sought = ((request.targetMs() ?: origin) - origin).coerceAtLeast(0)
                    val duration = engine.duration.takeIf { it >= 0 } ?: Long.MAX_VALUE
                    val lead = if (!engine.isPlaying && trial == null) roomTiming.begin(request, duration - sought) else 0L
                    if (sought > 0 || request.seekMs != null) engine.seekTo((sought + lead).coerceAtMost(duration))
                    seekVersion = request.seekVersion
                }
                if (engine.playWhenReady != request.play) engine.playWhenReady = request.play
            }
            if (clipped && seekVersion >= 0) {
                val position = (trial?.startMs ?: 0) + engine.currentPosition
                val playing = engine.isPlaying
                if (playing) roomTiming.observe(request, position)
                player.syncPlayback(position, playing)
            }
            if (request.play && engine.playbackState == Player.STATE_ENDED) {
                player.finishTrack()
                return
            }
            if (engine.isPlaying) withTimeoutOrNull(200L) { changes.receive() }
            else changes.receive()
        }
    }
}
