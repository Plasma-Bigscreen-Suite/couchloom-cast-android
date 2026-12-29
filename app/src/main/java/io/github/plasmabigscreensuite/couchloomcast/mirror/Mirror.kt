package io.github.plasmabigscreensuite.couchloomcast.mirror

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.util.DisplayMetrics
import android.util.Log
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.IntentCompat
import io.github.plasmabigscreensuite.couchloomcast.CouchloomApplication
import io.github.plasmabigscreensuite.couchloomcast.MainActivity
import io.github.plasmabigscreensuite.couchloomcast.R
import io.github.plasmabigscreensuite.couchloomcast.app.MirrorUi
import io.github.plasmabigscreensuite.couchloomcast.core.MirrorDetails
import io.github.plasmabigscreensuite.couchloomcast.core.MirrorLink
import io.github.plasmabigscreensuite.couchloomcast.core.MirrorPlan
import io.github.plasmabigscreensuite.couchloomcast.core.MirrorRateControl
import io.github.plasmabigscreensuite.couchloomcast.core.MirrorSample
import io.github.plasmabigscreensuite.couchloomcast.core.MirrorSizing
import io.github.plasmabigscreensuite.couchloomcast.core.MirrorStat
import io.github.plasmabigscreensuite.couchloomcast.mirror.audio.MirrorAudioSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.jsonPrimitive

/**
 * The native side of a mirror session, behind an interface so the service and its lifecycle do
 * not depend on one library. It turns the steps of [MirrorLink] into peer-connection calls and
 * reports what libwebrtc and the capture do through [Listener].
 */
interface MirrorTransport {
    /** Called on any thread; the service handles the calls on the main thread, in order. */
    interface Listener {
        /** The local offer is set and may go to the TV. */
        fun offer(sdp: String)
        fun candidate(candidate: String, sdpMid: String?, sdpMLineIndex: Int)
        fun gatheringComplete()
        /** libwebrtc's ICE connection state and peer connection state, by enum name. */
        fun iceState(state: String)
        fun connectionState(state: String)
        /** Android 14+: the size of what is captured, when capture starts and whenever it changes. */
        fun contentSize(width: Int, height: Int)
        /** The transport cannot go on; [reason] is written for people. */
        fun failed(reason: String)
        /** The person or the system revoked the capture (status bar chip, lock screen, another app). */
        fun revoked()
    }

    fun start(projectionResult: Intent, width: Int, height: Int, plan: MirrorPlan, listener: Listener)
    fun applyAnswer(sdp: String)
    fun addCandidate(candidate: String, sdpMid: String?, sdpMLineIndex: Int)
    /** Rotation or a resized shared app: the one capture changes size, keeping its consent. */
    fun resize(width: Int, height: Int)
    /** The bitrate stays at least this high, whatever the TV's estimate says ([MirrorRateControl]). */
    fun setFloor(kbps: Int)
    /**
     * True: nobody sees or hears the mirror for now, so capture and sending stop. The connection, the
     * screen's consent and the capture's size stay, and false goes on with the present screen.
     */
    fun rest(on: Boolean)
    /** The video's statistics, once, on any thread; never called when there are none. */
    fun stats(result: (List<MirrorStat>) -> Unit)
    fun stop()
}

/**
 * Foreground service of type mediaProjection. Started only with a fresh consent result from the
 * system prompt; it never starts capture on its own and never restarts after a failed link.
 * Signalling and its failures are decided by [MirrorLink]; the capture follows the screen's
 * orientation (Android 14+: the captured content's size, older: the display's).
 */
