package io.github.plasmabigscreensuite.couchloomcast.net

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.Inet4Address
import java.util.ArrayDeque
import java.util.concurrent.Executor

/** A TV seen on the local network. Discovery is a hint only; identity is verified by pin. */
data class DiscoveredTv(val serviceName: String, val name: String, val tvId: String?, val host: String, val port: Int, val fp: String?)

sealed interface DiscoveryStatus {
    data object Idle : DiscoveryStatus
    data object Searching : DiscoveryStatus
    /** NsdManager refused to start: usually local-network access denied or Wi-Fi off. */
    data class Failed(val code: Int) : DiscoveryStatus
}

/**
 * mDNS browse for `_couchloom-cast._tcp` with the platform NsdManager: no Play services, no
 * always-on listener. Runs only while a screen asks for it (P02) and stops when it leaves.
 */
class Discovery(context: Context) {
    private val nsd = context.getSystemService(Context.NSD_SERVICE) as NsdManager
    private val executor: Executor = ContextCompat.getMainExecutor(context)
    private val found = MutableStateFlow<List<DiscoveredTv>>(emptyList())
    private val status = MutableStateFlow<DiscoveryStatus>(DiscoveryStatus.Idle)
    val tvs: StateFlow<List<DiscoveredTv>> = found.asStateFlow()
    val state: StateFlow<DiscoveryStatus> = status.asStateFlow()

    private var listener: NsdManager.DiscoveryListener? = null
    private val resolveQueue = ArrayDeque<NsdServiceInfo>()
    private var resolving = false

    fun start() {
        if (listener != null) return
        found.value = emptyList()
        val l = object : NsdManager.DiscoveryListener {
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                status.value = DiscoveryStatus.Failed(errorCode); listener = null
            }
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
            override fun onDiscoveryStarted(serviceType: String) { status.value = DiscoveryStatus.Searching }
            override fun onDiscoveryStopped(serviceType: String) { status.value = DiscoveryStatus.Idle }
            override fun onServiceFound(info: NsdServiceInfo) { enqueueResolve(info) }
            override fun onServiceLost(info: NsdServiceInfo) {
                found.value = found.value.filterNot { it.serviceName == info.serviceName }
            }
        }
        listener = l
        try {
            nsd.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, l)
        } catch (e: RuntimeException) {
            status.value = DiscoveryStatus.Failed(-1); listener = null
        }
    }

    fun stop() {
        listener?.let { runCatching { nsd.stopServiceDiscovery(it) } }
        listener = null
        resolveQueue.clear()
        resolving = false
        status.value = DiscoveryStatus.Idle
    }

    fun refresh() { stop(); start() }

    private fun enqueueResolve(info: NsdServiceInfo) {
        synchronized(resolveQueue) { resolveQueue.add(info) }
        pump()
    }

    @Suppress("DEPRECATION")
    private fun pump() {
        val next = synchronized(resolveQueue) {
            if (resolving) return
            resolveQueue.poll()?.also { resolving = true }
        } ?: return
        if (Build.VERSION.SDK_INT >= 34) {
            val cb = object : NsdManager.ServiceInfoCallback {
                override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) { done() }
                override fun onServiceUpdated(info: NsdServiceInfo) {
                    add(info); runCatching { nsd.unregisterServiceInfoCallback(this) }
                }
                override fun onServiceLost() {}
                override fun onServiceInfoCallbackUnregistered() { done() }
            }
            runCatching { nsd.registerServiceInfoCallback(next, executor, cb) }.onFailure { done() }
        } else {
            nsd.resolveService(next, object : NsdManager.ResolveListener {
                override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) { done() }
                override fun onServiceResolved(info: NsdServiceInfo) { add(info); done() }
            })
        }
    }

    private fun done() { synchronized(resolveQueue) { resolving = false }; pump() }

    @Suppress("DEPRECATION")
    private fun add(info: NsdServiceInfo) {
        val attrs = info.attributes.mapValues { (_, v) -> v?.toString(Charsets.UTF_8) }
        if (attrs["protocol"] != null && attrs["protocol"] != "1") return
        val addr = if (Build.VERSION.SDK_INT >= 34) {
            info.hostAddresses.firstOrNull { it is Inet4Address } ?: info.hostAddresses.firstOrNull()
        } else info.host
        val host = addr?.hostAddress?.substringBefore('%') ?: return
        val tv = DiscoveredTv(
            serviceName = info.serviceName,
            name = attrs["name"]?.take(64)?.ifBlank { null } ?: info.serviceName,
            tvId = attrs["tv_id"],
            host = host,
            port = info.port.takeIf { it in 1..65535 } ?: DEFAULT_PORT,
            fp = attrs["fp"]?.takeIf { it.length == 16 },
        )
        found.value = (found.value.filterNot { it.serviceName == tv.serviceName || (tv.tvId != null && it.tvId == tv.tvId) } + tv)
            .sortedBy { it.name.lowercase() }
    }

    companion object {
        const val SERVICE_TYPE = "_couchloom-cast._tcp"
        const val DEFAULT_PORT = 8771
    }
}
