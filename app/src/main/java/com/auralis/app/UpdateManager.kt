package com.auralis.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.annotation.StringRes
import androidx.core.content.FileProvider
import com.google.gson.JsonParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * 应用内检查更新（数据源：GitHub Releases，不需要 Firebase）。
 *
 * 流程：
 *  1. GET https://api.github.com/repos/<owner>/<repo>/releases/latest
 *  2. 用 tag（如 v13.5）和当前 BuildConfig.VERSION_NAME 比大小
 *  3. 有新版本 → 下载 Release 里的 APK（优先已签名的 release 包），并用 GitHub 自带的 asset digest 校验
 *  4. 通过 FileProvider 把 APK 交给系统安装器（系统会弹出「更新」确认界面，这一步 Android 不允许绕过）
 *
 * 注意：新 APK 必须用和现在这个版本相同的 keystore 签名，并且 versionCode 要比当前大，否则系统装不上。
 */
object UpdateManager {

    /** 改成你自己的仓库即可 */
    private const val REPO = "Rueded/AURALIS"
    private const val LATEST_API = "https://api.github.com/repos/$REPO/releases/latest"

    private const val PREFS = "MusicSyncPrefs"
    private const val KEY_LAST_CHECK = "update_last_check_ms"
    private const val KEY_SKIPPED = "update_skipped_version"
    private const val AUTO_CHECK_INTERVAL_MS = 12L * 60 * 60 * 1000

    data class UpdateInfo(
        val tag: String,
        val versionName: String,
        val notes: String,
        val apkUrl: String,
        val apkName: String,
        val apkSize: Long,
        val sha256: String?,
        val pageUrl: String
    )

    sealed interface State {
        data object Idle : State
        data object Checking : State
        data class Available(val info: UpdateInfo) : State
        data class Downloading(val info: UpdateInfo, val downloaded: Long, val total: Long) : State
        data class Ready(val info: UpdateInfo, val file: File) : State
    }

    /** 给界面弹 Toast 用的一次性消息（字符串资源 + 参数，由界面用当前语言的 Context 去解析） */
    data class UiMessage(@StringRes val res: Int, val args: List<Any> = emptyList())

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state.asStateFlow()

    private val _dialogVisible = MutableStateFlow(false)
    val dialogVisible: StateFlow<Boolean> = _dialogVisible.asStateFlow()

