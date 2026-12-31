@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)

package net.derekmacdonald.whipsmart

import android.content.SharedPreferences
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.PlaylistPlay
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

// =============================================================================================== UI state

enum class Tab(val label: String, val icon: ImageVector) {
    HOME("Home", Icons.Rounded.Home), LIBRARY("Library", Icons.Rounded.LibraryMusic), SEARCH("Search", Icons.Rounded.Search)
}

enum class LibTab(val label: String) { PLAYLISTS("Playlists"), ALBUMS("Albums"), ARTISTS("Artists"), GENRES("Genres"), SONGS("Songs"), FOLDERS("Folders") }
enum class AlbumSort(val label: String) { ARTIST("Artist"), TITLE("Title"), RECENT("Recently added"), YEAR("Year") }

sealed interface Route {
    data object Root : Route
    data class AlbumR(val id: Long) : Route
    data class ArtistR(val name: String) : Route
    data class FolderR(val path: String) : Route
    data class GenreR(val name: String) : Route
    data class PlaylistR(val id: String) : Route
}

data class MenuTarget(
    val title: String, val subtitle: String, val art: Track?, val tracks: List<Track>,
    val albumId: Long? = null, val artist: String? = null,
    /** Set when the menu was opened from inside a user playlist (enables "Remove from playlist"). */
    val playlistId: String? = null, val playlistIndex: Int = -1,
    /** Set when the menu is for a folder (enables "Hide this folder"). */
    val folder: String? = null,
)

object Ui {
    var menu by mutableStateOf<MenuTarget?>(null)
    var queueOpen by mutableStateOf(false)
    var sleepOpen by mutableStateOf(false)
    var libTab by mutableStateOf(LibTab.ALBUMS)
    var albumSort by mutableStateOf(AlbumSort.ARTIST)
    var npMode by mutableIntStateOf(0)
    var eqOpen by mutableStateOf(false)
    var lyricsOpen by mutableStateOf(false)
    var settingsOpen by mutableStateOf(false)
    var leftHanded by mutableStateOf(false)
    /** Tracks waiting for "Add to playlist" to pick a destination. */
    var addTo by mutableStateOf<List<Track>?>(null)
    /** Name prompt: (title, initial text, on OK). */
    var prompt by mutableStateOf<Triple<String, String, (String) -> Unit>?>(null)
    var confirm by mutableStateOf<Pair<String, () -> Unit>?>(null)
    var vizFull by mutableStateOf(false)
    var statsOpen by mutableStateOf(false)
    var tagEdit by mutableStateOf<TagTarget?>(null)
    var speed by mutableFloatStateOf(1f)
    /** Opens the full-screen player. Set by the layout. */
    var openPlayer: () -> Unit = {}
    var rescan: () -> Unit = {}
    var toast by mutableStateOf<String?>(null); private set
    var toastId by mutableIntStateOf(0); private set
    /** Collapses the player (if open) and opens a screen. Set by the layout. */
    var goTo: (Route) -> Unit = {}
    var goTab: (Tab) -> Unit = {}
    var requestPermission: () -> Unit = {}

    fun toast(s: String) { toast = s; toastId++ }

    fun load(p: SharedPreferences) {
        libTab = LibTab.entries.firstOrNull { it.name == p.getString("libTabName", null) } ?: LibTab.ALBUMS
        leftHanded = p.getBoolean("leftHanded", false)
        albumSort = AlbumSort.entries.getOrElse(p.getInt("albumSort", 0)) { AlbumSort.ARTIST }
        npMode = p.getInt("npMode", 0)
        speed = p.getFloat("speed", 1f)
    }

    fun save(e: SharedPreferences.Editor) {
        e.putString("libTabName", libTab.name).putBoolean("leftHanded", leftHanded).putInt("albumSort", albumSort.ordinal).putInt("npMode", npMode)
    }

