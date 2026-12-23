package io.github.plasmabigscreensuite.couchloomcast.update

import io.github.plasmabigscreensuite.couchloomcast.testing.MemoryPrefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime

/** Release parsing, version codes, the never-downgrade rule, checksum lists, the night schedule and the update texts. */
class ReleasesTest {
    private fun asset(name: String, size: Long = 1000) = ReleaseAsset(name, "https://github.com/x/releases/download/v/$name", size)
    private fun release(tag: String, vararg names: String, draft: Boolean = false, prerelease: Boolean = false) =
        Release(tag, draft, prerelease, names.map { asset(it) })

    @Test fun versionCodesFollowCi() {
        assertEquals(1_002_003L, Releases.versionCode("v1.2.3"))
        assertEquals(1_000L, Releases.versionCode("0.1.0"))
        assertEquals(999_999L, Releases.versionCode("v0.999.999"))
        assertNull("minor would spill into major", Releases.versionCode("v1.1000.0"))
        assertNull(Releases.versionCode("v1.2"))
        assertNull(Releases.versionCode("v1.2.3-rc1"))
        assertNull(Releases.versionCode("latest"))
    }

    @Test fun readsGitHubsAnswerAndIgnoresTheRest() {
        val r = Releases.parse("""{"tag_name":"v0.2.0","name":"v0.2.0","draft":false,"prerelease":false,"author":{"login":"x"},
            "assets":[{"name":"couchloom-cast-0.2.0.apk","browser_download_url":"https://github.com/a.apk","size":27476284,"id":1}]}""")!!
        assertEquals("v0.2.0", r.tag)
        assertEquals(27_476_284L, r.assets.single().size)
        assertEquals("https://github.com/a.apk", r.assets.single().url)
        val unsized = Releases.parse("""{"tag_name":"v0.2.0","assets":[{"name":"SHA256SUMS","browser_download_url":"https://github.com/s"}]}""")!!
        assertEquals("a size GitHub left out counts as zero", ReleaseAsset("SHA256SUMS", "https://github.com/s"), unsized.assets.single())
        assertEquals(0L, unsized.assets.single().size)
        assertNull(Releases.parse("<html>rate limited</html>"))
        assertNull(Releases.parse("""{"name":"no tag"}"""))
    }

    @Test fun onlyAStrictlyNewerFinalSignedReleaseIsOffered() {
        val ok = Releases.evaluate(release("v0.2.0", "couchloom-cast-0.2.0.apk", "SHA256SUMS"), installedCode = 1_001)
        val offer = (ok as Verdict.Newer).offer
        assertEquals("0.2.0", offer.version)
        assertEquals(2_000L, offer.versionCode)
        assertEquals("couchloom-cast-0.2.0.apk", offer.apk.name)
        assertEquals("SHA256SUMS", offer.sums.name)

        assertEquals(Verdict.UpToDate("0.2.0"), Releases.evaluate(release("v0.2.0"), installedCode = 2_000))
        assertEquals("never a downgrade", Verdict.UpToDate("0.1.0"), Releases.evaluate(release("v0.1.0"), installedCode = 2_000))
        fun reason(v: Verdict) = (v as Verdict.Unusable).reason
        assertEquals("The latest release is not final yet.", reason(Releases.evaluate(release("v9.0.0", draft = true), 1)))
        assertEquals("The latest release is not final yet.", reason(Releases.evaluate(release("v9.0.0", prerelease = true), 1)))
        assertEquals("The latest release has no version number this app understands.", reason(Releases.evaluate(release("nightly"), 1)))
        assertEquals("an unsigned APK is never offered", "Version 0.2.0 has no signed APK.",
            reason(Releases.evaluate(release("v0.2.0", "couchloom-cast-0.2.0-unsigned.apk", "SHA256SUMS"), 1)))
        assertEquals("Version 0.2.0 has no checksum list.", reason(Releases.evaluate(release("v0.2.0", "couchloom-cast-0.2.0.apk"), 1)))
        val huge = Release("v0.2.0", assets = listOf(asset("couchloom-cast-0.2.0.apk", Releases.MAX_APK_BYTES + 1), asset("SHA256SUMS")))
        assertEquals("Version 0.2.0 is larger than an update can be.", reason(Releases.evaluate(huge, 1)))
    }

