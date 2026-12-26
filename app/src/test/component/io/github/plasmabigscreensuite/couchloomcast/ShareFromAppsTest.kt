package io.github.plasmabigscreensuite.couchloomcast

import android.content.ClipData
import android.content.ClipDescription
import android.content.Intent
import android.net.Uri
import android.os.Looper
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.lifecycle.Lifecycle
import io.github.plasmabigscreensuite.couchloomcast.core.CommandResult
import io.github.plasmabigscreensuite.couchloomcast.core.Detail
import io.github.plasmabigscreensuite.couchloomcast.core.EventEnvelope
import io.github.plasmabigscreensuite.couchloomcast.core.Fixtures
import io.github.plasmabigscreensuite.couchloomcast.core.Partial
import io.github.plasmabigscreensuite.couchloomcast.core.PendingShare
import io.github.plasmabigscreensuite.couchloomcast.core.Permissions
import io.github.plasmabigscreensuite.couchloomcast.core.ResolveResponse
import io.github.plasmabigscreensuite.couchloomcast.core.Status
import io.github.plasmabigscreensuite.couchloomcast.core.WireJson
import io.github.plasmabigscreensuite.couchloomcast.core.You
import io.github.plasmabigscreensuite.couchloomcast.net.StreamMessage
import io.github.plasmabigscreensuite.couchloomcast.testing.apiError
import io.github.plasmabigscreensuite.couchloomcast.ui.TALL
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import java.io.IOException
import java.time.Duration

/** The sharing app hands over a file without the right to read it, so Android refuses to pass it on. */
class RefusedShareActivity : ShareActivity() {
    override fun startActivity(intent: Intent) = throw SecurityException("no grant for ${intent.clipData}")
}

