package io.github.plasmabigscreensuite.couchloomcast.ui

import android.os.Build
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import io.github.plasmabigscreensuite.couchloomcast.app.AppController
import io.github.plasmabigscreensuite.couchloomcast.app.Connection
import io.github.plasmabigscreensuite.couchloomcast.app.MirrorUi
import io.github.plasmabigscreensuite.couchloomcast.core.MirrorProfile
import io.github.plasmabigscreensuite.couchloomcast.app.TransferUi
import io.github.plasmabigscreensuite.couchloomcast.core.CastProgress
import io.github.plasmabigscreensuite.couchloomcast.core.CastStage
import io.github.plasmabigscreensuite.couchloomcast.core.HistoryGroups
import io.github.plasmabigscreensuite.couchloomcast.core.OutgoingCommand
import io.github.plasmabigscreensuite.couchloomcast.core.PairTarget
import io.github.plasmabigscreensuite.couchloomcast.core.PairingQrParser
import io.github.plasmabigscreensuite.couchloomcast.core.PairingState
import io.github.plasmabigscreensuite.couchloomcast.core.PendingShare
import io.github.plasmabigscreensuite.couchloomcast.core.Positions
import io.github.plasmabigscreensuite.couchloomcast.core.Sizes
import io.github.plasmabigscreensuite.couchloomcast.core.StartTime
import io.github.plasmabigscreensuite.couchloomcast.core.Status
import io.github.plasmabigscreensuite.couchloomcast.core.parseInstant
import io.github.plasmabigscreensuite.couchloomcast.mirror.audio.MirrorAudio
import io.github.plasmabigscreensuite.couchloomcast.net.DiscoveredTv
import io.github.plasmabigscreensuite.couchloomcast.net.Discovery
import io.github.plasmabigscreensuite.couchloomcast.qr.QrScanScreen
import io.github.plasmabigscreensuite.couchloomcast.store.PairedTv
import io.github.plasmabigscreensuite.couchloomcast.ui.components.Dest
import io.github.plasmabigscreensuite.couchloomcast.ui.components.MicButton
import io.github.plasmabigscreensuite.couchloomcast.ui.components.MicTile
import io.github.plasmabigscreensuite.couchloomcast.ui.screens.*
import io.github.plasmabigscreensuite.couchloomcast.ui.theme.Cc
import io.github.plasmabigscreensuite.couchloomcast.update.UpdateControls
import io.github.plasmabigscreensuite.couchloomcast.update.UpdateText
import io.github.plasmabigscreensuite.couchloomcast.update.UpdateUi
import io.github.plasmabigscreensuite.couchloomcast.voice.VoiceActions
import io.github.plasmabigscreensuite.couchloomcast.voice.VoiceUi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** What only the Activity can do: system pickers, permission prompts, consent, clipboard, shortcuts. */
interface HostActions : VoiceActions {
    val version: String
    val discovered: StateFlow<List<DiscoveredTv>>
    val discoveryProblem: StateFlow<String?>
    val searching: StateFlow<Boolean>
    fun startDiscovery()
    fun stopDiscovery()
    fun fixDiscoveryPermission()
    fun openAppSettings()
    fun pickPhoneMedia()
    fun pickFile()
    fun requestMirrorConsent()
    fun stopMirror()
    fun clipboardText(): String?
    fun canPinShortcuts(): Boolean
    fun pinRemote()
    fun pinLink()
    fun pinPreferredRoom()
    fun startRemoteSession()
    /** Android's own question for the microphone, for the assistant. */
    fun allowMicrophone()
}

/** Something the Activity received: a share, or a shortcut that opens a screen. */
sealed interface Incoming {
    data class Share(val id: Long) : Incoming
    data class Route(val route: String, val id: Long) : Incoming
}

object Routes {
    const val WELCOME = "welcome"; const val FIND = "find"; const val SCAN = "scan"; const val ADDRESS = "address"
    const val PAIRING = "pairing"; const val PREVIEW = "preview"; const val LINK = "link"; const val CHOOSE_LINK = "choose_link"
    const val CHOOSE_TV = "choose_tv"; const val OVERRIDE = "override"; const val OFFLINE = "offline"; const val STATUS = "status"
    const val READY = "ready"; const val MUSIC = "music"; const val PHOTOS = "photos"; const val ALBUMS = "albums"; const val PICKER = "picker"
    const val TRANSFER = "transfer"; const val MIRROR = "mirror"; const val HISTORY = "history"; const val TVS = "tvs"; const val HELP = "help"
    const val TRUST = "trust"; const val SOURCE = "source"; const val UPDATES = "updates"; const val SHARE_TV = "share_tv"
    const val MIRROR_QUALITY = "mirror_quality"
}

private val NO_UPDATES = kotlinx.coroutines.flow.MutableStateFlow<UpdateUi?>(null)

