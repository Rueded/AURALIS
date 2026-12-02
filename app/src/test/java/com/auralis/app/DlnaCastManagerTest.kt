package com.auralis.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DlnaCastManagerTest {

    @Test
    fun parsesSsdpLocationAndDeviceDescriptionControlUrl() {
        val ssdp = """
            HTTP/1.1 200 OK
            CACHE-CONTROL: max-age=1800
            LOCATION: http://192.168.1.50:49152/description.xml
            ST: urn:schemas-upnp-org:device:MediaRenderer:1
        """.trimIndent()
        val loc = DlnaCastManager.parseSsdpLocation(ssdp)
        assertEquals("http://192.168.1.50:49152/description.xml", loc)

        val xml = """
            <?xml version="1.0" encoding="utf-8"?>
            <root xmlns="urn:schemas-upnp-org:device-1-0">
              <device>
                <friendlyName>Living Room WiiM Pro</friendlyName>
                <manufacturer>WiiM</manufacturer>
                <UDN>uuid:wiim-1234</UDN>
                <serviceList>
                  <service>
                    <serviceType>urn:schemas-upnp-org:service:AVTransport:1</serviceType>
                    <controlURL>/upnp/control/rendertransport1</controlURL>
                  </service>
                </serviceList>
              </device>
            </root>
        """.trimIndent()

        val dev = DlnaCastManager.parseDeviceDescriptionXml(xml, loc!!)
        assertNotNull(dev)
        dev!!
        assertEquals("Living Room WiiM Pro", dev.friendlyName)
        assertEquals("WiiM", dev.manufacturer)
        assertEquals("http://192.168.1.50:49152/upnp/control/rendertransport1", dev.avTransportControlUrl)
    }

    @Test
    fun buildsValidXmlEscapedSetAvTransportSoapEnvelope() {
        val soap = DlnaCastManager.buildSetAvTransportUriSoap(
            mediaUrl = "http://192.168.1.10:5001/auralis/dlna/abc/song.flac",
            title = "Rock & Roll",
            artist = "Led <Zeppelin>",
            album = "IV",
            mimeType = "audio/flac"
        )
        assertTrue(soap.contains("<CurrentURI>http://192.168.1.10:5001/auralis/dlna/abc/song.flac</CurrentURI>"))
        assertTrue(soap.contains("Rock &amp;amp; Roll"))
        assertTrue(soap.contains("http-get:*:audio/flac:*"))
    }
}
