package com.auralis.app

import java.io.File
import java.io.RandomAccessFile
import java.nio.charset.Charset

/**
 * Pure Kotlin DSF (Sony) and DSDIFF / DFF (Philips) parser.
 * Reads stream layout, DSD sample rate, duration, and ID3v2 tags / embedded cover art
 * without full-file buffering.
 */
object DsdParser {

    data class DsdHeader(
        val isDff: Boolean,
        val isLsbFirst: Boolean,
        val isCompressedDst: Boolean,
        val channelCount: Int,
        val sampleRate: Int,
        val sampleCountPerChannel: Long,
        val blockSizePerChannel: Int,
        val dataOffset: Long,
        val dataSize: Long,
        val durationMs: Long,
        val metadataOffset: Long,
        val metadataSize: Long
    ) {
        val dsdLevelLabel: String
            get() = when {
                sampleRate >= 22_000_000 -> "DSD512"
                sampleRate >= 11_000_000 -> "DSD256"
                sampleRate >= 5_000_000 -> "DSD128"
                sampleRate >= 2_500_000 -> "DSD64"
                else -> "DSD"
            }
    }

    data class DsdTags(
        val title: String? = null,
        val artist: String? = null,
        val album: String? = null
    )

    fun isDsdPath(path: String?): Boolean {
        if (path.isNullOrBlank()) return false
        val lower = path.lowercase()
        return lower.endsWith(".dsf") || lower.endsWith(".dff")
    }

    fun parseHeader(path: String): DsdHeader? {
        val file = File(path)
        if (!file.exists() || !file.isFile || file.length() < 40L) return null
        return try {
            RandomAccessFile(file, "r").use { raf ->
                val magic = ByteArray(4)
                raf.readFully(magic)
                val tag = String(magic, Charsets.US_ASCII)
                when (tag) {
                    "DSD " -> parseDsf(raf, file.length())
                    "FRM8" -> parseDff(raf, file.length())
                    else -> null
                }
            }
        } catch (_: Exception) {
            null
        }
    }

    fun readTags(path: String): DsdTags? {
        val header = parseHeader(path) ?: return null
        if (header.metadataOffset <= 0L || header.metadataSize <= 10L) return null
        return try {
            RandomAccessFile(path, "r").use { raf ->
                parseId3TagsOnly(raf, header.metadataOffset, header.metadataSize)
            }
        } catch (_: Exception) {
            null
        }
    }

    fun readEmbeddedCover(path: String): ByteArray? {
        val header = parseHeader(path) ?: return null
        if (header.metadataOffset <= 0L || header.metadataSize <= 10L) return null
        return try {
            RandomAccessFile(path, "r").use { raf ->
                parseId3ApicOnly(raf, header.metadataOffset, header.metadataSize)
            }
        } catch (_: Exception) {
            null
        }
    }

    // ── DSF Parser (Little Endian) ───────────────────────────────────────────

