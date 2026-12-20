package com.groovebox.ui.views

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.groovebox.ArpMode
import com.groovebox.GrooveboxState
import com.groovebox.controlsurface.ControlSurfaceControl
import com.groovebox.controlsurface.ControlSurfaceController
import com.groovebox.controlsurface.ControlSurfaceScreen

/**
 * Slide-up reference drawer for the FM-1 control surface. It is intentionally
 * a reference on the Play screen; on Param/FX the highlighted controls are the
 * primary feedback.
 */
@Composable
fun ControlSurfaceDrawer(
    controller: ControlSurfaceController,
    state: GrooveboxState,
    modifier: Modifier = Modifier
) {
    var expanded by remember { mutableStateOf(false) }
    val screen = controller.lastScreen
    val section = controller.activeSection(screen)
    val count = controller.sectionCount(screen)
    val index = controller.activeIndex(screen)
    val track = state.tracks.getOrNull(state.selectedTrackIndex)
    val arp = track?.arpConfig
    val arpOn = arp?.mode != null && arp.mode != ArpMode.OFF

    Box(modifier = modifier.fillMaxWidth(), contentAlignment = Alignment.BottomCenter) {
        Card(
            colors = CardDefaults.cardColors(containerColor = Color(0xF20A0D0F)),
            border = BorderStroke(1.dp, Color(0xFF1D515A)),
            shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth().clickable { expanded = !expanded },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .width(38.dp)
                            .height(3.dp)
                            .background(Color(0xFF3A3E44), RoundedCornerShape(9.dp))
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        "FM-1 SURFACE",
                        color = Color(0xFF00E5FF),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = 1.2.sp
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        section?.title?.uppercase() ?: "NO MAPPING",
                        color = Color.White,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.weight(1f))
                    if (count > 0) {
                        Text(
                            "${index + 1} / $count",
                            color = Color.Gray,
                            fontSize = 8.sp,
                            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Box(
                            modifier = Modifier
                                .clickable { controller.stepBank(-1, state.selectedTab) }
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        ) { Text("‹", color = Color(0xFF00E5FF), fontSize = 14.sp) }
                        Box(
                            modifier = Modifier
                                .clickable { controller.stepBank(1, state.selectedTab) }
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        ) { Text("›", color = Color(0xFF00E5FF), fontSize = 14.sp) }
                    }
                    Text(
                        if (expanded) "▾" else "▴",
                        color = Color(0xFF00E5FF),
                        fontSize = 12.sp
                    )
                }

                AnimatedVisibility(
                    visible = expanded,
                    enter = expandVertically(),
                    exit = shrinkVertically()
                ) {
                    Column(
                        modifier = Modifier.padding(bottom = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Spacer(modifier = Modifier.height(2.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                "ARP " + when {
                                    !arpOn -> "OFF"
                                    arp?.isLatched == true -> "LATCHED"
                                    else -> "ON"
                                },
                                color = if (arpOn) Color(0xFF5FE08A) else Color.Gray,
                                fontSize = 8.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                if (state.isRecording) "REC" else if (state.isPlaying) "SEQ PLAYING" else "STOPPED",
                                color = if (state.isRecording) Color(0xFFFF6B6B) else if (state.isPlaying) Color(0xFFFFB74D) else Color.Gray,
                                fontSize = 8.sp,
                                fontWeight = FontWeight.Bold
                            )
                            if (controller.shift) {
                                Text(
                                    "SCL HELD",
                                    color = Color(0xFFB388FF),
                                    fontSize = 8.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }

                        if (section == null) {
                            Text(
                                "Open PARAM, SEQ, FX or PATCH once so Loom can register this screen's controls. In the FM-1 emulator, set MIDI Out to IAC and tick Control surface.",
                                color = Color.Gray,
                                fontSize = 9.sp
                            )
                        } else {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                for (slot in 0..1) {
                                    ControlSurfaceKnobCard(
                                        controller = controller,
                                        screen = screen,
                                        baseSlot = slot,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                for (slot in 2..3) {
                                    ControlSurfaceKnobCard(
                                        controller = controller,
                                        screen = screen,
                                        baseSlot = slot,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }

                        val buttonRows = listOf(
                            listOf(
                                ControlSurfaceAction("FX", "FX", 0),
                                ControlSurfaceAction("SCL", "SHIFT", null),
                                ControlSurfaceAction("ENV", "ENV", 3),
                                ControlSurfaceAction("LFO", "LFO", 4),
                                ControlSurfaceAction("EDIT", "PARAM", 5),
                                ControlSurfaceAction("GLO", "GLO", 6)
                            ),
                            listOf(
                                ControlSurfaceAction("HOME", "PLAY", 1),
                                ControlSurfaceAction("SAVE", "SAVE", 2),
                                ControlSurfaceAction("ARP", "POPUP", 7),
                                ControlSurfaceAction("SEQ", "SEQ", 10),
                                ControlSurfaceAction("PLAY", "TRANSPORT", 8),
                                ControlSurfaceAction("REC", "REC", 9)
                            )
                        )
                        buttonRows.forEachIndexed { rowIndex, actions ->
                            if (rowIndex > 0) Spacer(modifier = Modifier.height(4.dp))
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                actions.forEach { action ->
                                    Column(
                                        modifier = Modifier
                                            .weight(1f)
                                            .clickable(enabled = action.index != null) {
                                                val index = action.index ?: return@clickable
                                                controller.onButton?.invoke(index, true)
                                                controller.onButton?.invoke(index, false)
                                            }
                                            .background(
                                                when {
                                                    action.label == "ARP" && arpOn -> Color(0xFF2A1C08)
                                                    action.label == "SCL" -> Color(0xFF17121E)
                                                    else -> Color(0xFF111316)
                                                },
                                                RoundedCornerShape(6.dp)
                                            )
                                            .padding(horizontal = 4.dp, vertical = 4.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally
                                    ) {
                                        Text(
                                            action.label,
                                            color = when {
                                                action.label == "ARP" && arpOn -> Color(0xFFFFB74D)
                                                action.label == "SCL" -> Color(0xFFB388FF)
                                                else -> Color(0xFFDFE2E6)
                                            },
                                            fontSize = 7.sp,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1
                                        )
                                        Text(
                                            action.hint,
                                            color = Color.Gray,
                                            fontSize = 5.5.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }

                        if (controller.learnActive) {
                            Text(
                                controller.pendingSlot?.let {
                                    "${controller.slotLabel(it)} selected — tap a parameter on PARAM or FX."
                                } ?: "Wiggle an FM-1 knob to choose the slot, then tap a parameter.",
                                color = Color(0xFFFFE082),
                                fontSize = 8.sp
                            )
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                "K1–K4 22–25 · SCL 26–29 · ALGO 30 · SELECT 31 · PRESETS 32",
                                color = Color(0xFF6F747C),
                                fontSize = 7.sp
                            )
                            Spacer(modifier = Modifier.weight(1f))
                            TextButton(
                                onClick = {
                                    if (controller.learnActive) controller.cancelLearn()
                                    else controller.beginLearn()
                                },
                                contentPadding = androidx.compose.foundation.layout.PaddingValues(4.dp)
                            ) {
                                Text(
                                    if (controller.learnActive) "CANCEL FM-1 LEARN" else "FM-1 MIDI LEARN",
                                    color = Color(0xFFB388FF),
                                    fontSize = 8.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ControlSurfaceKnobCard(
    controller: ControlSurfaceController,
    screen: ControlSurfaceScreen,
    baseSlot: Int,
    modifier: Modifier = Modifier
) {
    val normal = controller.targetForSlot(screen, baseSlot)
    val shift = controller.targetForSlot(screen, baseSlot + 4)
    val normalValue = controller.knobValues.getOrNull(baseSlot) ?: 64f
    val shiftValue = controller.knobValues.getOrNull(baseSlot + 4) ?: 64f

    Column(
        modifier = modifier
            .background(Color(0xFF0A1012), RoundedCornerShape(6.dp))
            .padding(horizontal = 6.dp, vertical = 5.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                controller.slotLabel(baseSlot),
                color = Color(0xFF00E5FF),
                fontSize = 7.sp,
                fontWeight = FontWeight.ExtraBold
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                normal?.label?.uppercase() ?: "UNBOUND",
                color = if (normal == null) Color.DarkGray else Color(0xFFE8FBFD),
                fontSize = 6.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Text(
                if (normal == null) "—" else "${normalValue.toInt()}",
                color = if (normal == null) Color.DarkGray else Color(0xFF00E5FF),
                fontSize = 8.sp,
                fontWeight = FontWeight.Bold
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                controller.slotLabel(baseSlot + 4),
                color = Color(0xFFB388FF),
                fontSize = 7.sp,
                fontWeight = FontWeight.ExtraBold
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                shift?.label?.uppercase() ?: "UNBOUND",
                color = if (shift == null) Color.DarkGray else Color(0xFFD9C2FF),
                fontSize = 6.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Text(
                if (shift == null) "—" else "${shiftValue.toInt()}",
                color = if (shift == null) Color.DarkGray else Color(0xFFB388FF),
                fontSize = 8.sp,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

private data class ControlSurfaceAction(
    val label: String,
    val hint: String,
    val index: Int?
)
