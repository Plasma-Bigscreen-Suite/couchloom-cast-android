package io.github.plasmabigscreensuite.couchloomcast.core

import kotlinx.serialization.json.JsonObject

/**
 * The phone's half of one mirror session's signalling (CONTRACT §10), without libwebrtc: what goes
 * to the TV and when, what the TV's messages ask of the peer connection, how far the link got, and
 * the words the phone shows when it ends. The device-only transport just carries these steps to
 * the native peer connection, so all of this runs in the JVM tests.
 *
 * Order on the wire: the offer (once its local description is set), then the host candidates
 * gathered so far and later ones as they come, then `candidate: null`. Candidates gathered before
 * the offer went out wait for it. The TV's answer is applied once; candidates from the TV that
 * arrive before it wait for it. [log] gets one line per step for logcat, never an address.
 */
class MirrorLink(
    private val send: (JsonObject) -> Boolean,
    /** Milliseconds on a clock that never steps back. */
    private val now: () -> Long = { System.nanoTime() / 1_000_000 },
    private val log: (String) -> Unit = {},
) {
    enum class Stage { PREPARING, OFFERED, ANSWERED, REACHED, CONNECTED, ENDED }

    /** What the peer connection or the service has to do next. */
    sealed interface Step {
        data class ApplyAnswer(val sdp: String) : Step
        data class AddCandidate(val candidate: String, val sdpMid: String?, val sdpMLineIndex: Int) : Step
        data object Connected : Step
        /** The live link failed. Call [lost] after [ms], unless the TV says first that it closed the mirror. */
        data class Wait(val ms: Long) : Step
        /** The link is back before that wait was over. */
        data object Resumed : Step
        data class End(val message: String) : Step
    }

    var stage = Stage.PREPARING
        private set
    private val pendingLocal = mutableListOf<JsonObject>()
    private var gatheringDone = false
    private var hostCandidates = 0
    private var skippedCandidates = 0
    private val pendingRemote = mutableListOf<Step.AddCandidate>()
    /** Since when nothing gets through, or null; it may recover. */
    private var brokenAt: Long? = null
    /** The live link failed and [lost] is due. */
    private var failing = false

    /** The local offer is set: send it, then whatever was gathered meanwhile. */
    fun offer(sdp: String): Step? {
        if (stage != Stage.PREPARING) return null
        val codecs = videoCodecs(sdp)
        log("offer: video codecs ${codecs.joinToString().ifEmpty { "none" }}")
        if (codecs.isEmpty()) return end(NO_CODEC)
        if (!send(MirrorSignals.offer(sdp))) return end(SOCKET_LOST)
        stage = Stage.OFFERED
        val queued = pendingLocal.toList().also { pendingLocal.clear() }
        if (queued.any { !send(it) }) return end(SOCKET_LOST)
        return if (gatheringDone) sendEnd() else null
    }

    /** A candidate the phone gathered. Only host candidates on the local network leave the phone. */
    fun localCandidate(candidate: String, sdpMid: String?, sdpMLineIndex: Int?): Step? {
        if (stage == Stage.ENDED) return null
        if (!MirrorSignals.isLocalHost(candidate)) { skippedCandidates++; return null }
        hostCandidates++
        val message = MirrorSignals.candidate(candidate, sdpMid, sdpMLineIndex)
        if (stage == Stage.PREPARING) { pendingLocal += message; return null }
        return if (send(message)) null else end(SOCKET_LOST)
    }

    fun gatheringComplete(): Step? {
        if (gatheringDone || stage == Stage.ENDED) return null
        gatheringDone = true
        log("gathered $hostCandidates host candidate(s), $skippedCandidates other(s) not sent")
        return if (stage == Stage.PREPARING) null else sendEnd()
    }

    private fun sendEnd(): Step? = if (send(MirrorSignals.endOfCandidates())) null else end(SOCKET_LOST)

    /** A `mirror_signal` from the TV, already matched to this session. */
    fun remote(signal: JsonObject): List<Step> {
        if (stage == Stage.ENDED) return emptyList()
        return when (val m = MirrorSignals.parse(signal)) {
            is MirrorSignals.Incoming.Answer -> {
                if (stage != Stage.OFFERED) return emptyList()  // one answer only
                stage = Stage.ANSWERED
                log("answer: video codecs ${videoCodecs(m.sdp).joinToString().ifEmpty { "none" }}")
                listOf(Step.ApplyAnswer(m.sdp)) + pendingRemote.toList().also { pendingRemote.clear() }
            }
            is MirrorSignals.Incoming.Candidate -> {
                val step = Step.AddCandidate(m.candidate, m.sdpMid, m.sdpMLineIndex)
                if (stage == Stage.OFFERED || stage == Stage.PREPARING) { pendingRemote += step; emptyList() } else listOf(step)
            }
            is MirrorSignals.Incoming.Problem -> {
                log("the TV ended the mirror: ${m.code}")
                listOf(end(m.message))
            }
            MirrorSignals.Incoming.EndOfCandidates, null -> emptyList()
        }
    }

    /** libwebrtc's ICE connection state, by name (`CHECKING`, `CONNECTED`, `FAILED`, ...). */
    fun ice(state: String): Step? {
        if (stage == Stage.ENDED) return null
        log("ICE $state")
        val back = follow(state)
        return when (state) {
            "CONNECTED", "COMPLETED" -> { if (stage < Stage.REACHED) stage = Stage.REACHED; back }
            "FAILED" -> if (stage == Stage.CONNECTED) fail() else end(noRoute())
            else -> null
        }
    }

    /** libwebrtc's peer connection state, by name: ICE and DTLS together. */
    fun connection(state: String): Step? {
        if (stage == Stage.ENDED) return null
        log("connection $state")
        val back = follow(state)
        return when (state) {
            "CONNECTED" -> if (stage == Stage.CONNECTED) back else { stage = Stage.CONNECTED; Step.Connected }
            "FAILED" -> when (stage) {
                Stage.CONNECTED -> fail()
                Stage.REACHED -> end(NOT_SECURED)
                else -> end(noRoute())
            }
            "CLOSED" -> end(TV_CLOSED)
            else -> null
        }
    }

    /**
     * Keeps the time of a break's first sign: ICE and the peer connection both report it, and then its failure.
     * [Step.Resumed] when a failed link is back.
     */
    private fun follow(state: String): Step? {
        if (state == "DISCONNECTED" || state == "FAILED") { if (brokenAt == null) brokenAt = now(); return null }
        if (state != "CONNECTED" && state != "COMPLETED") return null
        brokenAt = null
        return if (failing) Step.Resumed.also { failing = false } else null
    }

    /** How much longer a break may still be the TV closing the mirror. */
    private fun noticeWait(): Long = brokenAt?.let { it + NOTICE_WAIT_MS - now() } ?: NOTICE_WAIT_MS

    private fun fail(): Step? {
        if (failing) return null
        failing = true
        val left = noticeWait()
        return if (left > 0) Step.Wait(left) else lost()
    }

    /** The wait of [Step.Wait] is over and the TV said nothing. Null when the link is back or already ended. */
    fun lost(): Step? = if (failing && stage != Stage.ENDED) end(LINK_LOST) else null

    /**
     * The TV's state no longer has this mirror. Someone ended it there, unless the phone was out of
     * reach: then the TV gave it up because nothing arrived. The TV closes the video link before its
     * state says so, so a break that has only just begun is part of that.
     */
    fun gone(how: MirrorPresence.Gone): Step? {
        if (stage == Stage.ENDED) return null
        log("the TV no longer shows the mirror")
        return end(if (noticeWait() <= 0 || how == MirrorPresence.Gone.WHILE_AWAY) LINK_LOST else TV_CLOSED)
    }

    /** Why a link that is still not connected after the wait failed, from how far it got. */
    fun timeout(): Step.End = end(
        when (stage) {
            Stage.PREPARING -> PREPARE_FAILED
            Stage.OFFERED -> NO_ANSWER
            Stage.ANSWERED -> noRoute()
            else -> NOT_SECURED
        },
    )

    /** The transport could not go on ([reason] is already written for people). */
    fun failed(reason: String): Step.End = end(reason)

    private fun noRoute() = if (gatheringDone && hostCandidates == 0) NO_ADDRESS else NO_ROUTE

    private fun end(message: String): Step.End {
        stage = Stage.ENDED
        log("ended: $message")
        return Step.End(message)
    }

    companion object {
        /**
         * How long after the video link broke the TV's notice still means that the TV closed it. It is
         * 6 to 41 ms in practice, and a TV gives its own cleanup in between at most 5 s. One that gave
         * the phone up because nothing arrived says so much later (about 30 s).
         */
        const val NOTICE_WAIT_MS = 6_000L
        const val NO_CODEC = "This phone couldn’t offer a video format the TV can show."
        const val SOCKET_LOST = "Lost the connection to the TV. Mirroring stopped."
        const val PREPARE_FAILED = "Couldn’t prepare the video link."
        const val NO_ANSWER = "The TV didn’t answer. Mirroring stopped."
        /** The TV answered over the control connection (TCP), so it is there: only the video's UDP is stopped. */
        const val NO_ROUTE = "The TV answered, but video couldn’t get through. If your phone and TV are on different networks, allow UDP between them. A VPN on the phone can also block it."
        const val NO_ADDRESS = "Your phone has no local network address to share from. Connect it to the TV’s Wi-Fi."
        const val NOT_SECURED = "The video link to the TV couldn’t be secured."
        const val LINK_LOST = "The link to the TV was lost."
        const val TV_CLOSED = "The TV closed the mirror."
        const val ANSWER_REFUSED = "The TV’s answer couldn’t be used."

        /**
         * The video codecs an SDP offers, in order (retransmission and error correction are not
         * codecs). An `m=video` line with port 0 is a rejected section and offers nothing: that is
         * what libwebrtc writes when the sender has no codec for the section's direction.
         */
        fun videoCodecs(sdp: String): List<String> {
            val codecs = mutableListOf<String>()
            var inVideo = false
            for (line in sdp.lineSequence().map { it.trimEnd('\r') }) {
                if (line.startsWith("m=")) {
                    val parts = line.split(' ')
                    inVideo = parts[0] == "m=video" && parts.getOrNull(1) != "0"
                } else if (inVideo && line.startsWith("a=rtpmap:")) {
                    val name = line.substringAfter(' ').substringBefore('/').uppercase()
                    if (name !in NOT_CODECS && name !in codecs) codecs += name
                }
            }
            return codecs
        }

        private val NOT_CODECS = setOf("RTX", "RED", "ULPFEC", "FLEXFEC-03")
    }
}
