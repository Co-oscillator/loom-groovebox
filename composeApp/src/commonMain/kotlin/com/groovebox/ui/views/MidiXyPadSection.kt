package com.groovebox.ui.views

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.groovebox.midi.MidiManager
import kotlin.math.roundToInt

/**
 * A global 2D MIDI CC pad for the FM-1 integration (feature 1).
 *
 * X/Y are sent on channel 1 to every enabled MIDI output. The reserved
 * contract CCs are 20/21 (usable with FM-1 MIDI-learn); the fixed FM-1 map
 * provides 74/71 for the current engine's cutoff/resonance and 76/77 for the
 * master output filter/resonance. Choose an X and Y target from the pickers.
 */
private data class Fm1XyTarget(val label: String, val cc: Int)

private val FM1_XY_TARGETS = listOf(
    Fm1XyTarget("Engine Cutoff (74)", 74),
    Fm1XyTarget("Engine Resonance (71)", 71),
    Fm1XyTarget("Master Filter (76)", 76),
    Fm1XyTarget("Master Resonance (77)", 77),
    Fm1XyTarget("Contract X (20)", 20),
    Fm1XyTarget("Contract Y (21)", 21),
)

private fun fm1TargetLabel(cc: Int): String =
    FM1_XY_TARGETS.firstOrNull { it.cc == cc }?.label ?: "CC $cc"

@Composable
private fun Fm1TargetPicker(axis: String, cc: Int, onSelect: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { open = true }) {
            Text("$axis: ${fm1TargetLabel(cc)}", fontSize = 10.sp)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            FM1_XY_TARGETS.forEach { t ->
                DropdownMenuItem(
                    text = {
                        Text(
                            t.label,
                            fontSize = 12.sp,
                            color = if (t.cc == cc) Color(0xFF00E5FF) else Color.White
                        )
                    },
                    onClick = {
                        onSelect(t.cc)
                        open = false
                    }
                )
            }
        }
    }
}