    private fun parseDsf(raf: RandomAccessFile, fileLen: Long): DsdHeader? {
        // Already read "DSD " (4 bytes)
        val dsdChunkRest = ByteArray(24)
        raf.readFully(dsdChunkRest)
        val dsdChunkSize = readU64LE(dsdChunkRest, 0)
        if (dsdChunkSize < 28L) return null
        val metadataOffset = readU64LE(dsdChunkRest, 16)

        raf.seek(dsdChunkSize)
        val fmtHeader = ByteArray(12)
        raf.readFully(fmtHeader)
        if (String(fmtHeader, 0, 4, Charsets.US_ASCII) != "fmt ") return null
        val fmtSize = readU64LE(fmtHeader, 4)
        if (fmtSize < 52L) return null

        val fmtBody = ByteArray(40)
        raf.readFully(fmtBody)
        val formatVersion = readU32LE(fmtBody, 0)
        val formatId = readU32LE(fmtBody, 4)
        if (formatVersion != 1 || formatId != 0) return null

        val channelCount = readU32LE(fmtBody, 12).coerceIn(1, 8)
        val sampleRate = readU32LE(fmtBody, 16)
        val bitsPerSample = readU32LE(fmtBody, 20) // 1 = LSB first, 8 = MSB first
        val sampleCount = readU64LE(fmtBody, 24)
        val blockSizePerChannel = readU32LE(fmtBody, 32).takeIf { it > 0 } ?: 4096

        if (sampleRate <= 0) return null

        val dataChunkOffset = dsdChunkSize + fmtSize
        if (dataChunkOffset + 12L > fileLen) return null
        raf.seek(dataChunkOffset)
        val dataHeader = ByteArray(12)
        raf.readFully(dataHeader)
        if (String(dataHeader, 0, 4, Charsets.US_ASCII) != "data") return null
        val dataChunkSize = readU64LE(dataHeader, 4)
        val dataOffset = dataChunkOffset + 12L
        val rawDataSize = (dataChunkSize - 12L).coerceAtLeast(0L)
        val maxAvail = (fileLen - dataOffset).coerceAtLeast(0L)
        val dataSize = if (rawDataSize in 1L..maxAvail) rawDataSize else maxAvail

        val durationMs = if (sampleCount > 0L) (sampleCount * 1000L) / sampleRate
        else ((dataSize * 8L / channelCount) * 1000L) / sampleRate

        val metaSize = if (metadataOffset in (dataOffset until fileLen)) fileLen - metadataOffset else 0L

        return DsdHeader(
            isDff = false,
            isLsbFirst = (bitsPerSample == 1),
            isCompressedDst = false,
            channelCount = channelCount,
            sampleRate = sampleRate,
            sampleCountPerChannel = sampleCount,
            blockSizePerChannel = blockSizePerChannel,
            dataOffset = dataOffset,
            dataSize = dataSize,
            durationMs = durationMs,
            metadataOffset = if (metaSize > 0L) metadataOffset else 0L,
            metadataSize = metaSize
        )
    }

    // ── DSDIFF / DFF Parser (Big Endian) ─────────────────────────────────────

    private fun parseDff(raf: RandomAccessFile, fileLen: Long): DsdHeader? {
        // Already read "FRM8" (4 bytes)
        val frmHeader = ByteArray(12)
        raf.readFully(frmHeader)
        val frmSize = readU64BE(frmHeader, 0)
        val formType = String(frmHeader, 8, 4, Charsets.US_ASCII)
        if (formType != "DSD ") return null

        val formEnd = minOf(fileLen, 12L + frmSize)
        var pos = 16L
        var channelCount = 2
        var sampleRate = 0
        var isCompressedDst = false
        var dataOffset = 0L
        var dataSize = 0L
        var metadataOffset = 0L
        var metadataSize = 0L

        val chunkHdr = ByteArray(12)
        while (pos + 12L <= formEnd) {
            raf.seek(pos)
            raf.readFully(chunkHdr)
            val id = String(chunkHdr, 0, 4, Charsets.US_ASCII)
            val size = readU64BE(chunkHdr, 4).coerceAtLeast(0L)
            val payloadStart = pos + 12L
            val nextPos = payloadStart + size + (size and 1L)

            when (id) {
                "PROP" -> {
                    if (size >= 4L && payloadStart + 4L <= formEnd) {
                        val propType = ByteArray(4)
                        raf.readFully(propType)
                        if (String(propType, Charsets.US_ASCII) == "SND ") {
                            var subPos = payloadStart + 4L
                            val subEnd = minOf(formEnd, payloadStart + size)
                            while (subPos + 12L <= subEnd) {
                                raf.seek(subPos)
                                raf.readFully(chunkHdr)
                                val subId = String(chunkHdr, 0, 4, Charsets.US_ASCII)
                                val subSize = readU64BE(chunkHdr, 4).coerceAtLeast(0L)
                                val subPayload = subPos + 12L
                                when (subId) {
                                    "FS  " -> if (subSize >= 4L) {
                                        val b = ByteArray(4)
                                        raf.readFully(b)
                                        sampleRate = readU32BE(b, 0)
                                    }
                                    "CHNL" -> if (subSize >= 2L) {
                                        val b = ByteArray(2)
                                        raf.readFully(b)
                                        channelCount = (((b[0].toInt() and 0xFF) shl 8) or (b[1].toInt() and 0xFF)).coerceIn(1, 8)
                                    }
                                    "CMPR" -> if (subSize >= 4L) {
                                        val b = ByteArray(4)
                                        raf.readFully(b)
                                        val cmpr = String(b, Charsets.US_ASCII)
                                        isCompressedDst = (cmpr == "DST ")
                                    }
                                }
                                val nextSub = subPayload + subSize + (subSize and 1L)
                                if (nextSub <= subPos) break
                                subPos = nextSub
                            }
                        }
                    }
                }
                "DSD " -> {
                    dataOffset = payloadStart
                    dataSize = minOf(size, (fileLen - payloadStart).coerceAtLeast(0L))
                }
                "ID3 " -> {
                    metadataOffset = payloadStart
                    metadataSize = minOf(size, (fileLen - payloadStart).coerceAtLeast(0L))
                }
            }

            if (nextPos <= pos) break
            pos = nextPos
        }

        if (sampleRate <= 0 || dataOffset <= 0L || dataSize <= 0L) return null
        val sampleCount = (dataSize * 8L) / channelCount
        val durationMs = (sampleCount * 1000L) / sampleRate

        return DsdHeader(
            isDff = true,
            isLsbFirst = false,
            isCompressedDst = isCompressedDst,
            channelCount = channelCount,
            sampleRate = sampleRate,
            sampleCountPerChannel = sampleCount,
            blockSizePerChannel = 4096,
            dataOffset = dataOffset,
            dataSize = dataSize,
            durationMs = durationMs,
            metadataOffset = metadataOffset,
            metadataSize = metadataSize
        )
    }

