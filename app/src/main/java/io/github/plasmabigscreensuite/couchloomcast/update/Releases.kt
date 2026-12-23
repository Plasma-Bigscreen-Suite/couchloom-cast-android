package io.github.plasmabigscreensuite.couchloomcast.update

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.Duration
import java.time.ZonedDateTime

/** One file attached to a GitHub release. */
@Serializable
data class ReleaseAsset(
    val name: String,
    @SerialName("browser_download_url") val url: String,
    val size: Long = 0,
)

/** The fields of GitHub's `releases/latest` answer the updater reads; everything else is ignored. */
@Serializable
data class Release(
    @SerialName("tag_name") val tag: String,
    val draft: Boolean = false,
    val prerelease: Boolean = false,
    val assets: List<ReleaseAsset> = emptyList(),
)

/** A newer release this app can install: its APK and the checksum list that covers it. */
data class Offer(val version: String, val versionCode: Long, val apk: ReleaseAsset, val sums: ReleaseAsset)

/** What the latest release means for the installed version. */
sealed interface Verdict {
    data class Newer(val offer: Offer) : Verdict
    data class UpToDate(val version: String) : Verdict
    /** The release can't be used (no signed APK, no checksums, a tag that is not vX.Y.Z). */
    data class Unusable(val reason: String) : Verdict
}

object Releases {
    private val json = Json { ignoreUnknownKeys = true; isLenient = false }

    /** The largest APK the updater will download (the release APK is about 27 MB). */
    const val MAX_APK_BYTES = 200L * 1024 * 1024

    fun parse(body: String): Release? = runCatching { json.decodeFromString(Release.serializer(), body) }.getOrNull()

    /**
     * The versionCode CI gives a tag: `vX.Y.Z` → X * 1000000 + Y * 1000 + Z (README, "Releases from
     * CI"). Null for anything else, including minor or patch numbers that would overflow into the next part.
     */
    fun versionCode(tag: String): Long? {
        val m = Regex("""v?(\d{1,4})\.(\d{1,3})\.(\d{1,3})""").matchEntire(tag) ?: return null
        val (major, minor, patch) = m.destructured
        return major.toLong() * 1_000_000 + minor.toLong() * 1_000 + patch.toLong()
    }

    /** Never offers a downgrade or the same version again: only a strictly larger versionCode is newer. */
    fun evaluate(release: Release, installedCode: Long): Verdict {
        if (release.draft || release.prerelease) return Verdict.Unusable("The latest release is not final yet.")
        val code = versionCode(release.tag) ?: return Verdict.Unusable("The latest release has no version number this app understands.")
        val version = release.tag.removePrefix("v")
        if (code <= installedCode) return Verdict.UpToDate(version)
        val apk = release.assets.firstOrNull { it.name == "couchloom-cast-$version.apk" }
            ?: return Verdict.Unusable("Version $version has no signed APK.")
        if (apk.size > MAX_APK_BYTES) return Verdict.Unusable("Version $version is larger than an update can be.")
        val sums = release.assets.firstOrNull { it.name == "SHA256SUMS" }
            ?: return Verdict.Unusable("Version $version has no checksum list.")
        return Verdict.Newer(Offer(version, code, apk, sums))
    }
}

/** Reads `sha256sum` output: `<64 hex>  ./name` or `<64 hex> *name`. */
object Sha256Sums {
    fun parse(text: String): Map<String, String> = text.lineSequence().mapNotNull { line ->
        val m = Regex("""^([0-9a-fA-F]{64}) [ *](?:\./)?(\S.*)$""").find(line.trimEnd()) ?: return@mapNotNull null
        m.groupValues[2] to m.groupValues[1].lowercase()
    }.toMap()
}

/** When the daily check should first run: the next 03:00 local time, so it lands overnight. */
object UpdateSchedule {
    const val HOUR = 3

    fun initialDelay(now: ZonedDateTime): Duration {
        var next = now.withHour(HOUR).withMinute(0).withSecond(0).withNano(0)
        if (!next.isAfter(now)) next = next.plusDays(1)
        return Duration.between(now, next)
    }
}

fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
