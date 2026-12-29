package io.github.plasmabigscreensuite.couchloomcast.voice

import io.github.plasmabigscreensuite.couchloomcast.core.Fixtures
import io.github.plasmabigscreensuite.couchloomcast.testing.FakeMicrophone
import io.github.plasmabigscreensuite.couchloomcast.testing.FakeVoiceSocket
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** One turn on a virtual clock, with a scripted TV and microphone. */
@OptIn(ExperimentalCoroutinesApi::class)
class VoiceSessionTest {
    private class Turn(val scope: TestScope, val text: String? = null, destination: Destination = Destination.Tv, val mic: FakeMicrophone = FakeMicrophone(), previous: Job? = null) {
        var ui = VoiceUi(transcript = "from before", response = "from before", problem = Problem(Problem.Code.Busy))
        val sockets = mutableListOf<FakeVoiceSocket>()
        val tv get() = sockets.last()
        val lines = mutableListOf<String>()
        var accepted = 0
        val s = VoiceSession(scope.backgroundScope, { scope.currentTime }, text, destination, newConversation = false,
            { FakeVoiceSocket(it).also(sockets::add) }, mic, { ui = it(ui) }, { accepted++ }, lines::add)

        init { s.start(previous); scope.runCurrent() }

        fun pass(ms: Long) { scope.advanceTimeBy(ms); scope.runCurrent() }
        /** Someone speaks for [ms], in real time. */
        fun speak(ms: Int) = repeat(ms / 20) { mic.hear(); pass(20) }
        fun open() { tv.open(); scope.runCurrent() }
        fun fixture(name: String) { tv.fixture(name); scope.runCurrent() }
        fun say(message: String) { tv.say(message); scope.runCurrent() }
        fun drop(code: Int? = null, http: Int? = null) { tv.drop(code, http); scope.runCurrent() }
        fun tapped() = apply { s.release(); scope.runCurrent() }
        /** A tap the TV has accepted. */
        fun listening() = apply { tapped(); open(); fixture("ready-listening") }
        fun held() = apply { open(); speak(400); fixture("ready-listening") }
        fun numbers() = tv.audio.map(FakeMicrophone::number)
        val said get() = tv.types.joinToString(",")
        val failure get() = ui.problem.also { assertEquals(Phase.Failed, ui.phase) }
    }

    private fun turn(block: TestScope.() -> Unit) = runTest { block() }

    // ---- the contract's flows --------------------------------------------------------------------

    /** Both sides of `voice/flows/[name].json`: what the phone sends is checked, what the TV sends is played to it. */
    private fun TestScope.replay(name: String, after: (Turn) -> Unit = {}): Turn {
        val steps = Fixtures.voice("flows/$name.json").jsonArray.map { it.jsonObject }
        val mic = FakeMicrophone()
        lateinit var t: Turn
        var previous: Job? = null
        val ids = mutableListOf<String>()
        steps.forEachIndexed { i, step ->
            val at = "step $i of $name"
            val message = step["message"]?.jsonObject
            val type = message?.get("type")?.jsonPrimitive?.content
            if (step["from"]!!.jsonPrimitive.content == "tv") {
                if (message != null) t.say(message.toString()) else t.drop(step["close"]!!.jsonPrimitive.int)
            } else if (type == null) {
                val bytes = step["binary_bytes"]!!.jsonPrimitive.int
                val before = t.tv.audio.sumOf { it.size }
                t.speak(bytes / Speech.BYTES_PER_MS)
                assertEquals(at, before + bytes, t.tv.audio.sumOf { it.size })
            } else if (type == "start") {
                t = Turn(this, message["text"]?.jsonPrimitive?.content, Destination.entries.first { it.wire == message["destination"]!!.jsonPrimitive.content }, mic, previous)
                previous = t.s.gone
                if (message["mode"]?.jsonPrimitive?.content == "tap") t.tapped() else t.pass(400)
                t.open()
                val sent = t.tv.messages.single()
                assertEquals(at, message - "command_id", sent - "command_id")
                ids += sent["command_id"]!!.jsonPrimitive.content
            } else {
                if (type == "cancel") t.s.cancel() else { t.s.release(); t.s.finish() }
                t.pass(VoiceSession.TAIL_MS)
                assertEquals(at, message, t.tv.messages.last())
            }
            after(t)
        }
        assertEquals("an id for each turn", ids.size, ids.distinct().size)
        assertTrue(t.s.over && t.s.gone.isCompleted)
        assertFalse(mic.open)
        return t
    }

