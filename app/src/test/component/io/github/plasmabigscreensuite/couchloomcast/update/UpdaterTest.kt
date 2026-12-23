package io.github.plasmabigscreensuite.couchloomcast.update

import android.content.Intent
import android.content.pm.PackageInstaller
import io.github.plasmabigscreensuite.couchloomcast.testing.APP_ID
import io.github.plasmabigscreensuite.couchloomcast.testing.FakeInstall
import io.github.plasmabigscreensuite.couchloomcast.testing.FakeNotifier
import io.github.plasmabigscreensuite.couchloomcast.testing.FakePackages
import io.github.plasmabigscreensuite.couchloomcast.testing.FakeScheduling
import io.github.plasmabigscreensuite.couchloomcast.testing.MemoryPrefs
import io.github.plasmabigscreensuite.couchloomcast.testing.RELEASE_CERT
import io.github.plasmabigscreensuite.couchloomcast.testing.sha256
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.time.Instant

/** The update flow with every platform edge faked: check, never downgrade, verify, defer, install, confirm. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class UpdaterTest {
    @get:Rule val tmp = TemporaryFolder()

    /** A release server in memory; [gate] holds the latest-release answer until completed. */
    class Source : ReleaseSource {
        var apk = "apk 0.2.0".toByteArray()
        var latest: Fetched<Release> = Fetched.Ok(release("v0.2.0"))
        var sums: Fetched<String>? = null
        var download: Fetched<String>? = null
        var gate: CompletableDeferred<Unit>? = null
        val calls = mutableListOf<String>()

        override suspend fun latest(): Fetched<Release> { calls += "latest"; gate?.await(); return latest }
        override suspend fun text(url: String, maxBytes: Long): Fetched<String> {
            calls += "sums"
            return sums ?: Fetched.Ok("${sha256(apk)}  ./couchloom-cast-0.2.0.apk\n")
        }
        override suspend fun download(url: String, to: File, maxBytes: Long): Fetched<String> {
            calls += "download $url"
            download?.let { return it }
            to.writeBytes(apk)
            return Fetched.Ok(sha256(apk))
        }

        companion object {
            fun release(tag: String) = Release(tag, assets = listOf(
                ReleaseAsset("couchloom-cast-${tag.removePrefix("v")}.apk", "https://github.com/d/${tag}.apk", 9),
                ReleaseAsset("SHA256SUMS", "https://github.com/d/SHA256SUMS", 90),
            ))
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher())
    private val prefs = MemoryPrefs()
    private val store = UpdateStore(prefs)
    private val source = Source()
    private val packages = FakePackages()
    private val install = FakeInstall()
    private val notifier = FakeNotifier()
    private val scheduling = FakeScheduling()
    private val opened = mutableListOf<String?>()
    private val blockers = mutableListOf<String?>()
    private val clock = Instant.parse("2026-12-23T03:00:00Z")
    private val dir get() = File(tmp.root, "updates")

    private fun updater(enabled: Boolean = true) = Updater(scope, store, source, packages, install, notifier, scheduling,
        openScreen = { opened += it.action }, unknownSources = { Intent("unknown-sources") }, dir = dir, installedVersion = "0.1.0",
        enabled = enabled, blocker = { blockers.removeFirstOrNull() }, now = { clock })

    private val Updater.ui get() = state.value

    @After fun down() = scope.cancel()

    @Test fun debugBuildsNeverCheckScheduleOrInstall() = runBlocking {
        val u = updater(enabled = false)
        assertNull(u.check())
        u.update(manual = true)
        u.checkNow(); u.updateNow()
        assertEquals(emptyList<String>(), source.calls)
        assertEquals(emptyList<String>(), scheduling.calls)
        assertFalse(u.ui.enabled)
    }

    @Test fun theDailyCheckFollowsTheSwitches() {
        val u = updater()
        assertEquals(listOf("auto=true wifiOnly=true"), scheduling.calls)
        u.setWifiOnly(false)
        u.setAuto(false)
        u.setAuto(false)
        assertEquals(listOf("auto=true wifiOnly=true", "auto=true wifiOnly=false", "auto=false wifiOnly=false"), scheduling.calls)
        assertFalse(u.ui.auto)
        assertFalse(u.ui.wifiOnly)
    }

    @Test fun leftoversOfAnEarlierAttemptAreDeleted() {
        dir.mkdirs()
        File(dir, "couchloom-cast-0.2.0.apk").writeText("half")
        updater()
        assertFalse(dir.exists())
    }

    @Test fun checkingRecordsTheResultWithoutInstalling() = runBlocking {
        val u = updater()
        assertEquals("0.2.0", u.check()?.version)
        assertEquals("Version 0.2.0 is available.", u.ui.result)
        assertEquals("0.2.0", u.ui.available)
        assertEquals(clock, u.ui.lastCheck)
        assertEquals(UpdateUi.Phase.IDLE, u.ui.phase)
        assertEquals(listOf("latest"), source.calls)
        assertEquals(emptyList<String>(), install.installed)

        source.latest = Fetched.Ok(Source.release("v0.1.0"))
        assertNull(u.check())
        assertEquals("Up to date.", u.ui.result)
        assertNull(u.ui.available)
        packages.installed = packages.installed.copy(versionCode = 3_000)
        source.latest = Fetched.Ok(Source.release("v0.2.0"))
        assertNull("never a downgrade", u.check())
        assertEquals("Up to date.", u.ui.result)
        source.latest = Fetched.Offline
        u.checkNow()
        assertEquals("Couldn’t reach GitHub. It will try again later.", u.ui.result)
        source.latest = Fetched.RateLimited
        u.check()
        assertEquals("GitHub asked to wait. It will try again later.", u.ui.result)
        source.latest = Fetched.Failed("No release has been published yet.")
        u.check()
        assertEquals("No release has been published yet.", u.ui.result)
        source.latest = Fetched.Ok(Release("v0.3.0", draft = true))
        u.check()
        assertEquals("The latest release is not final yet.", u.ui.result)
    }

    @Test fun anAutomaticUpdateDownloadsVerifiesInstallsAndCleansUp() = runBlocking {
        val u = updater()
        u.update(manual = false)
        assertEquals(listOf("latest", "sums", "download https://github.com/d/v0.2.0.apk"), source.calls)
        assertEquals(listOf("apk 0.2.0"), packages.inspected)
        assertEquals(listOf("apk 0.2.0"), install.installed)
        assertFalse("the download is deleted once Android has it", dir.exists())
        assertEquals(UpdateUi.Phase.INSTALLING, u.ui.phase)

        // Android wants a confirmation: in the background that is a notification.
        u.onInstallStatus(PackageInstaller.STATUS_PENDING_USER_ACTION, Intent("confirm"), null)
        assertEquals(UpdateUi.Phase.CONFIRM, u.ui.phase)
        assertEquals(listOf("confirm 0.2.0 confirm"), notifier.calls)
        assertEquals("Version 0.2.0 is downloaded and checked. Tap Install to finish.", u.ui.result)
        assertEquals(emptyList<String?>(), opened)
        u.confirmInstall()
        assertEquals(listOf<String?>("confirm"), opened)
        assertEquals(UpdateUi.Phase.INSTALLING, u.ui.phase)
        u.confirmInstall()
        assertEquals("the confirmation is used once", 1, opened.size)

        u.onInstallStatus(PackageInstaller.STATUS_SUCCESS, null, null)
        assertEquals("Updated to version 0.2.0.", u.ui.result)
        assertEquals("clear", notifier.calls.last())
        assertEquals(UpdateUi.Phase.IDLE, u.ui.phase)
        assertNull(u.ui.available)
    }

    @Test fun updateNowOpensTheConfirmationRightAway() {
        val u = updater()
        u.updateNow()
        u.onInstallStatus(PackageInstaller.STATUS_PENDING_USER_ACTION, Intent("confirm"), null)
        assertEquals(listOf<String?>("confirm"), opened)
        assertEquals(emptyList<String>(), notifier.calls)
    }

    @Test fun silentInstallReportsInTheNewProcess() {
        val u = updater()
        u.onInstallStatus(PackageInstaller.STATUS_SUCCESS, null, null)
        assertEquals("Updated to version 0.1.0.", u.ui.result)
    }

    @Test fun androidRefusingIsReported() {
        val u = updater()
        u.onInstallStatus(PackageInstaller.STATUS_PENDING_USER_ACTION, null, null)
        assertEquals("Android didn’t install the update.", u.ui.result)
        u.onInstallStatus(PackageInstaller.STATUS_FAILURE_CONFLICT, null, "INSTALL_FAILED_UPDATE_INCOMPATIBLE")
        assertEquals("Android didn’t install the update: INSTALL_FAILED_UPDATE_INCOMPATIBLE", u.ui.result)
        assertEquals(UpdateUi.Phase.IDLE, u.ui.phase)
    }

    @Test fun automaticUpdatesOffMeansOnlyTheButtonUpdates() = runBlocking {
        store.setAuto(false)
        val u = updater()
        u.update(manual = false)
        assertEquals(emptyList<String>(), source.calls)
        u.update(manual = true)
        assertEquals(listOf("apk 0.2.0"), install.installed)
    }

    @Test fun mirroringTransfersAndUseDeferTheInstall() = runBlocking {
        val u = updater()
        blockers += "screen mirroring stops"
        u.update(manual = false)
        assertEquals("Version 0.2.0 will install when screen mirroring stops.", u.ui.result)
        assertEquals("nothing downloaded", listOf("latest"), source.calls)
        assertEquals(UpdateUi.Phase.IDLE, u.ui.phase)

        // Mirroring started while the APK downloaded.
        blockers += listOf(null, "screen mirroring stops")
        u.update(manual = true)
        assertEquals("Version 0.2.0 will install when screen mirroring stops.", u.ui.result)
        assertEquals(emptyList<String>(), install.installed)
        assertFalse(dir.exists())
    }

    @Test fun installsMustFirstBeAllowed() = runBlocking {
        packages.canInstall = false
        val u = updater()
        u.update(manual = false)
        assertEquals(UpdateUi.Phase.ALLOW_INSTALLS, u.ui.phase)
        assertEquals(listOf("allow 0.2.0"), notifier.calls)
        assertEquals("Allow this app to install updates, then tap Update now.", u.ui.result)
        u.update(manual = true)
        assertEquals("the button doesn't notify", 1, notifier.calls.size)
        u.allowInstalls()
        assertEquals(listOf<String?>("unknown-sources"), opened)
        assertEquals(UpdateUi.Phase.IDLE, u.ui.phase)
        assertEquals(emptyList<String>(), install.installed)
    }

    private fun refused(expected: String, setUp: () -> Unit) = runBlocking {
        setUp()
        val u = updater()
        u.update(manual = true)
        assertEquals(expected, u.ui.result)
        assertEquals(emptyList<String>(), install.installed)
        assertFalse(dir.exists())
        assertEquals(UpdateUi.Phase.IDLE, u.ui.phase)
    }

    @Test fun aChecksumListThatFailsStopsTheUpdate() = refused("A file of the release is missing on GitHub.") {
        source.sums = Fetched.Failed("A file of the release is missing on GitHub.")
    }

    @Test fun aThrottledChecksumListStopsTheUpdate() = refused("GitHub asked to wait. It will try again later.") { source.sums = Fetched.RateLimited }

    @Test fun anApkMissingFromTheChecksumsIsRefused() = refused("The checksum list doesn’t cover version 0.2.0. Nothing was installed.") {
        source.sums = Fetched.Ok("${"0".repeat(64)}  ./other.apk\n")
    }

    @Test fun anInterruptedDownloadStops() = refused("The download stopped. It will try again later.") { source.download = Fetched.Offline }

    @Test fun aWrongChecksumIsRefused() = refused("The download didn’t match its checksum. Nothing was installed.") {
        source.sums = Fetched.Ok("${sha256("something else".toByteArray())}  ./couchloom-cast-0.2.0.apk\n")
    }

    @Test fun somethingThatIsNotAnApkIsRefused() = refused("The download isn’t an app Android can read. Nothing was installed.") { packages.archive = null }

    @Test fun anotherAppIsRefused() = refused("The download is a different app. Nothing was installed.") {
        packages.archive = packages.archive!!.copy(packageName = "com.example.other")
    }

    @Test fun anApkThatIsNotNewerThanItsTagSaysIsRefused() = refused("The download isn’t newer than this version. Nothing was installed.") {
        packages.archive = packages.archive!!.copy(versionCode = 1_000)
    }

    @Test fun anotherSigningKeyIsRefused() = refused("This update isn’t signed with the same key as the app you have, so it wasn’t installed.") {
        packages.archive = packages.archive!!.copy(signers = setOf("debug"), lineage = setOf("debug"))
    }

    @Test fun aSessionThatWontStartIsReported() = refused("Android couldn’t start the install. Nothing was changed.") { install.fail = true }

    @Test fun aRotatedKeyIsAcceptedOnlyWithProofOfTheOldOne() {
        val installed = packages.installed
        val rotated = ApkFacts(APP_ID, 2_000, setOf("new"), lineage = setOf(RELEASE_CERT, "new"))
        assertTrue(Updater.sameSigner(installed, rotated))
        assertFalse(Updater.sameSigner(installed, rotated.copy(lineage = setOf("new"))))
        assertFalse(Updater.sameSigner(installed.copy(signers = setOf(RELEASE_CERT, "second")), rotated))
    }

    @Test fun oneAttemptAtATime() = runBlocking {
        val u = updater()
        val gate = CompletableDeferred<Unit>().also { source.gate = it }
        val first = scope.launch { u.update(manual = true) }
        assertEquals(UpdateUi.Phase.CHECKING, u.ui.phase)
        assertTrue(u.ui.busy)
        assertNull("a check while updating is skipped", u.check())
        u.update(manual = true)
        assertEquals(listOf("latest"), source.calls)
        gate.complete(Unit)
        first.join()
        assertEquals(listOf("apk 0.2.0"), install.installed)
    }
}
