package io.github.plasmabigscreensuite.couchloomcast.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.plasmabigscreensuite.couchloomcast.ui.theme.Cc

/**
 * One layout for every phone screen: header, scrolling body with 20-unit side margins, optional
 * pinned actions in thumb reach, and the four-destination bar (hidden for focused tasks).
 *
 * The window is edge to edge, so Android does not resize it for the on-screen keyboard: without the bar the
 * body shrinks and the actions move up to stay above it. Screens with the bar have no text field, and must
 * not move behind a dialog that has one.
 *
 * On a phone on its side the keyboard can leave less than the header, a field and an action need. The header and
 * the actions then scroll with the body, so the field being typed in gets the room and nothing is out of reach.
 */
@Composable
fun ScreenScaffold(
    header: @Composable () -> Unit,
    bottomBar: Dest? = null,
    onDest: (Dest) -> Unit = {},
    tint: Color = Color(0xFF16303A),
    glow: androidx.compose.ui.graphics.Brush? = null,
    scroll: Boolean = true,
    footer: (@Composable ColumnScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val insets = screenInsets()
    val dir = LocalLayoutDirection.current
    val cramped = bottomBar == null && scroll && keyboardLeavesLessThan(PINNED_MIN, insets.calculateTopPadding())
    val actions: @Composable () -> Unit = {
        if (footer != null) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = Cc.SideMargin).padding(top = 8.dp, bottom = if (bottomBar == null) 12.dp else 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                content = footer,
            )
        }
    }
    CcBackground(tint = tint, glow = glow) {
        Column(
            Modifier.fillMaxSize()
                .padding(top = insets.calculateTopPadding(), start = insets.calculateStartPadding(dir), end = insets.calculateEndPadding(dir))
                // The bottom inset is laid out below the actions, so the keyboard adds only what is taller than it.
                .then(if (bottomBar == null) Modifier.consumeWindowInsets(PaddingValues(bottom = insets.calculateBottomPadding())).imePadding() else Modifier),
        ) {
            if (!cramped) header()
            Column(Modifier.weight(1f).fillMaxWidth().then(if (scroll) Modifier.verticalScroll(rememberScrollState()) else Modifier)) {
                // The body keeps its place in the composition, so the field keeps its focus and the keyboard.
                if (cramped) header()
                Column(Modifier.fillMaxWidth().then(if (scroll) Modifier else Modifier.weight(1f)).padding(horizontal = Cc.SideMargin), content = content)
                if (cramped) actions()
            }
            if (!cramped) actions()
            if (bottomBar != null) BottomBar(bottomBar, onDest, insets.calculateBottomPadding())
            else Spacer(Modifier.height(insets.calculateBottomPadding()))
        }
    }
}

/** The title bar (60), one action with its margins (72) and a text field (64), rounded up. */
private val PINNED_MIN = 200.dp

/** True while the keyboard leaves less than [height] of the window below [top]. */
@Composable
private fun keyboardLeavesLessThan(height: Dp, top: Dp): Boolean {
    val ime = WindowInsets.ime
    val density = LocalDensity.current
    val window = LocalWindowInfo.current
    // Derived: the keyboard moves on every frame of its animation, the answer changes once.
    return remember(ime, density, window, height, top) {
        derivedStateOf {
            val keyboard = ime.getBottom(density)
            keyboard > 0 && with(density) { window.containerSize.height - keyboard < (top + height).toPx() }
        }
    }.value
}
