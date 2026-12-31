package net.derekmacdonald.whipsmart

import android.app.Activity
import android.graphics.RuntimeShader
import android.os.SystemClock
import android.util.Log
import android.view.HapticFeedbackConstants
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import kotlinx.coroutines.delay
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

// ============================================================================================ audio features

/** Bass / mid / treble, a beat pulse and a "drive" clock that runs faster when the music is loud. */
object VizAudio {
    var bass = 0f; var mid = 0f; var treb = 0f; var beat = 0f; var drive = 0f
    private val b = FloatArray(12)
    private var avgBass = 0f
    private var sinceBeat = 0f

    fun step(dt: Float, playing: Boolean) {
        if (playing) { Spectrum.update(); Spectrum.bands(b) } else b.fill(0f)
        val rb = (b[0] + b[1] + b[2]) / 3f
        val rm = (b[3] + b[4] + b[5] + b[6] + b[7]) / 5f
        val rt = (b[8] + b[9] + b[10] + b[11]) / 4f
        fun follow(cur: Float, raw: Float) = if (raw > cur) cur + (raw - cur) * 0.6f else max(raw, cur - dt * 1.6f)
        bass = follow(bass, rb); mid = follow(mid, rm); treb = follow(treb, rt)
        sinceBeat += dt
        if (playing && rb > avgBass * 1.28f + 0.06f && sinceBeat > 0.28f) { beat = 1f; sinceBeat = 0f }
        avgBass += (rb - avgBass) * min(1f, dt * 1.6f)
        beat = max(0f, beat - dt * 3f)
        drive += dt * (if (playing) 0.35f + bass * 1.3f + beat * 0.9f else 0.12f)
    }
}

// ============================================================================================ looks (AGSL)

private const val HEAD = """
uniform float2 iRes; uniform float iTime; uniform float bass; uniform float mid; uniform float treb; uniform float beat;
uniform float3 c1; uniform float3 c2;
float3 pal(float x) {
    float3 rainbow = 0.5 + 0.5 * cos(6.28318 * (x + float3(0.0, 0.33, 0.67)));
    float3 brand = mix(c1, c2, 0.5 + 0.5 * sin(6.28318 * x));
    return mix(rainbow, brand, 0.55);
}
float hash(float2 p) {   // sin-free hash: GPU sin() loses precision and shows tile seams
    float3 p3 = fract(float3(p.x, p.y, p.x) * 0.1031);
    p3 += dot(p3, float3(p3.y, p3.z, p3.x) + 33.33);
    return fract((p3.x + p3.y) * p3.z);
}
float noise(float2 p) {
    float2 i = floor(p); float2 f = fract(p); f = f * f * (3.0 - 2.0 * f);
    return mix(mix(hash(i), hash(i + float2(1.0, 0.0)), f.x), mix(hash(i + float2(0.0, 1.0)), hash(i + float2(1.0, 1.0)), f.x), f.y);
}
float fbm(float2 p) {
    float v = 0.0; float a = 0.5;
    for (int i = 0; i < 5; i++) { v += a * noise(p); p = p * 2.03 + float2(1.7, 9.2); a *= 0.5; }
    return v;
}
"""

private class Look(val name: String, val body: String)

