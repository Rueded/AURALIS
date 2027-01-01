package com.auralis.app

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.provider.MediaStore
import android.util.Log
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

/**
 * 封面的持久化存储（路径 MD5 作键，避免 hashCode 冲突串图）。全部放在 filesDir/covers：
 *   <key>_t.webp  256px 缩略图（列表用，所有歌曲都有）
 *   <key>.webp    联网抓到 / 用户手动选的高清图（≤1200px）——内嵌封面不再重复存盘，直接从文件里读
 * 以前统一放在 cacheDir，系统清理缓存就全没了，而且内嵌封面每次打开都会重新解码再压缩写盘。
 */
object CoverArtCache {
    private const val TAG = "CoverArtCache"
    private const val DIR = "covers"
    private const val LEGACY_DIR = "audio_meta_cache"
    const val THUMB_SIZE = 256
    private const val HI_MAX = 1200
    private const val NEGATIVE_TTL_MS = 7L * 24 * 3600 * 1000
    // 近期封面高清内存缓存：用于全屏滑动切歌预加载，消除相邻曲目滑入后再异步换图的二次闪烁
    private val hiResMemCache = LruCache<String, ImageBitmap>(18)
    private val _cacheTick = MutableStateFlow(0)
    val cacheTick: StateFlow<Int> = _cacheTick.asStateFlow()

    fun getHiResFromMemory(path: String): ImageBitmap? =
        if (path.isEmpty()) null else hiResMemCache.get(path)

    /** 供局域网串流等远程音轨直接注入内存高清封面，避免读本地 File 失败导致封面空白或错配。 */
    fun putHiResInMemory(path: String, bmp: ImageBitmap) {
        if (path.isEmpty()) return
        hiResMemCache.put(path, bmp)
        AudioCache.putCoverInMemory(path, bmp)
        _cacheTick.value++
    }

    /** 快速取磁盘缩略图（<2ms）并注入内存，避免切歌/滑动时短暂显示兜底渐变图。 */
    suspend fun loadFastPreview(context: Context, path: String): ImageBitmap? = withContext(Dispatchers.IO) {
        if (path.isEmpty()) return@withContext null
        hiResMemCache.get(path)?.let { return@withContext it }
        AudioCache.getFromMemory(path)?.bitmap?.let { return@withContext it }
        loadThumb(context, path)?.asImageBitmap()?.also { thumbImg ->
            AudioCache.putCoverInMemory(path, thumbImg)
            _cacheTick.value++
        }
    }

    fun pathToKey(path: String): String = md5Hex(path.toByteArray(Charsets.UTF_8))

    fun md5Hex(bytes: ByteArray): String {
        val md = MessageDigest.getInstance("MD5")
        return md.digest(bytes).joinToString("") { "%02x".format(it) }
    }

    private fun dir(context: Context): File =
        File(context.applicationContext.filesDir, DIR).also { if (!it.exists()) it.mkdirs() }

    private fun blobsDir(context: Context): File =
        File(dir(context), "blobs").also { if (!it.exists()) it.mkdirs() }

    private fun legacyDir(context: Context): File = File(context.applicationContext.cacheDir, LEGACY_DIR)

    private fun hiRefFile(context: Context, path: String) = File(dir(context), "${pathToKey(path)}.hi.ref")
    private fun thumbRefFile(context: Context, path: String) = File(dir(context), "${pathToKey(path)}.th.ref")
    private fun legacyHiFile(context: Context, path: String) = File(dir(context), "${pathToKey(path)}.webp")
    private fun legacyThumbFile(context: Context, path: String) = File(dir(context), "${pathToKey(path)}_t.webp")

    private fun resolveBlobFromRef(refFile: File, suffix: String, context: Context): File? {
        if (!refFile.exists()) return null
        val hash = try { refFile.readText().trim() } catch (_: Exception) { "" }
        if (hash.length != 32) return null
        return File(blobsDir(context), "$hash$suffix").takeIf { it.exists() }
    }

