package io.github.plasmabigscreensuite.couchloomcast.update

import android.content.Intent
import android.content.pm.PackageInstaller
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import java.io.File
import java.time.Instant

/** What the updates screen shows. */
data class UpdateUi(
    val installed: String,
    /** False in debug builds, which never update themselves. */
    val enabled: Boolean,
    val auto: Boolean = true,
    val wifiOnly: Boolean = true,
    val lastCheck: Instant? = null,
    val result: String? = null,
    val phase: Phase = Phase.IDLE,
    /** The newer version the last check found, if any. */
    val available: String? = null,
) {
    enum class Phase { IDLE, CHECKING, DOWNLOADING, INSTALLING, CONFIRM, ALLOW_INSTALLS }
    val busy: Boolean get() = phase == Phase.CHECKING || phase == Phase.DOWNLOADING || phase == Phase.INSTALLING
}

/** The updates screen's actions. */
interface UpdateControls {
    val state: StateFlow<UpdateUi>
    fun checkNow()
    fun updateNow()
    /** Opens the system's confirm screen for an install that waits for it. */
    fun confirmInstall()
    /** Opens "Install unknown apps" for this app. */
    fun allowInstalls()
    fun setAuto(on: Boolean)
    fun setWifiOnly(on: Boolean)
}

/**
 * Checks this app's GitHub releases and installs a newer signed APK. A download is installed only
 * when its SHA-256 matches the release's SHA256SUMS, it is this app with a higher versionCode, and
 * it is signed with the installed app's certificate. Files live in [dir] and are deleted after
 * every attempt.
 */
