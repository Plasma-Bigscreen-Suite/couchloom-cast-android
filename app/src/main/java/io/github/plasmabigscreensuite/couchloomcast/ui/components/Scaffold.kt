package io.github.plasmabigscreensuite.couchloomcast.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.dp
import io.github.plasmabigscreensuite.couchloomcast.ui.theme.Cc

/**
 * One layout for every phone screen: header, scrolling body with 20-unit side margins, optional
 * pinned actions in thumb reach, and the four-destination bar (hidden for focused tasks).
 *
 * The window is edge to edge, so Android does not resize it for the on-screen keyboard: without the bar the
 * body shrinks and the actions move up to stay above it. Screens with the bar have no text field, and must
 * not move behind a dialog that has one.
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
    CcBackground(tint = tint, glow = glow) {
        Column(
            Modifier.fillMaxSize()
                .padding(top = insets.calculateTopPadding(), start = insets.calculateStartPadding(dir), end = insets.calculateEndPadding(dir))
                // The bottom inset is laid out below the actions, so the keyboard adds only what is taller than it.
                .then(if (bottomBar == null) Modifier.consumeWindowInsets(PaddingValues(bottom = insets.calculateBottomPadding())).imePadding() else Modifier),
        ) {
            header()
            Column(
                Modifier.weight(1f).fillMaxWidth()
                    .then(if (scroll) Modifier.verticalScroll(rememberScrollState()) else Modifier)
                    .padding(horizontal = Cc.SideMargin),
                content = content,
            )
            if (footer != null) {
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = Cc.SideMargin).padding(top = 8.dp, bottom = if (bottomBar == null) 12.dp else 8.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    content = footer,
                )
            }
            if (bottomBar != null) BottomBar(bottomBar, onDest, insets.calculateBottomPadding())
            else Spacer(Modifier.height(insets.calculateBottomPadding()))
        }
    }
}
