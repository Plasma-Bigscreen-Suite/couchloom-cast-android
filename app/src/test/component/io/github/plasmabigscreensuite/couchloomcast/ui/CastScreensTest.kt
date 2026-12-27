package io.github.plasmabigscreensuite.couchloomcast.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.assertCountEquals
import io.github.plasmabigscreensuite.couchloomcast.core.Partial
import io.github.plasmabigscreensuite.couchloomcast.core.OutgoingCommand
import io.github.plasmabigscreensuite.couchloomcast.core.Detail
import io.github.plasmabigscreensuite.couchloomcast.core.CommandResult
import io.github.plasmabigscreensuite.couchloomcast.core.CommandBody
import io.github.plasmabigscreensuite.couchloomcast.core.Candidate
import io.github.plasmabigscreensuite.couchloomcast.core.Fixtures
import io.github.plasmabigscreensuite.couchloomcast.core.Media
import io.github.plasmabigscreensuite.couchloomcast.core.NowPlaying
import io.github.plasmabigscreensuite.couchloomcast.core.PlayerOption
import io.github.plasmabigscreensuite.couchloomcast.core.ResolveResponse
import io.github.plasmabigscreensuite.couchloomcast.core.Status
import io.github.plasmabigscreensuite.couchloomcast.core.WireJson
import io.github.plasmabigscreensuite.couchloomcast.ui.screens.ChooseLinkScreen
import io.github.plasmabigscreensuite.couchloomcast.ui.screens.ChooseTvScreen
import io.github.plasmabigscreensuite.couchloomcast.ui.screens.CommandStatusScreen
import io.github.plasmabigscreensuite.couchloomcast.ui.screens.DashboardScreen
import io.github.plasmabigscreensuite.couchloomcast.ui.screens.LinkEntryScreen
import io.github.plasmabigscreensuite.couchloomcast.ui.screens.NowPlayingCard
import io.github.plasmabigscreensuite.couchloomcast.ui.screens.OfflineScreen
import io.github.plasmabigscreensuite.couchloomcast.ui.screens.PendingCastLine
import io.github.plasmabigscreensuite.couchloomcast.ui.screens.PlayerOverrideScreen
import io.github.plasmabigscreensuite.couchloomcast.ui.screens.PreviewModel
import io.github.plasmabigscreensuite.couchloomcast.ui.screens.PreviewScreen
import io.github.plasmabigscreensuite.couchloomcast.ui.screens.ReadyInAppScreen
import io.github.plasmabigscreensuite.couchloomcast.ui.screens.RoomLine
import io.github.plasmabigscreensuite.couchloomcast.ui.screens.TvChoice
import io.github.plasmabigscreensuite.couchloomcast.ui.screens.statusLabel
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Dashboard, link entry, preview, TV and player choice, offline, ready and status screens. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = TALL)
class CastScreensTest {
    @get:Rule val rule = createComposeRule()

    private val room = RoomLine("Living Room TV", "Connected", true)
    private val np: NowPlaying = household.nowPlaying!!
    private val resolved: Candidate = WireJson.decodeFromJsonElement(ResolveResponse.serializer(), Fixtures.response("resolve.json")).candidates.single()
    private val alpine get() = np.media!!
    private val players = listOf(
        PlayerOption("vacuumtube", "VacuumTube", verified = true, default = true),
        PlayerOption("browser", "Web browser", note = "Open the YouTube page"),
    )

    private fun model(c: Candidate? = resolved, interrupt: String = "ask", loading: Boolean = false, problem: String? = null,
                      offline: Boolean = false, sending: Boolean = false, player: String? = "VacuumTube", startTimeOn: Boolean = true, ambiguous: Int = 0) =
        PreviewModel("Living Room TV", c, player, startTimeOn, interrupt, loading, problem, offline, sending, ambiguous)

    // ---- now playing card and dashboard ------------------------------------------------------------

