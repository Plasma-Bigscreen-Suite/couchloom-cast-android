package io.github.plasmabigscreensuite.couchloomcast.ui.screens

import android.os.SystemClock
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.MicOff
import androidx.compose.material.icons.outlined.Tv
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import io.github.plasmabigscreensuite.couchloomcast.ui.HostActions
import io.github.plasmabigscreensuite.couchloomcast.ui.components.IconAction
import io.github.plasmabigscreensuite.couchloomcast.ui.components.MicActions
import io.github.plasmabigscreensuite.couchloomcast.ui.components.MicModel
import io.github.plasmabigscreensuite.couchloomcast.ui.components.Panel
import io.github.plasmabigscreensuite.couchloomcast.ui.components.PanelDivider
import io.github.plasmabigscreensuite.couchloomcast.ui.components.PanelRow
import io.github.plasmabigscreensuite.couchloomcast.ui.components.PrimaryButton
import io.github.plasmabigscreensuite.couchloomcast.ui.components.ProgressLine
import io.github.plasmabigscreensuite.couchloomcast.ui.components.RoundButton
import io.github.plasmabigscreensuite.couchloomcast.ui.components.SectionHeader
import io.github.plasmabigscreensuite.couchloomcast.ui.components.TalkButton
import io.github.plasmabigscreensuite.couchloomcast.ui.components.TextAction
import io.github.plasmabigscreensuite.couchloomcast.ui.components.ToggleRow
import io.github.plasmabigscreensuite.couchloomcast.ui.components.screenInsets
import io.github.plasmabigscreensuite.couchloomcast.ui.theme.Cc
import io.github.plasmabigscreensuite.couchloomcast.voice.Availability
import io.github.plasmabigscreensuite.couchloomcast.voice.Destination
import io.github.plasmabigscreensuite.couchloomcast.voice.Phase
import io.github.plasmabigscreensuite.couchloomcast.voice.Problem
import io.github.plasmabigscreensuite.couchloomcast.voice.VoiceUi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

// ---- words --------------------------------------------------------------------------------------------------

/** A heading and the sentence under it. */
data class VoiceText(val heading: String, val note: String? = null)

/** The words for the assistant. Everything here follows from [VoiceUi]; nothing is guessed. */
object VoiceWords {
    const val MAX_TEXT = 500
    private const val MAY_HAVE_RUN = "The request may already have been carried out. Check before you ask again."

    /** Why the assistant can't be used at all; null when it can. */
    fun blocked(v: VoiceUi, tv: String): VoiceText? = when (val a = v.availability) {
        Availability.Hidden -> VoiceText("No assistant here", "Connect to a TV first.")
        Availability.TvNeedsUpdate -> VoiceText("Update Couchloom Cast on the TV", "The version on $tv can’t take requests for the assistant from a phone.")
        Availability.NotAllowed -> notAllowed(tv)
        is Availability.Unavailable -> unavailable(a.reason, tv)
        Availability.Ready -> if (v.canSpeak || v.canType) null
            else VoiceText("Not offered by this TV", "$tv takes neither speech nor typed requests from this phone.")
    }

    private fun notAllowed(tv: String) = VoiceText("Not allowed for this phone",
        "The owner can turn it on at $tv: open Couchloom Cast there and choose Phones, then this phone. " +
            "The switches are Use the assistant, Speak through this phone and Type requests.")

    private fun unavailable(r: Availability.Reason, tv: String) = when (r) {
        Availability.Reason.NotInstalled -> VoiceText("No assistant on this TV", "Couchloom Assist isn’t installed on $tv.")
        Availability.Reason.Outdated -> VoiceText("Update the assistant on the TV", "Couchloom Assist on $tv can’t take requests from a phone yet.")
        Availability.Reason.NotConfigured -> VoiceText("The assistant isn’t set up", "Couchloom Assist on $tv has to be connected to Home Assistant first.")
        Availability.Reason.Disconnected -> VoiceText("Home Assistant isn’t connected", "The assistant on $tv can’t reach Home Assistant right now.")
        Availability.Reason.Locked -> VoiceText("The TV is locked", "Unlock $tv to use the assistant.")
        Availability.Reason.TvOffline -> VoiceText("Not connected to $tv", "Check that the TV is on and that this phone can reach it.")
        Availability.Reason.Unknown -> VoiceText("The assistant isn’t available", "$tv can’t take requests right now.")
    }

