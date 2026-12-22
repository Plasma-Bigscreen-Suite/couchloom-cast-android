package io.github.plasmabigscreensuite.couchloomcast.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Locale

/** The branches of the pure core the scenario tests don't reach. */
class PairingEdgesTest {
    private val pin = "q3Vt8bW1fixtureZp0Lk7Hn2xYcR5sDmA9eJ4uGvT6o"
    private val tv = "5a1e7c1e-0000-4000-8000-00000000c457"
    private val target = PairTarget(null, "Living Room TV", "192.0.2.10", 8771, null)
    private val share = PendingShare.Files(listOf(SharedItem("content://x", "video/mp4", null, null)))
    private fun r(s: PairingState, e: PairingEvent) = PairingMachine.reduce(s, e)
    private val contacting = PairingState.Contacting(target, share)
    private val verify = PairingState.Verify(target, pin, tv, "Living Room TV", false, share)
    private val needCode = PairingState.NeedCode(target, pin, tv, "Living Room TV", pendingShare = share)
    private val waiting = PairingState.Waiting(target, pin, tv, "Living Room TV", "p", "7KQ4-MXD2", "2026-12-21T20:47:00Z", share)
    private val approved = PairingState.Approved(tv, "Living Room TV", pin, "h", 1, "d", "t", share)
    private val ended = PairingState.Ended(PairingState.EndReason.DECLINED, "Bedroom TV", share)
    private val mismatch = PairingState.IdentityMismatch(target.copy(name = "Studio TV"), pin, share)

    @Test fun networkFailureEndsEveryLiveStateWithItsName() {
        assertSame(approved, r(approved, PairingEvent.NetworkFailed("x")))
        assertSame(ended, r(ended, PairingEvent.NetworkFailed("x")))
        val names = listOf(contacting, verify, needCode, waiting, mismatch, PairingState.Idle(share)).map {
            (r(it, PairingEvent.NetworkFailed("x")) as PairingState.Ended).name
        }
        assertEquals(listOf("Living Room TV", "Living Room TV", "Living Room TV", "Living Room TV", "Studio TV", null), names)
        assertEquals("Bedroom TV", (r(ended, PairingEvent.Cancel) as PairingState.Ended).name)
        assertEquals("Living Room TV", (r(approved.copy(), PairingEvent.Cancel) as PairingState.Approved).name)
    }

    @Test fun eventsOutOfPlaceChangeNothing() {
        assertSame(waiting, r(waiting, PairingEvent.IdentityConfirmed))
        assertSame(waiting, r(waiting, PairingEvent.CodeEntered("7KQ4MXD2")))
        assertSame(waiting, r(waiting, PairingEvent.Started("p2", "X", "Y")))
        assertSame(waiting, r(waiting, PairingEvent.StartRejected("conflict", "no")))
        assertSame(needCode, r(needCode, PairingEvent.Polled("approved", "d", "t")))
        assertSame(waiting, r(waiting, PairingEvent.InfoReceived(tv, "x", pin, true)))
        assertEquals(null, (r(needCode, PairingEvent.CodeEntered("7KQ4MXD2")) as PairingState.NeedCode).error)
    }

    @Test fun rejectedFirstContactEnds() {
        assertEquals(PairingState.EndReason.EXPIRED, (r(contacting, PairingEvent.StartRejected("expired", "")) as PairingState.Ended).reason)
        assertEquals(PairingState.EndReason.FAILED, (r(contacting, PairingEvent.StartRejected("forbidden", "")) as PairingState.Ended).reason)
        val expired = r(needCode, PairingEvent.StartRejected("expired", "")) as PairingState.NeedCode
        assertEquals(4, expired.attemptsLeft)
        assertTrue(expired.error!!.contains("expired"))
        assertTrue(r(needCode, PairingEvent.StartRejected("rate_limited", "")) is PairingState.Ended)
    }

    @Test fun qrStartWithoutPinOrIdFails() {
        val noPin = r(contacting, PairingEvent.Started("p", "c", "e")) as PairingState.Ended
        assertEquals(PairingState.EndReason.FAILED, noPin.reason)
        val noId = r(PairingState.Contacting(target.copy(expectedPin = pin), null), PairingEvent.Started("p", "c", "e"))
        assertTrue(noId is PairingState.Ended)
    }

