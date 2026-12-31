@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)

package net.derekmacdonald.whipsmart

import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt

// =============================================================================================== equalizer

@Composable
fun EqSheet() {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val accent = LocalAccent.current
    val tick = rememberTick()
    @Suppress("UNUSED_VARIABLE") val v = Eq.ui   // recompose on any change
    ModalBottomSheet({ Ui.eqOpen = false }, sheetState = state, containerColor = W.Surface, contentWindowInsets = { WindowInsets.navigationBars }) {
        Column(Modifier.padding(bottom = 16.dp)) {
            Row(Modifier.padding(horizontal = 24.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Equalizer", style = Type.Title)
                    Text(if (Eq.on) Eq.preset else "Off", style = Type.Sub.copy(color = if (Eq.on) accent else W.Muted))
                }
                Switch(Eq.on, { tick(); Eq.setEnabled(it) }, colors = SwitchDefaults.colors(checkedTrackColor = accent, checkedThumbColor = Color.Black))
            }
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 24.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (name in Eq.PRESETS.keys) Chip(name, Eq.on && Eq.preset == name) { Eq.applyPreset(name) }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(if (Outputs.current.key == "speaker") Icons.Rounded.PhoneAndroid else Icons.Rounded.Headphones, null, tint = W.Muted, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(Outputs.current.name, style = Type.Body.copy(fontSize = 14.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(if (Eq.perDevice) "Remembered for each headphones and the speaker" else "Same EQ everywhere", style = Type.Sub.copy(fontSize = 12.sp))
                }
                Switch(Eq.perDevice, { tick(); Eq.choosePerDevice(it) }, colors = SwitchDefaults.colors(checkedTrackColor = accent, checkedThumbColor = Color.Black))
            }
            Spacer(Modifier.height(12.dp))
            EqBands(Modifier.fillMaxWidth().height(280.dp).padding(horizontal = 12.dp))
            Spacer(Modifier.height(6.dp))
            Text(
                "Drag a band up or down · double-tap to reset it",
                style = Type.Sub.copy(fontSize = 12.sp), textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun EqBands(modifier: Modifier) {
    val accent = LocalAccent.current
    val tick = rememberTick()
    val on = Eq.on
    @Suppress("UNUSED_VARIABLE") val v = Eq.ui
    Box(modifier) {
        // response curve behind the sliders
        Canvas(Modifier.matchParentSize().padding(top = 14.dp, bottom = 30.dp)) {
            val mid = size.height / 2
            drawLine(W.Line, Offset(0f, mid), Offset(size.width, mid), 1.5f)
            if (!on) return@Canvas
            val path = Path()
            val n = 120
            val lo = log10(25f); val hi = log10(20000f)
            for (i in 0..n) {
                val f = 10f.pow(lo + (hi - lo) * i / n)
                val db = Eq.responseDb(f).coerceIn(-Eq.MAX_DB * 1.3f, Eq.MAX_DB * 1.3f)
                val x = size.width * i / n
                val y = mid - db / (Eq.MAX_DB * 1.3f) * mid
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            drawPath(path, accent.copy(alpha = 0.55f), style = Stroke(3f))
            val fill = Path().apply { addPath(path); lineTo(size.width, mid); lineTo(0f, mid); close() }
            drawPath(fill, Brush.verticalGradient(listOf(accent.copy(alpha = 0.18f), Color.Transparent)))
        }
        Row(Modifier.fillMaxSize()) {
            for (k in 0 until 10) {
                Column(Modifier.weight(1f).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
                    val g = Eq.gains[k]
                    Text((if (g > 0) "+" else "") + (if (g == g.roundToInt().toFloat()) g.roundToInt().toString() else "%.1f".format(g)), style = Type.Mono.copy(fontSize = 10.sp, color = if (on && g != 0f) accent else W.Faint))
                    Box(
                        Modifier.weight(1f).fillMaxWidth()
                            .pointerInput(k) {
                                detectTapGestures(onDoubleTap = { tick(); Eq.setGain(k, 0f) })
                            }
                            .pointerInput(k) {
                                fun at(y: Float): Float {
                                    val raw = ((size.height / 2f - y) / (size.height / 2f) * Eq.MAX_DB).coerceIn(-Eq.MAX_DB, Eq.MAX_DB)
                                    return (raw * 2).roundToInt() / 2f
                                }
                                detectVerticalDragGestures(onDragStart = { o -> if (!Eq.enabled) Eq.setEnabled(true); Eq.setGain(k, at(o.y)) }) { ch, _ ->
                                    ch.consume()
                                    val nv = at(ch.position.y)
                                    if (nv != Eq.gains[k]) { if (nv == 0f || (nv.toInt() != Eq.gains[k].toInt())) tick(); Eq.setGain(k, nv) }
                                }
                            },
                    ) {
                        Canvas(Modifier.fillMaxSize()) {
                            val cx = size.width / 2
                            val tw = 6.dp.toPx()
                            drawRoundRect(Color.White.copy(alpha = 0.08f), Offset(cx - tw / 2, 0f), Size(tw, size.height), CornerRadius(tw / 2))
                            val mid = size.height / 2
                            val y = mid - g / Eq.MAX_DB * mid
                            val c = if (on) accent else W.Faint
                            drawRoundRect(c, Offset(cx - tw / 2, minOf(y, mid)), Size(tw, abs(y - mid)), CornerRadius(tw / 2))
                            val r = 11.dp.toPx()
                            drawCircle(Color.Black.copy(alpha = 0.35f), r + 3, Offset(cx, y + 2))
                            drawCircle(if (on) Color.White else W.Muted, r, Offset(cx, y))
                        }
                    }
                    Text(Eq.LABELS[k], style = Type.Mono.copy(fontSize = 10.sp))
                }
            }
        }
    }
}

// =============================================================================================== settings

@Composable
fun SettingsSheet() {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val accent = LocalAccent.current
    val ctx = LocalContext.current
    ModalBottomSheet({ Ui.settingsOpen = false }, sheetState = state, containerColor = W.Surface, contentWindowInsets = { WindowInsets.navigationBars }) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Llama(Modifier.size(30.dp), trot = NowState.playing)
                Spacer(Modifier.width(12.dp))
                Text("Settings", style = Type.Title)
            }
            Spacer(Modifier.height(12.dp))
            SettingRow("Left-handed mode", "Puts the A–Z bar on the left edge") {
                Switch(Ui.leftHanded, { Ui.leftHanded = it }, colors = SwitchDefaults.colors(checkedTrackColor = accent, checkedThumbColor = Color.Black))
            }
            SettingRow("Equalizer", if (Eq.on) Eq.preset else "Off", onClick = { Ui.settingsOpen = false; Ui.eqOpen = true }) {
                Icon(Icons.Rounded.ChevronRight, null, tint = W.Faint)
            }
            Text("PLAYBACK", style = Type.Tiny, modifier = Modifier.padding(top = 8.dp, bottom = 6.dp))
            Text("Crossfade", style = Type.Body)
            Text(if (Fx.xfSeconds == 0) "Songs play back to back" else "Songs blend over ${Fx.xfSeconds} seconds", style = Type.Sub)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (s in listOf(0, 3, 6, 9, 12)) Chip(if (s == 0) "Off" else "${s}s", Fx.xfSeconds == s, Modifier.weight(1f)) { Fx.setCrossfade(s) }
            }
            Spacer(Modifier.height(4.dp))
            SettingRow("Volume levelling", "Keeps every song at a similar loudness (uses ReplayGain tags when present)") {
                Switch(Fx.levelOn, { Fx.setLeveling(it) }, colors = SwitchDefaults.colors(checkedTrackColor = accent, checkedThumbColor = Color.Black))
            }
            Text("CLASSIC SKIN", style = Type.Tiny, modifier = Modifier.padding(top = 8.dp, bottom = 2.dp))
            Text("Dresses the Classic view in Now Playing (tap the artwork to get there)", style = Type.Sub)
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip("Built-in", Skins.selected == "") { Skins.select(ctx, "") }
                for (n in Skins.names) Chip(Skins.display(n), Skins.selected == n) { Skins.select(ctx, n) }
            }
            val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                if (uri != null) Skins.import(ctx, uri) { err -> Ui.toast(err ?: "Skin added") }
            }
            SettingRow("Add a skin", "Pick a classic .wsz skin file", onClick = { pick.launch(arrayOf("*/*")) }) {
                Icon(Icons.Rounded.Add, null, tint = W.Faint)
            }
            if (Skins.selected.isNotEmpty()) {
                val sel = Skins.selected
                SettingRow("Remove \"${Skins.display(sel)}\"", "Deletes this skin from Whipsmart", onClick = { Ui.confirm = "Remove the skin \"${Skins.display(sel)}\"?" to { Skins.delete(ctx, sel) } }) {
                    Icon(Icons.Rounded.DeleteOutline, null, tint = W.Faint)
                }
            }
            Text("LYRICS", style = Type.Tiny, modifier = Modifier.padding(top = 8.dp, bottom = 2.dp))
            SettingRow("Find lyrics online", "When a song has none, look it up on LRCLIB automatically (sends title, artist and album)") {
                Switch(Options.lrcAuto, { Options.chooseLrcAuto(it) }, colors = SwitchDefaults.colors(checkedTrackColor = accent, checkedThumbColor = Color.Black))
            }
            Text("HEADPHONES", style = Type.Tiny, modifier = Modifier.padding(top = 8.dp, bottom = 2.dp))
            SettingRow("Play when headphones connect", "Picks up where you left off when earbuds or headphones connect (while Whipsmart is running)") {
                Switch(Options.autoPlay, { Options.chooseAutoPlay(it) }, colors = SwitchDefaults.colors(checkedTrackColor = accent, checkedThumbColor = Color.Black))
            }
            Text("LIBRARY", style = Type.Tiny, modifier = Modifier.padding(top = 8.dp, bottom = 2.dp))
            SettingRow("Listening stats", "Time listened, top songs and artists", onClick = { Ui.settingsOpen = false; Ui.statsOpen = true }) {
                Icon(Icons.Rounded.Insights, null, tint = W.Faint)
            }
            Text("Skip short clips", style = Type.Body, modifier = Modifier.padding(top = 8.dp))
            Text(if (Options.minSec == 0) "Every audio file is included" else "Leaves out voice notes, ringtones and anything under ${Options.minSec} s", style = Type.Sub)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (s in listOf(0, 30, 60)) Chip(if (s == 0) "Off" else "${s}s", Options.minSec == s, Modifier.weight(1f)) {
                    if (Options.minSec != s) { Options.chooseMinSec(s); Ui.rescan() }
                }
            }
            Spacer(Modifier.height(4.dp))
            for (h in Options.hidden.sorted()) {
                SettingRow("Hidden: ${h.substringAfterLast('/')}", "$h · tap to show it again", onClick = { Options.unhide(h); Ui.rescan(); Ui.toast("Folder is back") }) {
                    Icon(Icons.Rounded.Visibility, null, tint = W.Faint)
                }
            }
            SettingRow("Rescan music", "${NowState.lib.tracks.size} songs found", onClick = { Ui.rescan(); Ui.toast("Rescanning…") }) {
                Icon(Icons.Rounded.Refresh, null, tint = W.Faint)
            }
            Text("BACKUP", style = Type.Tiny, modifier = Modifier.padding(top = 8.dp, bottom = 2.dp))
            val scope = rememberCoroutineScope()
            val app = ctx.applicationContext
            val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
                if (uri != null) scope.launch {
                    val r = withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { Backup.export(app, uri) } }
                    Ui.settingsOpen = false
                    Ui.toast(r.fold({ "Backup saved" }, { "Backup failed: ${it.message}" }))
                }
            }
            val load = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                if (uri != null) Ui.confirm = "Restore from this backup? Your favourites, playlists, play counts and settings are replaced, and Whipsmart restarts." to {
                    scope.launch {
                        val r = withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { Backup.restore(app, uri) } }
                        r.onSuccess { x ->
                            Ui.settingsOpen = false
                            Ui.toast("Restored ${x.matched} songs" + (if (x.missing > 0) " · ${x.missing} not on this phone" else "") + " · restarting…")
                            kotlinx.coroutines.delay(1800)
                            Backup.restart(app)
                        }.onFailure { Ui.toast("Restore failed: ${it.message}") }
                    }
                }
            }
            SettingRow("Back up", "Favourites, playlists, play stats and settings to a file", onClick = {
                save.launch("Whipsmart backup ${java.time.LocalDate.now()}.json")
            }) { Icon(Icons.Rounded.Save, null, tint = W.Faint) }
            SettingRow("Restore", "From a Whipsmart backup file, on this phone or a new one", onClick = { load.launch(arrayOf("application/json", "application/octet-stream", "text/plain")) }) {
                Icon(Icons.Rounded.Restore, null, tint = W.Faint)
            }
            Text("ABOUT", style = Type.Tiny, modifier = Modifier.padding(top = 8.dp, bottom = 2.dp))
            SettingRow("What's new", "Highlights from each version", onClick = { Ui.settingsOpen = false; About.whatsNew = true }) {
                Icon(Icons.Rounded.NewReleases, null, tint = W.Faint)
            }
            SettingRow("Open-source licences", "The libraries Whipsmart is built on", onClick = { About.licences = true }) {
                Icon(Icons.Rounded.Gavel, null, tint = W.Faint)
            }
            Spacer(Modifier.height(16.dp))
            val ver = remember { runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "" }
            Text("Whipsmart $ver · built for one thumb", style = Type.Sub, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun SettingRow(title: String, sub: String, onClick: (() -> Unit)? = null, trailing: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = Type.Body)
            Text(sub, style = Type.Sub)
        }
        trailing()
    }
}

