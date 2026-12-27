package com.auralis.app

import java.io.File
import java.util.Locale

/** 逐字歌词里的一个字 / 词：[startMs, endMs) 区间内被"唱到"。 */
data class LrcWord(val startMs: Long, val endMs: Long, val text: String)

/** [words] 为空 = 普通逐行歌词；不为空 = 逐字歌词（text 是去掉时间标签后的整行文字）。 */
data class LrcLine(
    val timeMs: Long,
    val text: String,
    val words: List<LrcWord>? = null,
    val translation: String? = null,
    val romanization: String? = null
)

object LrcParser {

    private val STANDARD_RE = """\[(\d{2}):(\d{2})[.:](\d{2,3})](.*) """.trimEnd().toRegex()
    /** 增强型 LRC 的逐字标签：<mm:ss.xx>，例如 [00:12.00]<00:12.00>你<00:12.35>好<00:12.80> */
    private val WORD_TAG_RE = """<(\d{2}):(\d{2})[.:](\d{2,3})>""".toRegex()
    private val JSON_TIME_RE = """"t":(\d+)""".toRegex()
    private val JSON_TEXT_RE = """"tx":"(.*?)"""".toRegex()

    /** 从本地 .lrc 文件解析（原有逻辑不变） */
    fun parse(audioPath: String): List<LrcLine> {
        if (audioPath.isBlank()) return emptyList()
        val lrcFile = File(audioPath.substringBeforeLast(".") + ".lrc")
        if (!lrcFile.exists()) return emptyList()
        return try { parseRaw(lrcFile.readText()) } catch (_: Exception) { emptyList() }
    }

    /** 判断两行是否同属一个「双语组」（时间戳相差 ≤ 50ms 视为配对） */
    fun isSamePair(a: LrcLine, b: LrcLine) = kotlin.math.abs(a.timeMs - b.timeMs) <= 50L

    /** 从字符串解析（供 OnlineLyricsRepository 使用） */
    fun parseRaw(raw: String): List<LrcLine> {
        if (raw.isBlank()) return emptyList()
        val explicitOrigFirst = raw.contains(ORIG_FIRST_MARKER)
        val romaEntries = ArrayList<Pair<Long, String>>()
        val regularLines = ArrayList<LrcLine>()
        raw.lines().forEach { line ->
            val trimmed = line.trim()
            if (trimmed.contains(ROMA_MARKER)) {
                val m = STANDARD_RE.find(trimmed)
                if (m != null) {
                    val (min, sec, ms, body) = m.destructured
                    val tMs = min.toLong() * 60_000 + sec.toLong() * 1_000 + ms.padEnd(3, '0').toLong()
                    val romaText = body.replace(ROMA_MARKER, "").trim()
                    if (romaText.isNotBlank()) romaEntries.add(tMs to romaText)
                }
            } else {
                parseSingleLine(line)?.let { regularLines.add(it) }
            }
        }
        val merged = mergeBilingual(regularLines.sortedBy { it.timeMs }, explicitOrigFirst)
        if (romaEntries.isEmpty()) return merged
        return merged.map { line ->
            val match = romaEntries.minByOrNull { kotlin.math.abs(it.first - line.timeMs) }
            if (match != null && kotlin.math.abs(match.first - line.timeMs) <= 50L) {
                line.copy(romanization = match.second)
            } else line
        }
    }

    private fun parseSingleLine(line: String): LrcLine? {
        val trimmed = line.trim()
        // JSON 格式（网易云/部分平台的逐字歌词格式）
        if (trimmed.startsWith("{") && trimmed.contains("\"t\":")) {
            val timeMatch = JSON_TIME_RE.find(line) ?: return null
            val timeMs = timeMatch.groupValues[1].toLong()
            val text = JSON_TEXT_RE.findAll(line).joinToString("") { it.groupValues[1] }
            return if (text.isNotBlank()) LrcLine(timeMs, text) else null
        }
        // 标准 LRC 格式 [mm:ss.xx]
        val m = STANDARD_RE.find(line) ?: return null
        val (min, sec, ms, text) = m.destructured
        val timeMs = min.toLong() * 60_000 +
            sec.toLong() * 1_000 +
            ms.padEnd(3, '0').toLong()
        val words = if (text.contains('<')) parseWords(text) else null
        return if (!words.isNullOrEmpty()) {
            val plain = words.joinToString("") { it.text }.trim()
            if (plain.isNotBlank()) LrcLine(timeMs, plain, words) else null
        } else {
            val plain = WORD_TAG_RE.replace(text, "").trim()
            if (plain.isNotBlank()) LrcLine(timeMs, plain) else null
        }
    }

