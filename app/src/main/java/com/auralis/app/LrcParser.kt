package com.auralis.app

import java.io.File

/** 逐字歌词里的一个字 / 词：[startMs, endMs) 区间内被"唱到"。 */
data class LrcWord(val startMs: Long, val endMs: Long, val text: String)

/** [words] 为空 = 普通逐行歌词；不为空 = 逐字歌词（text 是去掉时间标签后的整行文字）。 */
data class LrcLine(val timeMs: Long, val text: String, val words: List<LrcWord>? = null, val translation: String? = null)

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
        val lines = mutableListOf<LrcLine>()
        raw.lines().forEach { line ->
            val trimmed = line.trim()
            // JSON 格式（网易云/部分平台的逐字歌词格式）
            if (trimmed.startsWith("{") && trimmed.contains("\"t\":")) {
                val timeMatch = JSON_TIME_RE.find(line)
                val textParts = JSON_TEXT_RE.findAll(line)
                if (timeMatch != null) {
                    val timeMs = timeMatch.groupValues[1].toLong()
                    val text = textParts.joinToString("") { it.groupValues[1] }
                    if (text.isNotBlank()) lines.add(LrcLine(timeMs, text))
                }
            } else {
                // 标准 LRC 格式 [mm:ss.xx]
                val m = STANDARD_RE.find(line) ?: return@forEach
                val (min, sec, ms, text) = m.destructured
                val timeMs = min.toLong() * 60_000 +
                        sec.toLong() * 1_000 +
                        ms.padEnd(3, '0').toLong()
                val words = if (text.contains('<')) parseWords(text) else null
                if (words != null && words.isNotEmpty()) {
                    val plain = words.joinToString("") { it.text }.trim()
                    if (plain.isNotBlank()) lines.add(LrcLine(timeMs, plain, words))
                } else {
                    val plain = WORD_TAG_RE.replace(text, "").trim()
                    if (plain.isBlank()) return@forEach
                    lines.add(LrcLine(timeMs, plain))
                }
            }
        }
        return mergeBilingual(lines.sortedBy { it.timeMs })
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
            val cs = (ms / 10) % 100
            val sec = (ms / 1000) % 60
            val min = ms / 60000
            return String.format("%02d:%02d.%02d", min, sec, cs)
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

    private val CREDIT_RE = Regex("""^\s*(作词|作曲|编曲|制作人?|词|曲|混音|母带|录音|监制|Lyrics?|Compos(?:er|ed)|Arrange(?:r|d)?|Produc(?:er|ed))\s*[:：]""", RegexOption.IGNORE_CASE)

    /**
     * 双语歌词：时间戳相同（≤50ms）的相邻两行合并成"原文 + 译文"，显示时译文放在原文下面（小一号）。
     * 作词作曲之类的制作人员信息经常全部挤在 00:00，不能当成译文合并。
     */
    private fun mergeBilingual(sorted: List<LrcLine>): List<LrcLine> {
        val out = ArrayList<LrcLine>(sorted.size)
        var i = 0
        while (i < sorted.size) {
            val a = sorted[i]
            val b = sorted.getOrNull(i + 1)
            if (b != null && isSamePair(a, b) && a.translation == null && b.words == null &&
                a.text != b.text && !CREDIT_RE.containsMatchIn(a.text) && !CREDIT_RE.containsMatchIn(b.text)) {
                // 有些本地双语 LRC 把译文排在原文前面。系统语言是中文时，"汉字占绝大多数"的那一行当译文、
                // 另一行（英文 / 日文 / 韩文）当原文——避免迷你歌词显示成译文。两行都带逐字信息时不对调。
                if (a.words == null && java.util.Locale.getDefault().language == "zh" &&
                    hanRatio(a.text) > 0.6f && hanRatio(b.text) < 0.25f && b.text.any { it.isLetter() }) {
                    out.add(b.copy(timeMs = a.timeMs, translation = a.text))
                } else {
                    out.add(a.copy(translation = b.text))
                }
                i += 2
            } else {
                out.add(a)
                i += 1
            }
        }
        return out
    }

    /**
     * 把译文 LRC 并入原文 LRC：每条译文按"最近的原文时间戳（±400ms）"改写成和原文完全相同的时间戳，
     * 这样 [parseRaw] 就能把它们配成一对。没有对应原文的译文行会被丢掉。
     */
    fun mergeTranslationRaw(origRaw: String, transRaw: String): String {
        val orig = parseRaw(origRaw)
        if (orig.isEmpty()) return origRaw
        val trans = parseRaw(transRaw)
        if (trans.isEmpty()) return origRaw
        fun ts(ms: Long): String = String.format("[%02d:%02d.%02d]", ms / 60000, (ms / 1000) % 60, (ms / 10) % 100)
        val sb = StringBuilder(origRaw.trimEnd()).append('\n')
        val used = HashSet<Int>()
        trans.forEach { t ->
            var best = -1; var bestD = Long.MAX_VALUE
            for (k in orig.indices) {
                if (k in used) continue
                val d = kotlin.math.abs(orig[k].timeMs - t.timeMs)
                if (d < bestD) { bestD = d; best = k }
            }
            if (best >= 0 && bestD <= 400L) { used.add(best); sb.append(ts(orig[best].timeMs)).append(t.text).append('\n') }
        }
        return sb.toString()
    }

    private fun hanRatio(t: String): Float {
        val letters = t.count { it.isLetter() }
        if (letters == 0) return 0f
        val han = t.count { Character.UnicodeScript.of(it.code) == Character.UnicodeScript.HAN }
        return han.toFloat() / letters
    }
}