    fun problem(p: Problem, tv: String): VoiceText {
        val t = when (p.code) {
            Problem.Code.NotAllowed -> notAllowed(tv)
            Problem.Code.Busy -> VoiceText("The assistant is in use", "Someone else is talking to it. Try again in a moment.")
            Problem.Code.RateLimited -> VoiceText("Too many requests", "Wait a minute, then try again.")
            Problem.Code.NotInstalled -> unavailable(Availability.Reason.NotInstalled, tv)
            Problem.Code.Outdated -> unavailable(Availability.Reason.Outdated, tv)
            Problem.Code.NotConfigured -> unavailable(Availability.Reason.NotConfigured, tv)
            Problem.Code.Disconnected -> unavailable(Availability.Reason.Disconnected, tv)
            Problem.Code.Locked -> unavailable(Availability.Reason.Locked, tv)
            Problem.Code.AssistGone -> VoiceText("The assistant stopped", "Couchloom Assist on $tv stopped before it answered.")
            Problem.Code.Stalled -> VoiceText("That took too long to get through", "Your request wasn’t understood.")
            Problem.Code.Unsupported -> VoiceText("Not offered by this TV", "$tv can’t take this kind of request.")
            Problem.Code.TooLong -> VoiceText("That was too long", "Say it in fewer words.")
            Problem.Code.TextTooLong -> VoiceText("That was too long", "A typed request can have up to $MAX_TEXT characters.")
            Problem.Code.NoSpeech -> VoiceText("Nothing was heard", "Tap the button and speak, or hold it while you talk.")
            Problem.Code.Timeout -> VoiceText("No answer in time", "It took too long to get an answer.")
            Problem.Code.SpeechFailed -> VoiceText("That wasn’t understood", "Home Assistant couldn’t turn the speech into text.")
            Problem.Code.AgentFailed -> VoiceText("No answer", "Home Assistant couldn’t handle the request.")
            Problem.Code.Internal -> VoiceText("Something went wrong on the TV", "The request wasn’t finished.")
            Problem.Code.Offline -> VoiceText("$tv didn’t answer", "Your request wasn’t sent. Check that the TV is on and that this phone can reach it.")
            Problem.Code.ConnectionLost -> VoiceText("The connection was lost", "$tv stopped answering before the request was finished.")
            Problem.Code.StoppedOnTv -> VoiceText("Stopped at the TV", "Someone at $tv stopped the request or used the assistant there.")
            Problem.Code.Revoked -> VoiceText("This phone is no longer paired", "$tv removed it, which ended the request. Pair it again to use the assistant.")
            Problem.Code.TvShutDown -> VoiceText("Couchloom Cast is restarting", "$tv ended the request. Try again in a moment.")
            Problem.Code.MicPermission -> MIC_PERMISSION
            Problem.Code.MicUnavailable -> VoiceText("The microphone didn’t start", "Another app may be using it, or microphone access is off for the whole phone.")
            Problem.Code.MicInterrupted -> VoiceText("The microphone was interrupted", "A call or another app took it, or microphone access was turned off for the whole phone.")
        }
        return if (p.actionMayHaveRun) t.copy(note = "${t.note} $MAY_HAVE_RUN") else t
    }

    val MIC_PERMISSION = VoiceText("Microphone not allowed", "Android isn’t letting Couchloom Cast use the microphone. Typed requests work without it.")

