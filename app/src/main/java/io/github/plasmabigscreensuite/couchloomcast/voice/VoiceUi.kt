package io.github.plasmabigscreensuite.couchloomcast.voice

/** Whether the assistant of the active TV can be used from this phone, and if not, why. */
sealed interface Availability {
    /** No TV, or not known yet: voice is not shown at all. */
    data object Hidden : Availability
    /** The TV's Couchloom Cast has no voice. Nothing about voice is ever sent to it. */
    data object TvNeedsUpdate : Availability
    /** The owner has not allowed this phone. They do that on the TV: Couchloom Cast, Phones, this phone. */
    data object NotAllowed : Availability
    data class Unavailable(val reason: Reason) : Availability
    data object Ready : Availability

    enum class Reason {
        /** The TV has no assistant. */
        NotInstalled,
        /** The TV's assistant is too old for a phone. */
        Outdated,
        /** The assistant has not been set up with Home Assistant. */
        NotConfigured,
        /** The assistant can't reach Home Assistant. */
        Disconnected,
        Locked,
        /** The phone has no connection to the TV. */
        TvOffline,
        /** A reason this app doesn't know. */
        Unknown,
    }
}

enum class Phase {
    Idle,
    /** The recorder already runs; the TV has not accepted the turn yet. */
    Connecting,
    Listening, Processing, Responding,
    /** The answer is known. */
    Done,
    /** [VoiceUi.problem] says why. */
    Failed,
}

/** Why a turn failed. The screens own the words. */
data class Problem(
    val code: Code,
    /** The request had reached the assistant: what it asked for may have happened. */
    val actionMayHaveRun: Boolean = false,
) {
    enum class Code {
        /** The owner has not allowed this phone, or this way of asking, or took that back during the turn. */
        NotAllowed,
        /** Someone else is using the assistant. */
        Busy,
        /** Too many requests in a minute. */
        RateLimited,
        NotInstalled, Outdated, NotConfigured, Disconnected, Locked,
        /** The assistant on the TV stopped during the turn. */
        AssistGone,
        /** The sound did not get through quickly enough: to the TV, or from there to Home Assistant. Not the person's doing. */
        Stalled,
        /** The TV doesn't offer this way of asking or answering. */
        Unsupported,
        /** More was said than one request may hold. */
        TooLong,
        TextTooLong,
        NoSpeech,
        /** Home Assistant didn't answer in time. */
        Timeout,
        /** The speech could not be turned into text. */
        SpeechFailed,
        /** The conversation agent failed. */
        AgentFailed,
        Internal,
        /** The TV could not be reached or did not answer; nothing that was said was sent. */
        Offline,
        /** The connection broke during the turn. */
        ConnectionLost,
        /** Someone at the TV cancelled the turn or took over. */
        StoppedOnTv,
        /** The TV removed this phone during the turn. */
        Revoked,
        /** Couchloom Cast on the TV is stopping or restarting. */
        TvShutDown,
        /** Android's microphone permission is missing or was withdrawn. */
        MicPermission,
        /** The microphone could not be opened. */
        MicUnavailable,
        /** Android gave no sound: a call, another app, or the microphone switched off for all apps. */
        MicInterrupted,
    }
}

/** Where the TV gives the answer. The phone shows it as text in both cases. */
enum class Destination(val wire: String) {
    Tv("tv"),
    /** Nothing is shown or spoken on the TV. */
    Silent("silent"),
}

/** Everything the screens show of the assistant. */
data class VoiceUi(
    val availability: Availability = Availability.Hidden,
    /** The TV takes this phone's microphone, typed requests. */
    val canSpeak: Boolean = false, val canType: Boolean = false,
    /** The person turned on the phone's microphone for the assistant in this app; Android's own permission is [micGranted]. */
    val optedIn: Boolean = false, val micGranted: Boolean = false,
    val phase: Phase = Phase.Idle,
    /** The button is held: letting go ends the speech. */
    val hold: Boolean = false,
    /** 0..1, from the phone's own samples. */
    val level: Float = 0f,
    val transcript: String? = null, val transcriptFinal: Boolean = false,
    val response: String? = null,
    /** Elapsed-realtime deadline for "tap to answer"; null when the assistant asked nothing back. */
    val followUpUntil: Long? = null,
    val problem: Problem? = null,
    val destination: Destination = Destination.Tv, val destinations: List<Destination> = emptyList(),
)

interface VoiceActions {
    /**
     * Button down and button up. Without the opt-in a press does nothing; without Android's permission it
     * fails with [Problem.Code.MicPermission]. A press while listening after a tap sends what was said.
     */
    fun voicePress(); fun voiceRelease(); fun voiceCancel()
    /** Needs neither the opt-in nor the microphone permission. */
    fun voiceSendText(text: String)
    fun voiceSetDestination(destination: Destination)
    fun voiceOptIn(on: Boolean); fun voiceMicPermission(granted: Boolean)
    /** The next turn starts a new conversation; [voiceDismiss] clears the finished turn from the screen. */
    fun voiceNewConversation(); fun voiceDismiss()
    /** From the activity: false stops recording and cancels listening. */
    fun voiceForeground(visible: Boolean)
}