// =============================================================================================== playlists: pickers + prompts

@Composable
fun AddToPlaylistSheet(tracks: List<Track>) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    fun done(f: () -> Unit) { f(); scope.launch { state.hide() }.invokeOnCompletion { Ui.addTo = null } }
    @Suppress("UNUSED_VARIABLE") val v = Store.version
    ModalBottomSheet({ Ui.addTo = null }, sheetState = state, containerColor = W.Surface, contentWindowInsets = { WindowInsets.navigationBars }) {
        Text("Add to playlist", style = Type.Title, modifier = Modifier.padding(horizontal = 24.dp))
        Text(plural(tracks.size, "song"), style = Type.Sub, modifier = Modifier.padding(horizontal = 24.dp, vertical = 2.dp))
        Spacer(Modifier.height(8.dp))
        LazyColumn(Modifier.heightIn(max = 460.dp)) {
            item {
                PlaylistPickRow(Icons.Rounded.Add, "New playlist", null) {
                    done {
                        val first = tracks.firstOrNull()
                        Ui.prompt = Triple("New playlist", if (tracks.size > 1) first?.album.orEmpty() else "") { name ->
                            Store.create(name, tracks.map { it.id }); Ui.toast("Added to “$name”")
                        }
                    }
                }
            }
            item {
                PlaylistPickRow(Icons.Rounded.Favorite, "Favourites", null) { done { Store.setFav(tracks.map { it.id }, true); Ui.toast("Added to favourites") } }
            }
            items(Store.playlists.toList(), key = { it.id }) { p ->
                PlaylistPickRow(Icons.AutoMirrored.Rounded.QueueMusic, p.name, plural(p.ids.size, "song")) {
                    done { Store.add(p.id, tracks.map { it.id }); Ui.toast("Added to “${p.name}”") }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun PlaylistPickRow(icon: ImageVector, title: String, sub: String?, onClick: () -> Unit) {
    val accent = LocalAccent.current
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 24.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(44.dp).clip(RoundedCornerShape(10.dp)).background(accent.copy(alpha = 0.15f)), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = accent)
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = Type.Body, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (sub != null) Text(sub, style = Type.Sub)
        }
    }
}

@Composable
fun NamePrompt(p: Triple<String, String, (String) -> Unit>) {
    var text by remember { mutableStateOf(p.second) }
    val focus = remember { FocusRequester() }
    val accent = LocalAccent.current
    LaunchedEffect(Unit) { delay(100); runCatching { focus.requestFocus() } }
    AlertDialog(
        onDismissRequest = { Ui.prompt = null },
        containerColor = W.Surface2,
        title = { Text(p.first, style = Type.Title) },
        text = {
            Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(W.Bg).padding(14.dp)) {
                if (text.isEmpty()) Text("Name", style = Type.Body.copy(color = W.Faint))
                BasicTextField(text, { text = it }, Modifier.fillMaxWidth().focusRequester(focus), singleLine = true, textStyle = Type.Body, cursorBrush = SolidColor(accent))
            }
        },
        confirmButton = { TextButton({ val f = p.third; Ui.prompt = null; f(text.trim().ifEmpty { "My playlist" }) }) { Text("Save", style = Type.Body.copy(color = accent)) } },
        dismissButton = { TextButton({ Ui.prompt = null }) { Text("Cancel", style = Type.Body.copy(color = W.Muted)) } },
    )
}

