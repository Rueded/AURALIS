package com.auralis.app

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.PlaylistAdd
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.media3.common.MediaItem
import androidx.media3.session.MediaController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

private data class QueueEntry(val uid: Long, val item: MediaItem)

/**
 * Extracted queue panel for FullScreenPlayer:
 * supports long-press drag reorder, horizontal swipe-to-remove with Undo popup, and Save as Playlist.
 */
@Composable
fun PlayerQueuePanel(
    mediaController: MediaController?,
    modifier: Modifier = Modifier,
    showHeader: Boolean = true,
    isPlaybackActive: Boolean? = null,
    externalSaveTrigger: Int = 0,
    externalLocateTrigger: Int = 0,
    onPick: () -> Unit = {},
    onClose: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val playlistState = rememberLazyListState()
    val cc = controlColors()
    val currentIndex = mediaController?.currentMediaItemIndex ?: -1

    LaunchedEffect(Unit) {
        if (currentIndex >= 0) playlistState.scrollToItem(maxOf(0, currentIndex - 1))
    }

    val controllerCount = mediaController?.mediaItemCount ?: 0
    val nextUidRef = remember { longArrayOf(1L) }
    val currentList = remember { mutableStateListOf<QueueEntry>() }
    var playingMediaId by remember(mediaController) { mutableStateOf(mediaController?.currentMediaItem?.mediaId) }
    var controllerIsPlaying by remember(mediaController) { mutableStateOf(mediaController?.isPlaying == true) }
    val effectivePlaybackActive = isPlaybackActive ?: controllerIsPlaying

    fun syncFromController() {
        val controller = mediaController ?: return
        val liveItems = List(controller.mediaItemCount) { idx -> controller.getMediaItemAt(idx) }
        val existingIds = currentList.map { it.item.mediaId }
        val newIds = liveItems.map { it.mediaId }
        playingMediaId = controller.currentMediaItem?.mediaId
        if (existingIds != newIds) {
            val uidByMediaId = currentList.associateBy({ it.item.mediaId }, { it.uid })
            currentList.clear()
            liveItems.forEach { mi ->
                currentList.add(QueueEntry(uidByMediaId[mi.mediaId] ?: nextUidRef[0]++, mi))
            }
        }
    }

    LaunchedEffect(mediaController, controllerCount) {
        syncFromController()
    }

    DisposableEffect(mediaController) {
        val controller = mediaController ?: return@DisposableEffect onDispose {}
        val listener = object : androidx.media3.common.Player.Listener {
            override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) {
                syncFromController()
            }
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                playingMediaId = mediaItem?.mediaId
            }
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                controllerIsPlaying = isPlaying
            }
        }
        controller.addListener(listener)
        onDispose { controller.removeListener(listener) }
    }

    var showSavePrompt by remember { mutableStateOf(false) }
    var undoRemoved by remember { mutableStateOf<Triple<Int, MediaItem, String>?>(null) }

    LaunchedEffect(externalSaveTrigger) {
        if (externalSaveTrigger > 0) showSavePrompt = true
    }

    LaunchedEffect(externalLocateTrigger) {
        if (externalLocateTrigger > 0 && currentIndex >= 0) {
            playlistState.animateScrollToItem(maxOf(0, currentIndex - 2))
        }
    }

    LaunchedEffect(undoRemoved) {
        if (undoRemoved != null) {
            delay(4000)
            undoRemoved = null
        }
    }

    val saveAsPlaylistAction = {
        showSavePrompt = true
    }

    Box(modifier = modifier.fillMaxWidth()) {
        Column(modifier = Modifier.fillMaxSize()) {
            if (showHeader) {
                PlaylistQueueHeader(
                    songCount = currentList.size,
                    onDismiss = onClose,
                    onLocateCurrent = if (currentIndex >= 0) {
                        { scope.launch { playlistState.animateScrollToItem(maxOf(0, currentIndex - 2)) } }
                    } else null,
                    onSaveAsPlaylist = { saveAsPlaylistAction() }
                )
            }

            var draggedUid by remember { mutableStateOf<Long?>(null) }
            var dragOffsetY by remember { mutableFloatStateOf(0f) }
            val defaultRowHeightPx = with(LocalDensity.current) { 52.dp.toPx() }
            var measuredRowHeightPx by remember { mutableFloatStateOf(defaultRowHeightPx) }

            LazyColumn(
                state = playlistState,
                modifier = Modifier.fillMaxWidth().weight(1f),
                contentPadding = PaddingValues(bottom = if (undoRemoved != null) 56.dp else 6.dp)
            ) {
                itemsIndexed(
                    items = currentList,
                    key = { _, entry -> entry.uid },
                    contentType = { _, _ -> "queue_item" }
                ) { index, entry ->
                    val item = entry.item
                    val isCurrentPlaying = playingMediaId == item.mediaId
                    val isBeingDragged = draggedUid == entry.uid
                    val draggedIdx = draggedUid?.let { uid -> currentList.indexOfFirst { it.uid == uid } }?.takeIf { it >= 0 }
                    val itemHeightPx = measuredRowHeightPx.coerceAtLeast(1f)
                    val hoveredIndex = draggedIdx?.let {
                        (it + (dragOffsetY / itemHeightPx).roundToInt()).coerceIn(
                            0,
                            (currentList.size - 1).coerceAtLeast(0)
                        )
                    }
                    val otherShiftY = if (!isBeingDragged && draggedIdx != null && hoveredIndex != null) {
                        if (draggedIdx < hoveredIndex && index in (draggedIdx + 1)..hoveredIndex) -itemHeightPx
                        else if (draggedIdx > hoveredIndex && index in hoveredIndex until draggedIdx) itemHeightPx
                        else 0f
                    } else 0f
                    val shiftAnim = remember(entry.uid) { androidx.compose.animation.core.Animatable(0f) }
                    LaunchedEffect(draggedIdx == null, otherShiftY) {
                        if (draggedIdx == null) {
                            shiftAnim.snapTo(0f)
                        } else {
                            shiftAnim.animateTo(otherShiftY)
                        }
                    }

                    var swipeX by remember(entry.uid) { mutableFloatStateOf(0f) }
                    val animatedSwipeX by animateFloatAsState(targetValue = swipeX, label = "queueSwipe")
                    val canRemove = !isCurrentPlaying && currentList.size > 1
                    val latestCanRemove by rememberUpdatedState(canRemove)

                    val removeItemAction = {
                        val controller = mediaController
                        if (controller != null) {
                            val realIdx = (0 until controller.mediaItemCount).find {
                                controller.getMediaItemAt(it).mediaId == item.mediaId
                            }
                            if (realIdx != null) {
                                val title = item.mediaMetadata.title?.toString()
                                    ?: context.getString(R.string.unknown_value)
                                controller.removeMediaItem(realIdx)
                                currentList.removeAll { it.uid == entry.uid }
                                undoRemoved = Triple(realIdx, item, title)
                            }
                        }
                    }

                    val moveQueueItem = { fromIdx: Int, toIdx: Int ->
                        if (fromIdx in currentList.indices && toIdx in currentList.indices && fromIdx != toIdx) {
                            val movedItem = currentList.removeAt(fromIdx)
                            currentList.add(toIdx, movedItem)
                            mediaController?.moveMediaItem(fromIdx, toIdx)
                            true
                        } else false
                    }
                    val moveUpLabel = stringResource(R.string.a11y_queue_move_up)
                    val moveDownLabel = stringResource(R.string.a11y_queue_move_down)
                    val removeLabel = stringResource(R.string.action_remove_from_queue)
                    val playingNowLabel = stringResource(R.string.a11y_queue_playing_now)

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .onSizeChanged { sz ->
                                if (sz.height > 0) measuredRowHeightPx = sz.height.toFloat()
                            }
                            .padding(horizontal = 8.dp, vertical = 2.dp)
                            .zIndex(if (isBeingDragged) 2f else 0f)
                            .semantics(mergeDescendants = true) {
                                if (isCurrentPlaying) stateDescription = playingNowLabel
                                customActions = buildList {
                                    if (index > 0) {
                                        add(CustomAccessibilityAction(moveUpLabel) { moveQueueItem(index, index - 1) })
                                    }
                                    if (index < currentList.lastIndex) {
                                        add(CustomAccessibilityAction(moveDownLabel) { moveQueueItem(index, index + 1) })
                                    }
                                    if (canRemove) {
                                        add(CustomAccessibilityAction(removeLabel) { removeItemAction(); true })
                                    }
                                }
                            }
                    ) {
                        if (animatedSwipeX < -12f) {
                            Box(
                                modifier = Modifier
                                    .matchParentSize()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.85f))
                                    .padding(end = 16.dp),
                                contentAlignment = Alignment.CenterEnd
                            ) {
                                Icon(
                                    Icons.Filled.Delete,
                                    stringResource(R.string.action_remove_from_queue),
                                    tint = MaterialTheme.colorScheme.onErrorContainer,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .graphicsLayer {
                                    translationY = when {
                                        draggedIdx == null -> 0f
                                        isBeingDragged -> dragOffsetY
                                        else -> shiftAnim.value
                                    }
                                    translationX = animatedSwipeX
                                    scaleX = if (isBeingDragged) 1.03f else 1f
                                    scaleY = if (isBeingDragged) 1.03f else 1f
                                    shadowElevation = if (isBeingDragged) 8f else 0f
                                    alpha = if (isBeingDragged) 0.94f else 1f
                                }
                                .pointerInput(entry.uid) {
                                    detectHorizontalDragGestures(
                                        onHorizontalDrag = { change, dragAmount ->
                                            if (!latestCanRemove || draggedUid != null) return@detectHorizontalDragGestures
                                            if (swipeX + dragAmount < 0f) {
                                                change.consume()
                                                swipeX = (swipeX + dragAmount).coerceAtLeast(-220f)
                                            }
                                        },
                                        onDragEnd = {
                                            if (latestCanRemove && swipeX < -115f) {
                                                removeItemAction()
                                            }
                                            swipeX = 0f
                                        },
                                        onDragCancel = { swipeX = 0f }
                                    )
                                }
                                .pointerInput(entry.uid) {
                                    detectDragGesturesAfterLongPress(
                                        onDragStart = {
                                            draggedUid = entry.uid
                                            dragOffsetY = 0f
                                        },
                                        onDragEnd = {
                                            val from = draggedUid?.let { uid -> currentList.indexOfFirst { it.uid == uid } }?.takeIf { it >= 0 }
                                            val offset = dragOffsetY
                                            draggedUid = null
                                            dragOffsetY = 0f
                                            if (from != null && currentList.isNotEmpty()) {
                                                val to = (from + (offset / itemHeightPx).roundToInt()).coerceIn(0, currentList.size - 1)
                                                if (from != to) {
                                                    val movedItem = currentList.removeAt(from)
                                                    currentList.add(to, movedItem)
                                                    mediaController?.moveMediaItem(from, to)
                                                }
                                            }
                                        },
                                        onDragCancel = {
                                            draggedUid = null
                                            dragOffsetY = 0f
                                        },
                                        onDrag = { change, dragAmount ->
                                            change.consume()
                                            dragOffsetY += dragAmount.y
                                        }
                                    )
                                }
                                .clickable {
                                    val realIdx = (0 until (mediaController?.mediaItemCount ?: 0)).find {
                                        mediaController?.getMediaItemAt(it)?.mediaId == item.mediaId
                                    }
                                    if (realIdx != null) {
                                        mediaController?.seekTo(realIdx, 0L)
                                        mediaController?.play()
                                    }
                                    onPick()
                                },
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            PlaylistQueueRow(
                                index = index + 1,
                                title = item.mediaMetadata.title?.toString() ?: stringResource(R.string.unknown_value),
                                artist = item.mediaMetadata.artist?.toString(),
                                isPlaying = isCurrentPlaying,
                                isPlaybackActive = isCurrentPlaying && effectivePlaybackActive,
                                modifier = Modifier.weight(1f)
                            )
                            Icon(
                                Icons.Filled.DragHandle,
                                stringResource(R.string.action_drag_to_reorder),
                                tint = cc.content.copy(alpha = 0.45f),
                                modifier = Modifier.padding(start = 2.dp, end = 6.dp)
                            )
                        }
                    }
                }
            }
        }

        // Bottom Undo pill after horizontal swipe-to-remove
        AnimatedVisibility(
            visible = undoRemoved != null,
            enter = slideInVertically(initialOffsetY = { it }) + fadeIn(),
            exit = slideOutVertically(targetOffsetY = { it }) + fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = 12.dp, vertical = 8.dp)
        ) {
            val removed = undoRemoved
            if (removed != null) {
                val undoGlass = rememberGlassSurfaceStyle(strong = true)
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = undoGlass.fill,
                    border = BorderStroke(0.75.dp, undoGlass.border),
                    shadowElevation = 0.dp,
                    tonalElevation = 0.dp
                ) {
                    Row(
                        modifier = Modifier.padding(start = 14.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.queue_removed_undo, removed.third),
                            color = Color.White,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(
                            onClick = {
                                val (restoreIdx, mi, _) = removed
                                mediaController?.let { controller ->
                                    val clamped = restoreIdx.coerceIn(0, controller.mediaItemCount)
                                    controller.addMediaItem(clamped, mi)
                                    currentList.add(clamped.coerceIn(0, currentList.size), QueueEntry(nextUidRef[0]++, mi))
                                }
                                undoRemoved = null
                            },
                            contentPadding = PaddingValues(horizontal = 10.dp)
                        ) {
                            Text(
                                stringResource(R.string.action_undo),
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp
                            )
                        }
                    }
                }
            }
        }
    }

    if (showSavePrompt) {
        val defaultName = remember {
            "Queue " + SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date())
        }
        var playlistName by remember { mutableStateOf(defaultName) }
        AlertDialog(
            onDismissRequest = { showSavePrompt = false },
            modifier = Modifier.auralisGlassDialogBorder(),
            shape = RoundedCornerShape(24.dp),
            containerColor = rememberGlassSurfaceStyle(strong = true).fill,
            tonalElevation = 0.dp,
            title = { Text(stringResource(R.string.queue_save_as_playlist), fontWeight = FontWeight.Bold) },
            text = {
                Column {
                    ApplyDialogBlur()
                    AuralisTextField(
                        value = playlistName,
                        onValueChange = { playlistName = it },
                        placeholder = stringResource(R.string.playlist_name_label),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    enabled = playlistName.isNotBlank() && currentList.isNotEmpty(),
                    onClick = {
                        val finalName = playlistName.trim()
                        val paths = currentList.map { it.item.mediaId }.distinct()
                        showSavePrompt = false
                        scope.launch {
                            withContext(Dispatchers.IO) {
                                val dao = AppDatabase.getDatabase(context).songDao()
                                val newId = dao.createPlaylist(Playlist(name = finalName))
                                val refs = paths.map { p -> PlaylistSong(playlistId = newId, songPath = p) }
                                dao.addSongsToPlaylist(refs)
                            }
                            Toast.makeText(
                                context,
                                context.getString(R.string.queue_saved_to_playlist, finalName),
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                ) { Text(stringResource(R.string.action_save)) }
            },
            dismissButton = {
                TextButton(onClick = { showSavePrompt = false }) {
                    Text(stringResource(R.string.action_cancel), maxLines = 1, softWrap = false)
                }
            }
        )
    }
}
