package io.github.plasmabigscreensuite.couchloomcast.platform

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutManager
import android.net.Uri
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.test.core.app.ApplicationProvider
import io.github.plasmabigscreensuite.couchloomcast.MainActivity
import io.github.plasmabigscreensuite.couchloomcast.TypedProvider
import io.github.plasmabigscreensuite.couchloomcast.core.SharedItem
import io.github.plasmabigscreensuite.couchloomcast.store.PairedTv
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Share intents into [io.github.plasmabigscreensuite.couchloomcast.core.ShareInput], and the launcher shortcuts. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class PlatformTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val shortcuts get() = context.getSystemService(ShortcutManager::class.java)

    @Before fun provider() { Robolectric.setupContentProvider(TypedProvider::class.java, TypedProvider.AUTHORITY) }

    private fun uri(name: String) = Uri.parse("content://${TypedProvider.AUTHORITY}/$name")

    // ---- ShareIntents ---------------------------------------------------------------------------

    @Test fun onlySendActionsAreRead() {
        assertNull(ShareIntents.read(Intent()))
        assertNull(ShareIntents.read(Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com"))))
    }

    @Test fun sendReadsTheStreamTextAndSubject() {
        val i = Intent(Intent.ACTION_SEND).setType("video/*")
            .putExtra(Intent.EXTRA_STREAM, uri("clip.mp4"))
            .putExtra(Intent.EXTRA_TEXT, "Watch this")
            .putExtra(Intent.EXTRA_SUBJECT, "Holiday")
        val input = ShareIntents.read(i)!!
        assertEquals(Intent.ACTION_SEND, input.action)
        assertEquals("video/*", input.mimeType)
        assertEquals("Watch this", input.text)
        assertEquals("Holiday", input.subject)
        assertEquals(listOf(SharedItem(uri("clip.mp4").toString(), null, null, null)), input.items)
    }

    @Test fun sendMultipleMergesExtrasWithClipDataOnce() {
        val a = uri("a.jpg"); val b = uri("b.mp4")
        val i = Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, arrayListOf(a, b))
        i.clipData = ClipData.newRawUri("", a).apply { addItem(ClipData.Item(uri("c.mp3"))) }
        val input = ShareIntents.read(i)!!
        assertEquals(listOf(a, b, uri("c.mp3")).map { it.toString() }, input.items.map { it.uri })
        assertNull(input.text)
    }

    @Test fun textFallsBackToTheFirstClipItem() {
        val i = Intent(Intent.ACTION_SEND).setType("text/plain")
        i.clipData = ClipData.newPlainText("", "https://example.com/watch")
        val input = ShareIntents.read(i)!!
        assertEquals("https://example.com/watch", input.text)
        assertTrue(input.items.isEmpty())
    }

    @Test fun everyTextOfTheClipIsReadOnce() {
        val i = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "Alpine Light")
        i.clipData = ClipData.newPlainText("", "Alpine Light").apply { addItem(ClipData.Item("https://example.com/watch")) }
        assertEquals("Alpine Light\nhttps://example.com/watch", ShareIntents.read(i)!!.text)
        // Some apps hand over a list.
        val list = Intent(Intent.ACTION_SEND_MULTIPLE).setType("text/plain").putCharSequenceArrayListExtra(Intent.EXTRA_TEXT, arrayListOf("one", "two"))
        assertEquals("one\ntwo", ShareIntents.read(list)!!.text)
    }

    @Test fun styledTextIsReadToo() {
        val i = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, android.text.SpannableString("https://example.com/s"))
        assertEquals("https://example.com/s", ShareIntents.read(i)!!.subject)
    }

    @Test fun webAddressesAmongTheStreamsAreLinks() {
        val i = Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM, uri("logo.png"))
        i.clipData = ClipData.newRawUri("", Uri.parse("https://example.com/watch"))
        val input = ShareIntents.read(i)!!
        assertEquals("https://example.com/watch", input.text)
        assertEquals(listOf(uri("logo.png").toString()), input.items.map { it.uri })
    }

    @Test fun htmlComesFromTheExtraOrTheClip() {
        val clip = ClipData.newHtmlText("", "Alpine Light", "<a href=\"https://example.com/c\">x</a>")
        val i = Intent(Intent.ACTION_SEND).setType("text/html").apply { clipData = clip }
        assertEquals("<a href=\"https://example.com/c\">x</a>", ShareIntents.read(i)!!.html)
        assertEquals("<b>e</b>", ShareIntents.read(i.putExtra(Intent.EXTRA_HTML_TEXT, "<b>e</b>"))!!.html)
    }

    @Test fun aTextSharesClipPictureIsItsPreview() {
        val i = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "https://example.com/a")
        i.clipData = ClipData.newRawUri("", uri("thumb.png"))
        val input = ShareIntents.read(i, "org.example.news")!!
        assertTrue(input.items.isEmpty())
        assertEquals(listOf(uri("thumb.png").toString()), input.previews.map { it.uri })
        assertEquals("org.example.news", input.source)
    }

    @Test fun forwardingKeepsTheReadGrant() {
        val i = ShareIntents.forward(listOf("a.jpg", "b.mp4").map { SharedItem(uri(it).toString(), null, null, null) })
        assertTrue(i.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        assertEquals("only to read", 0, i.flags and Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        assertEquals(listOf(uri("a.jpg"), uri("b.mp4")), (0 until i.clipData!!.itemCount).map { i.clipData!!.getItemAt(it).uri })
    }

    @Test fun sendWithoutExtrasIsEmpty() {
        val input = ShareIntents.read(Intent(Intent.ACTION_SEND))!!
        assertNull(input.text); assertNull(input.subject); assertTrue(input.items.isEmpty())
    }

    @Test fun withDetailsAsksTheProviderOnlyForWhatIsMissing() {
        val input = ShareIntents.read(Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM,
            arrayListOf(uri("clip.mp4"), uri("boom"), uri("note.txt"), uri("gone.mp4"), uri("empty.mp4"), uri("unsized.mp3"), uri("huge.mp4"))))!!
        val known = SharedItem(uri("x.jpg").toString(), "image/png", "Holiday.png", 7)
        val partly = SharedItem(uri("y.jpg").toString(), null, "Mine.jpg", null)
        val typed = ShareIntents.withDetails(context, input.copy(items = input.items + known + partly))
        // A failing provider leaves the details unknown instead of failing the share.
        assertEquals(listOf("video/mp4", null, "text/plain", "video/mp4", "video/mp4", "audio/mpeg", "video/mp4", "image/png", "image/jpeg"), typed.items.map { it.mimeType })
        assertEquals(listOf("clip.mp4", null, "note.txt", null, null, "unsized.mp3", "huge.mp4", "Holiday.png", "Mine.jpg"), typed.items.map { it.displayName })
        assertEquals(listOf(1000L, null, 1000L, null, null, null, 9L shl 30, 7L, 1000L), typed.items.map { it.size })
    }

    // ---- Shortcuts ------------------------------------------------------------------------------

    private fun tv(id: String, name: String = "Living Room TV", preferred: Boolean = true, revoked: Boolean = false, changed: Boolean = false) =
        PairedTv(id, name, "192.0.2.10", 8771, "pin", "d-1", "sealed", preferred = preferred, revoked = revoked, identityChanged = changed)

    @Test fun pinningFollowsTheLauncher() {
        shadowOf(shortcuts).setIsRequestPinShortcutSupported(false)
        assertFalse(Shortcuts.canPin(context))
        shadowOf(shortcuts).setIsRequestPinShortcutSupported(true)
        assertTrue(Shortcuts.canPin(context))
    }

    @Test fun pinnedShortcutsOpenTheirScreens() {
        shadowOf(shortcuts).setIsRequestPinShortcutSupported(true)
        assertTrue(Shortcuts.pinRemote(context))
        assertTrue(Shortcuts.pinLink(context))
        assertTrue(Shortcuts.pinRoom(context, tv("tv-1", name = "A very long television name indeed")))
        val pinned = shortcuts.pinnedShortcuts.associateBy { it.id }
        assertEquals(setOf("pin-remote", "pin-link", "room-tv-1"), pinned.keys)
        assertEquals("Remote", pinned.getValue("pin-remote").shortLabel.toString())
        assertEquals(MainActivity.ACTION_OPEN_REMOTE, pinned.getValue("pin-remote").intent!!.action)
        assertEquals("Send a link to your TV", pinned.getValue("pin-link").longLabel.toString())
        assertEquals(MainActivity.ACTION_SEND_LINK, pinned.getValue("pin-link").intent!!.action)
        val room = pinned.getValue("room-tv-1")
        assertEquals("A very long television n", room.shortLabel.toString())
        assertEquals("Cast to A very long television name indeed", room.longLabel.toString())
        assertEquals(MainActivity.ACTION_OPEN_ROOM, room.intent!!.action)
        assertEquals("tv-1", room.intent!!.getStringExtra(MainActivity.EXTRA_TV_ID))
        assertEquals(setOf(Shortcuts.SHARE_CATEGORY), room.categories)
    }

    @Test fun everyUsableTvBecomesASharingTargetPreferredFirst() {
        Shortcuts.publishShareTargets(context, listOf(tv("tv-1", preferred = false), tv("tv-2", "Kitchen"), tv("tv-3", revoked = true), tv("tv-4", changed = true)))
        assertEquals(listOf("room-tv-2", "room-tv-1"), shortcuts.dynamicShortcuts.sortedBy { it.rank }.map { it.id })
        val kitchen = shortcuts.dynamicShortcuts.first { it.id == "room-tv-2" }
        assertEquals(setOf(Shortcuts.SHARE_CATEGORY), kitchen.categories)
        assertEquals("Cast to Kitchen", kitchen.longLabel.toString())

        // A renamed TV is republished; a removed one goes.
        Shortcuts.publishShareTargets(context, listOf(tv("tv-2", "Kitchen TV")))
        assertEquals(listOf("room-tv-2"), shortcuts.dynamicShortcuts.map { it.id })
        assertEquals("Cast to Kitchen TV", shortcuts.dynamicShortcuts.single().longLabel.toString())

        Shortcuts.publishShareTargets(context, listOf(tv("tv-2", "Kitchen", revoked = true)))
        assertTrue(shortcuts.dynamicShortcuts.isEmpty())
        Shortcuts.publishShareTargets(context, emptyList())
        assertTrue(shortcuts.dynamicShortcuts.isEmpty())
    }

    @Test fun noMoreTargetsThanTheLauncherShows() {
        val max = ShortcutManagerCompat.getMaxShortcutCountPerActivity(context).coerceAtLeast(1)
        Shortcuts.publishShareTargets(context, (1..max + 2).map { tv("tv-$it", preferred = it == max + 2) })
        assertEquals(max, shortcuts.dynamicShortcuts.size)
        assertTrue(shortcuts.dynamicShortcuts.any { it.id == "room-tv-${max + 2}" })
    }

    @Test fun directShareTargetsNameTheirTv() {
        assertEquals("tv-1", Shortcuts.tvIdOf("room-tv-1"))
        assertNull(Shortcuts.tvIdOf("pin-remote"))
        assertNull(Shortcuts.tvIdOf(null))
    }

    @Test fun theTitleExtraIsRead() {
        val input = ShareIntents.read(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TITLE, "https://example.com/a"))!!
        assertEquals("https://example.com/a", input.title)
        assertNull(ShareIntents.read(Intent(Intent.ACTION_SEND))!!.title)
    }
}
