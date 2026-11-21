package com.groovebox.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.groovebox.EngineType

@Composable
fun EngineIcon(
    type: EngineType,
    modifier: Modifier = Modifier,
    color: Color = Color.White,
    drumType: String? = null,
    isGenerating: Boolean = false
) {
    val finalColor = if (isGenerating) color else color.copy(alpha = 0.6f)
    Box(
        modifier = modifier.drawWithCache {
            val strokeWidth = if (isGenerating) 3.dp.toPx() else 2.dp.toPx()
            var cachedPath: Path? = null
            var cachedPaths: List<Path>? = null
            var cachedGranularPoints: List<Offset>? = null

            when {
                type == EngineType.FM_DRUM && drumType != null -> {
                    when (drumType) {
                        "KICK" -> {
                            val center = Offset(size.width / 2f, size.height / 2f)
                            val radiusOuter = size.minDimension * 0.45f
                            val radiusInner = size.minDimension * 0.35f
                            val points = 16
                            cachedPath = Path().apply {
                                for (i in 0 until points * 2) {
                                    val angle = (Math.PI * 2 * i) / (points * 2)
                                    val r = if (i % 2 == 0) radiusOuter else radiusInner
                                    val x = center.x + r * Math.cos(angle).toFloat()
                                    val y = center.y + r * Math.sin(angle).toFloat()
                                    if (i == 0) moveTo(x, y) else lineTo(x, y)
                                }
                                close()
                            }
                        }
                        "HIHAT", "HIHAT OPEN" -> {
                            cachedPath = Path().apply {
                                moveTo(size.width * 0.1f, size.height * 0.7f)
                                quadraticBezierTo(
                                    size.width * 0.5f,
                                    size.height * 0.3f,
                                    size.width * 0.9f,
                                    size.height * 0.7f
                                )
                                if (drumType == "HIHAT OPEN") {
                                    moveTo(size.width * 0.2f, size.height * 0.4f)
                                    lineTo(size.width * 0.8f, size.height * 0.4f)
                                }
                            }
                        }
                        "SNARE", "TOM", "CYMBAL" -> Unit
                        else -> {
                            cachedPath = Path().apply {
                                moveTo(size.width / 2f, 0f)
                                lineTo(size.width, size.height / 2f)
                                lineTo(size.width / 2f, size.height)
                                lineTo(0f, size.height / 2f)
                                close()
                            }
                        }
                    }
                }
                type == EngineType.SUBTRACTIVE -> {
                    cachedPath = Path().apply {
                        moveTo(0f, size.height * 0.8f)
                        lineTo(size.width * 0.8f, size.height * 0.2f)
                        lineTo(size.width * 0.8f, size.height * 0.8f)
                        lineTo(size.width, size.height * 0.8f)
                    }
                }
                type == EngineType.FM -> {
                    cachedPaths = listOf(0f, size.height * 0.2f).map { offset ->
                        Path().apply {
                            for (i in 0..60) {
                                val x = (i / 60f) * size.width
                                val y = (size.height / 2f + offset / 2f) +
                                    Math.sin(i * 0.3).toFloat() * (size.height * 0.2f)
                                if (i == 0) moveTo(x, y) else lineTo(x, y)
                            }
                        }
                    }
                }
                type == EngineType.FM_DRUM && drumType == null -> {
                    val centerKick = Offset(size.width * 0.3f, size.height * 0.7f)
                    val radiusOuter = size.minDimension * 0.22f
                    val radiusInner = size.minDimension * 0.16f
                    val points = 12
                    cachedPath = Path().apply {
                        for (i in 0 until points * 2) {
                            val angle = (Math.PI * 2 * i) / (points * 2)
                            val r = if (i % 2 == 0) radiusOuter else radiusInner
                            val x = centerKick.x + r * Math.cos(angle).toFloat()
                            val y = centerKick.y + r * Math.sin(angle).toFloat()
                            if (i == 0) moveTo(x, y) else lineTo(x, y)
                        }
                        close()
                    }
                }
                type == EngineType.SAMPLER -> {
                    cachedPath = Path().apply {
                        moveTo(0f, size.height / 2f)
                        lineTo(size.width * 0.2f, size.height * 0.1f)
                        lineTo(size.width * 0.4f, size.height * 0.9f)
                        lineTo(size.width * 0.6f, size.height * 0.3f)
                        lineTo(size.width * 0.8f, size.height * 0.7f)
                        lineTo(size.width, size.height / 2f)
                    }
                }
                type == EngineType.GRANULAR -> {
                    val random = java.util.Random(42)
                    val count = if (isGenerating) 18 else 12
                    cachedGranularPoints = List(count) {
                        Offset(random.nextFloat() * size.width, random.nextFloat() * size.height)
                    }
                }
                type == EngineType.WAVETABLE -> {
                    cachedPaths = List(3) { i ->
                        val yOff = i * 8f
                        Path().apply {
                            moveTo(0f, size.height * 0.7f - yOff)
                            lineTo(size.width * 0.4f, size.height * 0.4f - yOff)
                            lineTo(size.width, size.height * 0.6f - yOff)
                        }
                    }
                }
                type == EngineType.AUDIO_IN -> {
                    cachedPath = Path().apply {
                        moveTo(size.width * 0.2f, size.height * 0.5f)
                        lineTo(size.width * 0.4f, size.height * 0.3f)
                        lineTo(size.width * 0.6f, size.height * 0.7f)
                        lineTo(size.width * 0.8f, size.height * 0.5f)
                    }
                }
            }

            onDrawBehind {
                if (isGenerating) {
                    drawCircle(
                        color = color.copy(alpha = 0.2f),
                        radius = size.minDimension * 0.6f,
                        center = Offset(size.width / 2f, size.height / 2f)
                    )
                }

                when {
                    type == EngineType.FM_DRUM && drumType != null -> {
                        when (drumType) {
                            "KICK" -> {
                                cachedPath?.let { drawPath(it, finalColor, style = Stroke(width = strokeWidth)) }
                                drawCircle(
                                    finalColor,
                                    radius = size.minDimension * 0.15f,
                                    center = Offset(size.width / 2f, size.height / 2f)
                                )
                            }
                            "SNARE" -> {
                                drawRect(
                                    finalColor,
                                    size = Size(size.width, size.height * 0.4f),
                                    topLeft = Offset(0f, size.height * 0.3f),
                                    style = Stroke(width = strokeWidth)
                                )
                                drawLine(
                                    finalColor,
                                    start = Offset(0f, size.height * 0.5f),
                                    end = Offset(size.width, size.height * 0.5f),
                                    strokeWidth = 1f
                                )
                            }
                            "HIHAT", "HIHAT OPEN" -> {
                                cachedPath?.let { drawPath(it, finalColor, style = Stroke(width = strokeWidth)) }
                            }
                            "TOM" -> {
                                drawArc(
                                    finalColor,
                                    startAngle = 180f,
                                    sweepAngle = 180f,
                                    useCenter = false,
                                    topLeft = Offset(0f, size.height * 0.2f),
                                    size = Size(size.width, size.height * 0.6f),
                                    style = Stroke(width = strokeWidth)
                                )
                                drawLine(
                                    finalColor,
                                    start = Offset(0f, size.height * 0.5f),
                                    end = Offset(size.width, size.height * 0.5f),
                                    strokeWidth = strokeWidth
                                )
                            }
                            "CYMBAL" -> {
                                drawArc(
                                    finalColor,
                                    startAngle = 200f,
                                    sweepAngle = 140f,
                                    useCenter = false,
                                    style = Stroke(width = strokeWidth)
                                )
                                drawLine(
                                    finalColor,
                                    start = Offset(size.width / 2f, size.height / 2f),
                                    end = Offset(size.width / 2f, size.height),
                                    strokeWidth = strokeWidth
                                )
                            }
                            else -> {
                                cachedPath?.let { drawPath(it, finalColor, style = Stroke(width = strokeWidth)) }
                            }
                        }
                    }
                    type == EngineType.SUBTRACTIVE -> {
                        cachedPath?.let { drawPath(it, finalColor, style = Stroke(width = strokeWidth)) }
                    }
                    type == EngineType.FM -> {
                        cachedPaths?.forEachIndexed { idx, p ->
                            val alpha = if (idx == 0) {
                                if (isGenerating) 1f else 0.8f
                            } else {
                                if (isGenerating) 0.6f else 0.4f
                            }
                            drawPath(p, finalColor.copy(alpha = alpha), style = Stroke(width = strokeWidth))
                        }
                    }
                    type == EngineType.FM_DRUM && drumType == null -> {
                        cachedPath?.let { drawPath(it, finalColor, style = Stroke(width = strokeWidth)) }
                        drawRect(
                            finalColor,
                            size = Size(size.width * 0.3f, size.height * 0.15f),
                            topLeft = Offset(size.width * 0.6f, size.height * 0.5f),
                            style = Stroke(width = strokeWidth)
                        )
                        drawLine(
                            finalColor,
                            start = Offset(size.width * 0.2f, size.height * 0.3f),
                            end = Offset(size.width * 0.5f, size.height * 0.3f),
                            strokeWidth = strokeWidth
                        )
                        drawLine(
                            finalColor,
                            start = Offset(size.width * 0.35f, size.height * 0.3f),
                            end = Offset(size.width * 0.35f, size.height * 0.5f),
                            strokeWidth = strokeWidth
                        )
                    }
                    type == EngineType.SAMPLER -> {
                        cachedPath?.let { drawPath(it, finalColor, style = Stroke(width = strokeWidth)) }
                    }
                    type == EngineType.GRANULAR -> {
                        val ptRadius = if (isGenerating) 3f else 2f
                        cachedGranularPoints?.forEach { pt ->
                            drawCircle(finalColor, radius = ptRadius, center = pt)
                        }
                    }
                    type == EngineType.WAVETABLE -> {
                        val baseAlpha = if (isGenerating) 1f else 0.8f
                        cachedPaths?.forEachIndexed { i, p ->
                            drawPath(
                                p,
                                finalColor.copy(alpha = baseAlpha - i * 0.3f),
                                style = Stroke(width = strokeWidth)
                            )
                        }
                    }
                    type == EngineType.ANALOG_DRUM -> {
                        drawCircle(
                            finalColor,
                            radius = size.minDimension * 0.2f,
                            center = Offset(size.width * 0.3f, size.height * 0.7f),
                            style = Stroke(width = strokeWidth)
                        )
                        drawRect(
                            finalColor,
                            size = Size(size.width * 0.3f, size.height * 0.15f),
                            topLeft = Offset(size.width * 0.6f, size.height * 0.5f),
                            style = Stroke(width = strokeWidth)
                        )
                        drawLine(
                            finalColor,
                            start = Offset(size.width * 0.2f, size.height * 0.3f),
                            end = Offset(size.width * 0.5f, size.height * 0.3f),
                            strokeWidth = strokeWidth
                        )
                        drawLine(
                            finalColor,
                            start = Offset(size.width * 0.35f, size.height * 0.3f),
                            end = Offset(size.width * 0.35f, size.height * 0.5f),
                            strokeWidth = strokeWidth
                        )
                    }
                    type == EngineType.MIDI -> {
                        val center = Offset(size.width / 2, size.height / 2)
                        val radius = size.minDimension * 0.45f
                        drawCircle(finalColor, radius = radius, style = Stroke(width = strokeWidth))
                        val pinRadius = size.minDimension * 0.06f
                        val arcRadius = radius * 0.65f
                        for (i in 0..4) {
                            val angleDeg = 180f + (30f * (i - 2))
                            val angleRad = Math.toRadians(angleDeg.toDouble())
                            val x = center.x + arcRadius * Math.sin(angleRad).toFloat()
                            val y = center.y + arcRadius * Math.cos(angleRad).toFloat()
                            drawCircle(finalColor, radius = pinRadius, center = Offset(x, y))
                        }
                        drawRect(
                            finalColor,
                            size = Size(size.width * 0.15f, size.height * 0.1f),
                            topLeft = Offset(center.x - size.width * 0.075f, center.y - radius),
                            style = Fill
                        )
                    }
                    type == EngineType.AUDIO_IN -> {
                        drawCircle(
                            finalColor,
                            radius = size.minDimension * 0.4f,
                            style = Stroke(width = strokeWidth)
                        )
                        cachedPath?.let { drawPath(it, finalColor, style = Stroke(width = strokeWidth)) }
                    }
                    type == EngineType.SOUNDFONT -> {
                        val headRadius = size.minDimension * 0.15f
                        val stemHeight = size.height * 0.5f
                        val note1Center = Offset(size.width * 0.3f, size.height * 0.75f)
                        val note2Center = Offset(size.width * 0.7f, size.height * 0.65f)
                        val squareSize = size.minDimension * 0.6f
                        drawRect(
                            color = finalColor.copy(alpha = if (isGenerating) 0.5f else 0.3f),
                            topLeft = Offset(size.width * 0.45f, size.height * 0.1f),
                            size = Size(squareSize, squareSize),
                            style = Stroke(width = strokeWidth)
                        )
                        drawOval(
                            finalColor,
                            topLeft = Offset(note1Center.x - headRadius, note1Center.y - headRadius * 0.8f),
                            size = Size(headRadius * 2, headRadius * 1.6f)
                        )
                        drawOval(
                            finalColor,
                            topLeft = Offset(note2Center.x - headRadius, note2Center.y - headRadius * 0.8f),
                            size = Size(headRadius * 2, headRadius * 1.6f)
                        )
                        val stemWidth = strokeWidth
                        drawLine(
                            finalColor,
                            start = Offset(note1Center.x + headRadius * 0.8f, note1Center.y),
                            end = Offset(note1Center.x + headRadius * 0.8f, note1Center.y - stemHeight),
                            strokeWidth = stemWidth
                        )
                        drawLine(
                            finalColor,
                            start = Offset(note2Center.x + headRadius * 0.8f, note2Center.y),
                            end = Offset(note2Center.x + headRadius * 0.8f, note2Center.y - stemHeight),
                            strokeWidth = stemWidth
                        )
                        val beamStart = Offset(note1Center.x + headRadius * 0.8f, note1Center.y - stemHeight)
                        val beamEnd = Offset(note2Center.x + headRadius * 0.8f, note2Center.y - stemHeight)
                        drawLine(
                            finalColor,
                            start = beamStart,
                            end = beamEnd,
                            strokeWidth = stemWidth * 2.5f
                        )
                    }
                    else -> {
                        drawRect(finalColor, style = Stroke(width = strokeWidth))
                    }
                }
            }
        }
    )
}
