package com.auralis.app

import android.content.Context
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.TrendingUp
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Casino
import androidx.compose.material.icons.filled.Diamond
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.HighQuality
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.HourglassBottom
import androidx.compose.material.icons.filled.NewReleases
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.SurroundSound
import androidx.compose.material.icons.filled.Tune
import androidx.compose.runtime.collectAsState
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

enum class SmartPlaylistRule(
    val titleRes: Int,
    val subtitleRes: Int,
    val icon: ImageVector,
    val accentColor: Color,
    /** 2A 精简策略：仅将 8 套与主 Tab 无重复的高区分度 Editorial 歌单呈现在精选海报墙（12 套引擎规则全部保留向下兼容）。 */
    val featuredInShelf: Boolean = true
) {
    DISCOVERY_MIX(
        titleRes = R.string.smart_pl_discovery_mix_title,
        subtitleRes = R.string.smart_pl_discovery_mix_desc,
        icon = Icons.Filled.Casino,
        accentColor = Color(0xFFC084FC)
    ),
    RECENTLY_ADDED(
        titleRes = R.string.smart_pl_recently_added_title,
        subtitleRes = R.string.smart_pl_recently_added_desc,
        icon = Icons.Filled.NewReleases,
        accentColor = Color(0xFF2DD4BF)
    ),
    STUDIO_MASTERS(
        titleRes = R.string.smart_pl_studio_masters_title,
        subtitleRes = R.string.smart_pl_studio_masters_desc,
        icon = Icons.Filled.SurroundSound,
        accentColor = Color(0xFFFF5A26)
    ),
    LOSSLESS_HIRES(
        titleRes = R.string.smart_pl_lossless_title,
        subtitleRes = R.string.smart_pl_lossless_desc,
        icon = Icons.Filled.HighQuality,
        accentColor = Color(0xFFFBBF24)
    ),
    FORGOTTEN_GEMS(
        titleRes = R.string.smart_pl_forgotten_title,
        subtitleRes = R.string.smart_pl_forgotten_desc,
        icon = Icons.Filled.Explore,
        accentColor = Color(0xFFFB7185)
    ),
    RANDOM_RADIO(
        titleRes = R.string.smart_pl_random_radio_title,
        subtitleRes = R.string.smart_pl_random_radio_desc,
        icon = Icons.Filled.Radio,
        accentColor = Color(0xFF818CF8)
    ),
    LONG_SESSIONS(
        titleRes = R.string.smart_pl_long_sessions_title,
        subtitleRes = R.string.smart_pl_long_sessions_desc,
        icon = Icons.Filled.HourglassBottom,
        accentColor = Color(0xFF4ADE80),
        featuredInShelf = false
    ),
    QUICK_HITS(
        titleRes = R.string.smart_pl_quick_hits_title,
        subtitleRes = R.string.smart_pl_quick_hits_desc,
        icon = Icons.Filled.Bolt,
        accentColor = Color(0xFFF4C44E),
        featuredInShelf = false
    ),
    RECENT_ROTATION(
        titleRes = R.string.smart_pl_recent_rotation_title,
        subtitleRes = R.string.smart_pl_recent_rotation_desc,
        icon = Icons.Filled.History,
        accentColor = Color(0xFF38BDF8),
        featuredInShelf = false
    ),
    FAVORITES_MIX(
        titleRes = R.string.smart_pl_favorites_mix_title,
        subtitleRes = R.string.smart_pl_favorites_mix_desc,
        icon = Icons.Filled.Favorite,
        accentColor = Color(0xFFFB7185),
        featuredInShelf = false
    ),
    MOST_PLAYED(
        titleRes = R.string.smart_pl_most_played_title,
        subtitleRes = R.string.smart_pl_most_played_desc,
        icon = Icons.AutoMirrored.Filled.TrendingUp,
        accentColor = Color(0xFFA78BFA),
        featuredInShelf = false
    ),
    UNPLAYED_LOSSLESS(
        titleRes = R.string.smart_pl_unplayed_lossless_title,
        subtitleRes = R.string.smart_pl_unplayed_lossless_desc,
        icon = Icons.Filled.Diamond,
        accentColor = Color(0xFF38BDF8),
        featuredInShelf = false
    )
}

