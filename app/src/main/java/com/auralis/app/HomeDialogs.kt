package com.auralis.app

import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items as listItems
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.QueueMusic
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Sort
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.gson.Gson
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File

@Composable
fun HomeDuplicateFinderDialog(
    visible: Boolean,
    duplicatesList: List<List<Song>>,
    dialogGlassFill: Color,
    db: AppDatabase,
    deleteLauncher: ActivityResultLauncher<IntentSenderRequest>,
    onPendingDeleteSong: (Song) -> Unit,
    onUpdateDuplicates: (List<List<Song>>) -> Unit,
    onDismiss: () -> Unit
) {
    if (!visible) return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.auralisGlassDialogBorder(),
        shape = RoundedCornerShape(24.dp),
        containerColor = dialogGlassFill,
        tonalElevation = 0.dp,
        title = { Text(stringResource(R.string.action_clean_duplicates), fontWeight = FontWeight.W600, fontSize = 20.sp) },
        text = {
            var expandedSongId by remember { mutableStateOf<Long?>(null) }

            LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 500.dp)) {
                duplicatesList.forEachIndexed { index, group ->
                    item {
                        Text(
                            text = stringResource(R.string.duplicate_group_label, index + 1, group[0].title),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(top = 16.dp, bottom = 8.dp)
                        )
                    }

                    itemsIndexed(group) { _, song ->
                        val extension = song.data.substringAfterLast('.').uppercase()
                        val sizeMb = String.format("%.2f", song.size / 1048576.0)
                        val durationStr = "${song.duration / 60000}:${String.format("%02d", (song.duration % 60000) / 1000)}"
                        val isExpanded = expandedSongId == song.id

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null
                                ) { expandedSongId = if (isExpanded) null else song.id }
                                .padding(vertical = 12.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("${song.title} - ${song.artist}", maxLines = 1, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                    Spacer(Modifier.height(4.dp))
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Box(modifier = Modifier.background(Color.White.copy(alpha = 0.08f), RoundedCornerShape(6.dp)).padding(horizontal = 5.dp, vertical = 1.5.dp)) {
                                            Text(extension, fontSize = 9.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                        Spacer(Modifier.width(8.dp))
                                        Text("$sizeMb MB • $durationStr", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }

                                IconButton(
                                    onClick = {
                                        try {
                                            val uri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, song.id)
                                            if (context.contentResolver.delete(uri, null, null) > 0 || File(song.data).delete()) {
                                                scope.launch(Dispatchers.IO) { db.openHelper.writableDatabase.execSQL("DELETE FROM songs WHERE data = ?", arrayOf(song.data)) }
                                                onUpdateDuplicates(duplicatesList.map { g -> g.filter { it.id != song.id } }.filter { it.size > 1 })
                                                Toast.makeText(context, context.getString(R.string.delete_permanent_success), Toast.LENGTH_SHORT).show()
                                            } else {
                                                Toast.makeText(context, context.getString(R.string.delete_failed_file_locked), Toast.LENGTH_SHORT).show()
                                            }
                                        } catch (e: SecurityException) {
                                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                                val uri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, song.id)
                                                val pendingIntent = MediaStore.createDeleteRequest(context.contentResolver, listOf(uri))
                                                onPendingDeleteSong(song)
                                                deleteLauncher.launch(IntentSenderRequest.Builder(pendingIntent).build())
                                            } else if (Build.VERSION.SDK_INT == Build.VERSION_CODES.Q) {
                                                val recoverable = e as? android.app.RecoverableSecurityException
                                                if (recoverable != null) {
                                                    onPendingDeleteSong(song)
                                                    deleteLauncher.launch(IntentSenderRequest.Builder(recoverable.userAction.actionIntent.intentSender).build())
                                                }
                                            }
                                        } catch (e: Exception) {
                                            Toast.makeText(context, context.getString(R.string.delete_error), Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                ) {
                                    Icon(Icons.Outlined.Delete, contentDescription = stringResource(R.string.action_delete), tint = MaterialTheme.colorScheme.outline)
                                }
                            }

                            AnimatedVisibility(visible = isExpanded) {
                                AuralisModalGroup(
                                    modifier = Modifier.padding(top = 8.dp),
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Column(modifier = Modifier.padding(12.dp)) {
                                    Text(stringResource(R.string.physical_path_label, song.data.substringAfterLast("/")), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Spacer(Modifier.height(6.dp))

                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                        val bitsText = if (song.bitDepth > 0) "${song.bitDepth}-bit" else stringResource(R.string.parsing_ellipsis)
                                        Text(
                                            text = stringResource(R.string.bit_depth_label, bitsText),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (song.bitDepth >= 24) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                        )

                                        val rateText = if (song.samplingRate > 0) String.format("%.1f kHz", song.samplingRate / 1000f)
                                        else stringResource(R.string.parsing_ellipsis)
                                        Text(
                                            text = stringResource(R.string.sample_rate_label, rateText),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (song.samplingRate > 48000) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }

                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        text = stringResource(R.string.replay_gain_label, String.format("%.2f dB", song.replayGain)),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (song.replayGain != 0f) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    }
                                }
                            }
                        }
                    }
                    item { HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)) }
                }
            }
        },
        confirmButton = {
            ApplyDialogBlur()
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_close), maxLines = 1, softWrap = false)
            }
        }
    )
}