class MirrorService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var transport: MirrorTransport? = null
    private var audio: MirrorAudioSession? = null
    private var link: MirrorLink? = null
    private var mirrorId: String? = null
    private var signalJob: Job? = null
    private var goneJob: Job? = null
    private var lostJob: Job? = null
    private var waitJob: Job? = null
    /** The TV shows something else: the session is kept, and nothing is captured. */
    private var waiting = false
    private var plan: MirrorPlan? = null
    private var rate: MirrorRateControl? = null
    /** The size of what is shared, before it is made to fit [plan]. */
    private var content: Pair<Int, Int>? = null
    private var size: Pair<Int, Int>? = null
    private var turning: Job? = null
    private var watching: Job? = null
    private var connection: String? = null
    private var sample: MirrorSample? = null
    private val wifiLock by lazy { MirrorWifiLock(this) }
    /** This instance was started with a consent, so there is something to end. */
    private var began = false
    private var stopped = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) { finish(null); return START_NOT_STICKY }
        val result = intent?.let { IntentCompat.getParcelableExtra(it, EXTRA_RESULT, Intent::class.java) }
        // Also how Android brings the service back after a crash. A consent is good for one capture,
        // so there is nothing to go on with.
        if (result == null) { stopSelf(); return START_NOT_STICKY }
        began = true
        // Must be in the foreground with type mediaProjection before the projection is created.
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification("Connecting to your TV…"),
            if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION else 0)
        val app = application as CouchloomApplication
        val controller = app.controller
        controller.acquire(this)
        controller.mirrorPhase(MirrorUi.Phase.CONNECTING)
        scope.launch {
            val sound = MirrorAudioSession(controller, app.newMirrorAudio(this@MirrorService) { audio?.failed() }, scope).also { audio = it }
            var refusal = "The TV couldn’t start mirroring. Nothing was captured."
            val session = sound.create(app.encoders, note = { Log.w(TAG, it) }) { refusal = it }
            // Stopped while the TV was answering: it must not wait for a phone that is gone.
            if (stopped) {
                sound.stop()
                session?.let { controller.mirrorStopRemote(it.id) }
                controller.mirrorPhase(MirrorUi.Phase.STOPPED)
                return@launch
            }
            if (session == null) { finish(refusal); return@launch }
            val id = session.id
            mirrorId = id
            val p = session.plan.also { plan = it }
            rate = MirrorRateControl(p.floorKbps, p.longEdge)
            Log.i(TAG, "$id: $p")
            val l = MirrorLink(send = { payload -> controller.sendMirrorSignal(id, payload) }, now = SystemClock::elapsedRealtime) { Log.i(TAG, "$id: $it") }
            link = l
            content = displaySize()
            val first = fitted(p).also { size = it }
            val t = app.newMirrorTransport(this@MirrorService, sound).also { transport = it }
            signalJob = controller.mirrorSignals.filter { it["mirror_id"]?.jsonPrimitive?.content == id }
                .onEach { signal -> l.remote(signal).forEach(::apply) }.launchIn(scope)
            // The TV ended it, or gave the phone up: nothing is left there to stop, and nobody waits for the video link to fail.
            goneJob = controller.mirrorGone(id).onEach { how -> mirrorId = null; apply(l.gone(how)) }.launchIn(scope)
            t.start(result, first.first, first.second, p, listener(l, sound))
            // A link that never connects is a failure, not something to keep trying in the background.
            // The TV gives up after 20 s and says why; this wait is a little longer so its reason wins.
            delay(CONNECT_WAIT_MS)
            if (l.stage < MirrorLink.Stage.CONNECTED) apply(l.timeout())
        }
        return START_NOT_STICKY
    }

    private fun listener(l: MirrorLink, sound: MirrorAudioSession) = object : MirrorTransport.Listener {
        private fun later(block: () -> Unit) { scope.launch { block() } }
        override fun offer(sdp: String) = later { apply(l.offer(sound.offer(sdp))) }
        override fun candidate(candidate: String, sdpMid: String?, sdpMLineIndex: Int) = later { apply(l.localCandidate(candidate, sdpMid, sdpMLineIndex)) }
        override fun gatheringComplete() = later { apply(l.gatheringComplete()) }
        override fun iceState(state: String) = later { apply(l.ice(state)) }
        override fun connectionState(state: String) = later { connection = state; apply(l.connection(state)) }
        override fun contentSize(width: Int, height: Int) = later { content = width to height; turn() }
        override fun failed(reason: String) = later { apply(l.failed(reason)) }
        override fun revoked() = later { finish(null) }
    }

    private fun apply(step: MirrorLink.Step?) {
        val t = transport ?: return
        when (step) {
            is MirrorLink.Step.ApplyAnswer -> t.applyAnswer(audio!!.answer(step.sdp))
            is MirrorLink.Step.AddCandidate -> t.addCandidate(step.candidate, step.sdpMid, step.sdpMLineIndex)
            MirrorLink.Step.Connected -> {
                (application as CouchloomApplication).controller.mirrorPhase(MirrorUi.Phase.LIVE, mirrorId = mirrorId, quality = plan?.summary)
                wifiLock.acquire()
                watch()
                notify(LIVE_TEXT)
                mirrorId?.let { waitJob = (application as CouchloomApplication).controller.mirrorWaits(it).onEach(::rest).launchIn(scope) }
            }
            is MirrorLink.Step.Wait -> {
                // Nothing streams, so nothing needs the lock while the phone waits for the TV's reason.
                wifiLock.release()
                lostJob?.cancel()
                lostJob = scope.launch { delay(step.ms); apply(link?.lost()) }
            }
            MirrorLink.Step.Resumed -> { lostJob?.cancel(); if (!waiting) wifiLock.acquire() }
            is MirrorLink.Step.End -> finish(step.message)
            null -> {}
        }
    }

    /**
     * The TV shows something else ([on]), or the mirror again. Meanwhile the phone does nothing but
     * keep the connection and the consent, for as long as the TV keeps the mirror.
     */
    private fun rest(on: Boolean) {
        if (on == waiting) return
        waiting = on
        Log.i(TAG, if (on) "the TV shows something else: waiting" else "the TV shows the mirror again")
        if (on) wifiLock.release() else wifiLock.acquire()
        sample = null
        transport?.rest(on)
        (application as CouchloomApplication).controller.mirrorWaiting(on)
        if (on) notify("The TV is showing something else", "Mirroring is waiting") else notify(LIVE_TEXT)
    }

    private fun notify(text: String, title: String = LIVE_TITLE) =
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(text, title))

    /**
     * The shared content changed size. The capture follows at once; more changes right after it
     * (a phone turned back and forth, a split being dragged) wait and only the last one counts,
     * since each new size costs a keyframe.
     */
    private fun turn() {
        if (turning?.isActive == true) return
        follow()
        turning = scope.launch { delay(TURN_WAIT_MS); follow() }
    }

    /** The capture takes the size that fits the content now, when that differs. */
    private fun follow() {
        val t = transport ?: return
        val next = fitted(plan ?: return)
        if (next == size) return
        size = next
        Log.i(TAG, "capture size ${next.first}x${next.second}")
        t.resize(next.first, next.second)
    }

    private fun fitted(p: MirrorPlan): Pair<Int, Int> {
        val (w, h) = content ?: (0 to 0)
        return MirrorSizing.scale(w, h, p.longEdge, p.shortEdge, rate?.setting?.reduce ?: 1.0)
    }

    /**
     * Once a second while live: the link's own numbers move the bitrate floor and the picture size,
     * and fill the connection details while someone looks at them (only then is the TV asked too).
     */
    private fun watch() {
        val controller = (application as CouchloomApplication).controller
        watching = scope.launch {
            while (isActive) {
                delay(WATCH_MS)
                if (waiting) continue
                transport?.stats { stats -> scope.launch { measured(MirrorSample.of(stats, SystemClock.elapsedRealtime() / 1000.0)) } }
                if (controller.ui.value.mirror.detailsOpen) controller.mirrorTvStats()
            }
        }
    }

    private fun measured(now: MirrorSample) {
        val t = transport?.takeIf { !waiting } ?: return
        rate?.update(now, now.at)?.let { next ->
            Log.i(TAG, "bitrate floor ${next.floorKbps} kbit/s, size 1/${next.reduce}")
            t.setFloor(next.floorKbps)
            follow()
        }
        if (Log.isLoggable(TAG, Log.DEBUG)) Log.d(TAG, MirrorDetails.line(now, sample, wifiLock.state))
        val controller = (application as CouchloomApplication).controller
        if (controller.ui.value.mirror.detailsOpen) controller.mirrorMeasured(connection, now, sample)
        sample = now
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // Android 14+ reports the captured content's own size (contentSize), which is also right
        // when one app is shared; the display's size is only used before that.
        if (Build.VERSION.SDK_INT >= 34) return
        content = displaySize()
        turn()
    }

    /** The default display's size in its current orientation. */
    private fun displaySize(): Pair<Int, Int> {
        val wm = getSystemService(WindowManager::class.java)
        return if (Build.VERSION.SDK_INT >= 30) {
            val b = wm.currentWindowMetrics.bounds; b.width() to b.height()
        } else {
            val dm = DisplayMetrics(); @Suppress("DEPRECATION") wm.defaultDisplay.getRealMetrics(dm); dm.widthPixels to dm.heightPixels
        }
    }

    private fun finish(failure: String?) {
        if (stopped) return
        stopped = true
        wifiLock.release()
        val controller = (application as CouchloomApplication).controller
        signalJob?.cancel()
        goneJob?.cancel()
        lostJob?.cancel()
        waitJob?.cancel()
        watching?.cancel()
        turning?.cancel()
        Log.i(TAG, if (failure != null) "mirror ended: $failure" else "mirror stopped")
        // Also when no transport ever started: the capture ends and the switch shows no session.
        audio?.stop()
        transport?.stop(); transport = null
        mirrorId?.let { controller.mirrorStopRemote(it) }
        controller.mirrorPhase(if (failure != null) MirrorUi.Phase.FAILED else MirrorUi.Phase.STOPPED, failure)
        controller.release(this)
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        if (began) finish(null)
        // A start that came after the end took a hold again.
        (application as CouchloomApplication).controller.release(this)
        scope.cancel()
        super.onDestroy()
    }

    private fun notification(text: String, title: String = LIVE_TITLE): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Screen mirroring", NotificationManager.IMPORTANCE_LOW))
        }
        val stop = PendingIntent.getService(this, 1, Intent(this, MirrorService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        val open = PendingIntent.getActivity(this, 2, Intent(this, MainActivity::class.java).setAction(MainActivity.ACTION_OPEN_MIRROR), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_cast)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(open)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .addAction(0, "Stop mirroring", stop)
            .build()
    }

    companion object {
        const val EXTRA_RESULT = "projection_result"
        const val ACTION_STOP = "io.github.plasmabigscreensuite.couchloomcast.STOP_MIRROR"
        private const val CHANNEL = "mirror"
        private const val NOTIFICATION_ID = 42
        private const val TAG = "CouchloomMirror"
        private const val LIVE_TITLE = "Mirroring to your TV"
        private const val LIVE_TEXT = "Your screen is visible on the TV"
        const val CONNECT_WAIT_MS = 25_000L
        private const val TURN_WAIT_MS = 400L
        private const val WATCH_MS = 1_000L

        fun start(context: Context, consent: Intent) {
            val i = Intent(context, MirrorService::class.java).putExtra(EXTRA_RESULT, consent)
            androidx.core.content.ContextCompat.startForegroundService(context, i)
        }

        fun stop(context: Context) {
            context.startService(Intent(context, MirrorService::class.java).setAction(ACTION_STOP))
        }
    }
}

