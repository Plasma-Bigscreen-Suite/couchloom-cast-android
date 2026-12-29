package io.github.plasmabigscreensuite.couchloomcast.testing

import io.github.plasmabigscreensuite.couchloomcast.voice.Microphone
import io.github.plasmabigscreensuite.couchloomcast.voice.Speech
import java.nio.ByteBuffer

/** A microphone that hears what a test says. Its frames are numbered, so a test sees which arrived, and in which order. */
class FakeMicrophone : Microphone {
    /** Every press that opened it. */
    var opens = 0
    /** The microphone is on now. */
    @Volatile var open = false
    @Volatile private var listener: Microphone.Listener? = null
    private var frames = 0

    override fun open(listener: Microphone.Listener): Microphone.Recording {
        check(!open) { "the microphone is already open" }
        opens++; open = true; frames = 0
        this.listener = listener
        listener.started()
        return Microphone.Recording { if (this.listener === listener) open = false }
    }

    /** 20 ms of sound: frame number n holds n in its first four bytes. */
    fun hear(count: Int = 1) = repeat(count) { if (open) listener!!.audio(ByteArray(Speech.FRAME).also { ByteBuffer.wrap(it).putInt(frames++) }) }

    /** It stops by itself. */
    fun end(why: Microphone.End) { open = false; listener!!.ended(why) }

    companion object { fun number(frame: ByteArray): Int = ByteBuffer.wrap(frame).int }
}
