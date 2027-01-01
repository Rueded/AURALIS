package com.auralis.app

import com.google.gson.Gson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LanTransferOptimizationTest {

    @Test
    fun parseSingleHttpRangeHandlesOpenClosedSuffixAndInvalid() {
        assertEquals(1024L to 4095L, parseSingleHttpRange("bytes=1024-", 4096L))
        assertEquals(0L to 511L, parseSingleHttpRange("bytes=0-511", 4096L))
        assertEquals(100L to 4095L, parseSingleHttpRange("bytes=100-999999", 4096L))
        assertEquals(3584L to 4095L, parseSingleHttpRange("bytes=-512", 4096L))
        assertNull(parseSingleHttpRange("bytes=4096-", 4096L))
        assertNull(parseSingleHttpRange("bytes=500-100", 4096L))
        assertNull(parseSingleHttpRange("items=0-10", 4096L))
        assertNull(parseSingleHttpRange(null, 4096L))
    }

    @Test
    fun resolveTransferHostsPrioritizesIpv4AndDeduplicates() {
        val hosts = resolveTransferHosts(
            preferredIpv4 = "10.248.52.205",
            fallbackIp = "2405:3800:815:c135::28",
            extraHosts = listOf("10.248.52.205", "192.168.1.9")
        )
        assertEquals(
            listOf("10.248.52.205", "192.168.1.9", "2405:3800:815:c135::28"),
            hosts
        )
    }

    @Test
    fun pushRequestPreservesBatchItemsAndSenderIpv4BackwardsCompatibly() {
        val gson = Gson()
        val req = PushRequest(
            senderName = "Pixel",
            senderDeviceId = "dev-1",
            senderIp = "2405:3800::1",
            songTitle = "Track A",
            artist = "Artist",
            filename = "a.flac",
            hasLrc = true,
            items = listOf(
                PushItem("a.flac", "Track A", "Artist", 32_000_000L, true),
                PushItem("b.flac", "Track B", "Artist", 48_000_000L, false)
            ),
            downloadToken = "tok123",
            senderIpv4 = "192.168.1.44"
        )
        val decoded = gson.fromJson(gson.toJson(req), PushRequest::class.java)
        assertEquals(2, decoded.allItems().size)
        assertEquals("192.168.1.44", decoded.senderIpv4)
        assertEquals("tok123", decoded.downloadToken)

        // Legacy sender without senderIpv4 or items
        val legacyJson = """{"senderName":"Old","senderDeviceId":"d0","senderIp":"192.168.1.2","songTitle":"One","artist":"A","filename":"one.mp3","hasLrc":false}"""
        val legacy = gson.fromJson(legacyJson, PushRequest::class.java)
        assertEquals(1, legacy.allItems().size)
        assertEquals("one.mp3", legacy.allItems()[0].filename)
    }
}
