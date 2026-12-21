package io.github.plasmabigscreensuite.couchloomcast.core

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

object Positions {
    /** Position is not streamed; interpolate from position, position_at and rate (CONTRACT §6). */
    fun current(np: NowPlaying?, now: Instant): Double? {
        val p = np?.position ?: return null
        val at = np.positionAt?.let { parseInstant(it) } ?: return p
        val elapsed = (now.toEpochMilli() - at.toEpochMilli()) / 1000.0
        val raw = p + elapsed.coerceAtLeast(0.0) * np.rate
        val d = np.duration ?: return raw
        return raw.coerceIn(0.0, d)
    }

    fun fraction(np: NowPlaying?, now: Instant): Float {
        val d = np?.duration ?: return 0f
        if (d <= 0) return 0f
        return ((current(np, now) ?: 0.0) / d).toFloat().coerceIn(0f, 1f)
    }
}

fun parseInstant(s: String): Instant? = runCatching { Instant.parse(s) }.getOrNull()
    ?: runCatching { LocalDateTime.parse(s).atZone(ZoneId.of("UTC")).toInstant() }.getOrNull()

/** Interprets fixture/receiver local timestamps (with or without zone) in [zone]. */
fun parseLocal(s: String, zone: ZoneId): LocalDateTime? =
    runCatching { Instant.parse(s).atZone(zone).toLocalDateTime() }.getOrNull()
        ?: runCatching { LocalDateTime.parse(s) }.getOrNull()

object HistoryGroups {
    data class Group(val label: String, val rows: List<HistoryRow>)

    fun group(rows: List<HistoryRow>, today: LocalDate, zone: ZoneId): List<Group> {
        val byDay = rows.mapNotNull { r -> parseLocal(r.at, zone)?.let { it.toLocalDate() to r } }
            .sortedByDescending { it.second.at }
            .groupBy({ it.first }, { it.second })
        return byDay.entries.sortedByDescending { it.key }.map { (day, list) ->
            val label = when (day) {
                today -> "Today"
                today.minusDays(1) -> "Yesterday"
                else -> day.format(DateTimeFormatter.ofPattern("EEEE, MMM d", Locale.getDefault()))
            }
            Group(label, list)
        }
    }

    fun time(row: HistoryRow, zone: ZoneId): String =
        parseLocal(row.at, zone)?.format(DateTimeFormatter.ofPattern("h:mm a", Locale.US)) ?: ""

    fun relativeDay(row: HistoryRow, today: LocalDate, zone: ZoneId): String {
        val d = parseLocal(row.at, zone)?.toLocalDate() ?: return ""
        return when (d) {
            today -> "Today"
            today.minusDays(1) -> "Yesterday"
            else -> d.format(DateTimeFormatter.ofPattern("MMM d", Locale.getDefault()))
        }
    }
}

object Sizes {
    fun human(bytes: Long): String = when {
        bytes >= 1L shl 30 -> "%.1f GB".format(bytes / (1L shl 30).toDouble())
        bytes >= 1L shl 20 -> "%d MB".format(bytes / (1L shl 20))
        bytes >= 1L shl 10 -> "%d KB".format(bytes / (1L shl 10))
        else -> "$bytes B"
    }
}

/** Chunk plan for `PUT /api/v1/transfers/{id}?offset=n`. */
object Chunks {
    fun plan(size: Long, chunk: Long): List<LongRange> {
        require(chunk > 0) { "chunk must be positive" }
        if (size <= 0) return emptyList()
        return generateSequence(0L) { it + chunk }.takeWhile { it < size }
            .map { it until minOf(it + chunk, size) }.toList()
    }

    fun percent(sent: Long, size: Long): Int = if (size <= 0) 0 else ((sent * 100) / size).toInt().coerceIn(0, 100)
}

/** P13 rules: a single photo is sent alone; live follow only for the whole album; count-aware labels. */
object ImmichSelection {
    data class Plan(
        val assetIds: List<String>,
        val startIndex: Int,
        val liveAllowed: Boolean,
        val label: String,
    )

    fun plan(albumIds: List<String>, selected: Set<String>, kinds: Map<String, String> = emptyMap()): Plan? {
        val chosen = albumIds.filter { it in selected }
        if (chosen.isEmpty()) return null
        val whole = chosen.size == albumIds.size
        val allVideos = chosen.all { kinds[it] == "video" }
        val noun = when {
            allVideos -> if (chosen.size == 1) "video" else "videos"
            chosen.all { kinds[it] != "video" } -> if (chosen.size == 1) "photo" else "photos"
            else -> "items"
        }
        return Plan(chosen, 0, liveAllowed = whole, label = "Show ${chosen.size} $noun on TV")
    }
}

object Durations {
    fun short(seconds: Double?): String = if (seconds == null) "" else StartTime.format(seconds)
}