    // ── Minimal ID3v2.3 / v2.4 Reader (Tags + APIC) ──────────────────────────

    private fun readId3Bytes(raf: RandomAccessFile, offset: Long, maxLen: Long, capBytes: Int): ByteArray? {
        if (maxLen < 10L) return null
        raf.seek(offset)
        val hdr = ByteArray(10)
        raf.readFully(hdr)
        if (hdr[0] != 'I'.code.toByte() || hdr[1] != 'D'.code.toByte() || hdr[2] != '3'.code.toByte()) return null
        val versionMajor = hdr[3].toInt() and 0xFF
        val tagSize = readSyncSafe32(hdr, 6)
        val total = minOf(maxLen, (10L + tagSize).coerceAtLeast(10L), capBytes.toLong()).toInt()
        if (total <= 10) return null
        val buf = ByteArray(total)
        System.arraycopy(hdr, 0, buf, 0, 10)
        raf.readFully(buf, 10, total - 10)
        return buf
    }

    private fun parseId3TagsOnly(raf: RandomAccessFile, offset: Long, maxLen: Long): DsdTags? {
        val buf = readId3Bytes(raf, offset, maxLen, 512 * 1024) ?: return null
        val versionMajor = buf[3].toInt() and 0xFF
        val flags = buf[5].toInt() and 0xFF
        var pos = 10
        if ((flags and 0x40) != 0 && pos + 4 <= buf.size) {
            val extSize = if (versionMajor >= 4) readSyncSafe32(buf, pos) else readU32BE(buf, pos)
            pos += if (versionMajor >= 4) extSize.coerceAtLeast(4) else (extSize + 4)
        }
        var title: String? = null
        var artist: String? = null
        var album: String? = null

        while (pos + 10 <= buf.size) {
            if (buf[pos] == 0.toByte()) break
            val frameId = String(buf, pos, 4, Charsets.US_ASCII)
            val frameSize = if (versionMajor >= 4) readSyncSafe32(buf, pos + 4) else readU32BE(buf, pos + 4)
            pos += 10
            if (frameSize <= 0 || pos + frameSize > buf.size) break
            when (frameId) {
                "TIT2" -> title = decodeId3Text(buf, pos, frameSize)
                "TPE1" -> artist = decodeId3Text(buf, pos, frameSize)
                "TALB" -> album = decodeId3Text(buf, pos, frameSize)
            }
            pos += frameSize
        }
        if (title == null && artist == null && album == null) return null
        return DsdTags(title = title, artist = artist, album = album)
    }

