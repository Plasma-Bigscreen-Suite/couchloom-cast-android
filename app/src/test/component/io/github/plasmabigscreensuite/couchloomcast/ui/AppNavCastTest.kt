package io.github.plasmabigscreensuite.couchloomcast.ui

import kotlinx.serialization.json.jsonObject
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import io.github.plasmabigscreensuite.couchloomcast.app.MirrorUi
import io.github.plasmabigscreensuite.couchloomcast.app.TransferUi
import io.github.plasmabigscreensuite.couchloomcast.core.CommandResult
import io.github.plasmabigscreensuite.couchloomcast.core.Fixtures
import io.github.plasmabigscreensuite.couchloomcast.core.HistoryResponse
import io.github.plasmabigscreensuite.couchloomcast.core.LinkValidator
import io.github.plasmabigscreensuite.couchloomcast.core.PendingShare
import io.github.plasmabigscreensuite.couchloomcast.core.Permissions
import io.github.plasmabigscreensuite.couchloomcast.core.PlayerOption
import io.github.plasmabigscreensuite.couchloomcast.core.ProblemInfo
import io.github.plasmabigscreensuite.couchloomcast.core.ResolveResponse
import io.github.plasmabigscreensuite.couchloomcast.core.SharedItem
import io.github.plasmabigscreensuite.couchloomcast.core.Detail
import io.github.plasmabigscreensuite.couchloomcast.core.EventEnvelope
import io.github.plasmabigscreensuite.couchloomcast.core.Partial
import io.github.plasmabigscreensuite.couchloomcast.core.Snapshot
import io.github.plasmabigscreensuite.couchloomcast.net.StreamMessage
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import io.github.plasmabigscreensuite.couchloomcast.core.Status
import io.github.plasmabigscreensuite.couchloomcast.core.TransferState
import io.github.plasmabigscreensuite.couchloomcast.core.WireJson
import io.github.plasmabigscreensuite.couchloomcast.core.You
import io.github.plasmabigscreensuite.couchloomcast.net.DiscoveredTv
import io.github.plasmabigscreensuite.couchloomcast.testing.apiError
import io.github.plasmabigscreensuite.couchloomcast.ui.components.Dest
import io.github.plasmabigscreensuite.couchloomcast.core.MirrorCapabilities
import io.github.plasmabigscreensuite.couchloomcast.core.TvCapabilities
import io.github.plasmabigscreensuite.couchloomcast.core.InfoResponse
import io.github.plasmabigscreensuite.couchloomcast.mirror.audio.MirrorAudio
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
import java.io.IOException