    @Test fun dashboardShowsNowPlayingQuickActionsAndRecent() {
        val taps = mutableListOf<String>()
        val recent = household.history.filter { it.title != alpine.title }.take(1)
        rule.show {
            DashboardScreen(room, np, 0.27f, recent, recentSubtitle = { "${it.player}  ·  Today" },
                onRoom = { taps += "room" }, onHelp = { taps += "help" }, onNowPlaying = { taps += "open" }, onToggle = { taps += "toggle" },
                onLink = { taps += "link" }, onPhotos = { taps += "photos" }, onFile = { taps += "file" }, onViewAll = { taps += "all" },
                onReplay = { taps += "replay $it" }, onDest = { taps += "dest ${it.route}" })
        }
        rule.onNodeWithText("Now playing").assert(isLivePolite())
        rule.onNodeWithText("Alpine Light").assertIsDisplayed()
        rule.onNodeWithText("VacuumTube  ·  Alex", substring = true).assertIsDisplayed()
        rule.onNodeWithContentDescription("27 percent played").assertExists()
        rule.onNodeWithText("Italian summer").assertIsDisplayed()
        rule.onNodeWithText("Immich  ·  Today").assertIsDisplayed()
        rule.onNode(hasText("Living Room TV") and hasRole(Role.Button)).performClick()
        rule.onNodeWithContentDescription("Help").performClick()
        rule.onNodeWithContentDescription("Pause").performClick()
        rule.onNodeWithText("Alpine Light").performClick()
        listOf("Link", "Photos", "File").forEach { label ->
            val tile = rule.onNodeWithText(label)
            assertEquals("Send $label", tile.clickLabel())
            tile.performClick()
        }
        rule.onNodeWithText("View all").performClick()
        rule.onNodeWithContentDescription("Replay Italian summer").performClick()
        rule.onNodeWithText("Queue").performClick()
        assertEquals(listOf("room", "help", "toggle", "open", "link", "photos", "file", "all", "replay h2", "dest queue"), taps)
    }

    @Test fun dashboardWithNothingPlayingAndNoHistory() {
        rule.show { DashboardScreen(room, null, 0f, emptyList(), recentSubtitle = { "" }) }
        rule.onNodeWithText("Nothing on the TV yet").assertIsDisplayed()
        rule.onNodeWithText("Casts appear here when history is on for this TV.").assertIsDisplayed()
        rule.onNodeWithText("Home").assert(hasState("Selected"))
    }

    @Test fun dashboardHidesAPrivateSession() {
        rule.show { DashboardScreen(room, np.copy(private = true), 0f, emptyList(), recentSubtitle = { "" }) }
        rule.onNodeWithText("Nothing on the TV yet").assertIsDisplayed()
        rule.onNodeWithText("Alpine Light").assertDoesNotExist()
    }

    @Test fun nowPlayingCardToggleFollowsStatusAndCapabilities() {
        val taps = mutableListOf<String>()
        var shown by mutableStateOf(np.copy(status = Status.PAUSED))
        rule.show { NowPlayingCard(shown, 0.5f, onOpen = { taps += "open" }, onToggle = { taps += "toggle" }) }
        rule.onNodeWithText("Paused").assertIsDisplayed()
        rule.onNodeWithContentDescription("Play").performClick()
        assertEquals("Open controls", rule.onNode(hasText("Alpine Light")).clickLabel())
        // Paused without play: no toggle. Opening, no media, no duration: "Private" and no progress.
        shown = np.copy(status = Status.PAUSED, capabilities = listOf("pause"))
        rule.onNodeWithContentDescription("Play").assertDoesNotExist()
        shown = np.copy(status = Status.OPENING, media = null, duration = null, player = null, sender = null)
        rule.onNodeWithText("Opening…").assertIsDisplayed()
        rule.onNodeWithText("Private").assertIsDisplayed()
        rule.onNodeWithContentDescription("Pause").assertDoesNotExist()
        rule.onNodeWithContentDescription("0 percent played").assertDoesNotExist()
        shown = np.copy(capabilities = listOf("play"))
        rule.onNodeWithContentDescription("Pause").assertDoesNotExist()
        rule.onNodeWithText("Now playing").performClick()
        assertEquals(listOf("toggle", "open"), taps)
    }

