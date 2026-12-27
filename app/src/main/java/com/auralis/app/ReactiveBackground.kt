package com.auralis.app

import android.graphics.Paint
import android.graphics.RuntimeShader
import android.os.Build
import android.os.SystemClock
import androidx.compose.animation.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

enum class BackgroundMode {
    FLUID_AURORA,
    ALBUM_MESH,
    HORIZON,
    STARDUST,
    OLED_MINIMAL
}

/** 兼容旧版 7 种 bg_mode 名称，平滑映射到 5 款旗舰背景模式（新增 Apple Music 风格唱片弥散 ALBUM_MESH）。 */
fun backgroundModeFromPref(raw: String?): BackgroundMode = when (raw) {
    "FLUID_AURORA", "AURORA", "FLUID", "BREATHING" -> BackgroundMode.FLUID_AURORA
    "ALBUM_MESH" -> BackgroundMode.ALBUM_MESH
    "HORIZON", "CLASSIC_EQ" -> BackgroundMode.HORIZON
    "STARDUST" -> BackgroundMode.STARDUST
    "OLED_MINIMAL", "STATIC" -> BackgroundMode.OLED_MINIMAL
    else -> BackgroundMode.FLUID_AURORA
}

private const val AGSL_FLUID_AURORA_SRC = """
uniform float2 uResolution;
uniform float uTime;
uniform float uSmooth;
uniform float3 uBase;
uniform float3 uColor0;
uniform float3 uColor1;
uniform float3 uColor2;
uniform float uDim;

float hash21(float2 p) {
    p = fract(p * float2(123.34, 456.21));
    p += dot(p, p + 45.32);
    return fract(p.x * p.y);
}

half4 main(float2 fragCoord) {
    float2 uv = fragCoord / max(uResolution, float2(1.0));
    float aspect = uResolution.x / max(uResolution.y, 1.0);
    float2 p = float2((uv.x - 0.5) * aspect, uv.y - 0.5);

    float t = uTime;
    float2 q = float2(
        sin(p.y * 2.1 + t * 0.9) + cos(p.x * 1.8 - t * 0.7),
        cos(p.x * 2.2 - t * 0.8) + sin(p.y * 1.7 + t * 1.1)
    );
    float2 r = p + 0.22 * q;

    // 复刻 v15.3 经典深邃丝绒宝石极光：分层 mix 叠色 + 丝滑 uSmooth 律动呼吸（零 uBurst 爆闪），
    // 兼顾浓郁鲜艳色泽与白色歌名/队列的高对比度可读性。
    float w0 = exp(-1.85 * dot(r - float2(-0.30 * aspect, -0.24), r - float2(-0.30 * aspect, -0.24)));
    float w1 = exp(-1.65 * dot(r - float2(0.30 * aspect, 0.12),  r - float2(0.30 * aspect, 0.12)));
    float w2 = exp(-2.15 * dot(r - float2(-0.06 * aspect, 0.32), r - float2(-0.06 * aspect, 0.32)));

    float pulse = 1.0 + uSmooth * 0.18;
    float3 col = uBase * 0.42;
    col = mix(col, uColor0, clamp(w0 * 0.86 * pulse, 0.0, 0.90));
    col = mix(col, uColor1, clamp(w1 * 0.80 * pulse, 0.0, 0.86));
    col += uColor2 * clamp(w2 * (0.30 + uSmooth * 0.16), 0.0, 0.48);

    float vig = smoothstep(1.18, 0.18, length(p * float2(0.82, 0.92)));
    col *= mix(0.44, 0.98, vig);
    col *= mix(1.0, 0.74, smoothstep(0.54, 1.0, uv.y));
    col *= (1.0 - clamp(uDim, 0.0, 0.65));

    float grain = (hash21(fragCoord) - 0.5) * 0.018;
    col = clamp(col + grain, 0.0, 1.0);
    return half4(half3(col), 1.0);
}
"""

/**
 * 零重组颜色平滑过渡：仅在 drawBehind 绘制阶段读取 .value，
 * 切歌时以原生刷新率渐变颜色而完全不触发 Composable 重组。
 */
