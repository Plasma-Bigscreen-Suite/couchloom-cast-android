package io.github.plasmabigscreensuite.couchloomcast.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The one classification of shares: the link, the files, or a question to the person. */
class ShareIntakeTest {
    private val imdb = "https://www.imdb.com/title/tt0111161/"
    private val imdbText = "Check out this title! https://www.imdb.com/title/tt0111161/?ref_=ext_shr_lnk"

    private fun item(name: String, type: String? = "image/jpeg", size: Long? = 90_000, authority: String = "com.imdb.mobile.fileprovider") =
        SharedItem("content://$authority/$name", type, name, size)

    private fun share(text: String? = null, items: List<SharedItem> = emptyList(), type: String? = "text/plain", action: String = ShareIntake.ACTION_SEND,
                      subject: String? = null, title: String? = null, html: String? = null, previews: List<SharedItem> = emptyList(), source: String? = null) =
        ShareIntake.evaluate(ShareInput(action, type, text, subject, items, title, html, previews, source))

    private fun rejected(o: ShareOutcome) = (o as ShareOutcome.Rejected).reason
    private fun links(o: ShareOutcome) = ((o as ShareOutcome.Accepted).share as PendingShare.Links).links.map { it.url }
    private fun files(o: ShareOutcome) = ((o as ShareOutcome.Accepted).share as PendingShare.Files).items

    // ---- links without files ---------------------------------------------------------------------------

    @Test fun textWithLink() {
        val o = share("Alpine Light https://youtu.be/ALPINELIGHT?t=734") as ShareOutcome.Accepted
        assertEquals(734.0, (o.share as PendingShare.Links).chosen.startTime!!, 0.0)
    }

    @Test fun theLinkIsFoundInAnyField() {
        assertEquals(listOf(imdb), links(share(imdbText)))
        assertEquals(listOf(imdb), links(share("The Shawshank Redemption", subject = imdb)))
        assertEquals(listOf(imdb), links(share(null, title = imdb)))
        assertEquals(listOf(imdb), links(share("Look", html = "<p>See <a href=\"$imdb\">this title</a></p>")))
    }

    @Test fun textWithoutLink() = assertEquals(ShareOutcome.Reason.NO_LINK, rejected(share("just words")))
    @Test fun htmlWithoutLink() = assertEquals(ShareOutcome.Reason.NO_LINK, rejected(share(html = "<b>just words</b>")))
    @Test fun emptyShare() = assertEquals(ShareOutcome.Reason.EMPTY, rejected(share()))
    @Test fun wrongAction() = assertEquals(ShareOutcome.Reason.EMPTY, rejected(share("https://a.example", action = "android.intent.action.VIEW")))

    @Test fun theSameThingInSeveralFieldsIsOneLink() {
        assertEquals(listOf(imdb), links(share(imdbText, subject = "https://m.imdb.com/title/tt0111161", title = "http://imdb.com/title/tt0111161/?utm_source=x")))
        assertEquals(listOf("https://open.spotify.com/track/4uLU6hMCjMI75M1A2tKUQC"),
            links(share("https://open.spotify.com/intl-de/track/4uLU6hMCjMI75M1A2tKUQC?si=1".replace("intl-de/", ""), subject = "spotify:track:4uLU6hMCjMI75M1A2tKUQC")))
        // The address with the start time is the one kept.
        assertEquals(listOf("https://youtu.be/ALPINELIGHT?t=734"),
            links(share("https://www.youtube.com/watch?v=ALPINELIGHT", title = "https://youtu.be/ALPINELIGHT?t=734")))
    }

    @Test fun severalLinksLetThePersonChoose() {
        val s = (share("one https://a.example/1 two https://b.example/2") as ShareOutcome.Accepted).share as PendingShare.Links
        assertEquals(2, s.links.size)
        assertEquals("https://b.example/2", s.copy(selected = 1).chosen.url)
    }

    // ---- a media link with its artwork ------------------------------------------------------------------