data class ResolvedSmartPlaylist(
    val rule: SmartPlaylistRule,
    val songs: List<Song>
)

/**
 * 纯函数智能歌单规则引擎：根据本地曲库实时计算动态混音歌单，无需改动 Room 表结构。
 */
object SmartPlaylistEngine {
    private val LOSSLESS_EXTENSIONS = setOf("flac", "wav", "ape", "alac", "aiff", "aif", "wv", "dsf", "dff")

    fun isLosslessOrHiRes(song: Song): Boolean {
        if (song.bitDepth == 1 || DsdParser.isDsdPath(CueSheetParser.sourcePath(song.data))) return true
        if (song.bitDepth >= 24 || song.samplingRate > 48000) return true
        val ext = CueSheetParser.sourcePath(song.data).substringAfterLast('.', "").lowercase()
        return ext in LOSSLESS_EXTENSIONS
    }

    fun isStudioMaster(song: Song): Boolean =
        song.bitDepth == 1 ||
            DsdParser.isDsdPath(CueSheetParser.sourcePath(song.data)) ||
            song.bitDepth >= 24 ||
            song.samplingRate >= 88200

    /** 纯正 CD 标准无损（16-bit / 44.1–48kHz FLAC/WAV/APE/ALAC），与母带臻选 0 首重合。 */
    fun isCdPureLossless(song: Song): Boolean =
        isLosslessOrHiRes(song) && !isStudioMaster(song)

