package com.auralis.app

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Locale

fun formatTime(ms: Long): String {
    if (ms < 0) return "00:00"
    val ts = ms / 1000
    return String.format(Locale.getDefault(), "%02d:%02d", ts / 60, ts % 60)
}

@Composable
fun AdvancedFluidCover(
    seedString: String,
    modifier: Modifier = Modifier,
    iconSize: Dp = 24.dp,
    customColors: List<Color>? = null
) {
    val seed = remember(seedString) { seedString.hashCode().toLong() }
    val random = remember(seed) { java.util.Random(seed) }
    val colors = customColors ?: remember(seedString) { generateElegantColors(seedString) }

    val offsetX1 = remember(seed) { random.nextFloat() }
    val offsetY1 = remember(seed) { random.nextFloat() }
    val offsetX2 = remember(seed) { random.nextFloat() }
    val offsetY2 = remember(seed) { random.nextFloat() }

    Box(
        modifier = modifier
            .background(colors[0])
            .drawBehind {
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(colors[1].copy(alpha = 0.7f), Color.Transparent),
                        center = Offset(size.width * offsetX1, size.height * offsetY1),
                        radius = size.maxDimension * 0.8f
                    )
                )
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(colors[2].copy(alpha = 0.5f), Color.Transparent),
                        center = Offset(size.width * offsetX2, size.height * offsetY2),
                        radius = size.maxDimension * 0.9f
                    )
                )
            },
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = Icons.Filled.MusicNote,
            contentDescription = null,
            modifier = Modifier.size(iconSize),
            tint = Color.White.copy(alpha = 0.3f)
        )
    }
}

fun generateElegantColors(seedString: String): List<Color> {
    val random = java.util.Random(seedString.hashCode().toLong())
    fun randomElegantColor(isDark: Boolean): Color {
        val h = random.nextFloat() * 360f
        val s = 0.5f + random.nextFloat() * 0.2f
        val l = if (isDark) 0.2f + random.nextFloat() * 0.2f else 0.7f + random.nextFloat() * 0.1f
        return Color.hsl(h, s, l)
    }
    return listOf(randomElegantColor(true), randomElegantColor(false), randomElegantColor(true))
}

@Composable
fun AnimatedEqIcon(isPlaying: Boolean, modifier: Modifier = Modifier, tint: Color = LocalContentColor.current) {
    val h1 = remember { Animatable(0.3f) }
    val h2 = remember { Animatable(0.4f) }
    val h3 = remember { Animatable(0.3f) }

    LaunchedEffect(isPlaying) {
        if (isPlaying) {
            launch { while (isActive) { h1.animateTo(1f, tween(400, easing = LinearEasing)); h1.animateTo(0.3f, tween(400, easing = LinearEasing)) } }
            launch { while (isActive) { h2.animateTo(1f, tween(300, easing = LinearEasing)); h2.animateTo(0.4f, tween(300, easing = LinearEasing)) } }
            launch { while (isActive) { h3.animateTo(1f, tween(500, easing = LinearEasing)); h3.animateTo(0.3f, tween(500, easing = LinearEasing)) } }
        } else {
            launch { h1.animateTo(0.2f, tween(300)) }
            launch { h2.animateTo(0.2f, tween(300)) }
            launch { h3.animateTo(0.2f, tween(300)) }
        }
    }

    Row(modifier = modifier.height(16.dp), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        Box(modifier = Modifier.width(3.dp).fillMaxHeight(h1.value).background(tint, RoundedCornerShape(topStart = 2.dp, topEnd = 2.dp)))
        Box(modifier = Modifier.width(3.dp).fillMaxHeight(h2.value).background(tint, RoundedCornerShape(topStart = 2.dp, topEnd = 2.dp)))
        Box(modifier = Modifier.width(3.dp).fillMaxHeight(h3.value).background(tint, RoundedCornerShape(topStart = 2.dp, topEnd = 2.dp)))
    }
}

