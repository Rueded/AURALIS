package com.auralis.app

import android.app.Activity
import android.content.Context
import android.content.Intent
import androidx.room.InvalidationTracker
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.google.android.gms.auth.GoogleAuthUtil
import com.google.android.gms.auth.api.signin.GoogleSignIn
import com.google.android.gms.auth.api.signin.GoogleSignInAccount
import com.google.android.gms.auth.api.signin.GoogleSignInClient
import com.google.android.gms.auth.api.signin.GoogleSignInOptions
import com.google.android.gms.common.api.Scope
import com.google.gson.Gson
import com.google.gson.annotations.SerializedName
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

/**
 * Google Drive 云同步。
 *
 * === 改动说明（相对旧版本）===
 * 旧版本的 backup()/restore() 是"整体快照覆盖"：
 *   backup() 把本机当前全部数据打包，直接整份覆盖 Drive 上的那一份；
 *   restore() 把 Drive 那份整份下载，往本机怼进去（而且歌单每次都是新建，越 restore 越重复）。
 * 这在只有一台设备时没问题，但两台设备各自 backup() 时，后写入的那次会把先写入的那次
 * 完全冲掉——比如手机上新收藏的歌，被平板那边稍早保存、但没包含这首新收藏的旧快照覆盖掉。
 *
 * 新版本把 backup()/restore() 都改成走同一套"下载远端 → 与本地合并 → 合并结果写回本地
 * → 合并结果整体上传"的流程，核心是「只增不丢」的合并规则：
 *   - 收藏 favorites：按歌曲路径合并，playCount/lastPlayed 取两边较大值（这两个字段本来就是
 *     只增不减的），isFavorite 取"两边任一为 true 则为 true"（OR 合并）。
 *   - 播放历史 playHistory：按 (歌曲路径, 时间戳) 去重后取并集，天然不会冲突。
 *   - 歌单 playlists：按歌单名字匹配（本地数据库目前没有跨设备稳定 ID，只能靠名字），
 *     歌曲列表取两边并集；应用到本地时会先看本地是否已有同名歌单，避免旧版本那个
 *     "每次 restore 都新建一个同名歌单"的重复 bug。
 *   - EQ 预设：按名字去重后合并，本地已有同名的就不会再重复插入。
 *   - 局域网 IP（server_ip）：这是设备/所在网络相关的本地信息，两台设备大概率不在同一个
 *     局域网，不应该跨设备同步——已从同步内容里彻底拿掉，只保留在各自设备本地。
 *
 * 已知取舍：isFavorite 用 OR 合并，意味着"在设备 A 上取消收藏"这个动作，如果设备 B 还没来得及
 * 把它自己那份"仍是收藏"的状态同步过一轮，有可能会让这首歌重新变回"收藏"状态。这是因为
 * Song 表目前没有单独记录"收藏状态是什么时候改的"这个时间戳，只能做只增不减的合并。
 * 真正彻底解决，需要给 Song 加一个 favoriteUpdatedAt 字段（并做数据库迁移），
 * 用它来做"最后修改时间更新的一方获胜"的合并，而不是 OR 合并。这个改动涉及数据库版本升级，
 * 建议单独作为下一步来做，这里先用侵入性最小的方式把"整体覆盖"这个更严重的问题解决掉。
 *
 * 只备份"数据"，不备份音乐文件本身（音乐文件还是本地扫描）：
 * 红心收藏、播放次数/最近播放时间、播放历史（收听足迹用）、自定义歌单、EQ 预设。
 * 卸载重装 App 后，只要音乐文件还在手机同一路径下，扫描出来再一键恢复，
 * 这些数据就都能对得上（靠文件路径匹配）。
 *
 * 存在 Google Drive 的 "appDataFolder" 里——这是一块每个 App 专属、
 * 用户在自己 Drive 网页/App 里正常浏览是看不到的隐藏空间，不会占用户 Drive 里
 * 看得见的容量观感，卸载重装 App 不影响这块数据（除非用户自己去 Google 账号
 * 设置里撤销这个 App 的授权）。
 *
 * 技术选型：只用 play-services-auth 拿登录状态和 OAuth token，
 * 实际读写 Drive 走 Drive REST API v3 + 项目里本来就有的 OkHttp，
 * 没有再引入更重的 google-api-client 系列库。
 */
object DriveSyncManager {
    private const val BACKUP_FILENAME = "auralis_backup.json"
    private const val DRIVE_SCOPE = "https://www.googleapis.com/auth/drive.appdata"
    private const val PREFS = "MusicSyncPrefs"
    private const val KEY_LAST_BACKUP_AT = "drive_last_backup_at"
    private const val KEY_NETEASE_COOKIE = "netease_custom_cookie" // 跟设置页里现有的 key 保持一致
    const val KEY_COOKIE_NEEDS_PASSPHRASE = "backup_cookie_needs_passphrase"
    private const val KEY_SETTINGS_UPDATED_AT = "netease_cookie_updated_at" // 专门记"cookie 真正被改动的时间"，不是备份时间
    private const val KEY_LAN_COMPUTER_IP = "server_ip" // 对应 MusicAppScreen.kt 里 pcServerIp 用的那个 key
    private const val KEY_AUTO_BACKUP_ENABLED = "drive_auto_backup_enabled"
    private const val KEY_HAS_PENDING_CHANGES = "drive_has_pending_changes"
    private const val KEY_APP_PREFS_UPDATED_AT = "drive_app_prefs_updated_at"
    private const val LYRICS_BLACKLIST_PREFS = "lyrics_blacklist"
    private const val KEY_BANNED_LYRICS = "banned"
    private const val AUTO_BACKUP_WORK_NAME = "auralis_drive_auto_backup"

    private val gson = Gson()
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    data class BackupPayload(
        @SerializedName("backedUpAt") val backedUpAt: Long,
        @SerializedName("favorites") val favorites: List<FavoriteEntry>,
        @SerializedName("playHistory") val playHistory: List<PlayHistory>,
        @SerializedName("playlists") val playlists: List<PlaylistBackup>,
        @SerializedName("eqPresets") val eqPresets: List<EqPreset>,
        @SerializedName("settings") val settings: SettingsBackup?,
        // v13.0+ 新增：非设备硬件绑定的应用偏好（主题、播放外观、歌词、EQ 状态、排序、多歌手拆分、黑名单等）；
        // 可空设计完全向下兼容 v12 及更早版本云端备份文件
        @SerializedName("appPrefs") val appPrefs: AppPreferencesBackup? = null
    )

