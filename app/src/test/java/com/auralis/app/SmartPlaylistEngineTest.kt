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
    fun losslessShowcaseIncludesFlacApeDsdAndHiResAndOrdersBySampleRate() {
        val lib = listOf(
            song("LossyMp3", ext = "mp3", bitDepth = 0, samplingRate = 44100),
            song("CdFlac", ext = "flac", bitDepth = 16, samplingRate = 44100),
            song("StudioApe", ext = "ape", bitDepth = 24, samplingRate = 96000),
            song("MasterDsd", ext = "dsf", bitDepth = 1, samplingRate = 2_822_400)
        )
        val result = SmartPlaylistEngine.resolve(SmartPlaylistRule.LOSSLESS_HIRES, lib)
        assertEquals(listOf("MasterDsd", "StudioApe", "CdFlac"), result.map { it.title })
        assertFalse(result.any { it.title == "LossyMp3" })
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
}
