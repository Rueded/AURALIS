package com.auralis.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class CloudRelayTest {

    @Test
    fun aesGcmRoundTripsUnicodePayloadAndRejectsTamperedOrWrongKey() {
        val secret = "auralis-secret-passphrase-2026"
        val roomId = AuralisCloudRelay.deriveRoomId(secret)
        val key = AuralisCloudRelay.deriveAesKey(secret)
        val wrongKey = AuralisCloudRelay.deriveAesKey("wrong-secret-passphrase")

        assertEquals(64, roomId.length)
        assertEquals(32, key.size)
        // roomId (sent to server) must never equal the encryption key hex
        assertNotEquals(roomId, key.joinToString("") { "%02x".format(it) })

        val plain = """{"op":"status","title":"1% Battery Girl 低电量女孩","vol":42}"""
        val (iv, ct) = AuralisCloudRelay.encryptPayload(plain, key)
        assertEquals(plain, AuralisCloudRelay.decryptPayload(iv, ct, key))
        assertNull(AuralisCloudRelay.decryptPayload(iv, ct, wrongKey))
        // Tampered ciphertext must fail GCM authentication tag
        val tampered = ct.dropLast(2) + "AA"
        assertNull(AuralisCloudRelay.decryptPayload(iv, tampered, key))
    }

    @Test
    fun urlNormalizationAndWebSocketBuilderHandleAllFormats() {
        assertEquals(
            "https://auralis-relay.demo.workers.dev",
            AuralisCloudRelay.normalizeHttpBaseUrl("auralis-relay.demo.workers.dev/")
        )
        assertEquals(
            "https://auralis-relay.demo.workers.dev",
            AuralisCloudRelay.normalizeHttpBaseUrl("wss://auralis-relay.demo.workers.dev/health")
        )
        assertEquals(
            "wss://auralis-relay.demo.workers.dev/relay/deadbeef?deviceId=dev_1",
            AuralisCloudRelay.buildWebSocketUrl("https://auralis-relay.demo.workers.dev", "deadbeef", "dev 1")
        )
    }

    @Test
    fun mergeOnlinePeersPrefersLanOverCloudForSameDevice() {
        val lanPhone = DiscoveredDevice(
            deviceId = "phone-1",
            deviceName = "Pixel 9",
            host = "192.168.1.40",
            port = AuralisServer.PORT,
            reachable = true,
            authToken = "lan-tok"
        )
        val cloudPhone = DiscoveredDevice(
            deviceId = "phone-1",
            deviceName = "Pixel 9",
            host = AuralisCloudRelay.CLOUD_HOST_SENTINEL,
            port = 0,
            reachable = true,
            authToken = "cloud_e2e"
        )
        val cloudTablet = DiscoveredDevice(
            deviceId = "tab-2",
            deviceName = "Tab S9",
            host = AuralisCloudRelay.CLOUD_HOST_SENTINEL,
            port = 0,
            reachable = true,
            authToken = "cloud_e2e"
        )

        val merged = AuralisCloudRelay.mergeOnlinePeers(listOf(lanPhone), listOf(cloudPhone, cloudTablet))
        assertEquals(2, merged.size)
        assertEquals("192.168.1.40", merged.first { it.deviceId == "phone-1" }.host)
        assertTrue(AuralisCloudRelay.isCloudDevice(merged.first { it.deviceId == "tab-2" }))
        assertNotNull(AuralisCloudRelay.generateSecret().takeIf { it.length >= 24 })
    }

    @Test
    fun shareConfigEncodeDecodeRoundTripsUrlAndSecret() {
        val rawUrl = "https://auralis-relay.demo.workers.dev/"
        val secret = "XyZ_9876543210-AbCdEf"
        val encoded = AuralisCloudRelay.encodeShareConfig(rawUrl, secret)
        assertTrue(encoded.startsWith("auralis-relay://v1?"))
        val decoded = AuralisCloudRelay.decodeShareConfig(encoded)
        assertEquals("https://auralis-relay.demo.workers.dev" to secret, decoded)
        assertNull(AuralisCloudRelay.decodeShareConfig("not-a-relay-link"))
    }

    @Test
    fun cloudRoomStateRoundTripPreservesSyncFieldsAndOmitsLanStreamKey() {
        val state = RoomManager.RoomState(
            hostDeviceId = "host-1",
            hostDeviceName = "Galaxy Tab S9",
            filename = "1% Battery Girl.flac",
            title = "1% Battery Girl",
            artist = "HOYO-MiX",
            positionMs = 45_200L,
            durationMs = 210_000L,
            isPlaying = true,
            updatedAtMs = 1_798_750_000_000L,
            stateAgeMs = 180L,
            streamKey = "should_not_leak_over_cloud",
            album = "ZZZ"
        )
        val json = AuralisCloudRelay.encodeRoomStateJson(state)
        val parsed = AuralisCloudRelay.decodeRoomStateJson(json)
        assertNotNull(parsed)
        assertEquals("1% Battery Girl.flac", parsed!!.filename)
        assertEquals("1% Battery Girl", parsed.title)
        assertEquals(45_200L, parsed.positionMs)
        assertEquals(180L, parsed.stateAgeMs)
        assertTrue(parsed.isPlaying)
        assertEquals("", parsed.streamKey)
    }
}