    // ---- link entry and choose link -------------------------------------------------------------------

    @Test fun linkEntryTypesClearsPastesAndPreviews() {
        val previews = mutableListOf<String>()
        var clip: String? = "https://youtu.be/ALPINELIGHT?t=734"
        val taps = mutableListOf<String>()
        rule.show {
            LinkEntryScreen(room, onRoom = { taps += "room" }, onPaste = { clip }, onPreview = { previews += it }, onBack = { taps += "back" })
        }
        rule.onNodeWithText("Preview on phone").assertIsNotEnabled()
        rule.onNodeWithContentDescription("Clear").assertDoesNotExist()
        rule.onNode(hasSetTextAction()).performTextInput("https://example.org/a")
        rule.onNodeWithText("Preview on phone").assertIsEnabled().performClick()
        rule.onNode(hasSetTextAction()).performImeAction()
        rule.onNodeWithContentDescription("Clear").performClick()
        rule.onNodeWithText("Preview on phone").assertIsNotEnabled()
        // Go on an empty field does nothing.
        rule.onNode(hasSetTextAction()).performImeAction()
        rule.onNodeWithText("Paste from clipboard").performClick()
        rule.onNode(hasSetTextAction()).assert(hasText("https://youtu.be/ALPINELIGHT?t=734"))
        clip = null
        rule.onNodeWithText("Paste from clipboard").performClick()
        rule.onNodeWithText("Nothing to paste. Type or paste the link here instead.").assertIsDisplayed()
        clip = "https://example.org/b"
        rule.onNodeWithText("Paste from clipboard").performClick()
        rule.onNodeWithText("Nothing to paste. Type or paste the link here instead.").assertDoesNotExist()
        rule.onNodeWithText("Preview on phone").performClick()
        rule.onNode(hasText("Living Room TV") and hasRole(Role.Button)).performClick()
        rule.onNodeWithContentDescription("Back").performClick()
        assertEquals(listOf("https://example.org/a", "https://example.org/a", "https://example.org/b"), previews)
        assertEquals(listOf("room", "back"), taps)
    }

    @Test fun linkEntryStartsFromAnInitialLinkAndADeniedClipboard() {
        rule.show { LinkEntryScreen(room, initial = "https://example.org/x", clipboardDenied = true) }
        rule.onNode(hasSetTextAction()).assert(hasText("https://example.org/x"))
        rule.onNodeWithText("Nothing to paste. Type or paste the link here instead.").assertIsDisplayed()
        rule.onNodeWithText("Preview on phone").assertIsEnabled()
    }

    @Test fun chooseLinkPicksByIndex() {
        val picks = mutableListOf<Int>()
        var closed = 0
        rule.show { ChooseLinkScreen(listOf("https://a.example/1", "https://b.example/2"), onPick = { picks += it }, onClose = { closed++ }) }
        rule.onNodeWithText("The shared text has 2 links.").assertIsDisplayed()
        rule.onNodeWithText("https://b.example/2").performClick()
        rule.onNodeWithText("https://a.example/1").performClick()
        rule.onNodeWithContentDescription("Close").performClick()
        assertEquals(listOf(1, 0), picks)
        assertEquals(1, closed)
    }

    // ---- preview -----------------------------------------------------------------------------------------

    @Test fun previewWithAskAndQueueFromTheResolveFixture() {
        val taps = mutableListOf<String>()
        rule.show {
            PreviewScreen(model(), onClose = { taps += "close" }, onTv = { taps += "tv" }, onPlayer = { taps += "player" },
                onStartTime = { taps += "start $it" }, onAction = { taps += "action $it" })
        }
        rule.onNodeWithText("Alpine Light").assertIsDisplayed()
        rule.onNodeWithText("YouTube  ·  Nature documentary").assertIsDisplayed()
        rule.onNodeWithText("45:07").assertIsDisplayed()
        rule.onNodeWithText("Ask on TV").performClick()
        rule.onNodeWithText("Add to queue").performClick()
        rule.onNode(hasText("Living Room TV") and hasText("Cast to")).performClick()
        // One player: not clickable, no chevron.
        rule.onNode(hasText("VacuumTube") and hasText("Open with")).assertHasNoClickAction()
        rule.onNode(hasText("Start at 12:14") and hasText("Time included in the link")).assert(hasRole(Role.Switch)).performClick()
        rule.onNodeWithContentDescription("Close").performClick()
        assertEquals(listOf("action ask", "action queue", "tv", "start false", "close"), taps)
    }

