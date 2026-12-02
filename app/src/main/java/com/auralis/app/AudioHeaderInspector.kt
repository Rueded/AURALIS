package com.auralis.app

import android.media.AudioFormat
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets

/**
 * 64KB 轻量级二进制音频文件头与标签检查器。
 * 在触发较重的 jaudiotagger 全文件解析前，直接读取文件前 64KB 提取采样率、位深、声道数、时长、
 * 内嵌基础标签与 ReplayGain；若头块已完备则直接跳过 jaudiotagger，显著提升大曲库扫描速度。
 */
data class InspectedAudioMeta(
    val codec: String,
    val sampleRate: Int = 0,
    val bitDepth: Int = 0,
    val channels: Int = 0,
    val durationMs: Long = 0L,
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
    val trackNumber: Int = 0,
    val discNumber: Int = 0,
    val replayGain: Float = 0f,
    val albumReplayGain: Float = 0f,
    val tagsParsed: Boolean = false
)

object AudioHeaderInspector {

    const val HEADER_PEEK_BYTES = 64 * 1024

    fun inspectFile(file: File): InspectedAudioMeta? {
        if (!file.exists() || !file.canRead()) return null
        val len = file.length()
        val buf = try {
            FileInputStream(file).use { input ->
                readUpTo(input, HEADER_PEEK_BYTES)
            }
        } catch (_: Exception) {
            return null
        }
        return inspectBytes(buf, file.name, len)
    }

    fun inspectBytes(bytes: ByteArray, fileName: String = "", fileSizeBytes: Long = 0L): InspectedAudioMeta? {
        if (bytes.size < 4) return null

        if (bytes.startsWithAscii(0, "fLaC")) {
            return parseFlac(bytes)
        }
        if (bytes.size >= 44 && bytes.startsWithAscii(0, "RIFF") && bytes.startsWithAscii(8, "WAVE")) {
            return parseWav(bytes)
        }
        if (bytes.size >= 32 && bytes.startsWithAscii(0, "MAC ")) {
            return parseApeHeader(bytes)
        }
        if (bytes.size >= 32 && bytes.startsWithAscii(4, "ftyp")) {
            return parseM4a(bytes)
        }
        if (bytes.startsWithAscii(0, "ID3") || isMpegSyncAt(bytes, 0) || fileName.endsWith(".mp3", ignoreCase = true)) {
            return parseMp3(bytes, fileSizeBytes)
        }
        return null
    }

    /**
     * 后备路径位深兜底：优先使用文件头/MediaExtractor 真实 PCM 编码，其次按无损封装给默认有效位深（不留 0）。
     * 有损格式（MP3/AAC/OGG/OPUS）返回 0，避免误标为 16bit。
     */
    fun resolveFallbackBitDepth(
        pathOrExt: String,
        headerBitDepth: Int = 0,
        pcmEncoding: Int? = null
    ): Int {
        if (headerBitDepth > 0) return headerBitDepth
        when (pcmEncoding) {
            AudioFormat.ENCODING_PCM_8BIT -> return 8
            AudioFormat.ENCODING_PCM_16BIT -> return 16
            AudioFormat.ENCODING_PCM_24BIT_PACKED -> return 24
            AudioFormat.ENCODING_PCM_32BIT, AudioFormat.ENCODING_PCM_FLOAT -> return 32
        }
        val ext = pathOrExt.substringAfterLast('.').lowercase()
        return when (ext) {
            "dsf", "dff" -> 1
            "flac", "wav", "aiff", "aif", "ape", "alac", "wv", "pcm" -> 16
            else -> 0
        }
    }

