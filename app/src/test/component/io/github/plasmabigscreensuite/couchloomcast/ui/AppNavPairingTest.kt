package io.github.plasmabigscreensuite.couchloomcast.ui

import android.Manifest
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import io.github.plasmabigscreensuite.couchloomcast.core.Fixtures
import io.github.plasmabigscreensuite.couchloomcast.core.InfoResponse
import io.github.plasmabigscreensuite.couchloomcast.core.PairPollResponse
import io.github.plasmabigscreensuite.couchloomcast.core.PairStartResponse
import io.github.plasmabigscreensuite.couchloomcast.core.PairingState
import io.github.plasmabigscreensuite.couchloomcast.core.PendingShare
import io.github.plasmabigscreensuite.couchloomcast.core.SharedItem
import io.github.plasmabigscreensuite.couchloomcast.core.WireJson
import io.github.plasmabigscreensuite.couchloomcast.net.DiscoveredTv
import io.github.plasmabigscreensuite.couchloomcast.testing.apiError
import io.github.plasmabigscreensuite.couchloomcast.ui.components.Dest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.io.IOException
import java.time.Instant

/** Finding, scanning, addressing and pairing a TV, and the trust screen after an identity change. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = TALL)
class AppNavPairingTest {
    @get:Rule val rule = createComposeRule()
    private val h = NavHarness(rule)
    private val host = NamedHost()
    @After fun end() = h.close()

    private val info: InfoResponse = WireJson.decodeFromJsonElement(InfoResponse.serializer(), Fixtures.response("info.json"))
    private val living = DiscoveredTv("svc-living", "Living Room TV", h.tvId, "192.0.2.10", 8771, PIN.take(16))
    private val bedroom = DiscoveredTv("svc-bedroom", "Bedroom TV", "tv-bedroom", "192.0.2.11", 8771, null)
    private val qr = "https://192.0.2.10:8771/pair#v=1&tv=${h.tvId}&pin=$PIN&o=offer-7KQ4MXD2"

    private fun open() { h.api.onInfo = { info.copy(pairing = "available") } }
    private fun slowPoll() { h.api.fail["pairPoll"] = { IOException("no answer yet") } }
    private fun answer(state: String) { h.api.fail.remove("pairPoll"); h.api.onPairPoll = { PairPollResponse(state, "d-1".takeIf { state == "approved" }, "tok-1".takeIf { state == "approved" }) }; h.advance(2_000) }
    private fun typeCode() {
        rule.onNode(hasSetTextAction()).performTextReplacement("7KQ4MXD2")
        rule.onNodeWithText("Pair with Living Room TV").performClick()
        rule.waitForIdle()
    }

    private fun grantCamera() = Shadows.shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.CAMERA)

    // ---- find ----------------------------------------------------------------------------------------

    @Test fun pickingANearbyTvChecksItsIdentityThenTheCodeAndResumesTheShare() {
        open(); slowPoll()
        host.discovered.value = listOf(living, bedroom)
        h.launch(host, start = Routes.FIND, paired = false, online = false)
        rule.onNodeWithText("Bedroom TV").assertIsDisplayed()
        rule.onNode(androidx.compose.ui.test.hasText("Living Room TV") and androidx.compose.ui.test.hasText("Ready to pair")).assertExists()
        h.c.setPendingShare(PendingShare.Files(listOf(SharedItem("content://media/1", "video/mp4", "clip.mp4", 10))))
        rule.onNodeWithText("Living Room TV").performClick()
        assertEquals(Routes.PAIRING, h.route)
        rule.onNodeWithText("Is this your TV?").assertIsDisplayed()
        rule.onNodeWithText("192.0.2.10:8771").assertIsDisplayed()
        rule.onNodeWithText("Matches the TV found on this network.", substring = true).assertIsDisplayed()
        rule.onNodeWithText("Continue").performClick()
        rule.onNodeWithText("On Living Room TV, open Pair a phone and type the code you see.").assertIsDisplayed()
        typeCode()
        assertTrue(h.ui.pairing is PairingState.Waiting)
        rule.onNodeWithText("Approve Alex’s Pixel on Living Room TV. Make sure both screens show this code.").assertIsDisplayed()
        rule.onNodeWithText("Expires in", substring = true).assertIsDisplayed()
        answer("approved")
        assertEquals(h.tvId, h.store.tvs.value.single().tvId)
        // Approved: the pending share resumes exactly once.
        assertEquals(Routes.SOURCE, h.route)
        rule.onNodeWithText("Send the shared item").assertIsDisplayed()
        rule.runOnUiThread { h.nav.popBackStack() }; rule.waitForIdle()
        assertEquals(Dest.Home.route, h.route)
    }

    @Test fun nearbyTvsAlreadyPairedSaySo() {
        host.discovered.value = listOf(living, bedroom)
        h.launch(host, start = Routes.FIND)
        rule.onNode(androidx.compose.ui.test.hasText("Living Room TV") and androidx.compose.ui.test.hasText("Paired")).assertExists()
        rule.onNodeWithContentDescription("Search again").performClick()
        rule.onNodeWithContentDescription("Help").performClick()
        assertEquals(Routes.HELP, h.route)
        rule.onNodeWithContentDescription("Back").performClick()
        rule.onNodeWithText("Enter TV address").performClick()
        assertEquals(Routes.ADDRESS, h.route)
        rule.waitForIdle()
        // Discovery runs only while the find screen is showing; Search again restarts it.
        assertEquals(listOf("startDiscovery", "startDiscovery", "stopDiscovery", "startDiscovery", "stopDiscovery"), host.calls.filter { "Discovery" in it })
    }

    @Test fun discoveryProblemOffersThePermissionFix() {
        host.discoveryProblem.value = "Nearby devices permission is off."
        h.launch(host, start = Routes.FIND, paired = false, online = false)
        rule.onNodeWithText("Allow nearby discovery").performClick()
        assertTrue("fixDiscoveryPermission" in host.calls)
    }

    @Test fun enterCodeNeedsOneKnownTv() {
        open()
        h.launch(host, start = Routes.FIND, paired = false, online = false)
        rule.onNodeWithText("Enter pairing code").performClick()
        assertEquals(Routes.ADDRESS, h.route)
        rule.onNodeWithContentDescription("Back").performClick()
        host.discovered.value = listOf(living, bedroom); rule.waitForIdle()
        rule.onNodeWithText("Enter pairing code").performClick()
        rule.onNodeWithText("Choose your TV above first, then type its code.").assertExists()
        assertEquals(Routes.FIND, h.route)
        host.discovered.value = listOf(bedroom); rule.waitForIdle()
        rule.onNodeWithText("Enter pairing code").performClick()
        assertEquals(Routes.PAIRING, h.route)
        rule.onNodeWithText("Bedroom TV", substring = true).assertExists()
    }

    @Test fun aFingerprintThatDoesNotMatchIsAnIdentityMismatch() {
        open()
        host.discovered.value = listOf(living.copy(fp = "XXXXXXXXXXXXXXXX"))
        h.launch(host, start = Routes.FIND, paired = false, online = false)
        rule.onNodeWithText("Living Room TV").performClick()
        rule.onNodeWithText("Identity doesn’t match").assertIsDisplayed()
        rule.onNodeWithText("The device at 192.0.2.10 didn’t prove it is Living Room TV.", substring = true).assertIsDisplayed()
        rule.onNodeWithText("Scan again").performClick()
        assertEquals(Routes.SCAN, h.route)
        assertTrue(h.ui.pairing is PairingState.Idle)
    }

    @Test fun closingAnIdentityMismatchGoesBackToTheList() {
        open()
        host.discovered.value = listOf(living.copy(fp = "XXXXXXXXXXXXXXXX"))
        h.launch(host, start = Routes.FIND, paired = false, online = false)
        rule.onNodeWithText("Living Room TV").performClick()
        rule.onNodeWithText("Identity doesn’t match").assertIsDisplayed()
        rule.onNodeWithText("Close").performClick()
        assertEquals(Routes.FIND, h.route)
        assertTrue(h.ui.pairing is PairingState.Idle)
    }

    // ---- address and code ---------------------------------------------------------------------------------

    @Test fun addressesAreCheckedBeforePairing() {
        open()
        h.launch(host, start = Routes.ADDRESS, paired = false, online = false)
        val field = rule.onNode(hasSetTextAction())
        field.performImeAction()
        rule.onNodeWithText("Use an address like 192.168.1.20 or tv.home.arpa").assertIsDisplayed()
        listOf("a:b:c", "-tv.home.arpa", "tv.home.arpa:99999", "[fe80::1]:99999x").forEach {
            field.performTextReplacement(it); rule.onNodeWithText("Connect").performClick()
            assertEquals(it, Routes.ADDRESS, h.route)
            rule.onNodeWithText("Use an address like 192.168.1.20 or tv.home.arpa").assertIsDisplayed()
        }
        field.performTextReplacement("[fe80::1]:9000")
        rule.onNodeWithText("Connect").performClick()
        assertEquals(Routes.PAIRING, h.route)
        rule.onNodeWithText("fe80::1:9000").assertIsDisplayed()
        rule.onNodeWithText("Next, type the code shown on the TV. Pairing only completes", substring = true).assertIsDisplayed()
        rule.onNodeWithText("Cancel").performClick()
        assertEquals(Routes.ADDRESS, h.route)
        field.performTextReplacement("https://tv.home.arpa/pair")
        rule.onNodeWithText("Connect").performClick()
        rule.onNodeWithText("tv.home.arpa:8771").assertIsDisplayed()
        rule.onNodeWithText("Use an address like 192.168.1.20 or tv.home.arpa").assertDoesNotExist()
    }

    @Test fun wrongCodesEndAfterTooManyTries() {
        open()
        h.launch(host, start = Routes.ADDRESS, paired = false, online = false)
        rule.onNode(hasSetTextAction()).performTextInput("192.0.2.10")
        rule.onNodeWithText("Connect").performClick()
        rule.onNodeWithText("Continue").performClick()
        rule.onNode(hasSetTextAction()).performTextInput("AAAA")
        rule.onNode(hasSetTextAction()).performImeAction()
        rule.onNodeWithText("That code has 8 letters and numbers, like 7KQ4-MXD2.").assertIsDisplayed()
        h.api.fail["pairStart"] = { apiError("rate_limited", 429) }
        typeCode()
        rule.onNodeWithText("Too many wrong codes. Choose New code on the TV and start again.").assertIsDisplayed()
        rule.onNodeWithText("Close").performClick()
        assertEquals(Routes.ADDRESS, h.route)
        assertTrue(h.ui.pairing is PairingState.Idle)
    }

    @Test fun aClosedOrUnreachableTvEndsPairingWithAReason() {
        h.launch(host, start = Routes.ADDRESS, paired = false, online = false)
        rule.onNode(hasSetTextAction()).performTextInput("192.0.2.10")
        rule.onNodeWithText("Connect").performClick()
        rule.onNodeWithText("Living Room TV isn’t accepting new phones right now. On the TV, open Pair a phone.").assertIsDisplayed()
        h.api.fail["info"] = { IOException("unreachable") }
        rule.onNodeWithText("Try again").performClick()
        rule.onNodeWithText("Couldn’t reach the TV. Check that both are on the same Wi-Fi, or enter the TV’s address.").assertIsDisplayed()
        assertEquals(2, h.api.calls.count { it == "info" })
        rule.onNodeWithContentDescription("Close").performClick()
        assertEquals(Routes.ADDRESS, h.route)
    }

    @Test fun theTvsAnswerEndsPairingAndTheShareKeepsWaiting() {
        open(); slowPoll()
        host.discovered.value = listOf(living)
        h.launch(host, start = Routes.FIND, paired = false, online = false)
        h.c.setPendingShare(PendingShare.Files(listOf(SharedItem("content://media/1", "video/mp4", "clip.mp4", 10))))
        val waiting = " Your shared item is still waiting."
        mapOf(
            "declined" to "Pairing was declined on Living Room TV. Nothing was shared.",
            "expired" to "The code expired. Choose New code on the TV and try again.",
            "canceled" to "Pairing canceled.",
        ).entries.forEachIndexed { i, (state, text) ->
            if (i == 0) rule.onNodeWithText("Living Room TV").performClick() else rule.onNodeWithText("Try again").performClick()
            rule.onNodeWithText("Continue").performClick()
            typeCode()
            slowPoll(); h.api.fail.remove("pairPoll"); h.api.onPairPoll = { PairPollResponse(state) }
            h.advance(2_000)
            rule.onNodeWithText(text + waiting).assertIsDisplayed()
            rule.onNodeWithText("Not paired").assertIsDisplayed()
            slowPoll()
        }
    }

    @Test fun waitingWithoutADeviceNameCountsDownAndCancels() {
        open(); slowPoll()
        val plain = FakeHost().apply { discovered.value = listOf(living) }
        h.api.onPairStart = { b -> PairStartResponse("p-1", io.github.plasmabigscreensuite.couchloomcast.core.BoundCode.compute(b.code!!, PIN, b.clientNonce),
            Instant.now().plusSeconds(300).toString()) }
        h.launch(plain, start = Routes.FIND, paired = false, online = false)
        rule.onNodeWithText("Living Room TV").performClick()
        rule.onNodeWithText("Continue").performClick()
        typeCode()
        rule.onNodeWithText("Approve this phone on Living Room TV. Make sure both screens show this code.").assertIsDisplayed()
        val shown = rule.onNodeWithText("Expires in", substring = true).fetchSemanticsNode()
            .config[androidx.compose.ui.semantics.SemanticsProperties.Text].joinToString()
        assertTrue(shown, shown == "Expires in 5:00" || shown == "Expires in 4:59" || shown == "Expires in 4:58")
        rule.onNodeWithText("Cancel pairing").performClick()
        assertTrue("pairCancel p-1" in h.api.calls)
        assertEquals(Routes.FIND, h.route)
    }

    @Test fun anUnreadableExpiryShowsTheCodeAsExpired() {
        open(); slowPoll()
        host.discovered.value = listOf(living)
        h.api.onPairStart = { b -> PairStartResponse("p-1", io.github.plasmabigscreensuite.couchloomcast.core.BoundCode.compute(b.code!!, PIN, b.clientNonce), "soon") }
        h.launch(host, start = Routes.FIND, paired = false, online = false)
        rule.onNodeWithText("Living Room TV").performClick()
        rule.onNodeWithText("Continue").performClick()
        typeCode()
        rule.onNodeWithText("This code has expired").assertIsDisplayed()
    }

    @Test fun pairingWithNothingStartedIsBusyAndCloses() {
        h.launch(host, start = Routes.FIND, paired = false, online = false)
        rule.mainClock.autoAdvance = false
        rule.runOnUiThread { h.nav.navigate(Routes.PAIRING) }
        rule.frame(); rule.frame()
        rule.onNodeWithText("Contacting the TV…").assertExists()
        rule.onNodeWithContentDescription("Close").performClick()
        rule.frame(); rule.mainClock.advanceTimeBy(1_000)
        assertEquals(Routes.FIND, h.route)
        assertTrue(h.ui.pairing is PairingState.Idle)
    }

    // ---- scan ---------------------------------------------------------------------------------------

    @Test fun scanningTheTvCodePairsStraightAway() {
        grantCamera()
        val camera = OneFrameCamera(qrFrame(qr))
        h.camera = camera
        h.launch(host, start = Routes.SCAN, paired = false, online = false)
        rule.waitUntil(5_000) { h.route == Dest.Home.route }
        assertTrue(h.api.calls.toString(), "pairStart null offer-7KQ4MXD2" in h.api.calls)
        // Paired as "your TV", then named by the TV itself once connected.
        assertEquals("Living Room TV", h.store.tvs.value.single().name)
        assertTrue(camera.stopped)
    }

    @Test fun scanningUsesTheNearbyTvsAddress() {
        grantCamera()
        host.discovered.value = listOf(living.copy(name = "Den TV", host = "192.0.2.20", port = 8800))
        h.camera = OneFrameCamera(qrFrame(qr))
        h.launch(host, start = Routes.SCAN, paired = false, online = false)
        rule.waitUntil(5_000) { h.route == Dest.Home.route }
        val tv = h.store.tvs.value.single()
        assertEquals(listOf("192.0.2.20", "8800"), listOf(tv.host, tv.port.toString()))
    }

    @Test fun scanOffersTheCodeInstead() {
        h.launch(host, start = Routes.SCAN, paired = false, online = false)
        rule.onNodeWithText("Enter the code instead").performClick()
        assertEquals(Routes.FIND, h.route)
    }

    @Test fun anotherQrCodeIsExplained() {
        grantCamera()
        h.camera = OneFrameCamera(qrFrame("https://example.org/not-a-pairing-code"))
        h.launch(host, start = Routes.SCAN, paired = false, online = false)
        rule.waitUntil(5_000) { rule.onAllNodes(androidx.compose.ui.test.hasText("That isn’t a Couchloom Cast pairing code.", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        assertEquals(Routes.SCAN, h.route)
    }

    // ---- trust ---------------------------------------------------------------------------------------

    @Test fun pairAgainAfterAnIdentityChangeForgetsTheTv() {
        h.launch(host)
        h.push(h.api.snapshot.copy(tv = h.api.snapshot.tv.copy(id = "someone-else")))
        rule.onNodeWithText("Living Room TV answered with a different identity", substring = true).assertIsDisplayed()
        rule.onNodeWithText("Pair again").performClick()
        assertEquals(Routes.FIND, h.route)
        assertTrue(h.store.tvs.value.isEmpty())
    }

    @Test fun forgetAfterAnIdentityChange() {
        h.launch(host)
        h.push(h.api.snapshot.copy(tv = h.api.snapshot.tv.copy(id = "someone-else")))
        rule.onNodeWithText("Forget Living Room TV").performClick()
        assertEquals(Dest.Home.route, h.route)
        assertTrue(h.store.tvs.value.isEmpty())
    }

    @Test fun trustScreenWithoutATv() {
        h.launch(host, paired = false, online = false)
        h.go(Routes.TRUST)
        rule.onNodeWithText("Forget This TV").performClick()
        assertEquals(Routes.WELCOME, h.route)
        h.go(Routes.TRUST)
        rule.onNodeWithText("Pair again").performClick()
        assertEquals(Routes.FIND, h.route)
        h.go(Routes.TRUST)
        rule.onNodeWithContentDescription("Close").performClick()
        assertEquals(Routes.FIND, h.route)
    }
}
