package com.auralis.app

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * “一起听歌”功能的房间状态。
 *
 * 设计思路（复用项目里已有的“附近的 Auralis”局域网基础设施，没有新起一套协议）：
 * - 房主：正常本地播放，[MusicAppScreen] 里会定期把当前播放的歌 + 播放进度
 *   写进 [hostState]，[AuralisServer] 新增的 GET /auralis/room/state 接口会把这份状态原样返回。
 * - 访客：在“附近的 Auralis”里点某个已绑定设备的“一起听”，就是调用 [join]。
 *   [MusicAppScreen] 检测到 [joinedHost] 不为空时，会启动一个轮询协程，
 *   每隔 1~2 秒去问一次房主的 /auralis/room/state，然后本地对齐播放
 *   （换歌、跳进度、暂停/播放都跟房主一致）。
 *
 * 目前是“只读跟播”，访客端不能反向操控房主（没做双向控制），
 * 优点是实现简单、不容易冲突；如果之后想做“谁都能点暂停”的完全同步 KTV 模式，
 * 可以在这个基础上加一个 /auralis/room/control 的反向接口。
 */
object RoomManager {

    data class RoomState(
        val hostDeviceId: String,
        val hostDeviceName: String,
        val filename: String,      // 访客优先按文件名匹配本地无损，本地没有时用 streamKey 无缝局域网串流
        val title: String,
        val artist: String,
        val positionMs: Long,
        val durationMs: Long,
        val isPlaying: Boolean,
        val updatedAtMs: Long = System.currentTimeMillis(),
        val stateAgeMs: Long = 0L,
        val streamKey: String = "",
        val album: String = "",
        val format: String = "",
        val sampleRate: Int = 0,
        val bitDepth: Int = 0,
        val bitRate: Long = 0L,
        val channels: Int = 2
    )

    // ── 房主侧 ──────────────────────────────────────────────
    private const val PREFS_NAME = "MusicSyncPrefs"
    private const val KEY_HOSTING_ENABLED = "listen_along_hosting_enabled"

    private val _isHosting = MutableStateFlow(false)
    val isHosting: StateFlow<Boolean> = _isHosting.asStateFlow()

    private val _hostState = MutableStateFlow<RoomState?>(null)
    val hostState: StateFlow<RoomState?> = _hostState.asStateFlow()

    /** 启动时从本地配置恢复上次「允许一起听」房主开关，重启 App 不再丢失状态。 */
    fun init(context: Context) {
        val saved = context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_HOSTING_ENABLED, false)
        _isHosting.value = saved
        if (!saved) _hostState.value = null
        AuralisCloudRelay.setListenAlongActive(context, saved || _joinedHost.value != null)
    }

    fun startHosting(context: Context? = null) {
        _isHosting.value = true
        context?.applicationContext?.let { appCtx ->
            appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_HOSTING_ENABLED, true).apply()
            runCatching { AuralisServer.ensureStarted(appCtx) }
        }
        AuralisCloudRelay.setListenAlongActive(context, true)
    }

    fun stopHosting(context: Context? = null) {
        _isHosting.value = false
        _hostState.value = null
        context?.applicationContext?.let { appCtx ->
            appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_HOSTING_ENABLED, false).apply()
        }
        AuralisCloudRelay.setListenAlongActive(context, _joinedHost.value != null)
    }

    /** 房主这边每次播放状态变化（切歌/暂停/播放/大幅度跳转）时调用。 */
    fun updateHostState(state: RoomState) {
        if (_isHosting.value) _hostState.value = state
    }

    // ── 访客侧 ──────────────────────────────────────────────
    private val _joinedHost = MutableStateFlow<DiscoveredDevice?>(null)
    val joinedHost: StateFlow<DiscoveredDevice?> = _joinedHost.asStateFlow()

    private val _remoteState = MutableStateFlow<RoomState?>(null)
    val remoteState: StateFlow<RoomState?> = _remoteState.asStateFlow()

    /** 记录“上一次已经对齐过”的（filename, updatedAtMs），避免轮询到同一份状态时反复 seekTo 造成播放卡顿。 */
    private val _lastAppliedUpdatedAtMs = MutableStateFlow(0L)
    val lastAppliedUpdatedAtMs: StateFlow<Long> = _lastAppliedUpdatedAtMs.asStateFlow()


    fun join(device: DiscoveredDevice) {
        _joinedHost.value = device
        _remoteState.value = null
        _lastAppliedUpdatedAtMs.value = 0L
        AuralisCloudRelay.setListenAlongActive(null, true)
    }

    fun leave() {
        _joinedHost.value = null
        _remoteState.value = null
        _lastAppliedUpdatedAtMs.value = 0L
        AuralisCloudRelay.setListenAlongActive(null, _isHosting.value)
    }

    fun setRemoteState(state: RoomState?) {
        _remoteState.value = state
    }
}