    fun menuFor(t: Track) = MenuTarget(t.title, listOf(t.artist, t.album).filter { it.isNotBlank() }.joinToString(" · "), t, listOf(t), t.albumId, t.mainArtist())
    fun menuFor(a: Album) = MenuTarget(a.title, a.artist, a.cover, a.tracks, a.id, a.artist.takeIf { it != "Various artists" })
}

class Nav {
    var tab by mutableStateOf(Tab.HOME)
    val stacks: Map<Tab, SnapshotStateList<Route>> = Tab.entries.associateWith { mutableStateListOf<Route>(Route.Root) }
    val stack get() = stacks.getValue(tab)
    val top: Route get() = stack.last()
    fun open(r: Route) { if (stack.last() != r) stack.add(r) }
    fun back(): Boolean = if (stack.size > 1) { stack.removeAt(stack.lastIndex); true } else false
    fun select(t: Tab) {
        if (t == tab) { val s = stack; while (s.size > 1) s.removeAt(s.lastIndex) } else tab = t
    }
}

/** 0 = mini player, 1 = full-screen player. Drag-driven, spring-settled. */
class PlayerSheet(private val scope: CoroutineScope) {
    val progress = Animatable(0f)
    var heightPx = 1f
    fun open() = scope.launch { progress.animateTo(1f, spring(0.86f, Spring.StiffnessMediumLow)) }
    fun close() = scope.launch { progress.animateTo(0f, spring(0.9f, Spring.StiffnessMediumLow)) }
    fun drag(dy: Float) = scope.launch { progress.snapTo((progress.value - dy / heightPx).coerceIn(0f, 1f)) }
    fun settle(v: Float) {
        val target = when { v < -900f -> 1f; v > 900f -> 0f; progress.value > 0.5f -> 1f; else -> 0f }
        if (target == 1f) open() else close()
    }
}

// =============================================================================================== playback position

@Composable
fun rememberPosition(): State<Pair<Long, Long>> = produceState(0L to 0L, NowState.track, NowState.playing, NowState.version) {
    while (true) {
        val c = P.c
        val d = c?.duration?.takeIf { it > 0 } ?: NowState.track?.durationMs ?: 0L
        value = (c?.currentPosition ?: 0L) to d
        delay(if (NowState.playing) 200 else 800)
    }
}

// =============================================================================================== root

@Composable
fun WhipsmartApp() {
    val art = rememberArt(NowState.track, 320, perTrack = true)
    val accent = rememberAccent(art, W.Led)
    WhipsmartTheme(accent) {
        val nav = remember { Nav() }
        val scope = rememberCoroutineScope()
        val sheet = remember { PlayerSheet(scope) }
        val act = androidx.activity.compose.LocalActivity.current
        var fold by remember { mutableStateOf<androidx.window.layout.FoldingFeature?>(null) }
        LaunchedEffect(act) {
            if (act != null) androidx.window.layout.WindowInfoTracker.getOrCreate(act).windowLayoutInfo(act).collect { info ->
                fold = info.displayFeatures.filterIsInstance<androidx.window.layout.FoldingFeature>().firstOrNull()
            }
        }
        val tabletop = fold?.let {
            it.state == androidx.window.layout.FoldingFeature.State.HALF_OPENED && it.orientation == androidx.window.layout.FoldingFeature.Orientation.HORIZONTAL
        } == true
        Box(Modifier.fillMaxSize().background(W.Bg)) {
            when {
                !NowState.permission -> PermissionScreen()
                tabletop -> TabletopPlayer(fold!!.bounds.top, fold!!.bounds.bottom)
                else -> BoxWithConstraints(Modifier.fillMaxSize()) {
                    if (maxWidth >= 600.dp) WideLayout(nav) else NarrowLayout(nav, sheet)
                }
            }
            LaunchedEffect(Unit) {
                Ui.goTo = { r -> sheet.close(); nav.open(r) }
                Ui.goTab = { t -> sheet.close(); nav.select(t) }
                Ui.openPlayer = { sheet.open() }
            }
            Ui.menu?.let { MenuSheet(it) }
            if (Ui.queueOpen) QueueSheet()
            if (Ui.sleepOpen) SleepSheet()
            if (Ui.eqOpen) EqSheet()
            if (Ui.settingsOpen) SettingsSheet()
            if (Ui.statsOpen) StatsSheet()
            Ui.tagEdit?.let { TagEditorSheet(it) }
            if (About.whatsNew) WhatsNewSheet()
            if (About.licences) LicencesDialog()
            Crash.pending?.let { CrashDialog(it) }
            Ui.addTo?.let { AddToPlaylistSheet(it) }
            Ui.prompt?.let { NamePrompt(it) }
            Ui.confirm?.let { ConfirmDialog(it) }
            if (Ui.vizFull) VizFullscreen()
            SpitLayer()
            ToastHost()
        }
    }
}

