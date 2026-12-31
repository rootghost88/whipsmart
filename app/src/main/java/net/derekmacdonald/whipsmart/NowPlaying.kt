package net.derekmacdonald.whipsmart

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.Player
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

private enum class Visual(val label: String, val icon: ImageVector) {
    ART("Album art", Icons.Rounded.Image), SPECTRUM("Spectrum", Icons.Rounded.GraphicEq), CLASSIC("Classic", Icons.Rounded.Radio),
    TRIP("Visuals", Icons.Rounded.BlurOn)
}

/** Full player. [sheet] null = always-open pane (unfolded layout). */
@Composable
fun NowPlaying(modifier: Modifier, sheet: PlayerSheet?) {
    val t = NowState.track
    val accent = LocalAccent.current
    val art = rememberArt(t, 1024, perTrack = true)
    Box(modifier.background(W.Bg)) {
        // blurred artwork wash behind everything
        Crossfade(art, animationSpec = tween(600), label = "bg") { img ->
            if (img != null) Image(
                img, null, Modifier.fillMaxSize().blur(80.dp).graphicsLayer { alpha = 0.55f; scaleX = 1.3f; scaleY = 1.3f },
                contentScale = ContentScale.Crop,
            ) else Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(accent.copy(alpha = 0.25f), W.Bg))))
        }
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.25f), 0.55f to W.Bg.copy(alpha = 0.78f), 1f to W.Bg)))

        val drag = if (sheet != null) Modifier.draggable(rememberDraggableState { sheet.drag(it) }, Orientation.Vertical, onDragStopped = { sheet.settle(it) }) else Modifier
        Column(
            Modifier.fillMaxSize().then(drag).statusBarsPadding().navigationBarsPadding().padding(horizontal = 22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            TopBar(t, sheet)
            Spacer(Modifier.height(8.dp))
            val lyrics = rememberLyrics(t)
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Crossfade(Ui.lyricsOpen, animationSpec = tween(300), label = "lyrics") { open ->
                    if (open) LyricsPanel(lyrics, Modifier.fillMaxSize())
                    else Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Stage(t, art, Modifier.aspectRatio(1f, matchHeightConstraintsFirst = true).fillMaxSize())
                    }
                }
            }
            Spacer(Modifier.height(22.dp))
            TitleRow(t)
            Spacer(Modifier.height(14.dp))
            SeekBar()
            Spacer(Modifier.height(6.dp))
            Transport()
            Spacer(Modifier.height(14.dp))
            BottomRow(lyrics != null)
            Spacer(Modifier.height(10.dp))
        }
    }
}