@Composable
internal fun rememberSmoothColor(target: Color, durationMs: Int = 850): State<Color> {
    val anim = remember { Animatable(target) }
    LaunchedEffect(target) {
        if (anim.value != target) {
            anim.animateTo(target, tween(durationMillis = durationMs, easing = FastOutSlowInEasing))
        }
    }
    return anim.asState()
}

@Composable
fun ReactiveBackground(
    dominantColor: Color,
    palette: AlbumPalette?,
    mode: BackgroundMode,
    isPlaying: Boolean,
    audioSessionId: Int,
    modifier: Modifier = Modifier,
    dimForOverlay: Boolean = false,
    content: @Composable BoxScope.() -> Unit
) {
    val surface = MaterialTheme.colorScheme.surface
    val smoothPrimary = rememberSmoothColor(dominantColor)
    val smoothSecondary = rememberSmoothColor(palette?.secondary ?: dominantColor)
    val smoothAccent = rememberSmoothColor(palette?.accent ?: palette?.secondary ?: dominantColor)
    val smoothSurface = rememberSmoothColor(surface, durationMs = 500)
    val dimAlpha by animateFloatAsState(
        targetValue = if (dimForOverlay) 0.36f else 0f,
        animationSpec = tween(durationMillis = 320, easing = FastOutSlowInEasing),
        label = "bgOverlayDim"
    )

    when (mode) {
        BackgroundMode.FLUID_AURORA -> FluidAuroraBackground(
            palette = palette,
            dominantColor = dominantColor,
            isPlaying = isPlaying,
            dimAlpha = dimAlpha,
            modifier = modifier,
            content = content
        )
        BackgroundMode.ALBUM_MESH -> AlbumMeshBlurBackground(
            palette = palette,
            dominantColor = dominantColor,
            isPlaying = isPlaying,
            dimAlpha = dimAlpha,
            modifier = modifier,
            content = content
        )
        BackgroundMode.HORIZON -> PremiumHorizonBackground(
            dominantColorState = smoothPrimary,
            accentState = smoothAccent,
            isPlaying = isPlaying,
            dimAlpha = dimAlpha,
            modifier = modifier,
            content = content
        )
        BackgroundMode.STARDUST -> StardustBackground(
            dominantColorState = smoothPrimary,
            accentState = smoothAccent,
            isPlaying = isPlaying,
            dimAlpha = dimAlpha,
            modifier = modifier,
            content = content
        )
        BackgroundMode.OLED_MINIMAL -> OledMinimalBackground(
            dominantColorState = smoothPrimary,
            accentState = smoothSecondary,
            surfaceState = smoothSurface,
            dimAlpha = dimAlpha,
            modifier = modifier,
            content = content
        )
    }
}

private class AudioLevelStates(
    val smooth: State<Float>,
    val burst: State<Float>
)

@Composable
private fun rememberAudioLevelStates(isPlaying: Boolean): AudioLevelStates {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("MusicSyncPrefs", android.content.Context.MODE_PRIVATE) }
    val smoothState = remember { mutableFloatStateOf(0f) }
    val burstState = remember { mutableFloatStateOf(0f) }
    var movingAverage by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(isPlaying) {
        if (isPlaying) {
            var sens = prefs.getFloat("reactive_sensitivity", 1.5f)
            var tick = 0
            while (isActive) {
                if (tick++ % 30 == 0) sens = prefs.getFloat("reactive_sensitivity", 1.5f)
                val bassEnergy = VisualizerData.fftBands.slice(0..5).average().toFloat() * 6f
                val midEnergy = VisualizerData.fftBands.slice(6..45).average().toFloat() * 4f
                val trebleEnergy = VisualizerData.fftBands.slice(46..110).average().toFloat() * 3f

                val raw = (bassEnergy * 0.6f + midEnergy * 0.3f + trebleEnergy * 0.1f).coerceIn(0f, 1f)
                val scaled = (raw * (sens / 1.5f)).coerceIn(0f, 1f)
                val curSmooth = smoothState.floatValue
                smoothState.floatValue = curSmooth + (if (scaled > curSmooth) 0.16f else 0.05f) * (scaled - curSmooth)

                movingAverage += 0.05f * (raw - movingAverage)
                val threshold = movingAverage * 1.10f
                val burst = if (raw > threshold && threshold > 0.001f) (raw - threshold) * 10.0f * sens else 0f
                val target = burst.coerceIn(0f, 1f)
                val curBurst = burstState.floatValue
                burstState.floatValue = if (target > curBurst) target else {
                    val decayed = curBurst * 0.88f
                    if (decayed < 0.01f) 0f else decayed
                }
                delay(16L)
            }
        } else {
            smoothState.floatValue = 0f
            burstState.floatValue = 0f
            movingAverage = 0f
        }
    }
    return remember { AudioLevelStates(smoothState, burstState) }
}

