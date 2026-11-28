package com.auralis.app

import android.os.Handler
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.decoder.CryptoConfig
import androidx.media3.decoder.DecoderException
import androidx.media3.decoder.DecoderInputBuffer
import androidx.media3.decoder.SimpleDecoder
import androidx.media3.decoder.SimpleDecoderOutputBuffer
import androidx.media3.exoplayer.audio.AudioRendererEventListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DecoderAudioRenderer
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.SeekPoint
import androidx.media3.extractor.TrackOutput
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

const val MIME_AUDIO_DSD = "audio/x-dsd"

enum class DsdOutputMode(val prefValue: String) {
    AUTO("auto"),
    PCM("pcm"),
    DOP("dop");

    companion object {
        fun fromPref(value: String?): DsdOutputMode = when (value?.lowercase()) {
            "pcm" -> PCM
            "dop" -> DOP
            else -> AUTO
        }
    }
}

data class DsdRenderInfo(
    val active: Boolean = false,
    val isDop: Boolean = false,
    val dsdSampleRate: Int = 0,
    val outputSampleRate: Int = 0,
    val outputBitDepth: Int = 0,
    val channelCount: Int = 2
) {
    val dsdLabel: String
        get() = when {
            dsdSampleRate >= 22_000_000 -> "DSD512"
            dsdSampleRate >= 11_000_000 -> "DSD256"
            dsdSampleRate >= 5_000_000 -> "DSD128"
            dsdSampleRate >= 2_500_000 -> "DSD64"
            else -> "DSD"
        }
}
@androidx.media3.common.util.UnstableApi
class DsdDecodeException(message: String, cause: Throwable? = null) : DecoderException(message, cause)

private object DsdConfigCodec {
    fun encode(
        isDff: Boolean,
        isLsbFirst: Boolean,
        blockSizePerChannel: Int,
        channelCount: Int,
        dsdSampleRate: Int
    ): ByteArray {
        val buf = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
        buf.put(if (isDff) 1.toByte() else 0.toByte())
        buf.put(if (isLsbFirst) 1.toByte() else 0.toByte())
        buf.putShort(0)
        buf.putInt(blockSizePerChannel)
        buf.putInt(channelCount)
        buf.putInt(dsdSampleRate)
        return buf.array()
    }

    data class Config(
        val isDff: Boolean,
        val isLsbFirst: Boolean,
        val blockSizePerChannel: Int,
        val channelCount: Int,
        val dsdSampleRate: Int
    )

    fun decode(initData: List<ByteArray>): Config? {
        val bytes = initData.firstOrNull() ?: return null
        if (bytes.size < 16) return null
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val isDff = buf.get() != 0.toByte()
        val isLsbFirst = buf.get() != 0.toByte()
        buf.short
        val blockSize = buf.int.coerceAtLeast(1)
        val ch = buf.int.coerceIn(1, 8)
        val sr = buf.int.coerceAtLeast(1)
        return Config(isDff, isLsbFirst, blockSize, ch, sr)
    }
}

// ── Media3 Extractor for DSF & DSDIFF (.dsf / .dff) ──────────────────────────

@OptIn(UnstableApi::class)
class DsdExtractor : Extractor {

    private var trackOutput: TrackOutput? = null
    private var extractorOutput: ExtractorOutput? = null
    private var parsed = false

    private var isDff = false
    private var isLsbFirst = false
    private var channelCount = 2
    private var sampleRate = 2_822_400
    private var blockSizePerChannel = 4096
    private var dataOffset = 0L
    private var dataSize = 0L
    private var durationUs = C.TIME_UNSET
    private var bytesReadFromData = 0L

    private var packetSizeBytes = 8192
    private var scratch = ByteArray(16384)
    private var parsable = ParsableByteArray(scratch)

