@file:Suppress("UnsafeOptInUsageError")

package net.derekmacdonald.whipsmart

import android.app.PendingIntent
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.Tracks
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import android.os.Bundle
import androidx.media3.session.CommandButton
import androidx.media3.session.LibraryResult
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Owns the player so music keeps going with the screen off; Media3 supplies the notification + lock-screen controls.
 * Also: EQ + levelling in the audio chain, crossfade, play counting, the widget, "resume" after a restart,
 * and a browse tree for Android Auto.
 */
class PlaybackService : MediaLibraryService() {
    companion object {
        /** The service's current player (same process), for things a controller can't do, like pause-at-end-of-track.
         *  Changes at every crossfade. */
        var player: ExoPlayer? = null
    }

    private var session: MediaLibrarySession? = null
    private val prefs by lazy { getSharedPreferences("whipsmart", MODE_PRIVATE) }
    private val exec = MoreExecutors.listeningDecorator(Executors.newSingleThreadExecutor())
    private val h = Handler(Looper.getMainLooper())
    private val attrs = AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build()

    private val chains = HashMap<ExoPlayer, Chain>()

    /** Every player is a full player; [focus] is off while one is still the "next song" of a crossfade. */
    private fun buildPlayer(focus: Boolean): ExoPlayer {
        val chain = Chain()
        val renderers = object : DefaultRenderersFactory(this) {
            override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink =
                DefaultAudioSink.Builder(context)
                    .setAudioProcessors(arrayOf(EqProcessor(), LevelProcessor(chain), TapProcessor(chain)))
                    .build()
        }
        return ExoPlayer.Builder(this, renderers)
            .setAudioAttributes(attrs, /* handleAudioFocus = */ focus)
            .setHandleAudioBecomingNoisy(true)   // pause when headphones are unplugged
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()
            .also { chains[it] = chain; it.setPlaybackSpeed(prefs.getFloat("speed", 1f)) }
    }

    /** Headphones just connected: give Bluetooth a moment to take over the audio, then play. */
    private fun autoResume() {
        h.postDelayed({
            val p = player ?: return@postDelayed
            if (p.isPlaying || p.mediaItemCount == 0) return@postDelayed
            if (p.playbackState == Player.STATE_IDLE) p.prepare()
            if (p.playbackState == Player.STATE_ENDED) p.seekTo(p.currentMediaItemIndex, 0)
            p.play()
        }, 1500)
    }

    private fun dispose(p: ExoPlayer?) { if (p != null) { chains.remove(p); p.release() } }