    private fun parseFlac(bytes: ByteArray): InspectedAudioMeta? {
        if (bytes.size < 42) return null
        var offset = 4
        var sampleRate = 0
        var channels = 0
        var bitDepth = 0
        var durationMs = 0L

        var title: String? = null
        var artist: String? = null
        var album: String? = null
        var trackNumber = 0
        var discNumber = 0
        var trackGain = 0f
        var albumGain = 0f
        var vorbisFound = false
        var hasMoreBlocks = true

        while (hasMoreBlocks && offset + 4 <= bytes.size) {
            val headerByte = bytes[offset].toInt() and 0xFF
            val isLast = (headerByte and 0x80) != 0
            val blockType = headerByte and 0x7F
            val blockLen = ((bytes[offset + 1].toInt() and 0xFF) shl 16) or
                ((bytes[offset + 2].toInt() and 0xFF) shl 8) or
                (bytes[offset + 3].toInt() and 0xFF)
            val bodyStart = offset + 4
            if (blockLen < 0 || bodyStart + blockLen > bytes.size) break

            if (blockType == 0 && blockLen >= 34) {
                val b10 = bytes[bodyStart + 10].toInt() and 0xFF
                val b11 = bytes[bodyStart + 11].toInt() and 0xFF
                val b12 = bytes[bodyStart + 12].toInt() and 0xFF
                val b13 = bytes[bodyStart + 13].toInt() and 0xFF
                val b14 = bytes[bodyStart + 14].toInt() and 0xFF
                val b15 = bytes[bodyStart + 15].toInt() and 0xFF
                val b16 = bytes[bodyStart + 16].toInt() and 0xFF
                val b17 = bytes[bodyStart + 17].toInt() and 0xFF

                sampleRate = (b10 shl 12) or (b11 shl 4) or (b12 ushr 4)
                channels = ((b12 ushr 1) and 0x07) + 1
                bitDepth = (((b12 and 0x01) shl 4) or (b13 ushr 4)) + 1
                val totalSamples = ((b13.toLong() and 0x0F) shl 32) or
                    (b14.toLong() shl 24) or
                    (b15.toLong() shl 16) or
                    (b16.toLong() shl 8) or
                    b17.toLong()
                if (sampleRate > 0 && totalSamples > 0L) {
                    durationMs = (totalSamples * 1000L) / sampleRate
                }
            } else if (blockType == 4 && blockLen >= 8) {
                val vc = parseVorbisComments(bytes, bodyStart, blockLen)
                if (vc != null) {
                    vorbisFound = true
                    title = vc.title ?: title
                    artist = vc.artist ?: artist
                    album = vc.album ?: album
                    if (vc.trackNumber > 0) trackNumber = vc.trackNumber
                    if (vc.discNumber > 0) discNumber = vc.discNumber
                    if (vc.trackGain != 0f) trackGain = vc.trackGain
                    if (vc.albumGain != 0f) albumGain = vc.albumGain
                }
            }

            offset = bodyStart + blockLen
            hasMoreBlocks = !isLast
        }

        if (sampleRate <= 0) return null
        return InspectedAudioMeta(
            codec = "FLAC",
            sampleRate = sampleRate,
            bitDepth = bitDepth.takeIf { it in 4..32 } ?: 16,
            channels = channels.takeIf { it in 1..16 } ?: 2,
            durationMs = durationMs,
            title = title,
            artist = artist,
            album = album,
            trackNumber = trackNumber,
            discNumber = discNumber,
            replayGain = trackGain,
            albumReplayGain = albumGain,
            tagsParsed = vorbisFound && !title.isNullOrBlank()
        )
    }

    private fun parseWav(bytes: ByteArray): InspectedAudioMeta? {
        var offset = 12
        var channels = 0
        var sampleRate = 0
        var bitDepth = 0
        var byteRate = 0
        var dataBytes = 0L

        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        while (offset + 8 <= bytes.size) {
            val chunkId = bytes.decodeAscii(offset, 4)
            val chunkSizeU = buf.getInt(offset + 4).toLong() and 0xFFFFFFFFL
            val chunkSize = chunkSizeU.toInt()
            val bodyStart = offset + 8
            if (chunkId == "fmt " && bodyStart + 16 <= bytes.size) {
                channels = buf.getShort(bodyStart + 2).toInt() and 0xFFFF
                sampleRate = buf.getInt(bodyStart + 4)
                byteRate = buf.getInt(bodyStart + 8)
                bitDepth = buf.getShort(bodyStart + 14).toInt() and 0xFFFF
                val audioFormat = buf.getShort(bodyStart).toInt() and 0xFFFF
                // WAVE_FORMAT_EXTENSIBLE (0xFFFE) 校验 SubFormat 第 24 字节
                if (audioFormat == 0xFFFE && bodyStart + 40 <= bytes.size) {
                    val validBits = buf.getShort(bodyStart + 18).toInt() and 0xFFFF
                    if (validBits in 8..32) bitDepth = validBits
                }
            } else if (chunkId == "data") {
                dataBytes = chunkSizeU
                break
            }
            if (chunkSizeU == 0L) break
            val step = 8L + chunkSizeU + (chunkSizeU and 1L)
            if (step <= 0L || offset + step > Int.MAX_VALUE) break
            offset += step.toInt()
        }

        if (sampleRate <= 0) return null
        val effectiveByteRate = if (byteRate > 0) byteRate.toLong()
        else if (channels > 0 && bitDepth > 0) (sampleRate.toLong() * channels * (bitDepth / 8)) else 0L
        val durationMs = if (dataBytes > 0L && effectiveByteRate > 0L) {
            (dataBytes * 1000L) / effectiveByteRate
        } else 0L

        return InspectedAudioMeta(
            codec = "WAV",
            sampleRate = sampleRate,
            bitDepth = bitDepth.takeIf { it in 8..64 } ?: 16,
            channels = channels.takeIf { it in 1..16 } ?: 2,
            durationMs = durationMs
        )
    }

