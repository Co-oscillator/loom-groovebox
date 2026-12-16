package com.groovebox.audio

/**
 * One selectable audio output for Loom's synthesiser output.
 *
 * [id] is the platform output-device identifier; 0 always means the system
 * default output. Android IDs come from `AudioDeviceInfo.getId()`.
 */
data class AudioOutputDevice(
    val id: Int,
    val name: String,
    val typeLabel: String = "",
    val isUsb: Boolean = false
)

/**
 * Platform audio-output routing.
 *
 * Android currently supports explicit output selection (Oboe `setDeviceId`);
 * other platforms keep the system default.
 */
expect object AudioOutputManager {
    /** Currently available output devices, with system default (id 0) first. */
    fun listOutputDevices(): List<AudioOutputDevice>

    /** Currently resolved output device id (0 = system default). */
    fun selectedDeviceId(): Int

    /**
     * Persist a selection. Pass 0 for system default. Returns false if [id]
     * is not currently available.
     */
    fun selectDevice(id: Int): Boolean
}
