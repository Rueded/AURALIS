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
}