    @Test fun previewPlayNowWithSeveralPlayersNotesAndAmbiguity() {
        val taps = mutableListOf<String>()
        val c = resolved.copy(players = players, actions = listOf("play_now", "ask"), startTimeSource = "progress", notes = listOf("Needs a sign-in on the TV."))
        rule.show { PreviewScreen(model(c, interrupt = "play_now", startTimeOn = false, ambiguous = 3), onPlayer = { taps += "player" }, onStartTime = { taps += "start $it" }, onAction = { taps += it }) }
        rule.onNodeWithText("Play now").performClick()
        rule.onNodeWithText("Add to queue").assertDoesNotExist()
        rule.onNodeWithText("3 possible matches; the TV will ask which one.").assertIsDisplayed()
        rule.onNodeWithText("Saved progress").assertIsDisplayed()
        rule.onNodeWithText("Needs a sign-in on the TV.").assertIsDisplayed()
        rule.onNode(hasText("VacuumTube") and hasText("Open with")).performClick()
        rule.onNode(hasText("Saved progress")).performClick()
        assertEquals(listOf("play_now", "player", "start true"), taps)
    }

    @Test fun previewSendingDisablesTheActions() {
        // A model built without a match count is not ambiguous.
        val m = PreviewModel("Living Room TV", resolved, "VacuumTube", true, "ask", false, null, false, true)
        assertEquals(0, m.ambiguous)
        rule.show { PreviewScreen(m) }
        rule.onNodeWithText("possible matches", substring = true).assertDoesNotExist()
        rule.onNodeWithText("Sending…").assertIsNotEnabled()
        rule.onNodeWithText("Add to queue").assertIsNotEnabled()
    }

    @Test fun previewQueueOnlyIsThePrimaryAction() {
        val taps = mutableListOf<String>()
        rule.show { PreviewScreen(model(resolved.copy(actions = listOf("queue")), player = null), onAction = { taps += it }) }
        rule.onNodeWithText("No compatible player").assertIsDisplayed()
        rule.onNodeWithText("Ask on TV").assertDoesNotExist()
        rule.onNodeWithText("Add to queue").performClick()
        assertEquals(listOf("queue"), taps)
    }

    @Test fun previewWithoutPermissionExplainsWhy() {
        rule.show { PreviewScreen(model(interrupt = "block")) }
        rule.onNodeWithText("This phone can’t send to Living Room TV. Someone at the TV can change that under Phone permissions.").assertIsDisplayed()
        rule.onNodeWithText("Add to queue").assertDoesNotExist()
    }

    /** The TV lists no action for it either, but that is no question of permission. */
    @Test fun previewWithoutAnAppSaysSo() {
        val c = resolved.copy(players = emptyList(), actions = emptyList())
        var m by mutableStateOf(model(c, interrupt = "play_now", player = null))
        rule.show { PreviewScreen(m) }
        fun saysSo() {
            rule.onNodeWithText("No installed app on Living Room TV can open this. Nothing was sent.").assertIsDisplayed()
            rule.onNodeWithText("Phone permissions", substring = true).assertDoesNotExist()
            for (action in listOf("Play now", "Ask on TV", "Add to queue")) rule.onNodeWithText(action).assertDoesNotExist()
        }
        saysSo()
        // Changing the permission would not help.
        m = model(c, interrupt = "block", player = null)
        saysSo()
        // With an app, no action does mean no permission.
        m = model(resolved.copy(actions = emptyList()), interrupt = "ask")
        rule.onNodeWithText("Phone permissions", substring = true).assertIsDisplayed()
        rule.onNodeWithText("No installed app", substring = true).assertDoesNotExist()
    }

