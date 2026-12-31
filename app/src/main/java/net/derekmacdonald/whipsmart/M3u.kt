package net.derekmacdonald.whipsmart

import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import android.provider.OpenableColumns

/**
 * M3U playlists, so playlists can move between Whipsmart, other players and a computer.
 * Export writes extended M3U (UTF-8) with full on-device paths. Import matches each line to a song in the
 * library by full path, then by folder + file name, then by file name, then by the #EXTINF "artist - title".
 */
object M3u {
    /** id -> absolute path, for every song in the library. */
    private fun paths(ctx: Context): Map<Long, String> {
        val out = HashMap<Long, String>()
        ctx.contentResolver.query(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, arrayOf(MediaStore.Audio.Media._ID, MediaStore.MediaColumns.DATA), null, null, null,
        )?.use { c -> while (c.moveToNext()) c.getString(1)?.let { out[c.getLong(0)] = it } }
        return out
    }

    fun export(ctx: Context, out: Uri, name: String, tracks: List<Track>): Int {
        val p = paths(ctx)
        val sb = StringBuilder("#EXTM3U\n#PLAYLIST:").append(name).append('\n')
        var n = 0
        for (t in tracks) {
            val path = p[t.id] ?: continue
            sb.append("#EXTINF:").append(t.durationMs / 1000).append(',')
            if (t.artist.isNotBlank()) sb.append(t.artist).append(" - ")
            sb.append(t.title).append('\n').append(path).append('\n')
            n++
        }
        ctx.contentResolver.openOutputStream(out, "wt")!!.use { it.write(sb.toString().toByteArray()) }
        return n
    }

    data class Imported(val name: String, val ids: List<Long>, val missing: Int)

    fun read(ctx: Context, src: Uri): Imported {
        val text = ctx.contentResolver.openInputStream(src)!!.use { it.readBytes() }.let { b ->
            // UTF-8 (with or without BOM); fall back to Latin-1 for old .m3u files
            val s = b.decodeToString()
            if ('\uFFFD' in s) String(b, Charsets.ISO_8859_1) else s.removePrefix("\uFEFF")
        }
        val fileName = ctx.contentResolver.query(src, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }?.substringBeforeLast('.')
        val lib = NowState.lib.tracks
        val byId = lib.associateBy { it.id }
        val p = paths(ctx).filterKeys { it in byId }
        fun norm(s: String) = s.replace('\\', '/').trim().lowercase()
        val byFull = p.entries.associate { norm(it.value) to it.key }
        val byTail = p.entries.groupBy({ norm(it.value).split('/').takeLast(2).joinToString("/") }, { it.key })
        val byFile = p.entries.groupBy({ norm(it.value).substringAfterLast('/') }, { it.key })
        val byTitle = lib.groupBy { norm("${it.artist} - ${it.title}") }

        var name = fileName ?: "Imported playlist"
        var extinf: String? = null
        val ids = ArrayList<Long>()
        var missing = 0
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            when {
                line.isEmpty() -> {}
                line.startsWith("#PLAYLIST:", true) -> name = line.substringAfter(':').trim().ifEmpty { name }
                line.startsWith("#EXTINF", true) -> extinf = line.substringAfter(',', "").trim().takeIf { it.isNotEmpty() }
                line.startsWith("#") -> {}
                else -> {
                    var path = line
                    if (path.startsWith("file://", true)) path = Uri.decode(path.removePrefix("file://"))
                    val n = norm(path)
                    val tail = n.split('/').takeLast(2).joinToString("/")
                    val hit = byFull[n]
                        ?: byFull.entries.firstOrNull { it.key.endsWith("/$n") }?.value   // relative paths
                        ?: byTail[tail]?.singleOrNull()
                        ?: byFile[n.substringAfterLast('/')]?.singleOrNull()
                        ?: extinf?.let { byTitle[norm(it)]?.firstOrNull()?.id }
                    if (hit != null) ids += hit else missing++
                    extinf = null
                }
            }
        }
        return Imported(name, ids, missing)
    }

    /** A file name that's safe on every system. */
    fun fileName(name: String) = name.replace(Regex("""[\\/:*?"<>|]"""), "_").trim().ifEmpty { "playlist" } + ".m3u"
}
