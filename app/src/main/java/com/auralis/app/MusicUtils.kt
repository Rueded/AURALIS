package com.auralis.app

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.first
import java.io.File

object MusicUtils {

    fun hasAllFilesAccess(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.R || Environment.isExternalStorageManager()

    // 【终极进化完全体】：同步引擎 + 幽灵清道夫 + 自动元数据纠正
    suspend fun syncLocalMusicToDatabase(
        context: Context,
        songDao: SongDao,
        allowedFolders: Set<String> = emptySet()
    ) {
        withContext(Dispatchers.IO) {
            val songList = mutableListOf<Song>()
            val uri = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI

            val projection = arrayOf(
                MediaStore.Audio.Media._ID,
                MediaStore.Audio.Media.TITLE,
                MediaStore.Audio.Media.ARTIST,
                MediaStore.Audio.Media.DATA,
                MediaStore.Audio.Media.DURATION,
                MediaStore.Audio.Media.SIZE,
                MediaStore.Audio.Media.DATE_MODIFIED,
                MediaStore.Audio.Media.ALBUM_ID,
                MediaStore.Audio.Media.ALBUM
            )

            var selection = "${MediaStore.Audio.Media.IS_MUSIC} != 0"
            var selectionArgs: Array<String>? = null

            if (allowedFolders.isNotEmpty()) {
                val folderConditions = allowedFolders.joinToString(" OR ") { "${MediaStore.Audio.Media.DATA} LIKE ?" }
                selection += " AND ($folderConditions)"
                selectionArgs = allowedFolders.map { "%/$it/%" }.toTypedArray()
            }

            val sortOrder = "${MediaStore.Audio.Media.TITLE} ASC"

            context.contentResolver.query(uri, projection, selection, selectionArgs, sortOrder)?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                val titleCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
                val artistCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
                val dataCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATA)
                val durationCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
                val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.SIZE)
                val dateCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_MODIFIED)
                val albumIdCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM_ID)
                val albumCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)

                while (cursor.moveToNext()) {
                    val data = cursor.getString(dataCol) ?: continue
                    val file = File(data)

                    // 1. 如果文件物理上都不存在，直接跳过（后面会有大扫除清理数据库）
                    if (!file.exists()) continue

                    // 2. 先拿系统提供的数据（可能残缺）
                    val id = cursor.getLong(idCol)
                    var title = cursor.getString(titleCol) ?: context.getString(R.string.unknown_title)
                    var artist = cursor.getString(artistCol) ?: context.getString(R.string.unknown_artist)
                    var album = cursor.getString(albumCol) ?: context.getString(R.string.unknown_album)
                    var duration = cursor.getLong(durationCol)
                    var size = cursor.getLong(sizeCol)
                    val dateModified = cursor.getLong(dateCol)
                    val albumId = cursor.getLong(albumIdCol)

                    // 3. 【核心修正】：如果系统给的数据不靠谱，App 自己搜身
                    // 始终用物理文件大小，MediaStore 的值不可靠
                    size = file.length().takeIf { it > 0L } ?: size

                    val existingSong = songDao.getSongByPath(data)
                    // 只有当是新歌，或者文件被改动过，才走耗时的 jaudiotagger 解析
                    // 修复：dateModified 为 0 时（MediaStore 延迟）也强制重扫，确保 size 正确
                    if (existingSong == null || existingSong.dateModified < dateModified || existingSong.size <= 0L) {

                        var gain = 0f
                        var bits = 0
                        var sampleRate = 0

                        if (DsdParser.isDsdPath(data)) {
                            val dsd = DsdParser.parseHeader(data)
                            if (dsd != null) {
                                bits = 1
                                sampleRate = dsd.sampleRate
                                if (duration <= 0L) duration = dsd.durationMs
                            }
                            val tags = DsdParser.readTags(data)
                            if (tags != null) {
                                if (!tags.title.isNullOrBlank()) title = tags.title
                                if (!tags.artist.isNullOrBlank()) artist = tags.artist
                                if (!tags.album.isNullOrBlank()) album = tags.album
                            }
                        } else {
                            val parsed = readAudioMetadataWithJaudioTagger(
                                context = context,
                                file = file,
                                initialTitle = title,
                                initialArtist = artist,
                                initialAlbum = album,
                                initialDuration = duration
                            )
                            title = parsed.title
                            artist = parsed.artist
                            album = parsed.album
                            duration = parsed.duration
                            bits = parsed.bitDepth
                            sampleRate = parsed.sampleRate
                            gain = parsed.replayGain
                        }

                        songList.add(
                            Song(
                                data = data, id = id, title = title, artist = artist, album = album,
                                duration = duration, size = size, dateModified = dateModified,
                                albumId = albumId,
                                isFavorite = existingSong?.isFavorite ?: false,
                                playCount = existingSong?.playCount ?: 0,
                                lastPlayed = existingSong?.lastPlayed ?: 0L,
                                replayGain = gain, bitDepth = bits, samplingRate = sampleRate
                            )
                        )
                    }
                }
            }

            // 3.5. 补充扫描 DSD (.dsf / .dff)：部分安卓机型 MediaStore.Audio 不会把 DSD 标记为 IS_MUSIC
            try {
                val scannedPaths = songList.mapTo(HashSet()) { it.data }
                val existingDbPaths = songDao.getAllSongs().first().mapTo(HashSet()) { it.data }
                val filesUri = MediaStore.Files.getContentUri("external")
                val filesProj = arrayOf(
                    MediaStore.Files.FileColumns._ID,
                    MediaStore.Files.FileColumns.DATA,
                    MediaStore.Files.FileColumns.DATE_MODIFIED,
                    MediaStore.Files.FileColumns.SIZE
                )
                var filesSel = "(LOWER(${MediaStore.Files.FileColumns.DATA}) LIKE '%.dsf' OR LOWER(${MediaStore.Files.FileColumns.DATA}) LIKE '%.dff')"
                var filesArgs: Array<String>? = null
                if (allowedFolders.isNotEmpty()) {
                    val folderCond = allowedFolders.joinToString(" OR ") { "${MediaStore.Files.FileColumns.DATA} LIKE ?" }
                    filesSel += " AND ($folderCond)"
                    filesArgs = allowedFolders.map { "%/$it/%" }.toTypedArray()
                }
                context.contentResolver.query(filesUri, filesProj, filesSel, filesArgs, null)?.use { c ->
                    val idCol = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID)
                    val dataCol = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DATA)
                    val dateCol = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DATE_MODIFIED)
                    while (c.moveToNext()) {
                        val path = c.getString(dataCol) ?: continue
                        if (path in scannedPaths || path in existingDbPaths) continue
                        val file = File(path)
                        if (!file.exists()) continue
                        val dsd = DsdParser.parseHeader(path) ?: continue
                        if (dsd.isCompressedDst) continue
                        val tags = DsdParser.readTags(path)
                        val title = tags?.title?.takeIf { it.isNotBlank() } ?: file.nameWithoutExtension
                        val artist = tags?.artist?.takeIf { it.isNotBlank() } ?: context.getString(R.string.unknown_artist)
                        val album = tags?.album?.takeIf { it.isNotBlank() } ?: context.getString(R.string.unknown_album)
                        scannedPaths.add(path)
                        songList.add(
                            Song(
                                data = path,
                                id = c.getLong(idCol),
                                title = title,
                                artist = artist,
                                album = album,
                                duration = dsd.durationMs,
                                size = file.length(),
                                dateModified = c.getLong(dateCol),
                                albumId = 0L,
                                replayGain = 0f,
                                bitDepth = 1,
                                samplingRate = dsd.sampleRate
                            )
                        )
                    }
                }
            } catch (e: Exception) {
                Log.w("MusicUtils", "DSD补充扫描跳过: ${e.message}")
            }

            // 3.6. 有全部文件访问权限时：直接遍历存储目录发现 MediaStore 未索引的 DSD (.dsf / .dff) 及音频
            if (hasAllFilesAccess()) {
                try {
                    val scannedPaths = songList.mapTo(HashSet()) { it.data }
                    val existingDbPaths = songDao.getAllSongs().first().mapTo(HashSet()) { it.data }
                    val rootDir = Environment.getExternalStorageDirectory()
                    val rootsToScan = if (allowedFolders.isNotEmpty()) {
                        allowedFolders.map { folder ->
                            val direct = File(rootDir, folder)
                            if (direct.exists()) direct else rootDir
                        }.distinct()
                    } else {
                        listOf(rootDir)
                    }
                    val skipDirNames = setOf("android", "dcim", "pictures", "movies", ".thumbnails", ".cache", ".git")
                    val audioExts = setOf("dsf", "dff", "flac", "wav", "ape", "alac", "mp3", "m4a", "aac", "ogg", "opus")

                    for (baseDir in rootsToScan) {
                        if (!baseDir.exists() || !baseDir.isDirectory) continue
                        baseDir.walkTopDown()
                            .onEnter { dir ->
                                val name = dir.name.lowercase()
                                !(name.startsWith(".") || name in skipDirNames)
                            }
                            .forEach { file ->
                                if (!file.isFile) return@forEach
                                val ext = file.extension.lowercase()
                                if (ext !in audioExts) return@forEach
                                val path = file.absolutePath
                                if (allowedFolders.isNotEmpty() && allowedFolders.none { path.contains("/$it/") }) return@forEach
                                if (path in scannedPaths || path in existingDbPaths) return@forEach
                                // For non-DSD formats, MediaStore.Audio already covers standard folders unless unindexed;
                                // still inspect DSD and any unindexed lossless/audio files cleanly.
                                val song = buildSongFromFile(context, file) ?: return@forEach
                                scannedPaths.add(path)
                                songList.add(song)
                            }
                    }
                } catch (e: Exception) {
                    Log.w("MusicUtils", "全盘 DSD 扫描跳过: ${e.message}")
                }
            }

            // 3.7. 解析 .cue 分轨清单（单曲/整轨无损镜像）
            try {
                val cueFiles = LinkedHashMap<String, File>()
                val filesUri = MediaStore.Files.getContentUri("external")
                val cueProj = arrayOf(MediaStore.Files.FileColumns.DATA)
                var cueSel = "LOWER(${MediaStore.Files.FileColumns.DATA}) LIKE '%.cue'"
                var cueArgs: Array<String>? = null
                if (allowedFolders.isNotEmpty()) {
                    val folderCond = allowedFolders.joinToString(" OR ") { "${MediaStore.Files.FileColumns.DATA} LIKE ?" }
                    cueSel += " AND ($folderCond)"
                    cueArgs = allowedFolders.map { "%/$it/%" }.toTypedArray()
                }
                context.contentResolver.query(filesUri, cueProj, cueSel, cueArgs, null)?.use { c ->
                    val dataCol = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DATA)
                    while (c.moveToNext()) {
                        val p = c.getString(dataCol) ?: continue
                        val f = File(p)
                        if (f.isFile) cueFiles[f.absolutePath] = f
                    }
                }
                if (hasAllFilesAccess()) {
                    val rootDir = Environment.getExternalStorageDirectory()
                    val rootsToScan = if (allowedFolders.isNotEmpty()) {
                        allowedFolders.map { folder ->
                            val direct = File(rootDir, folder)
                            if (direct.exists()) direct else rootDir
                        }.distinct()
                    } else listOf(rootDir)
                    val skipDirNames = setOf("android", "dcim", "pictures", "movies", ".thumbnails", ".cache", ".git")
                    for (baseDir in rootsToScan) {
                        if (!baseDir.isDirectory) continue
                        baseDir.walkTopDown()
                            .onEnter { dir ->
                                val name = dir.name.lowercase()
                                !(name.startsWith(".") || name in skipDirNames)
                            }
                            .forEach { f ->
                                if (f.isFile && f.extension.equals("cue", ignoreCase = true)) {
                                    val p = f.absolutePath
                                    if (allowedFolders.isEmpty() || allowedFolders.any { p.contains("/$it/") }) {
                                        cueFiles[p] = f
                                    }
                                }
                            }
                    }
                }
                val scannedCueKeys = songList.mapTo(HashSet()) { it.data }
                for (cueFile in cueFiles.values) {
                    val cueDir = cueFile.parentFile ?: continue
                    val tracks = try {
                        CueSheetParser.parseCueContent(
                            CueSheetParser.readTextAutoCharset(cueFile),
                            fallbackAlbum = cueFile.nameWithoutExtension,
                            fallbackArtist = context.getString(R.string.unknown_artist)
                        )
                    } catch (_: Throwable) { emptyList() }
                    if (tracks.isEmpty()) continue

                    val tracksByAudio = tracks.groupBy { it.audioFileName }
                    val cueModified = cueFile.lastModified() / 1000L
                    for ((audioName, fileTracks) in tracksByAudio) {
                        val audioFile = CueSheetParser.resolveAudioFile(cueDir, audioName, cueFile.nameWithoutExtension) ?: continue
                        val metaTemplate = buildSongFromFile(context, audioFile) ?: continue
                        val totalDurationMs = metaTemplate.duration
                        val audioSize = audioFile.length()
                        val effectiveMod = maxOf(cueModified, audioFile.lastModified() / 1000L)

                        for (t in fileTracks) {
                            val cueKey = CueSheetParser.buildCueKey(audioFile.absolutePath, t.trackNumber)
                            if (cueKey in scannedCueKeys) continue
                            val existing = songDao.getSongByPath(cueKey)
                            if (existing != null && existing.dateModified >= effectiveMod && existing.size > 0L && existing.bitDepth > 0) continue
                            val endMs = if (t.endMs > t.startMs) t.endMs else totalDurationMs.takeIf { it > t.startMs } ?: 0L
                            val trackDuration = if (endMs > t.startMs) endMs - t.startMs else 0L
                            scannedCueKeys.add(cueKey)
                            songList.add(
                                Song(
                                    data = cueKey,
                                    id = (cueKey.hashCode().toLong() and 0x7FFFFFFFL),
                                    title = t.title,
                                    artist = t.performer.ifBlank { metaTemplate.artist },
                                    album = t.album.ifBlank { metaTemplate.album },
                                    duration = trackDuration,
                                    size = audioSize,
                                    dateModified = effectiveMod,
                                    albumId = existing?.albumId ?: 0L,
                                    isFavorite = existing?.isFavorite ?: false,
                                    playCount = existing?.playCount ?: 0,
                                    lastPlayed = existing?.lastPlayed ?: 0L,
                                    replayGain = existing?.replayGain ?: metaTemplate.replayGain,
                                    bitDepth = metaTemplate.bitDepth,
                                    samplingRate = metaTemplate.samplingRate,
                                    startMs = t.startMs,
                                    endMs = endMs,
                                    cuePath = cueFile.absolutePath
                                )
                            )
                        }
                    }
                }
            } catch (e: Exception) {
                Log.w("MusicUtils", "CUE 分轨扫描跳过: ${e.message}")
            }

            // 4. 入库新扫到的数据
            if (songList.isNotEmpty()) {
                songDao.insertSongs(songList)
                Log.d("MusicApp", "成功入库 ${songList.size} 首新解析的歌曲")
            }

            // 5. 【幽灵清道夫】：清理数据库中已不存在的物理文件
            try {
                val allDbSongs = songDao.getAllSongs().first()
                val ghostSongs = allDbSongs.filter { s ->
                    if (s.data.startsWith("content://")) false
                    else {
                        val physicalMissing = !File(CueSheetParser.sourcePath(s.data)).exists()
                        val cueMissing = s.cuePath.isNotBlank() && !File(s.cuePath).exists()
                        physicalMissing || cueMissing
                    }
                }

                if (ghostSongs.isNotEmpty()) {
                    val dbHelper = AppDatabase.getDatabase(context).openHelper.writableDatabase
                    dbHelper.beginTransaction()
                    try {
                        ghostSongs.forEach { ghost ->
                            dbHelper.execSQL("DELETE FROM songs WHERE data = ?", arrayOf(ghost.data))
                            dbHelper.execSQL("DELETE FROM playlist_songs WHERE songPath = ?", arrayOf(ghost.data))
                        }
                        dbHelper.setTransactionSuccessful()
                    } finally {
                        dbHelper.endTransaction()
                    }
                    Log.d("MusicApp", "清理了 ${ghostSongs.size} 首幽灵数据")
                }
            } catch (e: Exception) {
                Log.e("MusicApp", "幽灵清理出错: ${e.message}")
            }
        }
    }

    /**
     * 将歌单导出为标准的 .m3u8 文件，保存到公共 Download 目录
     */
    suspend fun exportPlaylistToM3U(context: Context, playlistName: String, songs: List<Song>): File? {
        return withContext(Dispatchers.IO) {
            try {
                // 1. 准备公共 Download 目录下的子目录
                val downloadDir = android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS)
                val exportDir = File(downloadDir, "Auralis/Playlists")
                if (!exportDir.exists()) exportDir.mkdirs()

                // 2. 格式化文件名 (去掉非法字符)
                val safeName = playlistName.replace(Regex("[\\\\/:*?\"<>|]"), "_")
                val file = File(exportDir, "$safeName.m3u8")

                // 3. 写入内容 (UTF-8)
                file.bufferedWriter(Charsets.UTF_8).use { writer ->
                    writer.write("#EXTM3U\n")
                    songs.forEach { song ->
                        writer.write("#EXTINF:${song.duration / 1000},${song.artist} - ${song.title}\n")
                        writer.write("${song.data}\n")
                    }
                }
                file
            } catch (e: Exception) {
                Log.e("MusicUtils", "导出歌单失败: ${e.message}")
                null
            }
        }
    }

    private data class ParsedAudioMeta(
        val title: String,
        val artist: String,
        val album: String,
        val duration: Long,
        val bitDepth: Int,
        val sampleRate: Int,
        val replayGain: Float
    )

    private fun readAudioMetadataWithJaudioTagger(
        context: Context,
        file: File,
        initialTitle: String,
        initialArtist: String,
        initialAlbum: String,
        initialDuration: Long
    ): ParsedAudioMeta {
        var title = initialTitle
        var artist = initialArtist
        var album = initialAlbum
        var duration = initialDuration
        var bits = 0
        var sampleRate = 0
        var gain = 0f

        try {
            java.util.logging.Logger.getLogger("org.jaudiotagger").level = java.util.logging.Level.OFF
            val audioFile = org.jaudiotagger.audio.AudioFileIO.read(file)
            val header = audioFile.audioHeader
            val tag = audioFile.tag

            bits = header.bitsPerSample.takeIf { it > 0 } ?: 0
            sampleRate = header.sampleRateAsNumber.takeIf { it > 0 } ?: 0
            if (duration <= 0L) {
                duration = (header.trackLength * 1000L)
            }

            if (artist == context.getString(R.string.unknown_artist) || artist.contains("unknown", true)) {
                artist = tag?.getFirst(org.jaudiotagger.tag.FieldKey.ARTIST)?.takeIf { it.isNotBlank() } ?: artist
            }
            if (title == context.getString(R.string.unknown_title) || title.contains("unknown", true)) {
                title = tag?.getFirst(org.jaudiotagger.tag.FieldKey.TITLE)?.takeIf { it.isNotBlank() } ?: file.nameWithoutExtension
            }
            if (album == context.getString(R.string.unknown_album) || album.contains("unknown", true)) {
                album = tag?.getFirst(org.jaudiotagger.tag.FieldKey.ALBUM)?.takeIf { it.isNotBlank() } ?: album
            }

            if (tag != null) {
                try {
                    val replayGainKey = org.jaudiotagger.tag.FieldKey.values().find { it.name == "REPLAYGAIN_TRACK_GAIN" }
                    var gainStr = if (replayGainKey != null) tag.getFirst(replayGainKey) ?: "" else ""
                    if (gainStr.isBlank()) {
                        val fields = tag.fields
                        while (fields.hasNext()) {
                            val f = fields.next()
                            if (f.id.uppercase().contains("REPLAYGAIN_TRACK_GAIN")) {
                                gainStr = f.toString()
                                break
                            }
                        }
                    }
                    if (gainStr.isNotBlank()) {
                        val rawValue = if (gainStr.contains(":")) gainStr.substringAfterLast(":") else gainStr
                        gain = rawValue.replace(Regex("[^0-9.\\-]"), "").toFloatOrNull() ?: 0f
                    }
                } catch (e: Exception) {
                    Log.e("MusicUtils", "Gain解析异常: ${e.message}")
                }
            }
        } catch (e: Exception) {
            Log.w("MusicUtils", "文件深度解析失败: ${file.absolutePath}")
        }

        return ParsedAudioMeta(title, artist, album, duration, bits, sampleRate, gain)
    }

    private fun buildSongFromFile(context: Context, file: File, stableId: Long = 0L): Song? {
        if (!file.exists() || !file.canRead()) return null
        val path = file.absolutePath
        var title = file.nameWithoutExtension
        var artist = context.getString(R.string.unknown_artist)
        var album = context.getString(R.string.unknown_album)
        var duration = 0L
        var bits = 0
        var sampleRate = 0
        var gain = 0f
        val id = if (stableId != 0L) stableId else (path.hashCode().toLong() and 0x7FFFFFFFL)

        if (DsdParser.isDsdPath(path)) {
            val dsd = DsdParser.parseHeader(path) ?: return null
            if (dsd.isCompressedDst) return null
            bits = 1
            sampleRate = dsd.sampleRate
            duration = dsd.durationMs
            val tags = DsdParser.readTags(path)
            if (tags != null) {
                if (!tags.title.isNullOrBlank()) title = tags.title
                if (!tags.artist.isNullOrBlank()) artist = tags.artist
                if (!tags.album.isNullOrBlank()) album = tags.album
            }
        } else {
            val parsed = readAudioMetadataWithJaudioTagger(
                context = context,
                file = file,
                initialTitle = context.getString(R.string.unknown_title),
                initialArtist = artist,
                initialAlbum = album,
                initialDuration = 0L
            )
            title = parsed.title
            artist = parsed.artist
            album = parsed.album
            duration = parsed.duration
            bits = parsed.bitDepth
            sampleRate = parsed.sampleRate
            gain = parsed.replayGain

            if (duration <= 0L || sampleRate <= 0) {
                val r = MediaMetadataRetriever()
                try {
                    r.setDataSource(path)
                    if (title == file.nameWithoutExtension) {
                        r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)?.takeIf { it.isNotBlank() }?.let { title = it }
                    }
                    if (artist == context.getString(R.string.unknown_artist)) {
                        r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)?.takeIf { it.isNotBlank() }?.let { artist = it }
                    }
                    if (album == context.getString(R.string.unknown_album)) {
                        r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)?.takeIf { it.isNotBlank() }?.let { album = it }
                    }
                    if (duration <= 0L) duration = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                    if (sampleRate <= 0) sampleRate = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_SAMPLERATE)?.toIntOrNull() ?: 0
                } catch (_: Exception) {
                } finally {
                    try { r.release() } catch (_: Exception) {}
                }
            }
        }

        return Song(
            data = path,
            id = id,
            title = title,
            artist = artist,
            album = album,
            duration = duration,
            size = file.length(),
            dateModified = file.lastModified() / 1000L,
            albumId = 0L,
            replayGain = gain,
            bitDepth = bits,
            samplingRate = sampleRate
        )
    }

    /**
     * 解析从系统文件管理器「打开方式 / Open With」或文件选择器传入的 URI：
     * 1. 能映射到真实可读路径（含 externalstorage/MediaStore）的直接入库并返回该 Song；
     * 2. 受限的 content:// 提供者（如第三方文件管理器、聊天/浏览器下载）自动落盘到私有目录 external_open 并持久化导入，
     *    确保 .dsf / .dff / .flac 等所有文件元数据、封面与 Seek 完整可用。
     */
    suspend fun resolveOrImportExternalUri(
        context: Context,
        uri: Uri,
        songDao: SongDao,
        importIntoLibrary: Boolean = true
    ): Song? = withContext(Dispatchers.IO) {
        try {
            val resolvedFile = resolveReadableFileFromUri(context, uri)
            if (resolvedFile != null && resolvedFile.exists() && resolvedFile.canRead()) {
                val song = buildSongFromFile(context, resolvedFile) ?: return@withContext null
                if (importIntoLibrary) {
                    val existing = songDao.getSongByPath(song.data)
                    if (existing == null) songDao.insertSongs(listOf(song))
                }
                return@withContext song
            }

            // Fallback: copy content:// stream into persistent app-private external_imports folder
            var displayName: String? = null
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) displayName = c.getString(0)
            }
            val rawName = displayName?.takeIf { it.isNotBlank() }
                ?: uri.lastPathSegment?.substringAfterLast('/')
                ?: "external_${System.currentTimeMillis()}.audio"
            val safeName = rawName.replace(Regex("[\\\\/:*?\"<>|]"), "_")
            val extDir = File(context.filesDir, "external_imports").apply { if (!exists()) mkdirs() }
            val destFile = File(extDir, safeName)

            context.contentResolver.openInputStream(uri)?.use { input ->
                destFile.outputStream().use { output ->
                    input.copyTo(output, bufferSize = 65536)
                }
            } ?: return@withContext null

            val song = buildSongFromFile(context, destFile) ?: return@withContext null
            if (importIntoLibrary) {
                val existing = songDao.getSongByPath(song.data)
                if (existing == null) songDao.insertSongs(listOf(song))
            }
            song
        } catch (e: Exception) {
            Log.e("MusicUtils", "解析外部音频 URI 失败: $uri (${e.message})", e)
            null
        }
    }

    private fun resolveReadableFileFromUri(context: Context, uri: Uri): File? {
        if (uri.scheme.equals("file", ignoreCase = true)) {
            return uri.path?.let { File(it) }?.takeIf { it.exists() && it.canRead() }
        }
        // Try querying _data column from MediaStore / FileProvider
        try {
            context.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.DATA), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(MediaStore.MediaColumns.DATA)
                    if (idx >= 0) {
                        val p = c.getString(idx)
                        if (!p.isNullOrBlank()) {
                            val f = File(p)
                            if (f.exists() && f.canRead()) return f
                        }
                    }
                }
            }
        } catch (_: Exception) {}

        // Handle com.android.externalstorage.documents primary:Music/foo.dsf or FileProvider /external_files/...
        val path = uri.path ?: return null
        val root = Environment.getExternalStorageDirectory().absolutePath
        if (uri.authority == "com.android.externalstorage.documents") {
            val docId = android.provider.DocumentsContract.getDocumentId(uri)
            if (docId.startsWith("primary:", ignoreCase = true)) {
                val rel = docId.substringAfter(":")
                val f = File(root, rel)
                if (f.exists() && f.canRead()) return f
            }
        }
        for (marker in listOf("/storage/emulated/0/", "/sdcard/", "/external_files/", "/root/")) {
            val idx = path.indexOf(marker)
            if (idx >= 0) {
                val candidate = if (marker == "/storage/emulated/0/" || marker == "/sdcard/") {
                    File(root, path.substring(idx + marker.length))
                } else {
                    File(root, path.substring(idx + marker.length))
                }
                if (candidate.exists() && candidate.canRead()) return candidate
            }
        }
        return null
    }
}

