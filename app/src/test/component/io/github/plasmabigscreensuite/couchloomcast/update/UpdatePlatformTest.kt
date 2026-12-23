package io.github.plasmabigscreensuite.couchloomcast.update

import android.Manifest
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.Signature
import android.content.pm.SigningInfo
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.ListenableWorker
import androidx.work.NetworkType
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import io.github.plasmabigscreensuite.couchloomcast.TestApp
import io.github.plasmabigscreensuite.couchloomcast.idle
import io.github.plasmabigscreensuite.couchloomcast.testing.sha256
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowSigningInfo
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

/** The device edges under Robolectric: PackageManager signing info, PackageInstaller sessions, notifications and WorkManager. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = TestApp::class)
class UpdatePlatformTest {
    @get:Rule val tmp = TemporaryFolder()
    private val app: TestApp get() = ApplicationProvider.getApplicationContext()
    private val pm get() = shadowOf(app.packageManager)
    private val cert = byteArrayOf(1, 2, 3, 4)
    private val oldCert = byteArrayOf(9, 9)

    private fun signing(now: ByteArray, past: ByteArray? = null) = SigningInfo().also {
        val s = Shadow.extract<ShadowSigningInfo>(it)
        s.setSignatures(arrayOf(Signature(now)))
        if (past != null) s.setPastSigningCertificates(arrayOf(Signature(past), Signature(now)))
    }

    private fun info(name: String = app.packageName, code: Long = 1_000, signing: SigningInfo? = signing(cert)) = PackageInfo().apply {
        packageName = name
        longVersionCode = code
        signingInfo = signing
    }

    @Test fun theInstalledAppsCertificate() {
        pm.installPackage(info())
        val facts = AndroidPackageFacts(app).installed()
        assertEquals(ApkFacts(app.packageName, 1_000, setOf(sha256(cert))), facts)
    }

    @Test fun anInstalledAppWithoutCertificateIsAnError() {
        pm.installPackage(info(signing = null))
        val failure = runCatching { AndroidPackageFacts(app).installed() }.exceptionOrNull()
        assertTrue(failure is IllegalStateException)
    }

    @Test fun aDownloadedApkWithItsRotationProof() {
        val apk = tmp.newFile("a.apk")
        pm.setPackageArchiveInfo(apk.path, info(code = 2_000, signing = signing(cert, past = oldCert)))
        val facts = AndroidPackageFacts(app).archive(apk)!!
        assertEquals(2_000L, facts.versionCode)
        assertEquals(setOf(sha256(cert)), facts.signers)
        assertEquals(setOf(sha256(cert), sha256(oldCert)), facts.lineage)
        assertNull("unsigned", AndroidPackageFacts(app).facts(info(signing = SigningInfo())))
        assertNull("no signing info", AndroidPackageFacts(app).facts(info(signing = null)))
    }

    @Test fun somethingAndroidCantParseIsNoApk() {
        val junk = tmp.newFile("junk.apk").apply { writeText("not a zip") }
        assertNull(AndroidPackageFacts(app).archive(junk))
    }

    @Suppress("DEPRECATION")
    @Test fun beforeAndroid9TheSignaturesFieldIsRead() {
        val old = PackageInfo().apply { packageName = app.packageName; versionCode = 7; signatures = arrayOf(Signature(cert)) }
        assertEquals(ApkFacts(app.packageName, 7, setOf(sha256(cert))), AndroidPackageFacts(app, sdk = 27).facts(old))
        assertNull(AndroidPackageFacts(app, sdk = 27).facts(PackageInfo().apply { packageName = "x" }))
    }

    @Test fun whetherInstallsAreAllowed() {
        pm.setCanRequestPackageInstalls(false)
        assertFalse(AndroidPackageFacts(app).canRequestInstalls())
        pm.setCanRequestPackageInstalls(true)
        assertTrue(AndroidPackageFacts(app).canRequestInstalls())
    }

    @Test fun anInstallIsOneSessionForThisApp() {
        val apk = tmp.newFile("u.apk").apply { writeText("apk") }
        val installer = app.packageManager.packageInstaller
        SessionInstaller(app).install(apk)
        assertEquals(app.packageName, installer.mySessions.single().appPackageName)
        SessionInstaller(app).install(apk)
        assertEquals("an unconfirmed earlier session is replaced", 1, installer.mySessions.size)
    }

    @Test fun theSessionResultReachesTheUpdater() {
        val r = InstallResultReceiver()
        r.onReceive(app, Intent().putExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE_ABORTED)
            .putExtra(PackageInstaller.EXTRA_STATUS_MESSAGE, "aborted"))
        idle()
        assertEquals("Android didn’t install the update: aborted", app.updater.state.value.result)
        r.onReceive(app, Intent())
        idle()
        assertEquals("no status is a failure", "Android didn’t install the update.", app.updater.state.value.result)
    }

    @Test fun notificationsNeedThePermission() {
        val nm = shadowOf(app.getSystemService(NotificationManager::class.java))
        val n = AndroidUpdateNotifier(app)
        n.confirm("0.2.0", Intent("confirm"))
        assertEquals("POST_NOTIFICATIONS not granted", 0, nm.allNotifications.size)
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        n.confirm("0.2.0", Intent("confirm"))
        assertEquals("Update ready: version 0.2.0", shadowOf(nm.allNotifications.single()).contentTitle)
        n.allowInstalls("0.2.0")
        val allow = nm.allNotifications.single()
        assertEquals("Version 0.2.0 is ready", shadowOf(allow).contentTitle)
        assertEquals(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, shadowOf(allow.contentIntent).savedIntent.action)
        assertEquals("package:${app.packageName}", shadowOf(allow.contentIntent).savedIntent.dataString)
        n.clear()
        assertEquals(0, nm.allNotifications.size)
    }

    @Test fun systemScreensOpenInANewTask() {
        app.openActivity(unknownSourcesIntent(app))
        val started = shadowOf(app).nextStartedActivity
        assertEquals(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, started.action)
        assertTrue(started.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
    }

    @Test fun theDailyCheckIsOneIdleJob() {
        WorkManagerTestInitHelper.initializeTestWorkManager(app, Configuration.Builder().setExecutor(SynchronousExecutor()).build())
        val wm = WorkManager.getInstance(app)
        val at = ZonedDateTime.of(2026, 12, 23, 1, 30, 0, 0, ZoneOffset.UTC)
        val s = WorkScheduling(app) { at }
        fun job() = wm.getWorkInfosForUniqueWork(WorkScheduling.NAME).get().single()

        s.apply(auto = true, wifiOnly = true)
        val first = job()
        assertEquals(WorkInfo.State.ENQUEUED, first.state)
        assertEquals(NetworkType.UNMETERED, first.constraints.requiredNetworkType)
        assertTrue(first.constraints.requiresDeviceIdle())
        assertTrue(first.constraints.requiresBatteryNotLow())
        assertEquals(TimeUnit.MINUTES.toMillis(90), first.initialDelayMillis)
        assertEquals(TimeUnit.HOURS.toMillis(24), first.periodicityInfo!!.repeatIntervalMillis)

        s.apply(auto = true, wifiOnly = false)
        assertEquals("the same job, updated", first.id, job().id)
        assertEquals(NetworkType.CONNECTED, job().constraints.requiredNetworkType)

        s.apply(auto = false, wifiOnly = false)
        assertEquals(WorkInfo.State.CANCELLED, job().state)
    }

    @Test fun theWorkerRunsTheUpdater() = runBlocking {
        val worker = TestListenableWorkerBuilder<UpdateWorker>(app).build()
        assertEquals(ListenableWorker.Result.success(), worker.doWork())
        assertFalse("a debug build never updates", app.updater.state.value.enabled)
    }
}
