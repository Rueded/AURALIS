package com.auralis.app

import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.*
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.coroutines.launch
import kotlin.math.abs
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.foundation.border
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** 首页顶部氛围光晕，随封面多维色调深度演化（零重组 Draw-phase 渐变） */
@Composable
fun HomeAmbientBackground(
    palette: AlbumPalette?,
    modifier: Modifier = Modifier
) {
    val primary = palette?.primary ?: MaterialTheme.colorScheme.primary
    val secondary = palette?.secondary ?: MaterialTheme.colorScheme.secondary
    val accent = palette?.accent ?: MaterialTheme.colorScheme.tertiary
    val surface = MaterialTheme.colorScheme.background

    val animPrimary = rememberSmoothColor(primary, durationMs = 900)
    val animSecondary = rememberSmoothColor(secondary, durationMs = 900)
    val animAccent = rememberSmoothColor(accent, durationMs = 900)
    val animSurface = rememberSmoothColor(surface, durationMs = 450)

    Box(
        modifier = modifier
            .fillMaxSize()
            .drawBehind {
                val bg = animSurface.value
                drawRect(bg)
                // 通透鲜活的三点封面氛围光晕：顶部流光 + 底部 MiniPlayer 折射色晕，彻底告别死黑背景
                drawRect(
                    Brush.radialGradient(
                        colors = listOf(
                            animPrimary.value.copy(alpha = 0.40f),
                            animSecondary.value.copy(alpha = 0.18f),
                            Color.Transparent
                        ),
                        center = Offset(size.width * 0.16f, size.height * 0.04f),
                        radius = size.maxDimension * 0.96f
                    )
                )
                drawRect(
                    Brush.radialGradient(
                        colors = listOf(
                            animAccent.value.copy(alpha = 0.28f),
                            Color.Transparent
                        ),
                        center = Offset(size.width * 0.88f, size.height * 0.16f),
                        radius = size.maxDimension * 0.76f
                    )
                )
                drawRect(
                    Brush.radialGradient(
                        colors = listOf(
                            animSecondary.value.copy(alpha = 0.26f),
                            animPrimary.value.copy(alpha = 0.12f),
                            Color.Transparent
                        ),
                        center = Offset(size.width * 0.50f, size.height * 0.94f),
                        radius = size.maxDimension * 0.82f
                    )
                )
                drawRect(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color.Transparent,
                            bg.copy(alpha = 0.24f),
                            bg.copy(alpha = 0.52f)
                        ),
                        startY = 0f,
                        endY = size.height
                    )
                )
            }
    )
}