@Composable
private fun Fm1TargetRow(xCc: Int, yCc: Int, onX: (Int) -> Unit, onY: (Int) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Fm1TargetPicker("X", xCc, onX)
        Fm1TargetPicker("Y", yCc, onY)
    }
}
@Composable
fun MidiXyPadSection(midiManager: MidiManager) {
    var xCc by remember { mutableStateOf(20) }
    var yCc by remember { mutableStateOf(21) }
    var x by remember { mutableStateOf(64f) }
    var y by remember { mutableStateOf(64f) }
    var showExpanded by remember { mutableStateOf(false) }

    fun send(cc: Int, value: Int) {
        midiManager.sendMidi(
            byteArrayOf(0xB0.toByte(), (cc and 0x7F).toByte(), (value and 0x7F).toByte())
        )
    }

    fun sendPoint(px: Float, py: Float, w: Float, h: Float) {
        if (w <= 0f || h <= 0f) return
        val nx = (px / w * 127f).coerceIn(0f, 127f)
        val ny = ((1f - py / h) * 127f).coerceIn(0f, 127f)
        if (!nx.isFinite() || !ny.isFinite()) return
        x = nx
        y = ny
        send(xCc, x.roundToInt())
        send(yCc, y.roundToInt())
    }

    fun reset() {
        x = 64f
        y = 64f
        send(xCc, 64)
        send(yCc, 64)
    }

    Text("MIDI XY Pad", style = MaterialTheme.typography.titleMedium, color = Color.Gray)
    Spacer(modifier = Modifier.height(8.dp))

    Card(
        colors = CardDefaults.cardColors(containerColor = Color.DarkGray.copy(alpha = 0.3f)),
        modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp),
        border = BorderStroke(1.dp, Color.Gray.copy(alpha = 0.3f))
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            XyPadSurface(
                modifier = Modifier.size(200.dp),
                x = x,
                y = y,
                onPoint = { px, py, w, h -> sendPoint(px, py, w, h) },
                onRelease = { reset() },
                onTap = { showExpanded = true }
            )

            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    "X CC $xCc   ${x.roundToInt()}    Y CC $yCc   ${y.roundToInt()}",
                    style = MaterialTheme.typography.labelMedium,
                    color = Color.White
                )
                Text(
                    "Tap for a large pad. Drag to send CCs on channel 1 to every enabled MIDI output; release returns to 64.",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.Gray
                )
                Text(
                    "Selectable FM-1 targets: 74/71 engine cutoff/resonance, 76/77 master filter/resonance, " +
                        "20/21 integration contract (CC20/21 for FM-1 MIDI-learn).",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.Gray
                )
                Fm1TargetRow(xCc, yCc, { xCc = it }, { yCc = it })
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = { xCc = 20; yCc = 21 }) {
                        Text("20/21", fontSize = 10.sp)
                    }
                    TextButton(onClick = { xCc = 74; yCc = 71 }) {
                        Text("74/71", fontSize = 10.sp)
                    }
                    TextButton(onClick = { xCc = 76; yCc = 77 }) {
                        Text("76/77", fontSize = 10.sp)
                    }
                }
            }
        }
    }

    if (showExpanded) {
        Dialog(
            onDismissRequest = { showExpanded = false },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xF70A0D0F)),
                contentAlignment = Alignment.Center
            ) {
                val padSize = minOf(maxHeight * 0.86f, maxWidth * 0.62f).coerceAtMost(640.dp)
                val sideWidth = minOf(420.dp, (maxWidth - padSize - 72.dp).coerceAtLeast(220.dp))
                Row(
                    modifier = Modifier.fillMaxSize().padding(24.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    XyPadSurface(
                        modifier = Modifier.size(padSize),
                        x = x,
                        y = y,
                        onPoint = { px, py, w, h -> sendPoint(px, py, w, h) },
                        onRelease = { reset() },
                        onTap = {}
                    )
                    Spacer(modifier = Modifier.width(24.dp))
                    Column(
                        modifier = Modifier.width(sideWidth),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "MIDI XY PAD",
                                style = MaterialTheme.typography.titleMedium,
                                color = Color(0xFF00E5FF)
                            )
                            Spacer(modifier = Modifier.weight(1f))
                            IconButton(onClick = { showExpanded = false }) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "Close XY pad",
                                    tint = Color(0xFF00E5FF)
                                )
                            }
                        }
                        Text(
                            "X CC $xCc ${x.roundToInt()}\nY CC $yCc ${y.roundToInt()}",
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White
                        )
                        Text(
                            "Drag to send both CCs on channel 1 to every enabled MIDI output. Release returns to 64.",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.Gray
                        )
                        Text(
                            "Targets: 74/71 engine cutoff/resonance, 76/77 master filter/resonance, 20/21 FM-1 MIDI-learn contract.",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.Gray
                        )
                        Fm1TargetRow(xCc, yCc, { xCc = it }, { yCc = it })
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            TextButton(onClick = { xCc = 20; yCc = 21 }) {
                                Text("20/21", fontSize = 10.sp)
                            }
                            TextButton(onClick = { xCc = 74; yCc = 71 }) {
                                Text("74/71", fontSize = 10.sp)
                            }
                            TextButton(onClick = { xCc = 76; yCc = 77 }) {
                                Text("76/77", fontSize = 10.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun XyPadSurface(
    modifier: Modifier,
    x: Float,
    y: Float,
    onPoint: (Float, Float, Float, Float) -> Unit,
    onRelease: () -> Unit,
    onTap: () -> Unit
) {
    val latestOnPoint by rememberUpdatedState(onPoint)
    val latestOnRelease by rememberUpdatedState(onRelease)
    val latestOnTap by rememberUpdatedState(onTap)

    Box(
        modifier = modifier
            .background(Color(0xFF111111), RoundedCornerShape(12.dp))
            .border(1.dp, Color(0xFF3A3A3E), RoundedCornerShape(12.dp))
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    var dragging = false
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) break
                        val distance = (change.position - down.position).getDistance()
                        if (!dragging && distance > viewConfiguration.touchSlop) dragging = true
                        if (dragging) {
                            change.consume()
                            latestOnPoint(
                                change.position.x,
                                change.position.y,
                                size.width.toFloat(),
                                size.height.toFloat()
                            )
                        }
                    }
                    if (dragging) latestOnRelease() else latestOnTap()
                }
            }
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            for (i in 1..3) {
                drawLine(
                    Color(0xFF2C2C2E),
                    Offset(w * i / 4f, 0f),
                    Offset(w * i / 4f, h),
                    strokeWidth = 1f
                )
                drawLine(
                    Color(0xFF2C2C2E),
                    Offset(0f, h * i / 4f),
                    Offset(w, h * i / 4f),
                    strokeWidth = 1f
                )
            }
            val px = x / 127f * w
            val py = (1f - y / 127f) * h
            drawLine(Color(0xFF5FE08A), Offset(px, 0f), Offset(px, h), strokeWidth = 2f)
            drawLine(Color(0xFF5FE08A), Offset(0f, py), Offset(w, py), strokeWidth = 2f)
            drawCircle(Color(0xFF5FE08A), radius = 8f, center = Offset(px, py))
        }
    }
}