// =============================================================================================== playlists: library tab + screen

@Composable
fun PlaylistsTab(nav: Nav) {
    @Suppress("UNUSED_VARIABLE") val v = Store.version
    val lib = NowState.lib
    val accent = LocalAccent.current
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp)) {
        item {
            Row(
                Modifier.padding(horizontal = 20.dp, vertical = 6.dp).fillMaxWidth().height(56.dp).clip(RoundedCornerShape(14.dp))
                    .background(accent.copy(alpha = 0.14f)).clickable { Ui.prompt = Triple("New playlist", "") { name -> val p = Store.create(name, emptyList()); nav.open(Route.PlaylistR(p.id)) } }
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.Add, null, tint = accent)
                Spacer(Modifier.width(12.dp))
                Text("New playlist", style = Type.Body.copy(color = accent))
            }
        }
        item {
            val ctx = LocalContext.current
            val scope = rememberCoroutineScope()
            val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                if (uri != null) scope.launch {
                    val r = withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { M3u.read(ctx.applicationContext, uri) } }
                    r.onSuccess { m ->
                        if (m.ids.isEmpty()) Ui.toast("None of those songs are on this phone")
                        else {
                            val pl = Store.create(m.name, m.ids)
                            Ui.toast("Imported ${plural(m.ids.size, "song")}" + if (m.missing > 0) " · ${m.missing} not found" else "")
                            nav.open(Route.PlaylistR(pl.id))
                        }
                    }.onFailure { Ui.toast("Couldn't read that playlist: ${it.message}") }
                }
            }
            Row(
                Modifier.padding(horizontal = 20.dp, vertical = 2.dp).fillMaxWidth().height(48.dp).clip(RoundedCornerShape(14.dp))
                    .clickable { pick.launch(arrayOf("audio/x-mpegurl", "audio/mpegurl", "application/vnd.apple.mpegurl", "application/x-mpegurl", "audio/x-scpls", "text/plain", "application/octet-stream")) }
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.FileOpen, null, tint = W.Muted)
                Spacer(Modifier.width(12.dp))
                Text("Import an M3U playlist", style = Type.Body.copy(color = W.Muted))
            }
        }
        item { Text("AUTOMATIC", style = Type.Tiny, modifier = Modifier.padding(start = 20.dp, top = 16.dp, bottom = 4.dp)) }
        items(Smart.entries.toList(), key = { it.id }) { s ->
            val n = remember(lib, Store.version) { Store.smart(s, lib).size }
            SmartRow(s, n) { nav.open(Route.PlaylistR(s.id)) }
        }
        if (Store.playlists.isNotEmpty()) {
            item { Text("YOUR PLAYLISTS", style = Type.Tiny, modifier = Modifier.padding(start = 20.dp, top = 16.dp, bottom = 4.dp)) }
            items(Store.playlists.toList(), key = { it.id }) { p ->
                val tracks = remember(lib, Store.version) { Store.tracksOf(p, lib) }
                Row(
                    Modifier.fillMaxWidth().height(68.dp)
                        .combinedClickable(onClick = { nav.open(Route.PlaylistR(p.id)) }, onLongClick = { Ui.menu = MenuTarget(p.name, "Playlist", tracks.firstOrNull(), tracks) })
                        .padding(horizontal = 20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Mosaic(tracks, Modifier.size(52.dp))
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(p.name, style = Type.Body, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(plural(tracks.size, "song") + " · " + fmt(tracks.sumOf { it.durationMs }), style = Type.Sub)
                    }
                    Icon(Icons.Rounded.ChevronRight, null, tint = W.Faint)
                }
            }
        }
    }
}

