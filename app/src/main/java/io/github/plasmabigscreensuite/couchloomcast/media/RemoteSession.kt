package io.github.plasmabigscreensuite.couchloomcast.media

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Looper
import androidx.media3.common.DeviceInfo
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaNotification
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import io.github.plasmabigscreensuite.couchloomcast.CouchloomApplication
import io.github.plasmabigscreensuite.couchloomcast.MainActivity
import io.github.plasmabigscreensuite.couchloomcast.core.NowPlaying
import io.github.plasmabigscreensuite.couchloomcast.core.Positions
import io.github.plasmabigscreensuite.couchloomcast.core.Status
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import java.time.Instant

/** What the phone may publish about the TV's playback, after privacy rules. */
data class RemoteMeta(
    val np: NowPlaying,
    val tvName: String,
    val artwork: ByteArray?,
)

/** Decides whether a remote session may exist at all (pure, unit-tested). */
object RemoteSessionPolicy {
    fun allowed(np: NowPlaying?, mediaControlsOn: Boolean, privateSession: Boolean, online: Boolean): Boolean {
        if (np == null || !mediaControlsOn || !online) return false
        if (np.private || np.media == null || privateSession) return false
        if (np.status in Status.terminal) return false
        if (np.media.type == "mirror") return false
        return np.capabilities.isNotEmpty()
    }

    // Player.Commands.Builder is still marked unstable in Media3; the commands it builds are stable.
    @androidx.annotation.OptIn(UnstableApi::class)
    fun commands(np: NowPlaying): Player.Commands {
        val b = Player.Commands.Builder()
            .addAll(Player.COMMAND_GET_CURRENT_MEDIA_ITEM, Player.COMMAND_GET_METADATA, Player.COMMAND_GET_TIMELINE)
        val caps = np.capabilities
        if ("play" in caps || "pause" in caps) b.add(Player.COMMAND_PLAY_PAUSE)
        if ("seek" in caps && np.media?.live != true && np.duration != null) {
            b.addAll(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM, Player.COMMAND_SEEK_BACK, Player.COMMAND_SEEK_FORWARD)
        }
        if ("stop" in caps) b.add(Player.COMMAND_STOP)
        if ("next" in caps) b.add(Player.COMMAND_SEEK_TO_NEXT)
        if ("previous" in caps) b.add(Player.COMMAND_SEEK_TO_PREVIOUS)
        when (np.volume?.mode) {
            "absolute" -> b.addAll(Player.COMMAND_GET_DEVICE_VOLUME, Player.COMMAND_SET_DEVICE_VOLUME_WITH_FLAGS, Player.COMMAND_ADJUST_DEVICE_VOLUME_WITH_FLAGS)
            "step" -> b.addAll(Player.COMMAND_ADJUST_DEVICE_VOLUME_WITH_FLAGS)
        }
        return b.build()
    }
}

/**
 * A Media3 player that *represents* the TV's playback. It never decodes media; every transport
 * request becomes a `/api/v1/control` command and the state comes back from the TV's events.
 */
@UnstableApi
class RemotePlayer(looper: Looper, private val send: (String, Double?) -> Unit) : SimpleBasePlayer(looper) {
    private var meta: RemoteMeta? = null

    fun update(m: RemoteMeta?) { meta = m; invalidateState() }

    override fun getState(): State {
        val m = meta ?: return State.Builder().setPlaybackState(Player.STATE_IDLE).build()
        val np = m.np
        val media = np.media!!
        val md = MediaMetadata.Builder()
            .setTitle(media.title)
            .setArtist(np.player?.name)
            .setSubtitle(media.subtitle)
            .setStation(m.tvName)
            .setDisplayTitle(media.title)
            .apply { m.artwork?.let { setArtworkData(it, MediaMetadata.PICTURE_TYPE_FRONT_COVER) } }
            .build()
        val durMs = np.duration?.let { (it * 1000).toLong() }
        val item = MediaItemData.Builder(np.itemId)
            .setMediaItem(MediaItem.Builder().setMediaId(np.itemId).setMediaMetadata(md).build())
            .setMediaMetadata(md)
            .setDurationUs(durMs?.times(1000) ?: androidx.media3.common.C.TIME_UNSET)
            .setIsSeekable("seek" in np.capabilities && !media.live)
            .setIsDynamic(media.live)
            .build()
        val vol = np.volume
        val device = DeviceInfo.Builder(DeviceInfo.PLAYBACK_TYPE_REMOTE).setMinVolume(0)
            .setMaxVolume(if (vol?.mode == "absolute") 100 else 0).build()
        val state = when (np.status) {
            Status.OPENING, Status.AWAITING -> Player.STATE_BUFFERING
            Status.ENDED -> Player.STATE_ENDED
            else -> Player.STATE_READY
        }
        return State.Builder()
            .setAvailableCommands(RemoteSessionPolicy.commands(np))
            .setPlaylist(ImmutableList.of(item))
            .setCurrentMediaItemIndex(0)
            .setPlaybackState(state)
            .setPlayWhenReady(np.status == Status.PLAYING, Player.PLAY_WHEN_READY_CHANGE_REASON_REMOTE)
            .setContentPositionMs { ((Positions.current(np, Instant.now()) ?: 0.0) * 1000).toLong() }
            .setDeviceInfo(device)
            .apply { if (vol?.mode == "absolute") setDeviceVolume(((vol.level ?: 0.0) * 100).toInt()) }
            .setIsDeviceMuted(vol?.muted == true)
            .build()
    }