@Composable
fun LyricCandidateRow(
    candidate: LyricCandidate,
    isApplying: Boolean,
    onSelect: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = !isApplying, onClick = onSelect),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f))
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = candidate.title,
                        style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    Spacer(Modifier.width(8.dp))
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(MaterialTheme.colorScheme.secondaryContainer)
                            .padding(horizontal = 4.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = candidate.platform,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "${candidate.artist} - ${candidate.album}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (candidate.durationSec > 0) {
                    Spacer(Modifier.height(2.dp))
                    val mins = candidate.durationSec / 60
                    val secs = candidate.durationSec % 60
                    Text(
                        text = stringResource(R.string.duration_label, mins, String.format(Locale.getDefault(), "%02d", secs)),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f)
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            if (isApplying) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
            } else {
                Icon(
                    imageVector = Icons.Filled.Check,
                    contentDescription = stringResource(R.string.action_select_and_apply),
                    tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.8f)
                )
            }
        }
    }
}

@Composable
fun FullscreenSpectrogramViewer(
    result: SpectrogramGenerator.Result,
    title: String,
    onDismiss: () -> Unit
) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offsetX by remember { mutableFloatStateOf(0f) }
    var offsetY by remember { mutableFloatStateOf(0f) }

    val specDurationSec = if (result.isFullTrack) {
        if (result.durationUs > 0) (result.durationUs / 1_000_000L).toInt() else 240
    } else 20

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFF07070F))
                .systemBarsPadding()
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onDismiss) {
                        Icon(imageVector = Icons.Default.Close, contentDescription = stringResource(R.string.action_close), tint = Color.White)
                    }
                    Spacer(Modifier.width(6.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val axisNyquistKhz = result.sampleRate / 2000.0f
                        val modeTag = if (result.isFullTrack) stringResource(R.string.spectrogram_full_mode_badge) else stringResource(R.string.spectrogram_quick_mode_badge)
                        val durLabel = if (result.isFullTrack) {
                            String.format(Locale.US, " · %02d:%02d", specDurationSec / 60, specDurationSec % 60)
                        } else " · 0s-20s"
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(top = 2.dp)) {
                            Surface(shape = RoundedCornerShape(4.dp), color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.85f)) {
                                Text(
                                    text = modeTag,
                                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, fontWeight = FontWeight.SemiBold),
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "Cutoff: ~${String.format(Locale.US, "%.1f", result.cutoffHz / 1000.0f)} kHz · Nyquist: ${String.format(Locale.US, "%.1f", axisNyquistKhz)} kHz$durLabel",
                                style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                                color = Color.White.copy(alpha = 0.75f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    if (scale > 1.05f || offsetX < -20f) {
                        TextButton(onClick = { scale = 1f; offsetX = 0f; offsetY = 0f }) {
                            Text("1x", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                        }
                    }
                }

                BoxWithConstraints(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0xFF030308))
                ) {
                    val density = LocalDensity.current
                    val containerWidthPx = with(density) { maxWidth.toPx() }
                    val containerHeightPx = with(density) { maxHeight.toPx() }
                    val baseTrackWidth = if (result.isFullTrack) maxOf(maxWidth, (specDurationSec * 5.0f).dp) else maxWidth
                    val baseTrackWidthPx = with(density) { baseTrackWidth.toPx() }
                    val timeAxisHeightDp = 28.dp
                    val timeAxisHeightPx = with(density) { timeAxisHeightDp.toPx() }
                    val specHeightPx = (containerHeightPx - timeAxisHeightPx).coerceAtLeast(100f)

                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clipToBounds()
                            .pointerInput(baseTrackWidthPx, containerWidthPx) {
                                detectTapGestures(onDoubleTap = { tapOffset ->
                                    if (scale > 1.2f) {
                                        scale = 1f
                                        offsetX = offsetX.coerceIn((containerWidthPx - baseTrackWidthPx).coerceAtMost(0f), 0f)
                                        offsetY = 0f
                                    } else {
                                        val targetScale = 2.5f
                                        scale = targetScale
                                        val minX = (containerWidthPx - baseTrackWidthPx * targetScale).coerceAtMost(0f)
                                        offsetX = ((offsetX - tapOffset.x) * targetScale + tapOffset.x).coerceIn(minX, 0f)
                                    }
                                })
                            }
                            .pointerInput(baseTrackWidthPx, containerWidthPx) {
                                detectTransformGestures { centroid, pan, zoom, _ ->
                                    val newScale = (scale * zoom).coerceIn(1f, 6f)
                                    val oldScale = scale
                                    scale = newScale
                                    val minX = (containerWidthPx - baseTrackWidthPx * newScale).coerceAtMost(0f)
                                    offsetX = if (oldScale != newScale) {
                                        ((offsetX - centroid.x) * (newScale / oldScale) + centroid.x + pan.x).coerceIn(minX, 0f)
                                    } else (offsetX + pan.x).coerceIn(minX, 0f)
                                    val maxY = if (newScale > 1f) (specHeightPx * (newScale - 1f)) / 2f else 0f
                                    offsetY = if (newScale > 1f) (offsetY + pan.y).coerceIn(-maxY, maxY) else 0f
                                }
                            }
                    ) {
                        Box(
                            modifier = Modifier
                                .width(baseTrackWidth)
                                .fillMaxHeight()
                                .graphicsLayer {
                                    scaleX = scale; scaleY = scale
                                    translationX = offsetX; translationY = offsetY
                                }
                        ) {
                            Column(modifier = Modifier.fillMaxSize()) {
                                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                                    Image(
                                        bitmap = result.bitmap.asImageBitmap(),
                                        contentDescription = "Spek Spectrogram",
                                        modifier = Modifier.fillMaxSize(),
                                        contentScale = ContentScale.FillBounds
                                    )
                                    Canvas(modifier = Modifier.fillMaxSize()) {
                                        val nyquistHz = result.sampleRate / 2f
                                        val w = size.width; val h = size.height
                                        for (step in 1..4) {
                                            val y = h * (1f - step / 5f)
                                            drawLine(Color.White.copy(alpha = 0.15f), Offset(0f, y), Offset(w, y), 1f)
                                        }
                                        if (result.cutoffHz >= 1000 && result.cutoffHz <= nyquistHz.toInt()) {
                                            val cutoffY = h * (1f - (result.cutoffHz / nyquistHz).coerceIn(0f, 1f))
                                            drawLine(
                                                color = Color(0xFFFFB74D).copy(alpha = 0.85f),
                                                start = Offset(0f, cutoffY),
                                                end = Offset(w, cutoffY),
                                                strokeWidth = 2.5f,
                                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(16f, 10f), 0f)
                                            )
                                        }
                                        val intervalSec = if (result.isFullTrack) when {
                                            specDurationSec <= 60 -> 10; specDurationSec <= 180 -> 20
                                            specDurationSec <= 360 -> 30; specDurationSec <= 720 -> 60
                                            else -> 120
                                        } else 5
                                        var t = intervalSec
                                        while (t < specDurationSec) {
                                            val x = w * (t.toFloat() / specDurationSec)
                                            drawLine(
                                                color = Color.White.copy(alpha = 0.12f),
                                                start = Offset(x, 0f),
                                                end = Offset(x, h),
                                                strokeWidth = 1f,
                                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 8f), 0f)
                                            )
                                            t += intervalSec
                                        }
                                    }
                                }
                                TimeAxisBar(
                                    durationSec = specDurationSec,
                                    isFullTrack = result.isFullTrack,
                                    modifier = Modifier.fillMaxWidth().height(timeAxisHeightDp).background(Color(0xFF0A0A16))
                                )
                            }
                        }

                        val axisNyquistKhz = result.sampleRate / 2000.0f
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopStart)
                                .width(56.dp)
                                .height(with(density) { specHeightPx.toDp() })
                                .background(Brush.horizontalGradient(listOf(Color(0xFF030308).copy(alpha = 0.85f), Color.Transparent)))
                                .padding(start = 6.dp, top = 4.dp, bottom = 4.dp)
                        ) {
                            Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
                                for (step in 4 downTo 0) {
                                    Text(
                                        text = "${String.format(Locale.US, "%.1f", axisNyquistKhz * step / 4f)}k",
                                        color = Color.White.copy(alpha = 0.75f),
                                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, fontWeight = FontWeight.Medium)
                                    )
                                }
                            }
                            if (result.cutoffHz >= 1000 && result.cutoffHz <= result.sampleRate / 2) {
                                val cutoffYFraction = 1f - (result.cutoffHz / (result.sampleRate / 2f)).coerceIn(0f, 1f)
                                Surface(
                                    shape = RoundedCornerShape(4.dp),
                                    color = Color(0xFFEF6C00).copy(alpha = 0.9f),
                                    modifier = Modifier.align(Alignment.TopStart).padding(top = with(density) { ((specHeightPx - 20f) * cutoffYFraction).toDp() })
                                ) {
                                    Text(
                                        text = "${String.format(Locale.US, "%.1f", result.cutoffHz / 1000f)}k",
                                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp, fontWeight = FontWeight.Bold),
                                        color = Color.White,
                                        modifier = Modifier.padding(horizontal = 3.dp, vertical = 1.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                    val badgeColor = when (result.level) {
                        0 -> Color(0xFF4CAF50); 1 -> Color(0xFFFFA726); else -> Color(0xFFEF5350)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(if (result.level == 0) Icons.Default.CheckCircle else Icons.Default.Warning, null, tint = badgeColor, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(result.verdict, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold), color = badgeColor)
                    }
                    Spacer(Modifier.height(3.dp))
                    Text(result.verdictDetails, style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.8f))
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = stringResource(R.string.spectrogram_viewer_gesture_hint),
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.45f),
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    }
}

