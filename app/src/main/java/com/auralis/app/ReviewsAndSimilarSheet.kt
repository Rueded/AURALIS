package com.auralis.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.LocalOverscrollConfiguration
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material.icons.rounded.QueuePlayNext
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * Wraps a LazyColumn so overscrolling upward at the very bottom reveals a crisp arrow pill;
 * releasing once past the threshold triggers [onLoadMore]. Also supports 1-tap click when idle at bottom.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PullUpLoadMoreContainer(
    listState: LazyListState,
    hasMore: Boolean,
    loadingMore: Boolean,
    onLoadMore: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    val triggerPx = with(density) { 44.dp.toPx() }
    val maxPullPx = with(density) { 92.dp.toPx() }
    // Synchronous pull distance so onPostScroll + onPreFling/onPostFling never race an async Animatable.snapTo!
    var rawPullPx by remember { mutableFloatStateOf(0f) }
    val animatedPullPx by animateFloatAsState(
        targetValue = rawPullPx,
        animationSpec = if (rawPullPx == 0f) spring(dampingRatio = 0.80f, stiffness = 420f) else tween(0),
        label = "pullUpSnap"
    )
    var crossedTrigger by remember { mutableStateOf(false) }

    val latestHasMore by rememberUpdatedState(hasMore)
    val latestLoading by rememberUpdatedState(loadingMore)
    val latestOnLoadMore by rememberUpdatedState(onLoadMore)
    val isListDragged by listState.interactionSource.collectIsDraggedAsState()

    fun finishPullAndMaybeLoad() {
        if (rawPullPx <= 0f) return
        val shouldLoad = rawPullPx >= triggerPx && latestHasMore && !latestLoading
        crossedTrigger = false
        rawPullPx = 0f
        if (shouldLoad) latestOnLoadMore()
    }

    // Safety net: if user pulls up slowly and lifts finger without generating fling velocity, still trigger cleanly!
    LaunchedEffect(isListDragged) {
        if (!isListDragged && rawPullPx > 0f) {
            finishPullAndMaybeLoad()
        }
    }

    val nestedConnection = remember(listState, triggerPx, maxPullPx) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (rawPullPx > 0f && available.y > 0f && source == NestedScrollSource.UserInput) {
                    val consumed = available.y.coerceAtMost(rawPullPx)
                    val next = (rawPullPx - consumed).coerceAtLeast(0f)
                    if (next < triggerPx) crossedTrigger = false
                    rawPullPx = next
                    return Offset(0f, consumed)
                }
                return Offset.Zero
            }

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput &&
                    available.y < 0f &&
                    !listState.canScrollForward &&
                    latestHasMore &&
                    !latestLoading
                ) {
                    val added = (-available.y) * 0.65f
                    val next = (rawPullPx + added).coerceIn(0f, maxPullPx)
                    if (!crossedTrigger && next >= triggerPx) {
                        crossedTrigger = true
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    } else if (crossedTrigger && next < triggerPx) {
                        crossedTrigger = false
                    }
                    rawPullPx = next
                    return Offset(0f, available.y)
                }
                return Offset.Zero
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (rawPullPx > 0f) {
                    finishPullAndMaybeLoad()
                    return available
                }
                return Velocity.Zero
            }

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                if (rawPullPx > 0f) {
                    finishPullAndMaybeLoad()
                }
                return Velocity.Zero
            }
        }
    }

    val pullPx = animatedPullPx
    val readyToRelease = rawPullPx >= triggerPx
    val arrowRotation by animateFloatAsState(
        targetValue = if (readyToRelease) 180f else 0f,
        animationSpec = tween(180),
        label = "pullArrowRot"
    )
    val atBottom by remember {
        derivedStateOf { !listState.canScrollForward && listState.layoutInfo.totalItemsCount > 0 }
    }

    // Disable Android 12+ StretchOverscroll inside this container so it never consumes bottom pull-up overscroll!
    CompositionLocalProvider(LocalOverscrollConfiguration provides null) {
        Box(modifier = modifier.nestedScroll(nestedConnection)) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .offset { IntOffset(0, -pullPx.roundToInt()) }
            ) {
                content()
            }

        // Pull-up / Loading indicator anchored cleanly at the bottom
        val showPill = pullPx > 4f || loadingMore || (atBottom && hasMore)
        if (showPill) {
            val primary = MaterialTheme.colorScheme.primary.ensureReadableOnDark()
            val labelText = when {
                loadingMore -> stringResource(R.string.loading_more_items)
                readyToRelease -> stringResource(R.string.release_to_load_more)
                else -> stringResource(R.string.pull_up_to_load_more)
            }
            val pillAlpha = when {
                loadingMore -> 1f
                pullPx > 4f -> (pullPx / triggerPx).coerceIn(0.45f, 1f)
                else -> 0.72f
            }
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = if (pullPx > 4f) 8.dp else 4.dp)
                    .graphicsLayer { alpha = pillAlpha }
                    .clip(CircleShape)
                    .background(Color(0xCC161922))
                    .border(0.5.dp, Color.White.copy(alpha = if (readyToRelease) 0.34f else 0.14f), CircleShape)
                    .clickable(enabled = hasMore && !loadingMore) { onLoadMore() }
                    .padding(horizontal = 12.dp, vertical = 6.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    if (loadingMore) {
                        CircularProgressIndicator(modifier = Modifier.size(13.dp), strokeWidth = 1.8.dp, color = primary)
                    } else {
                        Icon(
                            Icons.Filled.KeyboardArrowUp,
                            contentDescription = null,
                            tint = if (readyToRelease) primary else Color.White.copy(alpha = 0.82f),
                            modifier = Modifier
                                .size(16.dp)
                                .graphicsLayer { rotationZ = arrowRotation }
                        )
                    }
                    Text(
                        text = labelText,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = if (readyToRelease) FontWeight.SemiBold else FontWeight.Medium,
                        color = Color.White.copy(alpha = if (readyToRelease) 0.96f else 0.80f)
                    )
                }
            }
        } else if (atBottom && !hasMore) {
            Text(
                text = stringResource(R.string.all_items_loaded),
                style = MaterialTheme.typography.labelSmall,
                color = Color.White.copy(alpha = 0.42f),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 4.dp)
            )
        }
        }
    }
}

