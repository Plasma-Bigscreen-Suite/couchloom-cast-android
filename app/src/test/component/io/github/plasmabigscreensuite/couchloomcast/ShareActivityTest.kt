package io.github.plasmabigscreensuite.couchloomcast

import android.content.Intent
import android.net.Uri
import android.os.Looper
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.lifecycle.Lifecycle
import io.github.plasmabigscreensuite.couchloomcast.app.Connection
import io.github.plasmabigscreensuite.couchloomcast.core.CommandResult
import io.github.plasmabigscreensuite.couchloomcast.core.Fixtures
import io.github.plasmabigscreensuite.couchloomcast.core.PendingShare
import io.github.plasmabigscreensuite.couchloomcast.core.Permissions
import io.github.plasmabigscreensuite.couchloomcast.core.ResolveResponse
import io.github.plasmabigscreensuite.couchloomcast.core.Status
import io.github.plasmabigscreensuite.couchloomcast.core.WireJson
import io.github.plasmabigscreensuite.couchloomcast.core.You
import io.github.plasmabigscreensuite.couchloomcast.ui.TALL
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.serialization.json.decodeFromJsonElement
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

/** The share sheet: a link goes to the TV in one step, or the full app opens when there is a choice. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = TestApp::class, qualifiers = TALL)
class ShareActivityTest {
    @get:Rule val rule = createEmptyComposeRule()

    private val app: TestApp get() = androidx.test.core.app.ApplicationProvider.getApplicationContext()
    private val ui get() = app.controller.ui.value
    private lateinit var ac: ActivityController<ShareActivity>
    private val activity get() = ac.get()
    private val netflix = "Check out \"Alpine Light\" on Netflix https://www.netflix.com/title/80000001?s=a&trkid=13747225&trg=cp&vlang=en"
    private val commands get() = app.api.calls.filter { it.startsWith("command ") }

    @Before fun tv() {
        Robolectric.setupContentProvider(TypedProvider::class.java, TypedProvider.AUTHORITY)
        app.api.snapshot = app.api.snapshot.copy(you = You(role = "device", permissions = Permissions(interrupt = "play_now")))
        resolveWith("resolve-matched.json")
    }

    @After fun close() {
        if (!::ac.isInitialized) return
        val state = activity.lifecycle.currentState
        if (state.isAtLeast(Lifecycle.State.RESUMED)) ac.pause()
        if (state.isAtLeast(Lifecycle.State.STARTED)) ac.stop()
        if (state != Lifecycle.State.DESTROYED) ac.destroy()
    }

    private fun resolveWith(name: String) { app.api.onResolve = { WireJson.decodeFromJsonElement<ResolveResponse>(Fixtures.response(name)) } }

    private fun share(text: String? = netflix) = Intent(Intent.ACTION_SEND).setType("text/plain").apply { text?.let { putExtra(Intent.EXTRA_TEXT, it) } }

    private fun launch(intent: Intent = share()): ShareActivity {
        ac = Robolectric.buildActivity(ShareActivity::class.java, intent.setClass(app, ShareActivity::class.java)).setup()
        rule.waitForIdle()
        return activity
    }

    private fun started(): Intent? = shadowOf(activity).nextStartedActivity

    // ---- one step ------------------------------------------------------------------------------------

    @Test fun anExactMatchIsSentAndConfirmedOverTheSharingApp() {
        app.pair(connect = false)
        launch()
        assertEquals(1, commands.size)
        assertTrue(commands.single().endsWith(" play_now"))
        assertTrue("the cleaned link was resolved", app.api.calls.any { it.startsWith("resolve ") && "https://www.netflix.com/title/80000001?s=a&trg=cp&vlang=en" in it })
        rule.onNodeWithText("Playing in Stremio TV.").assertExists()
        rule.onNodeWithText("Alpine Light (2025)").assertExists()
        rule.onNodeWithText("Stremio TV · matched from a Netflix link").assertExists()
        assertNull("the full app stays closed", started())
        assertFalse(activity.isFinishing)
        // It leaves by itself after a while; the cast stays.
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ShareActivity.AUTO_CLOSE_MS))
        assertTrue(activity.isFinishing)
        assertNull(ui.quick)
        assertEquals(1, ui.commands.size)
    }

    @Test fun aShareAfterTheAppWasCutOffInTheBackgroundIsSent() {
        val works = app.api.onEvents
        val back = CompletableDeferred<Unit>()
        app.pair()
        app.controller.acquire("app"); rule.waitForIdle()
        // The connection breaks, the next try hangs, the app leaves the screen for 10 s, and the try fails once the sheet shows.
        app.api.onEvents = { flow { back.await(); throw IOException("timeout") } }
        app.api.drop(); shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(1_100))
        app.controller.release("app"); shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(10))
        assertEquals(Connection.Connecting, ui.connection)
        app.api.onEvents = works
        ac = Robolectric.buildActivity(ShareActivity::class.java, share().setClass(app, ShareActivity::class.java)).create()
        back.complete(Unit)
        ac.start().postCreate(null).resume().visible(); rule.waitForIdle()
        rule.onNodeWithText("Playing in Stremio TV.").assertExists()
        assertEquals(1, commands.size)
    }

    // ---- one sheet at a time ---------------------------------------------------------------------------

    /** Home leaves the sheet where it is; a later share opens another one. Both show the same share, so the first has to go. */
    @Test fun aSecondShareReplacesTheSheetLeftOpen() {
        app.pair(connect = false)
        val first = launch()
        val left = ac
        ac.pause().stop()
        assertFalse("Home keeps it", first.isFinishing)
        launch(share("https://youtu.be/dQw4w9WgXcQ"))
        assertTrue("nothing is left under the new sheet", first.isFinishing)
        assertFalse(activity.isFinishing)
        rule.onNodeWithText("Playing in Stremio TV.").assertExists()
        // The first one going away takes nothing from the second.
        left.destroy(); rule.waitForIdle()
        assertTrue(ui.quick != null)
        activity.onBackPressedDispatcher.onBackPressed()
        assertTrue(activity.isFinishing)
        assertNull(ui.quick)
    }

    /** Until Android has taken it down, the replaced sheet still hears of the new share. */
    @Test fun aReplacedSheetNoLongerActsOnTheShare() {
        app.pair(connect = false)
        val first = launch()
        ac.pause().stop()
        resolveWith("resolve.json"); app.controller.setQuickShareOn(false)
        launch()
        assertTrue(activity.isFinishing)
        assertEquals(MainActivity.ACTION_OPEN_SHARE, started()!!.action)
        assertNull("the app opens once", shadowOf(first).nextStartedActivity)
    }

    @Test fun undoCancelsWhatTheTvIsStillAsking() {
        app.api.onCommand = { CommandResult(it.commandId, Status.AWAITING) }
        app.pair(connect = false)
        launch()
        rule.onNodeWithText("Waiting for approval on the TV.").assertExists()
        rule.onNodeWithText("Undo").performClick()
        rule.waitForIdle()
        assertTrue(app.api.called("commandCancel ${ui.commands.single().commandId}"))
        rule.onNodeWithText("Canceled on Living Room TV").assertExists()
        rule.onNodeWithText("Done").performClick()
        assertTrue(activity.isFinishing)
    }

    @Test fun whatCantBeUndoneOffersTheRemote() {
        app.api.onCommand = { CommandResult(it.commandId, Status.PLAYING, itemId = "i-elsewhere") }
        app.pair(connect = false)
        launch()
        rule.onNodeWithText("Undo").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Can’t undo this one").assertExists()
        rule.onNodeWithText("Open remote").performClick()
        val next = started()!!
        assertEquals(MainActivity::class.java.name, next.component!!.className)
        assertEquals(MainActivity.ACTION_OPEN_REMOTE, next.action)
        assertTrue(activity.isFinishing)
    }

    @Test fun changeOpensThePreviewInTheApp() {
        app.pair(connect = false)
        launch()
        rule.onNodeWithText("Change").performClick()
        val next = started()!!
        assertEquals(MainActivity.ACTION_OPEN_PREVIEW, next.action)
        assertEquals(MainActivity::class.java.name, next.component!!.className)
        assertTrue(activity.isFinishing)
        assertEquals("https://www.netflix.com/title/80000001?s=a&trg=cp&vlang=en", ui.preview!!.link!!.url)
    }

    @Test fun aDirectShareTargetSendsToItsTv() {
        val tv = app.pair(connect = false)
        app.store.add("tv-bedroom", "Bedroom TV", "192.0.2.11", 8771, TEST_PIN, "d-2", "tok-2")
        idle()
        launch(share().putExtra(ShortcutManagerCompat.EXTRA_SHORTCUT_ID, "room-${tv.tvId}"))
        assertEquals(1, commands.size)
        rule.onNodeWithText("Playing in Stremio TV.").assertExists()
    }

    // ---- the app takes over ----------------------------------------------------------------------------

    @Test fun aMatchToConfirmOpensThePreview() {
        resolveWith("resolve-unconfirmed.json")
        app.pair(connect = false)
        launch(share("https://letterboxd.com/film/alpine-light/"))
        assertTrue(commands.isEmpty())
        val next = started()!!
        assertEquals(MainActivity.ACTION_OPEN_PREVIEW, next.action)
        assertTrue(activity.isFinishing)
        assertEquals("pv-0b9e8d7c6b5a49f8a7e6", ui.preview!!.resolve!!.previewId)
        assertNull(ui.quick)
    }

    @Test fun severalLinksGoToTheAppAsTheyWereShared() {
        app.pair(connect = false)
        launch(share("https://a.example/1 and https://b.example/2"))
        val next = started()!!
        assertEquals(MainActivity.ACTION_OPEN_SHARE, next.action)
        assertEquals(MainActivity::class.java.name, next.component!!.className)
        assertEquals(listOf("https://a.example/1", "https://b.example/2"), (ui.pendingShare as PendingShare.Links).links.map { it.url })
        assertTrue(activity.isFinishing)
        assertTrue(app.api.calls.none { it.startsWith("resolve") })
    }

    @Test fun mediaFilesKeepTheirFlowInTheApp() {
        launch(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_STREAM, Uri.parse("content://${TypedProvider.AUTHORITY}/clip.mp4")))
        val next = started()!!
        assertEquals(MainActivity::class.java.name, next.component!!.className)
        assertTrue(next.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        assertTrue(activity.isFinishing)
    }

    @Test fun refusedSharesExplainWhy() {
        fun uri(name: String) = Uri.parse("content://${TypedProvider.AUTHORITY}/$name")
        fun send(type: String?, uri: Uri) = Intent(Intent.ACTION_SEND).setType(type).putExtra(Intent.EXTRA_STREAM, uri)
        launch(Intent(Intent.ACTION_SEND).setType("text/plain"))
        for ((intent, why) in listOf(
            null to "Nothing was shared.",
            send(null, uri("note.txt")) to "Couchloom Cast can send photos, videos, music and links.",
            send("image/*", Uri.parse("file:///sdcard/a.jpg")) to "That app shared a file Couchloom Cast isn’t allowed to read.",
            Intent(Intent.ACTION_SEND_MULTIPLE).setType("image/*").putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList((1..51).map { uri("$it.jpg") }))
                to "That’s too many items at once. Share up to 50.",
            send("video/*", uri("huge.mp4")) to "That file is too large to send.",
        )) {
            intent?.let { ac.newIntent(it.setClass(app, ShareActivity::class.java)); rule.waitForIdle() }
            rule.onNodeWithText(why).assertExists()
        }
        assertNull(started())
        assertNull(ui.pendingShare)
    }

    @Test fun afterAndroidEndedTheAppNothingIsSentAgain() {
        app.pair(connect = false)
        ac = Robolectric.buildActivity(ShareActivity::class.java, share().setClass(app, ShareActivity::class.java)).create(android.os.Bundle())
        assertTrue(activity.isFinishing)
        assertTrue(commands.isEmpty())
    }

    @Test fun aShareWithoutALinkIsExplainedHere() {
        launch(share("Alpine Light is a great film"))
        rule.onNodeWithText("Nothing to send").assertExists()
        rule.onNodeWithText("There’s no web link in what you shared.").assertExists()
        assertNull(started())
        // Turning the phone keeps the sheet, and the share is not taken twice.
        ac.recreate(); rule.waitForIdle()
        rule.onNodeWithText("There’s no web link in what you shared.").assertExists()
        rule.onNodeWithText("Done").performClick()
        assertTrue(activity.isFinishing)
        assertNull(ui.quick)
    }

    @Test fun somethingElseJustCloses() {
        launch(Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com")))
        assertTrue(activity.isFinishing)
        assertNull(started())
    }

    @Test fun aSecondShareWhileOpenIsTaken() {
        launch(share("no link"))
        rule.onNodeWithText("Nothing to send").assertExists()
        app.pair(connect = false)
        ac.newIntent(share().setClass(app, ShareActivity::class.java)); rule.waitForIdle()
        rule.onNodeWithText("Playing in Stremio TV.").assertExists()
        assertEquals(share().getStringExtra(Intent.EXTRA_TEXT), activity.intent.getStringExtra(Intent.EXTRA_TEXT))
    }

    // ---- leaving early -------------------------------------------------------------------------------------

    @Test fun cancelWhileConnectingSendsNothing() {
        app.api.onEvents = { flow { awaitCancellation() } }
        app.pair(connect = false)
        launch()
        rule.onNode(hasText("Connecting to Living Room TV…")).assertExists()
        rule.onNodeWithText("Cancel").performClick()
        assertTrue(activity.isFinishing)
        assertNull(ui.quick)
        assertNull(ui.preview)
        assertTrue(commands.isEmpty())
    }

    @Test fun backAlsoCloses() {
        app.api.onEvents = { emptyFlow() }
        app.pair(connect = false)
        launch(share("no link"))
        activity.onBackPressedDispatcher.onBackPressed()
        assertTrue(activity.isFinishing)
        assertNull(ui.quick)
    }

    @Test fun aLinkTheTvCantMatchSaysWhatTheTvSaid() {
        app.api.onResolve = { WireJson.decodeFromJsonElement<ResolveResponse>(Fixtures.noMatch()) }
        app.pair(connect = false)
        launch(share("https://www.imdb.com/title/tt0560816/"))
        rule.onNodeWithText("Can’t open this on Living Room TV").assertExists()
        rule.onNodeWithText(Fixtures.NO_MATCH, substring = true).assertExists()
        rule.onNodeWithText("didn’t answer", substring = true).assertDoesNotExist()
        assertTrue("nothing was sent", commands.isEmpty())
        assertNull("the full app stays closed", started())
    }
}