    /** Android picks between the phone's own microphone and a wired or USB one; the recorder never takes a Bluetooth one. */
    const val MIC_IN_USE = "On only while you speak. A wired or USB headset works too, a Bluetooth one doesn’t."

    fun optIn(tv: String) = VoiceText("Use this phone’s microphone?",
        "While you speak to the assistant, your voice goes to $tv and from there to Home Assistant, which turns it into text. " +
            "The microphone is on only from your press until you finish, and nothing is recorded to a file.")

    /** What is going on in a turn. [typed]: the request was typed, so no microphone is involved. */
    fun turn(v: VoiceUi, tv: String, typed: Boolean, canAnswer: Boolean): VoiceText = when (v.phase) {
        Phase.Idle -> VoiceText("Ask the assistant", if (v.canSpeak) "Tap to speak, or hold the button while you talk." else null)
        Phase.Connecting -> if (typed) VoiceText("Sending…") else VoiceText("Connecting…", "Keep talking. The microphone is on.")
        Phase.Listening -> VoiceText("Listening…", if (v.hold) "Let go to send." else "Tap the button to send now.")
        Phase.Processing -> VoiceText("Thinking…")
        Phase.Responding -> VoiceText(if (v.destination == Destination.Tv) "Answering on $tv…" else "Answering…")
        Phase.Done -> if (canAnswer) VoiceText("Your answer?", "The assistant asked you something.") else VoiceText("Answer")
        Phase.Failed -> v.problem?.let { problem(it, tv) } ?: VoiceText("Something went wrong")
    }

    /** Shown after cancelling a request the assistant may already have had. */
    const val CANCELED_LATE = "Canceled. If the assistant already had the request, it may still be carried out."

    /** Shown when Android or a rebuilt screen took the held button away: the person did not choose to stop. */
    val INTERRUPTED = VoiceText("Request stopped", "Your press was interrupted before you finished, so nothing was carried out. Press the button to speak again.")

    /** The TV's limit counts whole characters (code points) without the blanks around them. */
    fun length(draft: String): Int = draft.trim().let { it.codePointCount(0, it.length) }
    fun sendable(draft: String): Boolean = length(draft) in 1..MAX_TEXT

    /** The button on the remote and the dashboard; null hides it. */
    fun mic(v: VoiceUi, tv: String): MicModel? {
        if (v.availability == Availability.Hidden) return null
        val why = blocked(v, tv)
        val live = why == null && v.canSpeak && v.optedIn && v.micGranted
        val typing = why == null && !v.canSpeak
        return MicModel(if (typing) "Type to the assistant" else "Talk to the assistant", when {
            why != null -> "Not available: ${why.heading}"
            live -> "Tap to speak, or hold while you talk"
            typing -> "Tap to type"
            else -> "Tap to set up the microphone"
        }, live, dimmed = why != null, typing = typing)
    }
}

private val Phase.recording get() = this == Phase.Connecting || this == Phase.Listening
private val Phase.active get() = recording || this == Phase.Processing || this == Phase.Responding

// ---- panel state --------------------------------------------------------------------------------------------

/** Whether the panel is open, and what was typed. It outlives a turn of the phone, not the app: requests are not kept. */
class VoicePanelState : ViewModel() {
    var open by mutableStateOf(false)
    /** The text field is showing instead of the microphone button. */
    var typing by mutableStateOf(false)
    var draft by mutableStateOf("")
    /** The typed request of the current turn; null when it is spoken. */
    var asked by mutableStateOf<String?>(null)
    /** The last request ended because its button was taken away under the finger. */
    var interrupted by mutableStateOf(false)
    /** The press going on began a request, rather than ending one. */
    var began = false
}

