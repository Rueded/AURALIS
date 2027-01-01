package com.auralis.app

import android.content.Context
import android.os.Build
import android.widget.Toast
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import kotlinx.coroutines.launch
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.runtime.mutableLongStateOf
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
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
    val isNeutral = hsl[1] < 0.08f
    val boostedMin = if (!isNeutral && hue in 195f..280f) minLightness + 0.08f else minLightness
    if (hsl[2] < boostedMin) {
        hsl[2] = boostedMin
        if (!isNeutral && hsl[1] < 0.35f) hsl[1] = 0.35f
    }
    return Color(androidx.core.graphics.ColorUtils.HSLToColor(hsl))
}

/**
 * 细线进度条：2dp 细轨道 + 小圆点，拖动时轨道和圆点略微变粗，并带时间气泡。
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
    modifier: Modifier = Modifier,
    chorusRange: ChorusRange? = null,
    onChorusTap: ((Long) -> Unit)? = null
) {
    val display = (if (isDragging) dragProgress else progress).coerceIn(0f, 1f)
    val trackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.18f)
    val thickness by androidx.compose.animation.core.animateFloatAsState(if (isDragging) 4f else 2f, label = "thinTrack")
    val knob by androidx.compose.animation.core.animateFloatAsState(if (isDragging) 7f else 4f, label = "thinKnob")
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    val chorusFrac = if (chorusRange != null && durationMs > 0L && chorusRange.startMs in 1L until durationMs) {
        (chorusRange.startMs.toFloat() / durationMs).coerceIn(0.02f, 0.98f)
    } else null
    var snappedToChorus by remember(durationMs, chorusRange) { mutableStateOf(false) }

    BoxWithConstraints(modifier = modifier.fillMaxWidth().height(42.dp)) {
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
        val seekLabel = stringResource(R.string.a11y_seek_progress_label)
        val totalTimeStr = formatTime(durationMs.coerceAtLeast(0L))
        androidx.compose.foundation.Canvas(
            modifier = Modifier
                .fillMaxSize()
                .adjustableProgressSemantics(
                    label = seekLabel,
                    value = display,
                    range = 0f..1f,
                    stateText = { v -> "${formatTime((v * durationMs).toLong())} / $totalTimeStr" },
                    onValueChange = { v ->
                        onDragStart()
                        onDragChange(v)
                        onDragEnd()
                    }
                )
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
            val y = size.height * 0.7f
            val knobR = knob.dp.toPx()
            val left = knobR
            val right = size.width - knobR
            val x = left + (right - left) * display
            drawLine(trackColor, androidx.compose.ui.geometry.Offset(left, y), androidx.compose.ui.geometry.Offset(right, y), thickness.dp.toPx(), androidx.compose.ui.graphics.StrokeCap.Round)
            drawLine(accentColor, androidx.compose.ui.geometry.Offset(left, y), androidx.compose.ui.geometry.Offset(x, y), thickness.dp.toPx(), androidx.compose.ui.graphics.StrokeCap.Round)
            if (chorusFrac != null) {
                val cStart = left + (right - left) * chorusFrac
                val haloR = if (snappedToChorus) 8.dp.toPx() else 5.5.dp.toPx()
                val dotR = if (snappedToChorus) 3.8.dp.toPx() else 2.6.dp.toPx()
                drawCircle(Color.White.copy(alpha = if (snappedToChorus) 0.48f else 0.30f), haloR, Offset(cStart, y))
                drawCircle(Color.White.copy(alpha = 0.98f), dotR, Offset(cStart, y))
            }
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
    headerAction: (@Composable RowScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    Box(
        modifier = modifier.auralisLiquidGlass(
            shape = RoundedCornerShape(24.dp),
            tier = AuralisGlassTier.CLEAR
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 14.dp, vertical = 12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    title,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White.copy(alpha = 0.90f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (headerAction != null) {
                    Row(verticalAlignment = Alignment.CenterVertically, content = headerAction)
                }
            }
            Spacer(Modifier.height(8.dp))
            content()
        }
    }
}

/** Borderless compact Audiophile Spec Dashboard body (safe to embed directly inside any glass container). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SongInfoBody(
    spec: AudioSpec?,
    modifier: Modifier = Modifier,
    songMeta: NeteaseTrackMeta? = null,
    bpm: Int? = null,
    onOpenReviewsAndSimilar: (() -> Unit)? = null,
    onWikiTagClick: ((String) -> Unit)? = null
) {
    val primary = MaterialTheme.colorScheme.primary.ensureReadableOnDark()
    if (spec == null) {
        Text("—", color = Color.White.copy(alpha = 0.6f), modifier = modifier)
        return
    }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // 1) Hero Quality Badge
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(primary.copy(alpha = 0.16f))
                .border(0.6.dp, primary.copy(alpha = 0.34f), RoundedCornerShape(12.dp))
                .padding(horizontal = 12.dp, vertical = 9.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = spec.level.label.uppercase(),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.ExtraBold,
                color = Color.White,
                maxLines = 1
            )
            if (spec.format.isNotBlank()) {
                Text(
                    text = spec.formatDisplayName.uppercase(),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White.copy(alpha = 0.82f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        // 2) Compact 2×2 Spec Metric Tiles
        val sampleStr = if (spec.sampleRate > 0) "${spec.sampleRate / 1000.0} kHz" else "—"
        val depthStr = if (spec.bitDepth > 0) "${spec.bitDepth} bit" else "—"
        val rateStr = if (spec.bitRate > 0) "${spec.bitRate / 1000} kbps" else "—"
        val effectiveBpm = songMeta?.bpm?.takeIf { it > 0 } ?: bpm?.takeIf { it > 0 }
        val chBpmLabel = if (effectiveBpm != null) "BPM" else stringResource(R.string.detail_channels)
        val chBpmVal = if (effectiveBpm != null) "$effectiveBpm" else when (spec.channels) {
            1 -> "Mono"
            2 -> "Stereo"
            else -> "${spec.channels} ch"
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AudiophileSpecTile(stringResource(R.string.detail_sample_rate), sampleStr, Modifier.weight(1f))
            AudiophileSpecTile(stringResource(R.string.detail_bit_depth), depthStr, Modifier.weight(1f))
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AudiophileSpecTile(stringResource(R.string.detail_bitrate), rateStr, Modifier.weight(1f))
            AudiophileSpecTile(chBpmLabel, chBpmVal, Modifier.weight(1f))
        }

        // 3) NetEase Music Wiki & Release tags (shown only when cached/available)
        val wikiTags = remember(songMeta) {
            buildList {
                songMeta?.genres?.forEach { add(it) }
                songMeta?.moods?.forEach { add(it) }
                songMeta?.languages?.forEach { add(it) }
                songMeta?.era?.takeIf { it.isNotBlank() }?.let { add(it) }
                songMeta?.instruments?.forEach { add(it) }
                if (songMeta != null && songMeta.publishTimeMs > 0L) {
                    val year = java.text.SimpleDateFormat("yyyy", java.util.Locale.ROOT)
                        .format(java.util.Date(songMeta.publishTimeMs))
                    if (none { it.contains(year) }) add(year)
                }
            }.distinct().take(8)
        }
        if (wikiTags.isNotEmpty()) {
            Text(
                text = stringResource(R.string.netease_wiki_title),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = Color.White.copy(alpha = 0.68f)
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                wikiTags.forEach { tag ->
                    Row(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = if (onWikiTagClick != null) 0.11f else 0.09f))
                            .border(
                                0.5.dp,
                                if (onWikiTagClick != null) primary.copy(alpha = 0.34f) else Color.White.copy(alpha = 0.16f),
                                CircleShape
                            )
                            .then(
                                if (onWikiTagClick != null) Modifier.clickable { onWikiTagClick(tag) }
                                else Modifier
                            )
                            .padding(
                                start = 9.dp,
                                end = if (onWikiTagClick != null) 6.dp else 9.dp,
                                top = 4.dp,
                                bottom = 4.dp
                            ),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = tag,
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White.copy(alpha = 0.92f),
                            maxLines = 1
                        )
                        if (onWikiTagClick != null) {
                            Icon(
                                imageVector = Icons.Filled.ChevronRight,
                                contentDescription = null,
                                tint = primary.copy(alpha = 0.85f),
                                modifier = Modifier.size(13.dp)
                            )
                        }
                    }
                }
            }
        }

        if (onOpenReviewsAndSimilar != null) {
            Spacer(Modifier.height(2.dp))
            AuralisActionButton(
                text = stringResource(R.string.reviews_similar_title),
                style = AuralisButtonStyle.TONAL,
                pill = true,
                leadingIcon = { Icon(Icons.Filled.Forum, null, modifier = Modifier.size(16.dp)) },
                modifier = Modifier.fillMaxWidth().height(38.dp),
                onClick = onOpenReviewsAndSimilar
            )
        }
    }
}

/** 右侧"歌曲信息"：紧凑发烧音频仪表盘（音质徽章 + 2×2 核心指标 + 网易云乐理百科标签）。 */
@Composable
fun SongInfoPanel(
    spec: AudioSpec?,
    modifier: Modifier = Modifier,
    songMeta: NeteaseTrackMeta? = null,
    bpm: Int? = null,
    onOpenReviewsAndSimilar: (() -> Unit)? = null,
    onWikiTagClick: ((String) -> Unit)? = null
) {
    SidePanelCard(title = stringResource(R.string.song_details_title), modifier = modifier) {
        SongInfoBody(
            spec = spec,
            songMeta = songMeta,
            bpm = bpm,
            onOpenReviewsAndSimilar = onOpenReviewsAndSimilar,
            onWikiTagClick = onWikiTagClick,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun AudiophileSpecTile(label: String, value: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(Color.White.copy(alpha = 0.06f))
            .border(0.5.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(12.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = Color.White.copy(alpha = 0.56f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Bold,
            color = Color.White.copy(alpha = 0.94f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * 不弹窗的"底部面板"：直接画在播放器自己的窗口里（半透明遮罩 + 弹簧滑入的磨砂玻璃卡片）。
 * 配合底层在 Android 12+ 的实时高斯模糊，保证与玻璃胶囊视觉语言完全统一，且不会闪出状态栏。
 */
@Composable
fun InlineOverlayCard(
    visible: Boolean,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    val hasSubDialog = GlassBackdropTracker.activeDialogCount.intValue > 0
    val subDialogBlur by animateFloatAsState(
        targetValue = if (hasSubDialog) 24f else 0f,
        animationSpec = tween(220, easing = FastOutSlowInEasing),
        label = "inlineCardSubBlur"
    )
    val subDialogScale by animateFloatAsState(
        targetValue = if (hasSubDialog) 0.98f else 1f,
        animationSpec = tween(220, easing = FastOutSlowInEasing),
        label = "inlineCardSubScale"
    )
    val scrimAlpha by animateFloatAsState(
        targetValue = if (hasSubDialog) 0.42f else 0.28f,
        animationSpec = tween(220, easing = FastOutSlowInEasing),
        label = "inlineCardScrimAlpha"
    )
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(220, easing = FastOutSlowInEasing)),
        exit = fadeOut(tween(180, easing = FastOutSlowInEasing))
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = scrimAlpha))
                .clickable(
                    indication = null,
                    interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
                ) { onDismiss() },
            contentAlignment = Alignment.BottomCenter
        ) {
            Box(
                modifier = modifier
                    .animateEnterExit(
                        enter = slideInVertically(
                            animationSpec = spring(dampingRatio = 0.82f, stiffness = 380f),
                            initialOffsetY = { it / 2 }
                        ) + scaleIn(
                            initialScale = 0.96f,
                            animationSpec = spring(dampingRatio = 0.85f, stiffness = 400f)
                        ),
                        exit = slideOutVertically(
                            animationSpec = tween(180, easing = FastOutSlowInEasing),
                            targetOffsetY = { it / 3 }
                        ) + scaleOut(
                            targetScale = 0.97f,
                            animationSpec = tween(160)
                        )
                    )
                    .graphicsLayer {
                        scaleX = subDialogScale
                        scaleY = subDialogScale
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && subDialogBlur > 0.5f) {
                            renderEffect = android.graphics.RenderEffect.createBlurEffect(
                                subDialogBlur, subDialogBlur, android.graphics.Shader.TileMode.CLAMP
                            ).asComposeRenderEffect()
                        }
                    }
                    .widthIn(max = 520.dp)
                    .heightIn(max = (androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp * 0.86f).dp)
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(12.dp)
                    .auralisLiquidGlass(shape = RoundedCornerShape(28.dp), tier = AuralisGlassTier.REGULAR)
                    .clickable(
                        indication = null,
                        interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
                    ) { /* 吞掉点击，别穿透到遮罩 */ }
            ) {
                CompositionLocalProvider(LocalContentColor provides Color.White.copy(alpha = 0.94f)) {
                    Column(
                        modifier = Modifier.padding(horizontal = 22.dp, vertical = 18.dp),
                        content = content
                    )
                }
            }
        }
    }
}

/**
 * Standard flagship sheet header shared across AURALIS overlays.
 * Guarantees left-weighted title wrapping and a non-squishable 32dp circular close button.
 */
@Composable
fun AuralisSheetHeader(
    title: String,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    titleColor: Color = MaterialTheme.colorScheme.onSurface,
    subtitle: String? = null,
    badge: (@Composable () -> Unit)? = null
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = titleColor,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            if (!subtitle.isNullOrBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        badge?.invoke()
        Surface(
            onClick = onClose,
            shape = CircleShape,
            color = Color.White.copy(alpha = 0.08f),
            border = androidx.compose.foundation.BorderStroke(0.7.dp, Color.White.copy(alpha = 0.14f)),
            modifier = Modifier.size(32.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Filled.Close,
                    contentDescription = stringResource(R.string.action_close),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(17.dp)
                )
            }
        }
    }
}

/** 播放控制区的幽灵图标按钮：没有底色，按下时弹簧缩放；上一首 / 下一首 / 播放模式 / 队列都用它，和播放键、胶囊同一套风格。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TransportIconButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    description: String?,
    onClick: () -> Unit,
    size: Dp,
    tint: Color,
    modifier: Modifier = Modifier,
    active: Boolean = false
) {
    val source = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.82f else 1f, spring(dampingRatio = 0.55f, stiffness = 500f), label = "transportScale")
    val body: @Composable () -> Unit = {
        Box(
            modifier = modifier
                .size(size + 20.dp)
                .graphicsLayer { scaleX = scale; scaleY = scale }
                .clip(CircleShape)
                .then(
                    if (active) Modifier.background(tint.copy(alpha = 0.16f))
                    else Modifier
                )
                .clickable(interactionSource = source, indication = null, onClick = onClick),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, description, modifier = Modifier.size(size), tint = tint)
        }
    }
    // 有说明文字的按钮（播放模式 / 上一首 / 下一首 / 队列）长按显示功能说明
    if (description != null) {
        TooltipBox(
            positionProvider = TooltipDefaults.rememberPlainTooltipPositionProvider(),
            tooltip = { AuralisGlassTooltip(description) },
            state = rememberTooltipState()
        ) { body() }
    } else body()
}


/**
 * 首次打开全屏播放器时的操作说明：一张卡片把所有手势和没有文字的按钮讲清楚，只出现一次；
 * 设置里可以"重新显示新手操作说明"。画在播放器自己的窗口里（和其他面板一样不弹系统窗口）。
 */
@Composable
fun PlayerTutorialCard(
    visible: Boolean,
    onDone: () -> Unit,
    onSkip: (() -> Unit)? = null
) {
    InlineOverlayCard(visible = visible, onDismiss = onSkip ?: onDone) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                stringResource(R.string.tutorial_title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f)
            )
            if (onSkip != null) {
                TextButton(onClick = onSkip) {
                    Text(stringResource(R.string.tutorial_skip), maxLines = 1, softWrap = false)
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        listOf(
            Icons.Filled.TouchApp to R.string.tutorial_cover,
            Icons.Filled.GraphicEq to R.string.tutorial_swipe_pages,
            Icons.Filled.Subtitles to R.string.tutorial_mini_lyric,
            Icons.Filled.Tune to R.string.tutorial_tools,
            Icons.Filled.ExpandMore to R.string.tutorial_close,
            Icons.Filled.Info to R.string.tutorial_long_press
        ).forEach { (icon, text) ->
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                verticalAlignment = Alignment.Top
            ) {
                Box(
                    modifier = Modifier.size(32.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(icon, null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary.ensureReadableOnDark())
                }
                Spacer(Modifier.width(12.dp))
                Text(stringResource(text), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f).padding(top = 5.dp))
            }
        }
        Spacer(Modifier.height(12.dp))
        Button(onClick = onDone, modifier = Modifier.align(Alignment.End)) {
            Text(stringResource(R.string.tutorial_got_it))
        }
    }
}

