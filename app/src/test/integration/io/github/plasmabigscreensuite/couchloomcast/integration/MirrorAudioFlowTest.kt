package io.github.plasmabigscreensuite.couchloomcast.integration

import io.github.plasmabigscreensuite.couchloomcast.app.AppController
import io.github.plasmabigscreensuite.couchloomcast.app.Connection
import io.github.plasmabigscreensuite.couchloomcast.app.MirrorAudioUi
import io.github.plasmabigscreensuite.couchloomcast.core.EncoderAbility
import io.github.plasmabigscreensuite.couchloomcast.core.SharedItem
import io.github.plasmabigscreensuite.couchloomcast.mirror.audio.AudioAvailability
import io.github.plasmabigscreensuite.couchloomcast.mirror.audio.MirrorAudio
import io.github.plasmabigscreensuite.couchloomcast.mirror.audio.MirrorAudioSession
import io.github.plasmabigscreensuite.couchloomcast.net.ApiException
import io.github.plasmabigscreensuite.couchloomcast.net.CastApi
import io.github.plasmabigscreensuite.couchloomcast.net.Endpoint
import io.github.plasmabigscreensuite.couchloomcast.net.MirrorOptions
import io.github.plasmabigscreensuite.couchloomcast.store.Settings
import io.github.plasmabigscreensuite.couchloomcast.store.TvStore
import io.github.plasmabigscreensuite.couchloomcast.testing.FakeAudioSender
import io.github.plasmabigscreensuite.couchloomcast.testing.MemoryPrefs
import io.github.plasmabigscreensuite.couchloomcast.testing.PlainSealer
import io.github.plasmabigscreensuite.couchloomcast.transfer.SourceMeta
import io.github.plasmabigscreensuite.couchloomcast.transfer.SourceReader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayInputStream
import java.util.concurrent.Executors

/** Phone and TV agree on mirrored audio over the real network stack: `/api/v1/info`, then `POST /api/v1/mirror`. */
class MirrorAudioFlowTest {
    private val tv = FakeReceiver()
    private val main = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + main)
    private val store = TvStore(MemoryPrefs(), PlainSealer())
    private val reader = object : SourceReader {
        override fun describe(item: SharedItem) = SourceMeta("clip.mp4", 0, "video/mp4")
        override fun open(item: SharedItem) = ByteArrayInputStream(ByteArray(0))
    }
    private val c = AppController(scope, store, Settings(MemoryPrefs()), reader, { "Alex’s Pixel" }) { e, seen -> CastApi(e, seen) }
    private val sender = FakeAudioSender()

    @After fun end() { scope.cancel(); main.close(); tv.close() }

    /** Connects to the TV with the audio switch as [wanted]. */
    private suspend fun connect(wanted: Boolean) {
        tv.trust("tok-1")
        store.add(tv.tvId, "Living Room TV", tv.host, tv.port, tv.pin, "d-1", "tok-1")
        withTimeout(15_000) { c.ui.first { it.tvs.isNotEmpty() } }
        c.selectTv(tv.tvId)
        withTimeout(15_000) { c.ui.first { it.connection == Connection.Online } }
        c.setSetting("mirror_audio", wanted)
        withTimeout(15_000) { c.ui.first { it.settings.mirrorAudio == wanted } }
    }

    /** Starts a session against the TV and returns what the phone then says about its audio. */
    private fun mirror(wanted: Boolean = true): MirrorAudioUi = runBlocking(main) {
        connect(wanted)
        assertEquals("m-1", MirrorAudioSession(c, sender, scope).create(softwareOnly)!!.id)
        c.ui.value.mirrorAudio
    }

    private val softwareOnly = object : EncoderAbility {
        override fun hardware(codec: String) = false
        override fun keepsUp(codec: String, width: Int, height: Int, fps: Int) = false
    }

    private fun plays(audio: Boolean) { tv.mirrorCapabilities = buildJsonObject { put("audio", audio) } }

    private val asked get() = tv.mirrorRequests.last()["audio"]!!.jsonPrimitive.content

    @Test fun aTvThatPlaysAudioIsAskedForIt() {
        plays(true)
        assertEquals(MirrorAudioUi(tv.tvId, tvPlays = true, included = true), mirror())
        assertEquals("true", asked)
    }

    @Test fun aTvThatHoldsPicturesForTheirSoundIsToldHowFarItRunsAhead() {
        tv.mirrorCapabilities = buildJsonObject { put("audio", true); put("sound_ahead", true) }
        sender.ahead = 0.054
        assertEquals(true, mirror().included)
        assertEquals("0.054", tv.mirrorRequests.single()["sound_ahead"]!!.jsonPrimitive.content)
    }

    /** Released receivers refuse the whole request for a key they don't know. */
    @Test fun aTvThatDoesNotTakeItStillMirrorsWithSound() {
        plays(true)
        sender.ahead = 0.054
        assertEquals(true, mirror().included)
        assertEquals(setOf("command_id", "profile", "audio"), tv.mirrorRequests.single().keys)
        val telling = runCatching { runBlocking { CastApi(Endpoint(tv.host, tv.port, tv.pin, "tok-1")).mirrorStart("c-9", MirrorOptions("auto", audio = true, soundAhead = 0.054)) } }
        assertEquals("invalid_request", (telling.exceptionOrNull() as ApiException).code)
    }

    @Test fun anOlderReceiverGetsVideoOnly() {
        assertEquals(MirrorAudioUi(tv.tvId, tvPlays = false, included = false, note = MirrorAudio.TV_CANNOT), mirror())
        assertEquals("nothing an older receiver would refuse", setOf("command_id"), tv.mirrorRequests.single().keys)
        // It is strict: asked for audio, it would not mirror at all.
        val asking = runCatching { runBlocking { CastApi(Endpoint(tv.host, tv.port, tv.pin, "tok-1")).mirrorStart("c-9", MirrorOptions("auto", audio = true)) } }
        assertEquals("invalid_request", (asking.exceptionOrNull() as ApiException).code)
    }

    /** What the phone says when the TV refuses with [code]; null when it has no reason to give. */
    private fun refusal(http: Int, code: String): String? = runBlocking(main) {
        plays(true)
        tv.mirrorRefusal = Triple(http, code, "In the TV’s words")
        connect(wanted = true)
        var reason: String? = null
        assertNull(MirrorAudioSession(c, sender, scope).create(softwareOnly) { reason = it })
        assertEquals("true", asked)
        reason
    }

    @Test fun aDeclinedRequestIsToldApart() = assertEquals("The TV declined the request. Nothing was captured.", refusal(403, "forbidden"))

    @Test fun anUnansweredRequestIsToldApart() = assertEquals("Nobody answered on the TV in time. Try again.", refusal(410, "expired"))

    @Test fun aTvThatCannotMirrorGivesNoSuchReason() = assertNull(refusal(503, "unavailable"))

    @Test fun aTvWithoutAudioOutputGetsVideoOnly() {
        plays(false)
        assertEquals(MirrorAudio.TV_CANNOT, mirror().note)
        assertEquals("false", asked)
    }

    @Test fun withTheSwitchOffNoAudioIsAskedFor() {
        plays(true)
        assertEquals(MirrorAudio.OFF_AT_START, mirror(wanted = false).note)
        assertEquals("false", asked)
    }

    @Test fun aRefusedPermissionMirrorsThePictureOnly() {
        plays(true)
        sender.available = AudioAvailability.Unavailable(MirrorAudio.NOT_ALLOWED)
        assertEquals(MirrorAudio.NOT_ALLOWED, mirror().note)
        assertEquals("false", asked)
    }
}
