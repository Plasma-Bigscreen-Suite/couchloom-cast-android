package io.github.plasmabigscreensuite.couchloomcast

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ShortcutManager
import android.net.Uri
import android.net.nsd.NsdManager
import android.os.Build
import android.os.Looper
import android.provider.MediaStore
import android.provider.Settings
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.lifecycle.Lifecycle
import io.github.plasmabigscreensuite.couchloomcast.app.Connection
import io.github.plasmabigscreensuite.couchloomcast.app.MirrorUi
import io.github.plasmabigscreensuite.couchloomcast.core.LinkValidator
import io.github.plasmabigscreensuite.couchloomcast.core.PendingShare
import io.github.plasmabigscreensuite.couchloomcast.core.SharedItem
import io.github.plasmabigscreensuite.couchloomcast.media.RemoteSessionService
import io.github.plasmabigscreensuite.couchloomcast.mirror.MirrorService
import io.github.plasmabigscreensuite.couchloomcast.net.Discovery
import io.github.plasmabigscreensuite.couchloomcast.ui.TALL
import io.github.plasmabigscreensuite.couchloomcast.ui.isHeading
import io.github.plasmabigscreensuite.couchloomcast.core.MirrorCapabilities
import io.github.plasmabigscreensuite.couchloomcast.core.TvCapabilities
import io.github.plasmabigscreensuite.couchloomcast.testing.apiError
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import java.time.Duration

