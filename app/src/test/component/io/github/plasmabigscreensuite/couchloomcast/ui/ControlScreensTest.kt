package io.github.plasmabigscreensuite.couchloomcast.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyChild
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import io.github.plasmabigscreensuite.couchloomcast.core.Fixtures
import io.github.plasmabigscreensuite.couchloomcast.core.NowPlaying
import io.github.plasmabigscreensuite.couchloomcast.core.Photos
import io.github.plasmabigscreensuite.couchloomcast.core.QueueItem
import io.github.plasmabigscreensuite.couchloomcast.core.Status
import io.github.plasmabigscreensuite.couchloomcast.core.Volume
import io.github.plasmabigscreensuite.couchloomcast.ui.screens.MusicScreen
import io.github.plasmabigscreensuite.couchloomcast.ui.screens.PhotoControlsScreen
import io.github.plasmabigscreensuite.couchloomcast.ui.screens.QueueScreen
import io.github.plasmabigscreensuite.couchloomcast.ui.screens.RemoteModel
import io.github.plasmabigscreensuite.couchloomcast.ui.screens.RemoteScreen
import io.github.plasmabigscreensuite.couchloomcast.ui.screens.RoomLine
import io.github.plasmabigscreensuite.couchloomcast.ui.screens.VolumePanel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Remote, volume, shared queue, music and photo controls. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = TALL)
class ControlScreensTest {
    @get:Rule val rule = createComposeRule()

    private val room = RoomLine("Living Room TV", "Connected", true)
    private val np: NowPlaying = household.nowPlaying!!
    private val music: NowPlaying = Fixtures.snapshot("music.json").nowPlaying!!
    private val photos: Photos = Fixtures.snapshot("photos.json").photos!!
    private val queue: List<QueueItem> = household.queue.items
    private val calls = mutableListOf<String>()
    private val control: (String, Double?) -> Unit = { a, v -> calls += if (v == null) a else "$a ${"%.1f".format(v)}" }

    private fun remote(np: NowPlaying? = this.np, position: Double? = 734.0, canRemote: Boolean = true, textEnabled: Boolean = true,
                       tvPower: String = "on", canWake: Boolean = false) = RemoteModel(room, np, position, canRemote, textEnabled, tvPower, canWake)

    // ---- remote ------------------------------------------------------------------------------------------

    @Test fun remoteSendsKeysTextPowerAndPlayback() {
        val keys = mutableListOf<String>()
        rule.show {
            RemoteScreen(remote(), onRoom = { calls += "room" }, onKey = { keys += it }, onControl = control, onText = { calls += "text" },
                onPower = { calls += "power" }, onNowPlaying = { calls += "open" }, onDest = { calls += "dest ${it.route}" })
        }
        rule.onNode(hasText("Remote") and isHeading()).assertExists()
        rule.onNodeWithText("12:14  /  45:07").assertIsDisplayed()
        listOf("Up", "Down", "Left", "Right", "OK", "Back", "Home").forEach { rule.onNodeWithContentDescription(it).assertIsEnabled().performClick() }
        assertEquals(listOf("up", "down", "left", "right", "ok", "back", "home"), keys)
        rule.onNodeWithContentDescription("Type on TV").performClick()
        rule.onNodeWithContentDescription("TV power").performClick()
        rule.onNodeWithContentDescription("Back 10 seconds").performClick()
        rule.onNodeWithContentDescription("Pause").performClick()
        rule.onNodeWithContentDescription("Forward 10 seconds").performClick()
        rule.onNodeWithContentDescription("Mute").performClick()
        rule.onNode(hasText("Alpine Light") and hasRole(Role.Button)).performClick()
        rule.onNode(hasText("Living Room TV") and hasRole(Role.Button)).performClick()
        rule.onNodeWithText("Queue").performClick()
        assertEquals(listOf("text", "power", "seek_by -10.0", "pause", "seek_by 10.0", "mute", "open", "room", "dest queue"), calls)
    }

    @Test fun remoteMenuOffersWhatTheTvSupports() {
        var model by mutableStateOf(remote(np.copy(capabilities = listOf("play", "pause", "stop", "next")), tvPower = "standby", canWake = true))
        rule.show { RemoteScreen(model, onControl = control, onPower = { calls += "power" }) }
        fun pick(item: String) {
            rule.onNodeWithContentDescription("More remote options").performClick()
            rule.onNodeWithText(item).performClick()
            rule.onNodeWithText(item).assertDoesNotExist()
        }
        pick("Stop"); pick("Next"); pick("Mute"); pick("Turn TV on")
        model = remote(np.copy(volume = Volume("step", muted = true)), tvPower = "standby", canWake = false)
        rule.onNodeWithContentDescription("More remote options").performClick()
        rule.onNodeWithText("Turn TV on").assertDoesNotExist()
        rule.onNodeWithText("Next").assertDoesNotExist()
        rule.onNodeWithText("Unmute").performClick()
        assertEquals(listOf("stop", "next", "mute", "power", "unmute"), calls)
    }

