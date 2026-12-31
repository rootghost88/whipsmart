package net.derekmacdonald.whipsmart

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import android.view.HapticFeedbackConstants
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.max

object W {
    val Bg = Color(0xFF0A0C10)
    val Surface = Color(0xFF13161D)
    val Surface2 = Color(0xFF1B1F28)
    val Line = Color(0xFF262B36)
    val Text = Color(0xFFF2F4F8)
    val Muted = Color(0xFF8C94A6)
    val Faint = Color(0xFF5A6172)
    val Led = Color(0xFF4ADE80)
    val LedYellow = Color(0xFFE8E84A)
    val LedRed = Color(0xFFFF5A36)
}

/** The accent colour of whatever is playing (taken from its artwork). */
val LocalAccent = staticCompositionLocalOf { W.Led }

@Composable
fun WhipsmartTheme(accent: Color, content: @Composable () -> Unit) {
    val a by animateColorAsState(accent, tween(700), label = "accent")
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = a, onPrimary = Color.Black, background = W.Bg, surface = W.Surface,
            surfaceContainer = W.Surface, surfaceContainerHigh = W.Surface2, surfaceContainerLow = W.Bg,
            onSurface = W.Text, onSurfaceVariant = W.Muted, onBackground = W.Text, outline = W.Line,
            secondaryContainer = a.copy(alpha = 0.18f), onSecondaryContainer = a,
        ),
    ) { CompositionLocalProvider(LocalAccent provides a, content = content) }
}

object Type {
    val Display = TextStyle(fontSize = 30.sp, fontWeight = FontWeight.Black, letterSpacing = (-0.5).sp, color = W.Text)
    val Title = TextStyle(fontSize = 22.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.2).sp, color = W.Text)
    val Section = TextStyle(fontSize = 18.sp, fontWeight = FontWeight.Bold, color = W.Text)
    val Body = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = W.Text)
    val Sub = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Medium, color = W.Muted)
    val Tiny = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp, color = W.Muted)
    val Mono = TextStyle(fontSize = 12.sp, fontFamily = FontFamily.Monospace, color = W.Muted)
}

/** Light haptic tick, used on every button press. */
@Composable
fun rememberTick(): () -> Unit {
    val v = LocalView.current
    return remember(v) { { v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP) } }
}

/** Icon button that squishes a little when pressed. */
@Composable
fun PressIcon(
    icon: ImageVector, desc: String, onClick: () -> Unit, modifier: Modifier = Modifier,
    size: Dp = 48.dp, iconSize: Dp = 26.dp, tint: Color = W.Text, bg: Color = Color.Transparent,
) {
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val tick = rememberTick()
    Box(
        modifier.size(size).scale(if (pressed) 0.88f else 1f).clip(RoundedCornerShape(50))
            .background(bg).clickable(src, null) { tick(); onClick() },
        contentAlignment = Alignment.Center,
    ) { Icon(icon, desc, Modifier.size(iconSize), tint = tint) }
}

