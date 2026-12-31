package net.derekmacdonald.whipsmart

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors

data class Playlist(val id: String, var name: String, val ids: MutableList<Long>, val created: Long)

/** Smart playlists, computed from the library + play stats. */
enum class Smart(val id: String, val title: String) {
    FAVS("smart:favs", "Favourites"), MOST("smart:most", "Most played"), RECENT("smart:recent", "Recently played"),
    ADDED("smart:added", "Recently added"), NEVER("smart:never", "Never played"),
}

/**
 * Favourites, play counts and playlists, kept in one small JSON file in app storage.
 * Main-thread only; saves happen on a background thread.
 */
object Store {
    @Volatile private var file: File? = null
    private val io = Executors.newSingleThreadExecutor()
    private val favs = LinkedHashMap<Long, Long>()        // id -> when favourited
    private val counts = HashMap<Long, Int>()
    private val last = HashMap<Long, Long>()
    private val listened = HashMap<Long, Long>()          // id -> ms listened (since v0.6)
    private val days = HashMap<String, Long>()            // yyyy-MM-dd -> ms listened
    private var savedAt = 0L
    private var dirty = false
    /** Called when a favourite changes, so the notification's heart can follow. */
    var onFavChange: (() -> Unit)? = null
    val playlists = ArrayList<Playlist>()
    var version by mutableIntStateOf(0); private set

    fun init(ctx: Context) {
        if (file != null) return
        val f = File(ctx.filesDir, "library.json")
        file = f
        runCatching {
            if (!f.exists()) return@runCatching
            val o = JSONObject(f.readText())
            o.optJSONObject("favs")?.let { j -> j.keys().forEach { k -> favs[k.toLong()] = j.getLong(k) } }
            o.optJSONObject("counts")?.let { j -> j.keys().forEach { k -> counts[k.toLong()] = j.getInt(k) } }
            o.optJSONObject("last")?.let { j -> j.keys().forEach { k -> last[k.toLong()] = j.getLong(k) } }
            o.optJSONObject("listened")?.let { j -> j.keys().forEach { k -> listened[k.toLong()] = j.getLong(k) } }
            o.optJSONObject("days")?.let { j -> j.keys().forEach { k -> days[k] = j.getLong(k) } }
            o.optJSONArray("playlists")?.let { a ->
                for (i in 0 until a.length()) {
                    val p = a.getJSONObject(i)
                    val ids = p.getJSONArray("ids")
                    playlists += Playlist(p.getString("id"), p.getString("name"), MutableList(ids.length()) { ids.getLong(it) }, p.optLong("created"))
                }
            }
        }
        version++
    }

    private fun changed() {
        version++
        save()
    }

    private fun save() {
        dirty = false; savedAt = System.currentTimeMillis()
        val f = file ?: return
        val o = JSONObject()
        o.put("favs", JSONObject().also { j -> favs.forEach { (k, v) -> j.put(k.toString(), v) } })
        o.put("counts", JSONObject().also { j -> counts.forEach { (k, v) -> j.put(k.toString(), v) } })
        o.put("last", JSONObject().also { j -> last.forEach { (k, v) -> j.put(k.toString(), v) } })
        o.put("listened", JSONObject().also { j -> listened.forEach { (k, v) -> j.put(k.toString(), v) } })
        o.put("days", JSONObject().also { j -> days.forEach { (k, v) -> j.put(k, v) } })
        o.put("playlists", JSONArray().also { a ->
            playlists.forEach { p -> a.put(JSONObject().put("id", p.id).put("name", p.name).put("created", p.created).put("ids", JSONArray(p.ids))) }
        })
        val text = o.toString()
        io.execute { runCatching { val tmp = File(f.path + ".tmp"); tmp.writeText(text); tmp.renameTo(f) } }
    }

    // ---------------------------------------------------------------- favourites + stats
    fun isFav(id: Long) = favs.containsKey(id)
    fun toggleFav(id: Long): Boolean {
        val now = if (favs.remove(id) == null) { favs[id] = System.currentTimeMillis(); true } else false
        changed(); onFavChange?.invoke(); return now
    }
    fun setFav(ids: List<Long>, on: Boolean) { ids.forEach { if (on) favs.putIfAbsent(it, System.currentTimeMillis()) else favs.remove(it) }; changed(); onFavChange?.invoke() }
    fun plays(id: Long) = counts[id] ?: 0

