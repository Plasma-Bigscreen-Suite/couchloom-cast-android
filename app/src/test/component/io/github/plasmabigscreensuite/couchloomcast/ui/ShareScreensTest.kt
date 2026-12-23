package io.github.plasmabigscreensuite.couchloomcast.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import io.github.plasmabigscreensuite.couchloomcast.core.Fixtures
import io.github.plasmabigscreensuite.couchloomcast.core.ResolveResponse
import io.github.plasmabigscreensuite.couchloomcast.core.WireJson
import io.github.plasmabigscreensuite.couchloomcast.ui.screens.MoreScreen
import io.github.plasmabigscreensuite.couchloomcast.ui.screens.PreviewModel
import io.github.plasmabigscreensuite.couchloomcast.ui.screens.PreviewScreen
import io.github.plasmabigscreensuite.couchloomcast.ui.screens.QuickShareModel
import io.github.plasmabigscreensuite.couchloomcast.ui.screens.QuickShareModel.State
import io.github.plasmabigscreensuite.couchloomcast.ui.screens.QuickShareSheet
import io.github.plasmabigscreensuite.couchloomcast.ui.screens.ShareTvScreen
import io.github.plasmabigscreensuite.couchloomcast.ui.screens.TvChoice
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The quick-share sheet (P25), the preview's choices (P26) and the sharing settings (P21, P27). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = TALL)
class ShareScreensTest {
    @get:Rule val rule = createComposeRule()

    private val taps = mutableListOf<String>()

    /** The dimmed area around the sheet: it closes on a tap, and has no label of its own. */
    private val scrim = SemanticsMatcher("the scrim") {
        it.config.getOrNull(SemanticsActions.OnClick)?.label == "Close" && SemanticsProperties.ContentDescription !in it.config
    }

    private fun sheet(state: State, line: String? = "Opening Alpine Light (2025) in Stremio TV") {
        var m by mutableStateOf(QuickShareModel(state, "Living Room TV", "Sent to Living Room TV", line, "Stremio TV · matched from a Netflix link", "/art/a"))
        rule.show {
            QuickShareSheet(m, onUndo = { taps += "undo" }, onChange = { taps += "change" }, onRemote = { taps += "remote" },
                onCancel = { taps += "cancel" }, onDone = { taps += "done" })
        }
    }

    @Test fun sentOffersUndoAndChange() {
        sheet(State.SENT)
        rule.onNode(hasText("Sent to Living Room TV") and isLivePolite()).assertExists()
        rule.onNodeWithText("Opening Alpine Light (2025) in Stremio TV").assertExists()
        rule.onNodeWithText("Stremio TV · matched from a Netflix link").assertExists()
        rule.onNodeWithText("Undo").assert(hasRole(Role.Button)).performClick()
        rule.onNodeWithText("Change").performClick()
        rule.onNodeWithContentDescription("Close").performClick()
        assertEquals(listOf("undo", "change", "done"), taps)
        rule.onNodeWithText("Couchloom Cast").assertExists()
    }

    @Test fun tappingOutsideTheSheetClosesIt() {
        sheet(State.SENT)
        // The sheet itself swallows taps; the scrim above it closes.
        rule.onNodeWithText("Opening Alpine Light (2025) in Stremio TV").performClick()
        assertEquals(emptyList<String>(), taps)
        rule.onNode(scrim).performTouchInput { click(Offset(10f, 10f)) }
        assertEquals(listOf("done"), taps)
    }

    @Test fun workingCanBeCanceled() {
        sheet(State.WORKING)
        rule.onNodeWithText("Undo").assertDoesNotExist()
        rule.onNodeWithText("Cancel").performClick()
        assertEquals(listOf("cancel"), taps)
    }

    @Test fun aCastThatCantBeUndoneOffersTheRemote() {
        sheet(State.CANT_UNDO)
        rule.onNodeWithText("Open remote").performClick()
        rule.onNodeWithText("Done").performClick()
        assertEquals(listOf("remote", "done"), taps)
    }

    @Test fun aFailureOffersChange() {
        sheet(State.FAILED)
        rule.onNodeWithText("Change").performClick()
        rule.onNodeWithText("Done").performClick()
        assertEquals(listOf("change", "done"), taps)
    }

    @Test fun finishedStatesOnlyClose() {
        sheet(State.UNDONE)
        rule.onNodeWithText("Undo").assertDoesNotExist()
        rule.onNodeWithText("Done").performClick()
        assertEquals(listOf("done"), taps)
    }

    @Test fun aRefusalHasNoMediaRow() {
        sheet(State.REFUSED, line = null)
        rule.onNodeWithText("Stremio TV · matched from a Netflix link").assertDoesNotExist()
        rule.onNodeWithText("Done").assertExists()
    }