/** What the panel's buttons do. */
data class VoicePanelActions(
    val mic: MicActions = MicActions(),
    val onType: () -> Unit = {},
    val onSpeak: () -> Unit = {},
    val onDraft: (String) -> Unit = {},
    val onSend: () -> Unit = {},
    val onOptIn: () -> Unit = {},
    val onAllowMic: () -> Unit = {},
    val onAppSettings: () -> Unit = {},
    val onDestination: (Destination) -> Unit = {},
    val onNewConversation: () -> Unit = {},
    /** Cancels what is going on and closes the panel. */
    val onClose: () -> Unit = {},
)

/** The assistant's button, wired to the panel: a press opens it at once, before the TV has answered. */
fun voiceMicActions(v: VoiceUi, panel: VoicePanelState, host: HostActions) = MicActions(
    onDown = {
        panel.began = !v.phase.recording
        panel.interrupted = false; panel.asked = null; panel.typing = false; panel.open = true
        host.voicePress()
    },
    onUp = host::voiceRelease,
    // Once the speech has ended, by itself or by this press, losing the button takes nothing back.
    onAbort = {
        if (!panel.began || v.phase == Phase.Processing || v.phase == Phase.Responding) host.voiceRelease()
        else { host.voiceCancel(); panel.interrupted = true }
    },
    onOpen = { panel.typing = !v.canSpeak && v.canType; panel.open = true },
)

/**
 * The panel over whatever screen is open. [voice] comes without its level, which changes many times a
 * second and is drawn by the meter alone from [levels].
 */
@Composable
fun VoicePanelHost(voice: VoiceUi, levels: Flow<Float>, tvName: String, panel: VoicePanelState, host: HostActions, onNotice: (String) -> Unit) {
    // Another TV or none: whatever the panel showed belonged to the one before.
    LaunchedEffect(voice.availability) { if (voice.availability == Availability.Hidden) panel.open = false }
    val close = {
        if (voice.phase.active) {
            host.voiceCancel()
            if (!voice.phase.recording || panel.asked != null) onNotice(VoiceWords.CANCELED_LATE)
        }
        host.voiceDismiss()
        panel.interrupted = false
        panel.open = false
    }
    VoiceHaptics(voice)
    BackHandler(panel.open) { close() }
    AnimatedVisibility(panel.open, enter = fadeIn(), exit = fadeOut()) {
        Box(Modifier.fillMaxSize().background(Cc.Scrim).clickable(interactionSource = null, indication = null, onClickLabel = "Close", onClick = close),
            contentAlignment = Alignment.BottomCenter) {
            Box(Modifier.animateEnterExit(slideInVertically { it }, slideOutVertically { it })) {
                VoicePanel(voice, tvName, typing = panel.typing, draft = panel.draft, asked = panel.asked, interrupted = panel.interrupted, levels = levels, actions = VoicePanelActions(
                    mic = voiceMicActions(voice, panel, host),
                    onType = { panel.typing = true }, onSpeak = { panel.typing = false },
                    onDraft = { panel.draft = it },
                    onSend = {
                        val text = panel.draft.trim()
                        panel.asked = text; panel.typing = false; panel.interrupted = false
                        host.voiceSendText(text)
                    },
                    onOptIn = { host.voiceOptIn(true) }, onAllowMic = host::allowMicrophone, onAppSettings = host::openAppSettings,
                    onDestination = host::voiceSetDestination,
                    onNewConversation = { host.voiceNewConversation(); host.voiceDismiss(); panel.asked = null; panel.draft = "" },
                    onClose = close,
                ))
            }
        }
    }
    // An answered request is not kept in the field; a failed one stays, to send again or change.
    LaunchedEffect(voice.phase) { if (voice.phase == Phase.Done) panel.draft = "" }
}

/** A buzz for what the eye may miss: the hold is on, the speech has been sent, it failed. */
@Composable
private fun VoiceHaptics(v: VoiceUi) {
    val haptics = LocalHapticFeedback.current
    var before by remember { mutableStateOf(v.phase) }
    LaunchedEffect(v.hold) { if (v.hold) haptics.performHapticFeedback(HapticFeedbackType.LongPress) }
    LaunchedEffect(v.phase) {
        if (before.recording && v.phase == Phase.Processing) haptics.performHapticFeedback(HapticFeedbackType.Confirm)
        if (v.phase == Phase.Failed) haptics.performHapticFeedback(HapticFeedbackType.Reject)
        before = v.phase
    }
}