    private fun parseApeHeader(bytes: ByteArray): InspectedAudioMeta? {
        if (bytes.size < 32) return null
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val fileVersion = buf.getShort(4).toInt() and 0xFFFF
        var sampleRate = 0
        var channels = 0
        var bitDepth = 0
        var totalSamples = 0L

        if (fileVersion >= 3980 && bytes.size >= 52) {
            val descriptorBytes = buf.getInt(8).coerceAtLeast(52)
            val hdrStart = descriptorBytes
            if (hdrStart + 24 <= bytes.size) {
                val blocksPerFrame = buf.getInt(hdrStart + 4).toLong() and 0xFFFFFFFFL
                val finalFrameBlocks = buf.getInt(hdrStart + 8).toLong() and 0xFFFFFFFFL
                val totalFrames = buf.getInt(hdrStart + 12).toLong() and 0xFFFFFFFFL
                bitDepth = buf.getShort(hdrStart + 16).toInt() and 0xFFFF
                channels = buf.getShort(hdrStart + 18).toInt() and 0xFFFF
                sampleRate = buf.getInt(hdrStart + 20)
                if (totalFrames > 0L) {
                    totalSamples = (totalFrames - 1L) * blocksPerFrame + finalFrameBlocks
                }
            }
        } else if (bytes.size >= 32) {
            // MAC < 3.98 header
            val compression = buf.getShort(6).toInt() and 0xFFFF
            channels = buf.getShort(10).toInt() and 0xFFFF
            sampleRate = buf.getInt(12)
            val totalFrames = buf.getInt(24).toLong() and 0xFFFFFFFFL
            val finalFrameBlocks = buf.getInt(28).toLong() and 0xFFFFFFFFL
            bitDepth = 16
            val blocksPerFrame = if (fileVersion >= 3950) 73728L * 4L else if (compression >= 4000) 73728L else 9216L
            if (totalFrames > 0L) {
                totalSamples = (totalFrames - 1L) * blocksPerFrame + finalFrameBlocks
            }
        }

        if (sampleRate <= 0) return null
        val durationMs = if (totalSamples > 0L) (totalSamples * 1000L) / sampleRate else 0L
        return InspectedAudioMeta(
            codec = "APE",
            sampleRate = sampleRate,
            bitDepth = bitDepth.takeIf { it in 8..32 } ?: 16,
            channels = channels.takeIf { it in 1..8 } ?: 2,
            durationMs = durationMs
        )
    }

    private fun parseM4a(bytes: ByteArray): InspectedAudioMeta? {
        val alacIdx = bytes.indexOfAscii("alac")
        if (alacIdx < 0) return null
        val secondAlac = bytes.indexOfAscii("alac", alacIdx + 4)
        val cookieStart = if (secondAlac >= 0) secondAlac else alacIdx
        if (cookieStart + 32 > bytes.size) return null

        val bitDepth = bytes[cookieStart + 13].toInt() and 0xFF
        val channels = bytes[cookieStart + 17].toInt() and 0xFF
        val sampleRate = ByteBuffer.wrap(bytes, cookieStart + 28, 4).order(ByteOrder.BIG_ENDIAN).int
        if (bitDepth !in listOf(16, 20, 24, 32) || channels !in 1..8 || sampleRate !in 8000..384000) {
            return null
        }
        return InspectedAudioMeta(
            codec = "ALAC",
            sampleRate = sampleRate,
            bitDepth = bitDepth,
            channels = channels
        )
    }

