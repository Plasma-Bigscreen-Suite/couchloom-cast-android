package io.github.plasmabigscreensuite.couchloomcast.ui

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyChild
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import io.github.plasmabigscreensuite.couchloomcast.core.Fixtures
import io.github.plasmabigscreensuite.couchloomcast.ui.screens.AddressEntryScreen
import io.github.plasmabigscreensuite.couchloomcast.ui.screens.BusyScreen
import io.github.plasmabigscreensuite.couchloomcast.ui.screens.CodeEntryScreen
import io.github.plasmabigscreensuite.couchloomcast.ui.screens.FindTvScreen
import io.github.plasmabigscreensuite.couchloomcast.ui.screens.NearbyTv
import io.github.plasmabigscreensuite.couchloomcast.ui.screens.PairingProblemScreen
import io.github.plasmabigscreensuite.couchloomcast.ui.screens.PairingWaitScreen
import io.github.plasmabigscreensuite.couchloomcast.ui.screens.VerifyTvScreen
import io.github.plasmabigscreensuite.couchloomcast.ui.screens.WelcomeScreen
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Onboarding and pairing screens: P01-equivalent, P02, P04, identity check, code and address entry. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = TALL)
class ConnectScreensTest {
    @get:Rule val rule = createComposeRule()
    private val tv = household.tv.name
    private val pin: String = Fixtures.response("info.json").jsonObject["pin"]!!.jsonPrimitive.content

    @Test fun welcomeOffersFindScanAndHelp() {
        val taps = mutableListOf<String>()
        rule.show { WelcomeScreen("0.1.0", onFind = { taps += "find" }, onScan = { taps += "scan" }, onHelp = { taps += "help" }) }
        rule.onNodeWithText("Cast from your phone").assertIsDisplayed()
        rule.onNodeWithText("No Google Play services needed.\nVersion 0.1.0", substring = true).assertIsDisplayed()
        rule.onNodeWithText("Find your TV").performClick()
        rule.onNodeWithText("Scan the TV code").performClick()
        rule.onNodeWithText("How pairing works").performClick()
        rule.onNodeWithContentDescription("Help").performClick()
        assertEquals(listOf("find", "scan", "help", "help"), taps)
    }

    @Test fun welcomeHeroWithArtworkAndRoom() {
        rule.show { WelcomeScreen("0.1.0", heroArtwork = "fixture:alpine-light.jpg", heroRoom = tv) }
        rule.onNodeWithText(tv).assertIsDisplayed()
    }

    @Test fun findTvListsNearbyTvsAndOtherWays() {
        val taps = mutableListOf<String>()
        val tvs = listOf(NearbyTv("living", tv, "Ready to pair", false), NearbyTv("bedroom", "Bedroom TV", "Paired", true))
        rule.show {
            FindTvScreen(tvs, searching = false, discoveryProblem = null, onBack = { taps += "back" }, onHelp = { taps += "help" },
                onRefresh = { taps += "refresh" }, onPick = { taps += "pick $it" }, onScan = { taps += "scan" }, onCode = { taps += "code" },
                onAddress = { taps += "address" })
        }
        rule.onNodeWithText("Choose your TV").assertIsDisplayed()
        rule.onNodeWithText("NEARBY").assertIsDisplayed()
        rule.onNodeWithText("Ready to pair").assertIsDisplayed()
        rule.onNodeWithText("Bedroom TV").assert(hasRole(Role.Button)).performClick()
        rule.onNodeWithText(tv).performClick()
        rule.onNodeWithContentDescription("Search again").performClick()
        rule.onNodeWithText("Scan the TV code").performClick()
        rule.onNodeWithText("Enter pairing code").performClick()
        rule.onNodeWithText("Enter TV address").performClick()
        rule.onNodeWithContentDescription("Back").performClick()
        rule.onNodeWithContentDescription("Help").performClick()
        assertEquals(listOf("pick bedroom", "pick living", "refresh", "scan", "code", "address", "back", "help"), taps)
    }