@Composable
private fun NarrowLayout(nav: Nav, sheet: PlayerSheet) {
    val imeOpen = WindowInsets.isImeVisible
    val p = sheet.progress.value
    BackHandler(p > 0.5f) { sheet.close() }
    BackHandler(p <= 0.5f && (nav.stack.size > 1 || nav.tab != Tab.HOME)) { if (!nav.back()) nav.select(Tab.HOME) }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        sheet.heightPx = constraints.maxHeight.toFloat()
        Column(Modifier.fillMaxSize().imePadding()) {
            Box(Modifier.weight(1f).fillMaxWidth().statusBarsPadding()) { Screens(nav) }
            AnimatedVisibility(NowState.track != null && !imeOpen, enter = slideInVertically { it } + fadeIn(), exit = slideOutVertically { it } + fadeOut()) {
                MiniPlayer(sheet, Modifier.graphicsLayer { alpha = (1f - p * 2.5f).coerceIn(0f, 1f) })
            }
            if (!imeOpen) BottomNav(nav)
        }
        if (p > 0.001f) {
            NowPlaying(
                Modifier.fillMaxSize().graphicsLayer {
                    translationY = (1f - p) * size.height
                    alpha = (p * 3f).coerceIn(0f, 1f)
                },
                sheet = sheet,
            )
        }
    }
}

@Composable
private fun WideLayout(nav: Nav) {
    BackHandler(nav.stack.size > 1 || nav.tab != Tab.HOME) { if (!nav.back()) nav.select(Tab.HOME) }
    Row(Modifier.fillMaxSize()) {
        Column(Modifier.weight(1f).fillMaxHeight().imePadding()) {
            Box(Modifier.weight(1f).fillMaxWidth().statusBarsPadding()) { Screens(nav) }
            if (!WindowInsets.isImeVisible) BottomNav(nav)
        }
        Box(Modifier.fillMaxHeight().width(1.dp).background(W.Line))
        NowPlaying(Modifier.weight(1.05f).fillMaxHeight(), sheet = null)
    }
}

@Composable
private fun Screens(nav: Nav) {
    val holder = rememberSaveableStateHolder()
    AnimatedContent(
        targetState = Triple(nav.tab, nav.stack.size, nav.top),
        transitionSpec = {
            val deeper = targetState.first == initialState.first && targetState.second > initialState.second
            val shallower = targetState.first == initialState.first && targetState.second < initialState.second
            when {
                deeper -> (slideInHorizontally(tween(260)) { it / 4 } + fadeIn(tween(260))) togetherWith fadeOut(tween(120))
                shallower -> (slideInHorizontally(tween(260)) { -it / 4 } + fadeIn(tween(260))) togetherWith fadeOut(tween(120))
                else -> fadeIn(tween(180)) togetherWith fadeOut(tween(120))
            }
        },
        label = "screens",
    ) { (tab, depth, route) ->
        holder.SaveableStateProvider("$tab/$depth/$route") {
            when (route) {
                Route.Root -> when (tab) {
                    Tab.HOME -> HomeScreen(nav)
                    Tab.LIBRARY -> LibraryScreen(nav)
                    Tab.SEARCH -> SearchScreen(nav)
                }
                is Route.AlbumR -> AlbumScreen(route.id, nav)
                is Route.ArtistR -> ArtistScreen(route.name, nav)
                is Route.FolderR -> FolderScreen(route.path, nav)
                is Route.GenreR -> GenreScreen(route.name, nav)
                is Route.PlaylistR -> PlaylistScreen(route.id, nav)
            }
        }
    }
}

