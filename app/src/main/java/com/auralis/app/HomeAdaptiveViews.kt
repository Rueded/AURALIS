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

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class HomeTabId(
    val titleRes: Int,
    val activeIcon: ImageVector,
    val inactiveIcon: ImageVector,
    val canHide: Boolean = true
) {
    ALL_SONGS(R.string.tab_all_songs, Icons.Filled.MusicNote, Icons.Outlined.MusicNote, canHide = false),
    FAVORITES(R.string.tab_favorites, Icons.Filled.Favorite, Icons.Outlined.FavoriteBorder),
    RECENT(R.string.tab_recent, Icons.Filled.History, Icons.Outlined.History),
    ALBUMS(R.string.tab_albums, Icons.Filled.Album, Icons.Outlined.Album),
    ARTISTS(R.string.tab_artists, Icons.Filled.Person, Icons.Outlined.Person),
    FOLDERS(R.string.tab_folders, Icons.Filled.Folder, Icons.Outlined.Folder),
    PLAYLISTS(R.string.tab_playlists, Icons.Filled.QueueMusic, Icons.Outlined.QueueMusic),
    HISTORY(R.string.tab_history, Icons.Filled.BarChart, Icons.Outlined.BarChart)
}

data class HomeTabConfig(
    val order: List<HomeTabId>,
    val hidden: Set<HomeTabId>
) {
    val visible: List<HomeTabId>
        get() = order.filter { !it.canHide || it !in hidden }.ifEmpty { listOf(HomeTabId.ALL_SONGS) }
}

object HomeTabPrefs {
    private const val PREFS = "MusicSyncPrefs"
    private const val KEY_ORDER = "home_tabs_order_v1"
    private const val KEY_HIDDEN = "home_tabs_hidden_v1"

    private val _state = MutableStateFlow<HomeTabConfig?>(null)

    fun observe(context: Context): StateFlow<HomeTabConfig> {
        if (_state.value == null) {
            _state.value = load(context)
        }
        @Suppress("UNCHECKED_CAST")
        return _state as StateFlow<HomeTabConfig>
    }

    /** 云端恢复后强制从 SharedPreferences 重新加载并推送给所有订阅界面。 */
    fun reload(context: Context) {
        _state.value = load(context)
    }

    fun load(context: Context): HomeTabConfig {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val rawOrder = prefs.getString(KEY_ORDER, null).orEmpty()
        val parsed = rawOrder.split(',').mapNotNull { token ->
            HomeTabId.entries.firstOrNull { it.name == token.trim() }
        }.distinct()
        val missing = HomeTabId.entries.filter { it !in parsed }
        val order = parsed + missing

        val rawHidden = prefs.getString(KEY_HIDDEN, null).orEmpty()
        val hidden = rawHidden.split(',').mapNotNull { token ->
            HomeTabId.entries.firstOrNull { it.name == token.trim() }
        }.filter { it.canHide }.toSet()
        return HomeTabConfig(order = order, hidden = hidden)
    }

    private fun save(context: Context, cfg: HomeTabConfig) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_ORDER, cfg.order.joinToString(",") { it.name })
            .putString(KEY_HIDDEN, cfg.hidden.joinToString(",") { it.name })
            .apply()
        _state.value = cfg
    }

    fun move(context: Context, id: HomeTabId, delta: Int) {
        val cur = load(context)
        val list = cur.order.toMutableList()
        val idx = list.indexOf(id)
        val target = idx + delta
        if (idx < 0 || target !in list.indices) return
        list.removeAt(idx)
        list.add(target, id)
        save(context, cur.copy(order = list))
    }

    fun saveOrder(context: Context, order: List<HomeTabId>) {
        val cur = load(context)
        val normalized = (order.distinct() + HomeTabId.entries.filter { it !in order })
        save(context, cur.copy(order = normalized))
    }

    fun setHidden(context: Context, id: HomeTabId, hidden: Boolean) {
        if (!id.canHide) return
        val cur = load(context)
        val nextHidden = if (hidden) cur.hidden + id else cur.hidden - id
        save(context, cur.copy(hidden = nextHidden))
    }

    fun resetDefault(context: Context) {
        save(context, HomeTabConfig(order = HomeTabId.entries.toList(), hidden = emptySet()))
    }
}