fun Smart.icon(): ImageVector = when (this) {
    Smart.FAVS -> Icons.Rounded.Favorite; Smart.MOST -> Icons.Rounded.Whatshot; Smart.RECENT -> Icons.Rounded.History
    Smart.ADDED -> Icons.Rounded.AutoAwesome; Smart.NEVER -> Icons.Rounded.VisibilityOff
}

@Composable
private fun SmartRow(s: Smart, n: Int, onClick: () -> Unit) {
    val accent = LocalAccent.current
    Row(Modifier.fillMaxWidth().height(64.dp).clickable(onClick = onClick).padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(52.dp).clip(RoundedCornerShape(12.dp))
                .background(Brush.linearGradient(listOf(accent.copy(alpha = 0.55f), accent.copy(alpha = 0.12f)))),
            contentAlignment = Alignment.Center,
        ) { Icon(s.icon(), null, tint = Color.White) }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(s.title, style = Type.Body)
            Text(plural(n, "song"), style = Type.Sub)
        }
        Icon(Icons.Rounded.ChevronRight, null, tint = W.Faint)
    }
}

/** 2x2 grid of distinct album covers (or one cover / a placeholder). */
@Composable
fun Mosaic(tracks: List<Track>, modifier: Modifier) {
    val covers = remember(tracks) { tracks.distinctBy { it.albumId }.take(4) }
    Box(modifier.clip(RoundedCornerShape(10.dp)).background(W.Surface2)) {
        when {
            covers.isEmpty() -> Icon(Icons.AutoMirrored.Rounded.QueueMusic, null, tint = W.Faint, modifier = Modifier.align(Alignment.Center))
            covers.size < 4 -> ArtTile(rememberArt(covers[0], 320), covers[0].album, Modifier.fillMaxSize(), radius = 0.dp)
            else -> Column(Modifier.fillMaxSize()) {
                for (r in 0..1) Row(Modifier.weight(1f)) {
                    for (c in 0..1) {
                        val t = covers[r * 2 + c]
                        ArtTile(rememberArt(t, 320), t.album, Modifier.weight(1f).fillMaxHeight(), radius = 0.dp)
                    }
                }
            }
        }
    }
}

