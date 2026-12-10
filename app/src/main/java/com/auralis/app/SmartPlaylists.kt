package com.auralis.app

import android.content.Context
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.TrendingUp
import androidx.compose.material.icons.filled.AutoAwesome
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
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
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
    val accentColor: Color
) {
    RECENTLY_ADDED(
        titleRes = R.string.smart_pl_recently_added_title,
        subtitleRes = R.string.smart_pl_recently_added_desc,
        icon = Icons.Filled.NewReleases,
        accentColor = Color(0xFF26A69A)
    ),
    DISCOVERY_MIX(
        titleRes = R.string.smart_pl_discovery_mix_title,
        subtitleRes = R.string.smart_pl_discovery_mix_desc,
        icon = Icons.Filled.Casino,
        accentColor = Color(0xFFAB47BC)
    ),
    RANDOM_RADIO(
        titleRes = R.string.smart_pl_random_radio_title,
        subtitleRes = R.string.smart_pl_random_radio_desc,
        icon = Icons.Filled.Radio,
        accentColor = Color(0xFF5C6BC0)
    ),
    RECENT_ROTATION(
        titleRes = R.string.smart_pl_recent_rotation_title,
        subtitleRes = R.string.smart_pl_recent_rotation_desc,
        icon = Icons.Filled.History,
        accentColor = Color(0xFF42A5F5)
    ),
    FAVORITES_MIX(
        titleRes = R.string.smart_pl_favorites_mix_title,
        subtitleRes = R.string.smart_pl_favorites_mix_desc,
        icon = Icons.Filled.Favorite,
        accentColor = Color(0xFFEF5350)
    ),
    LOSSLESS_HIRES(
        titleRes = R.string.smart_pl_lossless_title,
        subtitleRes = R.string.smart_pl_lossless_desc,
        icon = Icons.Filled.HighQuality,
        accentColor = Color(0xFFFFA000)
    ),
    STUDIO_MASTERS(
        titleRes = R.string.smart_pl_studio_masters_title,
        subtitleRes = R.string.smart_pl_studio_masters_desc,
        icon = Icons.Filled.SurroundSound,
        accentColor = Color(0xFFFF7043)
    ),
    MOST_PLAYED(
        titleRes = R.string.smart_pl_most_played_title,
        subtitleRes = R.string.smart_pl_most_played_desc,
        icon = Icons.AutoMirrored.Filled.TrendingUp,
        accentColor = Color(0xFF7E57C2)
    ),
    FORGOTTEN_GEMS(
        titleRes = R.string.smart_pl_forgotten_title,
        subtitleRes = R.string.smart_pl_forgotten_desc,
        icon = Icons.Filled.Explore,
        accentColor = Color(0xFFEC407A)
    ),
    UNPLAYED_LOSSLESS(
        titleRes = R.string.smart_pl_unplayed_lossless_title,
        subtitleRes = R.string.smart_pl_unplayed_lossless_desc,
        icon = Icons.Filled.Diamond,
        accentColor = Color(0xFF29B6F6)
    ),
    LONG_SESSIONS(
        titleRes = R.string.smart_pl_long_sessions_title,
        subtitleRes = R.string.smart_pl_long_sessions_desc,
        icon = Icons.Filled.HourglassBottom,
        accentColor = Color(0xFF66BB6A)
    ),
    QUICK_HITS(
        titleRes = R.string.smart_pl_quick_hits_title,
        subtitleRes = R.string.smart_pl_quick_hits_desc,
        icon = Icons.Filled.Bolt,
        accentColor = Color(0xFFFFCA28)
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
                .filter(::isLosslessOrHiRes)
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

/**
 * Persists per-Mix re-roll seeds and excluded track paths so users can rotate Mixes ("Re-roll")
 * and hide/dislike individual tracks out of any Smart Mix.
 */
object SmartMixPrefs {
    private const val PREFS = "auralis_smart_mix_prefs"

    private fun seedKey(rule: SmartPlaylistRule) = "seed_${rule.name}"
    private fun excludedKey(rule: SmartPlaylistRule) = "excluded_${rule.name}"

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

@Composable
fun SmartPlaylistsShelf(
    smartPlaylists: List<ResolvedSmartPlaylist>,
    selectedRule: SmartPlaylistRule?,
    onSelect: (SmartPlaylistRule) -> Unit,
    modifier: Modifier = Modifier
) {
    val activeMixes = smartPlaylists.filter { it.songs.isNotEmpty() }
    if (activeMixes.isEmpty()) return

    var showAllMixes by rememberSaveable { mutableStateOf(true) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .animateContentSize()
            .padding(top = 6.dp, bottom = 12.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
                modifier = Modifier.weight(1f)
            ) {
                Icon(
                    imageVector = Icons.Filled.AutoAwesome,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(17.dp)
                )
                Text(
                    text = stringResource(R.string.smart_playlists_section_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (activeMixes.size > 4) {
                Surface(
                    onClick = { showAllMixes = !showAllMixes },
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
                ) {
                    Text(
                        text = if (showAllMixes) stringResource(R.string.smart_mix_collapse)
                        else stringResource(R.string.smart_mix_show_all, activeMixes.size),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }
            }
        }

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
        ) {
            val cols = if (maxWidth >= 600.dp) 3 else 2
            val displayMixes = if (showAllMixes) activeMixes else activeMixes.take(cols * 2)
            val rows = displayMixes.chunked(cols)

            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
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
                            val accent = item.rule.accentColor
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(18.dp))
                                    .background(
                                        Brush.linearGradient(
                                            colors = listOf(
                                                accent.copy(alpha = if (isSelected) 0.28f else 0.15f),
                                                MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.72f)
                                            )
                                        )
                                    )
                                    .border(
                                        width = if (isSelected) 1.5.dp else 0.8.dp,
                                        color = if (isSelected) accent else Color.White.copy(alpha = 0.12f),
                                        shape = RoundedCornerShape(18.dp)
                                    )
                                    .semantics {
                                        contentDescription = "$title, $countLabel"
                                        role = Role.Button
                                    }
                                    .clickable { onSelect(item.rule) }
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(40.dp)
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(accent.copy(alpha = 0.20f))
                                            .border(
                                                0.7.dp,
                                                accent.copy(alpha = 0.36f),
                                                RoundedCornerShape(12.dp)
                                            ),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = item.rule.icon,
                                            contentDescription = null,
                                            tint = accent,
                                            modifier = Modifier.size(21.dp)
                                        )
                                    }
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = title,
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        Text(
                                            text = countLabel,
                                            fontSize = 11.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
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
