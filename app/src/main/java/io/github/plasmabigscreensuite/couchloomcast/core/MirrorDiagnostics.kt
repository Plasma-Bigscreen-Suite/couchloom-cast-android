package io.github.plasmabigscreensuite.couchloomcast.core

import java.util.Locale
import kotlin.math.roundToInt

/** One entry of WebRTC's statistics report: its type (`outbound-rtp`, …), id and members. */
data class MirrorStat(val type: String, val id: String, val members: Map<String, Any?>) {
    companion object {
        /** The app's own entry next to WebRTC's: `line` is [MirrorMeter.take]. */
        const val METER = "mirror-meter"
    }
}

/** The phone's side of a mirror at one moment. Null is not measured; counters run from the start. */
data class MirrorSample(
    /** Seconds. */
    val at: Double,
    val codec: String? = null,
    val encoder: String? = null,
    val width: Int? = null,
    val height: Int? = null,
    val sentWidth: Int? = null,
    val sentHeight: Int? = null,
    val captured: Long? = null,
    val encoded: Long? = null,
    val bytes: Long? = null,
    val packetsLost: Long? = null,
    val fractionLost: Double? = null,
    val jitter: Double? = null,
    val rtt: Double? = null,
    /** How many reports with a round trip the TV has sent: tells a new report from a repeated one. */
    val reports: Long? = null,
    val limitedBy: String? = null,
    /** Bits a second the encoder should make. */
    val target: Double? = null,
    /** The encoder's quantizers added up: low is fine detail, high is coarse. */
    val qpSum: Long? = null,
    /** [MirrorMeter.take]'s line. */
    val meter: String? = null,
) {
    companion object {
        /** Reads the video stream out of a statistics report; an audio stream next to it is not mixed in. */
        fun of(stats: List<MirrorStat>, at: Double): MirrorSample {
            fun video(type: String) = stats.firstOrNull { it.type == type && it.members["kind"] == "video" }?.members.orEmpty()
            val out = video("outbound-rtp")
            val remote = video("remote-inbound-rtp")
            val source = video("media-source")
            val codec = stats.firstOrNull { it.type == "codec" && it.id == out["codecId"] }?.members.orEmpty()
            return MirrorSample(
                at = at,
                codec = (codec["mimeType"] as? String)?.substringAfter('/'),
                encoder = out["encoderImplementation"] as? String,
                width = int(source["width"]), height = int(source["height"]),
                sentWidth = int(out["frameWidth"]), sentHeight = int(out["frameHeight"]),
                captured = long(source["frames"]), encoded = long(out["framesEncoded"]), bytes = long(out["bytesSent"]),
                packetsLost = long(remote["packetsLost"]), fractionLost = double(remote["fractionLost"]),
                jitter = double(remote["jitter"]), rtt = double(remote["roundTripTime"]),
                reports = long(remote["roundTripTimeMeasurements"]),
                limitedBy = out["qualityLimitationReason"] as? String,
                target = double(out["targetBitrate"]), qpSum = long(out["qpSum"]),
                meter = stats.firstOrNull { it.type == MirrorStat.METER }?.members?.get("line") as? String,
            )
        }

        private fun int(v: Any?) = (v as? Number)?.toInt()
        private fun long(v: Any?) = (v as? Number)?.toLong()
        private fun double(v: Any?) = (v as? Number)?.toDouble()
    }
}

/** The connection details panel: measured values, or [MISSING]. Nothing is estimated. */
object MirrorDetails {
    const val MISSING = "Not available"

    data class Row(val label: String, val value: String)
    data class Section(val title: String, val rows: List<Row>)

