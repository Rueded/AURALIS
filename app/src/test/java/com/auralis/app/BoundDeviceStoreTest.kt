package com.auralis.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BoundDeviceStoreTest {

    @Test
    fun parseSanitizedDropsNullIdsAndRepairsNullDisplayNames() {
        val corruptedJson = """
            [
              {"deviceId": "dev-1", "displayName": null, "lastSeenMs": 1234},
              {"a": "obfuscated-only"},
              {"deviceId": null, "displayName": "Bad"},
              {"deviceId": "dev-2", "displayName": "Living Room", "lastSeenMs": 5678}
            ]
        """.trimIndent()

        val result = BoundDeviceStore.parseSanitized(corruptedJson)
        assertEquals(2, result.size)
        assertEquals("dev-1", result[0].deviceId)
        assertEquals("dev-1", result[0].displayName)
        assertEquals("dev-2", result[1].deviceId)
        assertEquals("Living Room", result[1].displayName)
    }

    @Test
    fun parseSanitizedHandlesInvalidJsonGracefully() {
        assertTrue(BoundDeviceStore.parseSanitized("not valid json").isEmpty())
    }
}