    @Test fun tap() = turn {
        val t = replay("tap")
        assertEquals(Phase.Done, t.ui.phase)
        assertEquals("turn off the hallway light", t.ui.transcript)
        assertEquals("Turned off the light", t.ui.response)
        assertTrue(t.ui.transcriptFinal)
        assertNull(t.ui.followUpUntil)
        assertEquals(1, t.accepted)
    }

    @Test fun hold() = turn {
        val phases = mutableListOf<Phase>()
        val t = replay("hold") { phases += it.ui.phase }
        assertEquals(listOf(Phase.Connecting, Phase.Listening, Phase.Processing, Phase.Done), phases.distinct() - Phase.Responding)
        assertEquals("start,audio_end", t.said)
    }

    @Test fun text() = turn {
        val t = replay("text")
        assertEquals(Phase.Done, t.ui.phase)
        assertEquals("Turned off the light", t.ui.response)
        assertEquals("the microphone has nothing to do with it", 0, t.mic.opens)
    }

    @Test fun followUp() = turn {
        var reply: Long? = null
        val t = replay("follow-up") { it.ui.followUpUntil?.let { until -> if (reply == null) reply = until - currentTime } }
        assertEquals(30_000L, reply)
        assertEquals("the microphone opens for each press only", 2, t.mic.opens)
        assertNull(t.ui.followUpUntil)
    }

    @Test fun cancel() = turn { assertEquals(Phase.Idle, replay("cancel").ui.phase) }

    @Test fun busy() = turn { assertEquals(Problem(Problem.Code.Busy), replay("busy").failure) }

    @Test fun revoke() = turn { assertEquals(Problem(Problem.Code.Revoked), replay("revoke").failure) }

    // ---- tap, hold and the first word ----------------------------------------------------------------

    @Test fun recordsFromThePressAndSendsTheFirstWordFirst() = turn {
        val t = Turn(this)
        assertTrue("before anything is known of the TV", t.mic.open)
        assertEquals(Phase.Connecting, t.ui.phase)
        assertEquals("nothing left of the turn before", listOf(null, null, null), listOf(t.ui.transcript, t.ui.response, t.ui.problem))
        t.speak(100)
        t.tapped()
        t.speak(300)
        t.open()
        t.speak(200)
        assertEquals("not before the TV is ready", 0, t.tv.audio.size)
        t.fixture("ready-listening")
        t.speak(100)
        assertEquals("everything since the press, in order", (0 until 35).toList(), t.numbers())
        assertTrue(t.tv.audio.all { it.size == 640 })
        assertEquals("tap", t.tv.messages.single()["mode"]!!.jsonPrimitive.content)
    }

    @Test fun aPressBecomesAHoldAtFourHundredMilliseconds() = turn {
        val short = Turn(this).apply { open(); pass(399); tapped() }
        assertEquals("tap", short.tv.messages.single()["mode"]!!.jsonPrimitive.content)
        assertFalse(short.ui.hold)
        val long = Turn(this).apply { open(); pass(399) }
        assertEquals("undecided, so nothing is said yet", 0, long.tv.sent.size)
        long.pass(1)
        assertEquals("hold", long.tv.messages.single()["mode"]!!.jsonPrimitive.content)
        assertTrue(long.ui.hold)
    }

