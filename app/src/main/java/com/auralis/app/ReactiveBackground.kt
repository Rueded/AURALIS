package com.auralis.app

import androidx.compose.animation.Animatable
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

enum class BackgroundMode(val label: String) {
    STATIC("静态渐变"),
    BREATHING("呼吸律动"),
    FLUID("流体漫游"),
    HORIZON("深邃地平线"),
    CLASSIC_EQ("极细 EQ (Pro)"),
    STARDUST("星云耀斑 (Flare)"),
    AURORA("封面光晕 (Aurora)")
}

/**
 * 零重组颜色平滑过渡：仅在 drawBehind 绘制阶段读取 .value，
 * 切歌时以原生刷新率（60/120fps）渐变颜色而完全不触发 Composable 重组。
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
    content: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit
) {
    val surface = MaterialTheme.colorScheme.surface
    val smoothPrimary = rememberSmoothColor(dominantColor)
    val smoothSecondary = rememberSmoothColor(palette?.secondary ?: dominantColor)
    val smoothAccent = rememberSmoothColor(palette?.accent ?: palette?.secondary ?: dominantColor)
    val smoothSurface = rememberSmoothColor(surface, durationMs = 500)
    when (mode) {
        BackgroundMode.STATIC     -> StaticGradientBackground(smoothPrimary, smoothSecondary, smoothSurface, modifier, content)
        BackgroundMode.BREATHING  -> BreathingGradientBackground(smoothPrimary, smoothSecondary, smoothSurface, isPlaying, modifier, content)
        BackgroundMode.FLUID      -> AppleFluidBackground(palette, smoothPrimary, smoothSecondary, smoothAccent, isPlaying, modifier, content)
        BackgroundMode.HORIZON    -> PremiumHorizonBackground(smoothPrimary, smoothSecondary, isPlaying, modifier, content)
        BackgroundMode.CLASSIC_EQ -> ClassicLineEqBackground(smoothPrimary, smoothSecondary, isPlaying, modifier, content)
        BackgroundMode.STARDUST   -> StardustBackground(smoothPrimary, smoothAccent, isPlaying, modifier, content)
        BackgroundMode.AURORA     -> AuroraWashBackground(palette, dominantColor, isPlaying, modifier, content)
    }
}

/**
 * smooth：连续包络，跟着音量本身连续起伏（攻击稍快、回落更慢），没有"从 0 忽然炸到顶"的观感。
 *         给流体漫游、极光绸缎这类"面积型"效果用——面积越大，瞬时尖峰造成的视觉冲击也越大，
 *         这类效果必须用连续量驱动才不会看起来像打雷闪电。
 * burst： 瞬态峰值，只在突然显著变响时才冒出来，衰减很快。给星云耀斑的射线闪光、
 *         地平线的强调波纹、EQ 柱子顶端的小亮点这类"小面积点缀"用，这类效果本来就该是
 *         偶发的强调，不是持续驱动。
 * 以前只有一个 displayAmp（其实就是现在的 burst），所有效果不分青红皂白全用这一个瞬态量，
 * 这就是"流体漫游""极细 EQ"看起来发飘/发假的根本原因——不是数据不好，是拿错了数据。
 */
private data class AudioLevels(val smooth: Float, val burst: Float)