    data class AppPreferencesBackup(
        @SerializedName("updatedAt") val updatedAt: Long = 0L,
        // 外观与主题
        @SerializedName("themePreset") val themePreset: String? = null,
        @SerializedName("customHue") val customHue: Float? = null,
        @SerializedName("forceDark") val forceDark: String? = null,
        @SerializedName("bgMode") val bgMode: String? = null,
        @SerializedName("reactiveSensitivity") val reactiveSensitivity: Float? = null,
        @SerializedName("controlStyle") val controlStyle: String? = null,
        @SerializedName("coverStyle") val coverStyle: String? = null,
        @SerializedName("progressStyle") val progressStyle: String? = null,
        @SerializedName("tabletSidePanel") val tabletSidePanel: String? = null,
        @SerializedName("rhythmBarEnabled") val rhythmBarEnabled: Boolean? = null,
        // 音频与效果（不包含设备强相关的 bit-perfect/offload 开关、局域网 IP 和本地文件夹路径）
        @SerializedName("enableReplayGain") val enableReplayGain: Boolean? = null,
        @SerializedName("dsdOutputMode") val dsdOutputMode: String? = null,
        @SerializedName("pcmOutputPrecision") val pcmOutputPrecision: String? = null,
        @SerializedName("crossfadeDuration") val crossfadeDuration: Float? = null,
        @SerializedName("smartCutEnabled") val smartCutEnabled: Boolean? = null,
        @SerializedName("smartCutThresholdDb") val smartCutThresholdDb: Float? = null,
        @SerializedName("smartCutMinSilenceMs") val smartCutMinSilenceMs: Int? = null,
        @SerializedName("eqEnabled") val eqEnabled: Boolean? = null,
        @SerializedName("eqBands") val eqBands: String? = null,
        @SerializedName("bassBoostEnabled") val bassBoostEnabled: Boolean? = null,
        @SerializedName("bassBoostStrength") val bassBoostStrength: Int? = null,
        @SerializedName("loudnessEnabled") val loudnessEnabled: Boolean? = null,
        @SerializedName("loudnessGain") val loudnessGain: Int? = null,
        // 歌词与悬浮歌词样式
        @SerializedName("enableOnlineLyrics") val enableOnlineLyrics: Boolean? = null,
        @SerializedName("instrumentalAsNoLyrics") val instrumentalAsNoLyrics: Boolean? = null,
        @SerializedName("bilingualLyricsEnabled") val bilingualLyricsEnabled: Boolean? = null,
        @SerializedName("wordLyricsEnabled") val wordLyricsEnabled: Boolean? = null,
        @SerializedName("onlineLyricsSource") val onlineLyricsSource: String? = null,
        @SerializedName("miniLyricMode") val miniLyricMode: String? = null,
        @SerializedName("lyricsFontSize") val lyricsFontSize: Float? = null,
        @SerializedName("lyricsOverlayEnabled") val lyricsOverlayEnabled: Boolean? = null,
        @SerializedName("overlayTextSize") val overlayTextSize: Float? = null,
        @SerializedName("overlayWidthPct") val overlayWidthPct: Int? = null,
        @SerializedName("overlayBgAlpha") val overlayBgAlpha: Int? = null,
        @SerializedName("overlayTextColor") val overlayTextColor: Int? = null,
        @SerializedName("overlayStroke") val overlayStroke: Float? = null,
        @SerializedName("overlayLocked") val overlayLocked: Boolean? = null,
        @SerializedName("bannedLyrics") val bannedLyrics: List<String>? = null,
        // 曲库、排序与杂项偏好
        @SerializedName("splitMultiArtists") val splitMultiArtists: Boolean? = null,
        @SerializedName("sortType") val sortType: String? = null,
        @SerializedName("isAscending") val isAscending: Boolean? = null,
        @SerializedName("albumSortType") val albumSortType: String? = null,
        @SerializedName("albumSortAsc") val albumSortAsc: Boolean? = null,
        @SerializedName("artistSortType") val artistSortType: String? = null,
        @SerializedName("artistSortAsc") val artistSortAsc: Boolean? = null,
        @SerializedName("playlistSortType") val playlistSortType: String? = null,
        @SerializedName("playlistSortAsc") val playlistSortAsc: Boolean? = null,
        @SerializedName("folderSortType") val folderSortType: String? = null,
        @SerializedName("folderSortAsc") val folderSortAsc: Boolean? = null,
        @SerializedName("albumDetailSortType") val albumDetailSortType: String? = null,
        @SerializedName("albumDetailSortAsc") val albumDetailSortAsc: Boolean? = null,
        @SerializedName("artistDetailSortType") val artistDetailSortType: String? = null,
        @SerializedName("artistDetailSortAsc") val artistDetailSortAsc: Boolean? = null,
        @SerializedName("folderDetailSortType") val folderDetailSortType: String? = null,
        @SerializedName("folderDetailSortAsc") val folderDetailSortAsc: Boolean? = null,
        @SerializedName("playlistDetailSortType") val playlistDetailSortType: String? = null,
        @SerializedName("playlistDetailSortAsc") val playlistDetailSortAsc: Boolean? = null,
        @SerializedName("playbackSpeed") val playbackSpeed: Float? = null,
        @SerializedName("shareQrEnabled") val shareQrEnabled: Boolean? = null,
        @SerializedName("shareQrPlatform") val shareQrPlatform: String? = null,
        @SerializedName("showHomePcSyncButton") val showHomePcSyncButton: Boolean? = null,
        @SerializedName("auralisReceiveEnabled") val auralisReceiveEnabled: Boolean? = null,
        @SerializedName("skipDeleteLyricsConfirm") val skipDeleteLyricsConfirm: Boolean? = null,
        @SerializedName("lyricsBlurMode") val lyricsBlurMode: String? = null,
        @SerializedName("replayGainMode") val replayGainMode: String? = null,
        @SerializedName("peqBands10") val peqBands10: String? = null,
        @SerializedName("peqPreampDb") val peqPreampDb: Float? = null,
        @SerializedName("listenbrainzEnabled") val listenbrainzEnabled: Boolean? = null,
        @SerializedName("listenbrainzToken") val listenbrainzToken: String? = null,
        @SerializedName("appLanguage") val appLanguage: String? = null,
        @SerializedName("sleepFinishSong") val sleepFinishSong: Boolean? = null,
        @SerializedName("enableGapless") val enableGapless: Boolean? = null,
        @SerializedName("autoSwitchEqByDevice") val autoSwitchEqByDevice: Boolean? = null,
        @SerializedName("deviceEqProfilesJson") val deviceEqProfilesJson: String? = null,
        @SerializedName("bluetoothLyricsEnabled") val bluetoothLyricsEnabled: Boolean? = null
    )

    // 敏感设置：cookie 这个字段在 JSON 里存的已经是加密后的密文，不是明文。
    // lanComputerIpEnc 字段保留在结构里只是为了兼容旧备份文件的 JSON 格式，
    // 新版本永远传空字符串、也不再读取它——局域网 IP 不跨设备同步。
    //
    // 【关键 bug 修复】settingsUpdatedAt：老版本合并 cookie 时用的是 BackupPayload.backedUpAt，
    // 但那个时间戳在 buildLocalPayload() 里每次都会被重新盖成 System.currentTimeMillis()——
    // 也就是说"本地这一份"的时间戳永远是"现在"，几乎必然大于云端那份"过去某次上传"的时间戳。
    // 结果就是无论云端存的 cookie 是不是有效值，合并时永远选本地这一份；
    // 如果本地这台设备根本没填过 cookie（本地是空字符串），空值就会把云端真正填过的 cookie 顶掉、
    // 或者"从云端恢复"永远恢复不回来，与"cookie 没有备份"的现象一致。
    // 改成这个专门的时间戳只在"cookie 真的被改动"的时候才更新（见 SettingsScreen.kt），
    // 才能真实反映"哪一份更新"，而不是"哪一份是刚跑过备份"。
    data class SettingsBackup(
        @SerializedName("neteaseCookieEnc") val neteaseCookieEnc: String,
        @SerializedName("lanComputerIpEnc") val lanComputerIpEnc: String = "",
        @SerializedName("settingsUpdatedAt") val settingsUpdatedAt: Long = 0L
    )

    data class FavoriteEntry(
        @SerializedName("path") val path: String,
        @SerializedName("isFavorite") val isFavorite: Boolean,
        @SerializedName("playCount") val playCount: Int,
        @SerializedName("lastPlayed") val lastPlayed: Long
    )

    data class PlaylistBackup(
        @SerializedName("name") val name: String,
        @SerializedName("createdAt") val createdAt: Long,
        @SerializedName("songPaths") val songPaths: List<String>
    )

    // ── 登录状态 ──────────────────────────────────────────────
    private fun signInClient(context: Context): GoogleSignInClient {
        val options = GoogleSignInOptions.Builder(GoogleSignInOptions.DEFAULT_SIGN_IN)
            .requestEmail() // 必须要，getAccount() 内部靠 email 拼系统 Account，没有它会拿到 null
            .requestScopes(Scope(DRIVE_SCOPE))
            .build()
        return GoogleSignIn.getClient(context, options)
    }

    fun getSignedInAccount(context: Context): GoogleSignInAccount? =
        GoogleSignIn.getLastSignedInAccount(context)

    fun buildSignInIntent(context: Context): Intent = signInClient(context).signInIntent

    fun signOut(context: Context, onDone: () -> Unit) {
        signInClient(context).signOut().addOnCompleteListener { onDone() }
    }

    fun lastBackupAt(context: Context): Long =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong(KEY_LAST_BACKUP_AT, 0L)