    @Test fun findTvWhileSearchingShowsTheSpinnerAndLooking() {
        rule.mainClock.autoAdvance = false
        rule.show { FindTvScreen(emptyList(), searching = true, discoveryProblem = null) }
        rule.mainClock.advanceTimeByFrame()
        rule.onNodeWithContentDescription("Searching").assertExists()
        rule.onNodeWithContentDescription("Search again").assertDoesNotExist()
        rule.onNode(isLivePolite() and hasAnyChild(hasText("Looking for TVs on this network…"))).assertExists()
    }

    @Test fun findTvWithNothingFound() {
        rule.show { FindTvScreen(emptyList(), searching = false, discoveryProblem = null) }
        rule.onNodeWithText("No TVs found. Try the code or address below.").assertIsDisplayed()
    }

    @Test fun findTvDiscoveryProblemOffersThePermissionFix() {
        val taps = mutableListOf<String>()
        rule.show {
            FindTvScreen(listOf(NearbyTv("x", tv, "Ready", false)), searching = false, discoveryProblem = "Nearby devices permission is off.",
                onFixPermission = { taps += "fix" })
        }
        rule.onNodeWithText("Nearby devices permission is off.").assertIsDisplayed()
        // The problem replaces the list.
        rule.onNodeWithText(tv).assertDoesNotExist()
        rule.onNodeWithText("Allow nearby discovery").performClick()
        assertEquals(listOf("fix"), taps)
    }

    @Test fun findTvDiscoveryProblemWithoutAFix() {
        rule.show { FindTvScreen(emptyList(), searching = false, discoveryProblem = "Wi-Fi is off.") }
        rule.onNodeWithText("Wi-Fi is off.").assertIsDisplayed()
        rule.onNodeWithText("Allow nearby discovery").assertDoesNotExist()
    }

    @Test fun pairingWaitShowsTheCodeAndCountdown() {
        val taps = mutableListOf<String>()
        rule.show { PairingWaitScreen("Alex’s Pixel", tv, "7KQ4-MXD2", 4 * 60 + 32, onCancel = { taps += "cancel" }) }
        rule.onNodeWithText("Approve Alex’s Pixel on $tv. Make sure both screens show this code.").assertIsDisplayed()
        rule.onNodeWithContentDescription("Pairing code 7 K Q 4 - M X D 2").assertExists()
        rule.onNodeWithText("Expires in 4:32").assertIsDisplayed()
        rule.onNode(hasText("Expires in 4:32")).assert(isLivePolite())
        rule.onNodeWithText("Cancel pairing").performClick()
        rule.onNodeWithContentDescription("Close").performClick()
        assertEquals(listOf("cancel", "cancel"), taps)
    }

    @Test fun pairingWaitExpired() {
        rule.show { PairingWaitScreen("this phone", tv, "7KQ4-MXD2", 0) }
        rule.onNodeWithText("This code has expired").assertIsDisplayed()
    }

    @Test fun verifyTvShowsTheIdentityAndContinues() {
        val taps = mutableListOf<String>()
        rule.show { VerifyTvScreen(tv, pin, hintMatched = true, "192.0.2.10:8771", onContinue = { taps += "continue" }, onCancel = { taps += "cancel" }) }
        rule.onNodeWithText("Is this your TV?").assert(isHeading())
        rule.onNodeWithText("192.0.2.10:8771").assertIsDisplayed()
        rule.onNodeWithText("q3Vt 8bW1 fixt ureZ").assertIsDisplayed()
        rule.onNodeWithText("Matches the TV found on this network.", substring = true).assertIsDisplayed()
        rule.onNodeWithText("Continue").performClick()
        rule.onNodeWithText("Cancel").performClick()
        assertEquals(listOf("continue", "cancel"), taps)
    }

    @Test fun verifyTvWithoutADiscoveryHint() {
        rule.show { VerifyTvScreen(tv, pin, hintMatched = false, "tv.home.arpa:8771") }
        rule.onNodeWithText("Next, type the code shown on the TV. Pairing only completes", substring = true).assertIsDisplayed()
    }

