package io.github.plasmabigscreensuite.couchloomcast.core

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * What a mirror session aims for. Sizes are for landscape; a portrait screen uses the same box
 * turned. Rates are kilobits per second: [startKbps] is what the link begins with, [floorKbps] how
 * low the TV's bandwidth estimate may push it while the link is healthy ([MirrorRateControl]).
 */
enum class MirrorProfile(
    /** The contract's name for `POST /api/v1/mirror`, and the stored setting. */
    val id: String,
    val label: String,
    val summary: String,
    val longEdge: Int,
    val shortEdge: Int,
    val fps: Int,
    val startKbps: Int,
    val floorKbps: Int,
    val maxKbps: Int,
) {
    AUTO("auto", "Automatic", "Adapts to your network and phone", 1280, 720, 30, 4000, 2500, 8000),
    LOW_LATENCY("low_latency", "Low latency", "Up to 720p, for games and quick taps", 1280, 720, 30, 3000, 2000, 4000),
    BALANCED("balanced", "Balanced", "Up to 1080p at 30 frames a second", 1920, 1080, 30, 6000, 4000, 8000),
    HIGH("high", "High quality", "Up to 1080p at 60 frames a second", 1920, 1080, 60, 10000, 8000, 16000),
    ;

    companion object {
        fun of(id: String?): MirrorProfile = entries.firstOrNull { it.id == id } ?: AUTO
    }
}

/** What this phone's hardware encoders can do. */
interface EncoderAbility {
    /** A hardware encoder for [codec] (`H264`, `VP8`) exists. */
    fun hardware(codec: String): Boolean

    /** The hardware encoder for [codec] says it keeps up with this size and rate. */
    fun keepsUp(codec: String, width: Int, height: Int, fps: Int): Boolean
}

/** What a session really uses, after the phone's and the TV's limits. */
data class MirrorPlan(
    val profile: MirrorProfile,
    val longEdge: Int,
    val shortEdge: Int,
    val fps: Int,
    val startKbps: Int,
    val floorKbps: Int,
    val maxKbps: Int,
    /** Codecs to offer first, best first; every other codec stays in the offer after them. */
    val codecs: List<String>,
    val audio: Boolean = false,
) {
    /** What the profile's limits came to, for the mirror screen. */
    val summary: String get() = "${profile.label}: up to ${shortEdge}p, $fps frames a second"

    companion object {
        /** The TV's software VP8 and H.264 decoders are the only ones both sides share. */
        private val KNOWN = listOf("H264", "VP8")

        /**
         * [tv] is null for a receiver from before `capabilities.mirror`: it writes a fixed 30
         * frames a second to its player, so more is never sent to it.
         *
         * A hardware H.264 encoder goes first: at the same quality it needs about half of VP8's
         * bits, and the phone's processor stays free. Without one VP8 goes first, encoded in
         * software, which holds 720p at 30 and no more. Neither is forced: both stay in the offer
         * and the TV's answer decides.
         */
        fun of(profile: MirrorProfile, ability: EncoderAbility, tv: MirrorCapabilities?, audio: Boolean = false): MirrorPlan {
            val accepted = tv?.videoCodecs?.map { it.uppercase() }?.filter { it in KNOWN }.orEmpty().ifEmpty { KNOWN }
            val codecs = accepted.sortedBy { if (ability.hardware(it)) KNOWN.indexOf(it) else KNOWN.size - KNOWN.indexOf(it) + KNOWN.size }
            val best = codecs.first()
            val wantedFps = if (tv == null) min(profile.fps, BASE_FPS) else profile.fps
            val tries = listOf(
                Triple(profile.longEdge, profile.shortEdge, wantedFps),
                Triple(profile.longEdge, profile.shortEdge, BASE_FPS),
            )
            val (long, short, fps) = tries.firstOrNull { (l, s, f) -> ability.hardware(best) && ability.keepsUp(best, l, s, f) }
                ?: Triple(min(profile.longEdge, 1280), min(profile.shortEdge, 720), BASE_FPS)
            // A smaller picture than the profile's needs no more than what suits it.
            val limit = if (long < profile.longEdge) MirrorProfile.LOW_LATENCY.maxKbps * 3 / 2 else profile.maxKbps
            val maxKbps = min(profile.maxKbps, limit)
            return MirrorPlan(profile, long, short, fps, min(profile.startKbps, maxKbps), min(profile.floorKbps, maxKbps / 2), maxKbps, codecs, audio)
        }

        private const val BASE_FPS = 30
    }
}

/** Capture size: the shared content's aspect ratio inside the plan's box, never enlarged, even dimensions. */
object MirrorSizing {
    fun scale(width: Int, height: Int, longEdge: Int = 1280, shortEdge: Int = 720, reduce: Double = 1.0): Pair<Int, Int> {
        if (width <= 0 || height <= 0) return shortEdge to longEdge
        val fit = min(1.0, min(longEdge.toDouble() / max(width, height), shortEdge.toDouble() / min(width, height)))
        fun even(v: Int) = ((v * fit / reduce).roundToInt() / 2 * 2).coerceAtLeast(2)
        return even(width) to even(height)
    }
}