    @Test fun remoteMenuIsEmptyWithNothingPlaying() {
        rule.show { RemoteScreen(remote(np = null), onControl = control) }
        rule.onNodeWithContentDescription("More remote options").performClick()
        listOf("Stop", "Next", "Mute", "Unmute", "Turn TV on").forEach { rule.onNodeWithText(it).assertDoesNotExist() }
        rule.onNodeWithContentDescription("Pause").assertDoesNotExist()
        rule.onNodeWithContentDescription("Volume on Living Room TV").assertDoesNotExist()
    }

    @Test fun remoteWithoutPermissionDisablesTheKeys() {
        val keys = mutableListOf<String>()
        rule.show { RemoteScreen(remote(canRemote = false, textEnabled = false), onKey = { keys += it }) }
        rule.onNodeWithText("Remote control isn’t allowed for this phone.", substring = true).assertIsDisplayed()
        listOf("Up", "OK", "Back", "Home").forEach { rule.onNodeWithContentDescription(it).assertIsNotEnabled().performClick() }
        rule.onNodeWithContentDescription("Typing is available when the TV shows a text field").assertIsNotEnabled()
        assertTrue(keys.isEmpty())
    }

    @Test fun remoteNowPlayingWithoutPositionShowsTheStatusAndPlay() {
        rule.show {
            RemoteScreen(remote(np.copy(status = Status.PAUSED, media = np.media!!.copy(live = true)), position = null), onControl = control)
        }
        rule.onNodeWithText("Paused").assertIsDisplayed()
        rule.onNodeWithContentDescription("Back 10 seconds").assertDoesNotExist()
        rule.onNodeWithContentDescription("Play").performClick()
        assertEquals(listOf("play"), calls)
    }

    @Test fun remoteWithoutMediaOrToggle() {
        rule.show { RemoteScreen(remote(np.copy(media = null, capabilities = listOf("pause"), status = Status.PAUSED, volume = null))) }
        rule.onNodeWithText("Alpine Light").assertDoesNotExist()
        rule.onNodeWithContentDescription("Play").assertDoesNotExist()
        rule.onNodeWithContentDescription("Back 10 seconds").assertDoesNotExist()
    }

    // ---- volume ------------------------------------------------------------------------------------------

    @Test fun absoluteVolumeSlidesAndMutes() {
        var shown by mutableStateOf(np)
        rule.show { VolumePanel(shown, control) }
        rule.onNodeWithText("36").assertIsDisplayed()
        rule.slider("Volume on Living Room TV").performSemanticsAction(SemanticsActions.SetProgress) { it(0.5f) }
        rule.onNodeWithText("50").assertIsDisplayed()
        rule.onNodeWithContentDescription("Mute").performClick()
        shown = np.copy(volume = Volume("absolute", level = null, muted = true))
        rule.onNodeWithContentDescription("Volume on the TV").assertExists()
        rule.onNodeWithText("0").assertIsDisplayed()
        rule.onNodeWithContentDescription("Unmute").performClick()
        assertEquals(listOf("volume_set 0.5", "mute", "unmute"), calls)
    }

    @Test fun stepVolumeHasButtonsAndNoPercentage() {
        var shown by mutableStateOf(np.copy(volume = Volume("step", target = "Soundbar")))
        rule.show { VolumePanel(shown, control) }
        rule.onNodeWithText("Soundbar").assertIsDisplayed()
        rule.onNodeWithText("Step volume").assertIsDisplayed()
        rule.onNodeWithContentDescription("Volume down").performClick()
        rule.onNodeWithContentDescription("Mute").performClick()
        rule.onNodeWithContentDescription("Volume up").performClick()
        shown = np.copy(volume = Volume("step", muted = true))
        rule.onNodeWithText("Volume").assertIsDisplayed()
        rule.onNodeWithText("Muted").assertIsDisplayed()
        rule.onNodeWithContentDescription("Unmute").performClick()
        assertEquals(listOf("volume_down", "mute", "volume_up", "unmute"), calls)
    }

    @Test fun noVolumeControlsWithoutAVolumeOrModeNone() {
        var shown by mutableStateOf(np.copy(volume = Volume("none")))
        rule.show { VolumePanel(shown, control) }
        rule.onNodeWithContentDescription("Mute").assertDoesNotExist()
        shown = np.copy(volume = null)
        rule.onNodeWithContentDescription("Volume up").assertDoesNotExist()
    }