    @Test fun codeEntryNormalizesAndEnablesAtEightCharacters() {
        val submitted = mutableListOf<String>()
        rule.show { CodeEntryScreen(tv, error = null, busy = false, onSubmit = { submitted += it }) }
        val pair = rule.onNodeWithText("Pair with $tv").assertIsNotEnabled()
        val field = rule.onNode(hasSetTextAction())
        field.performTextInput("7kq4 mx!")
        rule.onNode(hasSetTextAction()).assert(hasText("7KQ4MX"))
        pair.assertIsNotEnabled()
        field.performTextReplacement("7kq4-mxd2-extra")
        rule.onNode(hasSetTextAction()).assert(hasText("7KQ4-MXD2"))
        rule.onNodeWithText("Pair with $tv").assertIsEnabled().performClick()
        rule.onNode(hasSetTextAction()).performImeAction()
        assertEquals(listOf("7KQ4-MXD2", "7KQ4-MXD2"), submitted)
    }

    @Test fun codeEntryShowsTheErrorAndBusyState() {
        val taps = mutableListOf<String>()
        rule.show { CodeEntryScreen(tv, error = "That code didn’t match.", busy = true, onCancel = { taps += "cancel" }) }
        rule.onNodeWithText("That code didn’t match.").assertIsDisplayed()
        rule.onNodeWithText("Checking…").assertIsNotEnabled()
        rule.onNodeWithContentDescription("Close").performClick()
        assertEquals(listOf("cancel"), taps)
    }

    @Test fun addressEntryTrimsAndSubmits() {
        val submitted = mutableListOf<String>()
        val taps = mutableListOf<String>()
        rule.show { AddressEntryScreen(onSubmit = { submitted += it }, onCancel = { taps += "back" }, error = "Use an address like 192.168.1.20") }
        rule.onNodeWithText("Use an address like 192.168.1.20").assertIsDisplayed()
        rule.onNodeWithText("Connect").assertIsNotEnabled()
        rule.onNode(hasSetTextAction()).performTextInput("  192.0.2.10:8771 ")
        rule.onNode(hasSetTextAction()).assert(hasText("192.0.2.10:8771"))
        rule.onNodeWithText("Connect").assertIsEnabled().performClick()
        rule.onNode(hasSetTextAction()).performImeAction()
        rule.onNodeWithContentDescription("Back").performClick()
        assertEquals(listOf("192.0.2.10:8771", "192.0.2.10:8771"), submitted)
        assertEquals(listOf("back"), taps)
    }

    @Test fun pairingProblemPrimaryAndClose() {
        val taps = mutableListOf<String>()
        rule.show { PairingProblemScreen("Not paired", "Pairing canceled.", "Try again", { taps += "primary" }, { taps += "close" }) }
        rule.onNodeWithText("Not paired").assert(isHeading())
        rule.onNodeWithText("Pairing canceled.").assert(isLivePolite())
        rule.onNodeWithText("Try again").performClick()
        rule.onNodeWithText("Close").performClick()
        rule.onNodeWithContentDescription("Close").performClick()
        assertEquals(listOf("primary", "close", "close"), taps)
    }

    @Test fun pairingProblemAsAWarning() {
        rule.show { PairingProblemScreen("Identity doesn’t match", "Nothing was sent.", "Scan again", {}, {}, warning = true) }
        rule.onNodeWithText("Identity doesn’t match").assert(isHeading())
        rule.onNodeWithText("Scan again").assertIsDisplayed()
    }

    @Test fun busyScreenShowsTheMessageAndCloses() {
        val taps = mutableListOf<String>()
        rule.mainClock.autoAdvance = false
        rule.show { BusyScreen("Pair a phone", "Contacting $tv…") { taps += "close" } }
        rule.mainClock.advanceTimeByFrame()
        rule.onNodeWithText("Contacting $tv…").assertExists()
        rule.onNodeWithContentDescription("Close").performClick()
        assertEquals(listOf("close"), taps)
    }
}