    fun resolve(
        rule: SmartPlaylistRule,
        allSongs: List<Song>,
        limit: Int = 50,
        seed: Long = 0L,
        excludedPaths: Set<String> = emptySet()
    ): List<Song> {
        val eligible = if (excludedPaths.isEmpty()) allSongs else allSongs.filter { it.data !in excludedPaths }
        if (eligible.isEmpty()) return emptyList()

        val ordered: List<Song> = when (rule) {
            SmartPlaylistRule.RECENTLY_ADDED -> eligible
                .sortedWith(compareByDescending<Song> { it.dateModified }.thenBy { it.title.lowercase() })

            SmartPlaylistRule.DISCOVERY_MIX -> {
                val effectiveSeed = if (seed != 0L) seed else (System.currentTimeMillis() / 86_400_000L).coerceAtLeast(1L)
                val rng = kotlin.random.Random(effectiveSeed)
                val underplayed = eligible.filter { it.playCount <= 1 }.shuffled(rng)
                val favoritesAndRest = eligible.filter { it.playCount > 1 }.shuffled(rng)
                val combined = ArrayList<Song>(eligible.size)
                var ui = 0
                var fi = 0
                while (ui < underplayed.size || fi < favoritesAndRest.size) {
                    repeat(2) { if (ui < underplayed.size) combined.add(underplayed[ui++]) }
                    if (fi < favoritesAndRest.size) combined.add(favoritesAndRest[fi++])
                }
                combined
            }

            SmartPlaylistRule.RANDOM_RADIO -> {
                val effectiveSeed = if (seed != 0L) seed else (System.currentTimeMillis() / 3_600_000L).coerceAtLeast(1L)
                eligible.shuffled(kotlin.random.Random(effectiveSeed))
            }

            SmartPlaylistRule.RECENT_ROTATION -> eligible
                .asSequence()
                .filter { it.lastPlayed > 0L }
                .sortedWith(compareByDescending<Song> { it.lastPlayed }.thenByDescending { it.playCount })
                .toList()

            SmartPlaylistRule.FAVORITES_MIX -> eligible
                .asSequence()
                .filter { it.isFavorite }
                .sortedWith(compareByDescending<Song> { it.playCount }.thenByDescending { it.dateModified })
                .toList()

            SmartPlaylistRule.LOSSLESS_HIRES -> eligible
                .asSequence()
                .filter(::isCdPureLossless)
                .sortedWith(
                    compareByDescending<Song> { it.samplingRate }
                        .thenByDescending { it.bitDepth }
                        .thenBy { it.title.lowercase() }
                )
                .toList()

            SmartPlaylistRule.STUDIO_MASTERS -> eligible
                .asSequence()
                .filter(::isStudioMaster)
                .sortedWith(
                    compareByDescending<Song> { it.samplingRate }
                        .thenByDescending { it.bitDepth }
                        .thenBy { it.title.lowercase() }
                )
                .toList()

            SmartPlaylistRule.MOST_PLAYED -> eligible
                .asSequence()
                .filter { it.playCount > 0 }
                .sortedWith(
                    compareByDescending<Song> { it.playCount }
                        .thenByDescending { it.lastPlayed }
                )
                .toList()

            SmartPlaylistRule.FORGOTTEN_GEMS -> eligible
                .asSequence()
                .filter { it.playCount == 0 }
                .sortedWith(compareBy<Song> { it.dateModified }.thenBy { it.title.lowercase() })
                .toList()

            SmartPlaylistRule.UNPLAYED_LOSSLESS -> eligible
                .asSequence()
                .filter { it.playCount == 0 && isLosslessOrHiRes(it) }
                .sortedWith(
                    compareByDescending<Song> { it.samplingRate }
                        .thenByDescending { it.bitDepth }
                        .thenBy { it.dateModified }
                )
                .toList()

            SmartPlaylistRule.LONG_SESSIONS -> eligible
                .asSequence()
                .filter { it.duration >= 5L * 60_000L }
                .sortedWith(compareByDescending<Song> { it.duration }.thenBy { it.title.lowercase() })
                .toList()

            SmartPlaylistRule.QUICK_HITS -> eligible
                .asSequence()
                .filter { it.duration in 1L until (3L * 60_000L) }
                .sortedWith(compareByDescending<Song> { it.playCount }.thenBy { it.duration })
                .toList()
        }

        val cappedLimit = if (rule == SmartPlaylistRule.RECENTLY_ADDED) minOf(limit, 40) else limit
        // When user manually re-rolls a non-random mix (seed != 0), shuffle from the matching pool so tracks rotate cleanly.
        val finalPool = if (seed != 0L && rule != SmartPlaylistRule.DISCOVERY_MIX && rule != SmartPlaylistRule.RANDOM_RADIO) {
            ordered.shuffled(kotlin.random.Random(seed))
        } else {
            ordered
        }
        return finalPool.take(cappedLimit)
    }

    fun buildAll(
        allSongs: List<Song>,
        limit: Int = 50,
        seeds: Map<SmartPlaylistRule, Long> = emptyMap(),
        excludedByRule: Map<SmartPlaylistRule, Set<String>> = emptyMap()
    ): List<ResolvedSmartPlaylist> =
        SmartPlaylistRule.entries.map { rule ->
            ResolvedSmartPlaylist(
                rule = rule,
                songs = resolve(
                    rule = rule,
                    allSongs = allSongs,
                    limit = limit,
                    seed = seeds[rule] ?: 0L,
                    excludedPaths = excludedByRule[rule].orEmpty()
                )
            )
        }
}

data class SmartMixVisibilityConfig(
    val enabledRules: Set<SmartPlaylistRule>,
    val shelfHidden: Boolean
)

/**
 * Persists per-Mix re-roll seeds, excluded track paths, and user-selected visible Smart Mixes.
 */
object SmartMixPrefs {
    private const val PREFS = "auralis_smart_mix_prefs"
    private const val KEY_ENABLED_RULES = "enabled_rules_v1"
    private const val KEY_SHELF_HIDDEN = "shelf_hidden_v1"

    private val _configState = kotlinx.coroutines.flow.MutableStateFlow<SmartMixVisibilityConfig?>(null)