@Composable
private fun rememberAudioLevels(isPlaying: Boolean): AudioLevels {
    val context = androidx.compose.ui.platform.LocalContext.current
    val prefs = remember { context.getSharedPreferences("MusicSyncPrefs", android.content.Context.MODE_PRIVATE) }
    var smoothLevel by remember { mutableFloatStateOf(0f) }
    var burstLevel by remember { mutableFloatStateOf(0f) }
    var movingAverage by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(isPlaying) {
        if (isPlaying) {
            while (isActive) {
                val bassEnergy   = VisualizerData.fftBands.slice(0..5).average().toFloat() * 6f
                val midEnergy    = VisualizerData.fftBands.slice(6..45).average().toFloat() * 4f
                val trebleEnergy = VisualizerData.fftBands.slice(46..110).average().toFloat() * 3f

                val combinedAmp = (bassEnergy * 0.6f + midEnergy * 0.3f + trebleEnergy * 0.1f)
                    .coerceIn(0f, 1f)

                val raw = combinedAmp
                val sens = prefs.getFloat("reactive_sensitivity", 1.5f)

                // 灵敏度同时作用于"连续量"（流体漫游等）——以前只作用于瞬态闪光，所以怎么拖滑块都没感觉
                val scaled = (raw * (sens / 1.5f)).coerceIn(0f, 1f)
                smoothLevel += (if (scaled > smoothLevel) 0.22f else 0.05f) * (scaled - smoothLevel)

                movingAverage += 0.05f * (raw - movingAverage)
                val threshold = movingAverage * 1.10f
                val burst = if (raw > threshold && threshold > 0.001f) (raw - threshold) * 10.0f * sens else 0f
                val target = burst.coerceIn(0f, 1f)
                if (target > burstLevel) burstLevel = target else {
                    burstLevel *= 0.88f
                    if (burstLevel < 0.01f) burstLevel = 0f
                }
                delay(16L)
            }
        } else { smoothLevel = 0f; burstLevel = 0f; movingAverage = 0f }
    }
    return AudioLevels(smooth = smoothLevel, burst = burstLevel)
}

// ==========================================
// 封面光晕 (Aurora)：整屏被封面主色"染透"的高饱和渐变，随低频轻轻起伏
// ==========================================
private fun vividOf(c: Color, value: Float = 0.78f): Color {
    val hsv = FloatArray(3)
    android.graphics.Color.colorToHSV(c.toArgb(), hsv)
    hsv[1] = (hsv[1] * 1.25f).coerceIn(0.55f, 1f)
    hsv[2] = value.coerceIn(0.45f, 0.95f)
    return Color(android.graphics.Color.HSVToColor(hsv))
}

