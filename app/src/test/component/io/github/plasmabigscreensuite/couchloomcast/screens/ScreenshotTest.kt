package io.github.plasmabigscreensuite.couchloomcast.screens

import android.graphics.BitmapFactory
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import io.github.plasmabigscreensuite.couchloomcast.core.Candidate
import io.github.plasmabigscreensuite.couchloomcast.core.Fixtures
import io.github.plasmabigscreensuite.couchloomcast.core.HistoryGroups
import io.github.plasmabigscreensuite.couchloomcast.core.ImmichSelection
import io.github.plasmabigscreensuite.couchloomcast.core.Media
import io.github.plasmabigscreensuite.couchloomcast.core.MirrorDetails
import io.github.plasmabigscreensuite.couchloomcast.core.MirrorProfile
import io.github.plasmabigscreensuite.couchloomcast.core.MirrorSample
import io.github.plasmabigscreensuite.couchloomcast.core.PlayerOption
import io.github.plasmabigscreensuite.couchloomcast.core.Positions
import io.github.plasmabigscreensuite.couchloomcast.core.Snapshot
import io.github.plasmabigscreensuite.couchloomcast.ui.components.ImmediateArtwork
import io.github.plasmabigscreensuite.couchloomcast.ui.components.LocalFakeInsets
import io.github.plasmabigscreensuite.couchloomcast.ui.components.LocalImmediateArtwork
import io.github.plasmabigscreensuite.couchloomcast.ui.screens.*
import io.github.plasmabigscreensuite.couchloomcast.ui.theme.CouchloomTheme
import io.github.plasmabigscreensuite.couchloomcast.update.UpdateUi
import io.github.plasmabigscreensuite.couchloomcast.mirror.audio.MirrorAudio
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * Renders every phone screen from the shared fixtures at 390×844 dp, 3x, into docs/screens/Pxx-*.png.
 * Sample data comes only from contract/fixtures and design/Artwork.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33], qualifiers = "w390dp-h844dp-xxhdpi")
class ScreenshotTest {
    private val design = File(System.getProperty("couchloom.designDir") ?: "../design")
    private val out = File(System.getProperty("couchloom.screensDir") ?: "docs/screens").also { it.mkdirs() }
    private val zone = ZoneOffset.UTC
    private val clock = Instant.parse("2026-12-21T20:42:00Z")
    private val today = LocalDate.of(2026, 12, 21)

    private val household: Snapshot = Fixtures.snapshot("household.json")
    private val art = HashMap<String, ImageBitmap?>()
    private val artwork = ImmediateArtwork { ref ->
        art.getOrPut(ref) {
            val name = ref.removePrefix("fixture:")
            val f = File(design, "Artwork/$name")
            if (!ref.startsWith("fixture:") || !f.isFile) null else BitmapFactory.decodeFile(f.path)?.asImageBitmap()
        }
    }

    private fun shot(name: String, content: @Composable () -> Unit) {
        captureRoboImage(File(out, "$name.png").path) {
            CompositionLocalProvider(
                // The reference frames reserve the status bar and the gesture bar.
                LocalFakeInsets provides PaddingValues(top = 47.dp, bottom = 34.dp),
                LocalImmediateArtwork provides artwork,
            ) { CouchloomTheme(content) }
        }
    }

    private val room = RoomLine("Living Room TV", "Connected", true)

    @Test fun p01Welcome() = shot("P01-android-setup") {
        WelcomeScreen("0.1.0", heroArtwork = "fixture:alpine-light.jpg", heroRoom = "Living Room TV")
    }

    @Test fun p02FindTv() = shot("P02-find-a-tv") {
        // searching = false: the spinner is an endless animation and would never let the capture settle.
        val tvs = listOf(NearbyTv("living", household.tv.name, "Ready to pair", false), NearbyTv("bedroom", "Bedroom TV", "Ready to pair", false))
        FindTvScreen(tvs, searching = false, discoveryProblem = null)
    }

    @Test fun p04PairingWait() {
        val offer = Fixtures.snapshot("pairing-pending.json")
        shot("P04-pairing-approval") {
            PairingWaitScreen("Alex’s Pixel", offer.tv.name, "7KQ4-MXD2", 4 * 60 + 32)
        }
    }

    @Test fun p05Dashboard() {
        val np = household.nowPlaying
        val recent = household.history.filter { it.title != np?.media?.title }.take(1)
        shot("P05-dashboard") {
            DashboardScreen(room, np, Positions.fraction(np, clock), recent,
                recentSubtitle = { r -> listOfNotNull(r.player, HistoryGroups.relativeDay(r, today, zone)).joinToString("  ·  ") })
        }
    }

