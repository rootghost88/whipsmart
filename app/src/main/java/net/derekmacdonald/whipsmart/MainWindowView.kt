package net.derekmacdonald.whipsmart

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import androidx.media3.common.C
import androidx.media3.common.Player
import kotlin.math.max
import kotlin.math.min

/** Colours of the built-in skin (original design; .wsz bitmap skins can replace this drawing later). */
object Skin {
    const val FACE = 0xFF2B2F3A.toInt()
    const val LIGHT = 0xFF56607A.toInt()
    const val DARK = 0xFF101218.toInt()
    const val LCD = 0xFF000000.toInt()
    const val GREEN = 0xFF3CF03C.toInt()
    const val GREEN_DIM = 0xFF0E3A12.toInt()
    const val AMBER = 0xFFFFB238.toInt()
    const val TEXT = 0xFFC9D1E6.toInt()
    const val TITLE_A = 0xFF1C3D78.toInt()
    const val TITLE_B = 0xFF0E8A8A.toInt()
}

/**
 * The main player window, drawn on a 275 x 116 logical grid and scaled to fit, so the chrome stays pixel-chunky
 * on any screen while text is drawn crisp at full resolution.
 */
class MainWindowView(ctx: Context) : View(ctx) {
    companion object {
        const val LW = 275f; const val LH = 116f; private const val NBARS = 19
        // 10x10 pixel llama, facing right ('o' = eye)
        private val LLAMA = arrayOf(
            "......#.#.",
            "......###.",
            "......#o##",
            "......##..",
            "......##..",
            "#######...",
            "#######...",
            ".######...",
            ".##..##...",
            ".##..##...",
        )
        private val LLAMA_STEP = arrayOf("..##..##..", ".#..##.#..")
    }

    var onEject: (() -> Unit)? = null

