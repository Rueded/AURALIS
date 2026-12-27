package com.auralis.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlin.math.pow

/**
 * 律动条的数据层：前层 live（实时跟着频谱跳）+ 后层 peak（峰值保持、慢速下落，像影子）。
 * 极细 EQ (Pro) 背景和全屏播放器的律动进度条共用这一份，两边的"手感"完全一致。
 *
 * 灵敏度：读设置里的 "reactive_sensitivity"（0.5x~3.0x，默认 1.5x）——
 * 以前这个滑块只影响耀斑 / 地平线的瞬态闪光，极细 EQ 的柱子根本没接，所以怎么调都没用。
 */
@Stable
class RhythmBars(val barCount: Int) {
    val live = FloatArray(barCount)
    val peak = FloatArray(barCount)
    private val raw = FloatArray(barCount)
    /** 每帧自增，仅用来让 Canvas 在 draw 阶段订阅重绘（不会触发整体重组）。 */
    var tick by mutableLongStateOf(0L)
    /** 灵敏度倍率：1.0 = 默认档（设置里 1.5x）。 */
    @Volatile var gain = 1f

    internal fun update() {
        // 4..122 号频段 ≈ 30Hz ~ 16kHz。再往上大多数有损文件本来就是空的，画出来只是一排死柱子。
        val lo0 = BAND_LO
        val span = BAND_HI - BAND_LO
        val bands = VisualizerData.fftBandsDb
        for (i in 0 until barCount) {
            val lo = lo0 + (i * span) / barCount
            val hi = (lo0 + ((i + 1) * span) / barCount).coerceAtLeast(lo + 1).coerceAtMost(bands.size)
            var target = 0f
            for (b in lo until hi) if (bands[b] > target) target = bands[b]
            // 曲线压一压：只有真正响的频段才会冲高，底噪和小声部分不再一直"毛毛躁躁"
            raw[i] = (target.pow(1.7f) * 0.9f * gain).coerceIn(0f, 1f)
        }
        for (i in 0 until barCount) {
            // 3 点平滑：柱子很密的时候，相邻柱子别各跳各的，整体呈现一条连续的"山形"轮廓
            val l = raw[(i - 1).coerceAtLeast(0)]
            val r = raw[(i + 1).coerceAtMost(barCount - 1)]
            val t = l * 0.25f + raw[i] * 0.5f + r * 0.25f
            live[i] += (if (t > live[i]) 0.45f else 0.12f) * (t - live[i])
            peak[i] = maxOf(live[i], peak[i] - 0.008f)
        }
        tick++
    }

    internal fun decay(): Boolean {
        var any = false
        for (i in 0 until barCount) {
            live[i] *= 0.88f; peak[i] *= 0.93f
            if (live[i] > 0.004f || peak[i] > 0.004f) any = true else { live[i] = 0f; peak[i] = 0f }
        }
        tick++
        return any
    }

    companion object {
        const val BAND_LO = 4
        const val BAND_HI = 123
    }
}

@Composable
fun rememberRhythmBars(isPlaying: Boolean, barCount: Int): RhythmBars {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("MusicSyncPrefs", android.content.Context.MODE_PRIVATE) }
    val bars = remember(barCount) { RhythmBars(barCount) }
    LaunchedEffect(isPlaying, bars) {
        if (isPlaying) {
            var n = 0
            while (isActive) {
                if (n++ % 30 == 0) bars.gain = (prefs.getFloat("reactive_sensitivity", 1.5f) / 1.5f).coerceIn(0.3f, 2.2f)
                bars.update()
                delay(16L)
            }
        } else {
            while (isActive && bars.decay()) delay(16L)
        }
    }
    return bars
}

/** 灰色层整体向右错开的根数：白色层是"当前帧"，灰色层是同一条山形右移几根的峰值保持，像画 graph 时两条错位的曲线。 */
const val RHYTHM_GRAY_SHIFT_BARS = 5

/**
 * 画两层律动柱。baseline = 柱子底边（进度轨道的上沿）；maxH = 柱子最大高度。
 * 灰色层在后（右移 [RHYTHM_GRAY_SHIFT_BARS] 根），亮色层在前（played 左侧更亮）。
 */
internal fun androidx.compose.ui.graphics.drawscope.DrawScope.drawRhythmLayers(
    bars: RhythmBars,
    baseline: Float,
    maxH: Float,
    slot: Float,
    stroke: Float,
    front: Color,
    back: Color,
    playedX: Float
) {
    val n = bars.barCount
    val shift = RHYTHM_GRAY_SHIFT_BARS.coerceAtMost(n - 1)
    val minH = 1.dp.toPx()
    for (i in shift until n) {
        val x = slot * i + slot / 2f
        val h = minH + (maxH - minH) * bars.peak[i - shift]
        drawLine(back, Offset(x, baseline), Offset(x, baseline - h), stroke, StrokeCap.Butt)
    }
    for (i in 0 until n) {
        val x = slot * i + slot / 2f
        val h = minH + (maxH - minH) * bars.live[i]
        drawLine(front.copy(alpha = if (x <= playedX) 0.98f else 0.60f), Offset(x, baseline), Offset(x, baseline - h), stroke, StrokeCap.Butt)
    }
}

/**
 * Magnetic snap helper for the online chorus marker dot:
 * enters snap within ±2.2% of bar width, releases cleanly past ±2.8% hysteresis.
 */