/**
 * 首次启动 App 时从主界面开始的新手引导浮层（两页概览主界面与核心音质特性），支持随时跳过。
 */
@Composable
fun HomeTutorialOverlay(
    visible: Boolean,
    onSkip: () -> Unit,
    onFinish: () -> Unit
) {
    InlineOverlayCard(visible = visible, onDismiss = onSkip) {
        val pages = listOf(
            listOf(
                Triple(Icons.Filled.ViewCarousel, R.string.tutorial_home_tab_title, R.string.tutorial_home_tab_desc),
                Triple(Icons.Filled.ManageSearch, R.string.tutorial_home_search_title, R.string.tutorial_home_search_desc),
                Triple(Icons.Filled.MyLocation, R.string.tutorial_home_jump_title, R.string.tutorial_home_jump_desc)
            ),
            listOf(
                Triple(Icons.Filled.PlayCircle, R.string.tutorial_home_player_title, R.string.tutorial_home_player_desc),
                Triple(Icons.Filled.Forum, R.string.tutorial_home_wiki_title, R.string.tutorial_home_wiki_desc),
                Triple(Icons.Filled.Nfc, R.string.tutorial_home_nfc_title, R.string.tutorial_home_nfc_desc)
            ),
            listOf(
                Triple(Icons.Filled.HighQuality, R.string.tutorial_home_audio_title, R.string.tutorial_home_audio_desc),
                Triple(Icons.Filled.Subtitles, R.string.tutorial_home_lyrics_title, R.string.tutorial_home_lyrics_desc),
                Triple(Icons.Filled.CloudSync, R.string.tutorial_home_sync_title, R.string.tutorial_home_sync_desc)
            )
        )
        val pagerState = rememberPagerState(pageCount = { pages.size })
        val scope = rememberCoroutineScope()
        val lastPageIdx = pages.lastIndex

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Top
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    stringResource(R.string.tutorial_home_title),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    stringResource(R.string.tutorial_home_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            TextButton(onClick = onSkip) {
                Text(stringResource(R.string.tutorial_skip), maxLines = 1, softWrap = false)
            }
        }

        Spacer(Modifier.height(12.dp))

        HorizontalPager(
            state = pagerState,
            modifier = Modifier.fillMaxWidth()
        ) { pageIdx ->
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                pages[pageIdx].forEach { (icon, titleRes, descRes) ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.Top
                    ) {
                        Box(
                            modifier = Modifier
                                .padding(top = 2.dp)
                                .size(34.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                icon,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                                tint = MaterialTheme.colorScheme.primary.ensureReadableOnDark()
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                stringResource(titleRes),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                stringResource(descRes),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                lineHeight = 18.sp
                            )
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(16.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                repeat(pages.size) { idx ->
                    val active = pagerState.currentPage == idx
                    Box(
                        modifier = Modifier
                            .height(6.dp)
                            .width(if (active) 18.dp else 6.dp)
                            .clip(CircleShape)
                            .background(
                                if (active) MaterialTheme.colorScheme.primary.ensureReadableOnDark()
                                else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.32f)
                            )
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (pagerState.currentPage > 0) {
                    TextButton(onClick = { scope.launch { pagerState.animateScrollToPage((pagerState.currentPage - 1).coerceAtLeast(0)) } }) {
                        Text(stringResource(R.string.tutorial_prev))
                    }
                }
                Button(
                    onClick = {
                        if (pagerState.currentPage < lastPageIdx) {
                            scope.launch { pagerState.animateScrollToPage(pagerState.currentPage + 1) }
                        } else {
                            onFinish()
                        }
                    }
                ) {
                    Text(
                        stringResource(
                            if (pagerState.currentPage < lastPageIdx) R.string.tutorial_next
                            else R.string.tutorial_start
                        )
                    )
                }
            }
        }
    }
}

/** 睡眠定时器共享内容体：供全屏播放器 InlineOverlayCard 与首页/设置弹窗共用，保持逻辑与视觉完全一致。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SleepTimerContent(
    sleepTimerSeconds: Long,
    onSetSleepTimer: (Long) -> Unit,
    onClose: () -> Unit,
    showHeader: Boolean = true
) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("MusicSyncPrefs", Context.MODE_PRIVATE) }
    var customMinutes by remember { mutableStateOf("") }
    var finishSong by remember { mutableStateOf(prefs.getBoolean("sleep_finish_song", false)) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
    ) {
        if (showHeader) {
            AuralisSheetHeader(
                title = stringResource(R.string.sleep_timer_title),
                onClose = onClose
            )
            Spacer(Modifier.height(10.dp))
        }
        if (sleepTimerSeconds > 0) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    stringResource(R.string.sleep_timer_current_status, sleepTimerSeconds / 60, sleepTimerSeconds % 60),
                    color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f)
                )
                TextButton(
                    onClick = { onSetSleepTimer(0L); onClose() },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Text(stringResource(R.string.action_cancel_timer), maxLines = 1, softWrap = false)
                }
            }
            HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp), thickness = 0.5.dp, color = Color.White.copy(alpha = 0.08f))
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(stringResource(R.string.sleep_finish_song), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            AuralisSwitch(checked = finishSong, onCheckedChange = { finishSong = it; prefs.edit().putBoolean("sleep_finish_song", it).apply() })
        }
        HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp), thickness = 0.5.dp, color = Color.White.copy(alpha = 0.08f))
        val presets = listOf(
            15 to stringResource(R.string.sleep_15min),
            30 to stringResource(R.string.sleep_30min),
            45 to stringResource(R.string.sleep_45min),
            60 to stringResource(R.string.sleep_1hr),
            90 to stringResource(R.string.sleep_90min)
        )
        androidx.compose.foundation.layout.FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            presets.forEach { (minutes, label) ->
                val isMatch = sleepTimerSeconds in ((minutes * 60L - 59)..(minutes * 60L))
                AuralisChip(
                    label = label,
                    selected = isMatch,
                    onClick = { onSetSleepTimer(minutes * 60L); onClose() }
                )
            }
        }
        HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp), thickness = 0.5.dp, color = Color.White.copy(alpha = 0.08f))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            AuralisTextField(
                value = customMinutes,
                onValueChange = { if (it.isEmpty() || it.all { char -> char.isDigit() }) customMinutes = it },
                label = stringResource(R.string.custom_minutes_label),
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                    keyboardType = androidx.compose.ui.text.input.KeyboardType.Number
                ),
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
            AuralisActionButton(
                text = stringResource(R.string.action_confirm),
                style = AuralisButtonStyle.PRIMARY,
                enabled = customMinutes.isNotEmpty(),
                height = 50.dp,
                onClick = {
                    val mins = customMinutes.toLongOrNull()
                    if (mins != null && mins > 0) {
                        onSetSleepTimer(mins * 60L)
                        onClose()
                    } else {
                        Toast.makeText(context, context.getString(R.string.invalid_minutes_input), Toast.LENGTH_SHORT).show()
                    }
                }
            )
        }
    }
}


/** 封面外框（款式由 [LocalCoverStyle] 决定：圆角方块 / 黑胶唱片 / 融入背景）。 */
fun Modifier.playerCoverFrame(size: Dp, corner: Dp = 24.dp, glowColor: Color = Color.Black): Modifier =
    this
        .size(size)
        .coverStyled(corner, glowColor)

/**
 * 三种封面款式的外框。放在 composed 里读取 CompositionLocal，所以所有用到 playerCoverFrame / playerCoverFrameSquare 的地方
 * 自动跟着设置走，不需要逐个改调用。
 */
@OptIn(ExperimentalFoundationApi::class)
private fun Modifier.coverStyled(corner: Dp, glowColor: Color): Modifier = composed {
    val style = LocalCoverStyle.current
    val playing = LocalCoverPlaying.current
    when (style) {
        CoverStyle.CARD -> Modifier
            .shadow(20.dp, RoundedCornerShape(corner), spotColor = glowColor.copy(alpha = 0.35f))
            .clip(RoundedCornerShape(corner))

        CoverStyle.VINYL -> {
            // 1A 旗舰经典微纹黑胶 + 极小透光晶孔：外缘 22% 烟熏微纹黑胶音轨环 + 完整居中圆形高清封面 +
            // 精致拉丝钛金属细环与真镂空 5.5% 透光中孔（BlendMode.Clear 透出背后流动极光，绝不挡脸），并带电机惯性缓停。
            val scrub = LocalCoverScrubState.current
            val baseAngle = remember { Animatable(0f) }
            LaunchedEffect(playing, scrub) {
                var prevDragging = false
                var lastDragDeg = 0f
                snapshotFlow { scrub.isDragging to (if (scrub.isDragging) scrub.dragDeltaProgress * 1800f else 0f) }
                    .collectLatest { (dragging, dragDeg) ->
                        if (dragging) {
                            prevDragging = true
                            lastDragDeg = dragDeg
                        } else {
                            if (prevDragging) {
                                prevDragging = false
                                baseAngle.snapTo((baseAngle.value + lastDragDeg) % 360f)
                                lastDragDeg = 0f
                            }
                            if (playing) {
                                while (isActive) {
                                    val normalized = ((baseAngle.value % 360f) + 360f) % 360f
                                    baseAngle.snapTo(normalized)
                                    baseAngle.animateTo(normalized + 360f, tween(20000, easing = LinearEasing))
                                }
                            } else {
                                // 暂停时电机惯性柔滑收尾
                                val cur = baseAngle.value
                                baseAngle.animateTo(
                                    cur + 9f,
                                    tween(420, easing = FastOutSlowInEasing)
                                )
                            }
                        }
                    }
            }
            Modifier
                .shadow(24.dp, CircleShape, spotColor = glowColor.copy(alpha = 0.42f))
                .clip(CircleShape)
                .graphicsLayer {
                    compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen
                }
                .drawWithContent {
                    val r = size.minDimension / 2f
                    val angleDeg = (baseAngle.value + if (scrub.isDragging) scrub.dragDeltaProgress * 1800f else 0f) % 360f

                    // 1) 旋转层：黑胶深空基底 + 外缘微纹音轨 + 居中 78% 圆形高清封面
                    rotate(degrees = angleDeg, pivot = center) {
                        drawCircle(
                            brush = Brush.radialGradient(
                                0.0f to Color(0xFF141821),
                                0.76f to Color(0xFF0A0C12),
                                0.94f to Color(0xFF181D27),
                                1.0f to Color(0xFF080A0E),
                                center = center,
                                radius = r
                            ),
                            radius = r
                        )
                        val grooveStroke = 0.65.dp.toPx()
                        listOf(0.80f, 0.832f, 0.864f, 0.896f, 0.928f, 0.960f).forEach { k ->
                            drawCircle(Color.White.copy(alpha = 0.075f), r * k, style = Stroke(width = grooveStroke))
                        }
                        val artR = r * 0.78f
                        val artPath = androidx.compose.ui.graphics.Path().apply {
                            addOval(
                                androidx.compose.ui.geometry.Rect(
                                    center.x - artR, center.y - artR,
                                    center.x + artR, center.y + artR
                                )
                            )
                        }
                        clipPath(artPath) {
                            scale(0.78f, 0.78f, pivot = center) {
                                this@drawWithContent.drawContent()
                            }
                        }
                        drawCircle(Color.White.copy(alpha = 0.22f), artR, style = Stroke(width = 0.9.dp.toPx()))
                    }

                    // 2) 固定光学层：45° 对角摄影棚高光反光 + 外圈镜面细边 + 极小透光晶孔配拉丝钛金属细环
                    rotate(degrees = -42f, pivot = center) {
                        drawCircle(
                            brush = Brush.sweepGradient(
                                listOf(
                                    Color.Transparent,
                                    Color.White.copy(alpha = 0.16f),
                                    Color.Transparent,
                                    Color.White.copy(alpha = 0.11f),
                                    Color.Transparent
                                ),
                                center = center
                            ),
                            radius = r
                        )
                    }
                    drawCircle(
                        brush = Brush.linearGradient(
                            listOf(Color.White.copy(alpha = 0.34f), Color.White.copy(alpha = 0.06f)),
                            start = Offset(0f, 0f),
                            end = Offset(size.width, size.height)
                        ),
                        radius = r - 0.5.dp.toPx(),
                        style = Stroke(width = 1.dp.toPx())
                    )

                    // 中心拉丝钛金属微环（保留完整封面贯穿盘心，不挖空露单色底）
                    val collarR = r * 0.075f
                    val innerR = r * 0.032f
                    drawCircle(
                        brush = Brush.linearGradient(
                            listOf(
                                Color.White.copy(alpha = 0.62f),
                                Color(0xFFB0BCCB).copy(alpha = 0.28f),
                                Color.White.copy(alpha = 0.50f)
                            ),
                            start = Offset(center.x - collarR, center.y - collarR),
                            end = Offset(center.x + collarR, center.y + collarR)
                        ),
                        radius = collarR,
                        style = Stroke(width = 1.1.dp.toPx())
                    )
                    drawCircle(
                        color = Color.White.copy(alpha = 0.24f),
                        radius = innerR,
                        style = Stroke(width = 0.75.dp.toPx())
                    )
                }
        }

        CoverStyle.FADE -> Modifier
            .clip(RoundedCornerShape(corner * 0.4f))
            .graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }
            .drawWithContent {
                drawContent()
                // 四边各羽化 14%，封面像从背景里"浮"出来，没有硬边
                val f = 0.14f
                drawRect(
                    Brush.horizontalGradient(0f to Color.Transparent, f to Color.Black, 1f - f to Color.Black, 1f to Color.Transparent),
                    blendMode = androidx.compose.ui.graphics.BlendMode.DstIn
                )
                drawRect(
                    Brush.verticalGradient(0f to Color.Transparent, f to Color.Black, 1f - f to Color.Black, 1f to Color.Transparent),
                    blendMode = androidx.compose.ui.graphics.BlendMode.DstIn
                )
            }
    }
}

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
        .coverStyled(corner, glowColor)

/** 封面 / 歌词 分段切换 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CoverLyricsSegmentedControl(
    showLyrics: Boolean,
    onCoverSelect: () -> Unit,
    onLyricsSelect: () -> Unit,
    modifier: Modifier = Modifier
) {
    // 半透明玻璃底 + 弹簧滑动的高亮滑块 + 图标与文字；颜色来自统一的控件风格（玻璃 / 实心）
    val c = controlColors()
    val segW = 96.dp
    val thumbX by animateDpAsState(
        targetValue = if (showLyrics) segW else 0.dp,
        animationSpec = spring(dampingRatio = 0.74f, stiffness = 420f),
        label = "segThumb"
    )
    val shape = RoundedCornerShape(50)
    Box(
        modifier = modifier
            .width(segW * 2 + 6.dp)
            .height(40.dp)
            .auralisLiquidGlass(shape = shape, tier = AuralisGlassTier.CLEAR)
            .padding(3.dp)
    ) {
        Box(
            modifier = Modifier
                .offset(x = thumbX)
                .width(segW)
                .fillMaxHeight()
                .clip(shape)
                .background(c.selectedContainer)
                .border(1.dp, c.selectedBorder, shape)
        )
        Row(modifier = Modifier.fillMaxSize()) {
            listOf(
                Triple(false, Icons.Filled.Album, stringResource(R.string.content_desc_cover)),
                Triple(true, Icons.Filled.Subtitles, stringResource(R.string.lyrics_tab_label))
            ).forEach { (isLyrics, icon, label) ->
                val selected = showLyrics == isLyrics
                val tint by animateColorAsState(
                    if (selected) c.selectedContent else c.content,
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
    color: Color = Color.Unspecified,
    small: Boolean = false
) {
    var containerW by remember { mutableIntStateOf(0) }
    var layout by remember(text) { mutableStateOf<androidx.compose.ui.text.TextLayoutResult?>(null) }
    var offsetPx by remember(text) { mutableFloatStateOf(0f) }
    val currentPosProvider by rememberUpdatedState(positionProvider)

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
            val pos = currentPosProvider()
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
            style = if (small) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyMedium,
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
    val glass = rememberGlassSurfaceStyle(strong = true)
    Surface(
        modifier = modifier
            .widthIn(max = 280.dp)
            .clickable(
                interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                indication = null
            ) { onDismiss() },
        shape = RoundedCornerShape(topStart = 20.dp, bottomStart = 20.dp),
        color = glass.fill,
        border = androidx.compose.foundation.BorderStroke(0.5.dp, Color.White.copy(alpha = 0.12f)),
        tonalElevation = 0.dp,
        shadowElevation = 0.dp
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
                    color = Color.White.copy(alpha = 0.62f)
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        platform,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        maxLines = 1
                    )
                    Spacer(Modifier.width(8.dp))
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = if (wordLevel) primary.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.10f)
                    ) {
                        Text(
                            stringResource(if (wordLevel) R.string.lyrics_mode_word else R.string.lyrics_mode_line),
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (wordLevel) primary.ensureReadableOnDark() else Color(0xFFD6DFEE)
                        )
                    }
                }
                if (!note.isNullOrBlank()) {
                    Text(
                        note,
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.58f)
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
    val currentPosProvider by rememberUpdatedState(positionProvider)
    var pos by remember(words) { mutableLongStateOf(currentPosProvider()) }
    LaunchedEffect(words) {
        while (isActive) {
            withFrameNanos { }
            pos = currentPosProvider()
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


@OptIn(ExperimentalFoundationApi::class)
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
    romanization: String? = null,
    showRomanization: Boolean = true,
    positionProvider: (() -> Long)? = null,
    showTime: Boolean = true,
    allowBlur: Boolean = true,
    blurDistance: Int = 1,
    onSeek: () -> Unit,
    onLongClick: (() -> Unit)? = null
) {
    val clampedDist = blurDistance.coerceAtLeast(0)
    // Apple Music 级大光圈渐进景深（Live Lyrics DOF）：
    // 当前行 1.06x 锐利亮白微辉光；非当前行随行距呈大光圈渐进虚化（2.4 -> 5.2 -> 8.4 -> 11.8dp）与纵深缩放；
    // 手指滑动找词时瞬间全屏解焦变清晰。
    val targetScale = when {
        isCurrent -> 1.06f
        isPausedForInteraction -> 0.97f
        else -> (0.95f - clampedDist.coerceAtMost(4) * 0.022f).coerceAtLeast(0.86f)
    }
    val scale by animateFloatAsState(
        targetScale,
        spring(dampingRatio = 0.74f, stiffness = 340f),
        label = "lyricScale"
    )
    val alpha by animateFloatAsState(
        when {
            isCurrent -> 1f
            isPausedForInteraction -> 0.84f
            !allowBlur -> (0.64f - clampedDist.coerceAtMost(4) * 0.07f).coerceAtLeast(0.32f)
            clampedDist == 0 -> 0.70f
            clampedDist == 1 -> 0.48f
            clampedDist == 2 -> 0.30f
            clampedDist == 3 -> 0.18f
            else -> 0.10f
        },
        tween(240),
        label = "lyricAlpha"
    )
    val targetBlurDp = when {
        isCurrent || isPausedForInteraction || !allowBlur || clampedDist <= 0 -> 0.dp
        clampedDist == 1 -> 2.4.dp
        clampedDist == 2 -> 5.2.dp
        clampedDist == 3 -> 8.4.dp
        else -> 11.8.dp
    }
    val inactiveBlur by animateDpAsState(
        targetValue = targetBlurDp,
        animationSpec = tween(260),
        label = "lyricBlur"
    )
    val timeAlpha by animateFloatAsState(
        targetValue = if (isPausedForInteraction) 0.85f else 0f,
        animationSpec = tween(220),
        label = "lyricTimeAlpha"
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .graphicsLayer { scaleX = scale; scaleY = scale },
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (showTime) {
            Text(
                text = formatTime(timeMs),
                fontSize = 11.sp,
                style = androidx.compose.ui.text.TextStyle(
                    color = Color.White.copy(alpha = timeAlpha),
                    shadow = androidx.compose.ui.graphics.Shadow(
                        color = Color.Black.copy(alpha = 0.8f * timeAlpha),
                        offset = androidx.compose.ui.geometry.Offset(1f, 1f),
                        blurRadius = 3f
                    )
                ),
                modifier = Modifier.width(44.dp),
                textAlign = TextAlign.End
            )
            Spacer(Modifier.width(8.dp))
        }

        // 无框旗舰歌词样式：去掉方框底色，改用居中无框提亮与柔和辉光；长按可直达分享海报。
        Box(
            modifier = Modifier
                .weight(1f, fill = false)
                .clip(RoundedCornerShape(14.dp))
                .combinedClickable(
                    onClick = onSeek,
                    onLongClick = onLongClick
                )
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .padding(horizontal = 16.dp, vertical = 9.dp)
                    .then(
                        if (inactiveBlur > 0.1.dp) Modifier.blur(inactiveBlur, edgeTreatment = BlurredEdgeTreatment.Unbounded)
                        else Modifier
                    )
            ) {
                if (showRomanization && !romanization.isNullOrBlank()) {
                    Text(
                        text = romanization,
                        modifier = Modifier.fillMaxWidth().padding(bottom = 2.dp),
                        fontSize = (fontSizeSp * 0.62f).coerceIn(10f, 14f).sp,
                        textAlign = TextAlign.Center,
                        lineHeight = (fontSizeSp * 0.62f + 4).sp,
                        style = androidx.compose.ui.text.TextStyle(
                            color = Color.White.copy(alpha = if (isCurrent) 0.72f else alpha * 0.68f),
                            shadow = androidx.compose.ui.graphics.Shadow(
                                color = Color.Black.copy(alpha = 0.72f),
                                offset = androidx.compose.ui.geometry.Offset(0f, 1f),
                                blurRadius = 4f
                            )
                        )
                    )
                }
                if (isCurrent && words != null && positionProvider != null) {
                // 逐字歌词：当前行按演唱进度逐字点亮（已唱完的字最亮，正在唱的字渐亮，没唱到的字偏暗）
                WordSyncText(
                    words = words,
                    positionProvider = positionProvider,
                    fontSizeSp = fontSizeSp + 2.5f,
                    modifier = Modifier
                )
            } else Text(
                text = text,
                modifier = Modifier,
                fontSize = if (isCurrent) (fontSizeSp + 2.5f).sp else fontSizeSp.sp,
                fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Medium,
                textAlign = TextAlign.Center,
                lineHeight = (fontSizeSp + 9).sp,
                style = androidx.compose.ui.text.TextStyle(
                    // 亮白 active，暗白 inactive
                    color = if (isCurrent) activeColor else Color.White.copy(alpha = alpha),
                    shadow = androidx.compose.ui.graphics.Shadow(
                        color = if (isCurrent) Color.Black.copy(alpha = 0.72f) else Color.Black.copy(alpha = 0.65f),
                        offset = androidx.compose.ui.geometry.Offset(0f, 2f),
                        blurRadius = if (isCurrent) 14f else 6f
                    )
                )
            )

                // 双语歌词：译文放在原文下面，小一号、略暗；当前行时稍亮
                if (!translation.isNullOrBlank()) {
                    Text(
                        text = translation,
                        modifier = Modifier.fillMaxWidth().padding(top = 3.dp),
                        fontSize = (fontSizeSp * 0.78f).sp,
                        textAlign = TextAlign.Center,
                        lineHeight = (fontSizeSp * 0.78f + 6).sp,
                        style = androidx.compose.ui.text.TextStyle(
                            color = Color.White.copy(alpha = if (isCurrent) 0.84f else alpha * 0.82f),
                            shadow = androidx.compose.ui.graphics.Shadow(
                                color = Color.Black.copy(alpha = 0.82f),
                                offset = androidx.compose.ui.geometry.Offset(1f, 1.5f),
                                blurRadius = 6f
                            )
                        )
                    )
                }
            }
        }
        if (showTime) Spacer(Modifier.width(52.dp))
    }
}


val PLAYER_CHIP_HEIGHT = 24.dp

@Composable
fun AudioSpecBadges(spec: AudioSpec, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null) {
    // 所有胶囊 / 徽章统一 24dp 高、透明描边样式与歌手胶囊一致，旁附音质等级彩色圆点
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        AudioBadgePill(
            text = spec.specText,
            accentColor = spec.level.color,
            fontSize = 11.sp,
            onClick = onClick
        )
        if (spec.isSpatial) {
            Spacer(Modifier.width(8.dp))
            AudioBadgePill(
                text = spec.spatialLabel,
                accentColor = spec.spatialColor,
                fontSize = 10.sp,
                onClick = null
            )
        }
    }
}

@Composable
private fun AudioBadgePill(
    text: String,
    accentColor: Color,
    fontSize: androidx.compose.ui.unit.TextUnit,
    onClick: (() -> Unit)?
) {
    val c = controlColors()
    val dotColor = accentColor
    val pillShape = RoundedCornerShape(9.dp)

    Box(
        modifier = Modifier
            .height(PLAYER_CHIP_HEIGHT)
            .auralisLiquidGlass(shape = pillShape, tier = AuralisGlassTier.CLEAR)
            .then(if (onClick != null) Modifier.clickable { onClick() } else Modifier),
        contentAlignment = Alignment.Center
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(dotColor)
            )
            Spacer(Modifier.width(5.dp))
            Text(
                text = text,
                fontSize = fontSize,
                color = c.selectedContent,
                fontWeight = FontWeight.Medium,
                maxLines = 1
            )
        }
    }
}

/** 倍速芯片：点击打开播放器内统一 Liquid Glass 倍速调节底板。 */
@Composable
fun SpeedControlChip(
    playbackSpeed: Float,
    @Suppress("UNUSED_PARAMETER") onSpeedSelected: (Float) -> Unit,
    modifier: Modifier = Modifier,
    onOpenSheet: (() -> Unit)? = null
) {
    val label = if (playbackSpeed == 1.0f) "1.0x" else String.format("%.2fx", playbackSpeed)

    Box(modifier = modifier) {
        PlayerToolChip(
            label = label,
            selected = playbackSpeed != 1.0f,
            onClick = { onOpenSheet?.invoke() }
        )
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
    maxChipWidth: androidx.compose.ui.unit.Dp = 150.dp,
    expanded: Boolean? = null,
    onExpandChange: ((Boolean) -> Unit)? = null
) {
    val artists = artist.split("/").map { it.trim() }.filter { it.isNotEmpty() }
    if (artists.isEmpty()) return
    var localExpanded by remember(artist) { mutableStateOf(false) }
    val isExpanded = expanded ?: localExpanded
    val shown = if (isExpanded || artists.size <= maxVisible) artists else artists.take(maxVisible)
    val hidden = artists.size - shown.size
    val c = controlColors()

    shown.forEachIndexed { idx, name ->
        if (idx > 0) {
            Text(
                "·",
                style = if (compact) MaterialTheme.typography.labelMedium else MaterialTheme.typography.labelLarge,
                color = c.content.copy(alpha = 0.45f),
                modifier = Modifier
                    .height(PLAYER_CHIP_HEIGHT)
                    .wrapContentHeight(Alignment.CenterVertically)
                    .padding(horizontal = 2.dp)
            )
        }
        Row(
            modifier = Modifier
                .height(PLAYER_CHIP_HEIGHT)
                .clip(RoundedCornerShape(8.dp))
                .clickable { onArtistClick(name) }
                .padding(horizontal = if (compact) 4.dp else 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                name,
                modifier = Modifier.widthIn(max = maxChipWidth),
                style = if (compact) MaterialTheme.typography.labelMedium else MaterialTheme.typography.labelLarge,
                color = c.selectedContent.copy(alpha = 0.88f),
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
            )
            Text(
                " ›",
                style = if (compact) MaterialTheme.typography.labelMedium else MaterialTheme.typography.labelLarge,
                color = c.selectedContent.copy(alpha = 0.55f)
            )
        }
    }
    if (hidden > 0) {
        TextButton(
            onClick = {
                if (onExpandChange != null) onExpandChange(true) else localExpanded = true
            },
            modifier = Modifier.height(PLAYER_CHIP_HEIGHT),
            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
        ) {
            Text(
                "+$hidden",
                style = if (compact) MaterialTheme.typography.labelMedium else MaterialTheme.typography.labelLarge,
                color = c.content.copy(alpha = 0.8f),
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

/**
 * 纯图标的工具按钮（圆形）：长按显示功能说明（Material 3 自带的 Tooltip），选中时用主题色高亮。
 * 全屏播放器里不再用"收藏 / 更多"这种带文字的胶囊，省空间，也和切换条的新风格一致。
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun ToolIconButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    tint: Color? = null,
    iconRotation: Float = 0f
) {
    val c = controlColors()
    val tooltipState = rememberTooltipState()
    val scope = rememberCoroutineScope()
    val interaction = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    TooltipBox(
        positionProvider = TooltipDefaults.rememberPlainTooltipPositionProvider(),
        tooltip = { AuralisGlassTooltip(description) },
        state = tooltipState,
        focusable = false,
        enableUserInput = false
    ) {
        Box(
            modifier = modifier
                .size(44.dp)
                .auralisLiquidGlass(shape = CircleShape, tier = AuralisGlassTier.CLEAR, selected = selected)
                .semantics {
                    contentDescription = description
                    role = androidx.compose.ui.semantics.Role.Button
                }
                .combinedClickable(
                    interactionSource = interaction,
                    indication = ripple(bounded = true),
                    onClick = onClick,
                    onLongClick = { scope.launch { tooltipState.show() } }
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                icon,
                contentDescription = description,
                modifier = Modifier
                    .size(20.dp)
                    .graphicsLayer { rotationZ = iconRotation },
                tint = tint ?: if (selected) c.selectedContent else c.content
            )
        }
    }
}

/** 带长按说明的图标按钮：禁用 TooltipBox 抢占短按手势，确保 48dp 热区短按零延迟直达，长按弹出统一毛玻璃气泡。 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun TipIconButton(
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val tooltipState = rememberTooltipState()
    val scope = rememberCoroutineScope()
    val interaction = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    TooltipBox(
        positionProvider = TooltipDefaults.rememberPlainTooltipPositionProvider(),
        tooltip = { AuralisGlassTooltip(description) },
        state = tooltipState,
        focusable = false,
        enableUserInput = false
    ) {
        Box(
            modifier = modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .clip(CircleShape)
                .semantics {
                    contentDescription = description
                    role = androidx.compose.ui.semantics.Role.Button
                }
                .combinedClickable(
                    interactionSource = interaction,
                    indication = ripple(bounded = false, radius = 22.dp),
                    onClick = onClick,
                    onLongClick = { scope.launch { tooltipState.show() } }
                ),
            contentAlignment = Alignment.Center
        ) {
            content()
        }
    }
}


/**
 * 顶栏右侧的图标工具胶囊：默认收成一个 `<`，点击后平滑向左展开成磨砂玻璃一排胶囊（支持边缘动态渐隐
 * 与按住暂停倒计时，约 6.5 秒无操作后自动平滑收起）。
 */
@Composable
fun CollapsibleToolsHost(
    expanded: Boolean,
    onToggle: () -> Unit,
    onDismiss: () -> Unit = onToggle,
    onInteraction: () -> Unit = {},
    onHoldingChange: (Boolean) -> Unit = {},
    content: @Composable RowScope.() -> Unit
) {
    val glass = rememberGlassSurfaceStyle()
    val scrollState = rememberScrollState()
    val interactionModifier = Modifier.pointerInput(expanded) {
        if (!expanded) return@pointerInput
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                val anyDown = event.changes.any { it.pressed }
                onHoldingChange(anyDown)
                onInteraction()
            }
        }
    }
    Row(
        modifier = interactionModifier,
        verticalAlignment = Alignment.CenterVertically
    ) {
        AnimatedVisibility(
            visible = expanded,
            enter = fadeIn(tween(220)) + expandHorizontally(
                animationSpec = spring(dampingRatio = 0.82f, stiffness = 400f),
                expandFrom = Alignment.End
            ),
            exit = fadeOut(tween(160)) + shrinkHorizontally(
                animationSpec = tween(220, easing = FastOutSlowInEasing),
                shrinkTowards = Alignment.End
            )
        ) {
            val maxW = (androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp - 196).coerceAtLeast(136).dp
            Box(
                modifier = Modifier
                    .padding(end = 4.dp)
                    .auralisLiquidGlass(shape = CircleShape, tier = AuralisGlassTier.CLEAR)
            ) {
                Row(
                    modifier = Modifier
                        .widthIn(max = maxW)
                        .graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }
                        .drawWithContent {
                            drawContent()
                            val fadeLeft = scrollState.canScrollBackward
                            val fadeRight = scrollState.canScrollForward
                            if (fadeLeft || fadeRight) {
                                val fadeFrac = (18.dp.toPx() / size.width.coerceAtLeast(1f)).coerceIn(0.02f, 0.16f)
                                drawRect(
                                    brush = Brush.horizontalGradient(
                                        colorStops = arrayOf(
                                            0f to (if (fadeLeft) Color.Transparent else Color.Black),
                                            fadeFrac to Color.Black,
                                            (1f - fadeFrac) to Color.Black,
                                            1f to (if (fadeRight) Color.Transparent else Color.Black)
                                        )
                                    ),
                                    blendMode = androidx.compose.ui.graphics.BlendMode.DstIn
                                )
                            }
                        }
                        .horizontalScroll(scrollState)
                        .padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    content = content
                )
            }
        }
        IconButton(onClick = onToggle) {
            Icon(
                if (expanded) Icons.Filled.KeyboardArrowRight else Icons.Filled.KeyboardArrowLeft,
                contentDescription = stringResource(R.string.a11y_toggle_quick_actions),
                modifier = Modifier.size(28.dp),
                tint = controlColors().content
            )
        }
    }
}


/** 播放器标题区 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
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
    alignStart: Boolean = false,
    artistsExpanded: Boolean? = null,
    onArtistsExpandedChange: ((Boolean) -> Unit)? = null
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = if (alignStart) Alignment.Start else Alignment.CenterHorizontally
    ) {
        // Box 负责满宽居中，Text 本身不加 fillMaxWidth()，彻底规避 Compose basicMarquee + fillMaxWidth 导致短歌名偏左/偏右不居中的 Bug
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = if (compact) 12.dp else 24.dp),
            contentAlignment = if (alignStart) Alignment.CenterStart else Alignment.Center
        ) {
            Text(
                title,
                style = if (compact) MaterialTheme.typography.headlineSmall
                else MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                softWrap = false,
                textAlign = if (alignStart) TextAlign.Start else TextAlign.Center,
                modifier = Modifier.basicMarquee(velocity = 30.dp, initialDelayMillis = 1500)
            )
        }
        Spacer(Modifier.height(if (compact) 6.dp else 10.dp))
        FlowRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = if (compact) 12.dp else 24.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp, if (alignStart) Alignment.Start else Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically)
        ) {
            ArtistChips(
                artist = artist,
                onArtistClick = onArtistClick,
                compact = compact,
                expanded = artistsExpanded,
                onExpandChange = onArtistsExpandedChange
            )
            if (spec != null) {
                Spacer(Modifier.width(4.dp))
                AudioSpecBadges(spec, onClick = onSpecClick)
            }
        }
    }
}

/** 播放器底部工具芯片 */
@Composable
fun PlayerToolChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: @Composable (() -> Unit)? = null
) {
    val c = controlColors()
    Box(
        modifier = modifier
            .height(40.dp)
            .auralisLiquidGlass(shape = RoundedCornerShape(20.dp), tier = AuralisGlassTier.CLEAR, selected = selected)
            .clickable(onClick = onClick)
            .padding(horizontal = 13.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            icon?.invoke()
            if (icon != null) Spacer(Modifier.width(4.dp))
            Text(
                label,
                fontSize = 12.sp,
                maxLines = 1,
                softWrap = false,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = if (selected) c.selectedContent else c.content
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
                tint = Color.White.copy(0.45f)
            )
            Spacer(Modifier.height(12.dp))
            Text(message, style = MaterialTheme.typography.titleMedium, color = Color.White.copy(0.84f), textAlign = TextAlign.Center)
            if (hint != null) {
                Spacer(Modifier.height(6.dp))
                Text(hint, style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.58f), textAlign = TextAlign.Center)
            }
        }
    }
}

/** 播放队列 BottomSheet 顶栏 */
@Composable
fun PlaylistQueueHeader(
    songCount: Int,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    onLocateCurrent: (() -> Unit)? = null,
    onSaveAsPlaylist: (() -> Unit)? = null
) {
    val cc = controlColors()
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                stringResource(R.string.playback_queue_title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = Color.White
            )
            Text(
                stringResource(R.string.song_count_suffix, songCount),
                style = MaterialTheme.typography.bodySmall,
                color = cc.content.copy(alpha = 0.72f)
            )
        }
        if (onSaveAsPlaylist != null && songCount > 0) {
            TipIconButton(description = stringResource(R.string.queue_save_as_playlist), onClick = onSaveAsPlaylist) {
                Icon(Icons.Filled.PlaylistAdd, stringResource(R.string.queue_save_as_playlist), tint = cc.content)
            }
        }
        if (onLocateCurrent != null) {
            TipIconButton(description = stringResource(R.string.action_locate_current), onClick = onLocateCurrent) {
                Icon(Icons.Filled.MyLocation, stringResource(R.string.action_locate_current), tint = Color.White)
            }
        }
        TipIconButton(description = stringResource(R.string.action_close), onClick = onDismiss) {
            Icon(Icons.Filled.KeyboardArrowDown, stringResource(R.string.action_close), tint = cc.content)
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
    modifier: Modifier = Modifier,
    isPlaybackActive: Boolean = isPlaying
) {
    val cc = controlColors()
    val primary = MaterialTheme.colorScheme.primary
    val highlightColor = Color.White
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = if (isPlaying) primary.copy(alpha = 0.16f) else Color.Transparent,
        border = if (isPlaying) androidx.compose.foundation.BorderStroke(0.5.dp, primary.copy(alpha = 0.36f)) else null
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (isPlaying) {
                AnimatedEqIcon(isPlaying = isPlaybackActive, tint = highlightColor, modifier = Modifier.width(24.dp))
            } else {
                Text(
                    "$index",
                    modifier = Modifier.width(24.dp),
                    style = MaterialTheme.typography.labelMedium,
                    color = cc.content.copy(alpha = 0.76f),
                    textAlign = TextAlign.Center
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    title,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = if (isPlaying) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (isPlaying) highlightColor else cc.content,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    modifier = if (isPlaying) Modifier.basicMarquee(iterations = Int.MAX_VALUE, initialDelayMillis = 1500, velocity = 28.dp) else Modifier
                )
                if (!artist.isNullOrBlank()) {
                    Text(
                        artist,
                        style = MaterialTheme.typography.bodySmall,
                        color = cc.content.copy(alpha = 0.74f),
                        maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        modifier = if (isPlaying) Modifier.basicMarquee(iterations = Int.MAX_VALUE, initialDelayMillis = 1800, velocity = 24.dp) else Modifier
                    )
                }
            }
        }
    }
}


