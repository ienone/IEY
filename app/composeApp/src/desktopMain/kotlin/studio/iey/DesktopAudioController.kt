package studio.iey

import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.concurrent.read
import kotlin.concurrent.write
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import studio.iey.bindings.DesktopAudioEngine
import studio.iey.bindings.PlaybackState
import studio.iey.data.isDeviceSong
import studio.iey.data.StreamResolution
import studio.iey.navigation.RequestedAudioController
import studio.iey.navigation.isExcerpt
import studio.iey.navigation.PlayerState

class DesktopAudioController internal constructor(private val openDevice: () -> DesktopAudioEngine) :
    RequestedAudioController(), studio.iey.navigation.EqualizerOutput, AutoCloseable {
    constructor() : this({ DesktopAudioEngine() })
    constructor(engine: DesktopAudioEngine) : this({ engine }) {
        device = lazyOf(engine)
        replaceable = false
    }

    private var device = lazy(openDevice)
    private var replaceable = true

    private val lifetime = ReentrantReadWriteLock()
    private var closed = false
    @Volatile private var synced: Request? = null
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

    override suspend fun waveform(id: ULong): ByteArray? =
        withContext(Dispatchers.Default) { readSpectrum(id) }

    private fun readSpectrum(id: ULong): ByteArray? = lifetime.read {
        if (closed) return null
        val selection = requests.value?.selection ?: return null
        if (selection.id != id || selection != synced?.selection) return null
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

    override suspend fun synchronize(player: PlayerState) {
        selections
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
                            // A seek that failed before the next snapshot is still pending.
                            // Only resume from the displayed clock when it reflects this seek.
                            val last = synced
                            if (last?.selection == selection && last.seekVersion == current.seekVersion)
                                requests.compareAndSet(current, current.copy(seekMs = player.positionMs))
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
                    synced = null
                }
            }
    }

    private fun Exception.isTransientStreamFailure(): Boolean {
        val detail = message.orEmpty().lowercase()
        return listOf("disconnect", "connection", "timed out", "timeout", "http audio", "audio range",
            "unexpected eof", "broken pipe", "audio http 5").any(detail::contains)
    }

    private suspend fun openAndFollow(player: PlayerState, selection: Selection, attempt: Int) {
        val (stream, url) = resolve(player, selection) ?: return
        val duration = if (selection.id.isDeviceSong) prepare(url, local = true) else prepare(mediaUrl(url, attempt))
        if (requests.value?.selection != selection) return
        follow(player, selection, stream, duration)
    }

    private fun mediaUrl(url: String, attempt: Int): String {
        // NetEase can return a plain HTTP CDN URL. Try TLS on the first load and
        // keep the originally signed URL available on retry.
        val uri = java.net.URI(url)
        val host = uri.host.orEmpty()
        return if (attempt != 1 && uri.scheme == "http" &&
            (host.endsWith(".music.126.net") || host.endsWith(".music.163.com"))) {
            "https:" + url.substringAfter(':')
        } else url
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
            synced = null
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
        val origin = if (trial != null && trial.isExcerpt(durationMs)) trial.startMs else 0L
        var seekVersion = -1L
        while (true) {
            val request = requests.value?.takeIf { it.selection == selection } ?: return
            val snapshot =
                withOpenDevice {
                    val engine = device.value
                    if (request.seekVersion != seekVersion) {
                        val target = request.targetMs() ?: trial?.startMs ?: 0L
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
            synced = request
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
            synced = null
            if (device.isInitialized()) device.value.close()
        }
    }
}