@Composable
private fun AuroraWashBackground(palette: AlbumPalette?, dominantColor: Color, isPlaying: Boolean, modifier: Modifier, content: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit) {
    val levels = rememberAudioLevels(isPlaying)
    // 每帧自增一次，仅用来让 drawBehind 订阅重绘；位置本身由"全局时钟"算出，不依赖本组件的动画状态。
    var frame by remember { mutableLongStateOf(0L) }
    // 光晕是 5 个全屏渐变 + 3 团柔光，每帧重画很贵：播放时限制到约 30fps，暂停时降到约 10fps。
    // （位置由全局时钟算出，跳帧只是看起来略慢一点点，不会影响连续性。）
    val auroraPlaying by rememberUpdatedState(isPlaying)
    LaunchedEffect(Unit) {
        var n = 0
        while (isActive) {
            withFrameNanos { t -> if (n++ % (if (auroraPlaying) 2 else 6) == 0) frame = t }
        }
    }

    // 浅色主题下用"淡彩版"：整体向白色提亮，文字用深色；深色主题保持饱和大色块，文字用白色。
    val isLight = MaterialTheme.colorScheme.background.luminance() > 0.5f
    val tintToWhite = if (isLight) 0.55f else 0f
    val targetBase = remember(dominantColor, isLight) { lerp(vividOf(dominantColor, 0.80f), Color.White, tintToWhite) }
    val blobA = remember(palette, dominantColor, isLight) { lerp(vividOf(palette?.primary ?: dominantColor, 0.85f), Color.White, tintToWhite * 0.6f) }
    val blobB = remember(palette, dominantColor, isLight) { lerp(vividOf(palette?.secondary ?: dominantColor, 0.70f), Color.White, tintToWhite * 0.6f) }
    val light = remember(targetBase) { lerp(targetBase, Color.White, 0.28f) }
    val targetDeep = remember(targetBase, isLight) { if (isLight) lerp(targetBase, Color.White, 0.30f) else lerp(targetBase, Color.Black, 0.55f) }
    // 取色器给出了 8 色色板时，5 个色块直接用其中不同色相的颜色（色彩更丰富）；否则退回旧的 4 色
    val targetBlobs = remember(palette, blobA, blobB, light, targetBase, isLight) {
        val sw = palette?.swatches.orEmpty()
        if (sw.size >= 5) listOf(vividOf(sw[0], 0.85f), vividOf(sw[1], 0.78f), vividOf(sw[2], 0.80f), vividOf(sw[4], 0.72f), vividOf(sw[3], 0.90f))
            .map { if (isLight) lerp(it, Color.White, 0.33f) else it }
        else listOf(blobA, blobB, light, targetBase, blobA)
    }

    // 5 个色块 + 底色均在 drawBehind 阶段平滑过渡，切歌时极光渐变流畅融合、零重组卡顿
    val animBase = rememberSmoothColor(targetBase, 950)
    val animDeep = rememberSmoothColor(targetDeep, 950)
    val animBlobs = List(5) { idx -> rememberSmoothColor(targetBlobs.getOrElse(idx) { targetBase }, 950) }

    Box(modifier = modifier.drawBehind {
        @Suppress("UNUSED_VARIABLE") val subscribe = frame
        // 全局时钟：关掉全屏再打开，色块接着上次的位置继续走，不会跳回起点
        val t = android.os.SystemClock.elapsedRealtime() / 1000.0
        fun wave(period: Double, phase: Double) = kotlin.math.sin(2.0 * Math.PI * t / period + phase).toFloat()

        drawRect(Brush.verticalGradient(listOf(animBase.value, animDeep.value)))

        // 5 个大色块：每个的 x / y 周期都不同，轨迹会扫过整块屏幕（含四角），而不是只在中间晃
        val tx = doubleArrayOf(23.0, 29.0, 37.0, 31.0, 43.0)
        val ty = doubleArrayOf(17.0, 19.0, 27.0, 23.0, 33.0)
        val ph = doubleArrayOf(0.0, 1.7, 3.1, 4.4, 5.6)
        for (k in animBlobs.indices) {
            val cx = size.width * (0.5f + 0.62f * wave(tx[k], ph[k]))
            val cy = size.height * (0.5f + 0.62f * wave(ty[k], ph[k] + 0.9))
            drawRect(Brush.radialGradient(
                listOf(animBlobs[k].value.copy(alpha = if (k % 2 == 0) 0.70f else 0.55f), Color.Transparent),
                center = Offset(cx, cy),
                radius = size.maxDimension * (0.55f + 0.08f * k)
            ))
        }

        // 3 团柔光：同样在整屏漫游（不再固定在右下角），亮度随低频起伏，鼓点来时再闪一下
        val pulse = (0.10f + levels.smooth * 0.55f + levels.burst * 0.25f).coerceAtMost(0.75f)
        val bx = doubleArrayOf(19.0, 27.0, 35.0)
        val by = doubleArrayOf(23.0, 31.0, 29.0)
        for (k in 0 until 3) {
            val cx = size.width * (0.5f + 0.55f * wave(bx[k], 0.6 + k * 2.1))
            val cy = size.height * (0.5f + 0.55f * wave(by[k], 1.4 + k * 1.7))
            drawRect(Brush.radialGradient(
                listOf(Color.White.copy(alpha = pulse * (0.50f - 0.08f * k)), Color.Transparent),
                center = Offset(cx, cy),
                radius = size.maxDimension * (0.30f + 0.04f * k)
            ))
        }

        // 四周压暗，让白色文字始终清晰
        drawRect(Brush.radialGradient(
            listOf(Color.Transparent, if (isLight) Color.White.copy(alpha = 0.22f) else Color.Black.copy(alpha = 0.36f)),
            center = Offset(size.width / 2f, size.height / 2f),
            radius = size.maxDimension * 0.78f
        ))
    }) { content() }
}

