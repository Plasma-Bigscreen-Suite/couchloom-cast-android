package io.github.plasmabigscreensuite.couchloomcast.ui

import io.github.plasmabigscreensuite.couchloomcast.testing.FakeVoice
import io.github.plasmabigscreensuite.couchloomcast.ui.screens.VoiceWords
import io.github.plasmabigscreensuite.couchloomcast.ui.screens.assistantSettings
import io.github.plasmabigscreensuite.couchloomcast.voice.Availability
import io.github.plasmabigscreensuite.couchloomcast.voice.Destination
import io.github.plasmabigscreensuite.couchloomcast.voice.Phase
import io.github.plasmabigscreensuite.couchloomcast.voice.Problem
import io.github.plasmabigscreensuite.couchloomcast.voice.VoiceUi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The assistant's words: what is said follows from the state, and says no more than the phone knows. */
class VoiceWordsTest {
    private val tv = "Living Room TV"
    private val ready = FakeVoice.ready
    private fun off(r: Availability.Reason) = ready.copy(availability = Availability.Unavailable(r))

    @Test fun everyReasonTheAssistantCantBeUsedHasItsOwnWords() {
        val said = Availability.Reason.entries.map { VoiceWords.blocked(off(it), tv)!! }
        assertEquals(said.size, said.toSet().size)
        assertTrue(said.all { it.note!!.isNotBlank() })
        assertEquals("Not connected to Living Room TV", VoiceWords.blocked(off(Availability.Reason.TvOffline), tv)!!.heading)
        assertEquals("Update Couchloom Cast on the TV", VoiceWords.blocked(ready.copy(availability = Availability.TvNeedsUpdate), tv)!!.heading)
        assertEquals("Connect to a TV first.", VoiceWords.blocked(VoiceUi(), tv)!!.note)
    }

    @Test fun missingPermissionSaysWhereTheOwnerGivesIt() {
        val note = VoiceWords.blocked(ready.copy(availability = Availability.NotAllowed), tv)!!.note
        assertEquals("The owner can turn it on at Living Room TV: open Couchloom Cast there and choose Phones, then this phone. " +
            "The switches are Use the assistant, Speak through this phone and Type requests.", note)
        assertEquals("withdrawn in the middle of a turn, it says the same", note, VoiceWords.problem(Problem(Problem.Code.NotAllowed), tv).note)
        assertEquals("This phone is no longer paired", VoiceWords.problem(Problem(Problem.Code.Revoked), tv).heading)
        assertEquals("Not offered by this TV", VoiceWords.blocked(ready.copy(canSpeak = false, canType = false), tv)!!.heading)
        assertNull(VoiceWords.blocked(ready, tv))
        assertNull(VoiceWords.blocked(ready.copy(canSpeak = false), tv))
        assertNull(VoiceWords.blocked(ready.copy(canType = false), tv))
    }

    @Test fun everyProblemHasWordsAndOnlyALateOneSaysItMayHaveBeenDone() {
        for (code in Problem.Code.entries) {
            val early = VoiceWords.problem(Problem(code), tv)
            assertTrue("$code", early.heading.isNotBlank() && early.note!!.isNotBlank())
            assertFalse("$code", "carried out" in early.note!!)
            assertEquals("${early.note} The request may already have been carried out. Check before you ask again.",
                VoiceWords.problem(Problem(code, actionMayHaveRun = true), tv).note)
        }
        // The network or Home Assistant can be the slow part, so neither is blamed.
        val stalled = VoiceWords.problem(Problem(Problem.Code.Stalled), tv)
        assertEquals("That took too long to get through", stalled.heading)
        assertEquals("Your request wasn’t understood.", stalled.note)
        // Also when the TV took the connection but never said it was ready.
        val offline = VoiceWords.problem(Problem(Problem.Code.Offline), tv)
        assertEquals("Living Room TV didn’t answer", offline.heading)
        assertTrue(offline.note!!.startsWith("Your request wasn’t sent."))
        // The TV may never have asked Home Assistant, so it is not blamed.
        assertFalse("Home Assistant" in VoiceWords.problem(Problem(Problem.Code.Timeout, actionMayHaveRun = true), tv).note!!)
    }