@Composable
fun PlaylistScreen(id: String, nav: Nav) {
    @Suppress("UNUSED_VARIABLE") val v = Store.version
    val lib = NowState.lib
    val smart = Smart.entries.firstOrNull { it.id == id }
    val user = if (smart == null) Store.playlist(id) else null
    if (smart == null && user == null) { LaunchedEffect(Unit) { nav.back() }; return }
    val tracks = remember(lib, Store.version, id) { if (smart != null) Store.smart(smart, lib) else Store.tracksOf(user!!, lib) }
    val name = smart?.title ?: user!!.name
    val accent = LocalAccent.current
    val art = rememberArt(tracks.firstOrNull(), 1024)
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            Box(Modifier.fillMaxWidth()) {
                if (art != null) Image(art, null, Modifier.matchParentSize().blur(60.dp).graphicsLayer { alpha = 0.4f }, contentScale = ContentScale.Crop)
                Box(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(Color.Transparent, W.Bg))))
                Column(Modifier.fillMaxWidth()) {
                    Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        PressIcon(Icons.AutoMirrored.Rounded.ArrowBack, "Back", { nav.back() }, bg = Color.Black.copy(alpha = 0.25f))
                        Spacer(Modifier.weight(1f))
                        val ctx = LocalContext.current
                        val scope = rememberCoroutineScope()
                        val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("audio/x-mpegurl")) { uri ->
                            if (uri != null) scope.launch {
                                val r = withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { M3u.export(ctx.applicationContext, uri, name, tracks) } }
                                Ui.toast(r.fold({ "Exported ${plural(it, "song")}" }, { "Export failed: ${it.message}" }))
                            }
                        }
                        if (tracks.isNotEmpty()) PressIcon(Icons.Rounded.SaveAlt, "Export as M3U", { save.launch(M3u.fileName(name)) }, tint = W.Muted)
                        if (user != null) {
                            PressIcon(Icons.Rounded.Edit, "Rename", { Ui.prompt = Triple("Rename playlist", user.name) { n -> Store.rename(user.id, n) } }, tint = W.Muted)
                            PressIcon(Icons.Rounded.DeleteOutline, "Delete", {
                                Ui.confirm = "Delete “${user.name}”?" to { Store.delete(user.id); nav.back(); Ui.toast("Playlist deleted") }
                            }, tint = W.Muted)
                        }
                    }
                    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        if (smart != null) Box(
                            Modifier.size(180.dp).clip(RoundedCornerShape(20.dp)).background(Brush.linearGradient(listOf(accent, accent.copy(alpha = 0.25f)))),
                            contentAlignment = Alignment.Center,
                        ) { Icon(smart.icon(), null, tint = Color.White, modifier = Modifier.size(72.dp)) }
                        else Mosaic(tracks, Modifier.size(200.dp))
                        Spacer(Modifier.height(16.dp))
                        Text(name, style = Type.Title, textAlign = TextAlign.Center)
                        Text(plural(tracks.size, "song") + " · " + fmt(tracks.sumOf { it.durationMs }), style = Type.Sub)
                        Spacer(Modifier.height(18.dp))
                    }
                }
            }
        }
        if (tracks.isEmpty()) {
            item {
                Text(
                    when { smart == Smart.FAVS -> "Tap the ♡ on the player to add favourites."; smart != null -> "Nothing here yet — keep listening."; else -> "Empty. Hold any song or album and choose “Add to playlist”." },
                    style = Type.Sub, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(32.dp),
                )
            }
        } else {
            item { PlayShuffleRow(tracks) }
            itemsIndexed(tracks, key = { i, t -> "$i-${t.id}" }) { i, t ->
                TrackRow(t, { P.play(tracks, i) }, menu = if (user != null) Ui.menuFor(t).copy(playlistId = user.id, playlistIndex = i) else null,
                    subtitle = if (smart == Smart.MOST) "${t.artist} · ${plural(Store.plays(t.id), "play")}" else null)
            }
        }
    }
}

