package io.github.plasmabigscreensuite.couchloomcast

import android.app.Application
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.os.Build
import android.os.SystemClock
import android.provider.Settings as AndroidSettings
import android.util.LruCache
import android.util.Log
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import io.github.plasmabigscreensuite.couchloomcast.app.AppController
import io.github.plasmabigscreensuite.couchloomcast.core.EncoderAbility
import io.github.plasmabigscreensuite.couchloomcast.mirror.MirrorTransport
import io.github.plasmabigscreensuite.couchloomcast.mirror.PhoneEncoders
import io.github.plasmabigscreensuite.couchloomcast.mirror.WebRtcMirrorTransport
import io.github.plasmabigscreensuite.couchloomcast.mirror.audio.MirrorAudioSender
import io.github.plasmabigscreensuite.couchloomcast.mirror.audio.PlaybackAudioSource
import io.github.plasmabigscreensuite.couchloomcast.mirror.audio.WebRtcAudioSender
import io.github.plasmabigscreensuite.couchloomcast.net.CastApi
import io.github.plasmabigscreensuite.couchloomcast.net.Endpoint
import io.github.plasmabigscreensuite.couchloomcast.net.ReceiverApi
import io.github.plasmabigscreensuite.couchloomcast.net.await
import io.github.plasmabigscreensuite.couchloomcast.net.PinnedClients
import io.github.plasmabigscreensuite.couchloomcast.platform.Shortcuts
import io.github.plasmabigscreensuite.couchloomcast.store.KeystoreSealer
import io.github.plasmabigscreensuite.couchloomcast.store.Settings
import io.github.plasmabigscreensuite.couchloomcast.store.TokenSealer
import io.github.plasmabigscreensuite.couchloomcast.store.TvStore
import io.github.plasmabigscreensuite.couchloomcast.transfer.ContentSourceReader
import io.github.plasmabigscreensuite.couchloomcast.ui.components.ArtworkLoader
import io.github.plasmabigscreensuite.couchloomcast.update.AndroidPackageFacts
import io.github.plasmabigscreensuite.couchloomcast.update.AndroidUpdateNotifier
import io.github.plasmabigscreensuite.couchloomcast.update.GitHubReleases
import io.github.plasmabigscreensuite.couchloomcast.update.SessionInstaller
import io.github.plasmabigscreensuite.couchloomcast.update.UpdateStore
import io.github.plasmabigscreensuite.couchloomcast.update.Updater
import io.github.plasmabigscreensuite.couchloomcast.update.WorkScheduling
import io.github.plasmabigscreensuite.couchloomcast.update.unknownSourcesIntent
import io.github.plasmabigscreensuite.couchloomcast.voice.AudioRecordMicrophone
import io.github.plasmabigscreensuite.couchloomcast.voice.Microphone
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.Request
import java.io.File

open class CouchloomApplication : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    lateinit var controller: AppController private set
    lateinit var store: TvStore private set
    lateinit var updater: Updater private set
    private val artCache = LruCache<String, ByteArray>(24)

    override fun onCreate() {
        super.onCreate()
        store = TvStore(getSharedPreferences("tvs", MODE_PRIVATE), newSealer())
        controller = AppController(scope, store, Settings.of(this), ContentSourceReader(contentResolver), ::deviceName,
            newMicrophone(), SystemClock::elapsedRealtime, { Log.i("CouchloomVoice", it) }, ::newApi)
        updater = newUpdater()
        // Each usable TV is a direct-share target; kept in step as TVs are paired, renamed or removed.
        store.tvs.map { list -> list.map { listOf(it.tvId, it.name, it.preferred, it.revoked, it.identityChanged) } }
            .distinctUntilChanged()
            .onEach { Shortcuts.publishShareTargets(this, store.tvs.value) }
            .launchIn(scope)
    }

    /** Release builds update themselves from GitHub; debug builds (another key) never do. */
    protected open fun newUpdater(): Updater = Updater(
        scope, UpdateStore(getSharedPreferences("updates", MODE_PRIVATE)), GitHubReleases(), AndroidPackageFacts(this),
        SessionInstaller(this), AndroidUpdateNotifier(this), WorkScheduling(this), ::openActivity, { unknownSourcesIntent(this) },
        File(noBackupFilesDir, "updates"), BuildConfig.VERSION_NAME, enabled = !BuildConfig.DEBUG, blocker = controller::updateBlocker,
    )

    /** Opens a system screen (the install confirmation, "Install unknown apps") from outside an Activity. */
    fun openActivity(intent: Intent) = startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))

    // The platform edges, replaced in tests: the Keystore exists only on a device, and the TV is a
    // local fake receiver there.
    protected open fun newSealer(): TokenSealer = KeystoreSealer()
    protected open fun newApi(endpoint: Endpoint, onPinSeen: (String) -> Unit): ReceiverApi =
        CastApi(endpoint, onPinSeen) { Log.w("CouchloomMirror", it) }
    protected open fun newMicrophone(): Microphone = AudioRecordMicrophone(this)
    open val encoders: EncoderAbility by lazy { PhoneEncoders() }
    open fun newMirrorTransport(context: Context, audio: MirrorAudioSender): MirrorTransport = WebRtcMirrorTransport(context, audio)
    open fun newMirrorAudio(context: Context, onFailed: () -> Unit): MirrorAudioSender = WebRtcAudioSender(context, PlaybackAudioSource(context), onFailed)

    fun deviceName(): String =
        AndroidSettings.Global.getString(contentResolver, AndroidSettings.Global.DEVICE_NAME)
            ?.takeIf { it.isNotBlank() }?.take(48) ?: Build.MODEL.take(48)

    /** Receiver-served artwork only (`/api/v1/art/…`), fetched over the pinned, authenticated connection. */
    suspend fun artworkBytes(ref: String): ByteArray? {
        if (!ref.startsWith("/api/v1/art/")) return null
        artCache.get(ref)?.let { return it }
        val tv = controller.ui.value.activeTv ?: return null
        val token = store.token(tv) ?: return null
        val url = HttpUrl.Builder().scheme("https").host(tv.host).port(tv.port).encodedPath(ref).build()
        return withContext(Dispatchers.IO) {
            val resp = PinnedClients.forPin(tv.pin).newCall(Request.Builder().url(url).header("Authorization", "Bearer $token").build()).await()
            resp.use { r ->
                if (!r.isSuccessful) return@withContext null
                val bytes = r.body.bytes()
                if (bytes.size > 8 * 1024 * 1024) return@withContext null
                artCache.put(ref, bytes); bytes
            }
        }
    }

    val artworkLoader = ArtworkLoader { ref ->
        val bytes = artworkBytes(ref) ?: return@ArtworkLoader null
        withContext(Dispatchers.Default) {
            val opts = BitmapFactory.Options().apply { inSampleSize = 1 }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)?.asImageBitmap()
        }
    }

}
