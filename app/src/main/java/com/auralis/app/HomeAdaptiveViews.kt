package com.auralis.app

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 宽屏/横屏左侧完整通高导航栏（Apple Music / 桌面播放器风格）：
 * 融合背景色调 + 品牌与曲库概览 + 完整单行菜单标签（不截断）+ 左侧微亮指示条。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun HomeNavigationRail(
    tabs: List<String>,
    selectedIndex: Int,
    onTabSelected: (Int) -> Unit,
    onTabDoubleTap: ((Int) -> Unit)? = null,
    totalSongs: Int = 0,
    onDeviceClick: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val icons = listOf<Pair<ImageVector, ImageVector>>(
        Icons.Filled.MusicNote to Icons.Outlined.MusicNote,
        Icons.Filled.Favorite to Icons.Outlined.FavoriteBorder,
        Icons.Filled.History to Icons.Outlined.History,
        Icons.Filled.Album to Icons.Outlined.Album,
        Icons.Filled.Person to Icons.Outlined.Person,
        Icons.Filled.Folder to Icons.Outlined.Folder,
        Icons.Filled.QueueMusic to Icons.Outlined.QueueMusic,
        Icons.Filled.BarChart to Icons.Outlined.BarChart
    )
    val primary = MaterialTheme.colorScheme.primary
    val audioRoute by PlaybackService.audioRouteState.collectAsState()
    val availableOutputs by PlaybackService.availableOutputsState.collectAsState()
    val bitPerfectActive by PlaybackService.bitPerfectState.collectAsState()

    Row(modifier = modifier.fillMaxHeight()) {
        Column(
            modifier = Modifier
                .width(216.dp)
                .fillMaxHeight()
                .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.28f))
                .padding(horizontal = 12.dp, vertical = 14.dp)
        ) {
            // 顶部品牌 & 曲库计数 & 输出设备
            Column(modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
                Text(
                    "AURALIS",
                    style = MaterialTheme.typography.labelSmall,
                    color = primary,
                    letterSpacing = 4.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        "$totalSongs",
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        androidx.compose.ui.res.pluralStringResource(R.plurals.tracks_unit_plural, totalSongs),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 4.dp),
                        maxLines = 1,
                        softWrap = false
                    )
                }
                if (audioRoute.routeType != AudioRouteType.SPEAKER || bitPerfectActive || availableOutputs.any { it.routeType != AudioRouteType.SPEAKER }) {
                    Spacer(Modifier.height(8.dp))
                    Surface(
                        shape = androidx.compose.foundation.shape.CircleShape,
                        color = if (bitPerfectActive) androidx.compose.ui.graphics.Color(0xFF00C853).copy(alpha = 0.16f)
                        else primary.copy(alpha = 0.14f),
                        modifier = Modifier.clickable { onDeviceClick() }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .clip(androidx.compose.foundation.shape.CircleShape)
                                    .background(if (bitPerfectActive) androidx.compose.ui.graphics.Color(0xFF00E676) else primary)
                            )
                            Text(
                                text = audioRoute.shortLabel(context),
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (bitPerfectActive) androidx.compose.ui.graphics.Color(0xFF00C853) else primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(14.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f))
            Spacer(Modifier.height(10.dp))

            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                tabs.forEachIndexed { idx, label ->
                    val selected = idx == selectedIndex
                    val (activeIcon, inactiveIcon) = icons.getOrElse(idx) {
                        Icons.Filled.MusicNote to Icons.Outlined.MusicNote
                    }
                    val bgColor = if (selected) primary.copy(alpha = 0.16f)
                    else androidx.compose.ui.graphics.Color.Transparent
                    val fgColor = if (selected) primary
                    else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.80f)

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(42.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(bgColor)
                            .combinedClickable(
                                onClick = { onTabSelected(idx) },
                                onDoubleClick = if (idx == 0 && onTabDoubleTap != null) {
                                    { onTabDoubleTap(0) }
                                } else null
                            )
                            .padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (selected) {
                            Box(
                                modifier = Modifier
                                    .width(3.dp)
                                    .height(18.dp)
                                    .clip(RoundedCornerShape(2.dp))
                                    .background(primary)
                            )
                            Spacer(Modifier.width(9.dp))
                        } else {
                            Spacer(Modifier.width(12.dp))
                        }
                        Icon(
                            imageVector = if (selected) activeIcon else inactiveIcon,
                            contentDescription = label,
                            tint = fgColor,
                            modifier = Modifier.size(19.dp)
                        )
                        Spacer(Modifier.width(11.dp))
                        Text(
                            text = label,
                            fontSize = 13.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            color = fgColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .width(1.dp)
                .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f))
        )
    }
}

