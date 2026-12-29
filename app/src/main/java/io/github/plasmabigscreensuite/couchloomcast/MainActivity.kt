package io.github.plasmabigscreensuite.couchloomcast

import android.Manifest
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import io.github.plasmabigscreensuite.couchloomcast.app.MirrorUi
import io.github.plasmabigscreensuite.couchloomcast.core.PendingShare
import io.github.plasmabigscreensuite.couchloomcast.core.ShareIntake
import io.github.plasmabigscreensuite.couchloomcast.core.SharedItem
import io.github.plasmabigscreensuite.couchloomcast.media.RemoteSessionService
import io.github.plasmabigscreensuite.couchloomcast.mirror.MirrorService
import io.github.plasmabigscreensuite.couchloomcast.mirror.audio.MirrorAudio
import io.github.plasmabigscreensuite.couchloomcast.net.DiscoveredTv
import io.github.plasmabigscreensuite.couchloomcast.net.Discovery
import io.github.plasmabigscreensuite.couchloomcast.net.DiscoveryStatus
import io.github.plasmabigscreensuite.couchloomcast.platform.Shortcuts
import io.github.plasmabigscreensuite.couchloomcast.ui.CouchloomNav
import io.github.plasmabigscreensuite.couchloomcast.ui.DeviceNamed
import io.github.plasmabigscreensuite.couchloomcast.ui.HostActions
import io.github.plasmabigscreensuite.couchloomcast.ui.Incoming
import io.github.plasmabigscreensuite.couchloomcast.ui.Routes
import io.github.plasmabigscreensuite.couchloomcast.ui.components.LocalArtworkLoader
import io.github.plasmabigscreensuite.couchloomcast.ui.theme.Cc
import io.github.plasmabigscreensuite.couchloomcast.ui.theme.CouchloomTheme
import io.github.plasmabigscreensuite.couchloomcast.voice.Destination
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.launch
import androidx.compose.ui.graphics.toArgb

class MainActivity : ComponentActivity(), HostActions, DeviceNamed {
    private val app get() = application as CouchloomApplication
    private val controller get() = app.controller
    private lateinit var discovery: Discovery
    private val localNetworkDenied = MutableStateFlow(false)
    private var incoming by mutableStateOf<Incoming?>(null)
    private var seq = 0L