    @Test fun lettingGoKeepsTheLastSyllable() = turn {
        val t = Turn(this).held()
        t.speak(200)
        t.s.release()
        assertFalse(t.ui.hold)
        t.speak(180)
        assertEquals("start", t.said)
        t.pass(20)
        assertEquals("start,audio_end", t.said)
        assertFalse(t.mic.open)
        assertEquals((0 until 39).toList(), t.numbers())
        assertEquals("the end comes after all of the sound", t.tv.messages.last(), t.tv.sent.last())
        assertEquals(Phase.Processing, t.ui.phase)
        t.s.release(); t.s.finish(); t.pass(1_000)
        assertEquals("once", "start,audio_end", t.said)
    }

    @Test fun aSecondTapSendsWhatWasSaid() = turn {
        val t = Turn(this).listening()
        t.speak(100)
        t.s.finish(); t.s.release(); t.pass(VoiceSession.TAIL_MS)
        assertEquals("start,audio_end", t.said)
    }

    @Test fun lettingGoBeforeTheTvIsReadyLosesNothing() = turn {
        val t = Turn(this)
        t.speak(500)
        t.s.release()
        t.speak(200)
        assertFalse(t.mic.open)
        t.open()
        t.pass(500)
        t.fixture("ready-listening")
        assertEquals((0 until 35).toList(), t.numbers())
        assertEquals("start,audio_end", t.said)
        assertEquals(Phase.Processing, t.ui.phase)
    }

    /** The recorder's thread hands sound over while the end is on its way: it comes after that sound, not in between. */
    @Test fun theEndDoesNotOvertakeTheLastSound() = turn {
        val t = Turn(this).listening()
        t.s.finish()
        advanceTimeBy(VoiceSession.TAIL_MS)
        t.mic.hear(3); runCurrent()
        assertEquals(listOf(0, 1, 2), t.numbers())
        assertEquals("audio_end", t.tv.types.last())
        assertEquals(t.tv.messages.last(), t.tv.sent.last())
        val early = Turn(this).tapped()
        early.s.finish()
        advanceTimeBy(VoiceSession.TAIL_MS)
        early.mic.hear(3); runCurrent()
        early.open(); early.fixture("ready-listening")
        assertEquals(listOf(0, 1, 2), early.numbers())
    }

    @Test fun soundFromARecorderThatIsStillStoppingIsNoFault() = turn {
        lateinit var to: Microphone.Listener
        val socket = mutableListOf<FakeVoiceSocket>()
        var ui = VoiceUi()
        val s = VoiceSession(backgroundScope, { currentTime }, null, Destination.Tv, false, { FakeVoiceSocket(it).also(socket::add) },
            { l -> to = l; Microphone.Recording { } }, { ui = it(ui) }, {}, {})
        s.start(null); s.release(); runCurrent()
        socket.single().open(); socket.single().fixture("ready-listening"); runCurrent()
        s.finish(); advanceTimeBy(VoiceSession.TAIL_MS); runCurrent()
        to.audio(ByteArray(640)); runCurrent()
        assertEquals(Phase.Processing, ui.phase)
        assertEquals(0, socket.single().audio.size)
    }

    @Test fun aHoldEndsAtTheTvsLimit() = turn {
        val t = Turn(this).held()
        t.speak(30_000 - 400 - 20)
        assertTrue(t.mic.open)
        t.speak(20)
        assertFalse(t.mic.open)
        assertEquals("what was said is sent, not dropped", "start,audio_end", t.said)
        assertEquals(30_000 / 20, t.tv.audio.size)
        t.s.release(); t.pass(500)
        assertEquals("start,audio_end", t.said)
    }

    @Test fun aTapThatNobodyEndsStopsBeforeTheTvRefusesMore() = turn {
        val t = Turn(this).listening()
        t.speak(73_000)
        assertFalse(t.mic.open)
        assertEquals("audio_end", t.tv.types.last())
        assertEquals(73_000 / 20, t.tv.audio.size)
    }

