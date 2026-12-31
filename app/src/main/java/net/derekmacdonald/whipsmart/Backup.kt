package net.derekmacdonald.whipsmart

import android.content.Context
import android.content.Intent
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Backup and restore of favourites, playlists, play stats and settings to one JSON file.
 *
 * MediaStore song IDs change after a reinstall, a rescan or on a new phone, so every ID in the backup carries a
 * key made from the song itself (folder + title + length, and title + artist + length as a fallback). Restore maps
 * those keys back onto the songs in the current library; songs that aren't there are dropped.
 */
object Backup {
    private const val FORMAT = 1
    /** Per-session or per-device state that shouldn't travel. */
    private val SKIP = setOf("queue", "index", "pos", "shuffled", "original", "repeat", "volume", "wTitle", "wArtist", "wId", "recentAlbums", "skin")

    private fun keyA(t: Track) = "${t.folder}|${t.title}|${t.durationMs / 1000}"
    private fun keyB(t: Track) = "${t.title}|${t.artist}|${t.durationMs / 1000}"

    fun export(ctx: Context, out: Uri): Int {
        Store.flush()
        Thread.sleep(150) // let the store's background write land
        val lib = File(ctx.filesDir, "library.json").takeIf { it.exists() }?.readText()?.let { JSONObject(it) } ?: JSONObject()
        val byId = NowState.lib.tracks.associateBy { it.id }
        val ids = HashSet<Long>()
        listOf("favs", "counts", "last", "listened").forEach { k -> lib.optJSONObject(k)?.keys()?.forEach { ids += it.toLong() } }
        lib.optJSONArray("playlists")?.let { a -> for (i in 0 until a.length()) a.getJSONObject(i).getJSONArray("ids").let { j -> for (x in 0 until j.length()) ids += j.getLong(x) } }
        val keys = JSONObject()
        ids.forEach { id -> byId[id]?.let { keys.put(id.toString(), JSONArray().put(keyA(it)).put(keyB(it))) } }

        val prefs = JSONObject()
        ctx.getSharedPreferences("whipsmart", Context.MODE_PRIVATE).all.forEach { (k, v) ->
            if (k in SKIP || v == null) return@forEach
            prefs.put(k, JSONObject().put("t", when (v) {
                is Boolean -> "b"; is Int -> "i"; is Long -> "l"; is Float -> "f"; is Set<*> -> "set"; else -> "s"
            }).put("v", if (v is Set<*>) JSONArray(v.toList()) else v))
        }
        val o = JSONObject().put("app", "Whipsmart").put("format", FORMAT).put("exported", System.currentTimeMillis())
            .put("library", lib).put("keys", keys).put("prefs", prefs)
        ctx.contentResolver.openOutputStream(out, "wt")!!.use { it.write(o.toString(1).toByteArray()) }
        return lib.optJSONObject("favs")?.length() ?: 0
    }

    data class Result(val matched: Int, val missing: Int, val playlists: Int)

    /** Reads the backup, rewrites library.json + settings. The app must restart afterwards (see [restart]). */
    fun restore(ctx: Context, src: Uri): Result {
        val o = JSONObject(ctx.contentResolver.openInputStream(src)!!.use { it.readBytes().decodeToString() })
        require(o.optString("app") == "Whipsmart") { "That isn't a Whipsmart backup" }
        require(o.optInt("format") <= FORMAT) { "That backup is from a newer version of Whipsmart" }
        val lib = o.getJSONObject("library")
        val keys = o.optJSONObject("keys") ?: JSONObject()

        val tracks = NowState.lib.tracks
        val byA = tracks.groupBy { keyA(it) }
        val byB = tracks.groupBy { keyB(it) }
        val map = HashMap<Long, Long>()
        var missing = 0
        keys.keys().forEach { old ->
            val k = keys.getJSONArray(old)
            val hit = byA[k.getString(0)]?.firstOrNull() ?: byB[k.getString(1)]?.singleOrNull()
            if (hit != null) map[old.toLong()] = hit.id else missing++
        }
        fun remapObj(name: String) {
            val src0 = lib.optJSONObject(name) ?: return
            val dst = JSONObject()
            src0.keys().forEach { k -> map[k.toLong()]?.let { dst.put(it.toString(), src0.get(k)) } }
            lib.put(name, dst)
        }
        listOf("favs", "counts", "last", "listened").forEach { remapObj(it) }
        var lists = 0
        lib.optJSONArray("playlists")?.let { a ->
            for (i in 0 until a.length()) {
                val p = a.getJSONObject(i)
                val j = p.getJSONArray("ids")
                p.put("ids", JSONArray((0 until j.length()).mapNotNull { map[j.getLong(it)] }))
                lists++
            }
        }

        // settings first, then the library file; Store is switched off so nothing in memory overwrites it
        val e = ctx.getSharedPreferences("whipsmart", Context.MODE_PRIVATE).edit()
        o.optJSONObject("prefs")?.let { p ->
            p.keys().forEach { k ->
                if (k in SKIP) return@forEach
                val x = p.getJSONObject(k)
                when (x.getString("t")) {
                    "b" -> e.putBoolean(k, x.getBoolean("v"))
                    "i" -> e.putInt(k, x.getInt("v"))
                    "l" -> e.putLong(k, x.getLong("v"))
                    "f" -> e.putFloat(k, x.getDouble("v").toFloat())
                    "set" -> e.putStringSet(k, x.getJSONArray("v").let { a -> (0 until a.length()).map { a.getString(it) }.toSet() })
                    else -> e.putString(k, x.getString("v"))
                }
            }
        }
        e.commit()
        Store.detach()
        File(ctx.filesDir, "library.json").writeText(lib.toString())
        return Result(map.size, missing, lists)
    }

    /** Relaunches the app in a fresh process so every setting is re-read. */
    fun restart(ctx: Context) {
        val i = ctx.packageManager.getLaunchIntentForPackage(ctx.packageName)!!
        ctx.startActivity(Intent.makeRestartActivityTask(i.component))
        Runtime.getRuntime().exit(0)
    }
}