/** The Activity's platform side: incoming shares and shortcuts, pickers, consent, permissions, discovery. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = TestApp::class, qualifiers = TALL)
class MainActivityTest {
    @get:Rule val rule = createEmptyComposeRule()

    private val app: TestApp get() = androidx.test.core.app.ApplicationProvider.getApplicationContext()
    private val ui get() = app.controller.ui.value
    private val notices = mutableListOf<String>()
    private lateinit var ac: ActivityController<MainActivity>
    private val activity get() = ac.get()
    private val nsd get() = app.getSystemService(NsdManager::class.java)

    @Before fun recordNotices() {
        app.scope.launch { app.controller.ui.map { it.notice }.collect { n -> n?.let { notices += it } } }
        Robolectric.setupContentProvider(TypedProvider::class.java, TypedProvider.AUTHORITY)
    }

    /** Closes the Activity so its composition does not outlive the test. */
    @After fun close() {
        if (!::ac.isInitialized) return
        val state = activity.lifecycle.currentState
        if (state.isAtLeast(Lifecycle.State.RESUMED)) ac.pause()
        if (state.isAtLeast(Lifecycle.State.STARTED)) ac.stop()
        if (state != Lifecycle.State.DESTROYED) ac.destroy()
    }

    private fun launch(intent: Intent = Intent(Intent.ACTION_MAIN)): MainActivity {
        ac = Robolectric.buildActivity(MainActivity::class.java, intent.setClass(app, MainActivity::class.java)).setup()
        rule.waitForIdle()
        return activity
    }

    private fun deliver(intent: Intent) { ac.newIntent(intent.setClass(app, MainActivity::class.java)); rule.waitForIdle() }

    private fun heading(text: String) = rule.onNode(hasText(text) and isHeading())

    private fun uri(name: String) = Uri.parse("content://${TypedProvider.AUTHORITY}/$name")

    /** Answers the permission prompt the Activity opened last, as the system's permission screen does. */
    private fun answerPermission(granted: Boolean) {
        val prompts = generateSequence { shadowOf(activity).nextStartedActivityForResult }
            .filter { it.intent.action == "android.content.pm.action.REQUEST_PERMISSIONS" }.toList()
        val asked = prompts.last().intent.getStringArrayExtra("android.content.pm.extra.REQUEST_PERMISSIONS_NAMES")!!
        val answer = Intent().putExtra("android.content.pm.extra.REQUEST_PERMISSIONS_NAMES", asked)
            .putExtra("android.content.pm.extra.REQUEST_PERMISSIONS_RESULTS",
                IntArray(asked.size) { if (granted) PackageManager.PERMISSION_GRANTED else PackageManager.PERMISSION_DENIED })
        shadowOf(activity).receiveResult(prompts.last().intent, Activity.RESULT_OK, answer)
        rule.waitForIdle()
    }

    private fun <T> atSdk(sdk: Int, block: () -> T): T {
        val was = Build.VERSION.SDK_INT
        ReflectionHelpers.setStaticField(Build.VERSION::class.java, "SDK_INT", sdk)
        try { return block() } finally { ReflectionHelpers.setStaticField(Build.VERSION::class.java, "SDK_INT", was) }
    }

    // ---- launch, shortcuts and routes -------------------------------------------------------------

    @Test fun aFreshInstallStartsAtWelcome() {
        val a = launch(Intent(MainActivity.ACTION_OPEN_REMOTE))
        rule.onNodeWithText("Find your TV").assertExists()
        assertEquals(BuildConfig.VERSION_NAME, a.version)
        assertEquals(app.deviceName(), a.deviceName)
        assertEquals(Connection.None, ui.connection)
    }

    @Test fun aShortcutOpensItsScreenWhenPaired() {
        app.pair()
        launch(Intent(MainActivity.ACTION_OPEN_REMOTE))
        heading("Remote").assertExists()
        assertEquals(Connection.Online, ui.connection)
    }

    @Test fun laterShortcutsNavigate() {
        app.pair(connect = false)
        launch()
        deliver(Intent(MainActivity.ACTION_OPEN_MIRROR))
        heading("Mirror screen").assertExists()
        deliver(Intent(MainActivity.ACTION_SEND_LINK))
        heading("Send a link").assertExists()
        deliver(Intent("something.else"))
        heading("Send a link").assertExists()
        assertEquals("the latest intent is kept", "something.else", activity.intent.action)
    }

    @Test fun aRoomShortcutSelectsItsTvAndGoesHome() {
        val tv = app.pair(connect = false)
        launch(Intent(MainActivity.ACTION_OPEN_MIRROR))
        heading("Mirror screen").assertExists()
        assertNull(ui.activeTvId)
        // A shortcut for a TV that was forgotten selects nothing, but still goes home.
        deliver(Intent(MainActivity.ACTION_OPEN_ROOM).putExtra(MainActivity.EXTRA_TV_ID, "tv-gone"))
        assertNull(ui.activeTvId)
        heading("Mirror screen").assertDoesNotExist()
        deliver(Intent(MainActivity.ACTION_OPEN_ROOM).putExtra(MainActivity.EXTRA_TV_ID, tv.tvId))
        assertEquals(tv.tvId, ui.activeTvId)
        assertEquals(Connection.Online, ui.connection)
    }

    @Test fun aRoomShortcutCanStartTheApp() {
        val tv = app.pair(connect = false)
        launch(Intent(MainActivity.ACTION_OPEN_ROOM).putExtra(MainActivity.EXTRA_TV_ID, tv.tvId))
        assertEquals(tv.tvId, ui.activeTvId)
        assertEquals(Connection.Online, ui.connection)
        rule.onNodeWithText("Alpine Light").assertExists()
    }

    @Test fun thePreferredTvBecomesASharingTarget() {
        app.pair(connect = false)
        launch()
        val dynamic = app.getSystemService(ShortcutManager::class.java).dynamicShortcuts.map { it.id }
        assertEquals(listOf("room-${app.api.snapshot.tv.id}"), dynamic)
    }

    // ---- shares -----------------------------------------------------------------------------------

    /** What the share sheet leaves for the app. */
    private fun waiting(vararg urls: String) = app.controller.setPendingShare(PendingShare.Links(urls.map { LinkValidator.validate(it)!! }))

    @Test fun aSharedLinkOpensThePreview() {
        app.pair()
        waiting("https://www.youtube.com/watch?v=ALPINELIGHT")
        launch(Intent(MainActivity.ACTION_OPEN_SHARE))
        heading("Preview").assertExists()
    }

    @Test fun aShareWhileRunningIsHandledOnce() {
        app.pair()
        launch()
        waiting("https://example.com/a", "https://example.com/b")
        deliver(Intent(MainActivity.ACTION_OPEN_SHARE))
        heading("Choose a link").assertExists()
        app.controller.setPendingShare(null)
        ac.recreate(); rule.waitForIdle()
        // Recreating with the saved state does not take the share again.
        assertNull(ui.pendingShare)
    }

    @Test fun theQuickShareSheetHandsOverItsPreview() {
        val tv = app.pair()
        app.controller.previewLink(tv.tvId, "https://www.youtube.com/watch?v=ALPINELIGHT")
        idle()
        launch(Intent(MainActivity.ACTION_OPEN_PREVIEW))
        heading("Preview").assertExists()
        rule.onNodeWithText("Ask on TV").assertExists()
        // Closing it lands on Home, not outside the app.
        rule.onNode(androidx.compose.ui.test.hasContentDescription("Close")).performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Send to TV".uppercase()).assertExists()
    }

    @Test fun sharedFilesGoToTheSourcePicker() {
        app.pair(connect = false)
        launch()
        app.controller.setPendingShare(PendingShare.Files(listOf(SharedItem(uri("clip.mp4").toString(), "video/mp4", "clip.mp4", 1000))))
        deliver(Intent(MainActivity.ACTION_OPEN_SHARE))
        heading("Photos and files").assertExists()
    }

    @Test fun sharesFromOtherAppsAreNotTakenHere() {
        // Only the share sheet classifies them; an explicit intent past it changes nothing.
        launch()
        deliver(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "https://example.com/a"))
        assertNull(ui.pendingShare)
        // Nor does the hand-over without a share.
        deliver(Intent(MainActivity.ACTION_OPEN_SHARE))
        assertNull(ui.pendingShare)
    }

    // ---- pickers ----------------------------------------------------------------------------------

    @Test fun aPickedPhoneVideoGoesToTheSourcePicker() {
        app.pair(connect = false)
        launch()
        activity.pickPhoneMedia()
        val req = shadowOf(activity).nextStartedActivityForResult
        assertEquals(MediaStore.ACTION_PICK_IMAGES, req.intent.action)
        shadowOf(activity).receiveResult(req.intent, Activity.RESULT_OK, Intent().setData(uri("clip.mp4")))
        rule.waitForIdle()
        assertEquals(PendingShare.Files(listOf(SharedItem(uri("clip.mp4").toString(), "video/mp4", null, null))), ui.pendingShare)
        heading("Photos and files").assertExists()
    }

    @Test fun aPickedDocumentMustBeMedia() {
        launch()
        activity.pickFile()
        val req = shadowOf(activity).nextStartedActivityForResult
        assertEquals(Intent.ACTION_OPEN_DOCUMENT, req.intent.action)
        assertEquals(listOf("video/*", "audio/*", "image/*"), req.intent.getStringArrayExtra(Intent.EXTRA_MIME_TYPES)!!.toList())
        shadowOf(activity).receiveResult(req.intent, Activity.RESULT_OK, Intent().setData(uri("note.txt")))
        rule.waitForIdle()
        assertEquals(listOf("Choose a photo, video or audio file."), notices)
        assertNull(ui.pendingShare)
    }

    @Test fun aCancelledPickerChangesNothing() {
        launch()
        activity.pickFile()
        val req = shadowOf(activity).nextStartedActivityForResult
        shadowOf(activity).receiveResult(req.intent, Activity.RESULT_CANCELED, null)
        rule.waitForIdle()
        assertNull(ui.pendingShare)
        assertTrue(notices.isEmpty())
    }

    // ---- mirroring consent ------------------------------------------------------------------------

    /** The system consent prompt the Activity opened. */
    private fun consentIntent(): Intent = shadowOf(activity).nextStartedActivityForResult.intent

    @Test fun mirroringAsksForNotificationsThenForConsent() {
        launch()
        activity.requestMirrorConsent()
        assertEquals(Manifest.permission.POST_NOTIFICATIONS, shadowOf(activity).lastRequestedPermission.requestedPermissions.single())
        assertEquals("only the permission prompt so far", "android.content.pm.action.REQUEST_PERMISSIONS",
            shadowOf(activity).peekNextStartedActivityForResult().intent.action)
        answerPermission(granted = false)
        // Mirroring still works without the notification; the system prompt comes next.
        val granted = Intent("projection").putExtra("grant", 1)
        shadowOf(activity).receiveResult(consentIntent(), Activity.RESULT_OK, granted)
        rule.waitForIdle()
        val svc = shadowOf(app).nextStartedService
        assertEquals(MirrorService::class.java.name, svc.component!!.className)
        assertEquals(1, svc.getParcelableExtra(MirrorService.EXTRA_RESULT, Intent::class.java)!!.getIntExtra("grant", 0))
    }

    @Test fun withNotificationsAllowedConsentComesStraightAway() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        launch()
        activity.requestMirrorConsent()
        shadowOf(activity).receiveResult(consentIntent(), Activity.RESULT_CANCELED, null)
        rule.waitForIdle()
        assertEquals(MirrorUi.Phase.FAILED, ui.mirror.phase)
        assertEquals("Screen sharing wasn’t allowed. Nothing was captured.", ui.mirror.message)
        assertNull(shadowOf(app).peekNextStartedService())
    }

    /** Consent given and the service run as Android would: what the mirror screen says when the TV answers with [code]. */
    private fun refusedMirror(code: String, text: String) {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        app.pair()
        app.api.fail["mirrorStart"] = { apiError(code) }
        launch(Intent(MainActivity.ACTION_OPEN_MIRROR))
        rule.onNodeWithText("Continue to Android").performClick()
        shadowOf(activity).receiveResult(consentIntent(), Activity.RESULT_OK, Intent("projection"))
        rule.waitForIdle()
        val start = generateSequence { shadowOf(app).nextStartedService }.first { it.component!!.className == MirrorService::class.java.name }
        Robolectric.buildService(MirrorService::class.java, start).create().startCommand(0, 1)
        idle(); rule.waitForIdle()
        rule.onNodeWithText(text).assertIsDisplayed()
        rule.onNodeWithText("Try again").assertIsDisplayed()
    }

    @Test fun theMirrorScreenSaysTheTvDeclined() = refusedMirror("forbidden", "The TV declined the request. Nothing was captured.")

    @Test fun theMirrorScreenSaysNobodyAnswered() = refusedMirror("expired", "Nobody answered on the TV in time. Try again.")

    @Test fun theMirrorScreenKeepsTheGeneralTextForOtherRefusals() =
        refusedMirror("unavailable", "The TV couldn’t start mirroring. Nothing was captured.")

    /** The TV plays phone audio and the person turned the switch on. */
    private fun wantAudio() {
        val info = app.api.onInfo()
        app.api.onInfo = { info.copy(capabilities = TvCapabilities(MirrorCapabilities(audio = true))) }
        app.pair()
        runBlocking { app.controller.checkTvAudio() }
        app.controller.setSetting("mirror_audio", true); idle()
    }

    @Test fun sharingAudioAsksForItsPermissionBeforeConsent() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        launch()
        wantAudio()
        activity.requestMirrorConsent()
        assertEquals(Manifest.permission.RECORD_AUDIO, shadowOf(activity).lastRequestedPermission.requestedPermissions.single())
        assertEquals("only the permission prompt so far", "android.content.pm.action.REQUEST_PERMISSIONS",
            shadowOf(activity).peekNextStartedActivityForResult().intent.action)
        // Refused: mirroring goes on, without audio.
        answerPermission(granted = false)
        shadowOf(activity).receiveResult(consentIntent(), Activity.RESULT_OK, Intent("projection"))
        rule.waitForIdle()
        // The TV is playing something, so its media controls may have started first.
        val started = generateSequence { shadowOf(app).nextStartedService }.map { it.component!!.className }.toList()
        assertTrue(started.toString(), MirrorService::class.java.name in started)
    }

    @Test fun anAllowedAudioPermissionIsNotAskedAgain() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS, Manifest.permission.RECORD_AUDIO)
        launch()
        wantAudio()
        activity.requestMirrorConsent()
        assertNull(shadowOf(activity).lastRequestedPermission)
        shadowOf(activity).receiveResult(consentIntent(), Activity.RESULT_CANCELED, null)
    }

    @Test fun anOkWithoutDataIsNoConsent() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        launch()
        activity.requestMirrorConsent()
        shadowOf(activity).receiveResult(consentIntent(), Activity.RESULT_OK, null)
        rule.waitForIdle()
        assertEquals(MirrorUi.Phase.FAILED, ui.mirror.phase)
    }

    @Test fun stopMirrorAndRemoteSessionStartTheirServices() {
        launch()
        activity.stopMirror()
        assertEquals(MirrorService.ACTION_STOP, shadowOf(app).nextStartedService.action)
        activity.startRemoteSession()
        assertEquals(RemoteSessionService::class.java.name, shadowOf(app).nextStartedService.component!!.className)
    }

    // ---- discovery --------------------------------------------------------------------------------

    private fun browsing() = shadowOf(nsd).getDiscoveryListeners(Discovery.SERVICE_TYPE).orEmpty()

    @Test fun discoveryRunsOnlyWhenAskedAndAllowed() {
        val a = launch()
        assertTrue(a.discovered.value.isEmpty())
        a.startDiscovery(); rule.waitForIdle()
        assertEquals(1, browsing().size)
        assertTrue(a.searching.value)
        assertNull(a.discoveryProblem.value)
        a.stopDiscovery(); rule.waitForIdle()
        assertTrue(browsing().isEmpty())
        assertFalse(a.searching.value)
    }

    @Test fun discoveryOffIsExplainedAndFixedFromTheProblem() {
        val a = launch()
        app.controller.setSetting("nearby_discovery", false)
        a.startDiscovery(); rule.waitForIdle()
        assertTrue(browsing().isEmpty())
        assertEquals("Nearby discovery is off in More. Use the code or address below, or turn it on.", a.discoveryProblem.value)
        a.fixDiscoveryPermission(); rule.waitForIdle()
        assertTrue(ui.settings.nearbyDiscovery)
        assertEquals(1, browsing().size)
        assertNull(a.discoveryProblem.value)
    }

    @Test fun aRefusedBrowseIsExplained() {
        val a = launch()
        a.startDiscovery()
        browsing().single().onStartDiscoveryFailed(Discovery.SERVICE_TYPE, NsdManager.FAILURE_INTERNAL_ERROR)
        rule.waitForIdle()
        assertTrue(a.discoveryProblem.value!!.startsWith("This phone couldn’t search the network."))
        // Before Android 17 there is no permission to fix; trying again browses again.
        a.fixDiscoveryPermission(); rule.waitForIdle()
        assertEquals(2, browsing().size)
        assertNull(a.discoveryProblem.value)
    }

    @Test fun android17AsksForLocalNetworkAccess() {
        val a = launch()
        atSdk(37) { a.startDiscovery() }
        assertEquals(MainActivity.PERMISSION_LOCAL_NETWORK, shadowOf(a).lastRequestedPermission.requestedPermissions.single())
        assertTrue("nothing browses before the answer", browsing().isEmpty())
        answerPermission(granted = false)
        assertTrue(a.discoveryProblem.value!!.startsWith("Android is blocking access to devices on your network"))
        assertTrue(browsing().isEmpty())

        // Denied for good: the fix opens the app's settings page.
        atSdk(37) { a.fixDiscoveryPermission() }
        val settings = shadowOf(a).nextStartedActivity
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, settings.action)
        assertEquals(Uri.fromParts("package", app.packageName, null), settings.data)

        // While Android would still show the prompt, the fix asks again; allowing it starts browsing.
        shadowOf(app.packageManager).setShouldShowRequestPermissionRationale(MainActivity.PERMISSION_LOCAL_NETWORK, true)
        atSdk(37) { a.fixDiscoveryPermission() }
        answerPermission(granted = true)
        assertEquals(1, browsing().size)
    }

    @Test fun android17WithAccessBrowsesDirectly() {
        shadowOf(app).grantPermissions(MainActivity.PERMISSION_LOCAL_NETWORK)
        val a = launch()
        atSdk(37) { a.fixDiscoveryPermission() }
        rule.waitForIdle()
        assertEquals(1, browsing().size)
        assertNull(shadowOf(a).nextStartedActivity)
    }

    @Test fun leavingTheAppStopsBrowsingAndLetsTheConnectionGo() {
        app.pair()
        val a = launch()
        assertEquals(Connection.Online, ui.connection)
        a.startDiscovery(); rule.waitForIdle()
        ac.pause().stop()
        assertTrue(browsing().isEmpty())
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(16))
        assertEquals(Connection.None, ui.connection)
    }

    // ---- clipboard and shortcuts ------------------------------------------------------------------

    @Test fun clipboardTextIsReadAndCapped() {
        val a = launch()
        val cm = app.getSystemService(ClipboardManager::class.java)
        assertNull(a.clipboardText())
        cm.setPrimaryClip(ClipData.newPlainText("", "https://example.com/" + "x".repeat(3000)))
        assertEquals(2048, a.clipboardText()!!.length)
        cm.setPrimaryClip(ClipData.newPlainText("", "https://example.com/v"))
        assertEquals("https://example.com/v", a.clipboardText())
    }

    @Test fun shortcutsArePinnedThroughTheLauncher() {
        shadowOf(app.getSystemService(ShortcutManager::class.java)).setIsRequestPinShortcutSupported(true)
        app.pair(connect = false)
        val a = launch()
        assertTrue(a.canPinShortcuts())
        a.pinRemote(); a.pinLink(); a.pinPreferredRoom()
        val pinned = app.getSystemService(ShortcutManager::class.java).pinnedShortcuts.map { it.id }.toSet()
        assertEquals(setOf("pin-remote", "pin-link", "room-${app.api.snapshot.tv.id}"), pinned)
    }

    @Test fun pinningARoomNeedsATv() {
        val a = launch()
        a.pinPreferredRoom(); rule.waitForIdle()
        assertEquals(listOf("Pair a TV first."), notices)
    }

    @Test fun theActiveTvIsPinnedWhenNoneIsPreferred() {
        shadowOf(app.getSystemService(ShortcutManager::class.java)).setIsRequestPinShortcutSupported(true)
        app.pair()
        app.store.update(app.api.snapshot.tv.id) { it.copy(preferred = false) }
        val a = launch()
        a.pinPreferredRoom()
        assertEquals(listOf("room-${app.api.snapshot.tv.id}"), app.getSystemService(ShortcutManager::class.java).pinnedShortcuts.map { it.id })
    }

    @Test fun appSettingsOpensThisAppsPage() {
        val a = launch()
        a.openAppSettings()
        val i = shadowOf(a).nextStartedActivity
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, i.action)
        assertEquals("package:${app.packageName}", i.data.toString())
    }
}