@Composable
private fun TopBar(t: Track?, sheet: PlayerSheet?) {
    Row(Modifier.fillMaxWidth().height(56.dp), verticalAlignment = Alignment.CenterVertically) {
        if (sheet != null) PressIcon(Icons.Rounded.KeyboardArrowDown, "Close", { sheet.close() }, iconSize = 32.dp)
        else Llama(Modifier.padding(start = 8.dp).size(28.dp), trot = NowState.playing, spit = true)
        Column(
            Modifier.weight(1f).clickable(enabled = t != null) { t?.let { Ui.goTo(Route.AlbumR(it.albumId)) } },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(if (sheet == null) "NOW PLAYING" else "PLAYING FROM", style = Type.Tiny)
            Text(t?.album?.ifBlank { null } ?: "Whipsmart", style = Type.Body, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        PressIcon(Icons.Rounded.MoreVert, "More", { t?.let { Ui.menu = Ui.menuFor(it) } })
    }
}

/** Artwork / spectrum / classic window. Tap to cycle, swipe sideways to change track. */
@Composable
private fun Stage(t: Track?, art: androidx.compose.ui.graphics.ImageBitmap?, modifier: Modifier) {
    val mode = Visual.entries[Ui.npMode.coerceIn(0, Visual.entries.lastIndex)]
    val scope = rememberCoroutineScope()
    val dx = remember { Animatable(0f) }
    val tick = rememberTick()
    var label by remember { mutableStateOf<String?>(null) }
    var labelId by remember { mutableIntStateOf(0) }
    LaunchedEffect(labelId) { if (labelId > 0) { delay(1100); label = null } }
    val playScale by animateFloatAsState(if (NowState.playing || mode != Visual.ART) 1f else 0.92f, spring(0.55f, Spring.StiffnessLow), label = "breathe")
    // prefetch neighbours so swipes land on loaded art
    val ctx = LocalContext.current.applicationContext
    LaunchedEffect(NowState.index, NowState.queue) {
        val q = NowState.queue; val i = NowState.index
        for (j in listOf(i + 1, i - 1)) q.getOrNull(j)?.let { n -> launch(ArtCache.io) { ArtCache.load(ctx, n, 1024, true) } }
    }
    BoxWithConstraints(
        modifier
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragEnd = {
                        scope.launch {
                            val w = size.width.toFloat()
                            if (abs(dx.value) > w * 0.22f) {
                                tick()
                                val next = dx.value < 0
                                dx.animateTo(if (next) -w else w, tween(150))
                                if (next) P.c?.seekToNext() else P.c?.seekToPrevious()
                                dx.snapTo(if (next) w * 0.5f else -w * 0.5f)
                            }
                            dx.animateTo(0f, spring(0.75f, Spring.StiffnessMediumLow))
                        }
                    },
                    onDragCancel = { scope.launch { dx.animateTo(0f) } },
                ) { ch, d -> ch.consume(); scope.launch { dx.snapTo(dx.value + d) } }
            }
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = {
                        tick()
                        Ui.npMode = (Ui.npMode + 1) % Visual.entries.size
                        label = Visual.entries[Ui.npMode].label; labelId++
                    },
                    onDoubleTap = { P.togglePlay() },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        val w = constraints.maxWidth.toFloat()
        Box(
            Modifier.fillMaxSize()
                .graphicsLayer {
                    scaleX = playScale; scaleY = playScale
                    translationX = dx.value
                    rotationZ = dx.value / w * 6f
                    alpha = 1f - (abs(dx.value) / w).coerceIn(0f, 0.6f)
                }
                .shadow(28.dp, RoundedCornerShape(22.dp), ambientColor = LocalAccent.current, spotColor = Color.Black)
                .clip(RoundedCornerShape(22.dp))
                .background(W.Surface2),
        ) {
            AnimatedContent(mode, transitionSpec = { fadeIn(tween(300)) togetherWith fadeOut(tween(200)) }, label = "stage") { m ->
                when (m) {
                    Visual.ART -> if (art != null) Image(art, t?.album, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) else NoArt(t)
                    Visual.SPECTRUM -> Box(Modifier.fillMaxSize().background(Color(0xFF07090C)).padding(18.dp)) {
                        LedSpectrum(Modifier.fillMaxSize(), bars = 20, segments = 22, active = NowState.playing)
                    }
                    Visual.CLASSIC -> Column(Modifier.fillMaxSize().background(Color(0xFF07090C)), verticalArrangement = Arrangement.Center) {
                        AndroidView(
                            factory = { MainWindowView(it).apply { onEject = { Ui.goTab(Tab.LIBRARY) } } },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        LedSpectrum(Modifier.fillMaxWidth().weight(1f).padding(14.dp), bars = 28, segments = 14, active = NowState.playing)
                    }
                    Visual.TRIP -> Box(Modifier.fillMaxSize()) {
                        TripViz(Modifier.fillMaxSize())
                        Box(
                            Modifier.align(Alignment.BottomEnd).padding(12.dp).size(42.dp).clip(CircleShape)
                                .background(Color.Black.copy(alpha = 0.45f)).clickable { Ui.vizFull = true },
                            contentAlignment = Alignment.Center,
                        ) { Icon(Icons.Rounded.Fullscreen, "Full screen", tint = Color.White) }
                    }
                }
            }
        }
        AnimatedVisibility(label != null, enter = fadeIn() + scaleIn(initialScale = 0.9f), exit = fadeOut() + scaleOut(targetScale = 0.9f)) {
            Row(
                Modifier.clip(RoundedCornerShape(50)).background(Color.Black.copy(alpha = 0.7f)).padding(horizontal = 16.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(mode.icon, null, tint = W.Text, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(label.orEmpty(), style = Type.Body)
            }
        }
    }
}

@Composable
private fun NoArt(t: Track?) {
    val accent = LocalAccent.current
    Box(
        Modifier.fillMaxSize().background(Brush.linearGradient(listOf(accent.copy(alpha = 0.35f), W.Surface2, Color(0xFF0B0D12)))),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Llama(Modifier.size(120.dp), trot = NowState.playing, spit = true)
            Spacer(Modifier.height(14.dp))
            Text(if (t == null) "Nothing playing" else "No album art", style = Type.Sub)
        }
    }
}

@Composable
private fun TitleRow(t: Track?) {
    val accent = LocalAccent.current
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            AnimatedContent(t?.title ?: "Tap play to shuffle everything", transitionSpec = { fadeIn(tween(250)) togetherWith fadeOut(tween(150)) }, label = "title") { s ->
                Text(s, style = Type.Title.copy(fontSize = 24.sp), maxLines = 1, modifier = Modifier.basicMarquee(initialDelayMillis = 2000))
            }
            Text(
                t?.artist?.ifBlank { null } ?: if (t == null) "${NowState.lib.tracks.size} songs in your library" else "Unknown artist",
                style = Type.Body.copy(color = accent.copy(alpha = 0.9f), fontSize = 16.sp), maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.clickable(enabled = t != null) { t?.let { tr -> Ui.goTo(Route.ArtistR(tr.mainArtist())) } },
            )
        }
        if (t != null) {
            val fav = remember(Store.version, t.id) { Store.isFav(t.id) }
            val pop by animateFloatAsState(if (fav) 1f else 0f, spring(0.4f, Spring.StiffnessMedium), label = "fav")
            PressIcon(
                if (fav) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, if (fav) "Unfavourite" else "Favourite",
                { val on = Store.toggleFav(t.id); Ui.toast(if (on) "Added to favourites" else "Removed from favourites") },
                modifier = Modifier.graphicsLayer { scaleX = 1f + pop * 0.12f; scaleY = 1f + pop * 0.12f },
                iconSize = 28.dp, tint = if (fav) accent else W.Muted,
            )
        }
    }
}

