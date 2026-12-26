package io.github.plasmabigscreensuite.couchloomcast.mirror

import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.wifi.WifiManager
import android.util.Log
import io.github.plasmabigscreensuite.couchloomcast.TestApp
import io.github.plasmabigscreensuite.couchloomcast.app.MirrorUi
import io.github.plasmabigscreensuite.couchloomcast.core.MirrorStat
import io.github.plasmabigscreensuite.couchloomcast.idle
import io.github.plasmabigscreensuite.couchloomcast.net.StreamMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowLog
import org.robolectric.shadows.ShadowWifiManager

/** Remembers which kinds of lock were asked for; [refused] kinds fail as when Android has no lock left. */
@Implements(WifiManager::class)
class LockRecorder : ShadowWifiManager() {
    val asked = mutableListOf<Pair<Int, String>>()
    var refused = emptySet<Int>()

    @Implementation
    public override fun createWifiLock(lockType: Int, tag: String): WifiManager.WifiLock {
        asked += lockType to tag
        if (lockType in refused) throw UnsupportedOperationException("Exceeded maximum number of wifi locks")
        return super.createWifiLock(lockType, tag)
    }
}

/** The Wi-Fi lock lives exactly as long as a live mirror. Whether Android applies it only a device can tell. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = TestApp::class, shadows = [LockRecorder::class])
class MirrorWifiLockTest : MirrorServiceBase() {
    private val wifi: LockRecorder get() = Shadow.extract(app.getSystemService(WifiManager::class.java))
    /** Below zero when something is released twice. */
    private val held get() = wifi.activeLockCount

    private fun connect() { app.transport.listener.connectionState("CONNECTED"); idle() }
    private fun live(): ServiceController<MirrorService> = launch().also { connect() }
    private fun log() = ShadowLog.getLogsForTag("CouchloomMirror").map { it.msg }.filter { it.startsWith("Wi-Fi lock") }

    @Test fun theLockIsHeldFromTheFirstPictureToTheStop() {
        app.pair()
        assertEquals(0, held)
        val c = launch()
        assertEquals("nothing streams yet", 0, held)
        connect()
        assertEquals(1, held)
        connect()
        assertEquals("a repeated state takes no second lock", 1, held)
        c.withIntent(Intent(app, MirrorService::class.java).setAction(MirrorService.ACTION_STOP)).startCommand(0, 2); idle()
        assertEquals(0, held)
        c.destroy(); idle()
        assertEquals("released once", 0, held)
        assertEquals(listOf(WifiManager.WIFI_MODE_FULL_LOW_LATENCY to "couchloom-mirror"), wifi.asked)
    }

    @Test fun everyEndReleasesTheLock() {
        app.pair()
        val ends = mapOf<String, (ServiceController<MirrorService>) -> Unit>(
            "revoked by the system" to { app.transport.listener.revoked() },
            "link lost" to { app.transport.listener.connectionState("FAILED") },
            "closed by the TV" to { app.transport.listener.connectionState("CLOSED") },
            "ended by the TV" to { app.api.emit(StreamMessage.MirrorSignal(problem("m-1", "The TV stopped"))) },
            "transport failure" to { app.transport.listener.failed("broken") },
            "service destroyed" to { it.destroy() },
        )
        for ((name, end) in ends) {
            val c = live()
            assertEquals(name, 1, held)
            end(c); idle()
            assertEquals(name, 0, held)
            // A failed link waits for the TV's reason before the mirror ends: the lock is long gone, and stays so.
            waitFor(6)
            assertEquals(name, 0, held)
            // Late news of the ended link takes no new lock.
            connect()
            assertEquals(name, 0, held)
        }
        assertEquals(ends.size, wifi.asked.size)
    }

    /** A failed link streams nothing while the phone waits for the TV's reason, but it may still come back. */
    @Test fun aLinkThatComesBackTakesTheLockAgain() {
        app.pair()
        live()
        app.transport.listener.iceState("DISCONNECTED"); idle()
        assertEquals("a short gap keeps it", 1, held)
        app.transport.listener.iceState("FAILED"); idle()
        assertEquals(MirrorUi.Phase.LIVE, ui.mirror.phase)
        assertEquals("nothing streams", 0, held)
        app.transport.listener.iceState("CONNECTED"); app.transport.listener.connectionState("CONNECTED"); idle()
        assertEquals(1, held)
        assertEquals("taken once more, not twice", 2, wifi.asked.size)
        waitFor(10)
        assertEquals("the wait is over", MirrorUi.Phase.LIVE, ui.mirror.phase)
        assertEquals(1, held)
        app.transport.listener.revoked(); idle()
        assertEquals(0, held)
    }

    @Test fun aMirrorThatNeverConnectsTakesNoLock() {
        app.pair()
        launch()
        waitFor(26)
        assertEquals(MirrorUi.Phase.FAILED, ui.mirror.phase)
        assertEquals(0, held)
        assertTrue(wifi.asked.isEmpty())
    }

    @Test fun theLogSaysWhatIsHeld() {
        app.pair()
        ShadowLog.setLoggable("CouchloomMirror", Log.DEBUG)
        app.transport.stats = { emptyList<MirrorStat>() }
        live()
        waitFor(1)
        assertEquals(listOf("Wi-Fi lock held: low-latency"), log())
        assertTrue(ShadowLog.getLogsForTag("CouchloomMirror").last { it.msg.startsWith("second ") }.msg.endsWith(" wifi_lock=low-latency"))
        app.transport.listener.revoked(); idle()
        assertEquals(listOf("Wi-Fi lock held: low-latency", "Wi-Fi lock held: none"), log())
    }

    @Test fun aRefusedLockDoesNotStopTheMirror() {
        app.pair()
        wifi.refused = setOf(WifiManager.WIFI_MODE_FULL_LOW_LATENCY)
        live()
        assertEquals(MirrorUi.Phase.LIVE, ui.mirror.phase)
        assertEquals(0, held)
        assertEquals("Wi-Fi lock held: none", log().last())
        app.transport.listener.revoked(); idle()
        assertEquals(MirrorUi.Phase.STOPPED, ui.mirror.phase)
        assertEquals(0, held)
    }

    @Test fun aDeviceWithoutWifiHoldsNothing() {
        val lock = MirrorWifiLock(object : ContextWrapper(app) {
            override fun getApplicationContext(): Context = this
            override fun getSystemService(name: String): Any? = if (name == WIFI_SERVICE) null else super.getSystemService(name)
        })
        lock.acquire()
        assertEquals("none", lock.state)
        lock.release()
    }

    @Test fun theManifestAsksForTheLocksPermission() {
        val asked = app.packageManager.getPackageInfo(app.packageName, PackageManager.PackageInfoFlags.of(PackageManager.GET_PERMISSIONS.toLong())).requestedPermissions!!
        assertTrue(android.Manifest.permission.WAKE_LOCK in asked)
    }

    /** Before Android 14 the high-performance lock also counts in the background; the two go together. */
    @Test @Config(sdk = [29, 33]) fun android10To13HoldBothLocks() {
        app.pair()
        live()
        assertEquals(listOf(WifiManager.WIFI_MODE_FULL_LOW_LATENCY, WifiManager.WIFI_MODE_FULL_HIGH_PERF), wifi.asked.map { it.first })
        assertEquals(2, held)
        assertEquals("Wi-Fi lock held: low-latency+high-perf", log().last())
        app.transport.listener.revoked(); idle()
        assertEquals(0, held)
    }

    @Test @Config(sdk = [33]) fun oneRefusedLockLeavesTheOther() {
        app.pair()
        wifi.refused = setOf(WifiManager.WIFI_MODE_FULL_LOW_LATENCY)
        live()
        assertEquals("Wi-Fi lock held: high-perf", log().last())
        assertEquals(1, held)
        app.transport.listener.revoked(); idle()
        assertEquals(0, held)
    }

    @Test @Config(sdk = [28]) fun beforeAndroid10OnlyTheHighPerformanceLockExists() {
        app.pair()
        live()
        assertEquals(listOf(WifiManager.WIFI_MODE_FULL_HIGH_PERF), wifi.asked.map { it.first })
        app.transport.listener.revoked(); idle()
        assertEquals(0, held)
    }
}
