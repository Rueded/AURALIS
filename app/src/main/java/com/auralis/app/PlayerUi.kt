package com.auralis.app

import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.runtime.mutableLongStateOf
import kotlinx.coroutines.isActive
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 让取色器算出来的主题色在深色背景上仍然清晰可读。
 * 问题背景：封面主色是深蓝一类的冷色时，即便数值上"亮度"不算太低，
 * 蓝色在人眼感知上依然比同等亮度的黄/橙色暗得多，配上纯黑背景就基本看不清了。
 * 这里用 HSL 而不是 HSV 做判断（更贴近人眼感知的明度），
 * 蓝紫色系（约 200°~280°）再额外提高一点亮度下限。
 */
fun Color.ensureReadableOnDark(minLightness: Float = 0.62f): Color {
    val hsl = FloatArray(3)
    androidx.core.graphics.ColorUtils.RGBToHSL(
        (red * 255).toInt(), (green * 255).toInt(), (blue * 255).toInt(), hsl
    )
    val hue = hsl[0]
    val boostedMin = if (hue in 195f..280f) minLightness + 0.08f else minLightness
    if (hsl[2] < boostedMin) {
        hsl[2] = boostedMin
        if (hsl[1] < 0.35f) hsl[1] = 0.35f // 亮度提上去了，饱和度太低的话顺手也提一点，避免发灰
    }
    return Color(androidx.core.graphics.ColorUtils.HSLToColor(hsl))
}

/** 播放器进度条：粗轨道 + 拖拽时间气泡 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PremiumProgressSlider(
    progress: Float,
    isDragging: Boolean,
    dragProgress: Float,
    durationMs: Long,
    accentColor: Color,
    onDragStart: () -> Unit,
    onDragChange: (Float) -> Unit,
    onDragEnd: () -> Unit,
    modifier: Modifier = Modifier
) {
    val display = if (isDragging) dragProgress else progress
    val primary = accentColor

    Column(modifier = modifier.fillMaxWidth()) {
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val bubbleX = (display * (maxWidth.value - 56f)).coerceAtLeast(0f).dp
            if (isDragging && durationMs > 0) {
                Surface(
                    modifier = Modifier
                        .offset(x = bubbleX)
                        .padding(bottom = 4.dp),
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.95f),
                    tonalElevation = 4.dp
                ) {
                    Text(
                        formatTime((dragProgress * durationMs).toLong()),
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = primary
                    )
                }
            }
        }
        Slider(
            value = display.coerceIn(0f, 1f),
            onValueChange = {
                onDragStart()
                onDragChange(it)
            },
            onValueChangeFinished = { onDragEnd() },
            modifier = Modifier.fillMaxWidth(),
            colors = SliderDefaults.colors(
                thumbColor = primary,
                activeTrackColor = primary,
                inactiveTrackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)
            )
        )
    }
}

/**
 * 细线进度条：2dp 细轨道 + 小圆点，拖动时轨道和圆点略微变粗，并带时间气泡。
 * 和 [PremiumProgressSlider] 的回调约定完全一致，可以直接互换。
 */
@Composable
fun ThinProgressBar(
    progress: Float,
    isDragging: Boolean,
    dragProgress: Float,
    durationMs: Long,
    accentColor: Color,
    onDragStart: () -> Unit,
    onDragChange: (Float) -> Unit,
    onDragEnd: () -> Unit,
    modifier: Modifier = Modifier
) {
    val display = (if (isDragging) dragProgress else progress).coerceIn(0f, 1f)
    val trackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.18f)
    val thickness by androidx.compose.animation.core.animateFloatAsState(if (isDragging) 4f else 2f, label = "thinTrack")
    val knob by androidx.compose.animation.core.animateFloatAsState(if (isDragging) 7f else 4f, label = "thinKnob")

    BoxWithConstraints(modifier = modifier.fillMaxWidth().height(36.dp)) {
        if (isDragging && durationMs > 0) {
            Surface(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .offset(x = (display * (maxWidth.value - 56f)).coerceAtLeast(0f).dp),
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.95f),
                tonalElevation = 4.dp
            ) {
                Text(
                    formatTime((dragProgress * durationMs).toLong()),
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 2.dp),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = accentColor
                )
            }
        }
        androidx.compose.foundation.Canvas(
            modifier = Modifier
                .fillMaxSize()
                .androidx_pointerInput(onDragStart, onDragChange, onDragEnd)
        ) {
            val y = size.height * 0.7f
            val knobR = knob.dp.toPx()
            val left = knobR
            val right = size.width - knobR
            val x = left + (right - left) * display
            drawLine(trackColor, androidx.compose.ui.geometry.Offset(left, y), androidx.compose.ui.geometry.Offset(right, y), thickness.dp.toPx(), androidx.compose.ui.graphics.StrokeCap.Round)
            drawLine(accentColor, androidx.compose.ui.geometry.Offset(left, y), androidx.compose.ui.geometry.Offset(x, y), thickness.dp.toPx(), androidx.compose.ui.graphics.StrokeCap.Round)
            drawCircle(accentColor, knobR, androidx.compose.ui.geometry.Offset(x, y))
        }
    }
}