@Composable
private fun SeekBar() {
    val accent = LocalAccent.current
    val (pos, dur) = rememberPosition().value
    var drag by remember { mutableStateOf<Float?>(null) }
    var hold by remember { mutableStateOf<Pair<Float, Long>?>(null) }   // just-seeked value, until the player catches up
    val now = System.currentTimeMillis()
    val live = if (dur > 0) (pos.toFloat() / dur).coerceIn(0f, 1f) else 0f
    val frac = drag ?: hold?.takeIf { now - it.second < 700 }?.first ?: live
    val tick = rememberTick()
    val thumb by animateDpAsState(if (drag != null) 11.dp else 7.dp, label = "thumb")
    val density = LocalDensity.current
    fun seek(f: Float) { val c = P.c ?: return; if (dur > 0) { c.seekTo((f * dur).toLong()); hold = f to System.currentTimeMillis() } }
    Column(Modifier.fillMaxWidth()) {
        Canvas(
            Modifier.fillMaxWidth().height(36.dp)
                .pointerInput(dur) { detectTapGestures { o -> tick(); seek((o.x / size.width).coerceIn(0f, 1f)) } }
                .pointerInput(dur) {
                    detectHorizontalDragGestures(
                        onDragStart = { o -> drag = (o.x / size.width).coerceIn(0f, 1f); tick() },
                        onDragEnd = { drag?.let { seek(it) }; drag = null },
                        onDragCancel = { drag = null },
                    ) { ch, _ -> ch.consume(); drag = (ch.position.x / size.width).coerceIn(0f, 1f) }
                },
        ) {
            val h = with(density) { (if (drag != null) 6.dp else 4.dp).toPx() }
            val y = size.height / 2
            drawRoundRect(Color.White.copy(alpha = 0.14f), Offset(0f, y - h / 2), Size(size.width, h), CornerRadius(h / 2))
            drawRoundRect(accent, Offset(0f, y - h / 2), Size(size.width * frac, h), CornerRadius(h / 2))
            val r = thumb.toPx()
            drawCircle(accent.copy(alpha = 0.25f), r * 1.9f, Offset(size.width * frac, y))
            drawCircle(Color.White, r, Offset(size.width * frac, y))
        }
        Row(Modifier.fillMaxWidth()) {
            Text(fmt((frac * dur).toLong()), style = Type.Mono.copy(color = if (drag != null) accent else W.Muted))
            Spacer(Modifier.weight(1f))
            Text("-" + fmt(dur - (frac * dur).toLong()), style = Type.Mono)
        }
    }
}

