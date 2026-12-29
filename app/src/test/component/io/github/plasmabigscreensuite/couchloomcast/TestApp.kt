package io.github.plasmabigscreensuite.couchloomcast

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.database.MatrixCursor
import android.provider.OpenableColumns
import android.net.Uri
import android.os.Looper
import io.github.plasmabigscreensuite.couchloomcast.core.EncoderAbility
import io.github.plasmabigscreensuite.couchloomcast.core.MirrorPlan
import io.github.plasmabigscreensuite.couchloomcast.core.MirrorStat
import io.github.plasmabigscreensuite.couchloomcast.mirror.MirrorTransport
import io.github.plasmabigscreensuite.couchloomcast.mirror.audio.MirrorAudioSender
import io.github.plasmabigscreensuite.couchloomcast.net.Endpoint
import io.github.plasmabigscreensuite.couchloomcast.net.ReceiverApi
import io.github.plasmabigscreensuite.couchloomcast.store.PairedTv
import io.github.plasmabigscreensuite.couchloomcast.store.TokenSealer
import io.github.plasmabigscreensuite.couchloomcast.testing.FakeAudioSender
import io.github.plasmabigscreensuite.couchloomcast.testing.FakeMicrophone
import io.github.plasmabigscreensuite.couchloomcast.testing.FakeReceiverApi
import io.github.plasmabigscreensuite.couchloomcast.testing.PlainSealer
import kotlinx.serialization.json.JsonObject
import org.robolectric.Shadows.shadowOf

const val TEST_PIN = "q3Vt8bW1fixtureZp0Lk7Hn2xYcR5sDmA9eJ4uGvT6o"

/** The app with its platform edges replaced: a scripted TV, a recording mirror transport, a plain sealer. */
class TestApp : CouchloomApplication() {
    val api = FakeReceiverApi()
    val transport = FakeMirrorTransport()
    val endpoints = mutableListOf<Endpoint>()

    override fun newSealer(): TokenSealer = PlainSealer()
    override fun newApi(endpoint: Endpoint, onPinSeen: (String) -> Unit): ReceiverApi { endpoints += endpoint; return api }
    val microphone = FakeMicrophone()
    override fun newMicrophone() = microphone
    /** What the phone can encode: nothing in hardware, unless a test says so. */
    var hardware: Set<String> = emptySet()
    override val encoders = object : EncoderAbility {
        override fun hardware(codec: String) = codec in hardware
        override fun keepsUp(codec: String, width: Int, height: Int, fps: Int) = codec in hardware
    }
    val sound = FakeAudioSender()
    /** Speaks for libwebrtc when the audio capture breaks. */
    lateinit var soundFailed: () -> Unit
    override fun newMirrorAudio(context: Context, onFailed: () -> Unit): MirrorAudioSender { soundFailed = onFailed; return sound }
    override fun newMirrorTransport(context: Context, audio: MirrorAudioSender): MirrorTransport { transport.created++; transport.audio = audio; return transport }

    /** Pairs the fixture TV at [host]:[port] and connects to it. */
    fun pair(host: String = "192.0.2.10", port: Int = 8771, pin: String = TEST_PIN, connect: Boolean = true): PairedTv {
        val tv = store.add(api.snapshot.tv.id, "Living Room TV", host, port, pin, "d-1", "tok-1")
        idle()
        if (connect) { controller.selectTv(tv.tvId); idle() }
        return tv
    }
}

/** Runs what is due on the main looper (the app's coroutines run there). */
fun idle() = shadowOf(Looper.getMainLooper()).idle()

/** Records what the mirror service asks of the transport and lets a test speak for libwebrtc. */
class FakeMirrorTransport : MirrorTransport {
    lateinit var audio: MirrorAudioSender
    val calls = mutableListOf<String>()
    var created = 0
    var result: Intent? = null
    lateinit var listener: MirrorTransport.Listener
    lateinit var plan: MirrorPlan
    /** What libwebrtc would report next; null: no report comes. */
    var stats: (() -> List<MirrorStat>)? = null

    override fun start(projectionResult: Intent, width: Int, height: Int, plan: MirrorPlan, listener: MirrorTransport.Listener) {
        calls += "start ${width}x$height"; result = projectionResult; this.plan = plan; this.listener = listener
    }
    override fun applyAnswer(sdp: String) { calls += "answer $sdp" }
    override fun addCandidate(candidate: String, sdpMid: String?, sdpMLineIndex: Int) { calls += "candidate $candidate $sdpMid $sdpMLineIndex" }
    override fun resize(width: Int, height: Int) { calls += "resize ${width}x$height" }
    override fun setFloor(kbps: Int) { calls += "floor $kbps" }
    override fun stats(result: (List<MirrorStat>) -> Unit) { stats?.let { result(it()) } }
    override fun stop() { calls += "stop" }
}

/** Answers content types by file extension, like a media provider; `/boom` fails. */
class TypedProvider : ContentProvider() {
    override fun onCreate() = true
    override fun getType(uri: Uri): String? {
        val p = uri.path ?: return null
        if (p.endsWith("/boom")) throw SecurityException("no grant")
        return when (p.substringAfterLast('.', "")) {
            "mp4" -> "video/mp4"; "jpg" -> "image/jpeg"; "png" -> "image/png"; "mp3" -> "audio/mpeg"; "txt" -> "text/plain"; else -> null
        }
    }
    /** Name and size by file name: `gone*` has no cursor, `empty*` no row, `unsized*` no size, `huge*` 9 GB, others 1000 bytes. */
    override fun query(uri: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor? {
        val name = uri.lastPathSegment ?: return null
        if (name == "boom") throw SecurityException("no grant")
        if (name.startsWith("gone")) return null
        val c = MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE))
        if (name.startsWith("empty")) return c
        val size: Long? = when { name.startsWith("unsized") -> null; name.startsWith("huge") -> 9L shl 30; else -> 1000L }
        c.addRow(arrayOf<Any?>(name, size))
        return c
    }
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, s: String?, a: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, s: String?, a: Array<out String>?) = 0

    companion object { const val AUTHORITY = "media.test" }
}
