@file:Suppress("UnsafeOptInUsageError")

package net.derekmacdonald.whipsmart

import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin

/** 10-band graphic EQ settings, shared by the UI and the audio thread (same process). */
object Eq {
    val FREQS = floatArrayOf(31f, 62f, 125f, 250f, 500f, 1000f, 2000f, 4000f, 8000f, 16000f)
    val LABELS = arrayOf("31", "62", "125", "250", "500", "1k", "2k", "4k", "8k", "16k")
    const val MAX_DB = 12f

    val PRESETS: LinkedHashMap<String, FloatArray> = linkedMapOf(
        "Flat" to floatArrayOf(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f),
        "Bass boost" to floatArrayOf(7f, 6f, 4.5f, 2.5f, 0.5f, 0f, 0f, 0f, 0f, 0f),
        "Loudness" to floatArrayOf(5f, 4f, 2f, 0f, -1f, 0f, 0f, 1f, 3f, 4f),
        "Rock" to floatArrayOf(4.5f, 3.5f, 2f, 0f, -1f, -0.5f, 1f, 2.5f, 3.5f, 4f),
        "Pop" to floatArrayOf(-1f, 0.5f, 2f, 3f, 3.5f, 2.5f, 1f, 0f, -0.5f, -1f),
        "Electronic" to floatArrayOf(5f, 4f, 1.5f, 0f, -2f, 1f, 0f, 1.5f, 3.5f, 4.5f),
        "Hip-hop" to floatArrayOf(6f, 5f, 2f, 1f, -1f, -1f, 1f, 0f, 1.5f, 2.5f),
        "Jazz" to floatArrayOf(3f, 2f, 1f, 2f, -1f, -1f, 0f, 1f, 2f, 3f),
        "Classical" to floatArrayOf(3.5f, 2.5f, 1.5f, 0.5f, 0f, 0f, -0.5f, 0f, 2f, 3f),
        "Vocal" to floatArrayOf(-2f, -2f, -1f, 1f, 3f, 4f, 3.5f, 2f, 0f, -1f),
        "Treble boost" to floatArrayOf(0f, 0f, 0f, 0f, 0f, 1f, 2.5f, 4f, 5.5f, 6.5f),
        "Late night" to floatArrayOf(-4f, -3f, -1.5f, 0f, 1f, 1.5f, 1.5f, 0.5f, -1f, -2f),
    )

    @Volatile var enabled = false; private set
    val gains = FloatArray(10)
    /** Bumped on every change; the audio thread recomputes its filters when it sees a new value. */
    @Volatile var version = 0; private set

    // Compose-visible mirrors
    var on by mutableStateOf(false); private set
    var preset by mutableStateOf("Flat"); private set
    var ui by mutableIntStateOf(0); private set

    private var prefs: SharedPreferences? = null

    /** Each output (earbuds, speaker, ...) keeps its own EQ when this is on. */
    var perDevice by mutableStateOf(true); private set
    /** The output the current settings belong to (see [Outputs]). */
    var deviceKey: String? = null; private set
    private val profiles = HashMap<String, String>()   // key -> "on|preset|g0,g1,..."

    fun load(p: SharedPreferences) {
        if (prefs != null) return
        prefs = p
        enabled = p.getBoolean("eqOn", false); on = enabled
        preset = p.getString("eqPreset", "Flat") ?: "Flat"
        p.getString("eqGains", null)?.split(',')?.mapNotNull { it.toFloatOrNull() }?.takeIf { it.size == 10 }?.forEachIndexed { i, g -> gains[i] = g }
        perDevice = p.getBoolean("eqPerDevice", true)
        runCatching { org.json.JSONObject(p.getString("eqProfiles", "{}")!!).let { o -> o.keys().forEach { k -> profiles[k] = o.getString(k) } } }
        version++; ui++
    }

    private fun snapshot() = "$enabled|$preset|" + gains.joinToString(",")

    private fun storeProfile() {
        val k = deviceKey ?: return
        if (!perDevice) return
        profiles[k] = snapshot()
        prefs?.edit()?.putString("eqProfiles", org.json.JSONObject(profiles as Map<*, *>).toString())?.apply()
    }

    /** Called by [Outputs] when the sound moves to another device. */
    fun switchDevice(key: String) {
        if (key == deviceKey) return
        deviceKey = key
        if (!perDevice) return
        val saved = profiles[key]
        if (saved == null) { storeProfile(); return }   // first time on this device: start from what's set now
        if (saved == snapshot()) return
        val parts = saved.split('|')
        val g = parts.getOrNull(2)?.split(',')?.mapNotNull { it.toFloatOrNull() }
        if (parts.size < 3 || g == null || g.size != 10) return
        enabled = parts[0].toBoolean(); on = enabled
        preset = parts[1]
        g.forEachIndexed { i, v -> gains[i] = v }
        changed()
        Ui.toast("EQ for ${Outputs.current.name}: " + if (enabled) preset else "off")
    }

    fun choosePerDevice(v: Boolean) {
        perDevice = v
        prefs?.edit()?.putBoolean("eqPerDevice", v)?.apply()
        storeProfile()
        ui++
    }