    @Test fun aMediaLinkWinsOverItsArtwork() {
        val logo = item("imdb_logo.png", "image/png", 12_000)
        for (type in listOf("text/plain", "image/png", "image/jpeg", "image/*", null)) assertEquals("$type", listOf(imdb), links(share(imdbText, listOf(logo), type)))
        assertEquals(listOf(imdb), links(share(imdbText, listOf(item("poster.jpg", size = 640_000)), "image/jpeg")))
        // Android names the wrong action for a single item sometimes.
        assertEquals(listOf(imdb), links(share(imdbText, listOf(logo), "image/png", ShareIntake.ACTION_SEND_MULTIPLE)))
    }

    @Test fun everyServiceMayDecorateItsLink() {
        val cover = item("cover.jpg", authority = "com.spotify.music.share")
        for (text in listOf("https://open.spotify.com/track/4uLU6hMCjMI75M1A2tKUQC?si=1", "https://spotify.link/AbCdEf12345", "spotify:track:4uLU6hMCjMI75M1A2tKUQC",
            "https://music.youtube.com/watch?v=ALPINELIGHT&si=abc", "https://youtu.be/ALPINELIGHT?si=Qw3rTy", "https://www.netflix.com/title/80000001")) {
            assertEquals(text, 1, links(share(text, listOf(cover), "image/jpeg")).size)
        }
    }

    @Test fun artworkThatCantBeReadIsNoObstacle() {
        // The provider answers nothing: the grant is missing or already revoked.
        assertEquals(listOf(imdb), links(share(imdbText, listOf(SharedItem("content://com.imdb.mobile/x", null, null, null)), "image/png")))
        assertEquals(listOf(imdb), links(share(imdbText, listOf(SharedItem("content://com.imdb.mobile/x", null, null, null)), "text/plain")))
        assertEquals(listOf(imdb), links(share(imdbText, listOf(SharedItem("file:///data/logo.png", null, null, null)), "image/png")))
        // Nor is anything else that can't be sent.
        assertEquals(listOf("https://a.example/1"), links(share("https://a.example/1", listOf(item("paper.pdf", "application/pdf")), "application/pdf")))
    }

    @Test fun aPreviewPictureOfATextShareIsNeverContent() {
        val thumb = listOf(item("thumb.png", "image/png"))
        assertEquals(listOf("https://cast.home.example/a"), links(share("https://cast.home.example/a", previews = thumb)))
        assertEquals(ShareOutcome.Reason.NO_LINK, rejected(share(previews = thumb)))
    }

    // ---- real files ----------------------------------------------------------------------------------------

    @Test fun imageStream() {
        val o = share(type = "image/jpeg", items = listOf(SharedItem("content://media/external/images/1", null, null, 1234)))
        assertEquals("image/jpeg", files(o)[0].mimeType) // falls back to the intent type
        assertEquals("media", files(o)[0].authority)
    }

    @Test fun filesStayFiles() {
        val video = item("clip.mp4", "video/mp4", 90_000_000, "org.example.gallery")
        val song = item("song.mp3", "audio/mpeg", 4_000_000, "org.example.gallery")
        val photo = item("beach.jpg", authority = "org.example.gallery")
        assertEquals(listOf(video), files(share(items = listOf(video), type = "video/mp4")))
        assertEquals(listOf(song), files(share("My song", listOf(song), "audio/mpeg")))
        assertEquals(listOf(photo, video, song), files(share(items = listOf(photo, video, song), type = "*/*", action = ShareIntake.ACTION_SEND_MULTIPLE)))
        // A caption with any address doesn't turn files into a link.
        assertEquals(listOf(photo), files(share("From our trip, more on https://blog.example/trip", listOf(photo), "image/jpeg")))
        assertEquals(listOf(video), files(share("https://blog.example/trip", listOf(video), "video/mp4")))
        assertEquals(listOf(photo, photo), files(share("https://www.youtube.com/@alpine", listOf(photo, photo), "image/*", ShareIntake.ACTION_SEND_MULTIPLE)))
    }