// ---- panel --------------------------------------------------------------------------------------------------

/** Whether an answer to the assistant's question is still welcome; turns false by itself at [until]. */
@Composable
private fun stillWelcome(until: Long?): Boolean {
    val open by produceState(until != null && until > SystemClock.elapsedRealtime(), until) {
        val left = (until ?: 0) - SystemClock.elapsedRealtime()
        value = left > 0
        if (left > 0) { delay(left); value = false }
    }
    return open
}

/**
 * V01 The assistant's panel: what the microphone and the assistant are doing, the question, the answer,
 * and the way to cancel, type or answer. It shows only what the phone measured or the TV said.
 */
@Composable
fun VoicePanel(
    v: VoiceUi,
    tvName: String,
    typing: Boolean = false,
    draft: String = "",
    /** The typed request of this turn. */
    asked: String? = null,
    /** The button of the last request was taken away before the person had finished. */
    interrupted: Boolean = false,
    levels: Flow<Float> = emptyFlow(),
    actions: VoicePanelActions = VoicePanelActions(),
) {
    val insets = screenInsets()
    val shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    val blocked = VoiceWords.blocked(v, tvName).takeIf { !v.phase.active && v.phase != Phase.Done }
    val recording = v.phase.recording && asked == null
    val canAnswer = stillWelcome(v.followUpUntil)
    val quiet = v.phase == Phase.Idle || v.phase == Phase.Failed
    val step = when {
        // What went wrong is shown even when it also closed the assistant to this phone.
        v.phase == Phase.Failed && !typing && v.problem?.code != Problem.Code.MicPermission -> Step.TURN
        blocked != null -> Step.BLOCKED
        typing && !v.phase.active -> Step.TYPING
        v.canSpeak && !v.optedIn && quiet -> Step.OPT_IN
        v.canSpeak && !v.micGranted && quiet -> Step.PERMISSION
        v.problem?.code == Problem.Code.MicPermission && quiet -> Step.PERMISSION
        else -> Step.TURN
    }
    val text = when (step) {
        Step.BLOCKED -> blocked!!
        Step.TYPING -> VoiceText("Type to the assistant")
        Step.OPT_IN -> VoiceWords.optIn(tvName)
        Step.PERMISSION -> VoiceWords.MIC_PERMISSION
        Step.TURN -> if (interrupted && v.phase == Phase.Idle) VoiceWords.INTERRUPTED else VoiceWords.turn(v, tvName, asked != null, canAnswer)
    }
    val warning = step == Step.BLOCKED || step == Step.PERMISSION || (step == Step.TURN && v.phase == Phase.Failed)
    val turning = step == Step.TURN && v.phase.active
    val top: @Composable () -> Unit = {
        PanelTop(text.heading,
            tvName + when { !turning && v.phase != Phase.Done -> ""; asked != null -> "  ·  Typed"; step == Step.TURN -> "  ·  This phone’s microphone"; else -> "" },
            // The choice itself is below once nothing is going on.
            if (!turning) null else if (v.destination == Destination.Tv) "Answer on the TV" else "Answer on this phone only",
            warning, recording, closable = !turning, onClose = actions.onClose)
    }
    val buttons: @Composable () -> Unit = {
        Spacer(Modifier.height(16.dp))
        Column(Modifier.padding(horizontal = Cc.SideMargin), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            when (step) {
                Step.BLOCKED -> PrimaryButton("Close", actions.onClose)
                Step.TYPING -> {
                    PrimaryButton("Send", actions.onSend, icon = Icons.AutoMirrored.Outlined.Send, enabled = VoiceWords.sendable(draft))
                    if (v.canSpeak) TextAction("Speak instead", actions.onSpeak, icon = Icons.Outlined.Mic)
                }
                Step.OPT_IN -> {
                    PrimaryButton("Use the microphone", actions.onOptIn, icon = Icons.Outlined.Mic)
                    if (v.canType) TextAction("Type instead", actions.onType, icon = Icons.Outlined.Keyboard)
                }
                Step.PERMISSION -> {
                    PrimaryButton("Allow the microphone", actions.onAllowMic, icon = Icons.Outlined.Mic)
                    // Android stops asking after two refusals; then only its settings help.
                    TextAction("Open Android settings", actions.onAppSettings)
                    if (v.canType) TextAction("Type instead", actions.onType, icon = Icons.Outlined.Keyboard)
                }
                else -> if (blocked != null) PrimaryButton("Close", actions.onClose) else TurnButtons(v, asked != null, canAnswer, actions)
            }
        }
    }
    BoxWithConstraints(
        Modifier.padding(top = insets.calculateTopPadding()).widthIn(max = 560.dp).fillMaxWidth().clip(shape).background(Cc.Canvas).border(1.dp, Cc.Hairline, shape)
            // The panel itself takes taps, so only the space around it closes it.
            .clickable(interactionSource = null, indication = null, onClick = {})
            .semantics { paneTitle = "Assistant" }
            .consumeWindowInsets(PaddingValues(bottom = insets.calculateBottomPadding())).imePadding()
            .padding(bottom = insets.calculateBottomPadding() + 12.dp),
    ) {
        // Where the keyboard leaves too little, all of it scrolls. The body keeps its place, so the field keeps its focus.
        val cramped = maxHeight < PINNED_MIN
        Column {
            if (!cramped) top()
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                if (cramped) top()
                Column(Modifier.padding(horizontal = Cc.SideMargin)) {
                    if (text.note != null) Text(text.note, style = MaterialTheme.typography.bodyLarge, color = Cc.Secondary)
                    if (step == Step.TURN) {
                        if (recording) { Spacer(Modifier.height(16.dp)); LevelMeter(levels) }
                        Exchange(asked ?: v.transcript, asked != null || v.transcriptFinal, v.response, v.phase)
                    }
                    if (step == Step.TYPING) TypeField(draft, actions)
                    if ((step == Step.TURN || step == Step.TYPING) && !v.phase.active && Destination.Silent in v.destinations && Destination.Tv in v.destinations) {
                        Spacer(Modifier.height(14.dp))
                        Panel { DestinationRow(v.destination, tvName, actions.onDestination) }
                    }
                }
                if (cramped) buttons()
            }
            if (!cramped) buttons()
        }
    }
}

