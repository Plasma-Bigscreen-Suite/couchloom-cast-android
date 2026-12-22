package io.github.plasmabigscreensuite.couchloomcast.net

import io.github.plasmabigscreensuite.couchloomcast.core.Pin
import okhttp3.tls.HeldCertificate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.security.cert.CertificateException

class PinTrustManagerTest {
    private val held = HeldCertificate.Builder().commonName("TV").ecdsa256().build()
    private val pin = Pin.of(held.certificate.publicKey)

    @Test fun learnsTheKeyWithoutAPin() {
        var seen: String? = null
        PinTrustManager(null) { seen = it }.checkServerTrusted(arrayOf(held.certificate), "ECDHE")
        assertEquals(pin, seen)
    }

    @Test fun acceptsThePinnedKey() = PinTrustManager(pin).checkServerTrusted(arrayOf(held.certificate), "ECDHE")

    @Test fun refusesAnotherKey() {
        try { PinTrustManager("A".repeat(43)).checkServerTrusted(arrayOf(held.certificate), "ECDHE"); fail() }
        catch (e: PinMismatchException) { assertEquals(pin, e.seenPin) }
    }

    @Test fun refusesAnEmptyChainAndClientCertificates() {
        val tm = PinTrustManager(pin)
        assertThrows { tm.checkServerTrusted(null, "x") }
        assertThrows { tm.checkServerTrusted(emptyArray(), "x") }
        assertThrows { tm.checkClientTrusted(arrayOf(held.certificate), "x") }
        assertTrue(tm.acceptedIssuers.isEmpty())
    }

    private fun assertThrows(block: () -> Unit) {
        try { block(); fail("expected a CertificateException") } catch (_: CertificateException) {}
    }
}