    private fun markBackedUpNow(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putLong(KEY_LAST_BACKUP_AT, System.currentTimeMillis())
            .putBoolean(KEY_HAS_PENDING_CHANGES, false) // 同步成功了，之前排的那次改动就不算"待办"了
            .apply()
    }

    /** 换取一个可以直接拿去调 Drive REST API 的 OAuth2 access token。必须在 IO 线程调用。 */
    private fun fetchAccessToken(context: Context, account: GoogleSignInAccount): String {
        val accountEmail = account.email
            ?: throw IllegalStateException("Google 账号缺少 email，无法换取 token（请重新登录一次）")
        return GoogleAuthUtil.getToken(context, accountEmail, "oauth2:$DRIVE_SCOPE")
    }

    private val _restoreEpoch = kotlinx.coroutines.flow.MutableStateFlow(0L)
    val restoreEpoch: kotlinx.coroutines.flow.StateFlow<Long> = _restoreEpoch

    enum class SyncMode { AUTO_SYNC, MANUAL_BACKUP, MANUAL_RESTORE }

    // ── 对外入口：区分 自动合并 / 手动立即备份 / 手动恢复备份 ──────────

    /**
     * 结果：成功返回 null，失败返回可展示给用户的错误信息。
     * 语义：手动备份。数据表走并集，设置与排序以当前设备为准上传并兼容已有偏好。
     */
    @androidx.media3.common.util.UnstableApi
    suspend fun backup(context: Context): String? =
        mergeSync(context, requireRemote = false, mode = SyncMode.MANUAL_BACKUP)

    /**
     * 结果：成功返回 null，失败返回可展示给用户的错误信息。
     * 语义：手动恢复。数据表走并集，设置/排序/Cookie 以云端为准覆盖恢复并实时通知界面刷新。
     */
    @androidx.media3.common.util.UnstableApi
    suspend fun restore(context: Context): String? =
        mergeSync(context, requireRemote = true, mode = SyncMode.MANUAL_RESTORE)

    /** 供后台 Auto Backup Worker 调用的双向时间戳自动合并同步。 */
    @androidx.media3.common.util.UnstableApi
    suspend fun autoSync(context: Context): String? =
        mergeSync(context, requireRemote = false, mode = SyncMode.AUTO_SYNC)

    /** 离线本地备份导出：不依赖 Google 登录，直接打包当前设备全部收藏/历史/歌单/EQ/设置 JSON。 */
    suspend fun exportBackupJson(context: Context): String = withContext(Dispatchers.IO) {
        val accountEmail = getSignedInAccount(context)?.email ?: "auralis_local"
        val payload = buildLocalPayload(context, accountEmail)
        gson.toJson(payload)
    }

    /** 离线本地备份导入恢复：将 JSON 解析并按只增不丢 + 设置覆盖恢复到本地。 */
    @androidx.media3.common.util.UnstableApi
    suspend fun importBackupJson(context: Context, rawJson: String): String? = withContext(Dispatchers.IO) {
        try {
            val remotePayload = gson.fromJson(rawJson, BackupPayload::class.java)
                ?: return@withContext context.getString(R.string.drive_no_backup_found)
            val accountEmail = getSignedInAccount(context)?.email ?: "auralis_local"
            val localPayload = buildLocalPayload(context, accountEmail)
            val merged = mergePayloads(localPayload, remotePayload, SyncMode.MANUAL_RESTORE)
            applyPayloadToLocal(context, merged, accountEmail, notifyUi = true)
            null
        } catch (e: Exception) {
            android.util.Log.e("DriveSync", "local import failed", e)
            e.message ?: context.getString(R.string.drive_backup_failed)
        }
    }

    @androidx.media3.common.util.UnstableApi
    private suspend fun mergeSync(context: Context, requireRemote: Boolean, mode: SyncMode): String? =
        withContext(Dispatchers.IO) {
            try {
                val account = getSignedInAccount(context)
                    ?: return@withContext context.getString(R.string.drive_not_signed_in)
                val token = fetchAccessToken(context, account)
                val accountEmail = account.email
                    ?: throw IllegalStateException("Google 账号缺少 email，无法同步")

                val existingFileId = findBackupFileId(token)
                if (requireRemote && existingFileId == null) {
                    return@withContext context.getString(R.string.drive_no_backup_found)
                }

                val remotePayload = existingFileId?.let { fileId ->
                    downloadBackup(token, fileId)?.let { json ->
                        runCatching { gson.fromJson(json, BackupPayload::class.java) }.getOrNull()
                    }
                }

                val localPayload = buildLocalPayload(context, accountEmail)
                val merged = mergePayloads(localPayload, remotePayload, mode)

                // 先把合并结果落回本地
                applyPayloadToLocal(context, merged, accountEmail, notifyUi = (mode != SyncMode.MANUAL_BACKUP))

                // 手动恢复时不必立刻反手覆写远端，只有自动同步或手动备份才上传合并结果
                if (mode != SyncMode.MANUAL_RESTORE) {
                    val mergedJson = gson.toJson(merged)
                    uploadBackup(token, mergedJson, existingFileId)
                }

                markBackedUpNow(context)
                null
            } catch (e: Exception) {
                android.util.Log.e("DriveSync", "sync failed", e)
                e.message ?: context.getString(R.string.drive_backup_failed)
            }
        }

    // ── 读取本机当前数据，打包成待合并的 payload ──────────────────────

    private suspend fun buildLocalPayload(context: Context, accountEmail: String): BackupPayload {
        val dao = AppDatabase.getDatabase(context).songDao()
        val allSongs = dao.getAllSongs().first()
        val favorites = allSongs
            .filter { it.isFavorite || it.playCount > 0 }
            .map { FavoriteEntry(it.data, it.isFavorite, it.playCount, it.lastPlayed) }
        val history = dao.getAllHistorySync()
        val playlists = dao.getAllPlaylistsSync().map { pl ->
            PlaylistBackup(pl.name, pl.createdAt, dao.getPlaylistSongPaths(pl.id))
        }
        val eqPresets = AppDatabase.getDatabase(context).eqPresetDao().getAllPresets().first()

        // 敏感设置：先从 SharedPreferences 读出明文，加密之后才放进备份包，
        // 密钥是拿 account.email 派生出来的
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val neteaseCookie = prefs.getString(KEY_NETEASE_COOKIE, "") ?: ""
        // 若旧版本已有 cookie 但尚未记录过时间戳，自动补时间戳避免被旧云端或 0L 判旧
        var settingsUpdatedAt = prefs.getLong(KEY_SETTINGS_UPDATED_AT, 0L)
        if (settingsUpdatedAt == 0L && neteaseCookie.isNotEmpty()) {
            settingsUpdatedAt = System.currentTimeMillis()
            prefs.edit().putLong(KEY_SETTINGS_UPDATED_AT, settingsUpdatedAt).apply()
        }
        // 设置了"备份口令"就用口令加密（v2），没设置才退回邮箱派生的旧方式（v1）
        val passphrase = BackupPassphraseStore.get(context)
        val settingsBackup = SettingsBackup(
            neteaseCookieEnc = SettingsEncryptionHelper.encrypt(neteaseCookie, accountEmail, passphrase),
            lanComputerIpEnc = "", // 局域网 IP 不跨设备同步，永远留空
            settingsUpdatedAt = settingsUpdatedAt
        )

        return BackupPayload(
            backedUpAt = System.currentTimeMillis(),
            favorites = favorites,
            playHistory = history,
            playlists = playlists,
            eqPresets = eqPresets,
            settings = settingsBackup,
            appPrefs = readLocalAppPrefs(context)
        )
    }