    @Test fun previewOfALiveStreamHasNoStartTime() {
        val live = resolved.copy(media = alpine.copy(live = true, duration = null))
        rule.show { PreviewScreen(model(live)) }
        rule.onNodeWithText("Live").assertIsDisplayed()
        rule.onNodeWithText("Start at 12:14").assertDoesNotExist()
    }

    @Test fun previewLoading() {
        rule.mainClock.autoAdvance = false
        rule.show { PreviewScreen(model(c = null, loading = true)) }
        rule.mainClock.advanceTimeByFrame()
        rule.onNodeWithText("Checking where this will open…").assertExists()
        rule.onNodeWithText("Ask on TV").assertDoesNotExist()
    }

    @Test fun previewProblemKeepsWhatIsPlaying() {
        rule.show { PreviewScreen(model(problem = "This video is private.")) }
        rule.onNodeWithText("This video is private.").assertIsDisplayed()
        rule.onNodeWithText("Nothing was sent. What’s playing on Living Room TV keeps playing.").assertIsDisplayed()
        rule.onNodeWithText("Ask on TV").assertDoesNotExist()
        rule.onNodeWithText("Try again").assertDoesNotExist()
    }

    @Test fun previewNothingToCast() {
        rule.show { PreviewScreen(model(c = null)) }
        rule.onNodeWithText("This link can’t be cast.").assertIsDisplayed()
    }

    @Test fun previewOfflineOffersTryAgain() {
        val taps = mutableListOf<String>()
        rule.show { PreviewScreen(model(c = null, offline = true), onRetry = { taps += "retry" }) }
        rule.onNodeWithText("This link can’t be cast.").assertIsDisplayed()
        rule.onNodeWithText("Try again").performClick()
        assertEquals(listOf("retry"), taps)
    }

    // ---- choose TV and player override ----------------------------------------------------------------------

    @Test fun chooseTvMarksTheSelectedTv() {
        val taps = mutableListOf<String>()
        rule.show {
            ChooseTvScreen(listOf(TvChoice("tv-1", "Living Room TV", "Connected", selected = true, online = true),
                TvChoice("tv-2", "Bedroom TV", "Paired", selected = false, online = false)),
                onPick = { taps += it }, onPairAnother = { taps += "pair" }, onClose = { taps += "close" })
        }
        rule.onNodeWithContentDescription("Selected", useUnmergedTree = true).assertExists()
        rule.onNode(hasText("Living Room TV") and hasContentDescription("Selected")).assertExists()
        rule.onNodeWithText("Bedroom TV").performClick()
        rule.onNodeWithText("Living Room TV").performClick()
        rule.onNodeWithText("Pair another TV").performClick()
        rule.onNodeWithContentDescription("Close").performClick()
        assertEquals(listOf("tv-2", "tv-1", "pair", "close"), taps)
    }

    @Test fun playerOverrideSelectsRemembersAndUses() {
        val taps = mutableListOf<String>()
        val extra = players + PlayerOption("couchside", "Couchside", verified = true)
        var sel by mutableStateOf<String?>("vacuumtube")
        var remember by mutableStateOf(false)
        rule.show {
            PlayerOverrideScreen(alpine, "Living Room TV", extra, sel, remember, canRemember = true, typeLabel = "YouTube",
                onSelect = { sel = it; taps += "select $it" }, onRemember = { remember = it; taps += "remember $it" },
                onUse = { taps += "use" }, onBack = { taps += "back" })
        }
        rule.onNodeWithText("YouTube  ·  Living Room TV").assertIsDisplayed()
        rule.onNodeWithText("Current default").assertIsDisplayed()
        rule.onNodeWithText("Open the YouTube page").assertIsDisplayed()
        rule.onNodeWithText("Plays on the TV").assertIsDisplayed()
        rule.onNodeWithText("For YouTube on Living Room TV").assertIsDisplayed()
        rule.onNode(hasText("VacuumTube") and hasContentDescription("Selected")).assertExists()
        rule.onNodeWithText("Web browser").performClick()
        rule.onNode(hasText("Web browser") and hasContentDescription("Selected")).assertExists()
        rule.onNodeWithText("Use Web browser").performClick()
        rule.onNode(hasText("Always use this app")).assert(hasRole(Role.Switch)).performClick()
        rule.onNodeWithContentDescription("Back").performClick()
        assertEquals(listOf("select browser", "use", "remember true", "back"), taps)
    }