private val LOOKS = listOf(
    Look("Wormhole", """
half4 main(float2 fc) {
    float2 uv = (fc - 0.5 * iRes) / iRes.y;
    float r = length(uv) + 0.001; float a = atan(uv.y, uv.x);
    float z = 0.4 / r + iTime * 0.9;
    float s = a / 6.28318 * 8.0 + iTime * 0.15 + bass * 0.6;
    float g = sin(z * 6.28318) * sin(s * 6.28318);
    float v = smoothstep(0.0, 0.9, abs(g));
    float3 col = pal(z * 0.15 + 0.12 * cos(a)) * (0.25 + 0.9 * v) * smoothstep(0.0, 0.6, r);
    col += pal(iTime * 0.1) * beat * 0.35 * exp(-r * 3.0);
    col *= 0.9 + bass * 0.6;
    return half4(half3(col), 1.0);
}"""),
    Look("Kaleidoscope", """
half4 main(float2 fc) {
    float2 uv = (fc - 0.5 * iRes) / iRes.y;
    float r = length(uv); float a = atan(uv.y, uv.x);
    float seg = 6.28318 / 6.0;
    a = mod(a + iTime * 0.1, seg); a = abs(a - seg * 0.5);
    float2 p = float2(cos(a), sin(a)) * r * (2.0 + bass * 0.8);
    for (int i = 0; i < 5; i++) { p = abs(p) / (dot(p, p) + 0.02) - (0.82 + 0.1 * sin(iTime * 0.2 + float(i))); }
    float v = length(p); v = v / (1.0 + v);
    float3 col = pal(v * 1.4 + iTime * 0.05 + r) * (0.25 + 1.1 * v);
    col *= 0.6 + mid * 0.7 + beat * 0.5;
    col *= smoothstep(1.3, 0.15, r);
    return half4(half3(col), 1.0);
}"""),
    Look("Plasma", """
half4 main(float2 fc) {
    float2 uv = fc / iRes.y * 3.0; float t = iTime;
    float v = sin(uv.x + t) + sin((uv.y + t) * 0.7) + sin((uv.x + uv.y + t) * 0.6);
    float2 c = uv + float2(sin(t * 0.33) * 2.0, cos(t * 0.5) * 2.0);
    v += sin(sqrt(dot(c, c) + 1.0) * (2.0 + bass * 2.0) + t);
    float3 col = pal(v * 0.25 + t * 0.03);
    col *= 0.55 + 0.45 * sin(v * 3.14159 + beat * 2.0) + bass * 0.35;
    return half4(half3(col), 1.0);
}"""),
    Look("Nebula", """
half4 main(float2 fc) {
    float2 uv = (fc - 0.5 * iRes) / iRes.y * 2.2; float t = mod(iTime * 0.25, 200.0);
    float2 q = float2(fbm(uv + t), fbm(uv + float2(5.2, 1.3) - t));
    float2 w = float2(fbm(uv + 3.0 * q + float2(1.7, 9.2) + t * 1.5), fbm(uv + 3.0 * q + float2(8.3, 2.8)));
    float f = fbm(uv + (3.0 + bass * 2.0) * w);
    float3 col = pal(f * 1.2 + t * 0.2) * (f * f * 1.8 + 0.12) + c1 * beat * 0.25;
    col *= 0.8 + mid * 0.6;
    return half4(half3(col), 1.0);
}"""),
    Look("Ripples", """
half4 main(float2 fc) {
    float2 uv = (fc - 0.5 * iRes) / iRes.y; float t = iTime;
    float v = 0.0;
    for (int i = 0; i < 3; i++) {
        float fi = float(i);
        float2 c = 0.35 * float2(sin(t * 0.4 + fi * 2.1), cos(t * 0.33 + fi * 1.7));
        float d = length(uv - c);
        v += sin(d * (28.0 + bass * 20.0) - t * 5.0 - fi) * exp(-d * 2.2);
    }
    float3 col = pal(v * 0.3 + length(uv) * 0.6 + t * 0.05) * (0.3 + 0.7 * abs(v));
    col += c2 * beat * 0.3 * smoothstep(0.6, 0.0, length(uv));
    return half4(half3(col), 1.0);
}"""),
    Look("Starfield", """
half4 main(float2 fc) {
    float2 uv = (fc - 0.5 * iRes) / iRes.y;
    float3 col = float3(0.0);
    for (int l = 0; l < 4; l++) {
        float depth = fract(float(l) * 0.25 + iTime * 0.12);
        float scale = mix(18.0, 0.6, depth);
        float2 g = uv * scale + float2(float(l) * 7.3, float(l) * 3.1);
        float2 id = floor(g); float2 f = fract(g) - 0.5;
        float h = hash(id);
        float2 o = float2(hash(id + 3.1), hash(id + 7.7)) - 0.5;
        float d = length(f - o * 0.6);
        float star = smoothstep(0.08 + treb * 0.05, 0.0, d) * step(0.55, h);
        float fade = smoothstep(0.0, 0.3, depth) * smoothstep(1.0, 0.85, depth);
        col += pal(h + iTime * 0.02) * star * fade * (1.2 + bass);
    }
    col += mix(c1, c2, 0.5) * (0.05 + beat * 0.12) * smoothstep(1.0, 0.0, length(uv));
    return half4(half3(col), 1.0);
}"""),
)