    private val p = Paint()
    // reused every frame (onDraw runs ~30x a second while playing)
    private val titleShader by lazy { LinearGradient(3f, 0f, LW - 3f, 0f, Skin.TITLE_A, Skin.TITLE_B, Shader.TileMode.CLAMP) }
    private var volShader: Shader? = null
    private var volShaderFor: RectF? = null
    private val tmp = RectF()
    private val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.MONOSPACE }
    private val bp = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD) }
    private var s = 1f; private var ox = 0f; private var oy = 0f
    private val bars = FloatArray(NBARS); private val peaks = FloatArray(NBARS); private val fresh = FloatArray(NBARS)
    private var lastFrame = 0L
    private var pressed: String? = null
    private var seekDrag = -1f; private var volDrag = -1f
    private val path = Path()

    private val hitsBuilt = linkedMapOf(
        "llama" to RectF(3f, 0f, 19f, 14f),
        "time" to RectF(9f, 20f, 103f, 42f),
        "prev" to RectF(16f, 87f, 39f, 105f), "play" to RectF(39f, 87f, 62f, 105f), "pause" to RectF(62f, 87f, 85f, 105f),
        "stop" to RectF(85f, 87f, 108f, 105f), "next" to RectF(108f, 87f, 131f, 105f), "eject" to RectF(137f, 88f, 159f, 104f),
        "shuf" to RectF(167f, 88f, 214f, 104f), "rep" to RectF(216f, 88f, 262f, 104f),
        "vol" to RectF(108f, 53f, 200f, 66f), "seek" to RectF(14f, 68f, 262f, 84f),
    )
    /** Same controls where a classic bitmap skin draws them. */
    private val hitsSkin = linkedMapOf(
        "time" to RectF(36f, 24f, 101f, 41f),
        "prev" to RectF(16f, 88f, 39f, 106f), "play" to RectF(39f, 88f, 62f, 106f), "pause" to RectF(62f, 88f, 85f, 106f),
        "stop" to RectF(85f, 88f, 108f, 106f), "next" to RectF(108f, 88f, 130f, 106f), "eject" to RectF(136f, 89f, 158f, 105f),
        "shuf" to RectF(164f, 89f, 211f, 104f), "rep" to RectF(210f, 89f, 238f, 104f),
        "vol" to RectF(107f, 55f, 175f, 71f), "seek" to RectF(16f, 70f, 264f, 84f),
    )
    private val hits get() = if (Skins.current != null) hitsSkin else hitsBuilt
    private val seekThumb get() = if (Skins.current != null) 29f else 28f
    private val volThumb get() = if (Skins.current != null) 14f else 12f
    private val sp = Paint().apply { isFilterBitmap = false; isAntiAlias = false }
    private val src = android.graphics.Rect()
    private val dst = RectF()
    private val llamaTaps = ArrayDeque<Long>()

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val w = MeasureSpec.getSize(widthSpec)
        var h = (w * LH / LW).toInt()
        if (MeasureSpec.getMode(heightSpec) != MeasureSpec.UNSPECIFIED) h = min(h, MeasureSpec.getSize(heightSpec))
        setMeasuredDimension(w, h)
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        s = min(w / LW, h / LH); ox = (w - LW * s) / 2; oy = (h - LH * s) / 2
    }

    // ------------------------------------------------------------------ drawing helpers
    private fun rect(cv: Canvas, l: Float, t: Float, r: Float, b: Float, col: Int) { p.color = col; cv.drawRect(l, t, r, b, p) }
    private fun bevel(cv: Canvas, r: RectF, face: Int = Skin.FACE, inset: Boolean = false) = bevel(cv, r.left, r.top, r.right, r.bottom, face, inset)
    private fun bevel(cv: Canvas, l: Float, t: Float, r: Float, b: Float, face: Int = Skin.FACE, inset: Boolean = false) {
        rect(cv, l, t, r, b, face)
        val hi = if (inset) Skin.DARK else Skin.LIGHT
        val lo = if (inset) Skin.LIGHT else Skin.DARK
        rect(cv, l, t, r, t + 1, hi); rect(cv, l, t, l + 1, b, hi)
        rect(cv, l, b - 1, r, b, lo); rect(cv, r - 1, t, r, b, lo)
    }
    private fun text(cv: Canvas, str: String, x: Float, y: Float, size: Float, col: Int, paint: Paint = tp, align: Paint.Align = Paint.Align.LEFT) {
        paint.textSize = size; paint.color = col; paint.textAlign = align; cv.drawText(str, x, y, paint)
    }

    /** Raised, clearly 3D button; sinks when [down]. Slightly inset so neighbours don't merge into a groove. */
    private fun button(cv: Canvas, rr: RectF, down: Boolean) {
        val l = rr.left + 0.4f; val t = rr.top + 0.4f; val r = rr.right - 0.4f; val b = rr.bottom - 0.4f
        rect(cv, l, t, r, b, 0xFF07080B.toInt())                                   // outline
        p.shader = if (down) LinearGradient(0f, t, 0f, b, 0xFF1C1F27.toInt(), 0xFF2A2E39.toInt(), Shader.TileMode.CLAMP)
                   else LinearGradient(0f, t, 0f, b, 0xFF5A6380.toInt(), 0xFF2C313F.toInt(), Shader.TileMode.CLAMP)
        cv.drawRect(l + 0.5f, t + 0.5f, r - 0.5f, b - 0.5f, p); p.shader = null
        if (down) {
            rect(cv, l + 0.5f, t + 0.5f, r - 0.5f, t + 1.3f, 0xFF0B0C10.toInt())     // inner shadow top
            rect(cv, l + 0.5f, t + 0.5f, l + 1.3f, b - 0.5f, 0xFF0B0C10.toInt())     // inner shadow left
        } else {
            rect(cv, l + 0.5f, t + 0.5f, r - 0.5f, t + 1.5f, 0xFFA4B0D0.toInt())     // highlight top
            rect(cv, l + 0.5f, t + 0.5f, l + 1.5f, b - 0.5f, 0xFF8A95B4.toInt())     // highlight left
            rect(cv, l + 1.5f, b - 1.5f, r - 0.5f, b - 0.5f, 0xFF101218.toInt())     // shadow bottom
            rect(cv, r - 1.5f, t + 1.5f, r - 0.5f, b - 0.5f, 0xFF101218.toInt())     // shadow right
        }
    }

    // 7-segment digit, 9 x 13, unlit segments drawn as faint LCD ghosts
    private val SEG = intArrayOf(0x3F, 0x06, 0x5B, 0x4F, 0x66, 0x6D, 0x7D, 0x07, 0x7F, 0x6F)
    private fun digit(cv: Canvas, d: Int, x: Float, y: Float) {
        val m = if (d in 0..9) SEG[d] else 0x40
        fun seg(bit: Int, l: Float, t: Float, r: Float, b: Float) = rect(cv, x + l, y + t, x + r, y + b, if (m and bit != 0) Skin.GREEN else Skin.GREEN_DIM)
        seg(1, 1f, 0f, 8f, 2f); seg(2, 7f, 1f, 9f, 6.5f); seg(4, 7f, 6.5f, 9f, 12f)
        seg(8, 1f, 11f, 8f, 13f); seg(16, 0f, 6.5f, 2f, 12f); seg(32, 0f, 1f, 2f, 6.5f); seg(64, 1f, 5.5f, 8f, 7.5f)
    }

    // ------------------------------------------------------------------ frame
    override fun onDraw(cv: Canvas) {
        val c = P.c
        val now = SystemClock.uptimeMillis()
        val dt = if (lastFrame == 0L) 0.016f else ((now - lastFrame) / 1000f).coerceAtMost(0.1f)
        lastFrame = now
        val playing = c?.isPlaying == true

        cv.save(); cv.translate(ox, oy); cv.scale(s, s)
        val sk = Skins.current
        if (sk != null) {
            drawSkin(cv, sk, now, dt, playing)
            cv.restore()
            postInvalidateOnAnimation()
            return
        }
        bevel(cv, 0f, 0f, LW, LH)

        // title bar
        p.shader = titleShader
        cv.drawRect(3f, 3f, LW - 3f, 13f, p); p.shader = null
        for (yy in 5..11 step 2) { rect(cv, 19f, yy.toFloat(), 88f, yy + 0.6f, 0x55FFFFFF); rect(cv, 187f, yy.toFloat(), LW - 6f, yy + 0.6f, 0x55FFFFFF) }
        text(cv, "W H I P S M A R T", LW / 2, 11.2f, 8.2f, 0xFFE8F0FF.toInt(), bp, Paint.Align.CENTER)
        // the llama: bobs with the bass
        val bass = (bars[0] + bars[1] + bars[2]) / 3f
        val bob = if (playing) -(bass * 3f).coerceAtMost(2.2f) else 0f
        val step = playing && (now / 260) % 2 == 0L          // trot while music plays
        val px = 1.12f; val lx = 5.5f; val ly = 1.9f + bob
        for (r in LLAMA.indices) {
            val row = if (r >= 8 && step) LLAMA_STEP[r - 8] else LLAMA[r]
            for (k in row.indices) {
                val ch = row[k]
                if (ch == '.') continue
                val col = if (ch == 'o') 0xFF101418.toInt() else 0xFFF2E6CC.toInt()
                rect(cv, lx + k * px, ly + r * px, lx + (k + 1) * px, ly + (r + 1) * px, col)
            }
        }

        // LCD: state, time, spectrum
        bevel(cv, 9f, 18f, 103f, 66f, Skin.LCD, inset = true)
        val state = c?.playbackState ?: Player.STATE_IDLE
        p.color = Skin.GREEN
        when {
            playing -> { path.reset(); path.moveTo(14f, 24f); path.lineTo(20f, 28f); path.lineTo(14f, 32f); path.close(); cv.drawPath(path, p) }
            c != null && c.playWhenReady.not() && c.currentPosition > 0 && state != Player.STATE_IDLE -> { rect(cv, 14f, 24f, 16f, 32f, Skin.GREEN); rect(cv, 18f, 24f, 20f, 32f, Skin.GREEN) }
            else -> rect(cv, 14f, 25f, 20f, 31f, Skin.GREEN)
        }
        val pos = if (seekDrag >= 0 && c != null) (seekDrag * max(0L, c.duration)).toLong() else (c?.currentPosition ?: 0L)
        val dur = c?.duration?.takeIf { it != C.TIME_UNSET && it > 0 } ?: 0L
        var shown = if (P.showRemaining && dur > 0) dur - pos else pos
        if (shown < 0) shown = 0
        val secs = (shown / 1000).toInt()
        val mm = min(99, secs / 60); val ss = secs % 60
        if (P.showRemaining) rect(cv, 26f, 29.5f, 31f, 31.5f, Skin.GREEN)
        val blinkOff = c != null && !playing && pos > 0 && (now / 500) % 2 == 0L
        if (!blinkOff) {
            digit(cv, mm / 10, 34f, 24f); digit(cv, mm % 10, 45f, 24f)
            rect(cv, 56f, 27f, 58f, 29f, Skin.GREEN); rect(cv, 56f, 33f, 58f, 35f, Skin.GREEN)
            digit(cv, ss / 10, 60f, 24f); digit(cv, ss % 10, 71f, 24f)
        }
        // spectrum analyzer
        updateBars(playing, dt)
        for (i in 0 until NBARS) {
            val x = 16f + i * 4f
            val h = bars[i] * 17f
            var yy = 61f
            while (yy > 61f - h) {   // 1px rows coloured green -> yellow -> red by height
                val frac = (61f - yy) / 17f
                val col = when { frac < 0.55f -> Skin.GREEN; frac < 0.8f -> 0xFFE8E84A.toInt(); else -> 0xFFFF4A2A.toInt() }
                rect(cv, x, yy - 1f, x + 3f, yy, col); yy -= 1f
            }
            if (peaks[i] > 0.02f) rect(cv, x, 60f - peaks[i] * 17f, x + 3f, 61f - peaks[i] * 17f, 0xFFB0B8C8.toInt())
        }

        // song title marquee
        bevel(cv, 108f, 20f, 266f, 33f, Skin.LCD, inset = true)
        val t = P.current()
        val idx = (c?.currentMediaItemIndex ?: -1) + 1
        val label = when {
            t != null -> "$idx. ${t.label} (${fmt(t.durationMs)})"
            P.library.isEmpty() -> "WHIPSMART  ***  no music found yet"
            else -> "WHIPSMART  ***  tap a track to play"
        }
        tp.textSize = 7.6f
        val tw = tp.measureText(label)
        cv.save(); cv.clipRect(110f, 21f, 264f, 32f)
        if (tw <= 152f) text(cv, label, 111f, 29.6f, 7.6f, Skin.GREEN)
        else {
            val loop = tw + 40f
            val off = ((now / 1000f) * 22f) % loop
            text(cv, label, 111f - off, 29.6f, 7.6f, Skin.GREEN); text(cv, label, 111f - off + loop, 29.6f, 7.6f, Skin.GREEN)
        }
        cv.restore()

        // kbps / kHz / mono-stereo
        val (kbps, khz, ch) = P.formatInfo()
        bevel(cv, 108f, 37f, 128f, 47f, Skin.LCD, inset = true)
        text(cv, if (kbps > 0) "$kbps".takeLast(4) else "", 126.5f, 45.2f, 7f, Skin.GREEN, align = Paint.Align.RIGHT)
        text(cv, "kbps", 130f, 45.2f, 6.5f, Skin.TEXT)
        bevel(cv, 150f, 37f, 164f, 47f, Skin.LCD, inset = true)
        text(cv, if (khz > 0) "$khz" else "", 162.5f, 45.2f, 7f, Skin.GREEN, align = Paint.Align.RIGHT)
        text(cv, "kHz", 166f, 45.2f, 6.5f, Skin.TEXT)
        text(cv, "mono", 212f, 45.2f, 6.5f, if (ch == 1) Skin.GREEN else 0xFF3A4152.toInt())
        text(cv, "stereo", 233f, 45.2f, 6.5f, if (ch >= 2) Skin.GREEN else 0xFF3A4152.toInt())

        // volume
        val vol = if (volDrag >= 0) volDrag else (c?.volume ?: 1f)
        val vr = hits.getValue("vol")
        bevel(cv, vr.left, vr.top + 3, vr.right, vr.bottom - 3, 0xFF0A0C10.toInt(), inset = true)
        if (volShaderFor != vr) { volShaderFor = RectF(vr); volShader = LinearGradient(vr.left, 0f, vr.right, 0f, intArrayOf(0xFF1E7A1E.toInt(), 0xFFD8D830.toInt(), 0xFFE0401A.toInt()), null, Shader.TileMode.CLAMP) }
        p.shader = volShader
        cv.drawRect(vr.left + 1, vr.top + 4, vr.left + 1 + (vr.width() - 2) * vol, vr.bottom - 4, p); p.shader = null
        val vx = vr.left + (vr.width() - 12f) * vol
        button(cv, tmp.apply { set(vx, vr.top + 1, vx + 12f, vr.bottom - 1) }, pressed == "vol")
        text(cv, "VOL ${(vol * 100).toInt()}%", 203f, 63f, 6f, Skin.TEXT)

        // seek bar
        val sr = hits.getValue("seek")
        bevel(cv, sr.left + 2, sr.top + 3, sr.right - 2, sr.bottom - 3, 0xFF0A0C10.toInt(), inset = true)
        if (dur > 0) {
            val frac = if (seekDrag >= 0) seekDrag else (pos.toFloat() / dur).coerceIn(0f, 1f)
            rect(cv, sr.left + 3, sr.top + 6, sr.left + 3 + (sr.width() - 6) * frac, sr.bottom - 6, 0xFF2D6FD0.toInt())
            val tx = sr.left + 2 + (sr.width() - 4 - 28f) * frac
            button(cv, tmp.apply { set(tx, sr.top + 2, tx + 28f, sr.bottom - 2) }, pressed == "seek")
            rect(cv, tx + 12f, sr.top + 5, tx + 13f, sr.bottom - 5, Skin.DARK); rect(cv, tx + 15f, sr.top + 5, tx + 16f, sr.bottom - 5, Skin.DARK)
        }

        // transport buttons
        for (id in listOf("prev", "play", "pause", "stop", "next", "eject")) {
            val r = hits.getValue(id)
            button(cv, r, pressed == id)
            drawGlyph(cv, id, r.centerX() + if (pressed == id) 0.5f else 0f, r.centerY() + if (pressed == id) 0.5f else 0f)
        }
        // shuffle / repeat toggles with indicator lamps
        val shuf = P.shuffled
        val rep = c?.repeatMode ?: Player.REPEAT_MODE_OFF
        toggle(cv, "shuf", "SHUFFLE", shuf)
        toggle(cv, "rep", if (rep == Player.REPEAT_MODE_ONE) "REP 1" else "REPEAT", rep != Player.REPEAT_MODE_OFF)

        // footer
        text(cv, if (P.library.isEmpty()) "" else "${P.library.size} tracks in library", 172f, 112f, 5.6f, 0xFF6C7590.toInt())
        cv.restore()

        if (playing || pressed != null || bars.any { it > 0f } || (tw > 152f && t != null)) postInvalidateOnAnimation()
        else postInvalidateDelayed(250)
    }

    private fun updateBars(playing: Boolean, dt: Float) {
        if (playing) { Spectrum.update(); Spectrum.bands(fresh) } else java.util.Arrays.fill(fresh, 0f)
        for (i in 0 until NBARS) {
            bars[i] = if (fresh[i] > bars[i]) fresh[i] else max(0f, bars[i] - dt * 2.2f)
            peaks[i] = if (bars[i] > peaks[i]) bars[i] else max(0f, peaks[i] - dt * 0.6f)
        }
    }

    // ------------------------------------------------------------------ classic bitmap skin
    private fun spr(cv: Canvas, b: android.graphics.Bitmap?, sx: Int, sy: Int, w: Int, h: Int, dx: Float, dy: Float) {
        if (b == null || sx + w > b.width || sy + h > b.height) return
        src.set(sx, sy, sx + w, sy + h); dst.set(dx, dy, dx + w, dy + h)
        cv.drawBitmap(b, src, dst, sp)
    }

    private fun skinText(cv: Canvas, sk: WSkin, str: String, x: Float, y: Float) {
        var xx = x
        for (ch in str) { val (r, c) = Skins.glyph(ch); spr(cv, sk.text, c * 5, r * 6, 5, 6, xx, y); xx += 5f }
    }

    private fun drawSkin(cv: Canvas, sk: WSkin, now: Long, dt: Float, playing: Boolean) {
        val c = P.c
        spr(cv, sk.main, 0, 0, 275, 116, 0f, 0f)
        spr(cv, sk.title, 27, 0, 275, 14, 0f, 0f)
        val state = c?.playbackState ?: Player.STATE_IDLE
        val paused = c != null && !playing && c.currentPosition > 0 && state != Player.STATE_IDLE
        spr(cv, sk.playPause, if (playing) 0 else if (paused) 9 else 18, 0, 9, 9, 26f, 28f)
        spr(cv, sk.playPause, if (playing) 36 else 39, 0, 3, 9, 24f, 28f)

        // time
        val pos = if (seekDrag >= 0 && c != null) (seekDrag * max(0L, c.duration)).toLong() else (c?.currentPosition ?: 0L)
        val dur = c?.duration?.takeIf { it != C.TIME_UNSET && it > 0 } ?: 0L
        val shown = (if (P.showRemaining && dur > 0) dur - pos else pos).coerceAtLeast(0)
        val secs = (shown / 1000).toInt(); val mm = min(99, secs / 60); val ss = secs % 60
        if (!(paused && (now / 500) % 2 == 0L) && c != null && c.mediaItemCount > 0) {
            if (P.showRemaining && sk.numbersEx) spr(cv, sk.numbers, 99, 0, 9, 13, 36f, 26f)
            for ((d, x) in listOf(mm / 10 to 48f, mm % 10 to 60f, ss / 10 to 78f, ss % 10 to 90f)) spr(cv, sk.numbers, d * 9, 0, 9, 13, x, 26f)
        }

        // spectrum, in the skin's own colours
        updateBars(playing, dt)
        p.color = sk.vis[0]; cv.drawRect(24f, 43f, 100f, 59f, p)
        for (i in 0 until NBARS) {
            val x = 24f + i * 4f
            val h = (bars[i] * 16f).toInt()
            for (k in 1..h) { p.color = sk.vis[18 - k]; cv.drawRect(x, 59f - k, x + 3f, 60f - k, p) }
            val pk = (peaks[i] * 16f).toInt()
            if (pk > 0) { p.color = sk.vis[23]; cv.drawRect(x, 59f - pk, x + 3f, 60f - pk, p) }
        }

        // scrolling title, stepping a few pixels at a time like the old hardware-ish marquees
        val t = P.current()
        val idx = (c?.currentMediaItemIndex ?: -1) + 1
        val label = if (t != null) "$idx. ${t.label} (${fmt(t.durationMs)})" else "WHIPSMART"
        cv.save(); cv.clipRect(111f, 24f, 265f, 36f)
        val tw = label.length * 5f
        if (tw <= 154f) skinText(cv, sk, label, 111f, 27f)
        else {
            val full = "$label  ***  "
            val loop = full.length * 5f
            val off = ((now / 150) * 2 % loop.toLong()).toFloat()
            skinText(cv, sk, full, 111f - off, 27f); skinText(cv, sk, full, 111f - off + loop, 27f)
        }
        cv.restore()

        val (kbps, khz, ch) = P.formatInfo()
        if (kbps > 0) skinText(cv, sk, "$kbps".takeLast(3).padStart(3), 111f, 43f)
        if (khz > 0) skinText(cv, sk, "$khz".takeLast(2).padStart(2), 156f, 43f)
        spr(cv, sk.monoSter, 0, if (ch >= 2) 0 else 12, 29, 12, 239f, 41f)
        spr(cv, sk.monoSter, 29, if (ch == 1) 0 else 12, 27, 12, 212f, 41f)

        // volume + (centred) balance
        val vol = if (volDrag >= 0) volDrag else (c?.volume ?: 1f)
        spr(cv, sk.volume, 0, (vol * 27).toInt().coerceIn(0, 27) * 15, 68, 13, 107f, 57f)
        spr(cv, sk.volume, if (pressed == "vol") 0 else 15, 422, 14, 11, 107f + (68 - 14) * vol, 58f)
        spr(cv, sk.balance, 9, 0, 38, 13, 177f, 57f)
        spr(cv, sk.balance, 15, 422, 14, 11, 189f, 58f)
        spr(cv, sk.shufRep, 0, 61, 23, 12, 219f, 58f)
        spr(cv, sk.shufRep, 23, 61, 23, 12, 242f, 58f)

        // seek
        spr(cv, sk.posBar, 0, 0, 248, 10, 16f, 72f)
        if (dur > 0) {
            val frac = if (seekDrag >= 0) seekDrag else (pos.toFloat() / dur).coerceIn(0f, 1f)
            spr(cv, sk.posBar, if (pressed == "seek") 278 else 248, 0, 29, 10, 16f + (248 - 29) * frac, 72f)
        }

        // transport
        for ((i, id) in listOf("prev", "play", "pause", "stop", "next").withIndex()) {
            spr(cv, sk.buttons, i * 23, if (pressed == id) 18 else 0, if (id == "next") 22 else 23, 18, 16f + i * 23, 88f)
        }
        spr(cv, sk.buttons, 114, if (pressed == "eject") 16 else 0, 22, 16, 136f, 89f)
        val rep = c?.repeatMode ?: Player.REPEAT_MODE_OFF
        spr(cv, sk.shufRep, 28, (if (P.shuffled) 30 else 0) + (if (pressed == "shuf") 15 else 0), 47, 15, 164f, 89f)
        spr(cv, sk.shufRep, 0, (if (rep != Player.REPEAT_MODE_OFF) 30 else 0) + (if (pressed == "rep") 15 else 0), 28, 15, 210f, 89f)
    }

    private fun toggle(cv: Canvas, id: String, label: String, on: Boolean) {
        val r = hits.getValue(id)
        button(cv, r, pressed == id)
        val off = if (pressed == id) 0.5f else 0f
        // indicator lamp: small square LED, vertically centred
        val cy = r.centerY() + off
        rect(cv, r.left + 3.5f, cy - 1.75f, r.left + 7f, cy + 1.75f, if (on) Skin.GREEN else 0xFF1C2A1C.toInt())
        // label: centred in the space right of the lamp, shrunk if it would overflow
        val l = r.left + 9f; val w = r.right - 2.5f - l
        var size = 5.6f
        bp.textSize = size
        val tw = bp.measureText(label)
        if (tw > w) size *= w / tw
        bp.textSize = size
        val fm = bp.fontMetrics
        val base = cy - (fm.ascent + fm.descent) / 2f
        text(cv, label, l + w / 2f, base, size, if (on) Skin.TEXT else 0xFF8088A0.toInt(), bp, Paint.Align.CENTER)
    }

    private fun drawGlyph(cv: Canvas, id: String, x: Float, y: Float) {
        p.color = Skin.TEXT
        path.reset()
        fun tri(x0: Float, dir: Float) { path.moveTo(x0, y - 4f); path.lineTo(x0 + 5f * dir, y); path.lineTo(x0, y + 4f); path.close() }
        when (id) {
            "play" -> tri(x - 2.5f, 1f)
            "pause" -> { rect(cv, x - 3.5f, y - 4f, x - 1f, y + 4f, Skin.TEXT); rect(cv, x + 1f, y - 4f, x + 3.5f, y + 4f, Skin.TEXT) }
            "stop" -> rect(cv, x - 3.5f, y - 3.5f, x + 3.5f, y + 3.5f, Skin.TEXT)
            "prev" -> { rect(cv, x - 5f, y - 4f, x - 3.5f, y + 4f, Skin.TEXT); tri(x + 1.5f, -1f); tri(x + 5.5f, -1f) }
            "next" -> { tri(x - 5.5f, 1f); tri(x - 1.5f, 1f); rect(cv, x + 3.5f, y - 4f, x + 5f, y + 4f, Skin.TEXT) }
            "eject" -> { path.moveTo(x - 5f, y + 1f); path.lineTo(x, y - 4.5f); path.lineTo(x + 5f, y + 1f); path.close(); rect(cv, x - 5f, y + 2.5f, x + 5f, y + 4.5f, Skin.TEXT) }
        }
        cv.drawPath(path, p)
    }

    // ------------------------------------------------------------------ touch
    private fun hit(x: Float, y: Float): String? = hits.entries.firstOrNull { it.value.contains(x, y) }?.key
    private fun fracIn(id: String, x: Float, thumb: Float): Float { val r = hits.getValue(id); return ((x - r.left - thumb / 2) / (r.width() - thumb)).coerceIn(0f, 1f) }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val x = (e.x - ox) / s
        val y = (e.y - oy) / s
        val c = P.c
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                pressed = hit(x, y) ?: return false
                parent?.requestDisallowInterceptTouchEvent(true)
                when (pressed) {
                    "seek" -> if ((c?.duration ?: 0L) > 0) seekDrag = fracIn("seek", x, seekThumb)
                    "vol" -> { volDrag = fracIn("vol", x, volThumb); c?.volume = volDrag }
                    else -> performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                }
            }
            MotionEvent.ACTION_MOVE -> when (pressed) {
                "seek" -> if (seekDrag >= 0) seekDrag = fracIn("seek", x, seekThumb)
                "vol" -> { volDrag = fracIn("vol", x, volThumb); c?.volume = volDrag }
            }
            MotionEvent.ACTION_UP -> {
                val id = pressed
                if (id == "seek" && seekDrag >= 0 && c != null) c.seekTo((seekDrag * c.duration).toLong())
                else if (id != null && id != "vol" && hit(x, y) == id) act(id)
                pressed = null; seekDrag = -1f; volDrag = -1f
            }
            MotionEvent.ACTION_CANCEL -> { pressed = null; seekDrag = -1f; volDrag = -1f }
        }
        invalidate()
        return true
    }

    private fun act(id: String) {
        val c = P.c ?: return
        when (id) {
            "prev" -> c.seekToPrevious()
            "next" -> c.seekToNext()
            "play" -> {
                if (c.mediaItemCount == 0) { if (P.library.isNotEmpty()) P.play(P.library, 0) }
                else { if (c.playbackState == Player.STATE_IDLE) c.prepare(); if (c.playbackState == Player.STATE_ENDED) c.seekTo(0, 0); c.play() }
            }
            "pause" -> if (c.isPlaying) c.pause() else if (c.mediaItemCount > 0) c.play()
            "stop" -> { c.pause(); c.seekTo(0) }
            "eject" -> onEject?.invoke()
            "shuf" -> P.toggleShuffle()
            "rep" -> c.repeatMode = when (c.repeatMode) {
                Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                else -> Player.REPEAT_MODE_OFF
            }
            "time" -> P.showRemaining = !P.showRemaining
            "llama" -> {
                // five quick taps and it spits (from its mouth, in window coordinates)
                val now = SystemClock.uptimeMillis()
                llamaTaps.addLast(now)
                while (llamaTaps.isNotEmpty() && llamaTaps.first() < now - 2500) llamaTaps.removeFirst()
                if (llamaTaps.size >= 5) {
                    llamaTaps.clear()
                    val loc = IntArray(2); getLocationInWindow(loc)
                    Spit.fire(loc[0] + ox + (5.5f + 10f * 1.12f) * s, loc[1] + oy + (1.9f + 2.5f * 1.12f) * s, 1.12f * s)
                }
            }
        }
    }
}

fun fmt(ms: Long): String {
    if (ms <= 0) return "0:00"
    val s = ms / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, (s / 60) % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}