/** 旗舰杂志级动态 Tab 导航栏：当前激活 Tab 自动放大为 21sp Bold 主标题 + 内联曲目数 + 流光短横杠，彻底消灭上下重复标题 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PremiumTabBar(
    tabs: List<String>,
    selectedIndex: Int,
    onTabSelected: (Int) -> Unit,
    onTabDoubleTap: ((Int) -> Unit)? = null,
    activeCountBadge: String = "",
    modifier: Modifier = Modifier
) {
    val primary = MaterialTheme.colorScheme.primary
    val rowState = androidx.compose.foundation.lazy.rememberLazyListState()

    // 切换页面时自动把对应 Tab 滑进视野
    LaunchedEffect(selectedIndex) {
        val visible = rowState.layoutInfo.visibleItemsInfo
        val targetItem = visible.firstOrNull { it.index == selectedIndex }
        val viewportEnd = rowState.layoutInfo.viewportEndOffset
        val isCutOff = targetItem == null ||
            targetItem.offset < 0 ||
            (targetItem.offset + targetItem.size > viewportEnd - 36)
        if (isCutOff) {
            rowState.animateScrollToItem((selectedIndex - 1).coerceAtLeast(0))
        }
    }

    LazyRow(
        state = rowState,
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 2.dp),
        verticalAlignment = Alignment.Bottom,
        modifier = modifier
            .fillMaxWidth()
            .height(46.dp)
            .graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }
            .drawWithContent {
                drawContent()
                val fadePx = 42.dp.toPx()
                val w = size.width.coerceAtLeast(1f)
                val fade = (fadePx / w).coerceIn(0.01f, 0.22f)
                if (rowState.canScrollForward) {
                    drawRect(
                        Brush.horizontalGradient(
                            0f to Color.Black,
                            (1f - fade) to Color.Black,
                            (1f - fade * 0.4f) to Color.Black.copy(alpha = 0.5f),
                            1f to Color.Transparent
                        ),
                        blendMode = androidx.compose.ui.graphics.BlendMode.DstIn
                    )
                }
                if (rowState.canScrollBackward) {
                    drawRect(
                        Brush.horizontalGradient(
                            0f to Color.Transparent,
                            (fade * 0.4f) to Color.Black.copy(alpha = 0.5f),
                            fade to Color.Black,
                            1f to Color.Black
                        ),
                        blendMode = androidx.compose.ui.graphics.BlendMode.DstIn
                    )
                }
            },
        horizontalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        items(tabs.size) { index ->
            val selected = selectedIndex == index
            val textColor by animateColorAsState(
                if (selected) MaterialTheme.colorScheme.onBackground
                else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.58f),
                tween(220),
                label = "tabText"
            )
            val fontSizeSp by animateFloatAsState(
                targetValue = if (selected) 21f else 15f,
                animationSpec = tween(220, easing = FastOutSlowInEasing),
                label = "tabFontSize"
            )
            val indicatorWidth by animateDpAsState(
                targetValue = if (selected) 20.dp else 0.dp,
                animationSpec = tween(240, easing = FastOutSlowInEasing),
                label = "tabIndicatorW"
            )

            Column(
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .combinedClickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = { onTabSelected(index) },
                        onDoubleClick = if (onTabDoubleTap != null) {
                            { onTabDoubleTap(index) }
                        } else null
                    )
                    .padding(vertical = 4.dp),
                horizontalAlignment = Alignment.Start
            ) {
                Row(
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Text(
                        text = tabs[index],
                        color = textColor,
                        fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.Medium,
                        fontSize = fontSizeSp.sp,
                        letterSpacing = if (selected) (-0.3).sp else 0.sp,
                        maxLines = 1,
                        softWrap = false
                    )
                    if (selected && activeCountBadge.isNotBlank()) {
                        Text(
                            text = activeCountBadge,
                            color = primary.copy(alpha = 0.92f),
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(bottom = 2.dp)
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
                Box(
                    modifier = Modifier
                        .width(indicatorWidth)
                        .height(3.dp)
                        .clip(CircleShape)
                        .background(
                            Brush.horizontalGradient(
                                listOf(primary, primary.copy(alpha = 0.55f))
                            )
                        )
                )
            }
        }
    }
}

/** 玻璃态底部迷你播放器 */
@Composable
fun PremiumMiniPlayerBar(
    title: String,
    artist: String,
    isPlaying: Boolean,
    coverBitmap: ImageBitmap?,
    audioPath: String,
    progress: Float = 0f,
    onPreviousClick: () -> Unit,
    onPlayPauseClick: () -> Unit,
    onNextClick: () -> Unit,
    onBarClick: () -> Unit,
    onDragUpProgress: ((Float) -> Unit)? = null,
    onDraggingChange: ((Boolean) -> Unit)? = null,
    compact: Boolean = false,
    isVinyl: Boolean = false,
    // 封面共享元素（迷你 ↔ 全屏），由 MusicAppScreen 传入
    coverModifier: Modifier = Modifier
) {
    val primary = MaterialTheme.colorScheme.primary
    val animatedProgress by animateFloatAsState(
        progress.coerceIn(0f, 1f),
        tween(350),
        label = "miniProgress"
    )
    // 黑胶模式下迷你播放器封面同步缓慢旋转（33 RPM，Draw 阶段读取零重组）
    val miniVinylAngle = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(isPlaying, isVinyl) {
        if (!isPlaying || !isVinyl) return@LaunchedEffect
        var lastNanos = 0L
        while (true) {
            withFrameNanos { t ->
                if (lastNanos != 0L) {
                    val dt = ((t - lastNanos) / 1_000_000_000f).coerceIn(0f, 0.05f)
                    miniVinylAngle.floatValue = (miniVinylAngle.floatValue + dt * 24f) % 360f
                }
                lastNanos = t
            }
        }
    }

    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    val dragOffsetX = remember { Animatable(0f) }
    val dragOffsetY = remember { Animatable(0f) }
    var lastSkipDir by remember { mutableIntStateOf(1) }
    val miniCoverCache = remember { mutableStateMapOf<String, ImageBitmap>() }
    val coverCacheTick by CoverArtCache.cacheTick.collectAsState()

    // 切歌瞬间先从内存快取直接同步绑定正确曲目封面，未命中则异步秒解缩略图，
    // 绝不把上一首尚未清空的 coverBitmap 误写进新 audioPath 导致封面卡住不跟手！
    LaunchedEffect(audioPath, coverBitmap, coverCacheTick) {
        if (audioPath.isBlank()) return@LaunchedEffect
        val memHit = CoverArtCache.getHiResFromMemory(audioPath)
            ?: AudioCache.getFromMemory(audioPath)?.bitmap
        if (memHit != null) {
            miniCoverCache[audioPath] = memHit
        } else if (coverBitmap != null && PlayerStateHolder.currentPath == audioPath) {
            miniCoverCache[audioPath] = coverBitmap
        } else {
            val loaded: ImageBitmap? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                CoverArtCache.loadFastPreview(context, audioPath)
                    ?: CoverArtCache.loadAnyLocal(context, audioPath)?.asImageBitmap()
            }
            if (loaded != null) {
                miniCoverCache[audioPath] = loaded
            }
        }
        if (miniCoverCache.size > 6) {
            miniCoverCache.keys.firstOrNull { it != audioPath }?.let { miniCoverCache.remove(it) }
        }
    }
    LaunchedEffect(audioPath) {
        kotlinx.coroutines.delay(450)
        lastSkipDir = 1
    }

    val density = androidx.compose.ui.platform.LocalDensity.current
    val swipeSkipPx = with(density) { 64.dp.toPx() }
    val swipeUpPx = with(density) { 44.dp.toPx() }
    val lockSlopPx = with(density) { 16.dp.toPx() }
    val dragClampX = with(density) { 44.dp.toPx() }
    val dragClampY = with(density) { 56.dp.toPx() }
    val currentOnNextClick by rememberUpdatedState(onNextClick)
    val currentOnPreviousClick by rememberUpdatedState(onPreviousClick)
    val currentOnBarClick by rememberUpdatedState(onBarClick)
    val currentOnDragUpProgress by rememberUpdatedState(onDragUpProgress)
    val currentOnDraggingChange by rememberUpdatedState(onDraggingChange)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = if (compact) 4.dp else 8.dp)
            .graphicsLayer {
                translationX = dragOffsetX.value
                translationY = dragOffsetY.value
                val upFrac = (-dragOffsetY.value / dragClampY).coerceIn(0f, 1f)
                scaleX = 1f + upFrac * 0.025f
                scaleY = 1f + upFrac * 0.025f
            }
            .auralisLiquidGlass(shape = RoundedCornerShape(24.dp), tier = AuralisGlassTier.CLEAR)
            .pointerInput(swipeSkipPx, swipeUpPx, lockSlopPx) {
                var totalX = 0f
                var totalY = 0f
                var axis = 0 // 0=none, 1=horizontal, 2=vertical-up
                detectDragGestures(
                    onDragStart = {
                        totalX = 0f
                        totalY = 0f
                        axis = 0
                        currentOnDraggingChange?.invoke(true)
                    },
                    onDragEnd = {
                        val openingFullScreen = axis == 2 && totalY <= -swipeUpPx
                        when {
                            axis == 1 && totalX <= -swipeSkipPx -> { lastSkipDir = 1; currentOnNextClick() }
                            axis == 1 && totalX >= swipeSkipPx -> { lastSkipDir = -1; currentOnPreviousClick() }
                            openingFullScreen -> {
                                // Keep dragOffsetY intact during the 2-frame sharedElement re-attach handshake
                                // inside currentOnBarClick() so the cover launches smoothly from the lifted bar!
                                currentOnBarClick()
                            }
                        }
                        if (!openingFullScreen) {
                            currentOnDragUpProgress?.invoke(0f)
                            scope.launch {
                                dragOffsetX.animateTo(0f, spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMedium))
                                if (abs(dragOffsetY.value) < 0.5f) currentOnDraggingChange?.invoke(false)
                            }
                            scope.launch {
                                dragOffsetY.animateTo(0f, spring(dampingRatio = 0.75f, stiffness = Spring.StiffnessMedium))
                                if (abs(dragOffsetX.value) < 0.5f) currentOnDraggingChange?.invoke(false)
                            }
                        } else {
                            scope.launch {
                                kotlinx.coroutines.delay(260)
                                currentOnDragUpProgress?.invoke(0f)
                                dragOffsetX.snapTo(0f)
                                dragOffsetY.snapTo(0f)
                            }
                        }
                    },
                    onDragCancel = {
                        currentOnDragUpProgress?.invoke(0f)
                        scope.launch {
                            dragOffsetX.animateTo(0f, spring(stiffness = Spring.StiffnessMedium))
                            if (abs(dragOffsetY.value) < 0.5f) currentOnDraggingChange?.invoke(false)
                        }
                        scope.launch {
                            dragOffsetY.animateTo(0f, spring(stiffness = Spring.StiffnessMedium))
                            if (abs(dragOffsetX.value) < 0.5f) currentOnDraggingChange?.invoke(false)
                        }
                    },
                    onDrag = { change, dragAmount ->
                        totalX += dragAmount.x
                        totalY += dragAmount.y
                        if (axis == 0) {
                            if (abs(totalX) > lockSlopPx && abs(totalX) > abs(totalY) * 1.4f) {
                                axis = 1
                            } else if (totalY < -lockSlopPx && abs(totalY) > abs(totalX) * 1.2f) {
                                axis = 2
                            }
                        }
                        if (axis == 1) {
                            change.consume()
                            scope.launch { dragOffsetX.snapTo((totalX * 0.42f).coerceIn(-dragClampX, dragClampX)) }
                        } else if (axis == 2) {
                            change.consume()
                            val dy = (totalY * 0.65f).coerceIn(-dragClampY, 0f)
                            currentOnDragUpProgress?.invoke((-dy / dragClampY).coerceIn(0f, 1f))
                            scope.launch { dragOffsetY.snapTo(dy) }
                        }
                    }
                )
            }
            .clickable(onClick = onBarClick)
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        start = if (compact) 10.dp else 12.dp,
                        end = 8.dp,
                        top = if (compact) 6.dp else 9.dp,
                        bottom = if (compact) 5.dp else 7.dp
                    ),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val coverShape = if (isVinyl) CircleShape else RoundedCornerShape(if (compact) 10.dp else 14.dp)
                Box(
                    modifier = coverModifier
                        .size(if (compact) 40.dp else 48.dp)
                        .clip(coverShape)
                        .then(
                            if (isVinyl) {
                                Modifier
                                    .border(0.8.dp, Color.White.copy(alpha = 0.30f), CircleShape)
                                    .graphicsLayer { rotationZ = miniVinylAngle.floatValue }
                            } else Modifier
                        )
                ) {
                    AnimatedContent(
                        targetState = audioPath,
                        transitionSpec = {
                            val dir = lastSkipDir
                            (slideInHorizontally(tween(260, easing = FastOutSlowInEasing)) { dir * it / 2 } + fadeIn(tween(220))) togetherWith
                                (slideOutHorizontally(tween(220, easing = FastOutSlowInEasing)) { -dir * it / 2 } + fadeOut(tween(180)))
                        },
                        label = "miniCoverSlide"
                    ) { curPath ->
                        // Always read reactive SnapshotStateMap & cacheTick first so Compose recomposes when async decode finishes
                        val reactiveTick = coverCacheTick
                        val reactiveBmp = miniCoverCache[curPath]
                        val cachedBmp = reactiveBmp
                            ?: (if (reactiveTick >= 0) CoverArtCache.getHiResFromMemory(curPath) else null)
                            ?: AudioCache.getFromMemory(curPath)?.bitmap
                            ?: if (curPath == audioPath && PlayerStateHolder.currentPath == curPath) coverBitmap else null
                        if (cachedBmp != null) {
                            Image(
                                bitmap = cachedBmp,
                                contentDescription = stringResource(R.string.content_desc_cover),
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            AdvancedFluidCover(
                                seedString = curPath.ifEmpty { title },
                                modifier = Modifier.fillMaxSize(),
                                iconSize = 22.dp
                            )
                        }
                    }
                    if (isVinyl) {
                        // 精致通透微环主轴：与全屏无黑洞悬浮唱片风格统一，缩小时丝毫不突兀
                        Box(
                            modifier = Modifier
                                .align(Alignment.Center)
                                .size(11.dp)
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.24f))
                                .border(0.75.dp, Color.White.copy(alpha = 0.55f), CircleShape)
                        )
                    }
                }

                Spacer(Modifier.width(12.dp))

                AnimatedContent(
                    targetState = Triple(audioPath, title, artist),
                    contentKey = { it.first },
                    transitionSpec = {
                        val dir = lastSkipDir
                        (slideInHorizontally(tween(260, easing = FastOutSlowInEasing)) { dir * it / 4 } + fadeIn(tween(220))) togetherWith
                            (slideOutHorizontally(tween(220, easing = FastOutSlowInEasing)) { -dir * it / 4 } + fadeOut(tween(180)))
                    },
                    modifier = Modifier.weight(1f),
                    label = "miniMetaSlide"
                ) { meta ->
                    val shownTitle = meta.second
                    val shownArtist = meta.third
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            shownTitle,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = if (isPlaying) Modifier.basicMarquee() else Modifier
                        )
                        Text(
                            shownArtist,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Spacer(Modifier.width(4.dp))

                IconButton(
                    onClick = { lastSkipDir = -1; onPreviousClick() },
                    modifier = Modifier.size(if (compact) 38.dp else 42.dp)
                ) {
                    Icon(Icons.Filled.SkipPrevious, stringResource(R.string.content_desc_previous), modifier = Modifier.size(if (compact) 20.dp else 22.dp))
                }

                Spacer(Modifier.width(2.dp))

                FilledIconButton(
                    onClick = onPlayPauseClick,
                    modifier = Modifier.size(if (compact) 40.dp else 44.dp),
                    colors = IconButtonDefaults.filledIconButtonColors(containerColor = primary)
                ) {
                    Icon(
                        if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        stringResource(R.string.content_desc_play_pause),
                        modifier = Modifier.size(if (compact) 20.dp else 24.dp),
                        tint = MaterialTheme.colorScheme.onPrimary
                    )
                }

                Spacer(Modifier.width(2.dp))

                IconButton(
                    onClick = { lastSkipDir = 1; onNextClick() },
                    modifier = Modifier.size(if (compact) 38.dp else 42.dp)
                ) {
                    Icon(Icons.Filled.SkipNext, stringResource(R.string.content_desc_next), modifier = Modifier.size(if (compact) 20.dp else 22.dp))
                }
            }
            LinearProgressIndicator(
                progress = { animatedProgress },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 20.dp, bottom = 2.dp)
                    .height(2.dp)
                    .clip(CircleShape),
                color = primary.copy(alpha = 0.90f),
                trackColor = Color.White.copy(alpha = 0.10f)
            )
        }
    }
}