/** Which look is showing, shared by the Now Playing stage and full screen. Changes on its own every 40 s. */
object VizLooks {
    val names get() = LOOKS.map { it.name }
    var index by mutableIntStateOf(0)
    var changedAt = 0L
    fun next() { index = (index + 1 + (0 until LOOKS.size - 1).random()) % LOOKS.size; changedAt = SystemClock.uptimeMillis() }
}

/** MilkDrop-flavoured GPU visuals (our own shaders), reacting to the music. */
@Composable
fun TripViz(modifier: Modifier = Modifier, accent: Color = LocalAccent.current) {
    val shaders = remember {
        LOOKS.map { l -> runCatching { RuntimeShader(HEAD + l.body) }.onFailure { Log.e("Whipsmart", "shader ${l.name}", it) }.getOrNull() }
    }
    var frame by remember { mutableLongStateOf(0L) }
    var prev by remember { mutableIntStateOf(-1) }
    var shown by remember { mutableIntStateOf(VizLooks.index) }
    var blendStart by remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) {
        var last = 0L
        while (true) withFrameNanos { n ->
            val dt = if (last == 0L) 0.016f else ((n - last) / 1e9f).coerceAtMost(0.1f)
            last = n
            VizAudio.step(dt, NowState.playing)
            val now = SystemClock.uptimeMillis()
            if (VizLooks.changedAt == 0L) VizLooks.changedAt = now
            if (NowState.playing && now - VizLooks.changedAt > 40_000) VizLooks.next()
            if (VizLooks.index != shown) { prev = shown; shown = VizLooks.index; blendStart = now }
            frame = n
        }
    }
    val c2 = remember(accent) { Color(min(1f, accent.blue + 0.2f), accent.red * 0.6f, min(1f, accent.green + 0.3f)) }
    Canvas(modifier.background(Color.Black)) {
        frame   // redraw every frame
        val blend = ((SystemClock.uptimeMillis() - blendStart) / 2500f).coerceIn(0f, 1f)
        fun draw(i: Int, alpha: Float) {
            val sh = shaders.getOrNull(i) ?: return
            sh.setFloatUniform("iRes", size.width, size.height)
            sh.setFloatUniform("iTime", VizAudio.drive)
            sh.setFloatUniform("bass", VizAudio.bass)
            sh.setFloatUniform("mid", VizAudio.mid)
            sh.setFloatUniform("treb", VizAudio.treb)
            sh.setFloatUniform("beat", VizAudio.beat)
            sh.setFloatUniform("c1", accent.red, accent.green, accent.blue)
            sh.setFloatUniform("c2", c2.red, c2.green, c2.blue)
            drawRect(ShaderBrush(sh), alpha = alpha)
        }
        if (blend < 1f && prev >= 0) draw(prev, 1f)
        draw(shown, if (prev >= 0) blend else 1f)
    }
}

/** Edge-to-edge visuals: tap for a new look, double-tap to play/pause, back (or X) to leave. */
@Composable
fun VizFullscreen() {
    val view = LocalView.current
    BackHandler { Ui.vizFull = false }
    DisposableEffect(Unit) {
        val win = (view.context as? Activity)?.window
        val ctl = win?.let { WindowCompat.getInsetsController(it, view) }
        ctl?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        ctl?.hide(WindowInsetsCompat.Type.systemBars())
        view.keepScreenOn = true
        onDispose { ctl?.show(WindowInsetsCompat.Type.systemBars()); view.keepScreenOn = false }
    }
    var chrome by remember { mutableIntStateOf(1) }
    LaunchedEffect(chrome) { delay(3500); chrome = 0 }
    var title by remember { mutableStateOf(false) }
    val t = NowState.track
    LaunchedEffect(t?.id) { if (t != null) { title = true; delay(4500); title = false } }
    Box(
        Modifier.fillMaxSize().background(Color.Black).pointerInput(Unit) {
            detectTapGestures(
                onTap = { VizLooks.next(); chrome++ ; view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK) },
                onDoubleTap = { P.togglePlay() },
            )
        },
    ) {
        TripViz(Modifier.fillMaxSize())
        AnimatedVisibility(title && t != null, Modifier.align(Alignment.Center).padding(32.dp), enter = fadeIn(), exit = fadeOut()) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(t?.title.orEmpty(), style = Type.Title.copy(fontSize = 30.sp), color = Color.White, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(t?.artist.orEmpty(), style = Type.Body, color = Color.White.copy(alpha = 0.75f), textAlign = TextAlign.Center)
            }
        }
        AnimatedVisibility(chrome > 0, Modifier.fillMaxSize(), enter = fadeIn(), exit = fadeOut()) {
            Box(Modifier.fillMaxSize().systemBarsPadding().padding(16.dp)) {
                Box(
                    Modifier.align(Alignment.TopEnd).size(48.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.5f)).clickable { Ui.vizFull = false },
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Rounded.Close, "Close", tint = Color.White) }
                Text(
                    "${LOOKS[VizLooks.index].name}  ·  tap for a new look  ·  double-tap to pause",
                    style = Type.Sub, color = Color.White.copy(alpha = 0.8f),
                    modifier = Modifier.align(Alignment.BottomCenter).clip(RoundedCornerShape(50)).background(Color.Black.copy(alpha = 0.5f)).padding(horizontal = 14.dp, vertical = 8.dp),
                )
            }
        }
    }
}