// =============================================================================================== bottom nav

@Composable
private fun BottomNav(nav: Nav) {
    val accent = LocalAccent.current
    val tick = rememberTick()
    Column(Modifier.fillMaxWidth().background(W.Bg)) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(W.Line.copy(alpha = 0.6f)))
        Row(Modifier.fillMaxWidth().navigationBarsPadding().height(64.dp), verticalAlignment = Alignment.CenterVertically) {
            for (t in Tab.entries) {
                val sel = nav.tab == t
                Column(
                    Modifier.weight(1f).fillMaxHeight().clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null) { tick(); nav.select(t) },
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
                ) {
                    val bg by androidx.compose.animation.animateColorAsState(if (sel) accent.copy(alpha = 0.18f) else Color.Transparent, label = "navbg")
                    Box(Modifier.width(60.dp).height(30.dp).clip(RoundedCornerShape(50)).background(bg), contentAlignment = Alignment.Center) {
                        Icon(t.icon, t.label, Modifier.size(24.dp), tint = if (sel) accent else W.Muted)
                    }
                    Spacer(Modifier.height(3.dp))
                    Text(t.label, style = Type.Tiny.copy(letterSpacing = 0.3.sp, color = if (sel) W.Text else W.Muted))
                }
            }
        }
    }
}


// =============================================================================================== mini player

