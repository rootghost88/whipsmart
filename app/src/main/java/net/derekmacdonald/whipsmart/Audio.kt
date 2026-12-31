@file:Suppress("UnsafeOptInUsageError")

package net.derekmacdonald.whipsmart

import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** Ring buffer of the mono mix of whatever is being sent to the speaker. Written on the playback thread. */
object AudioTap {
    const val SIZE = 65536
    private const val MASK = SIZE - 1L
    val ring = FloatArray(SIZE)
    @Volatile var written = 0L
    @Volatile var sampleRate = 44100

    /** Copies the n samples ending `delay` samples before the newest one (the AudioTrack buffer plays behind us). */
    fun read(dst: FloatArray, n: Int, delay: Int) {
        val end = written - delay
        for (i in 0 until n) {
            val idx = end - n + i
            dst[i] = if (idx < 0) 0f else ring[(idx and MASK).toInt()]
        }
    }

    fun clear() { java.util.Arrays.fill(ring, 0f) }
}

/** Pass-through processor that copies PCM into [AudioTap]. Unknown formats bypass it (never break playback). */
class TapProcessor(private val chain: Chain = Chain()) : BaseAudioProcessor() {
    private var channels = 2
    private var float = false

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT && inputAudioFormat.encoding != C.ENCODING_PCM_FLOAT) {
            return AudioProcessor.AudioFormat.NOT_SET
        }
        channels = max(1, inputAudioFormat.channelCount)
        float = inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT
        AudioTap.sampleRate = inputAudioFormat.sampleRate
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val pos = inputBuffer.position()
        val lim = inputBuffer.limit()
        val n = lim - pos
        if (n == 0) return
        if (!chain.tap) { replaceOutputBuffer(n).put(inputBuffer).flip(); return }
        val bps = if (float) 4 else 2
        val frame = bps * channels
        var w = AudioTap.written
        val ring = AudioTap.ring
        var i = pos
        val scale = if (float) 1f / channels else 1f / (channels * 32768f)
        while (i + frame <= lim) {
            var s = 0f
            for (c in 0 until channels) {
                s += if (float) inputBuffer.getFloat(i + 4 * c) else inputBuffer.getShort(i + 2 * c).toFloat()
            }
            ring[(w and (AudioTap.SIZE - 1L)).toInt()] = s * scale
            w++
            i += frame
        }
        AudioTap.written = w
        val out = replaceOutputBuffer(n)
        out.put(inputBuffer)
        out.flip()
    }

    override fun onFlush() { AudioTap.clear() }
}

/** FFT of the tap, shared by every visualizer and computed at most once per frame. */
object Spectrum {
    const val N = 1024
    private val re = FloatArray(N)
    private val im = FloatArray(N)
    private val win = FloatArray(N) { (0.5 - 0.5 * cos(2 * PI * it / (N - 1))).toFloat() }
    val mag = FloatArray(N / 2)
    val wave = FloatArray(N)
    private var last = 0L
    /** Seconds the audio we process runs ahead of the speaker (AudioTrack buffer). */
    var latency = 0.30f

    fun update() {
        val now = SystemClock.uptimeMillis()
        if (now - last < 12) return
        last = now
        val sr = AudioTap.sampleRate
        AudioTap.read(re, N, (sr * latency).toInt())
        System.arraycopy(re, 0, wave, 0, N)
        for (i in 0 until N) { re[i] *= win[i]; im[i] = 0f }
        fft(re, im)
        val norm = 4f / N
        for (k in 0 until N / 2) mag[k] = sqrt(re[k] * re[k] + im[k] * im[k]) * norm
    }

    /** Fills [out] with 0..1 levels in log-spaced bands from 40 Hz to 16 kHz. */
    fun bands(out: FloatArray) {
        val n = out.size
        val sr = AudioTap.sampleRate.toFloat()
        val lo = 40f
        val hi = min(16000f, sr / 2 - 1)
        for (i in 0 until n) {
            val f0 = lo * (hi / lo).pow(i.toFloat() / n)
            val f1 = lo * (hi / lo).pow((i + 1).toFloat() / n)
            val b0 = max(1, (f0 * N / sr).toInt())
            val b1 = max(b0 + 1, (f1 * N / sr).toInt())
            // band energy (not just the loudest bin) + a gentle treble tilt, since music rolls off ~3-6 dB/octave
            var e = 0f
            for (b in b0 until min(b1, N / 2)) e += mag[b] * mag[b]
            dbs[i] = 10f * log10(e + 1e-12f) + 10f * i / n
        }
        // auto-gain: the loudest band sits near the top; fast attack, slow (~4 dB/s) release, never below a noise floor
        val ref = refs.getOrPut(n) { floatArrayOf(-30f) }
        val now = SystemClock.uptimeMillis()
        val prev = times[n] ?: now
        val dtS = ((now - prev) / 1000f).coerceIn(0f, 0.2f)
        times[n] = now
        var top = -200f
        for (i in 0 until n) top = max(top, dbs[i])
        ref[0] = if (top > ref[0]) top else max(top, ref[0] - 4f * dtS)
        ref[0] = max(ref[0], -42f)
        val range = 42f
        for (i in 0 until n) out[i] = ((dbs[i] - (ref[0] - range)) / range * 0.97f).coerceIn(0f, 1f)
    }
    private val dbs = FloatArray(128)
    private val refs = HashMap<Int, FloatArray>()
    private val times = HashMap<Int, Long>()

    private fun fft(re: FloatArray, im: FloatArray) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j xor bit
            if (i < j) {
                var t = re[i]; re[i] = re[j]; re[j] = t
                t = im[i]; im[i] = im[j]; im[j] = t
            }
        }
        var len = 2
        while (len <= n) {
            val ang = -2 * PI / len
            val wr = cos(ang).toFloat()
            val wi = sin(ang).toFloat()
            var i = 0
            while (i < n) {
                var cr = 1f
                var ci = 0f
                for (k in 0 until len / 2) {
                    val a = i + k
                    val b = a + len / 2
                    val xr = re[b] * cr - im[b] * ci
                    val xi = re[b] * ci + im[b] * cr
                    re[b] = re[a] - xr; im[b] = im[a] - xi
                    re[a] += xr; im[a] += xi
                    val ncr = cr * wr - ci * wi
                    ci = cr * wi + ci * wr
                    cr = ncr
                }
                i += len
            }
            len = len shl 1
        }
    }
}