@Composable
private fun Transport() {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Toggle(Icons.Rounded.Shuffle, "Shuffle", NowState.shuffled) { P.toggleShuffle() }
        PressIcon(Icons.Rounded.SkipPrevious, "Previous", { P.c?.seekToPrevious() }, size = 64.dp, iconSize = 42.dp)
        PlayButton()
        PressIcon(Icons.Rounded.SkipNext, "Next", { P.c?.seekToNext() }, size = 64.dp, iconSize = 42.dp)
        Toggle(if (NowState.repeat == Player.REPEAT_MODE_ONE) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat, "Repeat", NowState.repeat != Player.REPEAT_MODE_OFF) { P.cycleRepeat() }
    }
}

@Composable
private fun PlayButton() {
    val accent = LocalAccent.current
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val tick = rememberTick()
    Box(
        Modifier.size(78.dp).scale(if (pressed) 0.9f else 1f)
            .shadow(18.dp, CircleShape, ambientColor = accent, spotColor = accent)
            .clip(CircleShape).background(accent)
            .clickable(src, null) { tick(); P.togglePlay() },
        contentAlignment = Alignment.Center,
    ) {
        AnimatedContent(NowState.playing, transitionSpec = { (fadeIn(tween(160)) + scaleIn(initialScale = 0.6f)) togetherWith (fadeOut(tween(100)) + scaleOut(targetScale = 0.6f)) }, label = "pp") { p ->
            Icon(if (p) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (p) "Pause" else "Play", tint = Color.Black, modifier = Modifier.size(44.dp))
        }
    }
}

@Composable
private fun Toggle(icon: ImageVector, desc: String, on: Boolean, onClick: () -> Unit) {
    val accent = LocalAccent.current
    Box(contentAlignment = Alignment.BottomCenter) {
        PressIcon(icon, desc, onClick, size = 52.dp, iconSize = 26.dp, tint = if (on) accent else W.Muted)
        if (on) Box(Modifier.padding(bottom = 3.dp).size(4.dp).clip(CircleShape).background(accent))
    }
}

@Composable
private fun BottomRow(hasLyrics: Boolean) {
    val accent = LocalAccent.current
    val q = NowState.queue
    val i = NowState.index
    val next = q.getOrNull(i + 1) ?: if (NowState.repeat == Player.REPEAT_MODE_ALL) q.firstOrNull() else null
    val tick = rememberTick()
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f).height(52.dp).clip(RoundedCornerShape(14.dp)).background(Color.White.copy(alpha = 0.07f))
                .clickable { tick(); Ui.queueOpen = true }.padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.AutoMirrored.Rounded.QueueMusic, "Queue", tint = W.Text, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("UP NEXT", style = Type.Tiny.copy(fontSize = 10.sp))
                Text(next?.title ?: "End of queue", style = Type.Body.copy(fontSize = 14.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Spacer(Modifier.width(8.dp))
        SquareButton(Icons.Rounded.Lyrics, "Lyrics", Ui.lyricsOpen, dim = !hasLyrics) { Ui.lyricsOpen = !Ui.lyricsOpen }
        Spacer(Modifier.width(8.dp))
        SquareButton(Icons.Rounded.Equalizer, "Equalizer", Eq.on) { Ui.eqOpen = true }
        Spacer(Modifier.width(8.dp))
        val sleep = sleepStatus()
        Box(
            Modifier.height(52.dp).widthIn(min = 52.dp).clip(RoundedCornerShape(14.dp))
                .background(if (sleep != null || Ui.speed != 1f) accent.copy(alpha = 0.18f) else Color.White.copy(alpha = 0.07f))
                .clickable { tick(); Ui.sleepOpen = true }.padding(horizontal = 14.dp),
            contentAlignment = Alignment.Center,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Bedtime, "Sleep timer and speed", tint = if (sleep != null || Ui.speed != 1f) accent else W.Text, modifier = Modifier.size(22.dp))
                if (sleep != null) { Spacer(Modifier.width(6.dp)); Text(sleep.removeSuffix(" left"), style = Type.Body.copy(fontSize = 13.sp, color = accent)) }
                else if (Ui.speed != 1f) { Spacer(Modifier.width(6.dp)); Text(speedLabel(Ui.speed), style = Type.Body.copy(fontSize = 13.sp, color = accent)) }
            }
        }
    }
}