    @Test fun playerOverrideWithoutPermissionOrSelection() {
        val taps = mutableListOf<String>()
        val unverified = listOf(PlayerOption("browser", "Web browser"))
        rule.show { PlayerOverrideScreen(alpine.copy(source = null), "Living Room TV", unverified, null, remember = true, canRemember = false,
            typeLabel = "youtube_video", onRemember = { taps += "remember" }, onUse = { taps += "use" }) }
        rule.onNodeWithText("Opens the page; playback isn’t confirmed").assertIsDisplayed()
        rule.onNodeWithText("Someone at the TV can allow this phone to set defaults").assertIsDisplayed()
        rule.onNodeWithText("Use this app").assertIsNotEnabled().performClick()
        rule.onNode(hasText("Always use this app")).assertIsNotEnabled().performClick()
        assertEquals(emptyList<String>(), taps)
    }

    // ---- offline, ready, status ----------------------------------------------------------------------------

    @Test fun offlineWithAPendingCast() {
        val taps = mutableListOf<String>()
        rule.show {
            OfflineScreen("Living Room TV", PendingCastLine("Alpine Light", "fixture:alpine-light.jpg", "Not sent  ·  Start at 12:14"), checking = false,
                onRetry = { taps += "retry" }, onChooseTv = { taps += "choose" }, onClose = { taps += "close" })
        }
        rule.onNodeWithText("Living Room TV is offline").assert(isLivePolite())
        rule.onNodeWithText("Not sent  ·  Start at 12:14").assertIsDisplayed()
        rule.onNodeWithText("Reconnect to review your cast. We’ll wait for you to press Play.").assertIsDisplayed()
        rule.onNodeWithText("Try again").performClick()
        rule.onNodeWithText("Choose another TV").performClick()
        rule.onNodeWithContentDescription("Close").performClick()
        assertEquals(listOf("retry", "choose", "close"), taps)
    }

    @Test fun offlineWhileChecking() {
        rule.show { OfflineScreen("Living Room TV", null, checking = true) }
        rule.onNodeWithText("Checking…").assertIsNotEnabled()
        rule.onNodeWithText("Reconnect to review your cast. We’ll wait for you to press Play.").assertDoesNotExist()
    }

    @Test fun readyInAppForAMovie() {
        val taps = mutableListOf<String>()
        val movie = Media("movie", title = "The Crossing", subtitle = "2023  ·  Drama", artwork = "fixture:the-crossing-2023.jpg")
        rule.show { ReadyInAppScreen(movie, "Living Room TV", "Stremio TV", onRemote = { taps += "remote" }, onAnotherMatch = { taps += "match" }, onClose = { taps += "close" }) }
        rule.onNodeWithText("Movie details").assert(isHeading())
        rule.onNodeWithContentDescription("The Crossing poster").assertExists()
        rule.onNodeWithText("2023  ·  Drama").assertIsDisplayed()
        rule.onNodeWithText("Ready in Stremio TV").assertIsDisplayed()
        rule.onNodeWithText("Choose a source on Living Room TV to start the movie.").assertIsDisplayed()
        rule.onNodeWithText("Open remote").performClick()
        rule.onNodeWithText("Choose another match").performClick()
        rule.onNodeWithContentDescription("Close").performClick()
        assertEquals(listOf("remote", "match", "close"), taps)
    }

    @Test fun readyInAppForAnEpisodeOrSeries() {
        var kind by mutableStateOf("episode")
        rule.show { ReadyInAppScreen(Media(kind, title = "Pilot"), "Living Room TV", "Stremio TV") }
        rule.onNodeWithText("Episode details").assertIsDisplayed()
        rule.onNodeWithText("Choose a source on Living Room TV to start the episode.").assertIsDisplayed()
        rule.onNodeWithText("Choose another match").assertDoesNotExist()
        kind = "series"
        rule.onNodeWithText("Episode details").assertIsDisplayed()
    }

