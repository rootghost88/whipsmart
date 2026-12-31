package net.derekmacdonald.whipsmart

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import java.io.DataInputStream
import java.io.InputStream
import java.nio.charset.Charset

data class LyricLine(val ms: Long, val text: String)

/** Lyrics from the file itself. [synced] = has LRC timestamps. */
class Lyrics(val lines: List<LyricLine>, val synced: Boolean)

/** Reads embedded lyrics: ID3v2 USLT (MP3) and Vorbis LYRICS / UNSYNCEDLYRICS (FLAC). */
object LyricsRepo {
    private val cache = HashMap<Long, Lyrics?>()
    /** Bumped when lyrics arrive from the internet, so the UI reloads. */
    var version by androidx.compose.runtime.mutableIntStateOf(0)

    /** Drop cached lyrics so edited files are re-read. */
    fun forget() { synchronized(cache) { cache.clear() }; version++ }

    private fun dir(ctx: Context) = java.io.File(ctx.filesDir, "lyrics").apply { mkdirs() }

    /** Per-song timing nudge in ms (positive = lines show earlier). Compose-observable. */
    val offsets = androidx.compose.runtime.mutableStateMapOf<Long, Long>()
    private var offsetsLoaded = false

    @Synchronized private fun loadOffsets(ctx: Context) {
        if (offsetsLoaded) return
        offsetsLoaded = true
        runCatching {
            val o = org.json.JSONObject(java.io.File(dir(ctx), "offsets.json").readText())
            val m = HashMap<Long, Long>(); o.keys().forEach { k -> m[k.toLong()] = o.getLong(k) }
            android.os.Handler(android.os.Looper.getMainLooper()).post { offsets.putAll(m) }
        }
    }

    fun setOffset(ctx: Context, id: Long, ms: Long) {
        val v = ms.coerceIn(-10_000, 10_000)
        if (v == 0L) offsets.remove(id) else offsets[id] = v
        val text = org.json.JSONObject(offsets.mapKeys { it.key.toString() } as Map<*, *>).toString()
        java.io.File(dir(ctx), "offsets.json").writeText(text)
    }

    fun hasUser(ctx: Context, id: Long) = java.io.File(dir(ctx), "$id.user.lrc").exists()

    /** Back to the file's own (or LRCLIB's) lyrics. */
    fun clearUser(ctx: Context, id: Long) {
        java.io.File(dir(ctx), "$id.user.lrc").delete()
        synchronized(cache) { cache.remove(id) }
        version++
    }

    /** Lyrics you picked yourself (.lrc or .txt); they win over the file's own and LRCLIB's. Blocking. */
    fun setUser(ctx: Context, t: Track, uri: android.net.Uri): Boolean {
        val bytes = ctx.contentResolver.openInputStream(uri)!!.use { it.readBytes() }
        if (bytes.size > 512 * 1024) return false
        val text = bytes.decodeToString().removePrefix("\uFEFF")
        val l = parse(text) ?: return false
        java.io.File(dir(ctx), "${t.id}.user.lrc").writeText(text)
        synchronized(cache) { cache[t.id] = l }
        android.os.Handler(android.os.Looper.getMainLooper()).post { version++ }
        return true
    }

    /** Lyrics fetched earlier from LRCLIB, if any (a ".none" marker means "looked, nothing there"). */
    private fun saved(ctx: Context, id: Long): Lyrics? = java.io.File(dir(ctx), "$id.lrc").takeIf { it.exists() }?.readText()?.let { parse(it) }
    fun lookedOnline(ctx: Context, id: Long) = java.io.File(dir(ctx), "$id.lrc").exists() || java.io.File(dir(ctx), "$id.none").exists()

