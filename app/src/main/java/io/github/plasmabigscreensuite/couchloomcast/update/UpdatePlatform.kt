package io.github.plasmabigscreensuite.couchloomcast.update

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.annotation.ChecksSdkIntAtLeast
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.core.content.pm.PackageInfoCompat
import androidx.core.net.toUri
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import io.github.plasmabigscreensuite.couchloomcast.CouchloomApplication
import io.github.plasmabigscreensuite.couchloomcast.R
import java.io.File
import java.security.MessageDigest
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

/** An APK's identity: package, version and the SHA-256 of its signing certificates (hex). */
data class ApkFacts(
    val packageName: String,
    val versionCode: Long,
    /** The certificates that sign this APK now. */
    val signers: Set<String>,
    /** [signers] plus older certificates it proves it may replace (APK Signature Scheme v3 rotation). */
    val lineage: Set<String> = signers,
)

/** What the updater asks the PackageManager. */
interface PackageFacts {
    fun installed(): ApkFacts
    /** Reads a downloaded APK; null when Android can't parse it or it carries no signature. */
    fun archive(file: File): ApkFacts?
    /** Whether the person has let this app install apps ("Install unknown apps"). */
    fun canRequestInstalls(): Boolean
}

class AndroidPackageFacts(private val context: Context, private val sdk: Int = Build.VERSION.SDK_INT) : PackageFacts {
    private val pm get() = context.packageManager
    private val flags get() = if (signingInfoApi()) PackageManager.GET_SIGNING_CERTIFICATES else @Suppress("DEPRECATION") PackageManager.GET_SIGNATURES

    /** Android 9 added SigningInfo; [sdk] is the device's level (tests pass an older one). */
    @ChecksSdkIntAtLeast(api = 28)
    private fun signingInfoApi() = sdk >= 28

    override fun installed(): ApkFacts = facts(pm.getPackageInfo(context.packageName, flags))
        ?: throw IllegalStateException("The installed app has no signing certificate")

    override fun archive(file: File): ApkFacts? = runCatching { pm.getPackageArchiveInfo(file.path, flags) }.getOrNull()?.let(::facts)

    override fun canRequestInstalls(): Boolean = pm.canRequestPackageInstalls()

    @Suppress("DEPRECATION")
    internal fun facts(info: PackageInfo): ApkFacts? {
        val (now, past) = if (signingInfoApi()) {
            val s = info.signingInfo ?: return null
            s.apkContentsSigners.orEmpty().toList() to s.signingCertificateHistory.orEmpty().toList()
        } else info.signatures.orEmpty().toList().let { it to it }
        if (now.isEmpty()) return null
        val signers = now.map { sha256(it.toByteArray()) }.toSet()
        return ApkFacts(info.packageName, PackageInfoCompat.getLongVersionCode(info), signers, signers + past.map { sha256(it.toByteArray()) })
    }

    private fun sha256(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).toHex()
}

/** Hands a verified APK to Android. The outcome arrives later at [InstallResultReceiver]. */
interface PackageInstall {
    fun install(file: File)
}

/**
 * A PackageInstaller session. On Android 12 and later it asks for no user action, which Android
 * grants once this app is the installer of record and holds UPDATE_PACKAGES_WITHOUT_USER_ACTION;
 * otherwise the session reports STATUS_PENDING_USER_ACTION with the system's confirm screen.
 */
class SessionInstaller(private val context: Context) : PackageInstall {
    override fun install(file: File) {
        val installer = context.packageManager.packageInstaller
        // A session left waiting for a confirmation that never came is replaced, not stacked.
        installer.mySessions.forEach { runCatching { installer.abandonSession(it.sessionId) } }
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setSize(file.length())
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            file.inputStream().use { input -> session.openWrite("base.apk", 0, file.length()).use { out -> input.copyTo(out); session.fsync(out) } }
            val result = Intent(context, InstallResultReceiver::class.java).setPackage(context.packageName)
            // Mutable: PackageInstaller fills in the status extras.
            val pending = PendingIntent.getBroadcast(context, id, result, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
            session.commit(pending.intentSender)
        }
    }
}

/** Receives the session's status and passes it to the app's updater. */
class InstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val confirm = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
        (context.applicationContext as CouchloomApplication).updater
            .onInstallStatus(status, confirm, intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE))
    }
}

/** The updater's notifications. */
interface UpdateNotifier {
    /** Android needs the person to confirm the install: tapping opens the system's confirm screen. */
    fun confirm(version: String, intent: Intent)
    /** The person must first allow installs from this app. */
    fun allowInstalls(version: String)
    fun clear()
}

class AndroidUpdateNotifier(private val context: Context) : UpdateNotifier {
    override fun confirm(version: String, intent: Intent) =
        post("Update ready: version $version", "Tap to install it.", intent)

    override fun allowInstalls(version: String) =
        post("Version $version is ready", "Allow Couchloom Cast to install updates, then tap Update now.", unknownSourcesIntent(context))

    override fun clear() = NotificationManagerCompat.from(context).cancel(ID)

    private fun post(title: String, text: String, target: Intent) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "App updates", NotificationManager.IMPORTANCE_DEFAULT))
        val tap = PendingIntent.getActivity(context, ID, target.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_cast)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(tap)
            .setAutoCancel(true)
            .build()
        manager.notify(ID, n)
    }

    companion object {
        const val CHANNEL = "updates"
        const val ID = 4301
    }
}

/** The system screen where the person allows this app to install apps. */
fun unknownSourcesIntent(context: Context): Intent =
    Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, "package:${context.packageName}".toUri())

/** The daily background check. */
interface UpdateScheduling {
    fun apply(auto: Boolean, wifiOnly: Boolean)
}

/**
 * WorkManager (JobScheduler underneath, no exact alarms): about once a day, first at the next
 * 03:00, only while the phone is idle with a battery that isn't low, on any network or Wi-Fi only.
 */
class WorkScheduling(private val context: Context, private val now: () -> ZonedDateTime = ZonedDateTime::now) : UpdateScheduling {
    override fun apply(auto: Boolean, wifiOnly: Boolean) {
        val wm = WorkManager.getInstance(context)
        if (!auto) {
            wm.cancelUniqueWork(NAME)
            return
        }
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
            .setRequiresBatteryNotLow(true)
            .setRequiresDeviceIdle(true)
            .build()
        val request = PeriodicWorkRequestBuilder<UpdateWorker>(24, TimeUnit.HOURS)
            .setConstraints(constraints)
            .setInitialDelay(UpdateSchedule.initialDelay(now()).toMinutes(), TimeUnit.MINUTES)
            .build()
        wm.enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.UPDATE, request)
    }

    companion object { const val NAME = "daily-update-check" }
}

class UpdateWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        (applicationContext as CouchloomApplication).updater.update(manual = false)
        return Result.success()
    }
}
