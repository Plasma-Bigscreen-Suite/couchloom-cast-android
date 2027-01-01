package io.github.plasmabigscreensuite.couchloomcast.ui

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.geometry.Offset
import io.github.plasmabigscreensuite.couchloomcast.app.MirrorUi
import io.github.plasmabigscreensuite.couchloomcast.app.Connection
import io.github.plasmabigscreensuite.couchloomcast.core.Fixtures
import io.github.plasmabigscreensuite.couchloomcast.core.HistoryResponse
import io.github.plasmabigscreensuite.couchloomcast.core.LinkValidator
import io.github.plasmabigscreensuite.couchloomcast.core.Media
import io.github.plasmabigscreensuite.couchloomcast.core.PendingShare
import io.github.plasmabigscreensuite.couchloomcast.core.Permissions
import io.github.plasmabigscreensuite.couchloomcast.core.SharedItem
import io.github.plasmabigscreensuite.couchloomcast.core.Status
import io.github.plasmabigscreensuite.couchloomcast.core.TextInputState
import io.github.plasmabigscreensuite.couchloomcast.core.You
import io.github.plasmabigscreensuite.couchloomcast.net.StreamMessage
import io.github.plasmabigscreensuite.couchloomcast.ui.components.Dest
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.flow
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

/** Navigation over a real controller: start routes, tabs, dashboard, remote, queue, more, shares and shortcuts. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = TALL)
class AppNavTest {
    @get:Rule val rule = createComposeRule()
    private val h = NavHarness(rule)
    private val host = NamedHost()
    private val snap = h.api.snapshot
    private val defaultEvents = h.api.onEvents
    private val links = listOf("https://youtu.be/ALPINELIGHT?t=734", "https://example.org/coast").map { LinkValidator.validate(it)!! }
    @After fun end() = h.close()

    private fun room(status: String) = rule.onNode(hasText("Living Room TV") and hasState(status) and hasRole(Role.Button))

    /** The snackbar shows [text]; once it times out the notice is cleared. */
    private fun snack(text: String) {
        rule.onNodeWithText(text).assertExists()
        rule.mainClock.advanceTimeBy(10_000)
        rule.waitForIdle()
        assertNull(h.ui.notice)
    }

    // ---- start and connection ----------------------------------------------------------------------

    @Test fun withoutTvsTheWelcomeLeadsToFindScanAndHelpThenHomeOncePaired() {
        h.launch(host, paired = false, online = false)
        assertEquals(Routes.WELCOME, h.route)
        rule.onNodeWithText("Version 0.1.0", substring = true).assertIsDisplayed()
        rule.onNodeWithText("Find your TV").performClick()
        rule.waitForIdle()
        assertEquals(Routes.FIND, h.route)
        assertEquals(listOf("startDiscovery"), host.calls)
        rule.onNodeWithContentDescription("Back").performClick()
        rule.waitForIdle()
        assertEquals(listOf("startDiscovery", "stopDiscovery"), host.calls)
        rule.onNodeWithContentDescription("Help").performClick()
        assertEquals(Routes.HELP, h.route)
        rule.onNodeWithContentDescription("Back").performClick()
        rule.onNodeWithText("Scan the TV code").performClick()
        assertEquals(Routes.SCAN, h.route)
        rule.onNodeWithContentDescription("Close").performClick()
        assertEquals(Routes.WELCOME, h.route)
        h.pair(); rule.waitForIdle()
        assertEquals(Dest.Home.route, h.route)
    }

    @Test fun roomLineFollowsTheConnection() {
        h.api.onEvents = { flow { awaitCancellation() } }
        h.launch(host, online = false)
        room("Not connected").assertExists()
        rule.onNodeWithText("Nothing on the TV yet").assertIsDisplayed()
        h.c.acquire("app"); rule.waitForIdle()
        room("Connecting…").assertExists()
        h.api.onEvents = defaultEvents
        h.c.retryConnection(); rule.waitForIdle()
        room("Connected").assertExists()
        h.api.drop(); rule.waitForIdle()
        room("Offline").assertExists()
        assertTrue(h.ui.connection is Connection.Offline)
    }

    @Test fun startsWhereTheActivityAsksWithoutTvs() {
        h.launch(host, start = Dest.Remote.route, paired = false, online = false)
        assertEquals(Dest.Remote.route, h.route)
        rule.onNode(hasText("your TV") and hasState("Not paired")).assertExists()
        rule.onNodeWithText("More").performClick()
        rule.onNodeWithText("None yet").assertIsDisplayed()
    }

    @Test fun withoutAControllerFromTheCallerItKeepsItsOwn() {
        h.launch(host, ownNav = true)
        room("Connected").assertExists()
        rule.onNodeWithText("Remote").performClick()
        rule.onNodeWithContentDescription("Up").performClick()
        assertTrue("remoteKey up" in h.api.calls)
        rule.onNodeWithText("More").performClick()
        rule.onNode(hasText("More") and isHeading()).assertIsDisplayed()
    }

    @Test fun aChangedIdentityOrRevokedPhoneOpensTheTrustScreen() {
        h.launch(host)
        h.push(snap.copy(tv = snap.tv.copy(id = "someone-else")))
        assertEquals(Routes.TRUST, h.route)
        rule.onNodeWithText("TV identity changed").assertIsDisplayed()
        assertTrue(h.ui.activeTv!!.identityChanged)
    }

    @Test fun aRevokedPhoneOpensTheTrustScreen() {
        h.launch(host)
        h.api.emit(StreamMessage.Closed(401, "revoked", null)); rule.waitForIdle()
        assertEquals(Routes.TRUST, h.route)
        rule.onNodeWithText("Removed from TV").assertIsDisplayed()
    }

    // ---- dashboard ---------------------------------------------------------------------------------

    @Test fun dashboardActions() {
        h.api.onHistory = { HistoryResponse(true, household.history) }
        h.launch(host)
        assertTrue("media controls start with something playing", "startRemoteSession" in host.calls)
        rule.onNodeWithText("Alpine Light").assertIsDisplayed()
        // The recent row skips what is playing.
        rule.onNodeWithText("Italian summer").assertIsDisplayed()
        rule.onNodeWithText("Immich  ·  ", substring = true).assertIsDisplayed()
        rule.onNodeWithContentDescription("Pause").performClick()
        assertTrue(h.api.calls.any { it.startsWith("control pause") })
        rule.onNodeWithText("File").performClick()
        assertTrue("pickFile" in host.calls)
        fun opens(click: () -> Unit, route: String) { click(); assertEquals(route, h.route); rule.runOnUiThread { h.nav.popBackStack() }; rule.waitForIdle() }
        opens({ rule.onNodeWithText("Link").performClick() }, Routes.LINK)
        opens({ rule.onNodeWithText("Photos").performClick() }, Routes.SOURCE)
        opens({ rule.onNodeWithText("View all").performClick() }, Routes.HISTORY)
        opens({ room("Connected").performClick() }, Routes.CHOOSE_TV)
        opens({ rule.onNodeWithContentDescription("Help").performClick() }, Routes.HELP)
        opens({ rule.onNodeWithContentDescription("Replay Italian summer").performClick() }, Routes.PREVIEW)
        assertTrue(h.api.calls.any { it.startsWith("resolve") && "\"history_id\":\"h2\"" in it })
        // A YouTube video has no own controls screen: the card opens the remote.
        rule.onNodeWithText("Alpine Light").performClick()
        assertEquals(Dest.Remote.route, h.route)
    }

    @Test fun pausedItemTogglesToPlay() {
        h.launch(host)
        h.push(snap.copy(nowPlaying = snap.nowPlaying!!.copy(status = Status.PAUSED)))
        rule.onNodeWithContentDescription("Play").performClick()
        assertTrue(h.api.calls.any { it.startsWith("control play ") })
    }

    @Test fun nowPlayingOpensTheScreenForItsKind() {
        h.launch(host)
        fun open(s: io.github.plasmabigscreensuite.couchloomcast.core.Snapshot, title: String, route: String) {
            h.go(Dest.Home.route)
            h.push(s)
            rule.onNode(hasText(title) and hasRole(Role.Button)).performClick()
            assertEquals(route, h.route)
        }
        val music = Fixtures.snapshot("music.json").let { it.copy(tv = snap.tv, you = snap.you) }
        open(music, "Violet Hour", Routes.MUSIC)
        val photos = Fixtures.snapshot("photos.json").let { it.copy(tv = snap.tv, you = snap.you) }
        open(photos, "Italian summer", Routes.PHOTOS)
        // Any slideshow on the TV opens the photo controls.
        open(snap.copy(photos = photos.photos), "Alpine Light", Routes.PHOTOS)
        val ready = snap.nowPlaying!!.copy(status = Status.READY, media = Media("movie", title = "The Crossing"))
        open(snap.copy(nowPlaying = ready), "The Crossing", Routes.READY)
        rule.onNodeWithText("Ready in VacuumTube").assertIsDisplayed()
        open(snap.copy(nowPlaying = ready.copy(status = Status.PLAYING)), "The Crossing", Dest.Remote.route)
    }

    // ---- remote --------------------------------------------------------------------------------------

    @Test fun remoteKeysTextAndPower() {
        h.launch(host, start = Dest.Remote.route)
        h.push(snap.copy(textInput = TextInputState(focused = true, authorized = true)))
        rule.onNodeWithContentDescription("Up").performClick()
        rule.onNodeWithContentDescription("OK").performClick()
        assertTrue("remoteKey up" in h.api.calls && "remoteKey ok" in h.api.calls)
        // The dialog focuses its field, whose cursor blinks forever: draw frames by hand while it is open.
        rule.mainClock.autoAdvance = false
        rule.onNodeWithContentDescription("Type on TV").performClick()
        rule.settle()
        rule.onNodeWithText("Type on TV").assertExists()
        rule.onNode(hasSetTextAction()).performTextInput("hello tv")
        rule.onNodeWithText("Send").performClick()
        rule.settle()
        assertTrue("remoteText hello tv" in h.api.calls)
        rule.onNodeWithText("Type on TV").assertDoesNotExist()
        h.push(snap.copy(textInput = TextInputState(focused = true, authorized = true, label = "Search")))
        rule.settle()
        rule.onNodeWithContentDescription("Type on TV").performClick()
        rule.settle()
        rule.onNodeWithText("Search").assertExists()
        rule.onNodeWithText("Cancel").performClick()
        rule.settle()
        rule.onNodeWithText("Search").assertDoesNotExist()
        assertFalse(h.api.calls.any { it.startsWith("remoteText") && "hello" !in it })
        rule.mainClock.autoAdvance = true
        rule.onNodeWithContentDescription("TV power").performClick()
        rule.onNodeWithText("Turn off Living Room TV?").assertIsDisplayed()
        rule.onNodeWithText("Cancel").performClick()
        assertFalse(h.api.calls.any { it.startsWith("power") })
        rule.onNodeWithContentDescription("TV power").performClick()
        rule.onNodeWithText("Turn off").performClick()
        assertTrue("power false" in h.api.calls)
        h.push(snap.copy(receiver = snap.receiver!!.copy(cec = snap.receiver!!.cec!!.copy(tvPower = "standby")),
            you = You(permissions = Permissions(remote = true, wake = true))))
        rule.onNodeWithContentDescription("TV power").performClick()
        assertTrue("power true" in h.api.calls)
        rule.onNodeWithText("Turn off Living Room TV?").assertDoesNotExist()
        rule.onNode(hasText("Alpine Light") and hasRole(Role.Button)).performClick()
        assertEquals(Dest.Remote.route, h.route)
        room("Connected").performClick()
        assertEquals(Routes.CHOOSE_TV, h.route)
    }

    @Test fun remoteWithoutSnapshot() {
        h.launch(host, start = Dest.Remote.route, online = false)
        rule.onNodeWithText("Remote control isn’t allowed for this phone.", substring = true).assertIsDisplayed()
        rule.onNodeWithContentDescription("TV power").performClick()
        rule.onNodeWithText("Turn off Living Room TV?").assertIsDisplayed()
        rule.onNodeWithText("Turn off").performClick()
        snack("Not connected.")
    }

    // ---- queue ---------------------------------------------------------------------------------------

    @Test fun queueMovesRemovesAndAddsLinks() {
        h.launch(host, start = Dest.Queue.route)
        rule.onNodeWithText("Living Room TV  ·  3 people").assertIsDisplayed()
        rule.onNode(hasText("Coast by Rail")).runCustomAction("Move up")
        assertTrue("queueMove i-coast i-violet ${snap.revision}" in h.api.calls)
        rule.onNode(hasText("Moving…")).assertExists()
        // The TV answers with a newer revision: the overlay ends.
        h.push(snap.copy(revision = snap.revision + 1))
        rule.onNodeWithText("Into the blue").performTouchInput { down(Offset(10f, height / 2f)) }
        rule.mainClock.advanceTimeBy(1_000)
        rule.onNodeWithText("Into the blue").performTouchInput { moveBy(Offset(0f, -90f)); moveBy(Offset(0f, -90f)) }
        rule.mainClock.advanceTimeBy(100)
        rule.onNodeWithText("Into the blue").performTouchInput { up() }
        rule.waitForIdle()
        assertTrue(h.api.calls.toString(), "queueMove i-blue i-violet ${snap.revision + 1}" in h.api.calls)
        h.push(snap.copy(revision = snap.revision + 2))
        rule.onNode(hasText("Violet Hour")).runCustomAction("Remove")
        assertTrue("queueRemove i-violet" in h.api.calls)
        rule.onNodeWithContentDescription("Pause").performClick()
        assertTrue(h.api.calls.any { it.startsWith("control pause") })
        rule.onNodeWithContentDescription("Who added what").performClick()
        snack("Added by Maya, Jules, Alex")
        rule.onNodeWithText("Add a link").performClick()
        assertEquals(Routes.LINK, h.route)
    }

    @Test fun queueRetriesAndPlaysWhenPaused() {
        val items = snap.queue.items.mapIndexed { i, q -> if (i == 0) q.copy(can = q.can + "retry") else q }
        h.launch(host, start = Dest.Queue.route)
        h.push(snap.copy(queue = snap.queue.copy(items = items), nowPlaying = snap.nowPlaying!!.copy(status = Status.PAUSED)))
        rule.onNode(hasText("Violet Hour")).runCustomAction("Retry")
        assertTrue("queueRetry i-violet" in h.api.calls)
        rule.onNodeWithContentDescription("Play").performClick()
        assertTrue(h.api.calls.any { it.startsWith("control play ") })
        rule.onNodeWithText("Alpine Light").performClick()
        assertEquals(Dest.Remote.route, h.route)
    }

    @Test fun queueWithoutAConnectionHasNoOne() {
        h.launch(host, start = Dest.Queue.route, online = false)
        rule.onNodeWithText("Living Room TV  ·  0 people").assertIsDisplayed()
        rule.onNodeWithContentDescription("Who added what").performClick()
        snack("No one yet")
    }

    // ---- more ----------------------------------------------------------------------------------------

    @Test fun moreSettingsAndLinks() {
        h.launch(host)
        h.pairOther("tv-2", "Bedroom TV", "192.0.2.11")
        rule.onNodeWithText("More").performClick()
        rule.onNodeWithText("Living Room TV and 1 more").assertIsDisplayed()
        rule.onNodeWithText("Private session").performClick()
        assertTrue(h.ui.settings.privateSession)
        assertTrue("setPrivate true" in h.api.calls)
        rule.onNodeWithText("Media controls").performClick()
        assertFalse(h.ui.settings.mediaControls)
        rule.onNodeWithText("Nearby discovery").performClick()
        assertFalse(h.ui.settings.nearbyDiscovery)
        rule.onNodeWithContentDescription("App permissions in Android settings").performClick()
        assertTrue("openAppSettings" in host.calls)
        fun opens(text: String, route: String) { rule.onNodeWithText(text).performClick(); assertEquals(route, h.route); rule.runOnUiThread { h.nav.popBackStack() }; rule.waitForIdle() }
        opens("Your TVs", Routes.TVS)
        opens("Cast history", Routes.HISTORY)
        opens("Mirror screen", Routes.MIRROR)
        opens("Phone setup & shortcuts", Routes.HELP)
        rule.onNodeWithText("Home").performClick()
        assertEquals(Dest.Home.route, h.route)
    }

    @Test fun theMirrorScreenFollowsAMirrorThatWaits() {
        h.launch(host)
        h.go(Routes.MIRROR)
        rule.runOnUiThread { h.c.mirrorPhase(MirrorUi.Phase.LIVE, mirrorId = "m-1") }
        rule.onNodeWithText("Mirroring to Living Room TV").assertIsDisplayed()
        rule.runOnUiThread { h.c.mirrorWaiting(true) }
        rule.onNodeWithText("Waiting for Living Room TV").assertIsDisplayed()
        rule.onNodeWithText("Stop mirroring").performClick()
        assertTrue("stopMirror" in host.calls)
        rule.runOnUiThread { h.c.mirrorWaiting(false) }
        rule.onNodeWithText("Mirroring to Living Room TV").assertIsDisplayed()
    }

    @Test fun moreWithOneTv() {
        h.launch(host, start = Dest.More.route)
        rule.onNode(hasText("Your TVs") and hasText("Living Room TV")).assertExists()
    }

    // ---- shares and shortcuts --------------------------------------------------------------------------

    @Test fun aShareWithoutTvsFindsOne() {
        h.launch(host, paired = false, online = false)
        h.incoming = Incoming.Share(1); rule.waitForIdle()
        assertEquals(Routes.FIND, h.route)
        assertEquals(1, h.handled)
    }

    @Test fun aShareOfOneLinkPreviewsIt() {
        h.launch(host)
        h.c.setPendingShare(PendingShare.Links(links.take(1)))
        h.incoming = Incoming.Share(1); rule.waitForIdle()
        assertEquals(Routes.PREVIEW, h.route)
        assertTrue(h.api.calls.any { it.startsWith("resolve") && "ALPINELIGHT" in it })
        assertEquals(1, h.handled)
    }

    @Test fun aShareOfSeveralLinksAsksWhichOne() {
        h.launch(host)
        h.c.setPendingShare(PendingShare.Links(links))
        h.incoming = Incoming.Share(1); rule.waitForIdle()
        assertEquals(Routes.CHOOSE_LINK, h.route)
        rule.onNodeWithText("The shared text has 2 links.").assertIsDisplayed()
    }

    @Test fun aShareOfFilesOpensTheSourcePicker() {
        h.launch(host)
        h.c.setPendingShare(PendingShare.Files(listOf(SharedItem("content://media/1", "video/mp4", "clip.mp4", 10))))
        h.incoming = Incoming.Share(1); rule.waitForIdle()
        assertEquals(Routes.SOURCE, h.route)
        rule.onNodeWithText("Send the shared item").assertIsDisplayed()
    }

    @Test fun aShareWithNothingPendingStays() {
        h.launch(host)
        h.incoming = Incoming.Share(1); rule.waitForIdle()
        assertEquals(Dest.Home.route, h.route)
        assertEquals(1, h.handled)
    }

    @Test fun aLinkShareBeforeAnyTvIsActiveFindsOne() {
        h.launch(host, paired = false, online = false)
        h.pair(); rule.waitForIdle()
        assertNull("the active TV is chosen when the app starts", h.ui.activeTvId)
        h.c.setPendingShare(PendingShare.Links(links.take(1)))
        h.incoming = Incoming.Share(2); rule.waitForIdle()
        assertEquals(Routes.FIND, h.route)
    }

    @Test fun shortcutsOpenTabsAndScreens() {
        h.launch(host)
        h.incoming = Incoming.Route(Dest.Queue.route, 1); rule.waitForIdle()
        assertEquals(Dest.Queue.route, h.route)
        h.incoming = Incoming.Route(Routes.LINK, 2); rule.waitForIdle()
        assertEquals(Routes.LINK, h.route)
        assertEquals(2, h.handled)
    }

    @Test fun aShortcutWithoutTvsWelcomes() {
        h.launch(host, start = Dest.More.route, paired = false, online = false)
        h.incoming = Incoming.Route(Dest.Remote.route, 1); rule.waitForIdle()
        assertEquals(Routes.WELCOME, h.route)
    }
}