// ==========================================
// 真·星云耀斑 (修复了鬼畜摇摆) —— 视觉效果不变，仅调整取值方式
// ==========================================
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
private fun StardustBackground(dominantColorState: State<Color>, accentState: State<Color>, isPlaying: Boolean, modifier: Modifier, content: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit) {
    val displayAmp = rememberAudioLevels(isPlaying).burst
    val infiniteTransition = rememberInfiniteTransition(label = "stardust")
    val phase by infiniteTransition.animateFloat(0f, 1000f, infiniteRepeatable(tween(30000, easing = LinearEasing)), label = "phase")

    val particles = remember {
        List(100) {
            val rand = Math.random()
            val type = when {
                rand > 0.75 -> 8
                rand > 0.45 -> 6
                rand > 0.15 -> 4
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
                speed = 0.05f + Math.random().toFloat() * 0.15f,
                baseSize = 0.5f + Math.random().toFloat() * 1.2f,
                reactSensitivity = if (type == 8) 1.2f + Math.random().toFloat() * 1.5f else 0.5f + Math.random().toFloat() * 1.5f,
                flareType = type,
                initialAngle = (Math.random() * 360).toFloat(),
                rotationSpeed = ((Math.random() - 0.5f) * 8f).toFloat(),
                rayProportions = proportions,
                twinkleSpeed = 0.5f + Math.random().toFloat() * 1.5f,
                driftSpeed = 0.05f + Math.random().toFloat() * 0.5f
            )
        }
    }

    Box(modifier = modifier.drawBehind {
        val dominantColor = dominantColorState.value
        val accent = accentState.value
        drawRect(dominantColor.copy(alpha = 0.06f))

        particles.forEach { star ->
            val twinkle = (sin(phase * star.twinkleSpeed + star.xRatio * 100f) * 0.5f + 0.5f).toFloat()

            val yPos = size.height - ((phase * star.speed * 8f + star.yOffset * size.height) % size.height)

            val xPos = (star.xRatio * size.width) + sin(phase * star.driftSpeed + star.yOffset * 50f) * 1f

            val audioReact = displayAmp * star.reactSensitivity
            val react = audioReact + (twinkle * 0.25f)

            val pRadius = star.baseSize + (react * 0.8f)
            val baseAlpha = 0.15f + (react * 1.2f)
            val fadeOut = (yPos / size.height).coerceIn(0f, 1f)
            val finalAlpha = (baseAlpha * fadeOut).coerceIn(0f, 1f)

            val centerOffset = Offset(xPos, yPos)

            val pColor = if (star.flareType == 8) accent else dominantColor

            if (react > 0.05f) {
                val glowRadius = pRadius * 3.5f
                drawCircle(Brush.radialGradient(listOf(pColor.copy(alpha = finalAlpha * 0.35f), Color.Transparent), center = centerOffset, radius = glowRadius), radius = glowRadius, center = centerOffset)
            }

            drawCircle(color = pColor.copy(alpha = finalAlpha), radius = pRadius, center = centerOffset)

            if (star.flareType > 0) {
                val baseFlareLen = star.baseSize * (if (star.flareType == 8) 12f else 8f) * (react + 0.3f)
                val flareStroke = 0.6f + (react * 0.6f)

                val lineCount = star.flareType / 2
                val angleStep = 180f / lineCount

                for (i in 0 until lineCount) {
                    val currentAngle = star.initialAngle + phase * star.rotationSpeed + (i * angleStep)
                    val rad = Math.toRadians(currentAngle.toDouble()).toFloat()

                    val prop = star.rayProportions[i]
                    val actualLen = baseFlareLen * prop
                    val actualAlpha = finalAlpha * (0.5f + 0.5f * prop)
                    val actualStroke = flareStroke * (0.6f + 0.4f * prop)

                    val dx = cos(rad) * actualLen
                    val dy = sin(rad) * actualLen

                    val startOffset = Offset(xPos - dx, yPos - dy)
                    val endOffset = Offset(xPos + dx, yPos + dy)

                    val centerColor = pColor.copy(alpha = actualAlpha.coerceIn(0f, 1f))
                    val flareBrush = Brush.linearGradient(
                        colors = listOf(Color.Transparent, centerColor, Color.Transparent),
                        start = startOffset,
                        end = endOffset
                    )

                    drawLine(brush = flareBrush, start = startOffset, end = endOffset, strokeWidth = actualStroke * 2.5f, cap = StrokeCap.Butt)
                    drawLine(brush = flareBrush, start = startOffset, end = endOffset, strokeWidth = actualStroke * 0.5f, cap = StrokeCap.Butt)
                }
            }
        }
    }) { content() }
}