    fun setEnabled(v: Boolean) { enabled = v; on = v; changed() }
    fun setGain(i: Int, db: Float) { gains[i] = db.coerceIn(-MAX_DB, MAX_DB); preset = matchPreset(); changed() }
    fun applyPreset(name: String) {
        val g = PRESETS[name] ?: return
        g.copyInto(gains); preset = name
        if (!enabled) { enabled = true; on = true }
        changed()
    }

    private fun matchPreset(): String = PRESETS.entries.firstOrNull { (_, g) -> g.indices.all { kotlin.math.abs(g[it] - gains[it]) < 0.01f } }?.key ?: "Custom"

    private fun changed() {
        version++; ui++
        prefs?.edit()?.putBoolean("eqOn", enabled)?.putString("eqPreset", preset)?.putString("eqGains", gains.joinToString(","))?.apply()
        storeProfile()
    }

    /** Combined response in dB at [f] (for drawing the curve). */
    fun responseDb(f: Float, sr: Float = 48000f): Float {
        var total = 0f
        for (k in 0 until 10) {
            val c = Biquad.peaking(FREQS[k], gains[k], sr) ?: continue
            total += c.magnitudeDb(f, sr)
        }
        return total
    }
}

/** RBJ cookbook biquad coefficients (normalised so a0 = 1). */
class Biquad(val b0: Float, val b1: Float, val b2: Float, val a1: Float, val a2: Float) {
    companion object {
        const val Q = 1.25
        fun peaking(f: Float, db: Float, sr: Float): Biquad? {
            if (db == 0f || f >= sr * 0.47f) return null
            val a = 10.0.pow(db / 40.0)
            val w = 2 * PI * f / sr
            val alpha = sin(w) / (2 * Q)
            val cw = cos(w)
            val a0 = 1 + alpha / a
            return Biquad(
                ((1 + alpha * a) / a0).toFloat(), (-2 * cw / a0).toFloat(), ((1 - alpha * a) / a0).toFloat(),
                (-2 * cw / a0).toFloat(), ((1 - alpha / a) / a0).toFloat(),
            )
        }
    }

    fun magnitudeDb(f: Float, sr: Float): Float {
        val w = 2 * PI * f / sr
        val c1 = cos(w); val s1 = sin(w); val c2 = cos(2 * w); val s2 = sin(2 * w)
        val nr = b0 + b1 * c1 + b2 * c2; val ni = -(b1 * s1 + b2 * s2)
        val dr = 1 + a1 * c1 + a2 * c2; val di = -(a1 * s1 + a2 * s2)
        val mag = (nr * nr + ni * ni) / (dr * dr + di * di)
        return (10 * kotlin.math.log10(mag)).toFloat()
    }
}

/** Applies [Eq] to 16-bit or float PCM. Bypasses (copies) when off or flat. */
class EqProcessor : BaseAudioProcessor() {
    private var channels = 2
    private var float = false
    private var sr = 48000f
    private var seen = -1
    private val bands = arrayOfNulls<Biquad>(10)
    private var active = IntArray(0)
    private var z1 = FloatArray(0)
    private var z2 = FloatArray(0)
    private var pre = 1f

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT && inputAudioFormat.encoding != C.ENCODING_PCM_FLOAT) {
            return AudioProcessor.AudioFormat.NOT_SET
        }
        channels = max(1, inputAudioFormat.channelCount)
        float = inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT
        sr = inputAudioFormat.sampleRate.toFloat()
        seen = -1
        z1 = FloatArray(10 * channels); z2 = FloatArray(10 * channels)
        return inputAudioFormat
    }

    private fun rebuild() {
        seen = Eq.version
        val act = ArrayList<Int>()
        var peak = 0f
        for (k in 0 until 10) {
            val g = if (Eq.enabled) Eq.gains[k] else 0f
            bands[k] = Biquad.peaking(Eq.FREQS[k], g, sr)
            if (bands[k] != null) act += k
            peak = max(peak, g)
        }
        active = act.toIntArray()
        pre = 10f.pow(-peak * 0.75f / 20f)   // headroom so boosts don't clip
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val pos = inputBuffer.position()
        val lim = inputBuffer.limit()
        val n = lim - pos
        if (n == 0) return
        if (seen != Eq.version) rebuild()
        val out = replaceOutputBuffer(n)
        if (active.isEmpty()) { out.put(inputBuffer); out.flip(); return }
        val bps = if (float) 4 else 2
        var i = pos
        val frame = bps * channels
        val act = active
        while (i + frame <= lim) {
            for (c in 0 until channels) {
                val off = i + c * bps
                var x = (if (float) inputBuffer.getFloat(off) else inputBuffer.getShort(off) / 32768f) * pre
                for (k in act) {
                    val b = bands[k]!!
                    val s = k * channels + c
                    val y = b.b0 * x + z1[s]
                    z1[s] = b.b1 * x - b.a1 * y + z2[s]
                    z2[s] = b.b2 * x - b.a2 * y
                    x = y
                }
                if (x > 1f) x = 1f else if (x < -1f) x = -1f
                if (float) out.putFloat(x) else out.putShort((x * 32767f).toInt().toShort())
            }
            i += frame
        }
        inputBuffer.position(lim)
        out.flip()
    }

    override fun onFlush() { z1.fill(0f); z2.fill(0f) }
    override fun onReset() { z1.fill(0f); z2.fill(0f); seen = -1 }
}