    fun countPlay(id: Long) {
        counts[id] = (counts[id] ?: 0) + 1
        last[id] = System.currentTimeMillis()
        changed()
    }

    // ---------------------------------------------------------------- listening time
    private val dayFmt = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
    fun dayKey(t: Long): String = dayFmt.format(java.util.Date(t))

    /** Credits [ms] of listening to [id]. Saved at most every 30 s (and on [flush]). */
    fun addListen(id: Long, ms: Long) {
        if (ms <= 0) return
        listened[id] = (listened[id] ?: 0L) + ms
        val k = dayKey(System.currentTimeMillis())
        days[k] = (days[k] ?: 0L) + ms
        dirty = true
        if (System.currentTimeMillis() - savedAt > 30_000) { version++; save() }
    }
    /** Stops all saving and waits for pending writes (used by restore, before the app restarts). */
    fun detach() { file = null; io.submit {}.get() }

    fun flush() { if (dirty) { version++; save() } }

    fun listenedMs(id: Long) = listened[id] ?: 0L
    fun dayMs(key: String) = days[key] ?: 0L
    val totalListenedMs get() = listened.values.sum()
    val totalPlays get() = counts.values.sum()
    fun topPlayed(lib: LibIndex, n: Int): List<Pair<Track, Int>> {
        val byId = lib.tracks.associateBy { it.id }
        return counts.entries.filter { it.value > 0 }.sortedByDescending { it.value }.mapNotNull { e -> byId[e.key]?.let { it to e.value } }.take(n)
    }
    /** Artists ranked by plays (time listened breaks ties). */
    fun topArtists(lib: LibIndex, n: Int): List<Triple<String, Int, Long>> {
        val agg = HashMap<String, Pair<Int, Long>>()
        for (t in lib.tracks) {
            val p = counts[t.id] ?: 0; val ms = listened[t.id] ?: 0L
            if (p == 0 && ms == 0L) continue
            val a = t.mainArtist().ifEmpty { "Unknown artist" }
            val cur = agg[a] ?: (0 to 0L)
            agg[a] = (cur.first + p) to (cur.second + ms)
        }
        return agg.entries.sortedWith(compareByDescending<Map.Entry<String, Pair<Int, Long>>> { it.value.first }.thenByDescending { it.value.second })
            .take(n).map { Triple(it.key, it.value.first, it.value.second) }
    }

    fun smart(s: Smart, lib: LibIndex): List<Track> {
        val byId = lib.tracks.associateBy { it.id }
        return when (s) {
            Smart.FAVS -> favs.entries.sortedByDescending { it.value }.mapNotNull { byId[it.key] }
            Smart.MOST -> counts.entries.filter { it.value > 0 }.sortedByDescending { it.value }.mapNotNull { byId[it.key] }.take(100)
            Smart.RECENT -> last.entries.sortedByDescending { it.value }.mapNotNull { byId[it.key] }.take(100)
            Smart.ADDED -> lib.tracks.sortedByDescending { it.added }.take(100)
            Smart.NEVER -> lib.songs.filter { (counts[it.id] ?: 0) == 0 }
        }
    }

    // ---------------------------------------------------------------- playlists
    fun playlist(id: String) = playlists.firstOrNull { it.id == id }

    fun create(name: String, ids: List<Long>): Playlist {
        val p = Playlist(UUID.randomUUID().toString(), name.trim().ifEmpty { "Playlist ${playlists.size + 1}" }, ids.toMutableList(), System.currentTimeMillis())
        playlists += p; changed(); return p
    }
    fun add(id: String, ids: List<Long>) { playlist(id)?.ids?.addAll(ids); changed() }
    fun removeAt(id: String, index: Int) { playlist(id)?.ids?.let { if (index in it.indices) it.removeAt(index) }; changed() }
    fun move(id: String, from: Int, to: Int) { playlist(id)?.ids?.let { if (from in it.indices && to in it.indices) it.add(to, it.removeAt(from)) }; changed() }
    fun rename(id: String, name: String) { playlist(id)?.name = name.trim().ifEmpty { "Untitled" }; changed() }
    fun delete(id: String) { playlists.removeAll { it.id == id }; changed() }

    fun tracksOf(p: Playlist, lib: LibIndex): List<Track> { val byId = lib.tracks.associateBy { it.id }; return p.ids.mapNotNull { byId[it] } }
}