// ==========================================
// 极细 EQ —— 重新设计：真实频谱数据 + 逐柱平滑 + 统一配色
// ==========================================
@Composable
private fun ClassicLineEqBackground(dominantColorState: State<Color>, accentState: State<Color>, isPlaying: Boolean, modifier: Modifier, content: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit) {
    val levels = rememberAudioLevels(isPlaying)

    // 【修复 + 重做】：
    // 1) 以前只有左边三分之一会跳：采样点用的是被 1.1kHz 低通过的频谱（见 PlaybackService），
    // 现在 FFT 吃原始信号，并改用 dB 映射 + 高频倾斜补偿后的 fftBandsDb，整条都会动。
    // 2) 两层：后层灰色峰值保持（慢速下落，像影子），前层主题色实时跳动。
    val bars = rememberRhythmBars(isPlaying, 56)
    val backColor = MaterialTheme.colorScheme.onSurface

    Box(modifier = modifier.drawBehind {
        val dominantColor = dominantColorState.value
        val accent = accentState.value
        @Suppress("UNUSED_VARIABLE") val subscribe = bars.tick
        drawRect(dominantColor.copy(alpha = 0.05f))
        val barCount = bars.barCount
        val spacing = size.width / barCount
        val maxBarHeight = size.height * 0.24f

        for (i in 0 until barCount) {
            val x = spacing * i + spacing / 2f
            val h = bars.live[i]
            val barHeight = 3f + maxBarHeight * h
            // 灰色层：同一条山形整体右移 RHYTHM_GRAY_SHIFT_BARS 根（峰值保持），和前层错开
            val gi = i - RHYTHM_GRAY_SHIFT_BARS
            if (gi >= 0) {
                val peakHeight = 3f + maxBarHeight * bars.peak[gi]
                drawLine(color = backColor.copy(alpha = 0.14f), start = Offset(x, size.height), end = Offset(x, size.height - peakHeight), strokeWidth = 2f, cap = StrokeCap.Round)
            }

            val sweep = sin((i / barCount.toFloat()) * PI).toFloat()
            val barColor = lerp(dominantColor, accent, sweep)

            val tipAlpha = (0.35f + h * 0.65f).coerceIn(0f, 1f)
            val brush = Brush.verticalGradient(
                colors = listOf(barColor.copy(alpha = tipAlpha), barColor.copy(alpha = tipAlpha * 0.15f)),
                startY = (size.height - barHeight).coerceAtLeast(0f),
                endY = size.height
            )

            drawLine(color = barColor.copy(alpha = tipAlpha * 0.22f), start = Offset(x, size.height), end = Offset(x, size.height - barHeight), strokeWidth = 10f, cap = StrokeCap.Round)
            drawLine(brush = brush, start = Offset(x, size.height), end = Offset(x, size.height - barHeight), strokeWidth = 2f, cap = StrokeCap.Round)

            if (levels.burst > 0.3f && h > 0.5f) {
                drawCircle(barColor.copy(alpha = (levels.burst * 0.8f).coerceIn(0f, 1f)), radius = 2.5f, center = Offset(x, size.height - barHeight))
            }
        }
    }) { content() }
}

