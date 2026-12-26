package io.github.plasmabigscreensuite.couchloomcast.integration

import android.content.Intent
import android.os.Looper
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.test.core.app.ApplicationProvider
import io.github.plasmabigscreensuite.couchloomcast.CouchloomApplication
import io.github.plasmabigscreensuite.couchloomcast.MainActivity
import io.github.plasmabigscreensuite.couchloomcast.app.Connection
import io.github.plasmabigscreensuite.couchloomcast.core.PairingState
import io.github.plasmabigscreensuite.couchloomcast.store.TokenSealer
import io.github.plasmabigscreensuite.couchloomcast.testing.KEYBOARD_DP
import io.github.plasmabigscreensuite.couchloomcast.testing.KEYBOARD_SIDEWAYS_TALL_DP
import io.github.plasmabigscreensuite.couchloomcast.testing.PHONE_SIDEWAYS
import io.github.plasmabigscreensuite.couchloomcast.testing.STATUS_BAR_DP
import io.github.plasmabigscreensuite.couchloomcast.testing.PHONE
import io.github.plasmabigscreensuite.couchloomcast.testing.PlainSealer
import io.github.plasmabigscreensuite.couchloomcast.testing.showKeyboard
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config

/** The app as shipped, except that tokens are not sealed: the Keystore exists only on a device. */
class LoopbackApp : CouchloomApplication() {
    override fun newSealer(): TokenSealer = PlainSealer()
}

/**
 * Pairing by address and code in the real Activity, over the real network stack, on a phone-sized screen with
 * the on-screen keyboard open: every button needed is above the keyboard.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = LoopbackApp::class, qualifiers = PHONE)
class PairByAddressFlowTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val tv = FakeReceiver()
    private val app: LoopbackApp get() = ApplicationProvider.getApplicationContext()
    private val ui get() = app.controller.ui.value
    private lateinit var ac: ActivityController<MainActivity>

    @After fun close() { ac.pause().stop().destroy(); tv.close() }

    private fun eventually(what: String, check: () -> Boolean) {
        val end = System.currentTimeMillis() + 15_000
        while (!check()) {
            if (System.currentTimeMillis() > end) throw AssertionError("Timed out waiting for $what: ${ui.pairing} ${ui.connection} ${tv.log}")
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(20)
        }
        rule.waitForIdle()
    }

    private fun tap(text: String) { rule.onNode(hasText(text) and hasClickAction()).performClick(); rule.waitForIdle() }

    private fun type(text: String) {
        rule.onNode(hasSetTextAction()).performClick()
        rule.runOnUiThread { ac.get().window.decorView.showKeyboard() }
        rule.onNode(hasSetTextAction()).performTextInput(text)
        rule.waitForIdle()
    }

    private fun closeKeyboard() { rule.runOnUiThread { ac.get().window.decorView.showKeyboard(0) }; rule.waitForIdle() }

    private fun assertAboveTheKeyboard(button: String) {
        val keyboard = rule.onNode(isRoot()).getBoundsInRoot().height - KEYBOARD_DP.dp
        val bottom = rule.onNode(hasText(button) and hasClickAction()).getBoundsInRoot().bottom
        assertTrue("$button ends at $bottom, the keyboard starts at $keyboard", bottom <= keyboard)
    }

    /** On its side under a tall keyboard: what is typed can be seen, and the button is reached by scrolling. */
    @Test @Config(qualifiers = PHONE_SIDEWAYS)
    fun findsTheTvByAddressSidewaysWithoutClosingTheKeyboard() {
        ac = Robolectric.buildActivity(MainActivity::class.java, Intent(Intent.ACTION_MAIN)).setup()
        rule.waitForIdle()
        tap("Find your TV")
        rule.onNode(hasText("Enter TV address") and hasClickAction()).performScrollTo()
        tap("Enter TV address")
        val field = rule.onNode(hasSetTextAction())
        field.performClick()
        rule.runOnUiThread { ac.get().window.decorView.showKeyboard(KEYBOARD_SIDEWAYS_TALL_DP, STATUS_BAR_DP) }
        field.performTextInput("${tv.host}:${tv.port}")
        rule.waitForIdle()
        // One unit of slack: the keyboard's height is rounded to whole pixels.
        val keyboard = rule.onNode(isRoot()).getBoundsInRoot().height - KEYBOARD_SIDEWAYS_TALL_DP.dp + 1.dp
        field.getBoundsInRoot().let { assertTrue("the whole field ($it) is above the keyboard ($keyboard)", it.height >= 56.dp && it.bottom <= keyboard) }
        val connect = rule.onNode(hasText("Connect") and hasClickAction())
        connect.performScrollTo()
        connect.getBoundsInRoot().let { assertTrue("Connect ($it) is above the keyboard ($keyboard)", it.height >= 48.dp && it.bottom <= keyboard) }
        connect.performClick()
        eventually("the TV to answer") { ui.pairing is PairingState.Verify }
    }

    @Test fun pairsByAddressAndCodeWithoutClosingTheKeyboard() {
        ac = Robolectric.buildActivity(MainActivity::class.java, Intent(Intent.ACTION_MAIN)).setup()
        rule.waitForIdle()
        tap("Find your TV")
        tap("Enter TV address")
        type("${tv.host}:${tv.port}")
        assertAboveTheKeyboard("Connect")
        tap("Connect")
        closeKeyboard()
        eventually("the TV to answer") { ui.pairing is PairingState.Verify }
        tap("Continue")

        type("7KQ4")
        rule.onNode(hasSetTextAction()).performImeAction()
        rule.onNode(hasText("That code has 8 letters and numbers, like 7KQ4-MXD2.")).assertIsDisplayed()
        assertFalse("half a code is not sent", tv.log.any { it.endsWith("/pair/start") })
        type("MXD2")
        val pair = "Pair with ${(ui.pairing as PairingState.NeedCode).name}"
        assertAboveTheKeyboard(pair)
        // This time with the keyboard's own Done key.
        rule.onNode(hasSetTextAction()).performImeAction()
        closeKeyboard()
        eventually("both screens to show the same code") { ui.pairing is PairingState.Waiting }
        tv.approve()
        eventually("the phone to be paired and connected") { ui.connection == Connection.Online }
        assertEquals(tv.tvId, app.store.tvs.value.single().tvId)
    }
}