    // ---- what the TV says ------------------------------------------------------------------------

    @Test fun theTvEndsTheSpeechAndTheRecorderStopsAtOnce() = turn {
        val t = Turn(this).listening()
        t.fixture("transcript-partial")
        assertEquals("turn off the", t.ui.transcript)
        assertFalse(t.ui.transcriptFinal)
        t.say("""{"type":"state","state":"listening"}""")
        assertTrue(t.mic.open)
        t.fixture("state")
        assertFalse(t.mic.open)
        assertEquals(Phase.Processing, t.ui.phase)
        t.say("""{"type":"state","state":"responding"}""")
        assertEquals(Phase.Responding, t.ui.phase)
        t.s.finish(); t.pass(500)
        assertEquals("the TV knows already", "start", t.said)
    }

    @Test fun whatThisAppDoesNotKnowIsIgnored() = turn {
        val t = Turn(this).tapped()
        t.open()
        t.fixture("state")
        assertEquals("nothing before ready", Phase.Connecting, t.ui.phase)
        t.say("""{"type":"ready","state":"listening","colour":"blue"}""")
        for (m in listOf("""{"type":"weather"}""", "not json", "[]")) t.say(m)
        t.fixture("ready-listening")
        assertEquals(Phase.Listening, t.ui.phase)
        assertEquals("accepted once", 1, t.accepted)
    }

    @Test fun aResultWithoutTextKeepsWhatCameBefore() = turn {
        val t = Turn(this).listening()
        t.fixture("transcript-final"); t.fixture("response")
        val answer = t.ui.response
        t.say("""{"type":"result","transcript":"","follow_up":true}""")
        assertEquals("turn off the hallway light", t.ui.transcript)
        assertEquals(answer, t.ui.response)
        assertNull("it gave no time to answer", t.ui.followUpUntil)
        assertTrue("the phone closes its end too", t.tv.closed)
        // Whatever still comes changes nothing.
        t.fixture("error-busy"); t.open()
        assertEquals(Phase.Done, t.ui.phase)
    }

    /** Some platforms can't read the close code, so the message alone has to be enough. */
    @Test fun theReasonOfACancelledTurnIsInTheMessage() = turn {
        for ((reason, code) in listOf("tv" to Problem.Code.StoppedOnTv, "locked" to Problem.Code.Locked, "revoked" to Problem.Code.Revoked,
            "permission" to Problem.Code.NotAllowed, "shutdown" to Problem.Code.TvShutDown)) {
            val t = Turn(this).listening().apply { say("""{"type":"cancelled","reason":"$reason"}"""); drop() }
            assertEquals(reason, Problem(code), t.failure)
            assertFalse(t.mic.open)
        }
        for ((name, code) in listOf("cancelled-revoked" to Problem.Code.Revoked, "cancelled-permission" to Problem.Code.NotAllowed)) {
            assertEquals(name, Problem(code), Turn(this).listening().apply { fixture(name) }.failure)
        }
        val sent = Turn(this).listening().apply { fixture("state"); fixture("cancelled-tv") }
        assertEquals(Problem(Problem.Code.StoppedOnTv, actionMayHaveRun = true), sent.failure)
    }

    @Test fun errorsSayWhetherSomethingMayHaveHappened() = turn {
        val t = Turn(this).listening()
        t.fixture("state"); t.fixture("error-assist-gone")
        assertEquals(Problem(Problem.Code.AssistGone, actionMayHaveRun = true), t.failure)
        assertEquals(Problem(Problem.Code.NoSpeech), Turn(this).listening().apply { fixture("error-no-speech") }.failure)
    }

    // ---- everything that stops it -----------------------------------------------------------------

