package io.github.plasmabigscreensuite.couchloomcast.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import io.github.plasmabigscreensuite.couchloomcast.core.MirrorDetails
import io.github.plasmabigscreensuite.couchloomcast.core.MirrorProfile
import io.github.plasmabigscreensuite.couchloomcast.ui.screens.MirrorQualityScreen
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import io.github.plasmabigscreensuite.couchloomcast.core.Fixtures
import io.github.plasmabigscreensuite.couchloomcast.core.HistoryGroups
import io.github.plasmabigscreensuite.couchloomcast.core.ImmichAlbumSummary
import io.github.plasmabigscreensuite.couchloomcast.core.ImmichSelection
import io.github.plasmabigscreensuite.couchloomcast.core.PhotoItem
import io.github.plasmabigscreensuite.couchloomcast.ui.screens.AlbumsScreen
import io.github.plasmabigscreensuite.couchloomcast.ui.screens.HistoryScreen
import io.github.plasmabigscreensuite.couchloomcast.ui.screens.ImmichPickerScreen
import io.github.plasmabigscreensuite.couchloomcast.ui.screens.MirrorScreen
import io.github.plasmabigscreensuite.couchloomcast.ui.screens.MoreScreen
import io.github.plasmabigscreensuite.couchloomcast.ui.screens.RoomLine
import io.github.plasmabigscreensuite.couchloomcast.ui.screens.SetupHelpScreen
import io.github.plasmabigscreensuite.couchloomcast.ui.screens.SourcePickerScreen
import io.github.plasmabigscreensuite.couchloomcast.ui.screens.TransferModel
import io.github.plasmabigscreensuite.couchloomcast.ui.screens.TransferScreen
import io.github.plasmabigscreensuite.couchloomcast.ui.screens.TvRowModel
import io.github.plasmabigscreensuite.couchloomcast.ui.screens.TvTrustScreen
import io.github.plasmabigscreensuite.couchloomcast.ui.screens.YourTvsScreen
import io.github.plasmabigscreensuite.couchloomcast.mirror.audio.MirrorAudio
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneOffset

/** More, history, TVs, Immich albums and picker, transfer, mirror, setup help, trust and source picker. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = TALL)
class MoreScreensTest {
    @get:Rule val rule = createComposeRule()
    private val taps = mutableListOf<String>()
    private val zone = ZoneOffset.UTC
    private val today = LocalDate.of(2026, 12, 21)
    private val photos: List<PhotoItem> = Fixtures.snapshot("photos.json").photos!!.items
    private val albums: List<ImmichAlbumSummary> = Fixtures.response("immich-albums.json").jsonObject["albums"]!!
        .let { io.github.plasmabigscreensuite.couchloomcast.core.WireJson.decodeFromJsonElement(kotlinx.serialization.builtins.ListSerializer(ImmichAlbumSummary.serializer()), it) }
    private val room = RoomLine("Living Room TV", "Connected", true)

    // ---- more --------------------------------------------------------------------------------------

    @Test fun moreOpensItsRowsAndFlipsItsToggles() {
        var priv by mutableStateOf(false)
        rule.show {
            MoreScreen("Living Room TV and 2 more", priv, mediaControls = true, nearbyDiscovery = false,
                onTvs = { taps += "tvs" }, onHistory = { taps += "history" }, onMirror = { taps += "mirror" },
                onPrivate = { taps += "private $it"; priv = it }, onMediaControls = { taps += "media $it" }, onNearby = { taps += "nearby $it" },
                onSetup = { taps += "setup" }, onSystemSettings = { taps += "settings" }, onDest = { taps += "dest ${it.route}" })
        }
        rule.onNode(hasText("More") and isHeading()).assertExists()
        rule.onNodeWithText("Living Room TV and 2 more").assertIsDisplayed()
        rule.onNodeWithText("Your TVs").performClick()
        rule.onNodeWithText("Cast history").performClick()
        rule.onNodeWithText("Mirror screen").performClick()
        rule.onNodeWithText("Private session").assert(hasState("Off")).assert(hasRole(Role.Switch)).performClick()
        rule.onNodeWithText("Private session").assert(hasState("On"))
        rule.onNodeWithText("Media controls").assert(hasState("On")).performClick()
        rule.onNodeWithText("Nearby discovery").assert(hasState("Off")).performClick()
        rule.onNodeWithText("Phone setup & shortcuts").performClick()
        rule.onNodeWithContentDescription("App permissions in Android settings").performClick()
        rule.onNodeWithText("Home").performClick()
        assertEquals(listOf("tvs", "history", "mirror", "private true", "media false", "nearby true", "setup", "settings", "dest home"), taps)
    }

    // ---- history ------------------------------------------------------------------------------------

    @Test fun historyGroupsByDayAndOffersReplayOptionsAndClear() {
        val groups = HistoryGroups.group(household.history, today, zone)
        rule.show {
            HistoryScreen(groups, { HistoryGroups.time(it, zone) }, privateSession = true, historyAvailable = true,
                onPrivate = { taps += "private $it" }, onReplay = { taps += "replay $it" }, onOptions = { taps += "options $it" },
                onClearAll = { taps += "clear" }, onBack = { taps += "back" })
        }
        rule.onNodeWithText("TODAY").assert(isHeading())
        rule.onNodeWithText("YESTERDAY").assert(isHeading())
        rule.onNodeWithText("VacuumTube  ·  8:30 PM").assertIsDisplayed()
        rule.onNodeWithText("Private session").assert(hasState("On")).performClick()
        rule.onNodeWithText("Alpine Light").performClick()
        rule.onNodeWithContentDescription("Replay Violet Hour").performClick()
        rule.onNodeWithText("Clear all").assert(hasRole(Role.Button)).performClick()
        rule.onNodeWithContentDescription("Back").performClick()
        rule.onNodeWithText("Nothing yet. Things you cast appear here.").assertDoesNotExist()
        assertEquals(listOf("private false", "options h1", "replay h3", "clear", "back"), taps)
    }

    @Test fun historyEmptyOrOff() {
        var available by mutableStateOf(true)
        rule.show { HistoryScreen(emptyList(), { "" }, privateSession = false, historyAvailable = available) }
        rule.onNodeWithText("Nothing yet. Things you cast appear here.").assertIsDisplayed()
        rule.onNodeWithText("Clear all").assertDoesNotExist()
        available = false
        rule.onNodeWithText("History is off on this TV. Someone at the TV can turn it on in TV preferences.").assertIsDisplayed()
        rule.onNodeWithText("Nothing yet. Things you cast appear here.").assertDoesNotExist()
    }

    // ---- your TVs -----------------------------------------------------------------------------------

    private val tvRows = listOf(
        TvRowModel("tv-living", "Living Room TV", "Connected  ·  Preferred TV", active = true, preferred = true, problem = false),
        TvRowModel("tv-bedroom", "Bedroom TV", "Online", active = false, preferred = false, problem = false),
        TvRowModel("tv-studio", "Studio TV", "Identity changed · pair again", active = false, preferred = false, problem = true),
    )

    @Test fun yourTvsSelectsWakesPrefersAndForgets() {
        rule.show {
            YourTvsScreen(tvRows, tvRows.first(), wakeOnCast = true, canWake = true, onSelect = { taps += "select $it" }, onPlayers = { taps += "players" },
                onWake = { taps += "wake $it" }, onPreferred = { taps += "preferred $it" }, onForget = { taps += "forget $it" },
                onPair = { taps += "pair" }, onBack = { taps += "back" })
        }
        rule.onNode(hasText("Living Room TV") and hasContentDescription("Selected")).assertIsSelected()
        rule.onNodeWithText("Bedroom TV").assertIsNotSelected().performClick()
        rule.onNodeWithText("Identity changed · pair again").assertIsDisplayed()
        rule.onNodeWithText("LIVING ROOM TV").assert(isHeading())
        rule.onNodeWithText("Default players").performClick()
        rule.onNodeWithText("Switch to this HDMI input").assertIsDisplayed()
        rule.onNodeWithText("Wake TV when casting").assert(hasState("On")).performClick()
        rule.onNodeWithText("Preferred TV").assert(hasState("On")).performClick()
        rule.onNodeWithText("Forget this TV").performClick()
        rule.onNodeWithContentDescription("Pair another TV").performClick()
        rule.onNodeWithText("Pair another TV").performClick()
        rule.onNodeWithContentDescription("Back").performClick()
        assertEquals(listOf("select tv-bedroom", "players", "wake false", "preferred false", "forget tv-living", "pair", "pair", "back"), taps)
    }

    @Test fun yourTvsWithoutWakePermissionOrSelection() {
        var selected by mutableStateOf<TvRowModel?>(tvRows.first())
        rule.show { YourTvsScreen(tvRows, selected, wakeOnCast = true, canWake = false, onWake = { taps += "wake" }) }
        rule.onNodeWithText("Allowed from the TV under Phone permissions").assertIsDisplayed()
        rule.onNodeWithText("Wake TV when casting").assert(hasState("Off")).assertIsNotEnabled().performClick()
        selected = null
        rule.onNodeWithText("Default players").assertDoesNotExist()
        rule.onNodeWithText("Forget this TV").assertDoesNotExist()
        assertEquals(emptyList<String>(), taps)
    }

    // ---- albums -------------------------------------------------------------------------------------

    @Test fun albumsListOpensAnAlbum() {
        rule.show { AlbumsScreen(albums, loading = false, error = null, onOpen = { taps += it }, onBack = { taps += "back" }) }
        rule.onNodeWithText("Immich on your TV").assertIsDisplayed()
        rule.onNodeWithText("9 items").assertIsDisplayed()
        rule.onNodeWithText("Red bicycle").performClick()
        rule.onNodeWithContentDescription("Back").performClick()
        assertEquals(listOf("al-red-bicycle", "back"), taps)
    }

    @Test fun albumsStates() {
        var error by mutableStateOf<String?>("forbidden")
        var loading by mutableStateOf(false)
        rule.show { AlbumsScreen(emptyList(), loading, error, onOpen = {}, onBack = {}) }
        rule.onNodeWithText("This phone can’t see albums on this TV.", substring = true).assertExists()
        error = "offline"
        rule.onNodeWithText("Albums aren’t available right now. Check Immich in the TV’s Connections.").assertExists()
        error = null
        rule.onNodeWithText("No albums shared with this TV.").assertExists()
        // The spinner never settles: draw frames by hand from here.
        rule.mainClock.autoAdvance = false
        loading = true; rule.frame()
        rule.onNodeWithText("No albums shared with this TV.").assertDoesNotExist()
        rule.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo)).assertExists()
    }

    // ---- Immich picker --------------------------------------------------------------------------------

    @Test fun pickerTogglesSelectsAllAndSends() {
        var selected by mutableStateOf(setOf(photos[3].assetId))
        var live by mutableStateOf(false)
        rule.show {
            val plan = ImmichSelection.plan(photos.map { it.assetId }, selected, photos.associate { it.assetId to it.kind })
            ImmichPickerScreen("Italian summer", photos, selected, live, plan?.label,
                onToggle = { taps += "toggle $it"; selected = if (it in selected) selected - it else selected + it },
                onSelectAll = { taps += "all $it"; selected = if (it) photos.map { p -> p.assetId }.toSet() else emptySet() },
                onLive = { taps += "live $it"; live = it }, onSend = { taps += "send" }, onWholeAlbum = { taps += "whole" }, onBack = { taps += "back" })
        }
        rule.onNodeWithText("Immich  ·  9 items").assertIsDisplayed()
        rule.onNodeWithContentDescription("Display only. Nothing in Immich changes.").assertExists()
        rule.onNodeWithContentDescription("Photo 4 of 9").assertIsSelected().assert(hasRole(Role.Checkbox))
        rule.onNodeWithContentDescription("Video 0:24 6 of 9").assertIsNotSelected().performClick()
        rule.onNodeWithContentDescription("Video 0:24 6 of 9").assertIsSelected()
        rule.onNodeWithText("Show 2 items on TV").performClick()
        rule.onNodeWithText("Only for the whole album").assertIsDisplayed()
        rule.onNodeWithText("Live album").assertIsNotEnabled()
        rule.onNodeWithText("Show the whole album as a slideshow").performClick()
        rule.onNodeWithText("Select all").performClick()
        rule.onNodeWithText("Show the whole album as a slideshow").assertDoesNotExist()
        rule.onNodeWithText("Show new items as they arrive").assertIsDisplayed()
        rule.onNodeWithText("Live album").assertIsEnabled().assert(hasState("Off")).performClick()
        rule.onNodeWithText("Live album").assert(hasState("On"))
        rule.onNodeWithText("Select none").performClick()
        rule.onNodeWithText("Choose photos to show").assertIsNotEnabled()
        rule.onNodeWithContentDescription("Album options").performClick()
        rule.onNodeWithContentDescription("Back").performClick()
        assertEquals(listOf("toggle a-italian-06", "send", "whole", "all true", "live true", "all false", "whole", "back"), taps)
    }

    @Test fun pickerWithAShortLastRowAndNoItems() {
        var items by mutableStateOf(photos.take(4))
        rule.show { ImmichPickerScreen("Small", items, emptySet(), live = true, actionLabel = null) }
        rule.onNodeWithContentDescription("Photo 4 of 4").assertExists()
        rule.onNodeWithText("Live album").assert(hasState("Off"))
        items = emptyList()
        rule.onNodeWithText("Immich  ·  0 items").assertIsDisplayed()
        rule.onNodeWithText("Select all").assertIsDisplayed()
    }

    // ---- transfer ------------------------------------------------------------------------------------

    private fun transfer(phase: String, message: String? = null, duration: String? = "0:24") =
        TransferModel(room, "Into the blue.mp4", "Video", "32 MB", 42, phase, message, "fixture:into-the-blue.jpg", duration)

    @Test fun transferPhasesHaveTheirLabelsAndActions() {
        var m by mutableStateOf(transfer("sending"))
        rule.show {
            TransferScreen(m, onRoom = { taps += "room" }, onCancel = { taps += "cancel" }, onRetry = { taps += "retry" },
                onDone = { taps += "done" }, onBack = { taps += "back" })
        }
        rule.onNodeWithText("Into the blue.mp4").assertIsDisplayed()
        rule.onNodeWithText("Video  ·  32 MB").assertIsDisplayed()
        rule.onNodeWithText("0:24").assertIsDisplayed()
        rule.onNode(hasText("Sending to TV") and hasText("42%")).assert(isLivePolite())
        rule.onNodeWithText("Cancel transfer").performClick()
        m = transfer("validating")
        rule.onNode(hasText("The TV is checking the file") and hasText("42%")).assertExists()
        m = transfer("preparing", duration = null)
        rule.onNodeWithText("Preparing").assertIsDisplayed()
        rule.onNodeWithText("42%").assertDoesNotExist()
        rule.onNodeWithText("0:24").assertDoesNotExist()
        m = transfer("ready")
        rule.onNodeWithText("Ready on the TV").assertIsDisplayed()
        rule.onNodeWithText("Review on phone").performClick()
        m = transfer("canceled")
        rule.onNodeWithText("Canceled").assertIsDisplayed()
        rule.onNodeWithText("Done").performClick()
        m = transfer("failed", message = "The TV couldn’t play this file.")
        rule.onNodeWithText("Not sent").assertIsDisplayed()
        rule.onNodeWithText("The TV couldn’t play this file.").assertIsDisplayed()
        rule.onNodeWithText("Try again").performClick()
        rule.onNodeWithText("Close").performClick()
        rule.onNode(hasText("Living Room TV") and hasRole(Role.Button)).performClick()
        rule.onNodeWithContentDescription("Back").performClick()
        assertEquals(listOf("cancel", "done", "done", "retry", "done", "room", "back"), taps)
    }

    // ---- mirror --------------------------------------------------------------------------------------

    @Test fun mirrorPhases() {
        var phase by mutableStateOf("idle")
        var message by mutableStateOf<String?>(null)
        rule.show { MirrorScreen("Living Room TV", phase, message, onContinue = { taps += "continue" }, onStop = { taps += "stop" }, onClose = { taps += "close" }) }
        rule.onNodeWithText("Mirror to Living Room TV").assert(isLivePolite())
        rule.onNodeWithText("Hide private notifications").assertIsDisplayed()
        rule.onNodeWithText("Continue to Android").performClick()
        phase = "connecting"
        rule.onNodeWithText("Connecting to Living Room TV…").assertIsDisplayed()
        rule.onNodeWithText("Stop mirroring").performClick()
        phase = "live"
        rule.onNodeWithText("Mirroring to Living Room TV").assertIsDisplayed()
        rule.onNodeWithText("Stop mirroring").performClick()
        phase = "failed"; message = "The TV ended mirroring."
        rule.onNodeWithText("The TV ended mirroring.").assertIsDisplayed()
        rule.onNodeWithText("Try again").performClick()
        rule.onNodeWithContentDescription("Close").performClick()
        assertEquals(listOf("continue", "stop", "stop", "continue", "close"), taps)
    }

    @Test fun aWaitingMirrorSaysThatNobodySeesIt() {
        var waiting by mutableStateOf(true)
        rule.show {
            MirrorScreen("Living Room TV", "live", null, waiting = waiting, onStop = { taps += "stop" }, quality = "Balanced", detailsOpen = true,
                audio = MirrorAudio.switch(34, wanted = true, tvPlays = true, included = true, tvAudio = "off", waiting = waiting))
        }
        rule.onNodeWithText("Waiting for Living Room TV").assert(isLivePolite())
        rule.onNodeWithText("The TV is showing something else. Your screen comes back when Couchloom Cast is open on the TV again.").assertIsDisplayed()
        rule.onNodeWithText("Your phone screen will be visible to everyone watching the TV.").assertDoesNotExist()
        rule.onNodeWithText(MirrorAudio.WAITING).performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Nothing to measure while mirroring waits").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Stop mirroring").performClick()
        waiting = false
        rule.onNodeWithText("Mirroring to Living Room TV").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Your phone screen will be visible to everyone watching the TV.").assertIsDisplayed()
        rule.onNodeWithText("Measuring…").performScrollTo().assertIsDisplayed()
        assertEquals(listOf("stop"), taps)
    }

    @Test fun mirrorQualityAndDetails() {
        var phase by mutableStateOf("idle")
        var quality by mutableStateOf<String?>(null)
        var open by mutableStateOf(false)
        var details by mutableStateOf(emptyList<MirrorDetails.Section>())
        rule.show {
            MirrorScreen("Living Room TV", phase, null, profile = MirrorProfile.LOW_LATENCY, quality = quality, onQuality = { taps += "quality" },
                detailsOpen = open, details = details, onDetails = { taps += "details $it"; open = it })
        }
        rule.onNodeWithText("Low latency").assertIsDisplayed()
        rule.onNodeWithText("Quality").performClick()
        rule.onNodeWithText("Connection details").assertDoesNotExist()
        // Live: what is in use, which can't be changed now, and the details on request.
        phase = "live"; quality = "Low latency: up to 720p, 30 frames a second"
        rule.onNodeWithText("Low latency: up to 720p, 30 frames a second").assertIsDisplayed().assertHasNoClickAction()
        rule.onNodeWithText("Connection details").assert(hasState("Off")).performClick()
        rule.onNodeWithText("Measuring…").assertIsDisplayed()
        details = listOf(MirrorDetails.Section("Phone", listOf(MirrorDetails.Row("Encoded", "30 frames a second"), MirrorDetails.Row("Jitter", MirrorDetails.MISSING))))
        rule.onNodeWithText("Measuring…").assertDoesNotExist()
        rule.onNodeWithText("PHONE").assert(isHeading())
        rule.onNodeWithText("30 frames a second").assertIsDisplayed()
        rule.onNodeWithText("Not available").assertIsDisplayed()
        rule.onNodeWithText("Connection details").performClick()
        rule.onNodeWithText("30 frames a second").assertDoesNotExist()
        assertEquals(listOf("quality", "details true", "details false"), taps)
    }

    @Test fun mirrorQualityChoices() {
        rule.show { MirrorQualityScreen(MirrorProfile.BALANCED, onPick = { taps += it.id }, onBack = { taps += "back" }) }
        rule.onNodeWithText("Adapts to your network and phone").assertIsDisplayed()
        rule.onNode(hasText("Balanced") and hasContentDescription("Selected")).assertIsDisplayed()
        rule.onNodeWithText("High quality").performClick()
        rule.onNodeWithContentDescription("Back").performClick()
        assertEquals(listOf("high", "back"), taps)
    }

    @Test fun mirrorAudioSwitch() {
        var audio by mutableStateOf(MirrorAudio.switch(34, wanted = false, tvPlays = true))
        rule.show { MirrorScreen("Living Room TV", "idle", null, audio = audio, onAudio = { taps += "audio $it" }) }
        val row = rule.onNodeWithText("Share device audio")
        row.performScrollTo().assert(hasStateDescription("Off")).performClick()
        audio = MirrorAudio.switch(34, wanted = true, tvPlays = true)
        row.assert(hasStateDescription("On")).performClick()
        rule.onNodeWithText(MirrorAudio.PERMISSION).performScrollTo().assertIsDisplayed()
        audio = MirrorAudio.switch(28, wanted = true, tvPlays = true)
        rule.onNodeWithText(MirrorAudio.TOO_OLD).performScrollTo().assertIsDisplayed()
        row.assertIsNotEnabled().performClick()
        assertEquals(listOf("audio true", "audio false"), taps)
    }

    // ---- setup help, trust, source picker ---------------------------------------------------------------

    @Test fun setupHelpPinsShortcuts() {
        rule.show {
            SetupHelpScreen("0.1.0", pinSupported = true, onPinRemote = { taps += "remote" }, onPinLink = { taps += "link" },
                onPinRoom = { taps += "room" }, onBack = { taps += "back" })
        }
        rule.onNodeWithText("Add Remote to home screen").performClick()
        rule.onNodeWithText("Add Send a link to home screen").performClick()
        rule.onNodeWithText("Add your preferred TV").performClick()
        rule.onNodeWithText("Couchloom Cast 0.1.0").assertIsDisplayed()
        rule.onNodeWithContentDescription("Back").performClick()
        assertEquals(listOf("remote", "link", "room", "back"), taps)
    }

    @Test fun setupHelpWithoutPinnedShortcuts() {
        rule.show { SetupHelpScreen("0.1.0", pinSupported = false) }
        rule.onNodeWithText("Your launcher doesn’t support pinned shortcuts.", substring = true).assertIsDisplayed()
        rule.onNodeWithText("Add Remote to home screen").assertDoesNotExist()
    }

    @Test fun trustScreenForAChangedIdentityAndARevokedPhone() {
        var revoked by mutableStateOf(false)
        rule.show { TvTrustScreen("Living Room TV", revoked, onRepair = { taps += "repair" }, onForget = { taps += "forget" }, onClose = { taps += "close" }) }
        rule.onNodeWithText("TV identity changed").assert(isHeading())
        rule.onNodeWithText("Living Room TV answered with a different identity", substring = true).assertIsDisplayed()
        rule.onNodeWithText("Pair again").performClick()
        rule.onNodeWithText("Forget Living Room TV").performClick()
        revoked = true
        rule.onNodeWithText("Removed from TV").assert(isHeading())
        rule.onNodeWithText("Living Room TV removed this phone.", substring = true).assertIsDisplayed()
        rule.onNodeWithContentDescription("Close").performClick()
        assertEquals(listOf("repair", "forget", "close"), taps)
    }

    @Test fun sourcePickerOffersPendingFilesPhoneAndImmich() {
        var pending by mutableStateOf(3)
        rule.show { SourcePickerScreen(pending, onPhone = { taps += "phone" }, onImmich = { taps += "immich" }, onSendPending = { taps += "pending" }, onBack = { taps += "back" }) }
        rule.onNodeWithText("Send the next of 3 shared items").performClick()
        pending = 1
        rule.onNodeWithText("Send the shared item").performClick()
        pending = 0
        rule.onNodeWithText("Send the shared item").assertDoesNotExist()
        rule.onNodeWithText("From this phone").performClick()
        rule.onNodeWithText("From Immich on the TV").performClick()
        rule.onNodeWithContentDescription("Back").performClick()
        assertEquals(listOf("pending", "pending", "phone", "immich", "back"), taps)
    }
}
