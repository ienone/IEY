package studio.iey

import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.TeeAudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

/** A 64-bin pre-volume RMS envelope. Only an on-screen FM meter requests samples. */
@OptIn(UnstableApi::class)
internal class AndroidWaveform : TeeAudioProcessor.AudioBufferSink {
    private val levels = ByteArray(64)
    @Volatile private var wantedUntil = 0L
    private var encoding = C.ENCODING_INVALID
    private var binSize = 1
    private var count = 0
    private var energy = 0.0
    private var cursor = 0

    @Synchronized
    override fun flush(sampleRateHz: Int, channelCount: Int, encoding: Int) {
        this.encoding = encoding
        binSize = (sampleRateHz / 50 * channelCount).coerceAtLeast(1)
        reset()
    }

    @Synchronized
    fun reset() {
        levels.fill(0)
        count = 0
        cursor = 0
        energy = 0.0
        wantedUntil = 0L
    }

    @Synchronized
    fun read(): ByteArray {
        val now = SystemClock.elapsedRealtime()
        if (now > wantedUntil) reset()
        wantedUntil = now + 300
        return ByteArray(levels.size) { levels[(cursor + it) % levels.size] }
    }

    override fun handleBuffer(buffer: ByteBuffer) {
        if (SystemClock.elapsedRealtime() > wantedUntil) return
        synchronized(this) {
            if (encoding != C.ENCODING_PCM_16BIT && encoding != C.ENCODING_PCM_FLOAT) return
            val data = buffer.duplicate().order(ByteOrder.nativeOrder())
            while (data.hasRemaining()) {
                val sample = if (encoding == C.ENCODING_PCM_FLOAT) data.float else data.short / 32768f
                energy += (sample * sample).toDouble()
                if (++count >= binSize) {
                    levels[cursor] = (sqrt(energy / count) * 255).toInt().coerceIn(0, 255).toByte()
                    cursor = (cursor + 1) % levels.size
                    count = 0
                    energy = 0.0
                }
            }
        }
    }
}