    private val alpine get() = household.nowPlaying!!.media!!
    private val alpineCandidate get() = Candidate(
        media = alpine, startTime = 734.0, startTimeSource = "link",
        players = listOf(PlayerOption("vacuumtube", "VacuumTube", verified = true, default = true), PlayerOption("browser", "Web browser", note = "Open the YouTube page")),
        actions = listOf("play_now", "queue"),
    )

    @Test fun p08Preview() = shot("P08-media-preview") {
        PreviewScreen(PreviewModel("Living Room TV", alpineCandidate, "VacuumTube", startTimeOn = true, interrupt = "play_now",
            loading = false, problem = null, offline = false, sending = false))
    }

    @Test fun p09Remote() = shot("P09-remote-control") {
        val np = household.nowPlaying
        RemoteScreen(RemoteModel(room, np, Positions.current(np, clock), canRemote = true, textEnabled = false, tvPower = "on", canWake = true))
    }

    @Test fun p10Queue() = shot("P10-shared-queue") {
        val np = household.nowPlaying
        QueueScreen("Living Room TV", household.queue.contributors, np, Positions.fraction(np, clock), household.queue.items, null, null)
    }

    @Test fun p11History() = shot("P11-cast-history") {
        HistoryScreen(HistoryGroups.group(household.history, today, zone), { HistoryGroups.time(it, zone) }, privateSession = false, historyAvailable = true)
    }

    @Test fun p12YourTvs() {
        val rows = listOf(
            TvRowModel("tv-living", "Living Room TV", "Connected  ·  Preferred TV", active = true, preferred = true, problem = false),
            TvRowModel("tv-bedroom", "Bedroom TV", "Online", active = false, preferred = false, problem = false),
            TvRowModel("tv-studio", "Studio TV", "Offline", active = false, preferred = false, problem = false),
        )
        shot("P12-your-televisions") { YourTvsScreen(rows, rows.first(), wakeOnCast = true, canWake = true) }
    }

    @Test fun p13ImmichPicker() {
        val photos = Fixtures.snapshot("photos.json").photos!!
        // The P13 scenario: only the red bicycle (photo four) is chosen.
        val selected = setOf(photos.items[3].assetId)
        val plan = ImmichSelection.plan(photos.items.map { it.assetId }, selected, photos.items.associate { it.assetId to it.kind })
        shot("P13-immich-picker") {
            ImmichPickerScreen(photos.album?.title ?: "Album", photos.items, selected, live = false, plan?.label)
        }
    }

    @Test fun p14PhotoControls() {
        val photos = Fixtures.snapshot("photos.json").photos!!
        shot("P14-photo-controls") { PhotoControlsScreen("Living Room TV", photos, showLocation = true) }
    }

    @Test fun p15Transfer() {
        val blue = household.queue.items.first { it.media.title == "Into the blue" }.media
        shot("P15-local-transfer") {
            TransferScreen(TransferModel(room, "${blue.title}.mp4", "Video", "32 MB", 42, "sending", null, blue.artwork, "0:24"))
        }
    }

    @Test fun p17Music() {
        val np = Fixtures.snapshot("music.json").nowPlaying!!
        shot("P17-music-controls") { MusicScreen("Living Room TV", np, Positions.current(np, clock)) }
    }

    @Test fun p18ReadyInStremio() {
        val match = Fixtures.snapshot("match.json")
        val media = Media("movie", title = "The Crossing", subtitle = "2023  ·  Drama", artwork = "fixture:the-crossing-2023.jpg")
        shot("P18-ready-in-stremio") { ReadyInAppScreen(media, match.tv.name, "Stremio TV", onAnotherMatch = {}) }
    }

    @Test fun p19Mirror() = shot("P19-screen-mirroring") { MirrorScreen("Living Room TV", "idle", null) }

    @Test fun p19MirrorAudioOn() = shot("P19-screen-mirroring-audio-on") {
        MirrorScreen("Living Room TV", "idle", null, audio = MirrorAudio.switch(34, wanted = true, tvPlays = true))
    }

    @Test fun p19MirrorAudioUnavailable() = shot("P19-screen-mirroring-audio-unavailable") {
        MirrorScreen("Living Room TV", "live", null, quality = "Automatic: up to 720p, 30 frames a second", audio = MirrorAudio.switch(34, wanted = true, tvPlays = true, included = false, note = MirrorAudio.NOT_ALLOWED))
    }

    @Test fun p21Preferences() = shot("P21-preferences") {
        MoreScreen("Living Room TV and 2 more", privateSession = false, mediaControls = true, nearbyDiscovery = true,
            updateSummary = "Version 0.1.1  ·  Checked today at 03:12")
    }

    // App updates (no design reference; U-prefixed so tools/compare_screens.py leaves them out).
    private val updates = UpdateUi(installed = "0.1.1", enabled = true, lastCheck = Instant.parse("2026-12-21T03:12:00Z"), result = "Up to date.")
    private val checked = "Checked today at 03:12"

