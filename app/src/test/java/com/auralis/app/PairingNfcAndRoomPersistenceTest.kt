package com.auralis.app

import android.nfc.NdefMessage
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class PairingNfcAndRoomPersistenceTest {

    @Test
    fun nfcIsoDepReaderRoundTripsPairPayloadAgainstType4HceSession() {
        val original = NfcSongShareManager.NfcPairPayload(
            deviceId = "dev-auralis-01",
            deviceName = "Pixel 9 Pro",
            ip = "192.168.1.42",
            port = AuralisServer.PORT,
            token = "tok_9f8e7d6c5b4a"
        )
        val expectedBytes = NfcSongShareManager.buildPairNdefMessage(original).toByteArray()
        val hceSession = Type4NdefTagSession { expectedBytes }

        val readBytes = NfcSongShareManager.readNdefViaApdu { apdu ->
            hceSession.processApdu(apdu)
        }
        assertNotNull(readBytes)
        val parsed = NfcSongShareManager.parsePairNdefMessage(NdefMessage(readBytes))
        assertEquals(original, parsed)
    }

    @Test
    fun boundDeviceStoreObserveUpdatesImmediatelyAndProtectsIpv4() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val flow = BoundDeviceStore.observe(ctx)
        assertTrue(flow.value.isEmpty())

        BoundDeviceStore.bind(
            ctx,
            BoundDevice(
                deviceId = "peer-1",
                displayName = "Galaxy S24",
                authToken = "tok-1",
                lastIp = "::ffff:192.168.10.25"
            )
        )
        assertEquals(1, flow.value.size)
        assertEquals("192.168.10.25", flow.value[0].lastIp)

        // IPv6 must not overwrite an existing verified IPv4 lastIp
        BoundDeviceStore.updateLastIp(ctx, "peer-1", "fe80::1%wlan0")
        assertEquals("192.168.10.25", flow.value[0].lastIp)

        // A new IPv4 updates lastIp cleanly
        BoundDeviceStore.updateLastIp(ctx, "peer-1", "192.168.10.88")
        assertEquals("192.168.10.88", flow.value[0].lastIp)

        BoundDeviceStore.unbind(ctx, "peer-1")
        assertTrue(flow.value.isEmpty())
    }

    @Test
    fun nsdMergePeerHostPreservesReachableIpv4OverIpv6OrUnreachable() {
        assertEquals("10.0.0.15", NsdHelper.normalizeLanHost("::ffff:10.0.0.15"))
        assertEquals("fe80::abcd", NsdHelper.normalizeLanHost("[fe80::abcd%wlan0]"))
        assertTrue(NsdHelper.isIpv4Host("192.168.1.9"))
        assertFalse(NsdHelper.isIpv4Host("fe80::abcd"))

        val existing = DiscoveredDevice(
            deviceId = "peer-a",
            deviceName = "Tab S9",
            host = "192.168.1.20",
            port = AuralisServer.PORT,
            reachable = true,
            everReachable = true
        )
        val incomingIpv6 = existing.copy(host = "2405:3800::28", reachable = true)
        val (primary1, alts1) = NsdHelper.mergePeerHost(existing, incomingIpv6)
        assertEquals("192.168.1.20", primary1)
        assertTrue(alts1.contains("2405:3800::28"))

        val incomingIpv4 = existing.copy(host = "192.168.1.99", reachable = true)
        val (primary2, alts2) = NsdHelper.mergePeerHost(existing, incomingIpv4)
        assertEquals("192.168.1.99", primary2)
        assertTrue(alts2.contains("192.168.1.20"))
    }

    @Test
    fun roomManagerPersistsHostingStateAcrossRestarts() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        RoomManager.stopHosting(ctx)
        assertFalse(RoomManager.isHosting.value)

        RoomManager.startHosting(ctx)
        assertTrue(RoomManager.isHosting.value)

        // Simulate cold start in memory without touching SharedPreferences
        RoomManager.stopHosting(context = null)
        assertFalse(RoomManager.isHosting.value)

        RoomManager.init(ctx)
        assertTrue(RoomManager.isHosting.value)

        RoomManager.stopHosting(ctx)
        RoomManager.init(ctx)
        assertFalse(RoomManager.isHosting.value)
    }
}