// =============================================================================================== lyrics

@Composable
fun rememberLyrics(t: Track?): Lyrics? {
    val ctx = LocalContext.current.applicationContext
    val l by produceState(t?.let { LyricsRepo.cached(it.id) }, t?.id, LyricsRepo.version) {
        value = if (t == null) null else withContext(ArtCache.io) {
            LyricsRepo.load(ctx, t) ?: if (Options.lrcAuto && !LyricsRepo.lookedOnline(ctx, t.id)) LyricsRepo.fetchOnline(ctx, t) else null
        }
    }
    return l
}

/** Full-screen lyrics over the player. Synced lyrics follow the song; plain lyrics drift along with it. */
@Composable
fun LyricsPanel(lyrics: Lyrics?, modifier: Modifier) {
    val accent = LocalAccent.current
    val pos = rememberPosition().value.first
    val list = rememberLazyListState()
    var touchedAt by remember { mutableLongStateOf(0L) }
    val follow = System.currentTimeMillis() - touchedAt > 4000
    val lines = lyrics?.lines.orEmpty()
    val track = NowState.track
    val off = track?.let { LyricsRepo.offsets[it.id] } ?: 0L
    val current = if (lyrics?.synced == true) lines.indexOfLast { it.ms in 0..pos + 300 + off } else -1
    LaunchedEffect(current, follow) { if (follow && current >= 0) list.animateScrollToItem((current - 2).coerceAtLeast(0)) }
    // plain lyrics: scroll in proportion to the song
    LaunchedEffect(lyrics, follow, NowState.playing) {
        if (lyrics == null || lyrics.synced) return@LaunchedEffect
        while (follow && NowState.playing) {
            val c = P.c
            val d = c?.duration?.takeIf { it > 0 } ?: 1L
            val f = ((c?.currentPosition ?: 0L).toFloat() / d).coerceIn(0f, 1f)
            val target = ((lines.size - 4) * f).toInt().coerceAtLeast(0)
            if (abs(list.firstVisibleItemIndex - target) >= 1) list.animateScrollToItem(target)
            delay(1500)
        }
    }
    Box(modifier) {
        LazyColumn(
            Modifier.fillMaxSize().pointerInput(Unit) { detectVerticalDragGestures(onDragStart = { touchedAt = System.currentTimeMillis() }) { _, _ -> touchedAt = System.currentTimeMillis() } },
            state = list, contentPadding = PaddingValues(top = 60.dp, bottom = 120.dp),
        ) {
            if (lyrics == null) item {
                Column(Modifier.fillMaxWidth().padding(top = 80.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Llama(Modifier.size(72.dp), color = W.Faint)
                    Spacer(Modifier.height(14.dp))
                    Text("No lyrics in this file", style = Type.Sub)
                    val t = NowState.track
                    val ctx = LocalContext.current.applicationContext
                    val scope = rememberCoroutineScope()
                    var state by remember(t?.id) { mutableIntStateOf(0) }   // 0 idle, 1 looking, 2 nothing found
                    if (t != null) {
                        Spacer(Modifier.height(18.dp))
                        Row(
                            Modifier.clip(RoundedCornerShape(50)).background(W.Surface2)
                                .clickable(enabled = state != 1) {
                                    state = 1
                                    scope.launch { val r = withContext(ArtCache.io) { LyricsRepo.fetchOnline(ctx, t) }; state = if (r == null) 2 else 0 }
                                }
                                .padding(horizontal = 18.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Rounded.TravelExplore, null, tint = accent, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(
                                when (state) { 1 -> "Looking…"; 2 -> "Nothing on LRCLIB · try again"; else -> "Find lyrics online" },
                                style = Type.Body,
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        Text("Searches LRCLIB by title and artist", style = Type.Tiny)
                    }
                }
            }
            itemsIndexed(lines) { i, l ->
                val isSection = l.text.startsWith("[") && l.text.endsWith("]")
                val active = i == current
                val alpha by animateFloatAsState(if (lyrics?.synced != true || active) 1f else if (i < current) 0.35f else 0.55f, label = "a")
                if (l.text.isEmpty()) Spacer(Modifier.height(18.dp))
                else Text(
                    if (isSection) l.text.trim('[', ']').uppercase() else l.text,
                    style = if (isSection) Type.Tiny.copy(color = accent, letterSpacing = 2.sp)
                    else Type.Title.copy(fontSize = if (active) 28.sp else 25.sp, lineHeight = 34.sp, fontWeight = FontWeight.Bold, color = if (active) accent else W.Text),
                    modifier = Modifier.fillMaxWidth().graphicsLayer { this.alpha = alpha }
                        .clickable(enabled = l.ms >= 0) { P.c?.seekTo((l.ms - off).coerceAtLeast(0)); touchedAt = 0 }
                        .padding(vertical = if (isSection) 10.dp else 5.dp),
                )
            }
        }
        if (track != null) LyricsTools(track, lyrics, off, Modifier.align(Alignment.TopEnd))
        if (!follow) {
            Row(
                Modifier.align(Alignment.BottomCenter).padding(bottom = 20.dp).clip(RoundedCornerShape(50)).background(accent)
                    .clickable { touchedAt = 0 }.padding(horizontal = 16.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.VerticalAlignCenter, null, tint = Color.Black, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Follow along", style = Type.Body.copy(color = Color.Black, fontSize = 14.sp))
            }
        }
    }
}

/** Timing nudge (synced lyrics) and "load a .lrc file", top-right of the lyrics view. */
@Composable
private fun LyricsTools(t: Track, lyrics: Lyrics?, off: Long, modifier: Modifier) {
    val ctx = LocalContext.current.applicationContext
    val tick = rememberTick()
    val scope = rememberCoroutineScope()
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val ok = withContext(ArtCache.io) { runCatching { LyricsRepo.setUser(ctx, t, uri) }.getOrDefault(false) }
            Ui.toast(if (ok) "Lyrics loaded for \u201c${t.title}\u201d" else "That file doesn't look like lyrics")
        }
    }
    Row(modifier.padding(top = 6.dp).clip(RoundedCornerShape(50)).background(W.Surface2.copy(alpha = 0.92f)), verticalAlignment = Alignment.CenterVertically) {
        if (lyrics?.synced == true) {
            PressIcon(Icons.Rounded.Remove, "Lyrics later", { tick(); LyricsRepo.setOffset(ctx, t.id, off - 250) }, tint = W.Text)
            Text(
                when { off == 0L -> "In sync"; off > 0 -> "%.2fs earlier".format(java.util.Locale.US, off / 1000f); else -> "%.2fs later".format(java.util.Locale.US, -off / 1000f) },
                style = Type.Sub.copy(fontSize = 12.sp, color = if (off == 0L) W.Muted else LocalAccent.current),
                modifier = Modifier.clickable { if (off != 0L) LyricsRepo.setOffset(ctx, t.id, 0) },
            )
            PressIcon(Icons.Rounded.Add, "Lyrics earlier", { tick(); LyricsRepo.setOffset(ctx, t.id, off + 250) }, tint = W.Text)
        }
        PressIcon(Icons.Rounded.FileOpen, "Load a .lrc file", { pick.launch(arrayOf("*/*")) }, tint = W.Muted)
        val mine = remember(t.id, LyricsRepo.version) { LyricsRepo.hasUser(ctx, t.id) }
        if (mine) PressIcon(Icons.Rounded.Close, "Remove loaded lyrics", {
            Ui.confirm = "Remove the lyrics you loaded for \u201c${t.title}\u201d?" to { LyricsRepo.clearUser(ctx, t.id); Ui.toast("Back to the song's own lyrics") }
        }, tint = W.Muted)
    }
}

@Composable
fun ConfirmDialog(c: Pair<String, () -> Unit>) {
    AlertDialog(
        onDismissRequest = { Ui.confirm = null },
        containerColor = W.Surface2,
        title = { Text(c.first, style = Type.Section) },
        confirmButton = { TextButton({ val f = c.second; Ui.confirm = null; f() }) { Text(c.first.substringBefore(' ').takeIf { it in setOf("Remove", "Hide", "Restore") } ?: "Delete", style = Type.Body.copy(color = W.LedRed)) } },
        dismissButton = { TextButton({ Ui.confirm = null }) { Text("Cancel", style = Type.Body.copy(color = W.Muted)) } },
    )
}
