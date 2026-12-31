package net.derekmacdonald.whipsmart

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/** Round-trips a real MP3 through the tag writer. Set WHIP_MP3 to a sample file; output goes to WHIP_OUT. */
class Id3Test {
    @Test fun roundTrip() {
        val src = System.getenv("WHIP_MP3") ?: return
        val b = File(src).readBytes()
        val before = Id3.parse(b)
        val cover = ByteArray(2000) { (it % 251).toByte() }.also { it[0] = 0xFF.toByte(); it[1] = 0xD8.toByte() }
        val out = Id3.edit(b, TagFields(title = "Tést Title ✓", album = "Album X", year = "2031", genre = "Synthwave", track = "3/12"), cover)
        val r = Id3.read(out)
        assertEquals("Tést Title ✓", r.title); assertEquals("Album X", r.album); assertEquals("2031", r.year)
        assertEquals("Synthwave", r.genre); assertEquals("3/12", r.track)
        val after = Id3.parse(out)
        // audio untouched
        assertArrayEquals(b.copyOfRange(before.audioStart, b.size), out.copyOfRange(after.audioStart, out.size))
        // untouched frames kept (e.g. USLT lyrics)
        assertEquals(before.frames.count { it.id == "USLT" }, after.frames.count { it.id == "USLT" })
        assertEquals(1, after.frames.count { it.id == "APIC" })
        System.getenv("WHIP_OUT")?.let { File(it).writeBytes(out) }
        // "" removes a field
        val cleared = Id3.read(Id3.edit(out, TagFields(genre = "")))
        assertEquals(null, cleared.genre)
    }
}
