package com.auralis.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NeteaseMetadataRepositoryTest {

    @Test
    fun trackMetaJsonRoundTripPreservesAllFields() {
        val original = NeteaseTrackMeta(
            songId = 123456L,
            artistId = 789L,
            matchedAt = 1700000000000L,
            chorus = ChorusRange(54000L, 86000L),
            chorusFetched = true,
            bpm = 128,
            genres = listOf("Pop", "Synthwave"),
            moods = listOf("Energetic"),
            languages = listOf("Japanese"),
            era = "2020s",
            instruments = listOf("Piano", "Synth"),
            wikiFetched = true,
            albumName = "Night Lights",
            publishTimeMs = 1609459200000L,
            hdCoverUrl = "https://p1.music.126.net/cover.jpg?param=800y800",
            detailFetched = true,
            hotComments = listOf(
                NeteaseComment("c1", "Alice", "Amazing chorus!", 2345, "2024-05-01")
            ),
            commentsFetched = true,
            similarSongs = listOf(
                NeteaseSimilarSong(999L, "Midnight Run", "Bob", "Dreams", 210000L)
            ),
            similarFetched = true
        )

        val restored = NeteaseTrackMeta.fromJson(original.toJson())
        assertEquals(original, restored)
        assertTrue(restored.hasWikiInfo)
    }

    @Test
    fun artistMetaJsonRoundTripPreservesAllFields() {
        val original = NeteaseArtistMeta(
            artistName = "YOASOBI",
            artistId = 33922L,
            avatarUrl = "https://p1.music.126.net/a.jpg?param=600y600",
            localAvatarPath = "/data/user/0/com.auralis.app/files/artist_avatars_v1/abc.jpg",
            briefDesc = "Japanese music duo.",
            alias = listOf("ヨアソビ"),
            fetchedAt = 1700000000000L
        )
        val restored = NeteaseArtistMeta.fromJson(original.toJson())
        assertEquals(original, restored)
    }

    @Test
    fun parseChorusSelectsLongestValidSegmentAndHandlesEmpty() {
        val validJson = """
            {"chorus":[
              {"id":1,"startTime":12000,"endTime":20000},
              {"id":1,"startTime":54000,"endTime":92000}
            ],"code":200}
        """.trimIndent()
        val parsed = NeteaseMetadataRepository.parseChorusResponse(validJson)
        assertNotNull(parsed)
        assertEquals(54000L, parsed!!.startMs)
        assertEquals(92000L, parsed.endMs)

        assertNull(NeteaseMetadataRepository.parseChorusResponse("""{"chorus":[],"code":200}"""))
        assertNull(NeteaseMetadataRepository.parseChorusResponse("not json"))
    }

    @Test
    fun parseWikiSummaryExtractsBpmGenreMoodLanguageEraAndInstruments() {
        val wikiJson = """
            {"code":200,"data":{"blocks":[
              {"creatives":[
                {"creativeType":"songBpm","uiElement":{"mainTitle":{"title":"BPM"}},"resources":[{"uiElement":{"mainTitle":{"title":"132 BPM"}}}]},
                {"creativeType":"songTag","uiElement":{"mainTitle":{"title":"曲风"}},"resources":[{"uiElement":{"mainTitle":{"title":"电子"}}}]},
                {"creativeType":"songTag","uiElement":{"mainTitle":{"title":"情绪"}},"resources":[{"uiElement":{"mainTitle":{"title":"燃"}}}]},
                {"creativeType":"songTag","uiElement":{"mainTitle":{"title":"语种"}},"resources":[{"uiElement":{"mainTitle":{"title":"英语"}}}]},
                {"creativeType":"songTag","uiElement":{"mainTitle":{"title":"乐器"}},"resources":[{"uiElement":{"mainTitle":{"title":"合成器"}}}]},
                {"creativeType":"era","uiElement":{"mainTitle":{"title":"发行年代"}},"resources":[{"uiElement":{"mainTitle":{"title":"2020年代"}}}]}
              ]}
            ]}}
        """.trimIndent()
        val wiki = NeteaseMetadataRepository.parseWikiSummaryResponse(wikiJson)
        assertNotNull(wiki)
        assertEquals(132, wiki!!.bpm)
        assertEquals(listOf("电子"), wiki.genres)
        assertEquals(listOf("燃"), wiki.moods)
        assertEquals(listOf("英语"), wiki.languages)
        assertEquals(listOf("合成器"), wiki.instruments)
        assertEquals("2020年代", wiki.era)
    }

    @Test
    fun parseSongDetailCommentsSimilarAndArtistHandleValidAndMalformed() {
        val detail = NeteaseMetadataRepository.parseSongDetailResponse(
            """{"songs":[{"al":{"name":"Echo","picUrl":"http://p1.music.126.net/x.jpg"},"publishTime":1672531200000,"ar":[{"id":42}]}]}"""
        )
        assertNotNull(detail)
        assertEquals("Echo", detail!!.albumName)
        assertEquals(42L, detail.artistId)
        assertTrue(detail.hdCoverUrl.startsWith("https://"))
        assertTrue(detail.hdCoverUrl.contains("param=800y800"))

        val comments = NeteaseMetadataRepository.parseHotCommentsResponse(
            """{"hotComments":[{"commentId":7,"content":"Peak music","likedCount":101,"timeStr":"2025-01-01","user":{"nickname":"Tester"}}]}"""
        )
        assertEquals(1, comments.size)
        assertEquals("Peak music", comments[0].content)
        assertEquals(101, comments[0].likedCount)

        val similar = NeteaseMetadataRepository.parseSimilarSongsResponse(
            """{"songs":[{"id":555,"name":"Starlight","artists":[{"name":"Muse"}],"album":{"name":"BH&R"},"duration":240000}]}"""
        )
        assertEquals(1, similar.size)
        assertEquals("Starlight", similar[0].title)
        assertEquals("Muse", similar[0].artist)

        val artist = NeteaseMetadataRepository.parseArtistDetailResponse(
            """{"data":{"artist":{"avatar":"http://p2.music.126.net/ar.jpg","briefDesc":"Rock band","alias":["M"]}}}"""
        )
        assertNotNull(artist)
        assertTrue(artist!!.first.startsWith("https://"))
        assertEquals("Rock band", artist.second)
        assertEquals(listOf("M"), artist.third)

        assertTrue(NeteaseMetadataRepository.parseHotCommentsResponse("{bad").isEmpty())
        assertTrue(NeteaseMetadataRepository.parseSimilarSongsResponse("{bad").isEmpty())
        assertNull(NeteaseMetadataRepository.parseArtistDetailResponse("{bad"))
    }

    @Test
    fun findLocalMatchNormalizesTitleAndArtist() {
        val localSongs = listOf(
            Song(id = 1L, title = "Starlight (Remastered)", artist = "Muse", album = "Black Holes", duration = 240000L, data = "/music/starlight.flac"),
            Song(id = 2L, title = "Nightcall", artist = "Kavinsky", album = "OutRun", duration = 258000L, data = "/music/nightcall.flac")
        )
        val match = NeteaseMetadataRepository.findLocalMatch(
            localSongs,
            NeteaseSimilarSong(555L, "starlight", "Muse", "BH&R", 240000L)
        )
        assertNotNull(match)
        assertEquals("/music/starlight.flac", match!!.data)

        val noMatch = NeteaseMetadataRepository.findLocalMatch(
            localSongs,
            NeteaseSimilarSong(777L, "Completely Different Song", "Nobody", "None", 180000L)
        )
        assertNull(noMatch)
    }

    @Test
    fun parseWikiSummaryHandlesEapiSubTitleDescriptionsAndBasicInfo() {
        val eapiJson = """
            {"code":200,"data":{
              "basicInfo":{"bpm":140,"genres":[{"name":"J-Pop"}]},
              "blocks":[{"creatives":[
                {"creativeType":"songTag","uiElement":{"mainTitle":{"title":"氛围"},"subTitle":{"title":"梦幻"}}},
                {"creativeType":"songTag","uiElement":{"mainTitle":{"title":"语种"},"descriptions":[{"title":"日语"}]}},
                {"creativeType":"songTag","uiElement":{"mainTitle":{"title":"乐器"}},"resources":[{"uiElement":{"labelTexts":["吉他"]}}]}
              ]}]
            }}
        """.trimIndent()
        val wiki = NeteaseMetadataRepository.parseWikiSummaryResponse(eapiJson)
        assertNotNull(wiki)
        assertEquals(140, wiki!!.bpm)
        assertEquals(listOf("J-Pop"), wiki.genres)
        assertEquals(listOf("梦幻"), wiki.moods)
        assertEquals(listOf("日语"), wiki.languages)
        assertEquals(listOf("吉他"), wiki.instruments)
    }

    @Test
    fun parseCommentsPageRespectsIncludeHotAndMoreFlag() {
        val pageJson = """
            {"code":200,"more":true,
             "hotComments":[{"commentId":1,"content":"Hot one","likedCount":99,"timeStr":"2025-01-01","user":{"nickname":"A"}}],
             "comments":[{"commentId":2,"content":"Latest one","likedCount":5,"timeStr":"2025-02-01","user":{"nickname":"B"}}]}
        """.trimIndent()
        val (firstPage, more1) = NeteaseMetadataRepository.parseCommentsPageResponse(pageJson, includeHot = true)
        assertEquals(2, firstPage.size)
        assertTrue(more1)

        val (secondPage, more2) = NeteaseMetadataRepository.parseCommentsPageResponse(
            pageJson.replace("\"more\":true", "\"more\":false"),
            includeHot = false
        )
        assertEquals(1, secondPage.size)
        assertEquals("2", secondPage[0].id)
        assertEquals(false, more2)
    }

    @Test
    fun parseDeezerTrackBpmResponseExtractsRoundedBpmAndReleaseDate() {
        val (bpm, releaseMs) = NeteaseMetadataRepository.parseDeezerTrackBpmResponse(
            """{"id":123,"bpm":127.6,"release_date":"2024-07-20"}"""
        )
        assertEquals(128, bpm)
        assertTrue(releaseMs > 0L)

        val (zeroBpm, zeroDate) = NeteaseMetadataRepository.parseDeezerTrackBpmResponse(
            """{"id":123,"bpm":0,"release_date":""}"""
        )
        assertNull(zeroBpm)
        assertEquals(0L, zeroDate)

        val (badBpm, badDate) = NeteaseMetadataRepository.parseDeezerTrackBpmResponse("not json")
        assertNull(badBpm)
        assertEquals(0L, badDate)
    }

    @Test
    fun batchFindLocalMatchesHandlesExactAndFuzzyMatchesFast() {
        val localSongs = listOf(
            Song(id = 1L, title = "Starlight (Remastered)", artist = "Muse", album = "Black Holes", duration = 240000L, data = "/music/starlight.flac"),
            Song(id = 2L, title = "Nightcall", artist = "Kavinsky", album = "OutRun", duration = 258000L, data = "/music/nightcall.flac")
        )
        val similar = listOf(
            NeteaseSimilarSong(10L, "nightcall", "Kavinsky", "OutRun", 258000L),
            NeteaseSimilarSong(20L, "Starlight", "Muse", "BH&R", 240000L),
            NeteaseSimilarSong(30L, "Unknown Track", "Nobody", "None", 180000L)
        )
        val matches = NeteaseMetadataRepository.batchFindLocalMatches(localSongs, similar)
        assertEquals(2, matches.size)
        assertEquals("/music/nightcall.flac", matches[10L]?.data)
        assertEquals("/music/starlight.flac", matches[20L]?.data)
        assertNull(matches[30L])
    }

    @Test
    fun filterSimilarSongsDropsExactSelfAndDedupsWhileKeepingSameTitleDifferentArtist() {
        val raw = listOf(
            NeteaseSimilarSong(100L, "Hero", "Artist A", "Album 1", 200000L), // exact songId self
            NeteaseSimilarSong(101L, "Hero (Remastered)", "Artist A", "Album 1 Deluxe", 200000L), // same title+artist edition
            NeteaseSimilarSong(200L, "Hero", "Artist B", "Other Album", 210000L), // SAME title, DIFFERENT artist -> KEEP
            NeteaseSimilarSong(201L, "Hero", "Artist B", "Single", 210000L), // duplicate of 200L -> DEDUP
            NeteaseSimilarSong(300L, "Echo", "Artist C", "Echoes", 190000L) // unrelated -> KEEP
        )
        val filtered = NeteaseMetadataRepository.filterSimilarSongs(
            list = raw,
            currentTitle = "Hero",
            currentArtist = "Artist A",
            currentSongId = 100L
        )
        assertEquals(listOf(200L, 300L), filtered.map { it.songId })
    }

    @Test
    fun batchFindLocalMatchesRespectsExcludePathAndStrictUnknownArtist() {
        val localSongs = listOf(
            Song(id = 1L, title = "Hero", artist = "Artist A", album = "Album 1", duration = 200000L, data = "/music/hero_a.flac"),
            Song(id = 2L, title = "Hero", artist = "Unknown Artist", album = "", duration = 210000L, data = "/music/hero_unknown.flac"),
            Song(id = 3L, title = "Hero", artist = "Artist B", album = "Other", duration = 210000L, data = "/music/hero_b.flac")
        )
        val similar = listOf(
            NeteaseSimilarSong(200L, "Hero", "Artist B", "Other", 210000L),
            NeteaseSimilarSong(400L, "Hero", "Artist C", "Third", 195000L)
        )
        val matches = NeteaseMetadataRepository.batchFindLocalMatches(
            allSongs = localSongs,
            similar = similar,
            excludeAudioPath = "/music/hero_a.flac"
        )
        assertEquals("/music/hero_b.flac", matches[200L]?.data)
        assertNull(matches[400L])

        // Unknown artist local file must NOT wildcard-match a named NetEase artist
        val unknownOnly = listOf(
            Song(id = 2L, title = "Hero", artist = "Unknown Artist", album = "", duration = 210000L, data = "/music/hero_unknown.flac")
        )
        assertTrue(NeteaseMetadataRepository.batchFindLocalMatches(unknownOnly, similar).isEmpty())
    }

    @Test
    fun parseWikiSummaryHandlesRealPlayAboutBlockPagePayload() {
        val blockPageJson = """
            {"code":200,"data":{"blocks":[
              {"blockCode":"SONG_PLAY_ABOUT_SONG_BASIC","creatives":[
                {"creativeType":"songBizTag","uiElement":{"mainTitle":{"title":"曲风"},"textLinks":[{"text":"华语流行"},{"text":"R&B"}]}},
                {"creativeType":"songBizTag","uiElement":{"mainTitle":{"title":"语种"},"resources":[]},"resources":[{"uiElement":{"mainTitle":{"title":"国语"}}}]},
                {"creativeType":"bpm","uiElement":{"mainTitle":{"title":"BPM"},"textLinks":[{"text":"96"}]}},
                {"creativeType":"songBizTag","uiElement":{"mainTitle":{"title":"情绪"},"textLinks":[{"text":"治愈"}]}},
                {"creativeType":"songBizTag","uiElement":{"mainTitle":{"title":"乐器"},"textLinks":[{"text":"钢琴"}]}}
              ]}
            ]}}
        """.trimIndent()
        val parsed = NeteaseMetadataRepository.parseWikiSummaryResponse(blockPageJson)
        assertNotNull(parsed)
        assertEquals(96, parsed!!.bpm)
        assertEquals(listOf("华语流行", "R&B"), parsed.genres)
        assertEquals(listOf("国语"), parsed.languages)
        assertEquals(listOf("治愈"), parsed.moods)
        assertEquals(listOf("钢琴"), parsed.instruments)
    }

    @Test
    fun snapToChorusFractionAppliesMagneticSnapAndExitHysteresis() {
        val chorus = 0.35f
        // Far away -> no snap
        val (fFar, sFar) = snapToChorusFraction(0.20f, chorus, wasSnapped = false)
        assertEquals(0.20f, fFar, 0.0001f)
        assertEquals(false, sFar)

        // Within ±2.2% enter window -> snaps exactly to chorus
        val (fEnter, sEnter) = snapToChorusFraction(0.368f, chorus, wasSnapped = false)
        assertEquals(chorus, fEnter, 0.0001f)
        assertEquals(true, sEnter)

        // Slightly outside enter window (2.5%) while already snapped -> stays snapped (hysteresis <= 2.8%)
        val (fHold, sHold) = snapToChorusFraction(0.375f, chorus, wasSnapped = true)
        assertEquals(chorus, fHold, 0.0001f)
        assertEquals(true, sHold)

        // Past exit hysteresis (3.2%) -> breaks free to raw fraction
        val (fExit, sExit) = snapToChorusFraction(0.382f, chorus, wasSnapped = true)
        assertEquals(0.382f, fExit, 0.0001f)
        assertEquals(false, sExit)

        // Null chorus -> raw pass-through
        val (fNull, sNull) = snapToChorusFraction(0.50f, null, wasSnapped = false)
        assertEquals(0.50f, fNull, 0.0001f)
        assertEquals(false, sNull)
    }

    @Test
    fun buildWikiCategoryCatalogAndFindSongsByTagGroupAndMatchProperly() {
        val s1 = Song(id = 1L, title = "Rain", artist = "A", album = "Al1", duration = 200000L, data = "/m/1.flac")
        val s2 = Song(id = 2L, title = "Pulse", artist = "B", album = "Al2", duration = 210000L, data = "/m/2.flac")
        val s3 = Song(id = 3L, title = "Drift", artist = "C", album = "Al3", duration = 220000L, data = "/m/3.flac")
        val all = listOf(s1, s2, s3)
        val metaMap = mapOf(
            s1.data to NeteaseTrackMeta(
                bpm = 82,
                genres = listOf("Pop", "R&B"),
                moods = listOf("Chill"),
                languages = listOf("Chinese"),
                publishTimeMs = 1704067200000L // 2024
            ),
            s2.data to NeteaseTrackMeta(
                bpm = 136,
                genres = listOf("pop", "Electronic"), // case-insensitive merge with "Pop"
                moods = listOf("Energetic"),
                languages = listOf("English"),
                era = "2020s"
            ),
            s3.data to NeteaseTrackMeta(
                bpm = 112,
                genres = listOf("Electronic"),
                moods = listOf("Chill"),
                languages = listOf("Japanese"),
                instruments = listOf("Piano")
            )
        )

        val catalog = NeteaseMetadataRepository.buildWikiCategoryCatalogFromMap(all, metaMap)
        val genres = catalog[WikiCategoryGroup.GENRE].orEmpty()
        assertEquals(3, genres.size)
        // Pop (2) and Electronic (2) before R&B (1)
        assertEquals(2, genres.first { it.tag.equals("Pop", ignoreCase = true) }.songs.size)
        assertEquals(2, genres.first { it.tag.equals("Electronic", ignoreCase = true) }.songs.size)
        assertEquals(1, genres.first { it.tag == "R&B" }.songs.size)

        val bpmBuckets = catalog[WikiCategoryGroup.BPM].orEmpty()
        assertEquals(listOf(WIKI_BPM_CHILL, WIKI_BPM_GROOVE, WIKI_BPM_ENERGETIC), bpmBuckets.map { it.tag })

        // Tag lookup across genre, mood, instrument, year, and BPM bucket
        assertEquals(listOf(s1, s2), NeteaseMetadataRepository.findSongsByWikiTagFromMap(all, metaMap, "POP"))
        assertEquals(listOf(s1, s3), NeteaseMetadataRepository.findSongsByWikiTagFromMap(all, metaMap, "Chill"))
        assertEquals(listOf(s3), NeteaseMetadataRepository.findSongsByWikiTagFromMap(all, metaMap, "piano"))
        assertEquals(listOf(s1), NeteaseMetadataRepository.findSongsByWikiTagFromMap(all, metaMap, "2024"))
        assertEquals(listOf(s2), NeteaseMetadataRepository.findSongsByWikiTagFromMap(all, metaMap, WIKI_BPM_ENERGETIC))
        assertEquals(WIKI_BPM_CHILL, bpmToWikiBucketTag(80))
        assertEquals(WIKI_BPM_GROOVE, bpmToWikiBucketTag(110))
        assertEquals(WIKI_BPM_ENERGETIC, bpmToWikiBucketTag(140))
    }

    @Test
    fun resolveEffectiveRegionHandlesAutoGlobalAndCn() {
        assertEquals(MetadataRegionMode.GLOBAL, NeteaseMetadataRepository.resolveEffectiveRegion(MetadataRegionMode.AUTO, "en"))
        assertEquals(MetadataRegionMode.GLOBAL, NeteaseMetadataRepository.resolveEffectiveRegion(MetadataRegionMode.AUTO, "ja-JP"))
        assertEquals(MetadataRegionMode.CN, NeteaseMetadataRepository.resolveEffectiveRegion(MetadataRegionMode.AUTO, "zh"))
        assertEquals(MetadataRegionMode.CN, NeteaseMetadataRepository.resolveEffectiveRegion(MetadataRegionMode.AUTO, "zh-CN"))
        assertEquals(MetadataRegionMode.GLOBAL, NeteaseMetadataRepository.resolveEffectiveRegion(MetadataRegionMode.GLOBAL, "zh-CN"))
        assertEquals(MetadataRegionMode.CN, NeteaseMetadataRepository.resolveEffectiveRegion(MetadataRegionMode.CN, "en-US"))
    }

    @Test
    fun parseGlobalProvidersDeezerItunesMusicBrainzAndWikipedia() {
        // 1) Deezer track detail + album genres + artist search + top tracks
        val dzTrack = NeteaseMetadataRepository.parseDeezerTrackDetailResponse(
            """{"id":991,"bpm":122.4,"release_date":"2023-05-12","album":{"id":44,"title":"After Hours","cover_xl":"http://cdn.deezer.com/al.jpg"},"artist":{"id":77,"name":"The Weeknd","picture_xl":"http://cdn.deezer.com/ar.jpg"}}"""
        )
        assertNotNull(dzTrack)
        assertEquals(122, dzTrack!!.bpm)
        assertEquals(44L, dzTrack.albumId)
        assertTrue(dzTrack.hdCoverUrl.startsWith("https://"))
        assertTrue(dzTrack.releaseDateMs > 0L)

        val dzGenres = NeteaseMetadataRepository.parseDeezerAlbumGenresResponse(
            """{"genres":{"data":[{"id":1,"name":"Pop"},{"id":2,"name":"R&B"}]}}"""
        )
        assertEquals(listOf("Pop", "R&B"), dzGenres)

        val dzArtist = NeteaseMetadataRepository.parseDeezerArtistSearchResponse(
            """{"data":[{"id":77,"name":"The Weeknd","picture_xl":"http://cdn.deezer.com/w.jpg"}]}""",
            "The Weeknd"
        )
        assertNotNull(dzArtist)
        assertEquals(77L, dzArtist!!.first)
        assertTrue(dzArtist.third.startsWith("https://"))

        val dzTop = NeteaseMetadataRepository.parseDeezerTrackListResponse(
            """{"data":[{"id":501,"title":"Blinding Lights","duration":200,"link":"https://www.deezer.com/track/501","artist":{"name":"The Weeknd"},"album":{"title":"After Hours"}}]}"""
        )
        assertEquals(1, dzTop.size)
        assertEquals("https://www.deezer.com/track/501", dzTop[0].externalUrl)
        assertEquals(200000L, dzTop[0].durationMs)

        // 2) iTunes Search API
        val itunes = NeteaseMetadataRepository.parseItunesTrackMetaResponse(
            """{"results":[{"trackName":"Blinding Lights","primaryGenreName":"R&B/Soul","releaseDate":"2019-11-29T08:00:00Z","collectionName":"After Hours","artworkUrl100":"https://is1.mzstatic.com/100x100bb.jpg"}]}""",
            "Blinding Lights"
        )
        assertNotNull(itunes)
        assertEquals("R&B/Soul", itunes!!.genre)
        assertTrue(itunes.hdCoverUrl.contains("800x800bb"))
        assertTrue(itunes.releaseDateMs > 0L)

        // 3) MusicBrainz recording tags categorization
        val mb = NeteaseMetadataRepository.parseMusicBrainzRecordingResponse(
            """{"recordings":[{"first-release-date":"2019-11-29","tags":[{"name":"synthpop","count":12},{"name":"energetic","count":8},{"name":"english","count":6},{"name":"synthesizer","count":5},{"name":"seen live","count":99}]}]}"""
        )
        assertNotNull(mb)
        assertEquals(listOf("Synthpop"), mb!!.genres)
        assertEquals(listOf("Energetic"), mb.moods)
        assertEquals(listOf("English"), mb.languages)
        assertEquals(listOf("Synthesizer"), mb.instruments)
        assertEquals("2010s", mb.era)

        // 4) Wikipedia summary (accept real artist extract, reject disambiguation)
        val wikiOk = NeteaseMetadataRepository.parseWikipediaSummaryResponse(
            """{"type":"standard","extract":"Abel Makkonen Tesfaye, known professionally as the Weeknd, is a Canadian singer-songwriter and record producer.","originalimage":{"source":"https://upload.wikimedia.org/w.jpg"}}"""
        )
        assertNotNull(wikiOk)
        assertTrue(wikiOk!!.first.contains("singer-songwriter"))
        assertEquals("https://upload.wikimedia.org/w.jpg", wikiOk.second)

        assertNull(
            NeteaseMetadataRepository.parseWikipediaSummaryResponse(
                """{"type":"disambiguation","extract":"Phoenix may refer to several different topics or places."}"""
            )
        )
    }
}