    @Test fun cancellingIsImmediateAndNothingFollows() = turn {
        val t = Turn(this).listening()
        t.speak(100)
        t.s.cancel()
        assertFalse(t.mic.open)
        assertEquals(Phase.Idle, t.ui.phase)
        assertEquals("start,cancel", t.said)
        val sent = t.tv.sent.size
        t.mic.hear(5); t.s.release(); t.s.finish(); t.s.cancel(); t.s.fail(Problem.Code.MicPermission); t.pass(5_000)
        assertEquals(sent, t.tv.sent.size)
        assertEquals(Phase.Idle, t.ui.phase)
        assertTrue("a TV that does not close is not waited for", t.tv.aborted && t.s.gone.isCompleted)
    }

    @Test fun cancellingTheAnswerIsToldToTheTv() = turn {
        val t = Turn(this, "what is on").apply { open(); fixture("ready-processing") }
        t.s.cancel()
        assertEquals("start,cancel", t.said)
        t.fixture("cancelled-client"); t.drop(1000); t.pass(3_000)
        assertEquals(Phase.Idle, t.ui.phase)
        assertFalse(t.tv.aborted)
        val other = Turn(this, "what is on").apply { open(); fixture("cancelled-client") }
        assertEquals("the TV's word for it is the same", Phase.Idle, other.ui.phase)
    }

    @Test fun cancellingBeforeTheTvKnowsLeavesNoTrace() = turn {
        val t = Turn(this)
        t.s.cancel(); runCurrent()
        assertTrue("the try to connect ends", t.tv.aborted)
        t.open()
        assertEquals("nothing is started late", 0, t.tv.sent.size)
        val open = Turn(this).apply { open() }
        open.s.cancel()
        assertEquals("no start, so nothing to cancel", 0, open.tv.sent.size)
        assertTrue(open.tv.closed)
    }

    @Test fun theNextTurnWaitsUntilTheTvLetGoOfThisOne() = turn {
        val first = Turn(this).listening()
        first.s.cancel()
        val second = Turn(this, mic = first.mic, previous = first.s.gone)
        assertTrue("it records meanwhile", second.mic.open)
        assertEquals(0, second.sockets.size)
        second.s.cancel()
        val third = Turn(this, "and this", previous = second.s.gone)
        assertEquals("also when one between them never got to the TV", 0, third.sockets.size)
        first.drop(1000)
        assertEquals(0, second.sockets.size)
        assertEquals(1, third.sockets.size)
    }

    @Test fun aLostConnectionWhileListeningMeansNothingWasAsked() = turn {
        val t = Turn(this).listening()
        t.speak(100)
        t.drop()
        assertEquals(Problem(Problem.Code.ConnectionLost), t.failure)
        assertFalse(t.mic.open)
        t.pass(60_000)
        assertEquals("never sent again", 1, t.sockets.size)
    }

    @Test fun aLostConnectionAfterTheSpeechMeansItMayHaveHappened() = turn {
        val released = Turn(this).listening().apply { s.finish(); pass(VoiceSession.TAIL_MS); drop() }
        assertEquals(Problem(Problem.Code.ConnectionLost, actionMayHaveRun = true), released.failure)
        val heard = Turn(this).listening().apply { fixture("state"); drop() }
        assertEquals(Problem(Problem.Code.ConnectionLost, actionMayHaveRun = true), heard.failure)
        val typed = Turn(this, "lights off").apply { open(); drop() }
        assertEquals(Problem(Problem.Code.ConnectionLost, actionMayHaveRun = true), typed.failure)
    }

    @Test fun theTvsCloseCodesSayWhyWhenNoMessageDid() = turn {
        for ((code, problem) in listOf(1001 to Problem.Code.TvShutDown, 4401 to Problem.Code.Revoked, 4403 to Problem.Code.NotAllowed, 4409 to Problem.Code.Stalled,
            1008 to Problem.Code.Internal, 4408 to Problem.Code.Internal, 1000 to Problem.Code.ConnectionLost)) {
            assertEquals("$code", Problem(problem), Turn(this).listening().apply { drop(code) }.failure)
        }
    }

