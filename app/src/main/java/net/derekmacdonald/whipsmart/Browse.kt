@file:OptIn(ExperimentalFoundationApi::class)

package net.derekmacdonald.whipsmart

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import java.util.Calendar

// =============================================================================================== shared pieces

@Composable
private fun SectionHeader(title: String, action: String? = null, onAction: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 22.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = Type.Section, modifier = Modifier.weight(1f))
        if (action != null && onAction != null) {
            Text(action, style = Type.Sub.copy(color = LocalAccent.current), modifier = Modifier.clip(RoundedCornerShape(50)).clickable(onClick = onAction).padding(horizontal = 12.dp, vertical = 6.dp))
        }
    }
}

@Composable
fun AlbumTile(a: Album, nav: Nav, modifier: Modifier = Modifier) {
    val art = rememberArt(a.cover, 320)
    val playing = NowState.track?.albumId == a.id
    val accent = LocalAccent.current
    val tick = rememberTick()
    Column(modifier.combinedClickable(onClick = { nav.open(Route.AlbumR(a.id)) }, onLongClick = { tick(); Ui.menu = Ui.menuFor(a) })) {
        Box {
            ArtTile(
                art, a.title,
                Modifier.fillMaxWidth().aspectRatio(1f).then(if (playing) Modifier.border(2.dp, accent, RoundedCornerShape(12.dp)) else Modifier),
                radius = 12.dp,
            )
            // quick play without opening the album
            Box(
                Modifier.align(Alignment.BottomEnd).padding(8.dp).size(38.dp).shadow(6.dp, CircleShape).clip(CircleShape)
                    .background(if (playing) accent else Color.Black.copy(alpha = 0.6f))
                    .clickable { tick(); if (playing) P.togglePlay() else P.play(a.tracks, 0) },
                contentAlignment = Alignment.Center,
            ) {
                if (playing && NowState.playing) PlayingBars(Modifier.size(16.dp, 14.dp), true, Color.Black)
                else Icon(Icons.Rounded.PlayArrow, "Play", tint = if (playing) Color.Black else Color.White, modifier = Modifier.size(24.dp))
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(a.title, style = Type.Body.copy(fontSize = 14.sp, color = if (playing) accent else W.Text), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(a.artist + if (a.year > 0) " · ${a.year}" else "", style = Type.Sub.copy(fontSize = 12.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun TrackRow(
    t: Track, onClick: () -> Unit, number: Int? = null, showArt: Boolean = true, subtitle: String? = null, menu: MenuTarget? = null,
) {
    val current = NowState.track?.id == t.id
    val accent = LocalAccent.current
    val tick = rememberTick()
    Row(
        Modifier.fillMaxWidth().height(62.dp)
            .combinedClickable(onClick = { tick(); onClick() }, onLongClick = { tick(); Ui.menu = menu ?: Ui.menuFor(t) })
            .padding(start = 20.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (showArt) {
            val art = rememberArt(t, 160)
            Box(Modifier.size(46.dp)) {
                ArtTile(art, t.album.ifBlank { t.title }, Modifier.fillMaxSize(), radius = 8.dp)
                if (current) Box(Modifier.matchParentSize().clip(RoundedCornerShape(8.dp)).background(Color.Black.copy(alpha = 0.5f)), contentAlignment = Alignment.Center) {
                    PlayingBars(Modifier.size(18.dp, 16.dp), NowState.playing)
                }
            }
            Spacer(Modifier.width(14.dp))
        } else {
            Box(Modifier.width(32.dp), contentAlignment = Alignment.CenterStart) {
                if (current) PlayingBars(Modifier.size(16.dp, 14.dp), NowState.playing)
                else Text(number?.toString() ?: "", style = Type.Mono.copy(fontSize = 14.sp))
            }
            Spacer(Modifier.width(6.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(t.title, style = Type.Body.copy(color = if (current) accent else W.Text), maxLines = 1, overflow = TextOverflow.Ellipsis)
            val sub = subtitle ?: listOf(t.artist, t.album).filter { it.isNotBlank() }.joinToString(" · ")
            if (sub.isNotEmpty()) Text(sub, style = Type.Sub, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(fmt(t.durationMs), style = Type.Mono, modifier = Modifier.padding(start = 8.dp))
        PressIcon(Icons.Rounded.MoreVert, "More", { Ui.menu = menu ?: Ui.menuFor(t) }, size = 44.dp, iconSize = 20.dp, tint = W.Faint)
    }
}

@Composable
private fun ArtistRow(a: Artist, nav: Nav) {
    val art = rememberArt(a.albums.firstOrNull()?.cover ?: a.tracks.firstOrNull(), 160)
    val tick = rememberTick()
    Row(
        Modifier.fillMaxWidth().height(68.dp)
            .combinedClickable(onClick = { nav.open(Route.ArtistR(a.name)) }, onLongClick = { tick(); Ui.menu = MenuTarget(a.name, "Artist", a.tracks.firstOrNull(), a.tracks, artist = null) })
            .padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ArtTile(art, a.name, Modifier.size(52.dp), radius = 26.dp)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(a.name, style = Type.Body, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(plural(a.albums.size, "album") + " · " + plural(a.tracks.size, "song"), style = Type.Sub)
        }
        Icon(Icons.Rounded.ChevronRight, null, tint = W.Faint)
    }
}

@Composable
private fun GenreRow(g: Genre, nav: Nav) {
    val tick = rememberTick()
    Row(
        Modifier.fillMaxWidth().height(64.dp)
            .combinedClickable(onClick = { nav.open(Route.GenreR(g.name)) }, onLongClick = { tick(); Ui.menu = MenuTarget(g.name, "Genre", g.tracks.firstOrNull(), g.tracks) })
            .padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Mosaic(g.tracks, Modifier.size(46.dp))
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(g.name, style = Type.Body, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val artists = g.tracks.map { it.mainArtist() }.distinct()
            Text(plural(g.tracks.size, "song") + " · " + artists.take(3).joinToString(", ") + if (artists.size > 3) "…" else "", style = Type.Sub, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Icon(Icons.Rounded.ChevronRight, null, tint = W.Faint)
    }
}

@Composable
private fun FolderRow(f: Folder, nav: Nav) {
    val tick = rememberTick()
    Row(
        Modifier.fillMaxWidth().height(64.dp)
            .combinedClickable(onClick = { nav.open(Route.FolderR(f.path)) }, onLongClick = { tick(); Ui.menu = MenuTarget(f.name, f.path, f.tracks.firstOrNull(), f.tracks, folder = f.path) })
            .padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(46.dp).clip(RoundedCornerShape(10.dp)).background(W.Surface2), contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.Folder, null, tint = LocalAccent.current)
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(f.name, style = Type.Body, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(plural(f.tracks.size, "song") + " · " + f.path, style = Type.Sub, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Icon(Icons.Rounded.ChevronRight, null, tint = W.Faint)
    }
}

fun plural(n: Int, w: String) = "$n $w" + if (n == 1) "" else "s"

@Composable
fun PlayShuffleRow(tracks: List<Track>, modifier: Modifier = Modifier) {
    val accent = LocalAccent.current
    val tick = rememberTick()
    Row(modifier.fillMaxWidth().padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            Modifier.weight(1f).height(50.dp).clip(RoundedCornerShape(50)).background(accent).clickable { tick(); P.play(tracks, 0) },
            horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Rounded.PlayArrow, null, tint = Color.Black)
            Spacer(Modifier.width(6.dp))
            Text("Play", style = Type.Body.copy(color = Color.Black))
        }
        Row(
            Modifier.weight(1f).height(50.dp).clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = 0.09f)).clickable { tick(); P.shufflePlay(tracks) },
            horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Rounded.Shuffle, null, tint = accent)
            Spacer(Modifier.width(6.dp))
            Text("Shuffle", style = Type.Body)
        }
    }
}

@Composable
private fun BackBar(nav: Nav, title: String? = null, alpha: Float = 1f) {
    Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        PressIcon(Icons.AutoMirrored.Rounded.ArrowBack, "Back", { nav.back() }, bg = Color.Black.copy(alpha = 0.25f))
        if (title != null) Text(title, style = Type.Body, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 8.dp).graphicsLayer { this.alpha = alpha })
    }
}

// =============================================================================================== A-Z scrubber

/** Letter strip on the right edge: drag to jump, with a big bubble showing where you are. */
@Composable
private fun BoxScope.AlphabetScroller(sections: List<Pair<Char, Int>>, jump: suspend (Int) -> Unit) {
    if (sections.size < 2) return
    val scope = rememberCoroutineScope()
    val tick = rememberTick()
    var active by remember { mutableStateOf<Char?>(null) }
    var y by remember { mutableFloatStateOf(0f) }
    val accent = LocalAccent.current
    Column(
        Modifier.align(if (Ui.leftHanded) Alignment.CenterStart else Alignment.CenterEnd).fillMaxHeight().width(30.dp).padding(vertical = 12.dp)
            .pointerInput(sections) {
                fun pick(py: Float) {
                    y = py
                    val i = (py / size.height * sections.size).toInt().coerceIn(0, sections.lastIndex)
                    val s = sections[i]
                    if (active != s.first) { active = s.first; tick(); scope.launch { jump(s.second) } }
                }
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    pick(down.position.y)
                    while (true) {
                        val ev = awaitPointerEvent()
                        val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                        if (!ch.pressed) break
                        ch.consume()
                        pick(ch.position.y)
                    }
                    active = null
                }
            },
        verticalArrangement = Arrangement.SpaceEvenly, horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        for ((c, _) in sections) Text(c.toString(), style = Type.Tiny.copy(fontSize = 10.sp, letterSpacing = 0.sp, color = if (c == active) accent else W.Muted))
    }
    val left = Ui.leftHanded
    AnimatedVisibility(active != null, Modifier.align(if (left) Alignment.TopStart else Alignment.TopEnd).offset { IntOffset((if (left) 48.dp else (-48).dp).roundToPx(), (y - 20.dp.toPx()).toInt().coerceAtLeast(0)) }, enter = fadeIn(), exit = fadeOut()) {
        Box(Modifier.size(64.dp).shadow(10.dp, CircleShape).clip(CircleShape).background(accent), contentAlignment = Alignment.Center) {
            Text(active?.toString() ?: "", style = Type.Display.copy(color = Color.Black, fontSize = 30.sp))
        }
    }
}

private fun <T> sectionsOf(list: List<T>, name: (T) -> String): List<Pair<Char, Int>> {
    val out = ArrayList<Pair<Char, Int>>()
    var last: Char? = null
    list.forEachIndexed { i, x -> val c = section(name(x)); if (c != last) { out += c to i; last = c } }
    return out
}

// =============================================================================================== home

@Composable
fun HomeScreen(nav: Nav) {
    val lib = NowState.lib
    val accent = LocalAccent.current
    val tick = rememberTick()
    val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
    val greet = when (hour) { in 5..11 -> "Good morning"; in 12..17 -> "Good afternoon"; else -> "Good evening" }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            Row(Modifier.padding(start = 20.dp, end = 20.dp, top = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                Llama(Modifier.size(34.dp), trot = NowState.playing, spit = true)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("WHIPSMART", style = Type.Tiny.copy(color = accent, letterSpacing = 3.sp))
                    Text(greet, style = Type.Display)
                }
                PressIcon(Icons.Rounded.Settings, "Settings", { Ui.settingsOpen = true }, tint = W.Muted)
            }
        }
        if (NowState.libraryReady && lib.tracks.isEmpty()) {
            item {
                Column(Modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Spacer(Modifier.height(40.dp))
                    Llama(Modifier.size(90.dp))
                    Spacer(Modifier.height(18.dp))
                    Text("No music yet", style = Type.Title)
                    Text("Copy songs into the Music folder on this phone and they'll show up here.", style = Type.Sub, textAlign = TextAlign.Center)
                }
            }
            return@LazyColumn
        }
        item {
            Row(Modifier.padding(horizontal = 20.dp).padding(top = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                BigAction(
                    "Shuffle all", plural(lib.tracks.size, "song"), Icons.Rounded.Shuffle,
                    Brush.linearGradient(listOf(accent, accent.copy(alpha = 0.55f).compositeOver(W.Surface2))), Color.Black, Modifier.weight(1f),
                ) { tick(); P.shufflePlay(lib.tracks) }
                val newest = lib.recentlyAdded.firstOrNull()
                BigAction(
                    "Newest", newest?.title ?: "—", Icons.Rounded.AutoAwesome,
                    Brush.linearGradient(listOf(W.Surface2, W.Surface)), W.Text, Modifier.weight(1f),
                ) { tick(); newest?.let { P.play(it.tracks, 0) } }
            }
        }
        item { WeekCard(Modifier.padding(horizontal = 20.dp).padding(top = 12.dp)) }
        item {
            @Suppress("UNUSED_VARIABLE") val v = Store.version
            val favs = remember(lib, Store.version) { Store.smart(Smart.FAVS, lib) }
            val most = remember(lib, Store.version) { Store.smart(Smart.MOST, lib) }
            val pls = Store.playlists.toList()
            if (favs.isNotEmpty() || most.isNotEmpty() || pls.isNotEmpty()) {
                SectionHeader("Playlists", "See all") { Ui.libTab = LibTab.PLAYLISTS; nav.select(Tab.LIBRARY) }
                LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    if (favs.isNotEmpty()) item { PlaylistCard(Smart.FAVS.title, plural(favs.size, "song"), favs, Smart.FAVS) { nav.open(Route.PlaylistR(Smart.FAVS.id)) } }
                    if (most.isNotEmpty()) item { PlaylistCard(Smart.MOST.title, plural(most.size, "song"), most, Smart.MOST) { nav.open(Route.PlaylistR(Smart.MOST.id)) } }
                    items(pls, key = { it.id }) { p ->
                        val ts = remember(lib, Store.version) { Store.tracksOf(p, lib) }
                        PlaylistCard(p.name, plural(ts.size, "song"), ts, null) { nav.open(Route.PlaylistR(p.id)) }
                    }
                }
            }
        }
        val recent = NowState.recentAlbums.mapNotNull { lib.albumById[it] }
        if (recent.isNotEmpty()) {
            item { SectionHeader("Recently played") }
            item { AlbumRow(recent, nav) }
        }
        item { SectionHeader("Recently added", "See all") { Ui.albumSort = AlbumSort.RECENT; Ui.libTab = LibTab.ALBUMS; nav.select(Tab.LIBRARY) } }
        item { AlbumRow(lib.recentlyAdded.take(20), nav) }
        if (lib.artists.size > 1) {
            item { SectionHeader("Artists", "See all") { Ui.libTab = LibTab.ARTISTS; nav.select(Tab.LIBRARY) } }
            item {
                LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    items(lib.artists.sortedByDescending { it.tracks.size }.take(20), key = { it.name }) { a ->
                        val art = rememberArt(a.albums.firstOrNull()?.cover, 320)
                        Column(Modifier.width(96.dp).clickable { nav.open(Route.ArtistR(a.name)) }, horizontalAlignment = Alignment.CenterHorizontally) {
                            ArtTile(art, a.name, Modifier.size(96.dp), radius = 48.dp)
                            Spacer(Modifier.height(8.dp))
                            Text(a.name, style = Type.Sub.copy(color = W.Text), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
        item {
            Text(
                "${plural(lib.tracks.size, "song")} · ${plural(lib.albums.size, "album")} · ${plural(lib.artists.size, "artist")}",
                style = Type.Sub, modifier = Modifier.fillMaxWidth().padding(top = 28.dp), textAlign = TextAlign.Center,
            )
        }
    }
}


@Composable
private fun BigAction(title: String, sub: String, icon: androidx.compose.ui.graphics.vector.ImageVector, bg: Brush, fg: Color, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier.height(104.dp).clip(RoundedCornerShape(20.dp)).background(bg).clickable(onClick = onClick).padding(16.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Icon(icon, null, tint = fg, modifier = Modifier.size(28.dp))
        Column {
            Text(title, style = Type.Section.copy(color = fg))
            Text(sub, style = Type.Sub.copy(color = fg.copy(alpha = 0.7f)), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun AlbumRow(albums: List<Album>, nav: Nav) {
    LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        items(albums, key = { it.id }) { a -> AlbumTile(a, nav, Modifier.width(148.dp)) }
    }
}

// =============================================================================================== library

@Composable
fun LibraryScreen(nav: Nav) {
    val lib = NowState.lib
    val tick = rememberTick()
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Library", style = Type.Display, modifier = Modifier.weight(1f))
            if (Ui.libTab == LibTab.ALBUMS) {
                var open by remember { mutableStateOf(false) }
                Box {
                    Row(
                        Modifier.clip(RoundedCornerShape(50)).clickable { tick(); open = true }.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.Sort, null, tint = W.Muted, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(Ui.albumSort.label, style = Type.Sub)
                    }
                    DropdownMenu(open, { open = false }, containerColor = W.Surface2) {
                        for (s in AlbumSort.entries) DropdownMenuItem({ Text(s.label, style = Type.Body.copy(color = if (s == Ui.albumSort) LocalAccent.current else W.Text)) }, { Ui.albumSort = s; open = false })
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (t in LibTab.entries) {
                val n = when (t) { LibTab.PLAYLISTS -> Store.playlists.size + Smart.entries.size; LibTab.ALBUMS -> lib.albums.size; LibTab.ARTISTS -> lib.artists.size; LibTab.GENRES -> lib.genres.size; LibTab.SONGS -> lib.songs.size; LibTab.FOLDERS -> lib.folders.size }
                Chip("${t.label}  $n", Ui.libTab == t) { Ui.libTab = t }
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (Ui.libTab) {
                LibTab.PLAYLISTS -> PlaylistsTab(nav)
                LibTab.ALBUMS -> AlbumsGrid(nav)
                LibTab.ARTISTS -> {
                    val st = rememberLazyListState()
                    LazyColumn(Modifier.fillMaxSize(), st, contentPadding = if (Ui.leftHanded) PaddingValues(start = 24.dp, bottom = 16.dp) else PaddingValues(end = 24.dp, bottom = 16.dp)) {
                        items(lib.artists, key = { it.name }) { ArtistRow(it, nav) }
                    }
                    AlphabetScroller(remember(lib) { sectionsOf(lib.artists) { it.name } }) { st.scrollToItem(it) }
                }
                LibTab.SONGS -> {
                    val st = rememberLazyListState()
                    LazyColumn(Modifier.fillMaxSize(), st, contentPadding = if (Ui.leftHanded) PaddingValues(start = 24.dp, bottom = 16.dp) else PaddingValues(end = 24.dp, bottom = 16.dp)) {
                        item {
                            PlayShuffleRow(lib.songs, Modifier.padding(bottom = 8.dp))
                        }
                        itemsIndexed(lib.songs, key = { _, t -> t.id }) { i, t -> TrackRow(t, { P.play(lib.songs, i) }) }
                    }
                    AlphabetScroller(remember(lib) { sectionsOf(lib.songs) { it.title }.map { it.first to it.second + 1 } }) { st.scrollToItem(it) }
                }
                LibTab.GENRES -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp)) {
                    if (lib.genres.isEmpty()) item {
                        Text("No genres yet. Hold a song or album and choose Edit to set one.", style = Type.Sub, modifier = Modifier.padding(24.dp))
                    }
                    items(lib.genres, key = { it.name }) { GenreRow(it, nav) }
                }
                LibTab.FOLDERS -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp)) {
                    items(lib.folders, key = { it.path }) { FolderRow(it, nav) }
                }
            }
        }
    }
}

@Composable
private fun AlbumsGrid(nav: Nav) {
    val lib = NowState.lib
    val sort = Ui.albumSort
    val albums = remember(lib, sort) {
        when (sort) {
            AlbumSort.ARTIST -> lib.albums
            AlbumSort.TITLE -> lib.albums.sortedBy { sortKey(it.title) }
            AlbumSort.RECENT -> lib.recentlyAdded
            AlbumSort.YEAR -> lib.albums.sortedByDescending { it.year }
        }
    }
    val st = rememberLazyGridState()
    LaunchedEffect(sort) { st.scrollToItem(0) }
    LazyVerticalGrid(
        GridCells.Adaptive(150.dp), Modifier.fillMaxSize(), st,
        contentPadding = PaddingValues(start = if (Ui.leftHanded) 34.dp else 20.dp, end = if (Ui.leftHanded) 20.dp else 34.dp, bottom = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        items(albums, key = { it.id }) { AlbumTile(it, nav) }
    }
    val secs = remember(albums, sort) {
        when (sort) {
            AlbumSort.ARTIST -> sectionsOf(albums) { it.artist }
            AlbumSort.TITLE -> sectionsOf(albums) { it.title }
            else -> emptyList()
        }
    }
    Box(Modifier.fillMaxSize()) { AlphabetScroller(secs) { st.scrollToItem(it) } }
}

// =============================================================================================== search

@Composable
fun SearchScreen(nav: Nav) {
    var q by rememberSaveable { mutableStateOf("") }
    val lib = NowState.lib
    val focus = remember { FocusRequester() }
    val kb = LocalSoftwareKeyboardController.current
    val accent = LocalAccent.current
    LaunchedEffect(Unit) { if (q.isEmpty()) runCatching { focus.requestFocus() } }
    val needle = q.trim().lowercase()
    val artists = remember(needle, lib) { if (needle.isEmpty()) emptyList() else lib.artists.filter { it.name.lowercase().contains(needle) }.take(6) }
    val albums = remember(needle, lib) { if (needle.isEmpty()) emptyList() else lib.albums.filter { it.title.lowercase().contains(needle) || it.artist.lowercase().contains(needle) }.take(30) }
    val songs = remember(needle, lib) {
        if (needle.isEmpty()) emptyList()
        else lib.songs.filter { it.title.lowercase().contains(needle) || it.artist.lowercase().contains(needle) || it.album.lowercase().contains(needle) }.take(200)
    }
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (needle.isEmpty()) {
                Column(Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                    Llama(Modifier.size(64.dp), color = W.Faint)
                    Spacer(Modifier.height(14.dp))
                    Text("Search songs, albums and artists", style = Type.Sub, textAlign = TextAlign.Center)
                }
            } else if (artists.isEmpty() && albums.isEmpty() && songs.isEmpty()) {
                Text("Nothing matches “${q.trim()}”", style = Type.Sub, modifier = Modifier.align(Alignment.Center))
            } else {
                LazyColumn(Modifier.fillMaxSize(), reverseLayout = false, contentPadding = PaddingValues(bottom = 8.dp)) {
                    if (artists.isNotEmpty()) {
                        item { SectionHeader("Artists") }
                        items(artists, key = { "ar" + it.name }) { ArtistRow(it, nav) }
                    }
                    if (albums.isNotEmpty()) {
                        item { SectionHeader("Albums") }
                        item { AlbumRow(albums, nav) }
                    }
                    if (songs.isNotEmpty()) {
                        item { SectionHeader("Songs") }
                        itemsIndexed(songs, key = { _, t -> "s" + t.id }) { i, t -> TrackRow(t, { kb?.hide(); P.play(songs, i) }) }
                    }
                }
            }
        }
        // search box sits at the bottom, where the thumb is
        Row(
            Modifier.padding(horizontal = 12.dp, vertical = 8.dp).fillMaxWidth().height(52.dp).clip(RoundedCornerShape(16.dp))
                .background(W.Surface2).padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Rounded.Search, null, tint = W.Muted)
            Spacer(Modifier.width(10.dp))
            Box(Modifier.weight(1f)) {
                if (q.isEmpty()) Text("What do you want to hear?", style = Type.Body.copy(color = W.Faint))
                BasicTextField(
                    q, { q = it }, Modifier.fillMaxWidth().focusRequester(focus), singleLine = true,
                    textStyle = Type.Body, cursorBrush = SolidColor(accent),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSearch = { kb?.hide() }),
                )
            }
            if (q.isNotEmpty()) PressIcon(Icons.Rounded.Close, "Clear", { q = "" }, size = 40.dp, iconSize = 20.dp, tint = W.Muted)
        }
    }
}

// =============================================================================================== detail screens

@Composable
private fun Header(art: androidx.compose.ui.graphics.ImageBitmap?, nav: Nav, content: @Composable ColumnScope.() -> Unit) {
    Box(Modifier.fillMaxWidth()) {
        if (art != null) Image(
            art, null, Modifier.matchParentSize().blur(60.dp).graphicsLayer { alpha = 0.45f },
            contentScale = ContentScale.Crop,
        )
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(Color.Transparent, W.Bg))))
        Column(Modifier.fillMaxWidth()) {
            BackBar(nav)
            content()
        }
    }
}

@Composable
fun AlbumScreen(id: Long, nav: Nav) {
    val a = NowState.lib.albumById[id] ?: run { LaunchedEffect(Unit) { nav.back() }; return }
    val art = rememberArt(a.cover, 1024)
    val accent = LocalAccent.current
    val multiArtist = a.tracks.map { it.artist }.distinct().size > 1
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            Header(art, nav) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    ArtTile(art, a.title, Modifier.fillMaxWidth(0.68f).widthIn(max = 320.dp).aspectRatio(1f).shadow(24.dp, RoundedCornerShape(16.dp)), radius = 16.dp)
                    Spacer(Modifier.height(18.dp))
                    Text(a.title, style = Type.Title, textAlign = TextAlign.Center)
                    Text(
                        a.artist, style = Type.Body.copy(color = accent), textAlign = TextAlign.Center,
                        modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable(enabled = NowState.lib.artistByName.containsKey(a.artist)) { nav.open(Route.ArtistR(a.artist)) }.padding(4.dp),
                    )
                    Text(
                        listOfNotNull(a.year.takeIf { it > 0 }?.toString(), plural(a.tracks.size, "song"), "${a.durationMs / 60000} min").joinToString(" · "),
                        style = Type.Sub,
                    )
                    Spacer(Modifier.height(18.dp))
                }
            }
        }
        item { PlayShuffleRow(a.tracks, Modifier.padding(bottom = 10.dp)) }
        itemsIndexed(a.tracks, key = { _, t -> t.id }) { i, t ->
            TrackRow(t, { P.play(a.tracks, i) }, number = if (t.trackNo > 0) t.trackNo else i + 1, showArt = false, subtitle = if (multiArtist) t.artist else "")
        }
    }
}

@Composable
fun ArtistScreen(name: String, nav: Nav) {
    val a = NowState.lib.artistByName[name] ?: run { LaunchedEffect(Unit) { nav.back() }; return }
    val art = rememberArt(a.albums.firstOrNull()?.cover, 1024)
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            Header(art, nav) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    ArtTile(art, a.name, Modifier.size(180.dp).shadow(24.dp, CircleShape), radius = 90.dp)
                    Spacer(Modifier.height(16.dp))
                    Text(a.name, style = Type.Display, textAlign = TextAlign.Center)
                    Text(plural(a.albums.size, "album") + " · " + plural(a.tracks.size, "song"), style = Type.Sub)
                    Spacer(Modifier.height(18.dp))
                }
            }
        }
        item { PlayShuffleRow(a.tracks) }
        if (a.albums.isNotEmpty()) {
            item { SectionHeader("Albums") }
            item { AlbumRow(a.albums, nav) }
        }
        item { SectionHeader("Songs") }
        itemsIndexed(a.tracks, key = { _, t -> t.id }) { i, t -> TrackRow(t, { P.play(a.tracks, i) }, subtitle = t.album) }
    }
}