    override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
        send(if (playWhenReady) "play" else "pause", null); return Futures.immediateVoidFuture()
    }

    override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> {
        when (seekCommand) {
            Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM -> send("next", null)
            Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM -> send("previous", null)
            else -> send("seek", positionMs / 1000.0)
        }
        return Futures.immediateVoidFuture()
    }

    override fun handleStop(): ListenableFuture<*> { send("stop", null); return Futures.immediateVoidFuture() }
    override fun handleSetDeviceVolume(deviceVolume: Int, flags: Int): ListenableFuture<*> {
        send("volume_set", deviceVolume / 100.0); return Futures.immediateVoidFuture()
    }
    override fun handleIncreaseDeviceVolume(flags: Int): ListenableFuture<*> { send("volume_up", null); return Futures.immediateVoidFuture() }
    override fun handleDecreaseDeviceVolume(flags: Int): ListenableFuture<*> { send("volume_down", null); return Futures.immediateVoidFuture() }
    override fun handleSetDeviceMuted(muted: Boolean, flags: Int): ListenableFuture<*> {
        send(if (muted) "mute" else "unmute", null); return Futures.immediateVoidFuture()
    }
}

/**
 * Publishes the TV's playback to Android's media controls (notification, lock screen, headset
 * buttons through the session). Started only by the visible app; stops itself as soon as the
 * session ends, becomes private, the TV disconnects or the person turns media controls off.
 */
@UnstableApi
class RemoteSessionService : MediaSessionService() {
    private var session: MediaSession? = null
    private var player: RemotePlayer? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var holding = false

    override fun onCreate() {
        super.onCreate()
        val app = application as CouchloomApplication
        val controller = app.controller
        val p = RemotePlayer(mainLooper) { action, value -> controller.control(action, value) }
        player = p
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java).setAction(MainActivity.ACTION_OPEN_REMOTE),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        session = MediaSession.Builder(this, p).setSessionActivity(open).setId("couchloom-remote").build()
        setMediaNotificationProvider(PrivacyNotificationProvider(this) { controller.ui.value.settings.lockScreenDetails })
        controller.acquire(); holding = true
        controller.ui.map { u ->
            val np = u.snapshot?.nowPlaying
            val ok = RemoteSessionPolicy.allowed(np, u.settings.mediaControls, u.settings.privateSession || (u.snapshot?.you?.privateSession == true),
                u.connection == io.github.plasmabigscreensuite.couchloomcast.app.Connection.Online)
            if (ok) Triple(np, u.activeTv?.name ?: "", np?.media?.artwork) else null
        }.distinctUntilChanged().onEach { t ->
            if (t == null) { teardown(); return@onEach }
            val art = t.third?.let { runCatching { app.artworkBytes(it) }.getOrNull() }
            p.update(RemoteMeta(t.first!!, t.second, art))
        }.launchIn(scope)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    private fun teardown() {
        player?.update(null)
        session?.release(); session = null
        player?.release(); player = null
        if (holding) { (application as CouchloomApplication).controller.release(); holding = false }
        stopSelf()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // The TV keeps playing; the phone's controls go away with the app.
        teardown()
    }

    override fun onDestroy() {
        scope.cancel()
        session?.release(); player?.release()
        if (holding) (application as CouchloomApplication).controller.release()
        super.onDestroy()
    }

    companion object {
        fun start(context: Context) {
            runCatching { context.startService(Intent(context, RemoteSessionService::class.java)) }
        }
    }
}

/** Hides title and artwork from the lock screen unless the person chose to show details there. */
@UnstableApi
class PrivacyNotificationProvider(context: Context, private val showOnLockScreen: () -> Boolean) : MediaNotification.Provider {
    private val base = DefaultMediaNotificationProvider.Builder(context).build()
    private val appContext = context.applicationContext

    override fun createNotification(
        mediaSession: MediaSession,
        mediaButtonPreferences: ImmutableList<CommandButton>,
        actionFactory: MediaNotification.ActionFactory,
        onNotificationChangedCallback: MediaNotification.Provider.Callback,
    ): MediaNotification {
        val n = base.createNotification(mediaSession, mediaButtonPreferences, actionFactory, onNotificationChangedCallback)
        val notification = n.notification
        if (!showOnLockScreen()) {
            notification.visibility = Notification.VISIBILITY_PRIVATE
            notification.publicVersion = Notification.Builder(appContext, notification.channelId)
                .setSmallIcon(notification.smallIcon)
                .setContentTitle("Couchloom Cast")
                .setContentText("Playing on your TV")
                .build()
        }
        return MediaNotification(n.notificationId, notification)
    }

    override fun handleCustomCommand(session: MediaSession, action: String, extras: android.os.Bundle): Boolean =
        base.handleCustomCommand(session, action, extras)

    override fun getNotificationChannelInfo(): MediaNotification.Provider.NotificationChannelInfo = base.notificationChannelInfo
}
