package com.auralis.app

import android.media.AudioFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AudioHeaderInspectorTest {

    @Test
    fun parsesFlacStreamInfoAndVorbisCommentsWithin64Kb() {
        val sampleRate = 96_000
        val channels = 2
        val bitDepth = 24
        val totalSamples = 96_000L * 10L // 10 seconds

        val streamInfo = ByteArray(34)
        // Bytes 10..17 pack: sampleRate(20) | (channels-1)(3) | (bitDepth-1)(5) | totalSamples(36)
        val packed = (sampleRate.toLong() shl 44) or
            (((channels - 1).toLong() and 0x7L) shl 41) or
            (((bitDepth - 1).toLong() and 0x1FL) shl 36) or
            (totalSamples and 0xFFFFFFFFFL)
        for (i in 0 until 8) {
            streamInfo[10 + i] = ((packed ushr ((7 - i) * 8)) and 0xFFL).toByte()
        }

        val vorbisOut = ByteArrayOutputStream()
        fun writeLe32(v: Int) {
            vorbisOut.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v).array())
        }
        val vendor = "Auralis".toByteArray(Charsets.UTF_8)
        writeLe32(vendor.size)
        vorbisOut.write(vendor)
        val comments = listOf(
            "TITLE=Starlight",
            "ARTIST=Echos",
            "ALBUM=Nightfall",
            "TRACKNUMBER=3/12",
            "DISCNUMBER=2",
            "REPLAYGAIN_TRACK_GAIN=-4.25 dB"
        )
        writeLe32(comments.size)
        for (c in comments) {
            val cb = c.toByteArray(Charsets.UTF_8)
            writeLe32(cb.size)
            vorbisOut.write(cb)
        }
        val vorbisBytes = vorbisOut.toByteArray()

        val flac = ByteArrayOutputStream()
        flac.write("fLaC".toByteArray(Charsets.US_ASCII))
        // STREAMINFO header (not last, type 0)
        flac.write(0x00)
        flac.write(0); flac.write(0); flac.write(34)
        flac.write(streamInfo)
        // VORBIS_COMMENT header (last, type 4)
        flac.write(0x84)
        flac.write((vorbisBytes.size ushr 16) and 0xFF)
        flac.write((vorbisBytes.size ushr 8) and 0xFF)
        flac.write(vorbisBytes.size and 0xFF)
        flac.write(vorbisBytes)

        val meta = AudioHeaderInspector.inspectBytes(flac.toByteArray(), "track.flac")
        assertNotNull(meta)
        meta!!
        assertEquals("FLAC", meta.codec)
        assertEquals(96_000, meta.sampleRate)
        assertEquals(24, meta.bitDepth)
        assertEquals(2, meta.channels)
        assertEquals(10_000L, meta.durationMs)
        assertEquals("Starlight", meta.title)
        assertEquals("Echos", meta.artist)
        assertEquals("Nightfall", meta.album)
        assertEquals(3, meta.trackNumber)
        assertEquals(2, meta.discNumber)
        assertEquals(-4.25f, meta.replayGain, 0.01f)
        assertTrue(meta.tagsParsed)
    }

    @Test
    fun parsesWavFmtAndDataDuration() {
        val sampleRate = 48_000
        val channels = 2
        val bitDepth = 24
        val byteRate = sampleRate * channels * (bitDepth / 8)
        val dataSize = byteRate * 5 // 5 seconds

        val bb = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        bb.put("RIFF".toByteArray(Charsets.US_ASCII))
        bb.putInt(36 + dataSize)
        bb.put("WAVE".toByteArray(Charsets.US_ASCII))
        bb.put("fmt ".toByteArray(Charsets.US_ASCII))
        bb.putInt(16)
        bb.putShort(1) // PCM
        bb.putShort(channels.toShort())
        bb.putInt(sampleRate)
        bb.putInt(byteRate)
        bb.putShort((channels * (bitDepth / 8)).toShort())
        bb.putShort(bitDepth.toShort())
        bb.put("data".toByteArray(Charsets.US_ASCII))
        bb.putInt(dataSize)

        val meta = AudioHeaderInspector.inspectBytes(bb.array(), "master.wav")
        assertNotNull(meta)
        meta!!
        assertEquals("WAV", meta.codec)
        assertEquals(48_000, meta.sampleRate)
        assertEquals(24, meta.bitDepth)
        assertEquals(2, meta.channels)
        assertEquals(5_000L, meta.durationMs)
    }

    @Test
    fun parsesMonkeysAudioHeader() {
        val bb = ByteBuffer.allocate(80).order(ByteOrder.LITTLE_ENDIAN)
        bb.put("MAC ".toByteArray(Charsets.US_ASCII))
        bb.putShort(3990.toShort()) // version 3.99
        bb.putShort(0)
        bb.putInt(52) // descriptorBytes
        // Header at offset 52
        bb.position(52)
        bb.putShort(2000) // compression
        bb.putShort(0) // formatFlags
        bb.putInt(73728) // blocksPerFrame
        bb.putInt(44100) // finalFrameBlocks
        bb.putInt(2) // totalFrames -> 73728 + 44100 = 117828 samples (~2671ms)
        bb.putShort(24) // bitsPerSample
        bb.putShort(2) // channels
        bb.putInt(44100) // sampleRate

        val meta = AudioHeaderInspector.inspectBytes(bb.array(), "album.ape")
        assertNotNull(meta)
        meta!!
        assertEquals("APE", meta.codec)
        assertEquals(44100, meta.sampleRate)
        assertEquals(24, meta.bitDepth)
        assertEquals(2, meta.channels)
        assertEquals((117828L * 1000L) / 44100L, meta.durationMs)
    }

    @Test
    fun parsesAlacMagicCookie() {
        val buf = ByteArray(96)
        "ftyp".toByteArray(Charsets.US_ASCII).copyInto(buf, 4)
        "M4A ".toByteArray(Charsets.US_ASCII).copyInto(buf, 8)
        "alac".toByteArray(Charsets.US_ASCII).copyInto(buf, 32)
        // Magic cookie inside second/sole alac box
        buf[32 + 13] = 24.toByte()
        buf[32 + 17] = 2.toByte()
        ByteBuffer.wrap(buf, 32 + 28, 4).order(ByteOrder.BIG_ENDIAN).putInt(96_000)

        val meta = AudioHeaderInspector.inspectBytes(buf, "song.m4a")
        assertNotNull(meta)
        meta!!
        assertEquals("ALAC", meta.codec)
        assertEquals(24, meta.bitDepth)
        assertEquals(2, meta.channels)
        assertEquals(96_000, meta.sampleRate)
    }

    @Test
    fun fallbackBitDepthNeverZeroForLosslessAndHonorsPcmEncoding() {
        assertEquals(24, AudioHeaderInspector.resolveFallbackBitDepth("x.flac", 0, AudioFormat.ENCODING_PCM_24BIT_PACKED))
        assertEquals(16, AudioHeaderInspector.resolveFallbackBitDepth("x.ape", 0, null))
        assertEquals(16, AudioHeaderInspector.resolveFallbackBitDepth("x.alac", 0, null))
        assertEquals(1, AudioHeaderInspector.resolveFallbackBitDepth("x.dsf", 0, null))
        assertEquals(0, AudioHeaderInspector.resolveFallbackBitDepth("x.mp3", 0, null))
    }
}