    // ---- P26: the TV's problem with its choices ---------------------------------------------------------

    @Test fun aProblemWithChoicesLetsThePersonPick() {
        val r: ResolveResponse = WireJson.decodeFromJsonElement(ResolveResponse.serializer(), Fixtures.response("resolve-choices.json"))
        val picked = mutableListOf<Int>()
        rule.show {
            PreviewScreen(PreviewModel("Living Room TV", r.candidates[0], "Stremio TV", true, "play_now", loading = false,
                problem = r.problem!!.message, offline = false, sending = false, choices = r.candidates),
                onChoose = { picked += it }, onClose = { taps += "close" })
        }
        rule.onNode(hasText("Stremio TV has no exact match for Alpine Light (2025)") and isLivePolite()).assertExists()
        rule.onNodeWithText("Nothing was sent. Choose what to open on Living Room TV.").assertExists()
        rule.onNodeWithText("Matched by title only; check it is the right one").assertExists()
        rule.onNodeWithText("The TV can only open this page; playback is not verified").assertExists()
        rule.onNodeWithText("Play now").assertDoesNotExist()
        rule.onNodeWithText("Alpine Light Stories").performClick()
        rule.onNodeWithContentDescription("Choose Alpine Light").performClick()
        rule.onNodeWithContentDescription("Close").performClick()
        assertEquals(listOf(0, 1), picked)
        assertEquals(listOf("close"), taps)
    }

    @Test fun aChoiceWithoutNotesNamesItsPlayer() {
        val r: ResolveResponse = WireJson.decodeFromJsonElement(ResolveResponse.serializer(), Fixtures.response("resolve-choices.json"))
        val plain = r.candidates.map { it.copy(notes = emptyList()) } + r.candidates[0].copy(notes = emptyList(), players = emptyList())
        rule.show {
            PreviewScreen(PreviewModel("Living Room TV", plain[0], "Stremio TV", true, "play_now", loading = false,
                problem = null, offline = false, sending = false, choices = plain))
        }
        rule.onNodeWithText("Opens in Stremio TV").assertExists()
        rule.onNodeWithText("Opens in Web browser").assertExists()
    }

    @Test fun choicesWaitForLoading() {
        val r: ResolveResponse = WireJson.decodeFromJsonElement(ResolveResponse.serializer(), Fixtures.response("resolve-choices.json"))
        rule.show {
            PreviewScreen(PreviewModel("Living Room TV", null, null, true, "play_now", loading = true,
                problem = null, offline = false, sending = false, choices = r.candidates))
        }
        rule.onNodeWithText("Checking where this will open…").assertExists()
    }

    // ---- sharing settings --------------------------------------------------------------------------------

    @Test fun moreHasTheSharingSection() {
        var on by mutableStateOf(true)
        rule.show {
            MoreScreen("Living Room TV and 1 more", privateSession = false, mediaControls = true, nearbyDiscovery = true,
                quickShare = on, shareTvSummary = "Ask each time", onQuickShare = { on = it }, onShareTv = { taps += "shareTv" })
        }
        rule.onNode(hasText("Quick share") and hasState("On")).performClick()
        assertEquals(false, on)
        rule.onNode(hasText("Quick share") and hasState("Off")).assertExists()
        rule.onNodeWithText("Default TV for sharing").performClick()
        rule.onNodeWithText("Ask each time").assertExists()
        assertEquals(listOf("shareTv"), taps)
    }

    @Test fun withOneTvThereIsNoDefaultToChoose() {
        rule.show { MoreScreen("Living Room TV", privateSession = false, mediaControls = true, nearbyDiscovery = true) }
        rule.onNodeWithText("Quick share").assertExists()
        rule.onNodeWithText("Default TV for sharing").assertDoesNotExist()
    }

    @Test fun theDefaultTvIsPicked() {
        val picks = mutableListOf<String?>()
        rule.show {
            ShareTvScreen(listOf(TvChoice("tv-1", "Living Room TV", "Paired", true, false), TvChoice("tv-2", "Bedroom TV", "Paired", false, false)),
                askEachTime = false, onPick = { picks += it }, onBack = { taps += "back" })
        }
        rule.onNode(hasText("Living Room TV")).assertExists()
        rule.onNodeWithContentDescription("Selected").assertExists()
        rule.onNodeWithText("Bedroom TV").performClick()
        rule.onNodeWithText("Ask each time").performClick()
        rule.onNodeWithContentDescription("Back").performClick()
        assertEquals(listOf("tv-2", null), picks)
        assertEquals(listOf("back"), taps)
    }
}
