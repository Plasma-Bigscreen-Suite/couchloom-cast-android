package io.github.plasmabigscreensuite.couchloomcast.integration

import io.github.plasmabigscreensuite.couchloomcast.app.AppController
import io.github.plasmabigscreensuite.couchloomcast.app.Connection
import io.github.plasmabigscreensuite.couchloomcast.core.Fixtures
import io.github.plasmabigscreensuite.couchloomcast.core.SharedItem
import io.github.plasmabigscreensuite.couchloomcast.net.CastApi
import io.github.plasmabigscreensuite.couchloomcast.store.Settings
import io.github.plasmabigscreensuite.couchloomcast.store.TvStore
import io.github.plasmabigscreensuite.couchloomcast.testing.FakeMicrophone
import io.github.plasmabigscreensuite.couchloomcast.testing.MemoryPrefs
import io.github.plasmabigscreensuite.couchloomcast.testing.PlainSealer
import io.github.plasmabigscreensuite.couchloomcast.transfer.SourceMeta
import io.github.plasmabigscreensuite.couchloomcast.transfer.SourceReader
import io.github.plasmabigscreensuite.couchloomcast.voice.Availability
import io.github.plasmabigscreensuite.couchloomcast.voice.Destination
import io.github.plasmabigscreensuite.couchloomcast.voice.Phase
import io.github.plasmabigscreensuite.couchloomcast.voice.Problem
import io.github.plasmabigscreensuite.couchloomcast.voice.VoiceActions
import io.github.plasmabigscreensuite.couchloomcast.voice.VoiceUi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** A request to the TV's assistant from the press to the answer, over the real network stack; only the microphone is a stand-in. */
class VoiceFlowTest {
    private val tv = FakeReceiver()
    private val main = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + main)
    private val store = TvStore(MemoryPrefs(), PlainSealer())
    private val reader = object : SourceReader {
        override fun describe(item: SharedItem) = SourceMeta("clip.mp4", 0, "video/mp4")
        override fun open(item: SharedItem) = ByteArrayInputStream(ByteArray(0))
    }
    private val mic = FakeMicrophone()
    private val lines = CopyOnWriteArrayList<String>()
    private val c = AppController(scope, store, Settings(MemoryPrefs()), reader, { "Alex’s Pixel" }, mic, voiceLog = { lines += it }) { e, seen -> CastApi(e, seen) }

    @After fun end() { scope.cancel(); main.close(); tv.close() }

    private fun until(what: String, ok: (VoiceUi) -> Boolean): VoiceUi = runBlocking {
        checkNotNull(withTimeoutOrNull(15_000) { c.ui.first { ok(it.voice) }.voice }) { "$what: ${c.ui.value.voice}" }
    }
    private fun until(phase: Phase) = until("$phase") { it.phase == phase }
    private fun act(block: VoiceActions.() -> Unit) = runBlocking(main) { c.voice.block() }
    private fun hear(frames: Int) = runBlocking(main) { mic.hear(frames) }

    /** Pairs and connects; the microphone is turned on, allowed, and the app is on screen. */
    private fun connect(expected: Availability = Availability.Ready) {
        tv.trust("tok-1")
        store.add(tv.tvId, "Living Room TV", tv.host, tv.port, tv.pin, "d-1", "tok-1")
        runBlocking { withTimeout(15_000) { c.ui.first { it.tvs.isNotEmpty() } } }
        runBlocking(main) { c.selectTv(tv.tvId) }
        runBlocking { withTimeout(15_000) { c.ui.first { it.connection == Connection.Online } } }
        act { voiceOptIn(true); voiceMicPermission(true); voiceForeground(true) }
        until("$expected") { it.availability == expected }
    }

    private fun turn() = checkNotNull(tv.turns.poll(10, TimeUnit.SECONDS)) { "the TV was not asked" }
    private fun FakeReceiver.Turn.next(): Any = checkNotNull(heard.poll(10, TimeUnit.SECONDS)) { "the TV heard nothing" }
    private fun FakeReceiver.Turn.message(): JsonObject = next() as JsonObject
    /** The numbers of the next [count] frames, which have to be sound and nothing else. */
    private fun FakeReceiver.Turn.sound(count: Int) = List(count) { FakeMicrophone.number(next() as ByteArray) }
    private fun wire(name: String) = Fixtures.voice("$name.json").jsonObject
    private fun JsonObject.sameAs(fixture: String) = assertEquals(wire(fixture) - "command_id", this - "command_id")

    private fun tap() = act { voicePress(); voiceRelease() }

    /** A tap the TV has accepted. */
    private fun listening(): FakeReceiver.Turn {
        tap()
        val t = turn()
        t.message().sameAs("start-tap")
        t.say("ready-listening")
        until(Phase.Listening)
        return t
    }

    @Test fun tapSpeakAndTheTvHearsTheEnd() {
        tv.offerAssist(); connect()
        tap(); hear(5)
        val t = turn()
        val start = t.message().also { it.sameAs("start-tap") }
        assertTrue(Regex("[A-Za-z0-9_-]{16,64}").matches(start["command_id"]!!.jsonPrimitive.content))
        t.say("ready-listening"); until(Phase.Listening)
        hear(5)
        assertEquals("the first word first", (0 until 10).toList(), t.sound(10))
        t.say("state"); until(Phase.Processing)
        assertFalse(mic.open)
        t.say("transcript-final"); t.say("result"); t.close(1000)
        val ui = until(Phase.Done)
        assertEquals("turn off the hallway light", ui.transcript)
        assertEquals("closed 1000", t.next())
        assertNull("nothing more was sent", t.heard.poll())
        // The line for a report has times and sizes, and nothing of what was said, answered or used to sign in.
        val line = lines.single()
        assertTrue(line, line.startsWith("microphone to tv: result; tap, ") && "sent 6400 bytes" in line)
        for (secret in listOf(ui.transcript!!, ui.response!!, "tok-1", start["command_id"]!!.jsonPrimitive.content)) assertFalse(secret, secret in line)
    }

    @Test fun holdSpeakAndLetGo() {
        tv.offerAssist(); connect()
        act { voicePress() }; hear(3)
        val t = turn()
        t.message().sameAs("start-hold")
        t.say("ready-listening"); until(Phase.Listening)
        assertTrue(c.ui.value.voice.hold)
        hear(3)
        act { voiceRelease() }
        hear(2)
        assertEquals("also what is said while letting go", (0 until 8).toList(), t.sound(8))
        assertEquals(wire("audio-end"), t.message())
        t.say("result"); t.close(1000)
        until(Phase.Done)
    }

    @Test fun typeSilently() {
        tv.offerAssist(); connect()
        act { voiceMicPermission(false); voiceSetDestination(Destination.Silent); voiceSendText("turn off the hallway light") }
        val t = turn()
        t.message().sameAs("start-text")
        t.say("ready-processing"); t.say("result-silent"); t.close(1000)
        assertTrue(until(Phase.Done).response!!.isNotEmpty())
        assertEquals(0, mic.opens)
    }

    @Test fun answeringAQuestionIsASecondPress() {
        tv.offerAssist(); connect()
        val first = listening()
        first.say("state"); first.say("result-follow-up"); first.close(1000)
        assertTrue(until(Phase.Done).followUpUntil != null)
        assertFalse("nothing listens until then", mic.open)
        val second = listening()
        assertNull(c.ui.value.voice.followUpUntil)
        second.say("state"); second.say("result"); second.close(1000)
        until(Phase.Done)
        assertEquals(2, mic.opens)
    }

    @Test fun cancelThenAskAgainAtOnce() {
        tv.offerAssist(); connect()
        val t = listening()
        hear(2)
        act { voiceCancel() }
        until(Phase.Idle)
        assertFalse(mic.open)
        assertEquals(listOf(0, 1), t.sound(2))
        assertEquals(wire("cancel"), t.message())
        tap(); hear(1)
        t.say("cancelled-client"); t.close(1000)
        val next = turn()
        next.message().sameAs("start-tap")
        next.say("ready-listening")
        assertEquals(listOf(0), next.sound(1))
    }

    @Test fun someoneElseIsUsingIt() {
        tv.offerAssist(); connect()
        tap()
        turn().run { message(); say("error-busy"); close(1000) }
        assertEquals(Problem(Problem.Code.Busy), until(Phase.Failed).problem)
        assertFalse(mic.open)
        tv.assistRefusal = 429
        tap()
        assertEquals(Problem(Problem.Code.RateLimited), until("refused") { it.problem?.code == Problem.Code.RateLimited }.problem)
    }

    @Test fun theOwnerTakesItBackInTheMiddle() {
        tv.offerAssist(); connect()
        val t = listening()
        hear(1)
        t.say("cancelled-revoked"); t.close(4401)
        assertEquals(Problem(Problem.Code.Revoked), until(Phase.Failed).problem)
        assertFalse(mic.open)
        tv.revoke()
        until("gone with the pairing") { it.availability == Availability.Hidden }
    }

    @Test fun theConnectionIsLostWhileSpeaking() {
        tv.offerAssist(); connect()
        listening()
        tv.close()
        val problem = until(Phase.Failed).problem!!
        assertEquals("nothing was asked yet", false, problem.actionMayHaveRun)
        assertFalse(mic.open)
        assertEquals("and it is not tried again", 0, tv.turns.size)
    }

    @Test fun theConnectionIsLostAfterTheSpeech() {
        tv.offerAssist(); connect()
        val t = listening()
        tap()
        assertEquals(wire("audio-end"), t.message())
        until(Phase.Processing)
        tv.close()
        assertEquals("it may have happened", true, until(Phase.Failed).problem!!.actionMayHaveRun)
        assertEquals(0, tv.turns.size)
    }

    @Test fun anOlderTvIsAskedNothing() {
        connect(Availability.TvNeedsUpdate)
        tap(); act { voiceSendText("lights off") }
        assertFalse(mic.open)
        assertEquals(emptyList<String>(), tv.log.filter { "assist" in it })
        assertEquals("the rest works as before", Connection.Online, c.ui.value.connection)
    }

    @Test fun aPhoneTheOwnerHasNotAllowed() {
        tv.offerAssist("assist-status-not-allowed.json", allowed = false); connect(Availability.NotAllowed)
        tap(); act { voiceSendText("lights off") }
        assertEquals(0, mic.opens)
        assertEquals(emptyList<String>(), tv.log.filter { "assist" in it })
    }

    @Test fun leavingTheAppStopsTheSpeech() {
        tv.offerAssist(); connect()
        val t = listening()
        act { voiceForeground(false) }
        assertFalse(mic.open)
        assertEquals(wire("cancel"), t.message())
        assertEquals("closed 1000", t.next())
    }
}
