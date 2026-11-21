package com.groovebox.midi

import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import java.util.IdentityHashMap
import javax.sound.midi.MidiDevice
import javax.sound.midi.MidiMessage
import javax.sound.midi.MidiSystem
import javax.sound.midi.MidiUnavailableException
import javax.sound.midi.Receiver
import javax.sound.midi.ShortMessage
import javax.sound.midi.SysexMessage
import javax.sound.midi.Transmitter

actual class MidiManager(private val onMessageReceived: (ByteArray, String?) -> Unit) {
    private data class Entry(
        val info: MidiDeviceInfo,
        val device: MidiDevice,
        val transmitter: Transmitter?,
        val receiver: Receiver?
    )

    private val _midiLog = mutableStateOf("MIDI: Desktop Init...")
    private val _deviceName = mutableStateOf("Searching...")
    private val _devices = mutableStateOf<List<MidiDeviceInfo>>(emptyList())
    private val _deviceActivity = mutableStateOf<Map<String, Long>>(emptyMap())

    actual val midiLog: State<String> = _midiLog
    actual val deviceName: State<String> = _deviceName
    actual val devices: State<List<MidiDeviceInfo>> = _devices
    actual val deviceActivity: State<Map<String, Long>> = _deviceActivity

    // BLE MIDI pairing is implemented on Android only. Desktop MIDI backends
    // (CoreMIDI/ALSA/WinMM) already surface BLE MIDI devices as normal ports.
    actual val bleSupported: Boolean = false
    private val _bleScanning = mutableStateOf(false)
    private val _bleScanResults = mutableStateOf<List<BleMidiDevice>>(emptyList())
    private val _bleConnecting = mutableStateOf<String?>(null)
    private val _blePermissionMissing = mutableStateOf(false)
    private val _bleError = mutableStateOf<String?>(null)
    actual val bleScanning: State<Boolean> = _bleScanning
    actual val bleScanResults: State<List<BleMidiDevice>> = _bleScanResults
    actual val bleConnecting: State<String?> = _bleConnecting
    actual val blePermissionMissing: State<Boolean> = _blePermissionMissing
    actual val bleError: State<String?> = _bleError

    private val registry = mutableMapOf<String, Entry>()
    private val lastActivityByDevice = java.util.concurrent.ConcurrentHashMap<String, Long>()
    @Volatile
    private var isClosed = false

    private fun runOnUi(block: () -> Unit) {
        if (javax.swing.SwingUtilities.isEventDispatchThread()) {
            block()
        } else {
            javax.swing.SwingUtilities.invokeLater(block)
        }
    }

    private fun logToUi(msg: String) {
        runOnUi {
            val lines = _midiLog.value.split("\n").takeLast(14).toMutableList()
            lines.add(msg)
            _midiLog.value = lines.joinToString("\n")
        }
    }

    @Volatile
    private var scanRequested = true

    private val scanThread: Thread = Thread {
        var lastScan = 0L
        while (!isClosed && !Thread.currentThread().isInterrupted) {
            try {
                val now = System.currentTimeMillis()
                if (scanRequested || now - lastScan >= 3000) {
                    scanRequested = false
                    lastScan = now
                    scanDevices()
                }
                Thread.sleep(200)
            } catch (e: InterruptedException) {
                break
            } catch (e: Exception) {
                // Ignore and retry
            }
        }
    }.apply {
        isDaemon = true
        name = "LoomMidiScan"
        start()
    }

    private fun stableId(info: javax.sound.midi.MidiDevice.Info): String {
        val parts = listOf(info.name, info.vendor, info.version, info.description)
            .filter { !it.isNullOrBlank() }
        return if (parts.isEmpty()) "desktop-midi-${info.hashCode()}" else parts.joinToString("|")
    }

    private data class DeviceMeta(
        val info: javax.sound.midi.MidiDevice.Info,
        val id: String,
        val displayName: String,
        val canInput: Boolean,
        val canOutput: Boolean
    )

    /**
     * Java Sound exposes one IAC bus as two separate devices with the same
     * name: one input-only and one output-only. A name-only id collapses them,
     * so the second one is never registered. Give duplicate names a direction
     * suffix, preferring the output endpoint for the bare id so existing output
     * routing keeps its id.
     */
    private fun assignDeviceMetas(
        infos: List<javax.sound.midi.MidiDevice.Info>
    ): List<DeviceMeta> {
        val caps = IdentityHashMap<javax.sound.midi.MidiDevice.Info, Pair<Boolean, Boolean>>()

        fun capsOf(info: javax.sound.midi.MidiDevice.Info): Pair<Boolean, Boolean> =
            caps.getOrPut(info) {
                try {
                    val device = MidiSystem.getMidiDevice(info)
                    (device.maxTransmitters != 0) to (device.maxReceivers != 0)
                } catch (e: Exception) {
                    false to false
                }
            }

        val ports = infos.map { info ->
            val (canInput, canOutput) = capsOf(info)
            DesktopMidiPort(stableId(info), info.name, canInput, canOutput)
        }
        val ids = assignDesktopMidiIds(ports)

        return infos.mapIndexed { i, info ->
            val port = ports[i]
            val duplicate = ports.count { it.baseId == port.baseId } > 1
            val tag = when {
                port.canInput && port.canOutput -> "IN/OUT"
                port.canInput -> "IN"
                else -> "OUT"
            }
            DeviceMeta(
                info = info,
                id = ids[i],
                displayName = if (duplicate) "${port.name} ($tag)" else port.name,
                canInput = port.canInput,
                canOutput = port.canOutput
            )
        }
    }

    /**
     * Java Sound lists software endpoints next to real hardware. Opening the
     * Gervill soft-synth grabs an audio line (which can hang for seconds on
     * macOS) and it is never a useful MIDI destination, so skip those.
     */
    private fun isSoftwareDevice(info: javax.sound.midi.MidiDevice.Info): Boolean {
        val text = listOf(info.name, info.vendor, info.description)
            .filterNotNull()
            .joinToString(" ")
            .lowercase()
        return text.contains("gervill") ||
            text.contains("software midi synthesizer") ||
            text.contains("software sequencer") ||
            text.contains("real time sequencer")
    }

    @Synchronized
    private fun scanDevices() {
        try {
            val infos = MidiSystem.getMidiDeviceInfo().filterNot { isSoftwareDevice(it) }
            val metas = assignDeviceMetas(infos)
            val presentIds = metas.map { it.id }.toSet()

            registry.keys.toList().filter { it !in presentIds }.forEach { id ->
                val name = registry[id]?.info?.name ?: id
                closeEntry(id)
                logToUi("Disconnected: $name")
            }

            metas.forEach { meta ->
                val id = meta.id
                if (registry.containsKey(id)) return@forEach
                if (!meta.canInput && !meta.canOutput) return@forEach

                try {
                    val device = MidiSystem.getMidiDevice(meta.info)
                    device.open()
                    val transmitter = if (meta.canInput) device.transmitter else null
                    val receiver = if (meta.canOutput) {
                        try { device.receiver } catch (e: MidiUnavailableException) { null }
                    } else null

                    transmitter?.receiver = object : Receiver {
                        override fun send(message: MidiMessage, timeStamp: Long) {
                            handleIncoming(id, message.message)
                        }

                        override fun close() {}
                    }

                    registry[id] = Entry(
                        info = MidiDeviceInfo(
                            id = id,
                            name = meta.displayName,
                            vendor = meta.info.vendor,
                            isInput = meta.canInput,
                            isOutput = meta.canOutput
                        ),
                        device = device,
                        transmitter = transmitter,
                        receiver = receiver
                    )
                    val name = meta.displayName
                    runOnUi { _deviceName.value = name }
                    logToUi(
                        "Connected: $name " +
                            "(${if (meta.canInput) "IN" else ""}${if (meta.canOutput) "OUT" else ""})"
                    )
                } catch (e: Exception) {
                    logToUi("Skip ${meta.displayName}: ${e.message}")
                }
            }
            publishDevices()
        } catch (e: Exception) {
            logToUi("Scan Error: ${e.message}")
        }
    }

    @Synchronized
    private fun closeEntry(id: String) {
        val entry = registry.remove(id) ?: return
        runCatching { entry.transmitter?.close() }
        runCatching { entry.receiver?.close() }
        runCatching { entry.device.close() }
        lastActivityByDevice.remove(id)
        runOnUi { _deviceActivity.value = _deviceActivity.value - id }
    }

    private fun publishDevices() {
        val list = registry.values
            .map { it.info }
            .sortedBy { it.name.lowercase() }
        runOnUi { _devices.value = list }
    }

    private fun markActivity(deviceId: String) {
        val now = System.currentTimeMillis()
        val previous = lastActivityByDevice[deviceId] ?: 0L
        if (now - previous > 400) {
            lastActivityByDevice[deviceId] = now
            runOnUi { _deviceActivity.value = _deviceActivity.value + (deviceId to now) }
        }
    }

    private fun handleIncoming(deviceId: String, message: ByteArray) {
        if (message.isEmpty()) return
        val config = MidiConfigStore.configFor(deviceId)
        if (!config.enabled || config.ignoreIncoming) return
        if (config.receiveChannel in 1..16 &&
            !MidiFilters.matchesChannel(message, config.receiveChannel)) return

        markActivity(deviceId)
        onMessageReceived(message, deviceId)
    }

    private fun toMidiMessage(data: ByteArray): MidiMessage? {
        if (data.isEmpty()) return null
        val status = data[0].toInt() and 0xFF
        val d1 = (data.getOrNull(1)?.toInt() ?: 0) and 0x7F
        val d2 = (data.getOrNull(2)?.toInt() ?: 0) and 0x7F
        return try {
            when {
                status == 0xF0 -> {
                    val sysex = SysexMessage()
                    sysex.setMessage(data, data.size)
                    sysex
                }
                status >= 0xF8 -> {
                    val msg = ShortMessage()
                    msg.setMessage(status)
                    msg
                }
                status == 0xF1 || status == 0xF3 || status == 0xF2 -> {
                    val msg = ShortMessage()
                    msg.setMessage(status, d1, d2)
                    msg
                }
                status in 0x80..0xEF -> {
                    val msg = ShortMessage()
                    msg.setMessage(status, d1, d2)
                    msg
                }
                else -> null
            }
        } catch (e: Exception) {
            null
        }
    }

    @Synchronized
    private fun sendToDevice(deviceId: String, message: MidiMessage) {
        val config = MidiConfigStore.configFor(deviceId)
        if (!config.enabled || config.muteOutgoing || config.sendChannel == 0) return
        val entry = registry[deviceId] ?: return
        val receiver = entry.receiver ?: return

        val payload = if (config.sendChannel in 1..16 && message.length >= 1 &&
            (message.message[0].toInt() and 0xFF) < 0xF0) {
            toMidiMessage(MidiFilters.remapChannel(message.message, config.sendChannel))
        } else {
            message
        } ?: return

        runCatching {
            receiver.send(payload, -1)
            markActivity(deviceId)
        }.onFailure { logToUi("Send Error: ${it.message}") }
    }

    @Synchronized
    actual fun sendMidi(data: ByteArray) {
        val message = toMidiMessage(data) ?: return
        registry.keys.toList().forEach { sendToDevice(it, message) }
    }

    @Synchronized
    actual fun sendMidiTo(deviceId: String?, data: ByteArray) {
        val message = toMidiMessage(data) ?: return
        if (deviceId == null) {
            sendMidi(data)
        } else {
            sendToDevice(deviceId, message)
        }
    }

    @Synchronized
    actual fun hasOutputDevices(): Boolean = registry.values.any { it.receiver != null }

    actual fun refreshDevices() {
        // Never scan inline: the refresh button runs on the UI thread and
        // opening ports can block. The scan thread picks this up immediately.
        scanRequested = true
    }

    actual fun startBleScan() = Unit
    actual fun stopBleScan() = Unit
    actual fun connectBleDevice(address: String) = Unit
    actual fun disconnectBleDevice(address: String) = Unit
    actual fun refreshBlePermissionState() = Unit
    actual fun requiredBlePermissions(): Array<String> = emptyArray()
    actual fun clearBleError() {
        _bleError.value = null
    }

    @Synchronized
    actual fun close() {
        isClosed = true
        scanThread.interrupt()
        registry.keys.toList().forEach { closeEntry(it) }
        lastActivityByDevice.clear()
        runOnUi {
            _devices.value = emptyList()
            _deviceActivity.value = emptyMap()
        }
    }
}