    private fun tagTimeMs(m: MatchResult): Long {
        val (mm, ss, xx) = m.destructured
        return mm.toLong() * 60_000 + ss.toLong() * 1_000 + xx.padEnd(3, '0').toLong()
    }

    /** 解析一行增强型 LRC 的正文，得到每个字的起止时间；没有有效标签时返回 null。 */
    private fun parseWords(text: String): List<LrcWord>? {
        val tags = WORD_TAG_RE.findAll(text).toList()
        if (tags.isEmpty()) return null
        val words = ArrayList<LrcWord>(tags.size)
        for (k in tags.indices) {
            val start = tagTimeMs(tags[k])
            val textStart = tags[k].range.last + 1
            val textEnd = if (k + 1 < tags.size) tags[k + 1].range.first else text.length
            val wordText = text.substring(textStart, textEnd)
            if (wordText.isEmpty()) continue
            val end = if (k + 1 < tags.size) tagTimeMs(tags[k + 1]) else start + 400L
            words.add(LrcWord(start, maxOf(end, start + 1), wordText))
        }
        return words.ifEmpty { null }
    }

    /**
     * 网易云逐字歌词（yrc）→ 增强型 LRC。
     * yrc 每行：[行起始ms,行时长ms](字起始ms,字时长ms,0)字(字起始ms,字时长ms,0)字……
     * 开头的 {"t":..,"c":[..]} 是作词作曲等制作人信息，直接跳过。
     */
    fun yrcToEnhancedLrc(yrc: String): String {
        val lineRe = Regex("""^\[(\d+),(\d+)](.*)$""")
        val markerRe = Regex("""\((\d+),(\d+),-?\d+\)""")
        fun ts(ms: Long): String {
            val remMs = ms % 1000
            val sec = (ms / 1000) % 60
            val min = ms / 60000
            return String.format(Locale.US, "%02d:%02d.%03d", min, sec, remMs)
        }
        val out = StringBuilder()
        yrc.lines().forEach { raw ->
            val m = lineRe.find(raw.trim()) ?: return@forEach
            val body = m.groupValues[3]
            val markers = markerRe.findAll(body).toList()
            if (markers.isEmpty()) return@forEach
            val lineStart = m.groupValues[1].toLong()
            val sb = StringBuilder("[").append(ts(lineStart)).append("]")
            var lastEnd = lineStart
            for (k in markers.indices) {
                val mk = markers[k]
                val st = mk.groupValues[1].toLong()
                val du = mk.groupValues[2].toLong()
                val tStart = mk.range.last + 1
                val tEnd = if (k + 1 < markers.size) markers[k + 1].range.first else body.length
                val w = body.substring(tStart, tEnd)
                if (w.isEmpty()) continue
                sb.append('<').append(ts(st)).append('>').append(w)
                lastEnd = st + du
            }
            sb.append('<').append(ts(lastEnd)).append('>')
            out.append(sb).append('\n')
        }
        return out.toString()
    }

    private const val ORIG_FIRST_MARKER = "[x-auralis-role:orig-first]"
    private const val ROMA_MARKER = "[x-auralis-roma]"

    private val CREDIT_RE = Regex("""^\s*(作词|作曲|编曲|制作人?|词|曲|混音|母带|录音|监制|Lyrics?|Compos(?:er|ed)|Arrange(?:r|d)?|Produc(?:er|ed))\s*[:：]""", RegexOption.IGNORE_CASE)

    private data class ScriptStats(val han: Int, val kana: Int, val hangul: Int, val latin: Int, val letters: Int)