    override fun sniff(input: ExtractorInput): Boolean {
        val hdr = ByteArray(16)
        if (!input.peekFully(hdr, 0, 16, true)) return false
        val id = String(hdr, 0, 4, Charsets.US_ASCII)
        if (id == "DSD ") return true
        if (id == "FRM8") {
            val form = String(hdr, 12, 4, Charsets.US_ASCII)
            return form == "DSD "
        }
        return false
    }

    override fun init(output: ExtractorOutput) {
        extractorOutput = output
        trackOutput = output.track(0, C.TRACK_TYPE_AUDIO)
    }

    override fun read(input: ExtractorInput, seekPosition: PositionHolder): Int {
        if (!parsed) {
            if (!parseHeaders(input)) return Extractor.RESULT_END_OF_INPUT
            parsed = true
            bytesReadFromData = (input.position - dataOffset).coerceAtLeast(0L)
        }

        val targetPos = dataOffset + bytesReadFromData
        if (input.position != targetPos) {
            seekPosition.position = targetPos
            return Extractor.RESULT_SEEK
        }

        val remaining = dataSize - bytesReadFromData
        if (remaining <= 0L) return Extractor.RESULT_END_OF_INPUT

        val targetRead = minOf(remaining, packetSizeBytes.toLong()).toInt()
        val alignedRead = if (isDff) {
            val unit = channelCount * 8
            val rounded = (targetRead / unit) * unit
            if (rounded > 0) rounded else targetRead
        } else {
            val unit = blockSizePerChannel * channelCount
            if (remaining >= unit) unit else targetRead
        }

        val actual = readFullyUpTo(input, scratch, alignedRead)
        if (actual <= 0) return Extractor.RESULT_END_OF_INPUT

        val ptsUs = bytesToUs(bytesReadFromData)
        bytesReadFromData += actual

        parsable.reset(scratch, actual)
        trackOutput?.sampleData(parsable, actual)
        trackOutput?.sampleMetadata(ptsUs, C.BUFFER_FLAG_KEY_FRAME, actual, 0, null)

        return if (bytesReadFromData >= dataSize) Extractor.RESULT_END_OF_INPUT else Extractor.RESULT_CONTINUE
    }

    private fun readFullyUpTo(input: ExtractorInput, target: ByteArray, length: Int): Int {
        var filled = 0
        while (filled < length) {
            val n = input.read(target, filled, length - filled)
            if (n == C.RESULT_END_OF_INPUT) break
            if (n <= 0) break
            filled += n
        }
        return filled
    }

    override fun seek(position: Long, timeUs: Long) {
        if (!parsed) {
            bytesReadFromData = 0L
            return
        }
        bytesReadFromData = usToAlignedByteOffset(timeUs)
    }

    override fun release() {}

    private fun bytesToUs(byteOffset: Long): Long {
        val bitsPerCh = (byteOffset * 8L) / channelCount.coerceAtLeast(1)
        return (bitsPerCh * 1_000_000L) / sampleRate.coerceAtLeast(1)
    }

    private fun usToAlignedByteOffset(timeUs: Long): Long {
        val bitsPerCh = (timeUs.coerceAtLeast(0L) * sampleRate) / 1_000_000L
        val rawBytes = (bitsPerCh / 8L) * channelCount
        val unit = if (isDff) (channelCount * 8L) else (blockSizePerChannel.toLong() * channelCount)
        return ((rawBytes / unit) * unit).coerceIn(0L, dataSize)
    }