    private fun seedKey(rule: SmartPlaylistRule) = "seed_${rule.name}"
    private fun excludedKey(rule: SmartPlaylistRule) = "excluded_${rule.name}"

    fun defaultEnabledRules(): Set<SmartPlaylistRule> =
        SmartPlaylistRule.entries.filter { it.featuredInShelf }.toSet()

    fun loadConfig(context: Context): SmartMixVisibilityConfig {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_ENABLED_RULES, null)
        val enabled = if (raw == null) {
            defaultEnabledRules()
        } else {
            raw.split(',').mapNotNull { token ->
                SmartPlaylistRule.entries.firstOrNull { it.name == token.trim() }
            }.toSet()
        }
        val hidden = prefs.getBoolean(KEY_SHELF_HIDDEN, false)
        return SmartMixVisibilityConfig(enabledRules = enabled, shelfHidden = hidden)
    }

    fun observeConfig(context: Context): kotlinx.coroutines.flow.StateFlow<SmartMixVisibilityConfig> {
        if (_configState.value == null) {
            _configState.value = loadConfig(context)
        }
        @Suppress("UNCHECKED_CAST")
        return _configState as kotlinx.coroutines.flow.StateFlow<SmartMixVisibilityConfig>
    }

    private fun saveConfig(context: Context, cfg: SmartMixVisibilityConfig) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_ENABLED_RULES, cfg.enabledRules.joinToString(",") { it.name })
            .putBoolean(KEY_SHELF_HIDDEN, cfg.shelfHidden)
            .apply()
        _configState.value = cfg
    }

    fun setRuleEnabled(context: Context, rule: SmartPlaylistRule, enabled: Boolean) {
        val cur = loadConfig(context)
        val next = if (enabled) cur.enabledRules + rule else cur.enabledRules - rule
        saveConfig(context, cur.copy(enabledRules = next))
    }

    fun setShelfHidden(context: Context, hidden: Boolean) {
        val cur = loadConfig(context)
        saveConfig(context, cur.copy(shelfHidden = hidden))
    }

    fun resetConfig(context: Context) {
        saveConfig(context, SmartMixVisibilityConfig(enabledRules = defaultEnabledRules(), shelfHidden = false))
    }

    fun getSeed(context: Context, rule: SmartPlaylistRule): Long =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong(seedKey(rule), 0L)

    fun rerollSeed(context: Context, rule: SmartPlaylistRule): Long {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val prev = prefs.getLong(seedKey(rule), 0L)
        val next = (System.nanoTime() xor (prev * 31L + 17L)).let { if (it == 0L || it == prev) prev + 1L else it }
        prefs.edit().putLong(seedKey(rule), next).apply()
        return next
    }

    fun getExcluded(context: Context, rule: SmartPlaylistRule): Set<String> =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getStringSet(excludedKey(rule), null)
            ?.toSet()
            .orEmpty()

    fun excludeTrack(context: Context, rule: SmartPlaylistRule, songPath: String) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val updated = getExcluded(context, rule) + songPath
        prefs.edit().putStringSet(excludedKey(rule), updated).apply()
    }

    fun clearExcluded(context: Context, rule: SmartPlaylistRule) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(excludedKey(rule)).apply()
    }

    fun buildAll(context: Context, allSongs: List<Song>, limit: Int = 50): List<ResolvedSmartPlaylist> {
        val seeds = SmartPlaylistRule.entries.associateWith { getSeed(context, it) }
        val excluded = SmartPlaylistRule.entries.associateWith { getExcluded(context, it) }
        return SmartPlaylistEngine.buildAll(allSongs, limit = limit, seeds = seeds, excludedByRule = excluded)
    }
}

/**
 * 旗舰 Editorial 海报式精选歌单墙：
 *  - 默认精选 6 套零重合歌单（首屏 4 张，可展开），并支持「自定义」自由开关全部 12 套歌单或一键隐藏；
 *  - 去繁就简：仅保留高清 2×2/单封画幅 + 底部自然柔和暗角标题/曲目数 + 清透液态玻璃一键播放圆键。
 */