    private val listener = object : Player.Listener {
        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM) SleepTimer.fired()
        }

        /** A song "counts" when it played to the end, or you listened to at least 30 s before moving on. */
        override fun onPositionDiscontinuity(old: Player.PositionInfo, new: Player.PositionInfo, reason: Int) {
            if (old.mediaItemIndex != new.mediaItemIndex) {
                // whatever was heard since the last tick belongs to the song that just ended
                val id = old.mediaItem?.mediaId?.toLongOrNull()
                if (id != null && heardAt != 0L) { Store.addListen(id, (SystemClock.uptimeMillis() - heardAt).coerceAtMost(5_000)); heardAt = SystemClock.uptimeMillis() }
            }
            if (reason == Player.DISCONTINUITY_REASON_SEEK) { endFade(); dropNext() }
            val id = old.mediaItem?.mediaId?.toLongOrNull() ?: return
            val auto = reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION
            if (!auto && old.mediaItemIndex == new.mediaItemIndex) return
            if (auto || old.positionMs >= 30_000) Store.countPlay(id)
        }

        override fun onTimelineChanged(timeline: Timeline, reason: Int) {
            if (reason == Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED) dropNext()   // queue edited: re-warm with the new order
        }

        override fun onPlaybackParametersChanged(pp: androidx.media3.common.PlaybackParameters) {
            prefs.edit().putFloat("speed", pp.speed).apply()
            next?.playbackParameters = pp
        }

        override fun onTracksChanged(tracks: Tracks) { Fx.trackGainDb = Fx.readReplayGain(tracks) }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (isPlaying) heardAt = SystemClock.uptimeMillis() else { creditListen(player); heardAt = 0L; Store.flush() }
            if (!isPlaying && player?.playWhenReady == false) { endFade(); dropNext() }   // paused by the user
            h.removeCallbacks(tick); if (isPlaying) h.post(tick)
        }

        override fun onEvents(p: Player, events: Player.Events) {
            if (events.containsAny(Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_REPEAT_MODE_CHANGED)) refreshButtons()
            if (events.containsAny(Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_IS_PLAYING_CHANGED, Player.EVENT_MEDIA_METADATA_CHANGED, Player.EVENT_TIMELINE_CHANGED)) {
                Widget.push(this@PlaybackService)
                if (p.mediaItemCount > 0) prefs.edit().putInt("index", p.currentMediaItemIndex).putLong("pos", p.currentPosition).apply()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        Crash.install(this)
        Store.init(this)
        Eq.load(prefs)
        Fx.load(prefs)
        Options.load(this)
        Outputs.attach(this)
        Outputs.onChange = { old, new -> with(Outputs) { if (Options.autoPlay && new.isHeadphones && !old.isHeadphones) autoResume() } }
        val player = buildPlayer(focus = true)
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        player.addListener(listener)
        PlaybackService.player = player
        session = MediaLibrarySession.Builder(this, player, LibraryCallback()).setSessionActivity(open).build()
        Store.onFavChange = { refreshButtons() }
        refreshButtons()
        Widget.push(this)
    }

    // =========================================================================================== notification buttons
    // Heart + repeat next to prev/play/next on the notification, lock screen, Auto and watch.

    private val favCmd = SessionCommand("whip.fav", Bundle.EMPTY)
    private val repCmd = SessionCommand("whip.rep", Bundle.EMPTY)

    private fun buttons(): List<CommandButton> {
        val p = player
        val id = p?.currentMediaItem?.mediaId?.toLongOrNull()
        val fav = id != null && Store.isFav(id)
        val rep = p?.repeatMode ?: Player.REPEAT_MODE_OFF
        return listOf(
            CommandButton.Builder(if (fav) CommandButton.ICON_HEART_FILLED else CommandButton.ICON_HEART_UNFILLED)
                .setDisplayName(if (fav) "Remove from favourites" else "Add to favourites").setSessionCommand(favCmd).build(),
            CommandButton.Builder(
                when (rep) { Player.REPEAT_MODE_ONE -> CommandButton.ICON_REPEAT_ONE; Player.REPEAT_MODE_ALL -> CommandButton.ICON_REPEAT_ALL; else -> CommandButton.ICON_REPEAT_OFF },
            ).setDisplayName(when (rep) { Player.REPEAT_MODE_ONE -> "Repeat one"; Player.REPEAT_MODE_ALL -> "Repeat all"; else -> "Repeat off" }).setSessionCommand(repCmd).build(),
        )
    }

    private fun refreshButtons() { session?.setMediaButtonPreferences(buttons()) }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        val p = session?.player
        if (p == null || !p.playWhenReady || p.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        creditListen(player); Store.flush()
        Store.onFavChange = null
        Outputs.onChange = null
        h.removeCallbacksAndMessages(null)
        endFade(); dropNext()
        SleepTimer.cancel()
        val p = PlaybackService.player
        PlaybackService.player = null
        session?.release()
        dispose(p)
        session = null
        Widget.push(this)
        super.onDestroy()
    }

    // =========================================================================================== crossfade
    // A couple of seconds before the end, a second player is loaded with the same queue, parked on the next
    // song and paused. When the fade starts it begins playing and *becomes* the session's player; the old
    // player simply keeps playing its own song out, fading, and is thrown away. Nothing is ever re-synced,
    // so neither song can jump.

    private var next: ExoPlayer? = null
    private var outgoing: ExoPlayer? = null
    private var fading = false
    private var fadeAt = 0L
    private var fadeLen = 1L
    private var baseVol = 1f

    private var heardAt = 0L

    /** Credits time actually spent playing to the current song (for stats). */
    private fun creditListen(p: Player?) {
        val now = SystemClock.uptimeMillis()
        val last = heardAt
        heardAt = if (p?.isPlaying == true) now else 0L
        if (last == 0L || p == null) return
        val id = p.currentMediaItem?.mediaId?.toLongOrNull() ?: return
        Store.addListen(id, (now - last).coerceAtMost(5_000))
    }

    private val tick = object : Runnable {
        override fun run() {
            val p = player ?: return
            creditListen(p)
            if (fading) stepFade(p) else maybeStartFade(p)
            if (p.isPlaying || fading) h.postDelayed(this, if (fading) 33 else 200)
        }
    }

    private fun maybeStartFade(p: ExoPlayer) {
        val xf = Fx.crossfadeMs
        if (xf <= 0 || !p.isPlaying || p.repeatMode == Player.REPEAT_MODE_ONE || !p.hasNextMediaItem() || p.pauseAtEndOfMediaItems) return dropNext()
        val dur = p.duration
        if (dur == C.TIME_UNSET || dur < xf * 2) return dropNext()
        val left = dur - p.currentPosition
        if (left > xf + 3000) return dropNext()   // seeked back, or not there yet
        val n = next
        if (n == null) {
            if (left < 1500) return   // too late to warm a player; this one just ends normally
            val items = (0 until p.mediaItemCount).map { p.getMediaItemAt(it) }
            next = buildPlayer(focus = false).apply {
                volume = 0f
                repeatMode = p.repeatMode
                setMediaItems(items, p.nextMediaItemIndex, 0)
                prepare()
            }
            return
        }
        if (left > xf) return
        if (n.playbackState != Player.STATE_READY) { if (left < 400) dropNext(); return }
        // the queue may have been edited since we warmed up; only go if it's still the right song
        if (n.mediaItemCount != p.mediaItemCount || n.currentMediaItem?.mediaId != p.getMediaItemAt(p.nextMediaItemIndex).mediaId) return dropNext()
        startFade(p, n, left)
    }

    private fun startFade(old: ExoPlayer, n: ExoPlayer, left: Long) {
        next = null
        baseVol = old.volume
        chains[old]?.let { it.freezeDb = if (Fx.leveling) Fx.appliedDb else null; it.report = false; it.tap = false }
        old.removeListener(listener)
        old.pauseAtEndOfMediaItems = true          // finish this song, then stop (never roll on to the next)
        old.currentMediaItem?.mediaId?.toLongOrNull()?.let { Store.countPlay(it) }
        n.repeatMode = old.repeatMode
        n.addListener(listener)
        n.play()
        PlaybackService.player = n
        session?.player = n
        outgoing = old
        refreshButtons()
        fading = true
        fadeAt = SystemClock.uptimeMillis()
        fadeLen = (left / old.playbackParameters.speed).toLong().coerceAtLeast(400)   // real time, not song time
        Widget.push(this)
    }

    private fun stepFade(p: ExoPlayer) {
        val o = outgoing ?: return endFade()
        val t = ((SystemClock.uptimeMillis() - fadeAt) / fadeLen.toFloat()).coerceIn(0f, 1f)
        o.volume = baseVol * cos(t * PI / 2).toFloat()
        p.volume = baseVol * sin(t * PI / 2).toFloat()
        if (t >= 1f || o.playbackState == Player.STATE_ENDED) endFade()
    }

    /** Drops the old player and gives the new one full rights (audio focus) and full volume. */
    private fun endFade() {
        if (!fading) return
        fading = false
        dispose(outgoing); outgoing = null
        player?.let { it.volume = baseVol; it.setAudioAttributes(attrs, true) }
    }

    private fun dropNext() { dispose(next); next = null }

    // =========================================================================================== library tree (Android Auto)

    private var libCache: LibIndex? = null
    private var libAt = 0L

    private fun lib(): LibIndex {
        val now = SystemClock.uptimeMillis()
        val l = libCache
        if (l != null && now - libAt < 60_000) return l
        return LibIndex(Library.load(this)).also { libCache = it; libAt = now }
    }

    private fun artUri(albumId: Long): Uri = ContentUris.withAppendedId(Uri.parse("content://media/external/audio/albumart"), albumId)

    private fun folder(id: String, title: String, sub: String? = null, art: Uri? = null, type: Int = MediaMetadata.MEDIA_TYPE_FOLDER_MIXED, playable: Boolean = false) =
        MediaItem.Builder().setMediaId(id).setMediaMetadata(
            MediaMetadata.Builder().setTitle(title).setSubtitle(sub).setArtworkUri(art)
                .setIsBrowsable(!playable || type != MediaMetadata.MEDIA_TYPE_MUSIC).setIsPlayable(playable).setMediaType(type).build(),
        ).build()

    private fun trackNode(t: Track, parent: String) = MediaItem.Builder().setMediaId("t|${t.id}|$parent").setMediaMetadata(
        MediaMetadata.Builder().setTitle(t.title).setArtist(t.artist).setAlbumTitle(t.album).setSubtitle(t.artist)
            .setArtworkUri(artUri(t.albumId)).setIsBrowsable(false).setIsPlayable(true).setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC).build(),
    ).build()

    private fun children(parent: String): List<MediaItem> {
        val l = lib()
        return when {
            parent == "root" -> listOf(
                folder("shuffle", "Shuffle all", "${l.tracks.size} songs", type = MediaMetadata.MEDIA_TYPE_PLAYLIST, playable = true),
                folder("recent", "Recently played", type = MediaMetadata.MEDIA_TYPE_FOLDER_ALBUMS),
                folder("playlists", "Playlists", type = MediaMetadata.MEDIA_TYPE_FOLDER_PLAYLISTS),
                folder("albums", "Albums", type = MediaMetadata.MEDIA_TYPE_FOLDER_ALBUMS),
                folder("artists", "Artists", type = MediaMetadata.MEDIA_TYPE_FOLDER_ARTISTS),
            )
            parent == "albums" -> l.albums.map { folder("album|${it.id}", it.title, it.artist, artUri(it.id), MediaMetadata.MEDIA_TYPE_ALBUM) }
            parent == "recent" -> prefs.getString("recentAlbums", "").orEmpty().split(',').mapNotNull { it.toLongOrNull()?.let { id -> l.albumById[id] } }
                .map { folder("album|${it.id}", it.title, it.artist, artUri(it.id), MediaMetadata.MEDIA_TYPE_ALBUM) }
            parent == "artists" -> l.artists.map { folder("artist|${it.name}", it.name, "${it.tracks.size} songs", it.albums.firstOrNull()?.let { a -> artUri(a.id) }, MediaMetadata.MEDIA_TYPE_ARTIST) }
            parent == "playlists" -> Smart.entries.map { folder("pl|${it.id}", it.title, type = MediaMetadata.MEDIA_TYPE_PLAYLIST) } +
                Store.playlists.toList().map { folder("pl|${it.id}", it.name, "${it.ids.size} songs", type = MediaMetadata.MEDIA_TYPE_PLAYLIST) }
            else -> tracksOf(parent).map { trackNode(it, parent) }
        }
    }

    private fun tracksOf(parent: String): List<Track> {
        val l = lib()
        val key = parent.substringAfter('|')
        return when (parent.substringBefore('|')) {
            "album" -> l.albumById[key.toLongOrNull()]?.tracks.orEmpty()
            "artist" -> l.artistByName[key]?.tracks.orEmpty()
            "pl" -> Smart.entries.firstOrNull { it.id == key }?.let { Store.smart(it, l) } ?: Store.playlist(key)?.let { Store.tracksOf(it, l) }.orEmpty()
            else -> emptyList()
        }
    }

    private fun search(q: String): List<Track> {
        val n = q.trim().lowercase()
        if (n.isEmpty()) return emptyList()
        val l = lib()
        l.artists.firstOrNull { it.name.lowercase() == n }?.let { return it.tracks }
        l.albums.firstOrNull { it.title.lowercase() == n }?.let { return it.tracks }
        return l.songs.filter { it.title.lowercase().contains(n) || it.artist.lowercase().contains(n) || it.album.lowercase().contains(n) }
    }

    /** Turns what a controller asked for into playable items: Auto sends tree ids, the app sends real tracks. */
    private fun expand(items: List<MediaItem>, start: Int, pos: Long): MediaSession.MediaItemsWithStartPosition {
        if (items.size == 1) {
            val it0 = items[0]
            val id = it0.mediaId
            val q = it0.requestMetadata.searchQuery
            when {
                id == "shuffle" -> return MediaSession.MediaItemsWithStartPosition(lib().tracks.shuffled().map { it.item() }, 0, 0)
                id.startsWith("t|") -> {
                    val parts = id.split('|', limit = 3)
                    val list = tracksOf(parts.getOrElse(2) { "" }).ifEmpty { listOfNotNull(lib().tracks.firstOrNull { it.id.toString() == parts[1] }) }
                    val i = list.indexOfFirst { it.id.toString() == parts[1] }.coerceAtLeast(0)
                    return MediaSession.MediaItemsWithStartPosition(list.map { it.item() }, i, 0)
                }
                id.startsWith("album|") || id.startsWith("artist|") || id.startsWith("pl|") ->
                    return MediaSession.MediaItemsWithStartPosition(tracksOf(id).map { it.item() }, 0, 0)
                q != null && it0.localConfiguration == null -> {
                    val r = search(q).ifEmpty { lib().tracks.shuffled() }
                    return MediaSession.MediaItemsWithStartPosition(r.map { it.item() }, 0, 0)
                }
            }
        }
        return MediaSession.MediaItemsWithStartPosition(items.map { resolve(it) }, start, pos)
    }

    private fun resolve(m: MediaItem): MediaItem {
        if (m.localConfiguration != null) return m
        val id = if (m.mediaId.startsWith("t|")) m.mediaId.split('|')[1] else m.mediaId
        return lib().tracks.firstOrNull { it.id.toString() == id }?.item() ?: m
    }

    private fun <T> bg(f: () -> T): ListenableFuture<T> = exec.submit(Callable { f() })

    private inner class LibraryCallback : MediaLibrarySession.Callback {
        override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
            val cmds = MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS.buildUpon().add(favCmd).add(repCmd).build()
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session).setAvailableSessionCommands(cmds).setMediaButtonPreferences(buttons()).build()
        }

        override fun onCustomCommand(session: MediaSession, controller: MediaSession.ControllerInfo, customCommand: SessionCommand, args: Bundle): ListenableFuture<SessionResult> {
            val p = player
            when (customCommand.customAction) {
                favCmd.customAction -> p?.currentMediaItem?.mediaId?.toLongOrNull()?.let { Store.toggleFav(it) }
                repCmd.customAction -> p?.let {
                    it.repeatMode = when (it.repeatMode) { Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL; Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE; else -> Player.REPEAT_MODE_OFF }
                }
            }
            refreshButtons()
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }

        override fun onGetLibraryRoot(session: MediaLibrarySession, browser: MediaSession.ControllerInfo, params: LibraryParams?): ListenableFuture<LibraryResult<MediaItem>> =
            Futures.immediateFuture(LibraryResult.ofItem(folder("root", "Whipsmart"), params))

        override fun onGetChildren(
            session: MediaLibrarySession, browser: MediaSession.ControllerInfo, parentId: String, page: Int, pageSize: Int, params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = bg {
            val all = children(parentId)
            val from = (page.toLong() * pageSize).coerceAtMost(all.size.toLong()).toInt()
            val to = (from.toLong() + pageSize).coerceAtMost(all.size.toLong()).toInt()
            LibraryResult.ofItemList(ImmutableList.copyOf(all.subList(from, to)), params)
        }

        override fun onGetItem(session: MediaLibrarySession, browser: MediaSession.ControllerInfo, mediaId: String): ListenableFuture<LibraryResult<MediaItem>> = bg {
            val r = resolve(MediaItem.Builder().setMediaId(mediaId).build())
            LibraryResult.ofItem(r, null)
        }

        override fun onSearch(session: MediaLibrarySession, browser: MediaSession.ControllerInfo, query: String, params: LibraryParams?): ListenableFuture<LibraryResult<Void>> {
            bg { session.notifySearchResultChanged(browser, query, search(query).size, params) }
            return Futures.immediateFuture(LibraryResult.ofVoid())
        }

        override fun onGetSearchResult(
            session: MediaLibrarySession, browser: MediaSession.ControllerInfo, query: String, page: Int, pageSize: Int, params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = bg {
            val all = search(query).take(200).map { trackNode(it, "search") }
            val from = (page * pageSize).coerceAtMost(all.size); val to = (from + pageSize).coerceAtMost(all.size)
            LibraryResult.ofItemList(ImmutableList.copyOf(all.subList(from, to)), params)
        }

        override fun onSetMediaItems(
            mediaSession: MediaSession, controller: MediaSession.ControllerInfo, mediaItems: MutableList<MediaItem>, startIndex: Int, startPositionMs: Long,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> =
            if (mediaItems.all { it.localConfiguration != null }) Futures.immediateFuture(MediaSession.MediaItemsWithStartPosition(mediaItems, startIndex, startPositionMs))
            else bg { expand(mediaItems, startIndex, startPositionMs) }

        override fun onAddMediaItems(mediaSession: MediaSession, controller: MediaSession.ControllerInfo, mediaItems: MutableList<MediaItem>): ListenableFuture<MutableList<MediaItem>> =
            if (mediaItems.all { it.localConfiguration != null }) Futures.immediateFuture(mediaItems)
            else bg { mediaItems.map { resolve(it) }.toMutableList() }

        // Bluetooth "play", the widget, or the system media card after a reboot: bring back the last queue
        override fun onPlaybackResumption(mediaSession: MediaSession, controller: MediaSession.ControllerInfo): ListenableFuture<MediaSession.MediaItemsWithStartPosition> = bg {
            val l = lib().tracks
            val byId = l.associateBy { it.id.toString() }
            var tracks = prefs.getString("queue", null)?.split(',')?.mapNotNull { byId[it] }.orEmpty()
            var index = prefs.getInt("index", 0)
            var pos = prefs.getLong("pos", 0)
            if (tracks.isEmpty()) { tracks = l.shuffled(); index = 0; pos = 0 }
            index = index.coerceIn(0, (tracks.size - 1).coerceAtLeast(0))
            MediaSession.MediaItemsWithStartPosition(tracks.map { it.item() }, index, pos)
        }
    }

}
