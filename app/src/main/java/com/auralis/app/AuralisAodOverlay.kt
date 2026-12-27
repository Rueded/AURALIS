package com.auralis.app

import androidx.compose.animation.core.animateIntOffsetAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Pure-black OLED Always-On Display (AOD) & Nightstand player screen with periodic pixel-shift
 * burn-in protection, live clock, cover thumbnail, synced lyric ticker, and playback controls.
 */
@Composable
fun AuralisAodOverlay(
    title: String,
    artist: String,
    isPlaying: Boolean,
    currentPosMs: Long,
    onPlayPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
    durationMs: Long = 0L
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val coverBmp by PlayerStateHolder.coverBitmap.collectAsState()
    val lrcLines by PlayerStateHolder.lrcLines.collectAsState()
    val currentPath by PlayerStateHolder.currentPathState.collectAsState()
    val palette by PlayerStateHolder.albumPalette.collectAsState()
    val accent = (palette?.primary ?: Color(0xFF90CAF9)).ensureReadableOnDark()
    val prefs = remember { context.getSharedPreferences("MusicSyncPrefs", android.content.Context.MODE_PRIVATE) }
    val lyricOffsetMs = remember(currentPath) {
        if (currentPath.isBlank()) 0L else prefs.getLong("lyric_offset_${currentPath.hashCode()}", 0L)
    }

    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var shiftStep by remember { mutableIntStateOf(0) }
    var batteryPct by remember { mutableIntStateOf(-1) }
    // Decoupled clock ticker: aligned cleanly to minute boundaries so the clock never lags up to 45s
    LaunchedEffect(Unit) {
        while (true) {
            val now = System.currentTimeMillis()
            nowMs = now
            batteryPct = runCatching {
                val bm = context.getSystemService(android.content.Context.BATTERY_SERVICE) as? android.os.BatteryManager
                bm?.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
            }.getOrDefault(-1)
            val msUntilNextMinute = (60_000L - (now % 60_000L)).coerceIn(1_000L, 60_000L)
            delay(msUntilNextMinute)
        }
    }
    // Separate OLED pixel-shift burn-in protection cadence (45s)
    LaunchedEffect(Unit) {
        while (true) {
            delay(45_000L)
            shiftStep = (shiftStep + 1) % 8
        }
    }

    // Subtle OLED pixel-shift offset cycling slowly around a small diamond pattern
    val driftOffsets = remember {
        listOf(
            IntOffset(0, 0), IntOffset(8, -6), IntOffset(12, 4), IntOffset(4, 10),
            IntOffset(-8, 6), IntOffset(-12, -4), IntOffset(-4, -10), IntOffset(6, 0)
        )
    }
    val drift by animateIntOffsetAsState(
        targetValue = driftOffsets[shiftStep],
        animationSpec = tween(1800),
        label = "aodBurnInDrift"
    )

    val timeStr = remember(nowMs) { SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(nowMs)) }
    val dateStr = remember(nowMs) { SimpleDateFormat("EEE, MMM d", Locale.getDefault()).format(Date(nowMs)) }
    val adjustedLyricPos = (currentPosMs + lyricOffsetMs).coerceAtLeast(0L)
    val activeLyric = remember(lrcLines, adjustedLyricPos) {
        if (lrcLines.isEmpty()) ""
        else lrcLines.lastOrNull { it.timeMs <= adjustedLyricPos }?.text?.trim().orEmpty()
    }
    val progressFrac = if (durationMs > 0L) (currentPosMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f
    val metaDateText = if (batteryPct in 0..100) "$dateStr · $batteryPct%" else dateStr

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
            .pointerInput(Unit) {
                detectTapGestures(onDoubleTap = { onExit() })
            }
            .systemBarsPadding(),
        contentAlignment = Alignment.Center
    ) {
        val isLandscape = maxWidth > maxHeight
        val isLargeLandscape = isLandscape && maxHeight >= 520.dp
        val isUltraShort = maxHeight < 340.dp

        @Composable
        fun CoverTile(coverSizeDp: Int) {
            Box(
                modifier = Modifier
                    .size(coverSizeDp.dp)
                    .clip(RoundedCornerShape((coverSizeDp * 0.24f).dp))
                    .background(Color(0xFF121212))
                    .border(1.dp, accent.copy(alpha = 0.35f), RoundedCornerShape((coverSizeDp * 0.24f).dp)),
                contentAlignment = Alignment.Center
            ) {
                val bmp = coverBmp
                if (bmp != null) {
                    Image(
                        bitmap = bmp,
                        contentDescription = title,
                        contentScale = ContentScale.Crop,
                        alpha = 0.82f,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.MusicNote,
                        contentDescription = null,
                        tint = accent.copy(alpha = 0.7f),
                        modifier = Modifier.size((coverSizeDp * 0.38f).dp)
                    )
                }
            }
        }

        @Composable
        fun ControlsRow() {
            Row(
                horizontalArrangement = Arrangement.spacedBy(20.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onPrevious) {
                    Icon(Icons.Rounded.SkipPrevious, stringResource(R.string.content_desc_previous), tint = Color.White.copy(alpha = 0.72f))
                }
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .border(1.dp, accent.copy(alpha = 0.45f), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    IconButton(onClick = onPlayPause) {
                        Icon(
                            if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            stringResource(R.string.content_desc_play_pause),
                            tint = Color.White.copy(alpha = 0.92f)
                        )
                    }
                }
                IconButton(onClick = onNext) {
                    Icon(Icons.Rounded.SkipNext, stringResource(R.string.content_desc_next), tint = Color.White.copy(alpha = 0.72f))
                }
            }
        }

        @Composable
        fun TrackAndLyricsBlock(compact: Boolean) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = title.ifBlank { stringResource(R.string.app_name) },
                    color = Color.White.copy(alpha = 0.88f),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center
                )
                if (artist.isNotBlank()) {
                    Text(
                        text = artist,
                        color = Color.White.copy(alpha = 0.55f),
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center
                    )
                }
            }
            if (activeLyric.isNotBlank()) {
                Text(
                    text = activeLyric,
                    color = accent.copy(alpha = 0.90f),
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = if (compact) 1 else 2,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 12.dp)
                )
            }
        }

        if (isLandscape) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = if (isLargeLandscape) 920.dp else 700.dp)
                    .padding(horizontal = if (isLargeLandscape) 40.dp else 24.dp, vertical = 12.dp)
                    .offset { drift },
                horizontalArrangement = Arrangement.spacedBy(if (isLargeLandscape) 44.dp else 28.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    modifier = Modifier.weight(0.44f),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(if (isLargeLandscape) 10.dp else 6.dp)
                ) {
                    Text(
                        text = timeStr,
                        color = Color.White.copy(alpha = 0.88f),
                        fontSize = when {
                            isLargeLandscape -> 72.sp
                            isUltraShort -> 42.sp
                            else -> 52.sp
                        },
                        fontWeight = FontWeight.Light,
                        letterSpacing = (-1).sp
                    )
                    Text(
                        text = metaDateText,
                        color = Color.White.copy(alpha = 0.50f),
                        style = if (isLargeLandscape) MaterialTheme.typography.titleSmall else MaterialTheme.typography.labelLarge
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = stringResource(R.string.aod_double_tap_exit),
                        color = Color.White.copy(alpha = 0.34f),
                        style = MaterialTheme.typography.labelSmall,
                        textAlign = TextAlign.Center
                    )
                }
                Column(
                    modifier = Modifier.weight(0.56f),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(
                        when {
                            isLargeLandscape -> 14.dp
                            isUltraShort -> 6.dp
                            else -> 10.dp
                        }
                    )
                ) {
                    CoverTile(
                        coverSizeDp = when {
                            isLargeLandscape -> 132
                            isUltraShort -> 58
                            else -> 74
                        }
                    )
                    TrackAndLyricsBlock(compact = isUltraShort)
                    if (durationMs > 0L) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(0.72f)
                                .height(2.dp)
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.14f))
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(progressFrac)
                                    .height(2.dp)
                                    .clip(CircleShape)
                                    .background(accent.copy(alpha = 0.72f))
                            )
                        }
                    }
                    ControlsRow()
                }
            }
        } else {
            Column(
                modifier = Modifier
                    .padding(horizontal = 28.dp, vertical = 24.dp)
                    .offset { drift },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Text(
                    text = timeStr,
                    color = Color.White.copy(alpha = 0.88f),
                    fontSize = 60.sp,
                    fontWeight = FontWeight.Light,
                    letterSpacing = (-1).sp
                )
                Text(
                    text = metaDateText,
                    color = Color.White.copy(alpha = 0.50f),
                    style = MaterialTheme.typography.labelLarge
                )
                Spacer(Modifier.height(10.dp))
                CoverTile(coverSizeDp = 92)
                TrackAndLyricsBlock(compact = false)
                if (durationMs > 0L) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.68f)
                            .height(2.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.14f))
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(progressFrac)
                                .height(2.dp)
                                .clip(CircleShape)
                                .background(accent.copy(alpha = 0.72f))
                        )
                    }
                }
                ControlsRow()
                Spacer(Modifier.height(6.dp))
                Text(
                    text = stringResource(R.string.aod_double_tap_exit),
                    color = Color.White.copy(alpha = 0.34f),
                    style = MaterialTheme.typography.labelSmall
                )
            }
        }
    }
}
