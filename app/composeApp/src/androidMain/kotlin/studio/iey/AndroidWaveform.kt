package studio.iey

import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.TeeAudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import studio.iey.bindings.spectrumFromPcm16

/** Retains the most recent stereo PCM window while the FM spectrum is visible. */
@OptIn(UnstableApi::class)
internal class AndroidWaveform : TeeAudioProcessor.AudioBufferSink {
    private val window = ByteArray(2048 * 4)
    private val readWindow = ByteArray(window.size)
    @Volatile private var wantedUntil = 0L
    private var sampleRate = 0
    private var channels = 0
    private var encoding = C.ENCODING_INVALID
    private var cursor = 0
    private var filled = 0

    @Synchronized
    override fun flush(sampleRateHz: Int, channelCount: Int, encoding: Int) {
        sampleRate = sampleRateHz
        channels = channelCount
        this.encoding = encoding
        reset()
    }

    @Synchronized
    fun reset() {
        filled = 0
        cursor = 0
        wantedUntil = 0L
    }

    fun read(): ByteArray = synchronized(readWindow) {
        val rate = synchronized(this) {
            val now = SystemClock.elapsedRealtime()
            if (now > wantedUntil) reset()
            wantedUntil = now + 300
            if (filled < window.size) return byteArrayOf()
            window.copyInto(readWindow, 0, cursor, window.size)
            window.copyInto(readWindow, window.size - cursor, 0, cursor)
            sampleRate
        }
        spectrumFromPcm16(rate.toUInt(), readWindow)
    }

    override fun handleBuffer(buffer: ByteBuffer) {
        if (SystemClock.elapsedRealtime() > wantedUntil) return
        synchronized(this) {
            val sampleBytes = when (encoding) {
                C.ENCODING_PCM_16BIT -> 2
                C.ENCODING_PCM_FLOAT, C.ENCODING_PCM_32BIT -> 4
                C.ENCODING_PCM_24BIT -> 3
                else -> return
            }
            if (channels <= 0) return
            val data = buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
            val stride = sampleBytes * channels
            val frames = data.remaining() / stride
            data.position(data.position() + (frames - window.size / 4).coerceAtLeast(0) * stride)
            if (encoding == C.ENCODING_PCM_16BIT && channels == 2) {
                val bytes = data.remaining() / stride * stride
                val first = minOf(bytes, window.size - cursor)
                data.get(window, cursor, first)
                data.get(window, 0, bytes - first)
                cursor = (cursor + bytes) % window.size
                filled = (filled + bytes).coerceAtMost(window.size)
                return
            }
            while (data.remaining() >= stride) {
                var left = 0
                var right = 0
                for (channel in 0 until channels) {
                    val sample = when (encoding) {
                        C.ENCODING_PCM_FLOAT -> (data.float.coerceIn(-1f, 1f) * 32767f).toInt()
                        C.ENCODING_PCM_32BIT -> data.int shr 16
                        C.ENCODING_PCM_24BIT -> { data.get(); data.short.toInt() }
                        else -> data.short.toInt()
                    }
                    if (channel % 2 == 0) left += sample else right += sample
                }
                left /= (channels + 1) / 2
                right = if (channels == 1) left else right / (channels / 2)
                window[cursor] = left.toByte()
                window[cursor + 1] = (left shr 8).toByte()
                window[cursor + 2] = right.toByte()
                window[cursor + 3] = (right shr 8).toByte()
                cursor = (cursor + 4) % window.size
                filled = (filled + 4).coerceAtMost(window.size)
            }
        }
    }
}
