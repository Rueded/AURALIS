package com.auralis.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

data class FolderChildNode(
    val fullPath: String,
    val name: String,
    val trackCount: Int,
    val coverSong: Song?
)

data class FolderTreeLevel(
    val baseRoot: String,
    val currentPath: String,
    val breadcrumbs: List<Pair<String, String>>,
    val subfolders: List<FolderChildNode>,
    val directSongs: List<Song>
)

fun buildFolderTreeLevel(
    allSongs: List<Song>,
    requestedPath: String?,
    searchQuery: String,
    sortSongs: (List<Song>) -> List<Song>
): FolderTreeLevel {
    val lq = searchQuery.lowercase().trim()
    val filteredSongs = if (lq.isEmpty()) allSongs else allSongs.filter {
        val phys = CueSheetParser.sourcePath(it.data)
        it.title.lowercase().contains(lq) || phys.lowercase().contains(lq)
    }

    val dirs = filteredSongs.map { song ->
        val phys = CueSheetParser.sourcePath(song.data)
        phys.substringBeforeLast('/', "").ifBlank { "/" } to song
    }
    val defaultRoot = if (dirs.any { it.first.startsWith("/storage/emulated/0") }) "/storage/emulated/0" else "/"
    val current = requestedPath?.takeIf { path ->
        dirs.any { it.first == path || it.first.startsWith("$path/") || path == defaultRoot }
    } ?: defaultRoot

    val prefix = if (current == "/") "/" else "$current/"
    val childBuckets = linkedMapOf<String, MutableList<Song>>()
    val direct = mutableListOf<Song>()

    dirs.forEach { (dirPath, song) ->
        if (dirPath == current) {
            direct.add(song)
        } else if (dirPath.startsWith(prefix)) {
            val rest = dirPath.removePrefix(prefix)
            val seg = rest.substringBefore('/')
            if (seg.isNotEmpty()) {
                val childPath = if (current == "/") "/$seg" else "$current/$seg"
                childBuckets.getOrPut(childPath) { mutableListOf() }.add(song)
            }
        }
    }

    val subfolders = childBuckets.entries
        .map { (path, list) ->
            FolderChildNode(
                fullPath = path,
                name = path.substringAfterLast('/', path),
                trackCount = list.size,
                coverSong = list.firstOrNull()
            )
        }
        .sortedBy { it.name.lowercase() }

    val crumbs = mutableListOf<Pair<String, String>>()
    crumbs.add(defaultRoot to "")
    val rel = if (current.startsWith("$defaultRoot/")) current.removePrefix("$defaultRoot/")
    else if (current == defaultRoot) ""
    else current.trimStart('/')
    var acc = defaultRoot
    rel.split('/').filter { it.isNotEmpty() }.forEach { seg ->
        acc = if (acc == "/") "/$seg" else "$acc/$seg"
        crumbs.add(acc to seg)
    }

    return FolderTreeLevel(
        baseRoot = defaultRoot,
        currentPath = current,
        breadcrumbs = crumbs,
        subfolders = subfolders,
        directSongs = sortSongs(direct)
    )
}

@Composable
fun FolderTreeBrowser(
    treeLevel: FolderTreeLevel,
    currentAudioPath: String,
    isPlaying: Boolean,
    allowMarquee: Boolean,
    selectionMode: Boolean,
    selectedPaths: Set<String>,
    onNavigateFolder: (String) -> Unit,
    onSongClick: (Song, Int) -> Unit,
    onPlayNext: (Song) -> Unit,
    onAddToPlaylist: (Song) -> Unit,
    onDelete: (Song) -> Unit,
    onShareSong: ((Song) -> Unit)? = null,
    onShareToNearby: (Song) -> Unit,
    onRequestImportLrc: ((Song) -> Unit)? = null,
    onToggleSelect: (Song) -> Unit,
    onStartMultiSelect: (Song) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier.fillMaxSize()) {
        // 面包屑导航栏
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            treeLevel.breadcrumbs.forEachIndexed { idx, (path, label) ->
                val isLast = idx == treeLevel.breadcrumbs.lastIndex
                val displayName = if (idx == 0) stringResource(R.string.folder_root_label) else label
                Text(
                    text = displayName,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = if (isLast) FontWeight.Bold else FontWeight.Medium,
                    color = if (isLast) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .clickable(enabled = !isLast) { onNavigateFolder(path) }
                        .padding(horizontal = 4.dp, vertical = 4.dp)
                )
                if (!isLast) {
                    Icon(
                        Icons.Filled.ChevronRight,
                        null,
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                    )
                }
            }
        }

        if (treeLevel.subfolders.isEmpty() && treeLevel.directSongs.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                EmptyStateView(
                    icon = Icons.Filled.Folder,
                    title = stringResource(R.string.empty_folders_title),
                    subtitle = stringResource(R.string.empty_folders_subtitle)
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(top = 4.dp, bottom = 14.dp)
            ) {
                items(
                    items = treeLevel.subfolders,
                    key = { "dir_${it.fullPath}" },
                    contentType = { "folder_node" }
                ) { folder ->
                    AlbumRow(
                        albumName = folder.name,
                        artistName = folder.fullPath.removePrefix("/storage/emulated/0").ifBlank { "/" },
                        songCount = folder.trackCount,
                        coverSong = folder.coverSong,
                        onClick = { onNavigateFolder(folder.fullPath) }
                    )
                }
                itemsIndexed(
                    items = treeLevel.directSongs,
                    key = { _, s -> "tree_song_${s.data}" },
                    contentType = { _, _ -> "song_item" }
                ) { index, song ->
                    Box(modifier = Modifier.animateItem()) {
                        SongItemUI(
                            song = song,
                            index = index,
                            isCurrentSong = currentAudioPath == song.data,
                            isPlaying = isPlaying,
                            allowMarquee = allowMarquee,
                            onClick = { onSongClick(song, index) },
                            onPlayNext = { onPlayNext(song) },
                            onAddToPlaylist = { onAddToPlaylist(song) },
                            onDelete = { onDelete(song) },
                            onShareSong = onShareSong?.let { cb -> { cb(song) } },
                            onShareToNearby = { onShareToNearby(song) },
                            onRequestImportLrc = onRequestImportLrc,
                            selectionMode = selectionMode,
                            isSelected = song.data in selectedPaths,
                            onToggleSelect = { onToggleSelect(song) },
                            onStartMultiSelect = { onStartMultiSelect(song) }
                        )
                    }
                }
            }
        }
    }
}
