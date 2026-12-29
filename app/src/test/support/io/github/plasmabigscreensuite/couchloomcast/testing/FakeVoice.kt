package io.github.plasmabigscreensuite.couchloomcast.testing

import io.github.plasmabigscreensuite.couchloomcast.voice.Availability
import io.github.plasmabigscreensuite.couchloomcast.voice.Destination
import io.github.plasmabigscreensuite.couchloomcast.voice.Phase
import io.github.plasmabigscreensuite.couchloomcast.voice.VoiceActions
import io.github.plasmabigscreensuite.couchloomcast.voice.VoiceUi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/**
 * The voice seam for tests of the screens: records every call in [calls] and changes [ui] only as far as a
 * screen can see at once. A test sets everything the TV would answer in [ui] itself.
 */
class FakeVoice(initial: VoiceUi = ready) : VoiceActions {
    val ui = MutableStateFlow(initial)
    val calls = mutableListOf<String>()

    override fun voicePress() { calls += "press"; ui.update { it.copy(phase = Phase.Connecting, problem = null) } }
    override fun voiceRelease() { calls += "release"; ui.update { it.copy(hold = false) } }
    override fun voiceCancel() { calls += "cancel"; ui.update { it.copy(phase = Phase.Idle, hold = false, level = 0f) } }
    override fun voiceSendText(text: String) { calls += "text:$text"; ui.update { it.copy(phase = Phase.Connecting, problem = null) } }
    override fun voiceSetDestination(destination: Destination) { calls += "destination:${destination.wire}"; ui.update { it.copy(destination = destination) } }
    override fun voiceOptIn(on: Boolean) { calls += "optIn:$on"; ui.update { it.copy(optedIn = on) } }
    override fun voiceMicPermission(granted: Boolean) { calls += "micPermission:$granted"; ui.update { it.copy(micGranted = granted) } }
    override fun voiceNewConversation() { calls += "newConversation"; ui.update { it.copy(followUpUntil = null) } }
    override fun voiceDismiss() { calls += "dismiss"; ui.update { it.copy(phase = Phase.Idle, transcript = null, response = null, followUpUntil = null, problem = null) } }
    override fun voiceForeground(visible: Boolean) { calls += "foreground:$visible" }

    companion object {
        /** A TV that takes everything, a phone that is set up for it, nothing going on. */
        val ready = VoiceUi(availability = Availability.Ready, canSpeak = true, canType = true, optedIn = true, micGranted = true,
            destinations = Destination.entries)
    }
}
