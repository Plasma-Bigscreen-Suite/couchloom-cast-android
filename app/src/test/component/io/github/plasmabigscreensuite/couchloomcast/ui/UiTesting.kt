package io.github.plasmabigscreensuite.couchloomcast.ui

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.unit.dp
import io.github.plasmabigscreensuite.couchloomcast.core.Fixtures
import io.github.plasmabigscreensuite.couchloomcast.core.Snapshot
import io.github.plasmabigscreensuite.couchloomcast.ui.components.ImmediateArtwork
import io.github.plasmabigscreensuite.couchloomcast.ui.components.LocalFakeInsets
import io.github.plasmabigscreensuite.couchloomcast.ui.components.LocalImmediateArtwork
import io.github.plasmabigscreensuite.couchloomcast.ui.theme.CouchloomTheme

/** Screen tests run on a tall window so whole screens fit without scrolling. */
const val TALL = "w400dp-h2400dp-mdpi"

/** Every artwork ref gets the same small picture, so `Image` (with its description) is drawn. */
val anyArtwork = ImmediateArtwork { ImageBitmap(4, 4) }

/** Shows [content] the way the app does: theme, reference insets, synchronous artwork. */
fun ComposeContentTestRule.show(
    insets: PaddingValues? = PaddingValues(top = 24.dp, bottom = 24.dp),
    artwork: ImmediateArtwork? = anyArtwork,
    content: @Composable () -> Unit,
) = setContent {
    CompositionLocalProvider(LocalFakeInsets provides insets, LocalImmediateArtwork provides artwork) { CouchloomTheme(content) }
}

fun hasState(s: String) = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, s)
fun hasRole(r: Role) = SemanticsMatcher.expectValue(SemanticsProperties.Role, r)
fun isHeading() = SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)
fun isLivePolite() = SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)

/** The Material slider inside the node described as [description] (the description sits on its wrapper). */
fun ComposeContentTestRule.slider(description: String) = onNode(
    androidx.compose.ui.test.hasAnyAncestor(androidx.compose.ui.test.hasContentDescription(description)) and
        SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress),
)

/** Applies state changes made outside composition and draws one frame (for screens with endless spinners). */
fun ComposeContentTestRule.frame() {
    androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
    mainClock.advanceTimeByFrame()
}

/** Draws frames by hand and lets the main looper attach windows (dialogs) while the clock is paused. */
fun ComposeContentTestRule.settle() = repeat(3) {
    mainClock.advanceTimeByFrame()
    org.robolectric.shadows.ShadowLooper.idleMainLooper()
}

/** The accessibility label of a node's click action ("Choose a TV", "Send Link"). */
fun SemanticsNodeInteraction.clickLabel(): String? = fetchSemanticsNode().config.getOrNull(SemanticsActions.OnClick)?.label

/** The custom accessibility actions' labels, in order. */
fun SemanticsNodeInteraction.customActionLabels(): List<String> =
    fetchSemanticsNode().config.getOrNull(SemanticsActions.CustomActions)?.map { it.label } ?: emptyList()

/** Runs the custom accessibility action called [label]. */
fun SemanticsNodeInteraction.runCustomAction(label: String): Boolean =
    fetchSemanticsNode().config[SemanticsActions.CustomActions].first { it.label == label }.action()

val household: Snapshot get() = Fixtures.snapshot("household.json")
