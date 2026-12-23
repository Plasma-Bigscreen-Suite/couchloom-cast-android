package io.github.plasmabigscreensuite.couchloomcast.update

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/** Short texts for the updates row and screen. */
object UpdateText {
    private val clock = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)
    private val day = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)

    /** "Checked today at 03:12", "Checked yesterday at 03:12", "Checked 19 Dec at 03:12" or "Not checked yet". */
    fun checked(last: Instant?, now: Instant, zone: ZoneId): String {
        last ?: return "Not checked yet"
        val at = last.atZone(zone)
        val days = ChronoUnit.DAYS.between(at.toLocalDate(), now.atZone(zone).toLocalDate())
        val whenText = when (days) {
            0L -> "today"
            1L -> "yesterday"
            else -> day.format(at)
        }
        return "Checked $whenText at ${clock.format(at)}"
    }

    /** The subtitle of the More row: the installed version and the state in a few words. */
    fun summary(u: UpdateUi, now: Instant, zone: ZoneId): String {
        val state = when {
            !u.enabled -> "Development build"
            u.phase == UpdateUi.Phase.CONFIRM -> "Update ready to install"
            u.available != null -> "Version ${u.available} available"
            else -> checked(u.lastCheck, now, zone)
        }
        return "Version ${u.installed}  ·  $state"
    }
}
