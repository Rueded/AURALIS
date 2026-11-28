package com.auralis.app

import androidx.media3.common.C
import androidx.media3.decoder.DecoderInputBuffer
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.TrackOutput
import androidx.media3.common.Format
import androidx.media3.common.DataReader
import androidx.media3.common.util.ParsableByteArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

class DsdAudioTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun testDsfParseHeaderAndTags() {
        val f = tmp.newFile("test_dsd64.dsf")
        val blockSize = 4096
        val channels = 2
        val dataBytes = blockSize * channels
        val sampleRate = 2_822_400
        val samplesPerCh = (blockSize * 8L)

        // ID3v2.3 tag with TIT2="DSD Song" & TPE1="Tester"
        val tit2Text = byteArrayOf(0x03) + "DSD Song".toByteArray(Charsets.UTF_8)
        val tpe1Text = byteArrayOf(0x03) + "Tester".toByteArray(Charsets.UTF_8)
        val id3Body = ByteBuffer.allocate(20 + tit2Text.size + tpe1Text.size).apply {
            put("TIT2".toByteArray(Charsets.US_ASCII))
            putInt(tit2Text.size)
            putShort(0)
            put(tit2Text)
            put("TPE1".toByteArray(Charsets.US_ASCII))
            putInt(tpe1Text.size)
            putShort(0)
            put(tpe1Text)
        }.array()
        val id3Total = ByteBuffer.allocate(10 + id3Body.size).apply {
            put("ID3".toByteArray(Charsets.US_ASCII))
            put(3.toByte())
            put(0.toByte())
            put(0.toByte())
            val s = id3Body.size
            put(((s shr 21) and 0x7F).toByte())
            put(((s shr 14) and 0x7F).toByte())
            put(((s shr 7) and 0x7F).toByte())
            put((s and 0x7F).toByte())
            put(id3Body)
        }.array()

        val metadataOffset = 28L + 52L + 12L + dataBytes
        val totalFileSize = metadataOffset + id3Total.size

        val buf = ByteBuffer.allocate(totalFileSize.toInt()).order(ByteOrder.LITTLE_ENDIAN)
        // DSD chunk (28 bytes)
        buf.put("DSD ".toByteArray(Charsets.US_ASCII))
        buf.putLong(28L)
        buf.putLong(totalFileSize)
        buf.putLong(metadataOffset)
        // fmt chunk (52 bytes)
        buf.put("fmt ".toByteArray(Charsets.US_ASCII))
        buf.putLong(52L)
        buf.putInt(1) // format version
        buf.putInt(0) // format id (raw DSD)
        buf.putInt(2) // stereo
        buf.putInt(channels)
        buf.putInt(sampleRate)
        buf.putInt(1) // LSB-first
        buf.putLong(samplesPerCh)
        buf.putInt(blockSize)
        buf.putInt(0)
        // data chunk
        buf.put("data".toByteArray(Charsets.US_ASCII))
        buf.putLong(12L + dataBytes)
        buf.put(ByteArray(dataBytes) { 0x55.toByte() })
        buf.put(id3Total)

        f.writeBytes(buf.array())

        val hdr = DsdParser.parseHeader(f.absolutePath)
        assertNotNull(hdr)
        assertFalse(hdr!!.isDff)
        assertTrue(hdr.isLsbFirst)
        assertEquals(2, hdr.channelCount)
        assertEquals(sampleRate, hdr.sampleRate)
        assertEquals(4096, hdr.blockSizePerChannel)
        assertEquals(92L, hdr.dataOffset)
        assertEquals(dataBytes.toLong(), hdr.dataSize)
        assertEquals("DSD64", hdr.dsdLevelLabel)

