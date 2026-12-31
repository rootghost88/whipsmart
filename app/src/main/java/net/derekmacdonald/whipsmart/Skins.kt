package net.derekmacdonald.whipsmart

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.util.zip.ZipFile

/**
 * A classic 275x116 bitmap skin (.wsz = a zip of BMP sprite sheets). We never ship one; the user brings their own.
 * Any sheet can be missing; the Classic view just skips that piece.
 */
class WSkin(
    val name: String,
    val main: Bitmap,
    val title: Bitmap?,
    val buttons: Bitmap?,
    val numbers: Bitmap?,
    val numbersEx: Boolean,
    val playPause: Bitmap?,
    val posBar: Bitmap?,
    val volume: Bitmap?,
    val balance: Bitmap?,
    val shufRep: Bitmap?,
    val monoSter: Bitmap?,
    val text: Bitmap?,
    /** 24 colours: 0 background, 2..17 spectrum top->bottom, 23 peaks. */
    val vis: IntArray,
)

object Skins {
    var current by mutableStateOf<WSkin?>(null); private set
    var names by mutableStateOf(listOf<String>()); private set
    var selected by mutableStateOf(""); private set
    private var prefs: SharedPreferences? = null
    private val main = Handler(Looper.getMainLooper())

    private fun dir(ctx: Context) = File(ctx.filesDir, "skins").apply { mkdirs() }
    private fun list(ctx: Context) = dir(ctx).listFiles { f -> f.isFile }?.map { it.name }?.sortedBy { it.lowercase() }.orEmpty()

    fun init(ctx: Context, p: SharedPreferences) {
        if (prefs != null) return
        prefs = p
        names = list(ctx)
        val want = p.getString("skin", "").orEmpty()
        if (want.isNotEmpty() && want in names) select(ctx, want)
    }

    fun select(ctx: Context, name: String) {
        selected = name
        prefs?.edit()?.putString("skin", name)?.apply()
        if (name.isEmpty()) { current = null; return }
        val f = File(dir(ctx), name)
        Thread {
            val s = runCatching { load(f) }.getOrNull()
            main.post { if (selected == name) current = s }
        }.start()
    }

    /** Copies a picked file in and switches to it. Calls back on the main thread with an error, or null when it worked. */
    fun import(ctx: Context, uri: Uri, done: (String?) -> Unit) {
        Thread {
            val err = runCatching {
                val cr = ctx.contentResolver
                var name = cr.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null } ?: "skin.wsz"
                name = name.replace(Regex("""[\\/:*?"<>|]"""), "_")
                val f = File(dir(ctx), name)
                cr.openInputStream(uri)!!.use { i -> f.outputStream().use { i.copyTo(it) } }
                val s = runCatching { load(f) }.getOrNull()
                if (s == null) { f.delete(); "That file isn't a classic skin (.wsz)" }
                else {
                    main.post { names = list(ctx); selected = name; current = s; prefs?.edit()?.putString("skin", name)?.apply() }
                    null
                }
            }.getOrElse { "Couldn't read that file" }
            main.post { done(err) }
        }.start()
    }

    fun delete(ctx: Context, name: String) {
        File(dir(ctx), name).delete()
        names = list(ctx)
        if (selected == name) select(ctx, "")
    }

    fun display(name: String) = name.substringBeforeLast('.').replace('_', ' ')

    private fun load(f: File): WSkin? = ZipFile(f).use { z ->
        // file names inside skins vary in case and sometimes sit in a sub-folder
        val byName = z.entries().asSequence().filter { !it.isDirectory }.associateBy { it.name.substringAfterLast('/').lowercase() }
        fun bmp(n: String): Bitmap? = byName[n]?.let { e -> z.getInputStream(e).use { BitmapFactory.decodeStream(it) } }
        val mainBmp = bmp("main.bmp") ?: return null
        val ex = bmp("nums_ex.bmp")
        val vis = IntArray(24) { DEFAULT_VIS[it] }
        byName["viscolor.txt"]?.let { e ->
            val lines = z.getInputStream(e).bufferedReader().readLines()
            var k = 0
            for (l in lines) {
                if (k >= 24) break
                val n = Regex("""\d+""").findAll(l.substringBefore("//")).map { it.value.toInt().coerceIn(0, 255) }.take(3).toList()
                if (n.size == 3) vis[k++] = (0xFF shl 24) or (n[0] shl 16) or (n[1] shl 8) or n[2]
            }
        }
        WSkin(
            name = f.name, main = mainBmp, title = bmp("titlebar.bmp"), buttons = bmp("cbuttons.bmp"),
            numbers = ex ?: bmp("numbers.bmp"), numbersEx = ex != null, playPause = bmp("playpaus.bmp"),
            posBar = bmp("posbar.bmp"), volume = bmp("volume.bmp"), balance = bmp("balance.bmp"),
            shufRep = bmp("shufrep.bmp"), monoSter = bmp("monoster.bmp"), text = bmp("text.bmp"), vis = vis,
        )
    }

    private val DEFAULT_VIS = intArrayOf(
        0xFF000000.toInt(), 0xFF181818.toInt(),
        0xFFEF3110.toInt(), 0xFFCE2921.toInt(), 0xFFD65A00.toInt(), 0xFFD66600.toInt(), 0xFFD67300.toInt(), 0xFFC67B08.toInt(),
        0xFFDEA518.toInt(), 0xFFD6B521.toInt(), 0xFFBDDE29.toInt(), 0xFF94DE21.toInt(), 0xFF29CE10.toInt(), 0xFF32BE10.toInt(),
        0xFF39B510.toInt(), 0xFF319C08.toInt(), 0xFF298C00.toInt(), 0xFF188408.toInt(),
        0xFFFFFFFF.toInt(), 0xFFD6D6DE.toInt(), 0xFFADADC6.toInt(), 0xFF8C8CA5.toInt(), 0xFF6B6B8C.toInt(), 0xFF96969C.toInt(),
    )

    /** Where each character lives in text.bmp (5x6 cells): row to column. */
    fun glyph(ch: Char): Pair<Int, Int> {
        val c = ch.uppercaseChar()
        if (c in 'A'..'Z') return 0 to (c - 'A')
        if (c in '0'..'9') return 1 to (c - '0')
        return when (c) {
            '"' -> 0 to 26; '@' -> 0 to 27
            '…' -> 1 to 10; '.' -> 1 to 11; ':' -> 1 to 12; '(' -> 1 to 13; ')' -> 1 to 14; '-' -> 1 to 15; '\'' -> 1 to 16
            '!' -> 1 to 17; '_' -> 1 to 18; '+' -> 1 to 19; '\\' -> 1 to 20; '/' -> 1 to 21; '[' -> 1 to 22; ']' -> 1 to 23
            '^' -> 1 to 24; '&' -> 1 to 25; '%' -> 1 to 26; ',' -> 1 to 27; '=' -> 1 to 28; '$' -> 1 to 29; '#' -> 1 to 30
            'Å' -> 2 to 0; 'Ö' -> 2 to 1; 'Ä' -> 2 to 2; '?' -> 2 to 3; '*' -> 2 to 4
            else -> 0 to 30
        }
    }
}
