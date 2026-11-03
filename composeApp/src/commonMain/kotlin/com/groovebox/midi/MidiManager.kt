package com.groovebox.midi

import androidx.compose.runtime.State

/** A BLE MIDI peripheral found while scanning. */
data class BleMidiDevice(
    val address: String,
    val name: String,
    val rssi: Int = 0
)

/** Stable device id for a BLE MIDI peripheral. */
fun bleDeviceId(address: String): String = "ble:$address"

fun isBleDeviceId(id: String): Boolean = id.startsWith("ble:")

fun bleAddressFromId(id: String): String = id.removePrefix("ble:")

expect class MidiManager {
    val midiLog: State<String>
    val deviceName: State<String>

    /** Currently attached ports, in a stable order. */
    val devices: State<List<MidiDeviceInfo>>

    /** deviceId -> last activity timestamp (ms). Used for UI activity dots. */
    val deviceActivity: State<Map<String, Long>>

    /** BLE MIDI is available on this platform/device. */
    val bleSupported: Boolean

    /** A BLE scan is running. */
    val bleScanning: State<Boolean>

    /** BLE MIDI peripherals found by the current scan. */
    val bleScanResults: State<List<BleMidiDevice>>

    /** Address currently being opened, or null. */
    val bleConnecting: State<String?>

    /** Runtime Bluetooth permission still needs to be granted. */
    val blePermissionMissing: State<Boolean>

    /** Last BLE error to show in the pairing UI. */
    val bleError: State<String?>

    /** Broadcast to every enabled output port. */
    fun sendMidi(data: ByteArray)

    /**
     * Send to one device id, or broadcast when [deviceId] is null.
     * Per-device channel remap / mute / disable still applies.
     */
    fun sendMidiTo(deviceId: String?, data: ByteArray)

    /** Re-enumerate devices (hotplug is also handled automatically). */
    fun refreshDevices()

    /** True when at least one device has a usable MIDI output. Thread-safe. */
    fun hasOutputDevices(): Boolean

    /** Start scanning for BLE MIDI peripherals. */
    fun startBleScan()

    fun stopBleScan()

    /** Open a BLE MIDI peripheral by its Bluetooth address. */
    fun connectBleDevice(address: String)

    fun disconnectBleDevice(address: String)

    /** Re-check runtime Bluetooth permissions (call after the permission dialog). */
    fun refreshBlePermissionState()

    /** Android runtime permissions needed before scanning (empty elsewhere). */
    fun requiredBlePermissions(): Array<String>

    fun clearBleError()

    fun close()
}
