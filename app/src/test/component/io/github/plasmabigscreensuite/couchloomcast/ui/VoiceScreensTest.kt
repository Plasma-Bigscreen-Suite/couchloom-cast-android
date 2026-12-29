package io.github.plasmabigscreensuite.couchloomcast.ui

import android.os.SystemClock
import android.provider.Settings
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import io.github.plasmabigscreensuite.couchloomcast.testing.FakeVoice
import io.github.plasmabigscreensuite.couchloomcast.ui.components.MicActions
import io.github.plasmabigscreensuite.couchloomcast.ui.components.MicButton
import io.github.plasmabigscreensuite.couchloomcast.ui.components.MicModel
import io.github.plasmabigscreensuite.couchloomcast.ui.components.MicTile
import io.github.plasmabigscreensuite.couchloomcast.ui.components.TalkButton
import io.github.plasmabigscreensuite.couchloomcast.ui.screens.AssistantSection
import io.github.plasmabigscreensuite.couchloomcast.ui.screens.LevelMeter
import io.github.plasmabigscreensuite.couchloomcast.ui.screens.VoicePanel
import io.github.plasmabigscreensuite.couchloomcast.ui.screens.VoicePanelActions
import io.github.plasmabigscreensuite.couchloomcast.ui.screens.assistantSettings
import io.github.plasmabigscreensuite.couchloomcast.voice.Availability
import io.github.plasmabigscreensuite.couchloomcast.voice.Destination
import io.github.plasmabigscreensuite.couchloomcast.voice.Phase
import io.github.plasmabigscreensuite.couchloomcast.voice.Problem
import io.github.plasmabigscreensuite.couchloomcast.voice.VoiceUi
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The assistant's button, its panel in every state, and its settings. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = TALL)
@OptIn(ExperimentalTestApi::class)
class VoiceScreensTest {
    @get:Rule val rule = createComposeRule()

