package io.github.plasmabigscreensuite.couchloomcast.mirror

import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import android.content.res.Configuration
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import io.github.plasmabigscreensuite.couchloomcast.MainActivity
import io.github.plasmabigscreensuite.couchloomcast.TestApp
import io.github.plasmabigscreensuite.couchloomcast.app.MirrorUi
import io.github.plasmabigscreensuite.couchloomcast.core.WireJson
import io.github.plasmabigscreensuite.couchloomcast.idle
import io.github.plasmabigscreensuite.couchloomcast.net.StreamMessage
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
import java.time.Duration

/** Shared steps: the consent intent, the service started with it, and what it shows. */
abstract class MirrorServiceBase {
    protected val app: TestApp get() = ApplicationProvider.getApplicationContext()
    protected val ui get() = app.controller.ui.value
    protected val consent = Intent("consent").putExtra("grant", 7)

    protected fun launch(intent: Intent = Intent(app, MirrorService::class.java).putExtra(MirrorService.EXTRA_RESULT, consent)): ServiceController<MirrorService> =
        Robolectric.buildService(MirrorService::class.java, intent).create().startCommand(0, 1).also { idle() }

    protected fun text(n: Notification?) = n?.extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString()

    protected fun signal(id: String, body: String) = buildJsonObject { put("type", "mirror_signal"); put("mirror_id", id); put("sdp", body) }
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

        app.transport.onEvent(MirrorTransport.Event.Connected); idle()
        assertEquals(MirrorUi.Phase.LIVE, ui.mirror.phase)
        assertEquals("m-1", ui.mirror.mirrorId)
        val nm = app.getSystemService(NotificationManager::class.java)
        val live = shadowOf(nm).getNotification(42)
        assertEquals("Your screen is visible on the TV", text(live))
        assertEquals("Mirroring to your TV", live.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
        assertEquals("Stop mirroring", live.actions.single().title.toString())
        assertEquals(NotificationManager.IMPORTANCE_LOW, nm.getNotificationChannel("mirror").importance)

        // Once live, the connect timeout does nothing.
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(21))
        assertEquals(MirrorUi.Phase.LIVE, ui.mirror.phase)
        assertFalse("stop" in app.transport.calls)
        assertFalse(shadow.isStoppedBySelf)
    }

    @Test fun signalsForThisMirrorReachTheTransportAndAnswersGoOverTheSocket() {
        app.pair()
        launch()
        app.api.emit(StreamMessage.MirrorSignal(signal("m-1", "answer")))
        app.api.emit(StreamMessage.MirrorSignal(signal("m-other", "stale")))
        idle()
        assertEquals(listOf("answer"), app.transport.signals.map { it["sdp"]!!.jsonPrimitive.content })

        assertTrue(app.transport.send(buildJsonObject { put("sdp", "offer") }))
        val sent = WireJson.parseToJsonElement(app.api.socket.sent.last()).jsonObject
        assertEquals("mirror_signal", sent["type"]!!.jsonPrimitive.content)
        assertEquals("m-1", sent["mirror_id"]!!.jsonPrimitive.content)
        assertEquals("offer", sent["sdp"]!!.jsonPrimitive.content)
    }

    @Test fun aFailedLinkStopsEverything() {
        app.pair()
        val c = launch()
        app.transport.onEvent(MirrorTransport.Event.Failed("The link to the TV failed.")); idle()
        assertEquals(MirrorUi(MirrorUi.Phase.FAILED, "The link to the TV failed.", null), ui.mirror)
        assertEquals("stop", app.transport.calls.last())
        assertTrue(app.api.called("mirrorStop m-1"))
        assertTrue(shadowOf(c.get()).isStoppedBySelf)
        assertTrue(shadowOf(c.get()).isForegroundStopped)
        assertNull(shadowOf(c.get()).lastForegroundNotification)
    }

    @Test fun aRevokedCaptureIsAPlainStop() {
        app.pair()
        val c = launch()
        app.transport.onEvent(MirrorTransport.Event.Revoked); idle()
        assertEquals(MirrorUi.Phase.STOPPED, ui.mirror.phase)
        assertNull(ui.mirror.message)
        assertTrue(shadowOf(c.get()).isStoppedBySelf)
        // Destroying afterwards does not stop twice.
        c.destroy(); idle()
        assertEquals(1, app.api.calls.count { it == "mirrorStop m-1" })
        assertEquals(1, app.transport.calls.count { it == "stop" })
    }

    @Test fun aLinkThatNeverConnectsFailsAfterTwentySeconds() {
        app.pair()
        launch()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(19))
        assertEquals(MirrorUi.Phase.CONNECTING, ui.mirror.phase)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2))
        assertEquals(MirrorUi.Phase.FAILED, ui.mirror.phase)
        assertEquals("The TV didn’t answer. Mirroring stopped.", ui.mirror.message)
        assertTrue("stop" in app.transport.calls)
    }

    @Test fun theStopActionEndsTheSession() {
        app.pair()
        val c = launch()
        c.withIntent(Intent(app, MirrorService::class.java).setAction(MirrorService.ACTION_STOP)).startCommand(0, 2); idle()
        assertEquals(MirrorUi.Phase.STOPPED, ui.mirror.phase)
        assertTrue(app.api.called("mirrorStop m-1"))
        assertTrue(shadowOf(c.get()).isStoppedBySelf)
    }

    @Test fun destroyingALiveSessionStopsIt() {
        app.pair()
        val c = launch()
        app.transport.onEvent(MirrorTransport.Event.Connected); idle()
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

    @Test fun rotationResizesTheCapture() {
        app.pair()
        val c = launch()
        RuntimeEnvironment.setQualifiers("w1600dp-h800dp-mdpi")
        c.get().onConfigurationChanged(Configuration(app.resources.configuration))
        assertEquals("resize 1280x640", app.transport.calls.last())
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

    @Test fun sizingKeepsTheAspectWithEvenEdges() {
        assertEquals(576 to 1280, MirrorSizing.scale(1080, 2400))
        assertEquals(1280 to 576, MirrorSizing.scale(2400, 1080))
        assertEquals(720 to 1280, MirrorSizing.scale(0, 0))
        assertEquals(320 to 470, MirrorSizing.scale(321, 471))
        assertEquals(2 to 1280, MirrorSizing.scale(1, 4000))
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
        app.transport.onEvent(MirrorTransport.Event.Connected); idle()
        assertEquals(MirrorUi.Phase.LIVE, ui.mirror.phase)
    }
}