    private fun hasThumbOnDisk(context: Context, path: String): Boolean =
        resolveBlobFromRef(thumbRefFile(context, path), "_t.webp", context) != null ||
            legacyThumbFile(context, path).exists()

    private fun writeDeduplicatedBlob(
        context: Context,
        refFile: File,
        suffix: String,
        bitmap: Bitmap,
        quality: Int
    ) {
        val baos = java.io.ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.WEBP, quality, baos)
        val encoded = baos.toByteArray()
        if (encoded.isEmpty()) return
        val contentMd5 = md5Hex(encoded)
        val blobFile = File(blobsDir(context), "$contentMd5$suffix")
        if (!blobFile.exists()) {
            val tmp = File(blobsDir(context), "$contentMd5$suffix.tmp")
            tmp.writeBytes(encoded)
            if (!tmp.renameTo(blobFile)) {
                blobFile.writeBytes(encoded)
                tmp.delete()
            }
        }
        refFile.writeText(contentMd5)
    }

    // ── 解码辅助 ─────────────────────────────────────────────────────────────

    fun readEmbeddedPicture(path: String): ByteArray? {
        val physical = CueSheetParser.sourcePath(path)
        if (physical.startsWith("http://", true) || physical.startsWith("https://", true)) return null
        if (DsdParser.isDsdPath(physical)) {
            DsdParser.readEmbeddedCover(physical)?.let { return it }
        }
        val r = android.media.MediaMetadataRetriever()
        return try {
            r.setDataSource(physical)
            r.embeddedPicture
        } catch (e: Exception) {
            null
        } finally {
            try { r.release() } catch (_: Exception) {}
        }
    }

    private val FOLDER_COVER_NAMES = setOf(
        "cover.jpg", "cover.jpeg", "cover.png", "cover.webp",
        "folder.jpg", "folder.jpeg", "folder.png", "folder.webp",
        "front.jpg", "front.jpeg", "front.png", "front.webp",
        "album.jpg", "album.jpeg", "album.png", "artwork.jpg", "artwork.png"
    )

    /** 扫描音频同目录下的常见外置专辑封面（如 cover.jpg / folder.jpg / front.png）。 */
    fun findFolderCoverFile(audioPath: String): File? {
        return try {
            val physical = CueSheetParser.sourcePath(audioPath)
            val parent = File(physical).parentFile ?: return null
            if (!parent.isDirectory) return null
            parent.listFiles()?.firstOrNull { f ->
                f.isFile && f.name.lowercase() in FOLDER_COVER_NAMES && f.length() in 1024L..(25L * 1024 * 1024)
            }
        } catch (_: Exception) {
            null
        }
    }

    fun decodeFolderCover(audioPath: String, maxSide: Int): Bitmap? {
        val f = findFolderCoverFile(audioPath) ?: return null
        return try { decodeSampled(f.readBytes(), maxSide) } catch (_: Exception) { null }
    }

    /** 用户手动从相册/文件选择器替换自定义封面，落盘高清+缩略图并立刻刷新全局与列表缓存。 */
    suspend fun saveCustomCoverFromUri(context: Context, path: String, uri: android.net.Uri): Bitmap? = withContext(Dispatchers.IO) {
        if (path.isBlank()) return@withContext null
        try {
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return@withContext null
            val bmp = decodeSampled(bytes, HI_MAX) ?: return@withContext null
            saveBitmap(context, path, bmp)
            saveThumb(context, path, bmp)
            SongMetaStore.updateByPath(context, path) {
                it.coverState = COVER_LOCAL
                it.coverCheckedAt = System.currentTimeMillis()
                it.theme = null
            }
            val img = bmp.asImageBitmap()
            hiResMemCache.put(path, img)
            AudioCache.putCoverInMemory(path, img)
            _cacheTick.value++
            if (path == PlayerStateHolder.currentPath) {
                PlayerStateHolder.updateFromBitmap(bmp, path, force = true)
            }
            bmp
        } catch (e: Exception) {
            Log.w(TAG, "自定义封面保存失败: ${e.message}")
            null
        }
    }

    /** 按长边不超过 [maxSide] 解码（内嵌封面经常是 3000px 的大图，没必要整张解出来）。 */
    fun decodeSampled(bytes: ByteArray, maxSide: Int): Bitmap? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            var sample = 1
            val side = maxOf(bounds.outWidth, bounds.outHeight)
            while (side / (sample * 2) >= maxSide) sample *= 2
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            })
        } catch (e: Throwable) { null }
    }

    // ── 缩略图 ───────────────────────────────────────────────────────────────

    /** 生成并保存 256px 缩略图，返回缩略图（RGB_565，省内存），按内容 MD5 去重落盘。 */
    fun saveThumb(context: Context, path: String, source: Bitmap): Bitmap {
        val side = maxOf(source.width, source.height)
        val scaled = if (side <= THUMB_SIZE) source else {
            val ratio = THUMB_SIZE.toFloat() / side
            Bitmap.createScaledBitmap(source, (source.width * ratio).toInt().coerceAtLeast(1), (source.height * ratio).toInt().coerceAtLeast(1), true)
        }
        try {
            writeDeduplicatedBlob(context, thumbRefFile(context, path), "_t.webp", scaled, 82)
        } catch (e: Exception) {
            Log.w(TAG, "保存缩略图失败: ${e.message}")
        }
        return scaled
    }

    fun loadThumb(context: Context, path: String): Bitmap? {
        val f = resolveBlobFromRef(thumbRefFile(context, path), "_t.webp", context)
            ?: legacyThumbFile(context, path).takeIf { it.exists() }
            ?: return null
        return try {
            BitmapFactory.decodeFile(f.absolutePath, BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565 })
        } catch (e: Throwable) { null }
    }

    // ── 联网 / 手动选择的高清图 ──────────────────────────────────────────────

    fun loadBitmapFromDisk(context: Context, path: String): Bitmap? {
        val deduped = resolveBlobFromRef(hiRefFile(context, path), ".webp", context)
        if (deduped != null) return try { BitmapFactory.decodeFile(deduped.absolutePath) } catch (e: Throwable) { null }
        val f = legacyHiFile(context, path)
        if (f.exists()) return try { BitmapFactory.decodeFile(f.absolutePath) } catch (e: Throwable) { null }
        // 迁移：旧版放在 cacheDir 里。只有"够大"的才当作高清图搬过来（旧版会把列表缩略图也存在同一个文件名里）
        val legacy = File(legacyDir(context), "${pathToKey(path)}.webp")
        if (!legacy.exists()) return null
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(legacy.absolutePath, bounds)
            if (maxOf(bounds.outWidth, bounds.outHeight) >= 500) {
                val bytes = legacy.readBytes()
                val contentMd5 = md5Hex(bytes)
                val blob = File(blobsDir(context), "$contentMd5.webp")
                if (!blob.exists()) blob.writeBytes(bytes)
                hiRefFile(context, path).writeText(contentMd5)
                BitmapFactory.decodeFile(blob.absolutePath)
            } else null
        } catch (e: Throwable) { null }
    }

    fun saveBitmap(context: Context, path: String, bitmap: Bitmap) {
        try {
            val side = maxOf(bitmap.width, bitmap.height)
            val out = if (side <= HI_MAX) bitmap else {
                val ratio = HI_MAX.toFloat() / side
                Bitmap.createScaledBitmap(bitmap, (bitmap.width * ratio).toInt(), (bitmap.height * ratio).toInt(), true)
            }
            writeDeduplicatedBlob(context, hiRefFile(context, path), ".webp", out, 90)
        } catch (e: Exception) {
            Log.e(TAG, "保存封面失败: ${e.message}")
        }
    }

    /** 最近查过确实没有封面：联网抓取方可以直接跳过。 */
    fun recentlyMissed(context: Context, path: String): Boolean {
        val m = SongMetaStore.peek(context, path) ?: return false
        return m.coverState == COVER_NONE && System.currentTimeMillis() - m.coverCheckedAt < NEGATIVE_TTL_MS
    }

    fun markMissing(context: Context, path: String) {
        try { SongMetaStore.updateByPath(context, path) { it.coverState = COVER_NONE; it.coverCheckedAt = System.currentTimeMillis() } } catch (_: Exception) {}
    }

    /** 删除指定歌曲的全部封面引用（缩略图、高清图、旧缓存、封面状态、主题色），共享 blob 保留给同专辑其他曲目。 */
    fun invalidate(context: Context, path: String) {
        AudioCache.removeFromMemory(path)
        hiResMemCache.remove(path)
        hiRefFile(context, path).delete()
        thumbRefFile(context, path).delete()
        legacyHiFile(context, path).delete()
        legacyThumbFile(context, path).delete()
        File(legacyDir(context), "${pathToKey(path)}.webp").delete()
        File(legacyDir(context), "${pathToKey(path)}.txt").delete()
        try {
            SongMetaStore.updateByPath(context, path) {
                it.coverState = COVER_UNKNOWN; it.coverCheckedAt = 0L; it.theme = null
            }
        } catch (_: Exception) {}
    }

    fun invalidateAll(context: Context) {
        AudioCache.clearMemory()
        hiResMemCache.evictAll()
        dir(context).deleteRecursively()
        dir(context).mkdirs()
        legacyDir(context).deleteRecursively()
    }

    /** 仅从本地预加载邻近曲目高清封面到内存，不触发联网与全局主题刷新。 */
    suspend fun preloadLocal(context: Context, path: String) = withContext(Dispatchers.IO) {
        if (path.isEmpty() || hiResMemCache.get(path) != null) return@withContext
        // 先快速预热磁盘缩略图，保证即便用户立刻手滑也有真实封面可用
        if (AudioCache.getFromMemory(path)?.bitmap == null) {
            loadThumb(context, path)?.asImageBitmap()?.let {
                AudioCache.putCoverInMemory(path, it)
                _cacheTick.value++
            }
        }
        val bmp = readEmbeddedPicture(path)?.let { decodeSampled(it, 1080) }
            ?: loadBitmapFromDisk(context, path)
            ?: decodeFolderCover(path, 1080)
            ?: loadAlbumArtFromMediaStore(context, path)
        bmp?.asImageBitmap()?.let { img ->
            hiResMemCache.put(path, img)
            AudioCache.putCoverInMemory(path, img)
            _cacheTick.value++
        }
    }

    /**
     * 全屏 / 切歌时加载高清封面：内存高清缓存 → 内嵌 → 之前联网存下的高清图 → 联网（带 7 天负缓存）→ 系统媒体库。
     * 仅在 path 仍为当前播放时更新全局主题。
     */
    suspend fun loadCover(
        context: Context,
        path: String,
        title: String,
        artist: String,
        forceNetwork: Boolean = false,
        updateGlobalTheme: Boolean = true
    ): ImageBitmap? = withContext(Dispatchers.IO) {
        if (path.isEmpty()) return@withContext null

        val requestPath = path
        if (!forceNetwork) {
            hiResMemCache.get(path)?.let { cached ->
                AudioCache.putCoverInMemory(path, cached)
                if (updateGlobalTheme && requestPath == PlayerStateHolder.currentPath) {
                    PlayerStateHolder.updateFromBitmap(cached.asAndroidBitmap(), requestPath, force = false)
                }
                return@withContext cached
            }
        }
        // AURALIS Connect 局域网接力串流：优先从发送端直取真实封面，绝不跳过或拿旧歌封面顶替
        if (path.startsWith("http://") || path.startsWith("https://")) {
            val remoteCoverUrl = AuralisRemoteStreamRegistry.get(path)?.coverUrl.orEmpty()
            if (remoteCoverUrl.isNotBlank()) {
                val remoteBmp = AuralisRemoteClient.fetchCoverBitmapByUrl(context, remoteCoverUrl)
                if (remoteBmp != null) {
                    val img = remoteBmp.asImageBitmap()
                    putHiResInMemory(path, img)
                    if (updateGlobalTheme && requestPath == PlayerStateHolder.currentPath) {
                        PlayerStateHolder.updateFromBitmap(remoteBmp, requestPath, force = true)
                    }
                    return@withContext img
                }
            }
        }
        var bitmap: Bitmap? = null
        var fromNetwork = false

        if (!forceNetwork) {
            readEmbeddedPicture(path)?.let { bitmap = decodeSampled(it, 2048) }
            if (bitmap == null) bitmap = loadBitmapFromDisk(context, path)
            if (bitmap == null) bitmap = decodeFolderCover(path, 2048)
        }

        if (bitmap == null || forceNetwork) {
            val meta = SongMetaStore.peek(context, path)
            val recentlyMissed = !forceNetwork && meta?.coverState == COVER_NONE &&
                    System.currentTimeMillis() - meta.coverCheckedAt < NEGATIVE_TTL_MS
            if (!recentlyMissed) {
                bitmap = CoverFetcher.fetchHighResCover(context, title, artist)
                fromNetwork = bitmap != null
            }
            if (bitmap == null && !forceNetwork) bitmap = loadAlbumArtFromMediaStore(context, path)
            if (bitmap == null && !recentlyMissed && !forceNetwork) {
                try { SongMetaStore.updateByPath(context, path) { it.coverState = COVER_NONE; it.coverCheckedAt = System.currentTimeMillis() } } catch (_: Exception) {}
            }
        }

        bitmap?.let { bmp ->
            // 只有联网拿到的高清图才落盘；内嵌封面本来就在音频文件里，不重复存
            if (fromNetwork) saveBitmap(context, path, bmp)
            if (!hasThumbOnDisk(context, path) || fromNetwork) saveThumb(context, path, bmp)
            try {
                SongMetaStore.updateByPath(context, path) {
                    it.coverState = if (fromNetwork) COVER_NETWORK else COVER_LOCAL
                    it.coverCheckedAt = System.currentTimeMillis()
                }
            } catch (_: Exception) {}
            val image = bmp.asImageBitmap()
            hiResMemCache.put(path, image)
            AudioCache.putCoverInMemory(path, image)
            if (updateGlobalTheme && requestPath == PlayerStateHolder.currentPath) {
                PlayerStateHolder.updateFromBitmap(bmp, requestPath, force = fromNetwork || forceNetwork)
            }
            return@withContext image
        }
        // 没有任何封面：用兜底渐变封面的颜色驱动主题色，背景才会随切歌变化
        if (updateGlobalTheme && requestPath == PlayerStateHolder.currentPath) {
            PlayerStateHolder.applyFallbackColors(requestPath, generateElegantColors(requestPath))
        }
        null
    }

    /** 取"任何一张能拿到的本地封面"：内嵌 → 联网存下的高清图 → 缩略图 → 系统媒体库。历史页 / 分享等不关心封面来源的地方用。 */
    suspend fun loadAnyLocal(context: Context, path: String): Bitmap? = withContext(Dispatchers.IO) {
        readEmbeddedPicture(path)?.let { decodeSampled(it, 1024) }
            ?: loadBitmapFromDisk(context, path)
            ?: loadThumb(context, path)
            ?: loadAlbumArtFromMediaStore(context, path)
    }

    suspend fun loadAlbumArtFromMediaStore(context: Context, path: String): Bitmap? {
        return try {
            val song = AppDatabase.getDatabase(context).songDao().getSongByPath(path) ?: return null
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val uri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, song.id)
                context.contentResolver.loadThumbnail(uri, android.util.Size(400, 400), null)
            } else {
                val artUri = android.net.Uri.parse("content://media/external/audio/albumart/${song.albumId}")
                context.contentResolver.openInputStream(artUri)?.use { stream ->
                    BitmapFactory.decodeStream(stream)
                }
            }
        } catch (e: Exception) {
            null
        }
    }
}