    @Test fun boundCodeMismatchIsAnIdentityProblem() {
        val other = r(needCode, PairingEvent.Started("p", "AAAA-AAAA", "e", expectedCode = "BBBB-BBBB"))
        assertTrue(other is PairingState.IdentityMismatch)
        val same = r(needCode, PairingEvent.Started("p", "bbbb-bbbb", "e", expectedCode = "BBBB-BBBB")) as PairingState.Waiting
        assertEquals("BBBB-BBBB", same.confirmCode)
        assertEquals(BoundCode.compute("7KQ4-MXD2", pin, "n"), BoundCode.compute("7kq4 mxd2", pin, "n"))
        assertNotEquals(BoundCode.compute("7KQ4-MXD2", pin, "n"), BoundCode.compute("7KQ4-MXD2", pin, "m"))
    }

    @Test fun pollOutcomes() {
        assertEquals(PairingState.EndReason.EXPIRED, (r(waiting, PairingEvent.Polled("expired", null, null)) as PairingState.Ended).reason)
        assertEquals(PairingState.EndReason.CANCELED, (r(waiting, PairingEvent.Polled("canceled", null, null)) as PairingState.Ended).reason)
    }
}

class HelperEdgesTest {
    private val zone = ZoneOffset.UTC
    private val today = LocalDate.of(2026, 12, 21)
    private fun row(at: String) = HistoryRow("h", at, "T")

    @Test fun fractionNeedsADuration() {
        val np = NowPlaying("i", status = Status.PLAYING, position = 30.0, duration = 60.0)
        val now = Instant.parse("2026-12-21T20:00:00Z")
        assertEquals(0.5f, Positions.fraction(np, now))
        assertEquals(0f, Positions.fraction(np.copy(duration = null), now))
        assertEquals(0f, Positions.fraction(np.copy(duration = 0.0), now))
        assertEquals(0f, Positions.fraction(np.copy(position = null), now))
        assertEquals(0f, Positions.fraction(null, now))
        assertEquals(Instant.parse("2026-12-21T20:00:00Z"), parseInstant("2026-12-21T20:00:00"))
        assertEquals(null, parseInstant("yesterday"))
    }

    @Test fun relativeDaysAndOlderGroups() {
        val before = Locale.getDefault()
        Locale.setDefault(Locale.US)
        try { relativeDaysInEnglish() } finally { Locale.setDefault(before) }
    }

    private fun relativeDaysInEnglish() {
        assertEquals("Today", HistoryGroups.relativeDay(row("2026-12-21T09:00:00Z"), today, zone))
        assertEquals("Yesterday", HistoryGroups.relativeDay(row("2026-12-20T09:00:00Z"), today, zone))
        assertEquals("Dec 1", HistoryGroups.relativeDay(row("2026-12-01T09:00:00"), today, zone))
        assertEquals("", HistoryGroups.relativeDay(row("garbage"), today, zone))
        assertEquals("", HistoryGroups.time(row("garbage"), zone))
        val g = HistoryGroups.group(listOf(row("2026-12-01T09:00:00Z"), row("garbage")), today, zone)
        assertEquals(listOf("Tuesday, Dec 1"), g.map { it.label })
    }

    @Test fun sizes() {
        assertEquals("512 B", Sizes.human(512))
        assertEquals("2 KB", Sizes.human(2048))
        assertEquals("32 MB", Sizes.human(32L shl 20))
        assertEquals("1.5 GB", Sizes.human(3L shl 29))
    }

    @Test fun commandIdsAreUnique() = assertNotEquals(CommandIds.new(), CommandIds.new())

    @Test fun wrongTvStaysUncertain() {
        val cmd = OutgoingCommand(CommandBody("c", "tv", "pv", action = "play_now"), "TV", "T", phase = OutgoingCommand.Phase.UNCERTAIN)
        val r = CommandReconciler.reconcile(cmd, "other", LookupOutcome.NotFound)
        assertEquals(OutgoingCommand.Phase.UNCERTAIN, CommandReconciler.apply(cmd, r).phase)
    }

    @Test fun failedMoveKeepsTheTvsOrderAndSaysWhy() {
        val item = QueueItem("a", media = Media("movie"), can = listOf("move"))
        val v = QueueView(listOf(item, item.copy(itemId = "b")), 3).beginMove("b", "a")!!
        val f = v.failed("Couldn’t reach the TV.")
        assertFalse(f.isPending)
        assertEquals(listOf("a", "b"), f.items.map { it.itemId })
        assertEquals("Couldn’t reach the TV.", f.notice)
    }
}