    private fun parseHeaders(input: ExtractorInput): Boolean {
        input.resetPeekPosition()
        val head = ByteArray(16)
        if (!input.readFully(head, 0, 16, true)) return false
        val id = String(head, 0, 4, Charsets.US_ASCII)

        if (id == "DSD ") {
            val dsdChunkSize = le64(head, 4)
            if (dsdChunkSize < 28L) return false
            // Already read 16 bytes of DSD chunk, skip remaining bytes to reach fmt chunk
            val remDsd = (dsdChunkSize - 16L).toInt()
            if (remDsd > 0) input.skipFully(remDsd)

            val fmtHdr = ByteArray(12)
            if (!input.readFully(fmtHdr, 0, 12, true)) return false
            if (String(fmtHdr, 0, 4, Charsets.US_ASCII) != "fmt ") return false
            val fmtSize = le64(fmtHdr, 4)
            val fmtBodyLen = (fmtSize - 12L).toInt()
            if (fmtBodyLen < 40) return false
            val fmtBody = ByteArray(fmtBodyLen)
            if (!input.readFully(fmtBody, 0, fmtBodyLen, true)) return false

            val formatVersion = le32(fmtBody, 0)
            val formatId = le32(fmtBody, 4)
            if (formatVersion != 1 || formatId != 0) return false

            channelCount = le32(fmtBody, 12).coerceIn(1, 8)
            sampleRate = le32(fmtBody, 16)
            val bitsPerSample = le32(fmtBody, 20)
            val sampleCountPerCh = le64(fmtBody, 24)
            blockSizePerChannel = le32(fmtBody, 32).takeIf { it > 0 } ?: 4096
            isDff = false
            isLsbFirst = (bitsPerSample == 1)

            val dataHdr = ByteArray(12)
            if (!input.readFully(dataHdr, 0, 12, true)) return false
            if (String(dataHdr, 0, 4, Charsets.US_ASCII) != "data") return false
            val dataChunkSize = le64(dataHdr, 4)
            dataOffset = input.position
            val fileLen = input.length
            val payload = (dataChunkSize - 12L).coerceAtLeast(0L)
            dataSize = if (fileLen != C.LENGTH_UNSET.toLong()) {
                minOf(payload, (fileLen - dataOffset).coerceAtLeast(0L))
            } else payload
            if (sampleRate <= 0 || dataSize <= 0L) return false
            durationUs = if (sampleCountPerCh > 0L) {
                (sampleCountPerCh * 1_000_000L) / sampleRate
            } else {
                bytesToUs(dataSize)
            }
            packetSizeBytes = blockSizePerChannel * channelCount
        } else if (id == "FRM8") {
            val formType = String(head, 12, 4, Charsets.US_ASCII)
            if (formType != "DSD ") return false
            val frmSize = be64(head, 4)
            val fileLen = input.length
            val formEnd = if (fileLen != C.LENGTH_UNSET.toLong()) minOf(fileLen, 12L + frmSize) else (12L + frmSize)

            isDff = true
            isLsbFirst = false
            blockSizePerChannel = 4096
            var pos = 16L
            var compressedDst = false
            val chunkHdr = ByteArray(12)

            while (pos + 12L <= formEnd) {
                if (input.position != pos) {
                    val skip = pos - input.position
                    if (skip > 0L) input.skipFully(skip.toInt())
                }
                if (!input.readFully(chunkHdr, 0, 12, true)) break
                val cid = String(chunkHdr, 0, 4, Charsets.US_ASCII)
                val csize = be64(chunkHdr, 4).coerceAtLeast(0L)
                val payloadStart = pos + 12L
                val nextPos = payloadStart + csize + (csize and 1L)

                if (cid == "PROP" && csize >= 4L) {
                    val propType = ByteArray(4)
                    input.readFully(propType, 0, 4)
                    if (String(propType, Charsets.US_ASCII) == "SND ") {
                        var subPos = payloadStart + 4L
                        val subEnd = minOf(formEnd, payloadStart + csize)
                        while (subPos + 12L <= subEnd) {
                            if (input.position < subPos) input.skipFully((subPos - input.position).toInt())
                            if (!input.readFully(chunkHdr, 0, 12, true)) break
                            val sid = String(chunkHdr, 0, 4, Charsets.US_ASCII)
                            val ssize = be64(chunkHdr, 4).coerceAtLeast(0L)
                            val spayload = subPos + 12L
                            when (sid) {
                                "FS  " -> if (ssize >= 4L) {
                                    val b = ByteArray(4); input.readFully(b, 0, 4)
                                    sampleRate = be32(b, 0)
                                }
                                "CHNL" -> if (ssize >= 2L) {
                                    val b = ByteArray(2); input.readFully(b, 0, 2)
                                    channelCount = (((b[0].toInt() and 0xFF) shl 8) or (b[1].toInt() and 0xFF)).coerceIn(1, 8)
                                }
                                "CMPR" -> if (ssize >= 4L) {
                                    val b = ByteArray(4); input.readFully(b, 0, 4)
                                    if (String(b, Charsets.US_ASCII) == "DST ") compressedDst = true
                                }
                            }
                            val nsub = spayload + ssize + (ssize and 1L)
                            if (nsub <= subPos) break
                            subPos = nsub
                        }
                    }
                } else if (cid == "DSD ") {
                    dataOffset = payloadStart
                    dataSize = if (fileLen != C.LENGTH_UNSET.toLong()) {
                        minOf(csize, (fileLen - payloadStart).coerceAtLeast(0L))
                    } else csize
                    break
                }

                if (nextPos <= pos) break
                pos = nextPos
            }

            if (compressedDst || sampleRate <= 0 || dataOffset <= 0L || dataSize <= 0L) return false
            durationUs = bytesToUs(dataSize)
            packetSizeBytes = 4096 * channelCount
        } else {
            return false
        }

        if (packetSizeBytes > scratch.size) {
            scratch = ByteArray(packetSizeBytes)
            parsable = ParsableByteArray(scratch)
        }

        val initBytes = DsdConfigCodec.encode(
            isDff = isDff,
            isLsbFirst = isLsbFirst,
            blockSizePerChannel = blockSizePerChannel,
            channelCount = channelCount,
            dsdSampleRate = sampleRate
        )
        val format = Format.Builder()
            .setSampleMimeType(MIME_AUDIO_DSD)
            .setChannelCount(channelCount)
            .setSampleRate(sampleRate)
            .setInitializationData(listOf(initBytes))
            .build()
        trackOutput?.format(format)

        extractorOutput?.seekMap(object : SeekMap {
            override fun isSeekable(): Boolean = true
            override fun getDurationUs(): Long = this@DsdExtractor.durationUs
            override fun getSeekPoints(timeUs: Long): SeekMap.SeekPoints {
                val clampedUs = timeUs.coerceIn(0L, this@DsdExtractor.durationUs.coerceAtLeast(0L))
                val byteOff = usToAlignedByteOffset(clampedUs)
                val actualUs = bytesToUs(byteOff)
                return SeekMap.SeekPoints(SeekPoint(actualUs, dataOffset + byteOff))
            }
        })
        extractorOutput?.endTracks()

        // Ensure input position sits at dataOffset for first read()
        if (input.position < dataOffset) {
            input.skipFully((dataOffset - input.position).toInt())
        }
        return true
    }

