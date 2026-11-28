package com.auralis.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/**
 * 提取出的专辑调色盘：包含主色、辅助色、背景装饰色。
 */
data class AlbumPalette(
    val primary: Color,
    val secondary: Color,
    val background: Color,
    val accent: Color,
    /** 第三种颜色（取自封面里第三个互相错开的色相）。 */
    val tertiary: Color = accent,
    /** 8 色色板：主 / 辅 / 第三 / 高光 / 中调 / 深调 / 背景 / 辅色深调，光晕、律动条等装饰用。 */
    val swatches: List<Color> = emptyList(),
    /** 黑白 / 灰调封面：此时颜色是轻微染色的中性色，不要当成强调色使用。 */
    val isMonochrome: Boolean = false
) {
    /** 打包成 Int 列表以便存盘：[主, 辅, 背景, 高光, 第三, 是否灰调, 色板...] */
    fun pack(): List<Int> = buildList {
        add(primary.toArgb()); add(secondary.toArgb()); add(background.toArgb()); add(accent.toArgb())
        add(tertiary.toArgb()); add(if (isMonochrome) 1 else 0)
        swatches.forEach { add(it.toArgb()) }
    }

    companion object {
        fun unpack(list: List<Int>?): AlbumPalette? {
            if (list == null || list.size < 6) return null
            return AlbumPalette(
                primary = Color(list[0]), secondary = Color(list[1]), background = Color(list[2]), accent = Color(list[3]),
                tertiary = Color(list[4]), isMonochrome = list[5] == 1,
                swatches = list.drop(6).map { Color(it) }
            )
        }
    }
}

/**
 * 单一状态源：当前正在播放的封面 Bitmap + 提取出的主色调色盘。
 */
object PlayerStateHolder {

    private val _coverBitmap = MutableStateFlow<ImageBitmap?>(null)
    val coverBitmap: StateFlow<ImageBitmap?> = _coverBitmap.asStateFlow()

    private val _dominantColor = MutableStateFlow<Color?>(null)
    val dominantColor: StateFlow<Color?> = _dominantColor.asStateFlow()

    private val _albumPalette = MutableStateFlow<AlbumPalette?>(null)
    val albumPalette: StateFlow<AlbumPalette?> = _albumPalette.asStateFlow()

    private val _currentPath = MutableStateFlow("")
    val currentPathState: StateFlow<String> = _currentPath.asStateFlow()

    private val _openPlayerRequest = MutableStateFlow(false)
    val openPlayerRequest: StateFlow<Boolean> = _openPlayerRequest.asStateFlow()

    private val _pendingOpenUri = MutableStateFlow<Uri?>(null)
    val pendingOpenUri: StateFlow<Uri?> = _pendingOpenUri.asStateFlow()

    fun requestOpenUri(uri: Uri?) {
        if (uri != null) _pendingOpenUri.value = uri
    }

    fun consumeOpenUri() {
        _pendingOpenUri.value = null
    }

    // 悬浮歌词 overlay 用：全局共享一份当前歌曲的歌词行，
    // 这样不用打开全屏播放器也能在小窗里跟着走词。
    private val _lrcLines = MutableStateFlow<List<LrcLine>>(emptyList())
    val lrcLines: StateFlow<List<LrcLine>> = _lrcLines.asStateFlow()

    private val _lrcLoadedForPath = MutableStateFlow("")
    val lrcLoadedForPath: StateFlow<String> = _lrcLoadedForPath.asStateFlow()

    /** 歌词解析完成后调用（全屏播放器和悬浮 overlay 都可以调这个，谁先加载到就先用谁的）。 */
    fun updateLyrics(audioPath: String, lines: List<LrcLine>) {
        _lrcLoadedForPath.value = audioPath
        _lrcLines.value = lines
    }

    fun clearLyrics() {
        _lrcLoadedForPath.value = ""
        _lrcLines.value = emptyList()
    }

    // 悬浮歌词开关：用 StateFlow 而不是各处各自读一份 SharedPreferences，
    // 这样设置页里一切换，迷你播放条马上就能感知到，不用等 App 重启或界面重新创建。
    private val _lyricsOverlayEnabled = MutableStateFlow(true)
    val lyricsOverlayEnabled: StateFlow<Boolean> = _lyricsOverlayEnabled.asStateFlow()

    fun setLyricsOverlayEnabled(enabled: Boolean) {
        _lyricsOverlayEnabled.value = enabled
    }

    fun requestOpenPlayer() {
        _openPlayerRequest.value = true
    }

