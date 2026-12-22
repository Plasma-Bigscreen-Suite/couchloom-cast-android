package io.github.plasmabigscreensuite.couchloomcast.app

import io.github.plasmabigscreensuite.couchloomcast.core.CommandBody
import io.github.plasmabigscreensuite.couchloomcast.core.OutgoingCommand
import io.github.plasmabigscreensuite.couchloomcast.core.SharedItem
import io.github.plasmabigscreensuite.couchloomcast.store.PairedTv
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UiStateTest {
    private fun tv(id: String) = PairedTv(id, "TV $id", "h", 1, "p", "d", "s")
    private fun cmd(id: String, phase: OutgoingCommand.Phase) = OutgoingCommand(CommandBody(id, "tv", "pv", action = "play_now"), "TV", "T", phase = phase)

    @Test fun activeTvFollowsTheId() {
        val ui = AppUi(tvs = listOf(tv("a"), tv("b")), activeTvId = "b")
        assertEquals("TV b", ui.activeTv!!.name)
        assertNull(ui.copy(activeTvId = "x").activeTv)
    }

    @Test fun uncertainIsTheLastUnconfirmedCommand() {
        val ui = AppUi(commands = listOf(cmd("1", OutgoingCommand.Phase.UNCERTAIN), cmd("2", OutgoingCommand.Phase.NOT_RECEIVED), cmd("3", OutgoingCommand.Phase.CONFIRMED)))
        assertEquals("2", ui.uncertain!!.commandId)
        assertNull(AppUi().uncertain)
    }

    @Test fun transferPercentIsBounded() {
        val t = TransferUi("tv", SharedItem("content://x", "video/mp4", null, null), "x.mp4", 200)
        assertEquals(0, t.percent)
        assertEquals(50, t.copy(sent = 100).percent)
        assertEquals(100, t.copy(sent = 900).percent)
        assertEquals(0, t.copy(size = 0, sent = 5).percent)
    }

    @Test fun previewDefaults() {
        val p = PreviewUi("tv", "TV", commandId = "c")
        assertEquals(true, p.loading)
        assertEquals(true, p.startTimeOn)
        assertEquals(MirrorUi.Phase.IDLE, MirrorUi().phase)
        assertEquals(false, HistoryUi().loaded)
        assertEquals(Connection.Offline("x"), Connection.Offline("x"))
    }
}
