package io.github.plasmabigscreensuite.couchloomcast.voice

import io.github.plasmabigscreensuite.couchloomcast.app.AppController
import io.github.plasmabigscreensuite.couchloomcast.core.AssistState
import io.github.plasmabigscreensuite.couchloomcast.core.EventEnvelope
import io.github.plasmabigscreensuite.couchloomcast.core.Fixtures
import io.github.plasmabigscreensuite.couchloomcast.core.Permissions
import io.github.plasmabigscreensuite.couchloomcast.core.SharedItem
import io.github.plasmabigscreensuite.couchloomcast.core.Snapshot
import io.github.plasmabigscreensuite.couchloomcast.core.WireJson
import io.github.plasmabigscreensuite.couchloomcast.net.StreamMessage
import io.github.plasmabigscreensuite.couchloomcast.net.UnreadableAnswerException
import io.github.plasmabigscreensuite.couchloomcast.store.Settings
import io.github.plasmabigscreensuite.couchloomcast.store.TvStore
import io.github.plasmabigscreensuite.couchloomcast.testing.FakeMicrophone
import io.github.plasmabigscreensuite.couchloomcast.testing.FakeReceiverApi
import io.github.plasmabigscreensuite.couchloomcast.testing.MemoryPrefs
import io.github.plasmabigscreensuite.couchloomcast.testing.PlainSealer
import io.github.plasmabigscreensuite.couchloomcast.testing.apiError
import io.github.plasmabigscreensuite.couchloomcast.transfer.SourceMeta
import io.github.plasmabigscreensuite.couchloomcast.transfer.SourceReader
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.IOException

/** Whether voice is offered, and when the microphone may be open, with a scripted receiver. */
@OptIn(ExperimentalCoroutinesApi::class)
class VoiceControllerTest {
    private val permissions = Permissions(assistUse = true, assistRemoteAudio = true, assistText = true)
    private val assist = AssistState(available = true)
    private fun status(name: String = "assist-status.json"): AssistStatus = WireJson.decodeFromJsonElement(Fixtures.response(name))

    private inner class H(val scope: TestScope, val settings: Settings = Settings(MemoryPrefs()), microphone: Boolean = true) {
        val mic = FakeMicrophone()
        val api = FakeReceiverApi().apply { onInfo = { WireJson.decodeFromJsonElement(Fixtures.response("info-assist.json")) } }
        val c = VoiceController(scope.backgroundScope, settings, mic.takeIf { microphone }, { scope.currentTime }, {})
        val ui get() = c.ui.value
        val tv get() = api.voice.last()
        val sent get() = tv.types.joinToString(",")

        fun on(id: String = "tv-1", link: VoiceTv.Link = VoiceTv.Link.ONLINE, api: FakeReceiverApi? = this.api, permissions: Permissions? = this@VoiceControllerTest.permissions) = apply {
            c.onTv(VoiceTv(id, link, api, permissions, assist)); scope.runCurrent()
        }
        /** Everything allowed, the app on screen. */
        fun ready() = on().apply { c.voiceOptIn(true); c.voiceMicPermission(true); c.voiceForeground(true) }
        fun pass(ms: Long) { scope.advanceTimeBy(ms); scope.runCurrent() }
        fun tap() { c.voicePress(); c.voiceRelease(); scope.runCurrent() }
        fun say(fixture: String) { tv.fixture(fixture); scope.runCurrent() }
        /** A tap the TV has accepted. */
        fun listening() = apply { tap(); tv.open(); scope.runCurrent(); say("ready-listening") }
        fun processing() = listening().apply { say("state") }
        fun done(result: String = "result") = processing().apply { say(result); tv.drop(1000); scope.runCurrent() }
    }

    private fun test(block: suspend TestScope.() -> Unit) = runTest { block() }

    // ---- availability ----------------------------------------------------------------------------

    @Test fun nothingIsOfferedUntilTheTvIsKnown() = test {
        val h = H(this)
        assertEquals(Availability.Hidden, h.ui.availability)
        h.on(link = VoiceTv.Link.WAITING, api = null, permissions = null)
        assertEquals(Availability.Hidden, h.ui.availability)
        h.on(link = VoiceTv.Link.OFFLINE)
        assertEquals("unknown, so not announced as something that is missing", Availability.Hidden, h.ui.availability)
        assertEquals(emptyList<String>(), h.api.calls)
    }