/** 统一空状态 */
@Composable
fun EmptyStateView(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier
) {
    val primary = MaterialTheme.colorScheme.primary
    Column(
        modifier = modifier.padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Surface(
            shape = CircleShape,
            color = primary.copy(alpha = 0.12f),
            modifier = Modifier.size(72.dp)
        ) {
            Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                Icon(icon, null, tint = primary, modifier = Modifier.size(36.dp))
            }
        }
        Spacer(Modifier.height(20.dp))
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(6.dp))
        Text(
            subtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center
        )
    }
}

/** 排行榜序号徽章（前三名高亮） */
@Composable
fun RankBadge(rank: Int, modifier: Modifier = Modifier) {
    val (bg, fg) = when (rank) {
        0 -> Color(0xFFFFD54F) to Color(0xFF5D4037)
        1 -> Color(0xFFE0E0E0) to Color(0xFF424242)
        2 -> Color(0xFFFFCC80) to Color(0xFF6D4C41)
        else -> MaterialTheme.colorScheme.surfaceVariant to MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(
        modifier = modifier.size(28.dp),
        shape = RoundedCornerShape(8.dp),
        color = bg.copy(alpha = if (rank < 3) 1f else 0.7f)
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
            Text(
                "${rank + 1}",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = fg
            )
        }
    }
}