// ============================================================================================ the llama spits

/** Five quick taps on a llama and it spits across the screen. Positions are window pixels. */
object Spit {
    class Shot(val x: Float, val y: Float, val px: Float, val born: Long)
    val shots = mutableStateListOf<Shot>()
    private var told = false
    fun fire(x: Float, y: Float, px: Float) {
        shots += Shot(x, y, max(6f, px * 1.6f), SystemClock.uptimeMillis())
        if (!told) { told = true; Ui.toast("ptoo.") }
    }
}

private const val FLIGHT = 0.6f
private const val LIFE = 2.1f
private val SPLAT = listOf(0 to 0, 1 to 0, -1 to 0, 0 to -1, 1 to -1, -3 to -1, 3 to -2, -2 to 1, 4 to 1, 0 to -3, 2 to 2)

@Composable
fun SpitLayer() {
    if (Spit.shots.isEmpty()) return
    var frame by remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) {
        while (Spit.shots.isNotEmpty()) withFrameNanos {
            frame = it
            val now = SystemClock.uptimeMillis()
            Spit.shots.removeAll { s -> (now - s.born) / 1000f > LIFE }
        }
    }
    var origin by remember { mutableStateOf(Offset.Zero) }
    Canvas(Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInRoot() }) {
        frame
        val now = SystemClock.uptimeMillis()
        val wet = Color(0xFFD9F1FF)
        for (s in Spit.shots) {
            val t = (now - s.born) / 1000f
            val px = s.px
            val x0 = s.x - origin.x; val y0 = s.y - origin.y
            val reach = min(size.width * 0.55f, size.width - 24f - x0).coerceAtLeast(px * 12)
            val lift = size.width * 0.12f; val drop = size.width * 0.28f
            fun at(u: Float) = Offset(x0 + reach * u, y0 - lift * 4f * u * (1f - u) + drop * u * u)
            fun blob(o: Offset, n: Float, a: Float) = drawRect(wet.copy(alpha = a), Offset(o.x - n * px / 2, o.y - n * px / 2), Size(n * px, n * px))
            if (t < FLIGHT) {
                val u = t / FLIGHT
                blob(at(u), 3f, 0.95f)
                for (k in 1..4) { val uu = u - k * 0.06f; if (uu > 0f) blob(at(uu), if (k < 3) 2f else 1f, 0.85f - k * 0.16f) }
            } else {
                val land = at(1f)
                val since = t - FLIGHT
                val a = (1f - ((since - 1.0f) / 0.5f).coerceIn(0f, 1f)) * 0.95f
                val slide = since * px * 3f
                for ((dx, dy) in SPLAT) {
                    val spread = if (dx == 0 && dy == 0) 1f else min(1f, since * 8f)
                    blob(Offset(land.x + dx * px * spread, land.y + dy * px * spread + slide), 1f, a)
                }
                val drip = min(6f, since * 9f).toInt()
                for (k in 1..drip) blob(Offset(land.x, land.y + slide + k * px), 1f, a * (1f - k / 8f))
            }
        }
    }
}

/** Five-tap detector for a llama drawn in Compose; returns true when it should spit. */
class LlamaTaps {
    private val taps = ArrayDeque<Long>()
    fun tap(): Boolean {
        val now = SystemClock.uptimeMillis()
        taps.addLast(now)
        while (taps.isNotEmpty() && taps.first() < now - 2500) taps.removeFirst()
        if (taps.size >= 5) { taps.clear(); return true }
        return false
    }
}
