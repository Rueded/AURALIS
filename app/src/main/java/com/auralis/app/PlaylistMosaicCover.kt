package com.auralis.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.QueueMusic
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * 歌单 2×2 四宫格拼图封面：有 ≥4 张不同封面时自动拼图，不足则回落为单图或渐变图标。
 */
@Composable
fun PlaylistMosaicCover(
    coverSongs: List<Song>,
    modifier: Modifier = Modifier,
    size: Dp = 52.dp,
    cornerRadius: Dp = 14.dp
) {
    val primary = MaterialTheme.colorScheme.primary
    val distinctCovers = coverSongs.distinctBy { it.album.ifBlank { it.data } }.take(4)

    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(cornerRadius))
    ) {
        when {
            distinctCovers.size >= 4 -> {
                Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Row(modifier = Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(1.dp)) {
                        SongCoverThumb(
                            song = distinctCovers[0], isCurrentSong = false, isPlaying = false,
                            modifier = Modifier.weight(1f).fillMaxHeight(), iconSize = 10.dp
                        )
                        SongCoverThumb(
                            song = distinctCovers[1], isCurrentSong = false, isPlaying = false,
                            modifier = Modifier.weight(1f).fillMaxHeight(), iconSize = 10.dp
                        )
                    }
                    Row(modifier = Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(1.dp)) {
                        SongCoverThumb(
                            song = distinctCovers[2], isCurrentSong = false, isPlaying = false,
                            modifier = Modifier.weight(1f).fillMaxHeight(), iconSize = 10.dp
                        )
                        SongCoverThumb(
                            song = distinctCovers[3], isCurrentSong = false, isPlaying = false,
                            modifier = Modifier.weight(1f).fillMaxHeight(), iconSize = 10.dp
                        )
                    }
                }
            }
            distinctCovers.isNotEmpty() -> {
                SongCoverThumb(
                    song = distinctCovers.first(),
                    isCurrentSong = false,
                    isPlaying = false,
                    modifier = Modifier.fillMaxSize(),
                    iconSize = 22.dp
                )
            }
            else -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.linearGradient(
                                listOf(primary.copy(0.35f), MaterialTheme.colorScheme.tertiary.copy(0.25f))
                            )
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Filled.QueueMusic,
                        null,
                        tint = primary,
                        modifier = Modifier.size(26.dp)
                    )
                }
            }
        }
    }
}