    private val localNetworkPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        localNetworkDenied.value = !ok
        if (ok) discovery.start()
    }
    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { _ -> requestAudioThenConsent() }
    // Refused audio still mirrors the picture; the mirror screen says why there is no audio.
    private val audioPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { _ -> launchMirrorConsent() }
    // The assistant's own question for the microphone; its panel says what a refusal means.
    private val microphonePermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> controller.voice.voiceMicPermission(ok) }
    private val pickMedia = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> uri?.let { startTransfer(it) } }
    private val pickDocument = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { startTransfer(it) } }
    private val mirrorConsent = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val data = r.data
        if (r.resultCode == RESULT_OK && data != null) MirrorService.start(this, data)
        else controller.mirrorPhase(MirrorUi.Phase.FAILED, "Screen sharing wasn’t allowed. Nothing was captured.")
    }

    override val version: String get() = BuildConfig.VERSION_NAME
    override val deviceName: String get() = app.deviceName()
    override val discovered: StateFlow<List<DiscoveredTv>> get() = discovery.tvs
    override val searching: StateFlow<Boolean> by lazy {
        MutableStateFlow(false).also { out -> lifecycleScope.launch { discovery.state.collect { out.value = it == DiscoveryStatus.Searching } } }
    }
    override val discoveryProblem: StateFlow<String?> by lazy {
        combine(discovery.state, localNetworkDenied, controller.ui) { st, denied, ui ->
            when {
                !ui.settings.nearbyDiscovery -> "Nearby discovery is off in More. Use the code or address below, or turn it on."
                denied -> "Android is blocking access to devices on your network for this app, so it can’t find TVs. Allow it, or enter the TV’s address below."
                st is DiscoveryStatus.Failed -> "This phone couldn’t search the network. If you use GrapheneOS, check that the Network permission is on for Couchloom Cast. Guest Wi-Fi often hides other devices; use the TV’s address instead."
                else -> null
            }
        }.stateIn(lifecycleScope, SharingStarted.Eagerly, null)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(Cc.Canvas.toArgb()), navigationBarStyle = SystemBarStyle.dark(Cc.Canvas.toArgb()))
        super.onCreate(savedInstanceState)
        discovery = Discovery(this)
        val start = routeFor(intent)
        if (savedInstanceState == null) handleIntent(intent)
        // Read once, outside composition: a shortcut opens its screen only when a TV is paired.
        val startRoute = start?.takeIf { controller.ui.value.tvs.isNotEmpty() }
        setContent {
            CouchloomTheme {
                CompositionLocalProvider(LocalArtworkLoader provides app.artworkLoader) {
                    CouchloomNav(controller, this, startRoute = startRoute,
                        incoming = incoming, onIncomingHandled = { incoming = null }, updates = app.updater)
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    override fun onStart() {
        super.onStart()
        controller.acquire(this)
        // The permission can have changed in Android's settings meanwhile.
        voiceMicPermission(microphoneAllowed())
        voiceForeground(true)
    }
    override fun onStop() {
        // Turning the phone on its side stops the Activity too, but nobody left: its next one shows the same panel.
        if (!isChangingConfigurations) voiceForeground(false)
        controller.release(this); discovery.stop(); super.onStop()
    }

    private fun routeFor(i: Intent?): String? = when (i?.action) {
        ACTION_OPEN_REMOTE -> "remote"
        ACTION_SEND_LINK -> Routes.LINK
        ACTION_OPEN_MIRROR -> Routes.MIRROR
        ACTION_OPEN_ROOM -> "home"
        else -> null
    }

    private fun handleIntent(i: Intent?) {
        i ?: return
        when (i.action) {
            // From the share sheet (ShareActivity classifies every share): what was shared waits in the controller.
            ACTION_OPEN_SHARE -> incoming = Incoming.Share(++seq)
            // From the quick-share sheet: the preview for the shared link is already open in the controller.
            ACTION_OPEN_PREVIEW -> incoming = Incoming.Route(Routes.PREVIEW, ++seq)
            ACTION_OPEN_ROOM -> {
                i.getStringExtra(EXTRA_TV_ID)?.let { id -> if (controller.ui.value.tvs.any { it.tvId == id }) controller.selectTv(id) }
                incoming = Incoming.Route("home", ++seq)
            }
            else -> routeFor(i)?.let { incoming = Incoming.Route(it, ++seq) }
        }
    }

    private fun startTransfer(uri: Uri) {
        val type = contentResolver.getType(uri)
        val item = SharedItem(uri.toString(), type, null, null)
        if (!ShareIntake.isMedia(type)) { controller.notice("Choose a photo, video or audio file."); return }
        controller.setPendingShare(PendingShare.Files(listOf(item)))
        incoming = Incoming.Route(Routes.SOURCE, ++seq)
    }

    // ---- HostActions ----------------------------------------------------------------------------

    override fun startDiscovery() {
        if (!controller.ui.value.settings.nearbyDiscovery) return
        if (Build.VERSION.SDK_INT >= 37 && ContextCompat.checkSelfPermission(this, PERMISSION_LOCAL_NETWORK) != PackageManager.PERMISSION_GRANTED) {
            localNetworkPermission.launch(PERMISSION_LOCAL_NETWORK); return
        }
        discovery.refresh()
    }

    override fun stopDiscovery() = discovery.stop()

    override fun fixDiscoveryPermission() {
        if (!controller.ui.value.settings.nearbyDiscovery) { controller.setSetting("nearby_discovery", true); startDiscovery(); return }
        if (Build.VERSION.SDK_INT >= 37 && !shouldShowRequestPermissionRationale(PERMISSION_LOCAL_NETWORK) && localNetworkDenied.value) openAppSettings()
        else startDiscovery()
    }

    override fun openAppSettings() {
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
    }

    override fun pickPhoneMedia() = pickMedia.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
    override fun pickFile() = pickDocument.launch(arrayOf("video/*", "audio/*", "image/*"))

    override fun requestMirrorConsent() {
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else requestAudioThenConsent()
    }

    /** Android requires the audio permission to capture what the phone plays; the mirror screen says so first. */
    private fun requestAudioThenConsent() {
        val ui = controller.ui.value
        if (MirrorAudio.needsPermission(ui.settings.mirrorAudio, Build.VERSION.SDK_INT, ui.tvPlaysAudio, microphoneAllowed())) audioPermission.launch(Manifest.permission.RECORD_AUDIO)
        else launchMirrorConsent()
    }

    /** A fresh system consent every time; the result is used once by the service. */
    private fun launchMirrorConsent() {
        val mpm = getSystemService(MediaProjectionManager::class.java)
        mirrorConsent.launch(mpm.createScreenCaptureIntent())
    }

    override fun stopMirror() = MirrorService.stop(this)

    override fun clipboardText(): String? = runCatching {
        val cm = getSystemService(ClipboardManager::class.java)
        cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString()?.take(2048)
    }.getOrNull()

    override fun canPinShortcuts() = Shortcuts.canPin(this)
    override fun pinRemote() { Shortcuts.pinRemote(this) }
    override fun pinLink() { Shortcuts.pinLink(this) }
    override fun pinPreferredRoom() {
        val tv = controller.ui.value.tvs.firstOrNull { it.preferred } ?: controller.ui.value.activeTv
        if (tv != null) Shortcuts.pinRoom(this, tv) else controller.notice("Pair a TV first.")
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    override fun startRemoteSession() = RemoteSessionService.start(this)

    private fun microphoneAllowed() = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    // ---- the assistant --------------------------------------------------------------------------

    override fun allowMicrophone() = microphonePermission.launch(Manifest.permission.RECORD_AUDIO)
    /** Android is asked only after the person chose the microphone here: its grant may already be there for mirroring. */
    override fun voiceOptIn(on: Boolean) { controller.voice.voiceOptIn(on); if (on && !microphoneAllowed()) allowMicrophone() }
    override fun voicePress() = controller.voice.voicePress()
    override fun voiceRelease() = controller.voice.voiceRelease()
    override fun voiceCancel() = controller.voice.voiceCancel()
    override fun voiceSendText(text: String) = controller.voice.voiceSendText(text)
    override fun voiceSetDestination(destination: Destination) = controller.voice.voiceSetDestination(destination)
    override fun voiceMicPermission(granted: Boolean) = controller.voice.voiceMicPermission(granted)
    override fun voiceNewConversation() = controller.voice.voiceNewConversation()
    override fun voiceDismiss() = controller.voice.voiceDismiss()
    override fun voiceForeground(visible: Boolean) = controller.voice.voiceForeground(visible)

    companion object {
        const val ACTION_OPEN_REMOTE = "io.github.plasmabigscreensuite.couchloomcast.OPEN_REMOTE"
        const val ACTION_SEND_LINK = "io.github.plasmabigscreensuite.couchloomcast.SEND_LINK"
        const val ACTION_OPEN_ROOM = "io.github.plasmabigscreensuite.couchloomcast.OPEN_ROOM"
        const val ACTION_OPEN_MIRROR = "io.github.plasmabigscreensuite.couchloomcast.OPEN_MIRROR"
        const val ACTION_OPEN_SHARE = "io.github.plasmabigscreensuite.couchloomcast.OPEN_SHARE"
        const val ACTION_OPEN_PREVIEW = "io.github.plasmabigscreensuite.couchloomcast.OPEN_PREVIEW"
        const val EXTRA_TV_ID = "tv_id"
        const val PERMISSION_LOCAL_NETWORK = "android.permission.ACCESS_LOCAL_NETWORK"
    }
}