/**
 * 智能多歌手拆分器（仅用于曲库“歌手”聚合展示与跳转，不修改原始歌曲元数据或数据库结构）。
 * 支持常见分隔符与 feat./ft./with，同时内置逗号/连词组合白名单与 "& The ..." 乐队名保护，避免误拆。
 */
object ArtistSplitter {
    private val KNOWN_COMPOSITE_ARTISTS = setOf(
        "earth, wind & fire",
        "tyler, the creator",
        "simon & garfunkel",
        "hall & oates",
        "daryl hall & john oates",
        "florence + the machine",
        "florence and the machine",
        "tears for fears",
        "mumford & sons",
        "crosby, stills & nash",
        "crosby, stills, nash & young",
        "peter, paul and mary",
        "chase & status",
        "above & beyond",
        "kool & the gang",
        "emerson, lake & palmer",
        "peter, bjorn and john",
        "angus & julia stone",
        "brooks & dunn",
        "sam & dave",
        "ike & tina turner",
        "sonny & cher",
        "captain & tennille",
        "ashford & simpson",
        "belle and sebastian",
        "of monsters and men",
        "siouxsie and the banshees"
    )

    // "&" 后面紧跟 "the " 通常是 "<主唱> & The <乐队>"（如 Tom Petty & The Heartbreakers），保留整组；
    // feat./ft. 的点号是非单词字符，后方用 (?!\w) 避免 \b 在 ". " 处匹配失败残留句点
    private val SPLIT_REGEX = Regex(
        """\s*(?:/|、|;|；|,|，|×|\+|\bfeat(?:uring)?\.?(?!\w)|\bft\.?(?!\w)|\bwith\b|\bx\b|&(?!\s+the\b))\s*""",
        RegexOption.IGNORE_CASE
    )

