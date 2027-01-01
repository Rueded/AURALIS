package com.auralis.app

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import androidx.compose.ui.graphics.asImageBitmap
import android.media.AudioRouting
import android.media.AudioTrack
import android.media.AudioMixerAttributes
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.util.Log
import kotlin.math.roundToInt
import androidx.annotation.OptIn
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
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
import androidx.media3.exoplayer.audio.AudioOutput
import androidx.media3.exoplayer.audio.AudioOutputProvider
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.AudioTrackAudioOutput
import androidx.media3.exoplayer.audio.AudioTrackAudioOutputProvider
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
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.guava.future
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileOutputStream
import java.net.URLDecoder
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

    data class AudioSinkSnapshot(
        val sampleRate: Int = 0,
        val encoding: Int = AudioFormat.ENCODING_INVALID,
        val encodingLabel: String = "",
        val isFloatOutput: Boolean = false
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

        /**
         * 将本地路径或流媒体 URL 安全转换为 ExoPlayer 可读的 Uri：
         * 本地路径必须走 Uri.fromFile(File(...)) 做标准百分号编码，避免文件名包含 `%`（如 `1%`）、`#`、`?`
         * 时被 Uri.parse 误截断或解码损坏而导致 FileNotFoundException 自动跳过。
         */
        fun toSafePlaybackUri(pathOrUrl: String): Uri {
            val trimmed = pathOrUrl.trim()
            return if (
                trimmed.startsWith("http://", ignoreCase = true) ||
                trimmed.startsWith("https://", ignoreCase = true) ||
                trimmed.startsWith("content://", ignoreCase = true) ||
                trimmed.startsWith("file://", ignoreCase = true)
            ) {
                Uri.parse(trimmed)
            } else if (trimmed.startsWith("/")) {
                Uri.Builder().scheme("file").authority("").path(trimmed).build()
            } else {
                Uri.fromFile(File(trimmed))
            }
        }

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

        private val _audioSinkState = MutableStateFlow(AudioSinkSnapshot())
        val audioSinkState: StateFlow<AudioSinkSnapshot> = _audioSinkState.asStateFlow()

        private val _audioRouteState = MutableStateFlow(AudioRouteInfo())
        val audioRouteState: StateFlow<AudioRouteInfo> = _audioRouteState.asStateFlow()

        private val _isPlayingState = MutableStateFlow(false)
        val isPlayingState: StateFlow<Boolean> = _isPlayingState.asStateFlow()

        private val _availableOutputsState = MutableStateFlow<List<OutputEndpointInfo>>(emptyList())
        val availableOutputsState: StateFlow<List<OutputEndpointInfo>> = _availableOutputsState.asStateFlow()

        private val _preferredOutputDeviceId = MutableStateFlow<Int?>(null)
        val preferredOutputDeviceId: StateFlow<Int?> = _preferredOutputDeviceId.asStateFlow()

        private val _outputSwitchFallbackEvents = MutableSharedFlow<String>(extraBufferCapacity = 4)
        val outputSwitchFallbackEvents: SharedFlow<String> = _outputSwitchFallbackEvents.asSharedFlow()

        fun openSystemOutputSwitcher(context: Context): Boolean {
            // Release any per-app device pin so AURALIS follows the user's System Media Output choice cleanly
            instance?.clearPreferredOutputPinForSystemSwitcher()
            if (Build.VERSION.SDK_INT >= 34) {
                try {
                    val router = context.getSystemService(android.media.MediaRouter2::class.java)
                        ?: android.media.MediaRouter2.getInstance(context)
                    if (router.showSystemOutputSwitcher()) return true
                } catch (_: Exception) {}
            }
            val panelIntent = Intent("com.android.settings.panel.action.MEDIA_OUTPUT").apply {
                putExtra("com.android.settings.panel.extra.PACKAGE_NAME", context.packageName)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            try {
                context.startActivity(panelIntent)
                return true
            } catch (_: Exception) {}
            return try {
                context.startActivity(
                    Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
                true
            } catch (_: Exception) {
                false
            }
        }

        @Volatile var isCrossfading = false
        @Volatile var targetVolume = 1.0f
        @Volatile var activePlayerSlot = 0
        private val slotTargetVolumes = floatArrayOf(1.0f, 1.0f)

        fun setSlotTargetVolume(slot: Int, volume: Float) {
            val clamped = volume.coerceIn(0f, 1f)
            if (slot in slotTargetVolumes.indices) {
                slotTargetVolumes[slot] = clamped
            }
            if (slot == activePlayerSlot) {
                targetVolume = clamped
            }
        }

        fun getSlotTargetVolume(slot: Int): Float =
            if (slot in slotTargetVolumes.indices) slotTargetVolumes[slot] else targetVolume
        /** 睡眠定时"听完当前这首再停"：置为 true 后，当前歌曲播完就暂停，不再进入下一首（也不再淡入淡出 / 智能切歌）。 */
        @Volatile var pauseAfterCurrentRequested = false

        // Android Auto 浏览树节点 ID
        const val ROOT_ID          = "root"
        const val NODE_ALL         = "node_all"
        const val NODE_FAVORITES   = "node_favorites"
        const val NODE_RECENT      = "node_recent"
        const val NODE_MOST_PLAYED = "node_most_played"
        const val NODE_ALBUMS      = "node_albums"
        const val NODE_ARTISTS     = "node_artists"
        const val NODE_PLAYLISTS   = "node_playlists"

        // MediaSession 自定义控制指令（通知栏 & Android Auto & 小组件共用）
        const val CMD_TOGGLE_FAVORITE = "com.auralis.app.CMD_TOGGLE_FAVORITE"
        const val CMD_TOGGLE_SHUFFLE  = "com.auralis.app.CMD_TOGGLE_SHUFFLE"
        const val CMD_ENSURE_PLAY     = "com.auralis.app.CMD_ENSURE_PLAY"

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
    @Volatile private var p1SinkSnapshot: AudioSinkSnapshot = AudioSinkSnapshot()
    @Volatile private var p2SinkSnapshot: AudioSinkSnapshot = AudioSinkSnapshot()
    @Volatile private var p1RoutedDevice: AudioDeviceInfo? = null
    @Volatile private var p2RoutedDevice: AudioDeviceInfo? = null
    private fun currentTrackRoutedDevice(): AudioDeviceInfo? =
        if (isUsingPlayer2) p2RoutedDevice else p1RoutedDevice
    @Volatile private var currentTrackPath: String = ""
    @Volatile private var activeFloatOutput: Boolean = false
    @Volatile private var p1OffloadActive: Boolean = false
    @Volatile private var p2OffloadActive: Boolean = false
    private lateinit var sharedAudioAttributes: AudioAttributes

    private var lastAppliedEqDeviceKey: String = ""
    @Volatile private var currentTrackFavorite: Boolean = false

    private val usbDeviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
            refreshAudioRouteAndDeviceEq(showToast = true)
            if (DeviceEqProfileStore.isAutoResumeOnConnectEnabled(this@PlaybackService)) {
                val hasHeadset = addedDevices.any { dev ->
                    val rt = DeviceEqProfileStore.routeTypeForDevice(dev)
                    rt == AudioRouteType.USB_DAC || rt == AudioRouteType.BLUETOOTH || rt == AudioRouteType.WIRED
                }
                if (hasHeadset) {
                    crossfadeHandler.postDelayed({
                        val active = getActivePlayer()
                        if (active != null && !active.isPlaying && active.mediaItemCount > 0 && active.playerError == null) {
                            active.play()
                        }
                    }, 350L)
                }
            }
            if (!desiredBitPerfect) return
            val prefId = _preferredOutputDeviceId.value
            val usb = addedDevices.firstOrNull {
                it.type == AudioDeviceInfo.TYPE_USB_DEVICE || it.type == AudioDeviceInfo.TYPE_USB_HEADSET
            }
            if (usb != null && (prefId == null || prefId == usb.id)) {
                Log.i("Auralis-BitPerfect", "检测到 USB DAC 接入，重新协商 Bit-perfect")
                negotiateBitPerfectForPath(currentTrackPath, showToast = true)
            }
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {
            val removedIds = removedDevices.map { it.id }.toSet()
            if (_preferredOutputDeviceId.value != null && _preferredOutputDeviceId.value in removedIds) {
                _preferredOutputDeviceId.value = null
                crossfadeHandler.post {
                    player?.setPreferredAudioDevice(null)
                    player2?.setPreferredAudioDevice(null)
                }
            }
            refreshAudioRouteAndDeviceEq(showToast = true)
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

    private val audioPlaybackCallback = if (Build.VERSION.SDK_INT >= 26) {
        object : AudioManager.AudioPlaybackCallback() {
            override fun onPlaybackConfigChanged(configs: MutableList<android.media.AudioPlaybackConfiguration>?) {
                refreshAudioRouteAndDeviceEq(showToast = false)
            }
        }
    } else null

    internal var player: ExoPlayer? = null
    internal var player2: ExoPlayer? = null
    internal var isUsingPlayer2 = false

    private val serviceScope = CoroutineScope(Dispatchers.IO)
    private var systemLyricsOverlay: SystemLyricsOverlay? = null
    private var isShadowPreloading = false
    private var preloadedNextIndex = -1
    @Volatile private var lastWrittenWidgetCoverPath: String = ""
    @Volatile private var currentBtLyricLine: String = ""
    @Volatile private var btLyricsEnabledCached: Boolean = false
    private var wrapperP1: BtLyricsForwardingPlayer? = null
    private var wrapperP2: BtLyricsForwardingPlayer? = null
    private var transitionWakeLock: PowerManager.WakeLock? = null
    private var consecutiveErrorCount = 0
    private var lastErrorTrackPath = ""

    /**
     * 切歌/错误恢复/通知栏控制时短暂持锁（自动超时释放），防止三星 One UI / Doze 在曲目交界瞬间
     * 冻结 CPU 导致下一首解码器或 AudioTrack 初始化卡死。
     */
    private fun acquireTransitionWakeLock(timeoutMs: Long = 10_000L) {
        try {
            val wl = transitionWakeLock ?: (getSystemService(Context.POWER_SERVICE) as? PowerManager)
                ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Auralis:TrackTransition")
                ?.apply { setReferenceCounted(false) }
                ?.also { transitionWakeLock = it }
            wl?.acquire(timeoutMs)
        } catch (_: Exception) {}
    }

    private fun clearPauseAfterCurrentFlag() {
        if (pauseAfterCurrentRequested || pauseAtEndApplied) {
            pauseAfterCurrentRequested = false
            pauseAtEndApplied = false
            try {
                player?.setPauseAtEndOfMediaItems(false)
                player2?.setPauseAtEndOfMediaItems(false)
            } catch (_: Exception) {}
        }
    }

    private fun handleActivePlayerError(p: ExoPlayer, slotIsP2: Boolean, error: androidx.media3.common.PlaybackException) {
        val isActive = (slotIsP2 == isUsingPlayer2) && (unwrapExoPlayer(mediaSession?.player) === p)
        Log.e("Auralis-Playback", "Player error (slotP2=$slotIsP2 active=$isActive): ${error.errorCodeName} - ${error.message}", error)
        if (!isActive || isCrossfading) return

        acquireTransitionWakeLock(10_000L)
        val failedPath = p.currentMediaItem?.mediaId.orEmpty()
        val sameTrack = failedPath.isNotEmpty() && failedPath == lastErrorTrackPath
        lastErrorTrackPath = failedPath
        consecutiveErrorCount++

        crossfadeHandler.postDelayed({
            try {
                if (unwrapExoPlayer(mediaSession?.player) !== p) return@postDelayed
                if (p.playbackState != Player.STATE_IDLE && p.playerError == null) return@postDelayed
                clearPauseAfterCurrentFlag()
                if (!sameTrack && consecutiveErrorCount <= 3) {
                    // 瞬态解码器 / AudioTrack 切换报错（常见于息屏换采样率或三星 c2.sec.*）：先原地重试一次
                    Log.w("Auralis-Playback", "尝试原地恢复播放: $failedPath (attempt=$consecutiveErrorCount)")
                    val pos = p.currentPosition.coerceAtLeast(0L)
                    if (pos > 0L) p.seekTo(pos)
                    p.prepare()
                    p.play()
                } else if (consecutiveErrorCount <= 3 && p.hasNextMediaItem()) {
                    // 同一曲目连续失败：自动跳到下一首并重新 prepare，防止后台永久卡死
                    Log.w("Auralis-Playback", "曲目连续失败，自动跳过到下一首: $failedPath")
                    p.seekToNextMediaItem()
                    p.prepare()
                    p.play()
                } else {
                    Log.e("Auralis-Playback", "连续失败次数过多($consecutiveErrorCount)，停止自动重试")
                }
            } catch (e: Exception) {
                Log.e("Auralis-Playback", "错误自动恢复异常: ${e.message}")
            }
        }, 280L)
    }

    private var microFadeRunnable: Runnable? = null

    private fun cancelMicroFade() {
        microFadeRunnable?.let { crossfadeHandler.removeCallbacks(it) }
        microFadeRunnable = null
    }

    private fun shouldUseMicroFade(): Boolean =
        DeviceEqProfileStore.isMicroFadeEnabled(this) &&
            !isCurrentlyBitPerfect &&
            !isCurrentlyOffload &&
            !isCrossfading

    private fun fadePlayerVolume(
        targetPlayer: ExoPlayer,
        fromVol: Float,
        toVol: Float,
        durationMs: Long = 140L,
        onComplete: (() -> Unit)? = null
    ) {
        cancelMicroFade()
        val startMs = android.os.SystemClock.elapsedRealtime()
        val step = object : Runnable {
            override fun run() {
                val elapsed = android.os.SystemClock.elapsedRealtime() - startMs
                val vol = DeviceEqProfileStore.computeMicroFadeVolume(elapsed, durationMs, fromVol, toVol)
                if (!isCrossfading) {
                    try { targetPlayer.volume = vol } catch (_: Exception) {}
                }
                if (elapsed < durationMs && !isCrossfading) {
                    crossfadeHandler.postDelayed(this, 16L)
                } else {
                    microFadeRunnable = null
                    if (!isCrossfading) {
                        try { targetPlayer.volume = toVol } catch (_: Exception) {}
                    }
                    onComplete?.invoke()
                }
            }
        }
        microFadeRunnable = step
        step.run()
    }

    private inner class BtLyricsForwardingPlayer(val wrappedExo: ExoPlayer) :
        androidx.media3.common.ForwardingPlayer(wrappedExo) {
        private val sessionListeners = java.util.concurrent.CopyOnWriteArraySet<Player.Listener>()
        @Volatile private var pendingPauseFade = false

        override fun isPlaying(): Boolean = if (pendingPauseFade) false else super.isPlaying()

        override fun getPlayWhenReady(): Boolean = if (pendingPauseFade) false else super.getPlayWhenReady()

        private fun reviveIfStopped(forcePlay: Boolean) {
            pendingPauseFade = false
            acquireTransitionWakeLock(8_000L)
            clearPauseAfterCurrentFlag()
            val needsPrepare = wrappedExo.playbackState == Player.STATE_IDLE || wrappedExo.playerError != null
            if (needsPrepare) {
                wrappedExo.prepare()
            }
            if (forcePlay || needsPrepare) {
                wrappedExo.play()
            }
        }

        private fun abortRunningCrossfadeForManualSwitch() {
            if (fadePhase == FadePhase.RUNNING) {
                activeCrossfadeAbort?.invoke()
            } else if (fadePhase == FadePhase.PENDING) {
                val shadow = pendingFadeShadow ?: if (isUsingPlayer2) player else player2
                if (shadow != null) cancelPendingCrossfade(shadow, "manual track switch")
            }
        }

        override fun play() {
            pendingPauseFade = false
            acquireTransitionWakeLock(8_000L)
            clearPauseAfterCurrentFlag()
            if (wrappedExo.playbackState == Player.STATE_IDLE || wrappedExo.playerError != null) {
                wrappedExo.prepare()
            } else if (wrappedExo.playbackState == Player.STATE_ENDED) {
                wrappedExo.seekTo(0L)
            }
            if (isCrossfading) {
                cancelMicroFade()
                super.play()
                return
            }
            val targetVol = getSlotTargetVolume(activePlayerSlot)
            if (shouldUseMicroFade()) {
                cancelMicroFade()
                val startVol = minOf(0.02f, targetVol)
                wrappedExo.volume = startVol
                super.play()
                fadePlayerVolume(wrappedExo, startVol, targetVol, 120L)
            } else {
                cancelMicroFade()
                wrappedExo.volume = targetVol
                super.play()
            }
        }

        override fun setPlayWhenReady(playWhenReady: Boolean) {
            if (playWhenReady) {
                pendingPauseFade = false
                if (!isCrossfading) {
                    cancelMicroFade()
                    try { wrappedExo.volume = getSlotTargetVolume(activePlayerSlot) } catch (_: Exception) {}
                }
            }
            super.setPlayWhenReady(playWhenReady)
        }

        override fun pause() {
            if (shouldUseMicroFade() && wrappedExo.isPlaying && !pendingPauseFade) {
                pendingPauseFade = true
                // Immediately inform UI listeners so Play/Pause flips ONCE with zero bounce during fade-out
                sessionListeners.forEach { listener ->
                    listener.onPlayWhenReadyChanged(false, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
                    listener.onIsPlayingChanged(false)
                }
                fadePlayerVolume(wrappedExo, wrappedExo.volume.coerceIn(0f, 1f), 0f, 90L) {
                    if (pendingPauseFade) {
                        pendingPauseFade = false
                        super.pause()
                    }
                    if (!isCrossfading) {
                        try { wrappedExo.volume = getSlotTargetVolume(activePlayerSlot) } catch (_: Exception) {}
                    }
                }
            } else {
                pendingPauseFade = false
                cancelMicroFade()
                super.pause()
                if (!isCrossfading) {
                    try { wrappedExo.volume = getSlotTargetVolume(activePlayerSlot) } catch (_: Exception) {}
                }
            }
        }

        override fun seekToNext() {
            abortRunningCrossfadeForManualSwitch()
            val shouldRevive = wrappedExo.playbackState == Player.STATE_IDLE ||
                wrappedExo.playbackState == Player.STATE_ENDED ||
                wrappedExo.playerError != null ||
                !wrappedExo.isPlaying
            clearPauseAfterCurrentFlag()
            super.seekToNext()
            reviveIfStopped(forcePlay = shouldRevive)
        }

        override fun seekToNextMediaItem() {
            abortRunningCrossfadeForManualSwitch()
            val shouldRevive = wrappedExo.playbackState == Player.STATE_IDLE ||
                wrappedExo.playbackState == Player.STATE_ENDED ||
                wrappedExo.playerError != null ||
                !wrappedExo.isPlaying
            clearPauseAfterCurrentFlag()
            super.seekToNextMediaItem()
            reviveIfStopped(forcePlay = shouldRevive)
        }

        override fun seekToPrevious() {
            abortRunningCrossfadeForManualSwitch()
            val shouldRevive = wrappedExo.playbackState == Player.STATE_IDLE ||
                wrappedExo.playbackState == Player.STATE_ENDED ||
                wrappedExo.playerError != null ||
                !wrappedExo.isPlaying
            clearPauseAfterCurrentFlag()
            super.seekToPrevious()
            reviveIfStopped(forcePlay = shouldRevive)
        }

        override fun seekToPreviousMediaItem() {
            abortRunningCrossfadeForManualSwitch()
            val shouldRevive = wrappedExo.playbackState == Player.STATE_IDLE ||
                wrappedExo.playbackState == Player.STATE_ENDED ||
                wrappedExo.playerError != null ||
                !wrappedExo.isPlaying
            clearPauseAfterCurrentFlag()
            super.seekToPreviousMediaItem()
            reviveIfStopped(forcePlay = shouldRevive)
        }

        override fun seekToDefaultPosition(mediaItemIndex: Int) {
            abortRunningCrossfadeForManualSwitch()
            super.seekToDefaultPosition(mediaItemIndex)
        }

        override fun setMediaItems(
            mediaItems: MutableList<MediaItem>,
            startIndex: Int,
            startPositionMs: Long
        ) {
            abortRunningCrossfadeForManualSwitch()
            super.setMediaItems(mediaItems, startIndex, startPositionMs)
        }

        override fun addListener(listener: Player.Listener) {
            sessionListeners.add(listener)
            super.addListener(listener)
        }

        override fun removeListener(listener: Player.Listener) {
            sessionListeners.remove(listener)
            super.removeListener(listener)
        }

        override fun getMediaMetadata(): MediaMetadata {
            val base = super.getMediaMetadata()
            val lyric = currentBtLyricLine
            if (btLyricsEnabledCached && lyric.isNotBlank()) {
                return base.buildUpon()
                    .setAlbumTitle("♪ $lyric")
                    .setSubtitle("♪ $lyric")
                    .build()
            }
            val curId = wrappedExo.currentMediaItem?.mediaId ?: currentTrackPath
            val bp = _bitPerfectStatus.value
            val cachedLevel = if (curId.isNotEmpty()) {
                AudioCache.getFromMemory(curId)?.spec?.takeIf { it.level != AudioLevel.STANDARD }?.level?.label
            } else null
            val subtitleTag = when {
                bp.active && bp.appliedSampleRate > 0 -> {
                    val khz = bp.appliedSampleRate / 1000.0
                    val rate = if (khz % 1.0 == 0.0) "${khz.toInt()}kHz" else String.format("%.1fkHz", khz)
                    if (cachedLevel != null) "$cachedLevel · DIRECT $rate" else "DIRECT $rate"
                }
                cachedLevel != null -> cachedLevel
                else -> null
            } ?: return base
            return base.buildUpon().setSubtitle(subtitleTag).build()
        }

        fun emitMetadataChanged() {
            val meta = mediaMetadata
            sessionListeners.forEach { it.onMediaMetadataChanged(meta) }
        }
    }

    private fun unwrapExoPlayer(p: Player?): ExoPlayer? = when (p) {
        is BtLyricsForwardingPlayer -> p.wrappedExo
        is ExoPlayer -> p
        else -> null
    }

    private fun sessionWrapperFor(exo: ExoPlayer): Player {
        if (exo === player) {
            val w = wrapperP1?.takeIf { it.wrappedExo === exo } ?: BtLyricsForwardingPlayer(exo).also { wrapperP1 = it }
            return w
        }
        if (exo === player2) {
            val w = wrapperP2?.takeIf { it.wrappedExo === exo } ?: BtLyricsForwardingPlayer(exo).also { wrapperP2 = it }
            return w
        }
        return exo
    }

    // EQ (per-slot AudioEffect bundles prevent crossfade handover from stripping effects off the fading-out player)
    private class SessionEffects(
        val sessionId: Int,
        val equalizer: android.media.audiofx.Equalizer?,
        val bassBoost: android.media.audiofx.BassBoost?,
        val loudnessEnhancer: android.media.audiofx.LoudnessEnhancer?
    ) {
        fun release() {
            try { equalizer?.release() } catch (_: Exception) {}
            try { bassBoost?.release() } catch (_: Exception) {}
            try { loudnessEnhancer?.release() } catch (_: Exception) {}
        }
    }
    private val slotEffects = arrayOfNulls<SessionEffects>(2)
    private var equalizer: android.media.audiofx.Equalizer? = null
    private var bassBoost: android.media.audiofx.BassBoost? = null
    private var loudnessEnhancer: android.media.audiofx.LoudnessEnhancer? = null

    fun currentActivePlayerForDream(): Player? = getActivePlayer()

    /** 供 EQ 控制台等无需绑定 MediaController 的独立浮窗直接切换播放 / 暂停。 */
    fun togglePlayPauseFromUi() {
        crossfadeHandler.post {
            val p = getActivePlayer() ?: return@post
            if (p.mediaItemCount > 0) {
                if (p.isPlaying) {
                    p.pause()
                    _isPlayingState.value = false
                } else {
                    p.play()
                    _isPlayingState.value = true
                }
            } else {
                restorePlaybackState(autoPlayAfterRestore = true)
            }
        }
    }

    private fun updateBtLyricsLine() {
        val prefs = getSharedPreferences("MusicSyncPrefs", Context.MODE_PRIVATE)
        val btEnabled = prefs.getBoolean("bluetooth_lyrics_enabled", false)
        val statusBarEnabled = prefs.getBoolean(StatusBarLyricsHelper.KEY_ENABLED, false)
        if (!btEnabled && !statusBarEnabled) {
            if (btLyricsEnabledCached || currentBtLyricLine.isNotEmpty()) {
                btLyricsEnabledCached = false
                currentBtLyricLine = ""
                (mediaSession?.player as? BtLyricsForwardingPlayer)?.emitMetadataChanged()
            }
            StatusBarLyricsHelper.clear(this)
            return
        }
        btLyricsEnabledCached = btEnabled
        val p = getActivePlayer() ?: return
        if (!p.isPlaying) {
            if (statusBarEnabled) StatusBarLyricsHelper.clear(this)
            return
        }
        val path = p.currentMediaItem?.mediaId ?: return
        val lines = PlayerStateHolder.lrcLines.value
        val nextLyric = if (PlayerStateHolder.lrcLoadedForPath.value == path && lines.isNotEmpty()) {
            val pos = p.currentPosition
            lines.lastOrNull { it.timeMs <= pos }?.text?.trim().orEmpty()
        } else ""
        if (btEnabled && nextLyric != currentBtLyricLine) {
            currentBtLyricLine = nextLyric
            (mediaSession?.player as? BtLyricsForwardingPlayer)?.emitMetadataChanged()
        } else if (!btEnabled && currentBtLyricLine.isNotEmpty()) {
            currentBtLyricLine = ""
            (mediaSession?.player as? BtLyricsForwardingPlayer)?.emitMetadataChanged()
        }
        if (statusBarEnabled) {
            StatusBarLyricsHelper.update(this, nextLyric, p.isPlaying)
        }
    }

    private val crossfadeHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val crossfadeCheckRunnable = object : Runnable {
        override fun run() {
            try {
                checkSmartCut()
                checkCrossfadeTransition()
                updateBtLyricsLine()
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
        CrossfeedEngine.loadFromPrefs(this)
        ParametricEqEngine.loadFromPrefs(this)
        val wantBitPerfect = prefs.getBoolean("enable_bit_perfect", false)
        val wantInitialOffload = if (wantBitPerfect) false else prefs.getBoolean("enable_offload", false)
        desiredBitPerfect = wantBitPerfect
        CrossfeedEngine.setDirectBypass(wantBitPerfect || wantInitialOffload)
        ParametricEqEngine.setBypassed(wantBitPerfect || wantInitialOffload)
        activeFloatOutput = resolveShouldUseFloatOutput()

        sharedAudioAttributes = AudioAttributes.Builder()
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .setUsage(C.USAGE_MEDIA)
            .setSpatializationBehavior(C.SPATIALIZATION_BEHAVIOR_AUTO)
            .build()

        val loadControl1 = DefaultLoadControl.Builder()
            .setBufferDurationsMs(15_000, 50_000, 220, 800).build()
        val loadControl2 = DefaultLoadControl.Builder()
            .setBufferDurationsMs(15_000, 50_000, 220, 800).build()

        activePlayerSlot = 0
        player  = createPlayer(createRenderersFactory(activeFloatOutput, isSecondPlayer = false), sharedAudioAttributes, loadControl1, handleAudioFocus = true)
        player2 = createPlayer(createRenderersFactory(activeFloatOutput, isSecondPlayer = true), sharedAudioAttributes, loadControl2, handleAudioFocus = false)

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
        if (Build.VERSION.SDK_INT >= 26 && audioPlaybackCallback != null) {
            audioManager.registerAudioPlaybackCallback(audioPlaybackCallback, crossfadeHandler)
        }
        refreshAudioRouteAndDeviceEq(showToast = false)

        val sessionActivityIntent = Intent(this, MainActivity::class.java).apply {
            action = "OPEN_PLAYER_FULLSCREEN"
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val sessionActivityPendingIntent = PendingIntent.getActivity(
            this, 0, sessionActivityIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        // MediaLibrarySession（兼容 Android Auto + Bluetooth AVRCP Live Lyrics）
        mediaSession = MediaLibrarySession.Builder(this, sessionWrapperFor(builtPlayer), CustomSessionCallback())
            .setSessionActivity(sessionActivityPendingIntent)
            .setBitmapLoader(LocalOnlyBitmapLoader())
            .build()
        syncSessionCustomLayout()

        serviceScope.launch {
            AppDatabase.getDatabase(this@PlaybackService).songDao().getFavoriteSongs().collect { favs ->
                val curPath = currentTrackPath
                val isFav = curPath.isNotEmpty() && favs.any { it.data == curPath }
                if (isFav != currentTrackFavorite) {
                    currentTrackFavorite = isFav
                    kotlinx.coroutines.withContext(Dispatchers.Main) {
                        syncSessionCustomLayout()
                        updateWidgetState()
                    }
                }
            }
        }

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

        // 系统级悬浮歌词（切到别的应用也能看）。每次都取会话当前的底层播放器
        PlayerStateHolder.setLyricsOverlayEnabled(prefs.getBoolean("lyrics_overlay_enabled", false))
        systemLyricsOverlay = SystemLyricsOverlay(this) { unwrapExoPlayer(mediaSession?.player) ?: getActivePlayer() }.also { it.start() }

        // 恢复上次关闭前的播放队列/进度
        restorePlaybackState()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? = mediaSession

    override fun onTaskRemoved(rootIntent: Intent?) {
        savePlaybackState(getActivePlayer())
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        savePlaybackState(getActivePlayer())
        AuralisCloudRelay.setPlaybackActive(this, false)
        instance = null
        try { transitionWakeLock?.let { if (it.isHeld) it.release() } } catch (_: Exception) {}
        transitionWakeLock = null
        crossfadeHandler.removeCallbacksAndMessages(null)
        try { audioManager.unregisterAudioDeviceCallback(usbDeviceCallback) } catch (_: Exception) {}
        if (Build.VERSION.SDK_INT >= 26 && audioPlaybackCallback != null) {
            try { audioManager.unregisterAudioPlaybackCallback(audioPlaybackCallback) } catch (_: Exception) {}
        }
        systemLyricsOverlay?.stop(); systemLyricsOverlay = null
        StatusBarLyricsHelper.clear(this)
        tryDisableUsbBitPerfect(showToast = false)
        equalizer?.release(); equalizer = null
        bassBoost?.release(); bassBoost = null
        loudnessEnhancer?.release(); loudnessEnhancer = null
        unwrapExoPlayer(mediaSession?.player)?.release()
        mediaSession?.release()
        mediaSession = null
        wrapperP1 = null
        wrapperP2 = null
        player?.release()
        player2?.release()
        player = null
        player2 = null
        super.onDestroy()
    }

    // ─────────────────────────────────────────────────────────
    // 通知栏 & Android Auto 自定义按钮
    // ─────────────────────────────────────────────────────────

    private fun buildCustomLayoutButtons(): ImmutableList<CommandButton> {
        val activeP = getActivePlayer()
        val shuffleOn = activeP?.shuffleModeEnabled ?: false
        val repeatMode = activeP?.repeatMode ?: Player.REPEAT_MODE_OFF
        val favBtn = CommandButton.Builder(
            if (currentTrackFavorite) CommandButton.ICON_HEART_FILLED else CommandButton.ICON_HEART_UNFILLED
        )
            .setSessionCommand(SessionCommand(CMD_TOGGLE_FAVORITE, Bundle.EMPTY))
            .setCustomIconResId(
                if (currentTrackFavorite) R.drawable.ic_notif_fav_filled else R.drawable.ic_notif_fav_border
            )
            .setDisplayName(
                getString(if (currentTrackFavorite) R.string.notif_action_unfavorite else R.string.notif_action_favorite)
            )
            .setSlots(CommandButton.SLOT_FORWARD_SECONDARY)
            .setEnabled(true)
            .build()

        val (modeIcon, modeResId, modeLabel) = when {
            shuffleOn -> Triple(
                CommandButton.ICON_SHUFFLE_ON,
                R.drawable.ic_notif_shuffle_on,
                getString(R.string.play_mode_shuffle)
            )
            repeatMode == Player.REPEAT_MODE_ONE -> Triple(
                CommandButton.ICON_REPEAT_ONE,
                R.drawable.ic_notif_repeat_one,
                getString(R.string.play_mode_repeat_one)
            )
            repeatMode == Player.REPEAT_MODE_ALL -> Triple(
                CommandButton.ICON_REPEAT_ALL,
                R.drawable.ic_notif_repeat_all,
                getString(R.string.play_mode_repeat_all)
            )
            else -> Triple(
                CommandButton.ICON_SHUFFLE_OFF,
                R.drawable.ic_notif_sequence,
                getString(R.string.play_mode_sequence)
            )
        }
        val playModeBtn = CommandButton.Builder(modeIcon)
            .setSessionCommand(SessionCommand(CMD_TOGGLE_SHUFFLE, Bundle.EMPTY))
            .setCustomIconResId(modeResId)
            .setDisplayName(modeLabel)
            .setSlots(CommandButton.SLOT_BACK_SECONDARY)
            .setEnabled(true)
            .build()

        return ImmutableList.of(playModeBtn, favBtn)
    }

    private fun syncSessionCustomLayout() {
        mediaSession?.setCustomLayout(buildCustomLayoutButtons())
    }

    private fun refreshFavoriteStatusForCurrentTrack(path: String) {
        if (path.isEmpty()) {
            currentTrackFavorite = false
            return
        }
        serviceScope.launch {
            val isFav = AppDatabase.getDatabase(this@PlaybackService).songDao().getSongByPath(path)?.isFavorite ?: false
            if (isFav != currentTrackFavorite) {
                currentTrackFavorite = isFav
                kotlinx.coroutines.withContext(Dispatchers.Main) {
                    syncSessionCustomLayout()
                    updateWidgetState()
                }
            }
        }
    }

    private fun refreshAudioRouteAndDeviceEq(showToast: Boolean) {
        _availableOutputsState.value = DeviceEqProfileStore.listSelectableOutputs(this, audioManager)
        val liveRouted = if (getActivePlayer()?.isPlaying == true) currentTrackRoutedDevice() else null
        val route = DeviceEqProfileStore.resolveCurrentRoute(
            this,
            audioManager,
            _preferredOutputDeviceId.value,
            liveRouted
        )
        val prevRoute = _audioRouteState.value
        val changed = prevRoute.deviceKey != route.deviceKey || prevRoute.displayName != route.displayName
        _audioRouteState.value = route
        if (changed) {
            // Per-device safe volume memory: save previous route volume and restore target route volume
            if (DeviceEqProfileStore.isVolumeMemoryEnabled(this) && prevRoute.deviceKey != route.deviceKey) {
                try {
                    val curVol = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
                    val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                    if (prevRoute.deviceKey.isNotBlank()) {
                        DeviceEqProfileStore.saveDeviceVolume(this, prevRoute.deviceKey, curVol)
                    }
                    val savedTarget = DeviceEqProfileStore.getDeviceVolume(this, route.deviceKey)
                    val safeVol = DeviceEqProfileStore.resolveSafeRestoreVolume(savedTarget, maxVol, route.routeType, curVol)
                    if (safeVol != curVol) {
                        audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, safeVol, 0)
                    }
                } catch (_: SecurityException) {
                } catch (_: Exception) {}
            }
            android.os.Handler(android.os.Looper.getMainLooper()).post { updateWidgetState() }
        }
        if (!changed && lastAppliedEqDeviceKey == route.deviceKey) return

        if (!DeviceEqProfileStore.isAutoSwitchEnabled(this)) return
        val bound = DeviceEqProfileStore.getProfile(this, route.deviceKey) ?: return
        if (lastAppliedEqDeviceKey == route.deviceKey) return
        lastAppliedEqDeviceKey = route.deviceKey

        if (bound.exactFilters.isNotEmpty()) {
            ParametricEqEngine.saveExactFilters(this, bound.exactFilters)
        } else {
            ParametricEqEngine.clearExactFilters(this)
        }
        ParametricEqEngine.saveSettings(this, bound.enabled, bound.bandGainsDb, bound.preampDb)
        if (desiredBitPerfect || isCurrentlyOffload) {
            ParametricEqEngine.setBypassed(true)
        } else {
            val activeEq = equalizer
            if (activeEq != null) activeEq.enabled = bound.enabled
        }
        if (showToast) {
            crossfadeHandler.post {
                android.widget.Toast.makeText(
                    this,
                    getString(R.string.device_eq_applied_toast, bound.displayName),
                    android.widget.Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    private fun clearPreferredOutputPinForSystemSwitcher() {
        if (_preferredOutputDeviceId.value != null) {
            _preferredOutputDeviceId.value = null
            crossfadeHandler.post {
                try {
                    player?.setPreferredAudioDevice(null)
                    player2?.setPreferredAudioDevice(null)
                } catch (_: Exception) {}
            }
        }
    }

    fun syncAudioRouteFromSystem() {
        refreshAudioRouteAndDeviceEq(showToast = false)
    }

    fun selectOutputDevice(deviceId: Int?) {
        val rawDevice = if (deviceId != null) {
            audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).firstOrNull { it.id == deviceId }
        } else null
        val targetDevice = if (rawDevice != null) {
            DeviceEqProfileStore.resolvePreferredAudioDevice(audioManager, rawDevice.id) ?: rawDevice
        } else null
        val targetRoute = targetDevice?.let { DeviceEqProfileStore.routeInfoForDevice(this, it) }
        _preferredOutputDeviceId.value = rawDevice?.id

        val isTargetingUsb = targetDevice != null && (
            targetDevice.type == AudioDeviceInfo.TYPE_USB_DEVICE ||
                targetDevice.type == AudioDeviceInfo.TYPE_USB_HEADSET
            )
        val autoTargetsUsb = if (targetDevice == null) {
            DeviceEqProfileStore.resolveCurrentRoute(this, audioManager, null).routeType == AudioRouteType.USB_DAC
        } else false

        if (desiredBitPerfect) {
            val usb = findUsbDac()
            if (usb != null && (isTargetingUsb || (targetDevice == null && autoTargetsUsb))) {
                negotiateBitPerfectForPath(currentTrackPath, showToast = true)
            } else {
                tryDisableUsbBitPerfect(showToast = false)
                isCurrentlyBitPerfect = false
                _bitPerfectState.value = false
                activeMixerDeviceId = -1
                activeMixerRate = 0
                activeMixerEncoding = AudioFormat.ENCODING_INVALID
                _bitPerfectStatus.value = BitPerfectStatus()
            }
        }

        crossfadeHandler.post {
            try {
                player?.setPreferredAudioDevice(targetDevice)
                player2?.setPreferredAudioDevice(targetDevice)
                // Re-prepare active ExoPlayer so DefaultAudioSink rebuilds AudioTrack on the chosen HAL route
                if (!isCrossfading) {
                    val active = getActivePlayer()
                    if (active != null && active.mediaItemCount > 0) {
                        val pos = active.currentPosition.coerceAtLeast(0L)
                        val idx = active.currentMediaItemIndex.coerceAtLeast(0)
                        val wasPlaying = active.playWhenReady || active.isPlaying
                        active.stop()
                        active.seekTo(idx, pos)
                        active.prepare()
                        active.playWhenReady = wasPlaying
                        crossfadeHandler.postDelayed({
                            refreshAudioRouteAndDeviceEq(showToast = false)
                            val sid = getActivePlayer()?.audioSessionId ?: 0
                            if (sid != 0 && !desiredBitPerfect && !isCurrentlyOffload) {
                                initEqualizer(sid)
                            }
                            updateWidgetState()
                        }, 260L)
                    }
                }
            } catch (e: Exception) {
                Log.w("Auralis-Route", "selectOutputDevice failed: ${e.message}")
            }
            crossfadeHandler.postDelayed({
                val activePlaying = getActivePlayer()?.isPlaying == true
                if (targetRoute != null && activePlaying) {
                    val routed = currentTrackRoutedDevice()
                    val routedInfo = routed?.let { DeviceEqProfileStore.routeInfoForDevice(this, it) }
                    val matched = if (routedInfo != null) {
                        routedInfo.routeType == targetRoute.routeType
                    } else {
                        val sysRoute = DeviceEqProfileStore.resolveCurrentRoute(this, audioManager, null)
                        sysRoute.routeType == targetRoute.routeType
                    }
                    if (!matched) {
                        // Samsung/Android AudioPolicy overrode AudioTrack.setPreferredDevice (e.g. USB <-> BT A2DP)
                        _preferredOutputDeviceId.value = null
                        try {
                            player?.setPreferredAudioDevice(null)
                            player2?.setPreferredAudioDevice(null)
                        } catch (_: Exception) {}
                        refreshAudioRouteAndDeviceEq(showToast = false)
                        _outputSwitchFallbackEvents.tryEmit(targetRoute.displayName)
                        return@postDelayed
                    }
                    android.widget.Toast.makeText(
                        this,
                        getString(R.string.output_route_switched_toast, targetRoute.displayName),
                        android.widget.Toast.LENGTH_SHORT
                    ).show()
                } else if (targetRoute != null) {
                    android.widget.Toast.makeText(
                        this,
                        getString(R.string.output_route_switched_toast, targetRoute.displayName),
                        android.widget.Toast.LENGTH_SHORT
                    ).show()
                }
                refreshAudioRouteAndDeviceEq(showToast = false)
            }, 650L)
        }
        refreshAudioRouteAndDeviceEq(showToast = true)
    }

    // ─────────────────────────────────────────────────────────
    // Android Auto 浏览树与控制回调
    // ─────────────────────────────────────────────────────────

    private inner class CustomSessionCallback : MediaLibrarySession.Callback {

        override fun onConnect(
            session: MediaSession,
            controller: MediaSession.ControllerInfo
        ): MediaSession.ConnectionResult {
            val baseResult = super.onConnect(session, controller)
            val sessionCommands = baseResult.availableSessionCommands.buildUpon()
                .add(SessionCommand(CMD_TOGGLE_FAVORITE, Bundle.EMPTY))
                .add(SessionCommand(CMD_TOGGLE_SHUFFLE, Bundle.EMPTY))
                .add(SessionCommand(CMD_ENSURE_PLAY, Bundle.EMPTY))
                .build()
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                .setAvailableSessionCommands(sessionCommands)
                .setAvailablePlayerCommands(baseResult.availablePlayerCommands)
                .setCustomLayout(buildCustomLayoutButtons())
                .build()
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle
        ): ListenableFuture<SessionResult> {
            when (customCommand.customAction) {
                CMD_TOGGLE_FAVORITE -> {
                    val activePath = getActivePlayer()?.currentMediaItem?.mediaId ?: currentTrackPath
                    if (activePath.isNotEmpty()) {
                        val nextFav = !currentTrackFavorite
                        currentTrackFavorite = nextFav
                        syncSessionCustomLayout()
                        updateWidgetState()
                        serviceScope.launch {
                            AppDatabase.getDatabase(this@PlaybackService).songDao()
                                .updateFavoriteStatus(activePath, nextFav)
                        }
                    }
                    return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
                CMD_TOGGLE_SHUFFLE -> {
                    val p = getActivePlayer()
                    if (p != null) {
                        when {
                            p.shuffleModeEnabled -> {
                                p.shuffleModeEnabled = false
                                p.repeatMode = Player.REPEAT_MODE_OFF
                            }
                            p.repeatMode == Player.REPEAT_MODE_OFF -> {
                                p.repeatMode = Player.REPEAT_MODE_ALL
                            }
                            p.repeatMode == Player.REPEAT_MODE_ALL -> {
                                p.repeatMode = Player.REPEAT_MODE_ONE
                            }
                            else -> {
                                p.repeatMode = Player.REPEAT_MODE_ALL
                                p.shuffleModeEnabled = true
                            }
                        }
                        syncSessionCustomLayout()
                        updateWidgetState()
                        savePlaybackState(p)
                    }
                    return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
                CMD_ENSURE_PLAY -> {
                    val p = getActivePlayer()
                    if (p != null) {
                        if (p.mediaItemCount > 0) {
                            if (p.isPlaying) p.pause() else p.play()
                        } else {
                            restorePlaybackState(autoPlayAfterRestore = true)
                        }
                    }
                    return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
            }
            return super.onCustomCommand(session, controller, customCommand, args)
        }

        override fun onGetLibraryRoot(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            params: MediaLibraryService.LibraryParams?
        ): ListenableFuture<LibraryResult<MediaItem>> {
            val rootExtras = Bundle().apply {
                putInt("android.media.browse.CONTENT_STYLE_BROWSABLE_HINT", 1)
                putInt("android.media.browse.CONTENT_STYLE_PLAYABLE_HINT", 1)
            }
            val mergedParams = MediaLibraryService.LibraryParams.Builder()
                .setExtras(rootExtras)
                .setRecent(params?.isRecent ?: false)
                .setOffline(true)
                .setSuggested(params?.isSuggested ?: false)
                .build()
            return Futures.immediateFuture(
                LibraryResult.ofItem(buildBrowsableItem(ROOT_ID, "Auralis", null), mergedParams)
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
                    val fullItems: List<MediaItem> = loadItemsForParent(parentId)
                    val safePage = page.coerceAtLeast(0)
                    val safeSize = if (pageSize <= 0 || pageSize == Int.MAX_VALUE) 200 else pageSize.coerceAtMost(200)
                    val fromIdx = safePage * safeSize
                    val paged = if (fromIdx >= fullItems.size) {
                        emptyList()
                    } else {
                        fullItems.subList(fromIdx, minOf(fromIdx + safeSize, fullItems.size))
                    }
                    LibraryResult.ofItemList(ImmutableList.copyOf(paged), params)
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
                val cleanPath = mediaId.substringAfter("|song=").ifEmpty { mediaId }
                val dao = AppDatabase.getDatabase(this@PlaybackService).songDao()
                val song = dao.getSongByPath(cleanPath)
                if (song != null) LibraryResult.ofItem(buildPlayableItem(song, parentId = null), null)
                else LibraryResult.ofError(androidx.media3.session.SessionError.ERROR_BAD_VALUE)
            }
        }

        override fun onSearch(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            params: MediaLibraryService.LibraryParams?
        ): ListenableFuture<LibraryResult<Void>> {
            return serviceScope.future {
                val results = searchSongsInDb(query)
                session.notifySearchResultChanged(browser, query, results.size, params)
                LibraryResult.ofVoid(params)
            }
        }

        override fun onGetSearchResult(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            page: Int,
            pageSize: Int,
            params: MediaLibraryService.LibraryParams?
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
            return serviceScope.future {
                val results = searchSongsInDb(query).map { buildPlayableItem(it, parentId = NODE_ALL) }
                val safePage = page.coerceAtLeast(0)
                val safeSize = if (pageSize <= 0 || pageSize == Int.MAX_VALUE) 100 else pageSize.coerceAtMost(100)
                val fromIdx = safePage * safeSize
                val paged = if (fromIdx >= results.size) emptyList() else results.subList(fromIdx, minOf(fromIdx + safeSize, results.size))
                LibraryResult.ofItemList(ImmutableList.copyOf(paged), params)
            }
        }

        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: List<MediaItem>
        ): ListenableFuture<List<MediaItem>> {
            return serviceScope.future {
                resolveRequestedMediaItems(mediaItems)
            }
        }

        override fun onSetMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: List<MediaItem>,
            startIndex: Int,
            startPositionMs: Long
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
            return serviceScope.future {
                // 语音搜索或单个列表项点击：补全整组上下文队列
                val first = mediaItems.firstOrNull()
                if (mediaItems.size == 1 && first != null) {
                    val query = first.requestMetadata.searchQuery
                    if (!query.isNullOrBlank()) {
                        val matched = searchSongsInDb(query).map { buildPlayableItem(it, parentId = null) }
                        if (matched.isNotEmpty()) {
                            return@future MediaSession.MediaItemsWithStartPosition(matched, 0, 0L)
                        }
                    }
                    val rawId = first.mediaId
                    val parentHint = first.mediaMetadata.extras?.getString("auralis_parent_id")
                    val cleanPath = rawId.substringAfter("|song=").ifEmpty { rawId }
                    val targetParent = parentHint?.takeIf { it.isNotBlank() } ?: NODE_ALL
                    if (cleanPath.isNotBlank()) {
                        val siblingItems = loadItemsForParent(targetParent).filter { it.mediaMetadata.isPlayable == true }
                        val idx = siblingItems.indexOfFirst { it.mediaId == cleanPath }
                        if (idx >= 0) {
                            return@future MediaSession.MediaItemsWithStartPosition(
                                siblingItems.map { stripParentExtra(it) },
                                idx,
                                startPositionMs.coerceAtLeast(0L)
                            )
                        }
                    }
                }
                val resolved = resolveRequestedMediaItems(mediaItems)
                MediaSession.MediaItemsWithStartPosition(
                    resolved,
                    startIndex.coerceIn(0, (resolved.size - 1).coerceAtLeast(0)),
                    startPositionMs
                )
            }
        }

        override fun onPlaybackResumption(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            isForPlayback: Boolean
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
            return serviceScope.future {
                val (items, idx, pos) = loadSavedPlaybackQueue()
                if (items.isNotEmpty()) {
                    MediaSession.MediaItemsWithStartPosition(items, idx, pos)
                } else {
                    val all = AppDatabase.getDatabase(this@PlaybackService).songDao().getAllSongs().first()
                    val built = all.take(100).map { buildPlayableItem(it, parentId = null) }
                    MediaSession.MediaItemsWithStartPosition(built, 0, 0L)
                }
            }
        }
    }

    private fun stripParentExtra(item: MediaItem): MediaItem {
        if (item.localConfiguration?.uri != null && item.mediaMetadata.extras == null) return item
        return item
    }

    private suspend fun searchSongsInDb(query: String): List<Song> {
        val q = query.trim().lowercase()
        val all = AppDatabase.getDatabase(this).songDao().getAllSongs().first()
        if (q.isEmpty()) return all.take(50)
        return all.filter { s ->
            s.title.lowercase().contains(q) ||
                s.artist.lowercase().contains(q) ||
                s.album.lowercase().contains(q)
        }
    }

    private suspend fun resolveRequestedMediaItems(requested: List<MediaItem>): List<MediaItem> {
        val dao = AppDatabase.getDatabase(this).songDao()
        val result = mutableListOf<MediaItem>()
        for (item in requested) {
            val query = item.requestMetadata.searchQuery
            if (item.mediaId.isEmpty() && !query.isNullOrBlank()) {
                result.addAll(searchSongsInDb(query).map { buildPlayableItem(it, parentId = null) })
                continue
            }
            if (item.localConfiguration != null) {
                result.add(item)
                continue
            }
            val cleanPath = item.mediaId.substringAfter("|song=").ifEmpty { item.mediaId }
            val song = dao.getSongByPath(cleanPath)
            if (song != null) {
                result.add(buildPlayableItem(song, parentId = null))
            } else {
                result.add(item)
            }
        }
        return result
    }

    // ─────────────────────────────────────────────────────────
    // Auto 浏览树构建
    // ─────────────────────────────────────────────────────────

    private fun browseStyleExtras(browsableStyle: Int = 1, playableStyle: Int = 1): Bundle = Bundle().apply {
        putInt("android.media.browse.CONTENT_STYLE_BROWSABLE_HINT", browsableStyle)
        putInt("android.media.browse.CONTENT_STYLE_PLAYABLE_HINT", playableStyle)
    }

    private suspend fun loadItemsForParent(parentId: String): List<MediaItem> = when {
        parentId == ROOT_ID          -> buildRootChildren()
        parentId == NODE_ALL         -> buildAllSongs()
        parentId == NODE_FAVORITES   -> buildFavorites()
        parentId == NODE_RECENT      -> buildRecentSongs()
        parentId == NODE_MOST_PLAYED -> buildMostPlayedSongs()
        parentId == NODE_ALBUMS      -> buildAlbumNodes()
        parentId == NODE_ARTISTS     -> buildArtistNodes()
        parentId == NODE_PLAYLISTS   -> buildPlaylistNodes()
        parentId.startsWith("playlist_") -> {
            val id = parentId.removePrefix("playlist_").toLongOrNull()
            if (id != null) buildPlaylistSongs(id, parentId) else emptyList()
        }
        parentId.startsWith("album_") -> {
            val albumName = URLDecoder.decode(parentId.removePrefix("album_"), "UTF-8")
            buildAlbumSongs(albumName, parentId)
        }
        parentId.startsWith("artist_") -> {
            val artistName = URLDecoder.decode(parentId.removePrefix("artist_"), "UTF-8")
            buildArtistSongs(artistName, parentId)
        }
        else -> emptyList()
    }

    private fun buildRootChildren(): List<MediaItem> = listOf(
        buildBrowsableItem(NODE_ALL, getString(R.string.tab_all_songs), null, mediaType = MediaMetadata.MEDIA_TYPE_FOLDER_MIXED, extras = browseStyleExtras(1, 1)),
        buildBrowsableItem(NODE_FAVORITES, getString(R.string.browse_favorites), null, mediaType = MediaMetadata.MEDIA_TYPE_FOLDER_MIXED, extras = browseStyleExtras(1, 1)),
        buildBrowsableItem(NODE_RECENT, getString(R.string.tab_recent), null, mediaType = MediaMetadata.MEDIA_TYPE_FOLDER_MIXED, extras = browseStyleExtras(1, 1)),
        buildBrowsableItem(NODE_MOST_PLAYED, getString(R.string.browse_most_played), null, mediaType = MediaMetadata.MEDIA_TYPE_FOLDER_MIXED, extras = browseStyleExtras(1, 1)),
        buildBrowsableItem(NODE_ALBUMS, getString(R.string.browse_albums), null, mediaType = MediaMetadata.MEDIA_TYPE_FOLDER_ALBUMS, extras = browseStyleExtras(2, 1)),
        buildBrowsableItem(NODE_ARTISTS, getString(R.string.browse_artists), null, mediaType = MediaMetadata.MEDIA_TYPE_FOLDER_ARTISTS, extras = browseStyleExtras(1, 1)),
        buildBrowsableItem(NODE_PLAYLISTS, getString(R.string.tab_playlists), null, mediaType = MediaMetadata.MEDIA_TYPE_FOLDER_PLAYLISTS, extras = browseStyleExtras(2, 1))
    )

    private suspend fun buildAllSongs(): List<MediaItem> =
        AppDatabase.getDatabase(this).songDao().getAllSongs().first().map { buildPlayableItem(it, NODE_ALL) }

    private suspend fun buildFavorites(): List<MediaItem> =
        AppDatabase.getDatabase(this).songDao().getFavoriteSongs().first().map { buildPlayableItem(it, NODE_FAVORITES) }

    private suspend fun buildRecentSongs(): List<MediaItem> =
        AppDatabase.getDatabase(this).songDao().getRecentlyPlayedSongs().first().map { buildPlayableItem(it, NODE_RECENT) }

    private suspend fun buildMostPlayedSongs(): List<MediaItem> =
        AppDatabase.getDatabase(this).songDao().getMostPlayedSongs().first().map { buildPlayableItem(it, NODE_MOST_PLAYED) }

    private suspend fun buildAlbumNodes(): List<MediaItem> {
        val all = AppDatabase.getDatabase(this).songDao().getAllSongs().first()
        return all.groupBy { it.album }
            .entries
            .sortedBy { it.key.lowercase() }
            .map { (album, songs) ->
                val encoded = URLEncoder.encode(album, "UTF-8")
                val coverUri = songs.firstOrNull()?.let { Uri.parse("auralis://cover?path=" + URLEncoder.encode(it.data, "UTF-8")) }
                buildBrowsableItem(
                    id = "album_$encoded",
                    title = album,
                    subtitle = songs.firstOrNull()?.artist,
                    artworkUri = coverUri,
                    mediaType = MediaMetadata.MEDIA_TYPE_ALBUM,
                    extras = browseStyleExtras(1, 1)
                )
            }
    }

    private suspend fun buildAlbumSongs(albumName: String, parentId: String): List<MediaItem> =
        AppDatabase.getDatabase(this).songDao().getAllSongs().first()
            .filter { it.album == albumName }
            .sortedWith(compareBy<Song> { if (it.discNumber > 0) it.discNumber else 999 }.thenBy { if (it.trackNumber > 0) it.trackNumber else 9999 }.thenBy { it.title.lowercase() })
            .map { buildPlayableItem(it, parentId) }

    private suspend fun buildArtistNodes(): List<MediaItem> {
        val all = AppDatabase.getDatabase(this).songDao().getAllSongs().first()
        return all.groupBy { it.artist }
            .entries
            .sortedBy { it.key.lowercase() }
            .map { (artist, songs) ->
                val encoded = URLEncoder.encode(artist, "UTF-8")
                val coverUri = songs.firstOrNull()?.let { Uri.parse("auralis://cover?path=" + URLEncoder.encode(it.data, "UTF-8")) }
                buildBrowsableItem(
                    id = "artist_$encoded",
                    title = artist,
                    subtitle = resources.getQuantityString(R.plurals.song_count_songs_plural, songs.size, songs.size),
                    artworkUri = coverUri,
                    mediaType = MediaMetadata.MEDIA_TYPE_ARTIST,
                    extras = browseStyleExtras(1, 1)
                )
            }
    }

    private suspend fun buildArtistSongs(artistName: String, parentId: String): List<MediaItem> =
        AppDatabase.getDatabase(this).songDao().getAllSongs().first()
            .filter { it.artist == artistName }
            .sortedBy { it.title.lowercase() }
            .map { buildPlayableItem(it, parentId) }

    private suspend fun buildPlaylistNodes(): List<MediaItem> {
        val dao = AppDatabase.getDatabase(this).songDao()
        return dao.getAllPlaylists().first().map { pl ->
            val firstSong = dao.getSongsInPlaylist(pl.id).first().firstOrNull()
            val coverUri = firstSong?.let { Uri.parse("auralis://cover?path=" + URLEncoder.encode(it.data, "UTF-8")) }
            buildBrowsableItem(
                id = "playlist_${pl.id}",
                title = pl.name,
                subtitle = null,
                artworkUri = coverUri,
                mediaType = MediaMetadata.MEDIA_TYPE_PLAYLIST,
                extras = browseStyleExtras(1, 1)
            )
        }
    }

    private suspend fun buildPlaylistSongs(playlistId: Long, parentId: String): List<MediaItem> =
        AppDatabase.getDatabase(this).songDao().getSongsInPlaylist(playlistId).first().map { buildPlayableItem(it, parentId) }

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
            val p = getActivePlayer() ?: player ?: return
            val metadata = p.mediaMetadata
            val hasActiveSession = p.mediaItemCount > 0
            val title = metadata.title?.toString() ?: ""
            val artist = metadata.artist?.toString() ?: ""
            val isPlaying = p.isPlaying
            val shuffleOn = p.shuffleModeEnabled
            val curPath = p.currentMediaItem?.mediaId ?: currentTrackPath

            val rawBmp = PlayerStateHolder.coverBitmap.value?.asAndroidBitmap()
            val scaledBmp = if (rawBmp != null && (rawBmp.width > 480 || rawBmp.height > 480)) {
                Bitmap.createScaledBitmap(rawBmp, 480, 480, true)
            } else rawBmp
            AuralisWidgetState.coverBitmap = scaledBmp

            val palette = PlayerStateHolder.albumPalette.value
            val bgColorInt = if (hasActiveSession && palette != null) {
                val c = palette.background
                android.graphics.Color.rgb(
                    (c.red * 255f * 0.42f + 18f).toInt().coerceIn(16, 68),
                    (c.green * 255f * 0.42f + 18f).toInt().coerceIn(16, 68),
                    (c.blue * 255f * 0.42f + 22f).toInt().coerceIn(20, 78)
                )
            } else 0
            val accentColorInt = if (hasActiveSession && palette != null) palette.primary.toArgb() else 0

            val coverCacheFile = File(filesDir, "widget_cover_cache.jpg")
            serviceScope.launch {
                val cachedSong = if (curPath.isNotEmpty()) {
                    AppDatabase.getDatabase(this@PlaybackService).songDao().getSongByPath(curPath)
                } else null
                val qualityLabel = if (cachedSong != null) {
                    val spec = AudioCache.getFromMemory(curPath)?.spec ?: AudioCache.quickSpec(cachedSong)
                    if (spec.level != AudioLevel.STANDARD) spec.level.label else ""
                } else ""

                var savedCoverPath = ""
                if (scaledBmp != null) {
                    try {
                        FileOutputStream(coverCacheFile).use { out ->
                            scaledBmp.compress(Bitmap.CompressFormat.JPEG, 88, out)
                        }
                        savedCoverPath = coverCacheFile.absolutePath
                        lastWrittenWidgetCoverPath = curPath
                    } catch (_: Exception) {}
                } else if (!hasActiveSession || curPath != lastWrittenWidgetCoverPath) {
                    lastWrittenWidgetCoverPath = ""
                    try { coverCacheFile.delete() } catch (_: Exception) {}
                } else if (coverCacheFile.exists()) {
                    savedCoverPath = coverCacheFile.absolutePath
                }

                val bp = _bitPerfectStatus.value
                val widgetRouteLabel = when {
                    bp.active && bp.appliedSampleRate > 0 -> {
                        val khz = bp.appliedSampleRate / 1000.0
                        if (khz % 1.0 == 0.0) "${khz.toInt()}k" else String.format("%.1fk", khz)
                    }
                    bp.active -> "USB DAC"
                    _audioRouteState.value.routeType != AudioRouteType.SPEAKER -> _audioRouteState.value.shortLabel(this@PlaybackService)
                    else -> ""
                }

                AuralisWidgetUpdater.requestUpdate(
                    context = this@PlaybackService,
                    title = title,
                    artist = artist,
                    isPlaying = isPlaying,
                    hasActiveSession = hasActiveSession,
                    isFavorite = cachedSong?.isFavorite ?: currentTrackFavorite,
                    isShuffle = shuffleOn,
                    qualityLabel = qualityLabel,
                    isBitPerfect = bp.active,
                    routeLabel = widgetRouteLabel,
                    coverPath = savedCoverPath,
                    coverVersion = System.currentTimeMillis(),
                    bgColorArgb = bgColorInt,
                    accentColorArgb = accentColorInt
                )
            }
        } catch (e: Exception) {
            Log.e("Auralis-Playback", "小组件状态更新失败", e)
        }
    }

    /** 获取当前真正处于主导/活跃地位的 ExoPlayer（避免双播放器淡入淡出切换后读错旧实例） */
    private fun getActivePlayer(): ExoPlayer? {
        val sessionP = unwrapExoPlayer(mediaSession?.player)
        if (sessionP != null) return sessionP
        return if (isUsingPlayer2) (player2 ?: player) else (player ?: player2)
    }

    fun currentTrackSnapshot(): Song? {
        val active = getActivePlayer() ?: return null
        val item = active.currentMediaItem ?: return null
        val id = item.mediaId.ifBlank { item.localConfiguration?.uri?.toString().orEmpty() }
        if (id.isBlank()) return null
        return Song(
            data = id,
            id = 0L,
            title = item.mediaMetadata.title?.toString() ?: id.substringAfterLast('/'),
            artist = item.mediaMetadata.artist?.toString() ?: "Unknown",
            album = item.mediaMetadata.albumTitle?.toString() ?: "Auralis",
            duration = active.duration.coerceAtLeast(0L),
            size = 0L,
            dateModified = 0L,
            albumId = 0L
        )
    }

    fun pauseForExternalCast() {
        crossfadeHandler.post {
            getActivePlayer()?.pause()
            _isPlayingState.value = false
        }
    }

    /** Runs [block] synchronously if already on [crossfadeHandler]'s looper, avoiding any Main-thread CountDownLatch deadlock! */
    private fun <T> runOnPlayerThreadSync(timeoutMs: Long = 500L, defaultValue: T, block: () -> T): T {
        if (android.os.Looper.myLooper() == crossfadeHandler.looper) {
            return runCatching { block() }.getOrDefault(defaultValue)
        }
        var result = defaultValue
        val latch = java.util.concurrent.CountDownLatch(1)
        crossfadeHandler.post {
            try {
                result = block()
            } catch (_: Exception) {
            } finally {
                latch.countDown()
            }
        }
        runCatching { latch.await(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS) }
        return result
    }

    /** Returns the raw mediaId/URI string of the currently loaded track (local path or http stream URL). */
    fun currentTrackMediaId(): String = runOnPlayerThreadSync(300L, "") {
        val p = getActivePlayer()
        val item = p?.currentMediaItem
        item?.mediaId?.ifBlank { item.localConfiguration?.uri?.toString().orEmpty() }.orEmpty()
    }

    /** Returns the active local file path if the currently loaded track is a readable local audio file. */
    fun currentTrackLocalPath(): String = runOnPlayerThreadSync(300L, "") {
        val p = getActivePlayer()
        val item = p?.currentMediaItem
        val candidate = item?.mediaId?.takeIf { it.isNotBlank() && !it.startsWith("http") }
            ?: item?.localConfiguration?.uri?.takeIf { it.scheme == "file" }?.path
            ?: ""
        if (candidate.isNotBlank() && java.io.File(candidate).let { it.exists() && it.canRead() }) candidate else ""
    }

    /** Thread-safe playback status snapshot for AURALIS Connect (`GET /auralis/remote/status`). */
    fun getRemotePlaybackStatus(): RemotePlaybackStatus {
        val am = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        val maxV = am?.getStreamMaxVolume(AudioManager.STREAM_MUSIC)?.coerceAtLeast(1) ?: 15
        val curV = am?.getStreamVolume(AudioManager.STREAM_MUSIC)?.coerceIn(0, maxV) ?: (maxV / 2)
        val volPct = ((curV.toFloat() / maxV.toFloat()) * 100f).roundToInt().coerceIn(0, 100)

        val defaultSnap = RemotePlaybackStatus(
            deviceName = AuralisDeviceId.getName(this),
            volumePct = volPct,
            volumeStep = curV,
            volumeMaxStep = maxV
        )
        val (capturedId, initialSnap) = runOnPlayerThreadSync(500L, "" to defaultSnap) {
            val p = getActivePlayer()
            val item = p?.currentMediaItem
            val id = item?.mediaId?.ifBlank { item.localConfiguration?.uri?.toString().orEmpty() }.orEmpty()
            val isLocalReadable = id.isNotBlank() && !id.startsWith("http") &&
                java.io.File(id).let { it.exists() && it.canRead() }
            val streamKey = if (isLocalReadable) AuralisServer.pinRemoteTrack(this, id) else ""
            val remoteMeta = AuralisRemoteStreamRegistry.get(id)
            val coverKey = streamKey.ifBlank {
                if (id.isNotBlank()) CoverArtCache.pathToKey(id).take(12) else ""
            }
            val memSpec = AudioCache.getFromMemory(id)?.spec
            val extFmt = when {
                remoteMeta != null && remoteMeta.format.isNotBlank() -> remoteMeta.format
                isLocalReadable -> java.io.File(id).extension.lowercase()
                else -> ""
            }
            val built = RemotePlaybackStatus(
                deviceName = AuralisDeviceId.getName(this),
                title = item?.mediaMetadata?.title?.toString()?.takeIf { it.isNotBlank() }
                    ?: remoteMeta?.title.orEmpty(),
                artist = item?.mediaMetadata?.artist?.toString()?.takeIf { it.isNotBlank() }
                    ?: remoteMeta?.artist.orEmpty(),
                album = item?.mediaMetadata?.albumTitle?.toString()?.takeIf { it.isNotBlank() }
                    ?: remoteMeta?.album.orEmpty(),
                fileName = remoteMeta?.fileName?.ifBlank { null }
                    ?: DriveSyncManager.LocalSongResolver.extractFileName(id),
                isPlaying = p?.isPlaying == true,
                positionMs = p?.currentPosition?.coerceAtLeast(0L) ?: 0L,
                durationMs = p?.duration?.coerceAtLeast(0L) ?: remoteMeta?.durationMs ?: 0L,
                volumePct = volPct,
                volumeStep = curV,
                volumeMaxStep = maxV,
                shuffleMode = p?.shuffleModeEnabled == true,
                repeatMode = p?.repeatMode ?: Player.REPEAT_MODE_OFF,
                queueIndex = p?.currentMediaItemIndex?.coerceAtLeast(0) ?: 0,
                queueSize = p?.mediaItemCount ?: 0,
                coverKey = coverKey,
                streamAvailable = isLocalReadable,
                streamKey = streamKey,
                format = extFmt,
                sampleRate = memSpec?.sampleRate ?: remoteMeta?.sampleRate ?: currentSinkSampleRate.coerceAtLeast(0),
                bitDepth = memSpec?.bitDepth ?: remoteMeta?.bitDepth ?: 0,
                bitRate = memSpec?.bitRate ?: remoteMeta?.bitRate ?: 0L,
                channels = memSpec?.channels ?: remoteMeta?.channels ?: 2
            )
            id to built
        }

        var snap = initialSnap
        // Off-main-thread Room enrichment when bitDepth/sampleRate/title aren't in memory yet
        if (android.os.Looper.myLooper() != android.os.Looper.getMainLooper() &&
            capturedId.isNotBlank() && !capturedId.startsWith("http") &&
            (snap.bitDepth <= 0 || snap.sampleRate <= 0 || snap.bitRate <= 0L || snap.title.isBlank())
        ) {
            val dbSong = runCatching {
                kotlinx.coroutines.runBlocking(kotlinx.coroutines.Dispatchers.IO) {
                    AppDatabase.getDatabase(this@PlaybackService).songDao().getSongByPath(capturedId)
                }
            }.getOrNull()
            if (dbSong != null) {
                val quick = AudioCache.quickSpec(dbSong)
                snap = snap.copy(
                    title = snap.title.ifBlank { dbSong.title },
                    artist = snap.artist.ifBlank { dbSong.artist },
                    album = snap.album.ifBlank { dbSong.album },
                    sampleRate = if (dbSong.samplingRate > 0) dbSong.samplingRate else snap.sampleRate,
                    bitDepth = if (dbSong.bitDepth > 0) dbSong.bitDepth else snap.bitDepth,
                    bitRate = if (quick.bitRate > 0L) quick.bitRate else snap.bitRate
                )
            }
        }
        return snap
    }

    /**
     * Thread-safe snapshot of the active playback queue (window of up to [maxItems] tracks centered around
     * current index). Pins each local readable track via [AuralisServer.pinRemoteTrack] so the peer can
     * stream the ENTIRE queue seamlessly without falling back to its own queue after 1 song!
     */
    fun getRemoteQueueSnapshot(maxItems: Int = 50): RemoteQueueSnapshot {
        data class RawEntry(
            val queueIndex: Int,
            val mediaId: String,
            val title: String,
            val artist: String,
            val album: String
        )
        val (curIdx, totalSize, rawList) = runOnPlayerThreadSync(
            500L,
            Triple(0, 0, emptyList<RawEntry>())
        ) {
            val p = getActivePlayer() ?: return@runOnPlayerThreadSync Triple(0, 0, emptyList())
            val total = p.mediaItemCount
            if (total <= 0) return@runOnPlayerThreadSync Triple(0, 0, emptyList())
            val cur = p.currentMediaItemIndex.coerceIn(0, total - 1)
            val start = (cur - 5).coerceAtLeast(0)
            val endExclusive = (start + maxItems).coerceAtMost(total)
            val list = ArrayList<RawEntry>(endExclusive - start)
            for (i in start until endExclusive) {
                val mi = p.getMediaItemAt(i)
                val id = mi.mediaId.ifBlank { mi.localConfiguration?.uri?.toString().orEmpty() }
                list += RawEntry(
                    queueIndex = i,
                    mediaId = id,
                    title = mi.mediaMetadata.title?.toString().orEmpty(),
                    artist = mi.mediaMetadata.artist?.toString().orEmpty(),
                    album = mi.mediaMetadata.albumTitle?.toString().orEmpty()
                )
            }
            Triple(cur, total, list)
        }
        if (rawList.isEmpty()) return RemoteQueueSnapshot(currentIndex = curIdx, totalSize = totalSize, items = emptyList())

        val songMap = if (android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) {
            runCatching {
                kotlinx.coroutines.runBlocking(kotlinx.coroutines.Dispatchers.IO) {
                    AppDatabase.getDatabase(this@PlaybackService).songDao().getAllSongs().first().associateBy { it.data }
                }
            }.getOrDefault(emptyMap())
        } else emptyMap()

        val items = rawList.map { r ->
            val isHttp = r.mediaId.startsWith("http://") || r.mediaId.startsWith("https://")
            val remoteMeta = if (isHttp) AuralisRemoteStreamRegistry.get(r.mediaId) else null
            val dbSong = if (!isHttp) songMap[r.mediaId] else null
            val memSpec = AudioCache.getFromMemory(r.mediaId)?.spec
            val quick = dbSong?.let { AudioCache.quickSpec(it) }
            val streamKey = if (!isHttp && r.mediaId.isNotBlank() && java.io.File(r.mediaId).let { it.exists() && it.canRead() }) {
                AuralisServer.pinRemoteTrack(this, r.mediaId)
            } else ""
            RemoteTrackItem(
                title = r.title.ifBlank { dbSong?.title ?: remoteMeta?.title ?: DriveSyncManager.LocalSongResolver.extractFileName(r.mediaId) },
                artist = r.artist.ifBlank { dbSong?.artist ?: remoteMeta?.artist.orEmpty() },
                album = r.album.ifBlank { dbSong?.album ?: remoteMeta?.album.orEmpty() },
                fileName = remoteMeta?.fileName?.ifBlank { null } ?: DriveSyncManager.LocalSongResolver.extractFileName(r.mediaId),
                durationMs = dbSong?.duration ?: remoteMeta?.durationMs ?: 0L,
                streamKey = streamKey,
                streamUrl = if (isHttp) (remoteMeta?.streamUrl ?: r.mediaId) else "",
                coverUrl = remoteMeta?.coverUrl.orEmpty(),
                format = remoteMeta?.format?.ifBlank { null } ?: if (!isHttp) java.io.File(r.mediaId).extension.lowercase() else "",
                sampleRate = memSpec?.sampleRate ?: dbSong?.samplingRate?.takeIf { it > 0 } ?: quick?.sampleRate ?: remoteMeta?.sampleRate ?: 0,
                bitDepth = memSpec?.bitDepth ?: dbSong?.bitDepth?.takeIf { it > 0 } ?: quick?.bitDepth ?: remoteMeta?.bitDepth ?: 0,
                bitRate = memSpec?.bitRate ?: quick?.bitRate ?: remoteMeta?.bitRate ?: 0L,
                channels = memSpec?.channels ?: quick?.channels ?: remoteMeta?.channels ?: 2,
                queueIndex = r.queueIndex
            )
        }
        return RemoteQueueSnapshot(
            currentIndex = curIdx,
            totalSize = totalSize,
            items = items
        )
    }

    /** Executes an authenticated AURALIS Connect remote command (`POST /auralis/remote/command`). */
    fun executeRemoteCommand(cmd: RemoteCommandRequest): Boolean {
        // Route transport actions through mediaSession.player (SmoothSessionPlayer) so micro-fade volume,
        // crossfade abort, WakeLock, and UI/notification listeners stay 100% consistent!
        when (cmd.action) {
            "play_pause" -> {
                crossfadeHandler.post {
                    val sp = mediaSession?.player ?: getActivePlayer() ?: return@post
                    if (sp.isPlaying) {
                        sp.pause()
                        _isPlayingState.value = false
                    } else {
                        sp.play()
                        _isPlayingState.value = true
                    }
                }
                return true
            }
            "play" -> {
                crossfadeHandler.post {
                    (mediaSession?.player ?: getActivePlayer())?.play()
                    _isPlayingState.value = true
                }
                return true
            }
            "pause" -> {
                crossfadeHandler.post {
                    (mediaSession?.player ?: getActivePlayer())?.pause()
                    _isPlayingState.value = false
                }
                return true
            }
            "next" -> {
                crossfadeHandler.post {
                    (mediaSession?.player ?: getActivePlayer())?.seekToNextMediaItem()
                }
                return true
            }
            "prev" -> {
                crossfadeHandler.post {
                    (mediaSession?.player ?: getActivePlayer())?.seekToPreviousMediaItem()
                }
                return true
            }
            "seek" -> {
                crossfadeHandler.post {
                    (mediaSession?.player ?: getActivePlayer())?.seekTo(cmd.positionMs.coerceAtLeast(0L))
                }
                return true
            }
            "volume" -> {
                val pct = cmd.volumePct
                if (pct !in 0..100) return false
                val am = getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return false
                val maxV = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                val target = ((pct / 100f) * maxV).roundToInt().coerceIn(0, maxV)
                am.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
                return true
            }
            "volume_step" -> {
                val step = cmd.volumeStep
                if (step < 0) return false
                val am = getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return false
                val maxV = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                am.setStreamVolume(AudioManager.STREAM_MUSIC, step.coerceIn(0, maxV), 0)
                return true
            }
            "toggle_shuffle" -> {
                crossfadeHandler.post {
                    val sp = mediaSession?.player ?: getActivePlayer() ?: return@post
                    sp.shuffleModeEnabled = !sp.shuffleModeEnabled
                }
                return true
            }
            "cycle_repeat" -> {
                crossfadeHandler.post {
                    val sp = mediaSession?.player ?: getActivePlayer() ?: return@post
                    sp.repeatMode = when (sp.repeatMode) {
                        Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                        Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                        else -> Player.REPEAT_MODE_OFF
                    }
                }
                return true
            }
            "cycle_play_mode" -> {
                // Exact 4-state cycle matching FullScreenPlayer: Sequence -> Repeat All -> Repeat One -> Shuffle -> Sequence
                crossfadeHandler.post {
                    val sp = mediaSession?.player ?: getActivePlayer() ?: return@post
                    when {
                        sp.shuffleModeEnabled -> {
                            sp.shuffleModeEnabled = false
                            sp.repeatMode = Player.REPEAT_MODE_OFF
                        }
                        sp.repeatMode == Player.REPEAT_MODE_OFF -> {
                            sp.repeatMode = Player.REPEAT_MODE_ALL
                        }
                        sp.repeatMode == Player.REPEAT_MODE_ALL -> {
                            sp.repeatMode = Player.REPEAT_MODE_ONE
                        }
                        else -> {
                            sp.repeatMode = Player.REPEAT_MODE_ALL
                            sp.shuffleModeEnabled = true
                        }
                    }
                }
                return true
            }
            "jump_index" -> {
                if (cmd.queueIndex < 0) return false
                crossfadeHandler.post {
                    val p = getActivePlayer() ?: return@post
                    if (cmd.queueIndex in 0 until p.mediaItemCount) {
                        cancelMicroFade()
                        p.seekTo(cmd.queueIndex, 0L)
                        if (p.playbackState == Player.STATE_IDLE || p.playerError != null) p.prepare()
                        (mediaSession?.player ?: p).play()
                        _isPlayingState.value = true
                    }
                }
                return true
            }
            "remove_queue" -> {
                if (cmd.queueIndex < 0) return false
                crossfadeHandler.post {
                    val p = getActivePlayer() ?: return@post
                    if (p.mediaItemCount > 1 && cmd.queueIndex in 0 until p.mediaItemCount) {
                        p.removeMediaItem(cmd.queueIndex)
                    }
                }
                return true
            }
            "play_library_track" -> {
                val resolvedPath = AuralisServer.resolvePinnedTrack(cmd.streamKey)
                val allSongs = runCatching {
                    kotlinx.coroutines.runBlocking(kotlinx.coroutines.Dispatchers.IO) {
                        kotlinx.coroutines.withTimeoutOrNull(2500L) {
                            AppDatabase.getDatabase(this@PlaybackService).songDao().getAllSongs().first()
                        }
                    }
                }.getOrNull().orEmpty()
                val targetSong = (resolvedPath?.let { p -> allSongs.firstOrNull { it.data == p } })
                    ?: DriveSyncManager.LocalSongResolver(allSongs).resolve(
                        path = cmd.fileName,
                        fileName = cmd.fileName,
                        title = cmd.title,
                        artist = cmd.artist,
                        durationMs = cmd.durationMs
                    )
                val fallbackStream = cmd.streamUrl.takeIf { it.startsWith("http://") || it.startsWith("https://") }
                if (targetSong == null && fallbackStream == null) return false

                fun toMediaItem(s: Song): MediaItem = MediaItem.Builder()
                    .setUri(toSafePlaybackUri(CueSheetParser.sourcePath(s.data)))
                    .setMediaId(s.data)
                    .setMediaMetadata(
                        androidx.media3.common.MediaMetadata.Builder()
                            .setTitle(s.title)
                            .setArtist(s.artist)
                            .setAlbumTitle(s.album)
                            .build()
                    )
                    .build()

                val chosenItem: MediaItem = if (targetSong != null) {
                    toMediaItem(targetSong)
                } else {
                    AuralisRemoteStreamRegistry.put(
                        RemoteStreamMeta(
                            streamUrl = fallbackStream!!,
                            title = cmd.title.ifBlank { cmd.fileName },
                            artist = cmd.artist,
                            album = cmd.album,
                            fileName = cmd.fileName,
                            durationMs = cmd.durationMs,
                            format = cmd.format,
                            sampleRate = cmd.sampleRate,
                            bitDepth = cmd.bitDepth,
                            bitRate = cmd.bitRate,
                            channels = cmd.channels,
                            coverUrl = cmd.coverUrl
                        )
                    )
                    if (cmd.coverUrl.isNotBlank()) {
                        serviceScope.launch(Dispatchers.IO) {
                            val bmp = AuralisRemoteClient.fetchCoverBitmapByUrl(this@PlaybackService, cmd.coverUrl)
                            if (bmp != null) {
                                CoverArtCache.putHiResInMemory(fallbackStream, bmp.asImageBitmap())
                                if (PlayerStateHolder.currentPath == fallbackStream) {
                                    PlayerStateHolder.updateFromBitmap(bmp, fallbackStream, force = true)
                                }
                            }
                        }
                    }
                    MediaItem.Builder()
                        .setUri(android.net.Uri.parse(fallbackStream))
                        .setMediaId(fallbackStream)
                        .setMediaMetadata(
                            androidx.media3.common.MediaMetadata.Builder()
                                .setTitle(cmd.title.ifBlank { cmd.fileName })
                                .setArtist(cmd.artist)
                                .setAlbumTitle(cmd.album)
                                .build()
                        )
                        .build()
                }

                crossfadeHandler.post {
                    val p = getActivePlayer() ?: return@post
                    cancelMicroFade()
                    try { p.volume = getSlotTargetVolume(activePlayerSlot) } catch (_: Exception) {}
                    acquireTransitionWakeLock(10_000L)
                    clearPauseAfterCurrentFlag()
                    if (cmd.playNext && p.mediaItemCount > 0) {
                        val insertIdx = (p.currentMediaItemIndex + 1).coerceIn(0, p.mediaItemCount)
                        p.addMediaItem(insertIdx, chosenItem)
                    } else if (targetSong != null) {
                        // Load surrounding context (up to 60 songs around target) so playback continues naturally!
                        val idx = allSongs.indexOfFirst { it.data == targetSong.data }.coerceAtLeast(0)
                        val start = (idx - 10).coerceAtLeast(0)
                        val endExcl = (start + 60).coerceAtMost(allSongs.size)
                        val contextItems = allSongs.subList(start, endExcl).map(::toMediaItem)
                        val startPosIdx = (idx - start).coerceIn(0, (contextItems.size - 1).coerceAtLeast(0))
                        p.setMediaItems(contextItems, startPosIdx, 0L)
                        p.prepare()
                        (mediaSession?.player ?: p).play()
                        _isPlayingState.value = true
                    } else {
                        p.setMediaItem(chosenItem)
                        p.prepare()
                        (mediaSession?.player ?: p).play()
                        _isPlayingState.value = true
                    }
                }
                return true
            }
            "handoff_queue" -> {
                if (cmd.items.isEmpty()) return false
                val allSongs = runCatching {
                    kotlinx.coroutines.runBlocking(kotlinx.coroutines.Dispatchers.IO) {
                        kotlinx.coroutines.withTimeoutOrNull(2500L) {
                            AppDatabase.getDatabase(this@PlaybackService).songDao().getAllSongs().first()
                        }
                    }
                }.getOrNull().orEmpty()
                val resolver = DriveSyncManager.LocalSongResolver(allSongs)

                val builtItems = ArrayList<MediaItem>(cmd.items.size)
                var mappedStartIdx = 0
                var startTrackResolved = false
                var activeCoverUrl = ""
                var activeStreamUrl = ""
                cmd.items.forEachIndexed { rawIdx, entry ->
                    val matched = resolver.resolve(
                        path = entry.fileName,
                        fileName = entry.fileName,
                        title = entry.title,
                        artist = entry.artist,
                        durationMs = entry.durationMs
                    )
                    val fallbackStream = entry.streamUrl.takeIf { it.startsWith("http://") || it.startsWith("https://") }
                    if (matched == null && fallbackStream == null) return@forEachIndexed

                    val mi = if (matched != null) {
                        MediaItem.Builder()
                            .setUri(toSafePlaybackUri(CueSheetParser.sourcePath(matched.data)))
                            .setMediaId(matched.data)
                            .setMediaMetadata(
                                androidx.media3.common.MediaMetadata.Builder()
                                    .setTitle(matched.title)
                                    .setArtist(matched.artist)
                                    .setAlbumTitle(matched.album)
                                    .build()
                            )
                            .build()
                    } else {
                        AuralisRemoteStreamRegistry.put(
                            RemoteStreamMeta(
                                streamUrl = fallbackStream!!,
                                title = entry.title.ifBlank { entry.fileName },
                                artist = entry.artist,
                                album = entry.album,
                                fileName = entry.fileName,
                                durationMs = entry.durationMs,
                                format = entry.format,
                                sampleRate = entry.sampleRate,
                                bitDepth = entry.bitDepth,
                                bitRate = entry.bitRate,
                                channels = entry.channels,
                                coverUrl = entry.coverUrl
                            )
                        )
                        MediaItem.Builder()
                            .setUri(android.net.Uri.parse(fallbackStream))
                            .setMediaId(fallbackStream)
                            .setMediaMetadata(
                                androidx.media3.common.MediaMetadata.Builder()
                                    .setTitle(entry.title.ifBlank { entry.fileName })
                                    .setArtist(entry.artist)
                                    .setAlbumTitle(entry.album)
                                    .build()
                            )
                            .build()
                    }
                    if (rawIdx == cmd.startIndex) {
                        mappedStartIdx = builtItems.size
                        startTrackResolved = true
                        if (matched == null && fallbackStream != null && entry.coverUrl.isNotBlank()) {
                            activeStreamUrl = fallbackStream
                            activeCoverUrl = entry.coverUrl
                        }
                    }
                    builtItems.add(mi)
                }
                // 严格守卫：若用户点选的当前曲目本身无法匹配且无可用串流，绝不静默跳过并错播队列里别的歌！
                if (builtItems.isEmpty() || !startTrackResolved) return false

                if (activeStreamUrl.isNotBlank() && activeCoverUrl.isNotBlank()) {
                    val sUrl = activeStreamUrl
                    val cUrl = activeCoverUrl
                    serviceScope.launch(Dispatchers.IO) {
                        val bmp = AuralisRemoteClient.fetchCoverBitmapByUrl(this@PlaybackService, cUrl)
                        if (bmp != null) {
                            CoverArtCache.putHiResInMemory(sUrl, bmp.asImageBitmap())
                            if (PlayerStateHolder.currentPath == sUrl) {
                                PlayerStateHolder.updateFromBitmap(bmp, sUrl, force = true)
                            }
                        }
                    }
                }

                val targetPos = cmd.positionMs.coerceAtLeast(0L)
                crossfadeHandler.post {
                    if (fadePhase == FadePhase.RUNNING) {
                        activeCrossfadeAbort?.invoke()
                    } else if (fadePhase == FadePhase.PENDING) {
                        val shadow = pendingFadeShadow ?: if (isUsingPlayer2) player else player2
                        if (shadow != null) cancelPendingCrossfade(shadow, "remote handoff_queue")
                    }
                    val p = getActivePlayer() ?: return@post
                    cancelMicroFade()
                    try { p.volume = getSlotTargetVolume(activePlayerSlot) } catch (_: Exception) {}
                    acquireTransitionWakeLock(10_000L)
                    clearPauseAfterCurrentFlag()

                    p.setMediaItems(builtItems, mappedStartIdx.coerceIn(0, builtItems.lastIndex), targetPos)
                    p.prepare()
                    (mediaSession?.player ?: p).play()
                    _isPlayingState.value = true
                }
                return true
            }
            "handoff" -> {
                val matched = runCatching {
                    kotlinx.coroutines.runBlocking(kotlinx.coroutines.Dispatchers.IO) {
                        kotlinx.coroutines.withTimeoutOrNull(2500L) {
                            val songs = AppDatabase.getDatabase(this@PlaybackService).songDao().getAllSongs().first()
                            DriveSyncManager.LocalSongResolver(songs).resolve(
                                path = cmd.fileName,
                                fileName = cmd.fileName,
                                title = cmd.title,
                                artist = cmd.artist,
                                durationMs = cmd.durationMs
                            )
                        }
                    }
                }.getOrNull()
                val fallbackStream = cmd.streamUrl.takeIf { it.startsWith("http://") || it.startsWith("https://") }
                if (matched == null && fallbackStream == null) return false

                if (matched == null && fallbackStream != null) {
                    AuralisRemoteStreamRegistry.put(
                        RemoteStreamMeta(
                            streamUrl = fallbackStream,
                            title = cmd.title.ifBlank { cmd.fileName },
                            artist = cmd.artist,
                            album = cmd.album,
                            fileName = cmd.fileName,
                            durationMs = cmd.durationMs,
                            format = cmd.format,
                            sampleRate = cmd.sampleRate,
                            bitDepth = cmd.bitDepth,
                            bitRate = cmd.bitRate,
                            channels = cmd.channels,
                            coverUrl = cmd.coverUrl
                        )
                    )
                    if (cmd.coverUrl.isNotBlank()) {
                        serviceScope.launch(Dispatchers.IO) {
                            val bmp = AuralisRemoteClient.fetchCoverBitmapByUrl(this@PlaybackService, cmd.coverUrl)
                            if (bmp != null) {
                                CoverArtCache.putHiResInMemory(fallbackStream, bmp.asImageBitmap())
                                if (PlayerStateHolder.currentPath == fallbackStream) {
                                    PlayerStateHolder.updateFromBitmap(bmp, fallbackStream, force = true)
                                }
                            }
                        }
                    }
                }

                crossfadeHandler.post {
                    // Abort any active crossfade & restore normal target volume before starting handoff track!
                    if (fadePhase == FadePhase.RUNNING) {
                        activeCrossfadeAbort?.invoke()
                    } else if (fadePhase == FadePhase.PENDING) {
                        val shadow = pendingFadeShadow ?: if (isUsingPlayer2) player else player2
                        if (shadow != null) cancelPendingCrossfade(shadow, "remote handoff")
                    }
                    val p = getActivePlayer() ?: return@post
                    cancelMicroFade()
                    try { p.volume = getSlotTargetVolume(activePlayerSlot) } catch (_: Exception) {}
                    acquireTransitionWakeLock(10_000L)
                    clearPauseAfterCurrentFlag()

                    val targetId = matched?.data ?: fallbackStream!!
                    val targetPos = cmd.positionMs.coerceAtLeast(0L)

                    // Check if already in current queue -> jump directly without wiping queue or duplicating!
                    var existingIdx = -1
                    for (i in 0 until p.mediaItemCount) {
                        if (p.getMediaItemAt(i).mediaId == targetId) {
                            existingIdx = i
                            break
                        }
                    }
                    if (existingIdx >= 0) {
                        p.seekTo(existingIdx, targetPos)
                        if (p.playbackState == Player.STATE_IDLE || p.playerError != null) p.prepare()
                        (mediaSession?.player ?: p).play()
                    } else {
                        val item = if (matched != null) {
                            MediaItem.Builder()
                                .setUri(toSafePlaybackUri(CueSheetParser.sourcePath(matched.data)))
                                .setMediaId(matched.data)
                                .setMediaMetadata(
                                    androidx.media3.common.MediaMetadata.Builder()
                                        .setTitle(matched.title)
                                        .setArtist(matched.artist)
                                        .setAlbumTitle(matched.album)
                                        .build()
                                )
                                .build()
                        } else {
                            MediaItem.Builder()
                                .setUri(android.net.Uri.parse(fallbackStream))
                                .setMediaId(fallbackStream!!)
                                .setMediaMetadata(
                                    androidx.media3.common.MediaMetadata.Builder()
                                        .setTitle(cmd.title.ifBlank { cmd.fileName })
                                        .setArtist(cmd.artist)
                                        .setAlbumTitle(cmd.album)
                                        .build()
                                )
                                .build()
                        }
                        if (p.mediaItemCount > 0) {
                            // Preserve existing queue by inserting right after current item!
                            val insertIdx = (p.currentMediaItemIndex + 1).coerceIn(0, p.mediaItemCount)
                            p.addMediaItem(insertIdx, item)
                            p.seekTo(insertIdx, targetPos)
                            if (p.playbackState == Player.STATE_IDLE || p.playerError != null) p.prepare()
                            (mediaSession?.player ?: p).play()
                        } else {
                            p.setMediaItem(item, targetPos)
                            p.prepare()
                            (mediaSession?.player ?: p).play()
                        }
                    }
                    _isPlayingState.value = true
                }
                return true
            }
            else -> return false
        }
    }

    private fun savePlaybackState(targetPlayer: ExoPlayer? = null) {
        try {
            val p = targetPlayer ?: getActivePlayer() ?: return
            val count = p.mediaItemCount
            if (count == 0) return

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

    private data class SavedQueueSnapshot(
        val items: List<MediaItem>,
        val startIndex: Int,
        val positionMs: Long,
        val shuffleEnabled: Boolean,
        val repeatMode: Int
    )

    private suspend fun loadSavedPlaybackQueue(): SavedQueueSnapshot {
        val prefs = getSharedPreferences(PLAYBACK_STATE_PREFS, Context.MODE_PRIVATE)
        val pathsJson = prefs.getString(KEY_QUEUE_PATHS, null)
            ?: return SavedQueueSnapshot(emptyList(), 0, 0L, false, Player.REPEAT_MODE_OFF)
        val savedIndex = prefs.getInt(KEY_QUEUE_INDEX, 0)
        val savedPosition = prefs.getLong(KEY_QUEUE_POSITION_MS, 0L)
        val savedShuffle = prefs.getBoolean(KEY_SHUFFLE_ENABLED, false)
        val savedRepeat = prefs.getInt(KEY_REPEAT_MODE, Player.REPEAT_MODE_OFF)

        val pathsArray = org.json.JSONArray(pathsJson)
        val paths = (0 until pathsArray.length()).map { pathsArray.getString(it) }
        if (paths.isEmpty()) return SavedQueueSnapshot(emptyList(), 0, 0L, savedShuffle, savedRepeat)

        val dao = AppDatabase.getDatabase(this@PlaybackService).songDao()
        val mediaItems = mutableListOf<MediaItem>()
        var adjustedIndex = savedIndex
        paths.forEachIndexed { i, path ->
            val song = dao.getSongByPath(path)
            if (song != null) {
                mediaItems.add(buildPlayableItem(song))
            } else if (i < savedIndex) {
                adjustedIndex--
            }
        }
        val safeIndex = if (mediaItems.isEmpty()) 0 else adjustedIndex.coerceIn(0, mediaItems.size - 1)
        return SavedQueueSnapshot(mediaItems, safeIndex, savedPosition, savedShuffle, savedRepeat)
    }

    /**
     * App 重新启动、Service 重建时调用：把上次保存的队列恢复出来。
     */
    private fun restorePlaybackState(autoPlayAfterRestore: Boolean = false) {
        serviceScope.launch {
            try {
                val snap = loadSavedPlaybackQueue()
                if (snap.items.isEmpty()) return@launch
                kotlinx.coroutines.withContext(Dispatchers.Main) {
                    val p = player ?: return@withContext
                    p.shuffleModeEnabled = snap.shuffleEnabled
                    p.repeatMode = snap.repeatMode
                    p.setMediaItems(snap.items, snap.startIndex, snap.positionMs)
                    p.prepare()
                    if (autoPlayAfterRestore) {
                        p.play()
                    }
                    syncSessionCustomLayout()
                    updateWidgetState()
                }
            } catch (e: Exception) {
                Log.e("Auralis-Playback", "恢复播放队列失败", e)
            }
        }
    }

    private fun buildPlayableItem(song: Song, parentId: String? = null): MediaItem {
        val physicalPath = CueSheetParser.sourcePath(song.data)
        val artworkUri = Uri.parse(
            "auralis://cover?path=" + URLEncoder.encode(song.data, "UTF-8")
        )
        val metaBuilder = MediaMetadata.Builder()
            .setTitle(song.title)
            .setArtist(song.artist)
            .setAlbumTitle(song.album)
            .setArtworkUri(artworkUri)
            .setIsPlayable(true)
            .setIsBrowsable(false)
        if (!parentId.isNullOrBlank()) {
            metaBuilder.setExtras(Bundle().apply { putString("auralis_parent_id", parentId) })
        }
        val builder = MediaItem.Builder()
            .setMediaId(song.data)
            .setUri(toSafePlaybackUri(physicalPath))
            .setMediaMetadata(metaBuilder.build())
        if (song.cuePath.isNotEmpty() || song.endMs > song.startMs || song.startMs > 0L) {
            val clip = MediaItem.ClippingConfiguration.Builder()
                .setStartPositionMs(song.startMs.coerceAtLeast(0L))
            if (song.endMs > song.startMs) clip.setEndPositionMs(song.endMs)
            builder.setClippingConfiguration(clip.build())
        }
        return builder.build()
    }

    private fun buildBrowsableItem(
        id: String,
        title: String,
        subtitle: String?,
        artworkUri: Uri? = null,
        mediaType: Int = MediaMetadata.MEDIA_TYPE_FOLDER_MIXED,
        extras: Bundle? = null
    ): MediaItem =
        MediaItem.Builder()
            .setMediaId(id)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(title)
                    .setSubtitle(subtitle)
                    .apply { if (artworkUri != null) setArtworkUri(artworkUri) }
                    .setIsPlayable(false)
                    .setIsBrowsable(true)
                    .setMediaType(mediaType)
                    .apply { if (extras != null) setExtras(extras) }
                    .build()
            ).build()

    // ─────────────────────────────────────────────────────────
    // Equalizer
    // ─────────────────────────────────────────────────────────

    fun initEqualizer(sessionId: Int, targetSlot: Int? = null) {
        if (sessionId == 0) return
        if (isCurrentlyOffload || desiredBitPerfect) {
            releaseEqualizerEffects()
            return
        }
        val slot = (targetSlot ?: if (isUsingPlayer2) 1 else 0).coerceIn(0, 1)
        try {
            val prefs = getSharedPreferences("MusicSyncPrefs", Context.MODE_PRIVATE)
            val eqEnabled = prefs.getBoolean("eq_enabled", false)
            val bbEnabled = prefs.getBoolean("bass_boost_enabled", false)
            val ldEnabled = prefs.getBoolean("loudness_enabled", false)

            // Release only this slot's own AudioEffects so the outgoing crossfade player keeps its effects intact
            slotEffects[slot]?.release()
            slotEffects[slot] = null
            val peqAttached = ParametricEqEngine.attach(this, sessionId, bypassForDspDirect = false)
            val newEq = if (!peqAttached) {
                try { android.media.audiofx.Equalizer(0, sessionId).apply { enabled = eqEnabled } } catch (_: Exception) { null }
            } else null
            // Only attach legacy AudioEffect modules if their own settings are explicitly enabled to keep USB HAL clean.
            val newBb = if (bbEnabled) {
                try { android.media.audiofx.BassBoost(0, sessionId).apply { enabled = true } } catch (_: Exception) { null }
            } else null
            val newLd = if (ldEnabled) {
                try { android.media.audiofx.LoudnessEnhancer(sessionId).apply { enabled = true } } catch (_: Exception) { null }
            } else null
            val bundle = SessionEffects(sessionId, newEq, newBb, newLd)
            slotEffects[slot] = bundle
            restoreEqSettings(bundle)
            val activeSlot = if (isUsingPlayer2) 1 else 0
            equalizer = slotEffects[activeSlot]?.equalizer
            bassBoost = slotEffects[activeSlot]?.bassBoost
            loudnessEnhancer = slotEffects[activeSlot]?.loudnessEnhancer
            Log.d("PlaybackService", "EQ 初始化成功 slot=$slot sessionId=$sessionId peq=$peqAttached")
        } catch (e: Exception) {
            Log.e("PlaybackService", "EQ 初始化失败: ${e.message}")
        }
    }

    private fun releaseEqualizerEffects() {
        ParametricEqEngine.release()
        for (i in slotEffects.indices) {
            slotEffects[i]?.release()
            slotEffects[i] = null
        }
        equalizer = null
        bassBoost = null
        loudnessEnhancer = null
    }

    private fun restoreEqSettings(targetBundle: SessionEffects? = null) {
        val prefs = getSharedPreferences("MusicSyncPrefs", Context.MODE_PRIVATE)
        val bundles = if (targetBundle != null) listOf(targetBundle) else slotEffects.filterNotNull()
        val eqEnabled = prefs.getBoolean("eq_enabled", false)
        val saved = if (eqEnabled) prefs.getString("eq_bands", null) else null
        val bbEnabled = prefs.getBoolean("bass_boost_enabled", false)
        val bbStrength = prefs.getInt("bass_boost_strength", 500).toShort()
        val ldEnabled = prefs.getBoolean("loudness_enabled", false)
        val ldGain = prefs.getInt("loudness_gain", 0)

        bundles.forEach { bundle ->
            bundle.equalizer?.let { eq ->
                eq.enabled = eqEnabled
                if (eqEnabled && saved != null) {
                    val levels = saved.split(",")
                    val numBands = eq.numberOfBands.toInt()
                    for (i in 0 until minOf(levels.size, numBands)) {
                        try { eq.setBandLevel(i.toShort(), levels[i].trim().toShort()) } catch (_: Exception) {}
                    }
                }
            }
            bundle.bassBoost?.let { bb ->
                bb.enabled = bbEnabled
                if (bbEnabled) {
                    try { bb.setStrength(bbStrength) } catch (_: Exception) {}
                }
            }
            bundle.loudnessEnhancer?.let { ld ->
                ld.enabled = ldEnabled
                if (ldEnabled) {
                    try { ld.setTargetGain(ldGain) } catch (_: Exception) {}
                }
            }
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
                setSlotTargetVolume(0, 1.0f)
                setSlotTargetVolume(1, 1.0f)
                player?.volume = 1.0f
                player2?.volume = 1.0f
                CrossfeedEngine.setDirectBypass(true)
                ParametricEqEngine.setBypassed(true)
                slotEffects.filterNotNull().forEach { bundle ->
                    if (bundle.equalizer?.enabled == true) bundle.equalizer.enabled = false
                    if (bundle.bassBoost?.enabled == true) bundle.bassBoost.enabled = false
                    if (bundle.loudnessEnhancer?.enabled == true) bundle.loudnessEnhancer.enabled = false
                }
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
                    setSlotTargetVolume(activePlayerSlot, savedTargetVolume)
                    if (!isCrossfading) {
                        player?.volume = savedTargetVolume
                        player2?.volume = savedTargetVolume
                    }
                }
                savedDopTrackPath = ""
                CrossfeedEngine.setDirectBypass(desiredBitPerfect)
                ParametricEqEngine.setBypassed(false, this@PlaybackService)
                slotEffects.filterNotNull().forEach { bundle ->
                    if (savedEqEnabled) bundle.equalizer?.enabled = true
                    if (savedBassEnabled) bundle.bassBoost?.enabled = true
                    if (savedLoudEnabled) bundle.loudnessEnhancer?.enabled = true
                }
            } catch (_: Exception) {}
        }
    }

    private fun createExtractorsFactory(): ExtractorsFactory {
        val base = DefaultExtractorsFactory()
        return object : ExtractorsFactory {
            override fun createExtractors(): Array<Extractor> =
                base.createExtractors() + DsdExtractor() + ApeExtractor(this@PlaybackService)

            override fun createExtractors(
                uri: Uri,
                responseHeaders: MutableMap<String, MutableList<String>>
            ): Array<Extractor> =
                base.createExtractors(uri, responseHeaders) + DsdExtractor() + ApeExtractor(this@PlaybackService, uri)
        }
    }

    private fun createRenderersFactory(enableFloat: Boolean, isSecondPlayer: Boolean): DefaultRenderersFactory {
        return object : DefaultRenderersFactory(this) {
            init {
                setExtensionRendererMode(EXTENSION_RENDERER_MODE_ON)
                // 当内置 FFmpeg 软解库可用时，将 ALAC 交给 FFmpegAudioRenderer，
                // 规避部分高通/联发科平台 MediaCodec 对高采样 ALAC 静音或失败的问题。
                setMediaCodecSelector { mimeType, secure, tunneling ->
                    val preferFfmpegAlac = androidx.media3.common.MimeTypes.AUDIO_ALAC.equals(mimeType, ignoreCase = true) &&
                        runCatching { androidx.media3.decoder.ffmpeg.FfmpegLibrary.isAvailable() }.getOrDefault(false)
                    if (preferFfmpegAlac) {
                        emptyList()
                    } else {
                        androidx.media3.exoplayer.mediacodec.MediaCodecSelector.DEFAULT
                            .getDecoderInfos(mimeType, secure, tunneling)
                    }
                }
            }

            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioOutputPlaybackParams: Boolean
            ): AudioSink {
                // 常规与 EQ 模式使用超低延迟 30–60ms (factor=1) PCM 缓冲，配合 DSP 10ms 微块消费实现近乎瞬时的 EQ/Crossfeed 拖动响应；
                // Bit-Perfect / Offload 保持系统稳健大缓冲防止 USB DAC 断音。
                val useLowLatencyBuffer = !desiredBitPerfect && !isCurrentlyOffload
                val outputBuilder = AudioTrackAudioOutputProvider.Builder(context)
                if (useLowLatencyBuffer) {
                    outputBuilder.setAudioTrackBufferSizeProvider(
                        androidx.media3.exoplayer.audio.DefaultAudioTrackBufferSizeProvider.Builder()
                            .setMinPcmBufferDurationUs(30_000)
                            .setMaxPcmBufferDurationUs(60_000)
                            .setPcmBufferMultiplicationFactor(1)
                            .build()
                    )
                }
                val baseOutputProvider = outputBuilder.build()
                val routingMonitorProvider = object : AudioOutputProvider by baseOutputProvider {
                    override fun getAudioOutput(config: AudioOutputProvider.OutputConfig): AudioOutput {
                        val out = baseOutputProvider.getAudioOutput(config)
                        try {
                            val track = out.audioTrack
                            val slotIdx = if (isSecondPlayer) 1 else 0
                            if (slotIdx == crossfadeMutedSlot || (slotIdx != activePlayerSlot && isShadowPreloading)) {
                                try { track.setVolume(0f) } catch (_: Exception) {}
                            }
                            val trackSr = track.sampleRate
                            val trackEnc = track.audioFormat
                            val snap = AudioSinkSnapshot(
                                sampleRate = trackSr,
                                encoding = trackEnc,
                                encodingLabel = encodingLabel(trackEnc),
                                isFloatOutput = trackEnc == AudioFormat.ENCODING_PCM_FLOAT
                            )
                            if (isSecondPlayer) p2SinkSnapshot = snap else p1SinkSnapshot = snap
                            if (isSecondPlayer == isUsingPlayer2) {
                                currentSinkSampleRate = trackSr
                                currentSinkEncoding = trackEnc
                                _audioSinkState.value = snap
                                val st = _bitPerfectStatus.value
                                if (st.active) {
                                    val encBits = encodingToBitDepth(trackEnc)
                                    val matched = (trackSr <= 0 || st.appliedSampleRate <= 0 || trackSr == st.appliedSampleRate) &&
                                        (encBits <= 0 || st.appliedBitDepth <= 0 || encBits == st.appliedBitDepth)
                                    _bitPerfectStatus.value = st.copy(
                                        sinkSampleRate = trackSr,
                                        sinkEncoding = trackEnc,
                                        formatMatched = matched
                                    )
                                }
                            }
                        } catch (_: Exception) {}
                        if (Build.VERSION.SDK_INT >= 24) {
                            try {
                                val track = out.audioTrack
                                val listener = AudioRouting.OnRoutingChangedListener { routing ->
                                    val dev = routing?.routedDevice ?: return@OnRoutingChangedListener
                                    if (isSecondPlayer) p2RoutedDevice = dev else p1RoutedDevice = dev
                                    if (isSecondPlayer == isUsingPlayer2) {
                                        refreshAudioRouteAndDeviceEq(showToast = false)
                                    }
                                }
                                track.addOnRoutingChangedListener(listener, crossfadeHandler)
                                track.routedDevice?.let { dev ->
                                    if (isSecondPlayer) p2RoutedDevice = dev else p1RoutedDevice = dev
                                }
                            } catch (_: Exception) {}
                        }
                        return out
                    }
                }
                // ExoPlayer.addAudioOffloadListener 只会收到 onSleepingForOffloadChanged；
                // 真实 DSP 硬件接管回调 onOffloadedPlayback 必须挂到 DefaultAudioSink.Builder 上。
                // 开启 AudioTrack 原生倍速参数：延迟从 ~600ms 降至 ~20–50ms，并根治 Float32 Hi-Res 下倍速静默失效 Bug
                val originalSink = DefaultAudioSink.Builder(context)
                    .setEnableFloatOutput(enableFloat)
                    .setEnableAudioTrackPlaybackParams(true)
                    .setAudioOutputProvider(routingMonitorProvider)
                    .setAudioProcessors(
                        arrayOf(
                            ParametricEqAudioProcessor(playerSlot = if (isSecondPlayer) 1 else 0),
                            CrossfeedAudioProcessor()
                        )
                    )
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
                return VisualizerInterceptingAudioSink(
                    delegate = originalSink,
                    context = context,
                    playerSlot = if (isSecondPlayer) 1 else 0
                ) { sr, enc ->
                    if (isSecondPlayer == isUsingPlayer2) {
                        if (currentSinkSampleRate <= 0) currentSinkSampleRate = sr
                        if (currentSinkEncoding == C.ENCODING_INVALID) currentSinkEncoding = enc
                        val curSnap = _audioSinkState.value
                        if (curSnap.sampleRate <= 0 || curSnap.encoding == AudioFormat.ENCODING_INVALID) {
                            val effectiveEnc = if (curSnap.encoding != AudioFormat.ENCODING_INVALID) curSnap.encoding else enc
                            _audioSinkState.value = AudioSinkSnapshot(
                                sampleRate = curSnap.sampleRate.takeIf { it > 0 } ?: sr,
                                encoding = effectiveEnc,
                                encodingLabel = encodingLabel(effectiveEnc),
                                isFloatOutput = effectiveEnc == AudioFormat.ENCODING_PCM_FLOAT
                            )
                        }
                        val st = _bitPerfectStatus.value
                        if (st.active && st.sinkSampleRate <= 0) {
                            val encBits = encodingToBitDepth(enc)
                            val matched = (sr <= 0 || st.appliedSampleRate <= 0 || sr == st.appliedSampleRate) &&
                                (encBits <= 0 || st.appliedBitDepth <= 0 || encBits == st.appliedBitDepth)
                            _bitPerfectStatus.value = st.copy(
                                sinkSampleRate = sr,
                                sinkEncoding = enc,
                                formatMatched = matched
                            )
                        }
                    }
                    Log.i("Auralis-BitPerfect", "AudioSink.configure: inSr=${sr}Hz, inEnc=${encodingLabel(enc)}, trackSr=$currentSinkSampleRate, trackEnc=${encodingLabel(currentSinkEncoding)}, float=$enableFloat")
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
                initEqualizer(sessionId, targetSlot = 0)
                if (!isUsingPlayer2) {
                    audioSessionId = sessionId
                    _audioSessionIdState.value = sessionId
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (!isUsingPlayer2) {
                    _isPlayingState.value = isPlaying
                    AuralisCloudRelay.setPlaybackActive(this@PlaybackService, isPlaying)
                }
                if (!isPlaying && !isCrossfading && !isUsingPlayer2) {
                    if (pauseAfterCurrentRequested && !p1.playWhenReady) {
                        clearPauseAfterCurrentFlag()
                    }
                    savePlaybackState(p1)
                }
                updateWidgetState()
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (!isUsingPlayer2) {
                    if (playbackState == Player.STATE_READY) {
                        consecutiveErrorCount = 0
                        lastErrorTrackPath = ""
                    } else if (playbackState == Player.STATE_BUFFERING) {
                        acquireTransitionWakeLock(8_000L)
                    }
                }
            }

            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                handleActivePlayerError(p1, slotIsP2 = false, error = error)
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                if (!isUsingPlayer2) {
                    acquireTransitionWakeLock(8_000L)
                    consecutiveErrorCount = 0
                    lastErrorTrackPath = ""
                    if (pauseAfterCurrentRequested && !p1.playWhenReady) {
                        clearPauseAfterCurrentFlag()
                    }
                }
                if (!isCrossfading && !isUsingPlayer2) savePlaybackState(p1)
                currentBtLyricLine = ""
                val newPath = mediaItem?.mediaId ?: ""
                if (newPath.isNotEmpty()) {
                    currentTrackPath = newPath
                    refreshFavoriteStatusForCurrentTrack(newPath)
                    if (desiredBitPerfect) negotiateBitPerfectForPath(newPath, showToast = false)
                    loadFallbackLyricsForBt(newPath)
                }
                syncSessionCustomLayout()
                (mediaSession?.player as? BtLyricsForwardingPlayer)?.emitMetadataChanged()
                updateWidgetState()
            }

            override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
                if (!isCrossfading && !isUsingPlayer2) savePlaybackState(p1)
                syncSessionCustomLayout()
                updateWidgetState()
            }

            override fun onRepeatModeChanged(repeatMode: Int) {
                if (!isCrossfading && !isUsingPlayer2) savePlaybackState(p1)
                syncSessionCustomLayout()
                updateWidgetState()
            }

            override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) {
                updateWidgetState()
            }
        })
        p2?.addListener(object : Player.Listener {
            override fun onAudioSessionIdChanged(sessionId: Int) {
                initEqualizer(sessionId, targetSlot = 1)
                if (isUsingPlayer2) {
                    audioSessionId = sessionId
                    _audioSessionIdState.value = sessionId
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isUsingPlayer2) {
                    _isPlayingState.value = isPlaying
                    AuralisCloudRelay.setPlaybackActive(this@PlaybackService, isPlaying)
                }
                if (!isPlaying && !isCrossfading && isUsingPlayer2) {
                    if (pauseAfterCurrentRequested && !p2.playWhenReady) {
                        clearPauseAfterCurrentFlag()
                    }
                    savePlaybackState(p2)
                }
                updateWidgetState()
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (isUsingPlayer2) {
                    if (playbackState == Player.STATE_READY) {
                        consecutiveErrorCount = 0
                        lastErrorTrackPath = ""
                    } else if (playbackState == Player.STATE_BUFFERING) {
                        acquireTransitionWakeLock(8_000L)
                    }
                }
            }

            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                handleActivePlayerError(p2, slotIsP2 = true, error = error)
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                if (isUsingPlayer2) {
                    acquireTransitionWakeLock(8_000L)
                    consecutiveErrorCount = 0
                    lastErrorTrackPath = ""
                    if (pauseAfterCurrentRequested && !p2.playWhenReady) {
                        clearPauseAfterCurrentFlag()
                    }
                }
                if (!isCrossfading && isUsingPlayer2) savePlaybackState(p2)
                currentBtLyricLine = ""
                val newPath = mediaItem?.mediaId ?: ""
                if (newPath.isNotEmpty()) {
                    currentTrackPath = newPath
                    refreshFavoriteStatusForCurrentTrack(newPath)
                    if (desiredBitPerfect) negotiateBitPerfectForPath(newPath, showToast = false)
                    loadFallbackLyricsForBt(newPath)
                }
                syncSessionCustomLayout()
                (mediaSession?.player as? BtLyricsForwardingPlayer)?.emitMetadataChanged()
                updateWidgetState()
            }

            override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
                if (!isCrossfading && isUsingPlayer2) savePlaybackState(p2)
                syncSessionCustomLayout()
                updateWidgetState()
            }

            override fun onRepeatModeChanged(repeatMode: Int) {
                if (!isCrossfading && isUsingPlayer2) savePlaybackState(p2)
                syncSessionCustomLayout()
                updateWidgetState()
            }

            override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) { updateWidgetState() }
        })
    }

    private fun loadFallbackLyricsForBt(path: String) {
        val prefs = getSharedPreferences("MusicSyncPrefs", Context.MODE_PRIVATE)
        if (!prefs.getBoolean("bluetooth_lyrics_enabled", false) && !prefs.getBoolean(StatusBarLyricsHelper.KEY_ENABLED, false)) return
        if (PlayerStateHolder.lrcLoadedForPath.value == path) return
        serviceScope.launch {
            val local = try { LrcParser.parse(path) } catch (_: Exception) { emptyList() }
            if (local.isNotEmpty() && currentTrackPath == path && PlayerStateHolder.lrcLoadedForPath.value != path) {
                PlayerStateHolder.updateLyrics(path, local)
            }
        }
    }

    private fun createNetworkDataSourceFactory(): androidx.media3.datasource.DataSource.Factory {
        val baseHttp = androidx.media3.datasource.DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(10_000)
            .setReadTimeoutMs(20_000)
        val authHttpFactory = androidx.media3.datasource.DataSource.Factory {
            val delegate = baseHttp.createDataSource()
            object : androidx.media3.datasource.DataSource by delegate {
                override fun open(dataSpec: androidx.media3.datasource.DataSpec): Long {
                    val extraHeaders = NetworkAuthRegistry.headersForUrl(dataSpec.uri.toString())
                    if (extraHeaders.isEmpty()) return delegate.open(dataSpec)
                    val merged = HashMap<String, String>(dataSpec.httpRequestHeaders).apply {
                        putAll(extraHeaders)
                    }
                    return delegate.open(dataSpec.buildUpon().setHttpRequestHeaders(merged).build())
                }
            }
        }
        return androidx.media3.datasource.DefaultDataSource.Factory(this, authHttpFactory)
    }

    private fun createPlayer(
        renderersFactory: DefaultRenderersFactory,
        audioAttributes: AudioAttributes,
        loadControl: DefaultLoadControl,
        handleAudioFocus: Boolean = true
    ): ExoPlayer {
        val preferredDev = _preferredOutputDeviceId.value?.let { id ->
            DeviceEqProfileStore.resolvePreferredAudioDevice(audioManager, id)
        }
        return ExoPlayer.Builder(this, renderersFactory)
            .setMediaSourceFactory(DefaultMediaSourceFactory(createNetworkDataSourceFactory(), createExtractorsFactory()))
            .setAudioAttributes(audioAttributes, handleAudioFocus)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .setLoadControl(loadControl)
            .build().apply {
                if (preferredDev != null) setPreferredAudioDevice(preferredDev)
            }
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
        val lc1 = DefaultLoadControl.Builder().setBufferDurationsMs(15_000, 50_000, 220, 800).build()
        val lc2 = DefaultLoadControl.Builder().setBufferDurationsMs(15_000, 50_000, 220, 800).build()
        val newP1 = createPlayer(createRenderersFactory(enableFloat, isSecondPlayer = false), sharedAudioAttributes, lc1, handleAudioFocus = true)
        val newP2 = createPlayer(createRenderersFactory(enableFloat, isSecondPlayer = true), sharedAudioAttributes, lc2, handleAudioFocus = false)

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
        activePlayerSlot = 0
        mediaSession?.player = sessionWrapperFor(newP1)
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
    @Volatile private var crossfadeMutedSlot: Int = -1
    private var activeCrossfadeRunnable: Runnable? = null
    private var activeCrossfadeAbort: (() -> Unit)? = null
    private var lastFadeLogAt = 0L
    private val fadeTag = "Auralis-Fade"

    /** Pre-calculates and assigns ReplayGain for the incoming crossfade slot BEFORE prepare/play. */
    /** 云端恢复或设置变更后立即对当前曲目重算并应用 ReplayGain。 */
    fun reapplyReplayGain() {
        val activeSlot = if (isUsingPlayer2) 1 else 0
        if (currentTrackPath.isNotBlank()) {
            prepareReplayGainForSlot(currentTrackPath, activeSlot)
        }
    }

    private fun prepareReplayGainForSlot(path: String, slot: Int) {
        if (path.isBlank()) return
        val prefs = getSharedPreferences("MusicSyncPrefs", Context.MODE_PRIVATE)
        val enableRg = prefs.getBoolean("enable_replay_gain", false)
        val isDsdDopProtected = DsdParser.isDsdPath(path) && (
            dsdRenderInfo.value.isDop ||
                (bitPerfectState.value && prefs.getString("dsd_output_mode", "auto") != "pcm")
            )
        val isDirectOrOffload = bitPerfectState.value || offloadState.value
        if (!enableRg || isDsdDopProtected) {
            ParametricEqEngine.setReplayGainOffsetDb(this, 0f, playerSlot = slot)
            setSlotTargetVolume(slot, 1.0f)
            return
        }
        serviceScope.launch {
            val song = AppDatabase.getDatabase(this@PlaybackService).songDao().getSongByPath(path)
            val rgMode = prefs.getString("replay_gain_mode", "track") ?: "track"
            var gainDb = when {
                song == null -> 0f
                rgMode == "album" && song.albumReplayGain != 0f -> song.albumReplayGain
                else -> song.replayGain
            }
            if (gainDb == 0f) TailSilence.estimatedGainDb(this@PlaybackService, path)?.let { gainDb = it }
            val usePeqGain = !isDirectOrOffload && ParametricEqEngine.isAttached() && gainDb >= -15f
            val linearVolume = if (usePeqGain) {
                1.0f
            } else {
                Math.pow(10.0, gainDb / 20.0).toFloat().coerceIn(0.1f, 1.0f)
            }
            kotlinx.coroutines.withContext(Dispatchers.Main) {
                ParametricEqEngine.setReplayGainOffsetDb(
                    this@PlaybackService,
                    if (usePeqGain) gainDb else 0f,
                    playerSlot = slot
                )
                setSlotTargetVolume(slot, linearVolume)
            }
        }
    }

    /** 日志里用 P1/P2 代替一长串对象地址，一眼看出是哪个播放器。 */
    private fun pid(p: Player?): String = when (unwrapExoPlayer(p) ?: p) {
        null -> "null"
        player -> "P1"
        player2 -> "P2"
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
        crossfadeMutedSlot = -1
        try { shadow.volume = 0f; shadow.pause(); shadow.stop(); shadow.clearMediaItems() } catch (e: Exception) {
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
        // 已经预约了"播完这首就停"：保持原样让它自然播完；一旦在边界或曲首暂停，立即清理并解除 setPauseAtEndOfMediaItems
        if (pauseAfterCurrentRequested) {
            val dur = mainPlayer.duration
            val pos = mainPlayer.currentPosition
            if (!mainPlayer.playWhenReady && (pos <= 1500L || (dur > 0 && dur - pos < 1500L))) {
                clearPauseAfterCurrentFlag()
            }
            return
        }
        if (fadePhase != FadePhase.IDLE) return
        if (!mainPlayer.isPlaying) return
        val prefs = getSharedPreferences("MusicSyncPrefs", Context.MODE_PRIVATE)
        if (prefs.getBoolean("enable_gapless", false)) return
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
        val sessionPlayer = unwrapExoPlayer(mediaSession?.player)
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
        val gaplessOn = prefs.getBoolean("enable_gapless", false)
        val crossfadeSecs = if (gaplessOn) 0f else prefs.getFloat("crossfade_duration", 0f)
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
            val inSlotPreload = if (isUsingPlayer2) 0 else 1
            crossfadeMutedSlot = inSlotPreload
            val nextPath = mainPlayer.getMediaItemAt(preloadedNextIndex).mediaId
            prepareReplayGainForSlot(nextPath, inSlotPreload)
            val items = (0 until mainPlayer.mediaItemCount).map { mainPlayer.getMediaItemAt(it) }
            shadowPlayer.repeatMode          = mainPlayer.repeatMode
            shadowPlayer.shuffleModeEnabled  = mainPlayer.shuffleModeEnabled
            shadowPlayer.playbackParameters  = mainPlayer.playbackParameters
            shadowPlayer.setMediaItems(items, preloadedNextIndex, 0L)
            shadowPlayer.setAudioAttributes(sharedAudioAttributes, false)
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
            val outSlot = if (isUsingPlayer2) 1 else 0
            val inSlot = if (outSlot == 0) 1 else 0
            val startVolume = mainPlayer.volume.coerceIn(0.01f, 1.0f)

            // 真正"换播放器"之前再校验一遍：缓冲期间用户可能暂停了/拖走了/切歌了
            val commit = Runnable {
                val remainNow = duration - mainPlayer.currentPosition
                val stillOk = fadePhase == FadePhase.PENDING && gen == fadeGeneration &&
                        unwrapExoPlayer(mediaSession?.player) === mainPlayer && mainPlayer.isPlaying &&
                        mainPlayer.duration > 0 && remainNow <= crossfadeMs + 1500L
                if (!stillOk) {
                    cancelPendingCrossfade(shadowPlayer, "提交前校验失败 phase=$fadePhase gen=$gen/$fadeGeneration session=${pid(mediaSession?.player)} playing=${mainPlayer.isPlaying} remain=$remainNow")
                    return@Runnable
                }
                pendingFadeListener = null; pendingFadeShadow = null
                setFadePhase(FadePhase.RUNNING, "commit")
                Log.i(fadeTag, "启动 ${crossfadeSecs}s 淡入淡出 out=${pid(mainPlayer)} in=${pid(shadowPlayer)}")
                // 保持 mainPlayer 在淡出期间继续持有 AudioFocus，shadowPlayer 静默无焦点起播，杜绝交接瞬间的系统 Duck/焦点抖动
                shadowPlayer.setAudioAttributes(sharedAudioAttributes, false)
                isUsingPlayer2 = !isUsingPlayer2
                activePlayerSlot = inSlot
                val incomingEffects = slotEffects[inSlot]
                equalizer = incomingEffects?.equalizer
                bassBoost = incomingEffects?.bassBoost
                loudnessEnhancer = incomingEffects?.loudnessEnhancer
                _offloadHardwareActive.value = if (isUsingPlayer2) p2OffloadActive else p1OffloadActive
                val activeSnap = if (isUsingPlayer2) p2SinkSnapshot else p1SinkSnapshot
                if (activeSnap.sampleRate > 0) {
                    currentSinkSampleRate = activeSnap.sampleRate
                    currentSinkEncoding = activeSnap.encoding
                    _audioSinkState.value = activeSnap
                }
                crossfadeMutedSlot = inSlot
                shadowPlayer.volume = 0f
                shadowPlayer.play()
                try {
                    mediaSession?.player = sessionWrapperFor(shadowPlayer)
                    Log.i(fadeTag, "会话播放器已切到 ${pid(shadowPlayer)}，新歌=${shadowPlayer.currentMediaItem?.mediaId}")
                    savePlaybackState(shadowPlayer)
                    val idx = mainPlayer.currentMediaItemIndex
                    if (idx + 1 < mainPlayer.mediaItemCount)
                        mainPlayer.removeMediaItems(idx + 1, mainPlayer.mediaItemCount)
                    mainPlayer.repeatMode = Player.REPEAT_MODE_OFF
                    startCrossfade(mainPlayer, shadowPlayer, outSlot, inSlot, crossfadeMs, startVolume)
                } catch (e: Exception) {
                    Log.e(fadeTag, "换播放器过程出错: ${e.message}", e)
                    setFadePhase(FadePhase.IDLE, "swap failed")
                }
            }

            if (shadowPlayer.playbackState == Player.STATE_READY) {
                Log.i(fadeTag, "预加载命中，完美秒切")
                commit.run()
            } else {
                if (shadowPlayer.playbackState == Player.STATE_IDLE) {
                    val nextIdx = mainPlayer.nextMediaItemIndex
                    crossfadeMutedSlot = inSlot
                    prepareReplayGainForSlot(mainPlayer.getMediaItemAt(nextIdx).mediaId, inSlot)
                    val items = (0 until mainPlayer.mediaItemCount).map { mainPlayer.getMediaItemAt(it) }
                    shadowPlayer.repeatMode = mainPlayer.repeatMode
                    shadowPlayer.shuffleModeEnabled = mainPlayer.shuffleModeEnabled
                    shadowPlayer.playbackParameters = mainPlayer.playbackParameters
                    shadowPlayer.setAudioAttributes(sharedAudioAttributes, false)
                    shadowPlayer.playWhenReady = false
                    shadowPlayer.volume = 0f
                    shadowPlayer.setMediaItems(items, nextIdx, 0L)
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
        fadeOutPlayer: ExoPlayer,
        fadeInPlayer: ExoPlayer,
        outSlot: Int,
        inSlot: Int,
        durationMs: Long,
        startVolume: Float
    ) {
        val startTime = System.currentTimeMillis()
        var finished = false
        activeCrossfadeRunnable?.let { crossfadeHandler.removeCallbacks(it) }
        activeCrossfadeRunnable = null
        fadeInPlayer.volume = 0f
        Log.i(fadeTag, "等功率渐变开始 out=${pid(fadeOutPlayer)}(slot=$outSlot) in=${pid(fadeInPlayer)}(slot=$inSlot) session=${pid(mediaSession?.player)} dur=${durationMs}ms")

        fun finishFade(interruptedByPause: Boolean = false) {
            if (finished) return
            finished = true
            activeCrossfadeRunnable?.let { crossfadeHandler.removeCallbacks(it) }
            activeCrossfadeRunnable = null
            activeCrossfadeAbort = null
            crossfadeMutedSlot = -1
            Log.i(fadeTag, "渐变结束 interrupted=$interruptedByPause out=${pid(fadeOutPlayer)} in=${pid(fadeInPlayer)} session=${pid(mediaSession?.player)}")
            try {
                val finalInVol = getSlotTargetVolume(inSlot)
                if (interruptedByPause) {
                    fadeOutPlayer.pause()
                    fadeInPlayer.pause()
                } else {
                    fadeOutPlayer.pause()
                }
                fadeInPlayer.volume = finalInVol
                // 绝不清空"会话当前的播放器"——清空它界面就会收到 title=null
                if (fadeOutPlayer === unwrapExoPlayer(mediaSession?.player)) {
                    Log.e(fadeTag, "淡出的播放器就是会话当前播放器，已跳过 clearMediaItems（旧版这里会让界面标题变 null 然后闪退）")
                } else {
                    fadeOutPlayer.clearMediaItems()
                }
                // 渐变彻底完成后再平滑交接 AudioFocus，避免播放交叠期触发系统 Duck
                fadeOutPlayer.setAudioAttributes(sharedAudioAttributes, false)
                fadeInPlayer.setAudioAttributes(sharedAudioAttributes, true)
                fadeOutPlayer.volume = 0f
                setSlotTargetVolume(outSlot, 1.0f)
                ParametricEqEngine.setReplayGainOffsetDb(this@PlaybackService, 0f, playerSlot = outSlot)
                savePlaybackState(fadeInPlayer)
            } catch (e: Exception) {
                Log.e(fadeTag, "收尾出错: ${e.message}", e)
            } finally {
                setFadePhase(FadePhase.IDLE, "fade finished")
            }
        }

        activeCrossfadeAbort = { finishFade(interruptedByPause = false) }
        val fadeRunnable = object : Runnable {
            override fun run() {
                if (finished) return
                try {
                    if (!fadeInPlayer.playWhenReady || !fadeOutPlayer.playWhenReady) {
                        finishFade(interruptedByPause = true)
                        return
                    }
                    val elapsed  = System.currentTimeMillis() - startTime
                    val progress = (elapsed.toFloat() / durationMs).coerceIn(0f, 1f)
                    // 标准等功率正/余弦交叉渐变曲线：总声能 cos²(θ) + sin²(θ) ≡ 1，无中段凹陷与初始突降
                    val theta = progress.toDouble() * (kotlin.math.PI / 2.0)
                    val outCurve = kotlin.math.cos(theta).toFloat().coerceIn(0f, 1f)
                    val inCurve = kotlin.math.sin(theta).toFloat().coerceIn(0f, 1f)
                    fadeOutPlayer.volume = startVolume * outCurve
                    fadeInPlayer.volume  = getSlotTargetVolume(inSlot) * inCurve
                    if (progress < 1f) crossfadeHandler.postDelayed(this, 16) else finishFade()
                } catch (e: Exception) {
                    Log.e(fadeTag, "渐变循环出错: ${e.message}", e)
                    activeCrossfadeRunnable = null
                    activeCrossfadeAbort = null
                    crossfadeMutedSlot = -1
                    setFadePhase(FadePhase.IDLE, "fade loop crashed")
                }
            }
        }
        activeCrossfadeRunnable = fadeRunnable
        // Delay first step by 16ms so the freshly started AudioTrack initializes hardware-muted at 0f
        crossfadeHandler.postDelayed(fadeRunnable, 16L)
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
            ParametricEqEngine.setBypassed(desiredBitPerfect || dopOverrideActive, this)
            if (!desiredBitPerfect) initEqualizer(audioSessionId)
        } else {
            ParametricEqEngine.setBypassed(true)
        }
        player?.let { applyOffloadPreference(it, enableOffload = enable) }
        player2?.let { applyOffloadPreference(it, enableOffload = enable) }
        Log.i("Auralis-Offload", "Hardware Offload ${if (enable) "ENABLED" else "DISABLED"}")
    }

    fun applyUsbBitPerfectSetting(enable: Boolean, sampleRate: Int = 0, bitDepth: Int = 0) {
        desiredBitPerfect = enable
        CrossfeedEngine.setDirectBypass(enable || dopOverrideActive)
        ParametricEqEngine.setBypassed(enable || dopOverrideActive || isCurrentlyOffload, this)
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

    fun applyCrossfeedConfig(enabled: Boolean, preset: CrossfeedPreset, angleDeg: Float) {
        CrossfeedEngine.saveSettings(this, enabled, preset, angleDeg)
        CrossfeedEngine.setDirectBypass(desiredBitPerfect || dopOverrideActive || isCurrentlyOffload)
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
                android.os.Handler(android.os.Looper.getMainLooper()).post { updateWidgetState() }
            } else {
                isCurrentlyBitPerfect = false
                _bitPerfectState.value = false
                activeMixerDeviceId = -1
                activeMixerRate = 0
                activeMixerEncoding = AudioFormat.ENCODING_INVALID
                _bitPerfectStatus.value = BitPerfectStatus()
                android.os.Handler(android.os.Looper.getMainLooper()).post { updateWidgetState() }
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
            if (wasActive) {
                android.os.Handler(android.os.Looper.getMainLooper()).post { updateWidgetState() }
            }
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
        val candidates = mixers.map { m ->
            val mask = m.format.channelMask
            BitPerfectSelector.MixerCandidate(
                sampleRate = m.format.sampleRate,
                bitDepth = encodingToBitDepth(m.format.encoding),
                isStereoOrAny = mask == AudioFormat.CHANNEL_OUT_STEREO || mask == AudioFormat.CHANNEL_INVALID
            )
        }
        val bestIdx = BitPerfectSelector.pickBestMixerIndex(candidates, requestedSampleRate, requestedBitDepth)
        return mixers.getOrNull(bestIdx)
    }

    private fun resolveBestSampleRate(usbDac: AudioDeviceInfo, requested: Int): Int =
        BitPerfectSelector.resolveBestSampleRate(usbDac.sampleRates, requested)

    private fun resolveBestEncoding(usbDac: AudioDeviceInfo, requestedBitDepth: Int): Int =
        BitPerfectSelector.resolveBestEncoding(usbDac.encodings, requestedBitDepth)

    private fun encodingToBitDepth(encoding: Int): Int =
        BitPerfectSelector.encodingToBitDepth(encoding)

    private fun encodingLabel(encoding: Int): String = when (encoding) {
        AudioFormat.ENCODING_PCM_16BIT -> "16-bit PCM"
        AudioFormat.ENCODING_PCM_24BIT_PACKED, C.ENCODING_PCM_24BIT -> "24-bit PCM"
        AudioFormat.ENCODING_PCM_32BIT, C.ENCODING_PCM_32BIT -> "32-bit PCM"
        AudioFormat.ENCODING_PCM_FLOAT -> "32-bit Float"
        else -> "PCM"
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
                                // 同目录外置封面（cover/folder/front/album/artwork）
                                if (finalBitmap == null) {
                                    finalBitmap = CoverArtCache.decodeFolderCover(physicalPath, 1024)
                                    if (finalBitmap != null) Log.d("PlaybackService", "目录外置封面命中")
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
                    val safeBmp = finalBitmap?.let { bmp ->
                        val maxSide = 768
                        if (bmp.width > maxSide || bmp.height > maxSide) {
                            val ratio = maxSide.toFloat() / maxOf(bmp.width, bmp.height).toFloat()
                            val tw = (bmp.width * ratio).toInt().coerceAtLeast(1)
                            val th = (bmp.height * ratio).toInt().coerceAtLeast(1)
                            runCatching { Bitmap.createScaledBitmap(bmp, tw, th, true) }.getOrDefault(bmp)
                        } else bmp
                    } ?: buildStyledFallbackCoverBitmap()
                    future.set(safeBmp)
                }
            }
            return future
        }

        private fun buildStyledFallbackCoverBitmap(): Bitmap {
            val size = 256
            val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            paint.shader = android.graphics.LinearGradient(
                0f, 0f, size.toFloat(), size.toFloat(),
                intArrayOf(0xFF1A2238.toInt(), 0xFF283C63.toInt(), 0xFF141824.toInt()),
                null,
                android.graphics.Shader.TileMode.CLAMP
            )
            canvas.drawRect(0f, 0f, size.toFloat(), size.toFloat(), paint)
            val icon = androidx.core.content.ContextCompat.getDrawable(
                this@PlaybackService, R.drawable.ic_notification_logo
            )
            if (icon != null) {
                icon.setTint(0xFFDCE6FF.toInt())
                val pad = size / 4
                icon.setBounds(pad, pad, size - pad, size - pad)
                icon.draw(canvas)
            }
            return bmp
        }
    }
}
