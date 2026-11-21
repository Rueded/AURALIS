package com.auralis.app

import java.text.Normalizer
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** 当前这首歌的"身份"：用来验证在线搜到的歌词是不是同一首。 */
data class LyricsQuery(
    val title: String,
    val artist: String,
    val durationSec: Int
)

/**
 * 在线歌词严格匹配。
 *
 * 以前的做法是直接取搜索结果的第一条，而各平台 fetcher 里的 score 全是写死的 0.0，
 * 所以只要"有一点像"就会被拿来用。现在按 标题 / 歌手 / 时长 三项打分：
 *   - 标题相似度必须 ≥ 0.85，否则直接淘汰；
 *   - 总分必须 ≥ 0.75；
 *   - 歌手对不上、又没有时长可以佐证的，一律不要。
 * 宁可显示"暂无歌词"，也不显示别的歌的歌词。
 */
object LyricsMatcher {

    const val MIN_TITLE_SIM = 0.85
    // 0.745 而不是 0.75："标题完全一致 + 时长相同 + 歌手对不上"刚好是 0.55+0.20=0.75，浮点误差会让它随机落在线的两侧
    const val ACCEPT_THRESHOLD = 0.745

    private const val W_TITLE = 0.55
    private const val W_ARTIST = 0.25
    private const val W_DURATION = 0.20

    private val BRACKETS = Regex("""[(（\[【{<《].*?[)）\]】}>》]""")
    private val DASH_SUFFIX = Regex("""\s+[-–—]\s+.*$""")
    private val NON_WORD = Regex("""[\p{P}\p{S}\s]+""")
    private val ARTIST_SPLIT = Regex("""\s*(?:/|&|、|,|，|;|；|\bfeat\.?\b|\bft\.?\b|\bwith\b|\bx\b|×|\+)\s*""", RegexOption.IGNORE_CASE)

    private val hantToHans: android.icu.text.Transliterator? by lazy {
        runCatching { android.icu.text.Transliterator.getInstance("Hant-Hans") }.getOrNull()
    }

    fun normalize(raw: String, stripExtras: Boolean = true): String {
        var s = Normalizer.normalize(raw, Normalizer.Form.NFKC).lowercase()
        if (stripExtras) {
            s = BRACKETS.replace(s, " ")
            s = DASH_SUFFIX.replace(s, "")
        }
        s = runCatching { hantToHans?.transliterate(s) }.getOrNull() ?: s
        return NON_WORD.replace(s, "")
    }

    private fun bracketDigits(raw: String): String =
        BRACKETS.findAll(Normalizer.normalize(raw, Normalizer.Form.NFKC))
            .joinToString("") { m -> m.value.filter { it.isDigit() } }

    fun titleSimilarity(queryTitle: String, candTitle: String): Double {
        val a = normalize(queryTitle)
        val b = normalize(candTitle)
        if (a.isEmpty() || b.isEmpty()) return 0.0
        var sim = when {
            a == b -> 1.0
            (a.contains(b) || b.contains(a)) && min(a.length, b.length).toDouble() / max(a.length, b.length) >= 0.6 -> 0.88
            else -> levenshteinRatio(a, b)
        }
        // "Part 1" 和 "Part 2" 去掉括号后一模一样，括号里的数字不同就要扣分
        val da = bracketDigits(queryTitle); val db = bracketDigits(candTitle)
        if (da.isNotEmpty() && db.isNotEmpty() && da != db) sim *= 0.8
        return sim
    }

    private fun splitArtists(raw: String): List<String> =
        ARTIST_SPLIT.split(Normalizer.normalize(raw, Normalizer.Form.NFKC))
            .map { normalize(it, stripExtras = false) }
            .filter { it.isNotEmpty() }

