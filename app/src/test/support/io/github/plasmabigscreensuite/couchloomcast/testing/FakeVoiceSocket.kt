package io.github.plasmabigscreensuite.couchloomcast.testing

import io.github.plasmabigscreensuite.couchloomcast.core.Fixtures
import io.github.plasmabigscreensuite.couchloomcast.core.WireJson
import io.github.plasmabigscreensuite.couchloomcast.voice.VoiceSocket
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** The session socket with a test on the TV's side of it. */
class FakeVoiceSocket(private val phone: VoiceSocket.Listener) : VoiceSocket {
    /** What the phone sent, in order: [JsonObject]s and [ByteArray]s. */
    val sent = mutableListOf<Any>()
    val messages get() = sent.filterIsInstance<JsonObject>()
    val types get() = messages.map { it["type"]!!.jsonPrimitive.content }
    val audio get() = sent.filterIsInstance<ByteArray>()
    override var waiting = 0L
    var closed = false
    var aborted = false

    override fun send(message: String) { sent += WireJson.parseToJsonElement(message).jsonObject }
    override fun send(audio: ByteArray) { sent += audio }
    override fun close() { closed = true }
    override fun abort() { aborted = true }

    fun open() = phone.opened()
    fun say(message: String) = phone.message(message)
    /** A message from the contract's fixtures (`voice/<name>.json`). */
    fun fixture(name: String) = say(Fixtures.voice("$name.json").toString())
    fun drop(code: Int? = null, http: Int? = null) = phone.closed(code, http)
}
