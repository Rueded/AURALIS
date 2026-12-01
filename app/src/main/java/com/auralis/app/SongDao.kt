package com.auralis.app

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface SongDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSongs(songs: List<Song>)
    @Query("SELECT * FROM songs ORDER BY title ASC")
    fun getAllSongs(): Flow<List<Song>>

    @Query("SELECT * FROM songs WHERE isFavorite = 1 ORDER BY title ASC")
    fun getFavoriteSongs(): Flow<List<Song>>

    // 优化：只有听过的才叫最近常听，且按播放次数和时间双重排序
    @Query("SELECT * FROM songs WHERE playCount > 0 ORDER BY playCount DESC, lastPlayed DESC LIMIT 50")
    fun getMostPlayedSongs(): Flow<List<Song>>

    // 新增：按“最近播放时间”排序（而不是次数），用于“最近收听”视图
    @Query("SELECT * FROM songs WHERE playCount > 0 ORDER BY lastPlayed DESC LIMIT 50")
    fun getRecentlyPlayedSongs(): Flow<List<Song>>

    @Query("UPDATE songs SET isFavorite = :isFav WHERE data = :audioPath")
    suspend fun updateFavoriteStatus(audioPath: String, isFav: Boolean)

    @Query("UPDATE songs SET playCount = playCount + 1, lastPlayed = :timestamp WHERE data = :audioPath")
    suspend fun incrementPlayCount(audioPath: String, timestamp: Long)

    @Query("UPDATE songs SET replayGain = :gain WHERE data = :audioPath")
    suspend fun updateReplayGain(audioPath: String, gain: Float)

    @Query("UPDATE songs SET title = :title, artist = :artist, album = :album, trackNumber = :trackNumber, discNumber = :discNumber WHERE data = :audioPath")
    suspend fun updateSongTags(audioPath: String, title: String, artist: String, album: String, trackNumber: Int, discNumber: Int)

    // ── 播放历史统计 (新增) ──
    @Insert
    suspend fun insertHistory(history: PlayHistory)

    // 按月统计播放量 (用于图表或报表)
    // 这里的 :monthStart 和 :monthEnd 是时间戳
    @Query("SELECT COUNT(*) FROM play_history WHERE timestamp BETWEEN :start AND :end")
    suspend fun getPlayCountInPeriod(start: Long, end: Long): Int

    // 获取某年所有月份的播放次数（用于年度柱状图）
    @Query("""
    SELECT COUNT(*) FROM play_history 
    WHERE timestamp >= :yearStart AND timestamp < :yearEnd
""")
    suspend fun getTotalPlaysInYear(yearStart: Long, yearEnd: Long): Int

    // 按月聚合：某年每个月的播放次数
    @Query("""
    SELECT strftime('%m', datetime(timestamp/1000, 'unixepoch', 'localtime')) as month,
           COUNT(*) as count
    FROM play_history
    WHERE timestamp >= :yearStart AND timestamp < :yearEnd
    GROUP BY month
    ORDER BY month ASC
""")
    suspend fun getMonthlyPlayCounts(yearStart: Long, yearEnd: Long): List<MonthCount>

    // 某时段播放次数最多的歌曲 TOP N（连带本时段真实次数与时长一起返回，避免与 songs.playCount 脱节）
    @Query("""
    SELECT songs.*,
           COUNT(play_history.id) AS periodPlays,
           COALESCE(SUM(play_history.durationListened), 0) AS periodDurationMs,
           MAX(play_history.timestamp) AS lastPlayedInPeriod
    FROM play_history
    INNER JOIN songs ON songs.data = play_history.songPath
    WHERE play_history.timestamp >= :start AND play_history.timestamp < :end
    GROUP BY play_history.songPath
    ORDER BY periodPlays DESC, periodDurationMs DESC, lastPlayedInPeriod DESC
    LIMIT :limit
""")
    suspend fun getTopSongsInPeriod(start: Long, end: Long, limit: Int): List<PeriodTopSong>

    // 某时段内，按“最近播放时间”排序
    @Query("""
    SELECT songs.*,
           COUNT(play_history.id) AS periodPlays,
           COALESCE(SUM(play_history.durationListened), 0) AS periodDurationMs,
           MAX(play_history.timestamp) AS lastPlayedInPeriod
    FROM play_history
    INNER JOIN songs ON songs.data = play_history.songPath
    WHERE play_history.timestamp >= :start AND play_history.timestamp < :end
    GROUP BY play_history.songPath
    ORDER BY lastPlayedInPeriod DESC, periodPlays DESC
    LIMIT :limit
""")
    suspend fun getRecentSongsInPeriod(start: Long, end: Long, limit: Int): List<PeriodTopSong>

    @Query("SELECT SUM(durationListened) FROM play_history WHERE timestamp >= :start AND timestamp < :end")
    suspend fun getListenedMsInPeriod(start: Long, end: Long): Long?

    @Query("SELECT COUNT(DISTINCT songPath) FROM play_history WHERE timestamp >= :start AND timestamp < :end")
    suspend fun getUniqueSongsCountInPeriod(start: Long, end: Long): Int

    // 获取历史记录跨越的所有年份（用于年份选择器）
    @Query("""
    SELECT DISTINCT strftime('%Y', datetime(timestamp/1000, 'unixepoch', 'localtime')) as year
    FROM play_history
    ORDER BY year DESC
""")
    suspend fun getDistinctYears(): List<String>

    // 获取某年某月的每日播放次数（用于月历热力图）
    @Query("""
    SELECT strftime('%d', datetime(timestamp/1000, 'unixepoch', 'localtime')) as day,
           COUNT(*) as count
    FROM play_history
    WHERE timestamp >= :start AND timestamp < :end
    GROUP BY day
    ORDER BY day ASC
""")
    suspend fun getDailyPlayCounts(start: Long, end: Long): List<DayCount>


    // 总计：累计收听时长（毫秒）
    @Query("SELECT SUM(durationListened) FROM play_history")
    suspend fun getTotalListenedMs(): Long?

    // 个人声学档案汇总（只读统计，不改表结构）
    @Query("SELECT COUNT(*) FROM songs")
    suspend fun getTotalSongsCount(): Int

    @Query("""
        SELECT COUNT(*) FROM songs
        WHERE bitDepth >= 24 OR samplingRate > 48000
           OR LOWER(data) LIKE '%.dsf' OR LOWER(data) LIKE '%.dff'
    """)
    suspend fun getHiResSongsCount(): Int

    @Query("SELECT COALESCE(SUM(playCount), 0) FROM songs")
    suspend fun getTotalPlayCount(): Int

    @Query("SELECT * FROM songs WHERE playCount > 0 ORDER BY playCount DESC, lastPlayed DESC LIMIT 1")
    suspend fun getAllTimeFavoriteSong(): Song?

    // ── 歌单管理 (新增) ──
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun createPlaylist(playlist: Playlist): Long

    @Query("UPDATE playlists SET name = :newName WHERE id = :id")
    suspend fun renamePlaylist(id: Long, newName: String)

    @Query("DELETE FROM playlists WHERE id = :id")
    suspend fun deletePlaylist(id: Long)

    @Query("SELECT * FROM playlists ORDER BY createdAt DESC")
    fun getAllPlaylists(): Flow<List<Playlist>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun addSongToPlaylist(playlistSong: PlaylistSong)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun addSongsToPlaylist(playlistSongs: List<PlaylistSong>)

    @Query("""
        SELECT songs.* FROM songs 
        INNER JOIN playlist_songs ON songs.data = playlist_songs.songPath 
        WHERE playlist_songs.playlistId = :playlistId
    """)
    fun getSongsInPlaylist(playlistId: Long): Flow<List<Song>>

    @Query("SELECT playlistId, songPath FROM playlist_songs")
    fun getAllPlaylistSongRefs(): Flow<List<PlaylistSong>>

    @Query("DELETE FROM playlist_songs WHERE playlistId = :playlistId AND songPath = :songPath")
    suspend fun removeSongFromPlaylist(playlistId: Long, songPath: String)

    @Query("DELETE FROM songs WHERE data = :path")
    suspend fun deleteByPath(path: String)

    @Query("DELETE FROM playlist_songs WHERE songPath = :path")
    suspend fun deletePlaylistSongsByPath(path: String)

    @Query("SELECT * FROM songs WHERE data = :audioPath LIMIT 1")
    suspend fun getSongByPath(audioPath: String): Song?


    // ── Google Drive 备份 / 恢复 ──
    @Query("UPDATE songs SET isFavorite = :isFavorite, playCount = :playCount, lastPlayed = :lastPlayed WHERE data = :audioPath")
    suspend fun restoreFavoriteAndStats(audioPath: String, isFavorite: Boolean, playCount: Int, lastPlayed: Long)

    @Query("SELECT * FROM play_history")
    suspend fun getAllHistorySync(): List<PlayHistory>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertHistoryList(historyList: List<PlayHistory>)

    @Query("SELECT * FROM playlists ORDER BY createdAt DESC")
    suspend fun getAllPlaylistsSync(): List<Playlist>

    @Query("SELECT songPath FROM playlist_songs WHERE playlistId = :playlistId")
    suspend fun getPlaylistSongPaths(playlistId: Long): List<String>
}

@Dao
interface EqPresetDao {
    @Query("SELECT * FROM eq_presets ORDER BY name ASC")
    fun getAllPresets(): Flow<List<EqPreset>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPreset(preset: EqPreset)

    @Query("DELETE FROM eq_presets WHERE id = :id")
    suspend fun deletePreset(id: Int)
}
