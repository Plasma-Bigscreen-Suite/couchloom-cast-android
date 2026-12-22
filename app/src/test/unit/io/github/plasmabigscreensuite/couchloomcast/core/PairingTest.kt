package io.github.plasmabigscreensuite.couchloomcast.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.util.Base64

class PairingQrTest {
    private val pin = "q3Vt8bW1fixtureZp0Lk7Hn2xYcR5sDmA9eJ4uGvT6o"
    private val tv = "5a1e7c1e-0000-4000-8000-00000000c457"

    @Test fun parsesFixtureOffer() {
        val q = PairingQrParser.parse("https://cast.home.example/pair#v=1&tv=$tv&pin=$pin&o=fixture-offer-not-a-secret")!!
        assertEquals("cast.home.example", q.host)
        assertEquals(tv, q.tvId)
        assertEquals(pin, q.pin)
        assertEquals("fixture-offer-not-a-secret", q.offer)
        assertNull(q.port)
    }

    @Test fun rejectsBadQr() {
        listOf(
            "http://cast.home.example/pair#v=1&tv=$tv&pin=$pin&o=abcdefgh", // not https
            "https://cast.home.example/pair#v=2&tv=$tv&pin=$pin&o=abcdefgh", // unknown version
            "https://cast.home.example/pair#v=1&tv=not-a-uuid&pin=$pin&o=abcdefgh",
            "https://cast.home.example/pair#v=1&tv=$tv&pin=short&o=abcdefgh",
            "https://cast.home.example/pair#v=1&tv=$tv&pin=$pin",
            "https://cast.home.example/other#v=1&tv=$tv&pin=$pin&o=abcdefgh",
            "https://evil@cast.home.example/pair#v=1&tv=$tv&pin=$pin&o=abcdefgh",
            "not a url",
        ).forEach { assertNull(it, PairingQrParser.parse(it)) }
    }
}

class PairingCodeTest {
    @Test fun normalizes() {
        assertEquals("7KQ4-MXD2", PairingCode.normalize("7kq4 mxd2"))
        assertEquals("7KQ4-MXD2", PairingCode.normalize("7KQ4-MXD2"))
        assertNull(PairingCode.normalize("7KQ4-MXD"))
        assertNull(PairingCode.normalize("0OIL-1234")) // look-alikes are not in the alphabet
    }
}

class PinTest {
    @Test fun spkiPinIsBase64UrlSha256() {
        val kp = KeyPairGenerator.getInstance("EC").apply { initialize(256) }.generateKeyPair()
        val expected = Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(kp.public.encoded))
        assertEquals(expected, Pin.of(kp.public))
        assertEquals(43, Pin.of(kp.public).length)
        assertFalse(Pin.of(kp.public).contains('='))
    }

    @Test fun compares() {
        val a = "q3Vt8bW1fixtureZp0Lk7Hn2xYcR5sDmA9eJ4uGvT6o"
        assertTrue(Pin.matches(a, a))
        assertFalse(Pin.matches(a, a.replace('q', 'Q')))
        assertTrue(Pin.matchesFingerprint(a, "q3Vt8bW1fixtureZ"))
        assertFalse(Pin.matchesFingerprint(a, "q3Vt8bW1fixtureY"))
        assertFalse(Pin.matchesFingerprint(a, null))
        assertEquals("q3Vt 8bW1 fixt ureZ", Pin.display(a))
    }
}

class PairingMachineTest {
    private val pin = "q3Vt8bW1fixtureZp0Lk7Hn2xYcR5sDmA9eJ4uGvT6o"
    private val tv = "5a1e7c1e-0000-4000-8000-00000000c457"
    private val share = PendingShare.Links(listOf(LinkValidator.validate("https://youtu.be/ALPINELIGHT?t=734")!!))
    private fun r(s: PairingState, vararg e: PairingEvent) = e.fold(s) { acc, ev -> PairingMachine.reduce(acc, ev) }

    @Test fun discoveryPathVerifiesThenCodeThenApproval() {
        val t = PairTarget(tv, "Living Room TV", "192.0.2.10", 8771, expectedPin = null, fingerprint = pin.take(16))
        var s: PairingState = r(PairingState.Idle(), PairingEvent.Start(t, share))
        assertTrue(s is PairingState.Contacting)
        s = r(s, PairingEvent.InfoReceived(tv, "Living Room TV", pin, pairingOpen = true))
        assertTrue((s as PairingState.Verify).hintMatched)
        s = r(s, PairingEvent.IdentityConfirmed)
        assertTrue(s is PairingState.NeedCode)
        s = r(s, PairingEvent.CodeEntered("bad"))
        assertNotNull((s as PairingState.NeedCode).error)
        s = r(s, PairingEvent.Started("p-alex", "7KQ4-MXD2", "2026-12-21T20:43:30Z"))
        assertEquals("7KQ4-MXD2", (s as PairingState.Waiting).confirmCode)
        s = r(s, PairingEvent.Polled("pending", null, null))
        assertTrue(s is PairingState.Waiting)
        s = r(s, PairingEvent.Polled("approved", "d-alex", "tok"))
        val a = s as PairingState.Approved
        assertEquals("d-alex", a.deviceId)
        assertSame(share, a.pendingShare) // the share survived every step and is released only now
    }