/** 上下边缘渐隐（用 DstIn 遮罩，不管背景是什么颜色都成立）：歌词列表滚动到边缘时不会硬生生被切断。 */
fun Modifier.verticalFadeEdges(fraction: Float = 0.14f): Modifier = this
    .graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        drawRect(
            brush = Brush.verticalGradient(
                0f to Color.Transparent, fraction to Color.Black,
                1f - fraction to Color.Black, 1f to Color.Transparent
            ),
            blendMode = androidx.compose.ui.graphics.BlendMode.DstIn
        )
    }

/** 左右边缘渐隐：胶囊横滚栏边缘自然过渡。 */
/** 横向边缘柔和渐隐（支持左右独立控制渐隐比例，避免滚动到最左端时首项文字被误淡出砍半）。 */
fun Modifier.horizontalFadeEdges(
    startFraction: Float,
    endFraction: Float
): Modifier = if (startFraction <= 0f && endFraction <= 0f) {
    this
} else {
    this
        .graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }
        .drawWithContent {
            drawContent()
            val s = startFraction.coerceIn(0f, 0.45f)
            val e = endFraction.coerceIn(0f, 0.45f)
            val stops = buildList {
                if (s > 0f) {
                    add(0f to Color.Transparent)
                    add(s to Color.Black)
                } else {
                    add(0f to Color.Black)
                }
                if (e > 0f) {
                    add(1f - e to Color.Black)
                    add(1f to Color.Transparent)
                } else {
                    add(1f to Color.Black)
                }
            }.toTypedArray()
            drawRect(
                brush = Brush.horizontalGradient(*stops),
                blendMode = androidx.compose.ui.graphics.BlendMode.DstIn
            )
        }
}