    private fun readLocalAppPrefs(context: Context): AppPreferencesBackup {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val bannedSet = context.getSharedPreferences(LYRICS_BLACKLIST_PREFS, Context.MODE_PRIVATE)
            .getStringSet(KEY_BANNED_LYRICS, emptySet())
            ?.toList()
            ?.sorted()
        var updatedAt = prefs.getLong(KEY_APP_PREFS_UPDATED_AT, 0L)
        if (updatedAt == 0L && (WATCHED_APP_PREF_KEYS.any { prefs.contains(it) } || !bannedSet.isNullOrEmpty())) {
            updatedAt = System.currentTimeMillis()
            prefs.edit().putLong(KEY_APP_PREFS_UPDATED_AT, updatedAt).apply()
        }
        return AppPreferencesBackup(
            updatedAt = updatedAt,
            themePreset = prefs.getString("theme_preset", null),
            customHue = if (prefs.contains("custom_hue")) prefs.getFloat("custom_hue", 200f) else null,
            bgMode = prefs.getString("bg_mode", null),
            reactiveSensitivity = if (prefs.contains("reactive_sensitivity")) prefs.getFloat("reactive_sensitivity", 1.5f) else null,
            controlStyle = prefs.getString("control_style", null),
            coverStyle = prefs.getString("cover_style", null),
            tabletSidePanel = prefs.getString("tablet_side_panel", null),
            rhythmBarEnabled = if (prefs.contains("rhythm_bar_enabled")) prefs.getBoolean("rhythm_bar_enabled", true) else null,
            enableReplayGain = if (prefs.contains("enable_replay_gain")) prefs.getBoolean("enable_replay_gain", false) else null,
            dsdOutputMode = prefs.getString("dsd_output_mode", null),
            pcmOutputPrecision = prefs.getString("pcm_output_precision", null),
            crossfadeDuration = if (prefs.contains("crossfade_duration")) prefs.getFloat("crossfade_duration", 0f) else null,
            smartCutEnabled = if (prefs.contains("smart_cut_enabled")) prefs.getBoolean("smart_cut_enabled", false) else null,
            smartCutThresholdDb = if (prefs.contains("smart_cut_threshold_db")) prefs.getFloat("smart_cut_threshold_db", -60f) else null,
            smartCutMinSilenceMs = if (prefs.contains("smart_cut_min_silence_ms")) prefs.getInt("smart_cut_min_silence_ms", 1500) else null,
            eqEnabled = if (prefs.contains("eq_enabled")) prefs.getBoolean("eq_enabled", false) else null,
            eqBands = prefs.getString("eq_bands", null),
            bassBoostEnabled = if (prefs.contains("bass_boost_enabled")) prefs.getBoolean("bass_boost_enabled", false) else null,
            bassBoostStrength = if (prefs.contains("bass_boost_strength")) prefs.getInt("bass_boost_strength", 500) else null,
            loudnessEnabled = if (prefs.contains("loudness_enabled")) prefs.getBoolean("loudness_enabled", false) else null,
            loudnessGain = if (prefs.contains("loudness_gain")) prefs.getInt("loudness_gain", 0) else null,
            enableOnlineLyrics = if (prefs.contains("enable_online_lyrics")) prefs.getBoolean("enable_online_lyrics", true) else null,
            instrumentalAsNoLyrics = if (prefs.contains("instrumental_as_no_lyrics")) prefs.getBoolean("instrumental_as_no_lyrics", true) else null,
            bilingualLyricsEnabled = if (prefs.contains("bilingual_lyrics_enabled")) prefs.getBoolean("bilingual_lyrics_enabled", true) else null,
            wordLyricsEnabled = if (prefs.contains("word_lyrics_enabled")) prefs.getBoolean("word_lyrics_enabled", true) else null,
            onlineLyricsSource = prefs.getString("online_lyrics_source", null),
            miniLyricMode = prefs.getString("mini_lyric_mode", null),
            lyricsFontSize = if (prefs.contains("lyrics_font_size")) prefs.getFloat("lyrics_font_size", 20f) else null,
            lyricsOverlayEnabled = if (prefs.contains("lyrics_overlay_enabled")) prefs.getBoolean("lyrics_overlay_enabled", false) else null,
            overlayTextSize = if (prefs.contains(LyricsOverlayPrefs.KEY_TEXT_SIZE)) prefs.getFloat(LyricsOverlayPrefs.KEY_TEXT_SIZE, LyricsOverlayPrefs.DEF_TEXT_SIZE) else null,
            overlayWidthPct = if (prefs.contains(LyricsOverlayPrefs.KEY_WIDTH_PCT)) prefs.getInt(LyricsOverlayPrefs.KEY_WIDTH_PCT, LyricsOverlayPrefs.DEF_WIDTH_PCT) else null,
            overlayBgAlpha = if (prefs.contains(LyricsOverlayPrefs.KEY_BG_ALPHA)) prefs.getInt(LyricsOverlayPrefs.KEY_BG_ALPHA, LyricsOverlayPrefs.DEF_BG_ALPHA) else null,
            overlayTextColor = if (prefs.contains(LyricsOverlayPrefs.KEY_TEXT_COLOR)) prefs.getInt(LyricsOverlayPrefs.KEY_TEXT_COLOR, LyricsOverlayPrefs.DEF_TEXT_COLOR) else null,
            overlayStroke = if (prefs.contains(LyricsOverlayPrefs.KEY_STROKE)) prefs.getFloat(LyricsOverlayPrefs.KEY_STROKE, LyricsOverlayPrefs.DEF_STROKE) else null,
            overlayLocked = if (prefs.contains(LyricsOverlayPrefs.KEY_LOCKED)) prefs.getBoolean(LyricsOverlayPrefs.KEY_LOCKED, false) else null,
            bannedLyrics = bannedSet?.takeIf { it.isNotEmpty() },
            splitMultiArtists = if (prefs.contains("split_multi_artists")) prefs.getBoolean("split_multi_artists", true) else null,
            sortType = prefs.getString("sort_type", null),
            isAscending = if (prefs.contains("is_ascending")) prefs.getBoolean("is_ascending", true) else null,
            albumSortType = prefs.getString("album_sort_type", null),
            albumSortAsc = if (prefs.contains("album_sort_asc")) prefs.getBoolean("album_sort_asc", true) else null,
            artistSortType = prefs.getString("artist_sort_type", null),
            artistSortAsc = if (prefs.contains("artist_sort_asc")) prefs.getBoolean("artist_sort_asc", true) else null,
            playlistSortType = prefs.getString("playlist_sort_type", null),
            playlistSortAsc = if (prefs.contains("playlist_sort_asc")) prefs.getBoolean("playlist_sort_asc", false) else null,
            folderSortType = prefs.getString("folder_sort_type", null),
            folderSortAsc = if (prefs.contains("folder_sort_asc")) prefs.getBoolean("folder_sort_asc", true) else null,
            albumDetailSortType = prefs.getString("album_detail_sort_type", null),
            albumDetailSortAsc = if (prefs.contains("album_detail_sort_asc")) prefs.getBoolean("album_detail_sort_asc", true) else null,
            artistDetailSortType = prefs.getString("artist_detail_sort_type", null),
            artistDetailSortAsc = if (prefs.contains("artist_detail_sort_asc")) prefs.getBoolean("artist_detail_sort_asc", true) else null,
            folderDetailSortType = prefs.getString("folder_detail_sort_type", null),
            folderDetailSortAsc = if (prefs.contains("folder_detail_sort_asc")) prefs.getBoolean("folder_detail_sort_asc", true) else null,
            playlistDetailSortType = prefs.getString("playlist_detail_sort_type", null),
            playlistDetailSortAsc = if (prefs.contains("playlist_detail_sort_asc")) prefs.getBoolean("playlist_detail_sort_asc", true) else null,
            playbackSpeed = null,
            shareQrEnabled = if (prefs.contains("share_qr_enabled")) prefs.getBoolean("share_qr_enabled", true) else null,
            shareQrPlatform = prefs.getString("share_qr_platform", null),
            showHomePcSyncButton = if (prefs.contains("show_home_pc_sync_button")) prefs.getBoolean("show_home_pc_sync_button", false) else null,
            auralisReceiveEnabled = if (prefs.contains("auralis_receive_enabled")) prefs.getBoolean("auralis_receive_enabled", true) else null,
            skipDeleteLyricsConfirm = if (prefs.contains("skip_delete_lyrics_confirm")) prefs.getBoolean("skip_delete_lyrics_confirm", false) else null,
            lyricsBlurMode = prefs.getString("lyrics_blur_mode", null),
            replayGainMode = prefs.getString("replay_gain_mode", null),
            peqBands10 = prefs.getString(ParametricEqEngine.KEY_PEQ_BANDS, null),
            peqPreampDb = if (prefs.contains(ParametricEqEngine.KEY_PEQ_PREAMP)) prefs.getFloat(ParametricEqEngine.KEY_PEQ_PREAMP, 0f) else null,
            listenbrainzEnabled = if (prefs.contains(ScrobbleManager.KEY_ENABLED)) prefs.getBoolean(ScrobbleManager.KEY_ENABLED, false) else null,
            listenbrainzToken = prefs.getString(ScrobbleManager.KEY_TOKEN, null),
            appLanguage = prefs.getString("app_language", null),
            sleepFinishSong = if (prefs.contains("sleep_finish_song")) prefs.getBoolean("sleep_finish_song", false) else null,
            enableGapless = if (prefs.contains("enable_gapless")) prefs.getBoolean("enable_gapless", false) else null,
            autoSwitchEqByDevice = if (prefs.contains(DeviceEqProfileStore.KEY_AUTO_SWITCH_EQ)) prefs.getBoolean(DeviceEqProfileStore.KEY_AUTO_SWITCH_EQ, true) else null,
            deviceEqProfilesJson = DeviceEqProfileStore.exportJson(context).ifBlank { null },
            bluetoothLyricsEnabled = if (prefs.contains("bluetooth_lyrics_enabled")) prefs.getBoolean("bluetooth_lyrics_enabled", false) else null
        )
    }

