package com.auralis.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DriveAndConnectSyncTest {

    @Test
    fun localSongResolverMatchesAcrossSdCardAndInternalStoragePaths() {
        val tabletSongs = listOf(
            Song(id = 1L, title = "停在那边", artist = "王艳薇", album = "Single", duration = 204000L, data = "/storage/emulated/0/Music/王艳薇 - 停在那边.flac"),
            Song(id = 2L, title = "Starlight", artist = "Muse", album = "BH&R", duration = 240000L, data = "/storage/emulated/0/Download/02_Starlight_Master.flac")
        )
        val resolver = DriveSyncManager.LocalSongResolver(tabletSongs)

        // Tier 1: exact path
        assertEquals(tabletSongs[0].data, resolver.resolve("/storage/emulated/0/Music/王艳薇 - 停在那边.flac")?.data)

        // Tier 2: SD card path -> matches internal storage via filename (even on legacy backups with no title/artist!)
        val fromSd = resolver.resolve("/storage/9CBE-25E1/Music/王艳薇 - 停在那边.flac")
        assertNotNull(fromSd)
        assertEquals(tabletSongs[0].data, fromSd!!.data)

        // Tier 3: different filename -> matches via normalized title + artist + duration
        val byMeta = resolver.resolve(
            path = "/storage/9CBE-25E1/Flac/Muse - Starlight.flac",
            fileName = "Muse - Starlight.flac",
            title = "Starlight",
            artist = "Muse",
            durationMs = 241000L
        )
        assertNotNull(byMeta)
        assertEquals(tabletSongs[1].data, byMeta!!.data)

        assertNull(resolver.resolve("/storage/9CBE-25E1/Music/NonExistent.flac"))
    }

    @Test
    fun mergePayloadsMergesCrossDevicePlaylistsAndHonorsDeletionTombstones() {
        val local = DriveSyncManager.BackupPayload(
            backedUpAt = 2000L,
            favorites = emptyList(),
            playHistory = emptyList(),
            playlists = listOf(
                DriveSyncManager.PlaylistBackup(
                    name = "Night Drive",
                    createdAt = 1000L,
                    songPaths = listOf("/storage/9CBE-25E1/Music/A.flac"),
                    tracks = listOf(DriveSyncManager.TrackFingerprint("/storage/9CBE-25E1/Music/A.flac", "A.flac", "A", "Art1", 200000L))
                )
            ),
            eqPresets = emptyList(),
            settings = null,
            deletedPlaylists = mapOf("Old List" to 1500L)
        )
        val remote = DriveSyncManager.BackupPayload(
            backedUpAt = 1800L,
            favorites = emptyList(),
            playHistory = emptyList(),
            playlists = listOf(
                DriveSyncManager.PlaylistBackup(
                    name = "Night Drive",
                    createdAt = 1000L,
                    songPaths = listOf("/storage/emulated/0/Music/A.flac", "/storage/emulated/0/Music/B.flac"),
                    tracks = listOf(
                        DriveSyncManager.TrackFingerprint("/storage/emulated/0/Music/A.flac", "A.flac", "A", "Art1", 200000L),
                        DriveSyncManager.TrackFingerprint("/storage/emulated/0/Music/B.flac", "B.flac", "B", "Art2", 180000L)
                    )
                ),
                DriveSyncManager.PlaylistBackup(
                    name = "Old List",
                    createdAt = 900L, // created BEFORE local tombstone 1500L -> must stay deleted!
                    songPaths = listOf("/storage/emulated/0/Music/C.flac")
                )
            ),
            eqPresets = emptyList(),
            settings = null
        )

        val merged = DriveSyncManager.mergePayloads(local, remote, DriveSyncManager.SyncMode.AUTO_SYNC)
        // Old List removed by tombstone, Night Drive merged cleanly with A.flac deduplicated across SD/internal + B.flac added!
        assertEquals(listOf("Night Drive"), merged.playlists.map { it.name })
        val mergedTracks = merged.playlists.first().tracks.orEmpty()
        assertEquals(2, mergedTracks.size)
        assertTrue(mergedTracks.any { it.fileName == "A.flac" })
        assertTrue(mergedTracks.any { it.fileName == "B.flac" })
    }

    @Test
    fun remoteConnectStatusAndCommandJsonRoundTrip() {
        val status = RemotePlaybackStatus(
            deviceName = "Galaxy Tab S9",
            title = "Nightcall",
            artist = "Kavinsky",
            album = "OutRun",
            fileName = "Nightcall.flac",
            isPlaying = true,
            positionMs = 45000L,
            durationMs = 258000L,
            volumePct = 72,
            queueIndex = 3,
            queueSize = 24,
            coverKey = "ab12cd34",
            streamAvailable = true,
            streamKey = "deadbeef1234",
            format = "flac",
            sampleRate = 192000,
            bitDepth = 24,
            bitRate = 5724000L,
            channels = 2
        )
        assertEquals(status, RemotePlaybackStatus.fromJson(status.toJson()))

        val cmd = RemoteCommandRequest(
            action = "handoff",
            positionMs = 45000L,
            volumePct = 80,
            fileName = "Nightcall.flac",
            title = "Nightcall",
            artist = "Kavinsky",
            album = "OutRun",
            durationMs = 258000L,
            streamUrl = "http://192.168.1.5:5001/auralis/remote/stream/deadbeef1234?token=abc",
            coverUrl = "http://192.168.1.5:5001/auralis/remote/cover/deadbeef1234?token=abc",
            format = "flac",
            sampleRate = 192000,
            bitDepth = 24,
            bitRate = 5724000L,
            channels = 2
        )
        assertEquals(cmd, RemoteCommandRequest.fromJson(cmd.toJson()))
    }
}
