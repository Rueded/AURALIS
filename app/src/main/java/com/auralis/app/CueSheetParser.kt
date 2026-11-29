package com.auralis.app

import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/**
 * Pure-Kotlin `.cue` cue-sheet parser supporting multi-file and single-file CUE albums,
 * `mm:ss:ff` (75 fps) timestamps, and UTF-8 / UTF-16 / GB18030 auto-detection.
 */
object CueSheetParser {

    private const val CUE_MARKER = "#cue="

    data class CueTrack(
        val trackNumber: Int,
        val title: String,
        val performer: String,
        val album: String,
        val audioFileName: String,
        val startMs: Long,
        val endMs: Long
    )

    fun isCueTrack(songData: String): Boolean = songData.contains(CUE_MARKER)

    fun sourcePath(songData: String): String = songData.substringBefore(CUE_MARKER)

    fun buildCueKey(audioPath: String, trackNumber: Int): String = "$audioPath$CUE_MARKER$trackNumber"

    /** Parses CUE `mm:ss:ff` (75 CD frames per second) into milliseconds. */
    fun parseTimestampMs(raw: String): Long? {
        val parts = raw.trim().split(":")
        if (parts.size != 3) return null
        val mins = parts[0].toLongOrNull() ?: return null
        val secs = parts[1].toLongOrNull() ?: return null
        val frames = parts[2].toLongOrNull() ?: return null
        if (mins < 0 || secs < 0 || frames < 0) return null
        return mins * 60_000L + secs * 1000L + (frames * 1000L) / 75L
    }

    /** Detects UTF-8 BOM / UTF-16 BOM / valid UTF-8, falling back to GB18030 for legacy Chinese `.cue` files. */
    fun readTextAutoCharset(file: File): String {
        val bytes = file.readBytes()
        if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) {
            return String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
        }
        if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) {
            return String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
        }
        if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
            return String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
        }
        return try {
            val decoder = Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
            decoder.decode(ByteBuffer.wrap(bytes)).toString()
        } catch (_: Throwable) {
            try {
                String(bytes, Charset.forName("GB18030"))
            } catch (_: Throwable) {
                String(bytes, Charsets.ISO_8859_1)
            }
        }
    }

    fun parseCueContent(
        content: String,
        fallbackAlbum: String = "",
        fallbackArtist: String = ""
    ): List<CueTrack> {
        val rawTracks = mutableListOf<MutableTrack>()
        var albumTitle = fallbackAlbum
        var albumArtist = fallbackArtist
        var currentFile = ""
        var currentTrack: MutableTrack? = null

        content.lineSequence().forEach { rawLine ->
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("REM ", ignoreCase = true)) return@forEach

            val upper = line.uppercase()
            when {
                upper.startsWith("FILE ") -> {
                    currentTrack?.let { rawTracks.add(it); currentTrack = null }
                    currentFile = extractFileName(line.substring(5))
                }
                upper.startsWith("TRACK ") -> {
                    currentTrack?.let { rawTracks.add(it) }
                    val parts = line.split(Regex("\\s+"))
                    val num = parts.getOrNull(1)?.toIntOrNull() ?: (rawTracks.size + 1)
                    val isAudio = parts.getOrNull(2)?.equals("AUDIO", ignoreCase = true) ?: true
                    currentTrack = if (isAudio && currentFile.isNotEmpty()) {
                        MutableTrack(
                            trackNumber = num,
                            audioFileName = currentFile,
                            title = "Track ${num.toString().padStart(2, '0')}",
                            performer = "",
                            album = albumTitle
                        )
                    } else null
                }
                upper.startsWith("TITLE ") -> {
                    val value = unquote(line.substring(6))
                    if (currentTrack == null) {
                        if (value.isNotBlank()) albumTitle = value
                    } else if (value.isNotBlank()) {
                        currentTrack?.title = value
                    }
                }
                upper.startsWith("PERFORMER ") -> {
                    val value = unquote(line.substring(10))
                    if (currentTrack == null) {
                        if (value.isNotBlank()) albumArtist = value
                    } else if (value.isNotBlank()) {
                        currentTrack?.performer = value
                    }
                }
                upper.startsWith("INDEX 01 ") -> {
                    val ts = parseTimestampMs(line.substring(9))
                    if (ts != null) currentTrack?.startMs = ts
                }
            }
        }
        currentTrack?.let { rawTracks.add(it) }

        // Compute endMs for consecutive tracks pointing to the same audio file
        val valid = rawTracks.filter { it.startMs >= 0L && it.audioFileName.isNotBlank() }
        return valid.mapIndexed { idx, t ->
            val next = valid.getOrNull(idx + 1)
            val endMs = if (next != null && next.audioFileName == t.audioFileName && next.startMs > t.startMs) {
                next.startMs
            } else {
                0L
            }
            CueTrack(
                trackNumber = t.trackNumber,
                title = t.title,
                performer = t.performer.ifBlank { albumArtist }.ifBlank { fallbackArtist },
                album = t.album.ifBlank { albumTitle }.ifBlank { fallbackAlbum },
                audioFileName = t.audioFileName,
                startMs = t.startMs,
                endMs = endMs
            )
        }
    }

    /** Resolves target audio file referenced inside a `.cue` relative to [cueDir]. */
    fun resolveAudioFile(cueDir: File, cueFileName: String, cueBaseName: String): File? {
        val cleanName = cueFileName.substringAfterLast('/').substringAfterLast('\\')
        val direct = File(cueDir, cleanName)
        if (direct.isFile) return direct

        val files = cueDir.listFiles()?.filter { it.isFile }.orEmpty()
        files.firstOrNull { it.name.equals(cleanName, ignoreCase = true) }?.let { return it }

        // Fallback when user renamed image extension (e.g. .wav -> .flac / .ape)
        val audioExts = setOf("flac", "wav", "ape", "alac", "wv", "mp3", "m4a", "aac", "ogg", "opus")
        val targetStem = cleanName.substringBeforeLast('.', cleanName)
        return files.firstOrNull {
            it.extension.lowercase() in audioExts &&
                (it.nameWithoutExtension.equals(targetStem, ignoreCase = true) ||
                    it.nameWithoutExtension.equals(cueBaseName, ignoreCase = true))
        }
    }

    private fun extractFileName(rest: String): String {
        val trimmed = rest.trim()
        if (trimmed.startsWith("\"")) {
            val endQuote = trimmed.indexOf('"', startIndex = 1)
            if (endQuote > 1) return trimmed.substring(1, endQuote)
        }
        return trimmed.substringBeforeLast(' ', trimmed).trim('"')
    }

    private fun unquote(rest: String): String {
        val trimmed = rest.trim()
        return if (trimmed.length >= 2 && trimmed.startsWith("\"") && trimmed.endsWith("\"")) {
            trimmed.substring(1, trimmed.length - 1).trim()
        } else {
            trimmed
        }
    }

    private data class MutableTrack(
        val trackNumber: Int,
        val audioFileName: String,
        var title: String,
        var performer: String,
        var album: String,
        var startMs: Long = -1L
    )
}
