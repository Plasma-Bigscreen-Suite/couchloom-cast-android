package io.github.plasmabigscreensuite.couchloomcast.net

import android.content.Context
import android.net.Network
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowNsdManager
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.util.concurrent.Executor

private val context: Context get() = ApplicationProvider.getApplicationContext()
private val nsd: NsdManager get() = context.getSystemService(NsdManager::class.java)

private fun service(name: String, host: String? = null, port: Int = 8771, vararg attrs: Pair<String, String>) = NsdServiceInfo().apply {
    serviceName = name; serviceType = Discovery.SERVICE_TYPE; this.port = port
    host?.let { this.host = InetAddress.getByName(it) }
    attrs.forEach { (k, v) -> setAttribute(k, v) }
}

private fun Discovery.listener(): NsdManager.DiscoveryListener = shadowOf(nsd).getDiscoveryListeners(Discovery.SERVICE_TYPE).orEmpty().single()

/** mDNS browse up to Android 13: each found service is resolved with resolveService, one at a time. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class DiscoveryTest {
    private fun resolveListener(info: NsdServiceInfo) = shadowOf(nsd).getResolveListeners(info).orEmpty().single()

    @Test fun startBrowsesOnceAndStopReturnsToIdle() {
        val d = Discovery(context)
        assertEquals(DiscoveryStatus.Idle, d.state.value)
        d.start(); d.start()
        assertEquals(1, shadowOf(nsd).getDiscoveryListeners(Discovery.SERVICE_TYPE).orEmpty().size)
        assertEquals(DiscoveryStatus.Searching, d.state.value)
        d.stop()
        assertTrue(shadowOf(nsd).getDiscoveryListeners(Discovery.SERVICE_TYPE).orEmpty().isEmpty())
        assertEquals(DiscoveryStatus.Idle, d.state.value)
        d.stop() // nothing to stop
        assertEquals(DiscoveryStatus.Idle, d.state.value)
    }

    @Test fun refreshStartsAFreshBrowse() {
        val d = Discovery(context)
        d.start()
        val first = d.listener()
        d.refresh()
        assertTrue(first !== d.listener())
        assertEquals(DiscoveryStatus.Searching, d.state.value)
    }

    @Test fun resolvedServicesBecomeTvsOneResolveAtATime() {
        val d = Discovery(context)
        d.start()
        val kitchen = service("couchloom-kitchen")
        val living = service("couchloom-living")
        d.listener().onServiceFound(kitchen)
        d.listener().onServiceFound(living)
        assertTrue("the second waits for the first", shadowOf(nsd).getResolveListeners(living).orEmpty().isEmpty())

        resolveListener(kitchen).onServiceResolved(service("couchloom-kitchen", "192.0.2.21", 9000,
            "name" to "Kitchen", "tv_id" to "tv-k", "fp" to "0123456789abcdef", "protocol" to "1"))
        assertEquals(listOf(DiscoveredTv("couchloom-kitchen", "Kitchen", "tv-k", "192.0.2.21", 9000, "0123456789abcdef")), d.tvs.value)

        resolveListener(living).onServiceResolved(service("couchloom-living", "192.0.2.20", 0, "name" to "Living Room TV", "fp" to "short"))
        assertEquals(listOf("Kitchen", "Living Room TV"), d.tvs.value.map { it.name })
        val living2 = d.tvs.value[1]
        assertEquals(Discovery.DEFAULT_PORT, living2.port)
        assertEquals(null, living2.fp)
        assertEquals(null, living2.tvId)

        d.listener().onServiceLost(service("couchloom-kitchen"))
        assertEquals(listOf("couchloom-living"), d.tvs.value.map { it.serviceName })
    }

    @Test fun aFailedResolveMovesOnToTheNext() {
        val d = Discovery(context)
        d.start()
        val a = service("a"); val b = service("b")
        d.listener().onServiceFound(a); d.listener().onServiceFound(b)
        resolveListener(a).onResolveFailed(a, NsdManager.FAILURE_INTERNAL_ERROR)
        resolveListener(b).onServiceResolved(service("b", "192.0.2.30"))
        assertEquals(listOf(DiscoveredTv("b", "b", null, "192.0.2.30", 8771, null)), d.tvs.value)
    }

    @Test fun otherProtocolsNoHostAndBlankNamesAreHandled() {
        val d = Discovery(context)
        d.start()
        val newer = service("newer"); val nohost = service("nohost"); val blank = service("blank")
        d.listener().onServiceFound(newer)
        resolveListener(newer).onServiceResolved(service("newer", "192.0.2.40", 8771, "protocol" to "2"))
        d.listener().onServiceFound(nohost)
        resolveListener(nohost).onServiceResolved(service("nohost"))
        d.listener().onServiceFound(blank)
        resolveListener(blank).onServiceResolved(service("blank", "192.0.2.41", 8771, "name" to " ", "tv_id" to "tv-b"))
        assertEquals(listOf(DiscoveredTv("blank", "blank", "tv-b", "192.0.2.41", 8771, null)), d.tvs.value)
    }

    @Test fun theSameTvUnderANewServiceNameReplacesTheOld() {
        val d = Discovery(context)
        d.start()
        val old = service("old"); val renamed = service("renamed")
        d.listener().onServiceFound(old)
        resolveListener(old).onServiceResolved(service("old", "192.0.2.50", 8771, "tv_id" to "tv-1", "name" to "Den"))
        d.listener().onServiceFound(renamed)
        resolveListener(renamed).onServiceResolved(service("renamed", "192.0.2.51", 8771, "tv_id" to "tv-1", "name" to "Den"))
        assertEquals(listOf("renamed" to "192.0.2.51"), d.tvs.value.map { it.serviceName to it.host })
    }

    @Test fun aRefusedBrowseIsReportedAndCanBeRetried() {
        val d = Discovery(context)
        d.start()
        d.listener().onStartDiscoveryFailed(Discovery.SERVICE_TYPE, NsdManager.FAILURE_INTERNAL_ERROR)
        assertEquals(DiscoveryStatus.Failed(NsdManager.FAILURE_INTERNAL_ERROR), d.state.value)
        d.listener().onStopDiscoveryFailed(Discovery.SERVICE_TYPE, NsdManager.FAILURE_INTERNAL_ERROR)
        assertEquals(DiscoveryStatus.Failed(NsdManager.FAILURE_INTERNAL_ERROR), d.state.value)
        d.start()
        assertEquals(2, shadowOf(nsd).getDiscoveryListeners(Discovery.SERVICE_TYPE).orEmpty().size)
        assertEquals(DiscoveryStatus.Searching, d.state.value)
    }

    @Test fun stopDropsQueuedResolves() {
        val d = Discovery(context)
        d.start()
        val a = service("a"); val b = service("b")
        d.listener().onServiceFound(a); d.listener().onServiceFound(b)
        d.stop()
        d.start()
        val c = service("c")
        d.listener().onServiceFound(c)
        assertEquals(1, shadowOf(nsd).getResolveListeners(c).orEmpty().size)
        assertTrue("b was dropped with the old browse", shadowOf(nsd).getResolveListeners(b).orEmpty().isEmpty())
    }
}

/** Android 14+: ServiceInfoCallback gives every address; IPv4 is preferred. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DiscoveryCallbackTest {
    private fun callback(info: NsdServiceInfo) = shadowOf(nsd).getServiceInfoCallbacks(info).orEmpty().single()

    private fun resolved(name: String, vararg addrs: InetAddress) = service(name, port = 8771).apply { hostAddresses = addrs.toList() }

    @Test fun updatesPreferIpv4AndUnregister() {
        val d = Discovery(context)
        d.start()
        val a = service("a"); val b = service("b")
        d.listener().onServiceFound(a); d.listener().onServiceFound(b)
        assertTrue(shadowOf(nsd).getServiceInfoCallbacks(b).orEmpty().isEmpty())

        val v6 = Inet6Address.getByAddress(null, ByteArray(16).also { it[0] = 0xfe.toByte(); it[1] = 0x80.toByte(); it[15] = 1 }, 2)
        callback(a).onServiceUpdated(resolved("a", v6, InetAddress.getByName("192.0.2.60")))
        assertEquals("192.0.2.60", d.tvs.value.single().host)
        assertTrue("unregistered after the first update", shadowOf(nsd).getServiceInfoCallbacks(a).orEmpty().isEmpty())

        // Unregistering moved on to the next service; an IPv6-only TV keeps its address without the zone.
        callback(b).onServiceUpdated(resolved("b", v6))
        assertEquals(listOf("192.0.2.60", "fe80:0:0:0:0:0:0:1"), d.tvs.value.map { it.host })
    }

    @Test fun aFailedRegistrationMovesOnAndLostIsIgnored() {
        val d = Discovery(context)
        d.start()
        val a = service("a"); val b = service("b")
        d.listener().onServiceFound(a); d.listener().onServiceFound(b)
        callback(a).onServiceLost()
        assertTrue(shadowOf(nsd).getServiceInfoCallbacks(b).orEmpty().isEmpty())
        callback(a).onServiceInfoCallbackRegistrationFailed(NsdManager.FAILURE_BAD_PARAMETERS)
        callback(b).onServiceUpdated(resolved("b"))
        assertTrue("no address, no TV", d.tvs.value.isEmpty())
        assertTrue(shadowOf(nsd).getServiceInfoCallbacks(b).orEmpty().isEmpty())
    }
}

/** NsdManager that refuses to browse, as when local network access is denied. */
@Implements(NsdManager::class)
class RefusingNsdManager : ShadowNsdManager() {
    @Implementation
    override fun discoverServices(serviceType: String, protocolType: Int, network: Network?, executor: Executor, listener: NsdManager.DiscoveryListener) {
        throw SecurityException("local network access denied")
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], shadows = [RefusingNsdManager::class])
class DiscoveryRefusedTest {
    @Test fun aThrowingBrowseIsAFailureNotACrash() {
        val d = Discovery(context)
        d.start()
        assertEquals(DiscoveryStatus.Failed(-1), d.state.value)
        assertTrue(d.tvs.value.isEmpty())
    }
}