        val tags = DsdParser.readTags(f.absolutePath)
        assertNotNull(tags)
        assertEquals("DSD Song", tags!!.title)
        assertEquals("Tester", tags.artist)
    }

    @Test
    fun testDffParseHeaderAndDstRejection() {
        val f = tmp.newFile("test_dsd128.dff")
        // Build minimal FRM8 -> DSD  with PROP(SND -> FS, CHNL, CMPR="DSD ") and DSD data chunk
        val fsChunk = ByteBuffer.allocate(16).apply {
            put("FS  ".toByteArray(Charsets.US_ASCII)); putLong(4L); putInt(5_644_800)
        }.array()
        val chnlChunk = ByteBuffer.allocate(14).apply {
            put("CHNL".toByteArray(Charsets.US_ASCII)); putLong(2L); putShort(2)
        }.array()
        val cmprChunk = ByteBuffer.allocate(16).apply {
            put("CMPR".toByteArray(Charsets.US_ASCII)); putLong(4L); put("DSD ".toByteArray(Charsets.US_ASCII))
        }.array()
        val propPayloadSize = 4L + fsChunk.size + chnlChunk.size + cmprChunk.size
        val dsdPayload = ByteArray(1024) { 0x69.toByte() }
        val frmPayloadSize = 4L + (12L + propPayloadSize) + (12L + dsdPayload.size)

        val out = ByteBuffer.allocate(12 + frmPayloadSize.toInt()).apply {
            put("FRM8".toByteArray(Charsets.US_ASCII))
            putLong(frmPayloadSize)
            put("DSD ".toByteArray(Charsets.US_ASCII))
            put("PROP".toByteArray(Charsets.US_ASCII))
            putLong(propPayloadSize)
            put("SND ".toByteArray(Charsets.US_ASCII))
            put(fsChunk)
            put(chnlChunk)
            put(cmprChunk)
            put("DSD ".toByteArray(Charsets.US_ASCII))
            putLong(dsdPayload.size.toLong())
            put(dsdPayload)
        }
        f.writeBytes(out.array())

        val hdr = DsdParser.parseHeader(f.absolutePath)
        assertNotNull(hdr)
        assertTrue(hdr!!.isDff)
        assertFalse(hdr.isLsbFirst)
        assertFalse(hdr.isCompressedDst)
        assertEquals(5_644_800, hdr.sampleRate)
        assertEquals(2, hdr.channelCount)
        assertEquals("DSD128", hdr.dsdLevelLabel)
    }

    @Test
    fun testDsdDecoderDoPAndFirPcm24() {
        // Test DoP v1.1 packing on LSB-first DSF input
        val dopDecoder = DsdDecoder(
            isDff = false,
            isLsbFirst = true,
            blockSizePerChannel = 4,
            channelCount = 2,
            dsdSampleRate = 2_822_400,
            outputSampleRate = 176_400,
            outputEncoding = C.ENCODING_PCM_24BIT,
            isDop = true
        )
        val inBuf = dopDecoder.dequeueInputBuffer()!!
        // Ch0: 0x80 (LSB-first -> reversed 0x01), 0x40 (reversed 0x02), ...
        // Ch1: 0x01 (reversed 0x80), 0x02 (reversed 0x40), ...
        inBuf.data = ByteBuffer.wrap(
            byteArrayOf(
                0x80.toByte(), 0x40.toByte(), 0x80.toByte(), 0x40.toByte(),
                0x01.toByte(), 0x02.toByte(), 0x01.toByte(), 0x02.toByte()
            )
        )
        inBuf.timeUs = 0L
        dopDecoder.queueInputBuffer(inBuf)
        var outBuf = dopDecoder.dequeueOutputBuffer()
        var tries = 0
        while (outBuf == null && tries++ < 50) {
            Thread.sleep(5)
            outBuf = dopDecoder.dequeueOutputBuffer()
        }
        assertNotNull(outBuf)
        val outData = outBuf!!.data!!
        val bytes = ByteArray(outData.remaining())
        outData.get(bytes)
        outBuf.release()
        // 2 output frames * 2 channels * 3 bytes = 12 bytes
        assertEquals(12, bytes.size)
        // Frame 0 marker = 0x05: Ch0 = [second=0x02, first=0x01, marker=0x05], Ch1 = [second=0x40, first=0x80, marker=0x05]
        assertEquals(0x02.toByte(), bytes[0])
        assertEquals(0x01.toByte(), bytes[1])
        assertEquals(0x05.toByte(), bytes[2])
        assertEquals(0x40.toByte(), bytes[3])
        assertEquals(0x80.toByte(), bytes[4])
        assertEquals(0x05.toByte(), bytes[5])
        // Frame 1 marker alternates to 0xFA
        assertEquals(0xFA.toByte(), bytes[8])
        assertEquals(0xFA.toByte(), bytes[11])
        dopDecoder.release()

        // Test 64-Tap FIR 24-bit PCM decimation on all-1s DSD (full positive) vs 0x55 (silence)
        val pcmDecoder = DsdDecoder(
            isDff = true,
            isLsbFirst = false,
            blockSizePerChannel = 4096,
            channelCount = 2,
            dsdSampleRate = 2_822_400,
            outputSampleRate = 88_200,
            outputEncoding = C.ENCODING_PCM_24BIT,
            isDop = false
        )
        val pcmIn = pcmDecoder.dequeueInputBuffer()!!
        pcmIn.data = ByteBuffer.wrap(ByteArray(256) { 0xFF.toByte() })
        pcmIn.timeUs = 0L
        pcmDecoder.queueInputBuffer(pcmIn)
        var pcmOut = pcmDecoder.dequeueOutputBuffer()
        var pcmTries = 0
        while (pcmOut == null && pcmTries++ < 50) {
            Thread.sleep(5)
            pcmOut = pcmDecoder.dequeueOutputBuffer()
        }
        assertNotNull(pcmOut)
        val pcmData = pcmOut!!.data!!
        // 256 / 2 ch = 128 bytes/ch; step = 4 bytes -> 32 frames * 2 ch * 3 bytes = 192 bytes
        assertEquals(192, pcmData.remaining())
        // Last frame (after 64-tap window fills) should settle near +0.70 full-scale (~5.8M in 24-bit signed)
        pcmData.position(192 - 6)
        val b0 = pcmData.get().toInt() and 0xFF
        val b1 = pcmData.get().toInt() and 0xFF
        val b2 = pcmData.get().toInt()
        pcmOut.release()
        val s24 = b0 or (b1 shl 8) or (b2 shl 16)
        assertTrue("Expected strong positive 24-bit PCM sample, got $s24", s24 > 5_000_000 && s24 < 8_388_607)
        pcmDecoder.release()
    }

    @Test
    fun testDsd64ThirdOrderSineWithPartialReadsProducesCleanAudio() {
        // Generate 48 blocks (48 * 4096 * 8 = ~1.57M DSD64 bits = ~0.55s) of 3rd-order SDM 1kHz sine
        val blockSize = 4096
        val channels = 2
        val blocks = 24
        val bitsPerCh = blocks * blockSize * 8
        val sampleRate = 2_822_400
        val dataBytes = blocks * blockSize * channels

        var e1 = 0.0; var e2 = 0.0; var e3 = 0.0
        val chBytes = ByteArray(blocks * blockSize)
        var curByte = 0
        for (i in 0 until bitsPerCh) {
            val x = 0.40 * sin(2.0 * PI * 1000.0 * i / sampleRate)
            val v = x + 1.8 * e1 - 1.05 * e2 + 0.22 * e3
            val q = if (v >= 0.0) 1.0 else -1.0
            val err = v - q
            e3 = e2; e2 = e1; e1 = err
            if (q > 0.0) curByte = curByte or (1 shl (i and 7))
            if ((i and 7) == 7) {
                chBytes[i shr 3] = curByte.toByte()
                curByte = 0
            }
        }

        // Assemble valid planar DSF file (4096-byte blocks per channel)
        val f = tmp.newFile("sine_sdm.dsf")
        val hdrSize = 28 + 52 + 12
        val buf = ByteBuffer.allocate(hdrSize + dataBytes).order(ByteOrder.LITTLE_ENDIAN)
        buf.put("DSD ".toByteArray(Charsets.US_ASCII)); buf.putLong(28L)
        buf.putLong((hdrSize + dataBytes).toLong()); buf.putLong(0L)
        buf.put("fmt ".toByteArray(Charsets.US_ASCII)); buf.putLong(52L)
        buf.putInt(1); buf.putInt(0); buf.putInt(2); buf.putInt(channels)
        buf.putInt(sampleRate); buf.putInt(1); buf.putLong(bitsPerCh.toLong())
        buf.putInt(blockSize); buf.putInt(0)
        buf.put("data".toByteArray(Charsets.US_ASCII)); buf.putLong((12 + dataBytes).toLong())
        for (blk in 0 until blocks) {
            val off = blk * blockSize
            buf.put(chBytes, off, blockSize) // ch0
            buf.put(chBytes, off, blockSize) // ch1
        }
        val rawFile = buf.array()
        f.writeBytes(rawFile)

        // Wrap rawFile in an ExtractorInput that forces short partial reads (max 137 bytes per read)
        val extractor = DsdExtractor()
        val packets = mutableListOf<ByteArray>()
        var currentPkt = java.io.ByteArrayOutputStream()
        var trackFmt: Format? = null
        val out = object : ExtractorOutput {
            override fun track(id: Int, type: Int): TrackOutput = object : TrackOutput {
                override fun format(format: Format) { trackFmt = format }
                override fun sampleData(input: DataReader, length: Int, allowEndOfInput: Boolean, part: Int): Int {
                    val tmpB = ByteArray(length)
                    val r = input.read(tmpB, 0, length)
                    if (r > 0) currentPkt.write(tmpB, 0, r)
                    return r
                }
                override fun sampleData(data: ParsableByteArray, length: Int, part: Int) {
                    val tmpB = ByteArray(length)
                    data.readBytes(tmpB, 0, length)
                    currentPkt.write(tmpB)
                }
                override fun sampleMetadata(timeUs: Long, flags: Int, size: Int, offset: Int, cryptoData: TrackOutput.CryptoData?) {
                    packets.add(currentPkt.toByteArray())
                    currentPkt = java.io.ByteArrayOutputStream()
                }
            }
            override fun endTracks() {}
            override fun seekMap(seekMap: SeekMap) {}
        }

        val partialInput = object : ExtractorInput {
            private var pos = 0L
            private var peekPos = 0L
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                if (pos >= rawFile.size) return C.RESULT_END_OF_INPUT
                val n = minOf(length, 137, rawFile.size - pos.toInt())
                System.arraycopy(rawFile, pos.toInt(), buffer, offset, n)
                pos += n; peekPos = pos
                return n
            }
            override fun readFully(target: ByteArray, offset: Int, length: Int, allowEndOfInput: Boolean): Boolean {
                if (pos + length > rawFile.size) return false
                System.arraycopy(rawFile, pos.toInt(), target, offset, length)
                pos += length; peekPos = pos
                return true
            }
            override fun readFully(target: ByteArray, offset: Int, length: Int) { readFully(target, offset, length, false) }
            override fun skip(length: Int): Int { val n = minOf(length, rawFile.size - pos.toInt()); pos += n; peekPos = pos; return n }
            override fun skipFully(length: Int, allowEndOfInput: Boolean): Boolean { pos += length; peekPos = pos; return true }
            override fun skipFully(length: Int) { pos += length; peekPos = pos }
            override fun peek(target: ByteArray, offset: Int, length: Int): Int {
                val n = minOf(length, rawFile.size - peekPos.toInt())
                System.arraycopy(rawFile, peekPos.toInt(), target, offset, n); peekPos += n; return n
            }
            override fun peekFully(target: ByteArray, offset: Int, length: Int, allowEndOfInput: Boolean): Boolean {
                if (peekPos + length > rawFile.size) return false
                System.arraycopy(rawFile, peekPos.toInt(), target, offset, length); peekPos += length; return true
            }
            override fun peekFully(target: ByteArray, offset: Int, length: Int) { peekFully(target, offset, length, false) }
            override fun advancePeekPosition(length: Int, allowEndOfInput: Boolean): Boolean { peekPos += length; return true }
            override fun advancePeekPosition(length: Int) { peekPos += length }
            override fun resetPeekPosition() { peekPos = pos }
            override fun getPeekPosition(): Long = peekPos
            override fun getPosition(): Long = pos
            override fun getLength(): Long = rawFile.size.toLong()
            override fun <E : Throwable?> setRetryPosition(position: Long, e: E) { throw e!! }
        }

        extractor.init(out)
        val posHolder = PositionHolder()
        while (extractor.read(partialInput, posHolder) != androidx.media3.extractor.Extractor.RESULT_END_OF_INPUT) {}

        assertNotNull(trackFmt)
        assertEquals(blocks, packets.size)
        assertTrue(packets.all { it.size == blockSize * channels })

        val pcmDecoder = DsdDecoder(
            isDff = false, isLsbFirst = true, blockSizePerChannel = blockSize,
            channelCount = channels, dsdSampleRate = sampleRate,
            outputSampleRate = 88_200, outputEncoding = C.ENCODING_PCM_24BIT, isDop = false
        )
        val decodedCh0 = mutableListOf<Double>()
        for (pkt in packets) {
            val inBuf = pcmDecoder.dequeueInputBuffer()!!
            inBuf.ensureSpaceForWrite(pkt.size)
            inBuf.data!!.put(pkt)
            inBuf.data!!.flip()
            pcmDecoder.queueInputBuffer(inBuf)
            var outBuf = pcmDecoder.dequeueOutputBuffer()
            var tries = 0
            while (outBuf == null && tries++ < 100) {
                Thread.sleep(2)
                outBuf = pcmDecoder.dequeueOutputBuffer()
            }
            assertNotNull(outBuf)
            val bb = outBuf!!.data!!.order(ByteOrder.LITTLE_ENDIAN)
            while (bb.remaining() >= 6) {
                val b0 = bb.get().toInt() and 0xFF
                val b1 = bb.get().toInt() and 0xFF
                val b2 = bb.get().toInt()
                val s24 = b0 or (b1 shl 8) or (b2 shl 16)
                decodedCh0.add(s24 / 8388607.0)
                bb.position(bb.position() + 3) // skip ch1
            }
            outBuf.release()
        }
        pcmDecoder.release()

        // Skip filter transient (first 256 samples) and measure 1kHz signal vs noise RMS
        val tail = decodedCh0.drop(256)
        val fsOut = 88_200.0
        var cSin = 0.0; var cCos = 0.0
        for (n in tail.indices) {
            cSin += tail[n] * sin(2.0 * PI * 1000.0 * n / fsOut)
            cCos += tail[n] * cos(2.0 * PI * 1000.0 * n / fsOut)
        }
        cSin = cSin * 2.0 / tail.size
        cCos = cCos * 2.0 / tail.size
        val sigRms = hypot(cSin, cCos) / sqrt(2.0)
        var errSq = 0.0
        for (n in tail.indices) {
            val ref = cSin * sin(2.0 * PI * 1000.0 * n / fsOut) + cCos * cos(2.0 * PI * 1000.0 * n / fsOut)
            val d = tail[n] - ref
            errSq += d * d
        }
        val noiseRms = sqrt(errSq / tail.size)
        val snrDb = 10.0 * log10((sigRms * sigRms) / maxOf(errSq / tail.size, 1e-14))
        assertTrue("Expected clean 1kHz signal (sigRms=$sigRms, noiseRms=$noiseRms, snr=$snrDb dB)", sigRms > 0.15 && snrDb > 30.0)
    }
}
