package com.auralis.app

import com.google.gson.Gson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ArtistSplitterAndBackupTest {

    @Test
    fun splitCommaAndSlashCollaborations() {
        assertEquals(listOf("Aimer", "EGOIST"), ArtistSplitter.split("Aimer,EGOIST"))
        assertEquals(listOf("Afinity", "Lizzy Land"), ArtistSplitter.split("Afinity, Lizzy Land"))
        assertEquals(listOf("周杰伦", "阿信"), ArtistSplitter.split("周杰伦 / 阿信"))
        assertEquals(listOf("A", "B", "C"), ArtistSplitter.split("A、B；C"))
    }

    @Test
    fun splitFeatAndParenthesesCleanly() {
        assertEquals(listOf("Jay Chou", "A-Mei"), ArtistSplitter.split("Jay Chou feat. A-Mei"))
        assertEquals(
            listOf("Mili", "KIHOW"),
            ArtistSplitter.split("Mili (feat. KIHOW)")
        )
        assertEquals(
            listOf("Artist A", "Artist B", "Artist C"),
            ArtistSplitter.split("Artist A (ft. Artist B, Artist C)")
        )
    }

    @Test
    fun keepWhitelistedAndTheGroupsIntact() {
        assertEquals(listOf("Earth, Wind & Fire"), ArtistSplitter.split("Earth, Wind & Fire"))
        assertEquals(listOf("Tyler, The Creator"), ArtistSplitter.split("tyler, the creator".replace("tyler, the creator", "Tyler, The Creator")))
        assertEquals(listOf("Simon & Garfunkel"), ArtistSplitter.split("Simon & Garfunkel"))
        assertEquals(listOf("Tom Petty & The Heartbreakers"), ArtistSplitter.split("Tom Petty & The Heartbreakers"))
    }

    @Test
    fun deduplicateCaseInsensitivelyPreservingOrder() {
        assertEquals(listOf("Aimer", "EGOIST"), ArtistSplitter.split("Aimer, aimer, EGOIST"))
    }

    @Test
    fun legacyBackupPayloadWithoutAppPrefsDeserializesSafely() {
        val legacyJson = """
            {
              "backedUpAt": 1700000000000,
              "favorites": [],
              "playHistory": [],
              "playlists": [],
              "eqPresets": [],
              "settings": {"neteaseCookieEnc": "abc", "lanComputerIpEnc": "", "settingsUpdatedAt": 123}
            }
        """.trimIndent()
        val decoded = Gson().fromJson(legacyJson, DriveSyncManager.BackupPayload::class.java)
        assertNull(decoded.appPrefs)
        assertEquals(123L, decoded.settings?.settingsUpdatedAt)
    }

    @Test
    fun pickAppPrefsPrefersNewerTimestampAndMergesBannedLyrics() {
        val local = DriveSyncManager.AppPreferencesBackup(
            updatedAt = 100L,
            bgMode = "STARDUST",
            bannedLyrics = listOf("a")
        )
        val remote = DriveSyncManager.AppPreferencesBackup(
            updatedAt = 200L,
            bgMode = "AURORA",
            splitMultiArtists = true,
            bannedLyrics = listOf("b")
        )
        val picked = DriveSyncManager.pickAppPrefs(local, remote)!!
        assertEquals("AURORA", picked.bgMode)
        assertEquals(true, picked.splitMultiArtists)
        assertTrue(picked.bannedLyrics!!.containsAll(listOf("a", "b")))
    }

    @Test
    fun shareCardQrSearchUrlMatchesEachPlatform() {
        assertEquals(
            "https://music.163.com/#/search/m/?s=Brave%20Shine%20Aimer",
            ShareCardQrHelper.buildSearchUrl(ShareQrPlatform.NETEASE, "Brave Shine [FLAC]", "Aimer, EGOIST")
        )
        assertEquals(
            "https://y.qq.com/n/ryqq/search?w=Jay%20Chou",
            ShareCardQrHelper.buildSearchUrl(ShareQrPlatform.QQ, "Jay", "Chou")
        )
        assertEquals(
            "https://open.spotify.com/search/World%20Mili",
            ShareCardQrHelper.buildSearchUrl(ShareQrPlatform.SPOTIFY, "World", "Mili (feat. KIHOW)")
        )
        assertEquals(
            "https://music.apple.com/search?term=World%20Mili",
            ShareCardQrHelper.buildSearchUrl(ShareQrPlatform.APPLE, "World", "Mili")
        )
        assertEquals(
            "https://music.youtube.com/search?q=EGOIST",
            ShareCardQrHelper.buildSearchUrl(ShareQrPlatform.YOUTUBE, "EGOIST", "")
        )
    }

    @Test
    fun odesliLinksJsonParsesUniversalAndPlatformDirectUrls() {
        val sampleJson = """
            {
              "pageUrl": "https://song.link/i/1440857781",
              "linksByPlatform": {
                "spotify": { "url": "https://open.spotify.com/track/4uLU6hMCjMI75M1A2tKUQC" },
                "youtubeMusic": { "url": "https://music.youtube.com/watch?v=dQw4w9WgXcQ" },
                "appleMusic": { "url": "https://music.apple.com/us/album/id1440857781" }
              }
            }
        """.trimIndent()
        val parsed = CoverFetcher.parseOdesliLinksJson(sampleJson)
        assertEquals("https://song.link/i/1440857781", parsed[ShareQrPlatform.SONG_LINK])
        assertEquals("https://open.spotify.com/track/4uLU6hMCjMI75M1A2tKUQC", parsed[ShareQrPlatform.SPOTIFY])
        assertEquals("https://music.youtube.com/watch?v=dQw4w9WgXcQ", parsed[ShareQrPlatform.YOUTUBE])
        assertEquals("https://music.apple.com/us/album/id1440857781", parsed[ShareQrPlatform.APPLE])
    }

    @Test
    fun pcSyncIpValidationAndMimeMappingWork() {
        assertTrue(SyncManager.isValidPcSyncTarget("192.168.1.25"))
        assertTrue(SyncManager.isValidPcSyncTarget("127.0.0.1"))
        assertTrue(SyncManager.isValidPcSyncTarget("my-pc.local"))
        assertTrue(!SyncManager.isValidPcSyncTarget(""))
        assertTrue(!SyncManager.isValidPcSyncTarget("192.168."))
        assertTrue(!SyncManager.isValidPcSyncTarget("999.168.1.1"))

        assertEquals("audio/flac", SyncManager.syncMimeTypeForFilename("track.flac"))
        assertEquals("audio/mpeg", SyncManager.syncMimeTypeForFilename("track.MP3"))
        assertEquals("audio/opus", SyncManager.syncMimeTypeForFilename("track.opus"))
        assertEquals("application/octet-stream", SyncManager.syncMimeTypeForFilename("track.lrc"))
        assertEquals("application/octet-stream", SyncManager.syncMimeTypeForFilename("track.dsf"))
    }

    @Test
    fun cueSheetParserHandlesTracksAndTimestamps() {
        val sampleCue = """
            REM GENRE Rock
            PERFORMER "Album Artist"
            TITLE "Live Concert"
            FILE "concert.flac" WAVE
              TRACK 01 AUDIO
                TITLE "Opening"
                INDEX 01 00:00:00
              TRACK 02 AUDIO
                TITLE "Encore"
                PERFORMER "Guest Star"
                INDEX 01 04:12:38
        """.trimIndent()
        val parsed = CueSheetParser.parseCueContent(sampleCue)
        assertEquals(2, parsed.size)
        assertEquals("Opening", parsed[0].title)
        assertEquals("Album Artist", parsed[0].performer)
        assertEquals(0L, parsed[0].startMs)
        assertEquals(252_506L, parsed[0].endMs)
        assertEquals("Encore", parsed[1].title)
        assertEquals("Guest Star", parsed[1].performer)
        assertEquals(252_506L, parsed[1].startMs)
        assertEquals(0L, parsed[1].endMs)

        val key = CueSheetParser.buildCueKey("/storage/emulated/0/Music/concert.flac", 2)
        assertTrue(CueSheetParser.isCueTrack(key))
        assertEquals("/storage/emulated/0/Music/concert.flac", CueSheetParser.sourcePath(key))
    }

    @Test
    fun backgroundModeLegacyPrefsMapCleanlyToCuratedModes() {
        assertEquals(BackgroundMode.FLUID_AURORA, backgroundModeFromPref("AURORA"))
        assertEquals(BackgroundMode.FLUID_AURORA, backgroundModeFromPref("FLUID"))
        assertEquals(BackgroundMode.FLUID_AURORA, backgroundModeFromPref("BREATHING"))
        assertEquals(BackgroundMode.HORIZON, backgroundModeFromPref("CLASSIC_EQ"))
        assertEquals(BackgroundMode.OLED_MINIMAL, backgroundModeFromPref("STATIC"))
        assertEquals(BackgroundMode.STARDUST, backgroundModeFromPref("STARDUST"))
    }

    @Test
    fun manualBackupPrefersLocalAndManualRestorePrefersRemoteForSortsAndSettings() {
        val local = DriveSyncManager.BackupPayload(
            backedUpAt = 5000L,
            favorites = emptyList(),
            playHistory = emptyList(),
            playlists = emptyList(),
            eqPresets = emptyList(),
            settings = DriveSyncManager.SettingsBackup("localEnc", settingsUpdatedAt = 100L),
            appPrefs = DriveSyncManager.AppPreferencesBackup(
                updatedAt = 100L,
                sortType = "Date",
                isAscending = false,
                folderSortType = "Count",
                albumDetailSortType = "Track",
                playlistDetailSortType = "Date",
                playbackSpeed = 1.25f,
                shareQrPlatform = "SPOTIFY",
                showHomePcSyncButton = true,
                bannedLyrics = listOf("localBan")
            )
        )
        val remote = DriveSyncManager.BackupPayload(
            backedUpAt = 4000L,
            favorites = emptyList(),
            playHistory = emptyList(),
            playlists = emptyList(),
            eqPresets = emptyList(),
            settings = DriveSyncManager.SettingsBackup("remoteEnc", settingsUpdatedAt = 999L),
            appPrefs = DriveSyncManager.AppPreferencesBackup(
                updatedAt = 999L,
                sortType = "Size",
                isAscending = true,
                folderSortType = "Name",
                albumDetailSortType = "Title",
                playlistDetailSortType = "Name",
                playbackSpeed = 1.0f,
                shareQrPlatform = "NETEASE",
                showHomePcSyncButton = false,
                bannedLyrics = listOf("remoteBan")
            )
        )

        val backupResult = DriveSyncManager.mergePayloads(local, remote, DriveSyncManager.SyncMode.MANUAL_BACKUP)
        assertEquals("Date", backupResult.appPrefs?.sortType)
        assertEquals(false, backupResult.appPrefs?.isAscending)
        assertEquals("Count", backupResult.appPrefs?.folderSortType)
        assertEquals("Track", backupResult.appPrefs?.albumDetailSortType)
        assertEquals("Date", backupResult.appPrefs?.playlistDetailSortType)
        assertNull(backupResult.appPrefs?.playbackSpeed)
        assertEquals("SPOTIFY", backupResult.appPrefs?.shareQrPlatform)
        assertEquals(true, backupResult.appPrefs?.showHomePcSyncButton)
        assertEquals("localEnc", backupResult.settings?.neteaseCookieEnc)
        assertTrue(backupResult.appPrefs?.bannedLyrics!!.containsAll(listOf("localBan", "remoteBan")))

        val localWithNewerTouch = local.copy(
            appPrefs = local.appPrefs!!.copy(updatedAt = 9_999L),
            settings = local.settings!!.copy(settingsUpdatedAt = 9_999L)
        )
        val restoreResult = DriveSyncManager.mergePayloads(localWithNewerTouch, remote, DriveSyncManager.SyncMode.MANUAL_RESTORE)
        assertEquals("Size", restoreResult.appPrefs?.sortType)
        assertEquals(true, restoreResult.appPrefs?.isAscending)
        assertEquals("Name", restoreResult.appPrefs?.folderSortType)
        assertEquals("Title", restoreResult.appPrefs?.albumDetailSortType)
        assertEquals("Name", restoreResult.appPrefs?.playlistDetailSortType)
        assertNull(restoreResult.appPrefs?.playbackSpeed)
        assertEquals("NETEASE", restoreResult.appPrefs?.shareQrPlatform)
        assertEquals(false, restoreResult.appPrefs?.showHomePcSyncButton)
        assertEquals("remoteEnc", restoreResult.settings?.neteaseCookieEnc)
        assertTrue(restoreResult.appPrefs?.bannedLyrics!!.containsAll(listOf("localBan", "remoteBan")))

        val autoSyncResult = DriveSyncManager.mergePayloads(local, remote, DriveSyncManager.SyncMode.AUTO_SYNC)
        assertNull(autoSyncResult.appPrefs?.playbackSpeed)
    }

    @Test
    fun autoEqParserSupportsGraphicAndParametricPresets() {
        val graphic = "GraphicEQ: 25 -2.0; 31 -2.0; 1000 3.0; 16000 -1.0"
        val gp = ParametricEqEngine.parseAutoEqText(graphic, "HD600")!!
        assertEquals("HD600", gp.name)
        assertEquals(10, gp.bandGainsDb.size)
        assertEquals(-2.0f, gp.bandGainsDb[0], 0.1f)
        assertEquals(3.0f, gp.bandGainsDb[5], 0.1f)
        assertEquals(-3.0f, gp.preampDb, 0.1f)

        val param = """
            Preamp: -4.5 dB
            Filter 1: ON PK Fc 1000 Hz Gain 4.5 dB Q 1.41
        """.trimIndent()
        val pp = ParametricEqEngine.parseAutoEqText(param, "Aria")!!
        assertEquals(-4.5f, pp.preampDb, 0.05f)
        assertEquals(4.5f, pp.bandGainsDb[5], 0.25f)

        val bassBoost = listOf(6.0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f)
        val shelfLow = ParametricEqEngine.evaluateCombinedResponseDb(bassBoost, 20f, shelfEnds = true)
        val peakLow = ParametricEqEngine.evaluateCombinedResponseDb(bassBoost, 20f, shelfEnds = false)
        assertTrue("Expected low-shelf to sustain boost at 20Hz more than peaking ($shelfLow vs $peakLow)", shelfLow > peakLow + 1.0f)
    }

    @Test
    fun allowedFolderFilterMatchesNestedRelativeAndExactSegment() {
        assertTrue(MusicUtils.isPathInAllowedFolders("/storage/emulated/0/Music/HiRes/song.flac", setOf("Music/HiRes")))
        assertTrue(MusicUtils.isPathInAllowedFolders("/storage/emulated/0/Download/HiRes/album/01.dsf", setOf("HiRes")))
        assertTrue(!MusicUtils.isPathInAllowedFolders("/storage/emulated/0/Music/Podcast/talk.mp3", setOf("Music/HiRes")))
        assertTrue(!MusicUtils.isPathInAllowedFolders("/storage/emulated/0/Notification/ding.ogg", setOf("Music")))
    }
}
