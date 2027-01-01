package com.auralis.app

import android.nfc.cardemulation.HostApduService
import android.os.Bundle

/**
 * Host Card Emulation (HCE) service emulating an NFC Forum Type 4 Tag carrying
 * AURALIS's active song share NDEF message. Strictly rejects all APDUs whenever
 * no outgoing share sheet is actively open.
 */
class AuralisNfcHostApduService : HostApduService() {

    private val tagSession = Type4NdefTagSession {
        NfcSongShareManager.buildOutgoingNdefBytes()
    }

    override fun processCommandApdu(commandApdu: ByteArray?, extras: Bundle?): ByteArray {
        if (NfcSongShareManager.activeOutgoingPayload == null &&
            NfcSongShareManager.activeOutgoingPairPayload == null
        ) {
            return byteArrayOf(0x6A, 0x82.toByte())
        }
        val apdu = commandApdu ?: return byteArrayOf(0x6F, 0x00)
        val resp = tagSession.processApdu(apdu)
        // Notify UI once an external reader starts reading the NDEF file (INS READ BINARY 0xB0)
        if (apdu.size >= 2 && (apdu[1].toInt() and 0xFF) == 0xB0 &&
            resp.size >= 2 && resp[resp.size - 2] == 0x90.toByte() && resp[resp.size - 1] == 0x00.toByte()
        ) {
            NfcSongShareManager.notifyPeerReadSuccess()
        }
        return resp
    }

    override fun onDeactivated(reason: Int) {
        tagSession.onDeactivated()
    }
}
