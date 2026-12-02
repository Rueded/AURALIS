package com.auralis.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AuralisServerAuthTest {

    @Test
    fun validatesMatchingTokenOrPin() {
        val token = "a1b2c3d4e5f60718293a4b5c6d7e8f90"
        val pin = "482910"
        assertTrue(AuralisServer.isCredentialValid(token, pin, token, null))
        assertTrue(AuralisServer.isCredentialValid(token, pin, "  $token  ", null))
        assertTrue(AuralisServer.isCredentialValid(token, pin, null, pin))
    }

    @Test
    fun rejectsMissingOrIncorrectCredentials() {
        val token = "a1b2c3d4e5f60718293a4b5c6d7e8f90"
        val pin = "482910"
        assertFalse(AuralisServer.isCredentialValid(token, pin, null, null))
        assertFalse(AuralisServer.isCredentialValid(token, pin, "", ""))
        assertFalse(AuralisServer.isCredentialValid(token, pin, "wrong", "000000"))
        assertFalse(AuralisServer.isCredentialValid("", "", "", ""))
    }

    @Test
    fun pushRequestBackwardCompatibilityFallbackWorks() {
        val legacy = PushRequest(
            senderName = "Phone A",
            senderDeviceId = "id-1",
            senderIp = "192.168.1.2",
            songTitle = "Track 1",
            artist = "Artist 1",
            filename = "track1.flac",
            hasLrc = true,
            items = null,
            downloadToken = "tok-1"
        )
        val resolved = legacy.allItems()
        assertEquals(1, resolved.size)
        assertEquals("track1.flac", resolved[0].filename)
        assertTrue(resolved[0].hasLrc)
    }
}
