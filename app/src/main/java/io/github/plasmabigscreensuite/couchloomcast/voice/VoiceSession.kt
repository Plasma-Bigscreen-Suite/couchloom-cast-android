package io.github.plasmabigscreensuite.couchloomcast.voice

import io.github.plasmabigscreensuite.couchloomcast.core.CommandIds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject

/**
 * One turn: from the press (or the typed text) to the answer, on one socket of its own.
 *
 * The recorder starts with the press and the socket opens at the same time. Whether the press is a tap or a
 * hold shows after [TAP_MS], and the TV says when it is ready; what is said until then waits in a buffer and
 * goes first, so the first word is never lost. A turn that can't go on ends and says why. It is never sent again.
 *
 * Everything here runs on [scope]'s one thread; the recorder's and the network's calls are brought there.
 */
class VoiceSession(
    private val scope: CoroutineScope,
    private val now: () -> Long,
    /** The typed request; null: the person speaks. */
    private val text: String?,
    private val destination: Destination,
    private val newConversation: Boolean,
    private val connect: (VoiceSocket.Listener) -> VoiceSocket,
    private val microphone: Microphone?,
    private val show: ((VoiceUi) -> VoiceUi) -> Unit,
    /** The TV took the turn. */
    private val accepted: () -> Unit,
    /** One line when the turn is over: times and sizes, never what was said. */
    private val log: (String) -> Unit,
) {
    /** The turn is over for the person. Its socket may still be closing: [gone]. */
    var over = false
        private set
    /** Completes when the TV can take another socket from this phone. */
    val gone = Job()

    /** Speaking, and the person or the TV has not ended it yet. */
    val speaking get() = !over && text == null && !ended

    private val times = VoiceTimes(now)
    private var socket: VoiceSocket? = null
    private var opened = false
    private var started = false
    private var ready = false
    /** Null until the press turned out to be a tap (false) or a hold (true). */
    private var hold: Boolean? = null
    /** The person is done speaking; the last sound is still taken in. */
    private var ending = false
    /** Nothing more is recorded. */
    private var ended = false
    private var endSent = false
    private var limits = VoiceIn.Limits()

    private var recording: Microphone.Recording? = null
    private val frames = Channel<ByteArray>(FRAMES)
    private val early = ArrayDeque<ByteArray>()
    private var taken = 0L
    private var lastFrame = 0L
    private var lastLevel = 0L
    private var wait: Job? = null
    private val jobs = mutableListOf<Job>()
    private var previous: Job? = null

    /** [previous]: this phone's last turn, whose socket the TV must have let go of first. */
    fun start(previous: Job?) {
        this.previous = previous
        show { it.cleared(Phase.Connecting) }
        if (text == null) record()
        jobs += scope.launch {
            previous?.join()
            within(OPEN_WAIT_MS) { Problem(Problem.Code.Offline) }
            socket = connect(fromTv)
        }
    }

    // ---- the button -----------------------------------------------------------------------------

    private fun record() {
        // The end goes the way of the sound, so nothing the recorder handed over is overtaken by it.
        frames.receiveAsFlow().onEach(::take).onCompletion { if (it == null) { stopRecording(); end() } }.launchIn(scope).also { jobs += it }
        lastFrame = now()
        recording = microphone!!.open(fromMicrophone)
        jobs += scope.launch { delay(TAP_MS); if (hold == null) decide(hold = true) }
        jobs += scope.launch {
            while (true) {
                delay(WATCH_MS)
                if (!ended && now() - lastFrame > SILENT_MS) fail(Problem.Code.MicUnavailable)
            }
        }
    }

    private fun decide(hold: Boolean) {
        this.hold = hold
        times.mode = if (hold) "hold" else "tap"
        show { it.copy(hold = hold) }
        begin()
    }

    /** The button is let go: after a short press that was a tap, else the end of the speech. */
    fun release() {
        if (over) return
        when {
            hold == null -> decide(hold = false)
            hold == true && !ending -> { show { it.copy(hold = false) }; finish(TAIL_MS) }
        }
    }

    /** The person is done speaking. The recorder runs on for [tail]: people let go on their last syllable. */
    fun finish(tail: Long = TAIL_MS) {
        if (over || ending) return
        ending = true
        jobs += scope.launch { delay(tail); recording?.close(); frames.close() }
    }

    // ---- sound ----------------------------------------------------------------------------------

    private val fromMicrophone = object : Microphone.Listener {
        override fun started() { scope.launch { times.mark("recording") } }
        // Full only when this thread has not run for 2 s: then the speech has a hole and is of no use.
        override fun audio(frame: ByteArray) { frames.trySend(frame).let { if (it.isFailure && !it.isClosed) scope.launch { if (!ended) fail(Problem.Code.Stalled) } } }
        override fun ended(why: Microphone.End) {
            scope.launch {
                if (!ended) fail(when (why) {
                    Microphone.End.DENIED -> Problem.Code.MicPermission
                    Microphone.End.FAILED -> Problem.Code.MicUnavailable
                    Microphone.End.TAKEN -> Problem.Code.MicInterrupted
                })
            }
        }
    }

    private fun take(frame: ByteArray) {
        if (over || ended) return
        lastFrame = now()
        taken += frame.size
        if (now() - lastLevel >= LEVEL_MS) { lastLevel = now(); show { it.copy(level = Speech.level(frame)) } }
        if (ready) {
            transmit(frame)
            val seconds = if (hold == true) limits.holdSeconds else minOf(limits.listenSeconds + TAP_EXTRA_S, TAP_MAX_S)
            if (taken / Speech.BYTES_PER_MS >= seconds * 1000) finish(tail = 0)
        } else {
            // The TV did not answer. Going on would mean dropping what was said first.
            if (early.size == EARLY_FRAMES) return fail(Problem.Code.Offline)
            early += frame
        }
    }

    private fun transmit(frame: ByteArray) {
        val s = socket!!
        times.once("sound_out")
        s.send(frame)
        times.sent += frame.size
        times.queued = maxOf(times.queued, s.waiting)
        // Speech that arrives seconds late is no use to anyone, and half of it is worse: better say so now.
        if (s.waiting > WAITING_MAX) fail(Problem.Code.Stalled)
    }

    private fun stopRecording() {
        if (ended) return
        ended = true
        recording?.close(); recording = null
        frames.close()
        show { it.copy(level = 0f, hold = false) }
    }

    private fun end() {
        if (over || !ready || !ended || endSent) return
        endSent = true
        send(VoiceOut.audioEnd)
        times.mark("speech_end")
        show { it.copy(phase = Phase.Processing) }
        within(ANSWER_WAIT_MS) { Problem(Problem.Code.Timeout, actionMayHaveRun = true) }
    }

    // ---- the TV ----------------------------------------------------------------------------------

    private val fromTv = object : VoiceSocket.Listener {
        override fun opened() { scope.launch { if (!over) { opened = true; times.mark("open"); begin() } } }
        override fun message(text: String) { scope.launch { if (!over) VoiceIn.parse(text)?.let(::onMessage) } }
        override fun closed(code: Int?, http: Int?) { scope.launch { onClosed(code, http) } }
    }

    private fun begin() {
        if (over || started || !opened || (text == null && hold == null)) return
        started = true
        val id = CommandIds.new()
        send(if (text != null) VoiceOut.write(id, text, destination, newConversation) else VoiceOut.speak(id, hold!!, destination, newConversation))
        within(READY_WAIT_MS) { if (text == null) Problem(Problem.Code.Offline) else Problem(Problem.Code.Timeout, actionMayHaveRun = true) }
    }

    private fun onMessage(m: VoiceIn) {
        when (m.type) {
            "ready" -> if (started && !ready) onReady(m)
            "state" -> onState(m.state)
            "transcript" -> { if (m.final) times.once("transcript"); show { it.copy(transcript = m.text, transcriptFinal = m.final) } }
            "response" -> { times.once("response"); show { it.copy(response = m.text) } }
            "result" -> over("result") {
                it.copy(phase = Phase.Done, transcript = m.transcript?.ifEmpty { null } ?: it.transcript, transcriptFinal = true, response = m.response ?: it.response,
                    followUpUntil = if (m.followUp && m.replySeconds > 0) now() + (m.replySeconds * 1000).toLong() else null)
            }
            "cancelled" -> when (val code = VoiceProblems.cancelled(m.reason)) {
                null -> over("cancelled") { it.cleared(Phase.Idle) }
                else -> failed(Problem(code, mayHaveRun))
            }
            "error" -> failed(Problem(VoiceProblems.error(m.code, m.reason), m.actionMayHaveRun))
        }
    }

    private fun onReady(m: VoiceIn) {
        ready = true
        limits = m.limits
        times.mark("ready")
        accepted()
        if (text != null) {
            show { it.copy(phase = Phase.Processing) }
            return within(ANSWER_WAIT_MS) { Problem(Problem.Code.Timeout, actionMayHaveRun = true) }
        }
        wait?.cancel()
        show { it.copy(phase = Phase.Listening) }
        while (early.isNotEmpty() && !over) transmit(early.removeFirst())
        end()
    }

    private fun onState(state: String) {
        if (!ready || state == "listening") return
        // The TV heard the end of the speech, or was told: either way the microphone has no more to do.
        if (text == null && !endSent) {
            endSent = true
            times.mark("speech_end")
            within(ANSWER_WAIT_MS) { Problem(Problem.Code.Timeout, actionMayHaveRun = true) }
        }
        stopRecording()
        show { it.copy(phase = if (state == "responding") Phase.Responding else Phase.Processing) }
    }

    /** The request has left the phone whole, so the TV may act on it whatever happens to the connection. */
    private val mayHaveRun get() = if (text != null) started else endSent

    private fun onClosed(code: Int?, http: Int?) {
        socket = null
        if (!over) failed(Problem(if (opened) VoiceProblems.closed(code) else VoiceProblems.refused(http), mayHaveRun))
        gone.complete()
    }

    // ---- the end --------------------------------------------------------------------------------

    /**
     * Stops at once. The TV is told, so it drops what it heard; what the assistant already did stays done.
     */
    fun cancel() = stop("cancelled") { it.cleared(Phase.Idle) }

    /** The phone can't go on with the speech; like [cancel], but says why. */
    fun fail(code: Problem.Code) = stop(code.name) { it.copy(phase = Phase.Failed, problem = Problem(code, mayHaveRun)) }

    private fun stop(outcome: String, view: (VoiceUi) -> VoiceUi) {
        if (over) return
        if (started) send(VoiceOut.cancel)
        // Speech that waits to go out would hold up the cancel behind it.
        if (!endSent && (socket?.waiting ?: 0) > WAITING_MAX) socket?.abort()
        over(outcome, view)
    }

    private fun failed(problem: Problem) = over(problem.code.name) { it.copy(phase = Phase.Failed, problem = problem) }

    private fun over(outcome: String, view: (VoiceUi) -> VoiceUi) {
        over = true
        stopRecording()
        wait?.cancel()
        jobs.forEach { it.cancel() }
        early.clear()
        frames.cancel()
        show { view(it).copy(level = 0f, hold = false) }
        log("${if (text != null) "text" else "microphone"} to ${destination.wire}: $outcome; $times")
        val s = socket
        // The turn before this one may still be letting go.
        if (s == null) { scope.launch { previous?.join(); gone.complete() }; return }
        // Closing a try to connect politely would first let it reach the TV.
        if (opened) s.close() else s.abort()
        scope.launch { delay(CLOSE_WAIT_MS); if (socket != null) s.abort(); gone.complete() }
    }

    private fun send(message: JsonObject) { socket?.send(message.toString()) }

    /** Gives up with [problem] unless the turn gets further within [ms]; each step replaces the wait before it. */
    private fun within(ms: Long, problem: () -> Problem) {
        wait?.cancel()
        wait = scope.launch {
            delay(ms)
            // Not kept waiting any longer, but the TV is told in case it still is at it.
            if (started) send(VoiceOut.cancel)
            failed(problem())
        }
    }

    companion object {
        /** A press shorter than this is a tap. */
        const val TAP_MS = 400L
        /** Speech kept until the TV is ready: 2 s, what the TV takes in one go. */
        const val EARLY_FRAMES = 2_000 * Speech.BYTES_PER_MS / Speech.FRAME
        /** From the recorder to this thread, as many again. */
        private const val FRAMES = EARLY_FRAMES
        /** Recorded after the button is let go. */
        const val TAIL_MS = 200L
        /** Speech that may wait for the network: 3 s, the start buffer and a second more. */
        const val WAITING_MAX = 3_000L * Speech.BYTES_PER_MS
        private const val OPEN_WAIT_MS = 8_000L
        private const val READY_WAIT_MS = 10_000L
        /** A little longer than the TV gives a whole session, so its own reason wins. */
        const val ANSWER_WAIT_MS = 205_000L
        const val CLOSE_WAIT_MS = 2_000L
        private const val WATCH_MS = 500L
        /** A recorder that gives nothing for this long is broken. */
        const val SILENT_MS = 2_000L
        private const val LEVEL_MS = 100L
        /** After a tap the TV takes this much more than it listens for, and never more than [TAP_MAX_S]. */
        private const val TAP_EXTRA_S = 58.0
        private const val TAP_MAX_S = 88.0
    }
}

/** Nothing said, heard or answered. */
internal fun VoiceUi.cleared(phase: Phase) = copy(phase = phase, hold = false, level = 0f, transcript = null, transcriptFinal = false, response = null, followUpUntil = null, problem = null)

/** When what happened in one turn, in milliseconds after the press, and how much went out. For the log. */
class VoiceTimes(private val now: () -> Long) {
    private val began = now()
    private val marks = LinkedHashMap<String, Long>()
    var mode: String? = null
    var sent = 0L
    /** The most that waited for the network at any moment. */
    var queued = 0L

    fun mark(what: String) { marks[what] = now() - began }
    fun once(what: String) { if (what !in marks) mark(what) }

    override fun toString() = (listOfNotNull(mode) + marks.map { (k, v) -> "$k $v ms" } +
        listOf("over ${now() - began} ms", "sent $sent bytes", "at most ${queued / Speech.BYTES_PER_MS} ms waiting")).joinToString(", ")
}
