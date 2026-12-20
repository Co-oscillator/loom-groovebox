package com.groovebox.ui.views

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.groovebox.controlsurface.ControlSurfaceController
import com.groovebox.controlsurface.LocalControlSurfaceController

/**
 * Slim bank selector pinned to the top of the Param/FX screens.
 *
 * The Play drawer is the reference view; this bar keeps bank changes and MIDI
 * learn reachable while the user is actually looking at the controls.
 */
@Composable
fun ControlSurfaceBankBar(
    controller: ControlSurfaceController,
    tab: Int,
    modifier: Modifier = Modifier
) {
    val screen = controller.screenForTab(tab)
    val section = controller.activeSection(screen)
    val count = controller.sectionCount(screen)
    val index = controller.activeIndex(screen)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(Color(0xFF0A0D0F))
            .padding(horizontal = 10.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            "FM-1",
            color = Color(0xFF00E5FF),
            fontSize = 9.sp,
            fontWeight = FontWeight.ExtraBold,
            letterSpacing = 0.8.sp
        )
        Text(
            section?.title?.uppercase() ?: "NO MAPPING",
            color = if (section == null) Color.Gray else Color.White,
            fontSize = 9.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (count > 0) {
            Text(
                "${index + 1} / $count",
                color = Color.Gray,
                fontSize = 8.sp,
                fontFamily = FontFamily.Monospace
            )
        }

        Spacer(modifier = Modifier.weight(1f))

        if (controller.learnActive) {
            Text(
                controller.pendingSlot?.let { "${controller.slotLabel(it)} SELECTED — TAP A PARAM" }
                    ?: "WIGGLE A KNOB · TAP A PARAM",
                color = Color(0xFFFFE082),
                fontSize = 8.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        if (count > 0) {
            Box(
                modifier = Modifier
                    .clickable { controller.stepBank(-1, tab) }
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            ) { Text("‹", color = Color(0xFF00E5FF), fontSize = 16.sp) }
            Box(
                modifier = Modifier
                    .clickable { controller.stepBank(1, tab) }
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            ) { Text("›", color = Color(0xFF00E5FF), fontSize = 16.sp) }

            Box(
                modifier = Modifier
                    .clickable {
                        if (controller.learnActive) controller.cancelLearn()
                        else controller.beginLearn()
                    }
                    .background(
                        if (controller.learnActive) Color(0xFF2A1C08) else Color(0xFF17121E),
                        RoundedCornerShape(4.dp)
                    )
                    .padding(horizontal = 8.dp, vertical = 4.dp)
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
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(Color(0xFF1D515A))
    )
}

/** Small K1..K4 / K1S..K4S badge drawn on a mapped non-Knob control. */
@Composable
fun ControlSurfaceSlotBadge(slot: Int?, modifier: Modifier = Modifier) {
    if (slot == null) return
    val controller = LocalControlSurfaceController.current
    val label = controller?.slotLabel(slot) ?: return
    Box(
        modifier = modifier
            .background(
                if (slot >= 4) Color(0xFFB388FF) else Color(0xFF00E5FF),
                RoundedCornerShape(3.dp)
            )
            .padding(horizontal = 3.dp, vertical = 1.dp)
    ) {
        Text(
            label,
            color = Color.Black,
            fontSize = 7.sp,
            fontWeight = FontWeight.Bold
        )
    }
}