/**
 * 复刻 v15.3 深受好评的高饱和宝石调色：浓郁鲜艳不惨白，
 * 同时对纯黑白/灰调封面（[isMonochrome] == true）原样保留其高雅曜石/珍珠银质感。
 */
private fun tuneAuroraColor(c: Color, isMonochrome: Boolean, targetValue: Float = 0.78f): Color {
    if (isMonochrome) return c
    val hsv = FloatArray(3)
    android.graphics.Color.colorToHSV(c.toArgb(), hsv)
    hsv[1] = (hsv[1] * 1.25f).coerceIn(0.48f, 1.0f)
    hsv[2] = targetValue.coerceIn(0.40f, 0.86f)
    return Color(android.graphics.Color.HSVToColor(hsv))
}

@Composable
private fun FluidAuroraBackground(
    palette: AlbumPalette?,
    dominantColor: Color,
    isPlaying: Boolean,
    dimAlpha: Float,
    modifier: Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    val levels = rememberAudioLevelStates(isPlaying)
    val flowPhase = remember { mutableFloatStateOf(0f) }
    val playingState by rememberUpdatedState(isPlaying)
    LaunchedEffect(Unit) {
        var lastNanos = 0L
        while (isActive) {
            withFrameNanos { t ->
                val dt = if (lastNanos == 0L) 0f else ((t - lastNanos) / 1_000_000_000f).coerceIn(0f, 0.05f)
                lastNanos = t
                val speed = if (playingState) (0.22f + levels.smooth.value * 0.35f) else 0.06f
                flowPhase.floatValue = (flowPhase.floatValue + dt * speed) % 6283.185f
            }
        }
    }

    val isMono = palette?.isMonochrome == true
    val sw = palette?.swatches.orEmpty()
    val targetBase = remember(palette, dominantColor, isMono) {
        tuneAuroraColor(dominantColor, isMono, 0.68f)
    }
    val targetC0 = remember(sw, dominantColor, palette, isMono) {
        tuneAuroraColor(sw.getOrNull(0) ?: palette?.primary ?: dominantColor, isMono, 0.78f)
    }
    val targetC1 = remember(sw, dominantColor, palette, isMono) {
        tuneAuroraColor(sw.getOrNull(1) ?: palette?.secondary ?: dominantColor, isMono, 0.70f)
    }
    val targetC2 = remember(sw, dominantColor, palette, isMono) {
        tuneAuroraColor(sw.getOrNull(2) ?: palette?.accent ?: palette?.tertiary ?: dominantColor, isMono, 0.82f)
    }

    val animBase = rememberSmoothColor(targetBase, 950)
    val animC0 = rememberSmoothColor(targetC0, 950)
    val animC1 = rememberSmoothColor(targetC1, 950)
    val animC2 = rememberSmoothColor(targetC2, 950)

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        val shader = remember { RuntimeShader(AGSL_FLUID_AURORA_SRC) }
        val paint = remember(shader) { Paint().apply { this.shader = shader } }
        Box(modifier = modifier.drawBehind {
            val t = flowPhase.floatValue
            val smoothVal = levels.smooth.value
            val b = animBase.value
            val c0 = animC0.value
            val c1 = animC1.value
            val c2 = animC2.value
            shader.setFloatUniform("uResolution", size.width.coerceAtLeast(1f), size.height.coerceAtLeast(1f))
            shader.setFloatUniform("uTime", t)
            shader.setFloatUniform("uSmooth", smoothVal)
            shader.setFloatUniform("uBase", b.red, b.green, b.blue)
            shader.setFloatUniform("uColor0", c0.red, c0.green, c0.blue)
            shader.setFloatUniform("uColor1", c1.red, c1.green, c1.blue)
            shader.setFloatUniform("uColor2", c2.red, c2.green, c2.blue)
            shader.setFloatUniform("uDim", dimAlpha)
            paint.shader = shader
            drawIntoCanvas { canvas ->
                canvas.nativeCanvas.drawRect(0f, 0f, size.width, size.height, paint)
            }
        }) { content() }
    } else {
        // Android 10–12 Canvas 回退：浓郁深邃极光渐变（零刺眼爆闪）
        val deepTint = lerp(animBase.value, Color.Black, 0.56f)
        val highlightTint = lerp(animC2.value, Color.White, 0.16f)
        val blobs = listOf(animC0, animC1, animC2)
        Box(modifier = modifier.drawBehind {
            val t = flowPhase.floatValue.toDouble()
            val smoothVal = levels.smooth.value
            fun wave(period: Double, phase: Double) = sin(t * 2.0 / period + phase).toFloat()

            drawRect(Brush.verticalGradient(listOf(animBase.value, deepTint)))
            val tx = doubleArrayOf(3.2, 4.1, 5.3)
            val ty = doubleArrayOf(2.7, 3.5, 4.7)
            val ph = doubleArrayOf(0.0, 2.1, 4.2)
            for (k in blobs.indices) {
                val cx = size.width * (0.5f + 0.48f * wave(tx[k], ph[k]))
                val cy = size.height * (0.5f + 0.48f * wave(ty[k], ph[k] + 1.0))
                val pulse = (0.58f + smoothVal * 0.18f).coerceAtMost(0.80f)
                drawRect(
                    Brush.radialGradient(
                        listOf(blobs[k].value.copy(alpha = pulse), Color.Transparent),
                        center = Offset(cx, cy),
                        radius = size.maxDimension * (0.58f + 0.08f * k)
                    )
                )
            }
            val glowPulse = (0.12f + smoothVal * 0.20f).coerceAtMost(0.36f)
            drawRect(
                Brush.radialGradient(
                    listOf(highlightTint.copy(alpha = glowPulse), Color.Transparent),
                    center = Offset(
                        size.width * (0.5f + 0.36f * wave(3.8, 0.8)),
                        size.height * (0.45f + 0.34f * wave(3.1, 1.9))
                    ),
                    radius = size.maxDimension * 0.42f
                )
            )
            drawRect(
                Brush.radialGradient(
                    listOf(Color.Transparent, Color.Black.copy(alpha = 0.42f)),
                    center = Offset(size.width / 2f, size.height / 2f),
                    radius = size.maxDimension * 0.78f
                )
            )
            if (dimAlpha > 0.005f) drawRect(Color.Black.copy(alpha = dimAlpha))
        }) { content() }
    }
}