    /**
     * Asks LRCLIB (free, open lyrics database) for this song. Sends title, artist, album and length only.
     * Blocking: call off the main thread. Returns null if nothing was found.
     */
    fun fetchOnline(ctx: Context, t: Track): Lyrics? {
        fun get(url: String): String? = runCatching {
            val c = java.net.URL(url).openConnection() as java.net.HttpURLConnection
            c.connectTimeout = 8000; c.readTimeout = 10000
            c.setRequestProperty("User-Agent", "Whipsmart/1.0 (Android music player)")
            try { if (c.responseCode == 200) c.inputStream.bufferedReader().readText() else null } finally { c.disconnect() }
        }.getOrNull()
        fun enc(s: String) = java.net.URLEncoder.encode(s, "UTF-8")
        fun pick(o: org.json.JSONObject): String? = when {
            o.optBoolean("instrumental") -> "[instrumental]\n♪ Instrumental ♪"
            o.optString("syncedLyrics").isNotBlank() && o.optString("syncedLyrics") != "null" -> o.getString("syncedLyrics")
            o.optString("plainLyrics").isNotBlank() && o.optString("plainLyrics") != "null" -> o.getString("plainLyrics")
            else -> null
        }
        val artist = t.artist.ifBlank { t.albumArtist }
        val secs = t.durationMs / 1000
        var text = get("https://lrclib.net/api/get?track_name=${enc(t.title)}&artist_name=${enc(artist)}&album_name=${enc(t.album)}&duration=$secs")
            ?.let { runCatching { pick(org.json.JSONObject(it)) }.getOrNull() }
        if (text == null) {
            // looser search; prefer a result of about the same length
            text = get("https://lrclib.net/api/search?track_name=${enc(t.title)}&artist_name=${enc(artist)}")?.let { body ->
                runCatching {
                    val a = org.json.JSONArray(body)
                    val all = (0 until a.length()).map { a.getJSONObject(it) }
                    val close = all.filter { kotlin.math.abs(it.optDouble("duration", 0.0) - secs) <= 4 }
                    (close + all).firstNotNullOfOrNull { pick(it) }
                }.getOrNull()
            }
        }
        val d = dir(ctx)
        if (text == null) { java.io.File(d, "${t.id}.none").writeText(""); return null }
        val l = if (text.startsWith("[instrumental]")) Lyrics(listOf(LyricLine(-1, "♪ Instrumental ♪")), false) else parse(text)
        if (l != null) {
            java.io.File(d, "${t.id}.lrc").writeText(text)
            synchronized(cache) { cache[t.id] = l }
            android.os.Handler(android.os.Looper.getMainLooper()).post { version++ }
        }
        return l
    }

    fun cached(id: Long): Lyrics? = synchronized(cache) { cache[id] }
    fun isKnown(id: Long) = synchronized(cache) { cache.containsKey(id) }

    fun load(ctx: Context, t: Track): Lyrics? {
        loadOffsets(ctx)
        synchronized(cache) { if (cache.containsKey(t.id)) return cache[t.id] }
        java.io.File(dir(ctx), "${t.id}.user.lrc").takeIf { it.exists() }?.readText()?.let { parse(it) }?.let { u ->
            synchronized(cache) { cache[t.id] = u }; return u
        }
        val text = runCatching { ctx.contentResolver.openInputStream(t.uri)?.use { read(it) } }.getOrNull()
        val l = text?.let { parse(it) } ?: saved(ctx, t.id)
        synchronized(cache) { cache[t.id] = l }
        return l
    }

    private fun read(input: InputStream): String? {
        val s = DataInputStream(input.buffered(64 * 1024))
        val head = ByteArray(10)
        s.readFully(head, 0, 4)
        if (head[0] == 'f'.code.toByte() && head[1] == 'L'.code.toByte() && head[2] == 'a'.code.toByte() && head[3] == 'C'.code.toByte()) return readFlac(s)
        if (head[0] != 'I'.code.toByte() || head[1] != 'D'.code.toByte() || head[2] != '3'.code.toByte()) return null
        s.readFully(head, 4, 6)
        val ver = head[3].toInt()
        val size = syncsafe(head, 6)
        if (size <= 0 || size > 32 shl 20) return null
        val tag = ByteArray(size)
        s.readFully(tag)
        return readId3(tag, ver)
    }

    private fun syncsafe(b: ByteArray, o: Int) =
        ((b[o].toInt() and 0x7f) shl 21) or ((b[o + 1].toInt() and 0x7f) shl 14) or ((b[o + 2].toInt() and 0x7f) shl 7) or (b[o + 3].toInt() and 0x7f)

    private fun int32(b: ByteArray, o: Int) =
        ((b[o].toInt() and 0xff) shl 24) or ((b[o + 1].toInt() and 0xff) shl 16) or ((b[o + 2].toInt() and 0xff) shl 8) or (b[o + 3].toInt() and 0xff)

