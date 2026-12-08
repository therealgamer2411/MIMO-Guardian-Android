package com.stackcore.mimoguardian.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.util.Base64

class ContactPairingQrCodecTest {
    @Test
    fun roundTripPreservesNameKeyAndFingerprint() {
        val key = ByteArray(128) { (it * 7).toByte() }
        val qr = ContactPairingQrCodec.create("Ahmed", key)
        val parsed = ContactPairingQrCodec.parse(qr)

        assertEquals("Ahmed", parsed.displayName)
        assertEquals(EmergencyEnvelopeAuthenticator.fingerprint(key), parsed.fingerprint)
        assertEquals(true, parsed.publicKeyX509.contentEquals(key))
    }

    @Test
    fun rejectsUnknownPrefix() {
        assertThrows(IllegalArgumentException::class.java) {
            ContactPairingQrCodec.parse("not-a-guardian-qr")
        }
    }

    @Test
    fun rejectsFingerprintTampering() {
        val key = ByteArray(64) { it.toByte() }
        val qr = ContactPairingQrCodec.create("Test", key)
        val encoded = qr.removePrefix("MIMO-GUARDIAN-CONTACT:")
        val payload = Base64.getUrlDecoder().decode(encoded).toString(Charsets.UTF_8)
        val fields = payload.split("\n", limit = 4).toMutableList()
        fields[2] = "0".repeat(64)
        val tampered = "MIMO-GUARDIAN-CONTACT:" + Base64.getUrlEncoder().withoutPadding()
            .encodeToString(fields.joinToString("\n").toByteArray(Charsets.UTF_8))

        assertThrows(IllegalArgumentException::class.java) {
            ContactPairingQrCodec.parse(tampered)
        }
    }
}