/** Casting through navigation: link, preview, send results, offline review, TVs, players, media screens, transfer, history. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = TALL)
class AppNavCastTest {
    @get:Rule val rule = createComposeRule()
    private val h = NavHarness(rule)
    private val host = NamedHost()
    private val snap: Snapshot = h.api.snapshot
    private val url = "https://youtu.be/ALPINELIGHT?t=734"
    private val resolved: ResolveResponse = WireJson.decodeFromJsonElement(ResolveResponse.serializer(), Fixtures.response("resolve.json"))
    @After fun end() = h.close()

    private fun snack(text: String) {
        rule.onNodeWithText(text).assertExists()
        rule.mainClock.advanceTimeBy(10_000)
        rule.waitForIdle()
        assertNull(h.ui.notice)
    }

    private fun back() { rule.runOnUiThread { h.nav.popBackStack() }; rule.waitForIdle() }

    /** Link → preview of the resolve fixture. */
    private fun preview(link: String = url) {
        h.go(Routes.LINK)
        rule.onNode(hasSetTextAction()).performTextInput(link)
        rule.onNodeWithText("Preview on phone").performClick()
        assertEquals(Routes.PREVIEW, h.route)
    }

    private fun withYou(p: Permissions) = snap.copy(you = You(permissions = p))

    // ---- link and send ----------------------------------------------------------------------------------

    @Test fun aLinkIsPreviewedThenSentAndPlays() {
        h.launch(host)
        host.clipboard = url
        h.go(Routes.LINK)
        rule.onNodeWithText("Paste from clipboard").performClick()
        assertTrue("clipboardText" in host.calls)
        rule.onNode(hasText("Living Room TV") and hasRole(Role.Button)).performClick()
        assertEquals(Routes.CHOOSE_TV, h.route)
        rule.onNodeWithContentDescription("Close").performClick()
        rule.onNodeWithText("Preview on phone").performClick()
        assertEquals(Routes.PREVIEW, h.route)
        rule.onNodeWithText("Alpine Light").assertIsDisplayed()
        val remoteSessions = host.calls.count { it == "startRemoteSession" }
        rule.onNodeWithText("Ask on TV").performClick()
        assertTrue(h.api.calls.any { it.startsWith("command ") && it.endsWith(" ask") })
        // Playing: back to the dashboard, with the media session for the lock screen.
        // (The leaving preview then pops once more; see the report on stale screens.)
        assertEquals(Dest.Home.route, h.route)
        assertTrue(host.calls.count { it == "startRemoteSession" } > remoteSessions)
    }

    @Test fun backFromTheLinkScreen() {
        h.launch(host)
        rule.onNodeWithText("Link").performClick()
        rule.onNodeWithContentDescription("Back").performClick()
        assertEquals(Dest.Home.route, h.route)
    }

    @Test fun aLinkWithoutAnActiveTvFindsOne() {
        h.launch(host, paired = false, online = false)
        h.pair(); rule.waitForIdle()
        h.go(Routes.LINK)
        rule.onNode(hasSetTextAction()).performTextInput(url)
        rule.onNodeWithText("Preview on phone").performClick()
        assertEquals(Routes.FIND, h.route)
    }

    @Test fun queuedGoesToTheQueueTab() {
        h.api.onCommand = { CommandResult(it.commandId, Status.QUEUED) }
        h.launch(host)
        preview()
        rule.onNodeWithText("Add to queue").performClick()
        assertEquals(Dest.Queue.route, h.route)
        snack("Added to the queue on Living Room TV.")
    }

    @Test fun readyOpensTheReadyScreen() {
        h.api.onCommand = { CommandResult(it.commandId, Status.READY) }
        h.launch(host)
        preview()
        rule.onNodeWithText("Ask on TV").performClick()
        assertEquals(Routes.READY, h.route)
        h.go(Routes.READY)
        rule.onNodeWithText("Movie details").assertIsDisplayed()
        rule.onNodeWithText("Ready in VacuumTube").assertIsDisplayed()
        rule.onNodeWithText("Choose another match").performClick()
        snack("Choose the match on the TV, or share the link again.")
        rule.onNodeWithText("Open remote").performClick()
        assertEquals(Dest.Remote.route, h.route)
        h.go(Routes.READY)
        rule.onNodeWithContentDescription("Close").performClick()
        assertEquals(Dest.Remote.route, h.route)
    }

    @Test fun screensWithNothingToShowGoBack() {
        h.launch(host)
        listOf(Routes.READY, Routes.STATUS, Routes.PREVIEW, Routes.OVERRIDE, Routes.TRANSFER, Routes.PHOTOS).forEach {
            h.go(it)
            assertEquals(it, Dest.Home.route, h.route)
        }
        h.push(snap.copy(nowPlaying = null))
        h.go(Routes.MUSIC)
        assertEquals(Dest.Home.route, h.route)
    }

    @Test fun awaitingApprovalShowsTheStatus() {
        h.api.onCommand = { CommandResult(it.commandId, Status.AWAITING) }
        h.launch(host)
        preview()
        rule.onNodeWithText("Ask on TV").performClick()
        assertEquals(Routes.STATUS, h.route)
        h.go(Routes.STATUS)
        rule.onNodeWithText("Waiting for approval on the TV.").assertIsDisplayed()
        rule.onNodeWithText("Add to queue instead").performClick()
        rule.onNodeWithText("Cancel request").performClick()
        assertTrue(h.api.calls.any { it.startsWith("commandToQueue") })
        assertTrue(h.api.calls.any { it.startsWith("commandCancel") })
        rule.onNodeWithContentDescription("Close").performClick()
        assertEquals(Dest.Home.route, h.route)
    }

    /** The TV's next word on the last cast. */
    private fun tvSays(status: String, detail: Detail? = null) {
        h.api.emit(StreamMessage.Event(EventEnvelope("event", h.ui.snapshot!!.revision + 1, "command", buildJsonObject {
            put("command_id", h.ui.commands.last().commandId); put("status", status)
            detail?.let { put("detail", WireJson.encodeToJsonElement(Detail.serializer(), it)) }
        })))
        rule.waitForIdle()
    }

    private fun sendAndOpen() {
        h.api.onCommand = { CommandResult(it.commandId, Status.OPENING) }
        h.launch(host)
        preview()
        rule.onNodeWithText("Ask on TV").performClick()
        assertEquals("accepted is not opened", Routes.STATUS, h.route)
        rule.onNodeWithText("Opening in VacuumTube…").assertIsDisplayed()
    }

    @Test fun anAcceptedCastIsFollowedUntilItPlays() {
        sendAndOpen()
        tvSays(Status.OPENING, Detail(phase = "resolving"))
        rule.onNodeWithText("Finding it on Living Room TV…").assertIsDisplayed()
        tvSays(Status.PLAYING)
        assertEquals(Dest.Home.route, h.route)
    }

    @Test fun anAcceptedCastIsFollowedUntilItIsReady() {
        sendAndOpen()
        tvSays(Status.READY)
        assertEquals(Routes.READY, h.route)
    }

    @Test fun anAcceptedCastThatFailsSaysWhy() {
        sendAndOpen()
        tvSays(Status.FAILED, Detail("player_missing", "VacuumTube is not installed"))
        assertEquals(Routes.STATUS, h.route)
        rule.onNodeWithText("Couldn’t open on Living Room TV").assertIsDisplayed()
        rule.onNodeWithText("VacuumTube is not installed").assertIsDisplayed()
    }

    @Test fun aSearchOnTheTvIsNotAReadyTitle() {
        sendAndOpen()
        tvSays(Status.READY, Detail(shown = "search"))
        assertEquals(Routes.STATUS, h.route)
        rule.onNodeWithText("Searching in VacuumTube.").assertIsDisplayed()
    }

    @Test fun aSearchAnsweredAtOnceStaysOnTheStatus() {
        h.api.onCommand = { CommandResult(it.commandId, Status.READY, detail = Detail(shown = "search")) }
        h.launch(host)
        preview()
        rule.onNodeWithText("Ask on TV").performClick()
        assertEquals(Routes.STATUS, h.route)
    }

    @Test fun aHiddenAppCanBeOpenedAgain() {
        sendAndOpen()
        tvSays(Status.PLAYING, Detail(partial = Partial("ui_not_opened", "It is playing, but VacuumTube could not open.", "show")))
        assertEquals(Routes.STATUS, h.route)
        h.api.onCommandShow = { CommandResult(it, Status.PLAYING, revision = 9_000) }
        rule.onNodeWithText("Try opening it again").performClick()
        rule.waitForIdle()
        assertTrue(h.api.calls.any { it.startsWith("commandShow") })
        assertEquals("nothing is played twice", 1, h.api.calls.count { it.startsWith("command ") })
        assertEquals(Dest.Home.route, h.route)
    }

    @Test fun aLostCastIsSettledWithoutAReconnect() {
        h.launch(host)
        preview()
        h.api.fail["command"] = { IOException("timeout") }
        rule.onNodeWithText("Ask on TV").performClick()
        assertEquals(Routes.OFFLINE, h.route)
        // The link itself holds: the TV is asked after a few seconds.
        h.advance(io.github.plasmabigscreensuite.couchloomcast.app.AppController.CONFIRM_POLL_MS + 1)
        assertEquals(Dest.Home.route, h.route)
        assertEquals(1, h.api.calls.count { it.startsWith("command ") })
    }

    @Test fun aPlayerThatCantBeControlledSaysSo() {
        val c = resolved.candidates.single()
        h.api.onResolve = { resolved.copy(candidates = listOf(c.copy(players = c.players.map { it.copy(availability = "uncontrollable") }))) }
        h.launch(host)
        preview()
        rule.onNodeWithText("VacuumTube is installed but cannot be controlled.").assertExists()
        h.go(Routes.OVERRIDE)
        rule.onNodeWithText("VacuumTube is installed but cannot be controlled.").assertExists()
    }

    @Test fun theOtherMatchesOfASearchCanBeChosen() {
        h.api.onResolve = { WireJson.decodeFromJsonElement(ResolveResponse.serializer(), Fixtures.response("resolve-music-search.json")) }
        h.launch(host)
        preview()
        rule.onNodeWithText("June Vale Violet Hour").assertExists()
        rule.onNodeWithText("Search in Couchside  ·  Spotify").assertExists()
        rule.onNodeWithText("OR CHOOSE ANOTHER").performScrollTo().assertIsDisplayed()
        rule.onNodeWithContentDescription("Choose Violet Hour").performScrollTo().performClick()
        rule.onNodeWithText("Apple Music  ·  June Vale").assertExists()
        // The search stays within reach.
        rule.onNodeWithContentDescription("Choose June Vale Violet Hour").performScrollTo().performClick()
        rule.onNodeWithText("Search in Couchside  ·  Spotify").assertExists()
        rule.onNodeWithContentDescription("Choose Violet Hour").assertExists()
    }

    @Test fun theTvsReasonForHavingNoAppIsShown() {
        val r = WireJson.decodeFromJsonElement(ResolveResponse.serializer(), Fixtures.response("resolve-uncontrollable.json"))
        h.api.onResolve = { r.copy(candidates = r.candidates.map { it.copy(actions = listOf("ask", "queue")) }) }
        h.launch(host)
        preview()
        rule.onNodeWithContentDescription("Choose Alpine Light").performClick()
        val why = "Stremio TV is installed but cannot be controlled."
        rule.onNodeWithText(why).assertExists()
        rule.onNodeWithText("Add to queue").assertIsEnabled()
        h.api.fail["command"] = { io.github.plasmabigscreensuite.couchloomcast.net.ApiException("unavailable", "The TV says: no control hook", 409, null) }
        rule.onNodeWithText("Ask on TV").performClick()
        snack("The TV says: no control hook")
        assertEquals(null, h.c.ui.value.commands.single().body.player)
    }

    @Test fun aRefusedCastSaysWhy() {
        h.launch(host)
        preview()
        h.api.fail["command"] = { apiError("forbidden", 403) }
        rule.onNodeWithText("Ask on TV").performClick()
        assertEquals(Routes.PREVIEW, h.route)
        snack("error forbidden")
        rule.onNodeWithText("Ask on TV").assertIsEnabled()
    }

    // ---- offline review ------------------------------------------------------------------------------------

    @Test fun anUncertainCastIsReviewedOfflineAndConfirmedOnReconnect() {
        h.launch(host)
        preview()
        h.api.fail["command"] = { IOException("reset") }
        rule.onNodeWithText("Ask on TV").performClick()
        assertEquals(Routes.OFFLINE, h.route)
        rule.onNodeWithText("Living Room TV is offline").assertIsDisplayed()
        rule.onNodeWithText("Not confirmed  ·  Start at 12:14").assertIsDisplayed()
        h.api.drop(); rule.waitForIdle()
        h.advance(1_001)
        assertEquals(Dest.Home.route, h.route)
        assertTrue(h.api.calls.any { it.startsWith("commandStatus") })
    }

    @Test fun aCastTheTvNeverGotIsOfferedAgain() {
        h.launch(host)
        preview()
        h.api.fail["command"] = { IOException("reset") }
        rule.onNodeWithText("Ask on TV").performClick()
        h.api.fail["commandStatus"] = { apiError("not_found", 404) }
        h.api.drop(); rule.waitForIdle()
        h.advance(1_001)
        assertEquals(Routes.PREVIEW, h.route)
        rule.onNodeWithText("Ask on TV").assertIsEnabled()
    }

    @Test fun aSecondTryTheTvRefusesByItsIdIsShownAsUnconfirmed() {
        h.launch(host)
        preview()
        h.api.fail["command"] = { IOException("reset") }
        rule.onNodeWithText("Ask on TV").performClick()
        h.api.fail["commandStatus"] = { apiError("not_found", 404) }
        h.api.drop(); rule.waitForIdle()
        h.advance(1_001)
        assertEquals(Routes.PREVIEW, h.route)
        h.api.fail["command"] = { apiError("expired", 410) }
        rule.onNodeWithText("Ask on TV").performClick()
        assertEquals(Routes.STATUS, h.route)
        rule.onNodeWithText("Living Room TV hasn’t confirmed this").assertIsDisplayed()
        assertEquals("one id", 1, h.api.calls.filter { it.startsWith("command ") }.toSet().size)
    }

    @Test fun offlineReviewOfThePreviewWithoutASend() {
        h.launch(host)
        preview()
        h.go(Routes.OFFLINE)
        rule.onNodeWithText("Not sent  ·  Start at 12:14").assertIsDisplayed()
        rule.onNodeWithText("Choose another TV").performClick()
        assertEquals(Routes.CHOOSE_TV, h.route)
        back()
        val opens = h.api.opens
        h.api.onEvents = { flow { awaitCancellation() } }
        rule.onNodeWithText("Try again").performClick()
        assertEquals(opens + 1, h.api.opens)
        rule.onNodeWithText("Checking…").assertIsNotEnabled()
        rule.onNodeWithContentDescription("Close").performClick()
        assertEquals(Routes.PREVIEW, h.route)
    }

    @Test fun offlineWithNothingPending() {
        h.launch(host)
        h.go(Routes.OFFLINE)
        rule.onNodeWithText("Living Room TV is offline").assertIsDisplayed()
        rule.onNodeWithText("Reconnect to review your cast. We’ll wait for you to press Play.").assertDoesNotExist()
    }

    // ---- choose link and preview ------------------------------------------------------------------------------

    @Test fun choosingOneOfSeveralSharedLinks() {
        h.launch(host)
        val links = listOf(url, "https://example.org/coast").map { LinkValidator.validate(it)!! }
        h.c.setPendingShare(PendingShare.Links(links))
        h.incoming = Incoming.Share(1); rule.waitForIdle()
        rule.onNodeWithText("https://example.org/coast").performClick()
        assertEquals(Routes.PREVIEW, h.route)
        assertTrue(h.api.calls.any { it.startsWith("resolve") && "example.org/coast" in it })
        h.incoming = Incoming.Share(2); rule.waitForIdle()
        assertEquals(Routes.CHOOSE_LINK, h.route)
        rule.onNodeWithContentDescription("Close").performClick()
        assertNull(h.ui.pendingShare)
        assertEquals(Routes.PREVIEW, h.route)
    }

    @Test fun previewCloseAndStartTime() {
        h.launch(host)
        preview()
        rule.onNodeWithText("Start at 12:14").performClick()
        assertFalse(h.ui.preview!!.startTimeOn)
        rule.onNodeWithContentDescription("Close").performClick()
        assertNull(h.ui.preview)
        assertEquals(Routes.LINK, h.route)
    }

    @Test fun anOfflinePreviewRetries() {
        h.launch(host, online = false)
        preview()
        rule.onNodeWithText("Try again").performClick()
        rule.onNodeWithText("Ask on TV").assertIsDisplayed()
        assertEquals(1, h.api.opens)
    }

    @Test fun previewProblemsAndAmbiguity() {
        h.api.onResolve = { resolved.copy(problem = ProblemInfo("private", "This video is private.")) }
        h.launch(host)
        preview()
        rule.onNodeWithText("This video is private.").assertIsDisplayed()
        back()
        h.api.fail["resolve"] = { apiError("unsupported") }
        preview()
        rule.onNodeWithText("error unsupported").assertIsDisplayed()
        back()
        h.api.fail.remove("resolve")
        h.api.onResolve = { resolved.copy(ambiguous = true, candidates = resolved.candidates + resolved.candidates) }
        preview()
        rule.onNodeWithText("2 possible matches; the TV will ask which one.").assertIsDisplayed()
    }

    @Test fun anotherPlayerOnceOrRemembered() {
        val players = listOf(PlayerOption("vacuumtube", "VacuumTube", verified = true, default = true), PlayerOption("browser", "Web browser"))
        h.api.onResolve = { resolved.copy(candidates = listOf(resolved.candidates.single().copy(players = players))) }
        h.launch(host)
        preview()
        rule.onNode(hasText("VacuumTube") and hasText("Open with")).performClick()
        assertEquals(Routes.OVERRIDE, h.route)
        rule.onNodeWithText("Someone at the TV can allow this phone to set defaults").assertIsDisplayed()
        rule.onNodeWithText("Web browser").performClick()
        rule.onNodeWithText("Use Web browser").performClick()
        assertEquals(Routes.PREVIEW, h.route)
        assertEquals("browser", h.ui.preview!!.player)
        rule.onNode(hasText("Web browser") and hasText("Open with")).assertExists()
        h.push(withYou(Permissions(interrupt = "play_now", remote = true)))
        rule.onNode(hasText("Web browser") and hasText("Open with")).performClick()
        rule.onNodeWithText("For YouTube on Living Room TV").assertIsDisplayed()
        rule.onNodeWithText("Always use this app").performClick()
        rule.onNodeWithText("VacuumTube").performClick()
        rule.onNodeWithText("Use VacuumTube").performClick()
        assertEquals("vacuumtube", h.ui.preview!!.player)
        assertTrue(h.ui.preview!!.rememberPlayer)
        rule.onNode(hasText("VacuumTube") and hasText("Open with")).performClick()
        rule.onNodeWithContentDescription("Back").performClick()
        assertEquals(Routes.PREVIEW, h.route)
    }

    // ---- choose TV ---------------------------------------------------------------------------------------

    @Test fun changingTheTvOfAPreviewResolvesForThatTv() {
        h.launch(host)
        val bedroom = h.pairOther("tv-2", "Bedroom TV", "192.0.2.11")
        preview()
        rule.onNode(hasText("Living Room TV") and hasText("Cast to")).performClick()
        rule.onNode(hasText("Living Room TV") and hasText("Connected  ·  Preferred")).assertExists()
        rule.onNode(hasText("Bedroom TV") and hasText("Paired")).performClick()
        assertEquals(Routes.PREVIEW, h.route)
        assertEquals("tv-2", h.ui.activeTvId)
        assertTrue(bedroom.calls.any { it.startsWith("resolve") })
        rule.onNode(hasText("Bedroom TV") and hasText("Cast to")).assertExists()
    }

    @Test fun chooseTvStatuses() {
        h.launch(host, online = false)
        h.pairOther("tv-2", "Bedroom TV", "192.0.2.11"); h.store.markRevoked("tv-2")
        h.pairOther("tv-3", "Studio TV", "192.0.2.12"); h.store.markIdentityChanged("tv-3")
        h.pairOther("tv-4", "Kitchen TV", "192.0.2.13")
        h.go(Routes.CHOOSE_TV)
        rule.onNode(hasText("Living Room TV") and hasText("Preferred") and hasContentDescription("Selected")).assertExists()
        rule.onNode(hasText("Bedroom TV") and hasText("Removed this phone")).assertExists()
        rule.onNode(hasText("Studio TV") and hasText("Needs pairing again")).assertExists()
        rule.onNode(hasText("Kitchen TV") and hasText("Paired")).assertExists()
        rule.onNodeWithText("Living Room TV").performClick()
        assertEquals(Dest.Home.route, h.route)
        h.c.setPreferred("tv-4")
        h.go(Routes.CHOOSE_TV)
        rule.onNode(hasText("Living Room TV") and hasText("Connected")).assertExists()
        rule.onNode(hasText("Kitchen TV") and hasText("Preferred")).assertExists()
        rule.onNodeWithText("Pair another TV").performClick()
        assertEquals(Routes.FIND, h.route)
        h.go(Routes.CHOOSE_TV)
        rule.onNodeWithContentDescription("Close").performClick()
        assertEquals(Routes.FIND, h.route)
    }

    // ---- music and photos ----------------------------------------------------------------------------

    @Test fun musicControls() {
        h.launch(host)
        h.push(Fixtures.snapshot("music.json").copy(tv = snap.tv, you = snap.you))
        h.go(Routes.MUSIC)
        rule.onNodeWithText("Living Room TV  ·  Couchside").assertIsDisplayed()
        rule.onNodeWithContentDescription("Next").performClick()
        assertTrue(h.api.calls.any { it.startsWith("control next") })
        rule.onNodeWithContentDescription("Queue").performClick()
        assertEquals(Dest.Queue.route, h.route)
        h.go(Routes.MUSIC)
        rule.onNodeWithContentDescription("Minimize").performClick()
        assertEquals(Dest.Queue.route, h.route)
    }

    @Test fun photoControls() {
        h.launch(host)
        val photos = Fixtures.snapshot("photos.json").copy(tv = snap.tv, you = You(permissions = Permissions(privateAlbums = true)))
        h.push(photos)
        h.go(Routes.PHOTOS)
        rule.onNodeWithText("Riomaggiore").assertIsDisplayed()
        rule.onNodeWithContentDescription("Next photo").performClick()
        assertTrue("photos next null" in h.api.calls)
        rule.onNodeWithContentDescription("Slideshow options").performClick()
        snack("Slideshow options are on the TV for now.")
        h.push(photos.copy(you = snap.you))
        rule.onNodeWithText("Riomaggiore").assertDoesNotExist()
        rule.onNodeWithContentDescription("Minimize").performClick()
        assertEquals(Dest.Home.route, h.route)
    }

    // ---- source, Immich, transfer ---------------------------------------------------------------------------

    @Test fun sourcePickerSendsSharedFilesInTurn() {
        h.launch(host)
        val files = listOf(SharedItem("content://media/1", "audio/ogg", "song.ogg", 0), SharedItem("content://media/2", "image/png", "photo.png", 0),
            SharedItem("content://media/3", "application/pdf", "doc.pdf", 0), SharedItem("content://media/4", null, "blob", 0))
        h.c.setPendingShare(PendingShare.Files(files))
        h.go(Routes.SOURCE)
        listOf("Audio", "Photo", "File", "File").forEachIndexed { i, kind ->
            val left = files.size - i
            rule.onNodeWithText(if (left == 1) "Send the shared item" else "Send the next of $left shared items").performClick()
            assertEquals(Routes.TRANSFER, h.route)
            rule.waitUntil(5_000) { h.ui.transfer?.phase == TransferUi.Phase.FAILED }
            rule.onNodeWithText("$kind  ·  Unknown size").assertIsDisplayed()
            rule.onNodeWithText("This file’s size is unknown, so it can’t be sent safely.").assertIsDisplayed()
            rule.onNodeWithContentDescription("Back").performClick()
            assertEquals(Routes.SOURCE, h.route)
        }
        assertNull(h.ui.pendingShare)
        rule.onNodeWithText("Send the shared item").assertDoesNotExist()
        rule.onNodeWithText("From this phone").performClick()
        assertTrue("pickPhoneMedia" in host.calls)
        rule.onNodeWithContentDescription("Back").performClick()
        assertEquals(Dest.Home.route, h.route)
    }

    @Test fun aTransferIsCheckedByTheTvThenPreviewed() {
        h.launch(host)
        h.c.setPendingShare(PendingShare.Files(listOf(SharedItem("content://media/1", "video/mp4", "clip.mp4", 10))))
        h.go(Routes.SOURCE)
        rule.onNodeWithText("Send the shared item").performClick()
        rule.waitUntil(5_000) { h.ui.transfer?.phase == TransferUi.Phase.VALIDATING }
        rule.onNodeWithText("Video  ·  10 B").assertIsDisplayed()
        rule.onNodeWithText("The TV is checking the file").assertIsDisplayed()
        h.push(snap.copy(transfers = listOf(TransferState("t-1", "clip.mp4", 10, 10, "ready"))))
        h.advance(500)
        rule.waitUntil(5_000) { h.route == Routes.PREVIEW }
        assertTrue(h.api.calls.any { it.startsWith("resolve") && "\"transfer_id\":\"t-1\"" in it })
    }

    @Test fun aTransferCanBeCanceledRetriedAndClosed() {
        h.launch(host)
        h.c.setPendingShare(PendingShare.Files(listOf(SharedItem("content://media/1", "video/mp4", "clip.mp4", 10), SharedItem("content://media/2", "video/mp4", "empty.mp4", 0))))
        h.go(Routes.SOURCE)
        rule.onNodeWithText("Send the next of 2 shared items").performClick()
        rule.waitUntil(5_000) { h.ui.transfer?.phase == TransferUi.Phase.VALIDATING }
        rule.onNodeWithText("Cancel transfer").performClick()
        assertTrue("transferDelete t-1" in h.api.calls)
        rule.onNodeWithText("Done").performClick()
        assertNull(h.ui.transfer)
        assertEquals(Routes.SOURCE, h.route)
        h.go(Routes.SOURCE)
        rule.onNodeWithText("Send the shared item").performClick()
        rule.waitUntil(5_000) { h.ui.transfer?.phase == TransferUi.Phase.FAILED }
        rule.onNodeWithText("Try again").performClick()
        rule.waitUntil(5_000) { h.ui.transfer?.phase == TransferUi.Phase.FAILED }
        rule.onNodeWithText("Close").performClick()
        assertNull(h.ui.transfer)
        assertEquals(Routes.SOURCE, h.route)
    }

    @Test fun immichAlbumsAndPicker() {
        h.launch(host)
        h.go(Routes.SOURCE)
        rule.onNodeWithText("From Immich on the TV").performClick()
        assertEquals(Routes.ALBUMS, h.route)
        rule.onNodeWithText("Italian summer").performClick()
        assertEquals(Routes.PICKER, h.route)
        rule.onNodeWithText("Immich  ·  4 items", substring = true).assertExists()
        rule.onNodeWithContentDescription("Photo 2 of 4").performClick()
        rule.onNodeWithText("Ask to show 1 photo on TV").performClick()
        assertEquals(Routes.PREVIEW, h.route)
        assertTrue(h.api.calls.any { it.startsWith("resolve") && "a-italian-02" in it })
        back()
        h.push(withYou(Permissions(interrupt = "play_now", remote = true)))
        rule.onNodeWithText("Show 1 photo on TV").assertIsDisplayed()
        rule.onNodeWithText("Select all").performClick()
        rule.onNodeWithText("Live album").performClick()
        assertTrue(h.ui.immich.live)
        rule.onNodeWithContentDescription("Album options").performClick()
        assertEquals(Routes.PREVIEW, h.route)
        back()
        rule.onNodeWithText("Select none").performClick()
        rule.onNodeWithText("Show the whole album as a slideshow").performClick()
        assertEquals(Routes.PREVIEW, h.route)
        back(); back()
        rule.onNodeWithContentDescription("Back").performClick()
        assertEquals(Routes.SOURCE, h.route)
    }

    @Test fun albumsThatCannotBeShown() {
        h.launch(host)
        h.api.fail["immichAlbums"] = { apiError("forbidden", 403) }
        h.go(Routes.SOURCE)
        rule.onNodeWithText("From Immich on the TV").performClick()
        rule.onNodeWithText("This phone can’t see albums on this TV.", substring = true).assertIsDisplayed()
    }

    // ---- mirror, history, TVs, help ----------------------------------------------------------------------

    @Test fun mirrorQualityIsChosenAndRemembered() {
        h.launch(host)
        h.go(Routes.MIRROR)
        rule.onNodeWithText("Automatic").performScrollTo().performClick(); rule.waitForIdle()
        assertEquals(Routes.MIRROR_QUALITY, h.route)
        rule.onNodeWithText("Balanced").performClick(); rule.waitForIdle()
        assertEquals("balanced", h.ui.settings.mirrorProfile)
        assertEquals(Routes.MIRROR, h.route)
        rule.onNodeWithText("Balanced").performScrollTo().performClick(); rule.waitForIdle()
        rule.onNodeWithContentDescription("Back").performClick(); rule.waitForIdle()
        assertEquals(Routes.MIRROR, h.route)
    }

    @Test fun mirrorOffersPhoneAudioWhenTheTvPlaysIt() {
        h.api.onInfo = { InfoResponse(1, h.api.snapshot.tv.id, "Living Room TV", pin = PIN, capabilities = TvCapabilities(MirrorCapabilities(audio = true))) }
        h.launch(host)
        h.go(Routes.MIRROR)
        rule.waitForIdle()
        rule.onNodeWithText(MirrorAudio.PERMISSION).assertDoesNotExist()
        rule.onNodeWithText("Share device audio").performScrollTo().assertIsEnabled().performClick()
        rule.waitForIdle()
        assertTrue(h.ui.settings.mirrorAudio)
        rule.onNodeWithText(MirrorAudio.PERMISSION).performScrollTo().assertIsDisplayed()
        // While mirroring the switch pauses and resumes the sound.
        h.c.mirrorPhase(MirrorUi.Phase.LIVE); h.c.mirrorAudio(true); rule.waitForIdle()
        rule.onNodeWithText("Share device audio").performScrollTo().performClick()
        rule.waitForIdle()
        assertFalse(h.ui.settings.mirrorAudio)
        rule.onNodeWithText(MirrorAudio.PAUSED).assertIsDisplayed()
        // A session without audio says why.
        h.c.mirrorAudio(false, MirrorAudio.NOT_ALLOWED); rule.waitForIdle()
        rule.onNodeWithText(MirrorAudio.NOT_ALLOWED).performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Share device audio").assertIsNotEnabled()
    }

    @Test fun mirrorSaysWhenTheTvCannotPlayPhoneAudio() {
        h.launch(host)  // the fixture's info names no capabilities, as an older receiver
        h.go(Routes.MIRROR)
        rule.waitForIdle()
        rule.onNodeWithText(MirrorAudio.TV_CANNOT).performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Share device audio").assertIsNotEnabled()
        assertEquals(false, h.ui.tvPlaysAudio)
    }

    @Test fun mirrorAsksAndroidForConsentAndStops() {
        h.launch(host)
        h.go(Routes.MIRROR)
        rule.onNodeWithText("Continue to Android").performClick()
        rule.waitForIdle()
        assertEquals(MirrorUi.Phase.AWAITING_CONSENT, h.ui.mirror.phase)
        assertTrue("requestMirrorConsent" in host.calls)
        rule.onNodeWithText("Continue to Android").assertIsDisplayed()
        h.c.mirrorPhase(MirrorUi.Phase.LIVE); rule.waitForIdle()
        rule.onNodeWithText("Mirroring to Living Room TV").assertIsDisplayed()
        rule.onNodeWithText("Stop mirroring").performClick()
        assertTrue("stopMirror" in host.calls)
        // The details are gathered while their panel is open and the screen is up.
        rule.onNodeWithText("Connection details").performScrollTo().performClick(); rule.waitForIdle()
        assertTrue(h.ui.mirror.detailsOpen)
        rule.onNodeWithText("Connection details").performClick(); rule.waitForIdle()
        assertFalse(h.ui.mirror.detailsOpen)
        h.c.mirrorPhase(MirrorUi.Phase.FAILED, "The TV ended mirroring."); rule.waitForIdle()
        rule.onNodeWithText("The TV ended mirroring.").assertIsDisplayed()
        rule.onNodeWithText("Try again").assertIsDisplayed()
        rule.onNodeWithContentDescription("Close").performClick()
        assertEquals(Dest.Home.route, h.route)
    }

    @Test fun historyReplayOptionsAndClear() {
        h.api.onHistory = { HistoryResponse(true, household.history) }
        h.launch(host)
        h.go(Routes.HISTORY)
        rule.onNodeWithText("Violet Hour").assertIsDisplayed()
        rule.onNodeWithText("Private session").performClick()
        assertTrue("setPrivate true" in h.api.calls)
        rule.onNodeWithContentDescription("Replay Violet Hour").performClick()
        assertEquals(Routes.PREVIEW, h.route)
        back()
        rule.onNodeWithText("Violet Hour").performClick()
        rule.onNode(hasText("Violet Hour") and hasAnyAncestor(isDialog())).assertExists()
        rule.onNodeWithText("Replay opens a preview first. Remove deletes it from history on Living Room TV.").assertIsDisplayed()
        rule.onNodeWithText("Replay").performClick()
        assertEquals(Routes.PREVIEW, h.route)
        back()
        rule.onNodeWithText("Alpine Light").performClick()
        rule.onNodeWithText("Remove").performClick()
        assertTrue("historyDelete h1" in h.api.calls)
        rule.onNodeWithText("Clear all").performClick()
        rule.onNodeWithText("Clear cast history?").assertIsDisplayed()
        rule.onNodeWithText("Cancel").performClick()
        rule.onNodeWithText("Clear cast history?").assertDoesNotExist()
        assertFalse("historyClear" in h.api.calls)
        rule.onNodeWithText("Clear all").performClick()
        rule.onNode(hasText("Clear all") and hasAnyAncestor(isDialog())).performClick()
        assertTrue("historyClear" in h.api.calls)
        rule.onNodeWithContentDescription("Back").performClick()
        assertEquals(Dest.Home.route, h.route)
    }

    @Test fun historyOffOnThisTv() {
        h.api.snapshot = withYou(Permissions(remote = true, history = false))
        h.launch(host)
        h.go(Routes.HISTORY)
        rule.onNodeWithText("History is off on this TV. Someone at the TV can turn it on in TV preferences.").assertIsDisplayed()
    }

    @Test fun yourTvsStatusesAndActions() {
        h.launch(host)
        h.pairOther("tv-2", "Bedroom TV", "192.0.2.11")
        h.pairOther("tv-3", "Studio TV", "192.0.2.12"); h.store.markRevoked("tv-3")
        h.pairOther("tv-4", "Attic TV", "192.0.2.13"); h.store.markIdentityChanged("tv-4")
        h.pairOther("tv-5", "Kitchen TV", "192.0.2.14")
        host.discovered.value = listOf(DiscoveredTv("svc", "Bedroom TV", "tv-2", "192.0.2.11", 8771, null))
        h.go(Routes.TVS)
        rule.onNode(hasText("Living Room TV") and hasText("Connected  ·  Preferred TV")).assertExists()
        rule.onNode(hasText("Bedroom TV") and hasText("Online")).assertExists()
        rule.onNode(hasText("Studio TV") and hasText("Removed this phone")).assertExists()
        rule.onNode(hasText("Attic TV") and hasText("Identity changed · pair again")).assertExists()
        rule.onNode(hasText("Kitchen TV") and hasText("Paired")).assertExists()
        rule.onNodeWithText("Wake TV when casting").assertIsNotEnabled()
        rule.onNodeWithText("Default players").performClick()
        snack("Default players are chosen on the TV or with Always use this app.")
        rule.onNode(hasText("Preferred TV") and hasRole(Role.Switch)).performClick()
        assertTrue(h.store.tvs.value.first { it.tvId == h.tvId }.preferred)
        h.c.setPreferred("tv-5"); rule.waitForIdle()
        rule.onNode(hasText("Living Room TV") and hasText("Connected")).assertExists()
        rule.onNode(hasText("Kitchen TV") and hasText("Preferred TV")).assertExists()
        rule.onNode(hasText("Preferred TV") and hasRole(Role.Switch)).performClick()
        assertTrue(h.store.tvs.value.first { it.tvId == h.tvId }.preferred)
        h.push(withYou(Permissions(remote = true, wake = true)))
        rule.onNodeWithText("Wake TV when casting").assert(hasState("On")).performClick()
        snack("Wake is granted on the TV under Phone permissions.")
        h.api.drop(); rule.waitForIdle()
        rule.onNode(hasText("Living Room TV") and hasText("Offline")).assertExists()
        rule.onNodeWithText("Kitchen TV").performClick()
        assertEquals("tv-5", h.ui.activeTvId)
        rule.onNodeWithText("Forget this TV").performClick()
        assertFalse(h.store.tvs.value.any { it.tvId == "tv-5" })
        rule.onNodeWithText("Pair another TV").performClick()
        assertEquals(Routes.FIND, h.route)
        back()
        rule.onNodeWithContentDescription("Back").performClick()
        assertEquals(Dest.Home.route, h.route)
    }

    @Test fun setupHelpPinsShortcuts() {
        h.launch(host)
        h.go(Routes.HELP)
        rule.onNodeWithText("Add Remote to home screen").performClick()
        rule.onNodeWithText("Add Send a link to home screen").performClick()
        rule.onNodeWithText("Add your preferred TV").performClick()
        assertEquals(listOf("pinRemote", "pinLink", "pinPreferredRoom"), host.calls.filter { it.startsWith("pin") })
        rule.onNodeWithContentDescription("Back").performClick()
        assertEquals(Dest.Home.route, h.route)
    }

    @Test fun setupHelpWithoutPinnedShortcuts() {
        host.pinnable = false
        h.launch(host)
        h.go(Routes.HELP)
        rule.onNodeWithText("Your launcher doesn’t support pinned shortcuts.", substring = true).assertIsDisplayed()
    }

    @Test fun aLinkTheTvCantMatchSaysWhatTheTvSaid() {
        h.api.onResolve = { WireJson.decodeFromJsonElement(ResolveResponse.serializer(), Fixtures.noMatch()) }
        h.launch(host)
        preview("https://www.imdb.com/title/tt0560816/")
        rule.onNodeWithText(Fixtures.NO_MATCH).assertIsDisplayed()
        rule.onNodeWithText("Nothing was sent. What’s playing on Living Room TV keeps playing.").assertIsDisplayed()
        rule.onNodeWithText("Ask on TV").assertDoesNotExist()
        rule.onNodeWithText("Try again").assertDoesNotExist()
        assertTrue("nothing was sent", h.api.calls.none { it.startsWith("command ") })
    }

    @Test fun whatAnotherDeviceHidesLeavesTheScreensUsable() {
        h.launch(host)
        rule.onNodeWithContentDescription("Pause").assertExists()
        h.push(WireJson.decodeFromJsonElement(Snapshot.serializer(), Fixtures.hidden(WireJson.encodeToJsonElement(Snapshot.serializer(), snap).jsonObject)))
        rule.onNodeWithContentDescription("Pause").assertDoesNotExist()
        rule.onNodeWithText("Queue").performClick()
        rule.onNodeWithText("Private").assertIsDisplayed()
        rule.onNodeWithContentDescription("Options for Private").performClick()
        rule.onNodeWithText("Added by someone else").assertExists()
    }
}