private fun Modifier.androidx_pointerInput(
    onDragStart: () -> Unit,
    onDragChange: (Float) -> Unit,
    onDragEnd: () -> Unit
): Modifier = this
    .pointerInput(Unit) {
        detectTapGestures(onTap = { off ->
            onDragStart(); onDragChange((off.x / size.width).coerceIn(0f, 1f)); onDragEnd()
        })
    }
    .pointerInput(Unit) {
        detectHorizontalDragGestures(
            onDragStart = { off -> onDragStart(); onDragChange((off.x / size.width).coerceIn(0f, 1f)) },
            onDragEnd = { onDragEnd() },
            onDragCancel = { onDragEnd() },
            onHorizontalDrag = { change, _ ->
                change.consume()
                onDragChange((change.position.x / size.width).coerceIn(0f, 1f))
            }
        )
    }

@Composable
fun QualityDetailRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(16.dp))
        Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, textAlign = TextAlign.End)
    }
}

/** 平板无歌词时两侧面板的统一卡片：左右用同一个外壳（同圆角、同描边、同标题样式），保证视觉对称。 */
@Composable
fun SidePanelCard(
    title: String,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f),
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.07f))
    ) {
        Column(modifier = Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 12.dp)) {
            Text(
                title,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(8.dp))
            content()
        }
    }
}

/** 右侧"歌曲信息"：每行等高，数量不够时靠 SpaceEvenly 撑满，和左侧队列面板等高对称。 */
@Composable
fun SongInfoPanel(spec: AudioSpec?, modifier: Modifier = Modifier) {
    SidePanelCard(title = stringResource(R.string.song_details_title), modifier = modifier) {
        if (spec == null) {
            Text("—", color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f))
        } else {
            Column(
                modifier = Modifier.fillMaxWidth().weight(1f),
                verticalArrangement = Arrangement.SpaceEvenly
            ) {
                QualityDetailRow(stringResource(R.string.detail_quality), spec.level.label)
                if (spec.format.isNotBlank()) QualityDetailRow(stringResource(R.string.detail_format), spec.format.uppercase())
                QualityDetailRow(stringResource(R.string.detail_sample_rate), "${spec.sampleRate / 1000.0} kHz")
                QualityDetailRow(stringResource(R.string.detail_bit_depth), "${spec.bitDepth} bit")
                if (spec.bitRate > 0) QualityDetailRow(stringResource(R.string.detail_bitrate), "${spec.bitRate / 1000} kbps")
            }
        }
    }
}

/**
 * 不弹窗的"底部面板"：直接画在播放器自己的窗口里（半透明遮罩 + 从底部滑入的圆角卡片）。
 * ModalBottomSheet / Dialog 会新开一个系统窗口，手机的状态栏会跟着闪出来，沉浸感被打断。
 */
@Composable
fun InlineOverlayCard(
    visible: Boolean,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    AnimatedVisibility(visible = visible, enter = fadeIn(tween(180)), exit = fadeOut(tween(160))) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.45f))
                .clickable(
                    indication = null,
                    interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
                ) { onDismiss() },
            contentAlignment = Alignment.BottomCenter
        ) {
            // 用 MutableTransitionState(false → true)，卡片才会真的播放"从底部滑入"的进入动画
            val cardState = remember { MutableTransitionState(false).apply { targetState = true } }
            AnimatedVisibility(
                visibleState = cardState,
                enter = slideInVertically(tween(260)) { it / 2 } + fadeIn(tween(200))
            ) {
                Surface(
                    modifier = modifier
                        .widthIn(max = 520.dp)
                        .fillMaxWidth()
                        .padding(12.dp)
                        .clickable(
                            indication = null,
                            interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
                        ) { /* 吞掉点击，别穿透到遮罩 */ },
                    shape = RoundedCornerShape(26.dp),
                    color = MaterialTheme.colorScheme.surfaceColorAtElevation(6.dp)
                ) {
                    Column(modifier = Modifier.padding(horizontal = 22.dp, vertical = 18.dp), content = content)
                }
            }
        }
    }
}