    /** A receiver from before voice: it is told apart by what it already said, and sent nothing about it. */
    @Test fun anOlderTvNeedsAnUpdateAndIsNotAsked() = test {
        val h = H(this).on(permissions = Permissions())
        assertEquals(Availability.TvNeedsUpdate, h.ui.availability)
        assertEquals(emptyList<String>(), h.api.calls)
        h.c.voiceOptIn(true); h.c.voiceMicPermission(true); h.c.voiceForeground(true)
        h.tap(); h.c.voiceSendText("lights off"); runCurrent()
        assertEquals(0, h.api.voice.size)
        assertEquals(0, h.mic.opens)
        val other = H(this).apply { api.onInfo = { WireJson.decodeFromJsonElement(Fixtures.response("info.json")) } }.on()
        assertEquals(Availability.TvNeedsUpdate, other.ui.availability)
        assertFalse("assist" in other.api.calls)
    }

    @Test fun everythingReady() = test {
        val h = H(this).on()
        assertEquals(VoiceUi(Availability.Ready, canSpeak = true, canType = true, destinations = Destination.entries), h.ui)
    }

    @Test fun whatTheOwnerHasNotAllowed() = test {
        val none = H(this).on(permissions = Permissions(assistUse = false))
        assertEquals(Availability.NotAllowed, none.ui.availability)
        assertFalse("assist" in none.api.calls)
        assertEquals(Availability.NotAllowed, H(this).apply { api.onAssist = { status("assist-status-not-allowed.json") } }.on().ui.availability)
        assertEquals(Availability.NotAllowed, H(this).apply { api.fail["assist"] = { apiError("forbidden", 403) } }.on().ui.availability)
        val textOnly = H(this).apply { api.onAssist = { status().copy(allowed = AssistAllowed(use = true, text = true)) } }.ready()
        assertEquals(listOf(Availability.Ready, false, true), listOf(textOnly.ui.availability, textOnly.ui.canSpeak, textOnly.ui.canType))
        textOnly.tap()
        assertEquals(Problem(Problem.Code.NotAllowed), textOnly.ui.problem)
        assertEquals(0, textOnly.mic.opens)
        val voiceOnly = H(this).apply { api.onAssist = { status().copy(allowed = AssistAllowed(use = true, audio = true)) } }.ready()
        voiceOnly.c.voiceSendText("lights off"); runCurrent()
        assertEquals(Problem(Problem.Code.NotAllowed), voiceOnly.ui.problem)
        assertEquals(0, voiceOnly.api.voice.size)
    }

    @Test fun whatTheTvCannotDoNow() = test {
        val none = H(this).apply { api.onAssist = { status("assist-status-unavailable.json") } }.ready()
        assertEquals(Availability.Unavailable(Availability.Reason.NotInstalled), none.ui.availability)
        none.c.voiceSendText("lights off"); none.tap()
        assertEquals(0, none.api.voice.size)
        val unknown = Availability.Unavailable(Availability.Reason.Unknown)
        assertEquals(unknown, H(this).apply { api.fail["assist"] = { apiError("internal", 500) } }.on().ui.availability)
        assertEquals(unknown, H(this).apply { api.fail["info"] = { UnreadableAnswerException(IOException()) } }.on().ui.availability)
        val formats = H(this).apply { api.onAssist = { status().copy(audio = AssistAudio("opus", 48_000, 2)) } }.on()
        assertEquals("a sound this app doesn't make", listOf(false, true), listOf(formats.ui.canSpeak, formats.ui.canType))
        assertFalse(H(this, microphone = false).on().ui.canSpeak)
    }

    @Test fun aLostQuestionIsAskedAgain() = test {
        val h = H(this).apply { api.fail["info"] = { IOException("reset") } }.on()
        assertEquals(Availability.Hidden, h.ui.availability)
        h.api.fail.clear()
        h.pass(5_000)
        assertEquals(Availability.Ready, h.ui.availability)
        h.on(link = VoiceTv.Link.OFFLINE)
        assertEquals(Availability.Unavailable(Availability.Reason.TvOffline), h.ui.availability)
        h.on()
        assertEquals(Availability.Ready, h.ui.availability)
    }