    /** [previous] is the sample before [now]: rates are what changed between the two. */
    fun sections(connection: String?, now: MirrorSample, previous: MirrorSample?, tv: MirrorTvStats?): List<Section> {
        fun rate(of: (MirrorSample) -> Long?) = rate(now, previous, of)
        val phone = Section("Phone", listOf(
            Row("Connection", words(connection)),
            Row("Video format", now.codec ?: MISSING),
            Row("Encoder", encoder(now.encoder)),
            Row("Captured size", size(now.width, now.height)),
            Row("Sent size", size(now.sentWidth, now.sentHeight)),
            Row("Captured", fps(rate { it.captured })),
            Row("Encoded", fps(rate { it.encoded })),
            Row("Bitrate", bitrate(rate { it.bytes }?.times(8))),
            Row("Bitrate asked for", bitrate(now.target)),
            Row("Compression", quantizer(now, previous)?.let { "$it (lower is sharper)" } ?: MISSING),
            Row("Packets lost", now.packetsLost?.toString() ?: MISSING),
            Row("Jitter", millis(now.jitter)),
            Row("Round trip", millis(now.rtt)),
            Row("Held back by", when (now.limitedBy) { null -> MISSING; "none" -> "Nothing"; "bandwidth" -> "Network"; "cpu" -> "Phone’s processor"; else -> words(now.limitedBy) }),
        ))
        val v = tv?.video
        val screen = Section("TV", listOf(
            Row("Decoder", listOfNotNull(v?.codec, v?.decoder).joinToString(", ").ifEmpty { MISSING }),
            Row("Picture size", size(v?.width, v?.height)),
            Row("Received", fps(v?.receivedFps)),
            Row("Decoded", fps(v?.decodedFps)),
            Row("Shown", fps(v?.presentedFps)),
            Row("Dropped", v?.dropped?.toString() ?: MISSING),
            Row("Waiting", v?.pending?.toString() ?: MISSING),
            Row("Longest pause", millis(v?.longestStall)),
            Row("Player keeps up", when (v?.renderer?.backpressure) { null -> MISSING; true -> "No"; false -> "Yes" }),
            Row("Player restarts", v?.renderer?.restarts?.toString() ?: MISSING),
            Row("Sound", words(tv?.audio?.state)),
        ))
        return listOf(phone, screen)
    }

    /**
     * One second in numbers for the log (`adb shell setprop log.tag.CouchloomMirror DEBUG`): no
     * names, no addresses, nothing of the screen. `?` is not measured. [wifiLock] is what the app
     * holds; whether Android applies it, only `dumpsys wifi` knows.
     */
    fun line(now: MirrorSample, previous: MirrorSample?, wifiLock: String): String {
        fun per(of: (MirrorSample) -> Long?) = rate(now, previous, of)?.roundToInt() ?: "?"
        return "second encoder=${now.encoder ?: "?"} size=${now.sentWidth ?: "?"}x${now.sentHeight ?: "?"} in=${per { it.captured }} encoded=${per { it.encoded }} " +
            "sent_kbps=${per { s -> s.bytes?.let { it * 8 / 1000 } }} qp_avg=${quantizer(now, previous) ?: "?"} limited=${now.limitedBy ?: "?"} " +
            "loss=${now.fractionLost ?: "?"} rtt_ms=${now.rtt?.let { (it * 1000).roundToInt() } ?: "?"} wifi_lock=$wifiLock ${now.meter.orEmpty()}".trimEnd()
    }

    /** What a counter grew by a second between two samples; null when that was not measured. */
    private fun rate(now: MirrorSample, previous: MirrorSample?, of: (MirrorSample) -> Long?): Double? {
        val a = previous?.let(of) ?: return null
        val b = of(now) ?: return null
        val seconds = now.at - previous.at
        return if (seconds <= 0 || b < a) null else (b - a) / seconds
    }

    /** The mean quantizer of the frames between two samples. */
    private fun quantizer(now: MirrorSample, previous: MirrorSample?): Int? {
        val frames = rate(now, previous) { it.encoded }?.takeIf { it > 0 } ?: return null
        return rate(now, previous) { it.qpSum }?.let { (it / frames).roundToInt() }
    }

    /** `c2.exynos.h264.encoder` is hardware; Android's own `c2.android.*` and WebRTC's libraries are not. */
    private fun encoder(name: String?): String {
        if (name == null) return MISSING
        val n = name.lowercase()
        val software = listOf("libvpx", "openh264", "c2.android.", "omx.google.").any { it in n }
        val hardware = !software && ("c2." in n || "omx." in n)
        return if (software) "Software ($name)" else if (hardware) "Hardware ($name)" else name
    }

    private fun words(v: String?) = v?.lowercase()?.replace('_', ' ')?.replaceFirstChar { it.uppercase() } ?: MISSING
    private fun size(w: Int?, h: Int?) = if (w == null || h == null) MISSING else "$w × $h"
    private fun fps(v: Double?) = if (v == null) MISSING else "${v.roundToInt()} frames a second"
    private fun millis(v: Double?) = if (v == null) MISSING else "${(v * 1000).roundToInt()} ms"
    private fun bitrate(v: Double?) = if (v == null) MISSING else String.format(Locale.ROOT, "%.1f Mbit/s", v / 1_000_000)
}