private data class StarParticle(
    val xRatio: Float,
    val yOffset: Float,
    val speed: Float,
    val baseSize: Float,
    val reactSensitivity: Float,
    val flareType: Int,
    val initialAngle: Float,
    val rotationSpeed: Float,
    val rayProportions: FloatArray,
    val twinkleSpeed: Float,
    val driftSpeed: Float
)

@Composable
private fun StardustBackground(
    dominantColorState: State<Color>,
    accentState: State<Color>,
    isPlaying: Boolean,
    dimAlpha: Float,
    modifier: Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    val levelStates = rememberAudioLevelStates(isPlaying)
    val phaseAnim = remember { androidx.compose.animation.core.Animatable(0f) }
    LaunchedEffect(isPlaying) {
        if (!isPlaying) return@LaunchedEffect
        while (isActive) {
            phaseAnim.animateTo(
                targetValue = phaseAnim.value + 120f,
                animationSpec = tween(30000, easing = LinearEasing)
            )
        }
    }

    val particles = remember {
        List(100) {
            val rand = Math.random()
            val type = when {
                rand > 0.78 -> 8
                rand > 0.48 -> 6
                rand > 0.18 -> 4
                else -> 0
            }
            val lineCount = type / 2
            val proportions = FloatArray(lineCount)
            when (type) {
                8 -> {
                    proportions[0] = 1.0f
                    proportions[1] = 0.45f + Math.random().toFloat() * 0.15f
                    proportions[2] = 0.80f + Math.random().toFloat() * 0.15f
                    proportions[3] = 0.45f + Math.random().toFloat() * 0.15f
                }
                6 -> {
                    proportions[0] = 1.0f
                    proportions[1] = 0.6f + Math.random().toFloat() * 0.3f
                    proportions[2] = 0.6f + Math.random().toFloat() * 0.3f
                }
                4 -> {
                    proportions[0] = 1.0f
                    proportions[1] = 0.6f + Math.random().toFloat() * 0.35f
                }
            }
            StarParticle(
                xRatio = Math.random().toFloat(),
                yOffset = Math.random().toFloat(),
                speed = 0.25f + Math.random().toFloat() * 0.85f,
                baseSize = 0.6f + Math.random().toFloat() * 1.2f,
                reactSensitivity = if (type == 8) 1.2f + Math.random().toFloat() * 1.4f else 0.5f + Math.random().toFloat() * 1.4f,
                flareType = type,
                initialAngle = (Math.random() * 360).toFloat(),
                rotationSpeed = ((Math.random() - 0.5f) * 14f).toFloat(),
                rayProportions = proportions,
                twinkleSpeed = 0.35f + Math.random().toFloat() * 0.9f,
                driftSpeed = ((Math.random() - 0.5f) * 1.4f).toFloat()
            )
        }
    }

    Box(modifier = modifier.drawBehind {
        val phase = phaseAnim.value
        val displayAmp = levelStates.burst.value
        val dominantColor = dominantColorState.value
        val accent = accentState.value
        drawRect(
            Brush.verticalGradient(
                listOf(dominantColor.copy(alpha = 0.14f), Color.Black)
            )
        )

        val w = size.width.coerceAtLeast(1f)
        val h = size.height.coerceAtLeast(1f)
        particles.forEach { star ->
            val twinkle = (sin(phase * star.twinkleSpeed + star.xRatio * 100f) * 0.5f + 0.5f)
            val yPos = ((star.yOffset * h - phase * star.speed * 18f) % h + h) % h
            val xPos = ((star.xRatio * w + phase * star.driftSpeed * 12f) % w + w) % w
            val audioReact = displayAmp * star.reactSensitivity
            val react = audioReact + (twinkle * 0.25f)
            val pRadius = star.baseSize + (react * 0.8f)
            val fadeOut = (yPos / h).coerceIn(0f, 1f)
            val finalAlpha = ((0.16f + react * 1.05f) * fadeOut).coerceIn(0f, 0.95f)
            val centerOffset = Offset(xPos, yPos)
            val pColor = if (star.flareType == 8) accent else lerp(dominantColor, Color.White, 0.24f)

            if (react > 0.05f) {
                val glowRadius = pRadius * 3.6f
                drawCircle(
                    Brush.radialGradient(listOf(pColor.copy(alpha = finalAlpha * 0.34f), Color.Transparent), center = centerOffset, radius = glowRadius),
                    radius = glowRadius,
                    center = centerOffset
                )
            }
            drawCircle(color = pColor.copy(alpha = finalAlpha), radius = pRadius, center = centerOffset)

            if (star.flareType > 0) {
                val baseFlareLen = star.baseSize * (if (star.flareType == 8) 12f else 8f) * (react + 0.28f)
                val flareStroke = 0.6f + (react * 0.55f)
                val lineCount = star.flareType / 2
                val angleStep = 180f / lineCount
                for (i in 0 until lineCount) {
                    val currentAngle = star.initialAngle + phase * star.rotationSpeed + (i * angleStep)
                    val rad = Math.toRadians(currentAngle.toDouble()).toFloat()
                    val prop = star.rayProportions[i]
                    val dx = cos(rad) * baseFlareLen * prop
                    val dy = sin(rad) * baseFlareLen * prop
                    val startOffset = Offset(xPos - dx, yPos - dy)
                    val endOffset = Offset(xPos + dx, yPos + dy)
                    val centerColor = pColor.copy(alpha = (finalAlpha * (0.48f + 0.5f * prop)).coerceIn(0f, 1f))
                    val flareBrush = Brush.linearGradient(
                        colors = listOf(Color.Transparent, centerColor, Color.Transparent),
                        start = startOffset,
                        end = endOffset
                    )
                    drawLine(brush = flareBrush, start = startOffset, end = endOffset, strokeWidth = flareStroke * 2.2f, cap = StrokeCap.Butt)
                    drawLine(brush = flareBrush, start = startOffset, end = endOffset, strokeWidth = flareStroke * 0.55f, cap = StrokeCap.Butt)
                }
            }
        }
        if (dimAlpha > 0.005f) drawRect(Color.Black.copy(alpha = dimAlpha))
    }) { content() }
}