internal fun snapToChorusFraction(
    rawFrac: Float,
    chorusFrac: Float?,
    wasSnapped: Boolean
): Pair<Float, Boolean> {
    if (chorusFrac == null) return rawFrac to false
    val dist = kotlin.math.abs(rawFrac - chorusFrac)
    val enterThreshold = 0.022f
    val exitThreshold = 0.028f
    val nowSnapped = if (wasSnapped) dist <= exitThreshold else dist <= enterThreshold
    return (if (nowSnapped) chorusFrac else rawFrac) to nowSnapped
}

/**
 * 全屏播放器的"律动进度条"：律动柱直接长在 2dp 细线进度条上，中间没有缝隙，整体是一个控件。
 *   - 很多根极细竖线（每根约 1.6dp，间隔 1dp），频谱从低频到高频铺满整条宽度；
 *   - 两层：后层灰色峰值保持，前层亮色实时跳动（颜色取封面主题色再提亮一点）；
 *   - 进度圆点压在轨道上，可拖动、可点击跳转，拖动时有时间气泡。
 */
@Composable
fun RhythmProgressBar(
    isPlaying: Boolean,
    accentColor: Color,
    progress: Float,
    isDragging: Boolean,
    dragProgress: Float,
    durationMs: Long,
    onDragStart: () -> Unit,
    onDragChange: (Float) -> Unit,
    onDragEnd: () -> Unit,
    modifier: Modifier = Modifier,
    barAreaHeight: Dp = 46.dp,
    chorusRange: ChorusRange? = null,
    onChorusTap: ((Long) -> Unit)? = null
) {
    val trackH = 2.dp
    val knobR = if (isDragging) 7.dp else 4.5.dp
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    val chorusFrac = if (chorusRange != null && durationMs > 0L && chorusRange.startMs in 1L until durationMs) {
        (chorusRange.startMs.toFloat() / durationMs).coerceIn(0.02f, 0.98f)
    } else null
    var snappedToChorus by remember(durationMs, chorusRange) { mutableStateOf(false) }

    BoxWithConstraints(modifier = modifier.fillMaxWidth().height(barAreaHeight + trackH + 14.dp)) {
        val barCount = (maxWidth / 2.6.dp).toInt().coerceIn(48, 150)
        val bars = rememberRhythmBars(isPlaying, barCount)
        val display = (if (isDragging) dragProgress else progress).coerceIn(0f, 1f)
        val frontBase = lerp(Color.White, accentColor, 0.30f)
        val backColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.20f)
        val trackBg = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.18f)

        if (isDragging && durationMs > 0) {
            val bubbleGlass = rememberGlassSurfaceStyle(strong = true)
            Surface(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .offset(x = (display * (maxWidth.value - 56f)).coerceAtLeast(0f).dp),
                shape = RoundedCornerShape(10.dp),
                color = bubbleGlass.fill,
                border = androidx.compose.foundation.BorderStroke(0.75.dp, bubbleGlass.border),
                tonalElevation = 0.dp,
                shadowElevation = 0.dp
            ) {
                Text(
                    formatTime((dragProgress * durationMs).toLong()),
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = accentColor
                )
            }
        }

        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(durationMs, chorusRange) {
                    detectTapGestures(onTap = { off ->
                        if (chorusRange != null && durationMs > 0L && chorusRange.startMs in 1L until durationMs && onChorusTap != null) {
                            val cx = (chorusRange.startMs.toFloat() / durationMs).coerceIn(0.02f, 0.98f) * size.width
                            if (kotlin.math.abs(off.x - cx) <= 16.dp.toPx()) {
                                onChorusTap(chorusRange.startMs)
                                return@detectTapGestures
                            }
                        }
                        onDragStart(); onDragChange((off.x / size.width).coerceIn(0f, 1f)); onDragEnd()
                    })
                }
                .pointerInput(durationMs, chorusFrac) {
                    detectHorizontalDragGestures(
                        onDragStart = { off ->
                            val raw = (off.x / size.width).coerceIn(0f, 1f)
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
                            val raw = (change.position.x / size.width).coerceIn(0f, 1f)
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
            @Suppress("UNUSED_VARIABLE") val subscribe = bars.tick
            val areaH = barAreaHeight.toPx()
            val th = trackH.toPx()
            val baseline = areaH + 6.dp.toPx()          // 柱子底边 = 轨道上沿
            val slot = size.width / barCount
            val stroke = (slot * 0.62f).coerceAtLeast(1.2f)
            val minH = 1.dp.toPx()
            val playedX = size.width * display

            // 柱子：灰色层（右移错位）在后，亮色层在前
            drawRhythmLayers(bars, baseline, areaH, slot, stroke, frontBase, backColor, playedX)

            // 轨道（紧贴柱子底边）
            val r = th / 2f
            drawRoundRect(trackBg, Offset(0f, baseline), Size(size.width, th), CornerRadius(r, r))
            if (playedX > 0f) drawRoundRect(accentColor, Offset(0f, baseline), Size(playedX, th), CornerRadius(r, r))
            // Pure online chorus marker dot only (pulses softly when magnetically snapped)
            if (chorusFrac != null) {
                val cStartX = chorusFrac * size.width
                val cy = baseline + th / 2f
                val haloR = if (snappedToChorus) 8.dp.toPx() else 5.5.dp.toPx()
                val dotR = if (snappedToChorus) 3.8.dp.toPx() else 2.6.dp.toPx()
                drawCircle(Color.White.copy(alpha = if (snappedToChorus) 0.48f else 0.30f), haloR, Offset(cStartX, cy))
                drawCircle(Color.White.copy(alpha = 0.98f), dotR, Offset(cStartX, cy))
            }
            drawCircle(accentColor, knobR.toPx(), Offset(playedX.coerceIn(knobR.toPx(), size.width - knobR.toPx()), baseline + th / 2f))
        }
    }
}