/** 常听榜单行 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TopSongRow(
    rank: Int,
    song: Song,
    isCurrentSong: Boolean,
    isPlaying: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val primary = MaterialTheme.colorScheme.primary
    val cardBg by animateColorAsState(
        if (isCurrentSong) primary.copy(alpha = 0.12f)
        else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
        tween(300),
        label = "topSongBg"
    )

    Surface(
        onClick = onClick,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp),
        shape = RoundedCornerShape(16.dp),
        color = cardBg,
        tonalElevation = if (isCurrentSong) 4.dp else 0.dp
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            RankBadge(rank)
            Spacer(Modifier.width(12.dp))
            SongCoverThumb(
                song = song,
                isCurrentSong = isCurrentSong,
                isPlaying = isPlaying,
                modifier = Modifier
                    .size(46.dp)
                    .clip(RoundedCornerShape(12.dp)),
                iconSize = 18.dp
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    song.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = if (isCurrentSong) primary else Color.Unspecified
                )
                val sdf = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.getDefault())
                val dateStr = if (song.lastPlayed > 0) sdf.format(java.util.Date(song.lastPlayed)) else stringResource(R.string.never_played_short)
                Text(
                    "${song.artist} · $dateStr",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = primary.copy(alpha = 0.15f)
            ) {
                Text(
                    stringResource(R.string.play_count_times, song.playCount),
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    style = MaterialTheme.typography.labelMedium,
                    color = primary,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

/** 专辑列表卡片 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AlbumRow(
    albumName: String,
    artistName: String,
    songCount: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    coverSong: Song? = null,
    isSelected: Boolean = false
) {
    val primary = MaterialTheme.colorScheme.primary
    val glass = rememberGlassSurfaceStyle(strong = false)
    Column(modifier = modifier.fillMaxWidth()) {
        Surface(
            onClick = onClick,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 2.dp),
            shape = RoundedCornerShape(14.dp),
            color = if (isSelected) primary.copy(alpha = 0.14f) else Color.Transparent,
            border = if (isSelected) BorderStroke(0.75.dp, primary.copy(alpha = 0.45f)) else null
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (coverSong != null) {
                    SongCoverThumb(
                        song = coverSong,
                        isCurrentSong = false,
                        isPlaying = false,
                        modifier = Modifier
                            .size(50.dp)
                            .clip(RoundedCornerShape(10.dp)),
                        iconSize = 22.dp
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .size(50.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(glass.fill),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Filled.Album,
                            null,
                            tint = primary.copy(alpha = 0.85f),
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        albumName,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = if (isSelected) primary else MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        pluralStringResource(R.plurals.song_count_with_artist_plural, songCount, artistName, songCount),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Icon(Icons.Filled.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f), modifier = Modifier.size(20.dp))
            }
        }
        if (!isSelected) {
            HorizontalDivider(
                modifier = Modifier.padding(start = 86.dp, end = 16.dp),
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.16f)
            )
        }
    }
}

/** 歌手列表卡片 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun rememberStableArtistAvatar(artistName: String): ImageBitmap? {
    val context = LocalContext.current
    var avatarBmp by remember(artistName) {
        mutableStateOf(NeteaseMetadataRepository.peekMemoryArtistAvatar(artistName))
    }
    LaunchedEffect(artistName) {
        if (avatarBmp != null) return@LaunchedEffect
        val loaded = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            NeteaseMetadataRepository.peekMemoryArtistAvatar(artistName)?.let { return@withContext it }
            val cachedFile = NeteaseMetadataRepository.peekCachedArtistAvatar(context, artistName)
            if (cachedFile != null) {
                NeteaseMetadataRepository.decodeAndCacheArtistAvatar(artistName, cachedFile.absolutePath)
            } else {
                val detail = NeteaseMetadataRepository.loadArtistDetail(context, artistName)
                val p = detail?.localAvatarPath.orEmpty()
                if (p.isNotEmpty()) {
                    NeteaseMetadataRepository.decodeAndCacheArtistAvatar(artistName, p)
                } else null
            }
        }
        if (loaded != null) {
            avatarBmp = loaded
        }
    }
    return avatarBmp
}

@Composable
fun ArtistRow(
    artistName: String,
    songCount: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    coverSong: Song? = null,
    isSelected: Boolean = false
) {
    val primary = MaterialTheme.colorScheme.primary
    val glass = rememberGlassSurfaceStyle(strong = false)
    Column(modifier = modifier.fillMaxWidth()) {
        Surface(
            onClick = onClick,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 2.dp),
            shape = RoundedCornerShape(14.dp),
            color = if (isSelected) primary.copy(alpha = 0.14f) else Color.Transparent,
            border = if (isSelected) BorderStroke(0.75.dp, primary.copy(alpha = 0.45f)) else null
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val avatarBmp = rememberStableArtistAvatar(artistName)
                if (avatarBmp != null) {
                    Image(
                        bitmap = avatarBmp,
                        contentDescription = artistName,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(50.dp)
                            .clip(CircleShape)
                    )
                } else if (coverSong != null) {
                    SongCoverThumb(
                        song = coverSong,
                        isCurrentSong = false,
                        isPlaying = false,
                        modifier = Modifier
                            .size(50.dp)
                            .clip(CircleShape),
                        iconSize = 22.dp
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .size(50.dp)
                            .clip(CircleShape)
                            .background(glass.fill),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            artistName.take(1).uppercase(),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = primary
                        )
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        artistName,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = if (isSelected) primary else MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        pluralStringResource(R.plurals.song_count_songs_plural, songCount, songCount),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Icon(Icons.Filled.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f), modifier = Modifier.size(20.dp))
            }
        }
        if (!isSelected) {
            HorizontalDivider(
                modifier = Modifier.padding(start = 86.dp, end = 16.dp),
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.16f)
            )
        }
    }
}

/** 平板/大屏专用的专辑封面网格卡片 */
@Composable
fun AlbumGridCard(
    albumName: String,
    artistName: String,
    songCount: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    coverSong: Song? = null
) {
    val primary = MaterialTheme.colorScheme.primary
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(6.dp)
    ) {
        if (coverSong != null) {
            SongCoverThumb(
                song = coverSong,
                isCurrentSong = false,
                isPlaying = false,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .clip(RoundedCornerShape(14.dp)),
                iconSize = 36.dp
            )
        } else {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color.White.copy(alpha = 0.06f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Filled.Album, null, tint = primary.copy(alpha = 0.85f), modifier = Modifier.size(40.dp))
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            albumName,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(Modifier.height(2.dp))
        Text(
            pluralStringResource(R.plurals.song_count_with_artist_plural, songCount, artistName, songCount),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/** 平板/大屏专用的歌手头像网格卡片 */
@Composable
fun ArtistGridCard(
    artistName: String,
    songCount: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    coverSong: Song? = null
) {
    val primary = MaterialTheme.colorScheme.primary
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        val avatarBmp = rememberStableArtistAvatar(artistName)
        if (avatarBmp != null) {
            Image(
                bitmap = avatarBmp,
                contentDescription = artistName,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxWidth(0.84f)
                    .aspectRatio(1f)
                    .clip(CircleShape)
            )
        } else if (coverSong != null) {
            SongCoverThumb(
                song = coverSong,
                isCurrentSong = false,
                isPlaying = false,
                modifier = Modifier
                    .fillMaxWidth(0.84f)
                    .aspectRatio(1f)
                    .clip(CircleShape),
                iconSize = 36.dp
            )
        } else {
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.84f)
                    .aspectRatio(1f)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.06f)),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    artistName.take(1).uppercase(),
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                    color = primary
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            artistName,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(Modifier.height(2.dp))
        Text(
            pluralStringResource(R.plurals.song_count_songs_plural, songCount, songCount),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/** 歌单列表卡片 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlaylistRow(
    name: String,
    subtitle: String,
    onClick: () -> Unit,
    onRename: (() -> Unit)? = null,
    onDelete: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    coverSong: Song? = null,
    coverSongs: List<Song> = emptyList(),
    isSelected: Boolean = false
) {
    val primary = MaterialTheme.colorScheme.primary
    val resolvedCovers = remember(coverSong, coverSongs) {
        if (coverSongs.isNotEmpty()) coverSongs else listOfNotNull(coverSong)
    }
    var menuExpanded by remember { mutableStateOf(false) }
    Column(modifier = modifier.fillMaxWidth()) {
        Surface(
            onClick = onClick,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 2.dp),
            shape = RoundedCornerShape(14.dp),
            color = if (isSelected) primary.copy(alpha = 0.14f) else Color.Transparent,
            border = if (isSelected) BorderStroke(0.75.dp, primary.copy(alpha = 0.45f)) else null
        ) {
            Row(
                modifier = Modifier.padding(start = 8.dp, end = 4.dp, top = 9.dp, bottom = 9.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                PlaylistMosaicCover(
                    coverSongs = resolvedCovers,
                    size = 50.dp,
                    cornerRadius = 10.dp
                )
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = if (isSelected) primary else MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (onRename != null || onDelete != null) {
                    Box {
                        IconButton(
                            onClick = { menuExpanded = true },
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(
                                Icons.Filled.MoreVert,
                                contentDescription = stringResource(R.string.menu_label),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        val menuGlass = rememberGlassSurfaceStyle(strong = true)
                        DropdownMenu(
                            expanded = menuExpanded,
                            onDismissRequest = { menuExpanded = false },
                            shape = RoundedCornerShape(16.dp),
                            containerColor = menuGlass.fill,
                            border = BorderStroke(0.75.dp, menuGlass.border),
                            shadowElevation = 0.dp,
                            tonalElevation = 0.dp
                        ) {
                            if (onRename != null) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.action_rename_playlist)) },
                                    leadingIcon = { Icon(Icons.Outlined.Edit, null) },
                                    onClick = { menuExpanded = false; onRename() }
                                )
                            }
                            if (onDelete != null) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.action_delete), color = MaterialTheme.colorScheme.error) },
                                    leadingIcon = { Icon(Icons.Outlined.DeleteOutline, null, tint = MaterialTheme.colorScheme.error) },
                                    onClick = { menuExpanded = false; onDelete() }
                                )
                            }
                        }
                    }
                } else {
                    Icon(Icons.Filled.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f), modifier = Modifier.size(20.dp))
                }
            }
        }
        if (!isSelected) {
            HorizontalDivider(
                modifier = Modifier.padding(start = 86.dp, end = 16.dp),
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.16f)
            )
        }
    }
}

/** 听歌统计横幅 */
@Composable
fun ListeningStatsBanner(
    totalPlays: Int,
    uniqueSongs: Int,
    modifier: Modifier = Modifier
) {
    val primary = MaterialTheme.colorScheme.primary
    AuralisGroupCard(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        shape = RoundedCornerShape(18.dp)
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(primary.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Filled.BarChart, null, tint = primary, modifier = Modifier.size(22.dp))
            }
            Spacer(Modifier.width(14.dp))
            Column {
                Text(
                    stringResource(R.string.listening_stats_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    stringResource(R.string.listening_stats_summary, totalPlays, uniqueSongs),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

/** 睡眠定时器提示条 */
@Composable
fun SleepTimerBanner(
    secondsRemaining: Long,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.85f),
        tonalElevation = 2.dp
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Filled.NightsStay, null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onTertiaryContainer)
            Spacer(Modifier.width(10.dp))
            Text(
                stringResource(R.string.pause_in_label, "${secondsRemaining / 60}:${String.format("%02d", secondsRemaining % 60)}"),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onTertiaryContainer,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = onCancel, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)) {
                Text(stringResource(R.string.action_cancel), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

/** 全屏播放器发光主播放键 */
@Composable
fun GlowPlayButton(
    isPlaying: Boolean,
    onClick: () -> Unit,
    size: androidx.compose.ui.unit.Dp = 72.dp,
    iconSize: androidx.compose.ui.unit.Dp = 36.dp
) {
    val vivid = LocalVividBackground.current
    val primary = MaterialTheme.colorScheme.primary
    val fill = if (vivid) androidx.compose.ui.graphics.Color.White.copy(alpha = 0.95f) else primary
    val iconTint = if (vivid) androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.82f) else MaterialTheme.colorScheme.onPrimary
    val glow = if (vivid) androidx.compose.ui.graphics.Color.White else primary
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()

    // 播放态的轻微"呼吸"放大，和按下去那一下的回弹，是两套独立的动画叠在一起
    val playScale by animateFloatAsState(
        targetValue = if (isPlaying) 1.03f else 1f,
        animationSpec = spring(dampingRatio = 0.6f, stiffness = 400f),
        label = "playScale"
    )
    val pressScale by animateFloatAsState(
        targetValue = if (isPressed) 0.92f else 1f,
        animationSpec = com.auralis.app.ui.theme.AuralisMotion.snappy,
        label = "pressScale"
    )
    // 外圈光环：播放时扩大并变亮，暂停时收回，比以前常驻的一圈半透明色块更克制
    val ringScale by animateFloatAsState(if (isPlaying) 1.22f else 1.10f, spring(dampingRatio = 0.7f, stiffness = 260f), label = "ringScale")
    val ringAlpha by animateFloatAsState(if (isPlaying) 0.28f else 0.12f, tween(300), label = "ringAlpha")
    val scale = playScale * pressScale

    Box(
        modifier = Modifier
            .size(size + 16.dp)
            .graphicsLayer { scaleX = scale; scaleY = scale },
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(size)
                .graphicsLayer { scaleX = ringScale; scaleY = ringScale }
                .border(1.5.dp, glow.copy(alpha = ringAlpha), CircleShape)
        )
        Box(
            modifier = Modifier
                .size(size)
                .shadow(com.auralis.app.ui.theme.AuralisElevation.level3, CircleShape, spotColor = glow.copy(alpha = 0.40f))
                .clip(CircleShape)
                .background(fill)
                .clickable(interactionSource = interactionSource, indication = null, onClick = onClick),
            contentAlignment = Alignment.Center
        ) {
            // 播放 / 暂停图标：缩放 + 淡入淡出的形变，不再硬切
            AnimatedContent(
                targetState = isPlaying,
                transitionSpec = {
                    (fadeIn(tween(160)) + scaleIn(initialScale = 0.6f, animationSpec = tween(200))) togetherWith
                        (fadeOut(tween(110)) + scaleOut(targetScale = 0.6f, animationSpec = tween(140)))
                },
                label = "playPauseIcon"
            ) { playing ->
                Icon(
                    if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    stringResource(R.string.content_desc_play_pause),
                    modifier = Modifier.size(iconSize),
                    tint = iconTint
                )
            }
        }
    }
}

/** 旗舰精简二级页顶栏（智能单层挖孔避让 + 无框返回键 + 紧凑杂志级标题） */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsHeroTopBar(
    onBack: () -> Unit,
    title: String = stringResource(R.string.settings_title),
    subtitle: String = stringResource(R.string.settings_subtitle),
    actions: (@Composable RowScope.() -> Unit)? = null
) {
    val density = androidx.compose.ui.platform.LocalDensity.current
    val smartTop = with(density) {
        maxOf(
            WindowInsets.statusBars.getTop(this),
            WindowInsets.displayCutout.getTop(this)
        ).toDp().coerceAtLeast(8.dp)
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = smartTop)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 6.dp, end = 18.dp, top = 4.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AuralisMinimalIconButton(
                onClick = onBack,
                contentDescription = stringResource(R.string.action_back)
            ) {
                Icon(
                    Icons.Filled.ArrowBack,
                    stringResource(R.string.action_back),
                    tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.92f),
                    modifier = Modifier.size(22.dp)
                )
            }
            Spacer(Modifier.width(4.dp))
            Column(modifier = Modifier.weight(1f)) {
                AnimatedContent(
                    targetState = title,
                    transitionSpec = {
                        (fadeIn(tween(200)) + slideInVertically(tween(220)) { it / 5 }) togetherWith
                            (fadeOut(tween(140)) + slideOutVertically(tween(160)) { -it / 5 })
                    },
                    label = "settingsTopBarTitle"
                ) { t ->
                    Text(
                        text = t,
                        style = MaterialTheme.typography.titleLarge,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = MaterialTheme.colorScheme.onBackground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                AnimatedContent(
                    targetState = subtitle,
                    transitionSpec = {
                        (fadeIn(tween(200)) + slideInVertically(tween(220)) { it / 4 }) togetherWith
                            (fadeOut(tween(140)) + slideOutVertically(tween(160)) { -it / 4 })
                    },
                    label = "settingsTopBarSubtitle"
                ) { s ->
                    if (s.isNotBlank()) {
                        Text(
                            text = s,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    } else {
                        Spacer(Modifier.height(0.dp))
                    }
                }
            }
            if (actions != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    content = actions
                )
            }
        }
        HorizontalDivider(thickness = 0.5.dp, color = Color.White.copy(alpha = 0.08f))
    }
}

/** 列表顶部快速操作条：播放全部 + 随机播放 */
@Composable
fun SongsActionHeader(
    songCount: Int,
    onPlayAll: () -> Unit,
    onShuffleAll: () -> Unit,
    modifier: Modifier = Modifier,
    onMultiSelectClick: (() -> Unit)? = null
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AuralisActionButton(
            text = stringResource(R.string.action_play_all),
            style = AuralisButtonStyle.PRIMARY,
            pill = true,
            leadingIcon = { Icon(Icons.Rounded.PlayArrow, null, modifier = Modifier.size(18.dp)) },
            contentPadding = PaddingValues(horizontal = 16.dp),
            modifier = Modifier.height(36.dp),
            onClick = onPlayAll
        )

        AuralisActionButton(
            text = stringResource(R.string.action_shuffle_all),
            style = AuralisButtonStyle.TONAL,
            pill = true,
            leadingIcon = { Icon(Icons.Filled.Shuffle, null, modifier = Modifier.size(15.dp)) },
            contentPadding = PaddingValues(horizontal = 15.dp),
            modifier = Modifier.height(36.dp),
            onClick = onShuffleAll
        )

        Spacer(Modifier.weight(1f))

        if (onMultiSelectClick != null && songCount > 0) {
            TipIconButton(
                description = stringResource(R.string.action_multi_select),
                onClick = onMultiSelectClick,
                modifier = Modifier.size(44.dp)
            ) {
                Icon(
                    Icons.Filled.Checklist,
                    stringResource(R.string.action_multi_select),
                    modifier = Modifier.size(19.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

/** 歌单 / 专辑 / 歌手 / 文件夹 旗舰沉浸式详情页（Apple Music 大封面居中画幅 + 滚动吸顶标题 + 2×2 拼贴支持） */
@Composable
fun CollectionDetailView(
    title: String,
    subtitle: String,
    statsText: String,
    coverSong: Song?,
    songs: List<Song>,
    currentAudioPath: String,
    isPlaying: Boolean,
    allowMarquee: Boolean,
    isArtistAvatar: Boolean = false,
    fallbackIcon: ImageVector = Icons.Filled.Album,
    coverSongs: List<Song> = emptyList(),
    emptyTitle: String? = null,
    emptySubtitle: String? = null,
    sortType: String = "Name",
    isAscending: Boolean = true,
    sortOptions: List<Pair<String, String>> = emptyList(),
    onSortChange: ((type: String, asc: Boolean) -> Unit)? = null,
    headerActions: (@Composable RowScope.() -> Unit)? = null,
    onBack: () -> Unit,
    onPlayAll: () -> Unit,
    onShuffleAll: () -> Unit,
    onSongClick: (Song, Int) -> Unit,
    onPlayNext: (Song) -> Unit,
    onAddToPlaylist: (Song) -> Unit,
    onDelete: (Song) -> Unit,
    onRemoveFromCollection: ((Song) -> Unit)? = null,
    onShareSong: ((Song) -> Unit)? = null,
    onShareToNearby: ((Song) -> Unit)? = null,
    onRequestImportLrc: ((Song) -> Unit)? = null,
    emptyActionLabel: String? = null,
    onEmptyAction: (() -> Unit)? = null,
    showBackButton: Boolean = true,
    selectionMode: Boolean = false,
    selectedPaths: Set<String> = emptySet(),
    onToggleSelect: ((Song) -> Unit)? = null,
    onStartMultiSelect: ((Song) -> Unit)? = null,
    artistMeta: NeteaseArtistMeta? = null,
    onRefreshArtistMeta: (() -> Unit)? = null
) {
    val primary = MaterialTheme.colorScheme.primary
    val glass = rememberGlassSurfaceStyle(strong = false)
    val coverShape = if (isArtistAvatar) CircleShape else RoundedCornerShape(22.dp)
    val detailListState = androidx.compose.foundation.lazy.rememberLazyListState()
    val showCollapsedBarTitle by remember {
        derivedStateOf { detailListState.firstVisibleItemIndex > 0 || detailListState.firstVisibleItemScrollOffset > 220 }
    }
    var lastDetailSortKey by remember(title) { mutableStateOf("${sortType}_${isAscending}") }
    LaunchedEffect(sortType, isAscending) {
        val nextKey = "${sortType}_${isAscending}"
        if (nextKey != lastDetailSortKey) {
            lastDetailSortKey = nextKey
            detailListState.scrollToItem(0)
        }
    }
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val isCompactHeight = maxHeight < 380.dp
        val heroCoverSize = if (isCompactHeight) 112.dp else 176.dp
        Column(modifier = Modifier.fillMaxSize()) {
            // 顶栏仅在滚动越过头图后淡入标题，彻底消除重复显示两次标题的问题
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = if (isCompactHeight) 2.dp else 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (showBackButton) {
                    TipIconButton(description = stringResource(R.string.action_back), onClick = onBack) {
                        Icon(Icons.Filled.ArrowBack, stringResource(R.string.action_back))
                    }
                    Spacer(Modifier.width(4.dp))
                } else {
                    Spacer(Modifier.width(8.dp))
                }
                Box(modifier = Modifier.weight(1f)) {
                    androidx.compose.animation.AnimatedVisibility(
                        visible = showCollapsedBarTitle,
                        enter = fadeIn(tween(180)),
                        exit = fadeOut(tween(140))
                    ) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                headerActions?.invoke(this)
                if (isArtistAvatar && onRefreshArtistMeta != null) {
                    TipIconButton(
                        description = stringResource(R.string.action_refresh),
                        onClick = onRefreshArtistMeta
                    ) {
                        Icon(Icons.Filled.Refresh, stringResource(R.string.action_refresh), modifier = Modifier.size(20.dp))
                    }
                }
                if (onSortChange != null && sortOptions.isNotEmpty()) {
                    SortDropdownButton(
                        sortType = sortType,
                        isAscending = isAscending,
                        sortOptions = sortOptions,
                        onSortChange = onSortChange
                    )
                }
            }

            LazyColumn(
                state = detailListState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(top = 4.dp, bottom = 108.dp)
            ) {
                item(key = "detail_hero", contentType = "detail_hero") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = if (isCompactHeight) 6.dp else 10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        // 大幅居中封面 / 2×2 歌单拼贴（无灰盒子包裹，自带柔和主题光晕阴影）
                        Box(
                            modifier = Modifier
                                .size(heroCoverSize)
                                .shadow(20.dp, coverShape, spotColor = primary.copy(alpha = 0.32f))
                                .clip(coverShape)
                                .border(0.75.dp, Color.White.copy(alpha = 0.20f), coverShape),
                            contentAlignment = Alignment.Center
                        ) {
                            val cachedArtistBmp = remember(title, artistMeta?.localAvatarPath, artistMeta?.fetchedAt) {
                                val p = artistMeta?.localAvatarPath.orEmpty()
                                if (isArtistAvatar && p.isNotEmpty() && java.io.File(p).exists()) {
                                    NeteaseMetadataRepository.peekMemoryArtistAvatar(title)
                                        ?: NeteaseMetadataRepository.decodeAndCacheArtistAvatar(title, p, maxPx = 512)
                                } else null
                            }
                            when {
                                isArtistAvatar && cachedArtistBmp != null -> {
                                    Image(
                                        bitmap = cachedArtistBmp,
                                        contentDescription = title,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                }
                                !isArtistAvatar && coverSongs.size >= 2 -> {
                                    PlaylistMosaicCover(
                                        coverSongs = coverSongs,
                                        size = heroCoverSize,
                                        cornerRadius = 22.dp
                                    )
                                }
                                coverSong != null -> {
                                    SongCoverThumb(
                                        song = coverSong,
                                        isCurrentSong = false,
                                        isPlaying = false,
                                        modifier = Modifier.fillMaxSize(),
                                        iconSize = if (isCompactHeight) 32.dp else 44.dp
                                    )
                                }
                                else -> {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .background(glass.fill),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            if (isArtistAvatar) Icons.Filled.Person else fallbackIcon,
                                            null,
                                            tint = primary,
                                            modifier = Modifier.size(if (isCompactHeight) 36.dp else 52.dp)
                                        )
                                    }
                                }
                            }
                        }

                        Spacer(Modifier.height(if (isCompactHeight) 10.dp else 16.dp))

                        Text(
                            text = title,
                            style = if (isCompactHeight) MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.ExtraBold,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (subtitle.isNotBlank()) {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = subtitle,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = statsText,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = primary.copy(alpha = 0.90f),
                            maxLines = 1
                        )

                        val bioText = artistMeta?.briefDesc.orEmpty()
                        if (isArtistAvatar && bioText.isNotBlank()) {
                            var bioExpanded by remember(title) { mutableStateOf(false) }
                            Spacer(Modifier.height(8.dp))
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .widthIn(max = 520.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(Color.White.copy(alpha = 0.05f))
                                    .clickable { bioExpanded = !bioExpanded }
                                    .animateContentSize()
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text(
                                    text = bioText,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.88f),
                                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                    maxLines = if (bioExpanded) 12 else 2,
                                    overflow = TextOverflow.Ellipsis,
                                    lineHeight = 18.sp
                                )
                                if (bioText.length > 56) {
                                    Spacer(Modifier.height(3.dp))
                                    Text(
                                        text = stringResource(if (bioExpanded) R.string.artist_bio_collapse else R.string.artist_bio_expand),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = primary,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                        }

                        if (songs.isNotEmpty()) {
                            Spacer(Modifier.height(if (isCompactHeight) 12.dp else 16.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth().widthIn(max = 420.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                AuralisActionButton(
                                    text = stringResource(R.string.action_play_all),
                                    style = AuralisButtonStyle.PRIMARY,
                                    pill = true,
                                    leadingIcon = { Icon(Icons.Rounded.PlayArrow, null, modifier = Modifier.size(20.dp)) },
                                    modifier = Modifier.weight(1f).height(44.dp),
                                    onClick = onPlayAll
                                )
                                AuralisActionButton(
                                    text = stringResource(R.string.action_shuffle_all),
                                    style = AuralisButtonStyle.TONAL,
                                    pill = true,
                                    leadingIcon = { Icon(Icons.Filled.Shuffle, null, modifier = Modifier.size(17.dp)) },
                                    modifier = Modifier.weight(1f).height(44.dp),
                                    onClick = onShuffleAll
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 16.dp),
                        thickness = 0.5.dp,
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.18f)
                    )
                    Spacer(Modifier.height(4.dp))
                }

                if (songs.isEmpty()) {
                    item(key = "detail_empty", contentType = "detail_empty") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 24.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                EmptyStateView(
                                    icon = fallbackIcon,
                                    title = emptyTitle ?: stringResource(R.string.empty_playlist_songs_title),
                                    subtitle = emptySubtitle ?: stringResource(R.string.empty_playlist_songs_subtitle)
                                )
                                if (!emptyActionLabel.isNullOrBlank() && onEmptyAction != null) {
                                    Spacer(Modifier.height(14.dp))
                                    Surface(
                                        onClick = onEmptyAction,
                                        shape = CircleShape,
                                        color = primary.copy(alpha = 0.18f),
                                        border = BorderStroke(0.75.dp, primary.copy(alpha = 0.38f))
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Icon(Icons.Filled.PlaylistAdd, null, tint = primary, modifier = Modifier.size(18.dp))
                                            Spacer(Modifier.width(8.dp))
                                            Text(emptyActionLabel, color = primary, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
                                        }
                                    }
                                }
                            }
                        }
                    }
                } else {
                    itemsIndexed(
                        items = songs,
                        key = { _, song -> song.data },
                        contentType = { _, _ -> "song_item" }
                    ) { index, song ->
                        val isCurrent = currentAudioPath == song.data
                        Box(modifier = Modifier.animateItem()) {
                            SongItemUI(
                                song = song,
                                index = index,
                                isCurrentSong = isCurrent,
                                isPlaying = isPlaying,
                                allowMarquee = allowMarquee,
                                onClick = { onSongClick(song, index) },
                                onPlayNext = { onPlayNext(song) },
                                onAddToPlaylist = { onAddToPlaylist(song) },
                                onDelete = { onDelete(song) },
                                onRemoveFromPlaylist = onRemoveFromCollection?.let { cb -> { cb(song) } },
                                onShareSong = onShareSong?.let { cb -> { cb(song) } },
                                onShareToNearby = onShareToNearby?.let { cb -> { cb(song) } },
                                onRequestImportLrc = onRequestImportLrc,
                                selectionMode = selectionMode,
                                isSelected = song.data in selectedPaths,
                                onToggleSelect = onToggleSelect?.let { cb -> { cb(song) } },
                                onStartMultiSelect = onStartMultiSelect?.let { cb -> { cb(song) } }
                            )
                        }
                    }
                }
            }
        }
    }
}

/** 列表右侧快速字母/位置索引滑块（长列表专用） */
@Composable
fun FastIndexScroller(
    songs: List<Song>,
    listState: LazyListState,
    keySelector: (Song) -> String,
    headerCount: Int = 1,
    modifier: Modifier = Modifier
) {
    if (songs.size < 25) return
    val scope = rememberCoroutineScope()

    val sections = remember(songs) {
        val seen = linkedMapOf<Char, Int>()
        songs.forEachIndexed { idx, s ->
            val raw = keySelector(s).trim().firstOrNull()?.uppercaseChar()
            val ch = if (raw != null && raw in 'A'..'Z') raw else '#'
            if (!seen.containsKey(ch)) seen[ch] = idx
        }
        seen.entries.toList()
    }
    if (sections.size < 3) return

    var activeLabel by remember { mutableStateOf<Char?>(null) }
    var trackHeightPx by remember { mutableFloatStateOf(1f) }

    Box(
        modifier = modifier
            .fillMaxHeight()
            .padding(end = 4.dp, top = 28.dp, bottom = 28.dp),
        contentAlignment = Alignment.CenterEnd
    ) {
        AnimatedVisibility(
            visible = activeLabel != null,
            enter = fadeIn(tween(100)) + scaleIn(tween(120), initialScale = 0.8f),
            exit = fadeOut(tween(160)) + scaleOut(tween(140), targetScale = 0.85f),
            modifier = Modifier.padding(end = 36.dp)
        ) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primary,
                shadowElevation = 6.dp,
                modifier = Modifier.size(54.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        text = (activeLabel ?: '#').toString(),
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                }
            }
        }

        val indexScrollerLabel = stringResource(R.string.a11y_index_scroller)
        Column(
            modifier = Modifier
                .width(22.dp)
                .clip(RoundedCornerShape(12.dp))
                .semantics {
                    contentDescription = indexScrollerLabel
                    activeLabel?.let { stateDescription = it.toString() }
                }
                .background(
                    if (activeLabel != null) MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f)
                    else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f)
                )
                .padding(vertical = 6.dp)
                .pointerInput(sections) {
                    trackHeightPx = size.height.toFloat().coerceAtLeast(1f)
                    detectDragGestures(
                        onDragStart = { offset ->
                            val idx = ((offset.y / trackHeightPx) * sections.size)
                                .toInt()
                                .coerceIn(0, sections.lastIndex)
                            val entry = sections[idx]
                            activeLabel = entry.key
                            scope.launch { listState.scrollToItem(entry.value + headerCount) }
                        },
                        onDragEnd = { activeLabel = null },
                        onDragCancel = { activeLabel = null },
                        onDrag = { change, _ ->
                            change.consume()
                            val idx = ((change.position.y / trackHeightPx) * sections.size)
                                .toInt()
                                .coerceIn(0, sections.lastIndex)
                            val entry = sections[idx]
                            if (activeLabel != entry.key) {
                                activeLabel = entry.key
                                scope.launch { listState.scrollToItem(entry.value + headerCount) }
                            }
                        }
                    )
                },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            val step = ((sections.size - 1) / 18f).coerceAtLeast(1f)
            val displayIndices = remember(sections.size) {
                if (sections.size <= 20) sections.indices.toList()
                else (0..18).map { (it * step).toInt().coerceIn(0, sections.lastIndex) }.distinct()
            }
            displayIndices.forEach { i ->
                val ch = sections[i].key
                val isSelected = activeLabel == ch
                Text(
                    text = ch.toString(),
                    fontSize = 9.sp,
                    lineHeight = 10.sp,
                    fontWeight = if (isSelected) FontWeight.ExtraBold else FontWeight.Medium,
                    color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                    modifier = Modifier.clickable {
                        activeLabel = ch
                        scope.launch {
                            listState.scrollToItem(sections[i].value + headerCount)
                        }
                    }
                )
            }
        }
    }
}