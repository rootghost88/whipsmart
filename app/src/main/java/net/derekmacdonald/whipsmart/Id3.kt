package net.derekmacdonald.whipsmart

import java.io.ByteArrayOutputStream

/** Editable tag fields. Null = leave alone; "" = remove. */
data class TagFields(
    val title: String? = null, val artist: String? = null, val album: String? = null, val albumArtist: String? = null,
    val track: String? = null, val year: String? = null, val genre: String? = null,
)

/**
 * Minimal ID3v2.3 / 2.4 reader-writer for MP3. Rewrites the tag in front of the audio, keeping every frame it
 * doesn't touch (lyrics, ReplayGain, comments...) byte-for-byte. The audio itself is never modified.
 */
object Id3 {
    class Frame(val id: String, val flags: ByteArray, val data: ByteArray)
    class Tag(val major: Int, val frames: MutableList<Frame>, val audioStart: Int)

    class Unsupported(msg: String) : Exception(msg)

    private fun syncsafe(b: ByteArray, o: Int) =
        ((b[o].toInt() and 0x7f) shl 21) or ((b[o + 1].toInt() and 0x7f) shl 14) or ((b[o + 2].toInt() and 0x7f) shl 7) or (b[o + 3].toInt() and 0x7f)
    private fun int32(b: ByteArray, o: Int) =
        ((b[o].toInt() and 0xff) shl 24) or ((b[o + 1].toInt() and 0xff) shl 16) or ((b[o + 2].toInt() and 0xff) shl 8) or (b[o + 3].toInt() and 0xff)
    private fun putSyncsafe(n: Int) = byteArrayOf(((n shr 21) and 0x7f).toByte(), ((n shr 14) and 0x7f).toByte(), ((n shr 7) and 0x7f).toByte(), (n and 0x7f).toByte())
    private fun putInt32(n: Int) = byteArrayOf((n shr 24).toByte(), (n shr 16).toByte(), (n shr 8).toByte(), n.toByte())

    fun isMp3(name: String, mime: String?) = name.endsWith(".mp3", true) || mime == "audio/mpeg"

    fun parse(b: ByteArray): Tag {
        if (b.size < 10 || b[0] != 'I'.code.toByte() || b[1] != 'D'.code.toByte() || b[2] != '3'.code.toByte()) return Tag(3, ArrayList(), 0)
        val major = b[3].toInt()
        if (major !in 3..4) throw Unsupported("ID3v2.$major tags aren't supported")
        val flags = b[5].toInt()
        if (flags and 0x80 != 0) throw Unsupported("This file's tag uses unsynchronisation, which isn't supported yet")
        val size = syncsafe(b, 6)
        val end = 10 + size
        val footer = if (major == 4 && flags and 0x10 != 0) 10 else 0
        if (end > b.size) throw Unsupported("The tag looks damaged")
        var p = 10
        if (flags and 0x40 != 0) p += if (major == 4) syncsafe(b, 10) else int32(b, 10) + 4   // extended header
        val frames = ArrayList<Frame>()
        while (p + 10 <= end) {
            if (b[p].toInt() == 0) break   // padding
            val id = String(b, p, 4, Charsets.ISO_8859_1)
            if (!id.all { it in 'A'..'Z' || it in '0'..'9' }) break
            val len = if (major == 4) syncsafe(b, p + 4) else int32(b, p + 4)
            if (len < 0 || p + 10 + len > end) break
            frames += Frame(id, b.copyOfRange(p + 8, p + 10), b.copyOfRange(p + 10, p + 10 + len))
            p += 10 + len
        }
        return Tag(major, frames, end + footer)
    }

    /** Text of a T*** frame (first value), any encoding. */
    fun text(f: Frame?): String? {
        val d = f?.data ?: return null
        if (d.isEmpty()) return null
        val enc = d[0].toInt()
        val body = d.copyOfRange(1, d.size)
        val s = when (enc) {
            0 -> String(body, Charsets.ISO_8859_1)
            1 -> String(body, Charsets.UTF_16)
            2 -> String(body, Charsets.UTF_16BE)
            else -> String(body, Charsets.UTF_8)
        }
        return s.split('\u0000').firstOrNull { it.isNotEmpty() }?.trim()
    }

    fun read(b: ByteArray): TagFields {
        val t = parse(b)
        fun get(vararg ids: String) = ids.firstNotNullOfOrNull { id -> text(t.frames.firstOrNull { it.id == id }) }
        return TagFields(
            title = get("TIT2"), artist = get("TPE1"), album = get("TALB"), albumArtist = get("TPE2"),
            track = get("TRCK"), year = get("TDRC", "TYER")?.take(4), genre = get("TCON")?.let { cleanGenre(it) },
        )
    }