/** Square artwork with a rounded corner, or a tinted letter tile when there is none. */
@Composable
fun ArtTile(img: ImageBitmap?, label: String, modifier: Modifier = Modifier, radius: Dp = 10.dp) {
    Box(modifier.clip(RoundedCornerShape(radius)).background(W.Surface2), contentAlignment = Alignment.Center) {
        if (img != null) Image(img, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else {
            val hue = (label.hashCode() and 0x7fffffff) % 360
            Box(
                Modifier.fillMaxSize().background(
                    Brush.linearGradient(listOf(Color.hsl(hue.toFloat(), 0.45f, 0.28f), Color.hsl(((hue + 40) % 360).toFloat(), 0.5f, 0.16f))),
                ),
                contentAlignment = Alignment.Center,
            ) { Text(section(label).toString(), style = Type.Title.copy(color = Color.White.copy(alpha = 0.55f))) }
        }
    }
}

// --------------------------------------------------------------------------------------------- pixel llama
private val LLAMA = arrayOf(
    "......#.#.", "......###.", "......#o##", "......##..", "......##..",
    "#######...", "#######...", ".######...", ".##..##...", ".##..##...",
)
private val LLAMA_STEP = arrayOf("..##..##..", ".#..##.#..")

/** Our own little 10x10 pixel llama; trots while music plays. With [spit], five quick taps make it spit. */
@Composable
fun Llama(modifier: Modifier = Modifier, color: Color = LocalAccent.current, trot: Boolean = false, spit: Boolean = false) {
    var t by remember { mutableLongStateOf(0L) }
    if (trot) LaunchedEffect(Unit) { while (true) withFrameNanos { t = it / 1_000_000 } }
    var spitAt by remember { mutableLongStateOf(0L) }
    var mouthOpen by remember { mutableStateOf(false) }
    LaunchedEffect(spitAt) { if (spitAt > 0) { mouthOpen = true; kotlinx.coroutines.delay(320); mouthOpen = false } }
    var origin by remember { mutableStateOf(Offset.Zero) }
    var side by remember { mutableFloatStateOf(0f) }
    val taps = remember { LlamaTaps() }
    val view = androidx.compose.ui.platform.LocalView.current
    val m = if (!spit) modifier else modifier
        .onGloballyPositioned { origin = it.positionInRoot(); side = it.size.width.toFloat() }
        .pointerInput(Unit) {
            detectTapGestures {
                if (taps.tap()) {
                    view.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                    spitAt = android.os.SystemClock.uptimeMillis()
                    Spit.fire(origin.x + side, origin.y + side * 0.25f, side / 10f)
                }
            }
        }
    Canvas(m) {
        val px = size.minDimension / 10f
        val step = (t / 260) % 2
        for (y in 0 until 10) {
            val row = when {
                mouthOpen && y == 2 -> "......#o#."
                mouthOpen && y == 3 -> "......##.#"
                trot && y >= 8 -> LLAMA_STEP[((step + y) % 2).toInt()]
                else -> LLAMA[y]
            }
            for (x in 0 until 10) {
                val ch = row[x]
                if (ch == '#') drawRect(color, Offset(x * px, y * px), Size(px + 0.5f, px + 0.5f))
                else if (ch == 'o') drawRect(Color.Black, Offset(x * px, y * px), Size(px + 0.5f, px + 0.5f))
            }
        }
    }
}

// --------------------------------------------------------------------------------------------- LED spectrum
/** Classic segmented LED spectrum with falling peaks, driven by the audio tap. */
@Composable
fun LedSpectrum(modifier: Modifier = Modifier, bars: Int = 24, segments: Int = 16, active: Boolean = true, accent: Color = LocalAccent.current, gap: Float = 0.28f) {
    val levels = remember(bars) { FloatArray(bars) }
    val shown = remember(bars) { FloatArray(bars) }
    val peaks = remember(bars) { FloatArray(bars) }
    var frame by remember { mutableLongStateOf(0L) }
    LaunchedEffect(active) { while (true) withFrameNanos { frame = it } }
    var last by remember { mutableLongStateOf(0L) }
    Canvas(modifier) {
        val now = frame
        val dt = if (last == 0L) 0.016f else ((now - last) / 1e9f).coerceIn(0f, 0.1f)
        last = now
        if (active) { Spectrum.update(); Spectrum.bands(levels) } else levels.fill(0f)
        val bw = size.width / bars
        val sh = size.height / segments
        for (i in 0 until bars) {
            shown[i] = if (levels[i] > shown[i]) levels[i] else max(levels[i], shown[i] - dt * 1.6f)
            peaks[i] = if (shown[i] >= peaks[i]) shown[i] else max(0f, peaks[i] - dt * 0.45f)
            val lit = (shown[i] * segments).toInt()
            val x = i * bw + bw * gap / 2
            val w = bw * (1 - gap)
            for (s in 0 until segments) {
                val frac = (s + 1f) / segments
                val base = when { frac < 0.6f -> accent; frac < 0.82f -> W.LedYellow; else -> W.LedRed }
                val on = s < lit
                val y = size.height - (s + 1) * sh + sh * 0.14f
                drawRoundRect(if (on) base else base.copy(alpha = 0.07f), Offset(x, y), Size(w, sh * 0.72f), CornerRadius(sh * 0.15f))
            }
            val ps = (peaks[i] * segments).toInt().coerceAtMost(segments - 1)
            if (peaks[i] > 0.04f) {
                val y = size.height - (ps + 1) * sh + sh * 0.14f
                drawRoundRect(Color.White.copy(alpha = 0.85f), Offset(x, y), Size(w, sh * 0.72f), CornerRadius(sh * 0.15f))
            }
        }
    }
}

/** Tiny 4-bar bouncing equalizer glyph for "this is playing" rows. */
@Composable
fun PlayingBars(modifier: Modifier = Modifier, playing: Boolean, color: Color = LocalAccent.current) {
    var frame by remember { mutableLongStateOf(0L) }
    LaunchedEffect(playing) { if (playing) while (true) withFrameNanos { frame = it } }
    Canvas(modifier) {
        val t = frame / 1e9f
        val n = 4
        val bw = size.width / (n * 1.6f)
        for (i in 0 until n) {
            val h = if (playing) 0.3f + 0.7f * ((kotlin.math.sin(t * (5.3f + i * 1.7f) + i * 1.3f) + 1f) / 2f) else 0.3f
            val bh = size.height * h
            drawRoundRect(color, Offset(i * bw * 1.6f, size.height - bh), Size(bw, bh), CornerRadius(bw / 2))
        }
    }
}
