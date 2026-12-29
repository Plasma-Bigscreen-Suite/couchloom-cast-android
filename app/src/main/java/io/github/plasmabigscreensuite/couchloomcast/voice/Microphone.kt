package io.github.plasmabigscreensuite.couchloomcast.voice

/**
 * The phone's microphone for one request at a time. It has nothing to do with the sound of a mirror
 * (`mirror/audio`), which is what the phone plays and never comes from here.
 */
fun interface Microphone {
    /** Starts recording. [listener] is called on the recorder's thread. */
    fun open(listener: Listener): Recording

    interface Listener {
        /** The recorder runs. */
        fun started()
        /** The next [Speech.FRAME]; the array is the listener's. */
        fun audio(frame: ByteArray)
        /** It ended by itself; not called after [Recording.close]. */
        fun ended(why: End)
    }

    fun interface Recording {
        /** Stops recording and gives the microphone back. Returns at once; may be called twice. */
        fun close()
    }

    enum class End {
        /** Android's permission is missing. */
        DENIED,
        /** It could not be opened, or broke. */
        FAILED,
        /** Android gives no sound: a call, another app, or the microphone switched off for all apps. */
        TAKEN,
    }
}