/**
 * 全局结构化搜索快速跳转条：输入关键词后，在歌曲列表上方展示匹配的专辑、歌手与歌单快捷入口。
 */
@Composable
fun GlobalSearchMatchStrip(
    matchedAlbums: List<String>,
    matchedArtists: List<String>,
    matchedPlaylists: List<Playlist>,
    onAlbumClick: (String) -> Unit,
    onArtistClick: (String) -> Unit,
    onPlaylistClick: (Playlist) -> Unit,
    modifier: Modifier = Modifier
) {
    if (matchedAlbums.isEmpty() && matchedArtists.isEmpty() && matchedPlaylists.isEmpty()) return

    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        matchedAlbums.take(4).forEach { album ->
            AssistChip(
                onClick = { onAlbumClick(album) },
                leadingIcon = { Icon(Icons.Filled.Album, null, modifier = Modifier.size(15.dp)) },
                label = { Text(album, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            )
        }
        matchedArtists.take(4).forEach { artist ->
            AssistChip(
                onClick = { onArtistClick(artist) },
                leadingIcon = { Icon(Icons.Filled.Person, null, modifier = Modifier.size(15.dp)) },
                label = { Text(artist, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            )
        }
        matchedPlaylists.take(3).forEach { pl ->
            AssistChip(
                onClick = { onPlaylistClick(pl) },
                leadingIcon = { Icon(Icons.Filled.QueueMusic, null, modifier = Modifier.size(15.dp)) },
                label = { Text(pl.name, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            )
        }
    }
}

/**
 * 多选模式底部悬浮操作栏：支持全选、加入歌单、下一首播放、分享与批量删除。
 */
@Composable
fun BatchSelectionFloatingBar(
    visible: Boolean,
    selectedCount: Int,
    allSelected: Boolean,
    onToggleSelectAll: () -> Unit,
    onAddToPlaylist: () -> Unit,
    onPlayNext: () -> Unit,
    onShareNearby: () -> Unit,
    onDelete: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    AnimatedVisibility(
        visible = visible,
        enter = slideInVertically(initialOffsetY = { it }) + fadeIn(),
        exit = slideOutVertically(targetOffsetY = { it }) + fadeOut(),
        modifier = modifier
    ) {
        val glass = rememberGlassSurfaceStyle(strong = true)
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
            border = BorderStroke(1.dp, glass.border),
            tonalElevation = 8.dp,
            shadowElevation = 6.dp
        ) {
            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.multi_select_count, selectedCount),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = onToggleSelectAll, contentPadding = PaddingValues(horizontal = 8.dp)) {
                        Text(
                            stringResource(if (allSelected) R.string.action_clear_selection else R.string.action_select_all),
                            fontSize = 12.sp
                        )
                    }
                    TipIconButton(description = stringResource(R.string.action_close), onClick = onClose, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Filled.Close, stringResource(R.string.action_close), modifier = Modifier.size(18.dp))
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TipIconButton(description = stringResource(R.string.action_play_next), onClick = { if (selectedCount > 0) onPlayNext() }) {
                        Icon(
                            Icons.Filled.PlaylistPlay,
                            stringResource(R.string.action_play_next),
                            tint = if (selectedCount > 0) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant.copy(0.38f)
                        )
                    }
                    TipIconButton(description = stringResource(R.string.action_add_to_playlist_ellipsis), onClick = { if (selectedCount > 0) onAddToPlaylist() }) {
                        Icon(
                            Icons.Filled.PlaylistAdd,
                            stringResource(R.string.action_add_to_playlist_ellipsis),
                            tint = if (selectedCount > 0) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant.copy(0.38f)
                        )
                    }
                    TipIconButton(description = stringResource(R.string.share_to_nearby_device), onClick = { if (selectedCount > 0) onShareNearby() }) {
                        Icon(
                            Icons.Filled.Wifi,
                            stringResource(R.string.share_to_nearby_device),
                            tint = if (selectedCount > 0) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant.copy(0.38f)
                        )
                    }
                    TipIconButton(description = stringResource(R.string.action_delete), onClick = { if (selectedCount > 0) onDelete() }) {
                        Icon(
                            Icons.Filled.Delete,
                            stringResource(R.string.action_delete),
                            tint = if (selectedCount > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant.copy(0.38f)
                        )
                    }
                }
            }
        }
    }
}
