package io.github.plasmabigscreensuite.couchloomcast.ui

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import io.github.plasmabigscreensuite.couchloomcast.testing.FakeVoice
import io.github.plasmabigscreensuite.couchloomcast.ui.screens.VoiceWords
import io.github.plasmabigscreensuite.couchloomcast.voice.Availability
import io.github.plasmabigscreensuite.couchloomcast.voice.Phase
import io.github.plasmabigscreensuite.couchloomcast.voice.Problem
import io.github.plasmabigscreensuite.couchloomcast.voice.VoiceUi
import kotlinx.coroutines.flow.update
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The assistant in the app: from the remote, the dashboard and More through a whole turn. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = TALL)
class AppNavVoiceTest {
    @get:Rule val rule = createComposeRule()
    private val voice = FakeVoice()
    private val host = FakeHost(voice)
    private val h = NavHarness(rule)

    @After fun close() = h.close()

    private fun tv(change: (VoiceUi) -> VoiceUi) { voice.ui.update(change); rule.waitForIdle() }
    private fun described(d: String) = rule.onNodeWithContentDescription(d)
    private fun button(t: String) = rule.onNode(hasText(t) and hasClickAction())
    private fun heading(t: String) = rule.onNode(hasText(t) and isHeading())
    private fun closed() = rule.onNode(SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, "Assistant")).assertDoesNotExist()

    @Test fun aTapOnTheRemoteOpensThePanelAtOnceAndFollowsTheTurn() {
        h.launch(host, "remote")
        described("Talk to the assistant").performClick()
        assertEquals(listOf("press", "release"), voice.calls)
        heading("Connecting…").assertIsDisplayed()
        described("Microphone on").assertIsDisplayed()
        // The remote underneath is covered: nothing of it is offered to TalkBack.
        described("OK").assertDoesNotExist()
        tv { it.copy(phase = Phase.Listening, level = 0.4f) }
        described("Send what you said").performClick()
        assertEquals(listOf("press", "release", "press", "release"), voice.calls)
        tv { it.copy(phase = Phase.Processing, transcript = "turn off the light", transcriptFinal = true) }
        heading("Thinking…").assertIsDisplayed()
        tv { it.copy(phase = Phase.Done, response = "Turned off the light") }
        rule.onNodeWithText("Turned off the light").assertIsDisplayed()
        described("Close").performClick()
        assertEquals("dismiss", voice.calls.last())
        closed()
        described("OK").assertIsDisplayed()
        assertNull("nothing was cancelled, so nothing is said about it", h.ui.notice)
    }

    @Test fun holdingTheTileKeepsTheFingerWhileThePanelOpens() {
        h.launch(host)
        val tile = described("Talk to the assistant")
        tile.performTouchInput { down(center) }
        tv { it.copy(phase = Phase.Listening, hold = true) }
        rule.onNodeWithText("Let go to send.").assertIsDisplayed()
        assertEquals(listOf("press"), voice.calls)
        rule.onNode(androidx.compose.ui.test.isRoot()).performTouchInput { up() }
        assertEquals(listOf("press", "release"), voice.calls)
    }

    @Test fun losingTheButtonCancelsSpeechButNotARequestThatIsOnItsWay() {
        h.launch(host)
        described("Talk to the assistant").performTouchInput { down(center) }
        tv { it.copy(phase = Phase.Listening, hold = true) }
        rule.onNode(androidx.compose.ui.test.isRoot()).performTouchInput { cancel() }
        assertEquals(listOf("press", "cancel"), voice.calls)
        described("Speak").performTouchInput { down(center) }
        tv { it.copy(phase = Phase.Processing) }
        described("Speak").performTouchInput { cancel() }
        assertEquals(listOf("press", "cancel", "press", "release"), voice.calls)
    }

    @Test fun cancellingWhileListeningIsQuiet() {
        h.launch(host, "remote")
        described("Talk to the assistant").performClick()
        tv { it.copy(phase = Phase.Listening) }
        described("Cancel").performClick()
        assertEquals(listOf("press", "release", "cancel", "dismiss"), voice.calls)
        closed()
        rule.onNodeWithText(VoiceWords.CANCELED_LATE).assertDoesNotExist()
    }

    @Test fun cancellingALateRequestSaysItMayStillHappen() {
        h.launch(host, "remote")
        described("Talk to the assistant").performClick()
        tv { it.copy(phase = Phase.Processing) }
        rule.runOnUiThread { (rule as androidx.compose.ui.test.junit4.AndroidComposeTestRule<*, *>).activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
        assertEquals(listOf("press", "release", "cancel", "dismiss"), voice.calls)
        closed()
        rule.onNodeWithText(VoiceWords.CANCELED_LATE).assertIsDisplayed()
        assertEquals("the remote stays open", "remote", h.route)
    }

    @Test fun firstUseAsksInTheAppThenAndroid() {
        tv { it.copy(optedIn = false, micGranted = false) }
        h.launch(host, "remote")
        described("Talk to the assistant").performClick()
        assertEquals("nothing records before the choice", emptyList<String>(), voice.calls)
        button("Use the microphone").performClick()
        assertEquals(listOf("optIn:true"), voice.calls)
        button("Allow the microphone").performClick()
        button("Open Android settings").performClick()
        assertEquals(listOf("allowMicrophone", "openAppSettings"), host.calls.filter { it == "allowMicrophone" || it == "openAppSettings" })
        tv { it.copy(micGranted = true) }
        heading("Ask the assistant").assertIsDisplayed()
        described("Speak").performClick()
        assertEquals(listOf("optIn:true", "press", "release"), voice.calls)
    }

    @Test fun aTypedRequestNeedsNoMicrophoneAndIsKeptWhenItFails() {
        tv { it.copy(optedIn = false, micGranted = false) }
        h.launch(host, "remote")
        described("Talk to the assistant").performClick()
        button("Type instead").performClick()
        button("Speak instead").performClick()
        button("Type instead").performClick()
        rule.onNode(hasSetTextAction()).performTextInput(" Turn off the light ")
        button("Send").performClick()
        assertEquals(listOf("text:Turn off the light"), voice.calls)
        heading("Sending…").assertIsDisplayed()
        rule.onNodeWithText("Turn off the light").assertIsDisplayed()
        tv { it.copy(phase = Phase.Failed, problem = Problem(Problem.Code.Busy)) }
        heading("The assistant is in use").assertIsDisplayed()
        button("Type a request").performClick()
        rule.onNode(hasSetTextAction()).assert(hasText(" Turn off the light "))
        button("Send").performClick()
        tv { it.copy(phase = Phase.Done, response = "Done") }
        button("Start a new conversation").performClick()
        assertEquals(listOf("newConversation", "dismiss"), voice.calls.takeLast(2))
    }

    @Test fun cancellingATypedRequestSaysItMayStillHappen() {
        tv { it.copy(canSpeak = false) }
        h.launch(host)
        described("Type to the assistant").performClick()
        rule.onNode(hasSetTextAction()).performTextInput("Lights off")
        button("Send").performClick()
        button("Cancel").performClick()
        rule.onNodeWithText(VoiceWords.CANCELED_LATE).assertIsDisplayed()
    }

    @Test fun withoutTheOwnersPermissionTheButtonExplains() {
        tv { it.copy(availability = Availability.NotAllowed) }
        h.launch(host, "remote")
        rule.onNode(hasContentDescription("Talk to the assistant") and hasState("Not available: Not allowed for this phone")).performClick()
        rule.onNodeWithText("choose Phones, then this phone. The switches are Use the assistant,", substring = true).assertIsDisplayed()
        assertEquals(emptyList<String>(), voice.calls)
        button("Close").performClick()
        closed()
    }

    @Test fun noAssistantNoButtonAndThePanelGoesWithTheTv() {
        h.launch(host, "remote")
        described("Talk to the assistant").performClick()
        tv { VoiceUi() }
        closed()
        described("Talk to the assistant").assertDoesNotExist()
        described("OK").assertIsDisplayed()
        h.go("home")
        described("Talk to the assistant").assertDoesNotExist()
        rule.onNodeWithText("File").assertIsDisplayed()
        h.go("more")
        rule.onNodeWithText("ASSISTANT").assertDoesNotExist()
    }

    @Test fun moreHoldsTheMicrophoneChoiceAndTheDestination() {
        h.launch(host, "more")
        button("Answer on the TV").performScrollTo().performClick()
        button("Use this phone’s microphone").performScrollTo().performClick()
        assertEquals(listOf("destination:silent", "optIn:false"), voice.calls)
        rule.onNodeWithText("Off: requests can only be typed").assertIsDisplayed()
    }

    @Test @Config(fontScale = 2f)
    fun withLargeTextTheTileHasItsOwnRow() {
        h.launch(host)
        val file = rule.onNodeWithText("File").fetchSemanticsNode().boundsInRoot
        val ask = described("Talk to the assistant").fetchSemanticsNode().boundsInRoot
        org.junit.Assert.assertTrue("$ask is below $file", ask.top >= file.bottom)
    }
}