@Composable
fun CouchloomNav(
    controller: AppController,
    host: HostActions,
    startRoute: String? = null,
    incoming: Incoming? = null,
    onIncomingHandled: () -> Unit = {},
    nav: NavHostController = rememberNavController(),
    /** The in-app updater (release builds); null hides the App updates row. */
    updates: UpdateControls? = null,
    /** The assistant's state. Its level changes many times a second, so it is kept away from the screens. */
    voiceState: StateFlow<VoiceUi> = controller.voice.ui,
) {
    val ui by remember(controller) { controller.ui.map { it.copy(voice = VoiceUi()) }.distinctUntilChanged() }
        .collectAsStateWithLifecycle(remember(controller) { controller.ui.value })
    val voice by remember(voiceState) { voiceState.map { it.copy(level = 0f) }.distinctUntilChanged() }
        .collectAsStateWithLifecycle(remember(voiceState) { voiceState.value.copy(level = 0f) })
    val voiceLevels = remember(voiceState) { voiceState.map { it.level } }
    val voicePanel = viewModel { VoicePanelState() }
    val update by (updates?.state ?: NO_UPDATES).collectAsStateWithLifecycle()
    val discovered by host.discovered.collectAsStateWithLifecycle()
    val problem by host.discoveryProblem.collectAsStateWithLifecycle()
    val searching by host.searching.collectAsStateWithLifecycle()
    val now by produceState(Instant.now()) { while (true) { value = Instant.now(); delay(1_000) } }
    val snack = remember { SnackbarHostState() }
    var confirmPowerOff by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    var textEntry by remember { mutableStateOf(false) }
    var historyOptions by remember { mutableStateOf<String?>(null) }
    var lastSent by remember { mutableStateOf<String?>(null) }
    var pairTarget by remember { mutableStateOf<PairTarget?>(null) }
    var scanError by remember { mutableStateOf<String?>(null) }
    var addressError by remember { mutableStateOf<String?>(null) }

    val start = startRoute ?: if (ui.tvs.isEmpty()) Routes.WELCOME else Dest.Home.route
    val tvName = ui.activeTv?.name ?: "your TV"
    val roomLine = RoomLine(tvName, when (ui.connection) {
        Connection.Online -> "Connected"; Connection.Connecting -> "Connecting…"; Connection.IdentityChanged -> "Identity changed"
        Connection.Revoked -> "Removed this phone"; is Connection.Offline -> "Offline"; Connection.None -> if (ui.tvs.isEmpty()) "Not paired" else "Not connected"
    }, ui.connection == Connection.Online)
    val np = ui.snapshot?.nowPlaying

    fun go(route: String) { nav.navigate(route) { launchSingleTop = true } }
    // A shortcut or notification opens the tab itself, not the screen last left open above it.
    fun openFromOutside(route: String) { nav.navigate(route) { popUpTo(Dest.Home.route); launchSingleTop = true } }
    fun tab(d: Dest) { nav.navigate(d.route) { popUpTo(Dest.Home.route) { saveState = true }; launchSingleTop = true; restoreState = true } }
    fun openNowPlaying() {
        val n = np ?: return
        when {
            n.media?.type?.startsWith("music") == true -> go(Routes.MUSIC)
            n.media?.type?.startsWith("immich") == true || ui.snapshot?.photos != null -> go(Routes.PHOTOS)
            n.status == Status.READY && n.media?.type in setOf("movie", "episode", "series") -> go(Routes.READY)
            else -> tab(Dest.Remote)
        }
    }
    fun routeShare(share: PendingShare?) {
        when (share) {
            is PendingShare.Links -> {
                val tv = ui.activeTvId ?: return go(Routes.FIND)
                if (share.links.size > 1) go(Routes.CHOOSE_LINK) else { controller.previewPendingLink(tv); go(Routes.PREVIEW) }
            }
            is PendingShare.Files -> go(Routes.SOURCE)
            null -> {}
        }
    }
    fun afterSend(cmd: OutgoingCommand) {
        lastSent = cmd.commandId
        when (cmd.phase) {
            OutgoingCommand.Phase.UNCERTAIN -> go(Routes.OFFLINE)
            OutgoingCommand.Phase.REJECTED -> controller.notice(cmd.result?.detail?.message ?: "The TV refused this cast.")
            else -> when (CastProgress.stage(cmd)) {
                CastStage.QUEUED -> { controller.notice("Added to the queue on ${cmd.tvName}."); tab(Dest.Queue) }
                CastStage.READY -> go(if (cmd.result?.detail?.shown == "search") Routes.STATUS else Routes.READY)
                CastStage.PLAYING -> { nav.popBackStack(Dest.Home.route, false); startRemoteIfAllowed(host, ui.settings.mediaControls) }
                // The TV has it and is not done, or it went wrong: the status screen follows it.
                else -> go(Routes.STATUS)
            }
        }
    }

    // Pairing approved: resume the pending share exactly once.
    LaunchedEffect(ui.pairing) {
        if (ui.pairing is PairingState.Approved) {
            val share = controller.takeApprovedShare()
            nav.navigate(Dest.Home.route) { popUpTo(0) { inclusive = true } }
            routeShare(share)
        }
    }
    LaunchedEffect(incoming) {
        when (incoming) {
            is Incoming.Share -> if (controller.ui.value.tvs.isEmpty()) go(Routes.FIND) else routeShare(controller.ui.value.pendingShare)
            is Incoming.Route -> if (controller.ui.value.tvs.isEmpty()) go(Routes.WELCOME)
                else if (incoming.route in Dest.entries.map { it.route }) openFromOutside(incoming.route) else go(incoming.route)
            null -> {}
        }
        if (incoming != null) onIncomingHandled()
    }
    LaunchedEffect(ui.notice) { ui.notice?.let { snack.showSnackbar(it); controller.notice(null) } }
    LaunchedEffect(ui.connection) {
        if (ui.connection == Connection.IdentityChanged || ui.connection == Connection.Revoked) go(Routes.TRUST)
    }
    val sent = ui.command(lastSent)
    // The TV can answer for a lost cast with or without a reconnect in between.
    LaunchedEffect(ui.connection, sent?.phase) {
        if (sent == null || ui.connection != Connection.Online || nav.currentDestination?.route != Routes.OFFLINE) return@LaunchedEffect
        if (sent.phase == OutgoingCommand.Phase.CONFIRMED) { nav.popBackStack(); afterSend(sent) }
        if (sent.phase == OutgoingCommand.Phase.NOT_RECEIVED) { controller.resendAfterReview(sent.commandId); nav.popBackStack() }
    }
    LaunchedEffect(np?.status, ui.settings.mediaControls) { if (np != null) startRemoteIfAllowed(host, ui.settings.mediaControls) }
    LaunchedEffect(ui.tvs) { if (ui.tvs.isNotEmpty() && nav.currentDestination?.route == Routes.WELCOME) nav.navigate(Dest.Home.route) { popUpTo(0) } }

    Box(Modifier.fillMaxSize()) {
        // Under the assistant's panel the screen can't be touched, so TalkBack doesn't offer it either.
        Box(if (voicePanel.open) Modifier.clearAndSetSemantics {} else Modifier) { NavHost(nav, startDestination = start) {
            composable(Routes.WELCOME) {
                WelcomeScreen(host.version, onFind = { go(Routes.FIND) }, onScan = { go(Routes.SCAN) }, onHelp = { go(Routes.HELP) })
            }
            composable(Routes.FIND) {
                DisposableEffect(Unit) { host.startDiscovery(); onDispose { host.stopDiscovery() } }
                FindTvScreen(
                    nearby = discovered.map { d -> NearbyTv(d.serviceName, d.name, if (ui.tvs.any { it.tvId == d.tvId }) "Paired" else "Ready to pair", ui.tvs.any { it.tvId == d.tvId }) },
                    searching = searching, discoveryProblem = problem,
                    onBack = { nav.popBackStack() }, onHelp = { go(Routes.HELP) }, onRefresh = host::startDiscovery,
                    onPick = { key ->
                        val d = discovered.firstOrNull { it.serviceName == key } ?: return@FindTvScreen
                        val t = PairTarget(d.tvId, d.name, d.host, d.port, expectedPin = null, fingerprint = d.fp)
                        pairTarget = t; controller.startPairing(t); go(Routes.PAIRING)
                    },
                    onScan = { go(Routes.SCAN) },
                    onCode = {
                        // A code is always scoped to one known receiver: the only one nearby, or one the person names.
                        val only = discovered.singleOrNull()
                        if (only != null) { val t = PairTarget(only.tvId, only.name, only.host, only.port, null, only.fp); pairTarget = t; controller.startPairing(t); go(Routes.PAIRING) }
                        else if (discovered.isEmpty()) go(Routes.ADDRESS)
                        else controller.notice("Choose your TV above first, then type its code.")
                    },
                    onAddress = { go(Routes.ADDRESS) },
                    onFixPermission = host::fixDiscoveryPermission,
                )
            }
            composable(Routes.ADDRESS) {
                AddressEntryScreen(error = addressError, onCancel = { nav.popBackStack() }, onSubmit = { raw ->
                    val (h, p) = parseHostPort(raw) ?: run { addressError = "Use an address like 192.168.1.20 or tv.home.arpa"; return@AddressEntryScreen }
                    addressError = null
                    val t = PairTarget(null, h, h, p, null); pairTarget = t; controller.startPairing(t); go(Routes.PAIRING)
                })
            }
            composable(Routes.SCAN) {
                QrScanScreen(error = scanError, onClose = { nav.popBackStack() }, onEnterCode = { go(Routes.FIND) }, onResult = { text ->
                    val qr = PairingQrParser.parse(text)
                    if (qr == null) { scanError = "That isn’t a Couchloom Cast pairing code. On the TV choose Pair a phone." }
                    else {
                        scanError = null
                        val d = discovered.firstOrNull { it.tvId == qr.tvId }
                        val t = PairTarget(qr.tvId, d?.name ?: "your TV", d?.host ?: qr.host, d?.port ?: qr.port ?: Discovery.DEFAULT_PORT, qr.pin, d?.fp, qr.offer)
                        pairTarget = t; controller.startPairing(t); go(Routes.PAIRING)
                    }
                })
            }
            composable(Routes.PAIRING) {
                val close = { controller.cancelPairing(); controller.resetPairing(); nav.popBackStack() }
                when (val s = ui.pairing) {
                    is PairingState.Contacting, is PairingState.Idle -> BusyScreen("Pair a phone", "Contacting ${pairTarget?.name ?: "the TV"}…") { close() }
                    is PairingState.Verify -> VerifyTvScreen(s.name, s.pin, s.hintMatched, "${s.target.host}:${s.target.port}",
                        onContinue = controller::confirmIdentity, onCancel = { close() })
                    is PairingState.NeedCode -> CodeEntryScreen(s.name, s.error, busy = false, onSubmit = controller::submitCode, onCancel = { close() })
                    is PairingState.Waiting -> {
                        val left = parseInstant(s.expiresAt)?.let { (it.epochSecond - now.epochSecond).coerceAtLeast(0) } ?: 0
                        PairingWaitScreen(deviceLabel(host), s.name, s.confirmCode, left, onCancel = { close() })
                    }
                    is PairingState.Approved -> BusyScreen("Pair a phone", "Approved. Connecting…") { close() }
                    is PairingState.Ended -> PairingProblemScreen(
                        title = "Not paired",
                        body = when (s.reason) {
                            PairingState.EndReason.DECLINED -> "Pairing was declined on ${s.name ?: "the TV"}. Nothing was shared."
                            PairingState.EndReason.EXPIRED -> "The code expired. Choose New code on the TV and try again."
                            PairingState.EndReason.CANCELED -> "Pairing canceled."
                            PairingState.EndReason.CLOSED -> "${s.name ?: "The TV"} isn’t accepting new phones right now. On the TV, open Pair a phone."
                            PairingState.EndReason.TOO_MANY_TRIES -> "Too many wrong codes. Choose New code on the TV and start again."
                            PairingState.EndReason.FAILED -> "Couldn’t reach the TV. Check that both are on the same Wi-Fi, or enter the TV’s address."
                        } + if (s.pendingShare != null) " Your shared item is still waiting." else "",
                        primary = "Try again", onPrimary = { pairTarget?.let { controller.startPairing(it) } }, onClose = { close() },
                    )
                    // The one state left. An `is` branch would make the when exhaustive, and its compiler-made fallback
                    // could never run.
                    else -> (s as PairingState.IdentityMismatch).let { m ->
                        PairingProblemScreen(
                            title = "Identity doesn’t match", warning = true,
                            body = "The device at ${m.target.host} didn’t prove it is ${m.target.name}. Nothing was sent. Scan the code on the TV again or check you’re on the right network.",
                            primary = "Scan again", onPrimary = { controller.resetPairing(); go(Routes.SCAN) }, onClose = { close() },
                        )
                    }
                }
            }
            composable(Dest.Home.route) {
                val recent = ui.history.items.filter { it.title != np?.media?.title }.take(1)
                val zone = ZoneId.systemDefault()
                DashboardScreen(roomLine, np, Positions.fraction(np, now), recent,
                    recentSubtitle = { r -> listOfNotNull(r.player, HistoryGroups.relativeDay(r, LocalDate.now(zone), zone)).joinToString("  ·  ") },
                    onRoom = { go(Routes.CHOOSE_TV) }, onHelp = { go(Routes.HELP) }, onNowPlaying = ::openNowPlaying,
                    onToggle = { controller.control(if (np?.status == Status.PLAYING) "pause" else "play") },
                    onLink = { go(Routes.LINK) }, onPhotos = { go(Routes.SOURCE) }, onFile = host::pickFile,
                    onViewAll = { go(Routes.HISTORY) }, onReplay = { controller.replay(it); go(Routes.PREVIEW) }, onDest = ::tab,
                    mic = VoiceWords.mic(voice, tvName)?.let { m -> { MicTile(m, voiceMicActions(voice, voicePanel, host), it) } })
            }
            composable(Dest.Remote.route) {
                val snap = ui.snapshot
                RemoteScreen(
                    RemoteModel(roomLine, np, Positions.current(np, now), snap?.you?.permissions?.remote ?: false,
                        snap?.textInput?.let { it.focused && it.authorized } ?: false, snap?.receiver?.cec?.tvPower ?: "unknown", snap?.you?.permissions?.wake ?: false),
                    onRoom = { go(Routes.CHOOSE_TV) }, onKey = controller::remoteKey, onControl = controller::control,
                    onText = { textEntry = true },
                    onPower = { if (snap?.receiver?.cec?.tvPower == "standby") controller.power(true) else confirmPowerOff = true },
                    onNowPlaying = ::openNowPlaying, onDest = ::tab,
                    mic = VoiceWords.mic(voice, tvName)?.let { m -> { MicButton(m, voiceMicActions(voice, voicePanel, host)) } })
            }
            composable(Dest.Queue.route) {
                val q = ui.queue
                QueueScreen(tvName, ui.snapshot?.queue?.contributors ?: 0, np, Positions.fraction(np, now), q?.items ?: emptyList(),
                    q?.pending?.itemId, q?.notice,
                    onToggle = { controller.control(if (np?.status == Status.PLAYING) "pause" else "play") }, onNowPlaying = ::openNowPlaying,
                    onMoveUp = controller::moveUp, onMoveDown = controller::moveDown,
                    onMoveTo = { id, to -> q?.items?.let { io.github.plasmabigscreensuite.couchloomcast.core.QueueOps.beforeForIndex(it, id, to) }?.let { controller.moveQueueItem(id, it.before) } },
                    onRemove = controller::removeQueueItem, onRetry = controller::retryQueueItem, onAddLink = { go(Routes.LINK) },
                    onPeople = { controller.notice(q?.items?.mapNotNull { it.sender?.name }?.distinct()?.takeIf { it.isNotEmpty() }?.joinToString(", ")?.let { "Added by $it" } ?: "No one yet") },
                    onDest = ::tab)
            }
            composable(Dest.More.route) {
                val others = ui.tvs.size - 1
                MoreScreen(
                    tvSummary = if (ui.tvs.isEmpty()) "None yet" else tvName + if (others > 0) " and $others more" else "",
                    privateSession = ui.settings.privateSession, mediaControls = ui.settings.mediaControls, nearbyDiscovery = ui.settings.nearbyDiscovery,
                    onTvs = { go(Routes.TVS) }, onHistory = { go(Routes.HISTORY) }, onMirror = { go(Routes.MIRROR) },
                    onPrivate = controller::setPrivateSession, onMediaControls = { controller.setSetting("media_controls", it) },
                    onNearby = { controller.setSetting("nearby_discovery", it) }, onSetup = { go(Routes.HELP) }, onSystemSettings = host::openAppSettings,
                    onDest = ::tab, updateSummary = update?.let { UpdateText.summary(it, now, ZoneId.systemDefault()) }, onUpdates = { go(Routes.UPDATES) },
                    quickShare = ui.settings.quickShare,
                    shareTvSummary = shareTvSummary(ui.tvs, ui.settings.shareTvId),
                    onQuickShare = controller::setQuickShareOn, onShareTv = { go(Routes.SHARE_TV) },
                    assistant = assistantSettings(voice, tvName)?.let { m -> { AssistantSection(m, host::voiceOptIn, host::voiceSetDestination, host::allowMicrophone) } })
            }
            composable(Routes.UPDATES) {
                val u = update ?: return@composable
                val c = updates ?: return@composable
                UpdatesScreen(u, UpdateText.checked(u.lastCheck, now, ZoneId.systemDefault()), onCheck = c::checkNow, onUpdate = c::updateNow,
                    onConfirm = c::confirmInstall, onAllow = c::allowInstalls, onAuto = c::setAuto, onWifiOnly = c::setWifiOnly,
                    onBack = { nav.popBackStack() })
            }
            composable(Routes.LINK) {
                LinkEntryScreen(roomLine, onRoom = { go(Routes.CHOOSE_TV) }, onPaste = host::clipboardText, onBack = { nav.popBackStack() },
                    onPreview = { url -> val tv = ui.activeTvId ?: return@LinkEntryScreen go(Routes.FIND); controller.previewLink(tv, url); go(Routes.PREVIEW) })
            }
            composable(Routes.CHOOSE_LINK) {
                val s = ui.pendingShare as? PendingShare.Links
                ChooseLinkScreen(s?.links?.map { it.url } ?: emptyList(), onClose = { controller.setPendingShare(null); nav.popBackStack() }, onPick = { i ->
                    controller.chooseLink(i); ui.activeTvId?.let { controller.previewPendingLink(it) }; nav.popBackStack(); go(Routes.PREVIEW)
                })
            }
            composable(Routes.PREVIEW) {
                val p = ui.preview
                if (p == null) { PopIfOnTop(nav, it); return@composable }
                val c = p.resolve?.candidates?.getOrNull(p.candidate)
                val problem = p.resolve?.problem?.takeIf { !p.choiceMade }
                PreviewScreen(
                    PreviewModel(p.tvName, c, c?.players?.firstOrNull { it.id == p.player }?.name, p.startTimeOn,
                        ui.snapshot?.you?.permissions?.interrupt ?: "ask", p.loading,
                        problem?.message ?: p.error?.takeIf { it != "offline" }, p.error == "offline", p.sending,
                        ambiguous = if (p.resolve?.ambiguous == true && !p.choiceMade) p.resolve.candidates.size else 0,
                        choices = if (problem != null) p.resolve?.candidates.orEmpty() else emptyList(),
                        playerProblem = c?.players?.firstOrNull { it.id == p.player }?.problem,
                        // A search the TV put first was no question, so the other matches are offered below it.
                        others = p.resolve?.takeIf { problem == null && !it.ambiguous && it.candidates.firstOrNull()?.media?.isSearch == true }
                            ?.candidates.orEmpty().withIndex().filter { it.index != p.candidate }),
                    onChoose = controller::chooseCandidate,
                    onClose = { controller.closePreview(); nav.popBackStack() }, onTv = { go(Routes.CHOOSE_TV) }, onPlayer = { go(Routes.OVERRIDE) },
                    onStartTime = controller::setStartTimeOn, onAction = { a -> controller.send(a) { afterSend(it) } },
                    onRetry = { controller.retryConnection(); p.link?.let { controller.previewLink(p.tvId, it.url) } },
                )
            }
            composable(Routes.CHOOSE_TV) {
                ChooseTvScreen(ui.tvs.map { t ->
                    TvChoice(t.tvId, t.name, when {
                        t.revoked -> "Removed this phone"; t.identityChanged -> "Needs pairing again"
                        t.tvId == ui.activeTvId && ui.connection == Connection.Online -> "Connected" + if (t.preferred) "  ·  Preferred" else ""
                        t.preferred -> "Preferred"; else -> "Paired"
                    }, t.tvId == (ui.preview?.tvId ?: ui.activeTvId), t.tvId == ui.activeTvId && ui.connection == Connection.Online)
                }, onPick = { id ->
                    val p = ui.preview
                    controller.selectTv(id)
                    // Changing the TV of a preview resolves again for that TV with a new command id.
                    if (p != null && p.tvId != id) p.link?.let { controller.previewLink(id, it.url) }
                    nav.popBackStack()
                }, onPairAnother = { go(Routes.FIND) }, onClose = { nav.popBackStack() })
            }
            composable(Routes.OVERRIDE) {
                val p = ui.preview; val c = p?.resolve?.candidates?.getOrNull(p.candidate)
                if (p == null || c == null) { PopIfOnTop(nav, it); return@composable }
                var sel by remember { mutableStateOf(p.player) }
                var remember by remember { mutableStateOf(p.rememberPlayer) }
                PlayerOverrideScreen(c.media, p.tvName, c.players, sel, remember, canRemember = ui.snapshot?.you?.permissions?.interrupt == "play_now",
                    typeLabel = c.media.source ?: c.media.type, onSelect = { sel = it }, onRemember = { remember = it },
                    onUse = { sel?.let { controller.setPreviewPlayer(it, remember) }; nav.popBackStack() }, onBack = { nav.popBackStack() })
            }
            composable(Routes.OFFLINE) {
                val c = ui.commands.lastOrNull { it.commandId == lastSent } ?: ui.uncertain
                val p = ui.preview
                val title = c?.title ?: p?.resolve?.candidates?.getOrNull(p.candidate)?.media?.title
                val st = c?.body?.startTime ?: p?.resolve?.candidates?.getOrNull(p.candidate)?.startTime
                OfflineScreen(c?.tvName ?: tvName,
                    title?.let { PendingCastLine(it, c?.artwork, (if (c?.phase == OutgoingCommand.Phase.UNCERTAIN || c?.phase == OutgoingCommand.Phase.NOT_RECEIVED) "Not confirmed" else "Not sent") +
                        (st?.let { s -> "  ·  Start at ${StartTime.format(s)}" } ?: "")) },
                    checking = ui.connection == Connection.Connecting,
                    onRetry = controller::retryConnection, onChooseTv = { go(Routes.CHOOSE_TV) }, onClose = { nav.popBackStack() })
            }
            composable(Routes.STATUS) {
                val c = sent
                if (c == null) { PopIfOnTop(nav, it); return@composable }
                val entry = it
                val stage = CastProgress.stage(c)
                // Once the TV has it open, the screen for that state takes over.
                LaunchedEffect(stage) {
                    val arrived = stage == CastStage.PLAYING || (stage == CastStage.READY && c.result?.detail?.shown != "search")
                    if (arrived && nav.currentBackStackEntry?.id == entry.id) { nav.popBackStack(); afterSend(c) }
                }
                CommandStatusScreen(c, onDone = { nav.popBackStack(Dest.Home.route, false) }, onQueueInstead = { controller.requestToQueue(c.commandId) },
                    onCancel = { controller.cancelRequest(c.commandId) }, onShow = { controller.showOnTv(c.commandId) })
            }
            composable(Routes.READY) {
                val media = np?.takeIf { it.status == Status.READY }?.media ?: ui.commands.lastOrNull { it.commandId == lastSent }?.let {
                    io.github.plasmabigscreensuite.couchloomcast.core.Media("movie", title = it.title, artwork = it.artwork) }
                if (media == null) { PopIfOnTop(nav, it); return@composable }
                ReadyInAppScreen(media, tvName, np?.player?.name ?: "Stremio TV", onRemote = { tab(Dest.Remote) },
                    onAnotherMatch = { controller.notice("Choose the match on the TV, or share the link again.") }, onClose = { nav.popBackStack() })
            }
            composable(Routes.MUSIC) {
                val n = np
                if (n == null) { PopIfOnTop(nav, it); return@composable }
                MusicScreen(tvName, n, Positions.current(n, now), onControl = controller::control, onQueue = { tab(Dest.Queue) }, onClose = { nav.popBackStack() })
            }
            composable(Routes.PHOTOS) {
                val ph = ui.snapshot?.photos
                if (ph == null) { PopIfOnTop(nav, it); return@composable }
                PhotoControlsScreen(tvName, ph, showLocation = ui.snapshot?.you?.permissions?.privateAlbums == true,
                    onControl = { a, i -> controller.photos(a, i) }, onOptions = { controller.notice("Slideshow options are on the TV for now.") },
                    onClose = { nav.popBackStack() })
            }
            composable(Routes.SOURCE) {
                SourcePickerScreen(
                    pendingFiles = (ui.pendingShare as? PendingShare.Files)?.items?.size ?: 0,
                    onPhone = host::pickPhoneMedia, onImmich = { controller.loadAlbums(); go(Routes.ALBUMS) },
                    onSendPending = {
                        val f = (ui.pendingShare as? PendingShare.Files)?.items?.firstOrNull() ?: return@SourcePickerScreen
                        val rest = (ui.pendingShare as PendingShare.Files).items.drop(1)
                        controller.setPendingShare(if (rest.isEmpty()) null else PendingShare.Files(rest))
                        controller.startTransfer(f); go(Routes.TRANSFER)
                    },
                    onBack = { nav.popBackStack() })
            }
            composable(Routes.ALBUMS) {
                AlbumsScreen(ui.immich.albums, ui.immich.loading, ui.immich.error, onOpen = { controller.openAlbum(it); go(Routes.PICKER) }, onBack = { nav.popBackStack() })
            }
            composable(Routes.PICKER) {
                val im = ui.immich
                val kinds = im.items.associate { it.assetId to it.kind }
                val plan = io.github.plasmabigscreensuite.couchloomcast.core.ImmichSelection.plan(im.items.map { it.assetId }, im.selected, kinds)
                val primary = controller.primaryFor(listOf("play_now", "ask", "queue"))
                ImmichPickerScreen(im.albumTitle, im.items, im.selected, im.live,
                    plan?.label?.let { if (primary?.action == "ask") it.replaceFirst("Show", "Ask to show") else it },
                    onToggle = controller::toggleAsset, onSelectAll = controller::selectAll, onLive = controller::setLive,
                    onSend = { controller.previewSelection(); go(Routes.PREVIEW) }, onWholeAlbum = { controller.previewWholeAlbum(); go(Routes.PREVIEW) },
                    onBack = { nav.popBackStack() })
            }
            composable(Routes.TRANSFER) {
                val t = ui.transfer
                if (t == null) { PopIfOnTop(nav, it); return@composable }
                LaunchedEffect(t.phase) { if (t.phase == TransferUi.Phase.READY && ui.preview != null) go(Routes.PREVIEW) }
                TransferScreen(
                    TransferModel(roomLine, t.name, kindOf(t.item.mimeType), if (t.size > 0) Sizes.human(t.size) else "Unknown size", t.percent,
                        t.phase.name.lowercase(), t.message, null, null),
                    onRoom = { go(Routes.CHOOSE_TV) }, onCancel = controller::cancelTransfer, onRetry = controller::retryTransfer,
                    onDone = { controller.clearTransfer(); nav.popBackStack() }, onBack = { if (t.phase == TransferUi.Phase.SENDING) controller.cancelTransfer(); nav.popBackStack() })
            }
            composable(Routes.MIRROR) {
                LaunchedEffect(ui.activeTvId, ui.connection) { controller.checkTvAudio() }
                var details by rememberSaveable { mutableStateOf(false) }
                // Measured only while this is on screen: not with the app in the background.
                LifecycleStartEffect(details) {
                    controller.showMirrorDetails(details)
                    onStopOrDispose { controller.showMirrorDetails(false) }
                }
                MirrorScreen(tvName, ui.mirror.phase.name.lowercase().let { if (it == "awaiting_consent") "idle" else it }, ui.mirror.message,
                    onContinue = { controller.mirrorPhase(MirrorUi.Phase.AWAITING_CONSENT); host.requestMirrorConsent() },
                    onStop = host::stopMirror, onClose = { nav.popBackStack() },
                    profile = MirrorProfile.of(ui.settings.mirrorProfile), quality = ui.mirror.quality, onQuality = { go(Routes.MIRROR_QUALITY) },
                    detailsOpen = details, details = ui.mirror.details, onDetails = { details = it },
                    audio = MirrorAudio.switch(Build.VERSION.SDK_INT, ui.settings.mirrorAudio, ui.tvPlaysAudio, ui.mirrorAudio.included, ui.mirrorAudio.note, ui.snapshot?.mirror?.audio),
                    onAudio = { controller.setSetting("mirror_audio", it) })
            }
            composable(Routes.MIRROR_QUALITY) {
                MirrorQualityScreen(MirrorProfile.of(ui.settings.mirrorProfile), onPick = { controller.setMirrorProfile(it); nav.popBackStack() },
                    onBack = { nav.popBackStack() })
            }
            composable(Routes.HISTORY) {
                val zone = ZoneId.systemDefault()
                LaunchedEffect(ui.activeTvId) { controller.loadHistory() }
                HistoryScreen(HistoryGroups.group(ui.history.items, LocalDate.now(zone), zone), { HistoryGroups.time(it, zone) }, ui.settings.privateSession,
                    historyAvailable = ui.history.enabled,
                    onPrivate = controller::setPrivateSession, onReplay = { controller.replay(it); go(Routes.PREVIEW) },
                    onOptions = { historyOptions = it }, onClearAll = { confirmClear = true }, onBack = { nav.popBackStack() })
            }
            composable(Routes.TVS) {
                val rows = ui.tvs.map { t ->
                    TvRowModel(t.tvId, t.name, when {
                        t.revoked -> "Removed this phone"; t.identityChanged -> "Identity changed · pair again"
                        t.tvId == ui.activeTvId && ui.connection == Connection.Online -> "Connected" + if (t.preferred) "  ·  Preferred TV" else ""
                        t.tvId == ui.activeTvId -> "Offline"
                        discovered.any { it.tvId == t.tvId } -> "Online"
                        else -> if (t.preferred) "Preferred TV" else "Paired"
                    }, t.tvId == ui.activeTvId, t.preferred, t.revoked || t.identityChanged)
                }
                YourTvsScreen(rows, rows.firstOrNull { it.active }, wakeOnCast = ui.snapshot?.you?.permissions?.wake == true,
                    canWake = ui.snapshot?.you?.permissions?.wake == true,
                    onSelect = controller::selectTv, onPlayers = { controller.notice("Default players are chosen on the TV or with Always use this app.") },
                    onWake = { controller.notice("Wake is granted on the TV under Phone permissions.") },
                    onPreferred = { on -> ui.activeTvId?.let { if (on) controller.setPreferred(it) } },
                    onForget = { controller.forget(it) }, onPair = { go(Routes.FIND) }, onBack = { nav.popBackStack() })
            }
            composable(Routes.SHARE_TV) {
                ShareTvScreen(ui.tvs.map { t -> TvChoice(t.tvId, t.name, if (t.revoked || t.identityChanged) "Needs pairing again" else "Paired",
                    t.tvId == ui.settings.shareTvId, false) }, askEachTime = ui.tvs.none { it.tvId == ui.settings.shareTvId },
                    onPick = { controller.setShareTv(it); nav.popBackStack() }, onBack = { nav.popBackStack() })
            }
            composable(Routes.HELP) {
                SetupHelpScreen(host.version, host.canPinShortcuts(), onPinRemote = host::pinRemote, onPinLink = host::pinLink,
                    onPinRoom = host::pinPreferredRoom, onBack = { nav.popBackStack() })
            }
            composable(Routes.TRUST) {
                val tv = ui.activeTv
                TvTrustScreen(tv?.name ?: "This TV", ui.connection == Connection.Revoked,
                    onRepair = { tv?.let { controller.forget(it.tvId) }; go(Routes.FIND) },
                    onForget = { tv?.let { controller.forget(it.tvId) }; nav.popBackStack() }, onClose = { nav.popBackStack() })
            }
        }
        }
        VoicePanelHost(voice, voiceLevels, tvName, voicePanel, host, controller::notice)
        SnackbarHost(snack, Modifier.align(Alignment.BottomCenter).padding(bottom = 96.dp))
    }

    if (confirmPowerOff) AlertDialog(onDismissRequest = { confirmPowerOff = false }, containerColor = Cc.Raised,
        title = { Text("Turn off $tvName?") }, text = { Text("Whatever is playing stops. You can turn it on again from here if this phone may wake the TV.") },
        confirmButton = { TextButton({ confirmPowerOff = false; controller.power(false) }) { Text("Turn off") } },
        dismissButton = { TextButton({ confirmPowerOff = false }) { Text("Cancel") } })
    if (confirmClear) AlertDialog(onDismissRequest = { confirmClear = false }, containerColor = Cc.Raised,
        title = { Text("Clear cast history?") }, text = { Text("This removes every item in your history on $tvName. It can’t be undone.") },
        confirmButton = { TextButton({ confirmClear = false; controller.clearHistory() }) { Text("Clear all") } },
        dismissButton = { TextButton({ confirmClear = false }) { Text("Cancel") } })
    historyOptions?.let { id ->
        val row = ui.history.items.firstOrNull { it.historyId == id }
        AlertDialog(onDismissRequest = { historyOptions = null }, containerColor = Cc.Raised, title = { Text(row?.title ?: "Cast") },
            text = { Text("Replay opens a preview first. Remove deletes it from history on $tvName.") },
            confirmButton = { TextButton({ historyOptions = null; controller.replay(id); go(Routes.PREVIEW) }) { Text("Replay") } },
            dismissButton = { TextButton({ historyOptions = null; controller.deleteHistory(id) }) { Text("Remove") } })
    }
    if (textEntry) {
        var text by remember { mutableStateOf("") }
        AlertDialog(onDismissRequest = { textEntry = false }, containerColor = Cc.Raised,
            title = { Text(ui.snapshot?.textInput?.label ?: "Type on TV") },
            text = { OutlinedTextField(text, { text = it.take(512) }, singleLine = true, colors = fieldColors()) },
            confirmButton = { TextButton({ textEntry = false; controller.remoteText(text) }) { Text("Send") } },
            dismissButton = { TextButton({ textEntry = false }) { Text("Cancel") } })
    }
}

