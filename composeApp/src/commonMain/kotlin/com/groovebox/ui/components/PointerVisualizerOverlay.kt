package com.groovebox.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.unit.dp
import com.groovebox.GrooveboxState
import com.groovebox.ui.BlankPointerIcon

@Composable
fun PointerVisualizerOverlay(
    state: GrooveboxState,
    enabled: Boolean,
    content: @Composable () -> Unit
) {
    if (!enabled) {
        content()
        return
    }

    val touchPoints = remember { mutableStateMapOf<Long, Offset>() }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .pointerHoverIcon(BlankPointerIcon)
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        event.changes.forEach { change ->
                            if (change.pressed) {
                                if (touchPoints[change.id.value] != change.position) {
                                    touchPoints[change.id.value] = change.position
                                }
                            } else {
                                touchPoints.remove(change.id.value)
                            }
                        }
                    }
                }
            }
    ) {
        content()

        Canvas(modifier = Modifier.fillMaxSize()) {
            touchPoints.values.forEach { position ->
                // Draw a glowing circle at the touch point
                drawCircle(
                    color = Color.Cyan.copy(alpha = 0.3f),
                    radius = 30.dp.toPx(),
                    center = position
                )
                drawCircle(
                    color = Color.Cyan,
                    radius = 25.dp.toPx(),
                    center = position,
                    style = Stroke(width = 2.dp.toPx())
                )
                drawCircle(
                    color = Color.White.copy(alpha = 0.5f),
                    radius = 5.dp.toPx(),
                    center = position
                )
            }
        }
    }
}