@Composable
fun SmartPlaylistsShelf(
    smartPlaylists: List<ResolvedSmartPlaylist>,
    selectedRule: SmartPlaylistRule?,
    onSelect: (SmartPlaylistRule) -> Unit,
    modifier: Modifier = Modifier,
    onQuickPlay: ((SmartPlaylistRule, List<Song>) -> Unit)? = null
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val config by SmartMixPrefs.observeConfig(context).collectAsState()
    var showCustomizeDialog by rememberSaveable { mutableStateOf(false) }

    val activeMixes = smartPlaylists.filter { it.rule in config.enabledRules && it.songs.isNotEmpty() }
    val hasAnyNonEmpty = smartPlaylists.any { it.songs.isNotEmpty() }
    if (!hasAnyNonEmpty) return

    var showAllMixes by rememberSaveable { mutableStateOf(false) }
    val glass = rememberGlassSurfaceStyle(strong = false)
    val primary = MaterialTheme.colorScheme.primary

    if (showCustomizeDialog) {
        SmartMixCustomizeDialog(
            smartPlaylists = smartPlaylists,
            config = config,
            onToggleShelfHidden = { SmartMixPrefs.setShelfHidden(context, it) },
            onToggleRule = { rule, enabled -> SmartMixPrefs.setRuleEnabled(context, rule, enabled) },
            onReset = { SmartMixPrefs.resetConfig(context) },
            onDismiss = { showCustomizeDialog = false }
        )
    }

    if (config.shelfHidden || activeMixes.isEmpty()) {
        Row(
            modifier = modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = stringResource(R.string.smart_mix_hidden_hint),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f)
            )
            Surface(
                onClick = { showCustomizeDialog = true },
                shape = CircleShape,
                color = glass.fill,
                border = BorderStroke(0.75.dp, glass.border)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = androidx.compose.material.icons.Icons.Filled.Tune,
                        contentDescription = null,
                        tint = primary,
                        modifier = Modifier.size(13.dp)
                    )
                    Text(
                        text = stringResource(R.string.smart_mix_customize),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }
        return
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .animateContentSize()
            .padding(top = 4.dp, bottom = 12.dp)
    ) {
        val innerWidth = maxWidth - 32.dp
        val cols = when {
            innerWidth >= 600.dp -> 4
            else -> 2
        }
        val collapsedLimit = 4
        val hasMore = activeMixes.size > collapsedLimit
        val displayMixes = if (showAllMixes || !hasMore) activeMixes else activeMixes.take(collapsedLimit)
        val rows = displayMixes.chunked(cols)

        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = stringResource(R.string.smart_playlists_section_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Surface(
                    onClick = { showCustomizeDialog = true },
                    shape = CircleShape,
                    color = glass.fill,
                    border = BorderStroke(0.75.dp, glass.border)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = androidx.compose.material.icons.Icons.Filled.Tune,
                            contentDescription = stringResource(R.string.smart_mix_customize),
                            tint = primary,
                            modifier = Modifier.size(13.dp)
                        )
                        Text(
                            text = stringResource(R.string.smart_mix_customize),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
                if (hasMore) {
                    Surface(
                        onClick = { showAllMixes = !showAllMixes },
                        shape = CircleShape,
                        color = glass.fill,
                        border = BorderStroke(0.75.dp, glass.border)
                    ) {
                        Text(
                            text = if (showAllMixes) stringResource(R.string.smart_mix_collapse)
                            else stringResource(R.string.smart_mix_show_all, activeMixes.size),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }
                }
            }

            Spacer(Modifier.height(4.dp))

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                rows.forEach { rowItems ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        rowItems.forEach { item ->
                            val title = stringResource(item.rule.titleRes)
                            val countLabel = pluralStringResource(
                                R.plurals.smart_pl_track_count,
                                item.songs.size,
                                item.songs.size
                            )
                            val isSelected = selectedRule == item.rule
                            val cardShape = RoundedCornerShape(18.dp)
                            val borderColor = if (isSelected) primary.copy(alpha = 0.72f) else Color.White.copy(alpha = 0.12f)

                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .aspectRatio(1.06f)
                                    .clip(cardShape)
                                    .border(
                                        width = if (isSelected) 1.25.dp else 0.5.dp,
                                        color = borderColor,
                                        shape = cardShape
                                    )
                                    .semantics {
                                        contentDescription = "$title, $countLabel"
                                        role = Role.Button
                                    }
                                    .clickable { onSelect(item.rule) }
                            ) {
                                PlaylistMosaicCover(
                                    coverSongs = item.songs,
                                    size = androidx.compose.ui.unit.Dp.Unspecified,
                                    cornerRadius = 18.dp,
                                    modifier = Modifier.fillMaxSize()
                                )

                                // 丝滑底部柔和暗角遮罩，保留上方封面通透原彩
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .background(
                                            Brush.verticalGradient(
                                                0.0f to Color.Transparent,
                                                0.45f to Color.Black.copy(alpha = 0.16f),
                                                0.78f to Color(0xFF0A0D14).copy(alpha = 0.76f),
                                                1.0f to Color(0xFF080A10).copy(alpha = 0.90f)
                                            )
                                        )
                                )

                                // 底部标题 + 精致曲目数 + 右下角清透液态玻璃快播圆键
                                Row(
                                    modifier = Modifier
                                        .align(Alignment.BottomStart)
                                        .fillMaxWidth()
                                        .padding(start = 12.dp, end = 10.dp, bottom = 10.dp),
                                    verticalAlignment = Alignment.Bottom,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = title,
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = if (isSelected) primary else Color.White,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = countLabel,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = Color.White.copy(alpha = 0.72f),
                                            maxLines = 1,
                                            softWrap = false
                                        )
                                    }
                                    if (onQuickPlay != null) {
                                        Surface(
                                            onClick = { onQuickPlay(item.rule, item.songs) },
                                            shape = CircleShape,
                                            color = Color.White.copy(alpha = 0.22f),
                                            border = BorderStroke(0.85.dp, Color.White.copy(alpha = 0.46f)),
                                            modifier = Modifier.size(34.dp)
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Icon(
                                                    imageVector = Icons.Rounded.PlayArrow,
                                                    contentDescription = stringResource(R.string.action_play_all),
                                                    tint = Color.White,
                                                    modifier = Modifier.size(20.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        repeat(cols - rowItems.size) {
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SmartMixCustomizeDialog(
    smartPlaylists: List<ResolvedSmartPlaylist>,
    config: SmartMixVisibilityConfig,
    onToggleShelfHidden: (Boolean) -> Unit,
    onToggleRule: (SmartPlaylistRule, Boolean) -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit
) {
    val glass = rememberGlassSurfaceStyle(strong = true)
    val countByRule = smartPlaylists.associate { it.rule to it.songs.size }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = glass.fill,
        shape = RoundedCornerShape(24.dp),
        modifier = Modifier.auralisGlassDialogBorder(RoundedCornerShape(24.dp)),
        title = {
            ApplyDialogBlur()
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = stringResource(R.string.smart_mix_customize_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                androidx.compose.material3.TextButton(onClick = onReset) {
                    Text(stringResource(R.string.action_reset_default), fontSize = 12.sp)
                }
            }
        },
        text = {
            androidx.compose.foundation.lazy.LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(360.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                item {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = Color.White.copy(alpha = 0.08f)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onToggleShelfHidden(!config.shelfHidden) }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.smart_mix_show_shelf),
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = stringResource(R.string.smart_mix_show_shelf_desc),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            AuralisSwitch(
                                checked = !config.shelfHidden,
                                onCheckedChange = { show -> onToggleShelfHidden(!show) }
                            )
                        }
                    }
                }
                items(SmartPlaylistRule.entries.size) { index ->
                    val rule = SmartPlaylistRule.entries[index]
                    val enabled = rule in config.enabledRules
                    val count = countByRule[rule] ?: 0
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color.White.copy(alpha = if (enabled) 0.07f else 0.03f))
                            .clickable(enabled = !config.shelfHidden) { onToggleRule(rule, !enabled) }
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = rule.icon,
                            contentDescription = null,
                            tint = if (enabled && !config.shelfHidden) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(rule.titleRes),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface.copy(
                                    alpha = if (config.shelfHidden) 0.45f else 0.94f
                                ),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = pluralStringResource(R.plurals.smart_pl_track_count, count, count),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f)
                            )
                        }
                        androidx.compose.material3.Checkbox(
                            checked = enabled,
                            enabled = !config.shelfHidden,
                            onCheckedChange = { onToggleRule(rule, it) }
                        )
                    }
                }
            }
        },
        confirmButton = {
            androidx.compose.material3.TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_done), fontWeight = FontWeight.Bold)
            }
        }
    )
}

