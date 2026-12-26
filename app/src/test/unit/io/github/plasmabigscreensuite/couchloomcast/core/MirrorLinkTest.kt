package io.github.plasmabigscreensuite.couchloomcast.core

import io.github.plasmabigscreensuite.couchloomcast.core.MirrorLink.Stage
import io.github.plasmabigscreensuite.couchloomcast.core.MirrorLink.Step
import io.github.plasmabigscreensuite.couchloomcast.core.MirrorPresence.Gone
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MirrorLinkTest {
    private var clock = 1_000L
    private val sent = mutableListOf<JsonObject>()
    private val logged = mutableListOf<String>()
    private var accept = true
    private val link = MirrorLink(send = { if (accept) sent.add(it) else false }) { logged += it }

    private fun answer(sdp: String = ANSWER) = buildJsonObject { put("sdp", buildJsonObject { put("type", "answer"); put("sdp", sdp) }) }
    private fun tvCandidate() = MirrorSignals.candidate(TV_HOST, "0", 0)
    private fun problem(message: String) = buildJsonObject { put("problem", buildJsonObject { put("code", "timeout"); put("message", message) }) }

    @Test fun theOfferGoesFirstAndCandidatesFollowIt() {
        assertNull(link.localCandidate(HOST, "0", 0))
        assertNull(link.localCandidate(SRFLX, "0", 0))
        assertNull(link.gatheringComplete())
        assertTrue(sent.isEmpty())  // nothing before the offer
        assertNull(link.offer(OFFER))
        assertEquals(Stage.OFFERED, link.stage)
        assertEquals(listOf("sdp", "candidate", "candidate"), sent.map { it.keys.single() })
        assertEquals(OFFER, sent[0]["sdp"]!!.jsonObject["sdp"]!!.jsonPrimitive.content)
        assertEquals(HOST, sent[1]["candidate"]!!.jsonObject["candidate"]!!.jsonPrimitive.content)
        assertEquals(JsonNull, sent[2]["candidate"])
        assertNull(link.offer(OFFER))  // one offer only
        assertNull(link.gatheringComplete())  // and one end
        assertEquals(3, sent.size)
        assertEquals(listOf("gathered 1 host candidate(s), 1 other(s) not sent", "offer: video codecs VP8, H264"), logged)
    }

    @Test fun candidatesAfterTheOfferGoOutAtOnce() {
        link.offer(OFFER)
        assertNull(link.localCandidate(HOST, null, null))
        assertNull(link.gatheringComplete())
        assertEquals(listOf("sdp", "candidate", "candidate"), sent.map { it.keys.single() })
        assertEquals(JsonNull, sent.last()["candidate"])
    }

    @Test fun theAnswerIsAppliedOnceAndTheTvsCandidatesWaitForIt() {
        assertEquals(emptyList<Step>(), link.remote(tvCandidate()))  // before the offer: kept
        link.offer(OFFER)
        assertEquals(emptyList<Step>(), link.remote(tvCandidate()))  // before the answer: kept
        val steps = link.remote(answer())
        assertEquals(Step.ApplyAnswer(ANSWER), steps[0])
        assertEquals(listOf(Step.AddCandidate(TV_HOST, "0", 0), Step.AddCandidate(TV_HOST, "0", 0)), steps.drop(1))
        assertEquals(Stage.ANSWERED, link.stage)
        assertEquals(emptyList<Step>(), link.remote(answer("again")))
        assertEquals(listOf(Step.AddCandidate(TV_HOST, "0", 0)), link.remote(tvCandidate()))
        assertEquals(emptyList<Step>(), link.remote(MirrorSignals.endOfCandidates()))
        assertEquals(emptyList<Step>(), link.remote(buildJsonObject { put("other", 1) }))
        assertTrue("answer: video codecs VP8" in logged)
    }

    @Test fun aLinkGoesLiveOnceConnected() {
        link.offer(OFFER); link.remote(answer())
        assertNull(link.ice("CHECKING"))
        assertNull(link.connection("CONNECTING"))
        assertNull(link.ice("CONNECTED"))
        assertEquals(Stage.REACHED, link.stage)
        assertEquals(Step.Connected, link.connection("CONNECTED"))
        assertNull(link.connection("CONNECTED"))
        assertNull(link.ice("COMPLETED"))  // no step back
        assertEquals(Stage.CONNECTED, link.stage)
        // The TV gets a moment to say it closed the mirror.
        assertEquals(Step.Wait(MirrorLink.NOTICE_WAIT_MS), link.connection("FAILED"))
        assertEquals(Step.End(MirrorLink.LINK_LOST), link.lost())
        assertEquals(Stage.ENDED, link.stage)
        assertNull(link.lost())
        // Nothing moves an ended link.
        assertNull(link.ice("CONNECTED"))
        assertNull(link.connection("CONNECTED"))
        assertNull(link.localCandidate(HOST, "0", 0))
        assertNull(link.gatheringComplete())
        assertEquals(emptyList<Step>(), link.remote(answer()))
        assertTrue("ended: ${MirrorLink.LINK_LOST}" in logged)
    }

    @Test fun failuresSayHowFarTheLinkGot() {
        fun fresh() = MirrorLink(send = { true })
        fresh().let { l -> l.offer(OFFER); l.remote(answer()); assertEquals(Step.End(MirrorLink.NO_ROUTE), l.ice("FAILED")) }
        fresh().let { l -> l.offer(OFFER); l.ice("CONNECTED"); l.connection("CONNECTED"); assertEquals(Step.Wait(MirrorLink.NOTICE_WAIT_MS), l.ice("FAILED")); assertEquals(Step.End(MirrorLink.LINK_LOST), l.lost()) }
        fresh().let { l -> l.offer(OFFER); l.remote(answer()); l.ice("CONNECTED"); assertEquals(Step.End(MirrorLink.NOT_SECURED), l.connection("FAILED")) }
        fresh().let { l -> l.offer(OFFER); l.remote(answer()); assertEquals(Step.End(MirrorLink.NO_ROUTE), l.connection("FAILED")) }
        fresh().let { l -> l.offer(OFFER); assertEquals(Step.End(MirrorLink.TV_CLOSED), l.connection("CLOSED")) }
        // A phone with no host address at all is told so.
        fresh().let { l -> l.offer(OFFER); l.localCandidate(SRFLX, "0", 0); l.gatheringComplete(); l.remote(answer()); assertEquals(Step.End(MirrorLink.NO_ADDRESS), l.ice("FAILED")) }
        assertEquals(Step.End("The capture stopped."), fresh().failed("The capture stopped."))
    }

    @Test fun theWaitEndsWithWhatWasMissing() {
        assertEquals(Step.End(MirrorLink.PREPARE_FAILED), MirrorLink(send = { true }).timeout())
        MirrorLink(send = { true }).let { l -> l.offer(OFFER); assertEquals(Step.End(MirrorLink.NO_ANSWER), l.timeout()) }
        MirrorLink(send = { true }).let { l -> l.offer(OFFER); l.remote(answer()); assertEquals(Step.End(MirrorLink.NO_ROUTE), l.timeout()) }
        MirrorLink(send = { true }).let { l -> l.offer(OFFER); l.remote(answer()); l.ice("CONNECTED"); assertEquals(Step.End(MirrorLink.NOT_SECURED), l.timeout()) }
    }

    @Test fun theTvsReasonEndsTheLink() {
        link.offer(OFFER)
        assertEquals(listOf(Step.End("The phone's screen never arrived")), link.remote(problem("The phone's screen never arrived")))
        assertTrue("the TV ended the mirror: timeout" in logged)
    }

    @Test fun anOfferWithoutVideoCodecsIsNotSent() {
        assertEquals(Step.End(MirrorLink.NO_CODEC), link.offer("v=0\r\nm=video 0 UDP/TLS/RTP/SAVPF 0\r\na=sendrecv\r\n"))
        assertTrue(sent.isEmpty())
        assertTrue("offer: video codecs none" in logged)
    }

    @Test fun aClosedEventsSocketEndsTheLink() {
        accept = false
        assertEquals(Step.End(MirrorLink.SOCKET_LOST), link.offer(OFFER))
        // The offer went, a waiting candidate did not.
        var left = 1
        MirrorLink(send = { left-- > 0 }).let { l -> l.localCandidate(HOST, "0", 0); assertEquals(Step.End(MirrorLink.SOCKET_LOST), l.offer(OFFER)) }
        // The offer went, the end of candidates did not.
        left = 1
        MirrorLink(send = { left-- > 0 }).let { l -> l.gatheringComplete(); assertEquals(Step.End(MirrorLink.SOCKET_LOST), l.offer(OFFER)) }
        // A candidate after the offer did not.
        left = 1
        MirrorLink(send = { left-- > 0 }).let { l -> l.offer(OFFER); assertEquals(Step.End(MirrorLink.SOCKET_LOST), l.localCandidate(HOST, "0", 0)) }
    }

    @Test fun videoCodecsAreReadFromTheVideoSectionOnly() {
        assertEquals(listOf("VP8", "H264"), MirrorLink.videoCodecs(OFFER))
        assertEquals(emptyList<String>(), MirrorLink.videoCodecs("v=0\r\nm=audio 9 UDP/TLS/RTP/SAVPF 111\r\na=rtpmap:111 opus/48000/2\r\n"))
        assertEquals(listOf("VP9"), MirrorLink.videoCodecs("m=audio 9 x 111\na=rtpmap:111 opus/48000/2\nm=video 9 x 98 99\na=rtpmap:98 VP9/90000\na=rtpmap:99 vp9/90000\na=rtpmap:100 red/90000"))
        assertEquals(emptyList<String>(), MirrorLink.videoCodecs("m=video"))
    }

    private companion object {
        const val OFFER = "v=0\r\nm=video 9 UDP/TLS/RTP/SAVPF 96 97 98 99\r\na=rtpmap:96 VP8/90000\r\na=rtpmap:97 rtx/90000\r\n" +
            "a=rtpmap:98 H264/90000\r\na=rtpmap:99 ulpfec/90000\r\na=sendonly\r\n"
        const val ANSWER = "v=0\r\nm=video 9 UDP/TLS/RTP/SAVPF 96\r\na=rtpmap:96 VP8/90000\r\na=recvonly\r\n"
        const val HOST = "candidate:1 1 udp 2122260223 192.168.1.30 50000 typ host generation 0"
        const val SRFLX = "candidate:2 1 udp 1686052607 203.0.113.9 50000 typ srflx raddr 192.168.1.30 rport 50000"
        const val TV_HOST = "candidate:9 1 udp 2122260223 192.168.1.20 40000 typ host"
    }

    @Test fun aMirrorGoneFromTheTvSaysWhoEndedIt() {
        fun live() = MirrorLink(send = { true }, now = { clock }) { logged += it }.also { it.offer(OFFER); it.remote(answer()); it.ice("CONNECTED"); it.connection("CONNECTED") }
        assertEquals(Step.End(MirrorLink.TV_CLOSED), live().gone(Gone.WHILE_CONNECTED))
        assertTrue("the TV no longer shows the mirror" in logged)
        assertEquals("the phone was away", Step.End(MirrorLink.LINK_LOST), live().gone(Gone.WHILE_AWAY))
        live().let { l -> l.connection("DISCONNECTED"); clock += MirrorLink.NOTICE_WAIT_MS; assertEquals(Step.End(MirrorLink.LINK_LOST), l.gone(Gone.WHILE_CONNECTED)) }
        // A short gap that is over is no reason.
        live().let { l -> l.ice("DISCONNECTED"); l.ice("CONNECTED"); assertEquals(Step.End(MirrorLink.TV_CLOSED), l.gone(Gone.WHILE_CONNECTED)); assertNull(l.gone(Gone.WHILE_CONNECTED)) }
    }

    /** A link that is live, on [clock]. */
    private fun liveNow() = MirrorLink(send = { true }, now = { clock }).also { it.offer(OFFER); it.remote(answer()); it.ice("CONNECTED"); it.connection("CONNECTED") }

    @Test fun theTvClosesTheVideoLinkJustBeforeItSaysSo() {
        // Measured on a phone, in ms from the drop to the TV's notice; then the longest a TV takes to clean up.
        for (ms in listOf(6L, 8, 10, 13, 15, 41, 5_000)) liveNow().let { l ->
            assertNull(l.ice("DISCONNECTED"))
            clock += ms
            assertEquals("$ms ms", Step.End(MirrorLink.TV_CLOSED), l.gone(Gone.WHILE_CONNECTED))
        }
        // A drop right before the phone lost the control connection too is a lost link.
        liveNow().let { l -> l.ice("DISCONNECTED"); assertEquals(Step.End(MirrorLink.LINK_LOST), l.gone(Gone.WHILE_AWAY)) }
    }

    @Test fun aDropCountsFromItsFirstSign() {
        liveNow().let { l ->
            l.ice("DISCONNECTED"); clock += 4_000
            l.connection("DISCONNECTED"); clock += 1_000
            assertEquals("the rest of the wait", Step.Wait(MirrorLink.NOTICE_WAIT_MS - 5_000), l.ice("FAILED"))
            assertNull("one wait", l.connection("FAILED"))
            clock += 500
            assertEquals(Step.End(MirrorLink.TV_CLOSED), l.gone(Gone.WHILE_CONNECTED))
        }
        // As on a phone that lost its Wi-Fi: 10 s after the drop there is nothing to wait for.
        liveNow().let { l -> l.ice("DISCONNECTED"); l.connection("DISCONNECTED"); clock += 9_991; assertEquals(Step.End(MirrorLink.LINK_LOST), l.ice("FAILED")) }
    }

    @Test fun aLinkThatComesBackDuringTheWaitGoesOn() {
        val l = liveNow()
        assertNull("nothing failed", l.lost())
        l.ice("FAILED")
        assertEquals(Step.Resumed, l.ice("CONNECTED"))
        assertNull("said once", l.connection("CONNECTED"))
        assertNull(l.lost())
        assertEquals(Stage.CONNECTED, l.stage)
        assertEquals("a new failure waits anew", Step.Wait(MirrorLink.NOTICE_WAIT_MS), l.connection("FAILED"))
        assertEquals(Step.Resumed, l.connection("CONNECTED"))
    }
}

