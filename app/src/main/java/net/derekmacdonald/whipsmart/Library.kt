@file:Suppress("UnsafeOptInUsageError")

package net.derekmacdonald.whipsmart

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.session.MediaController

data class Track(
    val id: Long, val title: String, val artist: String, val album: String, val albumId: Long,
    val durationMs: Long, val folder: String, val size: Long, val trackNo: Int,
    val year: Int = 0, val added: Long = 0, val albumArtist: String = "", val genre: String = "",
) {
    val uri: Uri get() = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id)
    val label: String get() = if (artist.isBlank()) title else "$artist - $title"

    fun item(): MediaItem = MediaItem.Builder()
        .setMediaId(id.toString())
        .setUri(uri)
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(title).setArtist(artist).setAlbumTitle(album)
                .setArtworkUri(ContentUris.withAppendedId(Uri.parse("content://media/external/audio/albumart"), albumId))
                .build(),
        )
        .build()
}

object Library {
    fun load(ctx: Context): List<Track> {
        Options.load(ctx)
        val out = ArrayList<Track>()
        val proj = arrayOf(
            MediaStore.Audio.Media._ID, MediaStore.Audio.Media.TITLE, MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ALBUM, MediaStore.Audio.Media.ALBUM_ID, MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.RELATIVE_PATH, MediaStore.Audio.Media.SIZE, MediaStore.Audio.Media.TRACK,
            MediaStore.Audio.Media.YEAR, MediaStore.Audio.Media.DATE_ADDED, MediaStore.Audio.Media.ALBUM_ARTIST,
            MediaStore.Audio.Media.GENRE,
        )
        ctx.contentResolver.query(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, proj,
            "${MediaStore.Audio.Media.IS_MUSIC} != 0", null,
            "${MediaStore.Audio.Media.ARTIST} COLLATE NOCASE, ${MediaStore.Audio.Media.ALBUM} COLLATE NOCASE, ${MediaStore.Audio.Media.TRACK}",
        )?.use { c ->
            while (c.moveToNext()) {
                val artist = c.getString(2).orEmpty().let { if (it == "<unknown>") "" else it }
                val folder = c.getString(6).orEmpty().trimEnd('/')
                if (!Options.keep(c.getLong(5), folder)) continue
                out += Track(
                    id = c.getLong(0), title = c.getString(1).orEmpty(), artist = artist,
                    album = c.getString(3).orEmpty(), albumId = c.getLong(4), durationMs = c.getLong(5),
                    folder = folder, size = c.getLong(7), trackNo = c.getInt(8) % 1000,
                    year = c.getInt(9), added = c.getLong(10), albumArtist = c.getString(11).orEmpty(),
                    genre = Id3.cleanGenre(c.getString(12).orEmpty().substringBefore(';').substringBefore('\u0000').trim()),
                )
            }
        }
        return out
    }
}

/** Shared app state: the controller connected to [PlaybackService], the library, and what's queued. */
object P {
    var c: MediaController? = null
    var library: List<Track> = emptyList()
    var byId: Map<String, Track> = emptyMap()
    var playlist: List<Track> = emptyList()
    var showRemaining = false
    var listeners = ArrayList<() -> Unit>()

    fun loadLibrary(l: List<Track>) { library = l; byId = l.associateBy { it.id.toString() } }
    fun changed() { listeners.forEach { it() } }

    fun current(): Track? = c?.currentMediaItem?.mediaId?.let { byId[it] }

    /** True when the queue is our own shuffled copy of [original]; ExoPlayer's shuffle mode is never used. */
    var shuffled = false
    var original: List<Track> = emptyList()

    fun play(tracks: List<Track>, start: Int, startMs: Long = 0, autoplay: Boolean = true) {
        val ctl = c ?: return
        if (tracks.isEmpty()) return
        playlist = tracks
        shuffled = false; original = emptyList()
        ctl.shuffleModeEnabled = false
        ctl.setMediaItems(tracks.map { it.item() }, start.coerceIn(0, tracks.size - 1), startMs)
        ctl.prepare()
        if (autoplay) ctl.play()
        changed()
    }

    /** Play [tracks] in random order (the original order is kept so shuffle can be turned off again). */
    fun shufflePlay(tracks: List<Track>) {
        if (tracks.isEmpty()) return
        play(tracks.shuffled(), 0)
        shuffled = true; original = tracks
        changed()
    }

    /** Shuffle / unshuffle everything except the playing track, without interrupting it. */
    fun toggleShuffle() {
        val ctl = c ?: return
        val ci = ctl.currentMediaItemIndex
        val cur = playlist.getOrNull(ci)
        if (cur == null || ctl.mediaItemCount != playlist.size) { shuffled = !shuffled; changed(); return }
        if (!shuffled) {
            original = playlist
            rebuildAround(listOf(cur) + playlist.filterIndexed { i, _ -> i != ci }.shuffled(), 0)
            shuffled = true
        } else {
            val base = original.ifEmpty { playlist }
            val baseIds = base.map { it.id }.toHashSet()
            val list = base + playlist.filter { it.id !in baseIds }   // keep anything queued while shuffled
            val k = list.indexOfFirst { it.id == cur.id }.coerceAtLeast(0)
            rebuildAround(list, k)
            shuffled = false; original = emptyList()
        }
        changed()
    }