    private fun parseMp3(bytes: ByteArray, fileSizeBytes: Long): InspectedAudioMeta? {
        var offset = 0
        var title: String? = null
        var artist: String? = null
        var album: String? = null
        var trackNumber = 0
        var discNumber = 0
        var trackGain = 0f
        var albumGain = 0f
        var parsedId3Tags = false

        if (bytes.size >= 10 && bytes.startsWithAscii(0, "ID3")) {
            val tagSize = synchsafeInt(bytes, 6)
            val id3End = minOf(bytes.size, 10 + tagSize)
            if (10 + tagSize <= bytes.size) {
                val id3Meta = parseId3v2Frames(bytes, 10, id3End, bytes[3].toInt() and 0xFF)
                title = id3Meta.title
                artist = id3Meta.artist
                album = id3Meta.album
                trackNumber = id3Meta.trackNumber
                discNumber = id3Meta.discNumber
                trackGain = id3Meta.trackGain
                albumGain = id3Meta.albumGain
                parsedId3Tags = !title.isNullOrBlank()
            }
            offset = 10 + tagSize
        }

        if (offset >= bytes.size - 4) {
            return if (parsedId3Tags) {
                InspectedAudioMeta(
                    codec = "MP3",
                    title = title,
                    artist = artist,
                    album = album,
                    trackNumber = trackNumber,
                    discNumber = discNumber,
                    replayGain = trackGain,
                    albumReplayGain = albumGain,
                    tagsParsed = true
                )
            } else null
        }

        val syncPos = findNextMpegSync(bytes, offset)
        if (syncPos < 0 || syncPos + 4 > bytes.size) return null

        val b1 = bytes[syncPos + 1].toInt() and 0xFF
        val b2 = bytes[syncPos + 2].toInt() and 0xFF
        val b3 = bytes[syncPos + 3].toInt() and 0xFF
        val versionId = (b1 ushr 3) and 0x03 // 3 = MPEG 1, 2 = MPEG 2, 0 = MPEG 2.5
        val srIndex = (b2 ushr 2) and 0x03
        val bitrateIndex = (b2 ushr 4) and 0x0F
        val channelMode = (b3 ushr 6) and 0x03

        val sampleRate = when (versionId) {
            3 -> intArrayOf(44100, 48000, 32000, 0)[srIndex]
            2 -> intArrayOf(22050, 24000, 16000, 0)[srIndex]
            0 -> intArrayOf(11025, 12000, 8000, 0)[srIndex]
            else -> 0
        }
        val channels = if (channelMode == 3) 1 else 2

        var durationMs = 0L
        val xingOffset = syncPos + if (versionId == 3) { if (channels == 1) 21 else 36 } else { if (channels == 1) 13 else 21 }
        if (xingOffset + 12 <= bytes.size && (bytes.startsWithAscii(xingOffset, "Xing") || bytes.startsWithAscii(xingOffset, "Info"))) {
            val flags = ByteBuffer.wrap(bytes, xingOffset + 4, 4).order(ByteOrder.BIG_ENDIAN).int
            if ((flags and 0x01) != 0 && xingOffset + 12 <= bytes.size) {
                val frames = ByteBuffer.wrap(bytes, xingOffset + 8, 4).order(ByteOrder.BIG_ENDIAN).int.toLong() and 0xFFFFFFFFL
                val samplesPerFrame = if (versionId == 3) 1152L else 576L
                if (frames > 0L && sampleRate > 0) {
                    durationMs = (frames * samplesPerFrame * 1000L) / sampleRate
                }
            }
        }
        if (durationMs <= 0L && versionId == 3 && bitrateIndex in 1..14 && fileSizeBytes > offset) {
            val mpeg1L3Bitrates = intArrayOf(0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320, 0)
            val kbps = mpeg1L3Bitrates[bitrateIndex]
            if (kbps > 0) {
                durationMs = ((fileSizeBytes - offset) * 8L) / kbps
            }
        }

        return InspectedAudioMeta(
            codec = "MP3",
            sampleRate = sampleRate,
            bitDepth = 0,
            channels = channels,
            durationMs = durationMs,
            title = title,
            artist = artist,
            album = album,
            trackNumber = trackNumber,
            discNumber = discNumber,
            replayGain = trackGain,
            albumReplayGain = albumGain,
            tagsParsed = parsedId3Tags
        )
    }

    private data class TagBlock(
        val title: String? = null,
        val artist: String? = null,
        val album: String? = null,
        val trackNumber: Int = 0,
        val discNumber: Int = 0,
        val trackGain: Float = 0f,
        val albumGain: Float = 0f
    )