    private val _messages = MutableSharedFlow<UiMessage>(extraBufferCapacity = 4, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val messages: SharedFlow<UiMessage> = _messages.asSharedFlow()

    private val http: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    fun dismissDialog() { _dialogVisible.value = false }

    fun skipThisVersion(context: Context) {
        val s = _state.value
        if (s is State.Available) {
            prefs(context).edit().putString(KEY_SKIPPED, s.info.versionName).apply()
        }
        _dialogVisible.value = false
    }

    // ───────────────────────── 检查 ─────────────────────────

    /** 启动时自动检查：12 小时内最多一次，失败时静默，用户点过「跳过此版本」就不再弹窗。 */
    fun autoCheckIfDue(context: Context) {
        val app = context.applicationContext
        val last = prefs(app).getLong(KEY_LAST_CHECK, 0L)
        if (System.currentTimeMillis() - last < AUTO_CHECK_INTERVAL_MS) return
        checkNow(app, manual = false)
    }

    /** 设置页「检查更新」按钮：无视时间间隔和「跳过」，并且结果会用 Toast 反馈。 */
    fun checkNow(context: Context, manual: Boolean) {
        val app = context.applicationContext
        when (val s = _state.value) {
            is State.Checking -> return
            is State.Downloading -> {
                if (manual) _dialogVisible.value = true
                return
            }
            is State.Ready -> {
                if (s.file.exists()) {
                    if (manual) _dialogVisible.value = true
                    return
                }
                _state.value = State.Idle
            }
            is State.Available -> {
                // 手动检查时允许重新拉取最新版本，避免停留于旧缓存的 Available 状态
                if (!manual) return
            }
            State.Idle -> Unit
        }
        _state.value = State.Checking
        job = scope.launch {
            try {
                val info = withContext(Dispatchers.IO) { fetchLatest() }
                prefs(app).edit().putLong(KEY_LAST_CHECK, System.currentTimeMillis()).apply()
                if (info == null || !isNewer(info.versionName, BuildConfig.VERSION_NAME)) {
                    _state.value = State.Idle
                    if (manual) _messages.tryEmit(UiMessage(R.string.update_up_to_date))
                } else {
                    _state.value = State.Available(info)
                    val skipped = prefs(app).getString(KEY_SKIPPED, null) == info.versionName
                    if (manual || !skipped) _dialogVisible.value = true
                }
            } catch (e: CancellationException) {
                _state.value = State.Idle
                throw e
            } catch (e: NoApkException) {
                _state.value = State.Idle
                if (manual) _messages.tryEmit(UiMessage(R.string.update_no_apk))
            } catch (e: Exception) {
                _state.value = State.Idle
                if (manual) _messages.tryEmit(UiMessage(R.string.update_check_failed))
            }
        }
    }

    private class NoApkException : Exception()

    private fun fetchLatest(): UpdateInfo? {
        val req = Request.Builder()
            .url(LATEST_API)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "Auralis-Android/${BuildConfig.VERSION_NAME}")
            .build()
        http.newCall(req).execute().use { resp ->
            // 仓库还没发过 Release 时 GitHub 返回 404，当作「没有更新」
            if (resp.code == 404) return null
            if (!resp.isSuccessful) error("HTTP ${resp.code}")
            val root = JsonParser.parseString(resp.body?.string().orEmpty()).asJsonObject
            val tag = root.get("tag_name")?.asString ?: return null
            val assets = root.getAsJsonArray("assets") ?: return null

            data class Asset(val name: String, val url: String, val size: Long)
            val all = assets.map { it.asJsonObject }.mapNotNull { o ->
                val name = o.get("name")?.asString ?: return@mapNotNull null
                val url = o.get("browser_download_url")?.asString ?: return@mapNotNull null
                Asset(name, url, o.get("size")?.asLong ?: 0L)
            }
            val apks = all.filter { it.name.endsWith(".apk", ignoreCase = true) }

            // 选包：debug 版 app 找 debug 包，正式版找已签名的 release 包（unsigned 的装不上）
            val pick = if (BuildConfig.DEBUG) {
                apks.firstOrNull { it.name.contains("debug", true) }
            } else {
                apks.firstOrNull { it.name.contains("release", true) && !it.name.contains("unsigned", true) }
                    ?: apks.firstOrNull { !it.name.contains("debug", true) && !it.name.contains("unsigned", true) }
            } ?: throw NoApkException()

            // GitHub 会自动给每个 Release 附件算好 SHA-256，API 里的 digest 字段形如 "sha256:abcd..."，不用再单独传校验文件
            val sha: String? = assets.map { it.asJsonObject }
                .firstOrNull { it.get("name")?.asString == pick.name }
                ?.get("digest")?.takeIf { !it.isJsonNull }?.asString
                ?.removePrefix("sha256:")?.lowercase()

            return UpdateInfo(
                tag = tag,
                versionName = tag.trim().removePrefix("v").removePrefix("V"),
                notes = cleanReleaseNotes(root.get("body")?.takeIf { !it.isJsonNull }?.asString.orEmpty()),
                apkUrl = pick.url,
                apkName = pick.name,
                apkSize = pick.size,
                sha256 = sha,
                pageUrl = root.get("html_url")?.asString.orEmpty()
            )
        }
    }

    /** 把 GitHub Release 的 Markdown 整理成弹窗里整洁可读的纯文本摘要。 */
    private fun cleanReleaseNotes(raw: String): String {
        if (raw.isBlank()) return ""
        val lines = raw.lines().mapNotNull { line ->
            val t = line.trim()
            when {
                t.isEmpty() -> ""
                t == "---" || t == "***" || t.startsWith("|---") || t.startsWith("|:---") -> null
                t.startsWith("|") -> {
                    val cells = t.trim('|').split('|').map { it.trim() }.filter { it.isNotEmpty() }
                    if (cells.isEmpty()) null else cells.joinToString(" · ")
                }
                else -> t
                    .replace(Regex("^#{1,6}\\s+"), "")
                    .replace(Regex("^>\\s*(\\[!\\w+]\\s*)?"), "")
                    .replace(Regex("\\*\\*(.+?)\\*\\*"), "$1")
                    .replace(Regex("`([^`]+)`"), "$1")
                    .replace(Regex("\\[([^]]+)]\\([^)]+\\)"), "$1")
            }
        }
        return lines.joinToString("\n")
            .replace(Regex("\n{3,}"), "\n\n")
            .trim()
            .take(2500)
    }