    @Test fun qrPathGoesStraightToWaiting() {
        val t = PairTarget(tv, "Living Room TV", "cast.home.example", 8771, expectedPin = pin, offer = "fixture-offer")
        var s = r(PairingState.Idle(), PairingEvent.Start(t, null), PairingEvent.InfoReceived(tv, "Living Room TV", pin, pairingOpen = true))
        assertTrue(s is PairingState.Contacting)
        s = r(s, PairingEvent.Started("p1", "7KQ4-MXD2", "2026-12-21T20:43:30Z"))
        assertTrue(s is PairingState.Waiting)
    }

    @Test fun qrPinMismatchIsRefused() {
        val t = PairTarget(tv, "Living Room TV", "192.0.2.10", 8771, expectedPin = pin, offer = "o")
        val s = r(PairingState.Idle(), PairingEvent.Start(t, share), PairingEvent.InfoReceived(tv, "Living Room TV", "X".repeat(43), true))
        assertTrue(s is PairingState.IdentityMismatch)
        assertSame(share, s.pendingShare)
    }

    @Test fun discoveryFingerprintMismatchIsRefused() {
        val t = PairTarget(tv, "Living Room TV", "192.0.2.10", 8771, null, fingerprint = "AAAAAAAAAAAAAAAA")
        assertTrue(r(PairingState.Idle(), PairingEvent.Start(t, null), PairingEvent.InfoReceived(tv, "Living Room TV", pin, true)) is PairingState.IdentityMismatch)
    }

    @Test fun differentTvIdIsRefused() {
        val t = PairTarget(tv, "Living Room TV", "192.0.2.10", 8771, null)
        assertTrue(r(PairingState.Idle(), PairingEvent.Start(t, null),
            PairingEvent.InfoReceived("5a1e7c1e-0000-4000-8000-000000000000", "Living Room TV", pin, true)) is PairingState.IdentityMismatch)
    }

    @Test fun closedPairingEnds() {
        val t = PairTarget(null, "192.0.2.10", "192.0.2.10", 8771, null)
        val s = r(PairingState.Idle(), PairingEvent.Start(t, null), PairingEvent.InfoReceived(tv, "Living Room TV", pin, pairingOpen = false))
        assertEquals(PairingState.EndReason.CLOSED, (s as PairingState.Ended).reason)
    }

    @Test fun declineExpiryCancelKeepShareAndGrantNothing() {
        val t = PairTarget(tv, "Living Room TV", "h", 8771, pin, offer = "o")
        val waiting = r(PairingState.Idle(), PairingEvent.Start(t, share), PairingEvent.Started("p", "C", "x"))
        for ((st, reason) in listOf("declined" to PairingState.EndReason.DECLINED, "expired" to PairingState.EndReason.EXPIRED,
            "canceled" to PairingState.EndReason.CANCELED)) {
            val e = r(waiting, PairingEvent.Polled(st, null, null)) as PairingState.Ended
            assertEquals(reason, e.reason)
            assertSame(share, e.pendingShare)
        }
        assertEquals(PairingState.EndReason.CANCELED, (r(waiting, PairingEvent.Cancel) as PairingState.Ended).reason)
    }

    @Test fun approvalWithoutTokenIsAFailure() {
        val t = PairTarget(tv, "Living Room TV", "h", 8771, pin, offer = "o")
        val s = r(PairingState.Idle(), PairingEvent.Start(t, null), PairingEvent.Started("p", "C", "x"), PairingEvent.Polled("approved", "d", null))
        assertEquals(PairingState.EndReason.FAILED, (s as PairingState.Ended).reason)
    }

    @Test fun wrongCodesRunOut() {
        val t = PairTarget(tv, "Living Room TV", "h", 8771, null, fingerprint = pin.take(16))
        var s = r(PairingState.Idle(), PairingEvent.Start(t, null), PairingEvent.InfoReceived(tv, "Living Room TV", pin, true), PairingEvent.IdentityConfirmed)
        repeat(4) { s = r(s, PairingEvent.StartRejected("forbidden", "no")); assertTrue(s is PairingState.NeedCode) }
        s = r(s, PairingEvent.StartRejected("forbidden", "no"))
        assertEquals(PairingState.EndReason.TOO_MANY_TRIES, (s as PairingState.Ended).reason)
        val limited = r(PairingState.Idle(), PairingEvent.Start(t, null), PairingEvent.InfoReceived(tv, "Living Room TV", pin, true),
            PairingEvent.IdentityConfirmed, PairingEvent.StartRejected("rate_limited", ""))
        assertEquals(PairingState.EndReason.TOO_MANY_TRIES, (limited as PairingState.Ended).reason)
    }

    @Test fun approvedIgnoresLateCancel() {
        val t = PairTarget(tv, "Living Room TV", "h", 8771, pin, offer = "o")
        val a = r(PairingState.Idle(), PairingEvent.Start(t, null), PairingEvent.Started("p", "C", "x"), PairingEvent.Polled("approved", "d", "tok"))
        assertTrue(r(a, PairingEvent.Cancel) is PairingState.Approved)
    }
}