/** 封面圆角 + 阴影外框 */
fun Modifier.playerCoverFrame(size: Dp, corner: Dp = 24.dp, glowColor: Color = Color.Black): Modifier =
    this
        .size(size)
        .shadow(20.dp, RoundedCornerShape(corner), spotColor = glowColor.copy(alpha = 0.35f))
        .clip(RoundedCornerShape(corner))

/**
 * 竖屏用的封面容器：边长取"可用宽度 / 可用高度 / [maxSize]"里最小的一个，永远是正方形。
 *
 * 以前竖屏用的是 playerCoverFrame(size = 300.dp)，也就是固定 300dp。手机竖屏的高度被标题、进度条、
 * 控制按钮这些固定高度的部分占掉后，留给封面的高度常常只有 230dp 左右：size() 会被父布局的最大高度
 * 压扁，封面变成 300×230 的长方形，ContentScale.Crop 又把正方形的封面上下各裁掉一截。
 * 平板高度充足所以没有这个问题。
 */
fun Modifier.playerCoverFrameSquare(maxSize: Dp, corner: Dp = 24.dp, glowColor: Color = Color.Black): Modifier =
    this
        .layout { measurable, constraints ->
            val side = minOf(constraints.maxWidth, constraints.maxHeight, maxSize.roundToPx())
            val placeable = measurable.measure(Constraints.fixed(side, side))
            layout(side, side) { placeable.place(0, 0) }
        }
        .shadow(20.dp, RoundedCornerShape(corner), spotColor = glowColor.copy(alpha = 0.35f))
        .clip(RoundedCornerShape(corner))

/** 封面 / 歌词 分段切换 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CoverLyricsSegmentedControl(
    showLyrics: Boolean,
    onCoverSelect: () -> Unit,
    onLyricsSelect: () -> Unit,
    modifier: Modifier = Modifier
) {
    // 新设计：半透明玻璃底 + 弹簧滑动的高亮滑块 + 图标与文字，选中项颜色渐变。
    val segW = 96.dp
    val primary = MaterialTheme.colorScheme.primary
    val thumbX by animateDpAsState(
        targetValue = if (showLyrics) segW else 0.dp,
        animationSpec = spring(dampingRatio = 0.74f, stiffness = 420f),
        label = "segThumb"
    )
    val shape = RoundedCornerShape(50)
    Box(
        modifier = modifier
            .width(segW * 2 + 6.dp)
            .height(38.dp)
            .clip(shape)
            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.07f))
            .border(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f), shape)
            .padding(3.dp)
    ) {
        Box(
            modifier = Modifier
                .offset(x = thumbX)
                .width(segW)
                .fillMaxHeight()
                .clip(shape)
                .background(primary.copy(alpha = 0.22f))
                .border(1.dp, primary.copy(alpha = 0.38f), shape)
        )
        Row(modifier = Modifier.fillMaxSize()) {
            listOf(
                Triple(false, Icons.Filled.Album, stringResource(R.string.content_desc_cover)),
                Triple(true, Icons.Filled.Subtitles, stringResource(R.string.lyrics_tab_label))
            ).forEach { (isLyrics, icon, label) ->
                val selected = showLyrics == isLyrics
                val tint by animateColorAsState(
                    if (selected) primary.ensureReadableOnDark() else MaterialTheme.colorScheme.onSurfaceVariant,
                    animationSpec = tween(220),
                    label = "segTint"
                )
                Row(
                    modifier = Modifier
                        .width(segW)
                        .fillMaxHeight()
                        .clip(shape)
                        .clickable(
                            interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                            indication = null
                        ) { if (isLyrics) onLyricsSelect() else onCoverSelect() },
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(icon, null, modifier = Modifier.size(16.dp), tint = tint)
                    Spacer(Modifier.width(6.dp))
                    Text(label, fontSize = 13.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal, color = tint, maxLines = 1)
                }
            }
        }
    }
}

/** 单行歌词 */
/**
 * 竖屏封面页下面的"迷你歌词"：一行放不下时按演唱进度滚动，滚到尾端就停住（不循环、不回头）。
 *  - 逐字歌词：让正在唱的那个字始终待在可视区偏左 40% 的位置，随着唱词推进；
 *  - 普通歌词：用这一行到下一行的时间差当"可用时长"——先停留 12%，在约 82% 处刚好滚到末尾。
 * [positionProvider] 返回的位置应当已经包含该歌曲的歌词时间偏移。
 */