    @Test fun anotherTvStartsOver() = test {
        val h = H(this).ready().listening()
        h.on("tv-2", VoiceTv.Link.WAITING)
        assertFalse("what is said is not for that one", h.mic.open)
        assertEquals("start,cancel", h.sent)
        assertEquals(VoiceUi(optedIn = true, micGranted = true), h.ui)
        h.c.onTv(null)
        assertEquals(Availability.Hidden, h.ui.availability)
        h.c.voiceSetDestination(Destination.Silent)
        assertEquals(Destination.Tv, h.ui.destination)
    }

    // ---- when the microphone opens -------------------------------------------------------------------

    @Test fun itOpensOnlyWhenTurnedOnAllowedAndOnScreen() = test {
        val h = H(this).on()
        h.c.voiceForeground(true); h.c.voiceMicPermission(true)
        h.tap()
        assertEquals("Android's permission may be there for mirroring: it is not enough", 0, h.mic.opens)
        assertEquals(Phase.Idle, h.ui.phase)
        h.c.voiceOptIn(true); h.c.voiceMicPermission(false)
        h.tap()
        assertEquals(Problem(Problem.Code.MicPermission), h.ui.problem)
        h.c.voiceMicPermission(true); h.c.voiceForeground(false)
        h.tap()
        assertEquals(0, h.mic.opens)
        h.c.voiceForeground(true)
        h.tap()
        assertEquals(1, h.mic.opens)
        assertTrue(h.mic.open)
        assertNull(h.ui.problem)
    }

    @Test fun theChoiceIsKept() = test {
        val settings = Settings(MemoryPrefs())
        assertFalse("off until chosen", H(this, settings).ui.optedIn)
        H(this, settings).c.voiceOptIn(true)
        assertTrue(H(this, settings).ui.optedIn)
        assertFalse("and it is not the mirror's", settings.values.value.mirrorAudio)
    }

    @Test fun leavingTheAppOrLockingThePhoneEndsTheSpeechOnly() = test {
        val h = H(this).ready().listening()
        h.c.voiceForeground(false)
        assertFalse(h.mic.open)
        assertEquals("start,cancel", h.sent)
        assertEquals(Phase.Idle, h.ui.phase)
        h.tv.drop(1000); h.c.voiceForeground(true)
        h.processing()
        h.c.voiceForeground(false)
        assertEquals("a request that is sent runs on", "start", h.sent)
        h.say("result")
        assertEquals(Phase.Done, h.ui.phase)
    }

    @Test fun losingThePermissionOrTheChoiceEndsTheSpeech() = test {
        val h = H(this).ready().listening()
        h.c.voiceMicPermission(false)
        assertFalse(h.mic.open)
        assertEquals(Problem(Problem.Code.MicPermission), h.ui.problem)
        h.tv.drop(1000); h.c.voiceMicPermission(true)
        h.listening()
        h.c.voiceOptIn(false)
        assertFalse(h.mic.open)
        assertEquals(Phase.Idle, h.ui.phase)
    }

    // ---- presses during a turn --------------------------------------------------------------------

    @Test fun aSecondTapEndsTheSpeechAndAThirdDoesNothing() = test {
        val h = H(this).ready().listening()
        h.tap(); h.pass(VoiceSession.TAIL_MS)
        assertEquals("start,audio_end", h.sent)
        h.tap(); h.pass(1_000)
        assertEquals("start,audio_end", h.sent)
        assertEquals("one turn at a time", 1, h.mic.opens)
        h.c.voiceDismiss()
        assertEquals("a running turn stays on screen", Phase.Processing, h.ui.phase)
        h.c.voiceCancel()
        assertEquals("start,audio_end,cancel", h.sent)
        assertEquals(Phase.Idle, h.ui.phase)
        h.c.voiceCancel(); h.c.voiceRelease()
    }

    @Test fun aHoldIsNotEndedByAnotherPress() = test {
        val h = H(this).ready()
        h.c.voicePress(); h.pass(400); h.tv.open(); runCurrent(); h.say("ready-listening")
        assertTrue(h.ui.hold)
        h.c.voicePress(); h.pass(500)
        assertEquals("start", h.sent)
        h.c.voiceRelease(); h.pass(VoiceSession.TAIL_MS)
        assertEquals("start,audio_end", h.sent)
    }

