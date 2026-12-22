package io.github.plasmabigscreensuite.couchloomcast.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.outlined.Tv
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertRangeInfoEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import io.github.plasmabigscreensuite.couchloomcast.ui.components.Artwork
import io.github.plasmabigscreensuite.couchloomcast.ui.components.ArtworkLoader
import io.github.plasmabigscreensuite.couchloomcast.ui.components.BottomBar
import io.github.plasmabigscreensuite.couchloomcast.ui.components.BrandHeader
import io.github.plasmabigscreensuite.couchloomcast.ui.components.CcBackground
import io.github.plasmabigscreensuite.couchloomcast.ui.components.CcSlider
import io.github.plasmabigscreensuite.couchloomcast.ui.components.CcSwitch
import io.github.plasmabigscreensuite.couchloomcast.ui.components.Dest
import io.github.plasmabigscreensuite.couchloomcast.ui.components.HeroIcon
import io.github.plasmabigscreensuite.couchloomcast.ui.components.IconAction
import io.github.plasmabigscreensuite.couchloomcast.ui.components.InfoNote
import io.github.plasmabigscreensuite.couchloomcast.ui.components.LocalArtworkLoader
import io.github.plasmabigscreensuite.couchloomcast.ui.components.MediaRow
import io.github.plasmabigscreensuite.couchloomcast.ui.components.NavIcon
import io.github.plasmabigscreensuite.couchloomcast.ui.components.Panel
import io.github.plasmabigscreensuite.couchloomcast.ui.components.PanelDivider
import io.github.plasmabigscreensuite.couchloomcast.ui.components.PanelRow
import io.github.plasmabigscreensuite.couchloomcast.ui.components.Pill
import io.github.plasmabigscreensuite.couchloomcast.ui.components.PrimaryButton
import io.github.plasmabigscreensuite.couchloomcast.ui.components.ProgressLine
import io.github.plasmabigscreensuite.couchloomcast.ui.components.RoomSelector
import io.github.plasmabigscreensuite.couchloomcast.ui.components.RoundButton
import io.github.plasmabigscreensuite.couchloomcast.ui.components.ScreenScaffold
import io.github.plasmabigscreensuite.couchloomcast.ui.components.SecondaryButton
import io.github.plasmabigscreensuite.couchloomcast.ui.components.SectionHeader
import io.github.plasmabigscreensuite.couchloomcast.ui.components.TextAction
import io.github.plasmabigscreensuite.couchloomcast.ui.components.TitleBar
import io.github.plasmabigscreensuite.couchloomcast.ui.components.ToggleRow
import io.github.plasmabigscreensuite.couchloomcast.ui.components.screenInsets
import io.github.plasmabigscreensuite.couchloomcast.ui.theme.Cc
import io.github.plasmabigscreensuite.couchloomcast.ui.theme.CouchloomMark
import io.github.plasmabigscreensuite.couchloomcast.ui.theme.CouchloomTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The shared building blocks, the scaffold and the theme. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = TALL)
class ComponentsTest {
    @get:Rule val rule = createComposeRule()

    // ---- artwork ---------------------------------------------------------------------------------

    @Test fun artworkDrawsTheImmediatePictureWithItsDescription() {
        val asked = mutableListOf<String>()
        rule.show(artwork = { ref -> asked += ref; if (ref == "has") ImageBitmap(2, 2) else null }) {
            Column {
                Artwork("has", description = "Poster")
                Artwork("missing", description = "Missing poster")
                Artwork(null, description = "No ref")
            }
        }
        rule.onNodeWithContentDescription("Poster").assertExists()
        // Without a picture only the placeholder icon is drawn, and it has no description.
        rule.onNodeWithContentDescription("Missing poster").assertDoesNotExist()
        rule.onNodeWithContentDescription("No ref").assertDoesNotExist()
        assertEquals(listOf("has", "missing"), asked)
    }

