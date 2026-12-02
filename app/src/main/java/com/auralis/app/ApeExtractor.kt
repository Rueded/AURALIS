package com.auralis.app

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.SeekPoint
import androidx.media3.extractor.TrackOutput
import davaguine.jmac.decoder.IAPEDecompress
import java.io.DataInputStream
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel

/**
 * Monkey's Audio (.ape) Media3 [Extractor] backed by pure-Java JMAC ([IAPEDecompress]).
 * Emits linear PCM ([MimeTypes.AUDIO_RAW]) frames so Media3's standard audio pipeline,
 * Parametric EQ, ReplayGain, crossfade, and Bit-Perfect USB DAC routing all work seamlessly.
 */
@OptIn(UnstableApi::class)
class ApeExtractor(
    private val context: Context,
    private val uri: Uri? = null
) : Extractor {

    private var trackOutput: TrackOutput? = null
    private var extractorOutput: ExtractorOutput? = null
    private var decompress: IAPEDecompress? = null
    private var ownedPfd: ParcelFileDescriptor? = null

    private var parsed = false
    private var sampleRate = 44100
    private var channelCount = 2
    private var bitsPerSample = 16
    private var blockAlign = 4
    private var totalBlocks = 0
    private var durationUs = C.TIME_UNSET
    private var decodedBlocks = 0L

    private var pcmBuffer = ByteArray(BLOCKS_PER_READ * 8)
    private var parsable = ParsableByteArray(pcmBuffer)

    override fun sniff(input: ExtractorInput): Boolean {
        val hdr = ByteArray(16)
        if (!input.peekFully(hdr, 0, 4, true)) return false
        val magic = String(hdr, 0, 4, Charsets.US_ASCII)
        if (magic == "MAC ") return true
        // Some .ape files carry a leading ID3v2 tag before the MAC header.
        if (magic == "ID3\u0003" || magic == "ID3\u0004" || magic.startsWith("ID3")) {
            val extHint = uri?.toString()?.lowercase()?.endsWith(".ape") == true
            if (extHint) return true
        }
        return false
    }

    override fun init(output: ExtractorOutput) {
        extractorOutput = output
        trackOutput = output.track(0, C.TRACK_TYPE_AUDIO)
    }

    override fun read(input: ExtractorInput, seekPosition: PositionHolder): Int {
        if (!parsed) {
            if (!initDecoder(input)) return Extractor.RESULT_END_OF_INPUT
            parsed = true
        }
        val dec = decompress ?: return Extractor.RESULT_END_OF_INPUT
        val remainingBlocks = totalBlocks.toLong() - decodedBlocks
        if (remainingBlocks <= 0L) return Extractor.RESULT_END_OF_INPUT

        val blocksToRequest = minOf(BLOCKS_PER_READ.toLong(), remainingBlocks).toInt()
        val neededBytes = blocksToRequest * blockAlign
        if (neededBytes > pcmBuffer.size) {
            pcmBuffer = ByteArray(neededBytes)
            parsable = ParsableByteArray(pcmBuffer)
        }

        val blocksDecoded = dec.GetData(pcmBuffer, blocksToRequest)
        if (blocksDecoded <= 0) return Extractor.RESULT_END_OF_INPUT

        val byteCount = blocksDecoded * blockAlign
        val ptsUs = blocksToUs(decodedBlocks)
        decodedBlocks += blocksDecoded

        parsable.reset(pcmBuffer, byteCount)
        trackOutput?.sampleData(parsable, byteCount)
        trackOutput?.sampleMetadata(ptsUs, C.BUFFER_FLAG_KEY_FRAME, byteCount, 0, null)

        return if (decodedBlocks >= totalBlocks) Extractor.RESULT_END_OF_INPUT else Extractor.RESULT_CONTINUE
    }

    override fun seek(position: Long, timeUs: Long) {
        val dec = decompress ?: return
        val targetBlock = usToBlock(timeUs)
        try {
            dec.Seek(targetBlock)
            decodedBlocks = targetBlock.toLong()
        } catch (_: Exception) {}
    }

    override fun release() {
        try {
            decompress?.apeInfoIoSource?.close()
        } catch (_: Exception) {}
        try {
            ownedPfd?.close()
        } catch (_: Exception) {}
        decompress = null
        ownedPfd = null
    }

    private fun initDecoder(input: ExtractorInput): Boolean {
        val jmacFile = openJmacFile() ?: return false
        return try {
            val dec = IAPEDecompress.CreateIAPEDecompress(jmacFile) ?: return false
            decompress = dec
            sampleRate = dec.apeInfoSampleRate.coerceAtLeast(8000)
            channelCount = dec.apeInfoChannels.coerceIn(1, 8)
            bitsPerSample = dec.apeInfoBitsPerSample
            blockAlign = dec.apeInfoBlockAlign.coerceAtLeast(channelCount * 2)
            totalBlocks = dec.apeInfoTotalBlocks.coerceAtLeast(0)
            durationUs = if (totalBlocks > 0) {
                (totalBlocks.toLong() * 1_000_000L) / sampleRate
            } else {
                dec.apeInfoLengthMs.toLong().takeIf { it > 0L }?.times(1000L) ?: C.TIME_UNSET
            }

            val pcmEncoding = when (bitsPerSample) {
                8 -> C.ENCODING_PCM_8BIT
                24 -> C.ENCODING_PCM_24BIT
                32 -> C.ENCODING_PCM_32BIT
                else -> C.ENCODING_PCM_16BIT
            }

            val format = Format.Builder()
                .setSampleMimeType(MimeTypes.AUDIO_RAW)
                .setChannelCount(channelCount)
                .setSampleRate(sampleRate)
                .setPcmEncoding(pcmEncoding)
                .build()
            trackOutput?.format(format)

            val fileLen = input.length.takeIf { it > 0L } ?: jmacFile.length().coerceAtLeast(1L)
            extractorOutput?.seekMap(object : SeekMap {
                override fun isSeekable(): Boolean = totalBlocks > 0
                override fun getDurationUs(): Long = this@ApeExtractor.durationUs
                override fun getSeekPoints(timeUs: Long): SeekMap.SeekPoints {
                    val block = usToBlock(timeUs)
                    val actualUs = blocksToUs(block.toLong())
                    val approxPos = if (totalBlocks > 0) (fileLen * block) / totalBlocks else 0L
                    return SeekMap.SeekPoints(SeekPoint(actualUs, approxPos))
                }
            })
            extractorOutput?.endTracks()
            true
        } catch (_: Throwable) {
            release()
            false
        }
    }

    private fun openJmacFile(): davaguine.jmac.tools.File? {
        val targetUri = uri ?: return null
        if (targetUri.scheme.equals("file", ignoreCase = true) || targetUri.scheme.isNullOrBlank()) {
            val f = targetUri.path?.let { File(it) }
            if (f != null && f.exists() && f.canRead()) {
                return davaguine.jmac.tools.RandomAccessFile(f, "r")
            }
        }
        // Try resolving _data path if MediaStore content:// URI points to a readable local file
        try {
            context.contentResolver.query(targetUri, arrayOf(MediaStore.MediaColumns.DATA), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val path = c.getString(0)
                    if (!path.isNullOrBlank()) {
                        val f = File(path)
                        if (f.exists() && f.canRead()) {
                            return davaguine.jmac.tools.RandomAccessFile(f, "r")
                        }
                    }
                }
            }
        } catch (_: Exception) {}

        return try {
            val pfd = context.contentResolver.openFileDescriptor(targetUri, "r") ?: return null
            ownedPfd = pfd
            FileChannelJmacFile(pfd, targetUri.toString())
        } catch (_: Exception) {
            null
        }
    }

    private fun blocksToUs(blocks: Long): Long =
        (blocks.coerceAtLeast(0L) * 1_000_000L) / sampleRate.coerceAtLeast(1)

    private fun usToBlock(timeUs: Long): Int {
        if (totalBlocks <= 0) return 0
        val block = (timeUs.coerceAtLeast(0L) * sampleRate) / 1_000_000L
        return block.toInt().coerceIn(0, totalBlocks)
    }

    companion object {
        private const val BLOCKS_PER_READ = 4096
    }
}

