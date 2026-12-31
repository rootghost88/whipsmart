package net.derekmacdonald.whipsmart

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.Player

data class Album(val id: Long, val title: String, val artist: String, val year: Int, val added: Long, val tracks: List<Track>) {
    val cover: Track get() = tracks.first()
    val durationMs: Long get() = tracks.sumOf { it.durationMs }
}

data class Artist(val name: String, val albums: List<Album>, val tracks: List<Track>)

data class Genre(val name: String, val tracks: List<Track>)

data class Folder(val path: String, val tracks: List<Track>) {
    val name: String get() = path.substringAfterLast('/').ifEmpty { path.ifEmpty { "Internal storage" } }
}

fun sortKey(s: String): String = s.trim().lowercase().removePrefix("the ").trim()
fun section(s: String): Char = sortKey(s).firstOrNull()?.uppercaseChar()?.takeIf { it in 'A'..'Z' } ?: '#'
fun Track.mainArtist(): String = albumArtist.ifBlank { artist }.ifBlank { "Unknown artist" }

/** Albums / artists / folders derived from the flat MediaStore list. Built off the UI thread. */
class LibIndex(val tracks: List<Track>) {
    val albums: List<Album>
    val artists: List<Artist>
    val folders: List<Folder>
    val songs: List<Track> = tracks.sortedBy { sortKey(it.title) }
    val albumById: Map<Long, Album>
    val artistByName: Map<String, Artist>
    val genres: List<Genre> = tracks.filter { it.genre.isNotBlank() }
        .groupBy { it.genre.trim().lowercase() }
        .map { (_, ts) -> Genre(ts.groupingBy { it.genre.trim() }.eachCount().maxBy { it.value }.key, ts.sortedWith(compareBy<Track> { sortKey(it.mainArtist()) }.thenBy { sortKey(it.album) }.thenBy { it.trackNo })) }
        .sortedBy { sortKey(it.name) }

    init {
        albums = tracks.groupBy { it.albumId }.map { (id, ts) ->
            val sorted = ts.sortedWith(compareBy<Track> { it.trackNo == 0 }.thenBy { it.trackNo }.thenBy { sortKey(it.title) })
            val aa = ts.firstOrNull { it.albumArtist.isNotBlank() }?.albumArtist
            val names = ts.map { it.artist }.filter { it.isNotBlank() }.distinct()
            val artist = aa ?: when (names.size) { 0 -> "Unknown artist"; 1 -> names[0]; else -> "Various artists" }
            Album(id, ts.first().album.ifBlank { "Unknown album" }, artist, ts.maxOf { it.year }, ts.maxOf { it.added }, sorted)
        }.sortedWith(compareBy<Album> { sortKey(it.artist) }.thenBy { it.year }.thenBy { sortKey(it.title) })
        albumById = albums.associateBy { it.id }
        artists = tracks.groupBy { it.mainArtist() }.map { (name, ts) ->
            val ids = ts.map { it.albumId }.toSet()
            val al = albums.filter { it.id in ids }.sortedByDescending { it.year }
            Artist(name, al, al.flatMap { a -> a.tracks.filter { it.mainArtist() == name } })
        }.sortedBy { sortKey(it.name) }
        artistByName = artists.associateBy { it.name }
        folders = tracks.groupBy { it.folder }.map { (p, ts) -> Folder(p, ts.sortedWith(compareBy<Track> { it.trackNo }.thenBy { sortKey(it.title) })) }
            .sortedBy { sortKey(it.name) }
    }

    val recentlyAdded: List<Album> by lazy { albums.sortedByDescending { it.added } }
}

/** Compose-observable mirror of [P] and the controller, refreshed from player callbacks. */
object NowState {
    var lib by mutableStateOf(LibIndex(emptyList()))
    var libraryReady by mutableStateOf(false)
    var permission by mutableStateOf(true)
    var track by mutableStateOf<Track?>(null)
    var playing by mutableStateOf(false)
    var index by mutableIntStateOf(-1)
    var queue by mutableStateOf<List<Track>>(emptyList())
    var shuffled by mutableStateOf(false)
    var repeat by mutableIntStateOf(Player.REPEAT_MODE_OFF)
    var recentAlbums by mutableStateOf<List<Long>>(emptyList())
    var version by mutableIntStateOf(0)

    fun refresh() {
        val c = P.c
        queue = P.playlist
        track = P.current()
        playing = c?.isPlaying == true
        index = c?.currentMediaItemIndex ?: -1
        shuffled = P.shuffled
        repeat = c?.repeatMode ?: Player.REPEAT_MODE_OFF
        version++
    }
}
