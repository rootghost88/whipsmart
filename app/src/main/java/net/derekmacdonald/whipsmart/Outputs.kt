package net.derekmacdonald.whipsmart

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Where the sound is going right now: a stable [key] (for per-device settings) and a friendly [name]. */
data class Output(val key: String, val name: String)

/**
 * Follows the phone's audio output (Bluetooth earbuds, USB/wired headphones, the speaker) and tells [Eq]
 * when it changes, so each pair of headphones can keep its own EQ.
 */
object Outputs {
    val SPEAKER = Output("speaker", "Phone speaker")
    var current by mutableStateOf(SPEAKER); private set
    private var am: AudioManager? = null
    /** Called on the main thread when the output changes (not for the first reading at start-up). */
    var onChange: ((old: Output, new: Output) -> Unit)? = null
    private var started = false

    val Output.isHeadphones get() = key != "speaker" && key != "hdmi"

    private val cb = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) = update()
        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) = update()
    }

    fun attach(ctx: Context) {
        if (am != null) return
        val m = ctx.applicationContext.getSystemService(AudioManager::class.java) ?: return
        am = m
        update()
        m.registerAudioDeviceCallback(cb, Handler(Looper.getMainLooper()))
    }

    private fun rank(d: AudioDeviceInfo): Pair<Int, Output>? {
        val n = d.productName?.toString()?.trim().orEmpty()
        return when (d.type) {
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_BLE_SPEAKER ->
                4 to Output("bt:$n", n.ifEmpty { "Bluetooth" })
            AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE ->
                3 to Output("usb:$n", n.ifEmpty { "USB audio" })
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET ->
                2 to Output("wired", "Wired headphones")
            AudioDeviceInfo.TYPE_HDMI -> 1 to Output("hdmi", "HDMI")
            else -> null
        }
    }

    private fun update() {
        val m = am ?: return
        val best = m.getDevices(AudioManager.GET_DEVICES_OUTPUTS).mapNotNull { rank(it) }.maxByOrNull { it.first }?.second ?: SPEAKER
        if (best == current && Eq.deviceKey == best.key) { started = true; return }
        val old = current
        current = best
        Eq.switchDevice(best.key)
        if (started && old != best) onChange?.invoke(old, best)
        started = true
    }
}