/** The title, a text field and two buttons, rounded up. */
private val PINNED_MIN = 300.dp

private enum class Step { BLOCKED, TYPING, OPT_IN, PERMISSION, TURN }

/** [closable] is false during a turn: then Cancel, below, is the one way out besides a swipe. */
@Composable
private fun PanelTop(heading: String, from: String, answer: String?, warning: Boolean, recording: Boolean, closable: Boolean, onClose: () -> Unit) {
    val close by rememberUpdatedState(onClose)
    val enough = with(LocalDensity.current) { 48.dp.toPx() }
    val pulled = remember { floatArrayOf(0f) }
    Column(
        Modifier.fillMaxWidth().pointerInput(enough) {
            detectVerticalDragGestures({ pulled[0] = 0f }, { if (pulled[0] > enough) close() }) { change, y -> change.consume(); pulled[0] += y } },
    ) {
        Box(Modifier.align(Alignment.CenterHorizontally).padding(top = 10.dp).size(width = 36.dp, height = 4.dp).clip(CircleShape).background(Cc.Secondary.copy(alpha = 0.4f)))
        Row(Modifier.padding(start = Cc.SideMargin, end = 8.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(when { warning -> Icons.Outlined.WarningAmber; recording -> Icons.Outlined.Mic; else -> Icons.Outlined.Tv }, null,
                Modifier.size(24.dp), tint = if (warning) Cc.Warning else Cc.Mint)
            Spacer(Modifier.width(14.dp))
            // While the microphone is on nothing is read out by itself: the phone's own voice would be in the recording.
            Column(Modifier.weight(1f).semantics(mergeDescendants = true) { heading(); if (!recording) liveRegion = LiveRegionMode.Polite }) {
                Text(heading, style = MaterialTheme.typography.headlineSmall)
                Text(from, style = MaterialTheme.typography.bodyMedium, color = Cc.Secondary)
                if (answer != null) Text(answer, style = MaterialTheme.typography.bodyMedium, color = Cc.Secondary)
            }
            if (closable) IconAction(Icons.Outlined.Close, "Close", onClose)
        }
    }
}

/** The question as it was heard or typed, and the answer as text. */
@Composable
private fun Exchange(question: String?, final: Boolean, answer: String?, phase: Phase) {
    if (!question.isNullOrBlank()) {
        Spacer(Modifier.height(14.dp))
        Text(if (final) "You asked" else "Hearing", style = MaterialTheme.typography.labelSmall, color = Cc.Secondary)
        Spacer(Modifier.height(2.dp))
        Text(question, style = MaterialTheme.typography.bodyLarge, color = if (final) Cc.Text else Cc.Secondary)
    }
    val said = answer?.takeIf { it.isNotBlank() } ?: "The assistant finished without saying anything.".takeIf { phase == Phase.Done }
    if (said != null) {
        Spacer(Modifier.height(14.dp))
        Text("Assistant", style = MaterialTheme.typography.labelSmall, color = Cc.Mint)
        Spacer(Modifier.height(2.dp))
        Text(said, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
    }
}

@Composable
private fun TypeField(draft: String, a: VoicePanelActions) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    Spacer(Modifier.height(6.dp))
    OutlinedTextField(
        value = draft, onValueChange = { a.onDraft(it.replace('\n', ' ')) }, label = { Text("Your request") }, maxLines = 4,
        isError = VoiceWords.length(draft) > VoiceWords.MAX_TEXT,
        supportingText = { Text("${VoiceWords.length(draft)} of ${VoiceWords.MAX_TEXT} characters") },
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Send),
        keyboardActions = KeyboardActions(onSend = { if (VoiceWords.sendable(draft)) a.onSend() }),
        colors = fieldColors(), modifier = Modifier.fillMaxWidth().focusRequester(focus),
    )
}

