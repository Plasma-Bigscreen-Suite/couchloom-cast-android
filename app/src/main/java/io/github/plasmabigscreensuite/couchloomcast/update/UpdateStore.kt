package io.github.plasmabigscreensuite.couchloomcast.update

import android.content.SharedPreferences
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The updater's own preferences and the outcome of the last check. Nothing here leaves the phone. */
class UpdateStore(private val prefs: SharedPreferences) {
    data class Values(
        val auto: Boolean = true,
        val wifiOnly: Boolean = true,
        /** Epoch seconds of the last finished check, or null before the first. */
        val lastCheck: Long? = null,
        val lastResult: String? = null,
    )

    private val state = MutableStateFlow(read())
    val values: StateFlow<Values> = state.asStateFlow()

    private fun read() = Values(
        auto = prefs.getBoolean(AUTO, true),
        wifiOnly = prefs.getBoolean(WIFI_ONLY, true),
        lastCheck = prefs.getLong(LAST_CHECK, -1).takeIf { it >= 0 },
        lastResult = prefs.getString(LAST_RESULT, null),
    )

    fun setAuto(on: Boolean) = write { putBoolean(AUTO, on) }
    fun setWifiOnly(on: Boolean) = write { putBoolean(WIFI_ONLY, on) }
    fun recordCheck(atSeconds: Long, result: String) = write { putLong(LAST_CHECK, atSeconds); putString(LAST_RESULT, result) }

    private fun write(f: SharedPreferences.Editor.() -> Unit) {
        prefs.edit { f() }
        state.value = read()
    }

    private companion object {
        const val AUTO = "auto_update"
        const val WIFI_ONLY = "auto_update_wifi_only"
        const val LAST_CHECK = "last_check"
        const val LAST_RESULT = "last_result"
    }
}