    /** 1.0 = 有相同歌手；0.5 = 互相包含；0.0 = 对不上；歌手未知时返回中性值 0.6。 */
    fun artistSimilarity(queryArtist: String, candArtist: String, unknownLabel: String? = null): Double {
        val qa = queryArtist.trim()
        if (qa.isEmpty() || qa == unknownLabel || qa.equals("<unknown>", true)) return 0.6
        val q = splitArtists(qa)
        val c = splitArtists(candArtist)
        if (q.isEmpty() || c.isEmpty()) return 0.6
        if (q.any { x -> c.any { y -> x == y } }) return 1.0
        if (q.any { x -> c.any { y -> x.length >= 2 && y.length >= 2 && (x.contains(y) || y.contains(x)) } }) return 0.5
        return 0.0
    }

    fun durationSimilarity(queryDurationSec: Int, candDurationSec: Int): Double {
        if (queryDurationSec <= 0 || candDurationSec <= 0) return 0.6
        val d = abs(queryDurationSec - candDurationSec)
        return when {
            d <= 3 -> 1.0
            d <= 6 -> 0.7
            d <= 10 -> 0.35
            else -> 0.0
        }
    }

    /** 返回 0..1 的总分；标题相似度不到 [MIN_TITLE_SIM] 直接返回 0。 */
    fun score(q: LyricsQuery, c: LyricCandidate, unknownLabel: String? = null): Double {
        val t = titleSimilarity(q.title, c.title)
        if (t < MIN_TITLE_SIM) return 0.0
        val a = artistSimilarity(q.artist, c.artist, unknownLabel)
        val d = durationSimilarity(q.durationSec, c.durationSec)
        // 时长差了 10 秒以上，几乎一定是另一个版本（现场 / 加长 / 别的歌），歌词时间轴也会对不上
        if (q.durationSec > 0 && c.durationSec > 0 && d == 0.0) return 0.0
        return t * W_TITLE + a * W_ARTIST + d * W_DURATION
    }

    /** 给候选打分并排序（不过滤），供手动选择对话框里的"智能推荐"使用。 */
    fun scoreAll(q: LyricsQuery, cands: List<LyricCandidate>, unknownLabel: String? = null): List<LyricCandidate> =
        cands.map { it.copy(score = score(q, it, unknownLabel)) }.sortedByDescending { it.score }

    /** 自动选歌词用：只保留达标的，按分数从高到低。 */
    fun rank(q: LyricsQuery, cands: List<LyricCandidate>, unknownLabel: String? = null): List<LyricCandidate> =
        scoreAll(q, cands, unknownLabel).filter { it.score >= ACCEPT_THRESHOLD }

    /**
     * 拿到歌词正文后的二次校验：最后一行的时间戳不能比歌曲还长，也不能离歌曲结尾太远，
     * 否则很可能是别的版本。歌曲时长未知时不校验。
     */
    fun lrcFitsDuration(lines: List<LrcLine>, durationMs: Long): Boolean {
        if (durationMs <= 0L || lines.isEmpty()) return true
        val last = lines.maxOf { it.timeMs }
        if (last > durationMs + 8_000L) return false
        if (lines.size >= 6 && last < durationMs * 0.35) return false
        return true
    }

    private fun levenshteinRatio(a: String, b: String): Double {
        if (a == b) return 1.0
        val m = a.length; val n = b.length
        if (m == 0 || n == 0) return 0.0
        var prev = IntArray(n + 1) { it }
        var cur = IntArray(n + 1)
        for (i in 1..m) {
            cur[0] = i
            for (j in 1..n) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                cur[j] = min(min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost)
            }
            val t = prev; prev = cur; cur = t
        }
        return 1.0 - prev[n].toDouble() / max(m, n)
    }

    /**
     * 纯音乐占位歌词：很多纯音乐也"有 LRC"，但内容只有作曲信息和一句"纯音乐，请欣赏"，
     * 对用户没有任何价值。行数很少且出现了这类关键字时判定为占位歌词。
     */
    fun isInstrumentalPlaceholder(lines: List<LrcLine>): Boolean {
        if (lines.isEmpty() || lines.size > 6) return false
        return lines.any { l ->
            val t = l.text.replace(" ", "").lowercase()
            t.contains("纯音乐") || t.contains("请欣赏") || t.contains("请您欣赏") ||
                t.contains("轻音乐，请") || (lines.size <= 3 && (t == "instrumental" || t.contains("noliyrics") || t.contains("nolyrics")))
        }
    }
}
