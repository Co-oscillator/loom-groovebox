package com.groovebox.midi

import android.Manifest
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.media.midi.*
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import android.util.Log
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import java.util.UUID

actual class MidiManager(
    context: Context,
    private val onMessageReceived: (ByteArray, String?) -> Unit
) {
    private val appContext = context.applicationContext
    private val midiManager = context.getSystemService(Context.MIDI_SERVICE) as? android.media.midi.MidiManager
    private val bluetoothManager =
        context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager

    private data class DeviceEntry(
        val id: String,
        val info: android.media.midi.MidiDeviceInfo,
        val device: MidiDevice,
        val incoming: List<MidiOutputPort>, // data FROM the device
        val outgoing: List<MidiInputPort>   // data TO the device
    )

    private val registry = mutableMapOf<String, DeviceEntry>()
    private val pendingMessages = mutableListOf<ByteArray>()

    // --- LOOPBACK FILTERING ---
    private data class SentMessage(val data: ByteArray, val timestamp: Long) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is SentMessage) return false
            return data.contentEquals(other.data)
        }

        override fun hashCode(): Int = data.contentHashCode()
    }

    private val recentSentMessages = mutableListOf<SentMessage>()
    private val MAX_SENT_CACHE = 512
    private val LOOPBACK_THRESHOLD_MS = 200L

    private val _midiLog = mutableStateOf("MIDI: Init...")
    private val _deviceName = mutableStateOf("Searching...")
    private val _devices = mutableStateOf<List<MidiDeviceInfo>>(emptyList())
    private val _deviceActivity = mutableStateOf<Map<String, Long>>(emptyMap())

    // --- BLE MIDI ---
    // Android's MIDI service implements the BLE MIDI GATT layer; openBluetoothDevice()
    // turns a peripheral into a normal MidiDevice. We only scan, open, and keep the
    // returned MidiDevice alive.
    private val _bleScanning = mutableStateOf(false)
    private val _bleScanResults = mutableStateOf<List<BleMidiDevice>>(emptyList())
    private val _bleConnecting = mutableStateOf<String?>(null)
    private val _blePermissionMissing = mutableStateOf(true)
    private val _bleError = mutableStateOf<String?>(null)
    private val bleScanResultsByAddress = linkedMapOf<String, BleMidiDevice>()
    private val bleOpenDevices = mutableMapOf<String, MidiDevice>()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val lastActivityByDevice = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private var deviceCallback: android.media.midi.MidiManager.DeviceCallback? = null
    private val bleScanTimeout = Runnable { stopBleScan() }
    private val bleConnectTimeout = Runnable { _bleConnecting.value = null }
    private var autoConnectAttempted = false

    private inline fun runOnMain(crossinline block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post { block() }
        }
    }

    private val bleScanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            handleBleScanResult(result)
        }

        override fun onBatchScanResults(results: MutableList<ScanResult>) {
            results.forEach { handleBleScanResult(it) }
        }

        override fun onScanFailed(errorCode: Int) {
            _bleScanning.value = false
            mainHandler.removeCallbacks(bleScanTimeout)
            _bleError.value = "Bluetooth scan failed (code $errorCode)"
            logToUi("Bluetooth scan failed: $errorCode")
        }
    }

    private val blePrefs = appContext.getSharedPreferences("loom_ble_midi", Context.MODE_PRIVATE)

    private companion object {
        val BLE_MIDI_SERVICE_UUID: UUID = UUID.fromString("03B80E5A-EDE8-4B33-A751-6CE34EC4C700")
        const val BLE_SCAN_TIMEOUT_MS = 20_000L
        const val BLE_CONNECT_TIMEOUT_MS = 15_000L
        const val KEY_LAST_ADDRESS = "last_address"
        const val KEY_LAST_NAME = "last_name"
    }

    actual val midiLog: State<String> = _midiLog
    actual val deviceName: State<String> = _deviceName
    actual val devices: State<List<MidiDeviceInfo>> = _devices
    actual val deviceActivity: State<Map<String, Long>> = _deviceActivity
    actual val bleSupported: Boolean =
        appContext.packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE) &&
            appContext.packageManager.hasSystemFeature(PackageManager.FEATURE_MIDI)
    actual val bleScanning: State<Boolean> = _bleScanning
    actual val bleScanResults: State<List<BleMidiDevice>> = _bleScanResults
    actual val bleConnecting: State<String?> = _bleConnecting
    actual val blePermissionMissing: State<Boolean> = _blePermissionMissing
    actual val bleError: State<String?> = _bleError

    private fun logToUi(msg: String) {
        runOnMain {
            val current = _midiLog.value.split("\n").takeLast(14).toMutableList()
            current.add(msg)
            _midiLog.value = current.joinToString("\n")
        }
    }

    init {
        MidiConfigStore.load()
        connectExistingDevices()
        val cb = object : android.media.midi.MidiManager.DeviceCallback() {
            override fun onDeviceAdded(device: android.media.midi.MidiDeviceInfo) {
                connectToDevice(device)
            }

            override fun onDeviceRemoved(device: android.media.midi.MidiDeviceInfo) {
                removeDevice(device)
            }
        }
        deviceCallback = cb
        midiManager?.registerDeviceCallback(cb, mainHandler)
        refreshBlePermissionState()
    }

    private fun connectExistingDevices() {
        val all = midiManager?.devices ?: return
        logToUi("MidiManager Init: Found ${all.size} devices")
        all.forEach { connectToDevice(it) }
    }

    @Suppress("DEPRECATION")
    private fun bluetoothDeviceOf(info: android.media.midi.MidiDeviceInfo): BluetoothDevice? =
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                info.properties.getParcelable(
                    android.media.midi.MidiDeviceInfo.PROPERTY_BLUETOOTH_DEVICE,
                    BluetoothDevice::class.java
                )
            } else {
                info.properties.getParcelable(android.media.midi.MidiDeviceInfo.PROPERTY_BLUETOOTH_DEVICE)
            }
        } catch (e: Exception) {
            null
        }

    private fun bleAddress(info: android.media.midi.MidiDeviceInfo): String? =
        if (info.type == android.media.midi.MidiDeviceInfo.TYPE_BLUETOOTH) {
            bluetoothDeviceOf(info)?.address
        } else {
            null
        }

    private fun stableId(info: android.media.midi.MidiDeviceInfo): String {
        bleAddress(info)?.let { return bleDeviceId(it) }
        val props = info.properties
        val name = props.getString(android.media.midi.MidiDeviceInfo.PROPERTY_NAME) ?: "Unknown"
        val manufacturer = props.getString(android.media.midi.MidiDeviceInfo.PROPERTY_MANUFACTURER) ?: ""
        val product = props.getString(android.media.midi.MidiDeviceInfo.PROPERTY_PRODUCT) ?: ""
        val serial = props.getString(android.media.midi.MidiDeviceInfo.PROPERTY_SERIAL_NUMBER) ?: ""
        val parts = listOf(manufacturer, product, name, serial).filter { it.isNotBlank() }
        return if (parts.isEmpty()) "android-midi-$name" else parts.joinToString("|")
    }

    private fun deviceDisplayName(info: android.media.midi.MidiDeviceInfo): String {
        val props = info.properties
        props.getString(android.media.midi.MidiDeviceInfo.PROPERTY_NAME)
            ?.takeIf { it.isNotBlank() }
            ?.let { return it }
        bleAddress(info)?.let { address ->
            runCatching { bluetoothDeviceOf(info)?.name }.getOrNull()
                ?.takeIf { it.isNotBlank() }
                ?.let { return it }
            return address
        }
        return props.getString(android.media.midi.MidiDeviceInfo.PROPERTY_PRODUCT) ?: "Unknown"
    }

    private fun connectToDevice(
        info: android.media.midi.MidiDeviceInfo,
        preOpenedDevice: MidiDevice? = null
    ) {
        val id = stableId(info)
        synchronized(this) {
            if (registry.containsKey(id)) return
        }

        // openBluetoothDevice() already gave us a MidiDevice and it must stay
        // alive; use it directly instead of opening a second client.
        if (preOpenedDevice != null) {
            registerDevice(id, info, preOpenedDevice)
            return
        }

        val mm = midiManager ?: return
        mm.openDevice(info, { device ->
            if (device == null) {
                logToUi("Failed to open: ${deviceDisplayName(info)}")
                return@openDevice
            }
            // Ignore a duplicate open that raced with the registry update.
            synchronized(this@MidiManager) {
                if (registry.containsKey(id)) {
                    device.close()
                    return@openDevice
                }
            }
            // The device may have been unplugged while it was opening. BLE
            // devices are opened through openBluetoothDevice() and may not be
            // listed yet, so only apply this to USB/virtual devices.
            if (info.type != android.media.midi.MidiDeviceInfo.TYPE_BLUETOOTH &&
                mm.devices.none { stableId(it) == id }
            ) {
                device.close()
                return@openDevice
            }
            registerDevice(id, info, device)
        }, Handler(Looper.getMainLooper()))
    }

    private fun registerDevice(
        id: String,
        info: android.media.midi.MidiDeviceInfo,
        device: MidiDevice
    ) {
        val incoming = mutableListOf<MidiOutputPort>()
        val outgoing = mutableListOf<MidiInputPort>()

        // Ports that PROVIDE MIDI (device -> app)
        for (i in 0 until info.outputPortCount) {
            val port = try { device.openOutputPort(i) } catch (e: Exception) { null } ?: continue
            val receiver = object : MidiReceiver() {
                override fun onSend(data: ByteArray, offset: Int, count: Int, timestamp: Long) {
                    val message = data.copyOfRange(offset, offset + count)
                    handleIncoming(id, message)
                }
            }
            if (runCatching { port.connect(receiver) }.isSuccess) {
                incoming.add(port)
            } else {
                runCatching { port.close() }
            }
        }

        // Ports that RECEIVE MIDI (app -> device)
        for (i in 0 until info.inputPortCount) {
            val port = try { device.openInputPort(i) } catch (e: Exception) { null } ?: continue
            outgoing.add(port)
        }

        val entry = DeviceEntry(id, info, device, incoming, outgoing)
        synchronized(this) {
            if (registry.containsKey(id)) {
                runCatching { incoming.forEach { it.close() } }
                runCatching { outgoing.forEach { it.close() } }
                // Keep the openBluetoothDevice() handle alive; it owns the link.
                if (device !in bleOpenDevices.values) device.close()
                return
            }
            registry[id] = entry
            publishDevices()
        }

        val name = deviceDisplayName(info)
        runOnMain { _deviceName.value = name }
        logToUi("Connected: $name")
        Log.i("MidiManager", "Connected $name ($id) in=${incoming.size} out=${outgoing.size}")

        synchronized(this) {
            flushPending(outgoing)
        }
    }

    @Synchronized
    private fun removeDevice(info: android.media.midi.MidiDeviceInfo) {
        val id = stableId(info)
        if (isBleDeviceId(id)) {
            bleOpenDevices.remove(bleAddressFromId(id))?.let { runCatching { it.close() } }
        }
        val entry = registry.remove(id)
        if (entry != null) {
            runCatching { entry.incoming.forEach { it.close() } }
            runCatching { entry.outgoing.forEach { it.close() } }
            runCatching { entry.device.close() }
            lastActivityByDevice.remove(id)
            runOnMain { _deviceActivity.value = _deviceActivity.value - id }
            logToUi("Disconnected: ${deviceDisplayName(info)}")
        }
        publishDevices()
    }

    private fun publishDevices() {
        val list = registry.values.map { entry ->
            MidiDeviceInfo(
                id = entry.id,
                name = deviceDisplayName(entry.info),
                vendor = entry.info.properties
                    .getString(android.media.midi.MidiDeviceInfo.PROPERTY_MANUFACTURER) ?: "",
                isInput = entry.incoming.isNotEmpty(),
                isOutput = entry.outgoing.isNotEmpty()
            )
        }.sortedBy { it.name.lowercase() }
        runOnMain { _devices.value = list }
    }

    private fun markActivity(deviceId: String) {
        val now = System.currentTimeMillis()
        val previous = lastActivityByDevice[deviceId] ?: 0L
        if (now - previous > 400) {
            lastActivityByDevice[deviceId] = now
            runOnMain {
                _deviceActivity.value = _deviceActivity.value + (deviceId to now)
            }
        }
    }

    private fun handleIncoming(deviceId: String, message: ByteArray) {
        if (message.isEmpty()) return
        val config = MidiConfigStore.configFor(deviceId)
        if (!config.enabled || config.ignoreIncoming) return
        if (config.receiveChannel in 1..16 &&
            !MidiFilters.matchesChannel(message, config.receiveChannel)) return

        // Loopback filter: ignore echoes of our own LED/clock output.
        val now = System.currentTimeMillis()
        synchronized(recentSentMessages) {
            val iterator = recentSentMessages.iterator()
            while (iterator.hasNext()) {
                val sent = iterator.next()
                if (now - sent.timestamp > LOOPBACK_THRESHOLD_MS * 2) {
                    iterator.remove()
                    continue
                }
                if (sent.data.contentEquals(message) && (now - sent.timestamp) < LOOPBACK_THRESHOLD_MS) {
                    return
                }
            }
        }

        markActivity(deviceId)
        val status = message[0].toInt() and 0xFF
        if (status != 0xF8 && status != 0xFE) {
            val hex = message.joinToString(" ") { String.format("%02X", it) }
            logToUi("IN: $hex")
        }
        onMessageReceived(message, deviceId)
    }

    private fun flushPending(outgoing: List<MidiInputPort>) {
        if (outgoing.isEmpty() || pendingMessages.isEmpty()) return
        logToUi("Flushing ${pendingMessages.size} msgs...")
        pendingMessages.forEach { msg ->
            outgoing.forEach { port ->
                runCatching { port.send(msg, 0, msg.size) }
            }
        }
        pendingMessages.clear()
    }

    private fun sendToDevice(deviceId: String, message: ByteArray) {
        val config = MidiConfigStore.configFor(deviceId)
        if (!config.enabled || config.muteOutgoing || config.sendChannel == 0) return
        val payload = if (config.sendChannel in 1..16)
            MidiFilters.remapChannel(message, config.sendChannel) else message

        val ports = registry[deviceId]?.outgoing ?: return
        ports.forEach { port ->
            runCatching { port.send(payload, 0, payload.size) }
                .onFailure { logToUi("Send Error: ${it.message}") }
        }
        markActivity(deviceId)
    }

    @Synchronized
    actual fun sendMidi(data: ByteArray) {
        // Cache before sending so a fast echo cannot beat the cache write.
        synchronized(recentSentMessages) {
            recentSentMessages.add(SentMessage(data.copyOf(), System.currentTimeMillis()))
            if (recentSentMessages.size > MAX_SENT_CACHE) recentSentMessages.removeAt(0)
        }

        if (registry.values.none { it.outgoing.isNotEmpty() }) {
            // Only buffer small control/handshake bursts; never queue unboundedly
            if (pendingMessages.size < 32) {
                pendingMessages.add(data.copyOf())
            }
            return
        }
        registry.keys.toList().forEach { sendToDevice(it, data) }
    }

    @Synchronized
    actual fun sendMidiTo(deviceId: String?, data: ByteArray) {
        if (deviceId == null) {
            sendMidi(data)
            return
        }
        synchronized(recentSentMessages) {
            recentSentMessages.add(SentMessage(data.copyOf(), System.currentTimeMillis()))
            if (recentSentMessages.size > MAX_SENT_CACHE) recentSentMessages.removeAt(0)
        }
        sendToDevice(deviceId, data)
    }

    @Synchronized
    actual fun hasOutputDevices(): Boolean = registry.values.any { it.outgoing.isNotEmpty() }

    @Synchronized
    actual fun refreshDevices() {
        val mm = midiManager ?: return
        val present = mm.devices.map { stableId(it) }.toSet()
        registry.keys.toList().filter { it !in present }.forEach { stale ->
            // A BLE device can briefly disappear from getDevices() while the
            // openBluetoothDevice() handle is still alive; keep it.
            if (isBleDeviceId(stale) && bleOpenDevices.containsKey(bleAddressFromId(stale))) {
                return@forEach
            }
            registry[stale]?.let { entry ->
                runCatching { entry.incoming.forEach { p -> p.close() } }
                runCatching { entry.outgoing.forEach { p -> p.close() } }
                runCatching { entry.device.close() }
                registry.remove(stale)
                _deviceActivity.value = _deviceActivity.value - stale
            }
        }
        mm.devices.forEach { connectToDevice(it) }
        publishDevices()
    }

    // ---- BLE MIDI ---------------------------------------------------------

    private fun requiredBlePermissionNames(): Array<String> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }

    private fun hasBlePermissions(): Boolean =
        requiredBlePermissionNames().all {
            appContext.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED
        }

    actual fun requiredBlePermissions(): Array<String> = requiredBlePermissionNames()

    actual fun refreshBlePermissionState() {
        val missing = !hasBlePermissions()
        _blePermissionMissing.value = missing
        if (!missing) maybeAutoConnectBle()
    }

    actual fun clearBleError() {
        _bleError.value = null
    }

    private fun maybeAutoConnectBle() {
        if (!bleSupported || autoConnectAttempted) return
        val address = blePrefs.getString(KEY_LAST_ADDRESS, null)?.takeIf { it.isNotBlank() } ?: return
        if (bleOpenDevices.containsKey(address)) return
        autoConnectAttempted = true
        val name = blePrefs.getString(KEY_LAST_NAME, null)
        connectBleDeviceInternal(address, name, silent = true)
    }

    actual fun startBleScan() {
        if (!bleSupported) {
            _bleError.value = "Bluetooth MIDI is not supported on this device"
            return
        }
        if (_blePermissionMissing.value) {
            _bleError.value = "Bluetooth permission is required to scan"
            return
        }
        if (_bleScanning.value) return

        val adapter = bluetoothManager?.adapter
        if (adapter == null) {
            _bleError.value = "Bluetooth is not available"
            return
        }

        try {
            if (!adapter.isEnabled) {
                _bleError.value = "Turn Bluetooth on to scan"
                return
            }
            val scanner = adapter.bluetoothLeScanner
            if (scanner == null) {
                _bleError.value = "Bluetooth scanning is not available"
                return
            }

            _bleError.value = null
            bleScanResultsByAddress.clear()
            publishBleScanResults()

            val filters = listOf(
                ScanFilter.Builder()
                    .setServiceUuid(ParcelUuid(BLE_MIDI_SERVICE_UUID))
                    .build()
            )
            val settings = ScanSettings.Builder()
                .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                .build()
            scanner.startScan(filters, settings, bleScanCallback)
            _bleScanning.value = true
            mainHandler.removeCallbacks(bleScanTimeout)
            mainHandler.postDelayed(bleScanTimeout, BLE_SCAN_TIMEOUT_MS)
            logToUi("Bluetooth: scanning for BLE MIDI")
            Log.i("MidiManager", "BLE scan started")
        } catch (e: SecurityException) {
            _bleError.value = "Bluetooth permission is required to scan"
            _blePermissionMissing.value = true
        } catch (e: Exception) {
            _bleError.value = "Bluetooth scan failed: ${e.message}"
            logToUi("Bluetooth scan error: ${e.message}")
        }
    }

    actual fun stopBleScan() {
        mainHandler.removeCallbacks(bleScanTimeout)
        if (!_bleScanning.value) return
        _bleScanning.value = false
        try {
            bluetoothManager?.adapter?.bluetoothLeScanner?.stopScan(bleScanCallback)
            logToUi("Bluetooth: scan stopped")
        } catch (e: Exception) {
            // Adapter off / permission revoked: nothing else to stop.
        }
    }

    private fun handleBleScanResult(result: ScanResult) {
        val device = result.device ?: return
        val address = try {
            device.address
        } catch (e: SecurityException) {
            return
        }
        if (address.isBlank()) return

        val advertisedName = result.scanRecord?.deviceName?.takeIf { it.isNotBlank() }
        val name = advertisedName
            ?: runCatching { device.name }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: "Bluetooth MIDI"

        bleScanResultsByAddress[address] = BleMidiDevice(address, name, result.rssi)
        publishBleScanResults()
    }

    private fun publishBleScanResults() {
        _bleScanResults.value = bleScanResultsByAddress.values
            .sortedWith(compareBy({ it.name.lowercase() }, { it.address }))
    }

    actual fun connectBleDevice(address: String) {
        connectBleDeviceInternal(address, null, silent = false)
    }

    private fun connectBleDeviceInternal(address: String, name: String?, silent: Boolean) {
        if (!bleSupported) {
            if (!silent) _bleError.value = "Bluetooth MIDI is not supported on this device"
            return
        }
        if (_blePermissionMissing.value) {
            if (!silent) _bleError.value = "Bluetooth permission is required to connect"
            return
        }
        val alreadyRegistered =
            synchronized(this) { registry.values.any { it.id == bleDeviceId(address) } }
        if (alreadyRegistered) {
            if (!silent) logToUi("Bluetooth: already connected")
            return
        }
        // Drop a stale openBluetoothDevice() handle from a link that is no
        // longer registered (e.g. it dropped without a device-removed event).
        bleOpenDevices.remove(address)?.let { runCatching { it.close() } }

        val adapter = bluetoothManager?.adapter
        if (adapter == null) {
            if (!silent) _bleError.value = "Bluetooth is not available"
            return
        }

        val device = try {
            if (!adapter.isEnabled) {
                if (!silent) _bleError.value = "Turn Bluetooth on to connect"
                return
            }
            adapter.getRemoteDevice(address)
        } catch (e: SecurityException) {
            _blePermissionMissing.value = true
            if (!silent) _bleError.value = "Bluetooth permission is required to connect"
            return
        } catch (e: Exception) {
            if (!silent) _bleError.value = "Unknown Bluetooth device: $address"
            return
        }

        _bleConnecting.value = address
        mainHandler.removeCallbacks(bleConnectTimeout)
        mainHandler.postDelayed(bleConnectTimeout, BLE_CONNECT_TIMEOUT_MS)
        if (!silent) _bleError.value = null
        logToUi("Bluetooth: connecting to ${name ?: address}")
        Log.i("MidiManager", "BLE connecting to $address")

        val mm = midiManager ?: run {
            _bleConnecting.value = null
            if (!silent) _bleError.value = "Android MIDI service is unavailable on this device"
            return
        }
        try {
            mm.openBluetoothDevice(device, { opened ->
                mainHandler.removeCallbacks(bleConnectTimeout)
                _bleConnecting.value = null
                if (opened == null) {
                    if (!silent) {
                        _bleError.value =
                            "Could not connect to ${name ?: address}. Pair it in Android Bluetooth settings first."
                    }
                    logToUi("Bluetooth: open failed for ${name ?: address}")
                    Log.w("MidiManager", "BLE open failed for $address")
                    return@openBluetoothDevice
                }

                val displayName = name
                    ?: runCatching { device.name }.getOrNull()?.takeIf { it.isNotBlank() }
                    ?: address
                bleOpenDevices[address] = opened
                autoConnectAttempted = true
                blePrefs.edit()
                    .putString(KEY_LAST_ADDRESS, address)
                    .putString(KEY_LAST_NAME, displayName)
                    .apply()
                logToUi("Bluetooth: connected $displayName")
                Log.i("MidiManager", "BLE connected $displayName ($address)")
                connectToDevice(opened.info, opened)
                stopBleScan()
            }, mainHandler)
        } catch (e: SecurityException) {
            mainHandler.removeCallbacks(bleConnectTimeout)
            _bleConnecting.value = null
            _blePermissionMissing.value = true
            if (!silent) _bleError.value = "Bluetooth permission is required to connect"
        } catch (e: Exception) {
            mainHandler.removeCallbacks(bleConnectTimeout)
            _bleConnecting.value = null
            if (!silent) _bleError.value = "Bluetooth connect failed: ${e.message}"
            logToUi("Bluetooth connect error: ${e.message}")
            Log.w("MidiManager", "BLE connect error: ${e.message}")
        }
    }

    actual fun disconnectBleDevice(address: String) {
        stopBleScan()
        mainHandler.removeCallbacks(bleConnectTimeout)
        _bleConnecting.value = null
        autoConnectAttempted = true
        blePrefs.edit().remove(KEY_LAST_ADDRESS).remove(KEY_LAST_NAME).apply()

        bleOpenDevices.remove(address)?.let { runCatching { it.close() } }

        val id = bleDeviceId(address)
        synchronized(this) {
            val entry = registry.remove(id)
            if (entry != null) {
                runCatching { entry.incoming.forEach { it.close() } }
                runCatching { entry.outgoing.forEach { it.close() } }
                runCatching { entry.device.close() }
                lastActivityByDevice.remove(id)
                runOnMain { _deviceActivity.value = _deviceActivity.value - id }
            }
            publishDevices()
        }
        logToUi("Bluetooth: disconnected $address")
    }

    @Synchronized
    actual fun close() {
        deviceCallback?.let { runCatching { midiManager?.unregisterDeviceCallback(it) } }
        deviceCallback = null
        stopBleScan()
        mainHandler.removeCallbacks(bleConnectTimeout)
        _bleConnecting.value = null
        bleOpenDevices.values.forEach { runCatching { it.close() } }
        bleOpenDevices.clear()
        registry.values.forEach { entry ->
            runCatching { entry.incoming.forEach { it.close() } }
            runCatching { entry.outgoing.forEach { it.close() } }
            runCatching { entry.device.close() }
        }
        registry.clear()
        lastActivityByDevice.clear()
        runOnMain {
            _devices.value = emptyList()
            _deviceActivity.value = emptyMap()
        }
    }
}