@Composable
private fun MiniPlayer(sheet: PlayerSheet, modifier: Modifier = Modifier) {
    val t = NowState.track ?: return
    val accent = LocalAccent.current
    val art = rememberArt(t, 320, perTrack = true)
    val (pos, dur) = rememberPosition().value
    val scope = rememberCoroutineScope()
    val dx = remember { Animatable(0f) }
    val density = LocalDensity.current
    val threshold = with(density) { 90.dp.toPx() }
    val tick = rememberTick()
    Box(
        modifier.padding(horizontal = 8.dp, vertical = 6.dp).fillMaxWidth().height(64.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(Brush.horizontalGradient(listOf(accent.copy(alpha = 0.22f).compositeOver(W.Surface2), W.Surface2)))
            .draggable(rememberDraggableState { sheet.drag(it) }, Orientation.Vertical, onDragStopped = { sheet.settle(it) })
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragEnd = {
                        val v = dx.value
                        scope.launch {
                            if (abs(v) > threshold) {
                                tick()
                                val dir = if (v < 0) 1 else -1
                                dx.animateTo(-dir * size.width.toFloat(), tween(140))
                                if (dir > 0) P.c?.seekToNext() else P.c?.seekToPrevious()
                                dx.snapTo(dir * size.width * 0.4f)
                            }
                            dx.animateTo(0f, spring(0.8f, Spring.StiffnessMedium))
                        }
                    },
                    onDragCancel = { scope.launch { dx.animateTo(0f) } },
                ) { ch, d -> ch.consume(); scope.launch { dx.snapTo(dx.value + d) } }
            }
            .clickable { sheet.open() },
    ) {
        Row(
            Modifier.fillMaxSize().padding(start = 8.dp, end = 4.dp).graphicsLayer { translationX = dx.value; alpha = 1f - (abs(dx.value) / size.width).coerceIn(0f, 0.7f) },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ArtTile(art, t.album.ifBlank { t.title }, Modifier.size(48.dp), radius = 10.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(t.title, style = Type.Body, maxLines = 1, modifier = Modifier.basicMarquee(initialDelayMillis = 2500))
                Text(t.artist.ifBlank { t.album }, style = Type.Sub, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            LedSpectrum(Modifier.size(22.dp, 20.dp), bars = 4, segments = 6, active = NowState.playing, gap = 0.35f)
            Spacer(Modifier.width(4.dp))
            PressIcon(if (NowState.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, "Play/pause", { P.togglePlay() }, iconSize = 30.dp)
            PressIcon(Icons.Rounded.SkipNext, "Next", { P.c?.seekToNext() })
        }
        val f = if (dur > 0) (pos.toFloat() / dur).coerceIn(0f, 1f) else 0f
        Box(Modifier.align(Alignment.BottomStart).padding(horizontal = 14.dp).fillMaxWidth().height(2.dp).clip(RoundedCornerShape(1.dp)).background(Color.White.copy(alpha = 0.10f))) {
            Box(Modifier.fillMaxWidth(f).fillMaxHeight().background(accent))
        }
    }
}


// =============================================================================================== toast

@Composable
private fun BoxScope.ToastHost() {
    val id = Ui.toastId
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(id) { if (id > 0) { visible = true; delay(1700); visible = false } }
    AnimatedVisibility(
        visible, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 150.dp),
        enter = fadeIn() + slideInVertically { it / 2 }, exit = fadeOut(),
    ) {
        Text(
            Ui.toast.orEmpty(), style = Type.Body.copy(color = Color.Black),
            modifier = Modifier.clip(RoundedCornerShape(50)).background(Color(0xFFF2F4F8)).padding(horizontal = 18.dp, vertical = 10.dp),
        )
    }
}

// =============================================================================================== action menu

@Composable
private fun MenuSheet(m: MenuTarget) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    fun done(f: () -> Unit) { f(); scope.launch { state.hide() }.invokeOnCompletion { Ui.menu = null } }
    ModalBottomSheet({ Ui.menu = null }, sheetState = state, containerColor = W.Surface, contentWindowInsets = { WindowInsets.navigationBars }) {
        val art = rememberArt(m.art, 320, perTrack = m.tracks.size == 1)
        Row(Modifier.padding(horizontal = 20.dp).padding(bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            ArtTile(art, m.title, Modifier.size(56.dp))
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(m.title, style = Type.Section, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(m.subtitle + if (m.tracks.size > 1) " · ${m.tracks.size} songs" else "", style = Type.Sub, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        HorizontalDivider(color = W.Line)
        val n = m.tracks.size
        MenuItem(Icons.Rounded.PlayArrow, "Play") { done { P.play(m.tracks, 0) } }
        if (n > 1) MenuItem(Icons.Rounded.Shuffle, "Shuffle") { done { P.shufflePlay(m.tracks) } }
        MenuItem(Icons.AutoMirrored.Rounded.PlaylistPlay, "Play next") { done { P.playNext(m.tracks); Ui.toast(if (n == 1) "Playing next" else "$n songs playing next") } }
        MenuItem(Icons.Rounded.AddToQueue, "Add to queue") { done { P.enqueue(m.tracks); Ui.toast(if (n == 1) "Added to queue" else "Added $n songs to queue") } }
        MenuItem(Icons.AutoMirrored.Rounded.PlaylistAdd, "Add to playlist…") { done { Ui.addTo = m.tracks } }
        if (n == 1) {
            val id = m.tracks[0].id
            val fav = remember(Store.version) { Store.isFav(id) }
            MenuItem(if (fav) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, if (fav) "Remove from favourites" else "Add to favourites") {
                done { val on = Store.toggleFav(id); Ui.toast(if (on) "Added to favourites" else "Removed from favourites") }
            }
        }
        if (m.playlistId != null && m.playlistIndex >= 0) MenuItem(Icons.Rounded.RemoveCircleOutline, "Remove from playlist") {
            done { Store.removeAt(m.playlistId, m.playlistIndex); Ui.toast("Removed from playlist") }
        }
        if (m.folder != null) MenuItem(Icons.Rounded.VisibilityOff, "Hide this folder") {
            done { Ui.confirm = "Hide \"${m.title}\" from your library? You can bring it back in Settings." to { Options.hide(m.folder); Ui.rescan(); Ui.toast("Folder hidden") } }
        }
        if (n == 1) MenuItem(Icons.Rounded.Edit, "Edit tags & info") { done { Ui.tagEdit = TagTarget(m.tracks, album = false) } }
        else if (m.albumId != null && m.tracks.all { it.albumId == m.albumId }) MenuItem(Icons.Rounded.Edit, "Edit album") { done { Ui.tagEdit = TagTarget(m.tracks, album = true) } }
        if (m.albumId != null && n == 1) MenuItem(Icons.Rounded.Album, "Go to album") { done { Ui.goTo(Route.AlbumR(m.albumId)) } }
        if (m.artist != null && NowState.lib.artistByName.containsKey(m.artist)) MenuItem(Icons.Rounded.Person, "Go to artist") { done { Ui.goTo(Route.ArtistR(m.artist)) } }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun MenuItem(icon: ImageVector, label: String, onClick: () -> Unit) {
    val tick = rememberTick()
    Row(
        Modifier.fillMaxWidth().clickable { tick(); onClick() }.padding(horizontal = 24.dp).height(56.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = W.Text, modifier = Modifier.size(24.dp))
        Spacer(Modifier.width(20.dp))
        Text(label, style = Type.Body)
    }
}

// =============================================================================================== sleep timer

@Composable
private fun SleepSheet() {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    fun done(f: () -> Unit) { f(); scope.launch { state.hide() }.invokeOnCompletion { Ui.sleepOpen = false } }
    ModalBottomSheet({ Ui.sleepOpen = false }, sheetState = state, containerColor = W.Surface, contentWindowInsets = { WindowInsets.navigationBars }) {
        Column(Modifier.padding(horizontal = 24.dp)) {
            Text("Playback speed", style = Type.Title)
            Text(if (Ui.speed == 1f) "Normal" else speedLabel(Ui.speed) + " · pitch stays the same", style = Type.Sub)
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (v in listOf(0.75f, 0.9f, 1f, 1.1f, 1.25f, 1.5f)) Chip(speedLabel(v), Ui.speed == v, Modifier.weight(1f)) {
                    Ui.speed = v; P.c?.setPlaybackSpeed(v)
                }
            }
            Spacer(Modifier.height(24.dp))
            Text("Sleep timer", style = Type.Title)
            Text(sleepStatus() ?: "Music fades out and stops", style = Type.Sub)
            Spacer(Modifier.height(16.dp))
            val opts = listOf(15, 30, 45, 60, 90)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (m in opts) Chip("$m min", false, Modifier.weight(1f)) { done { SleepTimer.start(m); Ui.toast("Sleeping in $m min") } }
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip("End of song", SleepTimer.endOfTrack, Modifier.weight(1f)) { done { SleepTimer.atEndOfTrack(); Ui.toast("Stopping after this song") } }
                if (SleepTimer.active) Chip("Turn off", false, Modifier.weight(1f)) { done { SleepTimer.cancel(); Ui.toast("Sleep timer off") } }
            }
            Spacer(Modifier.height(20.dp))
        }
    }
}

fun speedLabel(v: Float) = "%.2f".format(java.util.Locale.US, v).trimEnd('0').trimEnd('.') + "x"

/** "23 min left", "End of song" or null. Recomposes every few seconds while a timer runs. */
@Composable
fun sleepStatus(): String? {
    var now by remember { mutableLongStateOf(SystemClock.uptimeMillis()) }
    LaunchedEffect(SleepTimer.endsAt) { while (SleepTimer.endsAt > 0) { now = SystemClock.uptimeMillis(); delay(5000) } }
    return when {
        SleepTimer.endOfTrack -> "End of song"
        SleepTimer.endsAt > 0 -> "${((SleepTimer.endsAt - now) / 60_000 + 1).coerceAtLeast(1)} min left"
        else -> null
    }
}

@Composable
fun Chip(label: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val accent = LocalAccent.current
    val tick = rememberTick()
    Box(
        modifier.clip(RoundedCornerShape(50)).background(if (selected) accent else W.Surface2)
            .clickable { tick(); onClick() }.padding(horizontal = 14.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) { Text(label, style = Type.Body.copy(fontSize = Type.Sub.fontSize, color = if (selected) Color.Black else W.Text), maxLines = 1) }
}

// =============================================================================================== queue

private data class QItem(val key: String, val t: Track)

@Composable
private fun QueueSheet() {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val accent = LocalAccent.current
    val tick = rememberTick()
    val items = remember { mutableStateListOf<QItem>() }
    var dragKey by remember { mutableStateOf<String?>(null) }
    var dragDy by remember { mutableFloatStateOf(0f) }
    var fromIdx by remember { mutableIntStateOf(-1) }
    val rowH = 64.dp
    val rowPx = with(LocalDensity.current) { rowH.toPx() }
    LaunchedEffect(NowState.queue) {
        if (dragKey == null) {
            val seen = HashMap<Long, Int>()
            items.clear()
            items.addAll(NowState.queue.map { t -> val n = seen.merge(t.id, 1, Int::plus)!!; QItem("${t.id}#$n", t) })
        }
    }
    val list = rememberLazyListState(initialFirstVisibleItemIndex = (NowState.index).coerceAtLeast(0))
    ModalBottomSheet({ Ui.queueOpen = false }, sheetState = state, containerColor = W.Surface, contentWindowInsets = { WindowInsets.navigationBars }) {
        Column(Modifier.fillMaxHeight(0.88f)) {
            Row(Modifier.padding(start = 24.dp, end = 12.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Queue", style = Type.Title)
                    val left = items.size - NowState.index - 1
                    Text(
                        "${items.size} songs · ${fmt(NowState.queue.sumOf { it.durationMs })}" + if (left > 0) " · $left up next" else "",
                        style = Type.Sub,
                    )
                }
                PressIcon(Icons.Rounded.Shuffle, "Shuffle", { P.toggleShuffle(); Ui.toast(if (P.shuffled) "Shuffle on" else "Shuffle off") }, tint = if (NowState.shuffled) accent else W.Muted)
                PressIcon(Icons.AutoMirrored.Rounded.PlaylistAdd, "Save as playlist", {
                    val ids = NowState.queue
                    Ui.prompt = Triple("Save queue as playlist", NowState.track?.album ?: "My mix") { name -> Store.create(name, ids.map { it.id }); Ui.toast("Saved \u201c$name\u201d") }
                }, tint = W.Muted)
                TextButton({ tick(); P.clearUpNext(); Ui.toast("Cleared up next") }) { Text("Clear", style = Type.Body.copy(color = accent)) }
            }
            HorizontalDivider(color = W.Line)
            LazyColumn(Modifier.fillMaxWidth().weight(1f), state = list) {
                itemsIndexed(items, key = { _, q -> q.key }) { i, q ->
                    val dragging = dragKey == q.key
                    val current = i == NowState.index && dragKey == null
                    Box(
                        Modifier.zIndex(if (dragging) 1f else 0f)
                            .then(if (dragging) Modifier else Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null))
                            .graphicsLayer { if (dragging) { translationY = dragDy; shadowElevation = 16f; scaleX = 1.02f; scaleY = 1.02f } },
                    ) {
                        QueueRow(
                            q.t, current, dragging, i < NowState.index, rowH,
                            onClick = { P.playIndex(items.indexOf(q)) },
                            onRemove = { val idx = items.indexOf(q); if (idx >= 0) { items.removeAt(idx); P.removeAt(idx) } },
                            handle = Modifier.pointerInput(q.key) {
                                detectVerticalDragGestures(
                                    onDragStart = { dragKey = q.key; fromIdx = items.indexOf(q); dragDy = 0f; tick() },
                                    onDragEnd = {
                                        val to = items.indexOf(q)
                                        dragKey = null; dragDy = 0f
                                        if (to >= 0 && fromIdx >= 0 && to != fromIdx) P.move(fromIdx, to)
                                    },
                                    onDragCancel = { dragKey = null; dragDy = 0f },
                                ) { ch, dy ->
                                    ch.consume()
                                    dragDy += dy
                                    val idx = items.indexOf(q)
                                    if (dragDy > rowPx / 2 && idx < items.lastIndex) { items.add(idx + 1, items.removeAt(idx)); dragDy -= rowPx; tick() }
                                    else if (dragDy < -rowPx / 2 && idx > 0) { items.add(idx - 1, items.removeAt(idx)); dragDy += rowPx; tick() }
                                }
                            },
                        )
                    }
                }
                item { Spacer(Modifier.height(24.dp)) }
            }
        }
    }
}

@Composable
private fun QueueRow(
    t: Track, current: Boolean, dragging: Boolean, played: Boolean, h: androidx.compose.ui.unit.Dp,
    onClick: () -> Unit, onRemove: () -> Unit, handle: Modifier,
) {
    val accent = LocalAccent.current
    val art = rememberArt(t, 160)
    val scope = rememberCoroutineScope()
    val dx = remember { Animatable(0f) }
    Box(Modifier.fillMaxWidth().height(h)) {
        // revealed behind the row while swiping it away
        Row(
            Modifier.matchParentSize().background(Color(0xFF3A1414)).padding(horizontal = 24.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = if (dx.value > 0) Arrangement.Start else Arrangement.End,
        ) { Icon(Icons.Rounded.Delete, "Remove", tint = Color(0xFFFF7A6B)) }
        Row(
            Modifier.fillMaxSize()
                .graphicsLayer { translationX = dx.value }
                .background(if (dragging) W.Surface2 else if (current) accent.copy(alpha = 0.10f).compositeOver(W.Surface) else W.Surface)
                .pointerInput(t.id) {
                    detectHorizontalDragGestures(
                        onDragEnd = {
                            scope.launch {
                                if (abs(dx.value) > size.width * 0.35f) {
                                    dx.animateTo(if (dx.value > 0) size.width.toFloat() else -size.width.toFloat(), tween(160))
                                    onRemove()
                                    dx.snapTo(0f)
                                } else dx.animateTo(0f, spring(0.8f))
                            }
                        },
                        onDragCancel = { scope.launch { dx.animateTo(0f) } },
                    ) { ch, d -> ch.consume(); scope.launch { dx.snapTo(dx.value + d) } }
                }
                .clickable(onClick = onClick)
                .padding(start = 20.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(44.dp)) {
                ArtTile(art, t.album.ifBlank { t.title }, Modifier.fillMaxSize().graphicsLayer { alpha = if (played) 0.45f else 1f }, radius = 8.dp)
                if (current) Box(Modifier.matchParentSize().clip(RoundedCornerShape(8.dp)).background(Color.Black.copy(alpha = 0.45f)), contentAlignment = Alignment.Center) {
                    PlayingBars(Modifier.size(18.dp, 16.dp), NowState.playing)
                }
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(t.title, style = Type.Body.copy(color = if (current) accent else if (played) W.Muted else W.Text), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(t.artist.ifBlank { t.album }, style = Type.Sub, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(fmt(t.durationMs), style = Type.Mono)
            Box(handle.size(48.dp), contentAlignment = Alignment.Center) { Icon(Icons.Rounded.DragHandle, "Reorder", tint = W.Faint) }
        }
    }
}

// =============================================================================================== permission

@Composable
private fun PermissionScreen() {
    Column(
        Modifier.fillMaxSize().systemBarsPadding().padding(32.dp),
        verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Llama(Modifier.size(96.dp))
        Spacer(Modifier.height(24.dp))
        Text("Let's find your music", style = Type.Title, textAlign = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        Text("Whipsmart plays the songs stored on this phone. It needs permission to see them.", style = Type.Sub, textAlign = TextAlign.Center)
        Spacer(Modifier.height(24.dp))
        Button({ Ui.requestPermission() }, shape = RoundedCornerShape(50)) { Text("Allow access", style = Type.Body.copy(color = Color.Black)) }
    }
}