    /** 按数字段逐段比较：13.10 > 13.9，13.4.1 > 13.4；后面的 -beta 之类后缀会被忽略。 */
    internal fun isNewer(remote: String, local: String): Boolean {
        fun parse(v: String): List<Int> =
            v.trim().removePrefix("v").removePrefix("V")
                .split('.', '-', '+', ' ')
                .takeWhile { it.isNotEmpty() && it.all(Char::isDigit) }
                .map { it.toIntOrNull() ?: 0 }
        val r = parse(remote)
        val l = parse(local)
        if (r.isEmpty()) return false
        for (i in 0 until maxOf(r.size, l.size)) {
            val a = r.getOrElse(i) { 0 }
            val b = l.getOrElse(i) { 0 }
            if (a != b) return a > b
        }
        return false
    }

    // ───────────────────────── 下载 ─────────────────────────

    fun startDownload(context: Context) {
        val app = context.applicationContext
        val s = _state.value as? State.Available ?: return
        val info = s.info
        _state.value = State.Downloading(info, 0L, info.apkSize)
        job = scope.launch {
            try {
                val file = withContext(Dispatchers.IO) { download(app, info) }
                _state.value = State.Ready(info, file)
                _messages.tryEmit(UiMessage(R.string.update_ready))
            } catch (e: CancellationException) {
                _state.value = State.Available(info)
                throw e
            } catch (e: Exception) {
                _state.value = State.Available(info)
                val msg = if (e is UpdateError) UiMessage(e.res) else UiMessage(R.string.update_download_failed, listOf(e.message ?: e.javaClass.simpleName))
                _messages.tryEmit(msg)
            }
        }
    }

    fun cancelDownload() {
        job?.cancel()
    }

    private class UpdateError(@StringRes val res: Int) : Exception()

    private suspend fun download(context: Context, info: UpdateInfo): File {
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() } // 清掉旧安装包
        val part = File(dir, info.apkName + ".part")
        val target = File(dir, info.apkName)

        val client = http.newBuilder().readTimeout(60, TimeUnit.SECONDS).build()
        val req = Request.Builder().url(info.apkUrl).header("User-Agent", "Auralis-Android/${BuildConfig.VERSION_NAME}").build()
        val digest = MessageDigest.getInstance("SHA-256")
        try {
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("HTTP ${resp.code}")
                val body = resp.body ?: error("empty body")
                val total = body.contentLength().takeIf { it > 0 } ?: info.apkSize
                var downloaded = 0L
                var lastEmit = 0L
                body.byteStream().use { input ->
                    part.outputStream().use { out ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            digest.update(buf, 0, n)
                            downloaded += n
                            // 限频刷新进度，避免界面疯狂重组
                            val now = System.currentTimeMillis()
                            if (now - lastEmit > 120) {
                                lastEmit = now
                                _state.value = State.Downloading(info, downloaded, total)
                            }
                            currentCoroutineContext().ensureActive()
                        }
                    }
                }
            }
        } catch (t: Throwable) {
            part.delete()
            throw t
        }

        val expected = info.sha256
        if (expected != null) {
            val actual = digest.digest().joinToString("") { "%02x".format(it) }
            if (!actual.equals(expected, ignoreCase = true)) {
                part.delete()
                throw UpdateError(R.string.update_hash_mismatch)
            }
        }

        // 再检查一遍：确实是本 app 的包，并且 versionCode 比当前大
        @Suppress("DEPRECATION")
        val archive = context.packageManager.getPackageArchiveInfo(part.absolutePath, 0)
        if (archive == null) { part.delete(); throw UpdateError(R.string.update_bad_package) }
        if (archive.packageName != context.packageName) { part.delete(); throw UpdateError(R.string.update_wrong_package) }
        @Suppress("DEPRECATION")
        val newCode = archive.longVersionCode
        if (newCode <= BuildConfig.VERSION_CODE) { part.delete(); throw UpdateError(R.string.update_not_newer) }

        if (!part.renameTo(target)) { part.delete(); throw UpdateError(R.string.update_bad_package) }
        return target
    }

    // ───────────────────────── 安装 ─────────────────────────

    /** @return true 表示已拉起系统安装界面；false 表示还没有「安装未知应用」权限或文件已失效。 */
    fun install(context: Context, file: File): Boolean {
        if (!file.exists()) {
            _state.value = State.Idle
            _messages.tryEmit(UiMessage(R.string.update_bad_package))
            return false
        }
        if (!context.packageManager.canRequestPackageInstalls()) {
            context.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            _messages.tryEmit(UiMessage(R.string.update_need_permission))
            return false
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        context.startActivity(
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        return true
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