    // ── 合并规则：本地 + 远端 → 合并结果（只增不丢）──────────────────────

    internal fun mergePayloads(
        local: BackupPayload,
        remote: BackupPayload?,
        mode: SyncMode = SyncMode.AUTO_SYNC
    ): BackupPayload {
        if (remote == null) return local
        val mergedBanned = ((local.appPrefs?.bannedLyrics ?: emptyList()) + (remote.appPrefs?.bannedLyrics ?: emptyList()))
            .distinct()
            .takeIf { it.isNotEmpty() }
        val resolvedAppPrefs = when (mode) {
            SyncMode.MANUAL_BACKUP -> {
                val base = local.appPrefs ?: remote.appPrefs
                base?.copy(
                    updatedAt = maxOf(base.updatedAt, System.currentTimeMillis()),
                    bannedLyrics = mergedBanned,
                    playbackSpeed = null
                )
            }
            SyncMode.MANUAL_RESTORE -> {
                val base = remote.appPrefs ?: local.appPrefs
                base?.copy(
                    bannedLyrics = mergedBanned,
                    playbackSpeed = null
                )
            }
            SyncMode.AUTO_SYNC -> pickAppPrefs(local.appPrefs, remote.appPrefs)
        }
        val resolvedSettings = when (mode) {
            SyncMode.MANUAL_BACKUP -> {
                val l = local.settings
                val r = remote.settings
                if (l != null && l.neteaseCookieEnc.isNotEmpty()) l else pickSettings(l, r)
            }
            SyncMode.MANUAL_RESTORE -> {
                val r = remote.settings
                if (r != null && r.neteaseCookieEnc.isNotEmpty()) r else local.settings
            }
            SyncMode.AUTO_SYNC -> pickSettings(local.settings, remote.settings)
        }
        return BackupPayload(
            backedUpAt = System.currentTimeMillis(),
            favorites = mergeFavorites(local.favorites, remote.favorites),
            playHistory = mergeHistory(local.playHistory, remote.playHistory),
            playlists = mergePlaylists(local.playlists, remote.playlists),
            eqPresets = mergeEqPresets(local.eqPresets, remote.eqPresets),
            settings = resolvedSettings,
            appPrefs = resolvedAppPrefs
        )
    }

    internal fun pickAppPrefs(
        local: AppPreferencesBackup?,
        remote: AppPreferencesBackup?
    ): AppPreferencesBackup? {
        if (local == null) return remote
        if (remote == null) return local
        val chosen = when {
            remote.updatedAt > local.updatedAt -> remote
            local.updatedAt > remote.updatedAt -> local
            // 旧版兼容：若远端有数据而本地没有任何修改时间戳（新装设备），优先远端
            remote.themePreset != null || remote.bgMode != null -> remote
            else -> local
        }
        val mergedBanned = ((local.bannedLyrics ?: emptyList()) + (remote.bannedLyrics ?: emptyList()))
            .distinct()
            .takeIf { it.isNotEmpty() }
        return chosen.copy(bannedLyrics = mergedBanned, playbackSpeed = null)
    }

    // cookie 是账号级别的东西，两台设备理论上该是同一份；真出现分歧时，
    // 按"cookie 真正被改动的时间"（settingsUpdatedAt）判断谁更新，而不是整份备份的时间戳
    // ——见 SettingsBackup 数据类上面那段注释，这里就是修复那个 bug 的地方。
    private fun pickSettings(local: SettingsBackup?, remote: SettingsBackup?): SettingsBackup? {
        if (local == null) return remote
        if (remote == null) return local
        return when {
            local.settingsUpdatedAt > remote.settingsUpdatedAt -> local
            remote.settingsUpdatedAt > local.settingsUpdatedAt -> remote
            // 时间戳打平：多半是老版本升级上来，两边都还是默认的 0。
            // 这种情况下优先选内容不为空的那一份，避免一台从没填过 cookie 的设备
            // 用空值把另一台真正填过的 cookie 顶掉
            local.neteaseCookieEnc.isNotEmpty() -> local
            else -> remote
        }
    }

    private fun mergeFavorites(
        local: List<FavoriteEntry>,
        remote: List<FavoriteEntry>
    ): List<FavoriteEntry> {
        val merged = LinkedHashMap<String, FavoriteEntry>()
        local.forEach { merged[it.path] = it }
        remote.forEach { r ->
            val l = merged[r.path]
            merged[r.path] = if (l == null) r else FavoriteEntry(
                path = r.path,
                isFavorite = l.isFavorite || r.isFavorite, // OR 合并，见文件顶部说明的取舍
                playCount = maxOf(l.playCount, r.playCount), // 只增不减，取大值绝对安全
                lastPlayed = maxOf(l.lastPlayed, r.lastPlayed)
            )
        }
        return merged.values.toList()
    }

    private fun mergeHistory(local: List<PlayHistory>, remote: List<PlayHistory>): List<PlayHistory> {
        val seen = HashSet<Pair<String, Long>>()
        val merged = mutableListOf<PlayHistory>()
        (local + remote).forEach {
            val key = it.songPath to it.timestamp
            if (seen.add(key)) merged.add(it)
        }
        return merged
    }

    private fun mergePlaylists(
        local: List<PlaylistBackup>,
        remote: List<PlaylistBackup>
    ): List<PlaylistBackup> {
        val merged = LinkedHashMap<String, PlaylistBackup>()
        local.forEach { merged[it.name] = it }
        remote.forEach { r ->
            val l = merged[r.name]
            merged[r.name] = if (l == null) r else PlaylistBackup(
                name = r.name,
                createdAt = minOf(l.createdAt, r.createdAt), // 以先创建的那次为准
                songPaths = (l.songPaths + r.songPaths).distinct() // 并集，不会丢歌
            )
        }
        return merged.values.toList()
    }

    private fun mergeEqPresets(local: List<EqPreset>, remote: List<EqPreset>): List<EqPreset> {
        val merged = LinkedHashMap<String, EqPreset>()
        local.forEach { merged[it.name] = it }
        remote.forEach { r -> if (!merged.containsKey(r.name)) merged[r.name] = r }
        return merged.values.toList()
    }

    // ── 把合并结果写回本地数据库 / SharedPreferences ──────────────────────