/** Maps internal BPM bucket constants to localized labels while leaving real Wiki tags untouched. */
@Composable
fun wikiTagDisplayLabel(tag: String): String = when (tag) {
    WIKI_BPM_CHILL -> stringResource(R.string.wiki_bpm_chill)
    WIKI_BPM_GROOVE -> stringResource(R.string.wiki_bpm_groove)
    WIKI_BPM_ENERGETIC -> stringResource(R.string.wiki_bpm_energetic)
    else -> tag
}

/**
 * Playlists tab editorial Wiki Category Wall:
 * automatically classifies local songs by cached Music Wiki Genre / Mood / Language / BPM.
 */
@Composable
fun WikiCategoryShelf(
    catalog: Map<WikiCategoryGroup, List<WikiCategoryBucket>>,
    selectedTag: String?,
    onSelectTag: (String) -> Unit,
    modifier: Modifier = Modifier,
    onQuickPlay: ((List<Song>) -> Unit)? = null
) {
    val availableGroups = remember(catalog) {
        WikiCategoryGroup.entries.filter { catalog[it].orEmpty().isNotEmpty() }
    }
    if (availableGroups.isEmpty()) return

    var activeGroupName by rememberSaveable { mutableStateOf(availableGroups.first().name) }
    val activeGroup = availableGroups.firstOrNull { it.name == activeGroupName } ?: availableGroups.first()
    val buckets = catalog[activeGroup].orEmpty()
    if (buckets.isEmpty()) return

    var showAllBuckets by rememberSaveable(activeGroup.name) { mutableStateOf(false) }
    val glass = rememberGlassSurfaceStyle(strong = false)
    val primary = MaterialTheme.colorScheme.primary

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .animateContentSize()
            .padding(top = 4.dp, bottom = 12.dp)
    ) {
        val innerWidth = maxWidth - 32.dp
        val cols = if (innerWidth >= 600.dp) 4 else 2
        val collapsedLimit = if (cols >= 4) 8 else 6
        val hasMore = buckets.size > collapsedLimit
        val displayBuckets = if (showAllBuckets || !hasMore) buckets else buckets.take(collapsedLimit)
        val rows = displayBuckets.chunked(cols)

        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = stringResource(R.string.wiki_categories_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (hasMore) {
                    Surface(
                        onClick = { showAllBuckets = !showAllBuckets },
                        shape = CircleShape,
                        color = glass.fill,
                        border = BorderStroke(0.75.dp, glass.border)
                    ) {
                        Text(
                            text = if (showAllBuckets) stringResource(R.string.smart_mix_collapse)
                            else stringResource(R.string.smart_mix_show_all, buckets.size),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }
                }
            }

            // Editorial dimension pill selector (Genre / Mood / Language / BPM)
            LazyRow(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(availableGroups, key = { it.name }) { group ->
                    val isSelected = group == activeGroup
                    val labelRes = when (group) {
                        WikiCategoryGroup.GENRE -> R.string.wiki_cat_genre
                        WikiCategoryGroup.MOOD -> R.string.wiki_cat_mood
                        WikiCategoryGroup.LANGUAGE -> R.string.wiki_cat_language
                        WikiCategoryGroup.BPM -> R.string.wiki_cat_bpm
                    }
                    val count = catalog[group].orEmpty().size
                    Surface(
                        onClick = { activeGroupName = group.name },
                        shape = CircleShape,
                        color = if (isSelected) primary.copy(alpha = 0.22f) else glass.fill,
                        border = BorderStroke(
                            width = if (isSelected) 1.dp else 0.75.dp,
                            color = if (isSelected) primary.copy(alpha = 0.60f) else glass.border
                        )
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Text(
                                text = stringResource(labelRes),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                color = if (isSelected) primary else MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                softWrap = false
                            )
                            Text(
                                text = "$count",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isSelected) primary.copy(alpha = 0.85f)
                                else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.68f),
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(10.dp))

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                rows.forEach { rowItems ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        rowItems.forEach { bucket ->
                            val label = wikiTagDisplayLabel(bucket.tag)
                            val countLabel = pluralStringResource(
                                R.plurals.smart_pl_track_count,
                                bucket.songs.size,
                                bucket.songs.size
                            )
                            val isSelected = selectedTag != null && selectedTag.equals(bucket.tag, ignoreCase = true)
                            val cardShape = RoundedCornerShape(16.dp)
                            val borderColor = if (isSelected) primary.copy(alpha = 0.72f) else Color.White.copy(alpha = 0.12f)
                            val distinctCovers = remember(bucket.songs) {
                                bucket.songs.distinctBy { it.album.ifBlank { it.data } }.take(4)
                            }

                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .aspectRatio(1.48f)
                                    .clip(cardShape)
                                    .border(
                                        width = if (isSelected) 1.25.dp else 0.5.dp,
                                        color = borderColor,
                                        shape = cardShape
                                    )
                                    .semantics {
                                        contentDescription = "$label, $countLabel"
                                        role = Role.Button
                                    }
                                    .clickable { onSelectTag(bucket.tag) }
                            ) {
                                PlaylistMosaicCover(
                                    coverSongs = distinctCovers,
                                    size = androidx.compose.ui.unit.Dp.Unspecified,
                                    cornerRadius = 16.dp,
                                    modifier = Modifier.fillMaxSize()
                                )
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .background(
                                            Brush.verticalGradient(
                                                0.0f to Color.Black.copy(alpha = 0.10f),
                                                0.45f to Color.Black.copy(alpha = 0.34f),
                                                0.82f to Color(0xFF0A0D14).copy(alpha = 0.80f),
                                                1.0f to Color(0xFF080A10).copy(alpha = 0.92f)
                                            )
                                        )
                                )
                                Row(
                                    modifier = Modifier
                                        .align(Alignment.BottomStart)
                                        .fillMaxWidth()
                                        .padding(start = 11.dp, end = 9.dp, bottom = 9.dp),
                                    verticalAlignment = Alignment.Bottom,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = label,
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = if (isSelected) primary else Color.White,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = countLabel,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = Color.White.copy(alpha = 0.72f),
                                            maxLines = 1,
                                            softWrap = false
                                        )
                                    }
                                    if (onQuickPlay != null) {
                                        Surface(
                                            onClick = { onQuickPlay(bucket.songs) },
                                            shape = CircleShape,
                                            color = Color.White.copy(alpha = 0.22f),
                                            border = BorderStroke(0.85.dp, Color.White.copy(alpha = 0.44f)),
                                            modifier = Modifier.size(30.dp)
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Icon(
                                                    imageVector = Icons.Rounded.PlayArrow,
                                                    contentDescription = stringResource(R.string.action_play_all),
                                                    tint = Color.White,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        repeat(cols - rowItems.size) {
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}
