package io.github.plasmabigscreensuite.couchloomcast.mirror.audio

/** Whether this phone can hand over what it plays; [Unavailable.reason] is written for people. */
sealed interface AudioAvailability {
    data object Available : AudioAvailability
    data class Unavailable(val reason: String) : AudioAvailability
}

/**
 * The rules and words of sharing the phone's sound while mirroring, without Android: whether audio
 * is asked for, why it is not, and what the "Share device audio" switch shows.
 */
object MirrorAudio {
    /** Playback capture (`AudioPlaybackCaptureConfiguration`) exists from Android 10. */
    const val MIN_SDK = 29

    const val TOO_OLD = "Sharing audio needs Android 10 or later. The TV shows the picture only."
    const val NOT_ALLOWED = "This app isn’t allowed to record audio, so the TV shows the picture only. You can allow it in Android’s settings."
    const val TV_CANNOT = "This TV can’t play phone audio yet. It shows the picture only."
    const val REFUSED = "Android didn’t let the app share audio, so the TV shows the picture only."
    const val STOPPED = "Audio sharing stopped. The TV still shows the picture."
    const val OFF_AT_START = "To add audio, stop mirroring and start again with this on."
    const val CHECKING = "Checking whether this TV can play phone audio…"
    const val OFFER = "The TV plays what your phone plays. Some apps may prevent audio sharing."
    const val PERMISSION = "Android asks to record audio for this. It’s only for what your phone plays, never the microphone."
    const val SHARING = "The TV plays what your phone plays. Some apps may prevent audio sharing."
    const val PAUSED = "Your phone’s audio isn’t sent to the TV right now."
    const val WAITING = "The TV plays it again when it shows your screen."
    const val TV_FAILED = "The TV can’t play the audio right now. It still shows the picture."

    fun availability(sdk: Int, recordAudioGranted: Boolean): AudioAvailability = when {
        sdk < MIN_SDK -> AudioAvailability.Unavailable(TOO_OLD)
        !recordAudioGranted -> AudioAvailability.Unavailable(NOT_ALLOWED)
        else -> AudioAvailability.Available
    }

    /** Ask for the audio permission only when its answer matters: wanted, possible here, and the TV plays it. */
    fun needsPermission(wanted: Boolean, sdk: Int, tvPlays: Boolean?, recordAudioGranted: Boolean): Boolean =
        wanted && sdk >= MIN_SDK && tvPlays == true && !recordAudioGranted

    /** Why a session starts without audio, or null when audio is asked of the TV. */
    fun withoutAudio(wanted: Boolean, availability: AudioAvailability, tvPlays: Boolean?): String? = when {
        !wanted -> OFF_AT_START
        tvPlays != true -> TV_CANNOT
        availability is AudioAvailability.Unavailable -> availability.reason
        else -> null
    }

    /** The "Share device audio" switch. [explainPermission]: say what the permission is for. */
    data class Switch(val checked: Boolean, val enabled: Boolean, val text: String, val explainPermission: Boolean = false)

    /**
     * [included]: null outside a session, else whether the session carries audio ([note] says why
     * not). [tvAudio] is the TV's own report (`mirror.audio` in the snapshot). [waiting]: the TV
     * shows something else for now.
     */
    fun switch(sdk: Int, wanted: Boolean, tvPlays: Boolean?, included: Boolean? = null, note: String? = null, tvAudio: String? = null, waiting: Boolean = false): Switch = when {
        included == false -> Switch(checked = false, enabled = false, text = note ?: OFF_AT_START)
        included == true -> Switch(wanted, enabled = true, text = when {
            !wanted -> PAUSED
            waiting -> WAITING
            tvAudio == "unavailable" -> TV_FAILED
            else -> SHARING
        })
        sdk < MIN_SDK -> Switch(checked = false, enabled = false, text = TOO_OLD)
        tvPlays == null -> Switch(checked = false, enabled = false, text = CHECKING)
        !tvPlays -> Switch(checked = false, enabled = false, text = TV_CANNOT)
        else -> Switch(wanted, enabled = true, text = OFFER, explainPermission = wanted)
    }
}