    private fun sent(status: String, detail: Detail? = null) = OutgoingCommand(CommandBody("c-1", "tv-1", "pv", action = "play_now", player = "stremio"),
        "Living Room TV", "Alpine Light", "fixture:alpine-light.jpg", OutgoingCommand.Phase.CONFIRMED, CommandResult("c-1", status, detail = detail), mapOf("stremio" to "Stremio TV"))

    @Test fun commandStatusWhileAwaitingOffersQueueAndCancel() {
        val taps = mutableListOf<String>()
        rule.show {
            CommandStatusScreen(sent(Status.AWAITING), onDone = { taps += "done" }, onQueueInstead = { taps += "queue" }, onCancel = { taps += "cancel" })
        }
        rule.onNodeWithText("Cast to Living Room TV").assert(isHeading())
        rule.onNodeWithText("Waiting for approval on the TV.").assertIsDisplayed()
        rule.onNodeWithText("Someone at the TV can play this now, queue it or decline.").assertIsDisplayed()
        rule.onNodeWithText("Add to queue instead").performClick()
        rule.onNodeWithText("Cancel request").performClick()
        rule.onNodeWithText("Done").assertDoesNotExist()
        rule.onNodeWithContentDescription("Close").performClick()
        assertEquals(listOf("queue", "cancel", "done"), taps)
    }

    @Test fun commandStatusFollowsTheCast() {
        var cmd by mutableStateOf(sent(Status.QUEUED))
        val taps = mutableListOf<String>()
        rule.show { CommandStatusScreen(cmd, onDone = { taps += "done" }, onShow = { taps += "show" }) }
        rule.onNodeWithText("It will play when its turn comes.").assertIsDisplayed()
        rule.onNodeWithText("Done").performClick()
        cmd = sent(Status.OPENING)
        rule.onNodeWithText("Opening in Stremio TV…").assertIsDisplayed()
        rule.onNodeWithText("It will play when its turn comes.").assertDoesNotExist()
        cmd = sent(Status.FAILED, Detail("player_missing", "Stremio TV is not installed"))
        rule.onNodeWithText("Couldn’t open on Living Room TV").assertIsDisplayed()
        rule.onNodeWithText("Stremio TV is not installed").assertIsDisplayed()
        rule.onNodeWithText("Try opening it again").assertDoesNotExist()
        cmd = sent(Status.PLAYING, Detail(partial = Partial("ui_not_opened", "Music is playing, but Couchside could not open.", "show")))
        rule.onNodeWithText("Music is playing, but Couchside could not open.").assertIsDisplayed()
        rule.onNodeWithText("Try opening it again").performClick()
        assertEquals(listOf("done", "show"), taps)
    }

    @Test fun aCastWithoutActionsIsInert() {
        var cmd by mutableStateOf(sent(Status.AWAITING))
        rule.show { CommandStatusScreen(cmd) }
        rule.onNodeWithText("Add to queue instead").performClick()
        rule.onNodeWithText("Cancel request").performClick()
        cmd = sent(Status.PLAYING, Detail(partial = Partial("x", "No screen", "show")))
        rule.onNodeWithText("Try opening it again").performClick()
        rule.onNodeWithText("Done").performClick()
        rule.onNodeWithText("No screen").assertIsDisplayed()
    }

    @Test fun statusLabels() {
        val expected = mapOf(
            Status.PLAYING to "Now playing", Status.PAUSED to "Paused", Status.READY to "Ready", Status.OPENING to "Opening…",
            Status.QUEUED to "Queued", Status.AWAITING to "Waiting for the TV", Status.ENDED to "Ended", Status.DECLINED to "Declined on the TV",
            Status.EXPIRED to "Expired", Status.CANCELED to "Canceled", Status.FAILED to "Couldn’t play", "mystery" to "mystery",
        )
        expected.forEach { (s, label) -> assertEquals(label, statusLabel(s)) }
    }
}
