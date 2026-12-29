package io.github.plasmabigscreensuite.couchloomcast.voice

import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString.Companion.toByteString
import java.util.concurrent.TimeUnit

/** The socket of one turn (`GET /api/v1/assist/session`): sound and control up, what the assistant says down. */
interface VoiceSocket {
    /** Bytes accepted here that have not gone out yet. */
    val waiting: Long
    fun send(message: String)
    fun send(audio: ByteArray)
    /** Closes after everything sent so far. */
    fun close()
    /** Closes now; what waits is lost. */
    fun abort()

    /** Called on the network's threads, in order; [closed] is the last call and always comes. */
    interface Listener {
        fun opened()
        fun message(text: String)
        /** [code] is the TV's close code, null when the connection broke. [http] is set when the TV refused to open it. */
        fun closed(code: Int?, http: Int?)
    }
}

/** [VoiceSocket] on the TV's pinned, signed-in client. */
class OkHttpVoiceSocket(client: OkHttpClient, request: Request, private val listener: VoiceSocket.Listener) : VoiceSocket {
    // Its own connection: one kept from an earlier request may be dead, and a spoken request is not sent twice.
    private val socket: WebSocket = client.newBuilder()
        .connectionPool(ConnectionPool(0, 1, TimeUnit.SECONDS))
        .pingInterval(PING_SECONDS, TimeUnit.SECONDS)
        .build()
        .newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) = listener.opened()
            override fun onMessage(webSocket: WebSocket, text: String) = listener.message(text)
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(NORMAL, null) }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = listener.closed(code, null)
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = listener.closed(null, response?.code)
        })

    override val waiting: Long get() = socket.queueSize()
    override fun send(message: String) { socket.send(message) }
    override fun send(audio: ByteArray) { socket.send(audio.toByteString()) }
    override fun close() { socket.close(NORMAL, null) }
    override fun abort() = socket.cancel()

    private companion object {
        const val NORMAL = 1000
        /** Finds a dead connection while the phone only waits for the answer. */
        const val PING_SECONDS = 5L
    }
}
