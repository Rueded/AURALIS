package com.auralis.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.charset.Charset

class CueSheetParserTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun parsesTimestampAt75FramesPerSecond() {
        assertEquals(0L, CueSheetParser.parseTimestampMs("00:00:00"))
        assertEquals(61_000L, CueSheetParser.parseTimestampMs("01:01:00"))
        assertEquals(500L, CueSheetParser.parseTimestampMs("00:00:37")!! / 1 + 7) // 37 * 1000 / 75 = 493ms
        assertEquals(493L, CueSheetParser.parseTimestampMs("00:00:37"))
        assertNull(CueSheetParser.parseTimestampMs("invalid"))
    }

    @Test
    fun parsesSingleFileCueTracksAndFallbackArtist() {
        val cue = """
            REM GENRE Lossless
            PERFORMER "Album Artist"
            TITLE "Album Name"
            FILE "concert.flac" WAVE
              TRACK 01 AUDIO
                TITLE "Opening"
                INDEX 01 00:00:00
              TRACK 02 AUDIO
                TITLE "Encore"
                PERFORMER "Guest Vocal"
                INDEX 01 03:20:00
        """.trimIndent()

        val tracks = CueSheetParser.parseCueContent(cue)
        assertEquals(2, tracks.size)
        assertEquals("Opening", tracks[0].title)
        assertEquals("Album Artist", tracks[0].performer)
        assertEquals(0L, tracks[0].startMs)
        assertEquals(200_000L, tracks[0].endMs)
        assertEquals("Encore", tracks[1].title)
        assertEquals("Guest Vocal", tracks[1].performer)
        assertEquals(200_000L, tracks[1].startMs)
        assertEquals(0L, tracks[1].endMs) // Last track extends to EOF
    }

    @Test
    fun cueKeyHelpersRoundTripCleanly() {
        val key = CueSheetParser.buildCueKey("/storage/music/album.flac", 3)
        assertTrue(CueSheetParser.isCueTrack(key))
        assertEquals("/storage/music/album.flac", CueSheetParser.sourcePath(key))
        assertFalse(CueSheetParser.isCueTrack("/storage/music/single.flac"))
    }

    @Test
    fun autoDetectsUtf8BomAndLegacyGb18030CueFiles() {
        val utf8File = tempFolder.newFile("utf8_bom.cue")
        val utf8Bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) +
            "TITLE \"中文专辑\"".toByteArray(Charsets.UTF_8)
        utf8File.writeBytes(utf8Bom)
        assertEquals("TITLE \"中文专辑\"", CueSheetParser.readTextAutoCharset(utf8File))

        val gbFile = tempFolder.newFile("gb.cue")
        gbFile.writeBytes("TITLE \"陈奕迅\"".toByteArray(Charset.forName("GB18030")))
        assertEquals("TITLE \"陈奕迅\"", CueSheetParser.readTextAutoCharset(gbFile))
    }
}
