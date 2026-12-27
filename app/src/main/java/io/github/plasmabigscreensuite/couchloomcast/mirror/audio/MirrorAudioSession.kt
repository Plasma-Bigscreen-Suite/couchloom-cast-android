package io.github.plasmabigscreensuite.couchloomcast.mirror.audio

import android.media.projection.MediaProjection
import io.github.plasmabigscreensuite.couchloomcast.app.AppController
import io.github.plasmabigscreensuite.couchloomcast.core.EncoderAbility
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch

/**
 * The audio half of one mirror session: decides with the TV whether the session carries audio, says
 * why not in the app, follows the "Share device audio" switch while it runs and ends the capture
 * with the session. [sender] does the capturing; the transport gets this class in its place, so
 * nothing starts unless both sides agreed. Used on the main thread.
 */
class MirrorAudioSession(
    private val controller: AppController,
    private val sender: MirrorAudioSender,
    private val scope: CoroutineScope,
) : MirrorAudioSender by sender {
    private var included = false
    private var follow: Job? = null

    /** Asks the TV for a mirror, with audio when it is wanted and possible. Null: the TV refused to mirror; [refused] gets its reason and [note] what went wrong, for the log. */
    suspend fun create(ability: EncoderAbility, note: (String) -> Unit = {}, refused: (String) -> Unit = {}): AppController.MirrorSession? {
        val wanted = controller.ui.value.settings.mirrorAudio
        val available = availability()
        val created = controller.mirrorCreate(ability, audio = wanted && available == AudioAvailability.Available, note, refused, sender::soundAhead) ?: return null
        included = created.plan.audio
        val without = MirrorAudio.withoutAudio(wanted, available, controller.ui.value.tvPlaysAudio) ?: MirrorAudio.TV_CANNOT
        controller.mirrorAudio(included, without.takeIf { !included })
        return created
    }

    override fun start(projection: MediaProjection): Boolean {
        if (!included) return false
        if (!sender.start(projection)) { drop(MirrorAudio.REFUSED); return false }
        follow = controller.ui.map { it.settings.mirrorAudio }.distinctUntilChanged().onEach(sender::setEnabled).launchIn(scope)
        return true
    }

    /** The phone's offer as the TV gets it. Without audio in it, it goes out as it is. */
    fun offer(sdp: String): String = if (included) MirrorAudioSdp.offer(sdp) else sdp

    /** The TV's answer as the phone applies it. A TV that leaves the audio out gets none, and the capture ends. */
    fun answer(sdp: String): String {
        if (included && !MirrorAudioSdp.accepted(sdp)) drop(MirrorAudio.TV_CANNOT)
        return if (included) MirrorAudioSdp.answer(sdp) else sdp
    }

    /** The capture broke (any thread): the picture goes on without it. */
    fun failed() { scope.launch { if (included) drop(MirrorAudio.STOPPED) } }

    override fun stop() {
        end()
        controller.mirrorAudio(null)
    }

    private fun drop(reason: String) {
        end()
        controller.mirrorAudio(false, reason)
    }

    private fun end() {
        included = false
        follow?.cancel(); follow = null
        sender.stop()
    }
}
