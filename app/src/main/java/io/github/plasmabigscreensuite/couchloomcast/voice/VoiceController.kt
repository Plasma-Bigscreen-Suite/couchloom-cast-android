package io.github.plasmabigscreensuite.couchloomcast.voice

import io.github.plasmabigscreensuite.couchloomcast.core.AssistState
import io.github.plasmabigscreensuite.couchloomcast.core.Permissions
import io.github.plasmabigscreensuite.couchloomcast.net.ApiException
import io.github.plasmabigscreensuite.couchloomcast.net.ReceiverApi
import io.github.plasmabigscreensuite.couchloomcast.net.UnreadableAnswerException
import io.github.plasmabigscreensuite.couchloomcast.store.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.IOException

/** The active TV as far as voice needs to know it. */
data class VoiceTv(
    val id: String,
    val link: Link,
    /** The way to it; null while there is none. */
    val api: ReceiverApi?,
    val permissions: Permissions?,
    val assist: AssistState?,
) {
    enum class Link { WAITING, ONLINE, OFFLINE }
}

/**
 * The assistant of the active TV, used from this phone: whether it can be, one turn at a time, and when the
 * microphone may be open. That is only between a press and the end of the speech, with the app on screen,
 * and after the person turned it on here and in Android. There is no service: nothing listens in the background.
 */
