package io.github.plasmabigscreensuite.couchloomcast.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ShareIntakeTest {
    private fun send(text: String? = null, type: String? = "text/plain", items: List<SharedItem> = emptyList(), action: String = ShareIntake.ACTION_SEND) =
        ShareIntake.evaluate(ShareInput(action, type, text, null, items))

    private fun rejected(o: ShareOutcome) = (o as ShareOutcome.Rejected).reason

    @Test fun textWithLink() {
        val o = send("Alpine Light https://youtu.be/ALPINELIGHT?t=734") as ShareOutcome.Accepted
        val links = o.share as PendingShare.Links
        assertEquals(734.0, links.chosen.startTime!!, 0.0)
    }

    @Test fun subjectIsAlsoSearched() {
        val o = ShareIntake.evaluate(ShareInput(ShareIntake.ACTION_SEND, "text/plain", "Look", "https://a.example/v", emptyList()))
        assertTrue(o is ShareOutcome.Accepted)
    }

    @Test fun textWithoutLink() = assertEquals(ShareOutcome.Reason.NO_LINK, rejected(send("just words")))
    @Test fun emptyShare() = assertEquals(ShareOutcome.Reason.EMPTY, rejected(send(null)))
    @Test fun wrongAction() = assertEquals(ShareOutcome.Reason.EMPTY, rejected(send("https://a.example", action = "android.intent.action.VIEW")))

    @Test fun imageStream() {
        val o = send(type = "image/jpeg", items = listOf(SharedItem("content://media/external/images/1", null, null, 1234))) as ShareOutcome.Accepted
        assertEquals("image/jpeg", (o.share as PendingShare.Files).items[0].mimeType) // falls back to the intent type
    }

    @Test fun multipleMixedMedia() {
        val items = listOf(SharedItem("content://a/1", "image/png", null, null), SharedItem("content://a/2", "video/mp4", null, null),
            SharedItem("content://a/3", "audio/mpeg", null, null))
        assertTrue(send(type = "*/*", items = items, action = ShareIntake.ACTION_SEND_MULTIPLE) is ShareOutcome.Accepted)
    }

    @Test fun fileUriRejected() =
        assertEquals(ShareOutcome.Reason.NOT_CONTENT_URI, rejected(send(type = "video/mp4", items = listOf(SharedItem("file:///sdcard/x.mp4", null, null, null)))))

    @Test fun documentTypeRejected() =
        assertEquals(ShareOutcome.Reason.UNSUPPORTED_TYPE, rejected(send(type = "application/pdf", items = listOf(SharedItem("content://d/1", null, null, null)))))

    @Test fun tooMany() {
        val items = (0..ShareIntake.MAX_ITEMS).map { SharedItem("content://a/$it", "image/png", null, null) }
        assertEquals(ShareOutcome.Reason.TOO_MANY, rejected(send(type = "image/*", items = items, action = ShareIntake.ACTION_SEND_MULTIPLE)))
    }

    @Test fun tooLarge() =
        assertEquals(ShareOutcome.Reason.TOO_LARGE, rejected(send(type = "video/mp4", items = listOf(SharedItem("content://a/1", null, null, ShareIntake.MAX_FILE_BYTES + 1)))))

    @Test fun severalLinksLetThePersonChoose() {
        val s = (send("one https://a.example/1 two https://b.example/2") as ShareOutcome.Accepted).share as PendingShare.Links
        assertEquals(2, s.links.size)
        assertEquals("https://b.example/2", s.copy(selected = 1).chosen.url)
    }
}
