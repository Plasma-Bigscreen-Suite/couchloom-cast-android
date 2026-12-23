package io.github.plasmabigscreensuite.couchloomcast.ui

import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import io.github.plasmabigscreensuite.couchloomcast.testing.KEYBOARD_DP
import io.github.plasmabigscreensuite.couchloomcast.testing.KEYBOARD_SIDEWAYS_DP
import io.github.plasmabigscreensuite.couchloomcast.testing.PHONE
import io.github.plasmabigscreensuite.couchloomcast.testing.PHONE_SIDEWAYS
import io.github.plasmabigscreensuite.couchloomcast.testing.showKeyboard
import io.github.plasmabigscreensuite.couchloomcast.ui.components.Dest
import io.github.plasmabigscreensuite.couchloomcast.ui.components.ScreenScaffold
import io.github.plasmabigscreensuite.couchloomcast.ui.screens.AddressEntryScreen
import io.github.plasmabigscreensuite.couchloomcast.ui.screens.CodeEntryScreen
import io.github.plasmabigscreensuite.couchloomcast.ui.screens.LinkEntryScreen
import io.github.plasmabigscreensuite.couchloomcast.ui.screens.RoomLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Screens with a text field while the on-screen keyboard is open: the field and the button stay above it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = PHONE)
class KeyboardTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private lateinit var view: View

    /** Shows [content] edge to edge with the window's own insets, as MainActivity does. */
    private fun open(content: @Composable () -> Unit) {
        rule.runOnUiThread { rule.activity.enableEdgeToEdge() }
        rule.show(insets = null) { view = LocalView.current; content() }
    }

    private fun keyboard(heightDp: Int) { rule.runOnUiThread { view.showKeyboard(heightDp) }; rule.waitForIdle() }

    private fun bounds(text: String): DpRect = rule.onNodeWithText(text).getBoundsInRoot()
    private val screenHeight get() = rule.onRoot().getBoundsInRoot().height

    /** The keyboard opens while typing: [button] and the field are above it, and closing it puts both back. */
    private fun staysReachable(button: String) {
        keyboard(0)
        val field = rule.onNode(hasSetTextAction())
        val before = bounds(button) to field.getBoundsInRoot()
        assertTrue("the button starts at the bottom", before.first.bottom > screenHeight - KEYBOARD_DP.dp)
        field.performClick()
        keyboard(KEYBOARD_DP)
        val top = screenHeight - KEYBOARD_DP.dp
        val (b, f) = bounds(button) to field.getBoundsInRoot()
        assertTrue("$button ends at ${b.bottom}, the keyboard starts at $top", b.bottom <= top)
        assertTrue("$button rests on the keyboard, without a second navigation bar gap", b.bottom > top - 80.dp)
        assertTrue("the field (to ${f.bottom}) is above the button (from ${b.top})", f.bottom <= b.top)
        keyboard(0)
        assertEquals("unchanged once the keyboard is closed", before, bounds(button) to field.getBoundsInRoot())
    }

    @Test fun connectStaysAboveTheKeyboard() {
        val sent = mutableListOf<String>()
        open { AddressEntryScreen(onSubmit = { sent += it }) }
        staysReachable("Connect")
        keyboard(KEYBOARD_DP)
        rule.onNode(hasSetTextAction()).performTextInput("192.0.2.10")
        rule.onNodeWithText("Connect").assertIsEnabled().performClick()
        assertEquals(listOf("192.0.2.10"), sent)
    }

    @Test fun pairStaysAboveTheKeyboard() {
        open { CodeEntryScreen("Living Room TV", error = null, busy = false) }
        staysReachable("Pair with Living Room TV")
    }

    @Test fun previewAndPasteStayAboveTheKeyboard() {
        open { LinkEntryScreen(RoomLine("Living Room TV", "Connected", true)) }
        staysReachable("Paste from clipboard")
        keyboard(KEYBOARD_DP)
        assertTrue(bounds("Preview on phone").bottom <= bounds("Paste from clipboard").top)
    }

    /** On its side the phone has little room above the keyboard: the field being typed in and the main button get it. */
    private fun fitsSideways(button: String) {
        keyboard(0)
        rule.onNode(hasSetTextAction()).performClick()
        keyboard(KEYBOARD_SIDEWAYS_DP)
        val field = rule.onNode(hasSetTextAction()).getBoundsInRoot()
        assertTrue("$button is above the keyboard", bounds(button).bottom <= screenHeight - KEYBOARD_SIDEWAYS_DP.dp)
        // Bounds are clipped to what is visible.
        assertTrue("the whole field is visible, not ${field.height}", field.height >= 56.dp)
    }

    @Test @Config(qualifiers = PHONE_SIDEWAYS)
    fun addressAndConnectFitSideways() { open { AddressEntryScreen() }; fitsSideways("Connect") }

    @Test @Config(qualifiers = PHONE_SIDEWAYS)
    fun codeAndPairFitSideways() { open { CodeEntryScreen("Living Room TV", error = null, busy = false) }; fitsSideways("Pair with Living Room TV") }

    @Test @Config(qualifiers = PHONE_SIDEWAYS)
    fun linkAndPreviewFitSideways() {
        open { LinkEntryScreen(RoomLine("Living Room TV", "Connected", true)) }
        fitsSideways("Preview on phone")
        // Pasting gives way until the keyboard, which pastes too, is closed.
        rule.onNodeWithText("Paste from clipboard").assertDoesNotExist()
        keyboard(0)
        rule.onNodeWithText("Paste from clipboard").assertExists()
    }

    /** Typing on the TV happens in a dialog over the remote: the screen behind it does not move. */
    @Test fun screensWithTheDestinationBarKeepTheirLayout() {
        open { ScreenScaffold(header = {}, bottomBar = Dest.Remote) {} }
        keyboard(0)
        val bar = bounds("Remote")
        keyboard(KEYBOARD_DP)
        assertEquals(bar, bounds("Remote"))
    }
}