    @Test fun artworkLoadsThroughTheLoaderAndSurvivesFailures() {
        val asked = mutableListOf<String>()
        rule.show(artwork = null) {
            CompositionLocalProvider(LocalArtworkLoader provides ArtworkLoader { ref ->
                asked += ref
                if (ref == "boom") error("no network") else ImageBitmap(2, 2)
            }) {
                Column {
                    Artwork("/api/v1/art/a", description = "Loaded")
                    Artwork("boom", description = "Broken")
                }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithContentDescription("Loaded").assertExists()
        rule.onNodeWithContentDescription("Broken").assertDoesNotExist()
        assertEquals(setOf("/api/v1/art/a", "boom"), asked.toSet())
    }

    @Test fun defaultArtworkLoaderLoadsNothing() {
        rule.show(artwork = null) { Artwork("/api/v1/art/a", description = "Default") }
        rule.waitForIdle()
        rule.onNodeWithContentDescription("Default").assertDoesNotExist()
    }

    // ---- scaffold, insets, background -------------------------------------------------------------

    @Test fun scaffoldWithBottomBarFooterAndScroll() {
        val dests = mutableListOf<Dest>()
        val footer = mutableListOf<String>()
        rule.show {
            ScreenScaffold(header = { Text("Header") }, bottomBar = Dest.Queue, onDest = { dests += it },
                footer = { PrimaryButton("Footer action", { footer += "tap" }) }) { Text("Body") }
        }
        rule.onNodeWithText("Header").assertIsDisplayed()
        rule.onNodeWithText("Body").assertIsDisplayed()
        rule.onNodeWithText("Footer action").performClick()
        assertEquals(listOf("tap"), footer)
        rule.onNodeWithText("Queue").assert(hasState("Selected"))
        rule.onNodeWithText("More").performClick()
        assertEquals(listOf(Dest.More), dests)
    }

    @Test fun scaffoldWithoutBarOrScrollUsesTheSystemInsets() {
        var insets: PaddingValues? = null
        rule.show(insets = null) {
            ScreenScaffold(header = { Text("Focused task") }, scroll = false, tint = Color.Red,
                glow = Brush.verticalGradient(listOf(Color.Black, Color.White))) {
                insets = screenInsets()
                Text("Body without scroll")
            }
        }
        rule.onNodeWithText("Focused task").assertIsDisplayed()
        rule.onNodeWithText("Body without scroll").assertIsDisplayed()
        rule.onNodeWithText("Home").assertDoesNotExist()
        assertTrue("system bar insets are a real PaddingValues", insets != null)
    }

    @Test fun backgroundHostsContent() {
        rule.show { CcBackground { Text("On canvas") } }
        rule.onNodeWithText("On canvas").assertIsDisplayed()
    }

    // ---- headers ------------------------------------------------------------------------------------

    @Test fun brandHeaderShowsTheNameAsHeadingAndHelp() {
        var help = 0
        rule.show { BrandHeader(onHelp = { help++ }) }
        rule.onNodeWithText("Couchloom Cast").assert(isHeading())
        rule.onNodeWithContentDescription("Help").assert(hasRole(Role.Button)).performClick()
        assertEquals(1, help)
    }

    @Test fun brandHeaderPrefersItsTrailingContentAndCanHaveNeither() {
        rule.show {
            Column {
                BrandHeader(onHelp = {}, trailing = { Text("Trailing") })
                BrandHeader(onHelp = null)
            }
        }
        rule.onNodeWithText("Trailing").assertIsDisplayed()
        rule.onNodeWithContentDescription("Help").assertDoesNotExist()
        rule.onAllNodesWithText("Couchloom Cast").assertCountEquals(2)
    }

    @Test fun iconActionIsALabelledButton() {
        var taps = 0
        rule.show { IconAction(Icons.Outlined.Info, "About", { taps++ }) }
        val node = rule.onNodeWithContentDescription("About").assert(hasRole(Role.Button))
        assertEquals("About", node.clickLabel())
        node.performClick()
        assertEquals(1, taps)
    }

    @Test fun titleBarNavigationIconsAndSubtitle() {
        val navs = mutableListOf<String>()
        rule.show {
            Column {
                TitleBar("Backable", NavIcon.Back, { navs += "back" }, subtitle = "Sub line") { Text("Action") }
                TitleBar("Closable", NavIcon.Close, { navs += "close" })
                TitleBar("Minimizable", NavIcon.Down, { navs += "down" })
                TitleBar("Top level", nav = null)
            }
        }
        listOf("Backable", "Closable", "Minimizable", "Top level").forEach { rule.onNodeWithText(it).assert(isHeading()) }
        rule.onNodeWithText("Sub line").assertIsDisplayed()
        rule.onNodeWithText("Action").assertIsDisplayed()
        rule.onNodeWithContentDescription("Back").performClick()
        rule.onNodeWithContentDescription("Close").performClick()
        rule.onNodeWithContentDescription("Minimize").performClick()
        assertEquals(listOf("back", "close", "down"), navs)
    }

    @Test fun sectionHeaderIsAnUppercaseHeadingWithOptionalTrailing() {
        rule.show {
            Column {
                SectionHeader("Nearby") { Text("Spinner") }
                SectionHeader("Plain")
            }
        }
        rule.onNodeWithText("NEARBY").assert(isHeading())
        rule.onNodeWithText("PLAIN").assert(isHeading())
        rule.onNodeWithText("Spinner").assertIsDisplayed()
    }

    // ---- room selector, panels, rows ------------------------------------------------------------------

    @Test fun roomSelectorSaysItsStatusAndOpensTheChooser() {
        var taps = 0
        rule.show {
            Column {
                RoomSelector("Living Room TV", "Connected", online = true, onClick = { taps++ })
                RoomSelector("Bedroom TV", "Offline", online = false, onClick = { taps += 10 })
            }
        }
        val online = rule.onNode(hasText("Living Room TV")).assert(hasState("Connected")).assert(hasRole(Role.Button))
        assertEquals("Choose a TV", online.clickLabel())
        online.performClick()
        rule.onNode(hasText("Bedroom TV")).assert(hasState("Offline")).performClick()
        assertEquals(11, taps)
    }

    @Test fun panelRowsClickOnlyWhenTheyHaveAnAction() {
        val taps = mutableListOf<String>()
        rule.show {
            Column {
                Panel(highlight = true) {
                    PanelRow("Clickable", "With subtitle", Icons.Outlined.Tv, onClick = { taps += "row" })
                    PanelDivider()
                    PanelRow("Static", trailing = { Text("Trail") })
                }
                Panel { PanelRow("Plain") }
            }
        }
        rule.onNodeWithText("Clickable").assert(hasRole(Role.Button)).performClick()
        rule.onNodeWithText("With subtitle").assertIsDisplayed()
        rule.onNodeWithText("Static").assertHasNoClickAction()
        rule.onNodeWithText("Trail").assertIsDisplayed()
        rule.onNodeWithText("Plain").assertHasNoClickAction()
        assertEquals(listOf("row"), taps)
    }

    @Test fun toggleRowIsASwitchWithOnOffState() {
        val changes = mutableListOf<Boolean>()
        rule.show {
            var on by remember { mutableStateOf(false) }
            Column {
                ToggleRow("Private session", "Keep casts out of history", Icons.Outlined.Star, on, { changes += it; on = it })
                ToggleRow("Locked", null, null, checked = true, onChange = { changes += it }, enabled = false)
                CcSwitch(checked = true, onChange = { changes += it })
            }
        }
        val row = rule.onNodeWithText("Private session").assert(hasRole(Role.Switch)).assert(hasState("Off"))
        assertEquals("Private session", row.clickLabel())
        row.performClick()
        rule.onNodeWithText("Private session").assert(hasState("On"))
        rule.onNodeWithText("Keep casts out of history").assertIsDisplayed()
        rule.onNodeWithText("Locked").assert(hasState("On")).assertIsNotEnabled().performClick()
        assertEquals(listOf(true), changes)
    }

    @Test fun standaloneSwitchReportsChanges() {
        val changes = mutableListOf<Boolean>()
        rule.show { CcSwitch(checked = false, onChange = { changes += it }) }
        rule.onNode(androidx.compose.ui.test.isToggleable()).performClick()
        assertEquals(listOf(true), changes)
    }

    @Test fun mediaRowWithLeadingTrailingAndClick() {
        val taps = mutableListOf<String>()
        rule.show {
            Column {
                MediaRow("Alpine Light", "VacuumTube", "fixture:alpine", onClick = { taps += "row" },
                    leading = { Text("Lead") }, trailing = { Text("Trail") })
                MediaRow("No subtitle", null, null)
            }
        }
        rule.onNodeWithText("Lead").assertIsDisplayed()
        rule.onNodeWithText("Trail").assertIsDisplayed()
        rule.onNodeWithText("VacuumTube").assertIsDisplayed()
        rule.onNodeWithText("Alpine Light").performClick()
        rule.onNodeWithText("No subtitle").assertHasNoClickAction()
        assertEquals(listOf("row"), taps)
    }

    @Test fun infoNotePillHeroAndProgressShowTheirText() {
        rule.show {
            Column {
                InfoNote("A note", Icons.Outlined.Info)
                Pill("With icon", Icons.Outlined.Tv)
                Pill("Plain pill")
                HeroIcon(Icons.Outlined.Tv)
                ProgressLine(1.5f)
                ProgressLine(-1f)
            }
        }
        listOf("A note", "With icon", "Plain pill").forEach { rule.onNodeWithText(it).assertIsDisplayed() }
    }

    // ---- buttons -------------------------------------------------------------------------------------

    @Test fun buttonsClickWhenEnabledOnly() {
        val taps = mutableListOf<String>()
        rule.show {
            Column {
                PrimaryButton("Primary", { taps += "primary" }, icon = Icons.Outlined.Tv)
                PrimaryButton("Primary off", { taps += "primary off" }, enabled = false)
                SecondaryButton("Secondary", { taps += "secondary" }, icon = Icons.Outlined.Tv)
                SecondaryButton("Secondary off", { taps += "secondary off" }, enabled = false)
                TextAction("Text action", { taps += "text" }, icon = Icons.Outlined.Info)
            }
        }
        listOf("Primary", "Secondary", "Text action").forEach {
            rule.onNodeWithText(it).assert(hasRole(Role.Button)).assertIsEnabled().performClick()
        }
        listOf("Primary off", "Secondary off").forEach { rule.onNodeWithText(it).assertIsNotEnabled().performClick() }
        assertEquals(listOf("primary", "secondary", "text"), taps)
    }

    @Test fun roundButtonsAreLabelledAndRespectEnabled() {
        val taps = mutableListOf<String>()
        rule.show {
            Column {
                RoundButton(Icons.Outlined.Tv, "Play", { taps += "play" }, primary = true)
                RoundButton(Icons.Outlined.Tv, "Home", { taps += "home" }, size = 20.dp, enabled = false)
            }
        }
        val play = rule.onNodeWithContentDescription("Play").assert(hasRole(Role.Button)).assertHasClickAction()
        assertEquals("Play", play.clickLabel())
        play.performClick()
        rule.onNodeWithContentDescription("Home").assertIsNotEnabled().performClick()
        assertEquals(listOf("play"), taps)
    }

    // ---- bottom bar ---------------------------------------------------------------------------------

    @Test fun bottomBarMarksTheCurrentTabAndSelectsOthers() {
        val picked = mutableListOf<Dest>()
        rule.show { BottomBar(Dest.Remote, { picked += it }, bottomInset = 8.dp) }
        Dest.entries.forEach { d ->
            val tab = rule.onNodeWithText(d.label).assert(hasRole(Role.Tab)).assert(hasState(if (d == Dest.Remote) "Selected" else ""))
            assertEquals(d.label, tab.clickLabel())
            tab.performClick()
        }
        assertEquals(Dest.entries.toList(), picked)
        assertEquals(listOf("home", "remote", "queue", "more"), Dest.entries.map { it.route })
    }

    // ---- slider --------------------------------------------------------------------------------------

    @Test fun sliderReportsChangesAndTheEnd() {
        val events = mutableListOf<String>()
        rule.show {
            var v by remember { mutableFloatStateOf(1.4f) }
            Column {
                CcSlider(v, { v = it; events += "change ${"%.1f".format(it)}" }, onValueChangeFinished = { events += "done" })
                CcSlider(0.2f, { events += "disabled" }, enabled = false, active = Color.Red, inactive = Color.Blue, thumb = Color.Green)
                Text("value ${"%.1f".format(v)}")
            }
        }
        val sliders = rule.onAllNodes(androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo))
        sliders.assertCountEquals(2)
        // The value is drawn clamped to 0..1.
        sliders[0].assertRangeInfoEquals(ProgressBarRangeInfo(1f, 0f..1f))
        sliders[0].performSemanticsAction(SemanticsActions.SetProgress) { it(0.5f) }
        rule.onNodeWithText("value 0.5").assertIsDisplayed()
        assertEquals(listOf("change 0.5", "done"), events)
        sliders[1].assertIsNotEnabled()
    }

    // ---- theme --------------------------------------------------------------------------------------

    @Test fun themeAppliesThePaletteTypographyAndMark() {
        var primary = Color.Unspecified
        var title = 0f
        rule.setContent {
            CouchloomTheme {
                primary = MaterialTheme.colorScheme.primary
                title = MaterialTheme.typography.titleMedium.fontSize.value
                Text("Themed")
            }
        }
        rule.onNodeWithText("Themed").assertIsDisplayed()
        assertEquals(Cc.Mint, primary)
        assertEquals(17f, title)
        assertEquals("CouchloomMark", CouchloomMark.name)
        assertEquals(2, CouchloomMark.root.size)
    }
}
