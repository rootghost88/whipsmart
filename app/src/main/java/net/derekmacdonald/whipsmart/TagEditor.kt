package net.derekmacdonald.whipsmart

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream

/** What the tag editor is open on: one song, or a whole album. */
data class TagTarget(val tracks: List<Track>, val album: Boolean)

/** Facts about a file, for the details panel. */
data class FileInfo(val name: String, val path: String, val mime: String, val bitrate: Int, val size: Long, val abs: String?)

object TagWriter {
    fun info(ctx: Context, t: Track): FileInfo? = runCatching {
        ctx.contentResolver.query(
            t.uri,
            arrayOf(MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.RELATIVE_PATH, MediaStore.MediaColumns.MIME_TYPE, MediaStore.Audio.Media.BITRATE, MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.DATA),
            null, null, null,
        )?.use { c -> if (!c.moveToFirst()) null else FileInfo(c.getString(0).orEmpty(), c.getString(1).orEmpty(), c.getString(2).orEmpty(), c.getInt(3), c.getLong(4), c.getString(5)) }
    }.getOrNull()

    fun read(ctx: Context, t: Track): TagFields? = runCatching { ctx.contentResolver.openInputStream(t.uri)?.use { Id3.read(it.readBytes()) } }.getOrNull()

    /** Square JPEG (max 1000 px) from any picked image, for embedding as cover art. */
    fun coverJpeg(ctx: Context, uri: Uri): ByteArray {
        val src = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ctx.contentResolver, uri)) { d, info, _ ->
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val m = maxOf(info.size.width, info.size.height)
            if (m > 2000) d.setTargetSampleSize(m / 1500)
        }
        val side = minOf(src.width, src.height)
        val sq = Bitmap.createBitmap(src, (src.width - side) / 2, (src.height - side) / 2, side, side)
        val out = if (side > 1000) Bitmap.createScaledBitmap(sq, 1000, 1000, true) else sq
        return ByteArrayOutputStream().also { out.compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
    }

    /**
     * Rewrites the tags of [tracks] (write permission must already be granted). A copy of each file is kept in
     * the cache until its new version has been written and read back. Returns the number of files saved and the first error.
     */
    fun save(ctx: Context, tracks: List<Track>, fields: (Track) -> TagFields, cover: ByteArray?): Pair<Int, String?> {
        val bak = File(ctx.cacheDir, "tagbak").apply { mkdirs() }
        var ok = 0
        var err: String? = null
        val paths = ArrayList<String>()
        for (t in tracks) {
            try {
                val cr = ctx.contentResolver
                val old = cr.openInputStream(t.uri)!!.use { it.readBytes() }
                val new = Id3.edit(old, fields(t), cover)
                val copy = File(bak, "${t.id}.mp3").apply { writeBytes(old) }
                cr.openFileDescriptor(t.uri, "rwt")!!.use { fd -> FileOutputStream(fd.fileDescriptor).use { it.write(new); it.fd.sync() } }
                val back = cr.openInputStream(t.uri)!!.use { it.readBytes() }
                if (!back.contentEquals(new)) {
                    // didn't stick: put the original back
                    cr.openFileDescriptor(t.uri, "rwt")!!.use { fd -> FileOutputStream(fd.fileDescriptor).use { it.write(old) } }
                    throw IllegalStateException("the file didn't save correctly and was restored")
                }
                copy.delete()
                info(ctx, t)?.abs?.let { paths += it }
                ok++
            } catch (e: Exception) {
                if (err == null) err = "${t.title}: ${e.message ?: e.javaClass.simpleName}"
            }
        }
        // let MediaStore re-read the new tags, then reload the library
        val main = Handler(Looper.getMainLooper())
        if (paths.isEmpty()) main.post { Ui.rescan() }
        else {
            var left = paths.size
            MediaScannerConnection.scanFile(ctx, paths.toTypedArray(), null) { _, _ ->
                main.post { if (--left == 0) { ArtCache.clear(); LyricsRepo.forget(); Ui.rescan() } }
            }
        }
        return ok to err
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TagEditorSheet(target: TagTarget) {
    val ctx = LocalContext.current
    val app = ctx.applicationContext
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val accent = LocalAccent.current
    val tracks = target.tracks
    val first = tracks.first()
    val mp3s = remember(tracks) { tracks.filter { t -> TagWriter.info(app, t)?.let { Id3.isMp3(it.name, it.mime) } ?: false } }
    var info by remember { mutableStateOf<FileInfo?>(null) }
    var loaded by remember { mutableStateOf<TagFields?>(null) }
    // form fields
    var title by remember { mutableStateOf("") }
    var artist by remember { mutableStateOf("") }
    var album by remember { mutableStateOf("") }
    var albumArtist by remember { mutableStateOf("") }
    var track by remember { mutableStateOf("") }
    var year by remember { mutableStateOf("") }
    var genre by remember { mutableStateOf("") }
    var cover by remember { mutableStateOf<ByteArray?>(null) }
    var saving by remember { mutableStateOf(false) }

    LaunchedEffect(tracks) {
        val all = withContext(ArtCache.io) { mp3s.map { TagWriter.read(app, it) ?: TagFields() } }
        info = withContext(ArtCache.io) { TagWriter.info(app, first) }
        fun common(f: (TagFields) -> String?) = all.map { f(it).orEmpty() }.distinct().singleOrNull().orEmpty()
        val f = all.firstOrNull() ?: TagFields()
        title = f.title.orEmpty(); artist = f.artist.orEmpty(); track = f.track.orEmpty()
        album = common { it.album }; albumArtist = common { it.albumArtist }; year = common { it.year }; genre = common { it.genre }
        if (!target.album) { album = f.album.orEmpty(); albumArtist = f.albumArtist.orEmpty(); year = f.year.orEmpty(); genre = f.genre.orEmpty() }
        loaded = TagFields(title, artist, album, albumArtist, track, year, genre)
    }

    fun changes(): TagFields {
        val l = loaded ?: return TagFields()
        fun d(new: String, old: String?) = if (new.trim() == old.orEmpty().trim()) null else new.trim()
        // album mode: a blank field that was blank (mixed values) stays untouched
        fun da(new: String, old: String?) = if (target.album && new.isBlank() && old.isNullOrBlank()) null else d(new, old)
        return TagFields(
            title = if (target.album) null else d(title, l.title), artist = if (target.album) null else d(artist, l.artist),
            album = da(album, l.album), albumArtist = da(albumArtist, l.albumArtist),
            track = if (target.album) null else d(track, l.track), year = da(year, l.year), genre = da(genre, l.genre),
        )
    }
    val ch = changes()
    val dirty = ch != TagFields() || cover != null

    fun doSave() {
        saving = true
        val fields = ch
        val pic = cover
        scope.launch {
            val (ok, err) = withContext(ArtCache.io) { TagWriter.save(app, mp3s, { fields }, pic) }
            saving = false
            Ui.toast(if (err == null) (if (ok == 1) "Saved" else "Saved $ok songs") else "Saved $ok of ${mp3s.size} · $err")
            if (ok > 0) { state.hide(); Ui.tagEdit = null }
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
        if (r.resultCode == Activity.RESULT_OK) doSave() else Ui.toast("Not saved: permission wasn't given")
    }
    val pickCover = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch { cover = withContext(ArtCache.io) { runCatching { TagWriter.coverJpeg(app, uri) }.getOrNull() }; if (cover == null) Ui.toast("Couldn't read that image") }
    }

    ModalBottomSheet({ Ui.tagEdit = null }, sheetState = state, containerColor = W.Surface, contentWindowInsets = { WindowInsets.navigationBars }) {
        Column(Modifier.verticalScroll(rememberScrollState()).imePadding().padding(horizontal = 24.dp).padding(bottom = 24.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val art = rememberArt(first, 320, perTrack = !target.album)
                val picked = remember(cover) { cover?.let { BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap() } }
                Box(Modifier.size(64.dp).clip(RoundedCornerShape(12.dp)).background(W.Surface2).clickable(enabled = mp3s.isNotEmpty()) {
                    pickCover.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                }) {
                    if (picked != null) Image(picked, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    else ArtTile(art, first.album, Modifier.fillMaxSize(), radius = 12.dp)
                    Box(Modifier.align(Alignment.BottomEnd).padding(4.dp).size(20.dp).clip(RoundedCornerShape(6.dp)).background(Color.Black.copy(alpha = 0.6f)), contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.Image, null, tint = Color.White, modifier = Modifier.size(14.dp))
                    }
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(if (target.album) "Edit album" else "Edit song", style = Type.Title)
                    Text(if (target.album) plural(tracks.size, "song") + " · tap the cover to change it" else "Tap the cover to change it", style = Type.Sub)
                }
            }
            Spacer(Modifier.height(14.dp))
            if (mp3s.isEmpty()) {
                Text("Editing works on MP3 files for now; this one is ${info?.mime?.substringAfter('/')?.uppercase() ?: "another format"}.", style = Type.Sub)
            } else {
                if (target.album && mp3s.size < tracks.size) Text("${tracks.size - mp3s.size} non-MP3 songs will be skipped.", style = Type.Sub)
                @Composable
                fun field(label: String, v: String, set: (String) -> Unit, number: Boolean = false, hint: String? = null) =
                    OutlinedTextField(
                        v, set, Modifier.fillMaxWidth().padding(vertical = 4.dp), label = { Text(label) }, singleLine = true,
                        placeholder = hint?.let { { Text(it) } },
                        keyboardOptions = KeyboardOptions(keyboardType = if (number) KeyboardType.Number else KeyboardType.Text),
                        colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = accent, focusedLabelColor = accent, cursorColor = accent),
                    )
                if (!target.album) { field("Title", title, { title = it }); field("Artist", artist, { artist = it }) }
                field("Album", album, { album = it }, hint = if (target.album && loaded?.album.isNullOrBlank()) "Mixed — leave blank to keep" else null)
                field("Album artist", albumArtist, { albumArtist = it }, hint = if (target.album && loaded?.albumArtist.isNullOrBlank()) "Mixed — leave blank to keep" else null)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (!target.album) Box(Modifier.weight(1f)) { field("Track", track, { track = it }, hint = "3/12") }
                    Box(Modifier.weight(1f)) { field("Year", year, { year = it.filter { c -> c.isDigit() }.take(4) }, number = true) }
                    Box(Modifier.weight(if (target.album) 2f else 1.4f)) { field("Genre", genre, { genre = it }) }
                }
                Spacer(Modifier.height(14.dp))
                Button(
                    {
                        if (saving) return@Button
                        val pi = MediaStore.createWriteRequest(app.contentResolver, mp3s.map { it.uri })
                        permission.launch(IntentSenderRequest.Builder(pi.intentSender).build())
                    },
                    Modifier.fillMaxWidth().height(52.dp), enabled = dirty && loaded != null && !saving,
                    colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color.Black),
                ) { Text(if (saving) "Saving…" else if (target.album) "Save ${plural(mp3s.size, "song")}" else "Save", style = Type.Body.copy(color = Color.Black)) }
                Text("Android asks you to allow the change. Lyrics and other tags in the file are kept.", style = Type.Sub, modifier = Modifier.padding(top = 8.dp))
            }

            if (!target.album) {
                Text("DETAILS", style = Type.Tiny, modifier = Modifier.padding(top = 20.dp, bottom = 6.dp))
                val i = info
                @Composable fun row(k: String, v: String) = Row(Modifier.padding(vertical = 3.dp)) {
                    Text(k, style = Type.Sub, modifier = Modifier.width(110.dp)); Text(v, style = Type.Body)
                }
                if (i != null) {
                    row("File", i.name)
                    row("Folder", i.path.trimEnd('/'))
                    row("Format", i.mime.substringAfter('/').uppercase().replace("MPEG", "MP3") + if (i.bitrate > 0) " · ${i.bitrate / 1000} kbps" else "")
                    row("Size", "%.1f MB".format(i.size / 1_048_576.0))
                }
                row("Length", fmt(first.durationMs))
                @Suppress("UNUSED_VARIABLE") val v = Store.version
                row("Plays", "${Store.plays(first.id)}")
                row("Listened", fmtListen(Store.listenedMs(first.id)))
            }
        }
    }
}