/** Where the TV gives the answer; this phone shows it as text either way. */
@Composable
private fun DestinationRow(d: Destination, tvName: String, onChange: (Destination) -> Unit) =
    ToggleRow("Answer on the TV", if (d == Destination.Tv) "$tvName shows it, and speaks it if that’s on there" else "Only as text on this phone",
        Icons.Outlined.Tv, d == Destination.Tv, { onChange(if (it) Destination.Tv else Destination.Silent) })

@Composable
private fun TurnButtons(v: VoiceUi, typed: Boolean, canAnswer: Boolean, a: VoicePanelActions) {
    val active = v.phase.active
    val listening = v.phase.recording && !typed
    if (v.canSpeak && v.optedIn && v.micGranted) {
        val label = when {
            listening -> "Send what you said"
            canAnswer -> "Tap to answer"
            v.phase == Phase.Idle || active -> "Speak"
            else -> "Ask again"
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Side { if (v.canType && !active) RoundButton(Icons.Outlined.Keyboard, "Type instead", a.onType, size = 52.dp) }
            TalkButton(if (listening) Icons.AutoMirrored.Outlined.Send else Icons.Outlined.Mic, label, a.mic, enabled = !active || listening)
            Side { if (active) RoundButton(Icons.Outlined.Close, "Cancel", a.onClose, size = 52.dp) }
        }
    } else if (active) TextAction("Cancel", a.onClose, icon = Icons.Outlined.Close)
    else if (v.canType) PrimaryButton(if (canAnswer) "Type your answer" else "Type a request", a.onType, icon = Icons.Outlined.Keyboard)
    else PrimaryButton("Close", a.onClose)
    if (v.phase == Phase.Done) TextAction("Start a new conversation", a.onNewConversation)
}

