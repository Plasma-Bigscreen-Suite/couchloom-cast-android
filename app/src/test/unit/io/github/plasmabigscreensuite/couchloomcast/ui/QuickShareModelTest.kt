package io.github.plasmabigscreensuite.couchloomcast.ui

import io.github.plasmabigscreensuite.couchloomcast.app.QuickShareUi
import io.github.plasmabigscreensuite.couchloomcast.app.QuickShareUi.Phase
import io.github.plasmabigscreensuite.couchloomcast.core.CommandBody
import io.github.plasmabigscreensuite.couchloomcast.core.CommandResult
import io.github.plasmabigscreensuite.couchloomcast.core.Media
import io.github.plasmabigscreensuite.couchloomcast.core.OutgoingCommand
import io.github.plasmabigscreensuite.couchloomcast.core.Status
import io.github.plasmabigscreensuite.couchloomcast.ui.screens.QuickShareModel
import io.github.plasmabigscreensuite.couchloomcast.ui.screens.QuickShareModel.State
import io.github.plasmabigscreensuite.couchloomcast.ui.screens.quickShareModel
import org.junit.Assert.assertEquals
import org.junit.Test

/** The words on the quick-share sheet for each step. */
class QuickShareModelTest {
    private val url = "https://www.netflix.com/title/80000001"
    private val media = Media("movie", title = "Alpine Light", subtitle = "2025 · Documentary", source = "Stremio TV · matched from a Netflix link", artwork = "/art/a")
    private val sent = QuickShareUi(Phase.SENT, url, "tv-1", "Living Room TV", commandId = "c-1", action = "play_now", media = media, playerName = "Stremio TV")
    private fun cmd(status: String) = OutgoingCommand(CommandBody("c-1", "tv-1", "pv", action = "play_now"), "Living Room TV", "Alpine Light",
        phase = OutgoingCommand.Phase.CONFIRMED, result = CommandResult("c-1", status))

    private fun model(q: QuickShareUi, c: OutgoingCommand? = null) = quickShareModel(q, c)

    @Test fun workingSteps() {
        assertEquals(QuickShareModel(State.WORKING, "Living Room TV", "Connecting to Living Room TV…", url),
            model(QuickShareUi(Phase.CONNECTING, url, "tv-1", "Living Room TV")))
        assertEquals(QuickShareModel(State.WORKING, "Living Room TV", "Checking where this opens…", url),
            model(QuickShareUi(Phase.CHECKING, url, "tv-1", "Living Room TV")))
        assertEquals(QuickShareModel(State.WORKING, "Living Room TV", "Sending to Living Room TV…", "Opening Alpine Light (2025) in Stremio TV", media.source, "/art/a"),
            model(sent.copy(phase = Phase.SENDING)))
        assertEquals("Undoing…", model(sent.copy(phase = Phase.UNDOING)).heading)
        assertEquals(QuickShareModel(State.WORKING, "your TV", "Opening Couchloom Cast…", url), model(QuickShareUi(Phase.REVIEW, url)))
    }

    @Test fun sentFollowsTheTv() {
        assertEquals(QuickShareModel(State.SENT, "Living Room TV", "Sent to Living Room TV", "Opening Alpine Light (2025) in Stremio TV", media.source, "/art/a"),
            model(sent))
        assertEquals("Playing Alpine Light (2025) in Stremio TV", model(sent, cmd(Status.PLAYING)).line)
        assertEquals("Living Room TV is asking whether to play Alpine Light (2025)", model(sent.copy(action = "ask"), cmd(Status.AWAITING)).line)
    }

    @Test fun undoAndFailures() {
        assertEquals(QuickShareModel(State.UNDONE, "Living Room TV", "Canceled on Living Room TV", "Alpine Light (2025)", "Nothing plays from this share.", "/art/a"),
            model(sent.copy(phase = Phase.UNDONE)))
        assertEquals("Stopped on Living Room TV", model(sent.copy(phase = Phase.STOPPED)).heading)
        assertEquals("It’s already open on Living Room TV. Use the remote to go back.", model(sent.copy(phase = Phase.CANT_UNDO)).source)
        assertEquals("Couldn’t reach Living Room TV.", model(sent.copy(phase = Phase.CANT_UNDO, message = "Couldn’t reach Living Room TV.")).source)
        assertEquals(QuickShareModel(State.FAILED, "Living Room TV", "Not played on Living Room TV", "Alpine Light (2025)", "The TV refused it.", "/art/a"),
            model(sent.copy(phase = Phase.FAILED)))
        assertEquals("Signed out", model(sent.copy(phase = Phase.FAILED, message = "Signed out")).source)
        assertEquals(QuickShareModel(State.REFUSED, "your TV", "Nothing to send", "There’s no web link in what you shared."),
            model(QuickShareUi(Phase.REFUSED, message = "There’s no web link in what you shared.")))
    }
}
