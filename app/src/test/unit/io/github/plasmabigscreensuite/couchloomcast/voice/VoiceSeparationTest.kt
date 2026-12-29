package io.github.plasmabigscreensuite.couchloomcast.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The microphone for the assistant and the capture of what the phone plays share nothing but Android's
 * permission: neither package knows the other, and only `voice` names a microphone source.
 */
class VoiceSeparationTest {
    private val main = File(System.getProperty("couchloom.contractDir") ?: "../contract").absoluteFile.resolveSibling("app/src/main")
    private val code = File(main, "java/io/github/plasmabigscreensuite/couchloomcast")
    private fun files(dir: String) = File(code, dir).walkTopDown().filter { it.extension == "kt" }.toList().also { assertTrue(dir, it.isNotEmpty()) }
    private fun mentioning(files: List<File>, what: Regex) = files.filter { f -> f.readLines().any { what.containsMatchIn(it.substringBefore("//")) } }.map { it.name }

    @Test fun mirroringAndVoiceDoNotKnowEachOther() {
        assertEquals(emptyList<String>(), mentioning(files("mirror"), Regex("""couchloomcast\.voice\b""")))
        assertEquals(emptyList<String>(), mentioning(files("voice"), Regex("""couchloomcast\.mirror\b|org\.webrtc|AudioPlaybackCapture|MediaProjection""")))
    }

    @Test fun oneClassNamesTheMicrophone() {
        assertEquals(listOf("AudioRecordMicrophone.kt"), mentioning(files("."), Regex("""MediaRecorder\.AudioSource|setAudioSource\((?!PlaybackAudioSource\.NO_MICROPHONE\))""")))
    }

    @Test fun nothingCanListenInTheBackground() {
        val manifest = File(main, "AndroidManifest.xml").readText()
        assertTrue("android.permission.RECORD_AUDIO" in manifest)
        assertTrue("FOREGROUND_SERVICE_MICROPHONE" !in manifest && !Regex("""foregroundServiceType="[^"]*microphone""").containsMatchIn(manifest))
        assertEquals(emptyList<String>(), mentioning(files("voice"), Regex("""android\.app\.|androidx\.work|: Service\(""")))
    }
}
