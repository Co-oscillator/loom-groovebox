package com.groovebox.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.groovebox.controlsurface.ControlSurfaceGroup

@Composable
fun CompactParameterBox(
    title: String,
    startColor: Color,
    endColor: Color = startColor,
    modifier: Modifier = Modifier,
    controlSurfaceVoice: Boolean = false,
    content: @Composable ColumnScope.() -> Unit
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(Color.Black) // Black background as requested
            .border(2.dp, startColor, RoundedCornerShape(8.dp)) // Bold colored border
            .padding(2.dp) // Slight inner padding
    ) {
        Column(
            modifier = Modifier.padding(6.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp) // Tight vertical spacing
        ) {
            // Header: Just the text, bold and colored
            Text(
                text = title.uppercase(),
                color = Color.White, // White text as requested
                fontSize = 13.sp, // One size larger (was 12)
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(bottom = 6.dp, start = 2.dp)
            )
            
            // Content Area
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(4.dp), // Tight spacing between rows
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                ControlSurfaceGroup(title, voice = controlSurfaceVoice) { content() }
            }
        }
    }
}

@Composable
fun CompactKnobRow(
    content: @Composable RowScope.() -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceAround,
        verticalAlignment = Alignment.CenterVertically
    ) {
        content()
    }
}