    // ---- queue --------------------------------------------------------------------------------------------

    @Test fun queueListsItemsWithAccessibleMoves() {
        rule.show {
            QueueScreen("Living Room TV", 3, np, 0.27f, queue, null, null, onToggle = { calls += "toggle" }, onNowPlaying = { calls += "open" },
                onMoveUp = { calls += "up $it" }, onMoveDown = { calls += "down $it" }, onRemove = { calls += "remove $it" },
                onRetry = { calls += "retry $it" }, onAddLink = { calls += "link" }, onPeople = { calls += "people" }, onDest = { calls += "dest ${it.route}" })
        }
        rule.onNodeWithText("Living Room TV  ·  3 people").assertIsDisplayed()
        rule.onNodeWithText("3 items").assertIsDisplayed()
        val first = rule.onNode(hasText("Violet Hour") and hasState("Position 1 of 3"))
        assertEquals(listOf("Move down", "Remove"), first.customActionLabels())
        val middle = rule.onNode(hasText("Coast by Rail") and hasState("Position 2 of 3"))
        assertEquals(listOf("Move up", "Move down", "Remove"), middle.customActionLabels())
        middle.runCustomAction("Move up"); middle.runCustomAction("Move down"); middle.runCustomAction("Remove")
        val last = rule.onNode(hasText("Into the blue") and hasState("Position 3 of 3"))
        assertEquals(listOf("Move up", "Remove"), last.customActionLabels())
        rule.onNodeWithText("3:47").assertIsDisplayed()
        rule.onNodeWithContentDescription("Pause").performClick()
        rule.onNodeWithText("Alpine Light").performClick()
        rule.onNodeWithText("Add a link").performClick()
        rule.onNodeWithContentDescription("Who added what").performClick()
        rule.onNodeWithText("Remote").performClick()
        assertEquals(listOf("up i-coast", "down i-coast", "remove i-coast", "toggle", "open", "link", "people", "dest remote"), calls)
    }

    @Test fun queueItemMenuMovesRemovesAndRetries() {
        val items = queue.take(2).mapIndexed { i, q -> if (i == 1) q.copy(can = q.can + "retry") else q }
        rule.show {
            QueueScreen("Living Room TV", 1, null, 0f, items, null, null,
                onMoveUp = { calls += "up $it" }, onMoveDown = { calls += "down $it" }, onRemove = { calls += "remove $it" }, onRetry = { calls += "retry $it" })
        }
        rule.onNodeWithText("Living Room TV  ·  1 person").assertIsDisplayed()
        fun pick(title: String, item: String) {
            rule.onNodeWithContentDescription("Options for $title").performClick()
            rule.onNodeWithText(item).performClick()
        }
        pick("Violet Hour", "Move down")
        pick("Violet Hour", "Remove from queue")
        pick("Coast by Rail", "Move up")
        pick("Coast by Rail", "Retry")
        rule.onNode(hasText("Coast by Rail")).runCustomAction("Retry")
        assertEquals(listOf("down i-violet", "remove i-violet", "up i-coast", "retry i-coast", "retry i-coast"), calls)
    }

    @Test fun queueItemOfSomeoneElseOnlySaysWhoAddedIt() {
        val theirs = queue[0].copy(can = emptyList(), media = queue[0].media.copy(duration = null, live = true))
        val anonymous = queue[1].copy(can = emptyList(), sender = null, player = null, media = queue[1].media.copy(duration = null))
        rule.show { QueueScreen("Living Room TV", 2, np.copy(private = true), 0f, listOf(theirs, anonymous), null, "The queue changed on the TV.") }
        rule.onNode(isLivePolite() and hasAnyChild(hasText("The queue changed on the TV."))).assertExists()
        rule.onNodeWithText("Alpine Light").assertDoesNotExist()
        rule.onNodeWithText("Live").assertIsDisplayed()
        assertEquals(emptyList<String>(), rule.onNode(hasText("Violet Hour")).customActionLabels())
        rule.onNodeWithContentDescription("Options for Violet Hour").performClick()
        rule.onNodeWithText("Added by Maya").assertIsNotEnabled()
        rule.onNodeWithText("Added by Maya").performClick()
        rule.onNodeWithContentDescription("Options for Coast by Rail").performClick()
        rule.onNodeWithText("Added by someone else").assertIsNotEnabled()
    }

