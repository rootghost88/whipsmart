package net.derekmacdonald.whipsmart

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.provider.MediaStore
import android.util.LruCache
import android.util.Size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.palette.graphics.Palette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors

/** Album / track artwork via MediaStore thumbnails, cached by byte size. */
object ArtCache {
    private val cache = object : LruCache<String, ImageBitmap>((Runtime.getRuntime().maxMemory() / 6).toInt()) {
        override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * 4
    }
    private val missing = java.util.Collections.synchronizedSet(HashSet<String>())
    val io = Executors.newFixedThreadPool(3).asCoroutineDispatcher()

    fun key(t: Track, px: Int, perTrack: Boolean) = (if (perTrack) "t${t.id}" else "a${t.albumId}") + ":" + if (px > 400) 1024 else 320

    /** Forget everything (after tags or covers change). */
    fun clear() { cache.evictAll(); missing.clear() }

    fun peek(k: String): ImageBitmap? = cache.get(k)
    fun isMissing(k: String) = k in missing

    fun load(ctx: Context, t: Track, px: Int, perTrack: Boolean): ImageBitmap? {
        val k = key(t, px, perTrack)
        cache.get(k)?.let { return it }
        if (k in missing) return null
        val sz = if (px > 400) 1024 else 320
        val albumUri = ContentUris.withAppendedId(MediaStore.Audio.Albums.EXTERNAL_CONTENT_URI, t.albumId)
        val uris = if (perTrack) listOf(t.uri, albumUri) else listOf(albumUri, t.uri)
        var bmp: Bitmap? = null
        for (u in uris) {
            bmp = runCatching { ctx.contentResolver.loadThumbnail(u, Size(sz, sz), null) }.getOrNull()
            if (bmp != null) break
        }
        val img = bmp?.asImageBitmap()
        if (img == null) missing += k else cache.put(k, img)
        return img
    }
}

/** Artwork for [track] (null while loading or when there is none). perTrack = embedded art of that song first. */
@Composable
fun rememberArt(track: Track?, px: Int, perTrack: Boolean = false): ImageBitmap? {
    val ctx = LocalContext.current.applicationContext
    val k = track?.let { ArtCache.key(it, px, perTrack) }
    var img by remember(k) { mutableStateOf(k?.let { ArtCache.peek(it) }) }
    LaunchedEffect(k) {
        if (img == null && track != null && !ArtCache.isMissing(k!!)) {
            img = withContext(ArtCache.io) { ArtCache.load(ctx, track, px, perTrack) }
        }
    }
    return img
}

private val accentCache = LruCache<ImageBitmap, Color>(64)

/** A bright, saturated colour pulled from the artwork, for theming the player around it. */
@Composable
fun rememberAccent(img: ImageBitmap?, fallback: Color): Color {
    val c by produceState(img?.let { accentCache.get(it) } ?: fallback, img) {
        if (img == null) { value = fallback; return@produceState }
        accentCache.get(img)?.let { value = it; return@produceState }
        value = withContext(Dispatchers.Default) {
            val bmp = img.asAndroidBitmapSafe() ?: return@withContext fallback
            val p = Palette.from(bmp).maximumColorCount(16).generate()
            val sw = p.vibrantSwatch ?: p.lightVibrantSwatch ?: p.mutedSwatch ?: p.dominantSwatch
            sw?.let { brighten(it.hsl) } ?: fallback
        }.also { accentCache.put(img, it) }
    }
    return c
}

private fun ImageBitmap.asAndroidBitmapSafe(): Bitmap? = runCatching { this.asAndroidBitmap() }.getOrNull()

private fun brighten(hsl: FloatArray): Color {
    val h = hsl[0]
    val s = hsl[1].coerceIn(0.45f, 0.9f)
    val l = hsl[2].coerceIn(0.58f, 0.72f)
    return Color(androidx.core.graphics.ColorUtils.HSLToColor(floatArrayOf(h, s, l)))
}