fun Modifier.horizontalFadeEdges(fraction: Float = 0.08f): Modifier =
    horizontalFadeEdges(startFraction = fraction, endFraction = fraction)

/** 顶栏可自动收起的输出设备胶囊：切换/接入设备时展开 3.5 秒提示，随后平滑收起成小图标，点击打开音频输出设备切换面板。 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CollapsibleOutputDevicePill(
    onOpenDeviceSheet: () -> Unit,
    modifier: Modifier = Modifier,
    forceCompact: Boolean = false
) {
    val context = LocalContext.current
    val audioRoute by PlaybackService.audioRouteState.collectAsState()
    val bpStatus by PlaybackService.bitPerfectStatus.collectAsState()
    val discoveredPeers by NsdHelper.discovered.collectAsState()
    val hasConnectPeer = remember(discoveredPeers) {
        discoveredPeers.any { it.reachable && it.authToken.isNotBlank() }
    }
    val isExternalRoute = audioRoute.routeType != AudioRouteType.SPEAKER || bpStatus.active

    val autoKey = "${audioRoute.deviceKey}_${bpStatus.active}"
    var lastAutoExpandedKey by remember { mutableStateOf("") }
    var expanded by remember { mutableStateOf(false) }
    var reExpandTick by remember { mutableIntStateOf(0) }
    LaunchedEffect(autoKey, reExpandTick) {
        if (lastAutoExpandedKey == autoKey && reExpandTick == 0) return@LaunchedEffect
        lastAutoExpandedKey = autoKey
        if (isExternalRoute) {
            expanded = true
            kotlinx.coroutines.delay(3500)
            expanded = false
        }
    }
    val showLabel = expanded && !forceCompact

    val cc = controlColors()
    val emeraldLive = Color(0xFF4ADE80)
    val dotColor = when {
        bpStatus.active || hasConnectPeer -> emeraldLive
        isExternalRoute -> Color(0xFF81C784)
        else -> Color.White.copy(alpha = 0.42f)
    }
    val routeIcon = when (audioRoute.routeType) {
        AudioRouteType.USB_DAC -> Icons.Filled.Usb
        AudioRouteType.BLUETOOTH -> Icons.Filled.BluetoothAudio
        AudioRouteType.WIRED -> Icons.Filled.Headphones
        AudioRouteType.SPEAKER -> Icons.Filled.Speaker
    }
    val labelText = audioRoute.shortLabel(context)
    val bpRateCompact = remember(bpStatus.appliedSampleRate) {
        if (bpStatus.appliedSampleRate > 0) {
            val khz = bpStatus.appliedSampleRate / 1000.0
            if (khz % 1.0 == 0.0) "${khz.toInt()}k" else String.format("%.1fk", khz)
        } else ""
    }
    val pulseTransition = rememberInfiniteTransition(label = "bpRoutePulse")
    val bpHaloAlpha by pulseTransition.animateFloat(
        initialValue = if (bpStatus.active) 0.25f else 0f,
        targetValue = if (bpStatus.active) 0.85f else 0f,
        animationSpec = infiniteRepeatable(
            animation = tween(1300, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "bpHalo"
    )

    TooltipBox(
        positionProvider = TooltipDefaults.rememberPlainTooltipPositionProvider(),
        tooltip = { AuralisGlassTooltip(labelText) },
        state = rememberTooltipState()
    ) {
        Box(
            modifier = modifier
                .height(34.dp)
                .auralisLiquidGlass(
                    shape = CircleShape,
                    tier = AuralisGlassTier.CLEAR,
                    tintOverride = if (bpStatus.active) Color(0xFF0E2B1E).copy(alpha = 0.72f) else null
                )
                .then(
                    if (bpStatus.active) Modifier.border(0.9.dp, emeraldLive.copy(alpha = 0.50f), CircleShape) else Modifier
                )
                .clickable {
                    reExpandTick++
                    onOpenDeviceSheet()
                },
            contentAlignment = Alignment.Center
        ) {
            Row(
                modifier = Modifier
                    .animateContentSize(androidx.compose.animation.core.spring(dampingRatio = 0.85f, stiffness = 420f))
                    .padding(horizontal = if (showLabel || bpStatus.active) 10.dp else 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.size(11.dp)
                ) {
                    if (bpStatus.active) {
                        Box(
                            modifier = Modifier
                                .size(11.dp)
                                .clip(CircleShape)
                                .background(emeraldLive.copy(alpha = bpHaloAlpha * 0.42f))
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(6.5.dp)
                            .clip(CircleShape)
                            .background(dotColor)
                    )
                }
                Spacer(Modifier.width(5.dp))
                Icon(
                    imageVector = routeIcon,
                    contentDescription = labelText,
                    tint = if (bpStatus.active) emeraldLive else cc.content,
                    modifier = Modifier.size(16.dp)
                )
                if (bpStatus.active && !showLabel && !forceCompact) {
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = if (bpRateCompact.isNotEmpty()) "DIRECT $bpRateCompact" else "DIRECT",
                        style = MaterialTheme.typography.labelSmall,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = emeraldLive,
                        maxLines = 1,
                        softWrap = false
                    )
                }
                AnimatedVisibility(
                    visible = showLabel,
                    enter = fadeIn(tween(200)) + expandHorizontally(expandFrom = Alignment.Start),
                    exit = fadeOut(tween(150)) + shrinkHorizontally(shrinkTowards = Alignment.Start)
                ) {
                    Text(
                        text = if (bpStatus.active && bpRateCompact.isNotEmpty()) {
                            "DIRECT $bpRateCompact · $labelText"
                        } else {
                            labelText
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (bpStatus.active) Color(0xFFD7FFE4) else cc.content,
                        fontWeight = if (bpStatus.active) FontWeight.SemiBold else FontWeight.Normal,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .padding(start = 6.dp)
                            .widthIn(max = 175.dp)
                    )
                }
            }
        }
    }
}

/** 专属音频输出设备与路由切换面板（主界面与全屏播放器共用）。 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
fun OutputDeviceSheetContent(
    onDismiss: () -> Unit,
    onOpenEq: (() -> Unit)? = null,
    onOpenAudioSettings: (() -> Unit)? = null,
    showConnectSection: Boolean = true
) {
    val context = LocalContext.current
    val audioRoute by PlaybackService.audioRouteState.collectAsState()
    val availableOutputs by PlaybackService.availableOutputsState.collectAsState()
    val preferredDeviceId by PlaybackService.preferredOutputDeviceId.collectAsState()
    val bpStatus by PlaybackService.bitPerfectStatus.collectAsState()
    val dlnaRenderers by DlnaCastManager.renderers.collectAsState()
    val dlnaScanning by DlnaCastManager.isScanning.collectAsState()
    val dlnaActive by DlnaCastManager.activeRenderer.collectAsState()
    val dlnaTitle by DlnaCastManager.activeCastTitle.collectAsState()
    var dlnaPaused by remember { mutableStateOf(false) }
    val sheetScope = rememberCoroutineScope()
    LaunchedEffect(Unit) {
        PlaybackService.instance?.syncAudioRouteFromSystem()
    }
    LaunchedEffect(Unit) {
        PlaybackService.outputSwitchFallbackEvents.collect { targetName ->
            Toast.makeText(
                context,
                context.getString(R.string.output_route_os_fallback_toast, targetName),
                Toast.LENGTH_LONG
            ).show()
            PlaybackService.openSystemOutputSwitcher(context)
        }
    }
    val boundProfiles = remember(availableOutputs, audioRoute.deviceKey) {
        DeviceEqProfileStore.getAllProfiles(context)
    }
    val discoveredPeers by NsdHelper.discovered.collectAsState()
    val onlinePeerCount = remember(discoveredPeers) {
        discoveredPeers.count { it.reachable && it.authToken.isNotBlank() }
    }
    var activeOutputTab by remember { mutableIntStateOf(0) } // 0 = This Device, 1 = Connect & Cast

    Column(modifier = Modifier.fillMaxWidth()) {
        AuralisSheetHeader(
            title = stringResource(R.string.output_device_label),
            subtitle = audioRoute.shortLabel(context),
            onClose = onDismiss
        )
        if (bpStatus.active) {
            Spacer(Modifier.height(6.dp))
            Surface(
                shape = CircleShape,
                color = Color(0xFF0E2B1C),
                border = androidx.compose.foundation.BorderStroke(0.75.dp, Color(0xFF4ADE80).copy(alpha = 0.50f))
            ) {
                Text(
                    text = "DIRECT",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color(0xFF4ADE80),
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
                )
            }
        }
        Spacer(Modifier.height(10.dp))

        val secondTabLabel = if (showConnectSection) {
            if (onlinePeerCount > 0) {
                "${stringResource(R.string.output_tab_connect_cast)} · $onlinePeerCount"
            } else {
                stringResource(R.string.output_tab_connect_cast)
            }
        } else {
            stringResource(R.string.output_tab_dlna_cast)
        }
        AuralisSegmentedTabs(
            items = listOf(
                stringResource(R.string.output_tab_this_device),
                secondTabLabel
            ),
            selectedIndex = activeOutputTab,
            onSelect = { activeOutputTab = it }
        )

        Spacer(Modifier.height(12.dp))

        // Unified scrollable body so neither local outputs, AURALIS Connect controls, nor DLNA can ever collide or clip!
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (activeOutputTab == 0) {
                Text(
                    text = stringResource(R.string.output_sheet_subtitle),
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White.copy(alpha = 0.62f)
                )

                val isAutoSelected = preferredDeviceId == null
                AuralisModalGroup(
                    selected = isAutoSelected,
                    onClick = {
                        PlaybackService.instance?.selectOutputDevice(null)
                        Toast.makeText(context, context.getString(R.string.output_route_auto_toast), Toast.LENGTH_SHORT).show()
                    }
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.AutoAwesome,
                            contentDescription = null,
                            tint = if (isAutoSelected) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.72f),
                            modifier = Modifier.size(19.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.output_route_auto),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White.copy(alpha = 0.94f)
                            )
                            Text(
                                text = stringResource(R.string.output_route_auto_desc),
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White.copy(alpha = 0.62f)
                            )
                        }
                        if (isAutoSelected) {
                            Icon(
                                imageVector = Icons.Filled.CheckCircle,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }

                availableOutputs.forEach { endpoint ->
                    val isSelected = preferredDeviceId == endpoint.id
                    val icon = when (endpoint.routeType) {
                        AudioRouteType.USB_DAC -> Icons.Filled.Usb
                        AudioRouteType.BLUETOOTH -> Icons.Filled.BluetoothAudio
                        AudioRouteType.WIRED -> Icons.Filled.Headphones
                        AudioRouteType.SPEAKER -> Icons.Filled.Speaker
                    }
                    val hasBoundEq = boundProfiles.containsKey(endpoint.deviceKey)
                    val capsParts = listOfNotNull(
                        endpoint.ratesSummary.takeIf { it.isNotBlank() },
                        endpoint.bitsSummary.takeIf { it.isNotBlank() },
                        if (hasBoundEq) stringResource(R.string.output_route_eq_bound) else null
                    )
                    AuralisModalGroup(
                        selected = isSelected,
                        onClick = { PlaybackService.instance?.selectOutputDevice(endpoint.id) }
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = icon,
                                contentDescription = null,
                                tint = if (isSelected) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.72f),
                                modifier = Modifier.size(19.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = endpoint.displayName,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color.White.copy(alpha = 0.94f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (capsParts.isNotEmpty()) {
                                    Text(
                                        text = capsParts.joinToString(" · "),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = Color.White.copy(alpha = 0.62f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            if (isSelected) {
                                Icon(
                                    imageVector = Icons.Filled.CheckCircle,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }

                AuralisModalGroup(
                    onClick = { PlaybackService.openSystemOutputSwitcher(context) }
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.SpeakerGroup,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.output_route_system_switcher),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White.copy(alpha = 0.94f)
                            )
                            Text(
                                text = stringResource(R.string.output_route_system_switcher_desc),
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White.copy(alpha = 0.62f)
                            )
                        }
                        Icon(
                            imageVector = Icons.Filled.ChevronRight,
                            contentDescription = null,
                            tint = Color.White.copy(alpha = 0.45f),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                if (onOpenEq != null || onOpenAudioSettings != null) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (onOpenEq != null) {
                            AuralisActionButton(
                                text = stringResource(R.string.output_route_open_eq),
                                style = AuralisButtonStyle.TONAL,
                                leadingIcon = { Icon(Icons.Filled.Equalizer, contentDescription = null, modifier = Modifier.size(16.dp)) },
                                onClick = { onDismiss(); onOpenEq() },
                                modifier = Modifier.weight(1f)
                            )
                        }
                        if (onOpenAudioSettings != null) {
                            AuralisActionButton(
                                text = stringResource(R.string.output_route_open_settings),
                                style = AuralisButtonStyle.TONAL,
                                leadingIcon = { Icon(Icons.Filled.Tune, contentDescription = null, modifier = Modifier.size(16.dp)) },
                                onClick = { onDismiss(); onOpenAudioSettings() },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            } else {
                // Tab 1: Home includes AURALIS Connect + DLNA; FullScreenPlayer keeps pure DLNA (Connect lives in the dedicated bottom Hub)
                if (showConnectSection) {
                    AuralisConnectSection()
                }

                AuralisModalGroup {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Icon(Icons.Filled.Cast, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                                Text(
                                    text = stringResource(R.string.dlna_section_title),
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                            TextButton(
                                enabled = !dlnaScanning,
                                onClick = { sheetScope.launch { DlnaCastManager.discoverRenderers(context) } },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp)
                            ) {
                                Text(
                                    text = if (dlnaScanning) stringResource(R.string.dlna_scanning) else stringResource(R.string.dlna_scan_action),
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1
                                )
                            }
                        }
                        if (dlnaActive != null) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f))
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = stringResource(R.string.dlna_casting_to, dlnaActive?.friendlyName.orEmpty(), dlnaTitle.orEmpty()),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                IconButton(
                                    onClick = {
                                        sheetScope.launch {
                                            if (dlnaPaused) DlnaCastManager.resumeActive() else DlnaCastManager.pauseActive()
                                            dlnaPaused = !dlnaPaused
                                        }
                                    },
                                    modifier = Modifier.size(30.dp)
                                ) {
                                    Icon(if (dlnaPaused) Icons.Filled.PlayArrow else Icons.Filled.Pause, null, modifier = Modifier.size(16.dp))
                                }
                                IconButton(
                                    onClick = { sheetScope.launch { DlnaCastManager.stopCast(); dlnaPaused = false } },
                                    modifier = Modifier.size(30.dp)
                                ) {
                                    Icon(Icons.Filled.Stop, stringResource(R.string.action_close), modifier = Modifier.size(16.dp))
                                }
                            }
                        }
                        if (dlnaRenderers.isEmpty() && !dlnaScanning) {
                            Text(
                                text = stringResource(R.string.dlna_none_found),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else {
                            dlnaRenderers.forEach { renderer ->
                                val isCasting = dlnaActive?.udn == renderer.udn
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .clickable {
                                            val snap = PlaybackService.instance?.currentTrackSnapshot()
                                            if (snap == null) {
                                                Toast.makeText(context, context.getString(R.string.dlna_no_active_song), Toast.LENGTH_SHORT).show()
                                            } else {
                                                sheetScope.launch {
                                                    DlnaCastManager.castSong(context, renderer, snap)
                                                        .onSuccess {
                                                            dlnaPaused = false
                                                            PlaybackService.instance?.pauseForExternalCast()
                                                            Toast.makeText(context, context.getString(R.string.dlna_cast_success, renderer.friendlyName), Toast.LENGTH_SHORT).show()
                                                        }
                                                        .onFailure { err ->
                                                            Toast.makeText(context, context.getString(R.string.dlna_cast_failed, err.message ?: ""), Toast.LENGTH_LONG).show()
                                                        }
                                                }
                                            }
                                        }
                                        .padding(horizontal = 8.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(Icons.Filled.Speaker, null, tint = if (isCasting) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(renderer.friendlyName, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        if (renderer.manufacturer.isNotBlank()) {
                                            Text(renderer.manufacturer, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                                        }
                                    }
                                    if (isCasting) Icon(Icons.Filled.CheckCircle, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
