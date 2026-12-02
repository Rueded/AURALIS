package com.auralis.app

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 曲库与歌单状态管理 ViewModel：将 Room 响应式流、曲库扫描与歌单写操作从 UI 层（MusicAppScreen）解耦。
 */
class LibraryViewModel(application: Application) : AndroidViewModel(application) {
    private val db = AppDatabase.getDatabase(application)
    val songDao: SongDao = db.songDao()

    val allSongs: StateFlow<List<Song>> = songDao.getAllSongs()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val favSongs: StateFlow<List<Song>> = songDao.getFavoriteSongs()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val topSongs: StateFlow<List<Song>> = songDao.getMostPlayedSongs()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val recentSongs: StateFlow<List<Song>> = songDao.getRecentlyPlayedSongs()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val allPlaylists: StateFlow<List<Playlist>> = songDao.getAllPlaylists()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val allPlaylistRefs: StateFlow<List<PlaylistSong>> = songDao.getAllPlaylistSongRefs()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun syncLocalLibrary(allowedFolders: Set<String>) {
        val app = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            MusicUtils.syncLocalMusicToDatabase(app, songDao, allowedFolders)
        }
    }

    fun deepRescanLibrary(
        allowedFolders: Set<String>,
        onStarted: () -> Unit,
        onFinished: () -> Unit
    ) {
        val app = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            withContext(Dispatchers.Main) { onStarted() }
            val savedStats = songDao.getAllSongs().first()
                .filter { it.isFavorite || it.playCount > 0 || it.lastPlayed > 0L }
                .map { Triple(it.data, it.isFavorite, it.playCount to it.lastPlayed) }
            CoverArtCache.invalidateAll(app)
            db.openHelper.writableDatabase.execSQL("DELETE FROM songs")
            MusicUtils.syncLocalMusicToDatabase(app, songDao, allowedFolders)
            savedStats.forEach { (path, fav, stats) ->
                songDao.restoreFavoriteAndStats(path, fav, stats.first, stats.second)
            }
            withContext(Dispatchers.Main) { onFinished() }
        }
    }

    fun renamePlaylist(id: Long, newName: String, onDone: () -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            songDao.renamePlaylist(id, newName)
            withContext(Dispatchers.Main) { onDone() }
        }
    }

    fun deletePlaylist(id: Long) {
        viewModelScope.launch(Dispatchers.IO) {
            songDao.deletePlaylist(id)
        }
    }

    fun addSongsToPlaylist(playlistId: Long, songPaths: List<String>, onDone: (Boolean) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            val ok = try {
                songDao.addSongsToPlaylist(songPaths.map { PlaylistSong(playlistId = playlistId, songPath = it) })
                true
            } catch (_: Exception) {
                false
            }
            withContext(Dispatchers.Main) { onDone(ok) }
        }
    }

    fun createPlaylistAndOptionalAdd(
        name: String,
        songPaths: List<String>,
        onDone: (Long, Boolean) -> Unit
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            val newId = songDao.createPlaylist(Playlist(name = name))
            if (songPaths.isNotEmpty()) {
                songDao.addSongsToPlaylist(songPaths.map { PlaylistSong(playlistId = newId, songPath = it) })
            }
            withContext(Dispatchers.Main) { onDone(newId, songPaths.isNotEmpty()) }
        }
    }

    fun removeSongFromPlaylist(playlistId: Long, songPath: String, onDone: () -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            songDao.removeSongFromPlaylist(playlistId, songPath)
            withContext(Dispatchers.Main) { onDone() }
        }
    }

    fun findDuplicates(songs: List<Song>): List<List<Song>> = LibrarySorting.findDuplicateGroups(songs)
}

object LibrarySorting {
    fun findDuplicateGroups(songs: List<Song>): List<List<Song>> =
        songs.groupBy { "${it.title.trim().lowercase()}_${it.artist.trim().lowercase()}" }
            .filter { it.value.size > 1 }
            .values.toList()

    fun sortMissingSongs(list: List<SyncItem>, byDate: Boolean, ascending: Boolean): List<SyncItem> {
        val comparator = if (byDate) {
            compareBy<SyncItem> { it.remoteSong.dateModified }.thenBy { it.remoteSong.filename.lowercase() }
        } else {
            compareBy<SyncItem> { it.remoteSong.filename.lowercase() }
        }
        val sorted = list.sortedWith(comparator)
        return if (ascending) sorted else sorted.reversed()
    }

    /** 统一歌曲列表排序，供主曲库、收藏、专辑/歌手详情与选曲弹窗共用。 */
    fun sortSongsList(songs: List<Song>, sortType: String, ascending: Boolean): List<Song> {
        if (songs.size <= 1) return songs
        val sorted = when (sortType) {
            "Track" -> songs.sortedWith(
                compareBy<Song>(
                    { if (it.discNumber > 0) it.discNumber else 1 },
                    { if (it.trackNumber > 0) it.trackNumber else Int.MAX_VALUE },
                    { it.title.lowercase() }
                )
            )
            "Artist" -> songs.sortedWith(compareBy({ it.artist.lowercase() }, { it.album.lowercase() }, { it.title.lowercase() }))
            "Album" -> songs.sortedWith(compareBy({ it.album.lowercase() }, { it.discNumber }, { it.trackNumber }, { it.title.lowercase() }))
            "Duration" -> songs.sortedWith(compareBy({ it.duration }, { it.title.lowercase() }))
            "Quality" -> songs.sortedWith(
                compareBy<Song>(
                    {
                        if (DsdParser.isDsdPath(it.data)) 100_000_000L + it.samplingRate
                        else it.bitDepth.toLong() * 1_000_000L + it.samplingRate
                    },
                    { it.title.lowercase() }
                )
            )
            "PlayCount" -> songs.sortedWith(compareBy({ it.playCount }, { it.title.lowercase() }))
            "Recent" -> songs.sortedWith(compareBy({ it.lastPlayed }, { it.title.lowercase() }))
            "Date" -> songs.sortedBy { it.dateModified }
            "Size" -> songs.sortedBy { it.size }
            else -> songs.sortedBy { it.title.lowercase() }
        }
        return if (ascending) sorted else sorted.reversed()
    }
}
