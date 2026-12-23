package io.github.plasmabigscreensuite.couchloomcast.ui

import io.github.plasmabigscreensuite.couchloomcast.app.QuickShareUi
import io.github.plasmabigscreensuite.couchloomcast.app.QuickShareUi.Phase
import io.github.plasmabigscreensuite.couchloomcast.core.CommandBody
import io.github.plasmabigscreensuite.couchloomcast.core.CommandResult
import io.github.plasmabigscreensuite.couchloomcast.core.Detail
import io.github.plasmabigscreensuite.couchloomcast.core.LinkValidator
import io.github.plasmabigscreensuite.couchloomcast.core.Media
import io.github.plasmabigscreensuite.couchloomcast.core.MediaApp
import io.github.plasmabigscreensuite.couchloomcast.core.OutgoingCommand
import io.github.plasmabigscreensuite.couchloomcast.core.Partial
import io.github.plasmabigscreensuite.couchloomcast.core.PendingShare
import io.github.plasmabigscreensuite.couchloomcast.core.SharedItem
import io.github.plasmabigscreensuite.couchloomcast.core.Status
import io.github.plasmabigscreensuite.couchloomcast.ui.screens.QuickShareModel
import io.github.plasmabigscreensuite.couchloomcast.ui.screens.QuickShareModel.State
import io.github.plasmabigscreensuite.couchloomcast.ui.screens.quickShareModel
import org.junit.Assert.assertEquals
import org.junit.Test

/** The words and the kind of buttons on the quick-share sheet for each step. */
class QuickShareModelTest {
    private val url = "https://www.netflix.com/title/80000001"
    private val link = PendingShare.Links(listOf(LinkValidator.validate(url)!!))
    private val source = "Stremio TV · matched from a Netflix link"
    private val media = Media("movie", title = "Alpine Light", subtitle = "2025 · Documentary", source = source, artwork = "/art/a")
    private val started = QuickShareUi(Phase.CONNECTING, link, tvId = "tv-1", tvName = "Living Room TV")
    private val sent = started.copy(phase = Phase.SENT, commandId = "c-1", media = media)

    private fun cmd(status: String, detail: Detail? = null) = OutgoingCommand(CommandBody("c-1", "tv-1", "pv", action = "play_now", player = "stremio"), "Living Room TV",
        "Alpine Light", phase = OutgoingCommand.Phase.CONFIRMED, result = CommandResult("c-1", status, detail = detail), players = mapOf("stremio" to "Stremio TV"))

    private fun check(state: State, heading: String, note: String?, q: QuickShareUi, c: OutgoingCommand? = null) {
        val m = quickShareModel(q, c)
        assertEquals(Triple(state, heading, note), Triple(m.state, m.heading, m.note))
    }

    @Test fun beforeSendingItCanBeCanceled() {
        assertEquals(QuickShareModel(State.WORKING, "Living Room TV", "Connecting to Living Room TV…", line = url), quickShareModel(started, null))
        check(State.WORKING, "Checking where this opens…", null, started.copy(phase = Phase.CHECKING))
        check(State.WORKING, "Opening Couchloom Cast…", null, QuickShareUi(Phase.REVIEW, link))
        check(State.CHECKING, "Sending to Living Room TV…", null, sent.copy(phase = Phase.SENDING))
    }

    @Test fun theSheetFollowsTheTv() {
        assertEquals(QuickShareModel(State.PENDING, "Living Room TV", "Opening in Stremio TV…", "On Living Room TV", "Alpine Light (2025)", source, "/art/a"),
            quickShareModel(sent, cmd(Status.OPENING)))
        check(State.PENDING, "Waiting for approval on the TV.", "On Living Room TV", sent, cmd(Status.AWAITING))
        check(State.SENT, "Opened in Stremio TV.", "On Living Room TV", sent, cmd(Status.READY))
        check(State.SENT, "Playing in Stremio TV.", "On Living Room TV", sent, cmd(Status.PLAYING))
        check(State.SENT, "Added to the queue on Living Room TV.", null, sent, cmd(Status.QUEUED))
        check(State.CHECKING, "Checking with Living Room TV…", "It may already be there, so it isn’t sent again.", sent,
            cmd(Status.OPENING).copy(phase = OutgoingCommand.Phase.UNCERTAIN, result = null))
        check(State.FAILED, "Couldn’t open on Living Room TV", "Not installed", sent, cmd(Status.FAILED, Detail("player_missing", "Not installed")))
        check(State.FAILED, "Declined on Living Room TV.", null, sent, cmd(Status.DECLINED))
        check(State.FAILED, "Nobody answered on Living Room TV in time.", null, sent, cmd(Status.EXPIRED))
        check(State.UNDONE, "Canceled on Living Room TV.", null, sent, cmd(Status.CANCELED))
        check(State.UNDONE, "Finished on Living Room TV.", null, sent, cmd(Status.ENDED))
        check(State.RETRY, "Living Room TV doesn’t have this cast", "It probably never arrived. You can send it again: the TV won’t open it twice.", sent,
            cmd(Status.OPENING).copy(phase = OutgoingCommand.Phase.NOT_RECEIVED))
        check(State.UNCONFIRMED, "Living Room TV hasn’t confirmed this", "Look at the TV before you send it again: it may have opened.", sent,
            cmd(Status.OPENING).copy(unconfirmed = true))
    }