@Composable
fun GenreScreen(name: String, nav: Nav) {
    val g = NowState.lib.genres.firstOrNull { it.name == name } ?: run { LaunchedEffect(Unit) { nav.back() }; return }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            BackBar(nav)
            Column(Modifier.padding(horizontal = 20.dp)) {
                Mosaic(g.tracks, Modifier.size(120.dp))
                Spacer(Modifier.height(12.dp))
                Text(g.name, style = Type.Display)
                Text(plural(g.tracks.size, "song") + " · " + fmt(g.tracks.sumOf { it.durationMs }), style = Type.Sub)
                Spacer(Modifier.height(18.dp))
            }
        }
        item { PlayShuffleRow(g.tracks, Modifier.padding(bottom = 10.dp)) }
        itemsIndexed(g.tracks, key = { _, t -> t.id }) { i, t -> TrackRow(t, { P.play(g.tracks, i) }) }
    }
}

@Composable
fun FolderScreen(path: String, nav: Nav) {
    val f = NowState.lib.folders.firstOrNull { it.path == path } ?: run { LaunchedEffect(Unit) { nav.back() }; return }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            BackBar(nav)
            Column(Modifier.padding(horizontal = 20.dp)) {
                Icon(Icons.Rounded.Folder, null, tint = LocalAccent.current, modifier = Modifier.size(44.dp))
                Spacer(Modifier.height(8.dp))
                Text(f.name, style = Type.Display)
                Text(f.path + " · " + plural(f.tracks.size, "song"), style = Type.Sub)
                Spacer(Modifier.height(18.dp))
            }
        }
        item { PlayShuffleRow(f.tracks, Modifier.padding(bottom = 10.dp)) }
        itemsIndexed(f.tracks, key = { _, t -> t.id }) { i, t -> TrackRow(t, { P.play(f.tracks, i) }) }
    }
}


@Composable
private fun PlaylistCard(title: String, sub: String, tracks: List<Track>, smart: Smart?, onClick: () -> Unit) {
    val accent = LocalAccent.current
    Column(Modifier.width(148.dp).clickable(onClick = onClick)) {
        if (smart != null) Box(
            Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(12.dp)).background(Brush.linearGradient(listOf(accent, accent.copy(alpha = 0.25f)))),
            contentAlignment = Alignment.Center,
        ) { Icon(smart.icon(), null, tint = Color.White, modifier = Modifier.size(52.dp)) }
        else Mosaic(tracks, Modifier.fillMaxWidth().aspectRatio(1f))
        Spacer(Modifier.height(8.dp))
        Text(title, style = Type.Body.copy(fontSize = 14.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(sub, style = Type.Sub.copy(fontSize = 12.sp), maxLines = 1)
    }
}