    @Test fun theHeadingFollowsTheTurn() {
        fun turn(v: VoiceUi, typed: Boolean = false, canAnswer: Boolean = false) = VoiceWords.turn(v, tv, typed, canAnswer).let { it.heading to it.note }
        assertEquals("Ask the assistant" to "Tap to speak, or hold the button while you talk.", turn(ready))
        assertEquals("Ask the assistant" to null, turn(ready.copy(canSpeak = false)))
        assertEquals("Connecting…" to "Keep talking. The microphone is on.", turn(ready.copy(phase = Phase.Connecting)))
        assertEquals("Sending…" to null, turn(ready.copy(phase = Phase.Connecting), typed = true))
        assertEquals("Listening…" to "Tap the button to send now.", turn(ready.copy(phase = Phase.Listening)))
        assertEquals("Listening…" to "Let go to send.", turn(ready.copy(phase = Phase.Listening, hold = true)))
        assertEquals("Thinking…" to null, turn(ready.copy(phase = Phase.Processing)))
        assertEquals("Answering on Living Room TV…" to null, turn(ready.copy(phase = Phase.Responding)))
        assertEquals("Answering…" to null, turn(ready.copy(phase = Phase.Responding, destination = Destination.Silent)))
        assertEquals("Answer" to null, turn(ready.copy(phase = Phase.Done)))
        assertEquals("Your answer?" to "The assistant asked you something.", turn(ready.copy(phase = Phase.Done), canAnswer = true))
        assertEquals("The assistant is in use", turn(ready.copy(phase = Phase.Failed, problem = Problem(Problem.Code.Busy))).first)
        assertEquals("Something went wrong" to null, turn(ready.copy(phase = Phase.Failed)))
    }

    @Test fun theButtonSpeaksOnlyWhenEverythingIsSetUp() {
        assertNull(VoiceWords.mic(VoiceUi(), tv))
        val live = VoiceWords.mic(ready, tv)!!
        assertTrue(live.live && !live.dimmed && !live.typing)
        assertEquals("Tap to speak, or hold while you talk", live.state)
        for (v in listOf(ready.copy(optedIn = false), ready.copy(micGranted = false))) {
            val m = VoiceWords.mic(v, tv)!!
            assertFalse(m.live || m.dimmed)
            assertEquals("Tap to set up the microphone", m.state)
        }
        val typing = VoiceWords.mic(ready.copy(canSpeak = false), tv)!!
        assertTrue(typing.typing && !typing.live && !typing.dimmed)
        assertEquals("Type to the assistant" to "Tap to type", typing.label to typing.state)
        val old = VoiceWords.mic(ready.copy(availability = Availability.TvNeedsUpdate), tv)!!
        assertTrue(old.dimmed && !old.live)
        assertEquals("Not available: Update Couchloom Cast on the TV", old.state)
    }

    @Test fun theSettingsStayWhileTheMicrophoneIsOn() {
        assertNull(assistantSettings(VoiceUi(), tv))
        // No TV at hand: the choice can still be taken back, and no TV is blamed for it.
        val kept = assistantSettings(VoiceUi(optedIn = true), tv)!!
        assertTrue(kept.optedIn)
        assertNull(kept.note)
        assertNull(kept.destination)
        val all = assistantSettings(ready, tv)!!
        assertEquals(Destination.Tv, all.destination)
        assertNull("one way to answer is no choice", assistantSettings(ready.copy(destinations = listOf(Destination.Tv)), tv)!!.destination)
        assertEquals("Not allowed for this phone", assistantSettings(ready.copy(availability = Availability.NotAllowed), tv)!!.note!!.heading)
    }
}
