package net.derekmacdonald.whipsmart

import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File

/**
 * Remembers the last crash (written by the uncaught-exception handler) so the next launch can offer to share it.
 * Nothing leaves the phone unless you tap Share.
 */
object Crash {
    private var installed = false
    var pending by mutableStateOf<String?>(null)

    private fun file(ctx: Context) = File(ctx.filesDir, "last-crash.txt")

    fun install(ctx: Context) {
        if (installed) return
        installed = true
        val app = ctx.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            runCatching {
                val v = runCatching { app.packageManager.getPackageInfo(app.packageName, 0).versionName }.getOrNull()
                file(app).writeText(
                    "Whipsmart $v · Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT}) · ${Build.MANUFACTURER} ${Build.MODEL}\n" +
                        "${java.time.LocalDateTime.now()} · thread ${thread.name}\n\n" + e.stackTraceToString().take(12_000),
                )
            }
            previous?.uncaughtException(thread, e)
        }
        pending = file(app).takeIf { it.exists() }?.readText()
    }

    fun dismiss(ctx: Context) { file(ctx).delete(); pending = null }

    fun share(ctx: Context) {
        val text = pending ?: return
        val send = Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_SUBJECT, "Whipsmart crash report")
            .putExtra(Intent.EXTRA_TEXT, text)
        ctx.startActivity(Intent.createChooser(send, "Share crash details").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        dismiss(ctx)
    }
}

/** "What's new" after an update, and the About details in Settings. */
object About {
    var whatsNew by mutableStateOf(false)
    var licences by mutableStateOf(false)

    /** Newest first. Shown once after updating to [versionCode]. */
    val NOTES = listOf(
        "1.0" to listOf(
            "Crash catcher: if Whipsmart ever falls over, the next launch offers to share what happened",
            "Say \"play <album, artist or song> on Whipsmart\" to Assistant or Gemini",
            "About and licences in Settings",
            "Signing key kept with the project, so future updates always install over the top",
        ),
        "0.9" to listOf("Genres tab", "Play when headphones connect", "Lyrics timing nudge and your own .lrc files"),
        "0.8" to listOf("EQ remembered per headphones", "Playback speed", "Launcher shortcuts", "M3U import and export"),
        "0.7" to listOf("Tag editor with album covers", "Song details", "Backup and restore"),
        "0.6" to listOf("Heart and repeat in the notification", "Online lyrics (LRCLIB)", "Listening stats", "Library filters"),
        "0.5" to listOf("Classic skins (.wsz)", "Visuals", "Smoother crossfade"),
    )

    val LICENCES = listOf(
        "AndroidX Media3 (ExoPlayer, Session)" to "Apache License 2.0 · The Android Open Source Project",
        "Jetpack Compose, Material 3, Activity, Palette, WindowManager" to "Apache License 2.0 · The Android Open Source Project",
        "Material Symbols icons" to "Apache License 2.0 · Google",
        "Kotlin standard library" to "Apache License 2.0 · JetBrains",
        "LRCLIB lyrics" to "Community lyrics database, lrclib.net · fetched only when you ask (or turn on auto)",
    )

    /** Call once at start-up: decides whether to show "What's new". */
    fun check(ctx: Context) {
        val p = ctx.getSharedPreferences("whipsmart", Context.MODE_PRIVATE)
        val info = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0) }.getOrNull()
        val now = info?.longVersionCode ?: 0L
        val seen = p.getLong("seenVersion", 0L)
        // 0.9 and earlier never stored seenVersion, so with nothing stored, an update (not a fresh install) still counts
        val updated = info != null && info.lastUpdateTime > info.firstInstallTime
        if (seen in 1 until now || (seen == 0L && updated)) whatsNew = true
        if (seen != now) p.edit().putLong("seenVersion", now).apply()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WhatsNewSheet() {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet({ About.whatsNew = false }, sheetState = state, containerColor = W.Surface, contentWindowInsets = { WindowInsets.navigationBars }) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 24.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Llama(Modifier.size(34.dp), spit = true)
                Spacer(Modifier.width(12.dp))
                Text("What's new", style = Type.Title)
            }
            for ((i, n) in About.NOTES.withIndex()) {
                Text(if (i == 0) "VERSION ${n.first} · NOW" else "VERSION ${n.first}", style = Type.Tiny, modifier = Modifier.padding(top = 18.dp, bottom = 6.dp))
                for (line in n.second) Row(Modifier.padding(vertical = 3.dp)) {
                    Text("•", style = Type.Body.copy(color = LocalAccent.current), modifier = Modifier.width(18.dp))
                    Text(line, style = if (i == 0) Type.Body else Type.Sub.copy(fontSize = 14.sp))
                }
            }
        }
    }
}

@Composable
fun LicencesDialog() {
    AlertDialog(
        onDismissRequest = { About.licences = false },
        containerColor = W.Surface2,
        title = { Text("Open-source licences", style = Type.Section) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                for ((name, lic) in About.LICENCES) {
                    Text(name, style = Type.Body.copy(fontSize = 14.sp))
                    Text(lic, style = Type.Sub.copy(fontSize = 12.sp), modifier = Modifier.padding(bottom = 10.dp))
                }
                Text("Classic skins you add are your own files and stay on this phone.", style = Type.Sub.copy(fontSize = 12.sp))
            }
        },
        confirmButton = { TextButton({ About.licences = false }) { Text("Close", style = Type.Body.copy(color = LocalAccent.current)) } },
    )
}

@Composable
fun CrashDialog(text: String) {
    val ctx = LocalContext.current
    AlertDialog(
        onDismissRequest = { Crash.dismiss(ctx) },
        containerColor = W.Surface2,
        title = { Text("Whipsmart crashed last time", style = Type.Section) },
        text = {
            Column {
                Text("Sorry about that. You can share the details (they stay on your phone unless you do).", style = Type.Sub)
                Spacer(Modifier.height(10.dp))
                Text(text.lineSequence().take(4).joinToString("\n"), style = Type.Mono.copy(fontSize = 11.sp), maxLines = 6)
            }
        },
        confirmButton = { TextButton({ Crash.share(ctx) }) { Text("Share details", style = Type.Body.copy(color = LocalAccent.current)) } },
        dismissButton = { TextButton({ Crash.dismiss(ctx) }) { Text("Dismiss", style = Type.Body.copy(color = W.Muted)) } },
    )
}