@Composable
fun SyncSelectionAndProgressDialogs(
    showSelectionDialog: Boolean,
    showDownloadingDialog: Boolean,
    missingSongsList: List<SyncItem>,
    missingSongsSortByDate: Boolean,
    missingSongsAscending: Boolean,
    pcServerIp: String,
    savedFolderUriStr: String?,
    syncLog: String,
    syncProgress: Float,
    dialogGlassFill: Color,
    onUpdateList: (List<SyncItem>) -> Unit,
    onToggleSortByDate: () -> Unit,
    onToggleSortAsc: () -> Unit,
    onDismissSelection: () -> Unit
) {
    val context = LocalContext.current
    if (showSelectionDialog) {
        AlertDialog(
            onDismissRequest = onDismissSelection,
            modifier = Modifier.auralisGlassDialogBorder(),
            shape = RoundedCornerShape(24.dp),
            containerColor = dialogGlassFill,
            tonalElevation = 0.dp,
            title = { Text(stringResource(R.string.found_new_songs_title)) },
            text = {
                LazyColumn(modifier = Modifier.fillMaxWidth().height(300.dp)) {
                    item {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.End,
                            modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp)
                        ) {
                            TextButton(onClick = onToggleSortByDate) {
                                Icon(Icons.Filled.Sort, null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(if (missingSongsSortByDate) stringResource(R.string.sort_by_date) else stringResource(R.string.sort_by_name))
                            }
                            IconButton(
                                onClick = onToggleSortAsc,
                                modifier = Modifier.size(36.dp)
                            ) {
                                Icon(
                                    if (missingSongsAscending) Icons.Filled.ArrowUpward else Icons.Filled.ArrowDownward,
                                    contentDescription = if (missingSongsAscending) stringResource(R.string.sort_ascending) else stringResource(R.string.sort_descending),
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                        val allSelected = missingSongsList.all { it.isSelected }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().clickable {
                                onUpdateList(missingSongsList.map { it.copy(isSelected = !allSelected) })
                            }.padding(vertical = 8.dp)
                        ) {
                            Checkbox(checked = allSelected, onCheckedChange = null)
                            Text(stringResource(R.string.action_select_all), fontWeight = FontWeight.Bold)
                        }
                        HorizontalDivider()
                    }
                    itemsIndexed(missingSongsList) { index, item ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().clickable {
                                val newList = missingSongsList.toMutableList()
                                newList[index] = item.copy(isSelected = !item.isSelected)
                                onUpdateList(newList)
                            }.padding(vertical = 4.dp)
                        ) {
                            Checkbox(checked = item.isSelected, onCheckedChange = null)
                            Column {
                                Text(item.remoteSong.filename, maxLines = 1, style = MaterialTheme.typography.bodyMedium)
                                Row {
                                    Text("${item.remoteSong.size / 1048576} MB", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    if (item.remoteSong.has_lrc) Text(stringResource(R.string.has_lyrics_suffix), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                ApplyDialogBlur()
                AuralisActionButton(
                    text = stringResource(R.string.action_background_sync),
                    style = AuralisButtonStyle.PRIMARY,
                    onClick = {
                        onDismissSelection()
                        val toDownload = missingSongsList.filter { it.isSelected }.map { it.remoteSong }
                        if (toDownload.isNotEmpty() && savedFolderUriStr != null) {
                            SyncTaskQueue.serverIp = pcServerIp
                            SyncTaskQueue.saveFolderUri = Uri.parse(savedFolderUriStr)
                            SyncTaskQueue.songsToDownload = toDownload
                            val intent = Intent(context, SyncService::class.java)
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(intent) else context.startService(intent)
                            Toast.makeText(context, context.getString(R.string.switched_to_background_sync), Toast.LENGTH_LONG).show()
                        }
                    }
                )
            },
            dismissButton = {
                AuralisActionButton(
                    text = stringResource(R.string.action_cancel),
                    style = AuralisButtonStyle.GHOST,
                    onClick = onDismissSelection
                )
            }
        )
    }

    if (showDownloadingDialog) {
        AlertDialog(
            onDismissRequest = {},
            modifier = Modifier.auralisGlassDialogBorder(),
            shape = RoundedCornerShape(24.dp),
            containerColor = dialogGlassFill,
            tonalElevation = 0.dp,
            title = { Text(stringResource(R.string.syncing_title), fontWeight = FontWeight.Bold) },
            text = {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Text(syncLog)
                    Spacer(Modifier.height(16.dp))
                    if (syncProgress > 0f) {
                        LinearProgressIndicator(progress = { syncProgress }, modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)))
                        Text("${(syncProgress * 100).toInt()}%", modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.End)
                    }
                }
            },
            confirmButton = { ApplyDialogBlur() }
        )
    }
}

@Composable
fun BatchAddToPlaylistPickerDialog(
    target: Playlist?,
    allSongs: List<Song>,
    allPlaylistRefs: List<PlaylistSong>,
    prefs: SharedPreferences,
    dialogGlassFill: Color,
    libraryViewModel: LibraryViewModel,
    onDismiss: () -> Unit
) {
    if (target == null) return
    val context = LocalContext.current
    val existingPaths = remember(target.id, allPlaylistRefs) {
        allPlaylistRefs.asSequence().filter { it.playlistId == target.id }.map { it.songPath }.toHashSet()
    }
    var pickerSortType by remember { mutableStateOf(prefs.getString("playlist_picker_sort_type", "Date") ?: "Date") }
    var pickerSortAsc by remember { mutableStateOf(prefs.getBoolean("playlist_picker_sort_asc", false)) }
    val pickerSortOptions = listOf(
        "Date" to stringResource(R.string.sort_by_date),
        "Name" to stringResource(R.string.sort_by_name),
        "Artist" to stringResource(R.string.sort_by_artist),
        "Album" to stringResource(R.string.sort_by_album),
        "Quality" to stringResource(R.string.sort_by_quality),
        "Size" to stringResource(R.string.sort_by_size)
    )
    val candidateSongs = remember(allSongs, existingPaths, pickerSortType, pickerSortAsc) {
        LibrarySorting.sortSongsList(allSongs.filter { it.data !in existingPaths }, pickerSortType, pickerSortAsc)
    }
    var pickerQuery by remember(target.id) { mutableStateOf("") }
    val filteredCandidates = remember(candidateSongs, pickerQuery) {
        val q = pickerQuery.trim().lowercase()
        if (q.isEmpty()) candidateSongs
        else candidateSongs.filter {
            it.title.lowercase().contains(q) || it.artist.lowercase().contains(q) || it.album.lowercase().contains(q)
        }
    }
    val selectedPaths = remember(target.id) { mutableStateMapOf<String, Boolean>() }
    val checkedCount = selectedPaths.count { it.value }

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.auralisGlassDialogBorder(),
        shape = RoundedCornerShape(24.dp),
        containerColor = dialogGlassFill,
        tonalElevation = 0.dp,
        title = {
            Text(
                stringResource(R.string.add_songs_to_playlist_title, target.name),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        },
        text = {
            ApplyDialogBlur()
            Column(modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp)) {
                if (candidateSongs.isEmpty()) {
                    Text(
                        stringResource(R.string.all_songs_already_in_playlist),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 20.dp)
                    )
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        AuralisTextField(
                            value = pickerQuery,
                            onValueChange = { pickerQuery = it },
                            placeholder = stringResource(R.string.search_song_format_placeholder),
                            leadingIcon = { Icon(Icons.Filled.Search, null, modifier = Modifier.size(18.dp)) },
                            modifier = Modifier.weight(1f)
                        )
                        SortDropdownButton(
                            sortType = pickerSortType,
                            isAscending = pickerSortAsc,
                            sortOptions = pickerSortOptions,
                            onSortChange = { type, asc ->
                                pickerSortType = type
                                pickerSortAsc = asc
                                prefs.edit()
                                    .putString("playlist_picker_sort_type", type)
                                    .putBoolean("playlist_picker_sort_asc", asc)
                                    .apply()
                            }
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    LazyColumn(modifier = Modifier.fillMaxWidth().weight(1f, fill = false)) {
                        listItems(filteredCandidates, key = { it.data }) { song ->
                            val isChecked = selectedPaths[song.data] == true
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { selectedPaths[song.data] = !isChecked }
                                    .padding(horizontal = 4.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(
                                    checked = isChecked,
                                    onCheckedChange = { selectedPaths[song.data] = it }
                                )
                                SongCoverThumb(
                                    song = song,
                                    isCurrentSong = false,
                                    isPlaying = false,
                                    modifier = Modifier.size(38.dp).clip(RoundedCornerShape(8.dp)),
                                    iconSize = 16.dp
                                )
                                Spacer(Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        song.title,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        "${song.artist} · ${song.album}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            AuralisActionButton(
                text = stringResource(R.string.action_add_selected_count, checkedCount),
                style = AuralisButtonStyle.PRIMARY,
                enabled = checkedCount > 0,
                onClick = {
                    val toAdd = selectedPaths.filterValues { it }.keys.toList()
                    onDismiss()
                    if (toAdd.isNotEmpty()) {
                        libraryViewModel.addSongsToPlaylist(target.id, toAdd) { ok ->
                            if (ok) {
                                Toast.makeText(
                                    context,
                                    context.getString(R.string.songs_added_to_playlist_toast, toAdd.size),
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        }
                    }
                }
            )
        },
        dismissButton = {
            AuralisActionButton(
                text = stringResource(R.string.action_cancel),
                style = AuralisButtonStyle.GHOST,
                onClick = onDismiss
            )
        }
    )
}

// ── 一起听：向房主拉取当前播放状态 ─────────────────────────────
private val roomStateHttpClient by lazy {
    OkHttpClient.Builder()
        .connectTimeout(2, java.util.concurrent.TimeUnit.SECONDS)
        .readTimeout(2, java.util.concurrent.TimeUnit.SECONDS)
        .build()
}
private val roomStateGson = Gson()

/** 房主没开“一起听”或者请求失败，都直接返回 null——支持局域网 IPv4 优先与 Cloud Relay 跨公网同步，并附带 RTT 供访客精确校准。 */
fun fetchRoomState(context: Context, device: DiscoveredDevice): Pair<RoomManager.RoomState, Long>? {
    if (AuralisCloudRelay.isCloudDevice(device)) {
        return kotlinx.coroutines.runBlocking { AuralisCloudRelay.fetchRoomState(device.deviceId) }
    }
    val live = NsdHelper.currentDevice(device.deviceId) ?: device
    val hosts = resolveTransferHosts("", live.host, live.altHosts)
    for (host in hosts) {
        val hit = try {
            val request = Request.Builder()
                .url(NsdHelper.peerUrl(host, live.port, "auralis", "room", "state"))
                .apply {
                    if (live.authToken.isNotBlank()) header(AuralisServer.HEADER_TOKEN, live.authToken)
                }
                .get()
                .build()
            val t0 = android.os.SystemClock.elapsedRealtime()
            LanNet.clientFor(context, roomStateHttpClient, host).newCall(request).execute().use { resp ->
                val rtt = (android.os.SystemClock.elapsedRealtime() - t0).coerceAtLeast(0L)
                if (!resp.isSuccessful) return@use null
                val body = resp.body?.string() ?: return@use null
                val state = roomStateGson.fromJson(body, RoomManager.RoomState::class.java) ?: return@use null
                state to rtt
            }
        } catch (_: Exception) {
            null
        }
        if (hit != null) return hit
    }
    return null
}

suspend fun androidx.compose.foundation.lazy.LazyListState.smoothJumpTo(index: Int, scrollOffset: Int = 0) {
    val current = firstVisibleItemIndex
    if (kotlin.math.abs(current - index) > 10) {
        scrollToItem(if (index > current) (index - 6).coerceAtLeast(0) else index + 6)
    }
    animateScrollToItem(index, scrollOffset)
}
