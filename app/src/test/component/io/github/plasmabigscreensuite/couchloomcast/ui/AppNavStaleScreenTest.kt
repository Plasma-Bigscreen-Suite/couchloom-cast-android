package io.github.plasmabigscreensuite.couchloomcast.ui

import android.Manifest
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import io.github.plasmabigscreensuite.couchloomcast.app.TransferUi
import io.github.plasmabigscreensuite.couchloomcast.core.CommandResult
import io.github.plasmabigscreensuite.couchloomcast.core.PendingShare
import io.github.plasmabigscreensuite.couchloomcast.core.SharedItem
import io.github.plasmabigscreensuite.couchloomcast.core.Snapshot
import io.github.plasmabigscreensuite.couchloomcast.core.Status
import io.github.plasmabigscreensuite.couchloomcast.ui.components.Dest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config

/**
 * A screen whose data goes away while it leaves pops itself only while it is on top, so the screen the
 * person moved to stays. Also shortcuts over an open screen, the QR port and the queue's people line.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = TALL)
class AppNavStaleScreenTest {
    @get:Rule val rule = createComposeRule()
    private val h = NavHarness(rule)
    private val host = NamedHost()
    private val snap: Snapshot = h.api.snapshot
    @After fun end() = h.close()

    /** Lets every enter and exit transition finish. */
    private fun settleTransitions() { rule.mainClock.advanceTimeBy(5_000); rule.waitForIdle() }

    private fun stack(): List<String?> = h.nav.currentBackStack.value.mapNotNull { it.destination.route }

    private fun preview() {
        h.go(Routes.LINK)
        rule.onNode(hasSetTextAction()).performTextInput("https://youtu.be/ALPINELIGHT?t=734")
        rule.onNodeWithText("Preview on phone").performClick()
        assertEquals(Routes.PREVIEW, h.route)
    }

    @Test fun aCastThatPlaysLeavesTheDashboardShowing() {
        h.launch(host)
        preview()
        rule.onNodeWithText("Ask on TV").performClick()
        settleTransitions()
        assertEquals(Dest.Home.route, h.route)
        assertEquals(listOf(Dest.Home.route), stack())
    }

    @Test fun aQueuedCastLeavesTheQueueShowing() {
        h.api.onCommand = { CommandResult(it.commandId, Status.QUEUED) }
        h.launch(host)
        preview()
        rule.onNodeWithText("Add to queue").performClick()
        settleTransitions()
        assertEquals(Dest.Queue.route, h.route)
    }

    @Test fun aReadyCastLeavesTheReadyScreenShowing() {
        h.api.onCommand = { CommandResult(it.commandId, Status.READY) }
        h.launch(host)
        preview()
        rule.onNodeWithText("Ask on TV").performClick()
        settleTransitions()
        assertEquals(Routes.READY, h.route)
        rule.onNodeWithText("Movie details").assertExists()
    }

    @Test fun anAwaitingCastLeavesTheStatusShowing() {
        h.api.onCommand = { CommandResult(it.commandId, Status.AWAITING) }
        h.launch(host)
        preview()
        rule.onNodeWithText("Ask on TV").performClick()
        settleTransitions()
        assertEquals(Routes.STATUS, h.route)
        rule.onNodeWithText("Waiting for approval on the TV.").assertExists()
    }

    @Test fun closingAPreviewReturnsToTheLinkScreen() {
        h.launch(host)
        preview()
        rule.onNodeWithContentDescription("Close").performClick()
        settleTransitions()
        assertEquals(listOf(Dest.Home.route, Routes.LINK), stack())
    }

    @Test fun closingAFinishedTransferReturnsToTheSourcePicker() {
        h.launch(host)
        h.c.setPendingShare(PendingShare.Files(listOf(SharedItem("content://media/2", "video/mp4", "empty.mp4", 0))))
        h.go(Routes.SOURCE)
        rule.onNodeWithText("Send the shared item").performClick()
        rule.waitUntil(5_000) { h.ui.transfer?.phase == TransferUi.Phase.FAILED }
        rule.onNodeWithText("Close").performClick()
        settleTransitions()
        assertEquals(listOf(Dest.Home.route, Routes.SOURCE), stack())
    }

    @Test fun aScannedCodeKeepsItsPortWhenTheTvIsNotNearby() {
        Shadows.shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.CAMERA)
        h.camera = OneFrameCamera(qrFrame("https://192.0.2.30:8800/pair#v=1&tv=${h.tvId}&pin=$PIN&o=offer-7KQ4MXD2"))
        h.launch(host, start = Routes.SCAN, paired = false, online = false)
        rule.waitUntil(5_000) { h.route == Dest.Home.route }
        val tv = h.store.tvs.value.single()
        assertEquals("192.0.2.30:8800", "${tv.host}:${tv.port}")
    }

    @Test fun aQueueWithoutSenderNamesHasNoOne() {
        h.api.snapshot = snap.copy(queue = snap.queue.copy(items = snap.queue.items.map { it.copy(sender = null) }))
        h.launch(host, start = Dest.Queue.route)
        rule.onNodeWithContentDescription("Who added what").performClick()
        rule.onNodeWithText("No one yet").assertExists()
    }

    @Test fun aRoomShortcutOpensTheDashboardOverAnOpenScreen() {
        h.launch(host)
        h.go(Routes.MIRROR)
        h.incoming = Incoming.Route(Dest.Home.route, 1)
        settleTransitions()
        assertEquals(listOf(Dest.Home.route), stack())
        // Again after visiting another tab: the screen left open earlier does not come back.
        h.go(Routes.MIRROR)
        h.incoming = Incoming.Route(Dest.Remote.route, 2)
        settleTransitions()
        h.incoming = Incoming.Route(Dest.Home.route, 3)
        settleTransitions()
        assertEquals(listOf(Dest.Home.route), stack())
        assertEquals(3, h.handled)
    }
}
