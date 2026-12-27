package com.auralis.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LyricsSearchIndexTest {

    @Before
    fun setUp() {
        LyricsSearchIndex.clearForTest()
    }

    @Test
    fun cleanSnippetStripsHtmlAndTimestamps() {
        val raw = "[01:23.45] 你是我<b>唯一</b>想要的了解\n  extra   space "
        assertEquals("你是我唯一想要的了解 extra space", LyricsSearchIndex.cleanSnippet(raw))
    }

    @Test
    fun searchLocalMatchesOriginalTranslationAndRomanization() {
        LyricsSearchIndex.indexSongLyrics(
            "/music/a.flac",
            listOf(
                LrcLine(timeMs = 45000L, text = "夜空に浮かぶ星", translation = "Night sky stars", romanization = "yozora ni ukabu hoshi"),
                LrcLine(timeMs = 82000L, text = "君の名前を呼ぶ")
            )
        )

        val origHit = LyricsSearchIndex.searchLocal("浮かぶ")
        assertEquals(1, origHit.size)
        assertEquals(45000L, origHit["/music/a.flac"]?.timeMs)
        assertFalse(origHit["/music/a.flac"]!!.fromOnline)

        val trHit = LyricsSearchIndex.searchLocal("night sky")
        assertEquals(45000L, trHit["/music/a.flac"]?.timeMs)

        val romaHit = LyricsSearchIndex.searchLocal("yozora")
        assertEquals(45000L, romaHit["/music/a.flac"]?.timeMs)

        // Single-character queries return empty to avoid noise
        assertTrue(LyricsSearchIndex.searchLocal("星").isEmpty())
    }

    @Test
    fun parseLyricSearchResponseHandlesType1006AndMalformedJson() {
        val json = """
            {"code":200,"result":{"songs":[
              {"id":101,"name":"晴天","artists":[{"name":"周杰伦"}],"album":{"name":"叶惠美"},"duration":269000,
               "lyrics":{"txt":"[00:45.00] <b>从前从前</b>有个人爱你很久"}}
            ]}}
        """.trimIndent()
        val parsed = NeteaseLyricsFetcher.parseLyricSearchResponse(json)
        assertEquals(1, parsed.size)
        assertEquals("晴天", parsed[0].title)
        assertEquals("周杰伦", parsed[0].artist)
        assertEquals("从前从前有个人爱你很久", parsed[0].lyricSnippet)

        assertTrue(NeteaseLyricsFetcher.parseLyricSearchResponse("not json").isEmpty())
    }
}