    @Test fun queueShowsAPendingMoveAndAnEmptyQueue() {
        var items by mutableStateOf(queue.take(1))
        rule.show { QueueScreen("Living Room TV", 0, null, 0f, items, pendingItemId = "i-violet", notice = null) }
        rule.onNodeWithText("1 item").assertIsDisplayed()
        rule.onNode(hasText("Violet Hour") and hasState("Moving, waiting for the TV")).assertExists()
        rule.onNodeWithText("Moving…").assertIsDisplayed()
        items = emptyList()
        rule.onNodeWithText("Nothing queued. Share something and choose Add to queue.").assertIsDisplayed()
        rule.onNodeWithText("0 items").assertIsDisplayed()
    }

    @Test fun dragAfterLongPressDropsAtTheNewIndex() {
        val drops = mutableListOf<String>()
        rule.show { QueueScreen("Living Room TV", 3, null, 0f, queue, null, null, onMoveTo = { id, to -> drops += "$id $to" }) }
        val row = rule.onNode(hasText("Violet Hour") and hasState("Position 1 of 3"))
        row.performTouchInput { down(Offset(10f, height / 2f)) }
        rule.mainClock.advanceTimeBy(1_000)
        row.performTouchInput { moveBy(Offset(0f, 90f)); moveBy(Offset(0f, 90f)) }
        rule.mainClock.advanceTimeBy(100)
        row.performTouchInput { up() }
        // A short drag that ends where it started drops nothing.
        val coast = rule.onNode(hasText("Coast by Rail"))
        coast.performTouchInput { down(Offset(10f, height / 2f)) }
        rule.mainClock.advanceTimeBy(1_000)
        coast.performTouchInput { moveBy(Offset(0f, 10f)); up() }
        assertEquals(listOf("i-violet 2"), drops)
    }

    // ---- music --------------------------------------------------------------------------------------------

    @Test fun musicControlsFollowTheCapabilities() {
        val taps = mutableListOf<String>()
        rule.show { MusicScreen("Living Room TV", music, 60.0, onControl = control, onQueue = { taps += "queue" }, onClose = { taps += "close" }) }
        rule.onNodeWithText("Now playing").assert(isHeading())
        rule.onNodeWithText("Living Room TV  ·  Couchside").assertIsDisplayed()
        rule.onNodeWithContentDescription("Album art").assertExists()
        rule.onNodeWithText("Violet Hour").assertIsDisplayed()
        rule.onNodeWithText("1:00").assertIsDisplayed()
        rule.onNodeWithText("3:47").assertIsDisplayed()
        rule.onNodeWithText("Playing on Living Room speaker").assertIsDisplayed()
        listOf("Shuffle", "Previous", "Pause", "Next", "Repeat").forEach { rule.onNodeWithContentDescription(it).performClick() }
        rule.slider("Seek").performSemanticsAction(SemanticsActions.SetProgress) { it(0.5f) }
        rule.onNodeWithText("1:53").assertIsDisplayed()
        rule.slider("Volume on Living Room speaker").performSemanticsAction(SemanticsActions.SetProgress) { it(0.5f) }
        rule.onNodeWithContentDescription("Queue").performClick()
        rule.onNodeWithContentDescription("More").performClick()
        rule.onNodeWithContentDescription("Minimize").performClick()
        assertEquals(listOf("shuffle", "previous", "pause", "next", "repeat", "seek 113.5", "volume_set 0.5"), calls)
        assertEquals(listOf("queue", "queue", "close"), taps)
    }

    @Test fun musicWithoutSeekOrExtrasShowsProgressAndStepVolume() {
        val plain = music.copy(status = Status.PAUSED, capabilities = listOf("pause"), player = null, volume = Volume("step"))
        rule.show { MusicScreen("Living Room TV", plain, null, onControl = control) }
        rule.onNodeWithText("Living Room TV  ·  ").assertIsDisplayed()
        rule.onNodeWithContentDescription("Seek").assertDoesNotExist()
        rule.onNodeWithText("0:00").assertIsDisplayed()
        listOf("Shuffle", "Previous", "Next", "Repeat").forEach { rule.onNodeWithContentDescription(it).assertDoesNotExist() }
        rule.onNodeWithContentDescription("Play").assertIsNotEnabled()
        rule.onNodeWithContentDescription("Volume up").performClick()
        rule.onNodeWithText("Playing on", substring = true).assertDoesNotExist()
        assertEquals(listOf("volume_up"), calls)
    }

