package io.github.plasmabigscreensuite.couchloomcast.voice

import io.github.plasmabigscreensuite.couchloomcast.core.AssistState
import io.github.plasmabigscreensuite.couchloomcast.core.EventEnvelope
import io.github.plasmabigscreensuite.couchloomcast.core.Fixtures
import io.github.plasmabigscreensuite.couchloomcast.core.Folded
import io.github.plasmabigscreensuite.couchloomcast.core.InfoResponse
import io.github.plasmabigscreensuite.couchloomcast.core.Snapshot
import io.github.plasmabigscreensuite.couchloomcast.core.SnapshotReducer
import io.github.plasmabigscreensuite.couchloomcast.core.WireJson
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the phone sends and understands, against the contract's fixtures. */
class VoiceProtocolTest {
    private fun wire(name: String) = Fixtures.voice("$name.json").jsonObject
    private val JsonObject.id get() = this["command_id"]!!.jsonPrimitive.content
    private val JsonObject.fresh get() = this["new_conversation"].toString() == "true"

    @Test fun sendsWhatTheContractSays() {
        val tap = wire("start-tap"); val hold = wire("start-hold"); val text = wire("start-text")
        fun to(m: JsonObject) = Destination.entries.first { it.wire == m["destination"]!!.jsonPrimitive.content }
        assertEquals(tap, VoiceOut.speak(tap.id, hold = false, to(tap), tap.fresh))
        assertEquals(hold, VoiceOut.speak(hold.id, hold = true, to(hold), hold.fresh))
        assertEquals(text, VoiceOut.write(text.id, text["text"]!!.jsonPrimitive.content, to(text), text.fresh))
        assertEquals(wire("audio-end"), VoiceOut.audioEnd)
        assertEquals(wire("cancel"), VoiceOut.cancel)
        assertTrue(VoiceOut.write("x", "x", Destination.Tv, newConversation = true).fresh)
    }

    /** No text a person enters becomes one the TV refuses for its form. */
    @Test fun typedTextIsMadeFitToSend() {
        assertEquals("turn off the light", VoiceOut.clean(" turn off\nthe light\t"))
        assertEquals("", VoiceOut.clean(" \n\u0000 \u0085"))
        val refused = Fixtures.voice("invalid/control-character.json").jsonObject["text"]!!.jsonPrimitive.content
        assertFalse(taken.matches(refused))
        assertEquals("turn off the light", VoiceOut.clean(refused))
        assertEquals("", VoiceOut.clean(Fixtures.voice("invalid/empty-text.json").jsonObject["text"]!!.jsonPrimitive.content))
        val long = VoiceOut.clean(Fixtures.voice("invalid/text-too-long.json").jsonObject["text"]!!.jsonPrimitive.content)
        assertTrue("still too long, which the app says itself", long.codePointCount(0, long.length) > VoiceOut.TEXT_MAX)
    }

    /** What the receiver takes as a text: `couchloom_protocol/schemas.py`. */
    private val taken = Regex("[^\\x00-\\x1f\\x7f-\\x9f\\u2028\\u2029\\ud800-\\udfff]+")

    @Test fun pastedLineAndParagraphSeparatorsAndHalvesOfCharactersBecomeSpaces() {
        for (c in listOf("\u2028", "\u2029", "\r\n", "\u0085", "\u007f", "\ud83d", "\udca1", "\udca1\ud83d")) {
            val text = "lights${c}off$c"
            assertFalse(taken.matches(text))
            val clean = VoiceOut.clean(text)
            assertTrue(taken.matches(clean))
            assertEquals("lights off", clean.replace(Regex(" +"), " "))
        }
        assertEquals("whole characters stay", "lights \ud83d\udca1 är aus", VoiceOut.clean("lights \ud83d\udca1 är aus"))
        assertEquals("", VoiceOut.clean("\u2028\ud83d\u2029"))
    }

    @Test fun understandsEveryMessageOfTheContract() {
        val read = { name: String -> VoiceIn.parse(wire(name).toString())!! }
        assertEquals("listening", read("ready-listening").state)
        assertEquals(VoiceIn.Limits(15.0, 30.0), read("ready-listening").limits)
        assertEquals("processing", read("ready-processing").state)
        assertEquals(VoiceIn("transcript", text = "turn off the hallway light", final = true), read("transcript-final"))
        assertFalse(read("transcript-partial").final)
        read("result-follow-up").let { assertTrue(it.followUp); assertEquals(30.0, it.replySeconds, 0.0) }
        assertNull(VoiceIn.parse("nonsense"))
        val problem = { name: String -> read(name).let { Problem(VoiceProblems.error(it.code, it.reason), it.actionMayHaveRun) } }
        assertEquals(Problem(Problem.Code.Busy), problem("error-busy"))
        assertEquals(Problem(Problem.Code.NoSpeech), problem("error-no-speech"))
        assertEquals(Problem(Problem.Code.NotAllowed), problem("error-permission"))
        assertEquals(Problem(Problem.Code.AssistGone, actionMayHaveRun = true), problem("error-assist-gone"))
        assertEquals(Problem(Problem.Code.Stalled), problem("error-overflow"))
        assertEquals("ours are never repeated", Problem(Problem.Code.Internal), problem("error-duplicate"))
        assertTrue(problem("error-unavailable").code in setOf(Problem.Code.NotInstalled, Problem.Code.Outdated, Problem.Code.NotConfigured, Problem.Code.Disconnected, Problem.Code.Locked))
    }

