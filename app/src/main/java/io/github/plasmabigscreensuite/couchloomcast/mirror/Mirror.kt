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
import android.util.DisplayMetrics
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.IntentCompat
import io.github.plasmabigscreensuite.couchloomcast.CouchloomApplication
import io.github.plasmabigscreensuite.couchloomcast.MainActivity
import io.github.plasmabigscreensuite.couchloomcast.R
import io.github.plasmabigscreensuite.couchloomcast.app.MirrorUi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.math.max
import kotlin.math.roundToInt

/** Capture size: the screen's aspect ratio with the long edge at most [maxEdge], even dimensions. */
object MirrorSizing {
    fun scale(width: Int, height: Int, maxEdge: Int = 1280): Pair<Int, Int> {
        val long = max(width, height)
        if (long <= 0) return 720 to 1280
        val f = if (long > maxEdge) maxEdge.toDouble() / long else 1.0
        fun even(v: Double) = (v.roundToInt() / 2 * 2).coerceAtLeast(2)
        return even(width * f) to even(height * f)
    }
}

/** The transport sits behind this so the service and its lifecycle do not depend on one library. */
interface MirrorTransport {
    sealed interface Event {
        data object Connected : Event
        data class Failed(val reason: String) : Event
        /** The person or the system revoked the capture (status bar chip, lock screen, another app). */
        data object Revoked : Event
    }

    fun start(projectionResult: Intent, width: Int, height: Int, send: (JsonObject) -> Boolean, onEvent: (Event) -> Unit)
    fun onSignal(signal: JsonObject)
    fun resize(width: Int, height: Int)
    fun stop()
}

/**
 * Foreground service of type mediaProjection. Started only with a fresh consent result from the
 * system prompt; it never starts capture on its own and never restarts after a failed link.
 */
class MirrorService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var transport: MirrorTransport? = null
    private var mirrorId: String? = null
    private var signalJob: Job? = null
    private var stopped = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) { finish(null); return START_NOT_STICKY }
        val result = intent?.let { IntentCompat.getParcelableExtra(it, EXTRA_RESULT, Intent::class.java) }
        if (result == null) { stopSelf(); return START_NOT_STICKY }
        // Must be in the foreground with type mediaProjection before the projection is created.
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification("Connecting to your TV…"),
            if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION else 0)
        val app = application as CouchloomApplication
        val controller = app.controller
        controller.acquire()
        controller.mirrorPhase(MirrorUi.Phase.CONNECTING)
        scope.launch {
            val id = controller.mirrorStart()
            if (id == null) { finish("The TV couldn’t start mirroring. Nothing was captured."); return@launch }
            mirrorId = id
            val (w, h) = currentSize()
            val t = app.newMirrorTransport(this@MirrorService).also { transport = it }
            signalJob = controller.mirrorSignals.filter { it["mirror_id"]?.jsonPrimitive?.content == id }.onEach { t.onSignal(it) }.launchIn(scope)
            t.start(result, w, h, send = { payload -> controller.sendMirrorSignal(id, payload) }) { ev ->
                scope.launch {
                    when (ev) {
                        MirrorTransport.Event.Connected -> {
                            controller.mirrorPhase(MirrorUi.Phase.LIVE, mirrorId = id)
                            getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification("Your screen is visible on the TV"))
                        }
                        is MirrorTransport.Event.Failed -> finish(ev.reason)
                        MirrorTransport.Event.Revoked -> finish(null)
                    }
                }
            }
            // A link that never connects is a failure, not something to keep trying in the background.
            delay(20_000)
            if (controller.ui.value.mirror.phase == MirrorUi.Phase.CONNECTING) finish("The TV didn’t answer. Mirroring stopped.")
        }
        return START_NOT_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val (w, h) = currentSize()
        transport?.resize(w, h)
    }

    private fun currentSize(): Pair<Int, Int> {
        val wm = getSystemService(WindowManager::class.java)
        val (w, h) = if (Build.VERSION.SDK_INT >= 30) {
            val b = wm.currentWindowMetrics.bounds; b.width() to b.height()
        } else {
            val dm = DisplayMetrics(); @Suppress("DEPRECATION") wm.defaultDisplay.getRealMetrics(dm); dm.widthPixels to dm.heightPixels
        }
        return MirrorSizing.scale(w, h)
    }

    private fun finish(failure: String?) {
        if (stopped) return
        stopped = true
        val controller = (application as CouchloomApplication).controller
        signalJob?.cancel()
        transport?.stop(); transport = null
        mirrorId?.let { controller.mirrorStopRemote(it) }
        controller.mirrorPhase(if (failure != null) MirrorUi.Phase.FAILED else MirrorUi.Phase.STOPPED, failure)
        controller.release()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        finish(null)
        scope.cancel()
        super.onDestroy()
    }

    private fun notification(text: String): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Screen mirroring", NotificationManager.IMPORTANCE_LOW))
        }
        val stop = PendingIntent.getService(this, 1, Intent(this, MirrorService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        val open = PendingIntent.getActivity(this, 2, Intent(this, MainActivity::class.java).setAction(MainActivity.ACTION_OPEN_MIRROR), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_cast)
            .setContentTitle("Mirroring to your TV")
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

        fun start(context: Context, consent: Intent) {
            val i = Intent(context, MirrorService::class.java).putExtra(EXTRA_RESULT, consent)
            androidx.core.content.ContextCompat.startForegroundService(context, i)
        }

        fun stop(context: Context) {
            context.startService(Intent(context, MirrorService::class.java).setAction(ACTION_STOP))
        }
    }
}

