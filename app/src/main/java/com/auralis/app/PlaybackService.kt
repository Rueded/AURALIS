package com.auralis.app

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioMixerAttributes
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.annotation.OptIn
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.audio.AudioRendererEventListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.session.BitmapLoader
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.guava.future
import kotlinx.coroutines.launch
import java.net.URLEncoder
import java.nio.ByteBuffer

@OptIn(UnstableApi::class)
@UnstableApi
class PlaybackService : MediaLibraryService() {

    // Service 不受 MainActivity.attachBaseContext 影响（它是独立的组件，
    // 不会因为 Activity.recreate() 就跟着重建）——Android Auto 浏览树标签、
    // USB Bit-perfect/声学鉴定这些从 Service 里直接 getString(...) 出来的文案，
    // 如果不在这里也做一次同样的 Context 包装，就会一直显示系统默认语言。
    override fun attachBaseContext(newBase: Context) {
        val lang = LocalizationManager.readSavedLanguage(newBase)
        super.attachBaseContext(LocalizationManager.wrapContext(newBase, lang))
    }

    // ─────────────────────────────────────────────────────────
    // Companion
    // ─────────────────────────────────────────────────────────

    data class BitPerfectStatus(
        val active: Boolean = false,
        val deviceName: String = "",
        val requestedSampleRate: Int = 0,
        val requestedBitDepth: Int = 0,
        val appliedSampleRate: Int = 0,
        val appliedBitDepth: Int = 0,
        val appliedEncoding: Int = AudioFormat.ENCODING_INVALID,
        val sinkSampleRate: Int = 0,
        val sinkEncoding: Int = C.ENCODING_INVALID,
        val formatMatched: Boolean = true
    )

    data class OutputDiagnostics(
        val outputDeviceName: String = "",
        val outputDeviceTypeLabel: String = "",
        val supportedRatesSummary: String = "",
        val supportedBitsSummary: String = "",
        val hasUsbDac: Boolean = false,
        val usbBitPerfectProfilesSummary: String = "",
        val bitPerfectApiSupported: Boolean = Build.VERSION.SDK_INT >= 34,
        val offloadRequested: Boolean = false,
        val offloadHardwareActive: Boolean = false,
        val offloadCodecSupported: Boolean? = null,
        val sinkSampleRate: Int = 0,
        val sinkEncodingLabel: String = ""
    )

    companion object {
        var audioSessionId: Int = 0
        var instance: PlaybackService? = null

        private val _bitPerfectState = MutableStateFlow(false)
        val bitPerfectState: StateFlow<Boolean> = _bitPerfectState.asStateFlow()

        private val _bitPerfectStatus = MutableStateFlow(BitPerfectStatus())
        val bitPerfectStatus: StateFlow<BitPerfectStatus> = _bitPerfectStatus.asStateFlow()

        private val _offloadState = MutableStateFlow(false)
        val offloadState: StateFlow<Boolean> = _offloadState.asStateFlow()

        private val _offloadHardwareActive = MutableStateFlow(false)
        val offloadHardwareActive: StateFlow<Boolean> = _offloadHardwareActive.asStateFlow()

        private val _dsdRenderInfo = MutableStateFlow(DsdRenderInfo())
        val dsdRenderInfo: StateFlow<DsdRenderInfo> = _dsdRenderInfo.asStateFlow()

        private val _audioSessionIdState = MutableStateFlow(0)
        val audioSessionIdState: StateFlow<Int> = _audioSessionIdState.asStateFlow()

        @Volatile var isCrossfading = false
        @Volatile var targetVolume = 1.0f
        /** 睡眠定时"听完当前这首再停"：置为 true 后，当前歌曲播完就暂停，不再进入下一首（也不再淡入淡出 / 智能切歌）。 */
        @Volatile var pauseAfterCurrentRequested = false

        // Android Auto 浏览树节点 ID
        const val ROOT_ID          = "root"
        const val NODE_ALL         = "node_all"
        const val NODE_FAVORITES   = "node_favorites"
        const val NODE_RECENT      = "node_recent"
        const val NODE_PLAYLISTS   = "node_playlists"

        // 播放队列/进度记忆（关 App 后恢复上次播放）
        private const val PLAYBACK_STATE_PREFS = "PlaybackStatePrefs"
        private const val KEY_QUEUE_PATHS = "queue_paths"       // JSON array of song.data 路径，按队列顺序
        private const val KEY_QUEUE_INDEX = "queue_index"       // 当前播放到第几首（对应上面数组的下标）
        private const val KEY_QUEUE_POSITION_MS = "queue_position_ms"
        private const val KEY_SHUFFLE_ENABLED = "queue_shuffle_enabled"
        private const val KEY_REPEAT_MODE = "queue_repeat_mode"
    }

    // ─────────────────────────────────────────────────────────
    // 字段
    // ─────────────────────────────────────────────────────────

    private var mediaSession: MediaLibrarySession? = null
    private lateinit var audioManager: AudioManager
    @Volatile private var isCurrentlyBitPerfect: Boolean = false
    @Volatile private var isCurrentlyOffload: Boolean = false
    @Volatile private var desiredBitPerfect: Boolean = false
    @Volatile private var activeMixerDeviceId: Int = -1
    @Volatile private var activeMixerRate: Int = 0
    @Volatile private var activeMixerEncoding: Int = AudioFormat.ENCODING_INVALID
    @Volatile private var currentSinkSampleRate: Int = 0
    @Volatile private var currentSinkEncoding: Int = C.ENCODING_INVALID
    @Volatile private var currentTrackPath: String = ""
    @Volatile private var activeFloatOutput: Boolean = false
    @Volatile private var p1OffloadActive: Boolean = false
    @Volatile private var p2OffloadActive: Boolean = false
    private lateinit var sharedAudioAttributes: AudioAttributes

