package io.github.plasmabigscreensuite.couchloomcast.media

import android.app.Notification
import android.app.PendingIntent
import android.content.Intent
import android.os.Bundle
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.media3.common.DeviceInfo
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaNotification
import androidx.media3.session.MediaSession
import androidx.test.core.app.ApplicationProvider
import com.google.common.collect.ImmutableList
import io.github.plasmabigscreensuite.couchloomcast.MainActivity
import io.github.plasmabigscreensuite.couchloomcast.TestApp
import io.github.plasmabigscreensuite.couchloomcast.app.Connection
import io.github.plasmabigscreensuite.couchloomcast.core.NowPlaying
import io.github.plasmabigscreensuite.couchloomcast.core.Status
import io.github.plasmabigscreensuite.couchloomcast.core.Volume
import io.github.plasmabigscreensuite.couchloomcast.idle
import io.github.plasmabigscreensuite.couchloomcast.net.StreamMessage
import io.github.plasmabigscreensuite.couchloomcast.testing.deviceSnapshot
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import java.time.Duration

/** The fixture's playback without artwork, so nothing is fetched. */
private val playing: NowPlaying = deviceSnapshot().nowPlaying!!.let { it.copy(media = it.media!!.copy(artwork = null)) }

@UnstableApi
private fun controllerInfo() = MediaSession.ControllerInfo.createTestOnlyControllerInfo("test.controller", 1, 1000, 1, 1, false, Bundle.EMPTY, true)

/** The Media3 player that stands for the TV's playback: its state comes from the snapshot, its commands go to the TV. */
@UnstableApi
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class RemotePlayerTest {
    private val sent = mutableListOf<String>()
    private val p = RemotePlayer(Looper.getMainLooper()) { a, v -> sent += if (v == null) a else "$a $v" }

    @After fun release() = p.release()

    @Test fun withoutPlaybackItIsIdleAndEmpty() {
        assertEquals(Player.STATE_IDLE, p.playbackState)
        assertEquals(0, p.mediaItemCount)
        p.update(RemoteMeta(playing, "Living Room TV", null))
        p.update(null)
        assertEquals(Player.STATE_IDLE, p.playbackState)
    }

    @Test fun mirrorsTheTvsPlayback() {
        p.update(RemoteMeta(playing, "Living Room TV", byteArrayOf(1, 2, 3)))
        assertEquals(Player.STATE_READY, p.playbackState)
        assertTrue(p.playWhenReady)
        val md = p.mediaMetadata
        assertEquals("Alpine Light", md.title.toString())
        assertEquals("VacuumTube", md.artist.toString())
        assertEquals("Nature documentary · 2025", md.subtitle.toString())
        assertEquals("Living Room TV", md.station.toString())
        assertArrayEquals(byteArrayOf(1, 2, 3), md.artworkData)
        assertEquals(playing.itemId, p.currentMediaItem!!.mediaId)
        assertEquals(2_707_000L, p.duration)
        assertTrue(p.isCurrentMediaItemSeekable)
        assertFalse(p.isCurrentMediaItemDynamic)
        assertEquals(DeviceInfo.PLAYBACK_TYPE_REMOTE, p.deviceInfo.playbackType)
        assertEquals(100, p.deviceInfo.maxVolume)
        assertEquals(36, p.deviceVolume)
        assertFalse(p.isDeviceMuted)
        assertTrue(p.currentPosition > 734_000)
        val cmds = p.availableCommands
        assertTrue(cmds.contains(Player.COMMAND_PLAY_PAUSE))
        assertTrue(cmds.contains(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM))
        assertTrue(cmds.contains(Player.COMMAND_STOP))
        assertTrue(cmds.contains(Player.COMMAND_SET_DEVICE_VOLUME_WITH_FLAGS))
        assertFalse(cmds.contains(Player.COMMAND_SEEK_TO_NEXT))
    }

    @Test fun statusesMapToPlayerStates() {
        fun state(s: String) = p.also { it.update(RemoteMeta(playing.copy(status = s), "TV", null)) }.playbackState
        assertEquals(Player.STATE_BUFFERING, state(Status.OPENING))
        assertEquals(Player.STATE_BUFFERING, state(Status.AWAITING))
        assertEquals(Player.STATE_ENDED, state(Status.ENDED))
        assertEquals(Player.STATE_READY, state(Status.PAUSED))
        assertFalse(p.playWhenReady)
    }

    @Test fun liveAndStepVolumeMediaOfferLess() {
        val live = playing.copy(media = playing.media!!.copy(live = true), duration = null, position = null,
            volume = Volume(mode = "step", muted = true), capabilities = listOf("pause", "seek", "next", "previous"))
        p.update(RemoteMeta(live, "TV", null))
        assertFalse(p.isCurrentMediaItemSeekable)
        assertTrue(p.isCurrentMediaItemDynamic)
        assertEquals(0, p.deviceInfo.maxVolume)
        assertTrue(p.isDeviceMuted)
        assertEquals(0L, p.currentPosition)
        val cmds = p.availableCommands
        assertFalse(cmds.contains(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM))
        assertFalse(cmds.contains(Player.COMMAND_SET_DEVICE_VOLUME_WITH_FLAGS))
        assertTrue(cmds.contains(Player.COMMAND_ADJUST_DEVICE_VOLUME_WITH_FLAGS))
        assertTrue(cmds.contains(Player.COMMAND_SEEK_TO_NEXT))
        assertTrue(cmds.contains(Player.COMMAND_SEEK_TO_PREVIOUS))
    }

    @Test fun transportRequestsBecomeTvCommands() {
        p.update(RemoteMeta(playing.copy(capabilities = listOf("play", "pause", "seek", "stop", "next", "previous")), "TV", null))
        p.pause(); p.play()
        p.seekTo(61_500)
        p.seekToPrevious()
        p.seekToNext()
        p.stop()
        p.setDeviceVolume(50, 0)
        p.increaseDeviceVolume(0); p.decreaseDeviceVolume(0)
        p.setDeviceMuted(true, 0); p.setDeviceMuted(false, 0)
        assertEquals(listOf("pause", "play", "seek 61.5", "previous", "next", "stop", "volume_set 0.5", "volume_up", "volume_down", "mute", "unmute"), sent)
    }
}