    private val tv = "Living Room TV"
    private val ready = FakeVoice.ready
    private val calls = mutableListOf<String>()
    private val mic = MicActions({ calls += "down" }, { calls += "up" }, { calls += "abort" }, { calls += "open" })
    private val live = MicModel("Talk to the assistant", "Tap to speak", live = true)
    private val buzzes = mutableListOf<HapticFeedbackType>()
    private val haptics = object : HapticFeedback {
        override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) { buzzes += hapticFeedbackType }
    }

    private fun panel(v: VoiceUi, typing: Boolean = false, draft: String = "", asked: String? = null) = rule.show {
        VoicePanel(v, tv, typing, draft, asked, actions = VoicePanelActions(mic, { calls += "type" }, { calls += "speak" }, { calls += "draft $it" }, { calls += "send" },
            { calls += "optIn" }, { calls += "allow" }, { calls += "settings" }, { calls += "to ${it.wire}" }, { calls += "new" }, { calls += "close" }))
    }
    private fun button(text: String) = rule.onNode(hasText(text) and hasClickAction())
    private fun heading(text: String) = rule.onNode(hasText(text) and isHeading())
    private fun absent(vararg texts: String) = texts.forEach { rule.onNodeWithText(it).assertDoesNotExist() }

    // ---- the button ---------------------------------------------------------------------------------------

    @Test fun pressAndReleaseAreReportedAsTheyHappenWithABuzz() {
        rule.show { CompositionLocalProvider(LocalHapticFeedback provides haptics) { MicButton(live, mic) } }
        val b = rule.onNodeWithContentDescription("Talk to the assistant")
        b.performTouchInput { down(center) }
        assertEquals("at once, before it is a tap or a hold", listOf("down"), calls)
        assertEquals(listOf(HapticFeedbackType.ContextClick), buzzes)
        b.performTouchInput { up() }
        assertEquals(listOf("down", "up"), calls)
    }

    @Test fun slidingTheFingerDoesNotLoseTheHold() {
        rule.show { Column(androidx.compose.ui.Modifier.verticalScroll(rememberScrollState())) { MicButton(live, mic) } }
        rule.onNodeWithContentDescription("Talk to the assistant").performTouchInput { down(center); repeat(5) { moveBy(androidx.compose.ui.geometry.Offset(0f, 60f)) } }
        assertEquals(listOf("down"), calls)
        rule.onNodeWithContentDescription("Talk to the assistant").performTouchInput { up() }
        assertEquals(listOf("down", "up"), calls)
    }

    @Test fun aGestureAndroidTakesAwayIsNoRelease() {
        rule.show { MicButton(live, mic) }
        rule.onNodeWithContentDescription("Talk to the assistant").performTouchInput { down(center); cancel() }
        assertEquals(listOf("down", "abort"), calls)
    }

    @Test fun losingTheButtonWhileHoldingIsNoRelease() {
        var shown by mutableStateOf(true)
        rule.show { if (shown) MicButton(live, mic) }
        rule.onNodeWithContentDescription("Talk to the assistant").performTouchInput { down(center) }
        shown = false
        rule.waitForIdle()
        assertEquals(listOf("down", "abort"), calls)
    }

    @Test fun talkBackAndAKeyMakeATap() {
        rule.show { MicButton(live, mic) }
        val b = rule.onNodeWithContentDescription("Talk to the assistant")
        b.assert(hasRole(Role.Button)).assert(hasState("Tap to speak"))
        b.performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(listOf("down", "up"), calls)
        b.requestFocus()
        listOf(Key.Enter, Key.DirectionCenter, Key.Spacebar, Key.A).forEach { k -> b.performKeyInput { pressKey(k) } }
        assertEquals(8, calls.size)
    }

    @Test fun aButtonThatCannotSpeakOnlyOpensThePanel() {
        rule.show {
            Column {
                MicButton(MicModel("No permission", "Not available", live = false, dimmed = true), mic)
                MicTile(MicModel("Dimmed tile", "Not available", live = false, dimmed = true), mic)
                MicTile(MicModel("Typing tile", "Tap to type", live = false, typing = true), mic)
            }
        }
        listOf("No permission", "Dimmed tile", "Typing tile").forEach { rule.onNodeWithContentDescription(it).performClick() }
        assertEquals(listOf("open", "open", "open"), calls)
    }

    @Test fun aDisabledTalkButtonDoesNothing() {
        rule.show { TalkButton(live.icon, "Speak", mic, enabled = false) }
        val b = rule.onNodeWithContentDescription("Speak").assertIsNotEnabled()
        b.performTouchInput { down(center); up() }
        b.performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(emptyList<String>(), calls)
    }

    @Test fun touchTargetsAreLargeEnough() {
        panel(ready.copy(phase = Phase.Done, response = "Done"))
        listOf("Ask again", "Type instead", "Close").forEach {
            rule.onNodeWithContentDescription(it).assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
        }
    }

    // ---- the panel in every state -------------------------------------------------------------------------

    @Test fun everyReasonIsExplainedInsteadOfAMicrophone() {
        var v by mutableStateOf(ready)
        rule.show { VoicePanel(v, tv, actions = VoicePanelActions(mic, onClose = { calls += "close" })) }
        val reasons = Availability.Reason.entries.map { Availability.Unavailable(it) } + Availability.TvNeedsUpdate + Availability.NotAllowed + Availability.Hidden
        for (a in reasons) {
            v = ready.copy(availability = a)
            rule.waitForIdle()
            val words = io.github.plasmabigscreensuite.couchloomcast.ui.screens.VoiceWords.blocked(v, tv)!!
            heading(words.heading).assertIsDisplayed()
            rule.onNodeWithText(words.note!!).assertIsDisplayed()
            rule.onNodeWithContentDescription("Speak").assertDoesNotExist()
        }
        button("Close").performClick()
        assertEquals(listOf("close"), calls)
    }

    @Test fun firstUseAsksInTheAppAndTypingNeedsNothing() {
        panel(ready.copy(optedIn = false, micGranted = true))
        heading("Use this phone’s microphone?").assertIsDisplayed()
        rule.onNodeWithText("The microphone is on only from your press until you finish", substring = true).assertIsDisplayed()
        button("Use the microphone").performClick()
        button("Type instead").performClick()
        assertEquals(listOf("optIn", "type"), calls)
    }

    @Test fun withoutTypingFirstUseOffersOnlyTheMicrophone() {
        panel(ready.copy(optedIn = false, canType = false))
        absent("Type instead")
    }

    @Test fun aRefusedMicrophoneOffersAndroidsQuestionItsSettingsAndTyping() {
        panel(ready.copy(micGranted = false))
        heading("Microphone not allowed").assertIsDisplayed()
        button("Allow the microphone").performClick()
        button("Open Android settings").performClick()
        button("Type instead").performClick()
        assertEquals(listOf("allow", "settings", "type"), calls)
    }

    @Test fun aMicrophoneWithdrawnDuringATurnAsksAgain() {
        panel(ready.copy(phase = Phase.Failed, canType = false, problem = Problem(Problem.Code.MicPermission)))
        heading("Microphone not allowed").assertIsDisplayed()
        absent("Type instead")
    }

    @Test fun idleOffersSpeakingTypingAndTheDestination() {
        panel(ready)
        heading("Ask the assistant").assertIsDisplayed()
        rule.onNodeWithContentDescription("Speak").assertIsEnabled().performClick()
        rule.onNodeWithContentDescription("Type instead").performClick()
        button("Answer on the TV").assert(hasState("On")).performClick()
        rule.onNodeWithContentDescription("Close").performClick()
        assertEquals(listOf("down", "up", "type", "to silent", "close"), calls)
    }

    @Test fun answersOnThisPhoneOnlyCanGoBackToTheTv() {
        panel(ready.copy(destination = Destination.Silent, canType = false))
        rule.onNodeWithText("Only as text on this phone").assertIsDisplayed()
        button("Answer on the TV").assert(hasState("Off")).performClick()
        assertEquals(listOf("to tv"), calls)
        rule.onNodeWithContentDescription("Type instead").assertDoesNotExist()
    }

    @Test fun aSingleDestinationIsNoChoice() {
        var v by mutableStateOf(ready.copy(destinations = listOf(Destination.Tv)))
        rule.show { VoicePanel(v, tv) }
        absent("Answer on the TV")
        v = ready.copy(destinations = listOf(Destination.Silent))
        rule.waitForIdle()
        absent("Answer on the TV")
    }

    @Test fun listeningShowsTheMicrophoneAndNeverReadsItselfAloud() {
        panel(ready.copy(phase = Phase.Listening))
        rule.onNode(hasText("Listening…") and hasText("Living Room TV  ·  This phone’s microphone") and hasText("Answer on the TV") and isHeading()).assertIsDisplayed()
        rule.onNode(hasText("Listening…") and isLivePolite()).assertDoesNotExist()
        rule.onNodeWithContentDescription("Microphone on").assertIsDisplayed()
        absent("You asked", "Hearing", "Assistant")
        rule.onNodeWithContentDescription("Close").assertDoesNotExist()
        rule.onNodeWithContentDescription("Send what you said").assertIsEnabled().performClick()
        rule.onNodeWithContentDescription("Cancel").performClick()
        assertEquals(listOf("down", "up", "close"), calls)
    }

    @Test fun aLiveTranscriptIsMarkedAsUnfinished() {
        panel(ready.copy(phase = Phase.Listening, hold = true, transcript = "turn off the"))
        rule.onNodeWithText("Let go to send.").assertIsDisplayed()
        rule.onNodeWithText("Hearing").assertIsDisplayed()
        rule.onNodeWithText("turn off the").assertIsDisplayed()
    }

    @Test fun thinkingHasNoMicrophoneAndCanBeCancelled() {
        panel(ready.copy(phase = Phase.Processing, transcript = "turn off the hallway light", transcriptFinal = true, destination = Destination.Silent))
        rule.onNode(hasText("Thinking…") and isLivePolite()).assertIsDisplayed()
        rule.onNodeWithText("Answer on this phone only", substring = true).assertIsDisplayed()
        rule.onNodeWithText("You asked").assertIsDisplayed()
        rule.onNodeWithText("turn off the hallway light").assertIsDisplayed()
        rule.onNodeWithContentDescription("Microphone on").assertDoesNotExist()
        rule.onNodeWithContentDescription("Speak").assertIsNotEnabled()
        rule.onNodeWithContentDescription("Type instead").assertDoesNotExist()
        rule.onNodeWithContentDescription("Cancel").performClick()
        assertEquals(listOf("close"), calls)
    }

    @Test fun theAnswerIsShownAsItArrives() {
        panel(ready.copy(phase = Phase.Responding, transcript = "light off", transcriptFinal = true, response = "Turned off"))
        heading("Answering on Living Room TV…").assertIsDisplayed()
        rule.onNode(hasText("Turned off") and isLivePolite()).assertIsDisplayed()
    }

    @Test fun aFinishedTurnCanBeAskedAgainOrStartedOver() {
        panel(ready.copy(phase = Phase.Done, transcript = "light off", transcriptFinal = true, response = "Turned off the light"))
        heading("Answer").assertIsDisplayed()
        rule.onNodeWithText("Turned off the light").assertIsDisplayed()
        rule.onNodeWithContentDescription("Ask again").performClick()
        button("Start a new conversation").performClick()
        assertEquals(listOf("down", "up", "new"), calls)
    }

    @Test fun aTurnWithoutWordsSaysSo() {
        panel(ready.copy(phase = Phase.Done, response = " "))
        rule.onNodeWithText("The assistant finished without saying anything.").assertIsDisplayed()
        absent("You asked")
    }

    @Test fun aQuestionBackIsOfferedOnlyWhileTheTvWaits() {
        panel(ready.copy(phase = Phase.Done, response = "For how long?", followUpUntil = SystemClock.elapsedRealtime() + 30_000))
        heading("Your answer?").assertIsDisplayed()
        rule.onNodeWithContentDescription("Tap to answer").assertIsDisplayed()
        rule.mainClock.advanceTimeBy(30_100)
        rule.waitForIdle()
        heading("Answer").assertIsDisplayed()
        rule.onNodeWithContentDescription("Tap to answer").assertDoesNotExist()
        rule.onNodeWithContentDescription("Ask again").assertIsDisplayed()
    }

    @Test fun aQuestionBackCanBeAnsweredByTyping() {
        panel(ready.copy(phase = Phase.Done, canSpeak = false, response = "For how long?", followUpUntil = SystemClock.elapsedRealtime() + 30_000))
        button("Type your answer").performClick()
        assertEquals(listOf("type"), calls)
    }

    @Test fun aLostConnectionSaysTheRequestMayHaveBeenDone() {
        panel(ready.copy(phase = Phase.Failed, transcript = "open the garage", transcriptFinal = true, problem = Problem(Problem.Code.ConnectionLost, actionMayHaveRun = true)))
        heading("The connection was lost").assertIsDisplayed()
        rule.onNodeWithText("The request may already have been carried out. Check before you ask again.", substring = true).assertIsDisplayed()
        rule.onNodeWithText("open the garage").assertIsDisplayed()
        rule.onNodeWithContentDescription("Ask again").assertIsEnabled()
    }

    @Test fun aFailureThatClosedTheAssistantOffersNoOtherTry() {
        panel(ready.copy(availability = Availability.NotAllowed, phase = Phase.Failed, problem = Problem(Problem.Code.NotAllowed)))
        heading("Not allowed for this phone").assertIsDisplayed()
        rule.onNodeWithContentDescription("Ask again").assertDoesNotExist()
        button("Close").performClick()
        assertEquals(listOf("close"), calls)
    }

    // ---- typing -------------------------------------------------------------------------------------------

    @Test fun typingWorksWithoutTheMicrophone() {
        panel(ready.copy(optedIn = false, micGranted = false, canSpeak = false), typing = true, draft = "Turn off the light")
        heading("Type to the assistant").assertIsDisplayed()
        button("Send").assertIsEnabled().performClick()
        rule.onNode(hasSetTextAction()).performImeAction()
        absent("Speak instead")
        assertEquals(listOf("send", "send"), calls)
    }

    @Test fun anEmptyOrTooLongRequestIsNotSent() {
        var draft by mutableStateOf("")
        rule.show { VoicePanel(ready, tv, typing = true, draft = draft, actions = VoicePanelActions(onDraft = { draft = it }, onSend = { calls += "send" }, onSpeak = { calls += "speak" })) }
        button("Send").assertIsNotEnabled()
        rule.onNode(hasSetTextAction()).performImeAction()
        assertEquals(emptyList<String>(), calls)
        rule.onNode(hasSetTextAction()).performTextInput("a\nb" + "x".repeat(600))
        assertEquals("nothing is cut off behind anyone's back", "a b" + "x".repeat(600), draft)
        rule.onNodeWithText("603 of 500 characters", useUnmergedTree = true).assertExists()
        button("Send").assertIsNotEnabled()
        // Blanks around it don't count, and an emoji is one character.
        draft = " " + "\uD83D\uDCA1".repeat(500) + " "
        rule.waitForIdle()
        rule.onNodeWithText("500 of 500 characters", useUnmergedTree = true).assertExists()
        button("Send").assertIsEnabled()
        button("Speak instead").performClick()
        assertEquals(listOf("speak"), calls)
    }

    @Test fun aTypedTurnShowsNoMicrophone() {
        var v by mutableStateOf(ready.copy(micGranted = false, phase = Phase.Connecting))
        rule.show { VoicePanel(v, tv, asked = "turn off the light", actions = VoicePanelActions(mic, { calls += "type" }, onClose = { calls += "close" })) }
        heading("Sending…").assertIsDisplayed()
        rule.onNodeWithText("Living Room TV  ·  Typed").assertIsDisplayed()
        rule.onNodeWithText("turn off the light").assertIsDisplayed()
        rule.onNodeWithContentDescription("Microphone on").assertDoesNotExist()
        button("Cancel").performClick()
        v = v.copy(phase = Phase.Done, response = "Done")
        rule.waitForIdle()
        button("Type a request").performClick()
        assertEquals(listOf("close", "type"), calls)
    }

    @Test fun withOnlySpeechAndNoMicrophoneAFinishedTurnCloses() {
        panel(ready.copy(micGranted = false, canType = false, phase = Phase.Done, response = "Done"))
        button("Close").performClick()
        assertEquals(listOf("close"), calls)
    }

    @Test fun pullingThePanelDownClosesIt() {
        panel(ready)
        fun pull(by: Float) = heading("Ask the assistant").performTouchInput { down(center); repeat(4) { moveBy(androidx.compose.ui.geometry.Offset(0f, by)) }; up() }
        pull(8f)
        assertEquals("a nudge is not a swipe", emptyList<String>(), calls)
        pull(40f)
        assertEquals(listOf("close"), calls)
    }

    // ---- the meter ----------------------------------------------------------------------------------------

    @Test fun theMeterDrawsWhatWasMeasured() {
        val level = MutableStateFlow(0f)
        rule.show { LevelMeter(level) }
        rule.waitForIdle()
        val meter = rule.onNodeWithContentDescription("Microphone on")
        val flat = meter.fetchSemanticsNode().layoutInfo.coordinates.size
        level.value = 7f
        rule.waitForIdle()
        assertEquals("the meter keeps its size", flat, meter.fetchSemanticsNode().layoutInfo.coordinates.size)
    }

    @Test fun withoutMotionTheMeterIsALine() {
        Settings.Global.putFloat(ApplicationProvider.getApplicationContext<android.content.Context>().contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        rule.show { LevelMeter(MutableStateFlow(0.5f)) }
        rule.onNodeWithContentDescription("Microphone on").assertIsDisplayed()
    }

    // ---- settings -----------------------------------------------------------------------------------------

    @Test fun theSettingsOfferOnlyWhatWorks() {
        var v by mutableStateOf(ready)
        rule.show { AssistantSection(assistantSettings(v, tv)!!, { calls += "mic $it" }, { calls += "to ${it.wire}" }, { calls += "allow" }) }
        button("Use this phone’s microphone").assert(hasState("On")).performClick()
        button("Answer on the TV").performClick()
        rule.onNodeWithText("a Bluetooth one doesn’t.", substring = true).assertIsDisplayed()
        absent("Microphone not allowed")
        v = ready.copy(micGranted = false, destinations = listOf(Destination.Tv))
        rule.waitForIdle()
        button("Microphone not allowed").performClick()
        absent("Answer on the TV")
        v = ready.copy(optedIn = false, availability = Availability.NotAllowed)
        rule.waitForIdle()
        rule.onNodeWithText("Off: requests can only be typed").assertIsDisplayed()
        rule.onNodeWithText("Not allowed for this phone").assertIsDisplayed()
        rule.onNodeWithText("choose Phones, then this phone", substring = true).assertIsDisplayed()
        assertTrue(calls == listOf("mic false", "to silent", "allow"))
    }
}