    /** "(17)" / "(17)Rock" / "17" style ID3v1 genre references -> text. */
    fun cleanGenre(g: String): String {
        if (g.isBlank()) return ""
        val m = Regex("""^\(?(\d{1,3})\)?(.*)$""").find(g) ?: return g
        val rest = m.groupValues[2].trim()
        if (rest.isNotEmpty()) return rest
        return GENRES.getOrNull(m.groupValues[1].toInt()) ?: g
    }

    private fun textFrame(id: String, value: String, major: Int): Frame {
        val body = if (major == 4) byteArrayOf(3) + value.toByteArray(Charsets.UTF_8)
                   else byteArrayOf(1) + byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + value.toByteArray(Charsets.UTF_16LE)
        return Frame(id, byteArrayOf(0, 0), body)
    }

    private fun apic(jpeg: ByteArray): Frame {
        val o = ByteArrayOutputStream()
        o.write(0)                                   // ISO-8859-1 description
        o.write("image/jpeg".toByteArray(Charsets.ISO_8859_1)); o.write(0)
        o.write(3)                                   // front cover
        o.write(0)                                   // empty description
        o.write(jpeg)
        return Frame("APIC", byteArrayOf(0, 0), o.toByteArray())
    }

    /** Returns the whole file with an updated tag. [cover] (JPEG) replaces all embedded pictures. */
    fun edit(b: ByteArray, f: TagFields, cover: ByteArray? = null): ByteArray {
        val t = parse(b)
        val major = t.major
        val frames = t.frames
        fun set(id: String, v: String?, vararg also: String) {
            if (v == null) return
            frames.removeAll { it.id == id || it.id in also }
            if (v.isNotBlank()) frames += textFrame(id, v.trim(), major)
        }
        set("TIT2", f.title); set("TPE1", f.artist); set("TALB", f.album); set("TPE2", f.albumArtist)
        set("TRCK", f.track); set("TCON", f.genre)
        if (major == 4) set("TDRC", f.year, "TYER", "TDAT") else set("TYER", f.year, "TDRC")
        if (cover != null) { frames.removeAll { it.id == "APIC" }; frames += apic(cover) }

        val body = ByteArrayOutputStream()
        for (fr in frames) {
            body.write(fr.id.toByteArray(Charsets.ISO_8859_1))
            body.write(if (major == 4) putSyncsafe(fr.data.size) else putInt32(fr.data.size))
            body.write(fr.flags)
            body.write(fr.data)
        }
        val padding = 2048
        val size = body.size() + padding
        val out = ByteArrayOutputStream(size + 10 + b.size - t.audioStart)
        out.write(byteArrayOf('I'.code.toByte(), 'D'.code.toByte(), '3'.code.toByte(), major.toByte(), 0, 0))
        out.write(putSyncsafe(size))
        body.writeTo(out)
        out.write(ByteArray(padding))
        out.write(b, t.audioStart, b.size - t.audioStart)
        return out.toByteArray()
    }

    private val GENRES = listOf(
        "Blues", "Classic Rock", "Country", "Dance", "Disco", "Funk", "Grunge", "Hip-Hop", "Jazz", "Metal", "New Age", "Oldies", "Other", "Pop", "R&B",
        "Rap", "Reggae", "Rock", "Techno", "Industrial", "Alternative", "Ska", "Death Metal", "Pranks", "Soundtrack", "Euro-Techno", "Ambient",
        "Trip-Hop", "Vocal", "Jazz+Funk", "Fusion", "Trance", "Classical", "Instrumental", "Acid", "House", "Game", "Sound Clip", "Gospel", "Noise",
        "Alternative Rock", "Bass", "Soul", "Punk", "Space", "Meditative", "Instrumental Pop", "Instrumental Rock", "Ethnic", "Gothic", "Darkwave",
        "Techno-Industrial", "Electronic", "Pop-Folk", "Eurodance", "Dream", "Southern Rock", "Comedy", "Cult", "Gangsta", "Top 40", "Christian Rap",
        "Pop/Funk", "Jungle", "Native American", "Cabaret", "New Wave", "Psychedelic", "Rave", "Showtunes", "Trailer", "Lo-Fi", "Tribal", "Acid Punk",
        "Acid Jazz", "Polka", "Retro", "Musical", "Rock & Roll", "Hard Rock",
    )
}
