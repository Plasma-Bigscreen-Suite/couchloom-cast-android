package io.github.plasmabigscreensuite.couchloomcast.app

import io.github.plasmabigscreensuite.couchloomcast.core.ActionLabels
import io.github.plasmabigscreensuite.couchloomcast.core.CastProgress
import io.github.plasmabigscreensuite.couchloomcast.core.CastStage
import io.github.plasmabigscreensuite.couchloomcast.core.CommandBody
import io.github.plasmabigscreensuite.couchloomcast.core.CommandIds
import io.github.plasmabigscreensuite.couchloomcast.core.CommandReconciler
import io.github.plasmabigscreensuite.couchloomcast.core.EncoderAbility
import io.github.plasmabigscreensuite.couchloomcast.core.Folded
import io.github.plasmabigscreensuite.couchloomcast.core.LookupOutcome
import io.github.plasmabigscreensuite.couchloomcast.core.MirrorDetails
import io.github.plasmabigscreensuite.couchloomcast.core.MirrorPlan
import io.github.plasmabigscreensuite.couchloomcast.core.MirrorPresence
import io.github.plasmabigscreensuite.couchloomcast.core.MirrorProfile
import io.github.plasmabigscreensuite.couchloomcast.core.MirrorSample
import io.github.plasmabigscreensuite.couchloomcast.core.OutgoingCommand
import io.github.plasmabigscreensuite.couchloomcast.core.MediaApp
import io.github.plasmabigscreensuite.couchloomcast.core.PROTOCOL_VERSION
import io.github.plasmabigscreensuite.couchloomcast.core.BoundCode
import io.github.plasmabigscreensuite.couchloomcast.core.MirrorCapabilities
import io.github.plasmabigscreensuite.couchloomcast.core.PairStartBody
import io.github.plasmabigscreensuite.couchloomcast.core.PairTarget
import io.github.plasmabigscreensuite.couchloomcast.core.PairingCode
import io.github.plasmabigscreensuite.couchloomcast.core.PairingEvent
import io.github.plasmabigscreensuite.couchloomcast.core.PairingMachine
import io.github.plasmabigscreensuite.couchloomcast.core.PairingState
import io.github.plasmabigscreensuite.couchloomcast.core.PendingShare
import io.github.plasmabigscreensuite.couchloomcast.core.Pin
import io.github.plasmabigscreensuite.couchloomcast.core.QuickShare
import io.github.plasmabigscreensuite.couchloomcast.core.Queue
import io.github.plasmabigscreensuite.couchloomcast.core.QueueOps
import io.github.plasmabigscreensuite.couchloomcast.core.QueueView
import io.github.plasmabigscreensuite.couchloomcast.core.Reconciliation
import io.github.plasmabigscreensuite.couchloomcast.core.SharedItem
import io.github.plasmabigscreensuite.couchloomcast.core.Snapshot
import io.github.plasmabigscreensuite.couchloomcast.core.SnapshotReducer
import io.github.plasmabigscreensuite.couchloomcast.core.Status
import io.github.plasmabigscreensuite.couchloomcast.core.WireJson
import io.github.plasmabigscreensuite.couchloomcast.net.ApiException
import io.github.plasmabigscreensuite.couchloomcast.net.ReceiverApi
import io.github.plasmabigscreensuite.couchloomcast.net.Endpoint
import io.github.plasmabigscreensuite.couchloomcast.net.MirrorOptions
import io.github.plasmabigscreensuite.couchloomcast.net.PinMismatchException
import io.github.plasmabigscreensuite.couchloomcast.net.StreamMessage
import io.github.plasmabigscreensuite.couchloomcast.net.staleRevision
import io.github.plasmabigscreensuite.couchloomcast.net.UnreadableAnswerException
import io.github.plasmabigscreensuite.couchloomcast.store.PairedTv
import io.github.plasmabigscreensuite.couchloomcast.store.Settings
import io.github.plasmabigscreensuite.couchloomcast.store.TvStore
import io.github.plasmabigscreensuite.couchloomcast.transfer.SourceReader
import io.github.plasmabigscreensuite.couchloomcast.transfer.TransferUploader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.WebSocket
import java.io.IOException
import java.security.SecureRandom
import java.util.Base64
import javax.net.ssl.SSLException

/**
 * Owns the phone's view of its TVs. One events socket at a time, to the active TV, and only while
 * something visible needs it (an activity, the media notification or a mirror session).
 */