    private fun parseId3ApicOnly(raf: RandomAccessFile, offset: Long, maxLen: Long): ByteArray? {
        val buf = readId3Bytes(raf, offset, maxLen, 8 * 1024 * 1024) ?: return null
        val versionMajor = buf[3].toInt() and 0xFF
        val flags = buf[5].toInt() and 0xFF
        var pos = 10
        if ((flags and 0x40) != 0 && pos + 4 <= buf.size) {
            val extSize = if (versionMajor >= 4) readSyncSafe32(buf, pos) else readU32BE(buf, pos)
            pos += if (versionMajor >= 4) extSize.coerceAtLeast(4) else (extSize + 4)
        }
        while (pos + 10 <= buf.size) {
            if (buf[pos] == 0.toByte()) break
            val frameId = String(buf, pos, 4, Charsets.US_ASCII)
            val frameSize = if (versionMajor >= 4) readSyncSafe32(buf, pos + 4) else readU32BE(buf, pos + 4)
            pos += 10
            if (frameSize <= 0 || pos + frameSize > buf.size) break
            if (frameId == "APIC" && frameSize > 4) {
                val enc = buf[pos].toInt() and 0xFF
                var p = pos + 1
                val frameEnd = pos + frameSize
                while (p < frameEnd && buf[p] != 0.toByte()) p++ // MIME string
                p++ // null terminator
                if (p >= frameEnd) return null
                p++ // picture type byte
                // Description (null-terminated according to encoding)
                if (enc == 1 || enc == 2) {
                    while (p + 1 < frameEnd && !(buf[p] == 0.toByte() && buf[p + 1] == 0.toByte())) p += 2
                    p += 2
                } else {
                    while (p < frameEnd && buf[p] != 0.toByte()) p++
                    p++
                }
                if (p < frameEnd) {
                    return buf.copyOfRange(p, frameEnd)
                }
            }
            pos += frameSize
        }
        return null
    }

    private fun decodeId3Text(buf: ByteArray, offset: Int, len: Int): String? {
        if (len <= 1) return null
        val enc = buf[offset].toInt() and 0xFF
        val charset: Charset = when (enc) {
            1 -> Charsets.UTF_16
            2 -> Charsets.UTF_16BE
            3 -> Charsets.UTF_8
            else -> Charsets.ISO_8859_1
        }
        return String(buf, offset + 1, len - 1, charset)
            .trim { it <= ' ' || it == '\u0000' }
            .takeIf { it.isNotEmpty() }
    }

    private fun readSyncSafe32(b: ByteArray, o: Int): Int =
        ((b[o].toInt() and 0x7F) shl 21) or
            ((b[o + 1].toInt() and 0x7F) shl 14) or
            ((b[o + 2].toInt() and 0x7F) shl 7) or
            (b[o + 3].toInt() and 0x7F)

    private fun readU32LE(b: ByteArray, o: Int): Int =
        (b[o].toInt() and 0xFF) or
            ((b[o + 1].toInt() and 0xFF) shl 8) or
            ((b[o + 2].toInt() and 0xFF) shl 16) or
            ((b[o + 3].toInt() and 0xFF) shl 24)

    private fun readU32BE(b: ByteArray, o: Int): Int =
        ((b[o].toInt() and 0xFF) shl 24) or
            ((b[o + 1].toInt() and 0xFF) shl 16) or
            ((b[o + 2].toInt() and 0xFF) shl 8) or
            (b[o + 3].toInt() and 0xFF)

    private fun readU64LE(b: ByteArray, o: Int): Long {
        var v = 0L
        for (i in 7 downTo 0) v = (v shl 8) or (b[o + i].toLong() and 0xFFL)
        return v
    }

    private fun readU64BE(b: ByteArray, o: Int): Long {
        var v = 0L
        for (i in 0..7) v = (v shl 8) or (b[o + i].toLong() and 0xFFL)
        return v
    }
}
