package io.github.plasmabigscreensuite.couchloomcast.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.plasmabigscreensuite.couchloomcast.ui.components.Dest
import io.github.plasmabigscreensuite.couchloomcast.ui.screens.MoreScreen
import io.github.plasmabigscreensuite.couchloomcast.ui.screens.UpdatesScreen
import io.github.plasmabigscreensuite.couchloomcast.update.UpdateControls
import io.github.plasmabigscreensuite.couchloomcast.update.UpdateUi
import io.github.plasmabigscreensuite.couchloomcast.update.UpdateUi.Phase
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The App updates row in More, the updates screen in each state, and the route between them. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = TALL)
class UpdateScreensTest {
    @get:Rule val rule = createComposeRule()
    private val taps = mutableListOf<String>()
    private val base = UpdateUi(installed = "0.1.1", enabled = true, result = "Up to date.")

    private fun screen(u: UpdateUi) = rule.show {
        UpdatesScreen(u, "Checked today at 03:12", onCheck = { taps += "check" }, onUpdate = { taps += "update" },
            onConfirm = { taps += "confirm" }, onAllow = { taps += "allow" }, onAuto = { taps += "auto $it" },
            onWifiOnly = { taps += "wifi $it" }, onBack = { taps += "back" })
    }

    @Test fun moreShowsTheVersionAndOpensUpdates() {
        rule.show {
            MoreScreen("None yet", false, mediaControls = true, nearbyDiscovery = true,
                updateSummary = "Version 0.1.1  ·  Checked today at 03:12", onUpdates = { taps += "updates" })
        }
        rule.onNodeWithText("HELP & UPDATES").assertIsDisplayed()
        rule.onNodeWithText("Version 0.1.1  ·  Checked today at 03:12").assertIsDisplayed()
        rule.onNodeWithText("App updates").performClick()
        assertEquals(listOf("updates"), taps)
    }

    @Test fun withoutAnUpdaterMoreKeepsItsHelpSection() {
        rule.show { MoreScreen("None yet", false, mediaControls = true, nearbyDiscovery = true) }
        rule.onNodeWithText("HELP").assertIsDisplayed()
        rule.onNodeWithText("App updates").assertDoesNotExist()
    }

    @Test fun upToDate() {
        screen(base)
        rule.onNode(hasText("App updates") and isHeading()).assertIsDisplayed()
        rule.onNodeWithText("Couchloom Cast 0.1.1").assertIsDisplayed()
        rule.onNodeWithText("Checked today at 03:12").assertIsDisplayed()
        rule.onNodeWithText("Up to date.").assertIsDisplayed()
        rule.onNodeWithText("Check for updates").performClick()
        rule.onNode(hasText("Checks once a day, overnight, and installs when the app isn’t in use", substring = true))
            .assert(hasState("On")).assert(hasRole(Role.Switch)).performClick()
        rule.onNodeWithText("Only on Wi-Fi").assert(hasState("On")).performClick()
        assertEquals(listOf("check", "auto false", "wifi false"), taps)
    }

    @Test fun anUpdateIsAvailable() {
        screen(base.copy(available = "0.2.0", result = "Version 0.2.0 is available."))
        rule.onNodeWithText("Version 0.2.0 is available.").assertIsDisplayed()
        rule.onNodeWithText("Update now").performClick()
        rule.onNodeWithText("Check again").performClick()
        assertEquals(listOf("update", "check"), taps)
    }

    @Test fun busyStatesHaveNoButtonToPress() {
        var u by mutableStateOf(base.copy(phase = Phase.CHECKING))
        rule.show { UpdatesScreen(u, "Checked today at 03:12") }
        rule.onNodeWithText("Checking…").assertIsNotEnabled()
        u = base.copy(phase = Phase.DOWNLOADING)
        rule.onNodeWithText("Downloading…").assertIsNotEnabled()
        u = base.copy(phase = Phase.INSTALLING)
        rule.onNodeWithText("Installing…").assertIsNotEnabled()
    }

    @Test fun androidWantsAConfirmation() {
        screen(base.copy(phase = Phase.CONFIRM, available = "0.2.0", result = "Version 0.2.0 is downloaded and checked. Tap Install to finish."))
        rule.onNodeWithText("Install version 0.2.0").performClick()
        assertEquals(listOf("confirm"), taps)
    }

