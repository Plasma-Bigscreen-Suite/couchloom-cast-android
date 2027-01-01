package io.github.plasmabigscreensuite.couchloomcast.mirror

import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import android.content.res.Configuration
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import io.github.plasmabigscreensuite.couchloomcast.MainActivity
import io.github.plasmabigscreensuite.couchloomcast.TEST_PIN
import io.github.plasmabigscreensuite.couchloomcast.TestApp
import io.github.plasmabigscreensuite.couchloomcast.app.Connection
import io.github.plasmabigscreensuite.couchloomcast.app.MirrorUi
import io.github.plasmabigscreensuite.couchloomcast.core.EventEnvelope
import io.github.plasmabigscreensuite.couchloomcast.core.MirrorCapabilities
import io.github.plasmabigscreensuite.couchloomcast.core.MirrorCreated
import io.github.plasmabigscreensuite.couchloomcast.core.MirrorLink
import io.github.plasmabigscreensuite.couchloomcast.core.MirrorPlan
import io.github.plasmabigscreensuite.couchloomcast.core.MirrorProfile
import io.github.plasmabigscreensuite.couchloomcast.core.MirrorState
import io.github.plasmabigscreensuite.couchloomcast.core.MirrorStat
import io.github.plasmabigscreensuite.couchloomcast.core.MirrorTvStats
import io.github.plasmabigscreensuite.couchloomcast.core.MirrorTvVideo
import io.github.plasmabigscreensuite.couchloomcast.core.TvCapabilities
import io.github.plasmabigscreensuite.couchloomcast.core.WireJson
import io.github.plasmabigscreensuite.couchloomcast.idle
import io.github.plasmabigscreensuite.couchloomcast.mirror.audio.MirrorAudio
import io.github.plasmabigscreensuite.couchloomcast.mirror.audio.projection
import io.github.plasmabigscreensuite.couchloomcast.net.StreamMessage
import io.github.plasmabigscreensuite.couchloomcast.testing.apiError
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog
import java.time.Duration

/** Shared steps: the consent intent, the service started with it, and what it shows. */
abstract class MirrorServiceBase {
    protected val app: TestApp get() = ApplicationProvider.getApplicationContext()
    protected val ui get() = app.controller.ui.value
    protected val consent = Intent("consent").putExtra("grant", 7)

    protected fun launch(intent: Intent = Intent(app, MirrorService::class.java).putExtra(MirrorService.EXTRA_RESULT, consent)): ServiceController<MirrorService> =
        Robolectric.buildService(MirrorService::class.java, intent).create().startCommand(0, 1).also { idle() }

    protected fun text(n: Notification?) = n?.extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString()

    protected fun answer(id: String, sdp: String = ANSWER) = buildJsonObject {
        put("type", "mirror_signal"); put("mirror_id", id); put("sdp", buildJsonObject { put("type", "answer"); put("sdp", sdp) })
    }

    protected fun tvCandidate(id: String) = buildJsonObject {
        put("type", "mirror_signal"); put("mirror_id", id)
        put("candidate", buildJsonObject { put("candidate", "candidate:9 1 udp 2122260223 192.168.1.20 40000 typ host"); put("sdpMid", "0"); put("sdpMLineIndex", 0) })
    }

    protected fun problem(id: String, message: String) = buildJsonObject {
        put("type", "mirror_signal"); put("mirror_id", id)
        put("problem", buildJsonObject { put("code", "timeout"); put("message", message) })
    }

    /** What the phone sent on the events socket, oldest first. */
    protected fun sent(): List<JsonObject> = app.api.socket.sent.map { WireJson.parseToJsonElement(it).jsonObject }

    protected fun waitFor(seconds: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(seconds))

