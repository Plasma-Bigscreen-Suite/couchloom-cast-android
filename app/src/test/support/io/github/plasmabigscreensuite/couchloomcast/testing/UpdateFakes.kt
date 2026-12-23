package io.github.plasmabigscreensuite.couchloomcast.testing

import android.content.Intent
import io.github.plasmabigscreensuite.couchloomcast.update.ApkFacts
import io.github.plasmabigscreensuite.couchloomcast.update.PackageFacts
import io.github.plasmabigscreensuite.couchloomcast.update.PackageInstall
import io.github.plasmabigscreensuite.couchloomcast.update.UpdateNotifier
import io.github.plasmabigscreensuite.couchloomcast.update.UpdateScheduling
import io.github.plasmabigscreensuite.couchloomcast.update.toHex
import java.io.File
import java.security.MessageDigest

const val APP_ID = "io.github.plasmabigscreensuite.couchloomcast"
/** The SHA-256 of the release certificate, as the tests' installed app reports it. */
const val RELEASE_CERT = "7f1cddf2e14e4abf900f72d1e5251d67c1a1511256930cad35cc810827147ff9"

fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).toHex()

/** The PackageManager's answers: the installed app (0.1.0) and whatever the downloaded APK claims to be. */
class FakePackages : PackageFacts {
    var installed = ApkFacts(APP_ID, 1_000, setOf(RELEASE_CERT))
    var archive: ApkFacts? = ApkFacts(APP_ID, 2_000, setOf(RELEASE_CERT))
    var canInstall = true
    /** The bytes of each APK the updater asked about, read while the file still existed. */
    val inspected = mutableListOf<String>()

    override fun installed() = installed
    override fun archive(file: File): ApkFacts? { inspected += file.readText(); return archive }
    override fun canRequestInstalls() = canInstall
}

/** Records the APKs handed to Android; [fail] makes the session refuse to start. */
class FakeInstall : PackageInstall {
    val installed = mutableListOf<String>()
    var fail = false
    override fun install(file: File) {
        if (fail) throw SecurityException("no session")
        installed += file.readText()
    }
}

class FakeNotifier : UpdateNotifier {
    val calls = mutableListOf<String>()
    override fun confirm(version: String, intent: Intent) { calls += "confirm $version ${intent.action}" }
    override fun allowInstalls(version: String) { calls += "allow $version" }
    override fun clear() { calls += "clear" }
}

class FakeScheduling : UpdateScheduling {
    val calls = mutableListOf<String>()
    override fun apply(auto: Boolean, wifiOnly: Boolean) { calls += "auto=$auto wifiOnly=$wifiOnly" }
}