    @Test fun aHalfSuccessOffersTheScreenOnlyWhenTheTvCanRetry() {
        val partial = Partial("ui_not_opened", "Music is playing, but Couchside could not open.", "show")
        check(State.PARTIAL, "Partly opened on Living Room TV", "Music is playing, but Couchside could not open.", sent, cmd(Status.PLAYING, Detail(partial = partial)))
        check(State.PARTIAL, "Partly opened on Living Room TV", "Asking again…", sent.copy(message = "Asking again…"), cmd(Status.PLAYING, Detail(partial = partial)))
        check(State.UNCONFIRMED, "Partly opened on Living Room TV", "Music is playing, but Couchside could not open.", sent,
            cmd(Status.PLAYING, Detail(partial = partial.copy(retry = null))))
    }

    @Test fun whenNothingWasSent() {
        check(State.RETRY, "Living Room TV didn’t answer", "Nothing was sent. Check that the TV is on and on the same network.", started.copy(phase = Phase.OFFLINE))
        check(State.FAILED, "Can’t open this on Living Room TV", "Music Assistant is not connected.",
            started.copy(phase = Phase.BLOCKED, message = "Music Assistant is not connected."))
        assertEquals(QuickShareModel(State.REFUSED, "your TV", "Nothing to send", "Nothing was shared."), quickShareModel(QuickShareUi(Phase.REFUSED, message = "Nothing was shared."), null))
    }

    @Test fun undoSaysWhatHappened() {
        check(State.CHECKING, "Undoing…", null, sent.copy(phase = Phase.UNDOING), cmd(Status.OPENING))
        check(State.UNDONE, "Canceled on Living Room TV", "Nothing plays from this share.", sent.copy(phase = Phase.UNDONE), cmd(Status.AWAITING))
        check(State.UNDONE, "Stopped on Living Room TV", "Playback stopped.", sent.copy(phase = Phase.STOPPED), cmd(Status.PLAYING))
        check(State.CANT_UNDO, "Can’t undo this one", "It’s already open or opening on Living Room TV. Use the remote to go back.", sent.copy(phase = Phase.CANT_UNDO), cmd(Status.OPENING))
        check(State.CANT_UNDO, "Can’t undo this one", "Nothing to undo.", sent.copy(phase = Phase.CANT_UNDO, message = "Nothing to undo."), cmd(Status.DECLINED))
        // It was still opening, and then it failed: that is the news.
        check(State.FAILED, "Couldn’t open on Living Room TV", "Not installed", sent.copy(phase = Phase.CANT_UNDO), cmd(Status.FAILED, Detail("x", "Not installed")))
    }

    @Test fun theChoiceNamesWhatIsThere() {
        fun files(vararg types: String?) = PendingShare.Files(types.map { SharedItem("content://a/$it", it, null, null) })
        fun choose(vararg types: String?) = quickShareModel(QuickShareUi(Phase.CHOOSE, link, files = files(*types)), null)
        assertEquals(QuickShareModel(State.CHOOSE, "your TV", "What do you want to cast?", "This share has a link and a file.", url, filesLabel = "Send the picture"), choose("image/png"))
        assertEquals("This share has a link and files.", choose("image/png", "image/png").note)
        assertEquals("Send 2 pictures", choose("image/png", "image/jpeg").filesLabel)
        assertEquals("Send the video", choose("video/mp4").filesLabel)
        assertEquals("Send 2 videos", choose("video/mp4", "video/mp4").filesLabel)
        assertEquals("Send the file", choose("audio/mpeg").filesLabel)
        assertEquals("Send 2 files", choose("audio/mpeg", null).filesLabel)
        val only = quickShareModel(QuickShareUi(Phase.PICTURE_ONLY, files = files("image/png"), app = MediaApp.IMDB), null)
        assertEquals(QuickShareModel(State.PICTURE_ONLY, "your TV", "Only a picture was shared",
            "IMDb didn’t give a link, so the TV can’t tell what to open. Copy the link in IMDb, then use Link in Couchloom Cast.", filesLabel = "Send the picture"), only)
    }
}