    @Test fun checksumListsAsSha256sumWritesThem() {
        val a = "fab5f13f18d1b7d065e3a8e2cc429436da9e1fa1bc689070791f54966d87b049"
        val b = "A".repeat(64)
        val sums = Sha256Sums.parse("$a  ./couchloom-cast-0.1.1.apk\n$b *other.apk\r\nnot a line\n${"c".repeat(63)}  short.apk\n")
        assertEquals(mapOf("couchloom-cast-0.1.1.apk" to a, "other.apk" to "a".repeat(64)), sums)
        assertEquals(emptyMap<String, String>(), Sha256Sums.parse(""))
    }

    @Test fun theFirstCheckIsScheduledForTheNextThreeOClock() {
        val zone = ZoneId.of("Europe/Berlin")
        assertEquals(Duration.ofHours(2), UpdateSchedule.initialDelay(ZonedDateTime.of(2026, 12, 23, 1, 0, 0, 0, zone)))
        assertEquals(Duration.ofHours(23), UpdateSchedule.initialDelay(ZonedDateTime.of(2026, 12, 23, 4, 0, 0, 0, zone)))
        assertEquals("exactly at three waits a day", Duration.ofHours(24), UpdateSchedule.initialDelay(ZonedDateTime.of(2026, 12, 23, 3, 0, 0, 0, zone)))
    }

    @Test fun hex() = assertEquals("00ff10", byteArrayOf(0, -1, 16).toHex())

    @Test fun checkedTimes() {
        val zone = ZoneOffset.UTC
        val now = Instant.parse("2026-12-23T10:00:00Z")
        assertEquals("Not checked yet", UpdateText.checked(null, now, zone))
        assertEquals("Checked today at 03:12", UpdateText.checked(Instant.parse("2026-12-23T03:12:00Z"), now, zone))
        assertEquals("Checked yesterday at 23:59", UpdateText.checked(Instant.parse("2026-12-22T23:59:00Z"), now, zone))
        assertEquals("Checked 19 Dec at 03:00", UpdateText.checked(Instant.parse("2026-12-19T03:00:00Z"), now, zone))
    }

    @Test fun summaries() {
        val zone = ZoneOffset.UTC
        val now = Instant.parse("2026-12-23T10:00:00Z")
        val u = UpdateUi(installed = "0.1.1", enabled = true)
        assertEquals("Version 0.1.1  ·  Development build", UpdateText.summary(u.copy(enabled = false), now, zone))
        assertEquals("Version 0.1.1  ·  Update ready to install", UpdateText.summary(u.copy(phase = UpdateUi.Phase.CONFIRM, available = "0.2.0"), now, zone))
        assertEquals("Version 0.1.1  ·  Version 0.2.0 available", UpdateText.summary(u.copy(available = "0.2.0"), now, zone))
        assertEquals("Version 0.1.1  ·  Not checked yet", UpdateText.summary(u, now, zone))
        assertTrue(UpdateUi("1", true, phase = UpdateUi.Phase.DOWNLOADING).busy)
        assertTrue(!UpdateUi("1", true, phase = UpdateUi.Phase.CONFIRM).busy)
    }

    @Test fun storeKeepsSettingsAndTheLastCheck() {
        val prefs = MemoryPrefs()
        val store = UpdateStore(prefs)
        assertEquals("automatic and Wi-Fi only by default", UpdateStore.Values(), store.values.value)
        store.setAuto(false)
        store.setWifiOnly(false)
        store.recordCheck(1_800_000_000, "Up to date.")
        assertEquals(UpdateStore.Values(auto = false, wifiOnly = false, lastCheck = 1_800_000_000, lastResult = "Up to date."), store.values.value)
        assertEquals("read back after a restart", store.values.value, UpdateStore(prefs).values.value)
    }
}