    private fun scriptStats(text: String): ScriptStats {
        var han = 0
        var kana = 0
        var hangul = 0
        var latin = 0
        var letters = 0
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            i += Character.charCount(cp)
            if (!Character.isLetter(cp)) continue
            letters++
            when (Character.UnicodeScript.of(cp)) {
                Character.UnicodeScript.HAN -> han++
                Character.UnicodeScript.HIRAGANA, Character.UnicodeScript.KATAKANA -> kana++
                Character.UnicodeScript.HANGUL -> hangul++
                Character.UnicodeScript.LATIN -> latin++
                else -> Unit
            }
        }
        return ScriptStats(han, kana, hangul, latin, letters)
    }

    /**
     * 判断两行是否能配成一组双语歌词：时间差 ≤ 50ms，文本不同，非制作人员信息，
     * 且最多只有一行带逐字信息（逐字信息只可能属于原文）。
     */
    private fun canPairBilingual(a: LrcLine, b: LrcLine): Boolean =
        isSamePair(a, b) &&
            a.translation == null &&
            !(a.words != null && b.words != null) &&
            a.text != b.text &&
            !CREDIT_RE.containsMatchIn(a.text) &&
            !CREDIT_RE.containsMatchIn(b.text)

    /**
     * 双语歌词：时间戳相近（≤50ms）的相邻两行合并成"原文 + 译文"，显示时译文放在原文下面。
     * 先在整首歌维度识别语种与主方向（避免同一首歌内逐行判断不一致导致原文/译文上下互跳）；
     * 若来自双通道明确拼接（[ORIG_FIRST_MARKER]），直接锁死原文在前、译文在后。
     */
    private fun mergeBilingual(sorted: List<LrcLine>, explicitOrigFirst: Boolean = false): List<LrcLine> {
        val rawUnits = ArrayList<Pair<LrcLine, LrcLine?>>(sorted.size)
        var i = 0
        while (i < sorted.size) {
            val a = sorted[i]
            val b = sorted.getOrNull(i + 1)
            if (b != null && canPairBilingual(a, b)) {
                rawUnits.add(a to b)
                i += 2
            } else {
                rawUnits.add(a to null)
                i += 1
            }
        }

        // 统计整首歌的双语语种特征与文件默认方向
        var jpPairs = 0
        var krPairs = 0
        var zhForeignPairs = 0
        var origFirstVotes = 0
        var transFirstVotes = 0
        var tieOrigFirstVotes = 0
        var tieTransFirstVotes = 0

        if (!explicitOrigFirst) {
            rawUnits.forEach { (a, b) ->
                if (b == null) return@forEach
                fun vote(origFirst: Boolean) {
                    if (origFirst) origFirstVotes++ else transFirstVotes++
                    if (a.timeMs == b.timeMs) {
                        if (origFirst) tieOrigFirstVotes++ else tieTransFirstVotes++
                    }
                }
                if (a.words != null && b.words == null) { vote(true); return@forEach }
                if (b.words != null && a.words == null) { vote(false); return@forEach }
                val sa = scriptStats(a.text)
                val sb = scriptStats(b.text)
                if ((sa.kana > 0 && sb.kana == 0) || (sb.kana > 0 && sa.kana == 0)) {
                    jpPairs++
                    vote(sa.kana > 0)
                } else if ((sa.hangul > 0 && sb.hangul == 0) || (sb.hangul > 0 && sa.hangul == 0)) {
                    krPairs++
                    vote(sa.hangul > 0)
                } else if (sa.han > 0 && sa.kana == 0 && sa.hangul == 0 && sb.han == 0 && sb.letters > 0) {
                    zhForeignPairs++
                    vote(false)
                } else if (sb.han > 0 && sb.kana == 0 && sb.hangul == 0 && sa.han == 0 && sa.letters > 0) {
                    zhForeignPairs++
                    vote(true)
                }
            }
        }
        val majoritySwap = !explicitOrigFirst && if (tieOrigFirstVotes + tieTransFirstVotes > 0) {
            tieTransFirstVotes > tieOrigFirstVotes
        } else {
            transFirstVotes > origFirstVotes
        }

        fun shouldSwap(a: LrcLine, b: LrcLine): Boolean {
            if (a.words != null && b.words == null) return false
            if (b.words != null && a.words == null) return true
            if (explicitOrigFirst) return false

            val sa = scriptStats(a.text)
            val sb = scriptStats(b.text)

            if (jpPairs > 0) {
                if (sa.kana > 0 && sb.kana == 0) return false
                if (sb.kana > 0 && sa.kana == 0) return true
            }
            if (krPairs > 0) {
                if (sa.hangul > 0 && sb.hangul == 0) return false
                if (sb.hangul > 0 && sa.hangul == 0) return true
            }
            if (jpPairs > 0 || krPairs > 0 || zhForeignPairs > 0) {
                // 混合行或外语副歌行（例如日/韩歌中的纯英文句 vs 中文译文）同样统一遵循外语为原文、汉字为译文
                if (sa.han > 0 && sa.kana == 0 && sa.hangul == 0 && sb.han == 0 && sb.letters > 0) return true
                if (sb.han > 0 && sb.kana == 0 && sb.hangul == 0 && sa.han == 0 && sa.letters > 0) return false
            }
            return majoritySwap
        }

        val out = ArrayList<LrcLine>(rawUnits.size)
        rawUnits.forEach { (a, b) ->
            if (b == null) {
                out.add(a)
            } else if (shouldSwap(a, b)) {
                out.add(b.copy(timeMs = a.timeMs, translation = a.text))
            } else {
                out.add(a.copy(translation = b.text))
            }
        }
        return out
    }

    /**
     * 把译文 LRC 并入原文 LRC：每条译文按"最近的原文时间戳（±400ms）"配对，
     * 以 3 位毫秒精度直接紧跟在对应原文行后面，并写入 [ORIG_FIRST_MARKER] 锁定原文在上、译文在下。
     */
    fun mergeTranslationRaw(origRaw: String, transRaw: String): String {
        val rawLines = origRaw.lines()
        val origEntries = ArrayList<Pair<Int, LrcLine>>()
        rawLines.forEachIndexed { idx, line ->
            parseSingleLine(line)?.let { origEntries.add(idx to it) }
        }
        if (origEntries.isEmpty()) return origRaw

        val trans = transRaw.lines()
            .mapNotNull(::parseSingleLine)
            .filter { it.text.trim().let { s -> s.isNotEmpty() && s != "//" } }
            .sortedBy { it.timeMs }
        if (trans.isEmpty()) return origRaw

        val used = HashSet<Int>()
        val matchedTransByRawIdx = HashMap<Int, String>()
        val matchedTimeByRawIdx = HashMap<Int, Long>()
        trans.forEach { t ->
            var best = -1
            var bestD = Long.MAX_VALUE
            for (k in origEntries.indices) {
                if (k in used) continue
                val d = kotlin.math.abs(origEntries[k].second.timeMs - t.timeMs)
                if (d < bestD) { bestD = d; best = k }
            }
            if (best >= 0 && bestD <= 400L) {
                used.add(best)
                val (rawIdx, origLine) = origEntries[best]
                matchedTransByRawIdx[rawIdx] = t.text
                matchedTimeByRawIdx[rawIdx] = origLine.timeMs
            }
        }
        if (matchedTransByRawIdx.isEmpty()) return origRaw

        fun ts(ms: Long): String =
            String.format(Locale.US, "[%02d:%02d.%03d]", ms / 60000, (ms / 1000) % 60, ms % 1000)

        val sb = StringBuilder()
        if (!origRaw.contains(ORIG_FIRST_MARKER)) {
            sb.append(ORIG_FIRST_MARKER).append('\n')
        }
        rawLines.forEachIndexed { idx, line ->
            sb.append(line).append('\n')
            val tText = matchedTransByRawIdx[idx]
            val tMs = matchedTimeByRawIdx[idx]
            if (tText != null && tMs != null) {
                sb.append(ts(tMs)).append(tText).append('\n')
            }
        }
        return sb.toString()
    }

    /**
     * Merges NetEase `romalrc` phonetic/romanization lines using [ROMA_MARKER] so [parseRaw]
     * attaches them to matching [LrcLine.romanization] without disturbing bilingual translation pairing.
     */
    fun mergeRomanizationRaw(baseRaw: String, romaRaw: String): String {
        val origEntries = baseRaw.lines().mapNotNull(::parseSingleLine)
        if (origEntries.isEmpty()) return baseRaw
        val romas = romaRaw.lines()
            .mapNotNull(::parseSingleLine)
            .filter { it.text.trim().let { s -> s.isNotEmpty() && s != "//" } }
            .sortedBy { it.timeMs }
        if (romas.isEmpty()) return baseRaw

        fun ts(ms: Long): String =
            String.format(Locale.US, "[%02d:%02d.%03d]", ms / 60000, (ms / 1000) % 60, ms % 1000)

        val sb = StringBuilder(baseRaw.trimEnd()).append('\n')
        val used = HashSet<Int>()
        romas.forEach { r ->
            var best = -1
            var bestD = Long.MAX_VALUE
            for (k in origEntries.indices) {
                if (k in used) continue
                val d = kotlin.math.abs(origEntries[k].timeMs - r.timeMs)
                if (d < bestD) { bestD = d; best = k }
            }
            if (best >= 0 && bestD <= 400L) {
                used.add(best)
                sb.append(ts(origEntries[best].timeMs)).append(ROMA_MARKER).append(r.text.trim()).append('\n')
            }
        }
        return sb.toString()
    }
}