    @androidx.media3.common.util.UnstableApi
    private suspend fun applyPayloadToLocal(
        context: Context,
        merged: BackupPayload,
        accountEmail: String,
        notifyUi: Boolean = true
    ) {
        val db = AppDatabase.getDatabase(context)
        val dao = db.songDao()
        val eqDao = db.eqPresetDao()

        // 收藏与统计：按文件路径匹配已扫描到的本地歌曲，对不上（比如那首歌文件已经不在了）就跳过
        merged.favorites.forEach { fav ->
            if (dao.getSongByPath(fav.path) != null) {
                dao.restoreFavoriteAndStats(fav.path, fav.isFavorite, fav.playCount, fav.lastPlayed)
            }
        }

        // 播放历史：按 (歌曲路径, 时间戳) 去重，只插入本地真的没有的那些，
        // 并把 id 重置成 0 让 Room 用本机自增 id 生成——不能直接沿用云端 JSON 里的 id，
        // 那个 id 是"另一台设备自己数据库里的自增 id"，两台设备各自独立递增，
        // 完全有可能撞号但其实是两条不相关的记录，用它做去重反而不准。
        val existingHistoryKeys = dao.getAllHistorySync().map { it.songPath to it.timestamp }.toHashSet()
        val newHistory = merged.playHistory
            .filter { (it.songPath to it.timestamp) !in existingHistoryKeys }
            .map { it.copy(id = 0) }
        if (newHistory.isNotEmpty()) {
            dao.insertHistoryList(newHistory)
            invalidateHistoryCache()
        }

        // 歌单：先按名字找本地是否已有同名歌单，有就复用它的 id，
        // 没有才新建——避免旧版本"每次都新建一个同名歌单"的重复问题。
        // 歌曲关联只补本地缺的那些。
        val existingPlaylists = dao.getAllPlaylistsSync().associateBy { it.name }
        merged.playlists.forEach { plBackup ->
            val playlistId = existingPlaylists[plBackup.name]?.id
                ?: dao.createPlaylist(Playlist(name = plBackup.name, createdAt = plBackup.createdAt))
            val existingPaths = dao.getPlaylistSongPaths(playlistId).toHashSet()
            plBackup.songPaths.forEach { path ->
                if (path !in existingPaths && dao.getSongByPath(path) != null) {
                    dao.addSongToPlaylist(PlaylistSong(playlistId = playlistId, songPath = path))
                }
            }
        }

        // EQ 预设：按名字去重，本地已有同名的就不再重复插入
        // （insertPreset 是按自增 id REPLACE 的，不按名字，所以这一步去重必须在这里做）
        val existingPresetNames = eqDao.getAllPresets().first().map { it.name }.toHashSet()
        merged.eqPresets.forEach { preset ->
            if (preset.name !in existingPresetNames) {
                eqDao.insertPreset(preset.copy(id = 0))
            }
        }

        // 敏感设置：只解密应用 cookie。局域网 IP 不再从云端下发，
        // 保持每台设备自己本地那份设置不被覆盖。
        if (merged.settings != null) {
            val passphrase = BackupPassphraseStore.get(context)
            val decryptedCookie = SettingsEncryptionHelper.decrypt(
                merged.settings.neteaseCookieEnc, accountEmail, passphrase
            ).ifEmpty {
                if (accountEmail != "auralis_local") {
                    SettingsEncryptionHelper.decrypt(merged.settings.neteaseCookieEnc, "auralis_local", passphrase)
                } else ""
            }
            // 云端的 cookie 是用口令加密的、而这台设备没有口令（或口令不对）：记下来，设置页会提示用户
            val needsPass = merged.settings.neteaseCookieEnc.isNotEmpty() &&
                SettingsEncryptionHelper.needsPassphrase(merged.settings.neteaseCookieEnc) && decryptedCookie.isEmpty()
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putBoolean(KEY_COOKIE_NEEDS_PASSPHRASE, needsPass).apply()
            if (decryptedCookie.isNotEmpty()) {
                val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                isRestoringSettings = true
                prefs.edit()
                    .putString(KEY_NETEASE_COOKIE, decryptedCookie)
                    // 把本机的"更新时间"也校准成 merged 之后的那个值，
                    // 不然下次这台设备自己再触发一次备份时，读到的还是旧时间戳，
                    // 又会在下一轮合并里被误判成"比云端旧"
                    .putLong(KEY_SETTINGS_UPDATED_AT, merged.settings.settingsUpdatedAt)
                    .apply()
                // SharedPreferences 的监听器回调是丢到主线程异步执行的，
                // 不能直接在这里（IO 线程）用 finally 立刻把标记重置回 false——
                // 那样很可能在监听器真正跑之前标记就已经被清掉了，保护形同虚设。
                // 改成也丢到主线程队列里，跟内部的监听器通知排在同一个队列，
                // 保证一定是先通知完、再重置。
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    isRestoringSettings = false
                }
            }
        }