// ==========================================
// 深邃地平线 —— 仅修复定位 bug，视觉效果不变
// ==========================================
@Composable
private fun PremiumHorizonBackground(dominantColorState: State<Color>, accentState: State<Color>, isPlaying: Boolean, modifier: Modifier, content: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit) {
    val displayAmp = rememberAudioLevels(isPlaying).burst
    val infiniteTransition = rememberInfiniteTransition(label = "wave")
    val phase by infiniteTransition.animateFloat(0f, 360f, infiniteRepeatable(tween(4000, easing = LinearEasing)), label = "phase")

    Box(modifier = modifier.drawBehind {
        val dominantColor = dominantColorState.value
        val accent = accentState.value
        drawRect(dominantColor.copy(alpha = 0.08f))

        // 【修复】：以前用 size.height * 0.695f 定位地平线——"画布高度的固定比例"。
        // 不同设备屏幕宽高比不一样，但下面的播放控件（进度条、播放按钮那一排）是按
        // 固定 dp 堆出来的，不会跟着屏幕比例缩放；比例定位和固定 dp 布局这两套度量
        // 对不上，就会导致有的设备上这条线正好穿过控件区。改成"离底部固定 dp 距离"，
        // 因为下面的控件本身也是从底部往上用固定 dp 堆的，两边用同一套度量单位，
        // 才能在不同设备上稳定错开。
        // 260dp 是按常见的"进度条 + 播放按钮区"预留高度估的，如果在你实际设备上
        // 看还是贴得有点近，把这一个数字调大就行，其它都不用动。
        val bottomReservedPx = 260.dp.toPx()
        val centerY = (size.height - bottomReservedPx).coerceAtLeast(size.height * 0.45f)

        val glowHeight = size.height * 0.15f + (displayAmp * size.height * 0.35f)

        drawRect(brush = Brush.verticalGradient(listOf(Color.Transparent, accent.copy(alpha = 0.1f + displayAmp * 0.2f)), startY = centerY - glowHeight, endY = centerY), topLeft = Offset(0f, centerY - glowHeight), size = Size(size.width, glowHeight))
        drawRect(brush = Brush.verticalGradient(listOf(accent.copy(alpha = 0.1f + displayAmp * 0.2f), Color.Transparent), startY = centerY, endY = centerY + glowHeight), topLeft = Offset(0f, centerY), size = Size(size.width, glowHeight))

        val wavePath = Path()
        wavePath.moveTo(0f, centerY)
        val radPhase = Math.toRadians(phase.toDouble()).toFloat()
        for (x in 0..size.width.toInt() step 15) {
            val nx = x / size.width
            val mask = 1f - (nx * 2f - 1f).pow(2)
            val yOffset = sin(nx * 15f + radPhase) * (20f * displayAmp) * mask
            wavePath.lineTo(x.toFloat(), centerY + yOffset)
        }
        drawPath(path = wavePath, color = dominantColor.copy(alpha = 0.3f + displayAmp * 0.4f), style = Stroke(width = 2f))
        drawLine(color = dominantColor.copy(alpha = 0.5f + displayAmp * 0.5f), start = Offset(0f, centerY), end = Offset(size.width, centerY), strokeWidth = 1f + displayAmp * 2f)
    }) { content() }
}

// ==========================================
// 流体漫游 —— 重新设计：小范围、多光斑、跟着连续包络呼吸，不再是两坨巨型闪光
// ==========================================
private data class FluidOrb(
    val baseXRatio: Float, val baseYRatio: Float,
    val orbitXRatio: Float, val orbitYRatio: Float,
    val periodMs: Int, val phaseOffsetDeg: Float,
    val sizeRatio: Float,
    val useLeftColor: Boolean
)