data class SongDetailsInfo(
    val title: String,
    val artist: String,
    val album: String,
    val genre: String,
    val year: String,
    val durationMs: Long,
    val qualityLabel: String,
    val extName: String,
    val sampleRateKhz: String,
    val bitDepth: Int,
    val channels: Int,
    val channelLabel: String,
    val bitrateKbps: Long,
    val gain: String,
    val sizeStr: String,
    val playCount: Int,
    val lastPlayedStr: String,
    val lastModifiedStr: String,
    val path: String
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun KeepScreenOnToggle(isOn: Boolean, onToggle: () -> Unit) {
    val baseColor = controlColors().content
    val color = if (isOn) baseColor else baseColor.copy(alpha = 0.42f)
    val keepScreenLabel = stringResource(R.string.keep_screen_on)
    TooltipBox(
        positionProvider = TooltipDefaults.rememberPlainTooltipPositionProvider(),
        tooltip = { PlainTooltip { Text(keepScreenLabel) } },
        state = rememberTooltipState()
    ) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .toggleSemantics(keepScreenLabel, isOn)
                .clickable(onClick = onToggle),
            contentAlignment = Alignment.Center
        ) {
            Canvas(modifier = Modifier.size(14.dp)) {
                drawCircle(color = color, style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.5.dp.toPx()))
                if (isOn) drawCircle(color = color, radius = size.width / 3.5f)
            }
        }
    }
}

