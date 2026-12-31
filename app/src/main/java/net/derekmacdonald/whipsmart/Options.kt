package net.derekmacdonald.whipsmart

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Library filters and the online-lyrics switch. Shared by the app and the service (same prefs file). */
object Options {
    /** Files shorter than this many seconds are left out of the library (voice notes, ringtones...). 0 = keep all. */
    var minSec by mutableIntStateOf(30); private set
    /** Folders (MediaStore relative paths) left out of the library, including their sub-folders. */
    var hidden by mutableStateOf(setOf<String>()); private set
    /** Look songs up on LRCLIB automatically when the file has no lyrics. */
    var lrcAuto by mutableStateOf(false); private set
    /** Resume playing when headphones (Bluetooth, USB or wired) connect. */
    var autoPlay by mutableStateOf(false); private set
    private var prefs: SharedPreferences? = null

    @Synchronized fun load(ctx: Context) {
        if (prefs != null) return
        val p = ctx.getSharedPreferences("whipsmart", Context.MODE_PRIVATE)
        prefs = p
        minSec = p.getInt("minSec", 30)
        hidden = p.getStringSet("hiddenFolders", emptySet()).orEmpty().toSet()
        lrcAuto = p.getBoolean("lrcAuto", false)
        autoPlay = p.getBoolean("autoPlay", false)
    }

    fun chooseMinSec(s: Int) { minSec = s; prefs?.edit()?.putInt("minSec", s)?.apply() }
    fun hide(path: String) { hidden = hidden + path; prefs?.edit()?.putStringSet("hiddenFolders", hidden)?.apply() }
    fun unhide(path: String) { hidden = hidden - path; prefs?.edit()?.putStringSet("hiddenFolders", hidden)?.apply() }
    fun chooseAutoPlay(on: Boolean) { autoPlay = on; prefs?.edit()?.putBoolean("autoPlay", on)?.apply() }
    fun chooseLrcAuto(on: Boolean) { lrcAuto = on; prefs?.edit()?.putBoolean("lrcAuto", on)?.apply() }

    fun keep(durationMs: Long, folder: String): Boolean {
        if (minSec > 0 && durationMs in 1 until minSec * 1000L) return false
        val h = hidden
        return h.isEmpty() || h.none { folder == it || folder.startsWith("$it/") }
    }
}