    @Test fun whatIsNotAFileToSendIsRefused() {
        assertEquals(ShareOutcome.Reason.NOT_CONTENT_URI, rejected(share(type = "video/mp4", items = listOf(SharedItem("file:///sdcard/x.mp4", null, null, null)))))
        assertEquals(ShareOutcome.Reason.UNSUPPORTED_TYPE, rejected(share(type = "application/pdf", items = listOf(SharedItem("content://d/1", null, null, null)))))
        assertEquals(ShareOutcome.Reason.TOO_LARGE, rejected(share(type = "video/mp4", items = listOf(SharedItem("content://a/1", null, null, ShareIntake.MAX_FILE_BYTES + 1)))))
        val many = (0..ShareIntake.MAX_ITEMS).map { SharedItem("content://a/$it", "image/png", null, null) }
        assertEquals(ShareOutcome.Reason.TOO_MANY, rejected(share(type = "image/*", items = many, action = ShareIntake.ACTION_SEND_MULTIPLE)))
    }

    // ---- unclear: the person decides ------------------------------------------------------------------------

    private fun asked(o: ShareOutcome, count: Int = 1) {
        assertTrue("$o", o is ShareOutcome.Choose)
        assertEquals(count, (o as ShareOutcome.Choose).files.items.size)
        assertEquals(1, o.links.links.size)
    }

    @Test fun aMediaLinkWithAPersonsOwnFilesIsAQuestion() {
        asked(share(imdbText, listOf(item("1000001234", authority = "media")), "image/jpeg"))
        asked(share(imdbText, listOf(item("x", authority = "com.google.android.apps.photos.contentprovider")), "image/jpeg"))
        asked(share(imdbText, listOf(item("PXL_20261223_101500.jpg", authority = "org.example.chat")), "image/jpeg"))
        asked(share(imdbText, listOf(item("scan.jpg", size = ShareIntake.MAX_ARTWORK_BYTES + 1)), "image/jpeg"))
        asked(share(imdbText, listOf(item("a.jpg"), item("b.jpg")), "image/*", ShareIntake.ACTION_SEND_MULTIPLE), count = 2)
        asked(share(imdbText, listOf(item("clip.mp4", "video/mp4")), "video/mp4"))
    }

    @Test fun anAmbiguousCaptionIsAQuestion() {
        // The app calls it text, with a page and a picture.
        asked(share("https://cast.home.example/articles/alpine-light", listOf(item("hero.jpg")), "text/plain"))
        // A media service's link that names nothing to play: a channel, a person, one picture of a gallery.
        asked(share("https://www.youtube.com/@alpine", listOf(item("me.jpg")), "image/jpeg"))
        asked(share("https://www.imdb.com/title/tt0111161/mediaviewer/rm10105600/", listOf(item("still.jpg")), "image/jpeg"))
    }

    // ---- only a picture ----------------------------------------------------------------------------------------

    @Test fun aMediaAppsPictureWithoutALinkIsNotSentByItself() {
        val logo = item("imdb_logo.png", "image/png")
        assertEquals(ShareOutcome.PictureOnly(MediaApp.IMDB, PendingShare.Files(listOf(logo))), share(items = listOf(logo), type = "image/png"))
        // Android's word on the sharing app does as well as the provider's name.
        val plain = item("a.png", "image/png", authority = "org.example.files")
        assertEquals(MediaApp.SPOTIFY, (share("June Vale", listOf(plain), "image/png", source = "com.spotify.music") as ShareOutcome.PictureOnly).app)
        assertEquals(listOf(plain), files(share(items = listOf(plain), type = "image/png", source = "org.example.files")))
        // Its other files, and what can't be sent, are nothing special.
        val clip = item("clip.mp4", "video/mp4")
        assertEquals(listOf(clip), files(share(items = listOf(clip), type = "video/mp4")))
        assertEquals(ShareOutcome.Reason.UNSUPPORTED_TYPE, rejected(share(items = listOf(item("x.pdf", "application/pdf")), type = "application/pdf")))
    }

    @Test fun appsAreKnownByPackageAndAuthority() {
        assertEquals(MediaApp.YOUTUBE_MUSIC, MediaApp.of("com.google.android.apps.youtube.music"))
        assertEquals(MediaApp.YOUTUBE, MediaApp.of("com.google.android.youtube.fileprovider"))
        assertEquals(null, MediaApp.of("com.google.android.youtubelookalike"))
        assertEquals(null, MediaApp.of(null))
    }
}
