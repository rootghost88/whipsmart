@file:Suppress("UnsafeOptInUsageError")

package net.derekmacdonald.whipsmart

import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.C
import androidx.media3.common.Tracks
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.tanh

/** Playback options that live in the service: crossfade length and volume levelling. */
object Fx {
    /** Crossfade between songs, ms (0 = off). */
    @Volatile var crossfadeMs = 0L; private set
    @Volatile var leveling = false; private set
    /** ReplayGain track gain of the playing song, if it's tagged; null = level adaptively. */
    @Volatile var trackGainDb: Float? = null
    /** Gain the leveler is applying right now (dB), so a crossfade can hold the outgoing song's level. */
    @Volatile var appliedDb = 0f

    var xfSeconds by mutableIntStateOf(0); private set
    var levelOn by mutableStateOf(false); private set
    private var prefs: SharedPreferences? = null

    fun load(p: SharedPreferences) {
        if (prefs != null) return
        prefs = p
        crossfadeMs = p.getInt("xf", 0) * 1000L; xfSeconds = p.getInt("xf", 0)
        leveling = p.getBoolean("level", false); levelOn = leveling
    }

    fun setCrossfade(sec: Int) { crossfadeMs = sec * 1000L; xfSeconds = sec; prefs?.edit()?.putInt("xf", sec)?.apply() }
    fun setLeveling(on: Boolean) { leveling = on; levelOn = on; prefs?.edit()?.putBoolean("level", on)?.apply() }

    private val RG = Regex("""REPLAYGAIN_TRACK_GAIN\D*?([-+]?\d+(?:\.\d+)?)""", RegexOption.IGNORE_CASE)

    /** Pulls REPLAYGAIN_TRACK_GAIN out of ID3 TXXX / Vorbis comments of the current audio track. */
    fun readReplayGain(tracks: Tracks): Float? {
        for (g in tracks.groups) {
            if (g.type != C.TRACK_TYPE_AUDIO || g.length == 0) continue
            val md = g.getTrackFormat(0).metadata ?: continue
            for (i in 0 until md.length()) {
                RG.find(md.get(i).toString())?.groupValues?.get(1)?.toFloatOrNull()?.let { return it.coerceIn(-24f, 12f) }
            }
        }
        return null
    }
}

/** Per-player switches for the audio chain, so the outgoing player of a crossfade can be told to hold still. */
class Chain {
    /** Feed the spectrum (only the player you're "on" does). */
    @Volatile var tap = true
    /** Pin the leveller's gain (the outgoing song keeps its level while the next one's tags load). */
    @Volatile var freezeDb: Float? = null
    /** Publish gain to [Fx.appliedDb]. */
    @Volatile var report = true
}

/**
 * Volume levelling. Tagged songs get their ReplayGain (+4 dB, so they sit near streaming loudness);
 * untagged songs get a slow automatic gain toward the same target. A soft limiter catches peaks.
 * [Chain.freezeDb] pins the gain (used for the outgoing song during a crossfade).
 */
class LevelProcessor(private val chain: Chain = Chain()) : BaseAudioProcessor() {
    private var channels = 2
    private var float = false
    private var sr = 48000
    private var gainDb = 0f
    private var energy = 0.0
    private var count = 0
    private var started = false

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT && inputAudioFormat.encoding != C.ENCODING_PCM_FLOAT) return AudioProcessor.AudioFormat.NOT_SET
        channels = max(1, inputAudioFormat.channelCount)
        float = inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT
        sr = inputAudioFormat.sampleRate
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val pos = inputBuffer.position(); val lim = inputBuffer.limit(); val n = lim - pos
        if (n == 0) return
        val out = replaceOutputBuffer(n)
        val fixedDb = chain.freezeDb
        val report = chain.report
        if (!Fx.leveling && fixedDb == null) {
            gainDb = 0f; started = false
            if (report) Fx.appliedDb = 0f
            out.put(inputBuffer); out.flip(); return
        }
        val bps = if (float) 4 else 2
        val frame = bps * channels
        val frames = n / frame
        // measure this block, then move the gain toward its target
        var sum = 0.0
        var i = pos
        while (i + frame <= lim) {
            var m = 0f
            for (c in 0 until channels) { val o = i + c * bps; m += if (float) inputBuffer.getFloat(o) else inputBuffer.getShort(o) / 32768f }
            m /= channels; sum += (m * m).toDouble(); i += frame
        }
        energy += sum; count += frames
        val target: Float = fixedDb ?: Fx.trackGainDb?.let { it + 4f } ?: run {
            // ~0.4 s window of RMS -> gain toward -16 dBFS, limited to +/-9 dB
            if (count < sr * 0.4) gainDb
            else {
                val rmsDb = 10f * log10((energy / count).toFloat() + 1e-9f)
                energy = 0.0; count = 0
                if (rmsDb < -50f) gainDb else (-16f - rmsDb).coerceIn(-9f, 9f)
            }
        }
        val blockSec = frames.toFloat() / sr
        val start = gainDb
        val step = if (!started) 99f else if (target < gainDb) 6f * blockSec else 1.5f * blockSec
        started = true
        val end = if (abs(target - gainDb) <= step) target else gainDb + step * if (target > gainDb) 1 else -1
        gainDb = end
        if (report) Fx.appliedDb = end
        val g0 = 10f.pow(start / 20f); val g1 = 10f.pow(end / 20f)
        i = pos
        var f = 0
        while (i + frame <= lim) {
            val g = g0 + (g1 - g0) * (f.toFloat() / frames)
            for (c in 0 until channels) {
                val o = i + c * bps
                var x = (if (float) inputBuffer.getFloat(o) else inputBuffer.getShort(o) / 32768f) * g
                val a = abs(x)
                if (a > 0.89f) x = (0.89f + 0.11f * tanh((a - 0.89f) / 0.11f)).let { if (x < 0) -it else it }   // soft limiter
                if (float) out.putFloat(x) else out.putShort((min(1f, max(-1f, x)) * 32767f).toInt().toShort())
            }
            i += frame; f++
        }
        inputBuffer.position(lim)
        out.flip()
    }

    override fun onFlush() { energy = 0.0; count = 0 }
    override fun onReset() { energy = 0.0; count = 0; started = false; gainDb = 0f }

}
