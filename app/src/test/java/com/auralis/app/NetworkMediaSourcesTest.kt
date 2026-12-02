package com.auralis.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NetworkMediaSourcesTest {

    @Test
    fun generatesValidSaltedMd5SubsonicAuthUrl() {
        val url = NetworkMediaClient.buildSubsonicUrl(
            baseUrl = "https://music.example.com/",
            username = "alice",
            password = "secret",
            endpoint = "ping.view",
            fixedSalt = "abc123"
        )
        val expectedToken = NetworkMediaClient.md5Hex("secretabc123")
        assertTrue(url.startsWith("https://music.example.com/rest/ping.view?"))
        assertTrue(url.contains("u=alice"))
        assertTrue(url.contains("s=abc123"))
        assertTrue(url.contains("t=$expectedToken"))
    }

    @Test
    fun parsesSubsonicAndJellyfinSongPayloadsCleanly() {
        val subProfile = NetworkSourceProfile(
            type = NetworkSourceType.SUBSONIC,
            name = "Navidrome",
            baseUrl = "http://192.168.1.5:4533",
            username = "u",
            password = "p"
        )
        val subJson = """
            {
              "subsonic-response": {
                "status": "ok",
                "searchResult3": {
                  "song": [
                    {
                      "id": "tr-1",
                      "title": "Blue Train",
                      "artist": "John Coltrane",
                      "album": "Blue Train",
                      "duration": 640,
                      "size": 45000000,
                      "bitRate": 2800,
                      "bitDepth": 24,
                      "samplingRate": 96000,
                      "suffix": "flac",
                      "coverArt": "al-1"
                    }
                  ]
                }
              }
            }
        """.trimIndent()
        val subSongs = NetworkMediaClient.parseSubsonicSongsJson(subJson, subProfile)
        assertEquals(1, subSongs.size)
        assertEquals("Blue Train", subSongs[0].title)
        assertEquals(96000, subSongs[0].sampleRate)
        assertEquals(24, subSongs[0].bitDepth)
        assertTrue(subSongs[0].streamUrl.contains("stream.view"))
        assertTrue(subSongs[0].coverUrl!!.contains("getCoverArt.view"))

        val jfProfile = NetworkSourceProfile(
            type = NetworkSourceType.JELLYFIN,
            name = "Jellyfin",
            baseUrl = "http://192.168.1.6:8096",
            cachedToken = "tok-xyz",
            cachedUserId = "usr-1"
        )
        val jfJson = """
            {
              "Items": [
                {
                  "Id": "item-99",
                  "Name": "Clair de Lune",
                  "Artists": ["Debussy"],
                  "Album": "Suites",
                  "AlbumId": "alb-9",
                  "RunTimeTicks": 3000000000,
                  "MediaSources": [
                    {
                      "Size": 32000000,
                      "Bitrate": 1411000,
                      "Container": "flac",
                      "MediaStreams": [
                        { "Type": "Audio", "SampleRate": 48000, "BitDepth": 24 }
                      ]
                    }
                  ]
                }
              ]
            }
        """.trimIndent()
        val jfSongs = NetworkMediaClient.parseJellyfinItemsJson(jfJson, jfProfile)
        assertEquals(1, jfSongs.size)
        assertEquals(300_000L, jfSongs[0].durationMs)
        assertEquals(24, jfSongs[0].bitDepth)
        assertEquals(48000, jfSongs[0].sampleRate)
        assertTrue(jfSongs[0].streamUrl.contains("/Audio/item-99/stream"))
    }

    @Test
    fun parsesWebDavPropfindXmlAndFiltersAudioFiles() {
        val xml = """
            <?xml version="1.0" encoding="utf-8"?>
            <D:multistatus xmlns:D="DAV:">
              <D:response>
                <D:href>/music/</D:href>
                <D:propstat><D:prop><D:resourcetype><D:collection/></D:resourcetype></D:prop></D:propstat>
              </D:response>
              <D:response>
                <D:href>/music/HiRes/</D:href>
                <D:propstat><D:prop><D:resourcetype><D:collection/></D:resourcetype><D:displayname>HiRes</D:displayname></D:prop></D:propstat>
              </D:response>
              <D:response>
                <D:href>/music/Track%2001.flac</D:href>
                <D:propstat><D:prop><D:resourcetype/><D:getcontentlength>12345678</D:getcontentlength></D:prop></D:propstat>
              </D:response>
              <D:response>
                <D:href>/music/cover.jpg</D:href>
                <D:propstat><D:prop><D:resourcetype/><D:getcontentlength>9000</D:getcontentlength></D:prop></D:propstat>
              </D:response>
            </D:multistatus>
        """.trimIndent()

        val entries = NetworkMediaClient.parseWebDavPropfindXml(xml, "https://nas.local/music/")
        assertEquals(2, entries.size)
        assertTrue(entries[0].isDirectory)
        assertEquals("HiRes", entries[0].title)
        assertFalse(entries[1].isDirectory)
        assertEquals("Track 01", entries[1].title)
        assertEquals("flac", entries[1].extension)
        assertEquals(12345678L, entries[1].sizeBytes)
    }
}
