package io.github.plasmabigscreensuite.couchloomcast.mirror

import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build
import android.util.Log

/**
 * Asks Android to favour delay over power on the Wi-Fi link while a mirror is live. Held is not the
 * same as applied: Android applies the low-latency lock only while the screen is on and this app is
 * in front (a foreground service alone doesn't count), so it does nothing while another app is
 * being mirrored. The high-performance lock also counts in the background, but Android 14 and later
 * turn it into a low-latency one; Android 10 to 13 use whichever of the two applies.
 */
class MirrorWifiLock(context: Context) {
    private val wifi: WifiManager? = context.applicationContext.getSystemService(WifiManager::class.java)
    private var held = emptyList<Pair<String, WifiManager.WifiLock>>()

    /** What is held now: `low-latency`, `high-perf`, both, or `none`. */
    val state: String get() = held.joinToString("+") { it.first }.ifEmpty { "none" }

    /** A lock Android refuses is left out: the mirror goes on without it. */
    fun acquire() {
        release()
        held = kinds().mapNotNull { (name, mode) ->
            runCatching { wifi?.createWifiLock(mode, "couchloom-mirror")?.apply { setReferenceCounted(false); acquire() } }
                .onFailure { Log.w(TAG, "no $name Wi-Fi lock: ${it.message}") }
                .getOrNull()?.let { name to it }
        }
        Log.i(TAG, "Wi-Fi lock held: $state")
    }

    fun release() {
        if (held.isEmpty()) return
        held.forEach { it.second.release() }
        held = emptyList()
        Log.i(TAG, "Wi-Fi lock held: $state")
    }

    private fun kinds() = buildList {
        if (Build.VERSION.SDK_INT >= 29) add("low-latency" to WifiManager.WIFI_MODE_FULL_LOW_LATENCY)
        @Suppress("DEPRECATION")
        if (Build.VERSION.SDK_INT < 34) add("high-perf" to WifiManager.WIFI_MODE_FULL_HIGH_PERF)
    }

    private companion object { const val TAG = "CouchloomMirror" }
}