    private val FEAT_BRACKET_REGEX = Regex("""[(（\[]\s*(?:feat(?:uring)?\.?|ft\.?|with)\s+([^)）\]]+)[)）\]]""", RegexOption.IGNORE_CASE)

    fun split(rawArtist: String): List<String> {
        val trimmed = rawArtist.trim()
        if (trimmed.isEmpty()) return emptyList()

        val nfkc = java.text.Normalizer.normalize(trimmed, java.text.Normalizer.Form.NFKC)
        if (nfkc.lowercase() in KNOWN_COMPOSITE_ARTISTS) {
            return listOf(trimmed)
        }

        // 先把 "MainArtist (feat. GuestA, GuestB)" 里的括号标签提取出来拼成分隔列表
        val extractedFromParens = mutableListOf<String>()
        val mainPart = FEAT_BRACKET_REGEX.replace(nfkc) { m ->
            extractedFromParens.add(m.groupValues[1])
            ""
        }
        val combined = if (extractedFromParens.isEmpty()) mainPart
        else mainPart + "," + extractedFromParens.joinToString(",")

        val result = ArrayList<String>(4)
        val seenKeys = HashSet<String>(4)
        SPLIT_REGEX.split(combined).forEach { part ->
            val cleaned = part.trim().trim('(', ')', '（', '）', '[', ']').trim()
            if (cleaned.isNotEmpty()) {
                val key = cleaned.lowercase()
                if (seenKeys.add(key)) {
                    result.add(cleaned)
                }
            }
        }
        return if (result.isEmpty()) listOf(trimmed) else result
    }
}