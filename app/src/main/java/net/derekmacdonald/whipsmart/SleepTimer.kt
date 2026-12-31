@file:Suppress("UnsafeOptInUsageError")

package net.derekmacdonald.whipsmart

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Pauses playback after a delay (with a gentle 12 s fade) or at the end of the current track. */
object SleepTimer {
    private const val FADE_MS = 12_000L
    private val h = Handler(Looper.getMainLooper())
    /** uptimeMillis when playback stops, or 0 if no timed sleep. */
    var endsAt by mutableLongStateOf(0L); private set
    var endOfTrack by mutableStateOf(false); private set
    private var baseVolume = 1f
    private var fading = false

    val active get() = endsAt > 0 || endOfTrack

    fun start(minutes: Int) {
        cancel()
        endsAt = SystemClock.uptimeMillis() + minutes * 60_000L
        h.postAtTime(fadeTick, endsAt - FADE_MS)
    }

    fun atEndOfTrack() {
        cancel()
        endOfTrack = true
        PlaybackService.player?.pauseAtEndOfMediaItems = true
    }

    fun cancel() {
        h.removeCallbacks(fadeTick)
        if (fading) PlaybackService.player?.volume = baseVolume
        fading = false
        endsAt = 0L
        if (endOfTrack) PlaybackService.player?.pauseAtEndOfMediaItems = false
        endOfTrack = false
    }

    /** Called by the service when ExoPlayer paused itself at the end of a track. */
    fun fired() { if (endOfTrack) cancel() }

    private val fadeTick = object : Runnable {
        override fun run() {
            val p = PlaybackService.player ?: run { cancel(); return }
            if (!fading) { fading = true; baseVolume = p.volume }
            val left = endsAt - SystemClock.uptimeMillis()
            if (left <= 0) {
                p.pause(); p.volume = baseVolume; fading = false; cancel()
                return
            }
            p.volume = baseVolume * (left.toFloat() / FADE_MS).coerceIn(0f, 1f)
            h.postDelayed(this, 200)
        }
    }
}