class Updater(
    private val scope: CoroutineScope,
    private val store: UpdateStore,
    private val source: ReleaseSource,
    private val packages: PackageFacts,
    private val installer: PackageInstall,
    private val notifier: UpdateNotifier,
    private val scheduler: UpdateScheduling,
    /** Starts a system screen: the install confirmation or "Install unknown apps". */
    private val openScreen: (Intent) -> Unit,
    private val unknownSources: () -> Intent,
    private val dir: File,
    installedVersion: String,
    private val enabled: Boolean,
    /** Why an install must wait now (mirroring, a transfer, the app in use), or null. */
    private val blocker: (manual: Boolean) -> String?,
    private val now: () -> Instant = Instant::now,
) : UpdateControls {
    private val _state = MutableStateFlow(UpdateUi(installed = installedVersion, enabled = enabled))
    override val state: StateFlow<UpdateUi> = _state.asStateFlow()
    private val running = Mutex()
    private var confirmIntent: Intent? = null
    private var manualAttempt = false
    private var lastAuto: Pair<Boolean, Boolean>? = null

    init {
        // Leftovers of an attempt the process didn't survive (an update replaces the process).
        dir.deleteRecursively()
        store.values.onEach { v ->
            _state.update { it.copy(auto = v.auto, wifiOnly = v.wifiOnly, lastCheck = v.lastCheck?.let(Instant::ofEpochSecond), result = v.lastResult) }
            if (enabled && lastAuto != (v.auto to v.wifiOnly)) {
                lastAuto = v.auto to v.wifiOnly
                scheduler.apply(v.auto, v.wifiOnly)
            }
        }.launchIn(scope)
    }

    override fun checkNow() { scope.launch { check() } }
    override fun updateNow() { scope.launch { update(manual = true) } }
    override fun setAuto(on: Boolean) = store.setAuto(on)
    override fun setWifiOnly(on: Boolean) = store.setWifiOnly(on)

    override fun confirmInstall() {
        val intent = confirmIntent ?: return
        confirmIntent = null
        _state.update { it.copy(phase = UpdateUi.Phase.INSTALLING) }
        openScreen(intent)
    }

    override fun allowInstalls() {
        _state.update { it.copy(phase = UpdateUi.Phase.IDLE) }
        openScreen(unknownSources())
    }

    /** Looks for a newer release without installing it. */
    suspend fun check(): Offer? {
        if (!enabled) return null
        if (!running.tryLock()) return null
        try {
            return find()
        } finally {
            running.unlock()
            _state.update { if (it.busy) it.copy(phase = UpdateUi.Phase.IDLE) else it }
        }
    }

    /** Checks and, when a newer release exists, downloads, verifies and installs it. */
    suspend fun update(manual: Boolean) {
        if (!enabled || (!manual && !store.values.value.auto)) return
        if (!running.tryLock()) return
        try {
            manualAttempt = manual
            find()?.let { install(it, manual) }
        } finally {
            running.unlock()
            _state.update { if (it.busy && it.phase != UpdateUi.Phase.INSTALLING) it.copy(phase = UpdateUi.Phase.IDLE) else it }
        }
    }

    private suspend fun find(): Offer? {
        _state.update { it.copy(phase = UpdateUi.Phase.CHECKING) }
        val installed = packages.installed()
        val (offer, result) = when (val r = source.latest()) {
            Fetched.Offline -> null to "Couldn’t reach GitHub. It will try again later."
            Fetched.RateLimited -> null to "GitHub asked to wait. It will try again later."
            is Fetched.Failed -> null to r.reason
            is Fetched.Ok -> when (val v = Releases.evaluate(r.value, installed.versionCode)) {
                is Verdict.Newer -> v.offer to "Version ${v.offer.version} is available."
                is Verdict.UpToDate -> null to "Up to date."
                is Verdict.Unusable -> null to v.reason
            }
        }
        _state.update { it.copy(available = offer?.version) }
        store.recordCheck(now().epochSecond, result)
        return offer
    }

    private suspend fun install(offer: Offer, manual: Boolean) {
        blocker(manual)?.let { return record("Version ${offer.version} will install when $it.") }
        if (!packages.canRequestInstalls()) {
            _state.update { it.copy(phase = UpdateUi.Phase.ALLOW_INSTALLS) }
            if (!manual) notifier.allowInstalls(offer.version)
            return record("Allow this app to install updates, then tap Update now.")
        }
        _state.update { it.copy(phase = UpdateUi.Phase.DOWNLOADING) }
        dir.deleteRecursively()
        dir.mkdirs()
        val file = File(dir, offer.apk.name)
        try {
            verifiedDownload(offer, file)?.let { return record(it) }
            blocker(manual)?.let { return record("Version ${offer.version} will install when $it.") }
            _state.update { it.copy(phase = UpdateUi.Phase.INSTALLING) }
            runCatching { installer.install(file) }.onFailure {
                _state.update { s -> s.copy(phase = UpdateUi.Phase.IDLE) }
                record("Android couldn’t start the install. Nothing was changed.")
            }
        } finally {
            // The session holds its own copy once written.
            dir.deleteRecursively()
        }
    }

    /** Downloads [offer] into [file]; null when it may be installed, otherwise why not. */
    private suspend fun verifiedDownload(offer: Offer, file: File): String? {
        val sums = when (val r = source.text(offer.sums.url, 64 * 1024)) {
            is Fetched.Ok -> Sha256Sums.parse(r.value)
            else -> return failure(r)
        }
        val expected = sums[offer.apk.name] ?: return "The checksum list doesn’t cover version ${offer.version}. Nothing was installed."
        val actual = when (val r = source.download(offer.apk.url, file, Releases.MAX_APK_BYTES)) {
            is Fetched.Ok -> r.value
            else -> return failure(r)
        }
        if (actual != expected) return "The download didn’t match its checksum. Nothing was installed."
        val installed = packages.installed()
        val apk = packages.archive(file) ?: return "The download isn’t an app Android can read. Nothing was installed."
        return when {
            apk.packageName != installed.packageName -> "The download is a different app. Nothing was installed."
            apk.versionCode <= installed.versionCode -> "The download isn’t newer than this version. Nothing was installed."
            !sameSigner(installed, apk) -> "This update isn’t signed with the same key as the app you have, so it wasn’t installed."
            else -> null
        }
    }

    private fun failure(r: Fetched<*>): String = when (r) {
        is Fetched.Failed -> r.reason
        Fetched.RateLimited -> "GitHub asked to wait. It will try again later."
        else -> "The download stopped. It will try again later."
    }

    private fun record(result: String) {
        store.recordCheck(now().epochSecond, result)
    }

    /** The session's outcome, from [InstallResultReceiver]. */
    fun onInstallStatus(status: Int, confirm: Intent?, message: String?) {
        // After a silent update the result reaches the new process, which already is that version.
        val version = _state.value.available ?: _state.value.installed
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                if (confirm == null) return onInstallStatus(PackageInstaller.STATUS_FAILURE, null, message)
                confirmIntent = confirm
                _state.update { it.copy(phase = UpdateUi.Phase.CONFIRM) }
                record("Version $version is downloaded and checked. Tap Install to finish.")
                if (manualAttempt) confirmInstall() else notifier.confirm(version, confirm)
            }
            PackageInstaller.STATUS_SUCCESS -> {
                notifier.clear()
                _state.update { it.copy(phase = UpdateUi.Phase.IDLE, available = null) }
                record("Updated to version $version.")
            }
            else -> {
                _state.update { it.copy(phase = UpdateUi.Phase.IDLE) }
                record("Android didn’t install the update" + (message?.let { ": $it" } ?: "."))
            }
        }
    }

    companion object {
        /** Same certificate, or a newer one whose rotation proof names the installed certificate. */
        fun sameSigner(installed: ApkFacts, apk: ApkFacts): Boolean =
            apk.signers == installed.signers || (installed.signers.size == 1 && installed.signers.first() in apk.lineage)
    }
}