    fun consumeOpenPlayerRequest() {
        _openPlayerRequest.value = false
    }

    @Volatile
    private var loadGeneration = 0

    val currentPath: String get() = _currentPath.value

    private fun setCurrentPath(path: String) {
        _currentPath.value = path
    }

    suspend fun updateFromArtworkBytes(bytes: ByteArray?, audioPath: String) = withContext(Dispatchers.IO) {
        setCurrentPath(audioPath)
        if (bytes == null) {
            // ExoPlayer 无内嵌图时不要 clear，保留磁盘/网络封面与主题色
            return@withContext
        }
        try {
            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return@withContext
            applyBitmap(bmp, audioPath, false)
        } catch (e: Exception) {
            android.util.Log.e("PlayerStateHolder", "updateFromArtworkBytes 失败", e)
        }
    }

    /**
     * @param force 封面真的换了（联网抓到新封面 / 用户手动换封面）才传 true，重新取色并覆盖存好的主题色；
     *              其余情况（只是换一张分辨率不同的同一封面）直接沿用存好的颜色——这样列表里和全屏里永远是同一组颜色。
     */
    suspend fun updateFromBitmap(bitmap: Bitmap, audioPath: String, force: Boolean = false) = withContext(Dispatchers.IO) {
        setCurrentPath(audioPath)
        applyBitmap(bitmap, audioPath, force)
    }

    fun clear() {
        loadGeneration++
        setCurrentPath("")
        _coverBitmap.value = null
        _dominantColor.value = null
        _albumPalette.value = null
    }

    /**
     * 切歌时调用：更新路径、清掉旧封面。
     * 颜色**不再**先清成 null 再跳变：有存好的主题色就立刻换成它；没有就先保持上一首的颜色，
     * 等新封面算出来后由界面做渐变，所以切歌时不会再出现"先掉到默认色、再跳到新颜色"。
     */
    fun onTrackChanged(audioPath: String) {
        loadGeneration++
        setCurrentPath(audioPath)
        _coverBitmap.value = null
        clearLyrics()
        val stored = try {
            AuralisApp.appContext?.let { ctx -> AlbumPalette.unpack(SongMetaStore.peek(ctx, audioPath)?.theme) }
        } catch (_: Exception) { null }
        if (stored != null) publishPalette(stored)
    }

    /** 没有任何封面时：用兜底渐变封面的颜色生成主题色（有存好的就沿用），切歌时背景照样跟着变。 */
    suspend fun applyFallbackColors(audioPath: String, colors: List<Color>) = withContext(Dispatchers.Default) {
        if (audioPath != _currentPath.value) return@withContext
        val ctx = AuralisApp.appContext
        val stored = try { ctx?.let { AlbumPalette.unpack(SongMetaStore.peek(it, audioPath)?.theme) } } catch (_: Exception) { null }
        val palette = stored ?: CoverColorExtractor.fromColors(colors).also { fresh ->
            if (ctx != null) try { SongMetaStore.updateByPath(ctx, audioPath) { it.theme = fresh.pack() } } catch (_: Exception) {}
        }
        withContext(Dispatchers.Main) {
            if (audioPath == _currentPath.value) publishPalette(palette)
        }
    }

    private fun publishPalette(p: AlbumPalette) {
        // 存好的主题色在切歌时已经发布过一次，封面解码完成后会再发一次相同的——相同就不重复触发整个界面的更新
        if (_albumPalette.value == p && _dominantColor.value == p.primary) return
        _dominantColor.value = p.primary
        _albumPalette.value = p
        ThemeManager.updateFromPalette(p)
    }

    private suspend fun applyBitmap(bitmap: Bitmap, audioPath: String, force: Boolean) {
        val gen = loadGeneration
        if (audioPath != _currentPath.value) return

        val ctx = AuralisApp.appContext
        val stored = if (!force && ctx != null) {
            try { AlbumPalette.unpack(SongMetaStore.peek(ctx, audioPath)?.theme) } catch (_: Exception) { null }
        } else null

        val palette = stored ?: CoverColorExtractor.extract(bitmap, audioPath.hashCode()).also { fresh ->
            if (ctx != null) try { SongMetaStore.updateByPath(ctx, audioPath) { it.theme = fresh.pack() } } catch (_: Exception) {}
        }

        withContext(Dispatchers.Main) {
            if (gen == loadGeneration && audioPath == _currentPath.value) {
                // 提取用的是缩小图，显示回传给 UI 的仍然是原始 bitmap
                _coverBitmap.value = bitmap.asImageBitmap()
                publishPalette(palette)
            }
        }
    }
}