    private fun parseVorbisComments(bytes: ByteArray, start: Int, len: Int): TagBlock? {
        val end = start + len
        if (start + 8 > end) return null
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val vendorLen = buf.getInt(start)
        if (vendorLen < 0 || start + 8L + vendorLen > end) return null
        var pos = start + 4 + vendorLen
        val count = buf.getInt(pos)
        pos += 4
        if (count < 0 || count > 4096) return null

        var title: String? = null
        var artist: String? = null
        var album: String? = null
        var trackNumber = 0
        var discNumber = 0
        var trackGain = 0f
        var albumGain = 0f

        for (i in 0 until count) {
            if (pos + 4 > end) break
            val itemLen = buf.getInt(pos)
            pos += 4
            if (itemLen <= 0 || pos + itemLen > end) {
                if (itemLen < 0) break else { pos += itemLen.coerceAtLeast(0); continue }
            }
            val comment = String(bytes, pos, itemLen, StandardCharsets.UTF_8)
            pos += itemLen
            val eqIdx = comment.indexOf('=')
            if (eqIdx <= 0) continue
            val key = comment.substring(0, eqIdx).trim().uppercase()
            val value = comment.substring(eqIdx + 1).trim()
            if (value.isEmpty()) continue
            when (key) {
                "TITLE" -> if (title == null) title = value
                "ARTIST" -> if (artist == null) artist = value
                "ALBUM" -> if (album == null) album = value
                "TRACKNUMBER" -> if (trackNumber == 0) trackNumber = value.substringBefore('/').trim().toIntOrNull()?.coerceAtLeast(0) ?: 0
                "DISCNUMBER" -> if (discNumber == 0) discNumber = value.substringBefore('/').trim().toIntOrNull()?.coerceAtLeast(1) ?: 0
                "REPLAYGAIN_TRACK_GAIN" -> trackGain = parseDbGain(value) ?: trackGain
                "REPLAYGAIN_ALBUM_GAIN" -> albumGain = parseDbGain(value) ?: albumGain
            }
        }
        return TagBlock(title, artist, album, trackNumber, discNumber, trackGain, albumGain)
    }

    private fun parseId3v2Frames(bytes: ByteArray, start: Int, end: Int, majorVer: Int): TagBlock {
        var pos = start
        var title: String? = null
        var artist: String? = null
        var album: String? = null
        var trackNumber = 0
        var discNumber = 0
        var trackGain = 0f
        var albumGain = 0f
        val hdrSize = if (majorVer == 2) 6 else 10

        while (pos + hdrSize <= end) {
            if (bytes[pos] == 0.toByte()) break
            val frameId = if (majorVer == 2) bytes.decodeAscii(pos, 3) else bytes.decodeAscii(pos, 4)
            val frameLen = when (majorVer) {
                2 -> ((bytes[pos + 3].toInt() and 0xFF) shl 16) or ((bytes[pos + 4].toInt() and 0xFF) shl 8) or (bytes[pos + 5].toInt() and 0xFF)
                4 -> synchsafeInt(bytes, pos + 4)
                else -> ByteBuffer.wrap(bytes, pos + 4, 4).order(ByteOrder.BIG_ENDIAN).int
            }
            pos += hdrSize
            if (frameLen <= 0 || pos + frameLen > end) break

            if (frameId == "TIT2" || frameId == "TT2" || frameId == "TPE1" || frameId == "TP1" ||
                frameId == "TALB" || frameId == "TAL" || frameId == "TRCK" || frameId == "TRK" ||
                frameId == "TPOS" || frameId == "TPA"
            ) {
                val text = decodeId3Text(bytes, pos, frameLen)
                if (!text.isNullOrBlank()) {
                    when (frameId) {
                        "TIT2", "TT2" -> title = text
                        "TPE1", "TP1" -> artist = text
                        "TALB", "TAL" -> album = text
                        "TRCK", "TRK" -> trackNumber = text.substringBefore('/').trim().toIntOrNull()?.coerceAtLeast(0) ?: 0
                        "TPOS", "TPA" -> discNumber = text.substringBefore('/').trim().toIntOrNull()?.coerceAtLeast(1) ?: 0
                    }
                }
            } else if (frameId == "TXXX" && frameLen >= 3) {
                val pair = decodeId3Txxx(bytes, pos, frameLen)
                if (pair != null) {
                    when (pair.first.uppercase()) {
                        "REPLAYGAIN_TRACK_GAIN" -> trackGain = parseDbGain(pair.second) ?: trackGain
                        "REPLAYGAIN_ALBUM_GAIN" -> albumGain = parseDbGain(pair.second) ?: albumGain
                    }
                }
            }
            pos += frameLen
        }
        return TagBlock(title, artist, album, trackNumber, discNumber, trackGain, albumGain)
    }

