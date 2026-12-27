package io.github.plasmabigscreensuite.couchloomcast.integration

import android.content.Intent
import android.os.Looper
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import io.github.plasmabigscreensuite.couchloomcast.MainActivity
import io.github.plasmabigscreensuite.couchloomcast.app.Connection
import io.github.plasmabigscreensuite.couchloomcast.core.Fixtures
import io.github.plasmabigscreensuite.couchloomcast.testing.PHONE
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config

/** A link to something no app on the TV can open, in the real Activity over the real network stack. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = LoopbackApp::class, qualifiers = PHONE)
class NoAppForLinkFlowTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val tv = FakeReceiver()
    private val app: LoopbackApp get() = ApplicationProvider.getApplicationContext()
    private val ui get() = app.controller.ui.value
    private lateinit var ac: ActivityController<MainActivity>

    @After fun close() { ac.pause().stop().destroy(); tv.close() }

    private fun eventually(what: String, check: () -> Boolean) {
        val end = System.currentTimeMillis() + 15_000
        while (!check()) {
            if (System.currentTimeMillis() > end) throw AssertionError("Timed out waiting for $what: ${ui.connection} ${ui.preview} ${tv.log}")
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(20)
        }
        rule.waitForIdle()
    }

    @Test fun theMissingAppIsNamedOnBothSteps() {
        tv.trust("fixture-token-d-1")
        tv.allowInterrupt("play_now")
        tv.resolveBody = Fixtures.noApp()
        app.store.add(tv.tvId, "Living Room TV", tv.host, tv.port, tv.pin, "d-1", "fixture-token-d-1")
        shadowOf(Looper.getMainLooper()).idle()
        app.controller.selectTv(tv.tvId)
        ac = Robolectric.buildActivity(MainActivity::class.java, Intent(MainActivity.ACTION_SEND_LINK)).setup()
        eventually("the connection") { ui.connection == Connection.Online }
        rule.onNode(hasSetTextAction()).performTextInput("https://www.imdb.com/title/tt0111161/")
        rule.onNode(hasText("Preview on phone") and hasClickAction()).performClick()
        eventually("the TV's answer") { ui.preview?.resolve != null }
        rule.onNodeWithText(Fixtures.NO_APP).assertExists()

        rule.onNode(hasContentDescription("Choose Alpine Light")).performClick()
        rule.waitForIdle()
        rule.onNodeWithText("No installed app on ${ui.preview!!.tvName} can open this. Nothing was sent.").assertExists()
        rule.onNodeWithText("Phone permissions", substring = true).assertDoesNotExist()
        assertFalse(tv.log.toString(), "POST /api/v1/commands" in tv.log)
    }
}
