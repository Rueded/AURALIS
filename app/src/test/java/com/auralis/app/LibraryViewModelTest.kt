package com.auralis.app

import org.junit.Assert.assertEquals
import org.junit.Test

class LibraryViewModelTest {

    private fun song(
        title: String,
        track: Int = 0,
        disc: Int = 1,
        rate: Int = 44100,
        bits: Int = 16
    ) = Song(
        data = "/music/$title.flac",
        id = title.hashCode().toLong(),
        title = title,
        artist = "Artist",
        album = "Album",
        duration = 120_000L,
        size = 10_000_000L,
        dateModified = 1000L,
        albumId = 1L,
        bitDepth = bits,
        samplingRate = rate,
        trackNumber = track,
        discNumber = disc
    )

    @Test
    fun sortsByTrackAndDiscOrderCleanly() {
        val list = listOf(
            song("Disc2Track1", track = 1, disc = 2),
            song("Disc1Track3", track = 3, disc = 1),
            song("Disc1Track1", track = 1, disc = 1)
        )
        val sorted = LibrarySorting.sortSongsList(list, "Track", ascending = true)
        assertEquals(listOf("Disc1Track1", "Disc1Track3", "Disc2Track1"), sorted.map { it.title })
    }

    @Test
    fun findsCaseInsensitiveDuplicatesAcrossFormats() {
        val list = listOf(
            song("Night"),
            song("  night "),
            song("Dawn")
        )
        val dups = LibrarySorting.findDuplicateGroups(list)
        assertEquals(1, dups.size)
        assertEquals(2, dups.first().size)
    }
}