    @Test fun u01UpToDate() = shot("U01-app-updates") { UpdatesScreen(updates, checked) }

    @Test fun u02Available() = shot("U02-app-updates-available") {
        UpdatesScreen(updates.copy(available = "0.2.0", result = "Version 0.2.0 is available."), checked)
    }

    @Test fun u03Downloading() = shot("U03-app-updates-downloading") {
        UpdatesScreen(updates.copy(available = "0.2.0", phase = UpdateUi.Phase.DOWNLOADING, result = "Version 0.2.0 is available."), checked)
    }

    @Test fun u04Confirm() = shot("U04-app-updates-confirm") {
        UpdatesScreen(updates.copy(available = "0.2.0", phase = UpdateUi.Phase.CONFIRM,
            result = "Version 0.2.0 is downloaded and checked. Tap Install to finish."), checked)
    }

    @Test fun u05AllowInstalls() = shot("U05-app-updates-allow-installs") {
        UpdatesScreen(updates.copy(available = "0.2.0", phase = UpdateUi.Phase.ALLOW_INSTALLS,
            result = "Allow this app to install updates, then tap Update now."), checked)
    }

    @Test fun u06Refused() = shot("U06-app-updates-refused") {
        UpdatesScreen(updates.copy(result = "This update isn’t signed with the same key as the app you have, so it wasn’t installed."), checked)
    }

    @Test fun u07DevelopmentBuild() = shot("U07-app-updates-development-build") {
        UpdatesScreen(updates.copy(enabled = false, result = null, lastCheck = null), "Not checked yet")
    }

    @Test fun p22Offline() = shot("P22-offline-recovery") {
        OfflineScreen("Living Room TV", PendingCastLine("Alpine Light", "fixture:alpine-light.jpg", "Not sent  ·  Start at 12:14"), checking = false)
    }

    @Test fun p23PlayerOverride() = shot("P23-player-override") {
        val c = alpineCandidate
        PlayerOverrideScreen(c.media, "Living Room TV", c.players, "vacuumtube", remember = false, canRemember = true, typeLabel = "YouTube")
    }

    // ---- surfaces with no design reference: quick share and its choices ---------------------------------------

    private fun resolved(name: String): io.github.plasmabigscreensuite.couchloomcast.core.ResolveResponse =
        io.github.plasmabigscreensuite.couchloomcast.core.WireJson.decodeFromJsonElement(
            io.github.plasmabigscreensuite.couchloomcast.core.ResolveResponse.serializer(), Fixtures.response(name))

    @Test fun p25QuickShare() {
        val c = resolved("resolve-matched.json").candidates.single()
        val q = io.github.plasmabigscreensuite.couchloomcast.app.QuickShareUi(
            io.github.plasmabigscreensuite.couchloomcast.app.QuickShareUi.Phase.SENT, "https://www.netflix.com/title/80000001", "tv-living", "Living Room TV",
            commandId = "c-1", action = "play_now", media = c.media.copy(artwork = "fixture:alpine-light.jpg"), playerName = "Stremio TV")
        shot("P25-quick-share") {
            // Drawn over the app the link came from; here over the empty canvas.
            androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.background(io.github.plasmabigscreensuite.couchloomcast.ui.theme.Cc.Canvas)) {
                QuickShareSheet(quickShareModel(q, null))
            }
        }
    }

    @Test fun p26PreviewChoices() {
        val r = resolved("resolve-choices.json")
        shot("P26-preview-choices") {
            PreviewScreen(PreviewModel("Living Room TV", r.candidates[0], "Stremio TV", startTimeOn = true, interrupt = "play_now",
                loading = false, problem = r.problem!!.message, offline = false, sending = false, choices = r.candidates))
        }
    }

    @Test fun p28MirrorQuality() = shot("P28-mirroring-quality") { MirrorQualityScreen(MirrorProfile.AUTO) }

    @Test fun p29MirrorDetails() = shot("P29-mirroring-details") {
        val phone = MirrorSample(10.0, "H264", "c2.exynos.h264.encoder", 576, 1280, 576, 1280, 300, 298, 2_500_000, 3, 0.0, 0.004, 0.012, 9, "none")
        val now = phone.copy(at = 11.0, captured = 330, encoded = 328, bytes = 2_900_000)
        Column(Modifier.padding(20.dp)) { MirrorDetailsPanel(true, MirrorDetails.sections("CONNECTED", now, phone, null).take(1)) {} }
    }

    @Test fun p27ShareTv() = shot("P27-default-share-tv") {
        ShareTvScreen(listOf(TvChoice("tv-living", "Living Room TV", "Paired", selected = true, online = true),
            TvChoice("tv-bedroom", "Bedroom TV", "Paired", selected = false, online = false)), askEachTime = false)
    }
}
