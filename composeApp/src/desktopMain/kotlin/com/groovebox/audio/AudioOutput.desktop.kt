package com.groovebox.audio

actual object AudioOutputManager {
    actual fun listOutputDevices(): List<AudioOutputDevice> =
        listOf(AudioOutputDevice(id = 0, name = "System default", typeLabel = "Desktop audio"))

    actual fun selectedDeviceId(): Int = 0

    actual fun selectDevice(id: Int): Boolean = id == 0
}
