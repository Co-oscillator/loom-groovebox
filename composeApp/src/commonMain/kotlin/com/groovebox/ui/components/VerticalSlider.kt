package com.groovebox.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.groovebox.GrooveboxState
import com.groovebox.NativeLib

@Composable
fun VerticalSlider(
    label: String,
    value: Float,
    onValueChange: (Float) -> Unit,
    color: Color = Color.Cyan,
    height: Dp = 80.dp,
    width: Dp = 24.dp
) {
    // Use remembered local state for smooth dragging.
    // Syncs from external value when not dragging.
    var localValue by remember { mutableStateOf(value) }
    var isDragging by remember { mutableStateOf(false) }

    // Sync from external value when not actively dragging
    LaunchedEffect(value) {
        if (!isDragging) {
            localValue = value
        }
    }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.width(width)
    ) {
        Text(
            label, 
            style = MaterialTheme.typography.labelSmall, 
            color = Color(0xFFEEEEEE),
            fontSize = 8.sp,
            fontWeight = FontWeight.Bold
        )
        
        Spacer(modifier = Modifier.height(4.dp))
        
        Box(
            modifier = Modifier
                .height(height)
                .width(width)
                .clip(RoundedCornerShape(4.dp))
                .background(Color.Black.copy(alpha = 0.3f))
                .pointerInput(Unit) {
                    detectDragGestures(
                        onDragStart = { isDragging = true },
                        onDragEnd = { isDragging = false },
                        onDragCancel = { isDragging = false },
                        onDrag = { change, dragAmount ->
                            change.consume()
                            val h = size.height.toFloat()
                            if (h > 0f) {
                                // Strong friction: scale drag by 0.4x for precision in small space
                                val delta = -dragAmount.y / h * 0.4f
                                if (delta.isFinite()) {
                                    localValue = (localValue + delta).coerceIn(0.0f, 1.0f)
                                    onValueChange(localValue)
                                }
                            }
                        }
                    )
                },
            contentAlignment = Alignment.BottomCenter
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val trackWidth = 2.dp.toPx()
                val centerX = size.width / 2
                
                // Track
                drawLine(
                    color = Color.Gray.copy(alpha = 0.3f),
                    start = Offset(centerX, 4.dp.toPx()),
                    end = Offset(centerX, size.height - 4.dp.toPx()),
                    strokeWidth = trackWidth
                )
                
                // Center detent marker
                val centerY = size.height / 2
                drawLine(
                    color = Color.Gray.copy(alpha = 0.5f),
                    start = Offset(4.dp.toPx(), centerY),
                    end = Offset(size.width - 4.dp.toPx(), centerY),
                    strokeWidth = 1.dp.toPx()
                )
                
                // Handle
                val handleHeight = 12.dp.toPx()
                val handleWidth = size.width - 4.dp.toPx()
                val y = (1.0f - localValue) * (size.height - handleHeight)
                
                drawRoundRect(
                    color = color,
                    topLeft = Offset((size.width - handleWidth) / 2, y),
                    size = Size(handleWidth, handleHeight),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(2.dp.toPx())
                )
                
                // Center Line on handle
                drawLine(
                    color = Color.Black.copy(alpha = 0.5f),
                    start = Offset(centerX - handleWidth/4, y + handleHeight/2),
                    end = Offset(centerX + handleWidth/4, y + handleHeight/2),
                    strokeWidth = 1.dp.toPx()
                )
            }
        }
    }
}