    companion object {
        const val OFFER = "v=0\r\nm=video 9 UDP/TLS/RTP/SAVPF 96 97\r\na=rtpmap:96 VP8/90000\r\na=rtpmap:97 rtx/90000\r\na=sendonly\r\n"
        const val ANSWER = "v=0\r\nm=video 9 UDP/TLS/RTP/SAVPF 96\r\na=rtpmap:96 VP8/90000\r\na=recvonly\r\n"
        const val HOST = "candidate:1 1 udp 2122260223 192.168.1.30 50000 typ host generation 0"
        const val SRFLX = "candidate:2 1 udp 1686052607 203.0.113.9 50000 typ srflx raddr 192.168.1.30 rport 50000"
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = TestApp::class)
class MirrorServiceTest : MirrorServiceBase() {
    @Test fun consentStartsAForegroundLinkThatGoesLive() {
        app.pair()
        val c = launch()
        val shadow = shadowOf(c.get())
        assertEquals("Connecting to your TV…", text(shadow.lastForegroundNotification))
        assertEquals(MirrorUi.Phase.CONNECTING, ui.mirror.phase)
        assertTrue(app.api.called("mirrorStart"))
        assertEquals(1, app.transport.created)
        assertEquals(7, app.transport.result!!.getIntExtra("grant", 0))
        assertTrue(app.transport.calls.single().startsWith("start "))

        app.transport.listener.offer(OFFER); idle()
        app.api.emit(StreamMessage.MirrorSignal(answer("m-1"))); idle()
        app.transport.listener.iceState("CONNECTED"); idle()
        app.transport.listener.connectionState("CONNECTED"); idle()
        assertEquals(MirrorUi.Phase.LIVE, ui.mirror.phase)
        assertEquals("m-1", ui.mirror.mirrorId)
        val nm = app.getSystemService(NotificationManager::class.java)
        val live = shadowOf(nm).getNotification(42)
        assertEquals("Your screen is visible on the TV", text(live))
        assertEquals("Mirroring to your TV", live.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
        assertEquals("Stop mirroring", live.actions.single().title.toString())
        assertEquals(NotificationManager.IMPORTANCE_LOW, nm.getNotificationChannel("mirror").importance)
        // A repeated state changes nothing.
        app.transport.listener.connectionState("CONNECTED"); idle()

        // Once live, the connect wait does nothing.
        waitFor(26)
        assertEquals(MirrorUi.Phase.LIVE, ui.mirror.phase)
        assertFalse("stop" in app.transport.calls)
        assertFalse(shadow.isStoppedBySelf)
    }

    @Test fun theOfferCandidatesAndAnswerTravelInOrder() {
        app.pair()
        launch()
        // libwebrtc may report candidates before the offer's local description is set: they wait.
        app.transport.listener.candidate(HOST, "0", 0)
        app.transport.listener.candidate(SRFLX, "0", 0)
        idle()
        assertTrue(app.api.socket.sent.isEmpty())
        app.transport.listener.offer(OFFER); idle()
        app.transport.listener.gatheringComplete(); idle()
        val out = sent()
        assertEquals(listOf("sdp", "candidate", "candidate"), out.map { it.keys.last() })
        assertTrue(out.all { it["type"]!!.jsonPrimitive.content == "mirror_signal" && it["mirror_id"]!!.jsonPrimitive.content == "m-1" })
        assertEquals("offer", out[0]["sdp"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals(OFFER, out[0]["sdp"]!!.jsonObject["sdp"]!!.jsonPrimitive.content)
        assertEquals(HOST, out[1]["candidate"]!!.jsonObject["candidate"]!!.jsonPrimitive.content)  // only host candidates leave
        assertEquals(JsonNull, out[2]["candidate"])

        // From the TV: a candidate before the answer waits for it; another mirror's signals are not ours.
        app.api.emit(StreamMessage.MirrorSignal(tvCandidate("m-1")))
        app.api.emit(StreamMessage.MirrorSignal(answer("m-other", "stale")))
        app.api.emit(StreamMessage.MirrorSignal(answer("m-1")))
        app.api.emit(StreamMessage.MirrorSignal(answer("m-1", "again")))
        idle()
        assertEquals(
            listOf("answer $ANSWER", "candidate candidate:9 1 udp 2122260223 192.168.1.20 40000 typ host 0 0"),
            app.transport.calls.drop(1),
        )
    }

    @Test fun theTvsReasonIsShownWhenItEndsTheMirror() {
        app.pair()
        val c = launch()
        app.transport.listener.offer(OFFER); idle()
        app.api.emit(StreamMessage.MirrorSignal(problem("m-1", "The phone and the TV could not reach each other on this network"))); idle()
        assertEquals(MirrorUi(MirrorUi.Phase.FAILED, "The phone and the TV could not reach each other on this network", null), ui.mirror)
        assertEquals("stop", app.transport.calls.last())
        assertTrue(app.api.called("mirrorStop m-1"))
        assertTrue(shadowOf(c.get()).isStoppedBySelf)
        assertTrue(shadowOf(c.get()).isForegroundStopped)
        assertNull(shadowOf(c.get()).lastForegroundNotification)
        // Late events of the ended link change nothing.
        app.transport.listener.connectionState("CONNECTED"); idle()
        assertEquals(MirrorUi.Phase.FAILED, ui.mirror.phase)
    }

    // ---- the TV's state ------------------------------------------------------------------------------------

    /** The TV's state, showing mirror [id] or (null) none. */
    private fun state(id: String?) {
        app.api.snapshot = app.api.snapshot.copy(revision = app.api.snapshot.revision + 1, mirror = id?.let { MirrorState(it, state = "live") })
        app.api.emit(StreamMessage.SnapshotMsg(app.api.snapshot)); idle()
    }

    private fun shownLive() = launch().also {
        app.transport.listener.offer(OFFER); idle()
        app.api.emit(StreamMessage.MirrorSignal(answer("m-1"))); idle()
        app.transport.listener.iceState("CONNECTED"); app.transport.listener.connectionState("CONNECTED"); idle()
    }

    private fun endedWith(message: String) {
        assertEquals(MirrorUi(MirrorUi.Phase.FAILED, message, "m-1"), ui.mirror)
        assertEquals("stop", app.transport.calls.last())
        assertFalse("the TV has no such mirror any more", app.api.called("mirrorStop"))
        assertNull("so nothing is said about stopping it", ui.notice)
    }

    @Test fun aMirrorTheTvNoLongerShowsEndsAtOnce() {
        app.pair()
        val c = shownLive()
        state("m-1")
        assertEquals(MirrorUi.Phase.LIVE, ui.mirror.phase)
        state(null)
        endedWith(MirrorLink.TV_CLOSED)
        assertTrue(shadowOf(c.get()).isStoppedBySelf)
    }

    @Test fun theMirrorEventEndsItToo() {
        app.pair()
        shownLive()
        state("m-1")
        app.api.emit(StreamMessage.Event(EventEnvelope("event", app.api.snapshot.revision + 1, "mirror", JsonNull))); idle()
        endedWith(MirrorLink.TV_CLOSED)
    }

    @Test fun someoneElsesMirrorIsNotOurs() {
        app.pair()
        shownLive()
        state("m-1")
        state("mirror")  // how the TV names another phone's mirror
        endedWith(MirrorLink.TV_CLOSED)
    }

    @Test fun aStateFromBeforeTheMirrorEndsNothing() {
        app.pair()
        launch()
        state(null)
        state("mirror")
        state(null)
        assertEquals(MirrorUi.Phase.CONNECTING, ui.mirror.phase)
        app.transport.listener.connectionState("CONNECTED"); idle()
        // Nor does a TV that never says anything about its mirror.
        state(null)
        waitFor(30)
        assertEquals(MirrorUi.Phase.LIVE, ui.mirror.phase)
    }

    @Test fun aMirrorTheTvKeepsOutlivesTheLostControlConnection() {
        app.pair()
        shownLive()
        state("m-1")
        app.api.drop(); idle()
        assertTrue(ui.connection is Connection.Offline)
        assertEquals(MirrorUi.Phase.LIVE, ui.mirror.phase)
        waitFor(2)
        assertEquals(Connection.Online, ui.connection)
        assertEquals(MirrorUi.Phase.LIVE, ui.mirror.phase)
        // It is followed as before.
        state(null)
        endedWith(MirrorLink.TV_CLOSED)
    }

    @Test fun aMirrorGoneAfterALostControlConnectionWasALostLink() {
        app.pair()
        shownLive()
        state("m-1")
        app.api.snapshot = app.api.snapshot.copy(mirror = null)
        app.api.drop(); idle()
        assertEquals("not known yet", MirrorUi.Phase.LIVE, ui.mirror.phase)
        waitFor(2)
        endedWith(MirrorLink.LINK_LOST)
    }

    @Test fun aMirrorTheTvGaveUpWhileNothingArrivedWasALostLink() {
        app.pair()
        shownLive()
        state("m-1")
        app.transport.listener.iceState("DISCONNECTED"); idle()
        waitFor(7)
        assertEquals("it may recover", MirrorUi.Phase.LIVE, ui.mirror.phase)
        state(null)
        endedWith(MirrorLink.LINK_LOST)
    }

    @Test fun theTvClosesTheVideoLinkBeforeItsStateSaysSo() {
        app.pair()
        shownLive()
        state("m-1")
        // The order and the longest gap measured on a phone.
        app.transport.listener.iceState("DISCONNECTED"); idle()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(41))
        app.api.emit(StreamMessage.Event(EventEnvelope("event", app.api.snapshot.revision + 1, "mirror", JsonNull))); idle()
        endedWith(MirrorLink.TV_CLOSED)
    }

    @Test fun aFailedVideoLinkWaitsForTheTvsNotice() {
        app.pair()
        shownLive()
        state("m-1")
        app.transport.listener.iceState("FAILED"); app.transport.listener.connectionState("FAILED"); idle()
        waitFor(1)
        assertEquals(MirrorUi.Phase.LIVE, ui.mirror.phase)
        state(null)
        endedWith(MirrorLink.TV_CLOSED)
        waitFor(10)
        endedWith(MirrorLink.TV_CLOSED)
    }

    @Test fun aFailedVideoLinkWithoutANoticeIsALostLink() {
        app.pair()
        val c = shownLive()
        state("m-1")
        app.transport.listener.iceState("DISCONNECTED"); idle()
        waitFor(4)
        app.transport.listener.iceState("FAILED"); app.transport.listener.connectionState("FAILED"); idle()
        assertEquals(MirrorUi.Phase.LIVE, ui.mirror.phase)
        waitFor(3)
        assertEquals(MirrorUi.Phase.FAILED, ui.mirror.phase)
        assertEquals(MirrorLink.LINK_LOST, ui.mirror.message)
        assertEquals("stop", app.transport.calls.last())
        assertTrue("the TV may still have it", app.api.called("mirrorStop m-1"))
        assertTrue(shadowOf(c.get()).isStoppedBySelf)
    }

    // ---- a mirror that waits while the TV shows something else ---------------------------------------------

    /** The TV's word on whether mirror [id] waits. */
    private fun waits(on: Boolean?, id: String = "m-1") {
        app.api.snapshot = app.api.snapshot.copy(revision = app.api.snapshot.revision + 1, mirror = MirrorState(id, state = "live", audio = "off", background = on))
        app.api.emit(StreamMessage.SnapshotMsg(app.api.snapshot)); idle()
    }

    private fun shown() = shadowOf(app.getSystemService(NotificationManager::class.java)).getNotification(42)
    private fun title(n: Notification) = n.extras.getCharSequence(Notification.EXTRA_TITLE).toString()
    private val rests get() = app.transport.calls.filter { it.startsWith("rest") }
    private val lock get() = ShadowLog.getLogsForTag("CouchloomMirror").last { it.msg.startsWith("Wi-Fi lock held") }.msg.substringAfter(": ")

    @Test fun aMirrorTheTvDoesNotShowRestsAndSaysSo() {
        app.pair()
        val c = shownLive()
        waits(false)
        assertEquals("shown from the start: nothing to do", emptyList<String>(), rests)
        waits(true)
        assertEquals(listOf("rest true"), rests)
        assertEquals(MirrorUi.Phase.LIVE, ui.mirror.phase)
        assertTrue(ui.mirror.waiting)
        assertEquals("Mirroring is waiting", title(shown()))
        assertEquals("The TV is showing something else", text(shown()))
        assertEquals("Stop mirroring", shown().actions.single().title.toString())
        assertEquals("nothing streams", "none", lock)
        // For as long as it takes, without a look at the link.
        var looks = 0
        app.transport.stats = { looks++; emptyList() }
        app.controller.showMirrorDetails(true)
        waits(true); waitFor(3600)
        assertEquals(listOf("rest true"), rests)
        assertEquals(0, looks)
        assertFalse(app.api.called("mirrorStats"))
        assertTrue(ui.mirror.details.isEmpty())

        waits(false)
        assertEquals(listOf("rest true", "rest false"), rests)
        assertFalse(ui.mirror.waiting)
        assertEquals("Mirroring to your TV", title(shown()))
        assertEquals("Your screen is visible on the TV", text(shown()))
        assertTrue(lock, lock != "none")
        waitFor(2)
        assertEquals(2, looks)
        assertEquals("one consent, one capture", 1, app.transport.created)
        assertFalse(shadowOf(c.get()).isStoppedBySelf)
    }

    @Test fun aReportFromBeforeTheWaitIsDropped() {
        app.pair()
        shownLive()
        app.controller.showMirrorDetails(true)
        app.transport.stats = { waits(true); listOf(MirrorStat("outbound-rtp", "v", mapOf("framesEncoded" to 30L))) }
        waitFor(1)
        assertEquals(listOf("rest true"), rests)
        assertTrue("${ui.mirror.details}", ui.mirror.details.isEmpty())
    }

    @Test fun aMirrorThatWaitsBeforeThePhoneSeesTheLinkUpRestsOnceItDoes() {
        app.pair()
        launch()
        waits(true)
        assertEquals(emptyList<String>(), rests)
        app.transport.listener.connectionState("CONNECTED"); idle()
        assertEquals(listOf("rest true"), rests)
        assertTrue(ui.mirror.waiting)
        assertEquals("Mirroring is waiting", title(shown()))
    }

    @Test fun aTvThatNeverSaysItWaitsChangesNothing() {
        app.pair()
        shownLive()
        waits(null)
        waits(true, id = "m-other")
        assertEquals(emptyList<String>(), rests)
        assertFalse(ui.mirror.waiting)
    }

    @Test fun aWaitingMirrorStopsFromThePhone() {
        app.pair()
        val c = shownLive()
        waits(true)
        c.withIntent(Intent(app, MirrorService::class.java).setAction(MirrorService.ACTION_STOP)).startCommand(0, 2); idle()
        assertEquals("stop", app.transport.calls.last())
        assertTrue(app.api.called("mirrorStop m-1"))
        assertEquals(MirrorUi.Phase.STOPPED, ui.mirror.phase)
        assertFalse(ui.mirror.waiting)
        waits(false)
        assertEquals("nothing comes back after the end", listOf("rest true"), rests)
    }

    @Test fun aWaitingMirrorTheTvEndsIsOver() {
        app.pair()
        shownLive()
        waits(true)
        state(null)
        endedWith(MirrorLink.TV_CLOSED)
    }

    @Test fun aWaitingMirrorWhoseLinkFailsIsOver() {
        app.pair()
        shownLive()
        waits(true)
        app.transport.listener.iceState("FAILED"); idle()
        app.transport.listener.iceState("CONNECTED"); idle()
        assertEquals("back, but still waiting", "none", lock)
        app.transport.listener.connectionState("FAILED"); idle()
        waitFor(7)
        assertEquals(MirrorUi.Phase.FAILED, ui.mirror.phase)
        assertEquals(MirrorLink.LINK_LOST, ui.mirror.message)
        assertFalse(ui.mirror.waiting)
    }

    @Test fun aWaitingMirrorOutlivesTheLostControlConnectionAndHearsWhatItMissed() {
        app.pair()
        shownLive()
        waits(true)
        app.api.snapshot = app.api.snapshot.copy(mirror = MirrorState("m-1", state = "live", background = false))
        app.api.drop(); idle()
        assertTrue(ui.connection is Connection.Offline)
        assertTrue("the last the TV said", ui.mirror.waiting)
        waitFor(2)
        assertEquals(Connection.Online, ui.connection)
        assertEquals(listOf("rest true", "rest false"), rests)
        assertFalse(ui.mirror.waiting)
    }

    @Test fun aPhoneTurnedWhileItsMirrorWaitsComesBackInItsNewShape() {
        RuntimeEnvironment.setQualifiers("w390dp-h844dp-port")
        app.pair()
        val c = shownLive()
        waits(true)
        RuntimeEnvironment.setQualifiers("w844dp-h390dp-land")
        c.get().onConfigurationChanged(Configuration(app.resources.configuration)); idle()
        waits(false)
        val (resized, back) = app.transport.calls.takeLast(2)
        val (w, h) = resized.removePrefix("resize ").split('x').map { it.toInt() }
        assertTrue(resized, w > h)
        assertEquals("rest false", back)
    }

    @Test fun anotherTvsStateSaysNothingAboutThisMirror() {
        app.pair()
        shownLive()
        state("m-1")
        app.api.snapshot = app.api.snapshot.copy(tv = app.api.snapshot.tv.copy(id = "tv-bedroom"), mirror = null)
        app.store.add("tv-bedroom", "Bedroom TV", "192.0.2.11", 8771, TEST_PIN, "d-2", "tok-2"); idle()
        app.controller.selectTv("tv-bedroom"); idle()
        assertEquals("tv-bedroom", ui.snapshot!!.tv.id)
        assertEquals(MirrorUi.Phase.LIVE, ui.mirror.phase)
    }

    @Test fun aLinkThatFailsSaysHowFarItGot() {
        app.pair()
        launch()
        app.transport.listener.offer(OFFER); idle()
        app.api.emit(StreamMessage.MirrorSignal(answer("m-1"))); idle()
        app.transport.listener.iceState("CHECKING"); idle()
        app.transport.listener.connectionState("FAILED"); idle()
        assertEquals(MirrorUi.Phase.FAILED, ui.mirror.phase)
        assertEquals(MirrorLink.NO_ROUTE, ui.mirror.message)
    }

    @Test fun anOfferWithoutVideoNeverLeavesThePhone() {
        app.pair()
        launch()
        app.transport.listener.offer("v=0\r\nm=video 0 UDP/TLS/RTP/SAVPF 0\r\na=sendrecv\r\n"); idle()
        assertTrue(app.api.socket.sent.isEmpty())
        assertEquals(MirrorUi(MirrorUi.Phase.FAILED, MirrorLink.NO_CODEC, null), ui.mirror)
    }

    @Test fun theTransportsOwnFailureIsShown() {
        app.pair()
        launch()
        app.transport.listener.failed("Android didn’t let the app capture the screen."); idle()
        assertEquals("Android didn’t let the app capture the screen.", ui.mirror.message)
        assertEquals("stop", app.transport.calls.last())
    }

    @Test fun aLostEventsSocketEndsTheMirror() {
        app.pair()
        launch()
        app.api.socket.accept = false
        app.transport.listener.offer(OFFER); idle()
        assertEquals(MirrorUi(MirrorUi.Phase.FAILED, MirrorLink.SOCKET_LOST, null), ui.mirror)
    }

    @Test fun aRevokedCaptureIsAPlainStop() {
        app.pair()
        val c = launch()
        app.transport.listener.revoked(); idle()
        assertEquals(MirrorUi.Phase.STOPPED, ui.mirror.phase)
        assertNull(ui.mirror.message)
        assertTrue(shadowOf(c.get()).isStoppedBySelf)
        // Destroying afterwards does not stop twice.
        c.destroy(); idle()
        assertEquals(1, app.api.calls.count { it == "mirrorStop m-1" })
        assertEquals(1, app.transport.calls.count { it == "stop" })
    }

    @Test fun aTvThatNeverAnswersFailsAfterTheWait() {
        app.pair()
        launch()
        app.transport.listener.offer(OFFER); idle()
        waitFor(24)
        assertEquals(MirrorUi.Phase.CONNECTING, ui.mirror.phase)
        waitFor(2)
        assertEquals(MirrorUi.Phase.FAILED, ui.mirror.phase)
        assertEquals(MirrorLink.NO_ANSWER, ui.mirror.message)
        assertTrue("stop" in app.transport.calls)
    }

    @Test fun anAnsweredLinkThatNeverConnectsBlamesTheNetwork() {
        app.pair()
        launch()
        app.transport.listener.offer(OFFER); idle()
        app.api.emit(StreamMessage.MirrorSignal(answer("m-1"))); idle()
        waitFor(26)
        assertEquals(MirrorLink.NO_ROUTE, ui.mirror.message)
    }

    @Test fun theStopActionEndsTheSession() {
        app.pair()
        val c = launch()
        c.withIntent(Intent(app, MirrorService::class.java).setAction(MirrorService.ACTION_STOP)).startCommand(0, 2); idle()
        assertEquals(MirrorUi.Phase.STOPPED, ui.mirror.phase)
        assertTrue(app.api.called("mirrorStop m-1"))
        assertTrue(shadowOf(c.get()).isStoppedBySelf)
        // Steps that arrive after the stop are dropped.
        app.transport.listener.contentSize(2400, 1080); idle()
        app.transport.listener.offer(OFFER); idle()
        assertEquals(1, app.transport.calls.count { it.startsWith("resize") || it == "stop" })
    }

    /** The app is on screen; then it is not, and only a mirror may keep the connection past the grace period. */
    private fun show() = app.controller.acquire("app")
    private fun hide() { app.controller.release("app"); waitFor(16) }
    private fun inUse() = app.controller.updateBlocker(manual = false) != null

    /** [stray] is a service without a session. It must not take the connection from whoever holds it. */
    private fun mirrorOutlivesTheScreenAfter(stray: () -> Unit) {
        app.pair()
        show(); idle()
        stray(); idle()
        assertTrue("the screen still holds the connection", inUse())
        waitFor(16)
        assertEquals(Connection.Online, ui.connection)
        val c = launch()
        app.transport.listener.offer(OFFER); idle()
        app.api.emit(StreamMessage.MirrorSignal(answer("m-1"))); idle()
        app.transport.listener.connectionState("CONNECTED"); idle()
        assertEquals(MirrorUi.Phase.LIVE, ui.mirror.phase)
        hide()
        assertEquals("the mirror holds the connection by itself", Connection.Online, ui.connection)
        assertEquals(MirrorUi.Phase.LIVE, ui.mirror.phase)
        // And lets go of it once, although it is both stopped and destroyed.
        show()
        app.transport.listener.revoked(); idle(); c.destroy(); idle()
        assertTrue(inUse())
        hide()
        assertEquals(Connection.None, ui.connection)
    }

    @Test fun aServiceAndroidRestartsWithoutConsentLeavesTheConnectionAlone() = mirrorOutlivesTheScreenAfter {
        // After a crash the new process gets the service back, with no intent: a consent is used once.
        val c = Robolectric.buildService(MirrorService::class.java).create()
        assertEquals(android.app.Service.START_NOT_STICKY, c.get().onStartCommand(null, 0, 1))
        assertTrue(shadowOf(c.get()).isStoppedBySelf)
        c.destroy()
        assertEquals(0, app.transport.created)
    }

    @Test fun aServiceWithoutASessionDoesNotEndTheOneBeingStarted() {
        val c = Robolectric.buildService(MirrorService::class.java).create()
        c.get().onStartCommand(null, 0, 1)
        app.controller.mirrorPhase(MirrorUi.Phase.AWAITING_CONSENT)
        c.destroy()
        assertEquals(MirrorUi.Phase.AWAITING_CONSENT, ui.mirror.phase)
    }

    @Test fun aStopWithoutASessionLeavesTheConnectionAlone() = mirrorOutlivesTheScreenAfter {
        val c = launch(Intent(app, MirrorService::class.java).setAction(MirrorService.ACTION_STOP))
        assertTrue(shadowOf(c.get()).isStoppedBySelf)
        c.destroy()
        assertEquals(MirrorUi.Phase.STOPPED, ui.mirror.phase)
    }

    @Test fun aStartThatReachesAnEndedServiceHoldsNothingOnceItIsDestroyed() {
        app.pair()
        val c = launch()
        app.transport.listener.revoked(); idle()
        // Android had this start on its way when the service stopped itself.
        c.startCommand(0, 2); idle()
        assertEquals("no second capture", 1, app.transport.created)
        c.destroy(); waitFor(16)
        assertEquals(MirrorUi.Phase.STOPPED, ui.mirror.phase)
        assertFalse(inUse())
        assertEquals(Connection.None, ui.connection)
    }

    @Test fun destroyingALiveSessionStopsIt() {
        app.pair()
        val c = launch()
        app.transport.listener.connectionState("CONNECTED"); idle()
        c.destroy(); idle()
        assertEquals(MirrorUi.Phase.STOPPED, ui.mirror.phase)
        assertEquals("stop", app.transport.calls.last())
        assertTrue(app.api.called("mirrorStop m-1"))
    }

    @Test fun withoutAConsentResultNothingStarts() {
        app.pair()
        val c = launch(Intent(app, MirrorService::class.java))
        assertTrue(shadowOf(c.get()).isStoppedBySelf)
        assertNull(shadowOf(c.get()).lastForegroundNotification)
        assertEquals(MirrorUi.Phase.IDLE, ui.mirror.phase)
        assertEquals(0, app.transport.created)
    }

    @Test fun aTvThatRefusesToMirrorFailsWithoutCapture() {
        // Not connected: the controller has no TV to ask.
        val c = launch()
        assertEquals(MirrorUi.Phase.FAILED, ui.mirror.phase)
        assertEquals("The TV couldn’t start mirroring. Nothing was captured.", ui.mirror.message)
        assertEquals(0, app.transport.created)
        assertTrue(shadowOf(c.get()).isStoppedBySelf)
        assertFalse(app.api.called("mirrorStop"))
    }

    @Test fun aRefusedRequestSaysWhy() {
        app.pair()
        for ((code, text) in listOf(
            "forbidden" to "The TV declined the request. Nothing was captured.",
            "expired" to "Nobody answered on the TV in time. Try again.",
            "unavailable" to "The TV couldn’t start mirroring. Nothing was captured.",
        )) {
            app.api.onMirrorStart = { throw apiError(code) }
            val c = launch()
            assertEquals(code, MirrorUi(MirrorUi.Phase.FAILED, text, null), ui.mirror)
            assertTrue(shadowOf(c.get()).isStoppedBySelf)
        }
        assertEquals(0, app.transport.created)
        assertFalse(app.api.called("mirrorStop"))
    }

    private fun logged() = ShadowLog.getLogsForTag("CouchloomMirror").map { it.msg }

    @Test fun aStartWithoutATvToAskIsLogged() {
        launch()
        assertTrue(logged().toString(), "mirror request: no TV to ask" in logged())
    }

    /** The service ended while the TV was still deciding: that is no failure of the request. */
    @Test fun aRequestGivenUpIsNoFailure() {
        app.pair()
        app.api.onMirrorStart = { throw CancellationException("the service ended") }
        launch()
        assertFalse(ui.mirror.phase == MirrorUi.Phase.FAILED)
        assertFalse(app.api.called("mirrorStop"))
    }

    @Test fun rotationResizesTheCaptureBeforeAndroid14() {
        app.pair()
        val c = launch()
        RuntimeEnvironment.setQualifiers("w1600dp-h800dp-mdpi")
        c.get().onConfigurationChanged(Configuration(app.resources.configuration))
        assertEquals("resize 1280x640", app.transport.calls.last())
        // The same size again: nothing to do.
        c.get().onConfigurationChanged(Configuration(app.resources.configuration))
        assertEquals(1, app.transport.calls.count { it.startsWith("resize") })
    }

    @Test fun rotationBeforeTheLinkStartsIsIgnored() {
        val c = Robolectric.buildService(MirrorService::class.java).create()
        c.get().onConfigurationChanged(Configuration(app.resources.configuration))
        assertTrue(app.transport.calls.isEmpty())
        assertNull(c.get().onBind(Intent()))
    }

    @Test fun startAndStopSendTheRightIntents() {
        MirrorService.start(app, consent)
        val started = shadowOf(app).nextStartedService
        assertEquals(MirrorService::class.java.name, started.component!!.className)
        assertEquals(7, (started.getParcelableExtra(MirrorService.EXTRA_RESULT, Intent::class.java))!!.getIntExtra("grant", 0))
        MirrorService.stop(app)
        assertEquals(MirrorService.ACTION_STOP, shadowOf(app).nextStartedService.action)
    }

    @Test fun theNotificationOpensTheMirrorScreen() {
        app.pair()
        val c = launch()
        val n = shadowOf(c.get()).lastForegroundNotification!!
        val open = shadowOf(n.contentIntent).savedIntent
        assertEquals(MainActivity.ACTION_OPEN_MIRROR, open.action)
        val stop = shadowOf(n.actions.single().actionIntent).savedIntent
        assertEquals(MirrorService.ACTION_STOP, stop.action)
    }

    // ---- quality, rate and details -----------------------------------------------------------------------

    /** What libwebrtc reports [seconds] into a session whose TV reports [loss]. */
    private fun report(seconds: Int, loss: Double = 0.0) = listOf(
        MirrorStat("outbound-rtp", "O", mapOf("kind" to "video", "framesEncoded" to 30L * seconds, "bytesSent" to 250_000L * seconds)),
        MirrorStat("remote-inbound-rtp", "R", mapOf("kind" to "video", "fractionLost" to loss, "roundTripTime" to 0.01, "roundTripTimeMeasurements" to seconds.toLong())),
    )

    private fun capable(vararg codecs: String) {
        val info = app.api.onInfo()
        app.api.onInfo = { info.copy(capabilities = TvCapabilities(MirrorCapabilities(videoCodecs = codecs.toList(), stats = true))) }
    }

    private fun live(): ServiceController<MirrorService> {
        app.pair()
        return launch().also { app.transport.listener.connectionState("CONNECTED"); idle() }
    }

    @Test fun theChosenQualityReachesTheTvAndTheTransport() {
        capable("H264", "VP8")
        app.hardware = setOf("H264")
        app.controller.setMirrorProfile(MirrorProfile.HIGH)
        live()
        assertTrue(app.api.calls.toString(), app.api.called("mirrorStart high false"))
        assertEquals(MirrorPlan.of(MirrorProfile.HIGH, app.encoders, MirrorCapabilities(videoCodecs = listOf("H264", "VP8"))), app.transport.plan)
        assertEquals("High quality: up to 1080p, 60 frames a second", ui.mirror.quality)
    }

    @Test fun aLossyLinkLowersTheFloorAndThePicture() {
        live()
        var seconds = 0
        app.transport.stats = { report(++seconds) }
        waitFor(5)
        assertEquals("a healthy link is left alone", 1, app.transport.calls.size)
        app.transport.stats = { report(++seconds, loss = 0.5) }
        waitFor(1)
        val floor = app.transport.plan.floorKbps
        assertEquals("floor ${floor / 2}", app.transport.calls[1])
        waitFor(8)
        assertEquals("floor 200", app.transport.calls.last { it.startsWith("floor") })
        val start = app.transport.calls.first().removePrefix("start ").split('x').map { it.toInt() }
        val now = app.transport.calls.last { it.startsWith("resize") }.removePrefix("resize ").split('x').map { it.toInt() }
        assertEquals("half the size, same shape", start.map { it / 2 / 2 * 2 }, now)
        // Nothing is asked of a transport that is gone.
        val c = app.transport.stats
        app.transport.listener.revoked(); idle()
        val calls = app.transport.calls.size
        app.transport.stats = c
        waitFor(3)
        assertEquals(calls, app.transport.calls.size)
    }

    @Test fun theLogHasTheNumbersOfEachSecondOnlyWhenAskedFor() {
        fun lines() = org.robolectric.shadows.ShadowLog.getLogsForTag("CouchloomMirror").filter { it.msg.startsWith("second ") }.map { it.msg }
        live()
        var seconds = 0
        app.transport.stats = { report(++seconds) }
        waitFor(2)
        assertEquals(emptyList<String>(), lines())
        org.robolectric.shadows.ShadowLog.setLoggable("CouchloomMirror", android.util.Log.DEBUG)
        waitFor(2)
        assertEquals(2, lines().size)
        assertTrue(lines().last(), " encoded=30 sent_kbps=2000 " in lines().last())
    }

    @Test fun aReportThatArrivesAfterTheStopIsDropped() {
        live()
        app.transport.stats = { app.transport.listener.revoked(); report(1, loss = 0.9) }
        waitFor(1)
        assertEquals("stop", app.transport.calls.last())
        assertEquals(MirrorUi.Phase.STOPPED, ui.mirror.phase)
    }

    @Test fun detailsAreGatheredOnlyWhileTheyAreLookedAt() {
        app.api.onMirrorStats = { MirrorTvStats(video = MirrorTvVideo(presentedFps = 29.7)) }
        live()
        var seconds = 0
        app.transport.stats = { report(++seconds) }
        waitFor(3)
        assertFalse(app.api.called("mirrorStats"))
        assertTrue(ui.mirror.details.isEmpty())
        app.controller.showMirrorDetails(true)
        waitFor(3)
        assertTrue(app.api.called("mirrorStats m-1"))
        val rows = ui.mirror.details.flatMap { it.rows }.associate { it.label to it.value }
        assertEquals("Connected", rows["Connection"])
        assertEquals("30 frames a second", rows["Encoded"])
        assertEquals("2.0 Mbit/s", rows["Bitrate"])
        assertEquals("30 frames a second", rows["Shown"])
        app.controller.showMirrorDetails(false)
        val asked = app.api.calls.size
        waitFor(3)
        assertEquals(asked, app.api.calls.size)
        assertTrue(ui.mirror.details.isEmpty())
    }
}

/** The phone's sound in a mirror session: it starts, follows the switch and always ends with the session. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = TestApp::class)
class MirrorServiceAudioTest : MirrorServiceBase() {
    private val sound = "m=audio 9 UDP/TLS/RTP/SAVPF 111\r\na=rtpmap:111 opus/48000/2\r\na=fmtp:111 minptime=10;useinbandfec=1\r\n"

    /** A session with sound, captured as the transport does once the projection exists. */
    private fun sharing(starts: Boolean = true): ServiceController<MirrorService> {
        agree()
        app.sound.starts = starts
        return launch().also { assertEquals(starts, app.transport.audio.start(projection())); idle() }
    }

    private fun agree() {
        val info = app.api.onInfo()
        app.api.onInfo = { info.copy(capabilities = TvCapabilities(MirrorCapabilities(audio = true))) }
        app.api.onMirrorStart = { MirrorCreated("m-1", audio = true) }
        app.pair()
        want(true)
    }

    private fun want(on: Boolean) { app.controller.setSetting("mirror_audio", on); idle() }

    /** Nothing is captured any more and the switch shows no session. */
    private fun assertSilent() {
        assertEquals("stop", app.sound.calls.last())
        assertNull(ui.mirrorAudio.included)
        assertNull(ui.mirrorAudio.note)
    }

    @Test fun theSoundTravelsWithThePicture() {
        sharing()
        assertTrue(app.api.called("mirrorStart auto true"))
        assertTrue(app.transport.plan.audio)
        assertEquals(true, ui.mirrorAudio.included)
        app.transport.listener.offer(OFFER + sound + "a=sendonly\r\n"); idle()
        val offer = sent().single()["sdp"]!!.jsonObject["sdp"]!!.jsonPrimitive.content
        assertTrue(offer, "a=fmtp:111 minptime=10;useinbandfec=1;stereo=1;sprop-stereo=1\r\n" in offer)
        app.api.emit(StreamMessage.MirrorSignal(answer("m-1", ANSWER + sound + "a=recvonly\r\n"))); idle()
        assertTrue(app.transport.calls.last(), "useinbandfec=1;stereo=1;maxaveragebitrate=160000;usedtx=0\r\n" in app.transport.calls.last())
        app.transport.listener.connectionState("CONNECTED"); idle()
        want(false); want(true)
        assertEquals(listOf("start", "enabled true", "enabled false", "enabled true"), app.sound.calls)
        assertEquals("the switch needs no new offer", 1, sent().size)
    }

    @Test fun aTvThatLeavesTheSoundOutStillGetsThePicture() {
        sharing()
        app.transport.listener.offer(OFFER + sound + "a=sendonly\r\n"); idle()
        val declined = ANSWER + sound.replace("audio 9", "audio 0") + "a=inactive\r\n"
        app.api.emit(StreamMessage.MirrorSignal(answer("m-1", declined))); idle()
        assertEquals("answer $declined", app.transport.calls.last())
        assertEquals("stop", app.sound.calls.last())
        assertEquals(MirrorAudio.TV_CANNOT, ui.mirrorAudio.note)
        assertEquals(MirrorUi.Phase.CONNECTING, ui.mirror.phase)
    }

    @Test fun aCaptureAndroidRefusesOffersThePictureOnly() {
        sharing(starts = false)
        app.transport.listener.offer(OFFER); idle()
        assertEquals(OFFER, sent().single()["sdp"]!!.jsonObject["sdp"]!!.jsonPrimitive.content)
        assertEquals(MirrorAudio.REFUSED, ui.mirrorAudio.note)
    }

    @Test fun aCaptureThatBreaksLeavesThePictureOn() {
        sharing()
        app.transport.listener.connectionState("CONNECTED"); idle()
        app.soundFailed(); idle()
        assertEquals("stop", app.sound.calls.last())
        assertEquals(MirrorAudio.STOPPED, ui.mirrorAudio.note)
        assertEquals(MirrorUi.Phase.LIVE, ui.mirror.phase)
        assertFalse("stop" in app.transport.calls)
    }

    @Test fun aRevokedCaptureEndsTheSound() {
        sharing()
        app.transport.listener.revoked(); idle()
        assertSilent()
        // Late news from libwebrtc's threads changes nothing.
        app.soundFailed(); idle()
        assertSilent()
    }

    @Test fun theDeathOfTheServiceEndsTheSound() { sharing().destroy(); idle(); assertSilent() }

    @Test fun aFailedLinkEndsTheSound() {
        sharing()
        app.transport.listener.connectionState("FAILED"); idle()
        assertEquals(MirrorUi.Phase.FAILED, ui.mirror.phase)
        assertSilent()
    }

    @Test fun stoppingWhileTheTvAnswersCapturesNothing() {
        agree()
        val c = Robolectric.buildService(MirrorService::class.java, Intent(app, MirrorService::class.java).putExtra(MirrorService.EXTRA_RESULT, consent)).create()
        app.api.onMirrorStart = {
            c.get().onStartCommand(Intent(app, MirrorService::class.java).setAction(MirrorService.ACTION_STOP), 0, 2)
            MirrorCreated("m-1", audio = true)
        }
        c.startCommand(0, 1); idle()
        assertEquals(0, app.transport.created)
        assertEquals(MirrorUi.Phase.STOPPED, ui.mirror.phase)
        assertTrue("the TV does not wait for it", app.api.called("mirrorStop m-1"))
        assertFalse("start" in app.sound.calls)
        assertSilent()
    }

    @Test fun aTvThatRefusesToMirrorLeavesNoAudioState() {
        agree()
        app.api.onMirrorStart = { throw apiError("unavailable", 503) }
        launch()
        assertEquals(0, app.transport.created)
        assertEquals(MirrorUi.Phase.FAILED, ui.mirror.phase)
        assertSilent()
    }
}

/** Android 14+: the capture follows the captured content's size; display changes are not used. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = TestApp::class, qualifiers = "w360dp-h800dp-xxhdpi")
class MirrorServiceUTest : MirrorServiceBase() {
    @Test fun theCaptureFollowsTheContentSize() {
        app.pair()
        val c = launch()
        assertEquals("start 576x1280", app.transport.calls.single())
        // Capture started: the content is the portrait screen, as captured already.
        app.transport.listener.contentSize(1080, 2400); idle()
        assertEquals(1, app.transport.calls.size)
        waitFor(1)
        // The phone turns: landscape at once, then back.
        app.transport.listener.contentSize(2400, 1080); idle()
        assertEquals("resize 1280x576", app.transport.calls.last())
        waitFor(1)
        app.transport.listener.contentSize(1080, 2400); idle()
        assertEquals(listOf("resize 1280x576", "resize 576x1280"), app.transport.calls.drop(1))
        // A display configuration change is left to the content callback.
        RuntimeEnvironment.setQualifiers("w800dp-h360dp-xxhdpi")
        c.get().onConfigurationChanged(Configuration(app.resources.configuration))
        waitFor(1)
        assertEquals(3, app.transport.calls.size)
    }

    @Test fun aPhoneTurnedBackAndForthCostsTwoSizesAtMost() {
        app.pair()
        launch()
        // Four turns within a moment, ending in landscape: the first counts at once, then only the last.
        listOf(2400 to 1080, 1080 to 2400, 2400 to 1080, 1080 to 2400).forEach { (w, h) -> app.transport.listener.contentSize(w, h); idle() }
        assertEquals(listOf("resize 1280x576"), app.transport.calls.drop(1))
        waitFor(1)
        assertEquals(listOf("resize 1280x576", "resize 576x1280"), app.transport.calls.drop(1))
        // Back where it was within the moment: nothing more to do.
        listOf(2400 to 1080, 1080 to 2400, 2400 to 1080).forEach { (w, h) -> app.transport.listener.contentSize(w, h); idle() }
        waitFor(1)
        assertEquals(3, app.transport.calls.drop(1).size)
    }

    @Test fun aResizedSharedAppOrSplitKeepsItsShape() {
        app.pair()
        launch()
        app.transport.listener.contentSize(1080, 1180); idle()
        assertEquals("resize 720x786", app.transport.calls.last())
    }
}

/** A mirror started with the phone already in landscape. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = TestApp::class, qualifiers = "w800dp-h360dp-land-xxhdpi")
class MirrorServiceLandscapeTest : MirrorServiceBase() {
    @Test fun startsInLandscape() {
        app.pair()
        launch()
        assertEquals("start 1280x576", app.transport.calls.single())
    }
}

/** Android 10 has no window metrics; the real display size is used. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], application = TestApp::class, qualifiers = "w360dp-h640dp-xhdpi")
class MirrorServiceQTest : MirrorServiceBase() {
    @Test fun capturesAtTheRealDisplaySize() {
        app.pair()
        launch()
        assertEquals("start 720x1280", app.transport.calls.single())
        app.transport.listener.connectionState("CONNECTED"); idle()
        assertEquals(MirrorUi.Phase.LIVE, ui.mirror.phase)
    }
}
