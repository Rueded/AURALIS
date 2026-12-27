package com.auralis.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

/**
 * Full-track amplitude waveform seekbar (works identically when paused, in Bit-Perfect, or Offload).
 * Matches [RhythmProgressBar] drag semantics with floating time pill while scrubbing.
 */
@Composable
fun WaveformSeekBar(
    peaks: FloatArray,
    progress: Float,
    isDragging: Boolean,
    dragProgress: Float,
    durationMs: Long,
    accentColor: Color,
    onDragStart: () -> Unit,
    onDragChange: (Float) -> Unit,
    onDragEnd: () -> Unit,
    modifier: Modifier = Modifier,
    barAreaHeight: Dp = 44.dp,
    chorusRange: ChorusRange? = null,
    onChorusTap: ((Long) -> Unit)? = null
) {
    val activeFrac = (if (isDragging) dragProgress else progress).coerceIn(0f, 1f)
    val safePeaks = if (peaks.isEmpty()) FloatArray(64) { 0.22f } else peaks
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    val chorusFrac = if (chorusRange != null && durationMs > 0L && chorusRange.startMs in 1L until durationMs) {
        (chorusRange.startMs.toFloat() / durationMs).coerceIn(0.02f, 0.98f)
    } else null
    var snappedToChorus by remember(durationMs, chorusRange) { mutableStateOf(false) }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .height(barAreaHeight + 12.dp),
        contentAlignment = Alignment.Center
    ) {
        val totalWidthPx = constraints.maxWidth.toFloat().coerceAtLeast(1f)

        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(barAreaHeight)
                .pointerInput(durationMs, chorusRange) {
                    detectTapGestures { offset ->
                        if (chorusRange != null && durationMs > 0L && chorusRange.startMs in 1L until durationMs && onChorusTap != null) {
                            val cx = (chorusRange.startMs.toFloat() / durationMs).coerceIn(0.02f, 0.98f) * size.width
                            if (kotlin.math.abs(offset.x - cx) <= 16.dp.toPx()) {
                                onChorusTap(chorusRange.startMs)
                                return@detectTapGestures
                            }
                        }
                        val frac = (offset.x / size.width.toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f)
                        onDragStart()
                        onDragChange(frac)
                        onDragEnd()
                    }
                }
                .pointerInput(durationMs, chorusFrac) {
                    detectHorizontalDragGestures(
                        onDragStart = { offset ->
                            val raw = (offset.x / size.width.toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f)
                            val (snapped, isSnapped) = snapToChorusFraction(raw, chorusFrac, false)
                            if (isSnapped) {
                                haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
                            }
                            snappedToChorus = isSnapped
                            onDragStart()
                            onDragChange(snapped)
                        },
                        onDragEnd = { snappedToChorus = false; onDragEnd() },
                        onDragCancel = { snappedToChorus = false; onDragEnd() },
                        onHorizontalDrag = { change, _ ->
                            change.consume()
                            val raw = (change.position.x / size.width.toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f)
                            val (snapped, isSnapped) = snapToChorusFraction(raw, chorusFrac, snappedToChorus)
                            if (isSnapped && !snappedToChorus) {
                                haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
                            }
                            snappedToChorus = isSnapped
                            onDragChange(snapped)
                        }
                    )
                }
        ) {
            val count = safePeaks.size
            val slotW = size.width / count
            val barW = (slotW * 0.56f).coerceIn(1.5.dp.toPx(), 4.dp.toPx())
            val corner = CornerRadius(barW / 2f, barW / 2f)
            val centerY = size.height / 2f
            val maxBarH = size.height * 0.88f
            val playedX = activeFrac * size.width

            for (i in 0 until count) {
                val xCenter = i * slotW + slotW / 2f
                val h = (safePeaks[i].coerceIn(0.08f, 1f) * maxBarH).coerceAtLeast(3.dp.toPx())
                val isPlayed = xCenter <= playedX
                val color = if (isPlayed) {
                    accentColor
                } else {
                    Color.White.copy(alpha = 0.24f)
                }
                drawRoundRect(
                    color = color,
                    topLeft = Offset(xCenter - barW / 2f, centerY - h / 2f),
                    size = Size(barW, h),
                    cornerRadius = corner
                )
            }

            // Pure online chorus marker dot only (pulses softly when magnetically snapped)
            if (chorusFrac != null) {
                val cStartX = chorusFrac * size.width
                val dotY = size.height - 3.dp.toPx()
                val haloR = if (snappedToChorus) 8.dp.toPx() else 5.5.dp.toPx()
                val dotR = if (snappedToChorus) 3.8.dp.toPx() else 2.6.dp.toPx()
                drawCircle(Color.White.copy(alpha = if (snappedToChorus) 0.48f else 0.30f), haloR, Offset(cStartX, dotY))
                drawCircle(Color.White.copy(alpha = 0.98f), dotR, Offset(cStartX, dotY))
            }

            // Crisp playhead hairline
            val headW = if (isDragging) 2.5.dp.toPx() else 1.8.dp.toPx()
            drawRoundRect(
                color = Color.White,
                topLeft = Offset((playedX - headW / 2f).coerceIn(0f, size.width - headW), 0f),
                size = Size(headW, size.height),
                cornerRadius = CornerRadius(headW / 2f, headW / 2f)
            )
        }

        if (isDragging && durationMs > 0L) {
            val previewMs = (activeFrac * durationMs).toLong().coerceIn(0L, durationMs)
            val pillOffset = ((activeFrac * totalWidthPx) - totalWidthPx / 2f)
                .coerceIn(-totalWidthPx / 2f + 36f, totalWidthPx / 2f - 36f)
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .offset { IntOffset(pillOffset.roundToInt(), -24) }
                    .clip(CircleShape)
                    .background(Color(0xE6141720))
                    .padding(horizontal = 8.dp, vertical = 2.dp)
            ) {
                Text(
                    text = formatTime(previewMs),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White
                )
            }
        }
    }
}