/**
 * Shares as Android delivers them, with the fields, types and pictures real apps use, from the exported
 * share target to the command the TV gets (a scripted TV). The addresses are the apps' own formats; the
 * intents are built here, not captured on a phone.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = TestApp::class, qualifiers = TALL)
class ShareFromAppsTest {
    @get:Rule val rule = createEmptyComposeRule()

    private val app: TestApp get() = androidx.test.core.app.ApplicationProvider.getApplicationContext()
    private val ui get() = app.controller.ui.value
    private lateinit var ac: ActivityController<out ShareActivity>
    private val activity get() = ac.get()
    private val commands get() = app.api.calls.filter { it.startsWith("command ") }
    private val resolved get() = app.api.calls.filter { it.startsWith("resolve ") }

    private val imdbText = "Check out this title! https://www.imdb.com/title/tt0111161/?ref_=ext_shr_lnk"
    private val imdb = "https://www.imdb.com/title/tt0111161/"

    @Before fun tv() {
        for (a in listOf(TypedProvider.AUTHORITY, "com.imdb.mobile.fileprovider", "com.spotify.music.share", "media"))
            Robolectric.setupContentProvider(TypedProvider::class.java, a)
        app.api.snapshot = app.api.snapshot.copy(you = You(role = "device", permissions = Permissions(interrupt = "play_now")))
        app.api.onResolve = { WireJson.decodeFromJsonElement<ResolveResponse>(Fixtures.response("resolve-matched.json")) }
    }

    @After fun close() {
        if (!::ac.isInitialized) return
        val state = activity.lifecycle.currentState
        if (state.isAtLeast(Lifecycle.State.RESUMED)) ac.pause()
        if (state.isAtLeast(Lifecycle.State.STARTED)) ac.stop()
        if (state != Lifecycle.State.DESTROYED) ac.destroy()
    }

    private fun uri(name: String, authority: String = "com.imdb.mobile.fileprovider") = Uri.parse("content://$authority/$name")

    /** A share as the system resolver passes it on: streams repeated in the ClipData with their read grant. */
    private fun send(type: String, text: String? = null, vararg streams: Uri, from: String? = null) =
        Intent(if (streams.size > 1) Intent.ACTION_SEND_MULTIPLE else Intent.ACTION_SEND).setType(type).apply {
            text?.let { putExtra(Intent.EXTRA_TEXT, it) }
            if (streams.size == 1) putExtra(Intent.EXTRA_STREAM, streams[0])
            if (streams.size > 1) putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(streams.toList()))
            if (streams.isNotEmpty()) {
                clipData = ClipData(ClipDescription(null, arrayOf(type)), ClipData.Item(text, null, streams[0])).apply { streams.drop(1).forEach { addItem(ClipData.Item(it)) } }
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            from?.let { putExtra(Intent.EXTRA_REFERRER, Uri.parse("android-app://$it")) }
        }

    private fun launch(intent: Intent, type: Class<out ShareActivity> = ShareActivity::class.java) {
        ac = Robolectric.buildActivity(type, intent.setClass(app, type)).setup()
        rule.waitForIdle()
    }

    private fun started(): Intent? = shadowOf(activity).nextStartedActivity

    /** One cast of [url] went out, and nothing opened over the sharing app. */
    private fun opened(url: String) {
        assertEquals(1, resolved.size)
        assertTrue(resolved.single(), "\"$url\"" in resolved.single())
        assertEquals(1, commands.size)
        rule.onNodeWithText("Playing in Stremio TV.").assertExists()
        assertNull("the app stays closed", started())
        assertNull("no file is sent", ui.pendingShare)
    }

    private fun sentAsFiles(vararg uris: Uri) {
        val next = started()!!
        assertEquals(MainActivity::class.java.name, next.component!!.className)
        assertEquals(MainActivity.ACTION_OPEN_SHARE, next.action)
        assertTrue(next.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        assertEquals(uris.toList(), (0 until next.clipData!!.itemCount).map { next.clipData!!.getItemAt(it).uri })
        assertEquals(uris.map { it.toString() }, (ui.pendingShare as PendingShare.Files).items.map { it.uri })
        assertTrue(activity.isFinishing)
        assertTrue(resolved.isEmpty() && commands.isEmpty())
    }

    // ---- IMDb ----------------------------------------------------------------------------------------------

    @Test fun imdbLinkInTheText() { app.pair(connect = false); launch(send("text/plain", imdbText)); opened(imdb) }
    @Test fun imdbLinkWithTheLogo() { app.pair(connect = false); launch(send("image/png", imdbText, uri("imdb_logo.png"), from = "com.imdb.mobile")); opened(imdb) }
    @Test fun imdbLinkWithThePoster() { app.pair(connect = false); launch(send("image/jpeg", imdbText, uri("poster.jpg"))); opened(imdb) }
    @Test fun imdbLinkWithAnyPicture() { app.pair(connect = false); launch(send("image/*", imdbText, uri("poster.jpg"))); opened(imdb) }
    @Test fun imdbTextShareWithALogoStream() { app.pair(connect = false); launch(send("text/plain", imdbText, uri("imdb_logo.png"))); opened(imdb) }

    @Test fun imdbLinkOnlyInTheClip() {
        app.pair(connect = false)
        launch(send("image/png").apply { clipData = ClipData(ClipDescription(null, arrayOf("text/plain", "image/png")), ClipData.Item(imdbText)).apply { addItem(ClipData.Item(uri("logo.png"))) } })
        opened(imdb)
    }

    @Test fun imdbLinkOnlyInTheSubject() {
        app.pair(connect = false)
        launch(send("image/jpeg", "The Shawshank Redemption (1994)", uri("poster.jpg")).putExtra(Intent.EXTRA_SUBJECT, imdbText)); opened(imdb)
    }

    @Test fun imdbLinkOnlyInTheTitle() {
        app.pair(connect = false)
        launch(send("image/jpeg", null, uri("poster.jpg")).putExtra(Intent.EXTRA_TITLE, imdb)); opened(imdb)
    }

    @Test fun imdbLinkInEveryField() {
        app.pair(connect = false)
        launch(send("image/png", imdbText, uri("logo.png")).putExtra(Intent.EXTRA_SUBJECT, "https://m.imdb.com/title/tt0111161/")
            .putExtra(Intent.EXTRA_TITLE, imdb).putExtra(Intent.EXTRA_HTML_TEXT, "<a href=\"$imdb\">The Shawshank Redemption</a>"))
        opened(imdb)
    }

    @Test fun aPreviewPictureInTheClipIsNoFile() {
        app.pair(connect = false)
        launch(send("text/plain", imdbText).putExtra(Intent.EXTRA_TITLE, "The Shawshank Redemption").apply { clipData = ClipData.newRawUri("", uri("thumb.png")) })
        opened(imdb)
    }

    // ---- music and video apps --------------------------------------------------------------------------------

    @Test fun spotifyLinkWithAlbumArt() {
        app.pair(connect = false)
        launch(send("image/jpeg", "https://open.spotify.com/track/4uLU6hMCjMI75M1A2tKUQC?si=4f1c", uri("cover.jpg", "com.spotify.music.share"), from = "com.spotify.music"))
        opened("https://open.spotify.com/track/4uLU6hMCjMI75M1A2tKUQC")
    }

    @Test fun spotifyShortLink() {
        app.pair(connect = false)
        launch(send("text/plain", "Violet Hour by June Vale https://spotify.link/AbCdEf12345")); opened("https://spotify.link/AbCdEf12345")
    }

    @Test fun spotifyUri() {
        app.pair(connect = false)
        launch(send("text/plain", "spotify:track:4uLU6hMCjMI75M1A2tKUQC")); opened("https://open.spotify.com/track/4uLU6hMCjMI75M1A2tKUQC")
    }

    @Test fun youTubeMusicWithThumbnail() {
        app.pair(connect = false)
        launch(send("image/jpeg", "https://music.youtube.com/watch?v=ALPINELIGHT&si=Qw3rTy", uri("thumb.jpg", TypedProvider.AUTHORITY)))
        opened("https://music.youtube.com/watch?v=ALPINELIGHT")
    }

    @Test fun youTubeWithThumbnail() {
        app.pair(connect = false)
        launch(send("image/jpeg", "https://youtu.be/ALPINELIGHT?si=Qw3rTy", uri("thumb.jpg", TypedProvider.AUTHORITY)).putExtra(Intent.EXTRA_SUBJECT, "Watch \"Alpine Light\" on YouTube"))
        opened("https://youtu.be/ALPINELIGHT")
    }

    // ---- files stay files ------------------------------------------------------------------------------------

    @Test fun aPhoto() { val u = uri("1000001234", "media"); launch(send("image/jpeg", null, u)); sentAsFiles(u) }
    @Test fun aVideo() { val u = uri("clip.mp4", "media"); launch(send("video/mp4", "Our trip", u)); sentAsFiles(u) }
    @Test fun aSong() { val u = uri("song.mp3", TypedProvider.AUTHORITY); launch(send("audio/mpeg", null, u)); sentAsFiles(u) }

    @Test fun severalPhotosToOneTv() {
        val tv = app.pair(connect = false)
        app.store.add("tv-bedroom", "Bedroom TV", "192.0.2.11", 8771, TEST_PIN, "d-2", "tok-2"); idle()
        val us = arrayOf(uri("a.jpg", "media"), uri("b.jpg", "media"), uri("c.jpg", "media"))
        launch(send("image/*", null, *us).putExtra(ShortcutManagerCompat.EXTRA_SHORTCUT_ID, "room-${tv.tvId}"))
        assertEquals(tv.tvId, ui.activeTvId)
        sentAsFiles(*us)
    }

    @Test fun aPhotoWithAnyAddressInItsCaption() {
        val u = uri("beach.jpg", TypedProvider.AUTHORITY)
        launch(send("image/jpeg", "More on https://blog.example/trip", u)); sentAsFiles(u)
    }

    // ---- unclear ones are asked ---------------------------------------------------------------------------------

    @Test fun aPersonsPhotoWithAMediaLinkIsAsked() {
        app.pair(connect = false)
        val photo = uri("1000001234.jpg", "media")
        launch(send("image/jpeg", imdbText, photo))
        assertTrue("nothing goes out by itself", resolved.isEmpty() && commands.isEmpty())
        rule.onNodeWithText("What do you want to cast?").assertExists()
        rule.onNodeWithText("Open the link").performClick(); rule.waitForIdle()
        opened(imdb)
    }

    @Test fun orThePhotoIsSent() {
        app.pair(connect = false)
        val photo = uri("1000001234.jpg", "media")
        launch(send("image/jpeg", imdbText, photo))
        rule.onNodeWithText("Send the picture").performClick(); rule.waitForIdle()
        sentAsFiles(photo)
    }

    @Test fun onlyAPictureFromImdb() {
        app.pair(connect = false)
        launch(send("image/png", null, uri("logo.png", TypedProvider.AUTHORITY), from = "com.imdb.mobile"))
        rule.onNodeWithText("Only a picture was shared").assertExists()
        assertNull(started())
        rule.onNodeWithText("Done").performClick()
        assertTrue(activity.isFinishing)
        assertNull(ui.pendingShare)
        assertTrue(resolved.isEmpty() && commands.isEmpty())
    }

    // ---- permissions ------------------------------------------------------------------------------------------

    @Test fun artworkThatMayNotBeReadDoesNotMatter() {
        // The provider throws for "boom", as it does when the grant is missing or was taken back.
        app.pair(connect = false)
        launch(send("image/png", imdbText, uri("boom"))); opened(imdb)
    }

    @Test fun aPhotoThatMayNotBePassedOnIsExplained() {
        launch(send("image/jpeg", null, uri("beach.jpg", TypedProvider.AUTHORITY)), RefusedShareActivity::class.java)
        rule.onNodeWithText("That app shared a file Couchloom Cast isn’t allowed to read.").assertExists()
        assertFalse(activity.isFinishing)
        assertNull(ui.pendingShare)
    }

    // ---- which TV, cold and warm ----------------------------------------------------------------------------------

    @Test fun aDirectShareTargetGetsAPictureShareToo() {
        val tv = app.pair(connect = false)
        app.store.add("tv-bedroom", "Bedroom TV", "192.0.2.11", 8771, TEST_PIN, "d-2", "tok-2"); idle()
        launch(send("image/png", imdbText, uri("logo.png")).putExtra(ShortcutManagerCompat.EXTRA_SHORTCUT_ID, "room-${tv.tvId}"))
        opened(imdb)
        assertEquals(tv.tvId, ui.activeTvId)
    }

    @Test fun aWarmStartUsesTheOpenConnection() {
        app.pair(); app.controller.acquire("app"); idle()
        val opens = app.api.opens
        launch(send("image/png", imdbText, uri("logo.png")))
        opened(imdb)
        assertEquals(opens, app.api.opens)
        app.controller.release("app")
    }

    // ---- the sheet stays for what follows ---------------------------------------------------------------------------

    private fun tvSays(status: String, detail: Detail? = null) {
        app.api.emit(StreamMessage.Event(EventEnvelope("event", ui.snapshot!!.revision + 1, "command", buildJsonObject {
            put("command_id", ui.commands.single().commandId); put("status", status)
            detail?.let { put("detail", WireJson.encodeToJsonElement(Detail.serializer(), it)) }
        })))
        idle(); rule.waitForIdle()
    }

    private fun pass(ms: Long) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms)); rule.waitForIdle() }

    @Test fun aFailureAfterAcceptanceIsStillSeen() {
        app.api.onCommand = { CommandResult(it.commandId, Status.OPENING) }
        app.api.onCommandStatus = { CommandResult(it, Status.OPENING) }
        app.pair(connect = false)
        launch(send("image/png", imdbText, uri("logo.png")))
        rule.onNodeWithText("Opening in Stremio TV…").assertExists()
        pass(ShareActivity.AUTO_CLOSE_MS * 3)
        assertFalse("accepted is not done", activity.isFinishing)
        tvSays(Status.FAILED, Detail("player_unreachable", "Stremio TV is not answering"))
        rule.onNodeWithText("Couldn’t open on Living Room TV").assertExists()
        rule.onNodeWithText("Stremio TV is not answering").assertExists()
        pass(ShareActivity.AUTO_CLOSE_MS * 3)
        assertFalse("a failure waits to be read", activity.isFinishing)
        assertEquals(1, commands.size)
    }

    @Test fun theSheetLeavesOnceTheTvHasIt() {
        app.api.onCommand = { CommandResult(it.commandId, Status.OPENING) }
        app.pair(connect = false)
        launch(send("text/plain", imdbText))
        tvSays(Status.READY, Detail(shown = "item"))
        rule.onNodeWithText("Opened in Stremio TV.").assertExists()
        pass(ShareActivity.AUTO_CLOSE_MS)
        assertTrue(activity.isFinishing)
    }

    @Test fun musicWithoutItsScreenOffersToOpenIt() {
        val partial = Detail(player = "couchside", partial = Partial("ui_not_opened", "Music is playing, but Couchside could not open.", "show"))
        app.api.onCommand = { CommandResult(it.commandId, Status.PLAYING, detail = partial) }
        app.api.onCommandShow = { CommandResult(it, Status.PLAYING, detail = Detail(player = "stremio", shown = "now_playing")) }
        app.pair(connect = false)
        launch(send("text/plain", "https://open.spotify.com/track/4uLU6hMCjMI75M1A2tKUQC"))
        rule.onNodeWithText("Music is playing, but Couchside could not open.").assertExists()
        rule.onNodeWithText("Try opening it again").performClick(); rule.waitForIdle()
        rule.onNodeWithText("Playing in Stremio TV.").assertExists()
        assertEquals(1, commands.size)
    }

    @Test fun whatNeverArrivedIsTriedAgainWithTheSameId() {
        app.api.fail["command"] = { IOException("timeout") }
        app.api.fail["commandStatus"] = { apiError("not_found", 404) }
        app.pair(connect = false)
        launch(send("text/plain", imdbText))
        rule.onNodeWithText("Checking with Living Room TV…").assertExists()
        pass(io.github.plasmabigscreensuite.couchloomcast.app.AppController.CONFIRM_POLL_MS + 1)
        app.api.fail.clear()
        rule.onNodeWithText("Try again").performClick(); rule.waitForIdle()
        rule.onNodeWithText("Playing in Stremio TV.").assertExists()
        assertEquals(1, commands.toSet().size)
    }
}