    private fun le32(b: ByteArray, o: Int): Int =
        (b[o].toInt() and 0xFF) or
            ((b[o + 1].toInt() and 0xFF) shl 8) or
            ((b[o + 2].toInt() and 0xFF) shl 16) or
            ((b[o + 3].toInt() and 0xFF) shl 24)

    private fun be32(b: ByteArray, o: Int): Int =
        ((b[o].toInt() and 0xFF) shl 24) or
            ((b[o + 1].toInt() and 0xFF) shl 16) or
            ((b[o + 2].toInt() and 0xFF) shl 8) or
            (b[o + 3].toInt() and 0xFF)

    private fun le64(b: ByteArray, o: Int): Long {
        var v = 0L
        for (i in 7 downTo 0) v = (v shl 8) or (b[o + i].toLong() and 0xFFL)
        return v
    }

    private fun be64(b: ByteArray, o: Int): Long {
        var v = 0L
        for (i in 0..7) v = (v shl 8) or (b[o + i].toLong() and 0xFFL)
        return v
    }
}

// ── 64-Tap Blackman FIR Decimator + DoP v1.1 Converter ──────────────────────

@OptIn(UnstableApi::class)
class DsdDecoder(
    private val isDff: Boolean,
    private val isLsbFirst: Boolean,
    private val blockSizePerChannel: Int,
    val channelCount: Int,
    val dsdSampleRate: Int,
    val outputSampleRate: Int,
    val outputEncoding: Int,
    val isDop: Boolean
) : SimpleDecoder<DecoderInputBuffer, SimpleDecoderOutputBuffer, DsdDecodeException>(
    arrayOfNulls(4),
    arrayOfNulls(4)
) {
    // Decimation ratio: bytes of DSD per single output PCM sample
    // e.g. DSD64 (2.8224MHz = 352800 B/s) -> 88.2kHz = 4 bytes/sample; -> 176.4kHz = 2 bytes/sample
    private val decimationStepBytes = ((dsdSampleRate / 8) / outputSampleRate.coerceAtLeast(1)).coerceAtLeast(1)

    // Sliding DSD history ring per channel (~768-tap Blackman-Harris brickwall FIR at DSD64,
    // adaptive window for DSD128/256/512 so ultrasonic delta-sigma noise >= Nyquist never aliases)
    private val historyBytes = (decimationStepBytes * 24).coerceIn(64, 192)
    private val history = Array(channelCount) { ByteArray(historyBytes) { 0x55.toByte() } }
    private var historyPos = IntArray(channelCount)

    // Precomputed chronological LUT: historyBytes * 256 byte values
    private val firLut = buildFirLut(
        isLsbFirst = isLsbFirst,
        numBytes = historyBytes,
        fcNormalized = (0.28 * outputSampleRate.toDouble() / dsdSampleRate.coerceAtLeast(1).toDouble())
    )

    // Per-channel DoP carryover when packet has odd byte count (edge of EOF)
    private var dopMarkerParity = 0 // toggles 0 -> 0x05, 1 -> 0xFA

    init {
        setInitialInputBufferSize(maxOf(blockSizePerChannel * channelCount, 8192))
    }

    override fun getName(): String = "Auralis-DSD-${if (isDop) "DoP" else "FIR24"}"

    override fun createInputBuffer(): DecoderInputBuffer =
        DecoderInputBuffer(DecoderInputBuffer.BUFFER_REPLACEMENT_MODE_NORMAL)

    override fun createOutputBuffer(): SimpleDecoderOutputBuffer =
        SimpleDecoderOutputBuffer { buffer -> releaseOutputBuffer(buffer) }

    override fun createUnexpectedDecodeException(error: Throwable): DsdDecodeException =
        DsdDecodeException("DSD decode failed", error)

    override fun decode(
        inputBuffer: DecoderInputBuffer,
        outputBuffer: SimpleDecoderOutputBuffer,
        reset: Boolean
    ): DsdDecodeException? {
        if (reset) {
            for (ch in 0 until channelCount) {
                history[ch].fill(0x55.toByte())
                historyPos[ch] = 0
            }
            dopMarkerParity = 0
        }

        val data = inputBuffer.data ?: return null
        val size = data.remaining()
        if (size <= 0) {
            outputBuffer.init(inputBuffer.timeUs, 0)
            return null
        }

        val bytes = ByteArray(size)
        data.get(bytes)

        val bytesPerCh = size / channelCount
        if (bytesPerCh <= 0) {
            outputBuffer.init(inputBuffer.timeUs, 0)
            return null
        }

        return if (isDop) {
            decodeDoP(bytes, bytesPerCh, inputBuffer.timeUs, outputBuffer)
        } else {
            decodeFirPcm(bytes, bytesPerCh, inputBuffer.timeUs, outputBuffer)
        }
    }

    private fun decodeDoP(
        input: ByteArray,
        bytesPerCh: Int,
        timeUs: Long,
        outputBuffer: SimpleDecoderOutputBuffer
    ): DsdDecodeException? {
        // 2 DSD bytes per channel -> 1 24-bit DoP sample (3 bytes)
        val outFrames = bytesPerCh / 2
        if (outFrames <= 0) {
            outputBuffer.init(timeUs, 0)
            return null
        }
        val outBytes = outFrames * channelCount * 3
        val out = outputBuffer.init(timeUs, outBytes).order(ByteOrder.LITTLE_ENDIAN)

        for (frame in 0 until outFrames) {
            val marker = if ((dopMarkerParity++ and 1) == 0) 0x05.toByte() else 0xFA.toByte()
            val sampleIdx = frame * 2
            for (ch in 0 until channelCount) {
                val raw0: Int
                val raw1: Int
                if (isDff) {
                    val idx0 = sampleIdx * channelCount + ch
                    val idx1 = (sampleIdx + 1) * channelCount + ch
                    raw0 = input[idx0].toInt() and 0xFF
                    raw1 = input[idx1].toInt() and 0xFF
                } else {
                    val blockStride = minOf(blockSizePerChannel, bytesPerCh)
                    val idx0 = ch * blockStride + sampleIdx
                    val idx1 = idx0 + 1
                    raw0 = input[idx0].toInt() and 0xFF
                    raw1 = input[idx1].toInt() and 0xFF
                }
                val first8 = if (isLsbFirst) BIT_REVERSE_LUT[raw0] else raw0
                val second8 = if (isLsbFirst) BIT_REVERSE_LUT[raw1] else raw1
                // Little-endian 24-bit packed: LSB (second8), Mid (first8), MSB (DoP marker)
                out.put(second8.toByte())
                out.put(first8.toByte())
                out.put(marker)
            }
        }
        out.flip()
        return null
    }

    private fun decodeFirPcm(
        input: ByteArray,
        bytesPerCh: Int,
        timeUs: Long,
        outputBuffer: SimpleDecoderOutputBuffer
    ): DsdDecodeException? {
        val step = decimationStepBytes
        val outFrames = bytesPerCh / step
        if (outFrames <= 0) {
            outputBuffer.init(timeUs, 0)
            return null
        }

        val bpsOut = when (outputEncoding) {
            C.ENCODING_PCM_24BIT -> 3
            C.ENCODING_PCM_FLOAT -> 4
            else -> 2
        }
        val out = outputBuffer.init(timeUs, outFrames * channelCount * bpsOut).order(ByteOrder.LITTLE_ENDIAN)
        val blockStride = if (isDff) 0 else minOf(blockSizePerChannel, bytesPerCh)

        for (frame in 0 until outFrames) {
            val baseInByte = frame * step
            for (ch in 0 until channelCount) {
                val hist = history[ch]
                var hPos = historyPos[ch]
                for (s in 0 until step) {
                    val b = if (isDff) {
                        input[(baseInByte + s) * channelCount + ch]
                    } else {
                        input[ch * blockStride + baseInByte + s]
                    }
                    hist[hPos] = b
                    hPos = (hPos + 1) % historyBytes
                }
                historyPos[ch] = hPos

                // Chronological 4-term Blackman-Harris FIR sum over sliding history ring
                var sum = 0f
                for (g in 0 until historyBytes) {
                    val idx = (hPos + g) % historyBytes
                    val bv = hist[idx].toInt() and 0xFF
                    sum += firLut[g * 256 + bv]
                }
                val clamped = sum.coerceIn(-0.999999f, 0.999999f)

                when (outputEncoding) {
                    C.ENCODING_PCM_24BIT -> {
                        val s24 = (clamped * 8388607f).toInt().coerceIn(-8388608, 8388607)
                        out.put((s24 and 0xFF).toByte())
                        out.put(((s24 shr 8) and 0xFF).toByte())
                        out.put(((s24 shr 16) and 0xFF).toByte())
                    }
                    C.ENCODING_PCM_FLOAT -> {
                        out.putFloat(clamped)
                    }
                    else -> {
                        val s16 = (clamped * 32767f).toInt().coerceIn(-32768, 32767)
                        out.putShort(s16.toShort())
                    }
                }
            }
        }
        out.flip()
        return null
    }

    companion object {
        private val BIT_REVERSE_LUT = IntArray(256) { v ->
            var r = 0
            for (b in 0..7) {
                if (((v shr b) and 1) != 0) r = r or (1 shl (7 - b))
            }
            r
        }

        private fun buildFirLut(
            isLsbFirst: Boolean,
            numBytes: Int,
            fcNormalized: Double
        ): FloatArray {
            val totalTaps = numBytes * 8
            val taps = FloatArray(totalTaps)
            val fc = fcNormalized.coerceIn(0.001, 0.25)
            val nMinus1 = (totalTaps - 1).toDouble()
            val mid = nMinus1 * 0.5
            var gainSum = 0.0
            for (k in 0 until totalTaps) {
                val x = k - mid
                val sinc = if (kotlin.math.abs(x) < 1e-9) (2.0 * fc) else sin(2.0 * PI * fc * x) / (PI * x)
                // 4-term Blackman-Harris window (-92 dB stopband sidelobes)
                val win = 0.35875 -
                    0.48829 * cos(2.0 * PI * k / nMinus1) +
                    0.14128 * cos(4.0 * PI * k / nMinus1) -
                    0.01168 * cos(6.0 * PI * k / nMinus1)
                val w = sinc * win
                taps[k] = w.toFloat()
                gainSum += w
            }
            // -3dB headroom scale (DSD modulation peaks above 0dB PCM sine)
            val scale = (0.70 / gainSum).toFloat()
            for (k in 0 until totalTaps) taps[k] *= scale

            val lut = FloatArray(numBytes * 256)
            for (g in 0 until numBytes) {
                for (byteVal in 0 until 256) {
                    var acc = 0f
                    for (bit in 0 until 8) {
                        val bitShift = if (isLsbFirst) bit else (7 - bit)
                        val bitSign = if (((byteVal shr bitShift) and 1) != 0) 1f else -1f
                        acc += bitSign * taps[g * 8 + bit]
                    }
                    lut[g * 256 + byteVal] = acc
                }
            }
            return lut
        }
    }
}

