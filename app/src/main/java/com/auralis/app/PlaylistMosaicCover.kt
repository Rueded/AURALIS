package com.auralis.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.QueueMusic
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * 旗舰级歌单封面拼贴组件：
 *  - ≥ 4 张不同专辑封面：精致 2×2 四宫格无缝拼贴；
 *  - 2–3 张不同封面：左右对称双幅画廊拼接；
 *  - 1 张封面：单幅高清呈现；
 *  - 0 张封面：深空主题微光底板 + 居中音符图标（零 M3 默粉泄漏）。
 * 传入 [size] == Dp.Unspecified 时自动填满外部容器（供 Editorial 海报大卡使用）。
 */
@Composable
fun PlaylistMosaicCover(
    coverSongs: List<Song>,
    modifier: Modifier = Modifier,
    size: Dp = 52.dp,
    cornerRadius: Dp = 14.dp
) {
    val primary = MaterialTheme.colorScheme.primary
    val distinctCovers = remember(coverSongs) {
        coverSongs.distinctBy { it.album.ifBlank { it.data } }.take(4)
    }

    val sizedModifier = if (size != Dp.Unspecified) {
        modifier.size(size)
    } else {
        modifier
    }

    Box(
        modifier = sizedModifier.clip(RoundedCornerShape(cornerRadius))
    ) {
        when {
            distinctCovers.size >= 4 -> {
                Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Row(modifier = Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(1.dp)) {
                        SongCoverThumb(
                            song = distinctCovers[0], isCurrentSong = false, isPlaying = false,
                            modifier = Modifier.weight(1f).fillMaxHeight(), iconSize = 12.dp
                        )
                        SongCoverThumb(
                            song = distinctCovers[1], isCurrentSong = false, isPlaying = false,
                            modifier = Modifier.weight(1f).fillMaxHeight(), iconSize = 12.dp
                        )
                    }
                    Row(modifier = Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(1.dp)) {
                        SongCoverThumb(
                            song = distinctCovers[2], isCurrentSong = false, isPlaying = false,
                            modifier = Modifier.weight(1f).fillMaxHeight(), iconSize = 12.dp
                        )
                        SongCoverThumb(
                            song = distinctCovers[3], isCurrentSong = false, isPlaying = false,
                            modifier = Modifier.weight(1f).fillMaxHeight(), iconSize = 12.dp
                        )
                    }
                }
            }
            distinctCovers.size >= 2 -> {
                Row(modifier = Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(1.dp)) {
                    SongCoverThumb(
                        song = distinctCovers[0], isCurrentSong = false, isPlaying = false,
                        modifier = Modifier.weight(1f).fillMaxHeight(), iconSize = 16.dp
                    )
                    SongCoverThumb(
                        song = distinctCovers[1], isCurrentSong = false, isPlaying = false,
                        modifier = Modifier.weight(1f).fillMaxHeight(), iconSize = 16.dp
                    )
                }
            }
            distinctCovers.isNotEmpty() -> {
                SongCoverThumb(
                    song = distinctCovers.first(),
                    isCurrentSong = false,
                    isPlaying = false,
                    modifier = Modifier.fillMaxSize(),
                    iconSize = 24.dp
                )
            }
            else -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.linearGradient(
                                listOf(
                                    primary.copy(alpha = 0.28f),
                                    Color(0xFF10141E)
                                )
                            )
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Filled.QueueMusic,
                        null,
                        tint = primary.copy(alpha = 0.90f),
                        modifier = Modifier.size(28.dp)
                    )
                }
            }
        }
    }
}