    private fun readId3(tag: ByteArray, ver: Int): String? {
        if (ver < 3) return null
        var p = 0
        var best: String? = null
        while (p + 10 <= tag.size) {
            if (tag[p].toInt() == 0) break
            val id = String(tag, p, 4, Charsets.ISO_8859_1)
            val len = if (ver >= 4) syncsafe(tag, p + 4) else int32(tag, p + 4)
            if (len <= 0 || p + 10 + len > tag.size) break
            if (id == "USLT" && len > 5) {
                val txt = decodeUslt(tag, p + 10, len)
                if (txt != null && txt.length > (best?.length ?: 0)) best = txt
            }
            p += 10 + len
        }
        return best
    }

    private fun decodeUslt(b: ByteArray, o: Int, len: Int): String? {
        val enc = b[o].toInt()
        var p = o + 4                      // encoding + 3-byte language
        val end = o + len
        val wide = enc == 1 || enc == 2
        // skip the content descriptor (null-terminated, 1 or 2 bytes wide)
        if (wide) { while (p + 1 < end && !(b[p].toInt() == 0 && b[p + 1].toInt() == 0)) p += 2; p += 2 }
        else { while (p < end && b[p].toInt() != 0) p++; p++ }
        if (p >= end) return null
        val cs: Charset = when (enc) { 0 -> Charsets.ISO_8859_1; 1 -> Charsets.UTF_16; 2 -> Charsets.UTF_16BE; else -> Charsets.UTF_8 }
        return String(b, p, end - p, cs).trimEnd('\u0000').trim().takeIf { it.isNotEmpty() }
    }

    private fun readFlac(s: DataInputStream): String? {
        while (true) {
            val h = s.readUnsignedByte()
            val last = h and 0x80 != 0
            val type = h and 0x7f
            val len = (s.readUnsignedByte() shl 16) or (s.readUnsignedByte() shl 8) or s.readUnsignedByte()
            if (type == 4) {
                val b = ByteArray(len); s.readFully(b)
                var p = 0
                fun le32(): Int { val v = (b[p].toInt() and 0xff) or ((b[p + 1].toInt() and 0xff) shl 8) or ((b[p + 2].toInt() and 0xff) shl 16) or ((b[p + 3].toInt() and 0xff) shl 24); p += 4; return v }
                p += le32()
                val n = le32()
                var best: String? = null
                repeat(n) {
                    if (p + 4 > b.size) return best
                    val l = le32()
                    if (l < 0 || p + l > b.size) return best
                    val kv = String(b, p, l, Charsets.UTF_8); p += l
                    val eq = kv.indexOf('=')
                    if (eq > 0) {
                        val k = kv.substring(0, eq).uppercase()
                        if (k == "LYRICS" || k == "UNSYNCEDLYRICS" || k == "SYNCEDLYRICS") {
                            val v = kv.substring(eq + 1).trim()
                            if (v.length > (best?.length ?: 0)) best = v
                        }
                    }
                }
                return best
            } else s.skipBytes(len)
            if (last) return null
        }
    }

    private val STAMP = Regex("""\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?]""")
    private val HEADER = Regex("""\[(ar|ti|al|au|by|offset|length|re|ve|#):.*]""", RegexOption.IGNORE_CASE)

    fun parse(text: String): Lyrics? {
        val raw = text.replace("\r\n", "\n").replace('\r', '\n').lines()
        val timed = ArrayList<LyricLine>()
        for (line in raw) {
            val stamps = STAMP.findAll(line).toList()
            if (stamps.isEmpty() || stamps.first().range.first != 0) continue
            val words = line.substring(stamps.last().range.last + 1).trim()
            for (m in stamps) {
                val min = m.groupValues[1].toLong(); val sec = m.groupValues[2].toLong()
                val frac = m.groupValues[3].let { if (it.isEmpty()) 0L else it.padEnd(3, '0').take(3).toLong() }
                timed += LyricLine(min * 60_000 + sec * 1000 + frac, words)
            }
        }
        if (timed.size >= 3) return Lyrics(timed.sortedBy { it.ms }, true)
        val plain = raw.map { it.trim() }.filterNot { HEADER.matches(it) }   // [ar:..] style LRC headers
        // collapse runs of blank lines
        val out = ArrayList<LyricLine>()
        for (l in plain) if (l.isNotEmpty() || (out.isNotEmpty() && out.last().text.isNotEmpty())) out += LyricLine(-1, l)
        while (out.isNotEmpty() && out.last().text.isEmpty()) out.removeAt(out.lastIndex)
        return if (out.count { it.text.isNotEmpty() } >= 2) Lyrics(out, false) else null
    }
}
