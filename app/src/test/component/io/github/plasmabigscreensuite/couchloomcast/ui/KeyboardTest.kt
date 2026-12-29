package io.github.plasmabigscreensuite.couchloomcast.ui

import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import io.github.plasmabigscreensuite.couchloomcast.testing.FakeVoice
import io.github.plasmabigscreensuite.couchloomcast.testing.KEYBOARD_DP
import io.github.plasmabigscreensuite.couchloomcast.testing.KEYBOARD_SIDEWAYS_DP
import io.github.plasmabigscreensuite.couchloomcast.testing.KEYBOARD_SIDEWAYS_TALL_DP
import io.github.plasmabigscreensuite.couchloomcast.testing.PHONE
import io.github.plasmabigscreensuite.couchloomcast.testing.PHONE_SIDEWAYS
import io.github.plasmabigscreensuite.couchloomcast.testing.STATUS_BAR_DP
import io.github.plasmabigscreensuite.couchloomcast.testing.showKeyboard
import io.github.plasmabigscreensuite.couchloomcast.ui.components.Dest
import io.github.plasmabigscreensuite.couchloomcast.ui.components.ScreenScaffold
import io.github.plasmabigscreensuite.couchloomcast.ui.screens.AddressEntryScreen
import io.github.plasmabigscreensuite.couchloomcast.ui.screens.CodeEntryScreen
import io.github.plasmabigscreensuite.couchloomcast.ui.screens.LinkEntryScreen
import io.github.plasmabigscreensuite.couchloomcast.ui.screens.RoomLine
import io.github.plasmabigscreensuite.couchloomcast.ui.screens.VoicePanel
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

    /**
     * A tall keyboard on its side leaves about 109 dp, less than the title, a field and a button need. All of it
     * scrolls then: the field being typed in is shown at once and keeps its focus, and the rest is a swipe away.
     */
    private fun scrollsWhenCramped(button: String, title: String) {
        fun tall(heightDp: Int) { rule.runOnUiThread { view.showKeyboard(heightDp, STATUS_BAR_DP) }; rule.waitForIdle() }
        val field = rule.onNode(hasSetTextAction())
        // One unit of slack: the keyboard's height is rounded to whole pixels.
        val keyboardTop = screenHeight - KEYBOARD_SIDEWAYS_TALL_DP.dp + 1.dp
        tall(0)
        val before = bounds(title) to bounds(button)
        field.performClick()
        // It slides in, as on a phone.
        for (step in 1..6) tall(KEYBOARD_SIDEWAYS_TALL_DP * step / 6)
        fun fieldIsShown(after: String) {
            val f = field.getBoundsInRoot()
            assertTrue("$after the whole field is visible, not ${f.height}", f.height >= 56.dp)
            assertTrue("$after the field ($f) is between the status bar and the keyboard ($keyboardTop)", f.top >= STATUS_BAR_DP.dp && f.bottom <= keyboardTop)
        }
        fieldIsShown("once the keyboard is open,")
        field.assertIsFocused()
        field.performTextInput("7KQ4MXD2")
        rule.waitForIdle()
        fieldIsShown("while typing,")
        // The rest is reached by scrolling, not covered for good.
        rule.onNodeWithText(button).performScrollTo()
        assertTrue("$button is whole: ${bounds(button)}", bounds(button).let { it.bottom <= keyboardTop && it.height >= 48.dp })
        rule.onNodeWithText(button).assertIsEnabled()
        rule.onNodeWithText(title).performScrollTo().assertIsDisplayed()
        field.performScrollTo()
        fieldIsShown("scrolled back,")
        tall(0)
        assertEquals("the title and the button are pinned again once the keyboard is closed", before, bounds(title) to bounds(button))
        assertTrue("the field stays in view", field.getBoundsInRoot().height >= 56.dp)
        field.assertIsFocused()
    }

    @Test @Config(qualifiers = PHONE_SIDEWAYS)
    fun addressUnderATallKeyboardSideways() {
        val sent = mutableListOf<String>()
        open { AddressEntryScreen(onSubmit = { sent += it }) }
        scrollsWhenCramped("Connect", "Enter TV address")
        rule.onNodeWithText("Connect").performClick()
        assertEquals(listOf("7KQ4MXD2"), sent)
    }

    @Test @Config(qualifiers = PHONE_SIDEWAYS)
    fun codeUnderATallKeyboardSideways() {
        open { CodeEntryScreen("Living Room TV", error = null, busy = false) }
        scrollsWhenCramped("Pair with Living Room TV", "Enter pairing code")
    }

    @Test @Config(qualifiers = PHONE_SIDEWAYS)
    fun linkUnderATallKeyboardSideways() {
        open { LinkEntryScreen(RoomLine("Living Room TV", "Connected", true)) }
        scrollsWhenCramped("Preview on phone", "Send a link")
    }

    /** The assistant's panel, over a screen as in the app. */
    @Composable private fun Assistant() = Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        VoicePanel(FakeVoice.ready, "Living Room TV", typing = true, draft = "Lights off")
    }

    @Test fun aTypedRequestStaysAboveTheKeyboard() {
        open { Assistant() }
        rule.onNode(hasSetTextAction()).assertIsFocused()
        keyboard(KEYBOARD_DP)
        val top = screenHeight - KEYBOARD_DP.dp
        assertTrue(bounds("Speak instead").bottom <= top)
        assertTrue(rule.onNode(hasSetTextAction()).getBoundsInRoot().let { it.height >= 56.dp && it.bottom <= bounds("Send").top })
    }

    @Test @Config(qualifiers = PHONE_SIDEWAYS)
    fun aTypedRequestUnderATallKeyboardSideways() {
        open { Assistant() }
        for (step in 0..6) { rule.runOnUiThread { view.showKeyboard(KEYBOARD_SIDEWAYS_TALL_DP * step / 6, STATUS_BAR_DP) }; rule.waitForIdle() }
        val top = screenHeight - KEYBOARD_SIDEWAYS_TALL_DP.dp + 1.dp
        val field = rule.onNode(hasSetTextAction()).assertIsFocused()
        field.getBoundsInRoot().let { assertTrue("the field ($it) is between the status bar and the keyboard ($top)", it.height >= 56.dp && it.top >= STATUS_BAR_DP.dp && it.bottom <= top) }
        rule.onNodeWithText("Send").performScrollTo()
        assertTrue(bounds("Send").let { it.height >= 48.dp && it.bottom <= top })
        rule.onNodeWithText("Type to the assistant").performScrollTo().assertIsDisplayed()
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
