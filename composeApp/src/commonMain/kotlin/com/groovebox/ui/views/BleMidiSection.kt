package com.groovebox.ui.views

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Divider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.groovebox.midi.BleMidiDevice
import com.groovebox.midi.MidiManager
import com.groovebox.midi.bleAddressFromId
import com.groovebox.midi.bleDeviceId
import com.groovebox.midi.isBleDeviceId

/**
 * Bluetooth MIDI pairing. Android's platform MIDI service implements the
 * BLE-MIDI transport, so this only scans, opens, and remembers the peripheral.
 */
@Composable
fun BleMidiSection(
    midiManager: MidiManager,
    onRequestBlePermissions: (() -> Unit)? = null
) {
    if (!midiManager.bleSupported) return

    val connected = midiManager.devices.value.filter { isBleDeviceId(it.id) }
    var showDialog by remember { mutableStateOf(false) }

    Text("Bluetooth MIDI", style = MaterialTheme.typography.titleMedium, color = Color.Gray)
    Spacer(modifier = Modifier.height(8.dp))

    Card(
        colors = CardDefaults.cardColors(containerColor = Color.DarkGray.copy(alpha = 0.3f)),
        modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp),
        border = BorderStroke(1.dp, Color.Gray.copy(alpha = 0.3f))
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        if (connected.isEmpty()) "No Bluetooth MIDI device connected"
                        else "${connected.size} Bluetooth MIDI connected",
                        style = MaterialTheme.typography.labelMedium,
                        color = Color.White
                    )
                    Text(
                        "Wireless controllers; audio stays on the phone",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.Gray
                    )
                }
                TextButton(onClick = {
                    midiManager.clearBleError()
                    showDialog = true
                }) {
                    Text("PAIR", fontSize = 11.sp)
                }
            }

            connected.forEach { device ->
                Divider(
                    color = Color.Gray.copy(alpha = 0.15f),
                    modifier = Modifier.padding(vertical = 2.dp)
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            device.name,
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            bleAddressFromId(device.id),
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.Gray
                        )
                    }
                    Text("BLE", color = Color(0xFF4CAF50), fontSize = 10.sp)
                    Spacer(modifier = Modifier.width(8.dp))
                    TextButton(onClick = {
                        midiManager.disconnectBleDevice(bleAddressFromId(device.id))
                    }) {
                        Text("DISCONNECT", fontSize = 10.sp)
                    }
                }
            }
        }
    }

    if (showDialog) {
        BleMidiDialog(
            midiManager = midiManager,
            onRequestBlePermissions = onRequestBlePermissions,
            onDismiss = {
                midiManager.stopBleScan()
                showDialog = false
            }
        )
    }
}

@Composable
private fun BleMidiDialog(
    midiManager: MidiManager,
    onRequestBlePermissions: (() -> Unit)?,
    onDismiss: () -> Unit
) {
    val scanning = midiManager.bleScanning.value
    val results = midiManager.bleScanResults.value
    val permissionMissing = midiManager.blePermissionMissing.value
    val connecting = midiManager.bleConnecting.value
    val error = midiManager.bleError.value
    val connected = midiManager.devices.value.filter { isBleDeviceId(it.id) }

    LaunchedEffect(permissionMissing) {
        if (!permissionMissing) midiManager.startBleScan()
    }
    DisposableEffect(midiManager) {
        onDispose { midiManager.stopBleScan() }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Bluetooth MIDI") },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                Text(
                    "Put the controller in pairing mode, then scan. " +
                        "Audio does not travel over BLE MIDI.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.Gray
                )
                Spacer(modifier = Modifier.height(12.dp))

                if (permissionMissing) {
                    Text(
                        "Bluetooth permission is needed to scan for controllers. " +
                            "If the Android prompt does not appear, enable Nearby devices " +
                            "(or Bluetooth) for Loom in system settings.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFFFFB74D)
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Button(
                        onClick = { onRequestBlePermissions?.invoke() },
                        enabled = onRequestBlePermissions != null
                    ) {
                        Text("GRANT PERMISSION")
                    }
                } else {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(onClick = {
                            if (scanning) midiManager.stopBleScan() else midiManager.startBleScan()
                        }) {
                            Text(if (scanning) "STOP" else "SCAN")
                        }
                        if (scanning) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp
                            )
                        }
                    }

                    if (error != null) {
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            error,
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFFFF6B6B)
                        )
                    }

                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        "FOUND DEVICES",
                        style = MaterialTheme.typography.labelMedium,
                        color = Color.Gray
                    )
                    Spacer(modifier = Modifier.height(4.dp))

                    if (results.isEmpty()) {
                        Text(
                            if (scanning) "Searching..." else "No BLE MIDI devices found.",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.Gray
                        )
                    } else {
                        results.forEach { result ->
                            BleScanResultRow(
                                result = result,
                                isConnected = connected.any { it.id == bleDeviceId(result.address) },
                                isConnecting = connecting == result.address,
                                onConnect = { midiManager.connectBleDevice(result.address) }
                            )
                        }
                    }

                    if (connected.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(14.dp))
                        Text(
                            "CONNECTED",
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.Gray
                        )
                        connected.forEach { device ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        device.name,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = Color.White,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        bleAddressFromId(device.id),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = Color.Gray
                                    )
                                }
                                TextButton(onClick = {
                                    midiManager.disconnectBleDevice(bleAddressFromId(device.id))
                                }) {
                                    Text("DISCONNECT", fontSize = 10.sp)
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        "If the controller does not appear, pair it once in Android's " +
                            "Bluetooth settings and scan again. BLE controllers can only " +
                            "be connected to one host at a time.",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.Gray
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("DONE") }
        }
    )
}

@Composable
private fun BleScanResultRow(
    result: BleMidiDevice,
    isConnected: Boolean,
    isConnecting: Boolean,
    onConnect: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                result.name,
                style = MaterialTheme.typography.labelMedium,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                result.address,
                style = MaterialTheme.typography.labelSmall,
                color = Color.Gray
            )
        }
        when {
            isConnected -> Text("CONNECTED", color = Color(0xFF4CAF50), fontSize = 10.sp)
            isConnecting -> Text("CONNECTING...", color = Color(0xFFFFB74D), fontSize = 10.sp)
            else -> TextButton(onClick = onConnect) { Text("CONNECT", fontSize = 10.sp) }
        }
    }
}
