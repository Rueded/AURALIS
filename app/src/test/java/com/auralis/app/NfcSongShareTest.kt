package com.auralis.app

import android.content.Intent
import android.nfc.NdefMessage
import android.nfc.NdefRecord
import android.nfc.NfcAdapter
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NfcSongShareTest {

    @Test
    fun type4HceApduReadsChunkedNdefMessageAndDecodesRoundtrip() {
        val original = NfcTrackSharePayload(
            title = "Hotel California",
            artist = "Eagles",
            album = "Hotel California",
            platform = ShareQrPlatform.SPOTIFY,
            url = "https://open.spotify.com/search/Hotel%20California%20Eagles",
            specLabel = "FLAC · 96kHz · 24-bit"
        )
        val outgoingNdef = NfcSongShareManager.buildNdefMessage(original, includeAuralisRecord = true)
        val rawNdefBytes = outgoingNdef.toByteArray()

        val session = Type4NdefTagSession { rawNdefBytes }

        // 1. READ before SELECT must fail
        val badRead = session.processApdu(byteArrayOf(0x00, 0xB0.toByte(), 0x00, 0x00, 0x02))
        assertArrayEquals(byteArrayOf(0x69, 0x86.toByte()), badRead)

        // 2. SELECT NDEF Tag Application AID (D2760000850101)
        val selectAid = byteArrayOf(
            0x00, 0xA4.toByte(), 0x04, 0x00, 0x07,
            0xD2.toByte(), 0x76, 0x00, 0x00, 0x85.toByte(), 0x01, 0x01, 0x00
        )
        assertArrayEquals(byteArrayOf(0x90.toByte(), 0x00), session.processApdu(selectAid))

        // 3. SELECT Capability Container (E103) and read CC
        val selectCc = byteArrayOf(0x00, 0xA4.toByte(), 0x00, 0x0C, 0x02, 0xE1.toByte(), 0x03)
        assertArrayEquals(byteArrayOf(0x90.toByte(), 0x00), session.processApdu(selectCc))
        val readCc = session.processApdu(byteArrayOf(0x00, 0xB0.toByte(), 0x00, 0x00, 0x0F))
        assertEquals(17, readCc.size) // 15 CC bytes + 90 00
        assertEquals(0x90.toByte(), readCc[15])
        assertEquals(0x00.toByte(), readCc[16])

        // 4. SELECT NDEF File (E104)
        val selectNdef = byteArrayOf(0x00, 0xA4.toByte(), 0x00, 0x0C, 0x02, 0xE1.toByte(), 0x04)
        assertArrayEquals(byteArrayOf(0x90.toByte(), 0x00), session.processApdu(selectNdef))

        // 5. Read 2-byte NLEN header
        val nlenResp = session.processApdu(byteArrayOf(0x00, 0xB0.toByte(), 0x00, 0x00, 0x02))
        assertEquals(4, nlenResp.size)
        val nlen = ((nlenResp[0].toInt() and 0xFF) shl 8) or (nlenResp[1].toInt() and 0xFF)
        assertEquals(rawNdefBytes.size, nlen)

        // 6. Read full NDEF payload in small 32-byte chunks
        val assembled = ByteArray(nlen)
        var pos = 0
        while (pos < nlen) {
            val fileOffset = 2 + pos
            val p1 = ((fileOffset ushr 8) and 0xFF).toByte()
            val p2 = (fileOffset and 0xFF).toByte()
            val chunk = session.processApdu(byteArrayOf(0x00, 0xB0.toByte(), p1, p2, 32))
            assertEquals(0x90.toByte(), chunk[chunk.size - 2])
            assertEquals(0x00.toByte(), chunk[chunk.size - 1])
            val dataLen = chunk.size - 2
            System.arraycopy(chunk, 0, assembled, pos, dataLen)
            pos += dataLen
        }
        assertArrayEquals(rawNdefBytes, assembled)

        val parsed = NfcSongShareManager.parseNdefMessage(NdefMessage(assembled))
        assertNotNull(parsed)
        assertEquals("Hotel California", parsed!!.title)
        assertEquals("Eagles", parsed.artist)
        assertEquals(ShareQrPlatform.SPOTIFY, parsed.platform)
        assertEquals("FLAC · 96kHz · 24-bit", parsed.specLabel)
    }

    @Test
    fun parsesUriOnlyTagFallbackForSmallStickersAndUnknownPhones() {
        val uriOnly = NdefMessage(
            arrayOf(NdefRecord.createUri("https://music.163.com/#/search/m/?s=%E4%B8%83%E9%87%8C%E9%A6%99%20%E5%91%A8%E6%9D%B0%E4%BC%A6"))
        )
        val parsed = NfcSongShareManager.parseNdefMessage(uriOnly)
        assertNotNull(parsed)
        assertEquals(ShareQrPlatform.NETEASE, parsed!!.platform)
        assertTrue(parsed.resolvedUrl().contains("music.163.com"))

        // Also test handleNfcIntent end-to-end
        NfcSongShareManager.consumeReceivedTrack()
        val intent = Intent(NfcAdapter.ACTION_NDEF_DISCOVERED).apply {
            putExtra(NfcAdapter.EXTRA_NDEF_MESSAGES, arrayOf(uriOnly))
        }
        assertTrue(NfcSongShareManager.handleNfcIntent(intent))
        assertNotNull(NfcSongShareManager.pendingReceivedTrack.value)
        NfcSongShareManager.consumeReceivedTrack()
        assertFalse(NfcSongShareManager.handleNfcIntent(Intent(Intent.ACTION_MAIN)))
    }

    @Test
    fun idleHceSessionRejectsAllReadsAndPassiveModeIgnoresNonMusicLinks() {
        // When no share card is active, HCE returns empty bytes -> Type 4 APDU rejects with 6A82 (never serves GitHub!)
        val idleSession = Type4NdefTagSession { ByteArray(0) }
        val selectAid = byteArrayOf(
            0x00, 0xA4.toByte(), 0x04, 0x00, 0x07,
            0xD2.toByte(), 0x76, 0x00, 0x00, 0x85.toByte(), 0x01, 0x01, 0x00
        )
        assertArrayEquals(byteArrayOf(0x6A, 0x82.toByte()), idleSession.processApdu(selectAid))
        assertEquals(0, NfcSongShareManager.buildOutgoingNdefBytes().size)

        // Passive foreground reader must silently ignore non-music websites
        val randomWebMsg = NdefMessage(arrayOf(NdefRecord.createUri("https://example.com/menu")))
        assertEquals(null, NfcSongShareManager.parseNdefMessage(randomWebMsg, strictMusicOnly = true))

        // While accepting real music links
        val spotifyMsg = NdefMessage(arrayOf(NdefRecord.createUri("https://open.spotify.com/search/Time%20Pink%20Floyd")))
        val parsed = NfcSongShareManager.parseNdefMessage(spotifyMsg, strictMusicOnly = true)
        assertNotNull(parsed)
        assertEquals(ShareQrPlatform.SPOTIFY, parsed!!.platform)
    }

    @Test
    fun type4ApduPreservesCardRecipeLyricsAndThemeMode() {
        val recipePayload = NfcTrackSharePayload(
            title = "你走之后",
            artist = "里里",
            album = "夜色",
            platform = ShareQrPlatform.NETEASE,
            url = "https://music.163.com/#/song?id=123456",
            specLabel = "FLAC · 192kHz · 24-bit",
            cardMode = "LYRICS",
            bgStyle = "OBSIDIAN",
            lyrics = listOf("星河坠落的时候", "风也停在旧街口"),
            lyricTranslations = listOf("When galaxies fall", "")
        )
        val rawBytes = NfcSongShareManager.buildNdefMessage(recipePayload, includeAuralisRecord = true).toByteArray()
        val parsed = NfcSongShareManager.parseNdefMessage(NdefMessage(rawBytes))
        assertNotNull(parsed)
        assertEquals("LYRICS", parsed!!.cardMode)
        assertEquals("OBSIDIAN", parsed.bgStyle)
        assertEquals(listOf("星河坠落的时候", "风也停在旧街口"), parsed.lyrics)
        assertEquals(listOf("When galaxies fall", ""), parsed.lyricTranslations)
        assertEquals("FLAC · 192kHz · 24-bit", parsed.specLabel)
    }

    @Test
    fun localLibraryMatcherPrefersExactTitleAndArtistOverPartialHits() {
        val songs = listOf(
            Song(data = "/music/a.flac", id = 1L, title = "Time (Live)", artist = "Unknown", duration = 200_000L),
            Song(data = "/music/b.flac", id = 2L, title = "Time [FLAC 24-bit]", artist = "Pink Floyd", duration = 413_000L),
            Song(data = "/music/c.flac", id = 3L, title = "ELECTROSOULS", artist = "HARDX/NX!ZE", duration = 185_000L)
        )
        val match1 = NfcSongShareManager.findLocalLibraryMatch(
            songs,
            NfcTrackSharePayload(title = "Time", artist = "Pink Floyd")
        )
        assertNotNull(match1)
        assertEquals("/music/b.flac", match1!!.data)

        val match2 = NfcSongShareManager.findLocalLibraryMatch(
            songs,
            NfcTrackSharePayload(title = "ELECTROSOULS (Explicit)", artist = "HARDX")
        )
        assertNotNull(match2)
        assertEquals("/music/c.flac", match2!!.data)

        val noMatch = NfcSongShareManager.findLocalLibraryMatch(
            songs,
            NfcTrackSharePayload(title = "Completely Different Track", artist = "Nobody")
        )
        assertEquals(null, noMatch)
    }
}
