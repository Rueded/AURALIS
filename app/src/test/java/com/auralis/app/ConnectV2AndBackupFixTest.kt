package com.auralis.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ConnectV2AndBackupFixTest {

    @Test
    fun legacyPreV16DriveBackupJsonWithMissingFavoriteFieldsMergesWithoutNpe() {
        // Exact shape of a 2026-12-22 v15 backup JSON: FavoriteEntry lacks fileName, title, artist, durationMs
        val legacyJson = """
            {
              "backedUpAt": 1797931320000,
              "favorites": [
                {
                  "path": "/storage/emulated/0/Music/Amnesia.flac",
                  "isFavorite": true,
                  "playCount": 12,
                  "lastPlayed": 1797900000000
                }
              ],
              "playHistory": [
                { "id": 1, "songPath": "/storage/emulated/0/Music/Amnesia.flac", "timestamp": 1797900000000 }
              ],
              "playlists": [
                {
                  "name": "Late Night",
                  "createdAt": 1797800000000,
                  "songPaths": ["/storage/emulated/0/Music/Amnesia.flac"]
                }
              ],
              "eqPresets": [
                { "id": 1, "name": "Warm", "bandLevels": "0,0,0,0,0,0,0,0,0,0" }
              ],
              "settings": {
                "neteaseCookieEnc": "enc_cookie"
              }
            }
        """.trimIndent()

        val remote = DriveSyncManager.parsePayloadJson(legacyJson)
        assertNotNull(remote)
        assertEquals("Amnesia.flac", remote!!.favorites[0].fileName)
        assertEquals("", remote.favorites[0].title)
        assertEquals("", remote.favorites[0].artist)

        val local = DriveSyncManager.BackupPayload(
            backedUpAt = 1798700000000L,
            favorites = listOf(
                DriveSyncManager.FavoriteEntry(
                    path = "/storage/AAAA-BBBB/Music/Amnesia.flac",
                    isFavorite = false,
                    playCount = 5,
                    lastPlayed = 1798000000000L,
                    fileName = "Amnesia.flac",
                    title = "Amnesia",
                    artist = "SNI",
                    durationMs = 253000L
                )
            ),
            playHistory = emptyList(),
            playlists = emptyList(),
            eqPresets = emptyList(),
            settings = DriveSyncManager.SettingsBackup(neteaseCookieEnc = "", settingsUpdatedAt = 0L)
        )

        val merged = DriveSyncManager.mergePayloads(local, remote, DriveSyncManager.SyncMode.MANUAL_BACKUP)
        assertEquals(1, merged.favorites.size)
        assertTrue(merged.favorites[0].isFavorite)
        assertEquals(12, merged.favorites[0].playCount)
        assertEquals(1, merged.playlists.size)
        assertEquals("Late Night", merged.playlists[0].name)
    }

    @Test
    fun connectV2StatusQueueLibraryAndCommandRoundTripCleanly() {
        val status = RemotePlaybackStatus(
            deviceName = "Pixel 9",
            title = "Amnesia",
            artist = "SNI",
            volumePct = 40,
            volumeStep = 6,
            volumeMaxStep = 15,
            shuffleMode = true,
            repeatMode = 2,
            queueIndex = 3,
            queueSize = 24,
            streamAvailable = true,
            streamKey = "abc123def456"
        )
        val parsedStatus = RemotePlaybackStatus.fromJson(status.toJson())
        assertEquals(6, parsedStatus.volumeStep)
        assertEquals(15, parsedStatus.volumeMaxStep)
        assertTrue(parsedStatus.shuffleMode)
        assertEquals(2, parsedStatus.repeatMode)

        val queue = RemoteQueueSnapshot(
            currentIndex = 1,
            totalSize = 2,
            items = listOf(
                RemoteTrackItem(title = "A", artist = "X", fileName = "a.flac", streamKey = "k1", queueIndex = 0),
                RemoteTrackItem(title = "B", artist = "Y", fileName = "b.flac", streamKey = "k2", queueIndex = 1)
            )
        )
        val parsedQueue = RemoteQueueSnapshot.fromJson(queue.toJson())
        assertEquals(1, parsedQueue.currentIndex)
        assertEquals(2, parsedQueue.items.size)
        assertEquals("k2", parsedQueue.items[1].streamKey)

        val handoffQueueCmd = RemoteCommandRequest(
            action = "handoff_queue",
            positionMs = 15_000L,
            items = queue.items,
            startIndex = 1
        )
        val parsedCmd = RemoteCommandRequest.fromJson(handoffQueueCmd.toJson())
        assertEquals("handoff_queue", parsedCmd.action)
        assertEquals(2, parsedCmd.items.size)
        assertEquals(1, parsedCmd.startIndex)
    }

    @Test
    fun nfcPairPayloadRoundTripsJsonBytes() {
        val payload = NfcSongShareManager.NfcPairPayload(
            deviceId = "dev-99",
            deviceName = "SM-S908E",
            ip = "192.168.1.88",
            port = 5001,
            token = "abcdef0123456789"
        )
        val parsed = NfcSongShareManager.NfcPairPayload.fromJsonBytes(payload.toJsonBytes())
        assertNotNull(parsed)
        assertEquals("dev-99", parsed!!.deviceId)
        assertEquals("192.168.1.88", parsed.ip)
        assertEquals("abcdef0123456789", parsed.token)
    }

    @Test
    fun crossDeviceHistoryMergeSumsPlaysAndDurationsWithoutDoubleCountingAcrossDifferentPaths() {
        val phonePath = "/storage/emulated/0/Music/Nocturne.flac"
        val tabletPath = "/storage/ABCD-1234/Audio/Nocturne.flac"

        val phone = DriveSyncManager.BackupPayload(
            backedUpAt = 1_798_700_000_000L,
            favorites = listOf(
                DriveSyncManager.FavoriteEntry(
                    path = phonePath,
                    isFavorite = true,
                    playCount = 2,
                    lastPlayed = 2_000L,
                    fileName = "Nocturne.flac"
                )
            ),
            playHistory = listOf(
                PlayHistory(songPath = phonePath, timestamp = 1_000L, durationListened = 180_000L),
                PlayHistory(songPath = phonePath, timestamp = 2_000L, durationListened = 200_000L)
            ),
            playlists = emptyList(),
            eqPresets = emptyList(),
            settings = null
        )

        val tablet = DriveSyncManager.BackupPayload(
            backedUpAt = 1_798_700_100_000L,
            favorites = listOf(
                DriveSyncManager.FavoriteEntry(
                    path = tabletPath,
                    isFavorite = false,
                    playCount = 2,
                    lastPlayed = 3_000L,
                    fileName = "Nocturne.flac"
                )
            ),
            playHistory = listOf(
                // Already synced event with a different device path — MUST dedup (not double-counted!)
                PlayHistory(songPath = tabletPath, timestamp = 2_000L, durationListened = 200_000L),
                // New listen on tablet — MUST be summed!
                PlayHistory(songPath = tabletPath, timestamp = 3_000L, durationListened = 240_000L)
            ),
            playlists = emptyList(),
            eqPresets = emptyList(),
            settings = null
        )

        val merged = DriveSyncManager.mergePayloads(phone, tablet, DriveSyncManager.SyncMode.AUTO_SYNC)
        // 3 distinct listens across both devices: 1_000, 2_000, 3_000
        assertEquals(3, merged.playHistory.size)
        assertEquals(620_000L, merged.playHistory.sumOf { it.durationListened })
        assertEquals(1, merged.favorites.size)
        assertEquals(3, merged.favorites[0].playCount)
        assertEquals(3_000L, merged.favorites[0].lastPlayed)

        // Repeated sync must remain idempotent (still 3 listens, 620_000 ms)
        val mergedAgain = DriveSyncManager.mergePayloads(merged, tablet, DriveSyncManager.SyncMode.AUTO_SYNC)
        assertEquals(3, mergedAgain.playHistory.size)
        assertEquals(620_000L, mergedAgain.playHistory.sumOf { it.durationListened })
        assertEquals(3, mergedAgain.favorites[0].playCount)
    }

    @Test
    fun safePlaybackUriPreservesPercentHashAndQuestionMarkFilenames() {
        val percentPath = "/storage/emulated/0/Music/ChiliChill乐团,三Z-STUDIO,HOYO-MiX - 1% Battery Girl 低电量女孩.flac"
        val hashPath = "/storage/emulated/0/Music/No.#1 C# Minor?.flac"
        val streamUrl = "http://192.168.1.10:5001/auralis/remote/stream/abc?token=xyz"

        val u1 = PlaybackService.toSafePlaybackUri(percentPath)
        assertEquals("file", u1.scheme)
        assertEquals(percentPath, u1.path)

        val u2 = PlaybackService.toSafePlaybackUri(hashPath)
        assertEquals("file", u2.scheme)
        assertEquals(hashPath, u2.path)

        val u3 = PlaybackService.toSafePlaybackUri(streamUrl)
        assertEquals("http", u3.scheme)
        assertEquals(streamUrl, u3.toString())
    }
}
