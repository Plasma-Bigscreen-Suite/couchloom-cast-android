package io.github.plasmabigscreensuite.couchloomcast.integration

import android.Manifest
import android.content.Intent
import android.os.Looper
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import io.github.plasmabigscreensuite.couchloomcast.CouchloomApplication
import io.github.plasmabigscreensuite.couchloomcast.MainActivity
import io.github.plasmabigscreensuite.couchloomcast.app.Connection
import io.github.plasmabigscreensuite.couchloomcast.core.Fixtures
import io.github.plasmabigscreensuite.couchloomcast.store.TokenSealer
import io.github.plasmabigscreensuite.couchloomcast.testing.FakeMicrophone
import io.github.plasmabigscreensuite.couchloomcast.testing.PlainSealer
import io.github.plasmabigscreensuite.couchloomcast.voice.Availability
import io.github.plasmabigscreensuite.couchloomcast.voice.Phase
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

/** The app as shipped, but tokens are not sealed and the microphone hears what the test says. */
class VoiceApp : CouchloomApplication() {
    val microphone = FakeMicrophone()
    override fun newSealer(): TokenSealer = PlainSealer()
    override fun newMicrophone() = microphone
}

/** The assistant's button and panel in the real Activity, over the real network stack, with a TV that plays its part. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = VoiceApp::class, qualifiers = "w411dp-h923dp-420dpi")
class VoicePanelFlowTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val tv = FakeReceiver()
    private val app: VoiceApp get() = ApplicationProvider.getApplicationContext()
    private val ui get() = app.controller.ui.value
    private lateinit var ac: ActivityController<MainActivity>

    @After fun close() { ac.pause().stop().destroy(); tv.close() }

    private fun eventually(what: String, check: () -> Boolean) {
        val end = System.currentTimeMillis() + 15_000
        while (!check()) {
            if (System.currentTimeMillis() > end) throw AssertionError("Timed out waiting for $what: ${ui.voice} ${ui.connection} ${tv.log}")
            shadowOf(Looper.getMainLooper()).idleFor(20, TimeUnit.MILLISECONDS)
            Thread.sleep(20)
        }
        rule.waitForIdle()
    }

    private fun open(microphone: Boolean, expected: Availability = Availability.Ready) {
        // No pictures: the test rule would go on composing on the IO thread that loads one, beside the test's own thread.
        tv.hideFromPhone()
        tv.trust("tok-1")
        app.store.add(tv.tvId, "Living Room TV", tv.host, tv.port, tv.pin, "d-1", "tok-1")
        if (microphone) { shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO); app.controller.voice.voiceOptIn(true) }
        shadowOf(Looper.getMainLooper()).idle()
        app.controller.selectTv(tv.tvId)
        ac = Robolectric.buildActivity(MainActivity::class.java, Intent(MainActivity.ACTION_OPEN_REMOTE)).setup()
        eventually("the connection") { ui.connection == Connection.Online && ui.voice.availability == expected }
    }

    private fun button(description: String) = rule.onNode(hasContentDescription(description))
    private fun tap(text: String) { rule.onNode(hasText(text) and hasClickAction()).performClick(); rule.waitForIdle() }
    private fun shows(text: String) = rule.onNode(hasText(text)).assertIsDisplayed()
    private fun phase(p: Phase) = eventually("$p") { ui.voice.phase == p }
    private fun turn(): FakeReceiver.Turn { eventually("the TV to be asked") { tv.turns.isNotEmpty() }; return tv.turns.poll()!! }
    private fun FakeReceiver.Turn.message(): JsonObject { eventually("a message") { heard.isNotEmpty() }; return heard.poll() as JsonObject }
    private val JsonObject.type get() = this["type"]!!.jsonPrimitive.content

    @Test fun holdingTheButtonOnTheRemoteAsksTheTv() {
        tv.offerAssist(); open(microphone = true)
        button("Talk to the assistant").performTouchInput { down(center) }
        eventually("the hold") { ui.voice.hold }
        val t = turn()
        assertEquals("hold", t.message()["mode"]!!.jsonPrimitive.content)
        t.say("ready-listening"); phase(Phase.Listening)
        shows("Let go to send.")
        app.microphone.hear(3)
        rule.onNode(isRoot()).performTouchInput { up() }
        eventually("the microphone to close") { !app.microphone.open }
        t.say("state"); phase(Phase.Processing)
        shows("Thinking…")
        t.say("transcript-final"); t.say("result"); t.close(1000); phase(Phase.Done)
        shows("turn off the hallway light")
        shows("Turned off the light")
    }

    @Test fun aLostConnectionAfterTheRequestWarnsAndSendsNothingAgain() {
        tv.offerAssist(); open(microphone = false)
        button("Talk to the assistant").performClick(); rule.waitForIdle()
        tap("Type instead")
        rule.onNode(hasSetTextAction()).performTextInput("open the garage")
        tap("Send")
        val t = turn()
        assertEquals("open the garage", t.message()["text"]!!.jsonPrimitive.content)
        t.say("ready-processing"); phase(Phase.Processing)
        t.close(1000); phase(Phase.Failed)
        rule.onNode(hasText("The request may already have been carried out. Check before you ask again.", substring = true)).assertIsDisplayed()
        shows("open the garage")
        assertEquals("nothing is sent again", 0, tv.turns.size)
        assertEquals(0, app.microphone.opens)
    }

    @Test fun cancellingStopsTheMicrophoneAndTellsTheTv() {
        tv.offerAssist(); open(microphone = true)
        button("Talk to the assistant").performClick()
        val t = turn()
        assertEquals("start", t.message().type)
        t.say("ready-listening"); phase(Phase.Listening)
        button("Cancel").performClick()
        assertFalse("at once", app.microphone.open)
        phase(Phase.Idle)
        assertEquals(Fixtures.voice("cancel.json"), t.message())
        button("OK").assertIsDisplayed()
    }

    @Test fun aPhoneTheOwnerHasNotAllowedSaysWhere() {
        tv.offerAssist(allowed = false); open(microphone = true, Availability.NotAllowed)
        button("Talk to the assistant").performClick(); rule.waitForIdle()
        rule.onNode(hasText("open Couchloom Cast there and choose Phones, then this phone.", substring = true)).assertIsDisplayed()
        assertEquals(0, app.microphone.opens)
        assertEquals(0, tv.turns.size)
    }

    @Test fun anOlderTvIsNeverAskedAndTheButtonSaysWhy() {
        open(microphone = true, Availability.TvNeedsUpdate)
        button("Talk to the assistant").performClick(); rule.waitForIdle()
        shows("Update Couchloom Cast on the TV")
        assertFalse(tv.log.toString(), tv.log.any { "assist" in it })
    }
}