/** 全屏播放器底部快捷工具栏项（支持自定义排序、显示/隐藏与收起态常驻数量）。 */
enum class PlayerToolId(
    val titleRes: Int,
    val icon: ImageVector
) {
    FAVORITE(R.string.player_tool_favorite, Icons.Filled.Favorite),
    EQ(R.string.player_tool_eq, Icons.Filled.Equalizer),
    CONNECT(R.string.player_tool_connect, Icons.Filled.Devices),
    SPEED(R.string.player_tool_speed, Icons.Filled.Speed),
    AB_LOOP(R.string.player_tool_ab_loop, Icons.Filled.Repeat),
    REVIEWS_SIMILAR(R.string.reviews_similar_title, Icons.Filled.Forum),
    SLEEP_TIMER(R.string.action_timer, Icons.Filled.NightsStay)
}

data class PlayerToolsConfig(
    val order: List<PlayerToolId>,
    val hidden: Set<PlayerToolId>,
    val pinnedCount: Int = 3
) {
    val visible: List<PlayerToolId>
        get() = order.filter { it !in hidden }.ifEmpty { listOf(PlayerToolId.FAVORITE) }

    val safePinnedCount: Int
        get() = pinnedCount.coerceIn(2, 4)

    val pinned: List<PlayerToolId>
        get() = visible.take(safePinnedCount)

    val extra: List<PlayerToolId>
        get() = visible.drop(safePinnedCount)
}

object PlayerToolsPrefs {
    private const val PREFS = "MusicSyncPrefs"
    private const val KEY_ORDER = "player_tools_order_v1"
    private const val KEY_HIDDEN = "player_tools_hidden_v1"
    private const val KEY_PINNED = "player_tools_pinned_count_v1"

    private val _state = MutableStateFlow<PlayerToolsConfig?>(null)

    fun observe(context: Context): StateFlow<PlayerToolsConfig> {
        if (_state.value == null) {
            _state.value = load(context)
        }
        @Suppress("UNCHECKED_CAST")
        return _state as StateFlow<PlayerToolsConfig>
    }

    /** 云端恢复后强制从 SharedPreferences 重新加载并推送给全屏播放器与设置页。 */
    fun reload(context: Context) {
        _state.value = load(context)
    }

    internal fun parseOrder(rawOrder: String): List<PlayerToolId> {
        val parsed = rawOrder.split(',').mapNotNull { token ->
            PlayerToolId.entries.firstOrNull { it.name == token.trim() }
        }.distinct()
        val missing = PlayerToolId.entries.filter { it !in parsed }
        return parsed + missing
    }

    internal fun parseHidden(rawHidden: String): Set<PlayerToolId> {
        return rawHidden.split(',').mapNotNull { token ->
            PlayerToolId.entries.firstOrNull { it.name == token.trim() }
        }.toSet()
    }

    fun load(context: Context): PlayerToolsConfig {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val order = parseOrder(prefs.getString(KEY_ORDER, null).orEmpty())
        val hidden = parseHidden(prefs.getString(KEY_HIDDEN, null).orEmpty())
        val pinnedCount = prefs.getInt(KEY_PINNED, 3).coerceIn(2, 4)
        return PlayerToolsConfig(order = order, hidden = hidden, pinnedCount = pinnedCount)
    }