@Composable
internal fun DetailSectionCard(
    icon: ImageVector,
    title: String,
    badge: String? = null,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.38f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
        modifier = modifier
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(imageVector = icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(text = title, style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold), color = MaterialTheme.colorScheme.onSurface)
                }
                if (!badge.isNullOrBlank()) {
                    Surface(shape = RoundedCornerShape(6.dp), color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)) {
                        Text(
                            text = badge,
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
            }
            Spacer(Modifier.height(5.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f))
            Spacer(Modifier.height(4.dp))
            content()
        }
    }
}

@Composable
internal fun DetailRow(label: String, value: String, isMono: Boolean = false) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 1.5.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text = label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium, fontFamily = if (isMono) FontFamily.Monospace else FontFamily.Default),
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.End,
            modifier = Modifier.padding(start = 12.dp)
        )
    }
}

@Composable
fun TimeAxisBar(
    durationSec: Int,
    isFullTrack: Boolean,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current
    Canvas(modifier = modifier) {
        val w = size.width; val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas
        drawLine(Color.White.copy(alpha = 0.25f), Offset(0f, 0f), Offset(w, 0f), 1f)

        val paint = android.graphics.Paint().apply {
            color = android.graphics.Color.argb(180, 255, 255, 255)
            textSize = with(density) { 10.sp.toPx() }
            isAntiAlias = true
        }
        val tickPaint = android.graphics.Paint().apply {
            color = android.graphics.Color.argb(120, 255, 255, 255)
            strokeWidth = with(density) { 1.dp.toPx() }
            isAntiAlias = true
        }
        val totalDuration = if (durationSec > 0) durationSec else if (isFullTrack) 240 else 20
        val intervalSec = if (isFullTrack) when {
            totalDuration <= 60 -> 10; totalDuration <= 180 -> 20
            totalDuration <= 360 -> 30; totalDuration <= 720 -> 60
            else -> 120
        } else 5

        val endText = if (isFullTrack) String.format(Locale.US, "%02d:%02d", totalDuration / 60, totalDuration % 60) else "${totalDuration}s"
        val endTextWidth = paint.measureText(endText)
        val edgePadding = with(density) { 4.dp.toPx() }
        val endTextRight = w - edgePadding
        val endTextLeft = endTextRight - endTextWidth
        val minCollisionMargin = with(density) { 8.dp.toPx() }
        var lastDrawnTextRight = -1000f
        var t = 0
        while (t < totalDuration) {
            val x = w * (t.toFloat() / totalDuration).coerceIn(0f, 1f)
            drawContext.canvas.nativeCanvas.drawLine(x, 0f, x, with(density) { 5.dp.toPx() }, tickPaint)
            val text = if (isFullTrack) String.format(Locale.US, "%02d:%02d", t / 60, t % 60) else "${t}s"
            val textWidth = paint.measureText(text)
            val textLeft: Float; val textX: Float; val textRight: Float
            if (t == 0 || x < textWidth / 2f + edgePadding) {
                paint.textAlign = android.graphics.Paint.Align.LEFT
                textX = edgePadding; textLeft = edgePadding; textRight = edgePadding + textWidth
            } else {
                paint.textAlign = android.graphics.Paint.Align.CENTER
                textX = x; textLeft = x - textWidth / 2f; textRight = x + textWidth / 2f
            }
            if (textLeft >= lastDrawnTextRight + minCollisionMargin && textRight <= endTextLeft - minCollisionMargin) {
                drawContext.canvas.nativeCanvas.drawText(text, textX, h - with(density) { 4.dp.toPx() }, paint)
                lastDrawnTextRight = textRight
            }
            t += intervalSec
        }
        drawContext.canvas.nativeCanvas.drawLine(w, 0f, w, with(density) { 5.dp.toPx() }, tickPaint)
        paint.textAlign = android.graphics.Paint.Align.RIGHT
        drawContext.canvas.nativeCanvas.drawText(endText, endTextRight, h - with(density) { 4.dp.toPx() }, paint)
    }
}

internal fun Modifier.tapOnlyWithoutDrag(
    enabled: Boolean,
    onTap: () -> Unit
): Modifier = if (!enabled) this else composed {
    val currentOnTap by rememberUpdatedState(onTap)
    pointerInput(enabled) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val slop = viewConfiguration.touchSlop
            var movedTooMuch = false
            var upChange: PointerInputChange? = null
            while (true) {
                val event = awaitPointerEvent()
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                if (change.isConsumed || (change.position - down.position).getDistance() > slop) {
                    movedTooMuch = true
                    break
                }
                if (!change.pressed) {
                    upChange = change
                    break
                }
            }
            if (!movedTooMuch && upChange != null && !upChange.isConsumed) {
                upChange.consume()
                currentOnTap()
            }
        }
    }
}

internal fun computeLyricDistance(blurMode: String, index: Int, currentLyricIndex: Int): Int {
    if (currentLyricIndex < 0) return 0
    val raw = kotlin.math.abs(index - currentLyricIndex)
    return when (blurMode) {
        "off" -> raw
        "focus" -> raw
        else -> if (index == currentLyricIndex || index == currentLyricIndex + 1) 0
        else (raw - if (index > currentLyricIndex) 1 else 0).coerceAtLeast(1)
    }
}