@Composable
private fun PremiumHorizonBackground(
    dominantColorState: State<Color>,
    accentState: State<Color>,
    isPlaying: Boolean,
    dimAlpha: Float,
    modifier: Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    val levels = rememberAudioLevelStates(isPlaying)
    val phaseState = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(isPlaying) {
        if (!isPlaying) return@LaunchedEffect
        var lastNanos = 0L
        while (isActive) {
            withFrameNanos { t ->
                val dt = if (lastNanos == 0L) 0f else ((t - lastNanos) / 1_000_000_000f).coerceIn(0f, 0.05f)
                lastNanos = t
                phaseState.floatValue = (phaseState.floatValue + dt * 85f) % 360f
            }
        }
    }

    Box(modifier = modifier.drawBehind {
        val phase = phaseState.floatValue
        val smoothAmp = levels.smooth.value
        val burstAmp = levels.burst.value
        val dominantColor = dominantColorState.value
        val accent = accentState.value
        drawRect(Brush.verticalGradient(listOf(dominantColor.copy(alpha = 0.16f), Color(0xFF040508))))

        val bottomReservedPx = 260.dp.toPx()
        val centerY = (size.height - bottomReservedPx).coerceAtLeast(size.height * 0.45f)
        val glowHeight = size.height * 0.14f + (smoothAmp * size.height * 0.28f) + (burstAmp * size.height * 0.12f)
        val bandAlpha = (0.14f + smoothAmp * 0.24f + burstAmp * 0.16f).coerceIn(0f, 0.55f)

        // 双层柔和极光地平线，无硬线条感
        drawRect(
            brush = Brush.verticalGradient(listOf(Color.Transparent, accent.copy(alpha = bandAlpha)), startY = centerY - glowHeight, endY = centerY),
            topLeft = Offset(0f, centerY - glowHeight),
            size = Size(size.width, glowHeight)
        )
        drawRect(
            brush = Brush.verticalGradient(listOf(accent.copy(alpha = bandAlpha), Color.Transparent), startY = centerY, endY = centerY + glowHeight * 0.85f),
            topLeft = Offset(0f, centerY),
            size = Size(size.width, glowHeight * 0.85f)
        )

        val wavePath = Path()
        wavePath.moveTo(0f, centerY)
        val radPhase = Math.toRadians(phase.toDouble()).toFloat()
        val amp = 18f * burstAmp + 10f * smoothAmp
        for (x in 0..size.width.toInt() step 16) {
            val nx = x / size.width
            val mask = 1f - (nx * 2f - 1f).pow(2)
            val yOffset = sin(nx * 14f + radPhase) * amp * mask
            wavePath.lineTo(x.toFloat(), centerY + yOffset)
        }
        drawPath(path = wavePath, color = dominantColor.copy(alpha = 0.22f + bandAlpha * 0.45f), style = Stroke(width = 6f, cap = StrokeCap.Round))
        drawPath(path = wavePath, color = lerp(dominantColor, Color.White, 0.25f).copy(alpha = 0.42f + bandAlpha * 0.5f), style = Stroke(width = 1.6f, cap = StrokeCap.Round))
        if (dimAlpha > 0.005f) drawRect(Color.Black.copy(alpha = dimAlpha))
    }) { content() }
}

