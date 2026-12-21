package io.github.plasmabigscreensuite.couchloomcast.core

import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

/** Start-time handling for shared links: `t=734`, `t=734s`, `t=12m14s`, `start=734`, `#t=12:14`. */
object StartTime {
    private val hms = Regex("""^(?:(\d{1,3})h)?(?:(\d{1,4})m)?(?:(\d{1,6}(?:\.\d+)?)s?)?$""")
    private val clock = Regex("""^(?:(\d{1,3}):)?(\d{1,2}):(\d{2})$""")
    private const val MAX_SECONDS = 7.0 * 24 * 3600

    /** Parses one time value; returns null for anything that is not a plain non-negative time. */
    fun parse(raw: String?): Double? {
        val v = raw?.trim()?.lowercase() ?: return null
        if (v.isEmpty() || v.length > 16) return null
        clock.matchEntire(v)?.let { m ->
            val h = m.groupValues[1].ifEmpty { "0" }.toLong()
            val min = m.groupValues[2].toLong()
            val s = m.groupValues[3].toLong()
            if (s >= 60 || (m.groupValues[1].isNotEmpty() && min >= 60)) return null
            return bounded((h * 3600 + min * 60 + s).toDouble())
        }
        val m = hms.matchEntire(v) ?: return null
        if (m.groupValues.drop(1).all { it.isEmpty() }) return null
        val h = m.groupValues[1].ifEmpty { "0" }.toDouble()
        val min = m.groupValues[2].ifEmpty { "0" }.toDouble()
        val s = m.groupValues[3].ifEmpty { "0" }.toDouble()
        return bounded(h * 3600 + min * 60 + s)
    }

    private fun bounded(s: Double): Double? = if (s <= 0.0 || s > MAX_SECONDS) null else s

    /** Reads `t` or `start` from the query, then from the fragment (`#t=…`). */
    fun fromUrl(url: String): Double? {
        val uri = runCatching { URI(url) }.getOrNull() ?: return null
        val query = parseParams(uri.rawQuery)
        val frag = parseParams(uri.rawFragment)
        return sequenceOf(query["t"], query["start"], query["time_continue"], frag["t"], frag["start"])
            .firstNotNullOfOrNull { parse(it) }
    }

    fun parseParams(raw: String?): Map<String, String> {
        if (raw.isNullOrEmpty()) return emptyMap()
        return raw.split('&').mapNotNull { part ->
            val i = part.indexOf('=')
            if (i <= 0) return@mapNotNull null
            val k = decode(part.substring(0, i)) ?: return@mapNotNull null
            val v = decode(part.substring(i + 1)) ?: return@mapNotNull null
            k to v
        }.toMap()
    }

    private fun decode(s: String): String? =
        runCatching { URLDecoder.decode(s, StandardCharsets.UTF_8.name()) }.getOrNull()

    /** 734 -> "12:14", 2707 -> "45:07", 3723 -> "1:02:03". */
    fun format(seconds: Double?): String {
        if (seconds == null || seconds.isNaN() || seconds < 0) return "--:--"
        val total = seconds.toLong()
        val h = total / 3600
        val m = (total % 3600) / 60
        val s = total % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
    }
}

/** A validated outgoing link. */
data class SharedLink(val url: String, val host: String, val startTime: Double?)

object LinkValidator {
    const val MAX_URL_LENGTH = 2048
    private val urlPattern = Regex("""https?://[^\s<>"'`]+""", RegexOption.IGNORE_CASE)
    private val trailing = charArrayOf('.', ',', ';', ':', '!', '?', ')', ']', '}', '\'', '"', '»', '…')

    /** Extracts every http(s) link from shared text, deduplicated in order, each validated. */
    fun extract(text: String?): List<SharedLink> {
        if (text.isNullOrBlank()) return emptyList()
        val bounded = if (text.length > 16_384) text.substring(0, 16_384) else text
        return urlPattern.findAll(bounded)
            .map { trimTrailing(it.value) }
            .mapNotNull { validate(it) }
            .distinctBy { it.url }
            .take(20)
            .toList()
    }

    private fun trimTrailing(s: String): String {
        var out = s
        while (out.isNotEmpty() && out.last() in trailing) {
            // keep a closing paren that balances one inside the URL (wikipedia-style links)
            if (out.last() == ')' && out.count { it == '(' } >= out.count { it == ')' }) break
            out = out.dropLast(1)
        }
        return out
    }

    /** Returns a normalized link or null. Only http/https, a host, no embedded credentials, bounded length. */
    fun validate(raw: String): SharedLink? {
        val s = raw.trim()
        if (s.isEmpty() || s.length > MAX_URL_LENGTH) return null
        if (s.any { it.isWhitespace() || it.code < 0x20 }) return null
        val uri = runCatching { URI(s) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase() ?: return null
        if (scheme != "https" && scheme != "http") return null
        if (uri.rawUserInfo != null) return null
        val host = uri.host?.lowercase()?.trimEnd('.') ?: return null
        if (host.isEmpty() || host.length > 253) return null
        if (uri.port != -1 && (uri.port < 1 || uri.port > 65535)) return null
        return SharedLink(url = s, host = host, startTime = StartTime.fromUrl(s))
    }
}