/** The default TV for sharing in words, or null when there is nothing to choose: one TV, and no other one set. */
private fun shareTvSummary(tvs: List<PairedTv>, shareTvId: String?): String? {
    val tv = tvs.firstOrNull { it.tvId == shareTvId }
    return when {
        shareTvId != null && tv == null -> "The TV you chose is no longer paired"
        tvs.size > 1 -> tv?.name ?: "Ask each time"
        else -> null
    }
}

private fun startRemoteIfAllowed(host: HostActions, on: Boolean) { if (on) host.startRemoteSession() }

private fun deviceLabel(host: HostActions): String = (host as? DeviceNamed)?.deviceName ?: "this phone"

interface DeviceNamed { val deviceName: String }

fun kindOf(mime: String?): String = when {
    mime == null -> "File"
    mime.startsWith("video/") -> "Video"
    mime.startsWith("audio/") -> "Audio"
    mime.startsWith("image/") -> "Photo"
    else -> "File"
}

/** Accepts `host`, `host:port`, `[v6]:port`. Default port 8771. */
fun parseHostPort(raw: String): Pair<String, Int>? {
    val s = raw.trim().removePrefix("https://").removePrefix("http://").substringBefore('/')
    if (s.isEmpty() || s.length > 253) return null
    val m6 = Regex("""^\[([0-9a-fA-F:]+)](?::(\d{1,5}))?$""").matchEntire(s)
    if (m6 != null) return m6.groupValues[1] to (m6.groupValues[2].toIntOrNull()?.takeIf { it in 1..65535 } ?: Discovery.DEFAULT_PORT)
    val parts = s.split(':')
    if (parts.size > 2) return null
    val host = parts[0]
    if (!Regex("""^[A-Za-z0-9.-]+$""").matches(host) || host.startsWith('.') || host.startsWith('-')) return null
    val port = if (parts.size == 2) parts[1].toIntOrNull()?.takeIf { it in 1..65535 } ?: return null else Discovery.DEFAULT_PORT
    return host to port
}

/** Leaves a screen whose data has gone, but only while it is on top: during an exit transition the entry below is already current. */
@Composable
private fun PopIfOnTop(nav: NavHostController, entry: NavBackStackEntry) =
    LaunchedEffect(Unit) { if (nav.currentBackStackEntry?.id == entry.id) nav.popBackStack() }