    @Test fun musicWithoutDurationMediaOrVolume() {
        var shown by mutableStateOf(music.copy(duration = null, media = null, volume = null))
        rule.show { MusicScreen("Living Room TV", shown, 10.0, onControl = control) }
        rule.onNodeWithContentDescription("Seek").assertDoesNotExist()
        rule.onNodeWithContentDescription("Pause").performClick()
        shown = music.copy(duration = 0.0, volume = Volume("absolute", level = null, target = null))
        rule.onNodeWithContentDescription("Seek").assertDoesNotExist()
        rule.onNodeWithContentDescription("Volume on Living Room TV").assertExists()
        rule.onNodeWithText("Playing on", substring = true).assertDoesNotExist()
        shown = music.copy(volume = Volume("none", target = "Kitchen"))
        rule.onNodeWithText("Playing on Kitchen").assertIsDisplayed()
        assertEquals(listOf("pause"), calls)
    }

    // ---- photos -------------------------------------------------------------------------------------------

    @Test fun aSlideMayLastAFractionOfASecond() {
        rule.show { PhotoControlsScreen("Living Room TV", photos.copy(options = photos.options.copy(duration = 2.5)), showLocation = true, onControl = { _, _ -> }, onOptions = {}, onClose = {}) }
        rule.onNodeWithText("Slideshow  ·  2.5 seconds  ·  Crossfade").assertExists()
    }

    @Test fun photoControlsDescribeNavigateAndPlay() {
        val taps = mutableListOf<String>()
        val ctl: (String, Int?) -> Unit = { a, i -> calls += listOfNotNull(a, i?.toString()).joinToString(" ") }
        rule.show { PhotoControlsScreen("Living Room TV", photos, showLocation = true, onControl = ctl, onOptions = { taps += "options" }, onClose = { taps += "close" }) }
        rule.onNodeWithText("Italian summer").assert(isHeading())
        rule.onNodeWithText("Living Room TV  ·  Immich").assertIsDisplayed()
        rule.onNodeWithText("Riomaggiore").assertIsDisplayed()
        val photo = rule.onNodeWithContentDescription("Photo 4 of 9, Riomaggiore")
        assertEquals(listOf("Next photo", "Previous photo"), photo.customActionLabels())
        photo.runCustomAction("Next photo"); photo.runCustomAction("Previous photo")
        photo.performTouchInput { swipeLeft() }
        photo.performTouchInput { swipeRight() }
        photo.performTouchInput { swipeLeft(startX = centerX, endX = centerX - 20f) }
        rule.onNodeWithText("4 of 9").assertIsDisplayed()
        // Thumbnails 2..6 around the current photo.
        rule.onAllNodes(androidx.compose.ui.test.hasClickAction()).fetchSemanticsNodes().mapNotNull {
            it.config.getOrNull(SemanticsActions.OnClick)?.label?.takeIf { l -> l.startsWith("Show photo") }
        }.let { assertEquals((2..6).map { n -> "Show photo $n" }, it) }
        rule.onNode(hasClickLabel("Show photo 6")).performClick()
        rule.onNodeWithContentDescription("Previous photo").performClick()
        rule.onNodeWithContentDescription("Pause slideshow").performClick()
        rule.onNodeWithContentDescription("Next photo").performClick()
        rule.onNodeWithText("Slideshow  ·  8 seconds  ·  Crossfade").performClick()
        rule.onNodeWithContentDescription("Slideshow options").performClick()
        rule.onNodeWithContentDescription("Minimize").performClick()
        assertEquals(listOf("next", "previous", "next", "previous", "goto 5", "previous", "pause", "next"), calls)
        assertEquals(listOf("options", "options", "close"), taps)
    }

    @Test fun photoControlsOnAVideoWithoutLocation() {
        rule.show { PhotoControlsScreen("Living Room TV", photos.copy(index = 5, playing = false), showLocation = false, onControl = { a, _ -> calls += a }) }
        rule.onNodeWithContentDescription("Photo 6 of 9").assertExists()
        rule.onNodeWithText("0:24").assertIsDisplayed()
        rule.onNodeWithText("Monterosso").assertDoesNotExist()
        rule.onNodeWithContentDescription("Play slideshow").performClick()
        assertEquals(listOf("play"), calls)
    }

    @Test fun photoControlsWithoutAlbumOrItems() {
        rule.show { PhotoControlsScreen("Living Room TV", Photos(), showLocation = true) }
        rule.onNodeWithText("Photos").assert(isHeading())
        rule.onNodeWithContentDescription("Photo 1 of 0").assertExists()
        rule.onNodeWithText("1 of 0").assertIsDisplayed()
    }

    private fun hasClickLabel(label: String) = androidx.compose.ui.test.SemanticsMatcher("click label $label") {
        it.config.getOrNull(SemanticsActions.OnClick)?.label == label
    }
}