class MirrorPresenceTest {
    private val before = Fixtures.snapshot("household.json").copy(mirror = null)
    private fun showing(id: String) = before.copy(mirror = MirrorState(id))
    private val presence = MirrorPresence("m-1")

    @Test fun onlyAMirrorTheTvHasShownCanBeGone() {
        assertNull(presence.update(null, true))
        assertNull(presence.update(before, true))
        assertNull("another phone's", presence.update(showing("mirror"), true))
        assertNull(presence.update(before, true))
        assertNull(presence.update(showing("m-1"), true))
        assertNull("another TV's state", presence.update(before.copy(tv = TvInfo("tv-2", "Bedroom TV")), true))
        assertEquals(Gone.WHILE_CONNECTED, presence.update(before, true))
    }

    @Test fun aBreakProvesNothingUntilTheTvIsHeardAgain() {
        presence.update(showing("m-1"), true)
        assertNull("the last state is kept while away", presence.update(showing("m-1"), false))
        assertNull("the TV held it", presence.update(showing("m-1"), true))
        assertEquals(Gone.WHILE_CONNECTED, presence.update(before, true))
    }

    @Test fun aMirrorGoneAfterABreakEndedWhileThePhoneWasAway() {
        presence.update(showing("m-1"), true)
        presence.update(showing("m-1"), false)
        // The new state arrives just before the connection counts as up.
        assertEquals(Gone.WHILE_AWAY, presence.update(before, false))
        assertEquals(Gone.WHILE_AWAY, presence.update(before, true))
    }
}
