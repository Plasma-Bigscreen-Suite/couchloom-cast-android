package io.github.plasmabigscreensuite.couchloomcast.screens

import android.graphics.BitmapFactory
import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import io.github.plasmabigscreensuite.couchloomcast.core.Status
import io.github.plasmabigscreensuite.couchloomcast.core.MediaApp
import io.github.plasmabigscreensuite.couchloomcast.core.Partial
import io.github.plasmabigscreensuite.couchloomcast.core.Detail
import io.github.plasmabigscreensuite.couchloomcast.core.CommandResult
import io.github.plasmabigscreensuite.couchloomcast.core.CommandBody
import io.github.plasmabigscreensuite.couchloomcast.core.OutgoingCommand
import io.github.plasmabigscreensuite.couchloomcast.core.SharedItem
import io.github.plasmabigscreensuite.couchloomcast.core.LinkValidator
import io.github.plasmabigscreensuite.couchloomcast.core.PendingShare
import io.github.plasmabigscreensuite.couchloomcast.app.QuickShareUi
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
import io.github.plasmabigscreensuite.couchloomcast.ui.components.MicActions
import io.github.plasmabigscreensuite.couchloomcast.ui.components.MicButton
import io.github.plasmabigscreensuite.couchloomcast.ui.components.MicTile
import io.github.plasmabigscreensuite.couchloomcast.ui.screens.*
import io.github.plasmabigscreensuite.couchloomcast.ui.theme.Cc
import io.github.plasmabigscreensuite.couchloomcast.ui.theme.CouchloomTheme
import io.github.plasmabigscreensuite.couchloomcast.update.UpdateUi
import io.github.plasmabigscreensuite.couchloomcast.mirror.audio.MirrorAudio
import io.github.plasmabigscreensuite.couchloomcast.testing.FakeVoice
import io.github.plasmabigscreensuite.couchloomcast.voice.Availability
import io.github.plasmabigscreensuite.couchloomcast.voice.Phase
import io.github.plasmabigscreensuite.couchloomcast.voice.Problem
import io.github.plasmabigscreensuite.couchloomcast.voice.VoiceUi
import kotlinx.coroutines.flow.asFlow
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

    // The assistant (V-prefixed: no design reference). These pictures are for the pull request and CI's artifact, not committed.
    private val voice = FakeVoice.ready
    private val asked = voice.copy(transcript = "Turn off the hallway light", transcriptFinal = true)
    private val loudness = List(33) { i -> (0.45f + 0.4f * kotlin.math.sin(i * 0.9f) * kotlin.math.cos(i * 0.37f)) }.asFlow()

    @Composable private fun Remote(v: VoiceUi) {
        val np = household.nowPlaying
        RemoteScreen(RemoteModel(room, np, Positions.current(np, clock), canRemote = true, textEnabled = false, tvPower = "on", canWake = true),
            mic = { MicButton(VoiceWords.mic(v, room.name)!!, MicActions()) })
    }

    /** The panel over the remote, as it opens in the app. */
    private fun voiceShot(name: String, v: VoiceUi, typing: Boolean = false, draft: String = "", asked: String? = null, interrupted: Boolean = false) = shot(name) {
        Remote(v)
        Box(Modifier.fillMaxSize().background(Cc.Scrim), contentAlignment = Alignment.BottomCenter) { VoicePanel(v, room.name, typing, draft, asked, interrupted, loudness) }
    }

    @Test fun v01Listening() = voiceShot("V01-assistant-listening", voice.copy(phase = Phase.Listening))
    @Test fun v02Hold() = voiceShot("V02-assistant-hold", voice.copy(phase = Phase.Listening, hold = true, transcript = "Turn off the"))
    @Test fun v03Thinking() = voiceShot("V03-assistant-thinking", asked.copy(phase = Phase.Processing))
    @Test fun v04Answer() = voiceShot("V04-assistant-answer", asked.copy(phase = Phase.Done, response = "Turned off the hallway light."))
    @Test fun v05FollowUp() = voiceShot("V05-assistant-asks-back",
        asked.copy(phase = Phase.Done, transcript = "Set a timer", response = "For how long?", followUpUntil = SystemClock.elapsedRealtime() + 3_600_000))
    @Test fun v06Typing() = voiceShot("V06-assistant-typing", voice, typing = true, draft = "What’s the weather tomorrow?")
    @Test fun v07OptIn() = voiceShot("V07-assistant-first-use", voice.copy(optedIn = false, micGranted = false))
    @Test fun v08MicRefused() = voiceShot("V08-assistant-microphone-refused", voice.copy(micGranted = false))
    @Test fun v09NotAllowed() = voiceShot("V09-assistant-not-allowed", voice.copy(availability = Availability.NotAllowed))
    @Test fun v10Busy() = voiceShot("V10-assistant-busy", voice.copy(phase = Phase.Failed, problem = Problem(Problem.Code.Busy)))
    @Test fun v11Lost() = voiceShot("V11-assistant-connection-lost",
        asked.copy(phase = Phase.Failed, problem = Problem(Problem.Code.ConnectionLost, actionMayHaveRun = true)))
    @Test fun v12Idle() = voiceShot("V12-assistant-ready", voice)
    @Test fun v13Remote() = shot("V13-remote-with-assistant") { Remote(voice) }
    @Test fun v14RemoteUnavailable() = shot("V14-remote-assistant-unavailable") { Remote(voice.copy(availability = Availability.NotAllowed)) }

    @Test fun v15Dashboard() {
        val np = household.nowPlaying
        val recent = household.history.filter { it.title != np?.media?.title }.take(1)
        shot("V15-dashboard-with-assistant") {
            DashboardScreen(room, np, Positions.fraction(np, clock), recent,
                recentSubtitle = { r -> listOfNotNull(r.player, HistoryGroups.relativeDay(r, today, zone)).joinToString("  ·  ") },
                mic = { MicTile(VoiceWords.mic(voice, room.name)!!, MicActions(), it) })
        }
    }

    @Test fun v16Settings() = shot("V16-assistant-settings") {
        Column(Modifier.background(Cc.Canvas).padding(20.dp)) {
            AssistantSection(assistantSettings(voice, room.name)!!, {}, {}, {})
            Spacer(Modifier.height(26.dp))
            AssistantSection(assistantSettings(voice.copy(availability = Availability.NotAllowed, micGranted = false), room.name)!!, {}, {}, {})
        }
    }

    @Test fun v17Interrupted() = voiceShot("V17-assistant-interrupted", voice, interrupted = true)
    @Test fun v18TooSlow() = voiceShot("V18-assistant-too-slow", voice.copy(phase = Phase.Failed, problem = Problem(Problem.Code.Stalled)))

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

    private val quickMedia = resolved("resolve-matched.json").candidates.single().media.copy(artwork = "fixture:alpine-light.jpg")
    private val quick = QuickShareUi(QuickShareUi.Phase.SENT, PendingShare.Links(listOf(LinkValidator.validate("https://www.netflix.com/title/80000001")!!)),
        tvId = "tv-living", tvName = "Living Room TV", commandId = "c-1", media = quickMedia)
    private val quickPicture = PendingShare.Files(listOf(SharedItem("content://com.imdb.mobile/a.png", "image/png", "a.png", 12_000)))

    private fun quickCast(status: String, detail: Detail? = null) = OutgoingCommand(CommandBody("c-1", "tv-living", "pv", action = "play_now", player = "stremio"),
        "Living Room TV", "Alpine Light", phase = OutgoingCommand.Phase.CONFIRMED, result = CommandResult("c-1", status, detail = detail), players = mapOf("stremio" to "Stremio TV"))

    private fun sheet(name: String, q: QuickShareUi, cmd: OutgoingCommand? = null) = shot(name) {
        // Drawn over the app the link came from; here over the empty canvas.
        androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.background(io.github.plasmabigscreensuite.couchloomcast.ui.theme.Cc.Canvas)) {
            QuickShareSheet(quickShareModel(q, cmd))
        }
    }

    // The states with a spinner (connecting, opening …) have no image: its endless animation never lets the capture settle.
    @Test fun p25QuickShare() = sheet("P25-quick-share", quick, quickCast(Status.READY))
    @Test fun p25Failed() = sheet("P25-quick-share-failed", quick, quickCast(Status.FAILED, Detail("player_missing", "Stremio TV is not installed on this TV.")))
    @Test fun p25Offline() = sheet("P25-quick-share-offline", quick.copy(phase = QuickShareUi.Phase.OFFLINE, commandId = null))
    @Test fun p25Partial() = sheet("P25-quick-share-partial",
        quick.copy(media = Media("track", title = "Violet Hour", subtitle = "June Vale", source = "Couchside · Spotify link", artwork = "fixture:violet-hour.jpg")),
        quickCast(Status.PLAYING, Detail(player = "couchside", partial = Partial("ui_not_opened", "Music is playing, but Couchside could not open.", "show"))))
    @Test fun p25Unconfirmed() = sheet("P25-quick-share-unconfirmed", quick, quickCast(Status.OPENING).copy(unconfirmed = true))
    @Test fun p25Choice() = sheet("P25-quick-share-choice", quick.copy(phase = QuickShareUi.Phase.CHOOSE, tvName = null, media = null, commandId = null, files = quickPicture))
    @Test fun p25PictureOnly() = sheet("P25-quick-share-picture-only", QuickShareUi(QuickShareUi.Phase.PICTURE_ONLY, files = quickPicture, app = MediaApp.IMDB))

    @Test fun p26PreviewChoices() {
        val r = resolved("resolve-choices.json")
        shot("P26-preview-choices") {
            PreviewScreen(PreviewModel("Living Room TV", r.candidates[0], "Stremio TV", startTimeOn = true, interrupt = "play_now",
                loading = false, problem = r.problem!!.message, offline = false, sending = false, choices = r.candidates))
        }
    }

    @Test fun p08Search() {
        val r = io.github.plasmabigscreensuite.couchloomcast.core.WireJson.decodeFromJsonElement(io.github.plasmabigscreensuite.couchloomcast.core.ResolveResponse.serializer(), Fixtures.response("resolve-music-search.json"))
        shot("P08-media-preview-search") {
            PreviewScreen(PreviewModel("Living Room TV", r.candidates[0], "Couchside", startTimeOn = true, interrupt = "play_now",
                loading = false, problem = null, offline = false, sending = false, others = r.candidates.withIndex().drop(1)))
        }
    }

    @Test fun p28MirrorQuality() = shot("P28-mirroring-quality") { MirrorQualityScreen(MirrorProfile.AUTO) }

    @Test fun p29MirrorDetails() = shot("P29-mirroring-details") {
        val phone = MirrorSample(10.0, "H264", "c2.exynos.h264.encoder", 576, 1280, 576, 1280, 300, 298, 2_500_000, 3, 0.0, 0.004, 0.012, 9, "none", target = 4_000_000.0, qpSum = 7450)
        val now = phone.copy(at = 11.0, captured = 330, encoded = 328, bytes = 2_900_000, qpSum = 8200)
        Column(Modifier.padding(20.dp)) { MirrorDetailsPanel(true, MirrorDetails.sections("CONNECTED", now, phone, null).take(1)) {} }
    }

    @Test fun p27ShareTv() = shot("P27-default-share-tv") {
        ShareTvScreen(listOf(TvChoice("tv-living", "Living Room TV", "Paired", selected = true, online = true),
            TvChoice("tv-bedroom", "Bedroom TV", "Paired", selected = false, online = false)), askEachTime = false)
    }
}