    @Test fun thePressAfterACancelIsRecordedAtOnceAndNeverBusy() = test {
        val h = H(this).ready().listening()
        h.c.voiceCancel()
        h.tap(); h.mic.hear()
        assertEquals(2, h.mic.opens)
        assertEquals("the TV still has the first", 1, h.api.voice.size)
        h.tv.drop(1000); runCurrent()
        assertEquals(2, h.api.voice.size)
        h.tv.open(); runCurrent(); h.say("ready-listening")
        assertEquals(1, h.tv.audio.size)
    }

    // ---- typed requests ----------------------------------------------------------------------------

    @Test fun typingNeedsNoMicrophone() = test {
        val h = H(this).on()
        h.c.voiceSendText("  turn off\nthe light "); runCurrent()
        h.tv.open(); runCurrent()
        assertEquals("turn off the light", h.tv.messages.single()["text"]!!.jsonPrimitive.content)
        h.say("ready-processing")
        h.c.voiceSendText("and again"); runCurrent()
        assertEquals("one at a time", 1, h.api.voice.size)
        h.say("result"); h.tv.drop(1000)
        assertEquals(Phase.Done, h.ui.phase)
        assertEquals(0, h.mic.opens)
    }

    @Test fun theTvsLimitCountsCodePoints() = test {
        val h = H(this).on()
        h.c.voiceSendText(" \n "); runCurrent()
        assertEquals(Phase.Idle, h.ui.phase)
        h.c.voiceSendText("\uD83D\uDCA1".repeat(501)); runCurrent()
        assertEquals(Problem(Problem.Code.TextTooLong), h.ui.problem)
        assertEquals(0, h.api.voice.size)
        h.c.voiceSendText(" " + "\uD83D\uDCA1".repeat(500) + " "); runCurrent()
        assertEquals(1, h.api.voice.size)
    }

    @Test fun startingToTypeStopsTheSpeech() = test {
        val h = H(this).ready().listening()
        h.c.voiceSendText("lights off"); runCurrent()
        assertFalse(h.mic.open)
        assertEquals("start,cancel", h.sent)
        h.tv.drop(1000); runCurrent(); h.tv.open(); runCurrent()
        assertEquals("text", h.tv.messages.single()["source"]!!.jsonPrimitive.content)
    }

    @Test fun withoutAWayToTheTvItSaysSo() = test {
        val h = H(this).ready()
        h.on(link = VoiceTv.Link.WAITING, api = null)
        h.tap()
        assertEquals(Problem(Problem.Code.Offline), h.ui.problem)
        assertEquals(0, h.mic.opens)
        h.c.voiceDismiss()
        assertEquals(listOf(Phase.Idle, null), listOf(h.ui.phase, h.ui.problem))
    }

    // ---- answers and conversations -------------------------------------------------------------------

    @Test fun whereTheAnswerGoesIsKeptForEachTv() = test {
        val h = H(this).ready()
        h.c.voiceSetDestination(Destination.Silent)
        h.tap(); h.tv.open(); runCurrent()
        assertEquals("silent", h.tv.messages.single()["destination"]!!.jsonPrimitive.content)
        h.on("tv-2")
        assertEquals(Destination.Tv, h.ui.destination)
        h.on("tv-1")
        assertEquals(Destination.Silent, h.ui.destination)
        h.api.onAssist = { status().copy(destinations = listOf("tv")) }
        h.on("tv-2"); h.on("tv-1")
        assertEquals("a TV that can't, answers where it can", Destination.Tv, h.ui.destination)
        h.c.voiceSetDestination(Destination.Silent)
        assertEquals(Destination.Tv, h.ui.destination)
    }

    @Test fun aNewConversationIsAskedForUntilTheTvStartedOne() = test {
        val h = H(this).ready()
        fun fresh() = h.tv.messages.first()["new_conversation"]!!.jsonPrimitive.content
        h.c.voiceNewConversation()
        h.tap(); h.tv.open(); runCurrent()
        assertEquals("true", fresh())
        h.say("error-busy"); h.tv.drop(1000)
        h.listening()
        assertEquals("the refused turn started none", "true", fresh())
        h.say("result"); h.tv.drop(1000)
        h.listening()
        assertEquals("false", fresh())
    }

