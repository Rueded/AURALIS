package com.auralis.app

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

data class LyricSearchHit(
    val matchedLine: String,
    val timeMs: Long,
    val fromOnline: Boolean = false
)

private data class IndexedLyricLine(
    val timeMs: Long,
    val displayText: String,
    val searchText: String
)

/**
 * Lightweight local full-text lyric search index.
 * Indexes sidecar `.lrc` files and persistent cached lyrics (`filesDir/lyrics_v1`) so users
 * can find local songs by typing any remembered lyric phrase — completely offline and instant.
 */
object LyricsSearchIndex {
    private val index = ConcurrentHashMap<String, List<IndexedLyricLine>>()
    private val attemptedPaths = ConcurrentHashMap.newKeySet<String>()

    private val HTML_TAG_REGEX = Regex("<[^>]+>")
    private val LRC_STAMP_REGEX = Regex("\\[\\d{1,3}:\\d{2}(?:[.:]\\d{1,3})?]")
    private val WHITESPACE_REGEX = Regex("\\s+")

    internal fun cleanSnippet(raw: String): String {
        if (raw.isBlank()) return ""
        return raw
            .replace(HTML_TAG_REGEX, "")
            .replace(LRC_STAMP_REGEX, "")
            .replace('\r', ' ')
            .replace('\n', ' ')
            .replace(WHITESPACE_REGEX, " ")
            .trim()
            .take(90)
    }

    private fun buildIndexedLines(lines: List<LrcLine>): List<IndexedLyricLine> {
        if (lines.isEmpty()) return emptyList()
        return lines.mapNotNull { line ->
            val display = cleanSnippet(line.text)
            if (display.isEmpty()) return@mapNotNull null
            val combined = buildString {
                append(display)
                if (!line.translation.isNullOrBlank()) {
                    append(' ')
                    append(cleanSnippet(line.translation))
                }
                if (!line.romanization.isNullOrBlank()) {
                    append(' ')
                    append(cleanSnippet(line.romanization))
                }
            }.lowercase(Locale.ROOT)
            IndexedLyricLine(
                timeMs = line.timeMs.coerceAtLeast(0L),
                displayText = display,
                searchText = combined
            )
        }
    }

    /** Adds or updates a track's lyrics in the live search index immediately after fetch/import. */
    fun indexSongLyrics(audioPath: String, lines: List<LrcLine>) {
        if (audioPath.isBlank()) return
        val built = buildIndexedLines(lines)
        if (built.isNotEmpty()) {
            index[audioPath] = built
            attemptedPaths.add(audioPath)
        }
    }

    /** Lazily indexes any unindexed songs in the library from sidecar LRC and `filesDir/lyrics_v1`. */
    suspend fun ensureIndexed(context: Context, allSongs: List<Song>) = withContext(Dispatchers.IO) {
        val storeDir = File(context.applicationContext.filesDir, "lyrics_v1")
        for (song in allSongs) {
            val path = song.data
            if (path.isBlank() || attemptedPaths.contains(path)) continue
            attemptedPaths.add(path)

            val localLines = runCatching { LrcParser.parse(path) }.getOrDefault(emptyList())
            if (localLines.isNotEmpty()) {
                index[path] = buildIndexedLines(localLines)
                continue
            }

            if (storeDir.exists()) {
                val cachedFile = File(storeDir, "${CoverArtCache.pathToKey(path)}.lrc")
                if (cachedFile.exists() && cachedFile.length() > 4L) {
                    val parsed = runCatching {
                        val raw = cachedFile.readText()
                        val body = raw.lines().drop(1).joinToString("\n")
                        LrcParser.parseRaw(body)
                    }.getOrDefault(emptyList())
                    if (parsed.isNotEmpty()) {
                        index[path] = buildIndexedLines(parsed)
                    }
                }
            }
        }
    }

    /** Fast offline substring search across all indexed lyrics (requires length >= 2). */
    fun searchLocal(query: String, candidatePaths: Set<String>? = null): Map<String, LyricSearchHit> {
        val q = query.trim().lowercase(Locale.ROOT)
        if (q.length < 2) return emptyMap()
        val hits = LinkedHashMap<String, LyricSearchHit>()
        for ((path, lines) in index) {
            if (candidatePaths != null && path !in candidatePaths) continue
            val matched = lines.firstOrNull { it.searchText.contains(q) } ?: continue
            hits[path] = LyricSearchHit(
                matchedLine = matched.displayText,
                timeMs = matched.timeMs,
                fromOnline = false
            )
        }
        return hits
    }

    internal fun clearForTest() {
        index.clear()
        attemptedPaths.clear()
    }
}
