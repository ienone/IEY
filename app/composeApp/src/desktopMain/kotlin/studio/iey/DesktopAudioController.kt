package studio.iey

import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.concurrent.read
import kotlin.concurrent.write
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import studio.iey.bindings.DesktopAudioEngine
import studio.iey.bindings.PlaybackState
import studio.iey.data.Availability
import studio.iey.data.isDeviceSong
import studio.iey.data.StreamResolution
import studio.iey.navigation.AudioController
import studio.iey.navigation.PlayerState

class DesktopAudioController internal constructor(private val openDevice: () -> DesktopAudioEngine) :
    AudioController, studio.iey.navigation.EqualizerOutput, AutoCloseable {
    constructor() : this({ DesktopAudioEngine() })
    constructor(engine: DesktopAudioEngine) : this({ engine }) {
        device = lazyOf(engine)
        replaceable = false
    }

    private var device = lazy(openDevice)
    private var replaceable = true

    private data class Selection(val id: ULong, val generation: Long)

    private data class Request(
        val selection: Selection,
        val play: Boolean,
        val seekMs: Long? = null,
        val seekVersion: Long = 0,
    )

    private val requests = MutableStateFlow<Request?>(null)
    private val lifetime = ReentrantReadWriteLock()
    private var closed = false
    @Volatile private var loadedSelection: Selection? = null
    private var generation = 0L
    private var outputVolume = 1f
    private var bands = List(5) { 0.toByte() }
    private var balance: Byte = 0

    override fun equalize(bands: List<Int>, balance: Int) {
        lifetime.read {
            if (closed) return
            synchronized(this) {
                this.bands = bands.map(Int::toByte)
                this.balance = balance.toByte()
                if (device.isInitialized()) device.value.setEqualizer(this.bands, this.balance)
            }
        }
    }

    override fun setVolume(volume: Float) {
        lifetime.read {
            if (closed) return
            synchronized(this) {
                outputVolume = volume
                if (device.isInitialized()) device.value.setVolume(volume)
            }
        }
    }

    @Synchronized
    private fun applyVolumeAfterOpen(engine: DesktopAudioEngine) {
        engine.setEqualizer(bands, balance)
        if (outputVolume != 1f) engine.setVolume(outputVolume)
    }

    override fun play(id: ULong) {
        requests.value = Request(Selection(id, ++generation), play = true)
    }

    override fun playFrom(id: ULong, positionMs: Long) {
        requests.value = Request(Selection(id, ++generation), play = true, seekMs = positionMs)
    }

    override fun pause() {
        requests.value?.let { requests.value = it.copy(play = false) }
    }

    override fun stop() {
        requests.value = null
    }

    override suspend fun waveform(id: ULong): ByteArray? =
        withContext(Dispatchers.Default) { readSpectrum(id) }

    private fun readSpectrum(id: ULong): ByteArray? = lifetime.read {
        if (closed) return null
        val selection = requests.value?.selection ?: return null
        if (selection.id != id || selection != loadedSelection) return null
        device.value.waveform().takeIf { requests.value?.selection == selection }
    }

    // A decoder operation may outlive cancellation while Rust opens or seeks a stream.
    private suspend inline fun <T> withOpenDevice(crossinline use: () -> T): T =
        withContext(Dispatchers.IO) {
            lifetime.read {
                if (closed) throw CancellationException("播放器已关闭")
                use()
            }
        }

    override fun toggle(id: ULong) {
        val current = requests.value
        if (current == null || current.selection.id != id) play(id)
        else requests.value = current.copy(play = !current.play)
    }

    override fun seek(id: ULong, positionMs: Long) {
        val current =
            requests.value?.takeIf { it.selection.id == id }
                ?: Request(Selection(id, ++generation), play = false)
        requests.value = current.copy(seekMs = positionMs, seekVersion = current.seekVersion + 1)
    }

    override suspend fun synchronize(player: PlayerState) {
        requests
            .map { it?.selection }
            .distinctUntilChanged()
            .collectLatest { selection ->
                try {
                    pausePrevious()
                    if (selection == null) return@collectLatest
                    var attempt = 0
                    while (requests.value?.selection == selection) {
                        try {
                            openAndFollow(player, selection, attempt)
                            break
                        } catch (error: Exception) {
                            if (error is CancellationException || attempt >= 2 || !error.isTransientStreamFailure()) throw error
                            val current = requests.value?.takeIf { it.selection == selection } ?: break
                            val target = if (loadedSelection == selection) player.positionMs else current.seekMs
                            requests.compareAndSet(current, current.copy(seekMs = target, seekVersion = current.seekVersion + 1))
                            releaseFailedDevice()
                            kotlinx.coroutines.delay(350L * ++attempt)
                        }
                    }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (error: Exception) {
                    try {
                        releaseFailedDevice()
                    } catch (pauseError: Exception) {
                        if (pauseError is CancellationException) throw pauseError
                        error.addSuppressed(pauseError)
                    }
                    error.printStackTrace()
                    if (requests.value?.selection == selection) {
                        requests.value = null
                        player.playbackFailed(
                            "播放失败：" +
                                if (error.isTransientStreamFailure()) "音源连接中断，请重试或切歌"
                                else error.message.orEmpty().ifBlank { error.javaClass.simpleName }
                        )
                    }
                } finally {
                    loadedSelection = null
                }
            }
    }

    private fun Exception.isTransientStreamFailure(): Boolean {
        val detail = message.orEmpty().lowercase()
        return listOf("disconnect", "connection", "timed out", "timeout", "http audio", "audio range",
            "unexpected eof", "broken pipe", "audio http 5").any(detail::contains)
    }

    private suspend fun openAndFollow(player: PlayerState, selection: Selection, attempt: Int) {
        if (selection.id.isDeviceSong) {
            val path = player.deviceMusic?.open()?.location(selection.id) ?: error("找不到本地音乐文件")
            if (requests.value?.selection != selection) return
            val stream = StreamResolution(selection.id, null, null, null, null, Availability.Playable)
            player.resolved(stream)
            val duration = prepare(path, local = true)
            if (requests.value?.selection != selection) return
            loadedSelection = selection
            follow(player, selection, stream, duration)
            return
        }
        val stream = player.resolvePlayback(selection.id)
        if (requests.value?.selection != selection) return
        player.resolved(stream)
        val url =
            when (stream.availability) {
                Availability.Expired -> error("播放链接已过期")
                Availability.Unavailable -> error("该曲目暂不可播")
                else -> checkNotNull(stream.url) { "音源缺少播放地址" }
            }
        // NetEase can return a plain HTTP CDN URL. Try TLS on the first load and
        // keep the originally signed URL available on retry.
        val uri = java.net.URI(url)
        val host = uri.host.orEmpty()
        val mediaUrl = if (attempt != 1 && uri.scheme == "http" &&
            (host.endsWith(".music.126.net") || host.endsWith(".music.163.com"))) {
            "https:" + url.substringAfter(':')
        } else url
        val duration = prepare(mediaUrl)
        loadedSelection = selection
        follow(player, selection, stream, duration)
    }

    private fun prepareEngine(engine: DesktopAudioEngine, url: String, local: Boolean): Long? {
        applyVolumeAfterOpen(engine)
        if (local) engine.loadFile(url) else engine.loadUrl(url)
        return engine.snapshot().durationMs?.toLong()
    }

    private suspend fun prepare(url: String, local: Boolean = false): Long? {
        if (!replaceable) return withOpenDevice { prepareEngine(device.value, url, local) }
        // Native HTTP reads block. A new selection must be able to open its own
        // decoder while the old CDN connection is still waiting for headers.
        return suspendCancellableCoroutine { continuation ->
            val owner = lifetime.read {
                if (closed) throw CancellationException("播放器已关闭")
                device
            }
            val workerDone = java.util.concurrent.CompletableFuture<Unit>()
            continuation.invokeOnCancellation {
                val detached = lifetime.write {
                    if (device !== owner || closed) false else {
                        device = lazy(openDevice)
                        true
                    }
                }
                if (detached) workerDone.thenRunAsync { if (owner.isInitialized()) owner.value.close() }
            }
            Dispatchers.IO.dispatch(EmptyCoroutineContext) {
                try {
                    if (continuation.isActive) continuation.resumeWith(runCatching {
                        val engine = lifetime.read {
                            if (closed || device !== owner) throw CancellationException("播放请求已切换")
                            owner.value
                        }
                        prepareEngine(engine, url, local)
                    })
                } finally {
                    workerDone.complete(Unit)
                }
            }
        }
    }

    private suspend fun releaseFailedDevice() = withContext(Dispatchers.IO) {
        lifetime.write {
            loadedSelection = null
            if (!replaceable || closed) return@write
            val previous = device
            device = lazy(openDevice)
            if (previous.isInitialized()) previous.value.close()
        }
    }

    private suspend fun pausePrevious() =
        withOpenDevice {
            if (device.isInitialized() && device.value.snapshot().state == PlaybackState.Playing)
                device.value.pause()
        }

    private suspend fun follow(
        player: PlayerState,
        selection: Selection,
        stream: StreamResolution,
        durationMs: Long?,
    ) {
        val trial = stream.trialRange
        // Some preview URLs contain just the excerpt. Their decoder clock starts at zero.
        val origin =
            if (
                trial != null &&
                    durationMs != null &&
                    durationMs < trial.endMs &&
                    durationMs <= trial.endMs - trial.startMs + 1000
            )
                trial.startMs
            else 0L
        var seekVersion = -1L
        while (true) {
            val request = requests.value?.takeIf { it.selection == selection } ?: return
            val snapshot =
                withOpenDevice {
                    val engine = device.value
                    if (request.seekVersion != seekVersion) {
                        val target = request.seekMs ?: trial?.startMs ?: 0L
                        val absolute =
                            target.coerceIn(trial?.startMs ?: 0, trial?.endMs ?: Long.MAX_VALUE)
                        val relative = (absolute - origin).coerceIn(0, durationMs ?: Long.MAX_VALUE)
                        if (relative != 0L || request.seekMs != null)
                            engine.seekMs(relative.toULong())
                        seekVersion = request.seekVersion
                    }
                    val before = engine.snapshot()
                    if (requests.value != request) return@withOpenDevice before
                    when {
                        request.play &&
                            (before.state == PlaybackState.Paused ||
                                before.state == PlaybackState.Ready) -> engine.play()
                        !request.play && before.state == PlaybackState.Playing -> engine.pause()
                        else -> return@withOpenDevice before
                    }
                    engine.snapshot()
                }
            if (requests.value != request) continue
            val status = snapshot.state
            if (status is PlaybackState.Failed) error(status.message)
            val position = origin + snapshot.positionMs.toLong()
            player.syncPlayback(position, status == PlaybackState.Playing)
            if (
                request.play &&
                    (status == PlaybackState.Ended || trial != null && position >= trial.endMs)
            ) {
                player.finishTrack()
                return
            }
            // A paused decoder has no clock to sample. Controls wake either wait immediately.
            if (request.play) withTimeoutOrNull(200) { requests.first { it != request } }
            else requests.first { it != request }
        }
    }

    override fun close() {
        lifetime.write {
            if (closed) return
            closed = true
            requests.value = null
            loadedSelection = null
            if (device.isInitialized()) device.value.close()
        }
    }
}