    @Test fun everyReasonOfTheContractHasItsMeaning() {
        val table = mapOf(
            ("unavailable" to "not_installed") to Problem.Code.NotInstalled, ("unavailable" to "outdated") to Problem.Code.Outdated,
            ("unavailable" to "not_configured") to Problem.Code.NotConfigured, ("unavailable" to "disconnected") to Problem.Code.Disconnected,
            ("unavailable" to "locked") to Problem.Code.Locked, ("unavailable" to "stalled") to Problem.Code.Stalled,
            ("unsupported" to "source") to Problem.Code.Unsupported, ("unsupported" to "destination") to Problem.Code.Unsupported,
            ("unsupported" to "encoding") to Problem.Code.Unsupported, ("too_large" to "too_long") to Problem.Code.TooLong,
            ("expired" to "timeout") to Problem.Code.Timeout, ("internal" to "speech") to Problem.Code.SpeechFailed,
            ("internal" to "intent") to Problem.Code.AgentFailed, ("internal" to "internal") to Problem.Code.Internal,
            // A later TV with a reason this app doesn't know.
            ("forbidden" to "new") to Problem.Code.NotAllowed, ("rate_limited" to "") to Problem.Code.RateLimited, ("unsupported" to "new") to Problem.Code.Unsupported,
        )
        table.forEach { (wire, code) -> assertEquals("$wire", code, VoiceProblems.error(wire.first, wire.second)) }
        assertEquals(listOf(Availability.Reason.NotInstalled, Availability.Reason.Outdated, Availability.Reason.NotConfigured, Availability.Reason.Disconnected, Availability.Reason.Locked, Availability.Reason.Unknown),
            listOf("not_installed", "outdated", "not_configured", "disconnected", "locked", null).map(VoiceProblems::unavailable))
    }

    @Test fun readsWhatTheTvOffers() {
        assertNotNull(WireJson.decodeFromJsonElement<InfoResponse>(Fixtures.response("info-assist.json")).capabilities.assist)
        assertNull(WireJson.decodeFromJsonElement<InfoResponse>(Fixtures.response("info.json")).capabilities.assist)
        val status = WireJson.decodeFromJsonElement<AssistStatus>(Fixtures.response("assist-status.json"))
        assertEquals(AssistAllowed(use = true, audio = true, text = true), status.allowed)
        assertTrue(status.audio!!.ours)
        assertEquals("what a TV leaves out it does not offer", AssistStatus(available = false), WireJson.decodeFromString<AssistStatus>("{}"))
        assertFalse(AssistAudio("opus", 16_000, 1).ours || AssistAudio("pcm_s16le", 48_000, 1).ours || AssistAudio("pcm_s16le", 16_000, 2).ours)
        assertFalse(WireJson.decodeFromJsonElement<AssistStatus>(Fixtures.response("assist-status-unavailable.json")).available)
        assertFalse(WireJson.decodeFromJsonElement<AssistStatus>(Fixtures.response("assist-status-not-allowed.json")).allowed.use)
    }

    @Test fun theSnapshotAndItsEventsCarryTheAssistant() {
        val s = WireJson.decodeFromJsonElement<Snapshot>(Fixtures.response("snapshot-device-assist.json"))
        assertNotNull(s.assist)
        assertNotNull(s.you!!.permissions.assistUse)
        val event = WireJson.decodeFromJsonElement<EventEnvelope>(Fixtures.response("event-assist.json"))
        val folded = SnapshotReducer.fold(s, event.copy(revision = s.revision + 1)) as Folded.Updated
        assertEquals(WireJson.decodeFromJsonElement<AssistState>(event.data!!), folded.snapshot.assist)
        // An older TV has neither: that is how it is told apart before anything is asked.
        val older = WireJson.decodeFromJsonElement<Snapshot>(Fixtures.response("snapshot-device.json"))
        assertNull(older.assist)
        assertNull(older.you!!.permissions.assistUse)
    }
}