    @Test fun theTimeToAnswerRunsOut() = test {
        val h = H(this).ready().done("result-follow-up")
        assertEquals(currentTime + 30_000, h.ui.followUpUntil)
        h.pass(29_999)
        assertTrue(h.ui.followUpUntil != null)
        h.pass(1)
        assertEquals(listOf(null, Phase.Done), listOf(h.ui.followUpUntil, h.ui.phase))
        h.done("result-follow-up")
        h.c.voiceNewConversation()
        assertNull(h.ui.followUpUntil)
        h.done("result-follow-up")
        h.c.voiceDismiss()
        assertEquals(listOf(null, null, Phase.Idle), listOf(h.ui.followUpUntil, h.ui.response, h.ui.phase))
        assertEquals("nothing listens by itself", 3, h.mic.opens)
    }

    // ---- in the app -------------------------------------------------------------------------------------

    /** The whole app below its screens, connected to a TV with an assistant. */
    private inner class App(scope: TestScope) {
        val api = FakeReceiverApi(WireJson.decodeFromJsonElement<Snapshot>(Fixtures.response("snapshot-device-assist.json")))
            .apply { onInfo = { WireJson.decodeFromJsonElement(Fixtures.response("info-assist.json")) } }
        val store = TvStore(MemoryPrefs(), PlainSealer())
        val settings = Settings(MemoryPrefs())
        val mic = FakeMicrophone()
        val reader = object : SourceReader {
            override fun describe(item: SharedItem) = SourceMeta("clip.mp4", 0, "video/mp4")
            override fun open(item: SharedItem) = ByteArrayInputStream(ByteArray(0))
        }
        val tvId = api.snapshot.tv.id
        init { store.add(tvId, "Living Room TV", "192.0.2.10", 8771, "pin", "d-1", "tok-1") }
        val c = AppController(scope.backgroundScope, store, settings, reader, { "Alex’s Pixel" }, mic, { scope.currentTime }) { _, _ -> api }
        init { scope.runCurrent(); c.acquire("app"); scope.runCurrent() }
    }

    /** Turning the phone replaces the Activity: the old one lets go of the app and the next one takes it, and nobody left. */
    @Test fun aTurnSurvivesTheActivityThatStartedIt() = test {
        val app = App(this)
        val v = app.c.voice.apply { voiceOptIn(true); voiceMicPermission(true); voiceForeground(true) }
        v.voicePress(); v.voiceRelease(); runCurrent()
        val tv = app.api.voice.single()
        tv.open(); runCurrent(); tv.fixture("ready-listening"); runCurrent()
        app.mic.hear(); runCurrent()
        app.c.release("app"); app.mic.hear(); advanceTimeBy(500); app.c.acquire("next")
        v.voiceMicPermission(true); v.voiceForeground(true); runCurrent()
        app.mic.hear(); runCurrent()
        assertEquals("one recording, and no gap", listOf(0, 1, 2), tv.audio.map(FakeMicrophone::number))
        assertEquals(listOf(1, Phase.Listening), listOf(app.mic.opens, app.c.ui.value.voice.phase))
        tv.fixture("state"); tv.fixture("result"); runCurrent()
        assertEquals(Phase.Done, app.c.ui.value.voice.phase)
        assertEquals("one socket", 1, app.api.voice.size)
        assertFalse(app.mic.open)
    }

    @Test fun theAppControllerTellsItAboutTheActiveTv() = test {
        val app = App(this)
        val api = app.api; val c = app.c; val settings = app.settings; val tvId = app.tvId
        assertEquals(Availability.Ready, c.ui.value.voice.availability)
        assertTrue(c.ui.value.voice.canSpeak)
        // The assistant loses Home Assistant: the TV says so, and the phone asks what is left.
        api.onAssist = { status().copy(available = false, reason = "disconnected") }
        val event = Fixtures.response("event-assist.json").jsonObject
        api.emit(StreamMessage.Event(WireJson.decodeFromJsonElement<EventEnvelope>(event).copy(revision = api.snapshot.revision + 1))); runCurrent()
        assertEquals(Availability.Unavailable(Availability.Reason.Disconnected), c.ui.value.voice.availability)
        api.drop(); api.fail["events"] = { IOException("gone") }; advanceTimeBy(60_000); runCurrent()
        c.voice.voiceSetDestination(Destination.Silent)
        assertEquals("silent", settings.voiceDestination(tvId))
        c.forget(tvId); runCurrent()
        assertNull("nothing is kept of a TV that is gone", settings.voiceDestination(tvId))
        assertEquals(Availability.Hidden, c.ui.value.voice.availability)
    }
}
