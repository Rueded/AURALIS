package com.auralis.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class LrcBilingualOrderTest {

    @Test
    fun mergeTranslationRawPreservesThreeDigitMillisAndOrder() {
        val orig = """
            [00:12.345]First original line
            [00:15.200]Second original line
            [00:18.999]無我夢中で踊る Day & Night
        """.trimIndent()
        val trans = """
            [00:12.345]第一行翻译
            [00:15.200]第二行翻译
            [00:18.999]忘我地舞动 Day & Night
        """.trimIndent()

        val merged = LrcParser.mergeTranslationRaw(orig, trans)
        val lines = LrcParser.parseRaw(merged)

        assertEquals(3, lines.size)
        assertEquals("First original line", lines[0].text)
        assertEquals("第一行翻译", lines[0].translation)
        assertEquals(12345L, lines[0].timeMs)

        assertEquals("Second original line", lines[1].text)
        assertEquals("第二行翻译", lines[1].translation)
        assertEquals(15200L, lines[1].timeMs)

        assertEquals("無我夢中で踊る Day & Night", lines[2].text)
        assertEquals("忘我地舞动 Day & Night", lines[2].translation)
    }

    @Test
    fun mergeTranslationRawLocksChineseOriginalWithEnglishTranslation() {
        val orig = """
            [00:10.123]我在等风也等你
            [00:14.500]夜色温柔如水
        """.trimIndent()
        val trans = """
            [00:10.123]I wait for the wind and you
            [00:14.500]The night is gentle like water
        """.trimIndent()

        val lines = LrcParser.parseRaw(LrcParser.mergeTranslationRaw(orig, trans))

        assertEquals(2, lines.size)
        assertEquals("我在等风也等你", lines[0].text)
        assertEquals("I wait for the wind and you", lines[0].translation)
        assertEquals("夜色温柔如水", lines[1].text)
        assertEquals("The night is gentle like water", lines[1].translation)
    }

    @Test
    fun mergeTranslationRawSkipsSlashPlaceholderAndHandlesDuplicateTimestamp() {
        val orig = """
            [00:10.000]// Interlude
            [00:12.340]First echo
            [00:12.340]Second echo
        """.trimIndent()
        val trans = """
            [00:10.000]//
            [00:12.340]第一句回声
            [00:12.340]第二句回声
        """.trimIndent()

        val lines = LrcParser.parseRaw(LrcParser.mergeTranslationRaw(orig, trans))
        assertEquals(3, lines.size)
        assertEquals(null, lines[0].translation)
        assertEquals("First echo", lines[1].text)
        assertEquals("第一句回声", lines[1].translation)
        assertEquals("Second echo", lines[2].text)
        assertEquals("第二句回声", lines[2].translation)
    }

    @Test
    fun mixedOrderJapaneseCacheWithKanjiHeavyAndKanaLinesNormalizesConsistently() {
        // 模拟旧版缓存里 .345 被截断成 .34 后，译文排在原文前（行 1/3）与原文在前（行 2）混杂的情况
        val legacyCached = """
            [00:12.345]擦り切れる日々の喧騒も
            [00:15.200]無我夢中で踊る Day & Night
            [00:18.555]私の名前を呼んで
            [00:21.100]運命
            [00:12.34]磨损殆尽的日常喧嚣也
            [00:15.20]忘我地舞动 Day & Night
            [00:18.55]呼唤我的名字
            [00:21.10]命运
        """.trimIndent()

        val lines = LrcParser.parseRaw(legacyCached)
        assertEquals(4, lines.size)
        assertEquals("擦り切れる日々の喧騒も", lines[0].text)
        assertEquals("磨损殆尽的日常喧嚣也", lines[0].translation)
        assertEquals("無我夢中で踊る Day & Night", lines[1].text)
        assertEquals("忘我地舞动 Day & Night", lines[1].translation)
        assertEquals("私の名前を呼んで", lines[2].text)
        assertEquals("呼唤我的名字", lines[2].translation)
        assertEquals("運命", lines[3].text)
        assertEquals("命运", lines[3].translation)
    }

    @Test
    fun localLrcWithTranslationFirstAndMixedEnglishChineseStaysConsistent() {
        val localLrc = """
            [00:10.00]Oh 我爱你
            [00:10.00]Oh I love you
            [00:14.00]永远不会放手
            [00:14.00]Never gonna let you go
            [00:18.00]123 开始吧
            [00:18.00]123 let's go
        """.trimIndent()

        val lines = LrcParser.parseRaw(localLrc)
        assertEquals(3, lines.size)
        assertEquals("Oh I love you", lines[0].text)
        assertEquals("Oh 我爱你", lines[0].translation)
        assertEquals("Never gonna let you go", lines[1].text)
        assertEquals("永远不会放手", lines[1].translation)
        assertEquals("123 let's go", lines[2].text)
        assertEquals("123 开始吧", lines[2].translation)
    }

    @Test
    fun karaokeWordLineSortedAfterTranslationStillPairsOriginalFirst() {
        val raw = """
            [00:12.34]忘我地舞动
            [00:12.345]<00:12.345>無我<00:12.800>夢中で<00:13.200>踊る
        """.trimIndent()

        val lines = LrcParser.parseRaw(raw)
        assertEquals(1, lines.size)
        assertEquals("無我夢中で踊る", lines[0].text)
        assertEquals("忘我地舞动", lines[0].translation)
        assertNotNull(lines[0].words)
    }
}