    private val usbDeviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
            if (!desiredBitPerfect) return
            if (addedDevices.any { it.type == AudioDeviceInfo.TYPE_USB_DEVICE || it.type == AudioDeviceInfo.TYPE_USB_HEADSET }) {
                Log.i("Auralis-BitPerfect", "检测到 USB DAC 接入，重新协商 Bit-perfect")
                negotiateBitPerfectForPath(currentTrackPath, showToast = true)
            }
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {
            val removedIds = removedDevices.map { it.id }.toSet()
            if (activeMixerDeviceId in removedIds || findUsbDac() == null) {
                isCurrentlyBitPerfect = false
                _bitPerfectState.value = false
                activeMixerDeviceId = -1
                activeMixerRate = 0
                activeMixerEncoding = AudioFormat.ENCODING_INVALID
                _bitPerfectStatus.value = BitPerfectStatus()
            }
        }
    }

    internal var player: ExoPlayer? = null
    internal var player2: ExoPlayer? = null
    internal var isUsingPlayer2 = false

    private val serviceScope = CoroutineScope(Dispatchers.IO)
    private var systemLyricsOverlay: SystemLyricsOverlay? = null
    private var isShadowPreloading = false
    private var preloadedNextIndex = -1

    // EQ
    private var equalizer: android.media.audiofx.Equalizer? = null
    private var bassBoost: android.media.audiofx.BassBoost? = null
    private var loudnessEnhancer: android.media.audiofx.LoudnessEnhancer? = null

    private val crossfadeHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val crossfadeCheckRunnable = object : Runnable {
        override fun run() {
            try {
                checkSmartCut()
                checkCrossfadeTransition()
            } catch (e: Exception) {
                Log.e("Auralis-Fade", "轮询引擎崩溃: ${e.message}", e)
            } finally {
                // 智能切歌开着、且已经接近歌尾时，轮询加快到 100ms，切得更准
                crossfadeHandler.postDelayed(this, if (smartCutNearEnd) 100L else 500L)
            }
        }
    }

    // ─────────────────────────────────────────────────────────
    // 生命周期
    // ─────────────────────────────────────────────────────────

    override fun onCreate() {
        super.onCreate()
        instance = this
        isCrossfading = false
        isUsingPlayer2 = false
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager

        val prefs = getSharedPreferences("MusicSyncPrefs", Context.MODE_PRIVATE)
        val wantBitPerfect = prefs.getBoolean("enable_bit_perfect", false)
        desiredBitPerfect = wantBitPerfect
        activeFloatOutput = resolveShouldUseFloatOutput()

        sharedAudioAttributes = AudioAttributes.Builder()
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .setUsage(C.USAGE_MEDIA)
            .setSpatializationBehavior(C.SPATIALIZATION_BEHAVIOR_AUTO)
            .build()

        val loadControl1 = DefaultLoadControl.Builder()
            .setBufferDurationsMs(50000, 100000, 2500, 5000).build()
        val loadControl2 = DefaultLoadControl.Builder()
            .setBufferDurationsMs(50000, 100000, 2500, 5000).build()

        player  = createPlayer(createRenderersFactory(activeFloatOutput, isSecondPlayer = false), sharedAudioAttributes, loadControl1)
        player2 = createPlayer(createRenderersFactory(activeFloatOutput, isSecondPlayer = true), sharedAudioAttributes, loadControl2)

        val builtPlayer = player!!
        attachPlayerListeners(builtPlayer, player2)

        // 封面异步加载完成后刷新小组件（修复切歌时小组件一直显示空封面的竞态）。
        // 必须在主线程 collect：updateWidgetState 要读 ExoPlayer，ExoPlayer 只能在创建它的
        // 主线程访问，放在 serviceScope（IO 线程）里读会直接抛"wrong thread"、刷新全部失败。
        serviceScope.launch(Dispatchers.Main) {
            PlayerStateHolder.coverBitmap.collect { bitmap ->
                if (bitmap != null) updateWidgetState()
            }
        }

        audioSessionId = builtPlayer.audioSessionId
        _audioSessionIdState.value = audioSessionId

        // 初始化 EQ
        initEqualizer(audioSessionId)

        val wantOffload = if (wantBitPerfect) {
            if (prefs.getBoolean("enable_offload", false)) {
                prefs.edit().putBoolean("enable_offload", false).apply()
            }
            false
        } else {
            prefs.getBoolean("enable_offload", false)
        }
        applyOffloadSetting(wantOffload)
        applyUsbBitPerfectSetting(wantBitPerfect)
        audioManager.registerAudioDeviceCallback(usbDeviceCallback, crossfadeHandler)

        val sessionActivityIntent = Intent(this, MainActivity::class.java).apply {
            action = "OPEN_PLAYER_FULLSCREEN"
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val sessionActivityPendingIntent = PendingIntent.getActivity(
            this, 0, sessionActivityIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        // MediaLibrarySession（兼容 Android Auto）
        mediaSession = MediaLibrarySession.Builder(this, builtPlayer, CustomSessionCallback())
            .setSessionActivity(sessionActivityPendingIntent)
            .setBitmapLoader(LocalOnlyBitmapLoader())
            .build()

        val notificationProvider = object : DefaultMediaNotificationProvider(this) {
            override fun getMediaButtons(
                session: MediaSession,
                playerCommands: Player.Commands,
                customLayout: ImmutableList<CommandButton>,
                showPauseButton: Boolean
            ): ImmutableList<CommandButton> {
                return ImmutableList.copyOf(
                    super.getMediaButtons(session, playerCommands, customLayout, showPauseButton)
                        .filter {
                            it.playerCommand != Player.COMMAND_SEEK_FORWARD &&
                                    it.playerCommand != Player.COMMAND_SEEK_BACK
                        }
                )
            }
        }
        notificationProvider.setSmallIcon(R.drawable.ic_notification_logo)
        setMediaNotificationProvider(notificationProvider)

        crossfadeHandler.post(crossfadeCheckRunnable)

        // 系统级悬浮歌词（切到别的应用也能看）。每次都取会话当前的播放器，
        // 这样淡入淡出换了播放器实例之后进度也不会错
        PlayerStateHolder.setLyricsOverlayEnabled(prefs.getBoolean("lyrics_overlay_enabled", false))
        systemLyricsOverlay = SystemLyricsOverlay(this) { mediaSession?.player }.also { it.start() }

        // 恢复上次关闭前的播放队列/进度
        restorePlaybackState()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? = mediaSession

    override fun onTaskRemoved(rootIntent: Intent?) {
        // 用户从最近任务里划掉 App 时，onDestroy 不一定会被系统立刻调用，
        // 这里兜底先把当前真正活跃播放器的队列/进度存一份，防止真被系统回收时丢状态。
        savePlaybackState(getActivePlayer())
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        savePlaybackState(getActivePlayer())
        instance = null
        crossfadeHandler.removeCallbacksAndMessages(null) // 轮询 + 还没执行的延迟换播放器/渐变，一起取消
        try { audioManager.unregisterAudioDeviceCallback(usbDeviceCallback) } catch (_: Exception) {}
        systemLyricsOverlay?.stop(); systemLyricsOverlay = null
        tryDisableUsbBitPerfect(showToast = false)
        // 释放 EQ
        equalizer?.release(); equalizer = null
        bassBoost?.release(); bassBoost = null
        loudnessEnhancer?.release(); loudnessEnhancer = null
        mediaSession?.player?.release()
        mediaSession?.release()
        mediaSession = null
        player?.release()
        player2?.release()
        player = null
        player2 = null
        super.onDestroy()
    }

    // ─────────────────────────────────────────────────────────
    // Android Auto 浏览树回调
    // ─────────────────────────────────────────────────────────

    private inner class CustomSessionCallback : MediaLibrarySession.Callback {

        override fun onGetLibraryRoot(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            params: MediaLibraryService.LibraryParams?
        ): ListenableFuture<LibraryResult<MediaItem>> {
            return Futures.immediateFuture(
                LibraryResult.ofItem(buildBrowsableItem(ROOT_ID, "Auralis", null), params)
            )
        }

        override fun onGetChildren(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            parentId: String,
            page: Int,
            pageSize: Int,
            params: MediaLibraryService.LibraryParams?
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
            return serviceScope.future {
                try {
                    val items: List<MediaItem> = when (parentId) {
                        ROOT_ID        -> buildRootChildren()
                        NODE_ALL       -> buildAllSongs()
                        NODE_FAVORITES -> buildFavorites()
                        NODE_RECENT    -> buildRecentSongs()
                        NODE_PLAYLISTS -> buildPlaylistNodes()
                        else -> {
                            if (parentId.startsWith("playlist_")) {
                                val id = parentId.removePrefix("playlist_").toLongOrNull()
                                if (id != null) buildPlaylistSongs(id) else emptyList()
                            } else emptyList()
                        }
                    }
                    LibraryResult.ofItemList(ImmutableList.copyOf(items), params)
                } catch (e: Exception) {
                    Log.e("PlaybackService", "Auto 浏览树加载失败: ${e.message}")
                    LibraryResult.ofItemList(ImmutableList.of(), params)
                }
            }
        }

        override fun onGetItem(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            mediaId: String
        ): ListenableFuture<LibraryResult<MediaItem>> {
            return serviceScope.future {
                val dao = AppDatabase.getDatabase(this@PlaybackService).songDao()
                val song = dao.getSongByPath(mediaId)
                if (song != null) LibraryResult.ofItem(buildPlayableItem(song), null)
                else LibraryResult.ofError(androidx.media3.session.SessionError.ERROR_BAD_VALUE)
            }
        }
    }

    // ─────────────────────────────────────────────────────────
    // Auto 浏览树构建
    // ─────────────────────────────────────────────────────────

    private fun buildRootChildren(): List<MediaItem> = listOf(
        buildBrowsableItem(NODE_ALL,       getString(R.string.tab_all_songs),    null),
        buildBrowsableItem(NODE_FAVORITES, getString(R.string.browse_favorites),  null),
        buildBrowsableItem(NODE_RECENT,    getString(R.string.tab_recent),    null),
        buildBrowsableItem(NODE_PLAYLISTS, getString(R.string.tab_playlists),    null)
    )

    private suspend fun buildAllSongs(): List<MediaItem> =
        AppDatabase.getDatabase(this).songDao().getAllSongs().first().map { buildPlayableItem(it) }

    private suspend fun buildFavorites(): List<MediaItem> =
        AppDatabase.getDatabase(this).songDao().getFavoriteSongs().first().map { buildPlayableItem(it) }

    private suspend fun buildRecentSongs(): List<MediaItem> =
        AppDatabase.getDatabase(this).songDao().getMostPlayedSongs().first().map { buildPlayableItem(it) }

    private suspend fun buildPlaylistNodes(): List<MediaItem> =
        AppDatabase.getDatabase(this).songDao().getAllPlaylists().first().map { pl ->
            buildBrowsableItem("playlist_${pl.id}", pl.name, null)
        }

    private suspend fun buildPlaylistSongs(playlistId: Long): List<MediaItem> =
        AppDatabase.getDatabase(this).songDao().getSongsInPlaylist(playlistId).first().map { buildPlayableItem(it) }

    // ─────────────────────────────────────────────────────────
    // 播放队列 / 进度 记忆（关 App 后恢复上次播放）
    // ─────────────────────────────────────────────────────────

    /** 把当前播放队列（歌曲路径列表 + 播放到第几首 + 播放到第几毫秒）存进 SharedPreferences。 */
    /**
     * 把当前播放状态同步给桌面小组件：标题/艺术家/播放中与否/封面。
     * 封面直接复用 PlayerStateHolder 里已经加载好的那份（Compose ImageBitmap 转普通 Bitmap），
     * 不重新发起一次网络/本地封面加载——同一份数据，没必要有第二条加载路径。
     */
    private fun updateWidgetState() {
        try {
            // 淡入淡出之后真正在播的是会话当前的播放器，不一定还是 player（第一个）
            val p = mediaSession?.player ?: player ?: return
            val metadata = p.mediaMetadata
            val hasActiveSession = p.mediaItemCount > 0
            val title = metadata.title?.toString() ?: ""
            val artist = metadata.artist?.toString() ?: ""
            val isPlaying = p.isPlaying
            // 封面走内存单例（Preferences 存不了 Bitmap），其余字段直接当参数传给
            // requestUpdate，由它写进 Glance 官方的 Preferences 状态容器——
            // 不再往 AuralisWidgetState 上塞普通 var 了，那正是之前界面死活不刷新的根源
            // 封面缩到 300px 以内再给小组件：RemoteViews 对 Bitmap 总内存有上限，大封面会让小组件整个渲染失败
            val rawBmp = PlayerStateHolder.coverBitmap.value?.asAndroidBitmap()
            AuralisWidgetState.coverBitmap = if (rawBmp != null && (rawBmp.width > 300 || rawBmp.height > 300)) {
                Bitmap.createScaledBitmap(rawBmp, 300, 300, true)
            } else rawBmp
            Log.d("Auralis-Playback", "updateWidgetState: isPlaying=$isPlaying title=$title hasSession=$hasActiveSession")
            AuralisWidgetUpdater.requestUpdate(this, title, artist, isPlaying, hasActiveSession)
        } catch (e: Exception) {
            Log.e("Auralis-Playback", "小组件状态更新失败", e)
        }
    }

    /** 获取当前真正处于主导/活跃地位的 ExoPlayer（避免双播放器淡入淡出切换后读错旧实例） */
    private fun getActivePlayer(): ExoPlayer? {
        val sessionP = mediaSession?.player as? ExoPlayer
        if (sessionP != null) return sessionP
        return if (isUsingPlayer2) (player2 ?: player) else (player ?: player2)
    }

    private fun savePlaybackState(targetPlayer: ExoPlayer? = null) {
        try {
            val p = targetPlayer ?: getActivePlayer() ?: return
            val count = p.mediaItemCount
            if (count == 0) return // 没有队列（比如从没放过歌），不覆盖上次保存的状态

            val pathsArray = org.json.JSONArray()
            for (i in 0 until count) {
                pathsArray.put(p.getMediaItemAt(i).mediaId)
            }

            getSharedPreferences(PLAYBACK_STATE_PREFS, Context.MODE_PRIVATE).edit()
                .putString(KEY_QUEUE_PATHS, pathsArray.toString())
                .putInt(KEY_QUEUE_INDEX, p.currentMediaItemIndex)
                .putLong(KEY_QUEUE_POSITION_MS, p.currentPosition.coerceAtLeast(0L))
                .putBoolean(KEY_SHUFFLE_ENABLED, p.shuffleModeEnabled)
                .putInt(KEY_REPEAT_MODE, p.repeatMode)
                .apply()
        } catch (e: Exception) {
            Log.e("Auralis-Playback", "保存播放队列失败", e)
        }
    }

    /**
     * App 重新启动、Service 重建时调用：把上次保存的队列恢复出来。
     * 只 setMediaItems + prepare，不自动 play()——恢复现场，但不要吓到用户突然自己放起歌来。
     */
    private fun restorePlaybackState() {
        val prefs = getSharedPreferences(PLAYBACK_STATE_PREFS, Context.MODE_PRIVATE)
        val pathsJson = prefs.getString(KEY_QUEUE_PATHS, null) ?: return
        val savedIndex = prefs.getInt(KEY_QUEUE_INDEX, 0)
        val savedPosition = prefs.getLong(KEY_QUEUE_POSITION_MS, 0L)
        val savedShuffle = prefs.getBoolean(KEY_SHUFFLE_ENABLED, false)
        val savedRepeat = prefs.getInt(KEY_REPEAT_MODE, Player.REPEAT_MODE_OFF)

        serviceScope.launch {
            try {
                val pathsArray = org.json.JSONArray(pathsJson)
                val paths = (0 until pathsArray.length()).map { pathsArray.getString(it) }
                if (paths.isEmpty()) return@launch

                val dao = AppDatabase.getDatabase(this@PlaybackService).songDao()
                // 按原顺序逐个查库；歌曲若已被删除/移动就跳过，同时记得同步修正下标
                val mediaItems = mutableListOf<MediaItem>()
                var adjustedIndex = savedIndex
                paths.forEachIndexed { i, path ->
                    val song = dao.getSongByPath(path)
                    if (song != null) {
                        mediaItems.add(buildPlayableItem(song))
                    } else if (i < savedIndex) {
                        adjustedIndex-- // 前面的歌被删了，下标要往前挪
                    }
                }
                if (mediaItems.isEmpty()) return@launch
                val safeIndex = adjustedIndex.coerceIn(0, mediaItems.size - 1)

                kotlinx.coroutines.withContext(Dispatchers.Main) {
                    val p = player ?: return@withContext
                    p.shuffleModeEnabled = savedShuffle
                    p.repeatMode = savedRepeat
                    p.setMediaItems(mediaItems, safeIndex, savedPosition)
                    p.prepare()
                    // 特意不调用 p.play()：只恢复现场，播放与否交给用户自己按
                }
            } catch (e: Exception) {
                Log.e("Auralis-Playback", "恢复播放队列失败", e)
            }
        }
    }

    private fun buildPlayableItem(song: Song): MediaItem {
        val artworkUri = Uri.parse(
            "auralis://cover?path=" + URLEncoder.encode(song.data, "UTF-8")
        )
        return MediaItem.Builder()
            .setMediaId(song.data)
            .setUri(song.data)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(song.title)
                    .setArtist(song.artist)
                    .setAlbumTitle(song.album)
                    .setArtworkUri(artworkUri)
                    .setIsPlayable(true)
                    .setIsBrowsable(false)
                    .build()
            ).build()
    }

    private fun buildBrowsableItem(id: String, title: String, subtitle: String?): MediaItem =
        MediaItem.Builder()
            .setMediaId(id)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(title)
                    .setSubtitle(subtitle)
                    .setIsPlayable(false)
                    .setIsBrowsable(true)
                    .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_MIXED)
                    .build()
            ).build()

    // ─────────────────────────────────────────────────────────
    // Equalizer
    // ─────────────────────────────────────────────────────────

    fun initEqualizer(sessionId: Int) {
        if (sessionId == 0) return
        if (isCurrentlyOffload || desiredBitPerfect) {
            releaseEqualizerEffects()
            return
        }
        try {
            val prefs = getSharedPreferences("MusicSyncPrefs", Context.MODE_PRIVATE)
            val eqEnabled = prefs.getBoolean("eq_enabled", false)
            val bbEnabled = prefs.getBoolean("bass_boost_enabled", false)
            val ldEnabled = prefs.getBoolean("loudness_enabled", false)

            releaseEqualizerEffects()
            val peqAttached = ParametricEqEngine.attach(this, sessionId, bypassForDspDirect = false)
            equalizer = if (!peqAttached) android.media.audiofx.Equalizer(0, sessionId).apply { enabled = eqEnabled } else null
            bassBoost = android.media.audiofx.BassBoost(0, sessionId).apply { enabled = bbEnabled }
            loudnessEnhancer = android.media.audiofx.LoudnessEnhancer(sessionId).apply { enabled = ldEnabled }
            restoreEqSettings()
            Log.d("PlaybackService", "EQ 初始化成功 sessionId=$sessionId peq=$peqAttached")
        } catch (e: Exception) {
            Log.e("PlaybackService", "EQ 初始化失败: ${e.message}")
        }
    }

    private fun releaseEqualizerEffects() {
        ParametricEqEngine.release()
        try { equalizer?.release() } catch (_: Exception) {}
        try { bassBoost?.release() } catch (_: Exception) {}
        try { loudnessEnhancer?.release() } catch (_: Exception) {}
        equalizer = null
        bassBoost = null
        loudnessEnhancer = null
    }

    private fun restoreEqSettings() {
        val prefs = getSharedPreferences("MusicSyncPrefs", Context.MODE_PRIVATE)
        val eq = equalizer ?: return

        val eqEnabled = prefs.getBoolean("eq_enabled", false)
        eq.enabled = eqEnabled
        if (eqEnabled) {
            val saved = prefs.getString("eq_bands", null)
            if (saved != null) {
                val levels = saved.split(",")
                val numBands = eq.numberOfBands.toInt()
                for (i in 0 until minOf(levels.size, numBands)) {
                    try { eq.setBandLevel(i.toShort(), levels[i].trim().toShort()) } catch (_: Exception) {}
                }
            }
        }

        val bbEnabled = prefs.getBoolean("bass_boost_enabled", false)
        bassBoost?.enabled = bbEnabled
        if (bbEnabled) {
            try { bassBoost?.setStrength(prefs.getInt("bass_boost_strength", 500).toShort()) } catch (_: Exception) {}
        }

        val ldEnabled = prefs.getBoolean("loudness_enabled", false)
        loudnessEnhancer?.enabled = ldEnabled
        if (ldEnabled) {
            try { loudnessEnhancer?.setTargetGain(prefs.getInt("loudness_gain", 0)) } catch (_: Exception) {}
        }
    }




    // ─────────────────────────────────────────────────────────
    // Crossfade
    // ─────────────────────────────────────────────────────────

    private fun currentDsdOutputMode(): DsdOutputMode {
        val pref = getSharedPreferences("MusicSyncPrefs", Context.MODE_PRIVATE)
            .getString("dsd_output_mode", "auto")
        return DsdOutputMode.fromPref(pref)
    }

    private fun resolveShouldUseFloatOutput(): Boolean {
        val pref = getSharedPreferences("MusicSyncPrefs", Context.MODE_PRIVATE)
            .getString("pcm_output_precision", "safe16")
        return when (pref) {
            "float32" -> true
            // Bit-perfect 生效时保持整数输出，避免 24-bit 数据（含 DoP）被转成 float
            "auto" -> !desiredBitPerfect && findUsbDac() != null
            else -> false
        }
    }

    private fun isBitPerfectReadyForDoP(dopRate: Int): Boolean {
        if (!desiredBitPerfect || !isCurrentlyBitPerfect) return false
        if (activeFloatOutput) return false
        if (activeMixerRate != dopRate) return false
        return activeMixerEncoding == AudioFormat.ENCODING_PCM_24BIT_PACKED ||
            activeMixerEncoding == AudioFormat.ENCODING_PCM_32BIT
    }

    // DoP 开始前的音量与音效状态，DoP 结束时恢复
    private var dopOverrideActive = false
    private var savedDopTrackPath = ""
    private var savedTargetVolume = 1.0f
    private var savedEqEnabled = false
    private var savedBassEnabled = false
    private var savedLoudEnabled = false

    private fun ensureUnityGainForDoP() {
        val dopPath = currentTrackPath
        crossfadeHandler.post {
            try {
                if (!dopOverrideActive) {
                    dopOverrideActive = true
                    savedTargetVolume = targetVolume
                    savedEqEnabled = equalizer?.enabled == true
                    savedBassEnabled = bassBoost?.enabled == true
                    savedLoudEnabled = loudnessEnhancer?.enabled == true
                }
                savedDopTrackPath = dopPath
                targetVolume = 1.0f
                player?.volume = 1.0f
                player2?.volume = 1.0f
                ParametricEqEngine.setBypassed(true)
                if (equalizer?.enabled == true) equalizer?.enabled = false
                if (bassBoost?.enabled == true) bassBoost?.enabled = false
                if (loudnessEnhancer?.enabled == true) loudnessEnhancer?.enabled = false
            } catch (_: Exception) {}
        }
    }

    private fun restoreAfterDoP() {
        crossfadeHandler.post {
            try {
                if (!dopOverrideActive) return@post
                dopOverrideActive = false
                // 仅在同一首曲目内退出 DoP 时恢复旧音量，避免覆盖已切换到新曲目的 ReplayGain 增益
                if (currentTrackPath == savedDopTrackPath) {
                    targetVolume = savedTargetVolume
                    if (!isCrossfading) {
                        player?.volume = savedTargetVolume
                        player2?.volume = savedTargetVolume
                    }
                }
                savedDopTrackPath = ""
                ParametricEqEngine.setBypassed(false, this@PlaybackService)
                if (savedEqEnabled) equalizer?.enabled = true
                if (savedBassEnabled) bassBoost?.enabled = true
                if (savedLoudEnabled) loudnessEnhancer?.enabled = true
            } catch (_: Exception) {}
        }
    }

    private fun createExtractorsFactory(): ExtractorsFactory {
        val base = DefaultExtractorsFactory()
        return object : ExtractorsFactory {
            override fun createExtractors(): Array<Extractor> =
                base.createExtractors() + DsdExtractor()

            override fun createExtractors(
                uri: Uri,
                responseHeaders: MutableMap<String, MutableList<String>>
            ): Array<Extractor> = base.createExtractors(uri, responseHeaders) + DsdExtractor()
        }
    }

    private fun createRenderersFactory(enableFloat: Boolean, isSecondPlayer: Boolean): DefaultRenderersFactory {
        return object : DefaultRenderersFactory(this) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioOutputPlaybackParams: Boolean
            ): AudioSink {
                // ExoPlayer.addAudioOffloadListener 只会收到 onSleepingForOffloadChanged；
                // 真实 DSP 硬件接管回调 onOffloadedPlayback 必须挂到 DefaultAudioSink.Builder 上。
                val originalSink = DefaultAudioSink.Builder(context)
                    .setEnableFloatOutput(enableFloat)
                    .setEnableAudioTrackPlaybackParams(false)
                    .setExperimentalAudioOffloadListener(object : ExoPlayer.AudioOffloadListener {
                        override fun onOffloadedPlayback(isOffloadedPlayback: Boolean) {
                            if (isSecondPlayer) {
                                p2OffloadActive = isOffloadedPlayback
                                if (isUsingPlayer2) _offloadHardwareActive.value = isOffloadedPlayback
                            } else {
                                p1OffloadActive = isOffloadedPlayback
                                if (!isUsingPlayer2) _offloadHardwareActive.value = isOffloadedPlayback
                            }
                            Log.i(
                                "Auralis-Offload",
                                "${if (isSecondPlayer) "P2" else "P1"} sink hardware offload active=$isOffloadedPlayback"
                            )
                        }
                    })
                    .build()
                return VisualizerInterceptingAudioSink(originalSink, context) { sr, enc ->
                    currentSinkSampleRate = sr
                    currentSinkEncoding = enc
                    val st = _bitPerfectStatus.value
                    if (st.active) {
                        val encBits = encodingToBitDepth(enc)
                        val matched = (sr <= 0 || st.appliedSampleRate <= 0 || sr == st.appliedSampleRate) &&
                            (encBits <= 0 || st.appliedBitDepth <= 0 || encBits == st.appliedBitDepth)
                        _bitPerfectStatus.value = st.copy(
                            sinkSampleRate = sr,
                            sinkEncoding = enc,
                            formatMatched = matched
                        )
                    }
                    Log.i("Auralis-BitPerfect", "AudioSink.configure: sr=${sr}Hz, pcmEnc=$enc (${encodingLabel(enc)}), mixerRate=$activeMixerRate, mixerEnc=$activeMixerEncoding, float=$enableFloat")
                }
            }

            override fun buildAudioRenderers(
                context: Context,
                extensionRendererMode: Int,
                mediaCodecSelector: MediaCodecSelector,
                enableDecoderFallback: Boolean,
                audioSink: AudioSink,
                eventHandler: android.os.Handler,
                eventListener: AudioRendererEventListener,
                out: ArrayList<Renderer>
            ) {
                super.buildAudioRenderers(
                    context,
                    extensionRendererMode,
                    mediaCodecSelector,
                    enableDecoderFallback,
                    audioSink,
                    eventHandler,
                    eventListener,
                    out
                )
                out.add(
                    DsdAudioRenderer(
                        eventHandler = eventHandler,
                        eventListener = eventListener,
                        audioSink = audioSink,
                        dsdModeProvider = { currentDsdOutputMode() },
                        isBitPerfectDoPReady = { dopRate -> isBitPerfectReadyForDoP(dopRate) },
                        onRenderInfoChanged = { info ->
                            _dsdRenderInfo.value = info
                            if (info.isDop) ensureUnityGainForDoP() else restoreAfterDoP()
                        }
                    )
                )
            }
        }.setEnableAudioFloatOutput(enableFloat)
    }

    private fun attachPlayerListeners(p1: ExoPlayer, p2: ExoPlayer?) {
        p1.addListener(object : Player.Listener {
            override fun onAudioSessionIdChanged(sessionId: Int) {
                if (!isUsingPlayer2) {
                    audioSessionId = sessionId
                    _audioSessionIdState.value = sessionId
                    initEqualizer(sessionId)
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (!isPlaying && !isCrossfading && !isUsingPlayer2) savePlaybackState(p1)
                updateWidgetState()
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                if (!isCrossfading && !isUsingPlayer2) savePlaybackState(p1)
                val newPath = mediaItem?.mediaId ?: ""
                if (newPath.isNotEmpty()) {
                    currentTrackPath = newPath
                    if (desiredBitPerfect) negotiateBitPerfectForPath(newPath, showToast = false)
                }
                updateWidgetState()
            }

            override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) {
                updateWidgetState()
            }
        })
        p2?.addListener(object : Player.Listener {
            override fun onAudioSessionIdChanged(sessionId: Int) {
                if (isUsingPlayer2) {
                    audioSessionId = sessionId
                    _audioSessionIdState.value = sessionId
                    initEqualizer(sessionId)
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (!isPlaying && !isCrossfading && isUsingPlayer2) savePlaybackState(p2)
                updateWidgetState()
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                if (!isCrossfading && isUsingPlayer2) savePlaybackState(p2)
                val newPath = mediaItem?.mediaId ?: ""
                if (newPath.isNotEmpty()) {
                    currentTrackPath = newPath
                    if (desiredBitPerfect) negotiateBitPerfectForPath(newPath, showToast = false)
                }
                updateWidgetState()
            }

            override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) { updateWidgetState() }
        })
    }

    private fun createPlayer(
        renderersFactory: DefaultRenderersFactory,
        audioAttributes: AudioAttributes,
        loadControl: DefaultLoadControl
    ): ExoPlayer {
        return ExoPlayer.Builder(this, renderersFactory)
            .setMediaSourceFactory(DefaultMediaSourceFactory(this, createExtractorsFactory()))
            .setAudioAttributes(audioAttributes, true)
            .setLoadControl(loadControl)
            .build()
    }

    fun applyDsdOutputMode(modePref: String) {
        getSharedPreferences("MusicSyncPrefs", Context.MODE_PRIVATE)
            .edit().putString("dsd_output_mode", modePref).apply()
        if (desiredBitPerfect && DsdParser.isDsdPath(CueSheetParser.sourcePath(currentTrackPath))) {
            negotiateBitPerfectForPath(currentTrackPath, showToast = true)
        }
        val active = getActivePlayer() ?: return
        if (DsdParser.isDsdPath(CueSheetParser.sourcePath(active.currentMediaItem?.mediaId ?: ""))) {
            val items = List(active.mediaItemCount) { active.getMediaItemAt(it) }
            val idx = active.currentMediaItemIndex.coerceAtLeast(0)
            val pos = active.currentPosition.coerceAtLeast(0L)
            val play = active.playWhenReady
            active.setMediaItems(items, idx, pos)
            active.prepare()
            active.playWhenReady = play
        }
    }

    fun applyPcmOutputPrecision(modePref: String) {
        getSharedPreferences("MusicSyncPrefs", Context.MODE_PRIVATE)
            .edit().putString("pcm_output_precision", modePref).apply()
        val targetFloat = resolveShouldUseFloatOutput()
        if (targetFloat == activeFloatOutput) return
        crossfadeHandler.post {
            if (desiredBitPerfect && DsdParser.isDsdPath(CueSheetParser.sourcePath(currentTrackPath))) {
                negotiateBitPerfectForPath(currentTrackPath, showToast = false)
            }
            rebuildPlayersForPrecision(targetFloat)
        }
    }

    fun inspectOutputDiagnostics(): OutputDiagnostics {
        val usbDac = findUsbDac()
        val outputs = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        val preferredOut = usbDac ?: outputs.firstOrNull {
            it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
        } ?: outputs.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER } ?: outputs.firstOrNull()

        val typeLabel = when (preferredOut?.type) {
            AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET -> "USB DAC"
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLE_HEADSET -> "Bluetooth"
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET -> "Wired"
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "Speaker"
            else -> "Audio Out"
        }
        val ratesStr = preferredOut?.sampleRates
            ?.toList()?.sorted()?.takeLast(5)?.joinToString("/") { "${it / 1000.0}k" }
            ?.ifBlank { "Auto" } ?: "Auto"
        val bitsStr = preferredOut?.encodings
            ?.toList()?.mapNotNull { enc -> encodingToBitDepth(enc).takeIf { it > 0 }?.let { "${it}bit" } }
            ?.distinct()?.joinToString("/")?.ifBlank { "16bit+" } ?: "16bit+"

        var codecOffloadOk: Boolean? = null
        val trackPath = CueSheetParser.sourcePath(currentTrackPath)
        if (Build.VERSION.SDK_INT >= 29 && trackPath.isNotBlank() && !DsdParser.isDsdPath(trackPath)) {
            try {
                val lower = trackPath.lowercase()
                val enc = when {
                    lower.endsWith(".mp3") -> AudioFormat.ENCODING_MP3
                    lower.endsWith(".aac") || lower.endsWith(".m4a") -> AudioFormat.ENCODING_AAC_LC
                    lower.endsWith(".opus") || lower.endsWith(".ogg") ->
                        if (Build.VERSION.SDK_INT >= 30) AudioFormat.ENCODING_OPUS else AudioFormat.ENCODING_INVALID
                    else -> AudioFormat.ENCODING_INVALID
                }
                val sr = currentSinkSampleRate.takeIf { it > 0 } ?: 44100
                val attr = android.media.AudioAttributes.Builder()
                    .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC)
                    .setUsage(android.media.AudioAttributes.USAGE_MEDIA).build()
                val fmt = if (enc != AudioFormat.ENCODING_INVALID) {
                    AudioFormat.Builder().setEncoding(enc).setSampleRate(sr).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build()
                } else null
                codecOffloadOk = if (fmt != null) {
                    if (Build.VERSION.SDK_INT >= 33) {
                        val directFlags = AudioManager.getDirectPlaybackSupport(fmt, attr)
                        (directFlags and AudioManager.DIRECT_PLAYBACK_OFFLOAD_SUPPORTED) != 0
                    } else {
                        AudioManager.isOffloadedPlaybackSupported(fmt, attr)
                    }
                } else {
                    // FLAC / WAV / APE 等无损格式通常不被系统压缩 Offload 接管
                    false
                }
                Log.i(
                    "Auralis-Offload",
                    "diag route=$typeLabel(${preferredOut?.productName}) file=${trackPath.substringAfterLast('/')} sr=$sr codecOffloadOk=$codecOffloadOk offloadReq=$isCurrentlyOffload hwActive=${_offloadHardwareActive.value}"
                )
            } catch (_: Exception) {}
        } else if (DsdParser.isDsdPath(trackPath)) {
            codecOffloadOk = false // DSD uses custom software FIR / DoP pipeline, never compressed Offload
        }

        var usbBpProfiles = ""
        if (usbDac != null && Build.VERSION.SDK_INT >= 34) {
            try {
                val bpMixers = audioManager.getSupportedMixerAttributes(usbDac)
                    .filter { it.mixerBehavior == AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT }
                usbBpProfiles = bpMixers.mapNotNull { m ->
                    val sr = m.format.sampleRate
                    val bd = encodingToBitDepth(m.format.encoding)
                    if (sr > 0) "${sr / 1000.0}k/${if (bd > 0) "${bd}b" else encodingLabel(m.format.encoding)}" else null
                }.distinct().take(6).joinToString(", ")
            } catch (_: Exception) {}
        }

        return OutputDiagnostics(
            outputDeviceName = preferredOut?.productName?.toString()?.ifBlank { typeLabel } ?: typeLabel,
            outputDeviceTypeLabel = typeLabel,
            supportedRatesSummary = ratesStr,
            supportedBitsSummary = bitsStr,
            hasUsbDac = usbDac != null,
            usbBitPerfectProfilesSummary = usbBpProfiles,
            bitPerfectApiSupported = Build.VERSION.SDK_INT >= 34,
            offloadRequested = isCurrentlyOffload,
            offloadHardwareActive = _offloadHardwareActive.value,
            offloadCodecSupported = codecOffloadOk,
            sinkSampleRate = currentSinkSampleRate,
            sinkEncodingLabel = if (currentSinkEncoding != C.ENCODING_INVALID) encodingLabel(currentSinkEncoding) else "—"
        )
    }

    private fun rebuildPlayersForPrecision(enableFloat: Boolean) {
        if (enableFloat == activeFloatOutput) return
        val oldActive = getActivePlayer() ?: return
        val items = List(oldActive.mediaItemCount) { oldActive.getMediaItemAt(it) }
        val idx = oldActive.currentMediaItemIndex.coerceAtLeast(0)
        val pos = oldActive.currentPosition.coerceAtLeast(0L)
        val play = oldActive.playWhenReady
        val shuffle = oldActive.shuffleModeEnabled
        val repeat = oldActive.repeatMode
        val params = oldActive.playbackParameters
        val vol = oldActive.volume

        activeFloatOutput = enableFloat
        p1OffloadActive = false
        p2OffloadActive = false
        _offloadHardwareActive.value = false
        val lc1 = DefaultLoadControl.Builder().setBufferDurationsMs(50000, 100000, 2500, 5000).build()
        val lc2 = DefaultLoadControl.Builder().setBufferDurationsMs(50000, 100000, 2500, 5000).build()
        val newP1 = createPlayer(createRenderersFactory(enableFloat, isSecondPlayer = false), sharedAudioAttributes, lc1)
        val newP2 = createPlayer(createRenderersFactory(enableFloat, isSecondPlayer = true), sharedAudioAttributes, lc2)

        newP1.shuffleModeEnabled = shuffle
        newP1.repeatMode = repeat
        newP1.playbackParameters = params
        newP1.volume = vol
        applyOffloadPreference(newP1, isCurrentlyOffload)
        applyOffloadPreference(newP2, isCurrentlyOffload)
        attachPlayerListeners(newP1, newP2)

        if (items.isNotEmpty()) {
            newP1.setMediaItems(items, idx.coerceIn(0, items.lastIndex), pos)
            newP1.prepare()
            newP1.playWhenReady = play
        }

        isUsingPlayer2 = false
        mediaSession?.player = newP1
        val oldP1 = player
        val oldP2 = player2
        player = newP1
        player2 = newP2
        audioSessionId = newP1.audioSessionId
        _audioSessionIdState.value = audioSessionId
        initEqualizer(audioSessionId)

        try { oldP1?.release() } catch (_: Exception) {}
        try { oldP2?.release() } catch (_: Exception) {}
    }

    // ── 淡入淡出状态机 ───────────────────────────────────────
    // IDLE    : 没有淡入淡出
    // PENDING : 已决定要淡入，正在等影子播放器缓冲好。这个阶段随时可以取消（比如用户又拖回前面了）
    // RUNNING : 已经换了播放器、音量渐变进行中。这个阶段不允许任何新的淡入淡出插进来
    private enum class FadePhase { IDLE, PENDING, RUNNING }
    private var fadePhase = FadePhase.IDLE
    private var fadeGeneration = 0
    private var pendingFadeListener: Player.Listener? = null
    private var pendingFadeShadow: ExoPlayer? = null
    private var pendingFadeFromId: String? = null
    private var lastFadeLogAt = 0L
    private val fadeTag = "Auralis-Fade"

    /** 日志里用 P1/P2 代替一长串对象地址，一眼看出是哪个播放器。 */
    private fun pid(p: Player?): String = when {
        p == null -> "null"
        p === player -> "P1"
        p === player2 -> "P2"
        else -> "?"
    }

    private fun setFadePhase(newPhase: FadePhase, why: String) {
        if (fadePhase != newPhase) {
            Log.i(fadeTag, "phase $fadePhase -> $newPhase ($why) usingP2=$isUsingPlayer2 session=${pid(mediaSession?.player)}")
        }
        fadePhase = newPhase
        isCrossfading = newPhase != FadePhase.IDLE
    }

    /** 取消一次还没真正开始的淡入淡出：摘掉等待缓冲的监听器、清空影子播放器、让过期回调作废。 */
    private fun cancelPendingCrossfade(shadow: ExoPlayer, why: String) {
        pendingFadeListener?.let { pendingFadeShadow?.removeListener(it) }
        pendingFadeListener = null; pendingFadeShadow = null; pendingFadeFromId = null
        fadeGeneration++
        isShadowPreloading = false
        try { shadow.pause(); shadow.stop(); shadow.clearMediaItems() } catch (e: Exception) {
            Log.e(fadeTag, "清理影子播放器失败: ${e.message}")
        }
        Log.w(fadeTag, "取消待定淡入淡出: $why")
        setFadePhase(FadePhase.IDLE, "cancel")
    }

    // ── 智能切歌：歌尾静音就直接切下一首 ─────────────────────────────────────
    @Volatile private var smartCutNearEnd = false

    /**
     * 返回"这首歌实际结束的位置（毫秒）"，即尾部静音开始处；
     * 开关没开 / 还没分析完 / 没有足够长的尾部静音 → 返回 -1。
     * 顺手把下一首也排进后台分析队列，切到下一首时结果已经好了。
     */
    private fun smartCutEndMs(mainPlayer: ExoPlayer, prefs: android.content.SharedPreferences): Long {
        if (!prefs.getBoolean("smart_cut_enabled", false)) return -1L
        val path = mainPlayer.currentMediaItem?.mediaId ?: return -1L
        val duration = mainPlayer.duration
        if (duration <= 0L) return -1L
        val thresholdDb = prefs.getFloat("smart_cut_threshold_db", -60f)
        val minSilenceMs = prefs.getInt("smart_cut_min_silence_ms", 1500).toLong()

        if (mainPlayer.hasNextMediaItem()) {
            val nextIdx = mainPlayer.nextMediaItemIndex
            if (nextIdx != C.INDEX_UNSET) {
                mainPlayer.getMediaItemAt(nextIdx).mediaId.let { TailSilence.lookup(this, it, thresholdDb) }
            }
        }

        val lastAudible = TailSilence.lookup(this, path, thresholdDb) ?: return -1L
        if (lastAudible < 0L) return -1L
        if (duration - lastAudible < minSilenceMs) return -1L
        // 留 250ms 余量，别把最后一个音的尾巴削掉
        return (lastAudible + 250L).coerceAtMost(duration)
    }

    /** 没开淡入淡出（或高保真直通）时，由这里负责在静音开始处切到下一首。开了淡入淡出则由 checkCrossfadeTransition 用同一个终点处理。 */
    private var pauseAtEndApplied = false
    private var headHandledPath: String? = null
    private fun syncPauseAfterCurrent() {
        val want = pauseAfterCurrentRequested
        if (want == pauseAtEndApplied) return
        pauseAtEndApplied = want
        player?.setPauseAtEndOfMediaItems(want)
        player2?.setPauseAtEndOfMediaItems(want)
    }

    private fun checkSmartCut() {
        smartCutNearEnd = false
        syncPauseAfterCurrent()
        val mainPlayer = if (isUsingPlayer2) player2 else player
        if (mainPlayer == null) return
        // 已经预约了"播完这首就停"：保持原样让它自然播完。播完后 ExoPlayer 会自己暂停，这里把预约清掉。
        if (pauseAfterCurrentRequested) {
            val dur = mainPlayer.duration
            if (!mainPlayer.playWhenReady && dur > 0 && dur - mainPlayer.currentPosition < 1500L) pauseAfterCurrentRequested = false
            return
        }
        if (fadePhase != FadePhase.IDLE) return
        if (!mainPlayer.isPlaying) return
        val prefs = getSharedPreferences("MusicSyncPrefs", Context.MODE_PRIVATE)
        if (!prefs.getBoolean("smart_cut_enabled", false)) return
        // 跳过开头静音：每首歌只处理一次（分析结果出来之前先等，别误判）
        val curPath = mainPlayer.currentMediaItem?.mediaId
        if (curPath != null && curPath != headHandledPath) {
            val thr = prefs.getFloat("smart_cut_threshold_db", -60f)
            val an = TailSilence.lookupAnalysis(this, curPath, thr)
            if (an != null) {
                headHandledPath = curPath
                if (an.firstAudibleMs >= 700L && mainPlayer.currentPosition < an.firstAudibleMs - 200L) {
                    Log.i("Auralis-SmartCut", "跳过开头静音 → ${an.firstAudibleMs}ms")
                    mainPlayer.seekTo((an.firstAudibleMs - 120L).coerceAtLeast(0L))
                }
            }
        }
        // 单曲循环：尊重用户意图，不切
        if (mainPlayer.repeatMode == Player.REPEAT_MODE_ONE) return

        val end = smartCutEndMs(mainPlayer, prefs)
        if (end <= 0L) return

        val crossfadeOn = prefs.getFloat("crossfade_duration", 0f) > 0f && !isCurrentlyBitPerfect && !isCurrentlyOffload
        val position = mainPlayer.currentPosition
        smartCutNearEnd = end - position <= 15_000L
        if (crossfadeOn) {
            // 正常情况下淡入淡出会在静音前接管；万一错过（比如用户直接拖进了静音段），这里兜底
            if (position >= end + 500L && mainPlayer.hasNextMediaItem()) mainPlayer.seekToNextMediaItem()
            return
        }
        // 最后一首且没有开列表循环：没有"下一首"可切，让它自然播完
        if (!mainPlayer.hasNextMediaItem()) return
        if (position >= end - 80L) {
            Log.i("Auralis-SmartCut", "尾部静音，切歌 pos=$position end=$end")
            mainPlayer.seekToNextMediaItem()
        }
    }

    private fun checkCrossfadeTransition() {
        if (pauseAfterCurrentRequested) return
        if (isCurrentlyBitPerfect || isCurrentlyOffload) return
        val mainPlayer   = if (isUsingPlayer2) player2 else player
        val shadowPlayer = if (isUsingPlayer2) player  else player2
        if (mainPlayer == null || shadowPlayer == null) return

        // 渐变进行中：什么都不碰（旧代码在这里会因为"新歌位置很靠前"把标志位误清掉，
        // 导致渐变没结束就能再触发一次淡入淡出，把播放器来回换乱）
        if (fadePhase == FadePhase.RUNNING) return

        // 会话里的播放器才是"真正在播的那个"，以它为准校正 isUsingPlayer2，不让两边对不上
        val sessionPlayer = mediaSession?.player
        if (sessionPlayer != null && sessionPlayer !== mainPlayer) {
            Log.e(fadeTag, "主播放器与会话播放器不一致: main=${pid(mainPlayer)} session=${pid(sessionPlayer)} usingP2=$isUsingPlayer2，按会话校正")
            isUsingPlayer2 = (sessionPlayer === player2)
            return
        }

        if (!mainPlayer.isPlaying) {
            if (fadePhase == FadePhase.PENDING) cancelPendingCrossfade(shadowPlayer, "主播放器已暂停")
            return
        }

        // 单曲循环：把控制权交还 ExoPlayer 原生的 REPEAT_MODE_ONE
        if (mainPlayer.repeatMode == Player.REPEAT_MODE_ONE) {
            if (fadePhase == FadePhase.PENDING) cancelPendingCrossfade(shadowPlayer, "切到了单曲循环")
            return
        }

        val prefs = getSharedPreferences("MusicSyncPrefs", Context.MODE_PRIVATE)
        val crossfadeSecs = prefs.getFloat("crossfade_duration", 0f)
        if (crossfadeSecs <= 0f) {
            if (fadePhase == FadePhase.PENDING) cancelPendingCrossfade(shadowPlayer, "淡入淡出被关闭")
            return
        }

        val crossfadeMs   = (crossfadeSecs * 1000).toLong()
        val realDuration  = mainPlayer.duration
        // 智能切歌开着且这首歌有尾部静音时，"歌曲结束"的位置提前到静音开始处，淡入淡出也跟着提前
        val duration      = smartCutEndMs(mainPlayer, prefs).takeIf { it > 0L } ?: realDuration
        val position      = mainPlayer.currentPosition
        if (realDuration <= 0) {
            if (fadePhase == FadePhase.PENDING) cancelPendingCrossfade(shadowPlayer, "duration 未知")
            return
        }
        val timeRemaining = duration - position

        val now = System.currentTimeMillis()
        if (timeRemaining <= crossfadeMs + 15000L && now - lastFadeLogAt > 1000L) {
            lastFadeLogAt = now
            Log.d(fadeTag, "poll phase=$fadePhase main=${pid(mainPlayer)} pos=$position dur=$duration remain=$timeRemaining crossfade=${crossfadeMs}ms preloading=$isShadowPreloading shadowState=${shadowPlayer.playbackState}")
        }

        // 待定阶段：用户如果又拖回前面 / 切了歌，就取消，别让过期的"缓冲好了"回调再把播放器换掉
        if (fadePhase == FadePhase.PENDING) {
            val sameTrack = mainPlayer.currentMediaItem?.mediaId == pendingFadeFromId
            val nearEnd = timeRemaining in 1..(crossfadeMs + 1500L)
            if (!sameTrack || !nearEnd) {
                cancelPendingCrossfade(shadowPlayer, "sameTrack=$sameTrack nearEnd=$nearEnd remain=${timeRemaining}ms")
            }
            return
        }

        if (isShadowPreloading && preloadedNextIndex != mainPlayer.nextMediaItemIndex) {
            isShadowPreloading = false
            shadowPlayer.stop()
            shadowPlayer.clearMediaItems()
        }

        val preloadTriggerMs = crossfadeMs + 15000L
        if (timeRemaining <= preloadTriggerMs && timeRemaining > crossfadeMs &&
            mainPlayer.hasNextMediaItem() && !isShadowPreloading) {
            Log.i(fadeTag, "⏳ 提前缓冲，剩余: ${timeRemaining}ms")
            isShadowPreloading = true
            preloadedNextIndex = mainPlayer.nextMediaItemIndex
            val items = (0 until mainPlayer.mediaItemCount).map { mainPlayer.getMediaItemAt(it) }
            shadowPlayer.repeatMode          = mainPlayer.repeatMode
            shadowPlayer.shuffleModeEnabled  = mainPlayer.shuffleModeEnabled
            shadowPlayer.playbackParameters  = mainPlayer.playbackParameters
            shadowPlayer.setMediaItems(items, preloadedNextIndex, 0L)
            shadowPlayer.setAudioAttributes(shadowPlayer.audioAttributes, true)
            shadowPlayer.volume = 0f
            shadowPlayer.prepare()
            shadowPlayer.pause()
            return
        }

        if (timeRemaining > 0 && timeRemaining <= crossfadeMs && mainPlayer.hasNextMediaItem()) {
            isShadowPreloading = false
            val gen = ++fadeGeneration
            pendingFadeFromId = mainPlayer.currentMediaItem?.mediaId
            setFadePhase(FadePhase.PENDING, "remain=${timeRemaining}ms main=${pid(mainPlayer)} shadowState=${shadowPlayer.playbackState}")
            val startVolume = mainPlayer.volume

            // 真正"换播放器"之前再校验一遍：缓冲期间用户可能暂停了/拖走了/切歌了
            val commit = Runnable {
                val remainNow = duration - mainPlayer.currentPosition
                val stillOk = fadePhase == FadePhase.PENDING && gen == fadeGeneration &&
                        mediaSession?.player === mainPlayer && mainPlayer.isPlaying &&
                        mainPlayer.duration > 0 && remainNow <= crossfadeMs + 1500L
                if (!stillOk) {
                    cancelPendingCrossfade(shadowPlayer, "提交前校验失败 phase=$fadePhase gen=$gen/$fadeGeneration session=${pid(mediaSession?.player)} playing=${mainPlayer.isPlaying} remain=$remainNow")
                    return@Runnable
                }
                pendingFadeListener = null; pendingFadeShadow = null
                setFadePhase(FadePhase.RUNNING, "commit")
                Log.i(fadeTag, "启动 ${crossfadeSecs}s 淡入淡出 out=${pid(mainPlayer)} in=${pid(shadowPlayer)}")
                mainPlayer.setAudioAttributes(mainPlayer.audioAttributes, false)
                shadowPlayer.setAudioAttributes(shadowPlayer.audioAttributes, true)
                isUsingPlayer2 = !isUsingPlayer2
                _offloadHardwareActive.value = if (isUsingPlayer2) p2OffloadActive else p1OffloadActive
                shadowPlayer.volume = 0f
                shadowPlayer.play()
                // 立即保存新接管播放器 shadowPlayer 的完整队列与新歌索引，即使在渐变中途划掉后台也绝不回退或丢队列
                savePlaybackState(shadowPlayer)
                crossfadeHandler.postDelayed({
                    try {
                        mediaSession?.player = shadowPlayer
                        Log.i(fadeTag, "会话播放器已切到 ${pid(shadowPlayer)}，新歌=${shadowPlayer.currentMediaItem?.mediaId}")
                        savePlaybackState(shadowPlayer)
                        val idx = mainPlayer.currentMediaItemIndex
                        if (idx + 1 < mainPlayer.mediaItemCount)
                            mainPlayer.removeMediaItems(idx + 1, mainPlayer.mediaItemCount)
                        mainPlayer.repeatMode = Player.REPEAT_MODE_OFF
                        startCrossfade(mainPlayer, shadowPlayer, crossfadeMs, startVolume)
                    } catch (e: Exception) {
                        Log.e(fadeTag, "换播放器过程出错: ${e.message}", e)
                        setFadePhase(FadePhase.IDLE, "swap failed")
                    }
                }, 50)
            }

            if (shadowPlayer.playbackState == Player.STATE_READY) {
                Log.i(fadeTag, "预加载命中，完美秒切")
                commit.run()
            } else {
                if (shadowPlayer.playbackState == Player.STATE_IDLE) {
                    val items = (0 until mainPlayer.mediaItemCount).map { mainPlayer.getMediaItemAt(it) }
                    shadowPlayer.setMediaItems(items, mainPlayer.nextMediaItemIndex, 0L)
                    shadowPlayer.prepare()
                }
                val listener = object : Player.Listener {
                    override fun onPlaybackStateChanged(state: Int) {
                        if (state == Player.STATE_READY) {
                            shadowPlayer.removeListener(this)
                            if (pendingFadeListener === this) { pendingFadeListener = null; pendingFadeShadow = null }
                            if (gen == fadeGeneration && fadePhase == FadePhase.PENDING) commit.run()
                            else Log.w(fadeTag, "忽略过期的 READY 回调 gen=$gen/$fadeGeneration phase=$fadePhase")
                        }
                    }
                    override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                        shadowPlayer.removeListener(this)
                        if (pendingFadeListener === this) { pendingFadeListener = null; pendingFadeShadow = null }
                        if (gen == fadeGeneration && fadePhase == FadePhase.PENDING) {
                            cancelPendingCrossfade(shadowPlayer, "影子播放器出错 ${error.errorCodeName}")
                        }
                    }
                }
                pendingFadeListener = listener; pendingFadeShadow = shadowPlayer
                shadowPlayer.addListener(listener)
            }
        }
    }

    private fun startCrossfade(
        fadeOutPlayer: ExoPlayer, fadeInPlayer: ExoPlayer,
        durationMs: Long, startVolume: Float
    ) {
        val startTime = System.currentTimeMillis()
        Log.i(fadeTag, "渐变开始 out=${pid(fadeOutPlayer)} in=${pid(fadeInPlayer)} session=${pid(mediaSession?.player)} dur=${durationMs}ms")

        fun finishFade() {
            Log.i(fadeTag, "渐变结束 out=${pid(fadeOutPlayer)} in=${pid(fadeInPlayer)} session=${pid(mediaSession?.player)}")
            try {
                fadeInPlayer.volume = targetVolume
                fadeOutPlayer.pause()
                // 绝不清空"会话当前的播放器"——清空它界面就会收到 title=null
                if (fadeOutPlayer === mediaSession?.player) {
                    Log.e(fadeTag, "淡出的播放器就是会话当前播放器，已跳过 clearMediaItems（旧版这里会让界面标题变 null 然后闪退）")
                } else {
                    fadeOutPlayer.clearMediaItems()
                }
                fadeOutPlayer.setAudioAttributes(fadeOutPlayer.audioAttributes, true)
                fadeOutPlayer.volume = targetVolume
                savePlaybackState(fadeInPlayer)
            } catch (e: Exception) {
                Log.e(fadeTag, "收尾出错: ${e.message}", e)
            } finally {
                setFadePhase(FadePhase.IDLE, "fade finished")
            }
        }

        // 用 crossfadeHandler 而不是新建 Handler：onDestroy 里 removeCallbacksAndMessages 能一并取消
        crossfadeHandler.post(object : Runnable {
            override fun run() {
                try {
                    val elapsed  = System.currentTimeMillis() - startTime
                    val progress = (elapsed.toFloat() / durationMs).coerceIn(0f, 1f)
                    val smooth   = progress * progress * (3 - 2 * progress)
                    fadeOutPlayer.volume = startVolume * (1f - smooth)
                    fadeInPlayer.volume  = targetVolume * smooth
                    if (progress < 1f) crossfadeHandler.postDelayed(this, 16) else finishFade()
                } catch (e: Exception) {
                    Log.e(fadeTag, "渐变循环出错: ${e.message}", e)
                    setFadePhase(FadePhase.IDLE, "fade loop crashed")
                }
            }
        })
    }

    // ─────────────────────────────────────────────────────────
    // USB Bit-Perfect & Hardware Audio Offload
    // ─────────────────────────────────────────────────────────

    private fun applyOffloadPreference(targetPlayer: ExoPlayer, enableOffload: Boolean) {
        val mode = if (enableOffload)
            TrackSelectionParameters.AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_ENABLED
        else
            TrackSelectionParameters.AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_DISABLED
        targetPlayer.trackSelectionParameters = targetPlayer.trackSelectionParameters
            .buildUpon()
            .setAudioOffloadPreferences(
                TrackSelectionParameters.AudioOffloadPreferences.Builder()
                    .setAudioOffloadMode(mode)
                    // 设为 true 时只要 MP3 带 LAME gapless 填充且 HAL 未报 GAPLESS_SUPPORTED 就会被直接拒绝 Offload
                    .setIsGaplessSupportRequired(false)
                    .build()
            ).build()
    }

    fun applyOffloadSetting(enable: Boolean) {
        if (enable) {
            // 与 Bit-perfect 互斥：开启 Offload 时自动关闭 Bit-perfect
            if (desiredBitPerfect || isCurrentlyBitPerfect) {
                desiredBitPerfect = false
                tryDisableUsbBitPerfect(showToast = false)
            }
            getSharedPreferences("MusicSyncPrefs", Context.MODE_PRIVATE)
                .edit().putBoolean("enable_bit_perfect", false).apply()
            releaseEqualizerEffects()
            player?.playbackParameters = PlaybackParameters.DEFAULT
            player2?.playbackParameters = PlaybackParameters.DEFAULT
        }
        isCurrentlyOffload = enable
        _offloadState.value = enable
        if (!enable) {
            p1OffloadActive = false
            p2OffloadActive = false
            _offloadHardwareActive.value = false
            if (!desiredBitPerfect) initEqualizer(audioSessionId)
        }
        player?.let { applyOffloadPreference(it, enableOffload = enable) }
        player2?.let { applyOffloadPreference(it, enableOffload = enable) }
        Log.i("Auralis-Offload", "Hardware Offload ${if (enable) "ENABLED" else "DISABLED"}")
    }

    fun applyUsbBitPerfectSetting(enable: Boolean, sampleRate: Int = 0, bitDepth: Int = 0) {
        desiredBitPerfect = enable
        if (enable) {
            // 与 Offload 互斥：开启 Bit-perfect 时自动关闭硬件卸载
            if (isCurrentlyOffload) {
                isCurrentlyOffload = false
                _offloadState.value = false
            }
            getSharedPreferences("MusicSyncPrefs", Context.MODE_PRIVATE)
                .edit().putBoolean("enable_offload", false).apply()
            player?.let { applyOffloadPreference(it, enableOffload = false) }
            player2?.let { applyOffloadPreference(it, enableOffload = false) }
            player?.playbackParameters  = PlaybackParameters.DEFAULT
            player2?.playbackParameters = PlaybackParameters.DEFAULT

            if (Build.VERSION.SDK_INT < 34) return
            if (sampleRate > 0 || bitDepth > 0) {
                tryEnableUsbBitPerfect(sampleRate, bitDepth, showToast = true)
            } else {
                val activePath = currentTrackPath.ifEmpty {
                    (mediaSession?.player ?: getActivePlayer())?.currentMediaItem?.mediaId ?: ""
                }
                if (activePath.isNotEmpty()) {
                    negotiateBitPerfectForPath(activePath, showToast = true)
                } else {
                    tryEnableUsbBitPerfect(0, 0, showToast = true)
                }
            }
        } else {
            if (Build.VERSION.SDK_INT >= 34) tryDisableUsbBitPerfect(showToast = true)
        }
        val wantFloat = resolveShouldUseFloatOutput()
        if (wantFloat != activeFloatOutput && !isCrossfading) {
            crossfadeHandler.post { rebuildPlayersForPrecision(wantFloat) }
        }
    }

    private fun negotiateBitPerfectForPath(path: String, showToast: Boolean) {
        if (!desiredBitPerfect || Build.VERSION.SDK_INT < 34) return
        if (path.isBlank()) {
            tryEnableUsbBitPerfect(0, 0, showToast = showToast)
            return
        }
        val physicalPath = CueSheetParser.sourcePath(path)
        if (DsdParser.isDsdPath(physicalPath)) {
            val dsd = DsdParser.parseHeader(physicalPath)
            if (dsd != null) {
                val mode = currentDsdOutputMode()
                val allowDop = mode != DsdOutputMode.PCM && !resolveShouldUseFloatOutput()
                val reqSr = if (allowDop) (dsd.sampleRate / 16)
                else if (dsd.sampleRate >= 5_644_800) 176_400 else 88_200
                tryEnableUsbBitPerfect(reqSr, 24, showToast = showToast)
                return
            }
        }
        // 快路径：SongMetaStore 已经在内存里时同步拿到规格，避免切歌瞬间与 AudioSink.configure 竞态
        val fastMeta = SongMetaStore.peek(this, path)
        if (fastMeta != null && fastMeta.sampleRate > 0) {
            tryEnableUsbBitPerfect(fastMeta.sampleRate, fastMeta.bitDepth, showToast = showToast)
            return
        }
        serviceScope.launch {
            var sr = 0
            var bd = 0
            try {
                val song = AppDatabase.getDatabase(this@PlaybackService).songDao().getSongByPath(path)
                val meta = SongMetaStore.peek(this@PlaybackService, path)
                sr = meta?.sampleRate?.takeIf { it > 0 } ?: song?.samplingRate?.takeIf { it > 0 } ?: 0
                bd = meta?.bitDepth?.takeIf { it > 0 } ?: song?.bitDepth?.takeIf { it > 0 } ?: 0
            } catch (e: Exception) {
                Log.w("Auralis-BitPerfect", "读取歌曲音频参数失败: ${e.message}")
            }
            tryEnableUsbBitPerfect(sr, bd, showToast = showToast)
        }
    }

    private fun findUsbDac(): AudioDeviceInfo? =
        audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).firstOrNull {
            it.type == AudioDeviceInfo.TYPE_USB_DEVICE || it.type == AudioDeviceInfo.TYPE_USB_HEADSET
        }

    private fun tryEnableUsbBitPerfect(requestedSampleRate: Int, requestedBitDepth: Int, showToast: Boolean = true) {
        if (Build.VERSION.SDK_INT < 34 || !desiredBitPerfect) return
        try {
            val usbDac = findUsbDac()
            if (usbDac == null) {
                isCurrentlyBitPerfect = false
                _bitPerfectState.value = false
                _bitPerfectStatus.value = BitPerfectStatus()
                return
            }

            val supportedBitPerfect = try {
                audioManager.getSupportedMixerAttributes(usbDac)
                    .filter { it.mixerBehavior == AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT }
            } catch (_: Exception) {
                emptyList()
            }

            val chosenMixer = pickBestBitPerfectMixer(supportedBitPerfect, requestedSampleRate, requestedBitDepth)
            val targetSampleRate = chosenMixer?.format?.sampleRate ?: resolveBestSampleRate(usbDac, requestedSampleRate)
            val targetEncoding   = chosenMixer?.format?.encoding ?: resolveBestEncoding(usbDac, requestedBitDepth)
            val targetBitDepth   = encodingToBitDepth(targetEncoding)

            if (isCurrentlyBitPerfect &&
                usbDac.id == activeMixerDeviceId &&
                targetSampleRate == activeMixerRate &&
                targetEncoding == activeMixerEncoding
            ) {
                _bitPerfectStatus.value = _bitPerfectStatus.value.copy(
                    requestedSampleRate = requestedSampleRate,
                    requestedBitDepth = requestedBitDepth
                )
                return
            }

            val mixerAttributes = chosenMixer ?: AudioMixerAttributes.Builder(
                AudioFormat.Builder()
                    .setSampleRate(targetSampleRate)
                    .setEncoding(targetEncoding)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                    .build()
            ).setMixerBehavior(AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT).build()

            val audioAttr = android.media.AudioAttributes.Builder()
                .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC)
                .setUsage(android.media.AudioAttributes.USAGE_MEDIA).build()

            val ok = audioManager.setPreferredMixerAttributes(audioAttr, usbDac, mixerAttributes)
            val actualPreferred = try { audioManager.getPreferredMixerAttributes(audioAttr, usbDac) } catch (_: Exception) { null }
            Log.i(
                "Auralis-BitPerfect",
                "setPreferredMixerAttributes ok=$ok supportedBpCount=${supportedBitPerfect.size} dac=${usbDac.productName} req=${requestedSampleRate}Hz/${requestedBitDepth}bit -> target=${targetSampleRate}Hz/${encodingLabel(targetEncoding)} | systemPreferred=${actualPreferred?.format?.sampleRate}Hz/${actualPreferred?.format?.encoding?.let { encodingLabel(it) }} behavior=${actualPreferred?.mixerBehavior}"
            )

            if (ok) {
                isCurrentlyBitPerfect = true
                _bitPerfectState.value = true
                activeMixerDeviceId = usbDac.id
                activeMixerRate = targetSampleRate
                activeMixerEncoding = targetEncoding
                val sinkSr = currentSinkSampleRate
                val sinkEnc = currentSinkEncoding
                val sinkBits = encodingToBitDepth(sinkEnc)
                val matched = (sinkSr <= 0 || sinkSr == targetSampleRate) &&
                    (sinkBits <= 0 || targetBitDepth <= 0 || sinkBits == targetBitDepth)
                _bitPerfectStatus.value = BitPerfectStatus(
                    active = true,
                    deviceName = usbDac.productName?.toString().orEmpty(),
                    requestedSampleRate = requestedSampleRate,
                    requestedBitDepth = requestedBitDepth,
                    appliedSampleRate = targetSampleRate,
                    appliedBitDepth = targetBitDepth,
                    appliedEncoding = targetEncoding,
                    sinkSampleRate = sinkSr,
                    sinkEncoding = sinkEnc,
                    formatMatched = matched
                )
            } else {
                isCurrentlyBitPerfect = false
                _bitPerfectState.value = false
                activeMixerDeviceId = -1
                activeMixerRate = 0
                activeMixerEncoding = AudioFormat.ENCODING_INVALID
                _bitPerfectStatus.value = BitPerfectStatus()
            }

            if (showToast) {
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    if (ok) {
                        android.widget.Toast.makeText(this, getString(R.string.dac_exclusive_active, "${targetSampleRate / 1000.0}"), android.widget.Toast.LENGTH_SHORT).show()
                    } else {
                        android.widget.Toast.makeText(this, getString(R.string.dac_exclusive_failed_unsupported), android.widget.Toast.LENGTH_SHORT).show()
                    }
                }
            }
        } catch (e: Exception) {
            Log.e("Auralis-BitPerfect", "激活 USB Bit-perfect 失败: ${e.message}", e)
        }
    }

    private fun tryDisableUsbBitPerfect(showToast: Boolean = true) {
        if (Build.VERSION.SDK_INT < 34) return
        val wasActive = isCurrentlyBitPerfect
        try {
            val usbDac = findUsbDac()
            if (usbDac != null) {
                val audioAttr = android.media.AudioAttributes.Builder()
                    .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC)
                    .setUsage(android.media.AudioAttributes.USAGE_MEDIA).build()
                audioManager.clearPreferredMixerAttributes(audioAttr, usbDac)
            }
            isCurrentlyBitPerfect = false
            _bitPerfectState.value = false
            activeMixerDeviceId = -1
            activeMixerRate = 0
            activeMixerEncoding = AudioFormat.ENCODING_INVALID
            _bitPerfectStatus.value = BitPerfectStatus()
            if (wasActive && showToast) {
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    android.widget.Toast.makeText(this, getString(R.string.android_mixing_restored), android.widget.Toast.LENGTH_SHORT).show()
                }
            }
        } catch (e: Exception) {
            Log.e("Auralis-BitPerfect", "关闭 USB Bit-perfect 失败: ${e.message}")
        }
    }

    private fun pickBestBitPerfectMixer(
        mixers: List<AudioMixerAttributes>,
        requestedSampleRate: Int,
        requestedBitDepth: Int
    ): AudioMixerAttributes? {
        if (mixers.isEmpty() || Build.VERSION.SDK_INT < 34) return null
        val stereoOrAny = mixers.filter {
            val mask = it.format.channelMask
            mask == AudioFormat.CHANNEL_OUT_STEREO || mask == AudioFormat.CHANNEL_INVALID
        }.ifEmpty { mixers }

        val targetBits = if (requestedBitDepth > 0) requestedBitDepth else 24
        fun score(m: AudioMixerAttributes): Int {
            val sr = m.format.sampleRate
            val bd = encodingToBitDepth(m.format.encoding)
            var s = 0
            if (requestedSampleRate > 0) {
                when {
                    sr == requestedSampleRate -> s += 10_000
                    sr > requestedSampleRate && sr % requestedSampleRate == 0 -> s += 6_000 - (sr / requestedSampleRate)
                    sr >= requestedSampleRate -> s += 3_000 - (sr - requestedSampleRate) / 1000
                    else -> s += sr / 1000
                }
            } else {
                s += sr / 100
            }
            s += when {
                bd == targetBits -> 500
                bd > targetBits -> 400 - (bd - targetBits)
                else -> bd * 10
            }
            return s
        }
        return stereoOrAny.maxByOrNull { score(it) }
    }

    private fun resolveBestSampleRate(usbDac: AudioDeviceInfo, requested: Int): Int {
        val rates = usbDac.sampleRates
        if (rates.isEmpty()) return if (requested > 0) requested else 48000
        if (requested > 0) {
            if (rates.contains(requested)) return requested
            // 优先同族整数倍升频（如 44.1k -> 88.2k -> 176.4k），其次大于等于目标的最小支持采样率
            rates.filter { it > requested && it % requested == 0 }.minOrNull()?.let { return it }
            rates.filter { it >= requested }.minOrNull()?.let { return it }
        }
        return rates.maxOrNull() ?: 48000
    }

    private fun resolveBestEncoding(usbDac: AudioDeviceInfo, requestedBitDepth: Int): Int {
        val encodings = usbDac.encodings
        val candidates = when {
            // 位深不明（<= 0）或 >= 32bit：优先选 DAC 支持的最高位深，避免误降回 16bit
            requestedBitDepth <= 0 || requestedBitDepth >= 32 -> listOf(
                AudioFormat.ENCODING_PCM_32BIT,
                AudioFormat.ENCODING_PCM_24BIT_PACKED,
                AudioFormat.ENCODING_PCM_FLOAT,
                AudioFormat.ENCODING_PCM_16BIT
            )
            requestedBitDepth >= 24 -> listOf(
                AudioFormat.ENCODING_PCM_24BIT_PACKED,
                AudioFormat.ENCODING_PCM_32BIT,
                AudioFormat.ENCODING_PCM_FLOAT,
                AudioFormat.ENCODING_PCM_16BIT
            )
            else -> listOf(
                AudioFormat.ENCODING_PCM_16BIT,
                AudioFormat.ENCODING_PCM_24BIT_PACKED,
                AudioFormat.ENCODING_PCM_32BIT,
                AudioFormat.ENCODING_PCM_FLOAT
            )
        }
        if (encodings.isEmpty()) return candidates.first()
        return candidates.firstOrNull { encodings.contains(it) } ?: AudioFormat.ENCODING_PCM_16BIT
    }

    private fun encodingToBitDepth(encoding: Int): Int = when (encoding) {
        AudioFormat.ENCODING_PCM_16BIT -> 16
        AudioFormat.ENCODING_PCM_24BIT_PACKED -> 24
        AudioFormat.ENCODING_PCM_32BIT, AudioFormat.ENCODING_PCM_FLOAT -> 32
        else -> 0
    }

    private fun encodingLabel(encoding: Int): String = when (encoding) {
        AudioFormat.ENCODING_PCM_16BIT -> "16bit"
        AudioFormat.ENCODING_PCM_24BIT_PACKED -> "24bit-packed"
        AudioFormat.ENCODING_PCM_32BIT -> "32bit"
        AudioFormat.ENCODING_PCM_FLOAT -> "float32"
        else -> "enc($encoding)"
    }

    // ─────────────────────────────────────────────────────────
    // BitmapLoader（通知栏封面）
    // ─────────────────────────────────────────────────────────

    @UnstableApi
    private inner class LocalOnlyBitmapLoader : BitmapLoader {
        private val defaultLoader = androidx.media3.session.SimpleBitmapLoader()

        override fun supportsMimeType(mimeType: String) = true

        override fun decodeBitmap(data: ByteArray): ListenableFuture<Bitmap> =
            Futures.immediateFuture(
                android.graphics.BitmapFactory.decodeByteArray(data, 0, data.size)
            )


        override fun loadBitmapFromMetadata(metadata: MediaMetadata): ListenableFuture<Bitmap>? {
            return when {
                metadata.artworkData != null -> decodeBitmap(metadata.artworkData!!)
                metadata.artworkUri  != null -> loadBitmap(metadata.artworkUri!!)
                else -> null
            }
        }

        override fun loadBitmap(uri: Uri): ListenableFuture<Bitmap> {
            val uriStr = uri.toString()
            val future = com.google.common.util.concurrent.SettableFuture.create<Bitmap>()

            serviceScope.launch {
                var finalBitmap: Bitmap? = null
                try {
                    when {
                        uriStr.startsWith("content://") -> {
                            try {
                                contentResolver.openInputStream(uri).use { stream ->
                                    if (stream != null)
                                        finalBitmap = android.graphics.BitmapFactory.decodeStream(stream)
                                }
                            } catch (e: Exception) {
                                Log.e("PlaybackService", "Content URI 封面读取失败: ${e.message}")
                            }
                        }
                        uriStr.startsWith("auralis://cover") -> {
                            val path = uri.getQueryParameter("path") ?: ""
                            if (path.isNotEmpty()) {
                                val physicalPath = CueSheetParser.sourcePath(path)
                                // 内嵌封面（兼容 DSD 与 CUE 分轨物理路径）
                                try {
                                    val pic = CoverArtCache.readEmbeddedPicture(physicalPath)
                                    if (pic != null) {
                                        finalBitmap = android.graphics.BitmapFactory.decodeByteArray(pic, 0, pic.size)
                                        Log.d("PlaybackService", "内嵌封面解析成功")
                                    }
                                } catch (e: Exception) {
                                    Log.w("PlaybackService", "内嵌封面解析失败: ${e.message}")
                                }
                                // 磁盘缓存（先按原 path，再按物理 path 兼容 CUE 分轨）
                                if (finalBitmap == null) {
                                    finalBitmap = CoverArtCache.loadBitmapFromDisk(this@PlaybackService, path)
                                        ?: if (physicalPath != path) CoverArtCache.loadBitmapFromDisk(this@PlaybackService, physicalPath) else null
                                    if (finalBitmap != null) Log.d("PlaybackService", "磁盘缓存封面命中")
                                }
                                // MediaStore
                                if (finalBitmap == null) {
                                    finalBitmap = CoverArtCache.loadAlbumArtFromMediaStore(this@PlaybackService, physicalPath)
                                    if (finalBitmap != null) Log.d("PlaybackService", "MediaStore 封面命中")
                                }
                                // 网络（网易云优先）
                                if (finalBitmap == null) {
                                    try {
                                        val song = AppDatabase.getDatabase(this@PlaybackService)
                                            .songDao().getSongByPath(path)
                                        // 7 天内查过确实没有的，不再重复联网
                                        if (song != null && !CoverArtCache.recentlyMissed(this@PlaybackService, path)) {
                                            val fetched = CoverFetcher.fetchHighResCover(this@PlaybackService, song.title, song.artist)
                                            if (fetched != null) {
                                                finalBitmap = fetched
                                                CoverArtCache.saveBitmap(this@PlaybackService, path, fetched)
                                                Log.d("PlaybackService", "网络封面拉取成功")
                                            } else {
                                                CoverArtCache.markMissing(this@PlaybackService, path)
                                            }
                                        }
                                    } catch (e: Exception) {
                                        Log.w("PlaybackService", "网络封面拉取异常: ${e.message}")
                                    }
                                }
                            }
                        }
                        uriStr.startsWith("http://") || uriStr.startsWith("https://") -> {
                            try {
                                finalBitmap = CoverFetcher.downloadBitmap(uriStr)
                                if (finalBitmap != null) Log.d("PlaybackService", "HTTP 直链封面下载成功")
                            } catch (e: Exception) {
                                Log.w("PlaybackService", "HTTP 直链封面下载失败: ${e.message}")
                            }
                        }
                        else -> {
                            try {
                                finalBitmap = defaultLoader.loadBitmap(uri)
                                    .get(5, java.util.concurrent.TimeUnit.SECONDS)
                            } catch (e: Exception) {
                                Log.w("PlaybackService", "默认加载器回退失败: ${e.message}")
                            }
                        }
                    }
                } catch (e: Exception) {
                    Log.e("PlaybackService", "封面加载链路异常: ${e.message}")
                } finally {
                    if (finalBitmap == null) {
                        finalBitmap = try {
                            android.graphics.BitmapFactory.decodeResource(
                                resources, R.drawable.ic_notification_logo
                            )
                        } catch (_: Exception) {
                            Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
                        }
                    }
                    future.set(finalBitmap)
                }
            }
            return future
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// 音频分析数据类
// ─────────────────────────────────────────────────────────────────────────────

data class AudioQualityAnalysis(
    val detectedCutoffHz: Int,
    val estimatedSource: String,
    val highFreqEnergyRatio: Float,
    val isSuspect: Boolean
)

object VisualizerData {
    @Volatile var amplitude: Float = 0f
    val fftBands = FloatArray(128)
    /** 0..1，已做 dB 映射 + 高频倾斜补偿，专门给律动条 / 极细 EQ 用（高频也能明显跳动）。 */
    val fftBandsDb = FloatArray(128)
    @Volatile var qualityAnalysis: AudioQualityAnalysis? = null
}

// ─────────────────────────────────────────────────────────────────────────────
// VisualizerInterceptingAudioSink
// ─────────────────────────────────────────────────────────────────────────────

@UnstableApi
class VisualizerInterceptingAudioSink(
    private val delegate: androidx.media3.exoplayer.audio.AudioSink,
    private val context: Context,
    private val onFormatConfigured: ((sampleRate: Int, pcmEncoding: Int) -> Unit)? = null
) : androidx.media3.exoplayer.audio.AudioSink by delegate {

    private var currentEncoding  = C.ENCODING_INVALID
    private var currentChannels  = 2
    private var currentSampleRate = 44100
    @Volatile private var isRawPcm = true

    private var filterStateL = 0f
    private var filterStateR = 0f
    private val alphaLpf = 0.15f

    private val FFT_SIZE = 4096
    private val fftAccum = FloatArray(FFT_SIZE)
    private var fftAccumPos = 0

    private val fftExecutor = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
        Thread(r, "Auralis-FFT").also { it.isDaemon = true }
    }

    override fun configure(
        inputFormat: androidx.media3.common.Format,
        specifiedBufferSize: Int,
        outputChannels: IntArray?
    ) {
        val mime = inputFormat.sampleMimeType
        isRawPcm = mime == null || mime == MimeTypes.AUDIO_RAW
        currentEncoding   = if (isRawPcm) inputFormat.pcmEncoding else C.ENCODING_INVALID
        currentChannels   = inputFormat.channelCount
        currentSampleRate = if (inputFormat.sampleRate > 0) inputFormat.sampleRate else 44100
        if (!isRawPcm) {
            VisualizerData.amplitude = 0f
            VisualizerData.fftBands.fill(0f)
            VisualizerData.fftBandsDb.fill(0f)
            VisualizerData.qualityAnalysis = null
        }
        onFormatConfigured?.invoke(currentSampleRate, currentEncoding)
        delegate.configure(inputFormat, specifiedBufferSize, outputChannels)
    }

    override fun handleBuffer(
        buffer: java.nio.ByteBuffer,
        presentationTimeUs: Long,
        encodedAccessUnitCount: Int
    ): Boolean {
        val remaining = buffer.remaining()
        if (PlaybackService.dsdRenderInfo.value.isDop) {
            VisualizerData.amplitude = 0f
            VisualizerData.fftBandsDb.fill(0f)
            return delegate.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
        }
        if (isRawPcm && remaining > 0 && currentChannels > 0) {
            val readBuffer = buffer.asReadOnlyBuffer().order(java.nio.ByteOrder.LITTLE_ENDIAN)
            var sumSq = 0f; var count = 0
            try {
                when (currentEncoding) {
                    C.ENCODING_PCM_FLOAT -> {
                        val fb = readBuffer.asFloatBuffer()
                        val frames = fb.remaining() / currentChannels
                        for (i in 0 until frames) {
                            var l = fb.get(); var r = if (currentChannels > 1) fb.get() else l
                            if (currentChannels > 2) fb.position(fb.position() + currentChannels - 2)
                            if (l.isNaN() || l.isInfinite()) l = 0f
                            if (r.isNaN() || r.isInfinite()) r = 0f
                            filterStateL += alphaLpf * (l - filterStateL)
                            filterStateR += alphaLpf * (r - filterStateR)
                            val mono = (filterStateL + filterStateR) * 0.5f
                            sumSq += mono * mono; count++
                            // FFT 必须吃未滤波的原始信号：之前把 1.1kHz 低通后的信号送进 FFT，高频段永远是平的
                            accumulateMono((l + r) * 0.5f)
                        }
                    }
                    C.ENCODING_PCM_16BIT -> {
                        val sb = readBuffer.asShortBuffer()
                        val frames = sb.remaining() / currentChannels
                        for (i in 0 until frames) {
                            val l = sb.get() / 32768f; val r = if (currentChannels > 1) sb.get() / 32768f else l
                            if (currentChannels > 2) sb.position(sb.position() + currentChannels - 2)
                            filterStateL += alphaLpf * (l - filterStateL)
                            filterStateR += alphaLpf * (r - filterStateR)
                            val mono = (filterStateL + filterStateR) * 0.5f
                            sumSq += mono * mono; count++
                            // FFT 必须吃未滤波的原始信号：之前把 1.1kHz 低通后的信号送进 FFT，高频段永远是平的
                            accumulateMono((l + r) * 0.5f)
                        }
                    }
                    C.ENCODING_PCM_24BIT, C.ENCODING_PCM_32BIT -> {
                        val is24 = currentEncoding == C.ENCODING_PCM_24BIT
                        val bps = if (is24) 3 else 4; val maxVal = if (is24) 8388608f else 2147483648f
                        val frames = readBuffer.remaining() / (bps * currentChannels)
                        for (i in 0 until frames) {
                            var intL = 0; var intR = 0
                            if (is24) {
                                val b1 = readBuffer.get().toInt() and 0xFF
                                val b2 = readBuffer.get().toInt() and 0xFF
                                val b3 = readBuffer.get().toInt()
                                intL = b1 or (b2 shl 8) or (b3 shl 16)
                                if (currentChannels > 1) {
                                    val b1R = readBuffer.get().toInt() and 0xFF
                                    val b2R = readBuffer.get().toInt() and 0xFF
                                    val b3R = readBuffer.get().toInt()
                                    intR = b1R or (b2R shl 8) or (b3R shl 16)
                                } else intR = intL
                            } else {
                                intL = readBuffer.getInt()
                                intR = if (currentChannels > 1) readBuffer.getInt() else intL
                            }
                            if (currentChannels > 2)
                                readBuffer.position(readBuffer.position() + (currentChannels - 2) * bps)
                            val sL = intL / maxVal; val sR = intR / maxVal
                            filterStateL += alphaLpf * (sL - filterStateL)
                            filterStateR += alphaLpf * (sR - filterStateR)
                            val mono = (filterStateL + filterStateR) * 0.5f
                            sumSq += mono * mono; count++
                            // FFT 必须吃未滤波的原始信号：之前把 1.1kHz 低通后的信号送进 FFT，高频段永远是平的
                            accumulateMono((sL + sR) * 0.5f)
                        }
                    }
                }
                if (count > 0) {
                    val rms = kotlin.math.sqrt(sumSq / count)
                    if (!rms.isNaN() && !rms.isInfinite()) VisualizerData.amplitude = rms
                }
            } catch (_: Exception) {}
        }
        return delegate.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
    }

    private fun accumulateMono(sample: Float) {
        fftAccum[fftAccumPos++] = sample
        if (fftAccumPos >= FFT_SIZE) {
            fftAccumPos = 0
            val snapshot = fftAccum.copyOf(); val sr = currentSampleRate
            fftExecutor.submit {
                try {
                    val spectrum = computeFFT(snapshot)
                    updateFftBands(spectrum, sr)
                    if (shouldRunQualityAnalysis()) VisualizerData.qualityAnalysis = analyzeQuality(spectrum, sr)
                } catch (_: Exception) {}
            }
        }
    }

    private var qualityAnalysisCounter = 0
    private fun shouldRunQualityAnalysis() = (++qualityAnalysisCounter % 20 == 0)

    private fun computeFFT(pcm: FloatArray): FloatArray {
        val n = pcm.size
        val re = FloatArray(n) { i -> pcm[i] * (0.5f - 0.5f * kotlin.math.cos(2.0 * Math.PI * i / (n - 1)).toFloat()) }
        val im = FloatArray(n)
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j xor bit
            if (i < j) { val t = re[i]; re[i] = re[j]; re[j] = t }
        }
        var len = 2
        while (len <= n) {
            val hl = len / 2; val ang = -2.0 * Math.PI / len
            val wRe = kotlin.math.cos(ang).toFloat(); val wIm = kotlin.math.sin(ang).toFloat()
            var k = 0
            while (k < n) {
                var cRe = 1f; var cIm = 0f
                for (l in 0 until hl) {
                    val uRe = re[k+l]; val uIm = im[k+l]
                    val vRe = re[k+l+hl] * cRe - im[k+l+hl] * cIm
                    val vIm = re[k+l+hl] * cIm + im[k+l+hl] * cRe
                    re[k+l] = uRe+vRe; im[k+l] = uIm+vIm
                    re[k+l+hl] = uRe-vRe; im[k+l+hl] = uIm-vIm
                    val nCRe = cRe*wRe - cIm*wIm; cIm = cRe*wIm + cIm*wRe; cRe = nCRe
                }
                k += len
            }
            len *= 2
        }
        return FloatArray(n / 2) { i -> kotlin.math.sqrt((re[i]*re[i] + im[i]*im[i]).toDouble()).toFloat() / (n / 2) }
    }

    private fun updateFftBands(spectrum: FloatArray, sampleRate: Int) {
        val maxBin = spectrum.size; val nyquist = sampleRate / 2.0
        val minFreq = 20.0; val maxFreq = nyquist
        for (band in 0 until 128) {
            val fLow  = minFreq * (maxFreq / minFreq).pow(band.toDouble() / 128)
            val fHigh = minFreq * (maxFreq / minFreq).pow((band + 1.0) / 128)
            val bLow  = ((fLow  / nyquist) * maxBin).toInt().coerceIn(0, maxBin - 1)
            val bHigh = ((fHigh / nyquist) * maxBin).toInt().coerceIn(bLow + 1, maxBin)
            val avg = spectrum.slice(bLow until bHigh).average().toFloat()
            VisualizerData.fftBands[band] = VisualizerData.fftBands[band] * 0.6f + avg * 0.4f

            // —— dB 版本：取频段最大值（宽的高频段用平均值会把峰值稀释掉），再做倾斜补偿 ——
            var peak = 0f
            for (b in bLow until bHigh) if (spectrum[b] > peak) peak = spectrum[b]
            val db = 20f * kotlin.math.log10(peak + 1e-9f)
            val fCenter = kotlin.math.sqrt(fLow * fHigh)
            // 音乐频谱天然约 -3dB/oct 下降，100Hz 以上每倍频程补 3dB
            val tiltDb = if (fCenter > 100.0) 3f * (kotlin.math.ln(fCenter / 100.0) / kotlin.math.ln(2.0)).toFloat() else 0f
            val norm = ((db + tiltDb - DB_FLOOR) / (DB_CEIL - DB_FLOOR)).coerceIn(0f, 1f)
            val prev = VisualizerData.fftBandsDb[band]
            VisualizerData.fftBandsDb[band] = if (norm > prev) prev * 0.3f + norm * 0.7f else prev * 0.6f + norm * 0.4f
        }
    }

    private val DB_FLOOR = -85f
    private val DB_CEIL = -14f

    private fun Double.pow(exp: Double) = Math.pow(this, exp)

    private fun analyzeQuality(spectrum: FloatArray, sampleRate: Int): AudioQualityAnalysis {
        val nyquist = sampleRate / 2
        val binHz = nyquist.toFloat() / spectrum.size
        val totalEnergy = spectrum.sumOf { (it * it).toDouble() }.toFloat().coerceAtLeast(1e-10f)
        val bin16k = (16000 / binHz).toInt().coerceIn(0, spectrum.size - 1)
        val bin20k = (20000 / binHz).toInt().coerceIn(0, spectrum.size - 1)
        val highFreqEnergy = spectrum.slice(bin16k..bin20k).sumOf { (it * it).toDouble() }.toFloat()
        val ratio = highFreqEnergy / totalEnergy
        var cutoffHz = nyquist
        val noiseFloor = totalEnergy * 0.00001f
        for (i in bin20k downTo 0) {
            if (spectrum[i] * spectrum[i] > noiseFloor) { cutoffHz = (i * binHz).toInt(); break }
        }
        val isSuspect = cutoffHz < 19000 && ratio < 0.0005f
        val estimatedSource = when {
            cutoffHz >= 20000 -> context.getString(R.string.audio_quality_hires_verified)
            cutoffHz >= 19500 -> context.getString(R.string.audio_quality_maybe_mp3_320)
            cutoffHz >= 18000 -> context.getString(R.string.audio_quality_suspect_mp3_256)
            cutoffHz >= 16000 -> context.getString(R.string.audio_quality_suspect_mp3_128_192)
            cutoffHz >= 14000 -> context.getString(R.string.audio_quality_suspect_aac_low_bitrate)
            else              -> context.getString(R.string.audio_quality_suspect_very_low_bitrate)
        }
        return AudioQualityAnalysis(cutoffHz, estimatedSource, ratio, isSuspect)
    }
}