// ── Media3 DecoderAudioRenderer for DSD ──────────────────────────────────────

@OptIn(UnstableApi::class)
class DsdAudioRenderer(
    eventHandler: Handler?,
    eventListener: AudioRendererEventListener?,
    audioSink: AudioSink,
    private val dsdModeProvider: () -> DsdOutputMode,
    private val isBitPerfectDoPReady: (dopRate: Int) -> Boolean,
    private val onRenderInfoChanged: (DsdRenderInfo) -> Unit
) : DecoderAudioRenderer<DsdDecoder>(eventHandler, eventListener, audioSink) {

    override fun getName(): String = "DsdAudioRenderer"

    override fun supportsFormatInternal(format: Format): Int {
        if (format.sampleMimeType != MIME_AUDIO_DSD) return C.FORMAT_UNSUPPORTED_TYPE
        val cfg = DsdConfigCodec.decode(format.initializationData) ?: return C.FORMAT_UNSUPPORTED_SUBTYPE
        val testFormat = chooseOutputFormat(cfg)
        return if (sinkSupportsFormat(testFormat)) C.FORMAT_HANDLED else C.FORMAT_UNSUPPORTED_SUBTYPE
    }

    override fun createDecoder(format: Format, cryptoConfig: CryptoConfig?): DsdDecoder {
        val cfg = DsdConfigCodec.decode(format.initializationData)
            ?: throw DsdDecodeException("Missing DSD initializationData")
        val outFmt = chooseOutputFormat(cfg)
        val dopRate = cfg.dsdSampleRate / 16
        val useDop = outFmt.sampleRate == dopRate && outFmt.pcmEncoding == C.ENCODING_PCM_24BIT && shouldUseDoP(cfg, dopRate)

        Log.i(
            "Auralis-DSD",
            "DSD Decoder created: ${cfg.dsdSampleRate}Hz ch=${cfg.channelCount} dff=${cfg.isDff} -> " +
                "${if (useDop) "DoP v1.1" else "768-Tap FIR PCM"} @ ${outFmt.sampleRate}Hz (${outFmt.pcmEncoding})"
        )
        onRenderInfoChanged(
            DsdRenderInfo(
                active = true,
                isDop = useDop,
                dsdSampleRate = cfg.dsdSampleRate,
                outputSampleRate = outFmt.sampleRate,
                outputBitDepth = if (outFmt.pcmEncoding == C.ENCODING_PCM_24BIT) 24 else if (outFmt.pcmEncoding == C.ENCODING_PCM_FLOAT) 32 else 16,
                channelCount = cfg.channelCount
            )
        )
        return DsdDecoder(
            isDff = cfg.isDff,
            isLsbFirst = cfg.isLsbFirst,
            blockSizePerChannel = cfg.blockSizePerChannel,
            channelCount = cfg.channelCount,
            dsdSampleRate = cfg.dsdSampleRate,
            outputSampleRate = outFmt.sampleRate,
            outputEncoding = outFmt.pcmEncoding,
            isDop = useDop
        )
    }

    override fun getOutputFormat(decoder: DsdDecoder): Format =
        Util.getPcmFormat(decoder.outputEncoding, decoder.channelCount, decoder.outputSampleRate)

    override fun onDisabled() {
        onRenderInfoChanged(DsdRenderInfo(active = false))
        super.onDisabled()
    }

    private fun shouldUseDoP(cfg: DsdConfigCodec.Config, dopRate: Int): Boolean {
        val mode = dsdModeProvider()
        if (mode == DsdOutputMode.PCM) return false
        val dopFmt = Util.getPcmFormat(C.ENCODING_PCM_24BIT, cfg.channelCount, dopRate)
        if (!sinkSupportsFormat(dopFmt)) return false
        return isBitPerfectDoPReady(dopRate)
    }

    private fun chooseOutputFormat(cfg: DsdConfigCodec.Config): Format {
        val dopRate = cfg.dsdSampleRate / 16
        if (shouldUseDoP(cfg, dopRate)) {
            return Util.getPcmFormat(C.ENCODING_PCM_24BIT, cfg.channelCount, dopRate)
        }

        // Standard 44.1k DSD family -> 176.4k / 88.2k / 44.1k; 48k DSD family -> 192k / 96k / 48k
        val is48kFamily = (cfg.dsdSampleRate % 48_000 == 0) && (cfg.dsdSampleRate % 44_100 != 0)
        val rateCandidates = when {
            is48kFamily -> listOf(192_000, 96_000, 48_000)
            cfg.dsdSampleRate >= 5_644_800 -> listOf(176_400, 88_200, 44_100)
            else -> listOf(88_200, 44_100)
        }
        val encCandidates = listOf(C.ENCODING_PCM_24BIT, C.ENCODING_PCM_FLOAT, C.ENCODING_PCM_16BIT)

        for (sr in rateCandidates) {
            if ((cfg.dsdSampleRate / 8) % sr != 0) continue
            for (enc in encCandidates) {
                val fmt = Util.getPcmFormat(enc, cfg.channelCount, sr)
                if (sinkSupportsFormat(fmt)) return fmt
            }
        }
        return Util.getPcmFormat(C.ENCODING_PCM_16BIT, cfg.channelCount, if (is48kFamily) 48_000 else 44_100)
    }
}