/**
 * [davaguine.jmac.tools.File] adapter backed by a [ParcelFileDescriptor]'s [FileChannel]
 * so Monkey's Audio files opened via SAF `content://` URIs support fast random-access seeking.
 */
private class FileChannelJmacFile(
    private val pfd: ParcelFileDescriptor,
    private val name: String
) : davaguine.jmac.tools.File() {
    private val stream = FileInputStream(pfd.fileDescriptor)
    private val channel: FileChannel = stream.channel
    private val singleByte = ByteArray(1)
    private var markPos = 0L

    override fun mark(readlimit: Int) {
        markPos = channel.position()
    }

    override fun reset() {
        channel.position(markPos)
    }

    override fun read(): Int {
        val n = read(singleByte, 0, 1)
        return if (n < 0) -1 else (singleByte[0].toInt() and 0xFF)
    }

    override fun read(b: ByteArray): Int = read(b, 0, b.size)

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (len == 0) return 0
        val buf = ByteBuffer.wrap(b, off, len)
        val n = channel.read(buf)
        return if (n < 0) -1 else n
    }

    override fun readFully(b: ByteArray) = readFully(b, 0, b.size)

    override fun readFully(b: ByteArray, off: Int, len: Int) {
        var total = 0
        while (total < len) {
            val n = read(b, off + total, len - total)
            if (n < 0) throw EOFException("Unexpected EOF reading APE file")
            total += n
        }
    }

    override fun close() {
        try { stream.close() } finally { pfd.close() }
    }

    override fun readBoolean(): Boolean = readUnsignedByte() != 0
    override fun readByte(): Byte = readUnsignedByte().toByte()
    override fun readUnsignedByte(): Int {
        val v = read()
        if (v < 0) throw EOFException()
        return v
    }

    override fun readShort(): Short = (((readUnsignedByte() and 0xFF) shl 8) or (readUnsignedByte() and 0xFF)).toShort()
    override fun readUnsignedShort(): Int = ((readUnsignedByte() and 0xFF) shl 8) or (readUnsignedByte() and 0xFF)
    override fun readChar(): Char = readUnsignedShort().toChar()

    override fun readInt(): Int =
        ((readUnsignedByte() and 0xFF) shl 24) or
            ((readUnsignedByte() and 0xFF) shl 16) or
            ((readUnsignedByte() and 0xFF) shl 8) or
            (readUnsignedByte() and 0xFF)

    override fun readLong(): Long =
        ((readInt().toLong() and 0xFFFFFFFFL) shl 32) or (readInt().toLong() and 0xFFFFFFFFL)

    override fun readFloat(): Float = java.lang.Float.intBitsToFloat(readInt())
    override fun readDouble(): Double = java.lang.Double.longBitsToDouble(readLong())
    override fun readLine(): String? = DataInputStream(stream).readLine()
    override fun readUTF(): String = DataInputStream(stream).readUTF()

    override fun skipBytes(n: Int): Int {
        if (n <= 0) return 0
        val cur = channel.position()
        val target = minOf(channel.size(), cur + n)
        channel.position(target)
        return (target - cur).toInt()
    }

    override fun length(): Long = channel.size()
    override fun seek(pos: Long) { channel.position(pos.coerceIn(0L, channel.size())) }
    override fun getFilePointer(): Long = channel.position()
    override fun setLength(newLength: Long) { throw IOException("Read-only APE stream") }
    override fun write(b: ByteArray, off: Int, len: Int) { throw IOException("Read-only APE stream") }
    override fun isLocal(): Boolean = true
    override fun getFilename(): String = name
}