@Composable
fun MiniLyricTicker(
    text: String,
    words: List<LrcWord>?,
    lineStartMs: Long,
    lineDurationMs: Long,
    positionProvider: () -> Long,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified
) {
    var containerW by remember { mutableIntStateOf(0) }
    var layout by remember(text) { mutableStateOf<androidx.compose.ui.text.TextLayoutResult?>(null) }
    var offsetPx by remember(text) { mutableFloatStateOf(0f) }

    LaunchedEffect(text, words, lineStartMs, lineDurationMs, containerW, layout) {
        val l = layout ?: return@LaunchedEffect
        if (containerW <= 0) return@LaunchedEffect
        val textW = l.size.width
        val overflow = (textW - containerW).toFloat()
        if (overflow <= 0f) {
            offsetPx = overflow / 2f          // 放得下：负偏移 = 居中
            return@LaunchedEffect
        }
        val joined = words?.joinToString("") { it.text }.orEmpty()
        val lead = joined.length - joined.trimStart().length
        val d = lineDurationMs.coerceAtLeast(1500L)
        while (isActive) {
            withFrameNanos { }
            val pos = positionProvider()
            val target: Float = if (words != null && words.isNotEmpty()) {
                var chars = 0
                var charPos = 0f
                for (w in words) {
                    val span = (w.endMs - w.startMs).coerceAtLeast(1L)
                    val p = ((pos - w.startMs).toFloat() / span).coerceIn(0f, 1f)
                    if (pos >= w.startMs) charPos = chars + p * w.text.length
                    chars += w.text.length
                }
                val idx = (charPos - lead).toInt().coerceIn(0, text.length)
                val x = l.getHorizontalPosition(idx, true)
                (x - containerW * 0.40f).coerceIn(0f, overflow)
            } else {
                val p = (pos - lineStartMs).toFloat() / d
                val f = ((p - 0.12f) / 0.70f).coerceIn(0f, 1f)
                val eased = f * f * (3f - 2f * f)   // smoothstep：起步和收尾都柔和
                eased * overflow
            }
            offsetPx += (target - offsetPx) * 0.22f
        }
    }

    Box(
        modifier = modifier
            .androidx_onSize { containerW = it }
            .clipToBoundsCompat()
    ) {
        Text(
            text = text,
            maxLines = 1,
            softWrap = false,
            overflow = androidx.compose.ui.text.style.TextOverflow.Clip,
            style = MaterialTheme.typography.bodyMedium,
            color = color,
            onTextLayout = { layout = it },
            modifier = Modifier
                .wrapContentWidth(align = Alignment.Start, unbounded = true)
                .graphicsLayer { translationX = -offsetPx }
        )
    }
}

private fun Modifier.androidx_onSize(onSize: (Int) -> Unit): Modifier =
    this.onSizeChanged { onSize(it.width) }

private fun Modifier.clipToBoundsCompat(): Modifier = this.clipToBounds()

/** 歌词来源小弹窗：从屏幕右侧滑入，展示平台、逐字 / 逐行、以及逐字没拿到的原因。 */
@Composable
fun LyricsSourceChip(
    platform: String,
    wordLevel: Boolean,
    note: String?,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val primary = MaterialTheme.colorScheme.primary
    Surface(
        modifier = modifier
            .widthIn(max = 280.dp)
            .clickable(
                interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                indication = null
            ) { onDismiss() },
        shape = RoundedCornerShape(topStart = 22.dp, bottomStart = 22.dp),
        color = MaterialTheme.colorScheme.surfaceColorAtElevation(6.dp).copy(alpha = 0.94f),
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)),
        shadowElevation = 8.dp
    ) {
        Row(
            modifier = Modifier.padding(start = 12.dp, end = 16.dp, top = 9.dp, bottom = 9.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier.size(32.dp).clip(CircleShape).background(primary.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Filled.Subtitles, null, modifier = Modifier.size(18.dp), tint = primary.ensureReadableOnDark())
            }
            Spacer(Modifier.width(10.dp))
            Column {
                Text(
                    stringResource(R.string.lyrics_source_label),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(platform, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 1)
                    Spacer(Modifier.width(8.dp))
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = if (wordLevel) primary.copy(alpha = 0.20f) else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)
                    ) {
                        Text(
                            stringResource(if (wordLevel) R.string.lyrics_mode_word else R.string.lyrics_mode_line),
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (wordLevel) primary.ensureReadableOnDark() else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                if (!note.isNullOrBlank()) {
                    Text(
                        note,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f)
                    )
                }
            }
        }
    }
}