@Composable
private fun Side(content: @Composable () -> Unit) = Box(Modifier.size(52.dp)) { content() }

/** True when the person has turned animations off in Android. */
@Composable
private fun reducedMotion(): Boolean {
    val resolver = LocalContext.current.contentResolver
    return remember(resolver) { Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }
}

private const val BARS = 33

/** How loud the microphone hears you: one bar for every measurement, newest on the right. A plain line without motion. */
@Composable
fun LevelMeter(levels: Flow<Float>) {
    val bars = remember { mutableStateListOf<Float>().apply { repeat(BARS) { add(0f) } } }
    LaunchedEffect(levels) { levels.collect { bars.removeAt(0); bars.add(it.coerceIn(0f, 1f)) } }
    val said = Modifier.semantics { contentDescription = "Microphone on" }
    if (reducedMotion()) Box(said.fillMaxWidth().height(48.dp), contentAlignment = Alignment.Center) { ProgressLine(bars.last(), height = 8.dp) }
    else Row(said.fillMaxWidth().height(48.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        bars.forEach { Box(Modifier.width(4.dp).height(4.dp + 44.dp * it).clip(CircleShape).background(Cc.Mint)) }
    }
}

// ---- settings -----------------------------------------------------------------------------------------------

/** What P21 shows about the assistant; null hides the section. */
data class AssistantSettings(
    val optedIn: Boolean,
    val micGranted: Boolean,
    /** Where answers go on the active TV; null when there is nothing to choose. */
    val destination: Destination?,
    val tvName: String,
    /** Why the assistant can't be used now. */
    val note: VoiceText?,
)

/** The opt-in can always be taken back, so the section stays while it is on, whatever the TV says. */
fun assistantSettings(v: VoiceUi, tvName: String): AssistantSettings? =
    if (v.availability == Availability.Hidden && !v.optedIn) null
    else AssistantSettings(v.optedIn, v.micGranted, v.destination.takeIf { Destination.Tv in v.destinations && Destination.Silent in v.destinations },
        tvName, VoiceWords.blocked(v, tvName).takeIf { v.availability != Availability.Hidden })

/** The Assistant section of More (P21): only what works in this version. */
@Composable
fun AssistantSection(m: AssistantSettings, onMicrophone: (Boolean) -> Unit, onDestination: (Destination) -> Unit, onAllowMic: () -> Unit) {
    SectionHeader("Assistant", color = Cc.Secondary)
    Spacer(Modifier.height(8.dp))
    Panel {
        if (m.note != null) {
            PanelRow(m.note.heading, null, Icons.Outlined.WarningAmber, iconTint = Cc.Warning)
            Text(m.note.note!!, style = MaterialTheme.typography.bodyMedium, color = Cc.Secondary, modifier = Modifier.padding(start = 58.dp, end = 16.dp, bottom = 14.dp))
            PanelDivider()
        }
        ToggleRow("Use this phone’s microphone", if (m.optedIn) VoiceWords.MIC_IN_USE else "Off: requests can only be typed", Icons.Outlined.Mic, m.optedIn, onMicrophone)
        if (m.optedIn && !m.micGranted) {
            PanelDivider()
            PanelRow("Microphone not allowed", "Tap to let Android allow it", Icons.Outlined.MicOff, iconTint = Cc.Warning, onClick = onAllowMic)
        }
        if (m.destination != null) {
            PanelDivider()
            DestinationRow(m.destination, m.tvName, onDestination)
        }
    }
}