class VoiceController(
    private val scope: CoroutineScope,
    private val settings: Settings,
    /** Null where the app has none to offer. */
    private val microphone: Microphone?,
    private val now: () -> Long,
    private val log: (String) -> Unit,
) : VoiceActions {
    private val _ui = MutableStateFlow(VoiceUi(optedIn = settings.values.value.voiceMicrophone))
    val ui: StateFlow<VoiceUi> = _ui.asStateFlow()

    private var tv: VoiceTv? = null
    /** The TV said what it offers this phone. */
    private var known = false
    private var asking: Job? = null
    private var session: VoiceSession? = null
    private var visible = false
    private var newConversation = false
    private var followUp: Job? = null

    // ---- the TV ----------------------------------------------------------------------------------

    /** The active TV, or what is known of it, changed. Null: none that can be used. */
    fun onTv(next: VoiceTv?) {
        val before = tv
        tv = next
        if (next?.id != before?.id) {
            // The question was for the other TV.
            session?.cancel()
            asking?.cancel()
            known = false
            newConversation = false
            _ui.value = VoiceUi(optedIn = _ui.value.optedIn, micGranted = _ui.value.micGranted)
            if (next != null) _ui.update { it.copy(destination = Destination.entries.firstOrNull { d -> d.wire == settings.voiceDestination(next.id) } ?: Destination.Tv) }
        }
        when (next?.link) {
            null, VoiceTv.Link.WAITING -> asking?.cancel()
            VoiceTv.Link.ONLINE -> ask(next)
            VoiceTv.Link.OFFLINE -> {
                asking?.cancel()
                if (known) _ui.update { it.copy(availability = Availability.Unavailable(Availability.Reason.TvOffline)) }
            }
        }
    }

    /** Asks the TV what it offers this phone. One without voice says so in what it leaves out, and is asked nothing. */
    private fun ask(tv: VoiceTv) {
        asking?.cancel()
        val may = tv.permissions?.assistUse ?: return offer(Availability.TvNeedsUpdate)
        asking = scope.launch {
            while (true) {
                try {
                    if (tv.api!!.info().capabilities.assist == null) return@launch offer(Availability.TvNeedsUpdate)
                    if (!may) return@launch offer(Availability.NotAllowed)
                    return@launch adopt(tv.api.assist())
                } catch (e: ApiException) {
                    return@launch offer(if (e.code == "forbidden") Availability.NotAllowed else Availability.Unavailable(Availability.Reason.Unknown))
                } catch (_: UnreadableAnswerException) {
                    return@launch offer(Availability.Unavailable(Availability.Reason.Unknown))
                } catch (_: IOException) { delay(ASK_AGAIN_MS) }
            }
        }
    }

    private fun offer(availability: Availability, speak: Boolean = false, write: Boolean = false, destinations: List<Destination> = emptyList()) {
        _ui.update {
            it.copy(availability = availability, canSpeak = speak, canType = write, destinations = destinations,
                destination = if (destinations.isEmpty() || it.destination in destinations) it.destination else destinations.first())
        }
    }

    private fun adopt(s: AssistStatus) {
        known = true
        val speak = s.allowed.audio && VoiceOut.PHONE in s.sources && s.audio?.ours == true && microphone != null
        val write = s.allowed.text && VoiceOut.TEXT in s.sources
        val destinations = Destination.entries.filter { it.wire in s.destinations }
        offer(when {
            !s.allowed.use || !(s.allowed.audio || s.allowed.text) -> Availability.NotAllowed
            !s.available -> Availability.Unavailable(VoiceProblems.unavailable(s.reason))
            else -> Availability.Ready
        }, speak, write, destinations)
    }

    // ---- turns -----------------------------------------------------------------------------------

    private val running get() = session?.takeIf { !it.over }

    override fun voicePress() {
        running?.let { if (it.speaking && !_ui.value.hold) it.finish(); return }
        val u = _ui.value
        if (u.availability != Availability.Ready || !u.optedIn || !visible) return
        if (!u.canSpeak) return refuse(Problem.Code.NotAllowed)
        if (!u.micGranted) return refuse(Problem.Code.MicPermission)
        begin(null)
    }

    override fun voiceRelease() { running?.release() }

    override fun voiceSendText(text: String) {
        val u = _ui.value
        val clean = VoiceOut.clean(text)
        if (u.availability != Availability.Ready || clean.isEmpty()) return
        // Someone who starts to type has stopped talking; a request that is being answered goes on.
        running?.let { if (it.speaking) it.cancel() else return }
        if (!u.canType) return refuse(Problem.Code.NotAllowed)
        if (clean.codePointCount(0, clean.length) > VoiceOut.TEXT_MAX) return refuse(Problem.Code.TextTooLong)
        begin(clean)
    }

    private fun refuse(code: Problem.Code) = _ui.update { it.cleared(Phase.Failed).copy(problem = Problem(code)) }

    private fun begin(text: String?) {
        val api = tv?.api ?: return refuse(Problem.Code.Offline)
        followUp?.cancel()
        val before = session?.gone
        VoiceSession(scope, now, text, _ui.value.destination, newConversation, api::assistSession, microphone,
            show = { f -> _ui.update(f); followUpEnds() }, accepted = { newConversation = false }, log)
            .also { session = it }.start(before)
    }

    /** "Tap to answer" goes away when the assistant no longer waits. */
    private fun followUpEnds() {
        val until = _ui.value.followUpUntil ?: return
        followUp?.cancel()
        followUp = scope.launch { delay(until - now()); _ui.update { it.copy(followUpUntil = null) } }
    }

    override fun voiceCancel() { running?.cancel() }

    override fun voiceSetDestination(destination: Destination) {
        val id = tv?.id ?: return
        if (destination !in _ui.value.destinations) return
        settings.setVoiceDestination(id, destination.wire)
        _ui.update { it.copy(destination = destination) }
    }

    override fun voiceNewConversation() {
        newConversation = true
        followUp?.cancel()
        _ui.update { it.copy(followUpUntil = null) }
    }

    override fun voiceDismiss() {
        if (running != null) return
        followUp?.cancel()
        _ui.update { it.cleared(Phase.Idle) }
    }

    // ---- when the microphone may be open -----------------------------------------------------------

    override fun voiceOptIn(on: Boolean) {
        settings.set("voice_microphone", on)
        _ui.update { it.copy(optedIn = on) }
        if (!on) running?.takeIf { it.speaking }?.cancel()
    }

    override fun voiceMicPermission(granted: Boolean) {
        _ui.update { it.copy(micGranted = granted) }
        if (!granted) running?.takeIf { it.speaking }?.fail(Problem.Code.MicPermission)
    }

    /** Leaving the app and locking the phone end the speech. A request that is already sent runs on. */
    override fun voiceForeground(visible: Boolean) {
        this.visible = visible
        if (!visible) running?.takeIf { it.speaking }?.cancel()
    }

    private companion object {
        const val ASK_AGAIN_MS = 5_000L
    }
}