/**
 * 逐字歌词渲染：只有"当前行"会进来，每一帧读一次播放位置（比 300ms 一次的全局进度精细得多），
 * 其他行仍然是普通文本，所以不会有额外开销。
 */
@Composable
fun WordSyncText(
    words: List<LrcWord>,
    positionProvider: () -> Long,
    fontSizeSp: Float,
    modifier: Modifier = Modifier
) {
    var pos by remember(words) { mutableLongStateOf(positionProvider()) }
    LaunchedEffect(words) {
        while (isActive) {
            withFrameNanos { }
            pos = positionProvider()
        }
    }
    val text = buildAnnotatedString {
        words.forEach { w ->
            val span = (w.endMs - w.startMs).coerceAtLeast(1L)
            val p = when {
                pos >= w.endMs -> 1f
                pos <= w.startMs -> 0f
                else -> (pos - w.startMs).toFloat() / span
            }
            withStyle(androidx.compose.ui.text.SpanStyle(color = Color.White.copy(alpha = 0.40f + 0.60f * p))) { append(w.text) }
        }
    }
    Text(
        text = text,
        modifier = modifier,
        fontSize = fontSizeSp.sp,
        fontWeight = FontWeight.Bold,
        textAlign = TextAlign.Center,
        lineHeight = (fontSizeSp + 6).sp,
        style = androidx.compose.ui.text.TextStyle(
            shadow = androidx.compose.ui.graphics.Shadow(
                color = Color.Black.copy(alpha = 0.9f),
                offset = androidx.compose.ui.geometry.Offset(1.5f, 1.5f),
                blurRadius = 6f
            )
        )
    )
}


@Composable
fun LyricLineItem(
    text: String,
    timeMs: Long,
    isCurrent: Boolean,
    isPausedForInteraction: Boolean,
    fontSizeSp: Float,
    activeColor: Color = Color.White,
    words: List<LrcWord>? = null,
    translation: String? = null,
    positionProvider: (() -> Long)? = null,
    onSeek: () -> Unit
) {
    val scale by animateFloatAsState(
        if (isCurrent) 1.05f else 1f,
        spring(dampingRatio = 0.65f, stiffness = 350f),
        label = "lyricScale"
    )
    val alpha by animateFloatAsState(
        if (isCurrent) 1f else 0.38f,
        tween(200),
        label = "lyricAlpha"
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .graphicsLayer { scaleX = scale; scaleY = scale },
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = formatTime(timeMs),
            fontSize = 11.sp,
            style = androidx.compose.ui.text.TextStyle(
                color = if (isPausedForInteraction) Color.White.copy(alpha = 0.8f)
                else Color.White.copy(alpha = 0.25f),
                shadow = androidx.compose.ui.graphics.Shadow(
                    color = Color.Black.copy(alpha = 0.8f),
                    offset = androidx.compose.ui.geometry.Offset(1f, 1f),
                    blurRadius = 3f
                )
            ),
            modifier = Modifier.width(44.dp),
            textAlign = TextAlign.End
        )
        Spacer(Modifier.width(8.dp))

        Surface(
            onClick = onSeek,
            shape = RoundedCornerShape(14.dp),
            color = if (isCurrent) Color.White.copy(alpha = 0.12f) else Color.Transparent
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
            if (isCurrent && words != null && positionProvider != null) {
                // 逐字歌词：当前行按演唱进度逐字点亮（已唱完的字最亮，正在唱的字渐亮，没唱到的字偏暗）
                WordSyncText(
                    words = words,
                    positionProvider = positionProvider,
                    fontSizeSp = fontSizeSp + 2,
                    modifier = Modifier
                )
            } else Text(
                text = text,
                modifier = Modifier,
                fontSize = if (isCurrent) (fontSizeSp + 2).sp else fontSizeSp.sp,
                fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal,
                textAlign = TextAlign.Center,
                lineHeight = (fontSizeSp + 8).sp,
                style = androidx.compose.ui.text.TextStyle(
                    // 亮白 active，暗白 inactive，浅色背景自动变黑
                    color = if (isCurrent) Color.White
                    else Color.White.copy(alpha = alpha),
                    shadow = androidx.compose.ui.graphics.Shadow(
                        color = Color.Black.copy(alpha = 0.9f),
                        offset = androidx.compose.ui.geometry.Offset(1.5f, 1.5f),
                        blurRadius = 6f
                    )
                )
            )

                // 双语歌词：译文放在原文下面，小一号、略暗；当前行时稍亮
                if (!translation.isNullOrBlank()) {
                    Text(
                        text = translation,
                        modifier = Modifier.padding(top = 2.dp),
                        fontSize = (fontSizeSp * 0.78f).sp,
                        textAlign = TextAlign.Center,
                        lineHeight = (fontSizeSp * 0.78f + 6).sp,
                        style = androidx.compose.ui.text.TextStyle(
                            color = Color.White.copy(alpha = if (isCurrent) 0.78f else alpha * 0.8f),
                            shadow = androidx.compose.ui.graphics.Shadow(
                                color = Color.Black.copy(alpha = 0.9f),
                                offset = androidx.compose.ui.geometry.Offset(1.2f, 1.2f),
                                blurRadius = 5f
                            )
                        )
                    )
                }
            }
        }
        Spacer(Modifier.width(50.dp))
    }
}