    @Test fun aRefusedSocketSaysWhy() = turn {
        for ((http, problem) in listOf(null to Problem.Code.Offline, 401 to Problem.Code.Revoked, 403 to Problem.Code.NotAllowed, 404 to Problem.Code.Unsupported,
            429 to Problem.Code.RateLimited, 503 to Problem.Code.Internal)) {
            val t = Turn(this).tapped().apply { drop(http = http) }
            assertEquals("$http", Problem(problem), t.failure)
            assertTrue(t.s.gone.isCompleted)
        }
    }

    @Test fun aTvThatIsNotReadyWithinTwoSecondsOfSpeechDidNotAnswer() = turn {
        for (open in listOf(false, true)) {
            val t = Turn(this).tapped().apply { if (open) open(); speak(2_000) }
            assertEquals("a full buffer is still whole", Phase.Connecting, t.ui.phase)
            t.speak(20)
            assertEquals("rather than drop the first words", Problem(Problem.Code.Offline), t.failure)
            assertFalse(t.mic.open)
            assertEquals("no speech without its beginning", 0, t.tv.audio.size)
            assertTrue(if (open) t.tv.closed && t.said == "start,cancel" else t.tv.aborted)
        }
        val whole = Turn(this).tapped().apply { open(); speak(2_000); fixture("ready-listening") }
        assertEquals((0 until 100).toList(), whole.numbers())
    }

    @Test fun everyWaitHasAnEnd() = turn {
        val unreachable = Turn(this, "lights off").apply { pass(8_000) }
        assertEquals("nothing was sent", Problem(Problem.Code.Offline), unreachable.failure)
        val silent = Turn(this, "lights off").apply { open(); pass(10_000) }
        assertEquals(Problem(Problem.Code.Timeout, actionMayHaveRun = true), silent.failure)
        assertEquals("start,cancel", silent.said)
        val typed = Turn(this, "lights off").apply { open(); fixture("ready-processing"); pass(VoiceSession.ANSWER_WAIT_MS) }
        assertEquals(Problem(Problem.Code.Timeout, actionMayHaveRun = true), typed.failure)
        val released = Turn(this).listening().apply { s.finish(); pass(VoiceSession.TAIL_MS); pass(VoiceSession.ANSWER_WAIT_MS) }
        assertEquals(Problem(Problem.Code.Timeout, actionMayHaveRun = true), released.failure)
        val heard = Turn(this).listening().apply { fixture("state"); pass(VoiceSession.ANSWER_WAIT_MS) }
        assertEquals(Problem(Problem.Code.Timeout, actionMayHaveRun = true), heard.failure)
        val unanswered = Turn(this).tapped().apply { open(); s.finish(); pass(10_200) }
        assertEquals("the speech was never sent", Problem(Problem.Code.Offline), unanswered.failure)
    }

    @Test fun speechThatCannotGetOutIsNotSentLate() = turn {
        val t = Turn(this).listening()
        t.tv.waiting = VoiceSession.WAITING_MAX
        t.speak(20)
        assertEquals("three seconds may wait", Phase.Listening, t.ui.phase)
        t.tv.waiting++
        t.speak(20)
        assertEquals(Problem(Problem.Code.Stalled), t.failure)
        assertTrue("not queued behind what waits", t.tv.aborted)
        assertFalse(t.mic.open)
        // The same while the start buffer goes out, and while the last frames do.
        val early = Turn(this).tapped().apply { speak(200); open(); tv.waiting = VoiceSession.WAITING_MAX + 1; fixture("ready-listening") }
        assertEquals(Problem(Problem.Code.Stalled), early.failure)
        assertEquals("it stops at the first", 1, early.tv.audio.size)
        val late = Turn(this).listening()
        late.s.finish(); late.tv.waiting = VoiceSession.WAITING_MAX + 1
        advanceTimeBy(VoiceSession.TAIL_MS); late.mic.hear(3); runCurrent()
        assertEquals(Problem(Problem.Code.Stalled), late.failure)
        assertFalse("half a sentence is not a request", "audio_end" in late.tv.types)
    }