@Composable
private fun AppleFluidBackground(
    palette: AlbumPalette?,
    dominantColorState: State<Color>,
    secondaryState: State<Color>,
    accentState: State<Color>,
    isPlaying: Boolean,
    modifier: Modifier,
    content: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit
) {
    val levels = rememberAudioLevels(isPlaying)
    val infiniteTransition = rememberInfiniteTransition(label = "fluidOrbs")

    val orbs = remember {
        listOf(
            FluidOrb(0.20f, 0.25f, 0.12f, 0.08f, 14000, 0f,   0.24f, true),
            FluidOrb(0.75f, 0.30f, 0.10f, 0.10f, 18000, 90f,  0.21f, false),
            FluidOrb(0.35f, 0.68f, 0.14f, 0.09f, 21000, 180f, 0.19f, true),
            FluidOrb(0.80f, 0.72f, 0.09f, 0.12f, 16000, 260f, 0.22f, false),
            FluidOrb(0.55f, 0.45f, 0.11f, 0.11f, 24000, 45f,  0.17f, true)
        )
    }
    val orbPhases = orbs.map { orb ->
        infiniteTransition.animateFloat(0f, 360f, infiniteRepeatable(tween(orb.periodMs, easing = LinearEasing)), label = "orbPhase")
    }

    Box(modifier = modifier.drawBehind {
        val dominantColor = dominantColorState.value
        val colorLeft = secondaryState.value
        val colorRight = accentState.value
        drawRect(dominantColor.copy(alpha = 0.10f))

        val pulse = 0.8f + levels.smooth * 0.35f + levels.burst * 0.10f

        orbs.forEachIndexed { idx, orb ->
            val rad = Math.toRadians((orbPhases[idx].value + orb.phaseOffsetDeg).toDouble())
            val cx = size.width * orb.baseXRatio + sin(rad).toFloat() * size.width * orb.orbitXRatio
            val cy = size.height * orb.baseYRatio + cos(rad).toFloat() * size.height * orb.orbitYRatio
            val radius = size.maxDimension * orb.sizeRatio * pulse
            val alpha = (0.10f + levels.smooth * 0.12f + levels.burst * 0.05f).coerceIn(0f, 0.32f)
            val color = if (orb.useLeftColor) colorLeft else colorRight
            drawCircle(
                Brush.radialGradient(
                    colorStops = arrayOf(
                        0.0f to color.copy(alpha = alpha),
                        0.35f to color.copy(alpha = alpha * 0.6f),
                        0.65f to color.copy(alpha = alpha * 0.25f),
                        1.0f to Color.Transparent
                    ),
                    center = Offset(cx, cy), radius = radius
                ),
                radius, Offset(cx, cy)
            )
        }
    }) { content() }
}

@Composable
private fun StaticGradientBackground(dominantColorState: State<Color>, accentState: State<Color>, surfaceState: State<Color>, modifier: Modifier, content: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit) {
    Box(modifier = modifier.drawBehind {
        val topColor = dominantColorState.value
        val midColor = accentState.value
        val surface = surfaceState.value
        drawRect(Brush.verticalGradient(listOf(topColor.copy(alpha = 0.55f), midColor.copy(alpha = 0.25f), surface)))
    }) { content() }
}

@Composable
private fun BreathingGradientBackground(dominantColorState: State<Color>, accentState: State<Color>, surfaceState: State<Color>, isPlaying: Boolean, modifier: Modifier, content: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit) {
    val infiniteTransition = rememberInfiniteTransition(label = "breathing")
    val targetBreatheAlpha = infiniteTransition.animateFloat(0.20f, 0.45f, infiniteRepeatable(tween(2800, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "alpha")
    val targetOffsetX = infiniteTransition.animateFloat(0.2f, 0.8f, infiniteRepeatable(tween(8500, easing = LinearEasing), RepeatMode.Reverse), label = "x")
    val targetOffsetY = infiniteTransition.animateFloat(0.1f, 0.6f, infiniteRepeatable(tween(6500, easing = LinearEasing), RepeatMode.Reverse), label = "y")

    val playFraction by animateFloatAsState(if (isPlaying) 1f else 0f, tween(1500, easing = FastOutSlowInEasing), label = "playFraction")
    val currentAlpha = 0.20f + (targetBreatheAlpha.value - 0.20f) * playFraction
    val currentOffsetX = 0.5f + (targetOffsetX.value - 0.5f) * playFraction
    val currentOffsetY = 0.5f + (targetOffsetY.value - 0.5f) * playFraction

    Box(modifier = modifier.drawBehind {
        val dominantColor = dominantColorState.value
        val accent = accentState.value
        val surface = surfaceState.value
        val centerOffset = Offset(size.width * currentOffsetX, size.height * currentOffsetY)
        drawRect(Brush.radialGradient(listOf(dominantColor.copy(alpha = currentAlpha), accent.copy(alpha = currentAlpha * 0.6f), surface.copy(alpha = 1f)), center = centerOffset, radius = size.maxDimension * 0.85f))
    }) { content() }
}