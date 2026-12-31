package net.derekmacdonald.whipsmart

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.Size
import android.view.KeyEvent
import android.widget.RemoteViews
import java.util.concurrent.Executors

/** Home-screen player: artwork, title, prev / play-pause / next. */
class WhipWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) = Widget.push(context)
}

object Widget {
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private var artKey: String? = null
    private var art: Bitmap? = null

    /** Redraw every widget from the live player (or the last saved state when nothing is running). Main thread. */
    fun push(ctx: Context) {
        val app = ctx.applicationContext
        val mgr = AppWidgetManager.getInstance(app)
        val ids = mgr.getAppWidgetIds(ComponentName(app, WhipWidget::class.java))
        if (ids.isEmpty()) return
        val prefs = app.getSharedPreferences("whipsmart", Context.MODE_PRIVATE)
        val p = PlaybackService.player
        val item = p?.currentMediaItem
        val md = item?.mediaMetadata
        val title = md?.title?.toString() ?: prefs.getString("wTitle", null) ?: "Whipsmart"
        val artist = md?.artist?.toString() ?: prefs.getString("wArtist", null) ?: "Tap to start the music"
        val trackId = item?.mediaId ?: prefs.getString("wId", null)
        val albumUri = md?.artworkUri
        val playing = p?.isPlaying == true
        if (item != null) prefs.edit().putString("wTitle", title).putString("wArtist", artist).putString("wId", trackId).apply()

        render(app, mgr, ids, title, artist, playing, if (artKey == trackId) art else null)
        if (trackId != null && artKey != trackId) {
            io.execute {
                val bmp = loadArt(app, trackId, albumUri)
                main.post {
                    artKey = trackId; art = bmp
                    render(app, mgr, ids, title, artist, PlaybackService.player?.isPlaying == true, bmp)
                }
            }
        }
    }

    private fun loadArt(ctx: Context, id: String, albumUri: Uri?): Bitmap? {
        val track = id.toLongOrNull()?.let { ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, it) }
        for (u in listOfNotNull(track, albumUri)) {
            runCatching { return ctx.contentResolver.loadThumbnail(u, Size(256, 256), null) }
        }
        return null
    }

    private fun render(ctx: Context, mgr: AppWidgetManager, ids: IntArray, title: String, artist: String, playing: Boolean, bmp: Bitmap?) {
        val v = RemoteViews(ctx.packageName, R.layout.widget)
        v.setTextViewText(R.id.w_title, title)
        v.setTextViewText(R.id.w_artist, artist)
        if (bmp != null) v.setImageViewBitmap(R.id.w_art, bmp) else v.setImageViewResource(R.id.w_art, R.drawable.ic_launcher)
        v.setImageViewResource(R.id.w_play, if (playing) R.drawable.w_pause else R.drawable.w_play)
        v.setOnClickPendingIntent(R.id.w_play, button(ctx, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE))
        v.setOnClickPendingIntent(R.id.w_next, button(ctx, KeyEvent.KEYCODE_MEDIA_NEXT))
        v.setOnClickPendingIntent(R.id.w_prev, button(ctx, KeyEvent.KEYCODE_MEDIA_PREVIOUS))
        v.setOnClickPendingIntent(
            R.id.w_root,
            PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT),
        )
        mgr.updateAppWidget(ids, v)
    }

    /** Media-button intent straight to the service; Media3 handles it (and resumes the last queue if needed). */
    private fun button(ctx: Context, code: Int): PendingIntent {
        val i = Intent(Intent.ACTION_MEDIA_BUTTON).setClass(ctx, PlaybackService::class.java)
            .putExtra(Intent.EXTRA_KEY_EVENT, KeyEvent(KeyEvent.ACTION_DOWN, code))
        return PendingIntent.getForegroundService(ctx, code, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }
}