class AppController(
    private val scope: CoroutineScope,
    private val store: TvStore,
    private val settings: Settings,
    private val reader: SourceReader,
    private val deviceName: () -> String,
    private val apiFactory: (Endpoint, (String) -> Unit) -> ReceiverApi,
) {
    private val _ui = MutableStateFlow(AppUi(tvs = store.tvs.value, settings = settings.values.value,
        activeTvId = (store.tvs.value.firstOrNull { it.preferred } ?: store.tvs.value.firstOrNull())?.tvId))
    val ui: StateFlow<AppUi> = _ui.asStateFlow()

    private val _signals = MutableSharedFlow<JsonObject>(extraBufferCapacity = 64)
    /** mirror_signal messages from the TV, for the mirror transport. */
    val mirrorSignals: SharedFlow<JsonObject> = _signals

    private var socketJob: Job? = null
    private var socket: WebSocket? = null
    private var api: ReceiverApi? = null
    /** Who needs the connection now. Named, not counted: nobody can let go of another's hold, or of its own twice. */
    private val holders = mutableSetOf<Any>()
    /**
     * The last holder let go since the connection was last begun. Android cuts the network of an app without a
     * visible screen or a running service after some seconds, so a try from before says nothing about now.
     */
    private var leftSince = false
    private var idleJob: Job? = null
    private var pairJob: Job? = null
    private var pairApi: ReceiverApi? = null
    private var transferJob: Job? = null

    init {
        scope.launch { store.tvs.collect { list -> _ui.update { it.copy(tvs = list) } } }
        scope.launch { settings.values.collect { v -> _ui.update { it.copy(settings = v) } } }
    }

    // ---- lifecycle: connect only while visible -------------------------------------------------

    /** [holder] needs the connection until it calls [release]. */
    fun acquire(holder: Any) {
        holders += holder
        idleJob?.cancel()
        if (socketJob?.isActive != true || (leftSince && _ui.value.connection != Connection.Online)) retryConnection()
    }

    /** Without a hold of [holder]'s this does nothing. */
    fun release(holder: Any) {
        if (holders.remove(holder) && holders.isEmpty()) {
            leftSince = true
            idleJob?.cancel()
            idleJob = scope.launch { delay(15_000); if (holders.isEmpty()) disconnect() }
        }
    }

    /**
     * Why an app update must wait, said as "… when <reason>", or null when it may install now. An
     * install replaces the process, so never during mirroring or a transfer, and an automatic one
     * never while the app is in use (on screen, or its media controls or mirroring hold the TV).
     */
    fun updateBlocker(manual: Boolean): String? {
        val u = _ui.value
        return when {
            u.mirror.phase in setOf(MirrorUi.Phase.AWAITING_CONSENT, MirrorUi.Phase.CONNECTING, MirrorUi.Phase.LIVE) -> "screen mirroring stops"
            u.transfer?.phase in setOf(TransferUi.Phase.PREPARING, TransferUi.Phase.SENDING, TransferUi.Phase.VALIDATING) -> "the file transfer finishes"
            !manual && holders.isNotEmpty() -> "the app isn’t in use"
            else -> null
        }
    }

    fun selectTv(tvId: String) {
        if (_ui.value.activeTvId == tvId && _ui.value.connection == Connection.Online) return
        disconnect()
        _ui.update { it.copy(activeTvId = tvId, snapshot = null, queue = null, history = HistoryUi()) }
        connect()
    }

    fun retryConnection() { disconnect(); connect() }

    private fun disconnect() {
        socketJob?.cancel(); socketJob = null; socket = null; api = null
        _ui.update { it.copy(connection = Connection.None) }
    }

    private fun connect() {
        leftSince = false
        val tv = _ui.value.activeTv ?: run { _ui.update { it.copy(connection = Connection.None) }; return }
        if (tv.identityChanged) { _ui.update { it.copy(connection = Connection.IdentityChanged) }; return }
        if (tv.revoked) { _ui.update { it.copy(connection = Connection.Revoked) }; return }
        val token = store.token(tv) ?: run { _ui.update { it.copy(connection = Connection.Revoked) }; return }
        val a = apiFactory(Endpoint(tv.host, tv.port, tv.pin, token)) {}
        api = a
        socketJob?.cancel()
        socketJob = scope.launch {
            var backoff = 1_000L
            // Ends by cancellation (disconnect, revocation or a changed identity), or when nobody needs it any more.
            while (true) {
                _ui.update { it.copy(connection = Connection.Connecting) }
                var closedReason = "The TV didn’t answer."
                var late: Job? = null
                try {
                    a.events().collect { msg -> onStream(tv, a, msg); if (msg is StreamMessage.SnapshotMsg) backoff = 1_000L
                        if (msg is StreamMessage.Opened) late = launch { giveUpWithoutState() }
                        if (msg is StreamMessage.Closed) closedReason = describe(msg) }
                } catch (e: CancellationException) { throw e } catch (e: Exception) { closedReason = e.message ?: closedReason }
                late?.cancel()
                socket = null
                when (_ui.value.connection) {
                    Connection.IdentityChanged, Connection.Revoked -> return@launch
                    else -> {}
                }
                markInFlightUncertain()
                _ui.update { it.copy(connection = Connection.Offline(closedReason)) }
                delay(backoff)
                if (holders.isEmpty()) return@launch
                backoff = (backoff * 2).coerceAtMost(30_000)
            }
        }
    }

    /** An open connection whose state never came, or couldn't be read, is none: say so, then connect anew. */
    private suspend fun giveUpWithoutState() {
        delay(STATE_WAIT_MS)
        if (_ui.value.connection != Connection.Connecting) return
        _ui.update { it.copy(connection = Connection.Offline("The TV’s state couldn’t be read.")) }
        delay(STATE_RETRY_MS)
        retryConnection()
    }

    private fun describe(c: StreamMessage.Closed): String {
        val f = c.failure
        return when {
            f.isPinMismatch() -> "identity"
            c.code == 401 || c.code == 403 -> "unauthorized"
            else -> "The TV didn’t answer."
        }
    }

    /** OkHttp reports a failed route with earlier attempts attached as suppressed exceptions, so both are searched. */
    private fun Throwable?.isPinMismatch(): Boolean {
        val seen = HashSet<Throwable>()
        fun find(t: Throwable?): Boolean = t != null && seen.add(t) && (t is PinMismatchException || find(t.cause) || t.suppressed.any(::find))
        return find(this)
    }

    private suspend fun onStream(tv: PairedTv, a: ReceiverApi, msg: StreamMessage) {
        when (msg) {
            is StreamMessage.Opened -> socket = msg.socket
            is StreamMessage.SnapshotMsg -> adoptSnapshot(tv, a, msg.snapshot)
            is StreamMessage.Event -> {
                val f = when {
                    socket == null || _ui.value.connection != Connection.Connecting -> SnapshotReducer.fold(_ui.value.snapshot ?: return, msg.envelope)
                    msg.envelope.event == "revoked" -> Folded.Revoked
                    // The state this connection began with couldn't be read; the TV may have one by now that can.
                    else -> Folded.NeedSnapshot
                }
                when (f) {
                    is Folded.Updated -> setSnapshot(f.snapshot)
                    is Folded.Command -> {
                        setSnapshot(f.snapshot)
                        commands { CommandReconciler.onEvent(it, f.commandId, f.status, f.detail, f.snapshot.revision) }
                    }
                    Folded.NeedSnapshot -> runCatching { a.state() }.onSuccess { adoptSnapshot(tv, a, it) }
                    Folded.Revoked -> onRevoked(tv)
                    Folded.Ignored -> {}
                }
            }
            is StreamMessage.MirrorSignal -> _signals.tryEmit(msg.raw)
            is StreamMessage.Closed -> {
                if (msg.failure.isPinMismatch()) {
                    store.markIdentityChanged(tv.tvId)
                    _ui.update { it.copy(connection = Connection.IdentityChanged) }
                    socketJob?.cancel()
                } else if (msg.code == 401) {
                    onRevoked(tv)
                }
            }
        }
    }

    private fun onRevoked(tv: PairedTv) {
        store.markRevoked(tv.tvId)
        _ui.update { it.copy(connection = Connection.Revoked, snapshot = null, queue = null) }
        socketJob?.cancel()
    }

    private suspend fun adoptSnapshot(tv: PairedTv, a: ReceiverApi, snap: Snapshot) {
        if (snap.tv.id != tv.tvId) {
            // A different receiver answered at this address with the pinned key: refuse to treat it as this TV.
            store.markIdentityChanged(tv.tvId)
            _ui.update { it.copy(connection = Connection.IdentityChanged) }
            socketJob?.cancel(); return
        }
        if (snap.protocol != PROTOCOL_VERSION) {
            _ui.update { it.copy(connection = Connection.Offline("This TV speaks a newer Couchloom Cast protocol. Update the app.")) }
            return
        }
        if (snap.tv.name != tv.name) store.update(tv.tvId) { it.copy(name = snap.tv.name) }
        setSnapshot(snap)
        _ui.update { it.copy(connection = Connection.Online) }
        reconcile(tv, a)
        loadHistory()
    }

    private fun setSnapshot(sent: Snapshot) {
        _ui.update { u ->
            // A queue this app can't read isn't an empty one: the last known stays, without edits.
            val s = if (!sent.queue.unread) sent else sent.copy(queue = (u.snapshot?.queue ?: Queue()).copy(items = QueueOps.locked(u.queue?.server.orEmpty())))
            val q = u.queue?.onServer(s.queue.items, s.revision) ?: QueueView(s.queue.items, s.revision)
            u.copy(snapshot = s, queue = q)
        }
    }

    // ---- command reliability ---------------------------------------------------------------------

    /** Changes every command of the journal with [f]. */
    private fun commands(f: (OutgoingCommand) -> OutgoingCommand) = _ui.update { u -> u.copy(commands = u.commands.map(f)) }

    private fun markInFlightUncertain() = commands {
        val c = CommandReconciler.newConnection(it)
        if (c.phase == OutgoingCommand.Phase.SENDING) c.copy(phase = OutgoingCommand.Phase.UNCERTAIN) else c
    }

    /**
     * After every fresh snapshot: ask the TV about anything we are unsure of, and about casts it had not
     * finished opening, because what it said about them meanwhile is lost. Never resend here.
     */
    private suspend fun reconcile(tv: PairedTv, a: ReceiverApi) {
        for (cmd in _ui.value.commands.filter { it.phase != OutgoingCommand.Phase.SENDING && CastProgress.stage(it).let { s -> s.pending || s == CastStage.UNCONFIRMED } }) {
            val r = lookUp(cmd, tv.tvId, a)
            // The share sheet says it itself.
            if (r is Reconciliation.Known && cmd.phase == OutgoingCommand.Phase.UNCERTAIN && _ui.value.quick?.commandId != cmd.commandId) {
                notice("Your cast reached ${tv.name}.")
            }
        }
    }

    /** Asks the TV [tvId] what became of [cmd] and records it. */
    private suspend fun lookUp(cmd: OutgoingCommand, tvId: String?, a: ReceiverApi): Reconciliation {
        val lookup = try {
            LookupOutcome.Found(a.commandStatus(cmd.commandId))
        } catch (e: ApiException) {
            if (e.code == "not_found") LookupOutcome.NotFound else LookupOutcome.Unreachable
        } catch (e: IOException) { LookupOutcome.Unreachable }
        val r = CommandReconciler.reconcile(cmd, tvId, lookup)
        commands { if (it.commandId == cmd.commandId) CommandReconciler.apply(it, r) else it }
        return r
    }

    /**
     * Follows a sent command until the TV says how it ended. Its events normally do that; when they stay
     * away the TV is asked every [CONFIRM_POLL_MS], and after [CONFIRM_LIMIT_MS] without news the cast is
     * marked unconfirmed. It is never sent again from here.
     */
    private fun follow(commandId: String) = scope.launch {
        var quiet = 0L
        while (true) {
            val before = _ui.value.command(commandId)?.takeIf { CastProgress.stage(it).pending } ?: return@launch
            val news = { u: AppUi -> u.command(commandId)?.progress() != before.progress() }
            if (withTimeoutOrNull(CONFIRM_POLL_MS) { _ui.first(news) } == null) {
                api?.takeIf { _ui.value.activeTvId == before.body.tvId }?.let { lookUp(before, before.body.tvId, it) }
                quiet += CONFIRM_POLL_MS
            }
            if (news(_ui.value)) { quiet = 0; continue }
            // Someone at the TV may take their time to answer; the TV itself ends that wait.
            val limit = if (CastProgress.stage(before) == CastStage.AWAITING) APPROVAL_LIMIT_MS else CONFIRM_LIMIT_MS
            if (quiet >= limit) commands { if (it.commandId == commandId) it.copy(unconfirmed = true) else it }
        }
    }

    /** What the TV said about a command, without the revision it said it at. */
    private fun OutgoingCommand.progress() = Triple(phase, result?.status, result?.detail)

    // ---- sharing and preview ---------------------------------------------------------------------

    fun setPendingShare(share: PendingShare?) = _ui.update { it.copy(pendingShare = share) }

    fun chooseLink(index: Int) = _ui.update { u ->
        val s = u.pendingShare as? PendingShare.Links ?: return@update u
        u.copy(pendingShare = s.copy(selected = index))
    }

    /** Opens P08 for the pending link on [tvId] (the person chose it explicitly or it is the only one). */
    fun previewPendingLink(tvId: String) {
        val share = _ui.value.pendingShare as? PendingShare.Links ?: return
        previewLink(tvId, share.chosen.url)
    }

    fun previewLink(tvId: String, url: String) {
        val link = io.github.plasmabigscreensuite.couchloomcast.core.LinkValidator.validate(url) ?: run {
            notice("That doesn’t look like a web link."); return
        }
        val tv = _ui.value.tvs.firstOrNull { it.tvId == tvId } ?: return
        if (_ui.value.activeTvId != tvId) selectTv(tvId)
        _ui.update { it.copy(preview = PreviewUi(tvId = tvId, tvName = tv.name, link = link, commandId = CommandIds.new())) }
        resolveInput(buildJsonObject { put("kind", "url"); put("url", link.url) })
    }

    private fun previewFor(tvId: String, label: String, input: JsonObject) {
        val tv = _ui.value.tvs.firstOrNull { it.tvId == tvId } ?: return
        _ui.update { it.copy(preview = PreviewUi(tvId = tvId, tvName = tv.name, inputLabel = label, commandId = CommandIds.new())) }
        resolveInput(input)
    }

    private fun resolveInput(input: JsonObject) {
        if (api == null) { _ui.update { u -> u.copy(preview = u.preview?.copy(loading = false, error = "offline")) }; return }
        scope.launch { resolveNow(input) }
    }

    /** Resolves for the open preview; the answer or the error lands in it. */
    private suspend fun resolveNow(input: JsonObject) {
        val a = api ?: run { _ui.update { u -> u.copy(preview = u.preview?.copy(loading = false, error = "offline")) }; return }
        try {
            val r = a.resolve(input)
            _ui.update { u ->
                val p = u.preview ?: return@update u
                val c = r.candidates.firstOrNull()
                u.copy(preview = p.copy(loading = false, resolve = r, candidate = 0, player = defaultPlayer(c), error = null))
            }
        } catch (e: ApiException) {
            _ui.update { u -> u.copy(preview = u.preview?.copy(loading = false, error = e.message)) }
        } catch (e: UnreadableAnswerException) {
            // The TV did answer, so the person isn't sent to check whether it is on.
            _ui.update { u -> u.copy(preview = u.preview?.copy(loading = false, error = e.message)) }
        } catch (e: IOException) {
            _ui.update { u -> u.copy(preview = u.preview?.copy(loading = false, error = "offline")) }
        }
    }

    private fun defaultPlayer(c: io.github.plasmabigscreensuite.couchloomcast.core.Candidate?) =
        c?.players?.let { p -> p.firstOrNull { it.default } ?: p.firstOrNull { it.problem == null } ?: p.firstOrNull() }?.id

    /** The person picked one of the TV's choices (with its problem, or next to a search); the preview shows that one. */
    fun chooseCandidate(index: Int) = _ui.update { u ->
        val p = u.preview ?: return@update u
        val c = p.resolve?.candidates?.getOrNull(index) ?: return@update u
        u.copy(preview = p.copy(candidate = index, player = defaultPlayer(c), choiceMade = true))
    }

    fun setPreviewPlayer(id: String, remember: Boolean) = _ui.update { u -> u.copy(preview = u.preview?.copy(player = id, rememberPlayer = remember)) }
    fun setStartTimeOn(on: Boolean) = _ui.update { u -> u.copy(preview = u.preview?.copy(startTimeOn = on)) }
    fun closePreview() = _ui.update { it.copy(preview = null) }

    /** Sends the previewed item. The TV is the one shown on P08; nothing goes elsewhere silently. */
    fun send(action: String, onDone: (OutgoingCommand) -> Unit = {}) {
        val u = _ui.value
        val p = u.preview ?: return
        p.resolve?.candidates?.getOrNull(p.candidate) ?: return
        if (u.activeTvId != p.tvId || api == null || u.connection != Connection.Online) {
            notice("Reconnect to ${p.tvName} first."); return
        }
        val (cmd, a) = prepare(action) ?: return
        scope.launch { onDone(deliver(cmd, a)) }
    }

    /** Records the command for the open preview and marks the preview as sending; null when there is nothing to send. */
    private fun prepare(action: String): Pair<OutgoingCommand, ReceiverApi>? {
        val u = _ui.value
        val p = u.preview ?: return null
        val r = p.resolve ?: return null
        val previewId = r.previewId ?: return null
        val c = r.candidates.getOrNull(p.candidate) ?: return null
        val a = api ?: return null
        // With no app that can open it now, the TV decides: it queues for one that is only away, or says why it can't.
        val player = p.player.takeUnless { c.players.all { it.problem != null } }
        val body = CommandBody(
            commandId = p.commandId, tvId = p.tvId, previewId = previewId, candidate = p.candidate, action = action,
            player = player, startTime = if (p.startTimeOn) c.startTime else null,
            rememberPlayer = p.rememberPlayer, private = u.settings.privateSession,
        )
        val cmd = OutgoingCommand(body, p.tvName, c.media.label, c.media.artwork, players = c.players.associate { it.id to it.name },
            resent = u.command(p.commandId)?.let { it.resent || it.phase == OutgoingCommand.Phase.UNCERTAIN || it.phase == OutgoingCommand.Phase.NOT_RECEIVED } == true)
        _ui.update { it.copy(commands = it.commands.filter { x -> x.commandId != cmd.commandId } + cmd, preview = p.copy(sending = true)) }
        return cmd to a
    }

    /** Sends [cmd] once, records the TV's answer and follows it from there. */
    private suspend fun deliver(cmd: OutgoingCommand, a: ReceiverApi): OutgoingCommand {
        val step: (OutgoingCommand) -> OutgoingCommand = try {
            val res = a.command(cmd.body)
            ({ CommandReconciler.onAnswer(it, res) })
        } catch (e: ApiException) {
            ({ CommandReconciler.onRefusal(it, e.code, e.message) })
        } catch (e: IOException) {
            // An event about it may have come before the connection broke: then the TV has it.
            ({ if (it.phase == OutgoingCommand.Phase.CONFIRMED) it else it.copy(phase = OutgoingCommand.Phase.UNCERTAIN) })
        }
        commands { if (it.commandId == cmd.commandId) step(it) else it }
        // Sent again and refused for its id or its preview: the TV may still say what became of it.
        _ui.value.command(cmd.commandId)?.takeIf { it.unconfirmed }?.let { lookUp(it, _ui.value.activeTvId, a) }
        val out = _ui.value.command(cmd.commandId)!!
        val taken = out.phase == OutgoingCommand.Phase.CONFIRMED
        _ui.update { s ->
            // An event may have confirmed it earlier, and the person opened the next one meanwhile: that one stays.
            if (s.preview != null && s.preview.commandId != cmd.commandId) return@update s
            s.copy(preview = if (taken) null else s.preview?.copy(sending = false), pendingShare = if (taken) null else s.pendingShare)
        }
        follow(cmd.commandId)
        return out
    }

    /** P22 → the person pressed Play again after reconcile said the TV doesn't know it. Same id, same TV. */
    fun resendAfterReview(commandId: String) {
        val cmd = _ui.value.commands.firstOrNull { it.commandId == commandId } ?: return
        if (!CommandReconciler.mayResend(cmd, _ui.value.activeTvId)) return
        _ui.update { u -> u.copy(preview = u.preview?.copy(commandId = commandId, sending = false)) }
    }

    fun cancelRequest(commandId: String) = scope.launch { runCatching { api?.commandCancel(commandId) } }
    fun requestToQueue(commandId: String) = scope.launch { runCatching { api?.commandToQueue(commandId) } }

    /** Asks the TV to open the app's screen for a cast that plays without it. Nothing is played again. */
    fun showOnTv(commandId: String) {
        val cmd = _ui.value.command(commandId)?.takeIf(CastProgress::canShow) ?: return
        val a = api
        if (a == null || _ui.value.activeTvId != cmd.body.tvId) return showNote(commandId, "Couldn’t reach ${cmd.tvName}.")
        showNote(commandId, "Asking ${cmd.tvName} again…")
        scope.launch {
            val note = try {
                val res = a.commandShow(commandId)
                commands { if (it.commandId == commandId) CommandReconciler.onAnswer(it, res) else it }
                if (_ui.value.command(commandId)?.let(CastProgress::canShow) == true) "${cmd.playerName} still could not open. What plays goes on." else null
            } catch (e: ApiException) { friendly(e) } catch (e: IOException) { "Couldn’t reach ${cmd.tvName}." }
            showNote(commandId, note)
            follow(commandId)
        }
    }

    /** Says [text] where the person asked: on the share sheet, or as the app's notice. */
    private fun showNote(commandId: String, text: String?) =
        if (_ui.value.quick?.commandId == commandId) quick { it.copy(message = text) } else notice(text)

    // ---- quick share --------------------------------------------------------------------------------

    private var quickJob: Job? = null

    private fun quick(f: (QuickShareUi) -> QuickShareUi) = _ui.update { u -> u.copy(quick = u.quick?.let(f)) }

    /**
     * A link shared to the app: sent at once when there is nothing to choose (QuickShare), otherwise
     * handed to the full app ([QuickShareUi.Phase.REVIEW]). [shortcutTvId] is the TV of a direct-share target.
     * The same share again while it is still on its way (a double tap, a second sheet) changes nothing.
     */
    fun quickShare(share: PendingShare.Links, shortcutTvId: String?) {
        val u = _ui.value
        if (u.quick?.let { it.share == share && it.shortcutTvId == shortcutTvId && onItsWay(it, u.quickStage) } == true) return
        quickJob?.cancel()
        _ui.update { it.copy(pendingShare = share) }
        val prefs = settings.values.value
        val target = QuickShare.target(u.tvs.map { QuickShare.TvRef(it.tvId, !it.revoked && !it.identityChanged) },
            prefs.quickShare, prefs.shareTvId, shortcutTvId, share.links.size)
        if (target is QuickShare.Target.Review) {
            // The app starts from the TV the person picked in the share sheet.
            if (shortcutTvId != null && u.tvs.any { it.tvId == shortcutTvId }) selectTv(shortcutTvId)
            _ui.update { it.copy(quick = QuickShareUi(QuickShareUi.Phase.REVIEW, share, shortcutTvId, reason = target.reason)) }
            return
        }
        val tv = u.tvs.first { it.tvId == (target as QuickShare.Target.Tv).tvId }
        _ui.update { it.copy(quick = QuickShareUi(QuickShareUi.Phase.CONNECTING, share, shortcutTvId, tv.tvId, tv.name)) }
        when {
            u.activeTvId != tv.tvId -> selectTv(tv.tvId)
            // Never wait for the next try, or for one from before the share: Android may have cut the app off since.
            u.connection != Connection.Online -> retryConnection()
        }
        val wasOnline = u.activeTvId == tv.tvId && u.connection == Connection.Online
        quickJob = scope.launch {
            val preview = PreviewUi(tvId = tv.tvId, tvName = tv.name, link = share.chosen, commandId = CommandIds.new())
            val settled = withTimeoutOrNull(QUICK_CONNECT_MS) {
                suspend fun settle() = _ui.first { it.connection != Connection.Connecting && it.connection != Connection.None }
                val first = settle()
                // It counted as connected until now, so nothing was tried for this share yet.
                if (wasOnline && first.connection is Connection.Offline) { retryConnection(); settle() } else first
            }
            when (settled?.connection) {
                Connection.Online -> {}
                Connection.IdentityChanged, Connection.Revoked -> {
                    _ui.update { it.copy(preview = preview.copy(loading = false, error = "offline")) }
                    return@launch review(QuickShare.Reason.TV_UNUSABLE)
                }
                else -> return@launch quick { it.copy(phase = QuickShareUi.Phase.OFFLINE) }
            }
            _ui.update { it.copy(preview = preview) }
            quick { it.copy(phase = QuickShareUi.Phase.CHECKING) }
            resolveNow(buildJsonObject { put("kind", "url"); put("url", share.chosen.url) })
            val p = _ui.value.preview ?: return@launch
            val r = p.resolve ?: return@launch quick {
                if (p.error == "offline") it.copy(phase = QuickShareUi.Phase.OFFLINE) else it.copy(phase = QuickShareUi.Phase.BLOCKED, message = p.error)
            }
            when (val d = QuickShare.decide(r, _ui.value.snapshot?.you)) {
                is QuickShare.Decision.Review -> review(d.reason)
                is QuickShare.Decision.Blocked -> quick { it.copy(phase = QuickShareUi.Phase.BLOCKED, message = d.message) }
                is QuickShare.Decision.Send -> {
                    _ui.update { it.copy(preview = p.copy(player = d.player)) }
                    val (cmd, a) = prepare(d.action) ?: return@launch quick { it.copy(phase = QuickShareUi.Phase.OFFLINE) }
                    quick { it.copy(phase = QuickShareUi.Phase.SENDING, commandId = p.commandId, media = r.candidates[p.candidate].media) }
                    deliverQuick(cmd, a)
                }
            }
        }
    }

    private fun onItsWay(q: QuickShareUi, stage: CastStage?) = when (q.phase) {
        QuickShareUi.Phase.CONNECTING, QuickShareUi.Phase.CHECKING, QuickShareUi.Phase.SENDING -> true
        QuickShareUi.Phase.SENT -> stage?.pending == true
        else -> false
    }

    /** Outside [quickJob]: another share must not cut off a command that is being sent. */
    private fun deliverQuick(cmd: OutgoingCommand, a: ReceiverApi) = scope.launch {
        deliver(cmd, a)
        quick { if (it.commandId == cmd.commandId) it.copy(phase = QuickShareUi.Phase.SENT) else it }
    }

    /** A share that may mean its link or its files: the sheet asks. */
    fun quickShareChoice(links: PendingShare.Links, files: PendingShare.Files, shortcutTvId: String?) =
        _ui.update { it.copy(quick = QuickShareUi(QuickShareUi.Phase.CHOOSE, links, shortcutTvId, files = files)) }

    /** [app] shared a picture and no link: nothing is sent unless the person wants the picture on the TV. */
    fun quickSharePicture(app: MediaApp, files: PendingShare.Files, shortcutTvId: String?) =
        _ui.update { it.copy(quick = QuickShareUi(QuickShareUi.Phase.PICTURE_ONLY, shortcutTvId = shortcutTvId, files = files, app = app)) }

    /** The person chose the link. */
    fun quickOpenLink() { _ui.value.quick?.let { q -> q.share?.let { quickShare(it, q.shortcutTvId) } } }

    /** Shared files go to the app's transfer flow, to the TV of the direct-share target when there is one. */
    fun shareFiles(files: PendingShare.Files, shortcutTvId: String?) {
        if (shortcutTvId != null && _ui.value.tvs.any { it.tvId == shortcutTvId }) selectTv(shortcutTvId)
        _ui.update { it.copy(pendingShare = files, quick = null) }
    }

    /**
     * Try again: the whole share when nothing was sent, or the same command (same id) when the TV
     * doesn't know it, which it can't open twice. A cast that may have reached the TV is never sent again.
     */
    fun quickRetry() {
        val q = _ui.value.quick ?: return
        val cmd = _ui.value.command(q.commandId) ?: return quickOpenLink()
        val a = api
        if (a == null || !CommandReconciler.mayResend(cmd, _ui.value.activeTvId)) return
        val again = cmd.copy(phase = OutgoingCommand.Phase.SENDING, resent = true)
        commands { if (it.commandId == cmd.commandId) again else it }
        deliverQuick(again, a)
    }

    /** The full app takes over; the preview for this link is already open. */
    private fun review(reason: QuickShare.Reason) = quick { it.copy(phase = QuickShareUi.Phase.REVIEW, reason = reason, opensPreview = true) }

    /** A share that holds nothing the TV can use. */
    fun quickShareRefused(message: String) = _ui.update { it.copy(quick = QuickShareUi(QuickShareUi.Phase.REFUSED, message = message)) }

    /**
     * Undo after a quick share: cancel while the TV still allows it, stop it if it is already playing
     * and the player can stop, otherwise say plainly that it can't be undone from here.
     */
    fun quickUndo() {
        val q = _ui.value.quick?.takeIf { it.phase == QuickShareUi.Phase.SENT } ?: return
        val id = q.commandId!!
        val a = api ?: return quick { it.copy(phase = QuickShareUi.Phase.CANT_UNDO, message = "Couldn’t reach ${q.tvName}.") }
        quick { it.copy(phase = QuickShareUi.Phase.UNDOING) }
        scope.launch {
            val (phase, message) = undo(a, id, q.tvName!!)
            quick { it.copy(phase = phase, message = message) }
        }
    }

    private suspend fun undo(a: ReceiverApi, id: String, tvName: String): Pair<QuickShareUi.Phase, String?> {
        val cmd = _ui.value.command(id)!!
        val status = cmd.result?.status
        if (status in Status.terminal) return QuickShareUi.Phase.CANT_UNDO to "Nothing to undo."
        try {
            if (status in QuickShare.cancellable) {
                try { a.commandCancel(id); return QuickShareUi.Phase.UNDONE to null } catch (e: ApiException) { /* it moved on: try stopping it */ }
            }
            val np = _ui.value.snapshot?.nowPlaying
            val mine = np != null && (np.commandId == id || np.itemId == cmd.result?.itemId)
            if (mine && "stop" in np.capabilities) {
                a.control(CommandIds.new(), "stop", np.itemId)
                return QuickShareUi.Phase.STOPPED to null
            }
        } catch (e: ApiException) { return QuickShareUi.Phase.CANT_UNDO to friendly(e)
        } catch (e: IOException) { return QuickShareUi.Phase.CANT_UNDO to "Couldn’t reach $tvName." }
        return QuickShareUi.Phase.CANT_UNDO to null
    }

    /**
     * Change after a quick share: takes the cast back while the TV still allows it, then opens the
     * full preview for the same link with a new command id.
     */
    fun quickChange() {
        val q = _ui.value.quick ?: return
        val tvId = q.tvId ?: return
        val id = q.commandId
        val status = _ui.value.command(id)?.result?.status
        if (id != null && status in QuickShare.cancellable) cancelRequest(id)
        previewLink(tvId, q.url)
        _ui.update { it.copy(quick = q.copy(phase = QuickShareUi.Phase.REVIEW, opensPreview = true)) }
    }

    /** The person closed the share sheet. Before anything was sent this also stops the attempt; what was sent goes on. */
    fun clearQuickShare() {
        val q = _ui.value.quick ?: return
        if (q.commandId == null) quickJob?.cancel()
        _ui.update { it.copy(quick = null, preview = null, pendingShare = null) }
    }

    /** The full app takes the share over: the sheet goes, what it prepared stays. */
    fun handOverQuickShare() = _ui.update { it.copy(quick = null) }

    fun setQuickShareOn(on: Boolean) = settings.set("quick_share", on)
    fun setShareTv(tvId: String?) = settings.setString("share_tv_id", tvId)

    // ---- queue ------------------------------------------------------------------------------------

    fun moveQueueItem(itemId: String, before: String?) {
        val q = _ui.value.queue ?: return
        val next = q.beginMove(itemId, before) ?: return
        _ui.update { it.copy(queue = next) }
        val a = api ?: return
        scope.launch {
            try {
                a.queueMove(itemId, before, q.revision)
                // The queue event that follows carries the TV's order; keep the overlay until then.
            } catch (e: ApiException) {
                if (e.code == "stale_revision") {
                    // The TV's latest order wins; it comes with the revision it belongs to.
                    val stale = e.staleRevision()
                    val fresh = if (stale == null) runCatching { a.state() }.getOrNull() else null
                    val latest = stale?.queue ?: fresh?.queue
                    val rev = stale?.revision ?: fresh?.revision
                    _ui.update { u ->
                        val known = u.queue?.server.orEmpty()
                        val items = if (latest?.unread == true) QueueOps.locked(known) else latest?.items ?: known
                        u.copy(queue = u.queue?.conflicted(items, rev ?: u.queue.revision))
                    }
                } else _ui.update { u -> u.copy(queue = u.queue?.failed(e.message)) }
            } catch (e: IOException) {
                _ui.update { u -> u.copy(queue = u.queue?.failed("Couldn’t reach the TV. Nothing changed.")) }
            }
        }
    }

    fun moveUp(itemId: String) { val items = _ui.value.queue?.items ?: return; QueueOps.beforeForMoveUp(items, itemId)?.let { moveQueueItem(itemId, it.before) } }
    fun moveDown(itemId: String) { val items = _ui.value.queue?.items ?: return; QueueOps.beforeForMoveDown(items, itemId)?.let { moveQueueItem(itemId, it.before) } }
    fun removeQueueItem(itemId: String) = apiCall { it.queueRemove(itemId) }
    fun retryQueueItem(itemId: String) = apiCall { it.queueRetry(itemId) }

    // ---- control and remote --------------------------------------------------------------------------

    fun control(action: String, value: Double? = null) {
        val np = _ui.value.snapshot?.nowPlaying ?: return
        val allowed = when (action) {
            "volume_set" -> np.volume?.mode == "absolute"
            "volume_up", "volume_down" -> np.volume?.mode == "absolute" || np.volume?.mode == "step"
            "mute", "unmute" -> np.volume?.mode == "absolute" || np.volume?.mode == "step"
            "seek_by" -> "seek" in np.capabilities
            else -> action in np.capabilities
        }
        if (!allowed) return
        apiCall { it.control(CommandIds.new(), action, np.itemId, value) }
    }

    fun remoteKey(key: String) {
        if (key !in setOf("up", "down", "left", "right", "ok", "back", "home")) return
        apiCall { it.remoteKey(key) }
    }

    fun remoteText(text: String) {
        val ti = _ui.value.snapshot?.textInput
        if (ti?.focused != true || !ti.authorized) return
        apiCall { it.remoteText(text.take(512)) }
    }

    fun power(on: Boolean) = apiCall { it.power(on) }
    fun photos(action: String, index: Int? = null, options: JsonObject? = null) = apiCall { it.photos(action, index, options) }

    fun setPrivateSession(on: Boolean) {
        settings.set("private_session", on)
        apiCall { it.setPrivate(on) }
    }

    fun setSetting(key: String, on: Boolean) = settings.set(key, on)

    // ---- history ----------------------------------------------------------------------------------------

    fun replay(historyId: String) {
        val tv = _ui.value.activeTvId ?: return
        previewFor(tv, "From history", buildJsonObject { put("kind", "history"); put("history_id", historyId) })
    }
    fun deleteHistory(id: String) = apiCall { it.historyDelete(id); refreshHistory(it) }
    fun clearHistory() = apiCall { it.historyClear(); refreshHistory(it) }

    /** Reads this phone's rows; without the `history` permission the list stays empty and says so. */
    fun loadHistory() {
        val a = api ?: return
        if (_ui.value.snapshot?.you?.permissions?.history == false) {
            _ui.update { it.copy(history = HistoryUi(enabled = false, loaded = true)) }; return
        }
        scope.launch {
            try { refreshHistory(a) } catch (e: CancellationException) { throw e
            } catch (e: ApiException) {
                if (e.code == "forbidden") _ui.update { it.copy(history = HistoryUi(enabled = false, loaded = true)) }
            } catch (_: IOException) {}
        }
    }

    private suspend fun refreshHistory(a: ReceiverApi) {
        val r = a.history()
        _ui.update { it.copy(history = HistoryUi(r.enabled, r.items, loaded = true)) }
    }

    // ---- TVs --------------------------------------------------------------------------------------------

    fun setPreferred(tvId: String) = store.setPreferred(tvId)
    fun forget(tvId: String) {
        if (_ui.value.activeTvId == tvId) disconnect()
        store.remove(tvId)
        _ui.update { u -> u.copy(activeTvId = if (u.activeTvId == tvId) u.tvs.firstOrNull { it.tvId != tvId }?.tvId else u.activeTvId) }
    }

    // ---- photos (Immich, read-only) --------------------------------------------------------------------

    fun loadAlbums() {
        val a = api ?: return
        _ui.update { it.copy(immich = it.immich.copy(loading = true, error = null)) }
        scope.launch {
            try {
                val list = a.immichAlbums()
                _ui.update { it.copy(immich = it.immich.copy(albums = list, loading = false)) }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                _ui.update { it.copy(immich = it.immich.copy(loading = false, error = (e as? ApiException)?.code ?: "offline")) }
            }
        }
    }

    fun openAlbum(id: String) {
        val a = api ?: return
        _ui.update { it.copy(immich = it.immich.copy(loading = true, albumId = id, selected = emptySet(), live = false)) }
        scope.launch {
            try {
                val d = a.immichAlbum(id)
                _ui.update { it.copy(immich = it.immich.copy(loading = false, albumTitle = d.album.title ?: "Photos", items = d.items)) }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                _ui.update { it.copy(immich = it.immich.copy(loading = false, error = (e as? ApiException)?.code ?: "offline")) }
            }
        }
    }

    fun toggleAsset(id: String) = _ui.update { u ->
        val sel = u.immich.selected.let { if (id in it) it - id else it + id }
        u.copy(immich = u.immich.copy(selected = sel, live = u.immich.live && sel.size == u.immich.items.size))
    }

    fun selectAll(all: Boolean) = _ui.update { u ->
        u.copy(immich = u.immich.copy(selected = if (all) u.immich.items.map { it.assetId }.toSet() else emptySet(), live = if (all) u.immich.live else false))
    }

    fun setLive(on: Boolean) = _ui.update { u ->
        val whole = u.immich.selected.size == u.immich.items.size && u.immich.items.isNotEmpty()
        u.copy(immich = u.immich.copy(live = on && whole))
    }

    /** Sends exactly the selected assets, in album order. A single photo goes alone. */
    fun previewSelection() {
        val u = _ui.value
        val tv = u.activeTvId ?: return
        val im = u.immich
        val ids = im.items.map { it.assetId }.filter { it in im.selected }
        if (ids.isEmpty()) return
        val whole = ids.size == im.items.size
        previewFor(tv, im.albumTitle, buildJsonObject {
            put("kind", "immich")
            if (whole) im.albumId?.let { put("album_id", it) }
            put("asset_ids", JsonArray(ids.map { JsonPrimitive(it) }))
            put("start_index", 0)
            put("live", whole && im.live)
        })
    }

    /** The separate, explicit whole-album slideshow. */
    fun previewWholeAlbum(startIndex: Int = 0) {
        val u = _ui.value
        val tv = u.activeTvId ?: return
        val im = u.immich
        previewFor(tv, im.albumTitle, buildJsonObject {
            put("kind", "immich")
            im.albumId?.let { put("album_id", it) }
            put("asset_ids", JsonArray(im.items.map { JsonPrimitive(it.assetId) }))
            put("start_index", startIndex.coerceIn(0, (im.items.size - 1).coerceAtLeast(0)))
            put("live", im.live)
        })
    }

    // ---- local transfer --------------------------------------------------------------------------------------

    fun startTransfer(item: SharedItem) {
        val tv = _ui.value.activeTv ?: return
        val a = api ?: run { notice("Reconnect to ${tv.name} first."); return }
        transferJob?.cancel()
        val meta = reader.describe(item)
        val t = TransferUi(tvId = tv.tvId, item = item, name = meta.name, size = meta.size)
        _ui.update { it.copy(transfer = t) }
        transferJob = scope.launch {
            val uploader = TransferUploader(a, reader)
            val result = uploader.upload(item, meta) { sent, id ->
                _ui.update { u -> u.copy(transfer = u.transfer?.copy(sent = sent, transferId = id, phase = TransferUi.Phase.SENDING)) }
            }
            when (result) {
                is TransferUploader.Result.Done -> {
                    _ui.update { u -> u.copy(transfer = u.transfer?.copy(sent = meta.size, transferId = result.transferId, phase = TransferUi.Phase.VALIDATING)) }
                    awaitValidation(result.transferId)
                }
                is TransferUploader.Result.Failed ->
                    _ui.update { u -> u.copy(transfer = u.transfer?.copy(phase = TransferUi.Phase.FAILED, message = result.message)) }
            }
        }
    }

    private suspend fun awaitValidation(transferId: String) {
        repeat(120) {
            val st = _ui.value.snapshot?.transfers?.firstOrNull { it.transferId == transferId }?.state
            when (st) {
                "ready" -> {
                    _ui.update { u -> u.copy(transfer = u.transfer?.copy(phase = TransferUi.Phase.READY)) }
                    val tv = _ui.value.activeTvId ?: return
                    previewFor(tv, _ui.value.transfer?.name ?: "File", buildJsonObject { put("kind", "transfer"); put("transfer_id", transferId) })
                    return
                }
                "failed", "canceled" -> {
                    _ui.update { u -> u.copy(transfer = u.transfer?.copy(phase = TransferUi.Phase.FAILED, message = "The TV couldn’t play this file.")) }
                    return
                }
            }
            delay(500)
        }
        _ui.update { u -> u.copy(transfer = u.transfer?.copy(phase = TransferUi.Phase.FAILED, message = "The TV is still checking the file. Try again.")) }
    }

    fun cancelTransfer() {
        transferJob?.cancel()
        val id = _ui.value.transfer?.transferId
        _ui.update { u -> u.copy(transfer = u.transfer?.copy(phase = TransferUi.Phase.CANCELED)) }
        if (id != null) apiCall { it.transferDelete(id) }
    }

    fun retryTransfer() { _ui.value.transfer?.item?.let { startTransfer(it) } }
    fun clearTransfer() { _ui.update { it.copy(transfer = null) } }

    // ---- mirror --------------------------------------------------------------------------------------------

    fun mirrorPhase(phase: MirrorUi.Phase, message: String? = null, mirrorId: String? = null, quality: String? = null) =
        _ui.update { it.copy(mirror = MirrorUi(phase, message, mirrorId ?: it.mirror.mirrorId, quality, it.mirror.detailsOpen)) }

    fun setMirrorProfile(profile: MirrorProfile) = settings.setString("mirror_profile", profile.id)

    /** One mirror session: its id on the TV and what it uses. */
    data class MirrorSession(val id: String, val plan: MirrorPlan)

    /**
     * Asks the TV for a mirror session with the chosen quality; [audio] asks it to play the phone's
     * sound too. Null: there is no session, and [refused] got the reason when the TV gave one the
     * person can act on. The TV is asked first what it can do: a receiver from before
     * `capabilities.mirror` refuses a request that says more than the command id. [note] gets, for
     * the log, that there was no TV to ask; the client logs what failed on the way. [soundAhead]
     * measures how far the sound runs ahead of the picture, and is asked only for a TV that takes it.
     */
    suspend fun mirrorCreate(
        ability: EncoderAbility, audio: Boolean = false, note: (String) -> Unit = {}, refused: (String) -> Unit = {}, soundAhead: suspend () -> Double? = { null },
    ): MirrorSession? {
        val a = api ?: run { note("mirror request: no TV to ask"); return null }
        val profile = MirrorProfile.of(_ui.value.settings.mirrorProfile)
        return try {
            val tv = mirrorCapabilities(a)
            val withAudio = audio && tv?.audio == true
            val ahead = if (withAudio && tv?.soundAhead == true) soundAhead() else null
            val created = a.mirrorStart(CommandIds.new(), tv?.let { MirrorOptions(profile.id, withAudio, ahead) })
            MirrorSession(created.mirrorId, MirrorPlan.of(profile, ability, tv, withAudio && created.audio))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            mirrorRefusal(e)?.let(refused)
            null
        }
    }

    /** Why the TV turned a mirror request down, for people. Null: nothing more is known than that it didn't start. */
    private fun mirrorRefusal(e: Throwable) = when ((e as? ApiException)?.code) {
        "forbidden" -> "The TV declined the request. Nothing was captured."
        "expired" -> "Nobody answered on the TV in time. Try again."
        else -> null
    }

    /** The connection details are on screen or not. */
    fun showMirrorDetails(open: Boolean) = _ui.update { it.copy(mirror = it.mirror.copy(detailsOpen = open, details = emptyList(), tvStats = null)) }

    /** The phone's own numbers, with the TV's latest next to them. */
    fun mirrorMeasured(connection: String?, now: MirrorSample, previous: MirrorSample?) =
        _ui.update { it.copy(mirror = it.mirror.copy(details = MirrorDetails.sections(connection, now, previous, it.mirror.tvStats))) }

    /** The TV's numbers. An older receiver has none, and a failed read leaves none: old ones would pass for new. */
    fun mirrorTvStats() {
        val a = api ?: return
        val id = _ui.value.mirror.mirrorId ?: return
        scope.launch {
            val stats = runCatching { a.mirrorStats(id) }.getOrNull()
            _ui.update { if (it.mirror.detailsOpen) it.copy(mirror = it.mirror.copy(tvStats = stats)) else it }
        }
    }

    /** Asks the active TV whether it plays phone audio. No answer leaves what is known. */
    suspend fun checkTvAudio() {
        mirrorCapabilities(api ?: return)
    }

    /** What the TV says it can do while mirroring; what it says about sound is kept. Null: an older receiver, or no answer. */
    private suspend fun mirrorCapabilities(a: ReceiverApi): MirrorCapabilities? {
        val tvId = _ui.value.activeTvId
        val info = try { a.info() } catch (e: CancellationException) { throw e } catch (e: Exception) { return null }
        val tv = info.capabilities.mirror
        _ui.update { it.copy(mirrorAudio = it.mirrorAudio.copy(tvId = tvId, tvPlays = tv?.audio == true)) }
        return tv
    }

    /** The running session's audio ([included] null: no session) and why it has none. */
    fun mirrorAudio(included: Boolean?, note: String? = null) =
        _ui.update { it.copy(mirrorAudio = it.mirrorAudio.copy(included = included, note = note)) }

    fun mirrorStopRemote(id: String) = apiCall { it.mirrorStop(id) }

    /** Emits once the TV's state no longer has mirror [id], and how the phone learned it ([MirrorPresence]). */
    fun mirrorGone(id: String): Flow<MirrorPresence.Gone> {
        val presence = MirrorPresence(id)
        return _ui.mapNotNull { presence.update(it.snapshot, it.connection == Connection.Online) }.take(1)
    }

    /** Signalling goes over the authenticated events socket of this same session. */
    fun sendMirrorSignal(mirrorId: String, payload: JsonObject): Boolean {
        val ws = socket ?: return false
        val msg = buildJsonObject {
            put("type", "mirror_signal"); put("mirror_id", mirrorId)
            payload.forEach { (k, v) -> put(k, v) }
        }
        return ws.send(WireJson.encodeToString(JsonObject.serializer(), msg))
    }

    // ---- pairing ------------------------------------------------------------------------------------------

    fun startPairing(target: PairTarget) {
        pairJob?.cancel()
        val share = _ui.value.pendingShare
        reducePairing(PairingEvent.Start(target, share))
        var seen: String? = null
        val a = apiFactory(Endpoint(target.host, target.port, target.expectedPin, null)) { seen = it }
        pairApi = a
        pairJob = scope.launch {
            try {
                val info = a.info()
                val tlsPin = seen ?: throw IOException("no TLS identity")
                if (!Pin.matches(info.pin, tlsPin)) {
                    // /info claims one key while TLS used another: someone is in the middle.
                    _ui.update { it.copy(pairing = PairingState.IdentityMismatch(target, tlsPin, share)) }; return@launch
                }
                if (info.protocol != PROTOCOL_VERSION) { reducePairing(PairingEvent.NetworkFailed("protocol")); return@launch }
                reducePairing(PairingEvent.InfoReceived(info.tvId, info.name, tlsPin, info.pairing == "available"))
                if (target.offer != null && _ui.value.pairing is PairingState.Contacting) {
                    val start = a.pairStart(PairStartBody(deviceName(), offer = target.offer, clientNonce = nonce()))
                    reducePairing(PairingEvent.Started(start.pairingId, start.confirmCode, start.expiresAt))
                    pollPairing(a, start.pairingId)
                }
            } catch (e: ApiException) { reducePairing(PairingEvent.StartRejected(e.code, e.message))
            } catch (e: SSLException) {
                if (e.isPinMismatch()) _ui.update { it.copy(pairing = PairingState.IdentityMismatch(target, "", share)) }
                else reducePairing(PairingEvent.NetworkFailed(e.message ?: ""))
            } catch (e: IOException) { reducePairing(PairingEvent.NetworkFailed(e.message ?: "")) }
        }
    }

    fun confirmIdentity() {
        reducePairing(PairingEvent.IdentityConfirmed)
        // From here every request is pinned to the key the person just checked.
        val s = _ui.value.pairing as? PairingState.NeedCode ?: return
        pairApi = apiFactory(Endpoint(s.target.host, s.target.port, s.pin, null)) {}
    }

    fun submitCode(input: String) {
        reducePairing(PairingEvent.CodeEntered(input))
        val s = _ui.value.pairing as? PairingState.NeedCode ?: return
        val code = PairingCode.normalize(input) ?: return
        val a = pairApi ?: return
        pairJob?.cancel()
        pairJob = scope.launch {
            try {
                val clientNonce = nonce()
                val start = a.pairStart(PairStartBody(deviceName(), code = code, clientNonce = clientNonce))
                reducePairing(PairingEvent.Started(start.pairingId, start.confirmCode, start.expiresAt,
                    expectedCode = BoundCode.compute(code, s.pin, clientNonce)))
                if (_ui.value.pairing is PairingState.IdentityMismatch) { runCatching { a.pairCancel(start.pairingId) }; return@launch }
                pollPairing(a, start.pairingId)
            } catch (e: ApiException) { reducePairing(PairingEvent.StartRejected(e.code, e.message))
            } catch (e: IOException) { reducePairing(PairingEvent.NetworkFailed(e.message ?: "")) }
        }
    }

    private suspend fun pollPairing(a: ReceiverApi, pairingId: String) {
        while (_ui.value.pairing is PairingState.Waiting) {
            val r = try { a.pairPoll(pairingId) } catch (e: IOException) { delay(2_000); continue }
            reducePairing(PairingEvent.Polled(r.state, r.deviceId, r.token))
        }
        val done = _ui.value.pairing
        if (done is PairingState.Approved) {
            store.add(done.tvId, done.name, done.host, done.port, done.pin, done.deviceId, done.token)
            // Connect to the new TV now, not once the store's update has reached the UI state.
            _ui.update { it.copy(tvs = store.tvs.value) }
            selectTv(done.tvId)
        }
    }

    fun cancelPairing() {
        val s = _ui.value.pairing
        pairJob?.cancel()
        if (s is PairingState.Waiting) { val a = pairApi; scope.launch { runCatching { a?.pairCancel(s.pairingId) } } }
        reducePairing(PairingEvent.Cancel)
    }

    /** After approval the pending share resumes; this hands it over exactly once. */
    fun takeApprovedShare(): PendingShare? {
        val s = _ui.value.pairing as? PairingState.Approved ?: return null
        val share = s.pendingShare
        _ui.update { it.copy(pairing = PairingState.Idle(), pendingShare = share) }
        return share
    }

    fun resetPairing() = _ui.update { it.copy(pairing = PairingState.Idle(it.pairing.pendingShare ?: it.pendingShare)) }

    private fun reducePairing(e: PairingEvent) = _ui.update { it.copy(pairing = PairingMachine.reduce(it.pairing, e)) }

    // ---- helpers ---------------------------------------------------------------------------------------------

    private fun apiCall(block: suspend (ReceiverApi) -> Unit) {
        val a = api ?: run { notice("Not connected."); return }
        scope.launch {
            try { block(a) } catch (e: CancellationException) { throw e
            } catch (e: ApiException) {
                if (e.code == "unauthorized") _ui.value.activeTv?.let { onRevoked(it) }
                else notice(friendly(e))
            } catch (e: IOException) { notice("Couldn’t reach the TV.") }
        }
    }

    private fun friendly(e: ApiException) = when (e.code) {
        "forbidden" -> "This phone doesn’t have permission for that on this TV."
        "unsupported" -> "The current player doesn’t support that."
        "rate_limited" -> "Slow down a moment, then try again."
        else -> e.message
    }

    fun notice(text: String?) = _ui.update { it.copy(notice = text) }

    private fun nonce(): String = ByteArray(16).also { SecureRandom().nextBytes(it) }
        .let { Base64.getUrlEncoder().withoutPadding().encodeToString(it) }

    /** True when the snapshot says the interrupt permission would make the primary action "Play now". */
    fun primaryFor(actions: List<String>) = ActionLabels.primary(actions, _ui.value.snapshot?.you?.permissions?.interrupt ?: "ask")

    companion object {
        /** How long an open connection may take to bring the TV's state. */
        const val STATE_WAIT_MS = 10_000L
        /** And how long after that the next connection is tried. */
        const val STATE_RETRY_MS = 5_000L
        /** How long a quick share waits for the TV to answer before handing over to the full app. */
        const val QUICK_CONNECT_MS = 6_000L
        /** How long a sent cast may be silent before the TV is asked about it. */
        const val CONFIRM_POLL_MS = 5_000L
        /** Without news for this long the outcome is unknown. The TV gives an app about 40 s to open. */
        const val CONFIRM_LIMIT_MS = 60_000L
        /** The TV ends an unanswered question after 2 minutes and a choice of title after 5. */
        const val APPROVAL_LIMIT_MS = 330_000L
    }
}