    @Test fun aPhoneThatStopsForTwoSecondsLosesTheTurnNotAWord() = turn {
        val t = Turn(this).listening()
        t.mic.hear(200); runCurrent()
        assertEquals(Problem(Problem.Code.Stalled), t.failure)
        assertFalse(t.mic.open)
    }

    @Test fun theMicrophoneEndsByItself() = turn {
        for ((why, code) in listOf(Microphone.End.DENIED to Problem.Code.MicPermission, Microphone.End.FAILED to Problem.Code.MicUnavailable, Microphone.End.TAKEN to Problem.Code.MicInterrupted)) {
            val t = Turn(this).listening()
            t.speak(100); t.mic.end(why); runCurrent()
            assertEquals(Problem(code), t.failure)
            assertEquals("what was said until then is no request", "start,cancel", t.said)
            // Once the speech is over it does not matter any more.
            val later = Turn(this).listening().apply { fixture("state"); mic.end(why); pass(1) }
            assertEquals(Phase.Processing, later.ui.phase)
        }
    }

    @Test fun aRecorderThatGivesNothingIsBroken() = turn {
        val t = Turn(this).listening()
        t.speak(1_000); t.pass(1_900)
        assertEquals(Phase.Listening, t.ui.phase)
        t.pass(200)
        assertEquals(Problem(Problem.Code.MicUnavailable), t.failure)
    }

    // ---- what is shown and logged -------------------------------------------------------------------

    @Test fun theLevelIsTheSpeechAndGoesAwayWithIt() = turn {
        lateinit var to: Microphone.Listener
        val levels = mutableListOf<Float>()
        var ui = VoiceUi()
        val s = VoiceSession(backgroundScope, { currentTime }, null, Destination.Tv, false, { FakeVoiceSocket(it) }, { l -> to = l; Microphone.Recording { } },
            { ui = it(ui); levels += ui.level }, {}, {})
        advanceTimeBy(1_000)
        s.start(null)
        repeat(50) { to.audio(ByteArray(640) { i -> if (i % 2 == 1) 0x20 else 0 }); advanceTimeBy(20); runCurrent() }
        assertTrue("${ui.level}", ui.level > 0.9f)
        assertTrue("ten a second are enough for the eye: ${levels.count { it > 0 }}", levels.count { it > 0 } <= 13)
        s.cancel()
        assertEquals(0f, ui.level)
    }

    @Test fun oneLineSaysHowItWentAndNeverWhatWasSaid() = turn {
        val t = Turn(this)
        t.speak(100); t.tapped(); t.speak(60); t.open(); t.speak(40); t.fixture("ready-listening"); t.speak(100)
        t.tv.waiting = 640; t.speak(20)
        t.fixture("state"); t.pass(500); t.fixture("transcript-final"); t.pass(300); t.fixture("response"); t.fixture("result")
        assertEquals("microphone to tv: result; tap, recording 0 ms, open 160 ms, ready 200 ms, sound_out 200 ms, speech_end 320 ms, transcript 820 ms, " +
            "response 1120 ms, over 1120 ms, sent 10240 bytes, at most 20 ms waiting", t.lines.single())
        val typed = Turn(this, "a secret").apply { open(); fixture("ready-processing"); fixture("result-silent") }
        assertEquals("text to tv: result; open 0 ms, ready 0 ms, over 0 ms, sent 0 bytes, at most 0 ms waiting", typed.lines.single())
        val failed = Turn(this, "a secret").apply { open(); fixture("error-busy") }
        assertTrue(failed.lines.single().startsWith("text to tv: Busy; "))
    }
}
