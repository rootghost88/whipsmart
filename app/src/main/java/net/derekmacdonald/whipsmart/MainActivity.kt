package net.derekmacdonald.whipsmart

import android.Manifest
import android.app.SearchManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture

/**
 * Hosts the Compose UI. Playback lives in [PlaybackService]; this connects a controller, keeps [NowState] in sync,
 * scans the library and restores the last queue.
 */
class MainActivity : ComponentActivity() {
    private var future: ListenableFuture<MediaController>? = null
    private var libraryLoaded = false
    /** A launcher-shortcut action waiting for the library + controller (SHUFFLE, FAVS, RESUME). */
    private var pending: String? = null
    private val prefs by lazy { getSharedPreferences("whipsmart", MODE_PRIVATE) }

    private val onChange: () -> Unit = { NowState.refresh() }
    private val playerListener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            if (events.contains(Player.EVENT_TIMELINE_CHANGED) && P.c?.mediaItemCount != P.playlist.size) P.syncFromController()
            if (events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION)) P.current()?.let { noteAlbum(it.albumId) }
            NowState.refresh()
            if (events.containsAny(Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_TIMELINE_CHANGED, Player.EVENT_IS_PLAYING_CHANGED)) saveState()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        Crash.install(this)
        About.check(this)
        Store.init(this)
        Eq.load(prefs)
        Outputs.attach(this)
        Fx.load(prefs)
        Ui.load(prefs)
        Skins.init(this, prefs)
        Options.load(this)
        Ui.rescan = { loadLibrary() }
        NowState.recentAlbums = prefs.getString("recentAlbums", "").orEmpty().split(',').mapNotNull { it.toLongOrNull() }
        Ui.requestPermission = { requestPermissions(arrayOf(Manifest.permission.READ_MEDIA_AUDIO, Manifest.permission.POST_NOTIFICATIONS), 1) }
        pending = shortcut(intent)
        setContent { WhipsmartApp() }
        val need = arrayOf(Manifest.permission.READ_MEDIA_AUDIO, Manifest.permission.POST_NOTIFICATIONS)
            .filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (need.isNotEmpty()) requestPermissions(need.toTypedArray(), 1) else loadLibrary()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        shortcut(intent)?.let { pending = it; runPending() }
    }

    private fun shortcut(i: Intent?): String? {
        val a = i?.action ?: return null
        if (a == MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH) return "SEARCH:" + i.getStringExtra(SearchManager.QUERY).orEmpty().trim()
        return a.takeIf { it.startsWith("net.derekmacdonald.whipsmart.") }?.substringAfterLast('.')
    }

    /** Best guess at what "play <q>" means: album, then artist, then a song, then genre, then any word match. */
    private fun searchPlay(q: String) {
        val lib = P.library
        if (q.isBlank()) { P.shufflePlay(lib); return }
        val n = q.lowercase()
        fun eq(s: String) = s.isNotBlank() && s.lowercase() == n
        lib.filter { eq(it.album) }.takeIf { it.isNotEmpty() }?.let { a ->
            P.play(a.sortedWith(compareBy({ it.trackNo }, { it.title })), 0); return }
        lib.filter { eq(it.artist) || eq(it.albumArtist) }.takeIf { it.isNotEmpty() }?.let { P.shufflePlay(it); return }
        lib.indexOfFirst { eq(it.title) || eq(it.label) }.takeIf { it >= 0 }?.let { P.play(listOf(lib[it]), 0); return }
        lib.filter { eq(it.genre) }.takeIf { it.isNotEmpty() }?.let { P.shufflePlay(it); return }
        val words = n.split(Regex("\\s+")).filter { it.length > 1 && it !in setOf("by", "the", "and", "song", "album", "music") }
        val hits = lib.filter { t -> val h = "${t.title} ${t.artist} ${t.album} ${t.genre}".lowercase(); words.isNotEmpty() && words.all { it in h } }
        if (hits.isEmpty()) { Ui.toast("Nothing matched \"$q\""); return }
        P.play(hits, 0)
    }

    private fun runPending() {
        val a = pending ?: return
        val c = P.c ?: return
        if (!libraryLoaded || P.library.isEmpty()) return
        pending = null
        when (a) {
            "SHUFFLE" -> P.shufflePlay(P.library)
            "FAVS" -> {
                val favs = Store.smart(Smart.FAVS, NowState.lib)
                if (favs.isEmpty()) { Ui.toast("No favourites yet. Tap the heart on a song you love"); return }
                P.play(favs, 0)
            }
            "RESUME" -> c.play()
            else -> if (a.startsWith("SEARCH:")) searchPlay(a.removePrefix("SEARCH:")) else return
        }
        Ui.openPlayer()
    }

    @Deprecated("platform callback")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        loadLibrary()
    }

    private fun loadLibrary() {
        val ok = checkSelfPermission(Manifest.permission.READ_MEDIA_AUDIO) == PackageManager.PERMISSION_GRANTED
        NowState.permission = ok
        if (!ok) return
        Thread {
            val lib = Library.load(this)
            val index = LibIndex(lib)
            runOnUiThread {
                val firstLoad = !libraryLoaded
                val wasAll = queueIsWholeLibrary()
                val oldIds = P.library.map { it.id }
                P.loadLibrary(lib); libraryLoaded = true
                NowState.lib = index
                NowState.libraryReady = true
                if (firstLoad) restoreIfReady()
                else if (wasAll && lib.map { it.id } != oldIds) requeueAll()   // music added/removed: keep "everything" in sync
                NowState.refresh()
            }
        }.start()
    }

    override fun onStart() {
        super.onStart()
        if (libraryLoaded) loadLibrary()   // rescan when coming back, so newly copied music shows up
        P.listeners.add(onChange)
        val f = MediaController.Builder(this, SessionToken(this, ComponentName(this, PlaybackService::class.java))).buildAsync()
        future = f
        f.addListener({
            val c = runCatching { f.get() }.getOrNull() ?: return@addListener
            P.c = c
            c.addListener(playerListener)
            restoreIfReady()
            NowState.refresh()
        }, mainExecutor)
    }

    override fun onStop() {
        saveState()
        prefs.edit().also { Ui.save(it) }.apply()
        P.listeners.remove(onChange)
        P.c?.removeListener(playerListener)
        future?.let { MediaController.releaseFuture(it) }
        P.c = null
        super.onStop()
    }

    private fun noteAlbum(id: Long) {
        val l = (listOf(id) + NowState.recentAlbums.filter { it != id }).take(20)
        if (l == NowState.recentAlbums) return
        NowState.recentAlbums = l
        prefs.edit().putString("recentAlbums", l.joinToString(",")).apply()
    }

    /** Once both the library and the controller are ready: adopt the service's queue, or restore the saved one. */
    private fun restoreIfReady() {
        val c = P.c ?: return
        if (!libraryLoaded) return
        if (c.mediaItemCount > 0) {
            P.syncFromController()
            if (P.original.isEmpty()) {
                P.shuffled = prefs.getBoolean("shuffled", false)
                P.original = idsToTracks(prefs.getString("original", null))
            }
            NowState.refresh()
            runPending()
            return
        }
        if (P.library.isEmpty()) return
        val ids = prefs.getString("queue", null)?.split(',')?.filter { it.isNotEmpty() }.orEmpty()
        var tracks = ids.mapNotNull { P.byId[it] }
        var index = prefs.getInt("index", 0)
        if (tracks.isEmpty()) { tracks = P.library; index = 0 }
        val samePos = tracks.getOrNull(index)?.id?.toString() == ids.getOrNull(prefs.getInt("index", 0))
        c.repeatMode = prefs.getInt("repeat", Player.REPEAT_MODE_OFF)
        c.volume = prefs.getFloat("volume", 1f)
        P.play(tracks, index, if (samePos) prefs.getLong("pos", 0) else 0L, autoplay = false)
        P.shuffled = prefs.getBoolean("shuffled", false)
        P.original = idsToTracks(prefs.getString("original", null))
        NowState.refresh()
        runPending()
    }

    private fun idsToTracks(s: String?) = s?.split(',')?.mapNotNull { P.byId[it] }.orEmpty()

    private fun queueIsWholeLibrary(): Boolean =
        P.playlist.isNotEmpty() && P.playlist.size == P.library.size && P.playlist.map { it.id }.toSet() == P.library.map { it.id }.toSet()

    /** Replace an "everything" queue with the freshly scanned library, keeping the current track and position. */
    private fun requeueAll() {
        val c = P.c ?: return
        if (P.library.isEmpty()) return
        val cur = P.current()
        val shuffled = P.shuffled
        val base = if (shuffled) P.library.shuffled() else P.library
        val i = cur?.let { t -> base.indexOfFirst { it.id == t.id } }?.takeIf { it >= 0 } ?: 0
        val pos = if (cur != null && base[i].id == cur.id) c.currentPosition else 0L
        P.play(base, i, pos, autoplay = c.isPlaying)
        if (shuffled) { P.shuffled = true; P.original = P.library }
    }

    private fun saveState() {
        val c = P.c ?: return
        if (c.mediaItemCount == 0) return
        prefs.edit()
            .putString("queue", P.playlist.joinToString(",") { it.id.toString() })
            .putInt("index", c.currentMediaItemIndex)
            .putLong("pos", c.currentPosition)
            .putBoolean("shuffled", P.shuffled)
            .putString("original", if (P.shuffled) P.original.joinToString(",") { it.id.toString() } else "")
            .putInt("repeat", c.repeatMode)
            .putFloat("volume", c.volume)
            .apply()
    }
}