        merged.appPrefs?.let { applyAppPrefsToLocal(context, it) }
        if (notifyUi) {
            _restoreEpoch.value = System.currentTimeMillis()
        }
    }

    @androidx.media3.common.util.UnstableApi
    private fun applyAppPrefsToLocal(context: Context, ap: AppPreferencesBackup) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        isRestoringSettings = true
        prefs.edit().apply {
            putLong(KEY_APP_PREFS_UPDATED_AT, ap.updatedAt)
            ap.themePreset?.let { putString("theme_preset", it) }
            ap.customHue?.let { putFloat("custom_hue", it) }
            ap.bgMode?.let { putString("bg_mode", it) }
            ap.reactiveSensitivity?.let { putFloat("reactive_sensitivity", it) }
            ap.controlStyle?.let { putString("control_style", it) }
            ap.coverStyle?.let { putString("cover_style", it) }
            ap.tabletSidePanel?.let { putString("tablet_side_panel", it) }
            ap.rhythmBarEnabled?.let { putBoolean("rhythm_bar_enabled", it) }
            ap.enableReplayGain?.let { putBoolean("enable_replay_gain", it) }
            ap.dsdOutputMode?.let { putString("dsd_output_mode", it) }
            ap.pcmOutputPrecision?.let { putString("pcm_output_precision", it) }
            ap.crossfadeDuration?.let { putFloat("crossfade_duration", it) }
            ap.smartCutEnabled?.let { putBoolean("smart_cut_enabled", it) }
            ap.smartCutThresholdDb?.let { putFloat("smart_cut_threshold_db", it) }
            ap.smartCutMinSilenceMs?.let { putInt("smart_cut_min_silence_ms", it) }
            ap.eqEnabled?.let { putBoolean("eq_enabled", it) }
            ap.eqBands?.let { putString("eq_bands", it) }
            ap.bassBoostEnabled?.let { putBoolean("bass_boost_enabled", it) }
            ap.bassBoostStrength?.let { putInt("bass_boost_strength", it) }
            ap.loudnessEnabled?.let { putBoolean("loudness_enabled", it) }
            ap.loudnessGain?.let { putInt("loudness_gain", it) }
            ap.enableOnlineLyrics?.let { putBoolean("enable_online_lyrics", it) }
            ap.instrumentalAsNoLyrics?.let { putBoolean("instrumental_as_no_lyrics", it) }
            ap.bilingualLyricsEnabled?.let { putBoolean("bilingual_lyrics_enabled", it) }
            ap.wordLyricsEnabled?.let { putBoolean("word_lyrics_enabled", it) }
            ap.onlineLyricsSource?.let { putString("online_lyrics_source", it) }
            ap.miniLyricMode?.let { putString("mini_lyric_mode", it) }
            ap.lyricsFontSize?.let { putFloat("lyrics_font_size", it) }
            ap.lyricsOverlayEnabled?.let {
                putBoolean("lyrics_overlay_enabled", it)
                PlayerStateHolder.setLyricsOverlayEnabled(it)
            }
            ap.overlayTextSize?.let { putFloat(LyricsOverlayPrefs.KEY_TEXT_SIZE, it) }
            ap.overlayWidthPct?.let { putInt(LyricsOverlayPrefs.KEY_WIDTH_PCT, it) }
            ap.overlayBgAlpha?.let { putInt(LyricsOverlayPrefs.KEY_BG_ALPHA, it) }
            ap.overlayTextColor?.let { putInt(LyricsOverlayPrefs.KEY_TEXT_COLOR, it) }
            ap.overlayStroke?.let { putFloat(LyricsOverlayPrefs.KEY_STROKE, it) }
            ap.overlayLocked?.let { putBoolean(LyricsOverlayPrefs.KEY_LOCKED, it) }
            ap.splitMultiArtists?.let { putBoolean("split_multi_artists", it) }
            ap.sortType?.let { putString("sort_type", it) }
            ap.isAscending?.let { putBoolean("is_ascending", it) }
            ap.albumSortType?.let { putString("album_sort_type", it) }
            ap.albumSortAsc?.let { putBoolean("album_sort_asc", it) }
            ap.artistSortType?.let { putString("artist_sort_type", it) }
            ap.artistSortAsc?.let { putBoolean("artist_sort_asc", it) }
            ap.playlistSortType?.let { putString("playlist_sort_type", it) }
            ap.playlistSortAsc?.let { putBoolean("playlist_sort_asc", it) }
            ap.folderSortType?.let { putString("folder_sort_type", it) }
            ap.folderSortAsc?.let { putBoolean("folder_sort_asc", it) }
            ap.albumDetailSortType?.let { putString("album_detail_sort_type", it) }
            ap.albumDetailSortAsc?.let { putBoolean("album_detail_sort_asc", it) }
            ap.artistDetailSortType?.let { putString("artist_detail_sort_type", it) }
            ap.artistDetailSortAsc?.let { putBoolean("artist_detail_sort_asc", it) }
            ap.folderDetailSortType?.let { putString("folder_detail_sort_type", it) }
            ap.folderDetailSortAsc?.let { putBoolean("folder_detail_sort_asc", it) }
            ap.playlistDetailSortType?.let { putString("playlist_detail_sort_type", it) }
            ap.playlistDetailSortAsc?.let { putBoolean("playlist_detail_sort_asc", it) }
            ap.shareQrEnabled?.let { putBoolean("share_qr_enabled", it) }
            ap.shareQrPlatform?.let { putString("share_qr_platform", it) }
            ap.showHomePcSyncButton?.let { putBoolean("show_home_pc_sync_button", it) }
            ap.auralisReceiveEnabled?.let { putBoolean("auralis_receive_enabled", it) }
            ap.skipDeleteLyricsConfirm?.let { putBoolean("skip_delete_lyrics_confirm", it) }
            ap.lyricsBlurMode?.let { putString("lyrics_blur_mode", it) }
            ap.replayGainMode?.let { putString("replay_gain_mode", it) }
            ap.peqBands10?.let { putString(ParametricEqEngine.KEY_PEQ_BANDS, it) }
            ap.peqPreampDb?.let { putFloat(ParametricEqEngine.KEY_PEQ_PREAMP, it) }
            ap.listenbrainzEnabled?.let { putBoolean(ScrobbleManager.KEY_ENABLED, it) }
            ap.listenbrainzToken?.let { putString(ScrobbleManager.KEY_TOKEN, it) }
            ap.appLanguage?.let { putString("app_language", it) }
            ap.sleepFinishSong?.let { putBoolean("sleep_finish_song", it) }
            ap.enableGapless?.let { putBoolean("enable_gapless", it) }
            ap.autoSwitchEqByDevice?.let { putBoolean(DeviceEqProfileStore.KEY_AUTO_SWITCH_EQ, it) }
            ap.bluetoothLyricsEnabled?.let { putBoolean("bluetooth_lyrics_enabled", it) }
            apply()
        }
        DeviceEqProfileStore.importJsonIfNonEmpty(context, ap.deviceEqProfilesJson)
        ap.bannedLyrics?.let { list ->
            context.getSharedPreferences(LYRICS_BLACKLIST_PREFS, Context.MODE_PRIVATE)
                .edit().putStringSet(KEY_BANNED_LYRICS, list.toHashSet()).apply()
        }
        ThemeManager.loadSaved(context)
        LocalizationManager.init(context)
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            ParametricEqEngine.applyFromPrefs(context)
            ap.dsdOutputMode?.let { PlaybackService.instance?.applyDsdOutputMode(it) }
            ap.pcmOutputPrecision?.let { PlaybackService.instance?.applyPcmOutputPrecision(it) }
            isRestoringSettings = false
        }
    }

    // ── Drive REST API 读写（未改动）──────────────────────────────

    private fun findBackupFileId(token: String): String? {
        val request = Request.Builder()
            .url("https://www.googleapis.com/drive/v3/files?spaces=appDataFolder&q=name%3D%27$BACKUP_FILENAME%27&fields=files(id)")
            .header("Authorization", "Bearer $token")
            .get()
            .build()
        httpClient.newCall(request).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val body = resp.body?.string() ?: return null
            val obj = com.google.gson.JsonParser.parseString(body).asJsonObject
            val files = obj.getAsJsonArray("files") ?: return null
            if (files.size() == 0) return null
            return files[0].asJsonObject.get("id").asString
        }
    }

    private fun uploadBackup(token: String, json: String, existingFileId: String?) {
        val metadata = if (existingFileId == null)
            """{"name":"$BACKUP_FILENAME","parents":["appDataFolder"]}"""
        else
            """{"name":"$BACKUP_FILENAME"}"""

        // 注意：不要再手动加 Content-Type header，toRequestBody(mediaType) 已经带了，
        // 重复加会让 OkHttp 直接抛 "Unexpected header: Content-Type"
        val multipart = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addPart(metadata.toRequestBody("application/json; charset=UTF-8".toMediaType()))
            .addPart(json.toRequestBody("application/json; charset=UTF-8".toMediaType()))
            .build()

        val url = if (existingFileId == null)
            "https://www.googleapis.com/upload/drive/v3/files?uploadType=multipart"
        else
            "https://www.googleapis.com/upload/drive/v3/files/$existingFileId?uploadType=multipart"

        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
            .let { if (existingFileId == null) it.post(multipart) else it.patch(multipart) }
            .build()

        httpClient.newCall(request).execute().use { resp ->
            if (!resp.isSuccessful) throw Exception("Drive upload failed: HTTP ${resp.code}")
        }
    }

    private fun downloadBackup(token: String, fileId: String): String? {
        val request = Request.Builder()
            .url("https://www.googleapis.com/drive/v3/files/$fileId?alt=media")
            .header("Authorization", "Bearer $token")
            .get()
            .build()
        httpClient.newCall(request).execute().use { resp ->
            if (!resp.isSuccessful) return null
            return resp.body?.string()
        }
    }

    // ── 自动备份（"有改动才同步"，不是定时）──────────────────────

    // 5 张数据表，只要其中任何一张被写入（收藏、播放次数、历史、歌单、EQ 预设），
    // Room 的 InvalidationTracker 都会自动感知到，不用在每个写入的地方手动埋点。
    private val WATCHED_TABLES = arrayOf("songs", "play_history", "playlists", "playlist_songs", "eq_presets")
    private var invalidationObserver: InvalidationTracker.Observer? = null

    // cookie 存在 SharedPreferences 里，跟数据库是两套机制，InvalidationTracker 感知不到，
    // 得单独注册一个监听。只盯这一个 key——局域网 IP 已经不参与同步了，改它不需要触发同步。
    private val WATCHED_COOKIE_KEYS = setOf(KEY_NETEASE_COOKIE)
    private val WATCHED_APP_PREF_KEYS = setOf(
        "theme_preset", "custom_hue", "bg_mode", "reactive_sensitivity",
        "control_style", "cover_style", "tablet_side_panel", "rhythm_bar_enabled",
        "enable_replay_gain", "dsd_output_mode", "pcm_output_precision", "crossfade_duration",
        "smart_cut_enabled", "smart_cut_threshold_db", "smart_cut_min_silence_ms",
        "eq_enabled", "eq_bands", "bass_boost_enabled", "bass_boost_strength",
        "loudness_enabled", "loudness_gain",
        "enable_online_lyrics", "enable_online_metadata", NeteaseMetadataRepository.PREF_METADATA_REGION_MODE, "instrumental_as_no_lyrics", "bilingual_lyrics_enabled",
        "word_lyrics_enabled", "online_lyrics_source", "mini_lyric_mode", "lyrics_font_size",
        "lyrics_overlay_enabled",
        LyricsOverlayPrefs.KEY_TEXT_SIZE, LyricsOverlayPrefs.KEY_WIDTH_PCT,
        LyricsOverlayPrefs.KEY_BG_ALPHA, LyricsOverlayPrefs.KEY_TEXT_COLOR,
        LyricsOverlayPrefs.KEY_STROKE, LyricsOverlayPrefs.KEY_LOCKED,
        "split_multi_artists", "sort_type", "is_ascending",
        "album_sort_type", "album_sort_asc", "artist_sort_type", "artist_sort_asc",
        "playlist_sort_type", "playlist_sort_asc",
        "folder_sort_type", "folder_sort_asc",
        "album_detail_sort_type", "album_detail_sort_asc",
        "artist_detail_sort_type", "artist_detail_sort_asc",
        "folder_detail_sort_type", "folder_detail_sort_asc",
        "playlist_detail_sort_type", "playlist_detail_sort_asc",
        "share_qr_enabled", "share_qr_platform",
        "show_home_pc_sync_button", "auralis_receive_enabled", "skip_delete_lyrics_confirm",
        "lyrics_blur_mode", "replay_gain_mode",
        ParametricEqEngine.KEY_PEQ_BANDS, ParametricEqEngine.KEY_PEQ_PREAMP,
        ScrobbleManager.KEY_ENABLED, ScrobbleManager.KEY_TOKEN,
        "app_language", "sleep_finish_song", "enable_gapless", DeviceEqProfileStore.KEY_AUTO_SWITCH_EQ, "bluetooth_lyrics_enabled"
    )
    private var prefsListener: android.content.SharedPreferences.OnSharedPreferenceChangeListener? = null
    private var blacklistPrefsListener: android.content.SharedPreferences.OnSharedPreferenceChangeListener? = null

    // restore() 往 SharedPreferences 写回解密后的设置时，会把这个设成 true，
    // 让上面那个监听器知道"这是恢复流程自己写的，不是用户手动改的"，跳过这一次，
    // 不然每次恢复完都会立刻又排一次备份，纯属多余
    @Volatile
    private var isRestoringSettings = false

    fun isAutoBackupEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_AUTO_BACKUP_ENABLED, false)

    /** 设置页开关调用这个即可，只是存个开关状态；真正生效靠 startWatchingForChanges。 */
    fun setAutoBackupEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_AUTO_BACKUP_ENABLED, enabled)
            .apply()

        // 关掉的话，把还没来得及跑的那次排队备份也取消掉，避免关了之后它还偷偷跑一次
        if (!enabled) {
            WorkManager.getInstance(context).cancelUniqueWork(AUTO_BACKUP_WORK_NAME)
        }
    }

    /** 打上"有改动还没同步成功"的标记，然后排一次防抖同步。数据库变动、设置变动都走这一个函数。 */
    private fun markPendingAndSchedule(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_HAS_PENDING_CHANGES, true)
            .apply()
        scheduleDebouncedBackup(context)
    }

    /**
     * App 启动时（Application.onCreate）调用一次即可，全程只需要调这一个。
     * 内部挂两个观察者：
     * 1. 数据库观察者——5 张表只要有写入就会触发，覆盖收藏、播放次数、歌单、EQ 这些。
     * 2. SharedPreferences 监听——专门盯 netease cookie 这个 key。
     * 是否真的去排队同步，还要看用户有没有在设置页打开自动备份开关。
     * 用两个变量做去重，重复调用不会重复注册。
     */
    fun startWatchingForChanges(context: Context) {
        val appContext = context.applicationContext

        if (invalidationObserver == null) {
            val db = AppDatabase.getDatabase(appContext)
            val observer = object : InvalidationTracker.Observer(WATCHED_TABLES) {
                override fun onInvalidated(tables: Set<String>) {
                    if (isAutoBackupEnabled(appContext) && getSignedInAccount(appContext) != null) {
                        markPendingAndSchedule(appContext)
                    }
                }
            }
            db.invalidationTracker.addObserver(observer)
            invalidationObserver = observer
        }

        if (prefsListener == null) {
            val prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { sp, key ->
                if (isRestoringSettings || key == null) return@OnSharedPreferenceChangeListener
                val isCookie = key in WATCHED_COOKIE_KEYS
                val isAppPref = key in WATCHED_APP_PREF_KEYS
                if (!isCookie && !isAppPref) return@OnSharedPreferenceChangeListener
                if (isAppPref) {
                    sp.edit().putLong(KEY_APP_PREFS_UPDATED_AT, System.currentTimeMillis()).apply()
                }
                if (isAutoBackupEnabled(appContext) && getSignedInAccount(appContext) != null) {
                    markPendingAndSchedule(appContext)
                }
            }
            prefs.registerOnSharedPreferenceChangeListener(listener)
            prefsListener = listener
        }

        if (blacklistPrefsListener == null) {
            val blPrefs = appContext.getSharedPreferences(LYRICS_BLACKLIST_PREFS, Context.MODE_PRIVATE)
            val mainPrefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val blListener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
                if (key == KEY_BANNED_LYRICS && !isRestoringSettings) {
                    mainPrefs.edit().putLong(KEY_APP_PREFS_UPDATED_AT, System.currentTimeMillis()).apply()
                    if (isAutoBackupEnabled(appContext) && getSignedInAccount(appContext) != null) {
                        markPendingAndSchedule(appContext)
                    }
                }
            }
            blPrefs.registerOnSharedPreferenceChangeListener(blListener)
            blacklistPrefsListener = blListener
        }
    }

    /**
     * 如果上次的 work 因为被杀后台（尤其是 MIUI 电池策略）没真正跑完，
     * 这次重新打开 App、进程重新起来、Application.onCreate 重新执行时，
     * 调这个函数就能"补一次"——不用等 3 分钟防抖，直接排队尽快跑。
     * 建议紧跟在 startWatchingForChanges(this) 后面调用。
     */
    fun retryPendingBackupIfNeeded(context: Context) {
        val appContext = context.applicationContext
        val hasPending = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_HAS_PENDING_CHANGES, false)

        if (hasPending && isAutoBackupEnabled(appContext) && getSignedInAccount(appContext) != null) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val request = OneTimeWorkRequestBuilder<DriveBackupWorker>()
                .setConstraints(constraints) // 没有 delay，App 已经在前台了，尽快跑
                .build()
            WorkManager.getInstance(appContext).enqueueUniqueWork(
                AUTO_BACKUP_WORK_NAME,
                ExistingWorkPolicy.REPLACE,
                request
            )
        }
    }

    /**
     * 真正排队去跑一次同步，但是"防抖"的：3 分钟内如果又有新的改动进来，
     * 会把这次排队往后顶、重新计时，而不是立刻各跑各的。
     * 这样连着操作一堆歌（比如一口气收藏了 10 首），也只会在安静下来之后
     * 触发 1 次同步，不会疯狂调 Drive API，也不会一直耗电耗流量。
     */
    fun scheduleDebouncedBackup(context: Context) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED) // 只想 WiFi 下才传，改成 NetworkType.UNMETERED
            .build()

        val request = OneTimeWorkRequestBuilder<DriveBackupWorker>()
            .setInitialDelay(3, TimeUnit.MINUTES)
            .setConstraints(constraints)
            .build()

        WorkManager.getInstance(context).enqueueUniqueWork(
            AUTO_BACKUP_WORK_NAME,
            ExistingWorkPolicy.REPLACE, // 关键：新改动进来就把旧的排队重置，等真正安静了才跑
            request
        )
    }
}

/** WorkManager 周期任务实体，真正在后台跑 DriveSyncManager.backup() 的地方。 */
class DriveBackupWorker(
    context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {
    @androidx.media3.common.util.UnstableApi
    override suspend fun doWork(): Result {
        val error = DriveSyncManager.autoSync(applicationContext)
        return if (error == null) {
            Result.success()
        } else {
            // 登录过期 / 没授权这类问题重试也没用，但为了简单起见统一走 retry
            // WorkManager 会做指数退避，不会疯狂重试打爆电量
            Result.retry()
        }
    }
}