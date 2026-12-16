package com.groovebox.audio

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager

private var audioOutputAppContext: Context? = null

/** Called once from MainActivity.onCreate before UI/native audio starts. */
fun initAndroidAudioOutput(context: Context) {
    audioOutputAppContext = context.applicationContext
}

actual object AudioOutputManager {
    private const val PREFS_NAME = "GrooveboxPrefs"
    private const val KEY_PREFERRED_DEVICE = "audio_output_device_key"
    private const val KEY_PREFERRED_NAME = "audio_output_device_name"
    private const val KEY_LAST_ID = "audio_output_device_id"

    private fun audioManager(): AudioManager? =
        audioOutputAppContext?.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    private fun outputDevices(): List<AudioDeviceInfo> {
        val am = audioManager() ?: return emptyList()
        return try {
            am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).toList()
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun typeLabel(type: Int): String = when (type) {
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "Speaker"
        AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> "Earpiece"
        AudioDeviceInfo.TYPE_WIRED_HEADSET -> "Wired headset"
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> "Wired headphones"
        AudioDeviceInfo.TYPE_LINE_ANALOG -> "Line analog"
        AudioDeviceInfo.TYPE_LINE_DIGITAL -> "Line digital"
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "Bluetooth SCO"
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "Bluetooth A2DP"
        AudioDeviceInfo.TYPE_HDMI -> "HDMI"
        AudioDeviceInfo.TYPE_HDMI_ARC -> "HDMI ARC"
        AudioDeviceInfo.TYPE_HDMI_EARC -> "HDMI eARC"
        AudioDeviceInfo.TYPE_USB_DEVICE -> "USB device"
        AudioDeviceInfo.TYPE_USB_HEADSET -> "USB headset"
        AudioDeviceInfo.TYPE_USB_ACCESSORY -> "USB accessory"
        AudioDeviceInfo.TYPE_DOCK -> "Dock"
        AudioDeviceInfo.TYPE_AUX_LINE -> "Aux line"
        AudioDeviceInfo.TYPE_TELEPHONY -> "Telephony"
        AudioDeviceInfo.TYPE_BLE_HEADSET -> "Bluetooth LE headset"
        AudioDeviceInfo.TYPE_BLE_SPEAKER -> "Bluetooth LE speaker"
        AudioDeviceInfo.TYPE_BLE_BROADCAST -> "Bluetooth LE broadcast"
        else -> "Audio output"
    }

    private fun isUsbType(type: Int): Boolean =
        type == AudioDeviceInfo.TYPE_USB_DEVICE ||
            type == AudioDeviceInfo.TYPE_USB_HEADSET ||
            type == AudioDeviceInfo.TYPE_USB_ACCESSORY

    private fun deviceKey(d: AudioDeviceInfo): String {
        val product = d.productName?.toString()?.trim().orEmpty()
        return "${d.type}|$product"
    }

    private fun displayName(d: AudioDeviceInfo): String {
        val product = d.productName?.toString()?.trim().orEmpty()
        val type = typeLabel(d.type)
        return if (product.isEmpty() || product.equals(type, ignoreCase = true)) type else product
    }

    actual fun listOutputDevices(): List<AudioOutputDevice> {
        val out = mutableListOf(
            AudioOutputDevice(
                id = 0,
                name = "System default",
                typeLabel = "Automatic routing",
                isUsb = false
            )
        )
        val seen = HashSet<Int>()
        for (d in outputDevices()) {
            if (!seen.add(d.id)) continue
            out.add(
                AudioOutputDevice(
                    id = d.id,
                    name = displayName(d),
                    typeLabel = typeLabel(d.type),
                    isUsb = isUsbType(d.type)
                )
            )
        }
        return out
    }

    actual fun selectedDeviceId(): Int {
        val ctx = audioOutputAppContext ?: return 0
        val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val key = prefs.getString(KEY_PREFERRED_DEVICE, null) ?: return 0
        val match = outputDevices().firstOrNull { deviceKey(it) == key }
        if (match != null) {
            prefs.edit().putInt(KEY_LAST_ID, match.id).apply()
            return match.id
        }
        // Keep the stored preference key so the device can be resolved again
        // after it is reconnected; use system default until then.
        return 0
    }

    actual fun selectDevice(id: Int): Boolean {
        val ctx = audioOutputAppContext ?: return id == 0
        val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (id == 0) {
            prefs.edit()
                .remove(KEY_PREFERRED_DEVICE)
                .remove(KEY_PREFERRED_NAME)
                .putInt(KEY_LAST_ID, 0)
                .apply()
            return true
        }
        val device = outputDevices().firstOrNull { it.id == id } ?: return false
        prefs.edit()
            .putString(KEY_PREFERRED_DEVICE, deviceKey(device))
            .putString(KEY_PREFERRED_NAME, displayName(device))
            .putInt(KEY_LAST_ID, id)
            .apply()
        return true
    }
}