    private fun decodeId3Text(bytes: ByteArray, start: Int, len: Int): String? {
        if (len < 2) return null
        val enc = bytes[start].toInt() and 0xFF
        val charset = id3Charset(enc, bytes, start + 1, len - 1)
        val skipBom = if ((enc == 1 || enc == 2) && len >= 3 &&
            ((bytes[start + 1] == 0xFF.toByte() && bytes[start + 2] == 0xFE.toByte()) ||
                (bytes[start + 1] == 0xFE.toByte() && bytes[start + 2] == 0xFF.toByte()))
        ) 2 else 0
        val strStart = start + 1 + skipBom
        val strLen = (len - 1 - skipBom).coerceAtLeast(0)
        return String(bytes, strStart, strLen, charset).trimEnd('\u0000').trim()
    }

    private fun decodeId3Txxx(bytes: ByteArray, start: Int, len: Int): Pair<String, String>? {
        val enc = bytes[start].toInt() and 0xFF
        val charset = id3Charset(enc, bytes, start + 1, len - 1)
        val raw = String(bytes, start + 1, len - 1, charset).trimStart('\uFEFF')
        val sep = raw.indexOf('\u0000')
        if (sep <= 0) return null
        return raw.substring(0, sep).trim() to raw.substring(sep + 1).trimEnd('\u0000').trim()
    }

    private fun id3Charset(enc: Int, bytes: ByteArray, offset: Int, len: Int): Charset = when (enc) {
        1 -> if (len >= 2 && bytes[offset] == 0xFE.toByte() && bytes[offset + 1] == 0xFF.toByte()) {
            StandardCharsets.UTF_16BE
        } else StandardCharsets.UTF_16LE
        2 -> StandardCharsets.UTF_16BE
        3 -> StandardCharsets.UTF_8
        else -> StandardCharsets.ISO_8859_1
    }

    private fun parseDbGain(raw: String): Float? =
        raw.replace(Regex("[^0-9.\\-]"), "").toFloatOrNull()

    private fun synchsafeInt(bytes: ByteArray, offset: Int): Int =
        ((bytes[offset].toInt() and 0x7F) shl 21) or
            ((bytes[offset + 1].toInt() and 0x7F) shl 14) or
            ((bytes[offset + 2].toInt() and 0x7F) shl 7) or
            (bytes[offset + 3].toInt() and 0x7F)

    private fun isMpegSyncAt(bytes: ByteArray, offset: Int): Boolean {
        if (offset + 4 > bytes.size) return false
        val b0 = bytes[offset].toInt() and 0xFF
        val b1 = bytes[offset + 1].toInt() and 0xFF
        val b2 = bytes[offset + 2].toInt() and 0xFF
        return b0 == 0xFF && (b1 and 0xE0) == 0xE0 && ((b1 ushr 1) and 0x03) != 0 && ((b2 ushr 2) and 0x03) != 3
    }

    private fun findNextMpegSync(bytes: ByteArray, start: Int): Int {
        for (i in start.coerceAtLeast(0) until (bytes.size - 4)) {
            if (isMpegSyncAt(bytes, i)) return i
        }
        return -1
    }

    private fun readUpTo(input: java.io.InputStream, maxBytes: Int): ByteArray {
        val out = ByteArray(maxBytes)
        var total = 0
        while (total < maxBytes) {
            val n = input.read(out, total, maxBytes - total)
            if (n <= 0) break
            total += n
        }
        return if (total == maxBytes) out else out.copyOf(total)
    }

    private fun ByteArray.startsWithAscii(offset: Int, ascii: String): Boolean {
        if (offset < 0 || offset + ascii.length > size) return false
        for (i in ascii.indices) {
            if ((this[offset + i].toInt() and 0xFF) != ascii[i].code) return false
        }
        return true
    }

    private fun ByteArray.decodeAscii(offset: Int, length: Int): String =
        if (offset < 0 || offset + length > size) "" else String(this, offset, length, StandardCharsets.US_ASCII)

    private fun ByteArray.indexOfAscii(target: String, startOffset: Int = 0): Int {
        if (target.isEmpty()) return -1
        for (i in startOffset.coerceAtLeast(0)..(size - target.length)) {
            if (startsWithAscii(i, target)) return i
        }
        return -1
    }
}
