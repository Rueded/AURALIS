package com.auralis.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartPlaylistEngineTest {

    private fun song(
        name: String,
        ext: String = "mp3",
        dateModified: Long = 100L,
        playCount: Int = 0,
        lastPlayed: Long = 0L,
        bitDepth: Int = 16,
        samplingRate: Int = 44100
    ) = Song(
        data = "/music/$name.$ext",
        id = name.hashCode().toLong(),
        title = name,
        artist = "Artist",
        album = "Album",
        duration = 180_000L,
        size = 5_000_000L,
        dateModified = dateModified,
        albumId = 1L,
        playCount = playCount,
        lastPlayed = lastPlayed,
        bitDepth = bitDepth,
        samplingRate = samplingRate
    )

    @Test
    fun recentlyAddedOrdersNewestFirstAndCapsAt40() {
        val lib = (1..50).map { i -> song("Track$i", dateModified = i * 10L) }
        val result = SmartPlaylistEngine.resolve(SmartPlaylistRule.RECENTLY_ADDED, lib)
        assertEquals(40, result.size)
        assertEquals("Track50", result.first().title)
        assertEquals("Track11", result.last().title)
    }

    @Test
    fun cdPureLosslessAndStudioMastersPartitionWithoutOverlap() {
        val lib = listOf(
            song("LossyMp3", ext = "mp3", bitDepth = 0, samplingRate = 44100),
            song("CdFlac", ext = "flac", bitDepth = 16, samplingRate = 44100),
            song("CdWav48", ext = "wav", bitDepth = 16, samplingRate = 48000),
            song("StudioApe", ext = "ape", bitDepth = 24, samplingRate = 96000),
            song("MasterDsd", ext = "dsf", bitDepth = 1, samplingRate = 2_822_400)
        )
        val cdLossless = SmartPlaylistEngine.resolve(SmartPlaylistRule.LOSSLESS_HIRES, lib)
        val masters = SmartPlaylistEngine.resolve(SmartPlaylistRule.STUDIO_MASTERS, lib)
        assertEquals(listOf("CdWav48", "CdFlac"), cdLossless.map { it.title })
        assertEquals(listOf("MasterDsd", "StudioApe"), masters.map { it.title })
        assertTrue(cdLossless.map { it.data }.intersect(masters.map { it.data }.toSet()).isEmpty())
        assertFalse(cdLossless.any { it.title == "LossyMp3" })
    }

    @Test
    fun mostPlayedAndForgottenGemsPartitionPlayCountsCleanly() {
        val lib = listOf(
            song("NeverHeardOld", dateModified = 10L, playCount = 0),
            song("NeverHeardNew", dateModified = 500L, playCount = 0),
            song("PlayedOnce", dateModified = 200L, playCount = 1, lastPlayed = 900L),
            song("HitSong", dateModified = 300L, playCount = 42, lastPlayed = 1000L)
        )
        val most = SmartPlaylistEngine.resolve(SmartPlaylistRule.MOST_PLAYED, lib)
        assertEquals(listOf("HitSong", "PlayedOnce"), most.map { it.title })

        val forgotten = SmartPlaylistEngine.resolve(SmartPlaylistRule.FORGOTTEN_GEMS, lib)
        assertEquals(listOf("NeverHeardOld", "NeverHeardNew"), forgotten.map { it.title })
        assertTrue(forgotten.all { it.playCount == 0 })
    }

    @Test
    fun expandedMixesFilterFavoritesMastersUnplayedLosslessAndDurations() {
        val lib = listOf(
            Song(
                data = "/music/short_fav.mp3", id = 1L, title = "ShortFav", artist = "A", album = "X",
                duration = 90_000L, size = 1000L, dateModified = 100L, albumId = 1L,
                isFavorite = true, playCount = 5, lastPlayed = 2000L, bitDepth = 16, samplingRate = 44100
            ),
            Song(
                data = "/music/master.flac", id = 2L, title = "Master", artist = "B", album = "Y",
                duration = 420_000L, size = 50000L, dateModified = 200L, albumId = 2L,
                isFavorite = false, playCount = 0, lastPlayed = 0L, bitDepth = 24, samplingRate = 192000
            ),
            Song(
                data = "/music/cd.flac", id = 3L, title = "CdFlac", artist = "C", album = "Z",
                duration = 240_000L, size = 20000L, dateModified = 300L, albumId = 3L,
                isFavorite = false, playCount = 2, lastPlayed = 1500L, bitDepth = 16, samplingRate = 44100
            )
        )

        assertEquals(listOf("ShortFav"), SmartPlaylistEngine.resolve(SmartPlaylistRule.FAVORITES_MIX, lib).map { it.title })
        assertEquals(listOf("ShortFav", "CdFlac"), SmartPlaylistEngine.resolve(SmartPlaylistRule.RECENT_ROTATION, lib).map { it.title })
        assertEquals(listOf("Master"), SmartPlaylistEngine.resolve(SmartPlaylistRule.STUDIO_MASTERS, lib).map { it.title })
        assertEquals(listOf("Master"), SmartPlaylistEngine.resolve(SmartPlaylistRule.UNPLAYED_LOSSLESS, lib).map { it.title })
        assertEquals(listOf("Master"), SmartPlaylistEngine.resolve(SmartPlaylistRule.LONG_SESSIONS, lib).map { it.title })
        assertEquals(listOf("ShortFav"), SmartPlaylistEngine.resolve(SmartPlaylistRule.QUICK_HITS, lib).map { it.title })
    }

    @Test
    fun exclusionFiltersDislikedTracksAndSeedsRotateDiscoveryMix() {
        val lib = (1..20).map { i -> song("Track$i", dateModified = i.toLong()) }
        val filtered = SmartPlaylistEngine.resolve(
            SmartPlaylistRule.RECENTLY_ADDED,
            lib,
            excludedPaths = setOf("/music/Track20.mp3", "/music/Track19.mp3")
        )
        assertFalse(filtered.any { it.title == "Track20" || it.title == "Track19" })
        assertEquals("Track18", filtered.first().title)

        val mixA = SmartPlaylistEngine.resolve(SmartPlaylistRule.DISCOVERY_MIX, lib, limit = 10, seed = 101L)
        val mixB = SmartPlaylistEngine.resolve(SmartPlaylistRule.DISCOVERY_MIX, lib, limit = 10, seed = 202L)
        assertEquals(10, mixA.size)
        assertEquals(10, mixB.size)
        assertFalse(mixA.map { it.title } == mixB.map { it.title })
    }
}