    private fun save(context: Context, cfg: PlayerToolsConfig) {
        val safe = cfg.copy(
            order = (cfg.order.distinct() + PlayerToolId.entries.filter { it !in cfg.order }),
            pinnedCount = cfg.pinnedCount.coerceIn(2, 4)
        )
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_ORDER, safe.order.joinToString(",") { it.name })
            .putString(KEY_HIDDEN, safe.hidden.joinToString(",") { it.name })
            .putInt(KEY_PINNED, safe.pinnedCount)
            .apply()
        _state.value = safe
    }

    fun saveOrder(context: Context, order: List<PlayerToolId>) {
        val cur = load(context)
        save(context, cur.copy(order = order))
    }

    fun setHidden(context: Context, id: PlayerToolId, hidden: Boolean) {
        val cur = load(context)
        if (hidden && cur.visible.size <= 1 && id in cur.visible) return
        val nextHidden = if (hidden) cur.hidden + id else cur.hidden - id
        save(context, cur.copy(hidden = nextHidden))
    }

    fun setPinnedCount(context: Context, count: Int) {
        val cur = load(context)
        save(context, cur.copy(pinnedCount = count.coerceIn(2, 4)))
    }

    fun resetDefault(context: Context) {
        save(
            context,
            PlayerToolsConfig(
                order = PlayerToolId.entries.toList(),
                hidden = emptySet(),
                pinnedCount = 3
            )
        )
    }
}

/**
 * 宽屏/横屏左侧完整通高导航栏（Apple Music / 桌面播放器风格）：
 * 融合背景色调 + 品牌与曲库概览 + 完整单行菜单标签（不截断）+ 左侧微亮指示条。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun HomeNavigationRail(
    tabs: List<String>,
    tabIds: List<HomeTabId> = HomeTabId.entries.toList(),
    selectedIndex: Int,
    onTabSelected: (Int) -> Unit,
    onTabDoubleTap: ((Int) -> Unit)? = null,
    totalSongs: Int = 0,
    onDeviceClick: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val primary = MaterialTheme.colorScheme.primary
    val audioRoute by PlaybackService.audioRouteState.collectAsState()
    val availableOutputs by PlaybackService.availableOutputsState.collectAsState()
    val bitPerfectActive by PlaybackService.bitPerfectState.collectAsState()

    val density = androidx.compose.ui.platform.LocalDensity.current
    val smartTopPadding = with(density) {
        maxOf(
            WindowInsets.statusBars.getTop(this),
            WindowInsets.displayCutout.getTop(this)
        ).toDp().coerceAtLeast(10.dp)
    }

    Row(modifier = modifier.fillMaxHeight()) {
        Column(
            modifier = Modifier
                .width(220.dp)
                .fillMaxHeight()
                .background(androidx.compose.ui.graphics.Color.White.copy(alpha = 0.045f))
                .padding(top = smartTopPadding, start = 12.dp, end = 12.dp, bottom = 14.dp)
        ) {
            // 顶部品牌 & 曲库计数 & 输出设备（与手机精工 AURALIS 眉标一致）
            Column(modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
                Text(
                    "AURALIS",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.92f),
                    letterSpacing = 3.4.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.sp
                )
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        "$totalSongs",
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.ExtraBold,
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
                Spacer(Modifier.height(8.dp))
                AudioOutputStatusPill(onClick = onDeviceClick)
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
                    val tabId = tabIds.getOrElse(idx) { HomeTabId.ALL_SONGS }
                    val activeIcon = tabId.activeIcon
                    val inactiveIcon = tabId.inactiveIcon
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
                                onDoubleClick = if (tabId == HomeTabId.ALL_SONGS && onTabDoubleTap != null) {
                                    { onTabDoubleTap(idx) }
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
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .auralisLiquidGlass(shape = RoundedCornerShape(24.dp), tier = AuralisGlassTier.CLEAR)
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
                    TipIconButton(description = stringResource(R.string.action_close), onClick = onClose, modifier = Modifier.size(44.dp)) {
                        Icon(Icons.Filled.Close, stringResource(R.string.action_close), modifier = Modifier.size(20.dp))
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
