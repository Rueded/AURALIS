package com.auralis.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.TrendingUp
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.HighQuality
import androidx.compose.material.icons.filled.NewReleases
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
    LOSSLESS_HIRES(
        titleRes = R.string.smart_pl_lossless_title,
        subtitleRes = R.string.smart_pl_lossless_desc,
        icon = Icons.Filled.HighQuality,
        accentColor = Color(0xFFFFA000)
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

    fun resolve(rule: SmartPlaylistRule, allSongs: List<Song>, limit: Int = 50): List<Song> {
        if (allSongs.isEmpty()) return emptyList()
        return when (rule) {
            SmartPlaylistRule.RECENTLY_ADDED -> allSongs
                .sortedWith(compareByDescending<Song> { it.dateModified }.thenBy { it.title.lowercase() })
                .take(minOf(limit, 40))

            SmartPlaylistRule.LOSSLESS_HIRES -> allSongs
                .asSequence()
                .filter(::isLosslessOrHiRes)
                .sortedWith(
                    compareByDescending<Song> { it.samplingRate }
                        .thenByDescending { it.bitDepth }
                        .thenBy { it.title.lowercase() }
                )
                .take(limit)
                .toList()

            SmartPlaylistRule.MOST_PLAYED -> allSongs
                .asSequence()
                .filter { it.playCount > 0 }
                .sortedWith(
                    compareByDescending<Song> { it.playCount }
                        .thenByDescending { it.lastPlayed }
                )
                .take(limit)
                .toList()

            SmartPlaylistRule.FORGOTTEN_GEMS -> allSongs
                .asSequence()
                .filter { it.playCount == 0 }
                .sortedWith(compareBy<Song> { it.dateModified }.thenBy { it.title.lowercase() })
                .take(limit)
                .toList()
        }
    }

    fun buildAll(allSongs: List<Song>, limit: Int = 50): List<ResolvedSmartPlaylist> =
        SmartPlaylistRule.entries.map { rule ->
            ResolvedSmartPlaylist(rule = rule, songs = resolve(rule, allSongs, limit))
        }
}

@Composable
fun SmartPlaylistsShelf(
    smartPlaylists: List<ResolvedSmartPlaylist>,
    selectedRule: SmartPlaylistRule?,
    onSelect: (SmartPlaylistRule) -> Unit,
    modifier: Modifier = Modifier
) {
    if (smartPlaylists.none { it.songs.isNotEmpty() }) return
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 6.dp, bottom = 10.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                imageVector = Icons.Filled.AutoAwesome,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = stringResource(R.string.smart_playlists_section_title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            items(
                items = smartPlaylists.filter { it.songs.isNotEmpty() },
                key = { it.rule.name }
            ) { item ->
                val title = stringResource(item.rule.titleRes)
                val countLabel = pluralStringResource(R.plurals.smart_pl_track_count, item.songs.size, item.songs.size)
                val isSelected = selectedRule == item.rule
                val accent = item.rule.accentColor
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = Color.Transparent,
                    modifier = Modifier
                        .width(154.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(
                            Brush.linearGradient(
                                colors = listOf(
                                    accent.copy(alpha = if (isSelected) 0.28f else 0.16f),
                                    MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.85f)
                                )
                            )
                        )
                        .border(
                            width = if (isSelected) 1.5.dp else 1.dp,
                            color = if (isSelected) accent else accent.copy(alpha = 0.25f),
                            shape = RoundedCornerShape(16.dp)
                        )
                        .semantics {
                            contentDescription = "$title, $countLabel"
                            role = Role.Button
                        }
                        .clickable { onSelect(item.rule) }
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(30.dp)
                                .clip(CircleShape)
                                .background(accent.copy(alpha = 0.2f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = item.rule.icon,
                                contentDescription = null,
                                tint = accent,
                                modifier = Modifier.size(17.dp)
                            )
                        }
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
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}