    /** Replace everything around the playing item so [list] becomes the queue with it at [k]; playback never stops. */
    private fun rebuildAround(list: List<Track>, k: Int) {
        val ctl = c ?: return
        val ci = ctl.currentMediaItemIndex
        if (ci + 1 < ctl.mediaItemCount) ctl.removeMediaItems(ci + 1, ctl.mediaItemCount)
        if (ci > 0) ctl.removeMediaItems(0, ci)
        if (k > 0) ctl.addMediaItems(0, list.subList(0, k).map { it.item() })
        if (k + 1 < list.size) ctl.addMediaItems(list.subList(k + 1, list.size).map { it.item() })
        playlist = list
    }

    /** Insert right after the playing track. */
    fun playNext(tracks: List<Track>) {
        val ctl = c ?: return
        if (tracks.isEmpty()) return
        if (ctl.mediaItemCount == 0 || ctl.mediaItemCount != playlist.size) { play(tracks, 0); return }
        val at = (ctl.currentMediaItemIndex + 1).coerceIn(0, playlist.size)
        ctl.addMediaItems(at, tracks.map { it.item() })
        playlist = playlist.toMutableList().apply { addAll(at, tracks) }
        changed()
    }

    fun move(from: Int, to: Int) {
        val ctl = c ?: return
        if (from == to || from !in playlist.indices || to !in playlist.indices) return
        ctl.moveMediaItem(from, to)
        playlist = playlist.toMutableList().apply { add(to, removeAt(from)) }
        changed()
    }

    fun removeAt(i: Int) {
        val ctl = c ?: return
        if (i !in playlist.indices || ctl.mediaItemCount != playlist.size) return
        ctl.removeMediaItem(i)
        playlist = playlist.toMutableList().apply { removeAt(i) }
        changed()
    }

    /** Drop everything after the playing track. */
    fun clearUpNext() {
        val ctl = c ?: return
        val ci = ctl.currentMediaItemIndex
        if (ci < 0 || ci + 1 >= ctl.mediaItemCount) return
        ctl.removeMediaItems(ci + 1, ctl.mediaItemCount)
        playlist = playlist.take(ci + 1)
        changed()
    }

    fun togglePlay() {
        val ctl = c ?: return
        when {
            ctl.mediaItemCount == 0 -> if (library.isNotEmpty()) shufflePlay(library)
            ctl.isPlaying -> ctl.pause()
            else -> {
                if (ctl.playbackState == androidx.media3.common.Player.STATE_IDLE) ctl.prepare()
                if (ctl.playbackState == androidx.media3.common.Player.STATE_ENDED) ctl.seekTo(0, 0)
                ctl.play()
            }
        }
    }

    fun cycleRepeat() {
        val ctl = c ?: return
        ctl.repeatMode = when (ctl.repeatMode) {
            androidx.media3.common.Player.REPEAT_MODE_OFF -> androidx.media3.common.Player.REPEAT_MODE_ALL
            androidx.media3.common.Player.REPEAT_MODE_ALL -> androidx.media3.common.Player.REPEAT_MODE_ONE
            else -> androidx.media3.common.Player.REPEAT_MODE_OFF
        }
        changed()
    }

    /** Append to the end of the queue (or start a paused queue if nothing is loaded). */
    fun enqueue(tracks: List<Track>) {
        val ctl = c ?: return
        if (tracks.isEmpty()) return
        if (ctl.mediaItemCount == 0 || ctl.mediaItemCount != playlist.size) { play(tracks, 0, autoplay = false); return }
        ctl.addMediaItems(tracks.map { it.item() })
        playlist = playlist + tracks
        changed()
    }

    fun playIndex(i: Int) {
        val ctl = c ?: return
        if (i !in playlist.indices) return
        if (ctl.mediaItemCount != playlist.size) { play(playlist, i); return }
        ctl.seekTo(i, 0)
        if (ctl.playbackState == androidx.media3.common.Player.STATE_IDLE) ctl.prepare()
        ctl.play()
    }

    /** After (re)connecting: rebuild our view of the queue from the service. */
    fun syncFromController() {
        val ctl = c ?: return
        playlist = (0 until ctl.mediaItemCount).mapNotNull { byId[ctl.getMediaItemAt(it).mediaId] }
        changed()
    }

    /** kbps, kHz, channels for the playing track (format if known, else estimated from file size). */
    fun formatInfo(): Triple<Int, Int, Int> {
        val ctl = c ?: return Triple(0, 0, 0)
        var kbps = 0; var khz = 0; var ch = 0
        for (g in ctl.currentTracks.groups) {
            if (g.type != C.TRACK_TYPE_AUDIO || g.length == 0) continue
            val f = g.getTrackFormat(0)
            if (f.sampleRate > 0) khz = Math.round(f.sampleRate / 1000f)
            if (f.channelCount > 0) ch = f.channelCount
            val br = if (f.averageBitrate > 0) f.averageBitrate else f.bitrate
            if (br > 0) kbps = br / 1000
        }
        if (kbps == 0) current()?.let { t -> if (t.durationMs > 0) kbps = (t.size * 8 / t.durationMs).toInt() }
        return Triple(kbps, khz, ch)
    }
}