/** 歌手气泡行（多歌手用间距分隔，无斜杠） */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ArtistChipRow(
    artist: String,
    onArtistClick: (String) -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false
) {
    val artists = artist.split("/").map { it.trim() }.filter { it.isNotEmpty() }
    if (artists.isEmpty()) return

    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(
            8.dp,
            Alignment.CenterHorizontally
        ),
        verticalAlignment = Alignment.CenterVertically
    ) {
        artists.forEach { name ->
            Surface(
                onClick = { onArtistClick(name) },
                shape = RoundedCornerShape(if (compact) 8.dp else 10.dp),
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                border = androidx.compose.foundation.BorderStroke(
                    1.dp,
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)
                )
            ) {
                Text(
                    name,
                    modifier = Modifier.padding(
                        horizontal = if (compact) 8.dp else 10.dp,
                        vertical = if (compact) 3.dp else 4.dp
                    ),
                    style = if (compact) MaterialTheme.typography.labelMedium
                    else MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary.ensureReadableOnDark(),
                    fontWeight = FontWeight.Medium,
                    maxLines = 1
                )
            }
        }
    }
}

val PLAYER_CHIP_HEIGHT = 24.dp

@Composable
fun AudioSpecBadges(spec: AudioSpec, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null) {
    // 所有胶囊 / 徽章统一 24dp 高、内容垂直居中——以前歌手胶囊和 "Master 24bit/192kHz" 一高一低
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        Surface(
            modifier = Modifier
                .height(PLAYER_CHIP_HEIGHT)
                .clip(RoundedCornerShape(6.dp))
                .then(if (onClick != null) Modifier.clickable { onClick() } else Modifier),
            shape = RoundedCornerShape(6.dp),
            color = spec.level.color.copy(alpha = 0.12f),
            border = androidx.compose.foundation.BorderStroke(1.dp, spec.level.color.copy(0.5f))
        ) {
            Box(modifier = Modifier.padding(horizontal = 8.dp), contentAlignment = Alignment.Center) {
                Text(
                    spec.specText,
                    fontSize = 11.sp,
                    color = spec.level.color,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1
                )
            }
        }
        if (spec.isSpatial) {
            Spacer(Modifier.width(8.dp))
            Surface(
                modifier = Modifier.height(PLAYER_CHIP_HEIGHT),
                shape = RoundedCornerShape(6.dp),
                color = spec.spatialColor.copy(alpha = 0.12f),
                border = androidx.compose.foundation.BorderStroke(1.dp, spec.spatialColor.copy(0.5f))
            ) {
                Box(modifier = Modifier.padding(horizontal = 8.dp), contentAlignment = Alignment.Center) {
                    Text(
                        spec.spatialLabel,
                        fontSize = 10.sp,
                        color = spec.spatialColor,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

/** 倍速芯片 + 锚定菜单（修复弹出位置） */
@Composable
fun SpeedControlChip(
    playbackSpeed: Float,
    onSpeedSelected: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    var showDialog by remember { mutableStateOf(false) }
    val label = if (playbackSpeed == 1.0f) "1.0x" else String.format("%.2fx", playbackSpeed)

    Box(modifier = modifier) {
        PlayerToolChip(
            label = label,
            selected = playbackSpeed != 1.0f,
            onClick = { showDialog = true }
        )

        if (showDialog) {
            var tempSpeed by remember { mutableFloatStateOf(playbackSpeed) }

            AlertDialog(
                onDismissRequest = { showDialog = false },
                title = { Text(stringResource(R.string.playback_speed_title), fontWeight = FontWeight.Bold) },
                text = {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            stringResource(R.string.current_speed_label, String.format("%.2fx", tempSpeed)),
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(Modifier.height(16.dp))
                        Slider(
                            value = tempSpeed,
                            onValueChange = {
                                tempSpeed = it
                                onSpeedSelected(it) // 实时反馈调节
                            },
                            valueRange = 0.5f..2.0f
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            stringResource(R.string.natural_speed_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                confirmButton = {
            ApplyDialogBlur() // 统一的"背后模糊"（Android 12+），和均衡器对话框一致

                    TextButton(onClick = { showDialog = false }) { Text(stringResource(R.string.action_done)) }
                },
                dismissButton = {
                    TextButton(onClick = {
                        tempSpeed = 1.0f
                        onSpeedSelected(1.0f)
                    }) { Text(stringResource(R.string.action_reset_1x)) }
                }
            )
        }
    }
}

/**
 * 歌手胶囊（只发射胶囊本身，不带容器，方便和音质徽章放进同一个 FlowRow）。
 * 描边样式 + 末尾 ›，点击跳转到该歌手的歌曲。
 * 歌手很多时只显示前 [maxVisible] 个，其余折叠成 "+N"，点一下展开；
 * 单个胶囊最宽 [maxChipWidth]，超出省略号——这样怎么都不会把音质徽章挤出去，
 * 一行放不下时徽章会自己换到下一行。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ArtistChips(
    artist: String,
    onArtistClick: (String) -> Unit,
    compact: Boolean = false,
    maxVisible: Int = 2,
    maxChipWidth: androidx.compose.ui.unit.Dp = 150.dp
) {
    val artists = artist.split("/").map { it.trim() }.filter { it.isNotEmpty() }
    if (artists.isEmpty()) return
    var expanded by remember(artist) { mutableStateOf(false) }
    val shown = if (expanded || artists.size <= maxVisible) artists else artists.take(maxVisible)
    val hidden = artists.size - shown.size
    val primary = MaterialTheme.colorScheme.primary

    shown.forEach { name ->
        Surface(
            onClick = { onArtistClick(name) },
            modifier = Modifier.height(PLAYER_CHIP_HEIGHT),
            shape = RoundedCornerShape(if (compact) 8.dp else 10.dp),
            color = Color.Transparent,
            border = androidx.compose.foundation.BorderStroke(1.dp, primary.copy(alpha = 0.35f))
        ) {
            Row(
                modifier = Modifier.fillMaxHeight().padding(horizontal = if (compact) 8.dp else 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    name,
                    modifier = Modifier.widthIn(max = maxChipWidth),
                    style = if (compact) MaterialTheme.typography.labelMedium else MaterialTheme.typography.labelLarge,
                    color = primary.ensureReadableOnDark(),
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                )
                Text(
                    " ›",
                    style = if (compact) MaterialTheme.typography.labelMedium else MaterialTheme.typography.labelLarge,
                    color = primary.ensureReadableOnDark().copy(alpha = 0.7f)
                )
            }
        }
    }
    if (hidden > 0) {
        Surface(
            onClick = { expanded = true },
            modifier = Modifier.height(PLAYER_CHIP_HEIGHT),
            shape = RoundedCornerShape(if (compact) 8.dp else 10.dp),
            color = primary.copy(alpha = 0.12f)
        ) {
            Box(modifier = Modifier.padding(horizontal = if (compact) 8.dp else 10.dp), contentAlignment = Alignment.Center) {
                Text(
                    "+$hidden",
                    style = if (compact) MaterialTheme.typography.labelMedium else MaterialTheme.typography.labelLarge,
                    color = primary.ensureReadableOnDark(),
                    fontWeight = FontWeight.Medium
                )
            }
        }
    }
}

/**
 * 顶栏右侧的工具图标簇：默认收成一个 "<"，点开向左展开，3.5 秒无操作由调用方自动收回。
 * 展开时 "<" 变成 ">"，点它也可以手动收起。
 */
@Composable
fun CollapsibleToolsHost(
    expanded: Boolean,
    onToggle: () -> Unit,
    content: @Composable RowScope.() -> Unit
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        AnimatedVisibility(
            visible = expanded,
            enter = fadeIn(tween(180)) + expandHorizontally(tween(220), expandFrom = Alignment.End),
            exit = fadeOut(tween(140)) + shrinkHorizontally(tween(200), shrinkTowards = Alignment.End)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, content = content)
        }
        IconButton(onClick = onToggle) {
            Icon(
                if (expanded) Icons.Filled.KeyboardArrowRight else Icons.Filled.KeyboardArrowLeft,
                contentDescription = null,
                modifier = Modifier.size(28.dp),
                tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f)
            )
        }
    }
}


/** 播放器标题区 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
fun PlayerTitleSection(
    title: String,
    artist: String,
    spec: AudioSpec?,
    onArtistClick: (String) -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    onSpecClick: (() -> Unit)? = null,
    alignStart: Boolean = false
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = if (alignStart) Alignment.Start else Alignment.CenterHorizontally
    ) {
        Text(
            title,
            style = if (compact) MaterialTheme.typography.headlineSmall
            else MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            textAlign = if (alignStart) TextAlign.Start else TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = if (compact) 12.dp else 24.dp)
                .basicMarquee(velocity = 30.dp, initialDelayMillis = 1500)
        )
        Spacer(Modifier.height(if (compact) 6.dp else 10.dp))
        // 歌手胶囊 + 音质徽章放在同一行；放不下时徽章整体换到下一行，不会被挤掉
        FlowRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = if (compact) 12.dp else 24.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, if (alignStart) Alignment.Start else Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            ArtistChips(artist = artist, onArtistClick = onArtistClick, compact = compact)
            spec?.let { AudioSpecBadges(it, onClick = onSpecClick) }
        }
    }
}

/** 播放器底部工具芯片 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlayerToolChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: @Composable (() -> Unit)? = null
) {
    val primary = MaterialTheme.colorScheme.primary
    Surface(
        onClick = onClick,
        modifier = modifier.height(36.dp),
        shape = RoundedCornerShape(18.dp),
        color = if (selected) primary.copy(alpha = 0.15f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
        border = if (selected) androidx.compose.foundation.BorderStroke(1.dp, primary.copy(0.4f)) else null
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            icon?.invoke()
            if (icon != null) Spacer(Modifier.width(4.dp))
            Text(
                label,
                fontSize = 12.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = if (selected) primary else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/** 无歌词空状态：只显示图标 + 提示语（搜索 / 导入歌词的入口收进了右上角的 "<" 工具区，这里不再摆按钮）。 */
@Composable
fun NoLyricsEmptyState(
    message: String,
    hint: String?,
    modifier: Modifier = Modifier
) {
    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                Icons.Filled.Subtitles,
                null,
                modifier = Modifier.size(48.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(0.5f)
            )
            Spacer(Modifier.height(12.dp))
            Text(message, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
            if (hint != null) {
                Spacer(Modifier.height(6.dp))
                Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f), textAlign = TextAlign.Center)
            }
        }
    }
}

/** 播放队列 BottomSheet 顶栏 */
@Composable
fun PlaylistQueueHeader(
    songCount: Int,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.playback_queue_title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text(
                stringResource(R.string.song_count_suffix, songCount),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        IconButton(onClick = onDismiss) {
            Icon(Icons.Filled.KeyboardArrowDown, stringResource(R.string.action_close))
        }
    }
}

/** 播放队列单行 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PlaylistQueueRow(
    index: Int,
    title: String,
    artist: String?,
    isPlaying: Boolean,
    modifier: Modifier = Modifier
) {
    val primary = MaterialTheme.colorScheme.primary
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = if (isPlaying) primary.copy(alpha = 0.1f) else Color.Transparent
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (isPlaying) {
                AnimatedEqIcon(isPlaying = true, tint = primary, modifier = Modifier.width(24.dp))
            } else {
                Text(
                    "$index",
                    modifier = Modifier.width(24.dp),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    title,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = if (isPlaying) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (isPlaying) primary else MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE, initialDelayMillis = 1500, velocity = 28.dp)
                )
                if (!artist.isNullOrBlank()) {
                    Text(
                        artist,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE, initialDelayMillis = 1800, velocity = 24.dp)
                    )
                }
            }
        }
    }
}
