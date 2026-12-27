package io.github.plasmabigscreensuite.couchloomcast.ui

import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.plasmabigscreensuite.couchloomcast.core.Fixtures
import io.github.plasmabigscreensuite.couchloomcast.core.Permissions
import io.github.plasmabigscreensuite.couchloomcast.core.ResolveResponse
import io.github.plasmabigscreensuite.couchloomcast.core.WireJson
import io.github.plasmabigscreensuite.couchloomcast.core.You
import io.github.plasmabigscreensuite.couchloomcast.ui.components.Dest
import kotlinx.serialization.json.decodeFromJsonElement
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Sharing settings in More, the default TV for sharing, and choosing among the TV's choices on the preview. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = TALL)
class AppNavShareTest {
    @get:Rule val rule = createComposeRule()
    private val h = NavHarness(rule, household.copy(you = You(permissions = Permissions(interrupt = "play_now", remote = true, history = true))))
    private val host = NamedHost()

    @After fun end() = h.close()

    @Test fun quickShareIsSwitchedInMore() {
        h.launch(host, start = Dest.More.route)
        rule.onNode(hasText("Quick share") and hasState("On")).performClick()
        assertFalse(h.ui.settings.quickShare)
        // With one TV there is no default to choose.
        rule.onNodeWithText("Default TV for sharing").assertDoesNotExist()
    }

    @Test fun theDefaultTvForSharingIsChosenFromMore() {
        h.pairOther("tv-bedroom", "Bedroom TV", "192.0.2.11")
        h.launch(host, start = Dest.More.route)
        rule.onNodeWithText("Ask each time").assertExists()
        rule.onNodeWithText("Default TV for sharing").performClick()
        assertEquals(Routes.SHARE_TV, h.route)
        rule.onNodeWithText("Bedroom TV").performClick()
        assertEquals("tv-bedroom", h.ui.settings.shareTvId)
        assertEquals(Dest.More.route, h.route)
        rule.onNodeWithText("Bedroom TV").assertExists()
        rule.onNodeWithText("Default TV for sharing").performClick()
        rule.onNodeWithText("Ask each time").performClick()
        assertNull(h.ui.settings.shareTvId)
        rule.onNodeWithText("Default TV for sharing").performClick()
        rule.onNodeWithContentDescription("Back").performClick()
        assertEquals(Dest.More.route, h.route)
    }

    @Test fun aDefaultTvThatIsGoneIsNotQuietlyReplaced() {
        h.launch(host, start = Dest.More.route)
        h.c.setShareTv("tv-gone"); rule.waitForIdle()
        rule.onNodeWithText("The TV you chose is no longer paired").assertExists()
        rule.onNodeWithText("Default TV for sharing").performClick()
        rule.onNodeWithText("Ask each time").performClick()
        // One TV and no other default: nothing to choose.
        rule.onNodeWithText("Default TV for sharing").assertDoesNotExist()
    }

    @Test fun aTvThatNeedsPairingAgainSaysSo() {
        h.pairOther("tv-bedroom", "Bedroom TV", "192.0.2.11")
        h.store.markRevoked("tv-bedroom")
        h.launch(host, start = Dest.More.route)
        h.go(Routes.SHARE_TV)
        rule.onNodeWithText("Needs pairing again").assertExists()
    }

    @Test fun aProblemsChoicesArePickedThenSent() {
        h.api.onResolve = { WireJson.decodeFromJsonElement<ResolveResponse>(Fixtures.response("resolve-choices.json")) }
        h.launch(host)
        h.c.previewLink(h.tvId, "https://www.disneyplus.com/movies/alpine-light/1a2b3c4d5e6f")
        h.go(Routes.PREVIEW)
        rule.onNodeWithText("Stremio TV has no exact match for Alpine Light (2025)").assertExists()
        rule.onNodeWithText("Play now").assertDoesNotExist()
        rule.onNode(hasContentDescription("Choose Alpine Light")).performClick()
        rule.waitForIdle()
        // The chosen candidate is previewed like any other, without the problem.
        rule.onNodeWithText("Stremio TV has no exact match for Alpine Light (2025)").assertDoesNotExist()
        rule.onNodeWithText("Web browser").assertExists()
        rule.onNodeWithText("Play now").performClick()
        rule.waitForIdle()
        val sent = h.api.calls.single { it.startsWith("command ") }
        assertTrue(sent.endsWith(" play_now"))
        assertEquals(1, h.ui.commands.single().body.candidate)
        assertEquals("browser", h.ui.commands.single().body.player)
    }

    @Test fun aChoiceNoAppCanOpenKeepsTheReasonOnTheNextStep() {
        h.api.onResolve = { WireJson.decodeFromJsonElement<ResolveResponse>(Fixtures.noApp()) }
        h.launch(host)
        h.c.previewLink(h.tvId, "https://www.imdb.com/title/tt0111161/")
        h.go(Routes.PREVIEW)
        rule.onNodeWithText(Fixtures.NO_APP).assertExists()
        rule.onNode(hasContentDescription("Choose Alpine Light")).performClick()
        rule.waitForIdle()
        rule.onNodeWithText("No compatible player").assertExists()
        rule.onNodeWithText("No installed app on Living Room TV can open this. Nothing was sent.").assertExists()
        rule.onNodeWithText("Phone permissions", substring = true).assertDoesNotExist()
        assertTrue(h.api.calls.none { it.startsWith("command ") })
    }
}