@Composable
private fun SquareButton(icon: ImageVector, desc: String, on: Boolean, dim: Boolean = false, onClick: () -> Unit) {
    val accent = LocalAccent.current
    val tick = rememberTick()
    Box(
        Modifier.size(52.dp).clip(RoundedCornerShape(14.dp))
            .background(if (on) accent.copy(alpha = 0.18f) else Color.White.copy(alpha = 0.07f))
            .clickable { tick(); onClick() },
        contentAlignment = Alignment.Center,
    ) { Icon(icon, desc, tint = if (on) accent else if (dim) W.Faint else W.Text, modifier = Modifier.size(22.dp)) }
}

/**
 * Half-folded on a table (horizontal hinge): the top half is the "screen" (art + titles, or lyrics),
 * the bottom half is the "deck" with every control in reach.
 */
@Composable
fun TabletopPlayer(hingeTop: Int, hingeBottom: Int) {
    val t = NowState.track
    val accent = LocalAccent.current
    val art = rememberArt(t, 1024, perTrack = true)
    val lyrics = rememberLyrics(t)
    val d = LocalDensity.current
    val topH = with(d) { hingeTop.toDp() }
    val gap = with(d) { (hingeBottom - hingeTop).coerceAtLeast(0).toDp() }
    Box(Modifier.fillMaxSize().background(W.Bg)) {
        Crossfade(art, animationSpec = tween(600), label = "ttbg") { img ->
            if (img != null) Image(img, null, Modifier.fillMaxSize().blur(80.dp).graphicsLayer { alpha = 0.45f }, contentScale = ContentScale.Crop)
        }
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.2f), 0.5f to W.Bg.copy(alpha = 0.7f), 1f to W.Bg)))
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().height(topH).statusBarsPadding().padding(horizontal = 32.dp, vertical = 18.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Stage(t, art, Modifier.fillMaxHeight().aspectRatio(1f))
                Spacer(Modifier.width(32.dp))
                if (Ui.lyricsOpen) LyricsPanel(lyrics, Modifier.weight(1f).fillMaxHeight())
                else Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Llama(Modifier.size(22.dp), trot = NowState.playing)
                        Spacer(Modifier.width(10.dp))
                        Text("NOW PLAYING", style = Type.Tiny.copy(color = accent, letterSpacing = 3.sp))
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(t?.title ?: "Nothing playing", style = Type.Display.copy(fontSize = 38.sp), maxLines = 1, modifier = Modifier.basicMarquee(initialDelayMillis = 2000))
                    Text(t?.artist.orEmpty(), style = Type.Title.copy(color = accent, fontSize = 22.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(t?.album.orEmpty(), style = Type.Sub.copy(fontSize = 16.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(18.dp))
                    LedSpectrum(Modifier.fillMaxWidth().height(72.dp), bars = 36, segments = 10, active = NowState.playing)
                }
            }
            Spacer(Modifier.height(gap))
            Box(Modifier.fillMaxWidth().weight(1f).navigationBarsPadding(), contentAlignment = Alignment.Center) {
                Column(
                    Modifier.widthIn(max = 760.dp).fillMaxHeight().padding(horizontal = 32.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.SpaceEvenly,
                ) {
                    SeekBar()
                    Transport()
                    BottomRow(lyrics != null)
                }
            }
        }
    }
}
