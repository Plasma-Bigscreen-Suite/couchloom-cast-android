package io.github.plasmabigscreensuite.couchloomcast

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.provider.Settings
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ApplicationProvider
import io.github.plasmabigscreensuite.couchloomcast.core.Fixtures
import io.github.plasmabigscreensuite.couchloomcast.core.WireJson
import io.github.plasmabigscreensuite.couchloomcast.voice.Availability
import io.github.plasmabigscreensuite.couchloomcast.voice.Destination
import io.github.plasmabigscreensuite.couchloomcast.voice.Phase
import io.github.plasmabigscreensuite.couchloomcast.voice.Problem
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.time.Duration

/** The assistant in the real Activity: Android's permission, leaving the app, and every button through to the TV. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = TestApp::class, qualifiers = "w400dp-h2400dp-mdpi")
class MainActivityVoiceTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val app: TestApp get() = ApplicationProvider.getApplicationContext()
    private val voice get() = app.controller.ui.value.voice
    private lateinit var ac: ActivityController<MainActivity>
    private val activity get() = ac.get()

    @Before fun aTvWithTheAssistant() {
        // No pictures: the test rule would go on composing on the IO thread that loads one, beside the test's own thread.
        app.api.snapshot = WireJson.decodeFromJsonElement(Fixtures.hidden(Fixtures.response("snapshot-device-assist.json").jsonObject))
        app.api.onInfo = { WireJson.decodeFromJsonElement(Fixtures.response("info-assist.json")) }
    }

    @After fun close() {
        if (activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) ac.pause()
        if (activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) ac.stop()
        ac.destroy()
    }

    private fun launch() {
        app.pair()
        ac = Robolectric.buildActivity(MainActivity::class.java, Intent(Intent.ACTION_MAIN)).setup()
        settle()
        assertEquals(Availability.Ready, voice.availability)
    }

    private fun settle() { idle(); rule.waitForIdle() }
    private fun press(description: String) { rule.onNodeWithContentDescription(description).performClick(); settle() }
    private fun tap(text: String) { rule.onNode(hasText(text) and hasClickAction()).performClick(); settle() }
    private fun shows(text: String) = rule.onNode(hasText(text)).assertIsDisplayed()

    /** Answers Android's permission question the Activity asked last. */
    private fun answer(granted: Boolean) {
        if (granted) shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val prompt = generateSequence { shadowOf(activity).nextStartedActivityForResult }.last { it.intent.action == "android.content.pm.action.REQUEST_PERMISSIONS" }
        shadowOf(activity).receiveResult(prompt.intent, Activity.RESULT_OK, Intent()
            .putExtra("android.content.pm.extra.REQUEST_PERMISSIONS_NAMES", arrayOf(Manifest.permission.RECORD_AUDIO))
            .putExtra("android.content.pm.extra.REQUEST_PERMISSIONS_RESULTS", intArrayOf(if (granted) PackageManager.PERMISSION_GRANTED else PackageManager.PERMISSION_DENIED)))
        settle()
    }

    private fun setUp() {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        app.controller.voice.voiceOptIn(true)
        launch()
    }

    /** The TV takes the connection and says it is ready. */
    private fun ready(which: String = "ready-listening") { app.api.voice.last().open(); settle(); app.api.voice.last().fixture(which); settle() }

    @Test fun androidIsAskedOnlyAfterTheChoiceInTheApp() {
        launch()
        press("Talk to the assistant")
        shows("Use this phone’s microphone?")
        assertNull("not before the choice", shadowOf(activity).lastRequestedPermission)
        tap("Use the microphone")
        assertEquals(listOf(Manifest.permission.RECORD_AUDIO), shadowOf(activity).lastRequestedPermission.requestedPermissions.toList())
        answer(granted = false)
        shows("Microphone not allowed")
        assertFalse(voice.micGranted)
        tap("Open Android settings")
        assertTrue(generateSequence { shadowOf(activity).nextStartedActivity }.any { it.action == Settings.ACTION_APPLICATION_DETAILS_SETTINGS })
        tap("Allow the microphone")
        answer(granted = true)
        shows("Ask the assistant")
        assertEquals("the microphone never opens without a press", 0, app.microphone.opens)
    }

    @Test fun aPermissionGivenForMirroringIsNoConsentToTheAssistant() {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        launch()
        assertTrue(voice.micGranted)
        press("Talk to the assistant")
        shows("Use this phone’s microphone?")
        assertEquals(0, app.microphone.opens)
        tap("Use the microphone")
        assertNull("Android has already said yes", shadowOf(activity).lastRequestedPermission)
        shows("Ask the assistant")
    }

    @Test fun aSpokenRequestGoesThroughToItsAnswer() {
        setUp()
        press("Talk to the assistant")
        assertTrue("the microphone is on from the press", app.microphone.open)
        ready()
        assertEquals(Phase.Listening, voice.phase)
        press("Send what you said")
        ShadowLooper.idleMainLooper(300, java.util.concurrent.TimeUnit.MILLISECONDS); settle()
        assertFalse(app.microphone.open)
        assertEquals(listOf("start", "audio_end"), app.api.voice.last().types)
        app.api.voice.last().fixture("result"); settle()
        assertEquals(Phase.Done, voice.phase)
        shows("Turned off the light")
        press("Close")
        assertEquals(Phase.Idle, voice.phase)
    }

    @Test fun leavingTheAppTurnsTheMicrophoneOff() {
        setUp()
        press("Talk to the assistant")
        ready()
        ac.pause().stop()
        assertFalse(app.microphone.open)
        assertEquals("cancel", app.api.voice.last().types.last())
        ac.start().resume(); settle()
        assertFalse("coming back does not turn it on again", app.microphone.open)
        assertEquals(1, app.microphone.opens)
    }

    @Test fun turningThePhoneKeepsThePanelAndTheMicrophone() {
        setUp()
        press("Talk to the assistant")
        ready()
        ac.recreate(); settle()
        shows("Listening…")
        assertTrue(app.microphone.open)
        app.api.voice.last().fixture("result"); settle()
        shows("Turned off the light")
    }

    private fun hold() {
        rule.onNodeWithContentDescription("Talk to the assistant").performTouchInput { down(center) }
        ShadowLooper.idleMainLooper(500, java.util.concurrent.TimeUnit.MILLISECONDS); settle()
        assertTrue(voice.hold)
        ready()
        shows("Let go to send.")
    }

    /** The app lays itself out anew without a new Activity, so the button stays under the finger. */
    @Test fun turningThePhoneWhileHoldingGoesOnUntilTheFingerLetsGo() {
        setUp(); hold()
        RuntimeEnvironment.setQualifiers("+land")
        ac.configurationChange(); settle()
        assertEquals("turned", Configuration.ORIENTATION_LANDSCAPE, activity.resources.configuration.orientation)
        assertTrue(app.microphone.open)
        shows("Let go to send.")
        rule.onNode(isRoot()).performTouchInput { up() }
        ShadowLooper.idleMainLooper(300, java.util.concurrent.TimeUnit.MILLISECONDS); settle()
        assertFalse(app.microphone.open)
        assertEquals("one request, sent", listOf("start", "audio_end"), app.api.voice.single().types)
    }

    private fun endedCleanly() {
        assertFalse(app.microphone.open)
        assertEquals("one request, taken back", listOf("start", "cancel"), app.api.voice.single().types)
        assertEquals(Phase.Idle, voice.phase)
        shows("Request stopped")
    }

    @Test fun aHoldThatAndroidTakesAwaySaysThatNothingWasDone() {
        setUp(); hold()
        rule.onNode(isRoot()).performTouchInput { cancel() }
        settle()
        endedCleanly()
        press("Close")
        press("Talk to the assistant")
        rule.onNode(hasText("Request stopped")).assertDoesNotExist()
        assertTrue("a new press works", app.microphone.open)
    }

    /** Another language or text size, or a phone that turns by building the Activity anew. */
    @Test fun aHoldWhoseScreenIsBuiltAnewSaysThatNothingWasDone() {
        setUp(); hold()
        ac.recreate(); settle()
        endedCleanly()
    }

    /** The press that ends a request has sent it; losing the button then must not take it back. */
    @Test fun losingTheButtonWhileEndingATappedRequestStillSendsIt() {
        setUp()
        press("Talk to the assistant")
        ready()
        rule.onNodeWithContentDescription("Send what you said").performTouchInput { down(center); cancel() }
        ShadowLooper.idleMainLooper(300, java.util.concurrent.TimeUnit.MILLISECONDS); settle()
        assertEquals(listOf("start", "audio_end"), app.api.voice.single().types)
        rule.onNode(hasText("Request stopped")).assertDoesNotExist()
    }

    @Test fun aPermissionTakenAwayInSettingsIsSeenOnReturn() {
        setUp()
        ac.pause().stop()
        shadowOf(app).denyPermissions(Manifest.permission.RECORD_AUDIO)
        ac.start().resume(); settle()
        press("Talk to the assistant")
        shows("Microphone not allowed")
        assertEquals(0, app.microphone.opens)
    }

    @Test fun aTypedRequestTheDestinationANewConversationAndCancel() {
        launch()
        press("Talk to the assistant")
        tap("Type instead")
        tap("Answer on the TV")
        assertEquals(Destination.Silent, voice.destination)
        rule.onNode(hasSetTextAction()).performTextInput("Turn off the hallway light")
        tap("Send")
        ready("ready-processing")
        app.api.voice.last().fixture("result-silent"); settle()
        assertEquals(Phase.Done, voice.phase)
        tap("Start a new conversation")
        assertEquals(Phase.Idle, voice.phase)
        shows("Use this phone’s microphone?")
        tap("Type instead")
        rule.onNode(hasSetTextAction()).performTextInput("Thanks")
        app.api.voice.first().drop(1000); settle()
        tap("Send")
        ready("ready-processing")
        assertEquals("true", app.api.voice.last().messages.first()["new_conversation"].toString())
        tap("Cancel")
        assertEquals("cancel", app.api.voice.last().types.last())
        assertEquals(Phase.Idle, voice.phase)
        assertEquals(0, app.microphone.opens)
    }

    @Test fun aRequestTheTvWasBusyForCanBeRepeatedByHandOnly() {
        setUp()
        press("Talk to the assistant")
        ready()
        app.api.voice.last().fixture("error-busy"); settle()
        assertEquals(Problem.Code.Busy, voice.problem!!.code)
        shows("The assistant is in use")
        ShadowLooper.idleMainLooper(Duration.ofMinutes(1).toMillis(), java.util.concurrent.TimeUnit.MILLISECONDS); settle()
        assertEquals("nothing is sent again by itself", 1, app.api.voice.size)
    }
}
