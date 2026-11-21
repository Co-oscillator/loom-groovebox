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
 * contract CCs are 20/21; 74/71 are the FM-1's fixed cutoff/resonance CCs and
 * are useful for a quick emulator test without setting up MIDI-learn.
 */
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
                    "Desktop test: enable IAC as an output and open the emulator. " +
                        "74/71 are the FM-1's fixed cutoff/resonance CCs; 20/21 are the integration contract.",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.Gray
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { xCc = 20; yCc = 21 }) {
                        Text("20 / 21 (contract)", fontSize = 10.sp)
                    }
                    TextButton(onClick = { xCc = 74; yCc = 71 }) {
                        Text("74 / 71 (emulator test)", fontSize = 10.sp)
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
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = { xCc = 20; yCc = 21 }) {
                                Text("20 / 21 (contract)", fontSize = 10.sp)
                            }
                            TextButton(onClick = { xCc = 74; yCc = 71 }) {
                                Text("74 / 71 (emulator test)", fontSize = 10.sp)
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
