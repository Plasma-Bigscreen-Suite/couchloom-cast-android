package io.github.plasmabigscreensuite.couchloomcast.testing

import android.view.View
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

/** The size and density of a Pixel 10, and about the height of its keyboard with the suggestion strip. */
const val PHONE = "w411dp-h923dp-420dpi"
const val KEYBOARD_DP = 336

/** The same phone on its side, with the lower keyboard it then has. */
const val PHONE_SIDEWAYS = "w923dp-h411dp-land-420dpi"
const val KEYBOARD_SIDEWAYS_DP = 210
const val NAVIGATION_BAR_DP = 24

/** As measured on a Pixel 10 on its side: a keyboard with a toolbar, and the status bar the app draws behind. */
const val KEYBOARD_SIDEWAYS_TALL_DP = 278
const val STATUS_BAR_DP = 24

/**
 * What Android tells an edge-to-edge window when the on-screen keyboard opens over [this] view, or closes
 * ([heightDp] 0): the window keeps its size and the keyboard is an inset that includes the navigation bar.
 */
fun View.showKeyboard(heightDp: Int = KEYBOARD_DP, statusBarDp: Int = 0) {
    fun px(dp: Int) = (dp * resources.displayMetrics.density).toInt()
    ViewCompat.dispatchApplyWindowInsets(
        rootView,
        WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, px(statusBarDp), 0, 0))
            .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, px(NAVIGATION_BAR_DP)))
            .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, px(heightDp)))
            .setVisible(WindowInsetsCompat.Type.ime(), heightDp > 0)
            .build(),
    )
}
