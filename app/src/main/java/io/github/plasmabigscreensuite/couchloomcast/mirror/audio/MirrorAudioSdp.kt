package io.github.plasmabigscreensuite.couchloomcast.mirror.audio

/**
 * Opus settings for music in the mirror's SDP. libwebrtc encodes Opus as mono speech unless the
 * other side's description asks for more, and it has no other switch for it: the encoder follows
 * the `a=fmtp` line of the *answer* (RFC 7587), so [answer] is applied to the TV's answer before it
 * is set, and [offer] tells the TV that stereo is coming.
 */
object MirrorAudioSdp {
    const val BITRATE = 160_000

    /** The phone's offer as the TV gets it: stereo Opus is on its way. */
    fun offer(sdp: String): String = withOpus(sdp, mapOf("stereo" to "1", "sprop-stereo" to "1"))

    /** The TV's answer as the phone applies it: encode stereo at a music bitrate, without gaps on quiet passages. */
    fun answer(sdp: String): String = withOpus(sdp, mapOf("stereo" to "1", "maxaveragebitrate" to "$BITRATE", "usedtx" to "0"))

    /** Whether an answer takes the phone's audio: an audio section that is not rejected and receives. */
    fun accepted(answer: String): Boolean = sections(answer).any { s ->
        s.first().startsWith("m=audio ") && s.first().split(' ')[1] != "0" && "a=inactive" !in s && "a=sendonly" !in s
    }

    private fun withOpus(sdp: String, parameters: Map<String, String>): String =
        sections(sdp).joinToString("") { s ->
            (if (s.first().startsWith("m=audio ")) opus(s, parameters) else s).joinToString("") { "$it\r\n" }
        }

    private fun opus(section: List<String>, parameters: Map<String, String>): List<String> {
        val map = section.firstOrNull { it.startsWith("a=rtpmap:") && it.substringAfter(' ').startsWith("opus/", ignoreCase = true) } ?: return section
        val prefix = "a=fmtp:${map.removePrefix("a=rtpmap:").substringBefore(' ')} "
        val present = section.firstOrNull { it.startsWith(prefix) }
        val kept = present.orEmpty().removePrefix(prefix).split(';').map { it.trim() }.filter { it.isNotEmpty() && it.substringBefore('=') !in parameters }
        val line = prefix + (kept + parameters.map { (k, v) -> "$k=$v" }).joinToString(";")
        return if (present != null) section.map { if (it == present) line else it }
        else section.flatMap { if (it == map) listOf(it, line) else listOf(it) }
    }

    /** The session part, then one list of lines per `m=` section. */
    private fun sections(sdp: String): List<List<String>> {
        val out = mutableListOf<MutableList<String>>()
        for (line in sdp.lineSequence().map { it.trimEnd('\r') }.filter { it.isNotEmpty() }) {
            if (out.isEmpty() || line.startsWith("m=")) out += mutableListOf(line) else out.last() += line
        }
        return out
    }
}