@Composable
private fun OledMinimalBackground(
    dominantColorState: State<Color>,
    accentState: State<Color>,
    surfaceState: State<Color>,
    dimAlpha: Float,
    modifier: Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    Box(modifier = modifier.drawBehind {
        val topTint = dominantColorState.value.copy(alpha = if (dimAlpha > 0.05f) 0.12f else 0.20f)
        val midTint = accentState.value.copy(alpha = if (dimAlpha > 0.05f) 0.05f else 0.09f)
        val surface = lerp(surfaceState.value, Color.Black, 0.82f)
        drawRect(
            Brush.verticalGradient(
                0.0f to topTint,
                0.42f to midTint,
                0.85f to surface,
                1.0f to Color.Black
            )
        )
        if (dimAlpha > 0.005f) drawRect(Color.Black.copy(alpha = dimAlpha * 0.6f))
    }) { content() }
}

/**
 * 第 5 款旗舰背景：Apple Music 风格「唱片弥散（Album Mesh Blur）」。
 * 直接把当前真实封面大幅超柔模糊、双层反向缓慢漂移旋转，并叠加暗角与微颗粒防色带，
 * 无封面时平滑回退到 FluidAurora。
 */
@Composable
private fun AlbumMeshBlurBackground(
    palette: AlbumPalette?,
    dominantColor: Color,
    isPlaying: Boolean,
    dimAlpha: Float,
    modifier: Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    val coverBitmap by PlayerStateHolder.coverBitmap.collectAsState()
    if (coverBitmap == null) {
        FluidAuroraBackground(palette, dominantColor, isPlaying, dimAlpha, modifier, content)
        return
    }
    val drift = remember { mutableFloatStateOf(0f) }
    val playingState by rememberUpdatedState(isPlaying)
    LaunchedEffect(Unit) {
        var lastNanos = 0L
        while (isActive) {
            withFrameNanos { t ->
                val dt = if (lastNanos == 0L) 0f else ((t - lastNanos) / 1_000_000_000f).coerceIn(0f, 0.05f)
                lastNanos = t
                val speed = if (playingState) 0.14f else 0.03f
                drift.floatValue = (drift.floatValue + dt * speed) % 6283.185f
            }
        }
    }
    val baseBg = rememberSmoothColor(palette?.background ?: Color(0xFF0A0C12), 700)
    Box(modifier = modifier.drawBehind { drawRect(baseBg.value) }) {
        val bmp = coverBitmap
        if (bmp != null) {
            val blurModifier = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                Modifier.graphicsLayer {
                    val d = drift.floatValue
                    scaleX = 2.05f
                    scaleY = 2.05f
                    rotationZ = sin(d * 0.4f) * 18f
                    translationX = cos(d * 0.35f) * 48f
                    translationY = sin(d * 0.30f) * 48f
                    renderEffect = android.graphics.RenderEffect
                        .createBlurEffect(115f, 115f, android.graphics.Shader.TileMode.MIRROR)
                        .asComposeRenderEffect()
                }
            } else {
                Modifier.graphicsLayer {
                    scaleX = 2.0f; scaleY = 2.0f; alpha = 0.55f
                }
            }
            androidx.compose.foundation.Image(
                bitmap = bmp,
                contentDescription = null,
                contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                modifier = Modifier.fillMaxSize().then(blurModifier)
            )
            // 保护前景歌名与控件的优雅深空梯度（浓郁鲜活且绝不把白字吞掉）
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .drawBehind {
                        drawRect(Color.Black.copy(alpha = (0.30f + dimAlpha * 0.52f).coerceIn(0f, 0.80f)))
                        drawRect(
                            Brush.verticalGradient(
                                0.0f to Color.Black.copy(alpha = 0.22f),
                                0.45f to Color.Transparent,
                                1.0f to Color.Black.copy(alpha = 0.44f)
                            )
                        )
                    }
            )
        }
        content()
    }
}