    @Test fun installsMustBeAllowedFirst() {
        screen(base.copy(phase = Phase.ALLOW_INSTALLS, available = "0.2.0", result = "Allow this app to install updates, then tap Update now."))
        rule.onNodeWithText("Allow this app to install updates, then tap Update now.").assertIsDisplayed()
        rule.onNodeWithText("Allow installs from this app").performClick()
        rule.onNodeWithText("Only on Wi-Fi").performClick()
        assertEquals(listOf("allow", "wifi false"), taps)
    }

    @Test fun aRefusedUpdateIsAWarning() {
        screen(base.copy(result = "This update isn’t signed with the same key as the app you have, so it wasn’t installed."))
        rule.onNodeWithText("This update isn’t signed with the same key as the app you have, so it wasn’t installed.").assertIsDisplayed()
    }

    @Test fun aChecksumMismatchIsAWarning() {
        screen(base.copy(result = "The download didn’t match its checksum. Nothing was installed."))
        rule.onNodeWithText("The download didn’t match its checksum. Nothing was installed.").assertIsDisplayed()
    }

    @Test fun automaticUpdatesOffDisablesWifiOnly() {
        screen(base.copy(auto = false))
        rule.onNodeWithText("Only on Wi-Fi").assertIsNotEnabled()
    }

    @Test fun aDevelopmentBuildNeverUpdates() {
        screen(base.copy(enabled = false, result = null))
        rule.onNodeWithText("Development build").assertIsDisplayed()
        rule.onNodeWithText("This build was made for development and never updates itself. Install a release from GitHub to get updates.").assertIsDisplayed()
        rule.onNodeWithText("Check for updates").assertDoesNotExist()
        rule.onNode(hasText("Checks once a day", substring = true)).assertIsNotEnabled()
    }

    @Test fun noResultYet() {
        screen(base.copy(result = null))
        rule.onNodeWithText("Up to date.").assertDoesNotExist()
        rule.onNodeWithText("Check for updates").assertIsDisplayed()
    }

    /** The updater as the navigation sees it. */
    class Controls : UpdateControls {
        val calls = mutableListOf<String>()
        override val state = MutableStateFlow(UpdateUi(installed = "0.1.1", enabled = true))
        override fun checkNow() { calls += "check" }
        override fun updateNow() { calls += "update" }
        override fun confirmInstall() { calls += "confirm" }
        override fun allowInstalls() { calls += "allow" }
        override fun setAuto(on: Boolean) { calls += "auto $on" }
        override fun setWifiOnly(on: Boolean) { calls += "wifi $on" }
    }

    @Test fun moreLeadsToUpdatesAndBack() {
        val h = NavHarness(rule)
        val controls = Controls()
        h.launch(FakeHost(), start = Dest.More.route, updates = controls)
        rule.onNodeWithText("Version 0.1.1  ·  Not checked yet").assertIsDisplayed()
        rule.onNodeWithText("App updates").performClick()
        assertEquals("updates", h.route)
        rule.onNodeWithText("Check for updates").performClick()
        controls.state.value = controls.state.value.copy(available = "0.2.0")
        rule.onNodeWithText("Update now").performClick()
        controls.state.value = controls.state.value.copy(phase = Phase.CONFIRM)
        rule.onNodeWithText("Install version 0.2.0").performClick()
        controls.state.value = controls.state.value.copy(phase = Phase.ALLOW_INSTALLS)
        rule.onNodeWithText("Allow installs from this app").performClick()
        rule.onNodeWithText("Only on Wi-Fi").performClick()
        rule.onNode(hasText("Checks once a day", substring = true)).performClick()
        assertEquals(listOf("check", "update", "confirm", "allow", "wifi false", "auto false"), controls.calls)
        rule.onNodeWithContentDescription("Back").performClick()
        assertEquals(Dest.More.route, h.route)
        h.close()
    }

    @Test fun withoutAnUpdaterTheRouteShowsNothing() {
        val h = NavHarness(rule)
        h.launch(FakeHost(), start = Dest.More.route)
        rule.onNodeWithText("App updates").assertDoesNotExist()
        h.go("updates")
        rule.onNodeWithText("Check for updates").assertDoesNotExist()
        h.close()
    }
}