/**
 * Reusable Reviews & Similar list content with fast O(1) off-thread local library matching,
 * pull-up-at-bottom arrow loading, and Play Local + Play Next actions.
 */
@Composable
fun ReviewsAndSimilarContent(
    selectedTab: Int,
    audioPath: String,
    title: String,
    artist: String,
    durationMs: Long,
    allSongs: List<Song>,
    onPlayLocalSong: (Song) -> Unit,
    modifier: Modifier = Modifier,
    onPlayNextSong: ((Song) -> Unit)? = null,
    refreshTrigger: Int = 0,
    onSongPickedDismiss: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val uriHandler = LocalUriHandler.current
    val primary = MaterialTheme.colorScheme.primary.ensureReadableOnDark()
    val prefs = remember(context) { context.getSharedPreferences("MusicSyncPrefs", Context.MODE_PRIVATE) }
    val regionModePref = rememberPrefString(prefs, NeteaseMetadataRepository.PREF_METADATA_REGION_MODE, MetadataRegionMode.AUTO.prefValue)
    val isGlobal = remember(context, regionModePref) { NeteaseMetadataRepository.isGlobalRegion(context) }

    var artistBioMeta by remember(artist, isGlobal) {
        mutableStateOf(
            if (isGlobal) NeteaseMetadataRepository.peekCachedArtist(context, artist) else null
        )
    }
    var bioLoading by remember(artist, isGlobal) { mutableStateOf(false) }

    var comments by remember(audioPath) {
        mutableStateOf(NeteaseMetadataRepository.peekCached(context, audioPath)?.hotComments.orEmpty())
    }
    var similarSongs by remember(audioPath) {
        val m = NeteaseMetadataRepository.peekCached(context, audioPath)
        mutableStateOf(
            NeteaseMetadataRepository.filterSimilarSongs(
                m?.similarSongs.orEmpty(),
                title,
                artist,
                m?.songId ?: 0L
            )
        )
    }
    var initialLoading by remember(audioPath) {
        val m = NeteaseMetadataRepository.peekCached(context, audioPath)
        mutableStateOf(m == null || !m.commentsFetched || !m.similarFetched)
    }
    var hasMoreComments by remember(audioPath) { mutableStateOf(true) }
    var loadingMoreComments by remember(audioPath) { mutableStateOf(false) }
    var hasMoreSimilar by remember(audioPath) { mutableStateOf(true) }
    var loadingMoreSimilar by remember(audioPath) { mutableStateOf(false) }
    var triedSimilarSeeds by remember(audioPath) { mutableStateOf<Set<Long>>(emptySet()) }

    val commentListState = rememberLazyListState()
    val similarListState = rememberLazyListState()

    // Pre-match ALL similar songs ONCE off the main thread in O(N) instead of per-row Regex on scroll!
    val localMatches by produceState<Map<Long, Song>>(initialValue = emptyMap(), similarSongs, allSongs, audioPath) {
        value = if (similarSongs.isEmpty() || allSongs.isEmpty()) {
            emptyMap()
        } else {
            withContext(Dispatchers.Default) {
                NeteaseMetadataRepository.batchFindLocalMatches(
                    allSongs,
                    similarSongs,
                    excludeAudioPath = audioPath
                )
            }
        }
    }

    fun loadInitial(force: Boolean) {
        if (audioPath.isBlank()) return
        scope.launch {
            initialLoading = true
            val loaded = NeteaseMetadataRepository.loadReviewsAndSimilar(
                context = context,
                audioPath = audioPath,
                title = title,
                artist = artist,
                durationMs = durationMs,
                forceRefresh = force
            )
            comments = loaded?.hotComments.orEmpty()
            similarSongs = NeteaseMetadataRepository.filterSimilarSongs(
                loaded?.similarSongs.orEmpty(),
                title,
                artist,
                loaded?.songId ?: 0L
            )
            hasMoreComments = true
            hasMoreSimilar = true
            triedSimilarSeeds = emptySet()
            initialLoading = false
        }
    }

    fun fetchMoreComments() {
        if (loadingMoreComments || !hasMoreComments) return
        scope.launch {
            loadingMoreComments = true
            val (merged, more) = NeteaseMetadataRepository.loadMoreComments(
                context = context,
                audioPath = audioPath,
                offset = comments.size,
                limit = 20
            )
            if (merged.size > comments.size) comments = merged
            hasMoreComments = more && merged.size < 100
            loadingMoreComments = false
        }
    }

    fun fetchMoreSimilar() {
        if (loadingMoreSimilar || !hasMoreSimilar) return
        scope.launch {
            loadingMoreSimilar = true
            val (merged, usedSeed, more) = NeteaseMetadataRepository.loadMoreSimilarSongs(
                context = context,
                audioPath = audioPath,
                triedSeedIds = triedSimilarSeeds,
                currentTitle = title,
                currentArtist = artist
            )
            if (usedSeed != null) triedSimilarSeeds = triedSimilarSeeds + usedSeed
            val curSongId = NeteaseMetadataRepository.peekCached(context, audioPath)?.songId ?: 0L
            val filtered = NeteaseMetadataRepository.filterSimilarSongs(merged, title, artist, curSongId)
            if (filtered.size > similarSongs.size) similarSongs = filtered
            hasMoreSimilar = more
            loadingMoreSimilar = false
        }
    }

    LaunchedEffect(audioPath, artist, isGlobal) {
        if (isGlobal && artist.isNotBlank()) {
            val cachedArtist = NeteaseMetadataRepository.peekCachedArtist(context, artist)
            if (cachedArtist != null && cachedArtist.briefDesc.isNotBlank()) {
                artistBioMeta = cachedArtist
            } else {
                bioLoading = true
                artistBioMeta = NeteaseMetadataRepository.loadArtistDetail(context, artist)
                bioLoading = false
            }
        }
        val cached = NeteaseMetadataRepository.peekCached(context, audioPath)
        if (cached == null || !cached.commentsFetched || !cached.similarFetched) {
            loadInitial(force = false)
        } else {
            comments = cached.hotComments
            similarSongs = NeteaseMetadataRepository.filterSimilarSongs(
                cached.similarSongs,
                title,
                artist,
                cached.songId
            )
            initialLoading = false
        }
    }

    LaunchedEffect(refreshTrigger) {
        if (refreshTrigger > 0) {
            loadInitial(force = true)
            if (isGlobal && artist.isNotBlank()) {
                bioLoading = true
                artistBioMeta = NeteaseMetadataRepository.loadArtistDetail(context, artist, forceRefresh = true)
                bioLoading = false
            }
        }
    }

    Box(modifier = modifier.fillMaxWidth()) {
        if (initialLoading) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(modifier = Modifier.size(26.dp), strokeWidth = 2.4.dp, color = primary)
            }
        } else if (selectedTab == 0) {
            if (isGlobal && comments.isEmpty()) {
                val primaryArtistName = remember(artist) {
                    ArtistSplitter.split(artist).firstOrNull()?.trim().orEmpty().ifBlank { artist.trim() }
                }
                val bioText = artistBioMeta?.briefDesc.orEmpty()
                if (bioLoading && bioText.isBlank()) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.2.dp, color = primary)
                    }
                } else if (bioText.isNotBlank()) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        AuralisModalGroup {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = primaryArtistName,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Text(
                                        text = "Wikipedia",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = primary,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                                Text(
                                    text = bioText,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color.White.copy(alpha = 0.90f),
                                    lineHeight = 19.sp
                                )
                            }
                        }
                    }
                } else {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(
                            text = stringResource(R.string.artist_bio_empty),
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.White.copy(alpha = 0.62f)
                        )
                    }
                }
            } else if (comments.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = stringResource(R.string.reviews_empty),
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White.copy(alpha = 0.62f)
                    )
                }
            } else {
                PullUpLoadMoreContainer(
                    listState = commentListState,
                    hasMore = hasMoreComments,
                    loadingMore = loadingMoreComments,
                    onLoadMore = { fetchMoreComments() },
                    modifier = Modifier.fillMaxSize()
                ) {
                    LazyColumn(
                        state = commentListState,
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        contentPadding = PaddingValues(bottom = 36.dp)
                    ) {
                        items(comments, key = { it.id }) { comment ->
                            AuralisModalGroup(
                                onClick = {
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    cm.setPrimaryClip(ClipData.newPlainText("comment", comment.content))
                                    Toast.makeText(context, context.getString(R.string.comment_copied), Toast.LENGTH_SHORT).show()
                                }
                            ) {
                                Column(modifier = Modifier.padding(11.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            text = comment.userName,
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = Color.White.copy(alpha = 0.85f),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                        if (comment.likedCount > 0) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                                            ) {
                                                Icon(
                                                    Icons.Filled.ThumbUp,
                                                    null,
                                                    tint = primary,
                                                    modifier = Modifier.size(11.dp)
                                                )
                                                Text(
                                                    text = formatLikeCount(comment.likedCount),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = Color.White.copy(alpha = 0.72f)
                                                )
                                            }
                                        }
                                    }
                                    Text(
                                        text = comment.content,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = Color.White.copy(alpha = 0.94f),
                                        lineHeight = 18.sp
                                    )
                                    if (comment.timeStr.isNotBlank()) {
                                        Text(
                                            text = comment.timeStr,
                                            style = MaterialTheme.typography.labelSmall,
                                            fontSize = 10.sp,
                                            color = Color.White.copy(alpha = 0.50f)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } else {
            if (similarSongs.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = stringResource(R.string.similar_empty),
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White.copy(alpha = 0.62f)
                    )
                }
            } else {
                PullUpLoadMoreContainer(
                    listState = similarListState,
                    hasMore = hasMoreSimilar,
                    loadingMore = loadingMoreSimilar,
                    onLoadMore = { fetchMoreSimilar() },
                    modifier = Modifier.fillMaxSize()
                ) {
                    LazyColumn(
                        state = similarListState,
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        contentPadding = PaddingValues(bottom = 36.dp)
                    ) {
                        items(similarSongs, key = { it.songId }, contentType = { "similar_song" }) { sim ->
                            val localMatch = localMatches[sim.songId]
                            AuralisModalGroup(
                                selected = localMatch != null,
                                onClick = {
                                    if (localMatch != null) {
                                        onPlayLocalSong(localMatch)
                                        onSongPickedDismiss?.invoke()
                                    } else {
                                        val targetUrl = when {
                                            sim.externalUrl.isNotBlank() -> sim.externalUrl
                                            isGlobal -> "https://music.youtube.com/search?q=${
                                                java.net.URLEncoder.encode("${sim.artist} ${sim.title}".trim(), "UTF-8")
                                            }"
                                            else -> "https://music.163.com/#/song?id=${sim.songId}"
                                        }
                                        runCatching { uriHandler.openUri(targetUrl) }
                                    }
                                }
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = sim.title,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = Color.White,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = listOf(sim.artist, sim.album).filter { it.isNotBlank() }.joinToString(" · "),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = Color.White.copy(alpha = 0.66f),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    if (localMatch != null) {
                                        if (onPlayNextSong != null) {
                                            Box(
                                                modifier = Modifier
                                                    .size(30.dp)
                                                    .clip(CircleShape)
                                                    .background(Color.White.copy(alpha = 0.12f))
                                                    .border(0.5.dp, Color.White.copy(alpha = 0.22f), CircleShape)
                                                    .clickable { onPlayNextSong(localMatch) },
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Icon(
                                                    Icons.Rounded.QueuePlayNext,
                                                    contentDescription = stringResource(R.string.action_play_next),
                                                    tint = Color.White,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                            }
                                        }
                                        Row(
                                            modifier = Modifier
                                                .clip(CircleShape)
                                                .background(primary.copy(alpha = 0.24f))
                                                .border(0.6.dp, primary.copy(alpha = 0.50f), CircleShape)
                                                .padding(horizontal = 9.dp, vertical = 5.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(3.dp)
                                        ) {
                                            Icon(Icons.Filled.PlayArrow, null, tint = Color.White, modifier = Modifier.size(14.dp))
                                            Text(
                                                text = stringResource(R.string.similar_in_library),
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.SemiBold,
                                                color = Color.White
                                            )
                                        }
                                    } else {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Text(
                                                text = stringResource(R.string.similar_not_in_library),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = Color.White.copy(alpha = 0.52f)
                                            )
                                            Icon(
                                                Icons.AutoMirrored.Filled.OpenInNew,
                                                null,
                                                tint = Color.White.copy(alpha = 0.52f),
                                                modifier = Modifier.size(14.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun ReviewsAndSimilarSheet(
    audioPath: String,
    title: String,
    artist: String,
    durationMs: Long,
    allSongs: List<Song>,
    onPlayLocalSong: (Song) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    onPlayNextSong: ((Song) -> Unit)? = null
) {
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("MusicSyncPrefs", Context.MODE_PRIVATE) }
    val regionModePref = rememberPrefString(prefs, NeteaseMetadataRepository.PREF_METADATA_REGION_MODE, MetadataRegionMode.AUTO.prefValue)
    val isGlobal = remember(context, regionModePref) { NeteaseMetadataRepository.isGlobalRegion(context) }
    var selectedTab by remember(isGlobal) { mutableIntStateOf(if (isGlobal) 1 else 0) }
    var refreshTrigger by remember { mutableIntStateOf(0) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 280.dp, max = 500.dp)
            .padding(horizontal = 16.dp, vertical = 14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.reviews_similar_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White.copy(alpha = 0.66f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.10f))
                    .clickable { refreshTrigger++ },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Filled.Refresh,
                    contentDescription = stringResource(R.string.action_refresh),
                    tint = Color.White.copy(alpha = 0.88f),
                    modifier = Modifier.size(18.dp)
                )
            }
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.10f))
                    .clickable(onClick = onClose),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Filled.Close,
                    contentDescription = stringResource(R.string.action_close),
                    tint = Color.White.copy(alpha = 0.88f),
                    modifier = Modifier.size(18.dp)
                )
            }
        }

        Spacer(Modifier.height(12.dp))

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AuralisChip(
                label = stringResource(if (isGlobal) R.string.reviews_tab_artist_bio else R.string.reviews_tab_hot),
                selected = selectedTab == 0,
                onClick = { selectedTab = 0 }
            )
            AuralisChip(
                label = stringResource(R.string.reviews_tab_similar),
                selected = selectedTab == 1,
                onClick = { selectedTab = 1 }
            )
        }

        Spacer(Modifier.height(12.dp))

        ReviewsAndSimilarContent(
            selectedTab = selectedTab,
            audioPath = audioPath,
            title = title,
            artist = artist,
            durationMs = durationMs,
            allSongs = allSongs,
            onPlayLocalSong = onPlayLocalSong,
            onPlayNextSong = onPlayNextSong,
            refreshTrigger = refreshTrigger,
            onSongPickedDismiss = onClose,
            modifier = Modifier.fillMaxWidth().weight(1f)
        )
    }
}

private fun formatLikeCount(count: Int): String = when {
    count >= 10000 -> String.format(java.util.Locale.ROOT, "%.1fw", count / 10000f)
    count >= 1000 -> String.format(java.util.Locale.ROOT, "%.1fk", count / 1000f)
    else -> count.toString()
}