/** Hides what plays from the lock screen unless the person allowed it. */
@UnstableApi
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class PrivacyNotificationProviderTest {
    private val context = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val player = RemotePlayer(Looper.getMainLooper()) { _, _ -> }.also { it.update(RemoteMeta(playing, "Living Room TV", null)) }
    private val session = MediaSession.Builder(context, player).setId("privacy-test").build()

    @After fun release() { session.release(); player.release() }

    private object Actions : MediaNotification.ActionFactory {
        override fun createMediaAction(s: MediaSession, icon: IconCompat, title: CharSequence, command: Int) = NotificationCompat.Action(icon, title, null)
        override fun createCustomAction(s: MediaSession, icon: IconCompat, title: CharSequence, action: String, extras: Bundle) = NotificationCompat.Action(icon, title, null)
        override fun createCustomActionFromCustomCommandButton(s: MediaSession, b: CommandButton) = NotificationCompat.Action(null as IconCompat?, b.displayName, null)
        override fun createMediaActionPendingIntent(s: MediaSession, command: Int): PendingIntent =
            PendingIntent.getBroadcast(ApplicationProvider.getApplicationContext(), command, Intent("cmd"), PendingIntent.FLAG_IMMUTABLE)
    }

    private fun notify(show: Boolean): Notification =
        PrivacyNotificationProvider(context) { show }.createNotification(session, ImmutableList.of(), Actions) { }.notification

    @Test fun lockScreenShowsOnlyAGenericLine() {
        val n = notify(false)
        assertEquals(Notification.VISIBILITY_PRIVATE, n.visibility)
        val pub = n.publicVersion!!
        assertEquals("Couchloom Cast", pub.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
        assertEquals("Playing on your TV", pub.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
        assertEquals(n.channelId, pub.channelId)
        assertEquals("Alpine Light", n.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
    }

    @Test fun detailsStayWhenAllowed() {
        val n = notify(true)
        assertNull(n.publicVersion)
        assertTrue(n.visibility != Notification.VISIBILITY_PRIVATE)
    }

    @Test fun channelAndCustomCommandsComeFromTheDefaultProvider() {
        val p = PrivacyNotificationProvider(context) { false }
        assertNotNull(p.notificationChannelInfo)
        assertFalse(p.handleCustomCommand(session, "unknown", Bundle.EMPTY))
    }
}

/** The media-controls service follows the controller: up while the TV plays shareable media, gone otherwise. */
@UnstableApi
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = TestApp::class)
class RemoteSessionServiceTest {
    private val app: TestApp get() = ApplicationProvider.getApplicationContext()
    private var service: ServiceController<RemoteSessionService>? = null

    @After fun destroy() { service?.let { if (!shadowOf(it.get()).isStoppedBySelf) it.destroy() }; idle() }

    private fun start(np: NowPlaying? = playing): RemoteSessionService {
        app.api.snapshot = app.api.snapshot.copy(nowPlaying = np)
        app.pair()
        assertEquals(Connection.Online, app.controller.ui.value.connection)
        return Robolectric.buildService(RemoteSessionService::class.java).create().also { service = it }.get().also { idle() }
    }

    private fun push(np: NowPlaying?) { app.api.emit(StreamMessage.SnapshotMsg(app.api.snapshot.copy(nowPlaying = np, revision = app.api.snapshot.revision + 1))); idle() }

    @Test fun publishesThePlaybackAndSendsControlsToTheTv() {
        val s = start()
        val session = s.onGetSession(controllerInfo())!!
        val player = session.player
        assertEquals("Alpine Light", player.mediaMetadata.title.toString())
        assertEquals("Living Room TV", player.mediaMetadata.station.toString())
        assertEquals(MainActivity.ACTION_OPEN_REMOTE, shadowOf(session.sessionActivity).savedIntent.action)
        player.pause(); idle()
        assertTrue(app.api.called("control pause"))
        assertFalse(shadowOf(s).isStoppedBySelf)

        push(playing.copy(media = playing.media!!.copy(title = "Next up")))
        assertEquals("Next up", player.mediaMetadata.title.toString())
    }

    @Test fun stopsWhenPlaybackEnds() {
        val s = start()
        push(playing.copy(status = Status.ENDED))
        assertTrue(shadowOf(s).isStoppedBySelf)
        assertNull(s.onGetSession(controllerInfo()))
    }

    @Test fun neverStartsForPrivateOrMissingPlayback() {
        assertTrue(shadowOf(start(np = null)).isStoppedBySelf)
    }

    @Test fun stopsWhenMediaControlsAreTurnedOff() {
        val s = start()
        app.controller.setSetting("media_controls", false); idle()
        assertTrue(shadowOf(s).isStoppedBySelf)
    }

    @Test fun stopsWhenThePrivateSessionStarts() {
        val s = start()
        app.controller.setSetting("private_session", true); idle()
        assertTrue(shadowOf(s).isStoppedBySelf)
    }

    @Test fun swipingTheAppAwayRemovesTheControls() {
        val s = start()
        s.onTaskRemoved(Intent()); idle()
        assertTrue(shadowOf(s).isStoppedBySelf)
        assertNull(s.onGetSession(controllerInfo()))
    }

    @Test fun holdsTheConnectionUntilDestroyed() {
        start()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(20))
        assertEquals(Connection.Online, app.controller.ui.value.connection)
        service!!.destroy(); service = null
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(20))
        assertEquals(Connection.None, app.controller.ui.value.connection)
    }

    @Test fun startAsksForTheService() {
        RemoteSessionService.start(app)
        assertEquals(RemoteSessionService::class.java.name, shadowOf(app).nextStartedService.component!!.className)
    }
}

