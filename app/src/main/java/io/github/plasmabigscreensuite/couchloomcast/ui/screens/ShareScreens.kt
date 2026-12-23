package io.github.plasmabigscreensuite.couchloomcast.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.SportsEsports
import androidx.compose.material.icons.outlined.Tv
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.plasmabigscreensuite.couchloomcast.app.QuickShareUi
import io.github.plasmabigscreensuite.couchloomcast.core.OutgoingCommand
import io.github.plasmabigscreensuite.couchloomcast.core.QuickShareText
import io.github.plasmabigscreensuite.couchloomcast.ui.components.BrandHeader
import io.github.plasmabigscreensuite.couchloomcast.ui.components.IconAction
import io.github.plasmabigscreensuite.couchloomcast.ui.components.InfoNote
import io.github.plasmabigscreensuite.couchloomcast.ui.components.MediaRow
import io.github.plasmabigscreensuite.couchloomcast.ui.components.NavIcon
import io.github.plasmabigscreensuite.couchloomcast.ui.components.Panel
import io.github.plasmabigscreensuite.couchloomcast.ui.components.PanelDivider
import io.github.plasmabigscreensuite.couchloomcast.ui.components.PanelRow
import io.github.plasmabigscreensuite.couchloomcast.ui.components.PrimaryButton
import io.github.plasmabigscreensuite.couchloomcast.ui.components.ScreenScaffold
import io.github.plasmabigscreensuite.couchloomcast.ui.components.SecondaryButton
import io.github.plasmabigscreensuite.couchloomcast.ui.components.SectionHeader
import io.github.plasmabigscreensuite.couchloomcast.ui.components.TextAction
import io.github.plasmabigscreensuite.couchloomcast.ui.components.TitleBar
import io.github.plasmabigscreensuite.couchloomcast.ui.components.ToggleRow
import io.github.plasmabigscreensuite.couchloomcast.ui.components.screenInsets
import io.github.plasmabigscreensuite.couchloomcast.ui.theme.Cc

/** What the quick-share sheet shows. */
data class QuickShareModel(
    val state: State,
    val tvName: String,
    val heading: String,
    val line: String? = null,
    val source: String? = null,
    val artwork: String? = null,
) {
    enum class State { WORKING, SENT, UNDONE, CANT_UNDO, FAILED, REFUSED }
}

/** The sheet's words for a quick share in [q], with the TV's latest word on it in [cmd]. */
fun quickShareModel(q: QuickShareUi, cmd: OutgoingCommand?): QuickShareModel {
    val tv = q.tvName ?: "your TV"
    val media = q.media
    val title = media?.let(QuickShareText::title) ?: q.url
    val line = QuickShareText.line(cmd?.result?.status, q.action ?: "play_now", title, q.playerName ?: tv, tv, cmd?.result?.detail?.message)
    fun m(state: QuickShareModel.State, heading: String, text: String? = line, source: String? = media?.source) =
        QuickShareModel(state, tv, heading, text, source, media?.artwork)
    return when (q.phase) {
        QuickShareUi.Phase.CONNECTING, QuickShareUi.Phase.CHECKING -> m(QuickShareModel.State.WORKING,
            if (q.phase == QuickShareUi.Phase.CONNECTING) "Connecting to $tv…" else "Checking where this opens…", q.url, null)
        QuickShareUi.Phase.SENDING -> m(QuickShareModel.State.WORKING, "Sending to $tv…")
        QuickShareUi.Phase.SENT -> m(QuickShareModel.State.SENT, "Sent to $tv")
        QuickShareUi.Phase.UNDOING -> m(QuickShareModel.State.WORKING, "Undoing…")
        QuickShareUi.Phase.UNDONE -> m(QuickShareModel.State.UNDONE, "Canceled on $tv", title, "Nothing plays from this share.")
        QuickShareUi.Phase.STOPPED -> m(QuickShareModel.State.UNDONE, "Stopped on $tv", title, "Playback stopped.")
        QuickShareUi.Phase.CANT_UNDO -> m(QuickShareModel.State.CANT_UNDO, "Can’t undo this one", title,
            q.message ?: "It’s already open on $tv. Use the remote to go back.")
        QuickShareUi.Phase.FAILED -> m(QuickShareModel.State.FAILED, "Not played on $tv", title, q.message ?: "The TV refused it.")
        QuickShareUi.Phase.REFUSED -> QuickShareModel(QuickShareModel.State.REFUSED, tv, "Nothing to send", q.message)
        QuickShareUi.Phase.REVIEW -> m(QuickShareModel.State.WORKING, "Opening Couchloom Cast…", q.url, null)
    }
}

/**
 * P25 Quick share: a sheet over the app the link came from. It says where the link went and offers
 * Undo and Change; it never imitates the system share sheet.
 */
@Composable
fun QuickShareSheet(
    m: QuickShareModel,
    onUndo: () -> Unit = {},
    onChange: () -> Unit = {},
    onRemote: () -> Unit = {},
    onCancel: () -> Unit = {},
    onDone: () -> Unit = {},
) {
    val insets = screenInsets()
    Box(Modifier.fillMaxSize().background(Cc.Scrim)
        .clickable(interactionSource = null, indication = null, onClickLabel = "Close", onClick = onDone)) {
        Column(
            Modifier.align(Alignment.BottomCenter).widthIn(max = 560.dp).fillMaxWidth()
                .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)).background(Cc.Canvas)
                .border(1.dp, Cc.Hairline, RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                // The sheet itself takes taps, so only the scrim closes it.
                .clickable(interactionSource = null, indication = null, onClick = {})
                .semantics { paneTitle = "Couchloom Cast" }
                .padding(bottom = insets.calculateBottomPadding() + 12.dp),
        ) {
            BrandHeader(onHelp = null, trailing = { IconAction(Icons.Outlined.Close, "Close", onDone) })
            Column(Modifier.padding(horizontal = Cc.SideMargin)) {
                Row(Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }, verticalAlignment = Alignment.CenterVertically) {
                    when (m.state) {
                        QuickShareModel.State.WORKING -> CircularProgressIndicator(Modifier.size(24.dp), color = Cc.Mint, strokeWidth = 3.dp)
                        QuickShareModel.State.FAILED, QuickShareModel.State.REFUSED, QuickShareModel.State.CANT_UNDO ->
                            Icon(Icons.Outlined.WarningAmber, null, Modifier.size(24.dp), tint = Cc.Warning)
                        else -> Icon(Icons.Outlined.CheckCircle, null, Modifier.size(24.dp), tint = Cc.Mint)
                    }
                    Spacer(Modifier.width(14.dp))
                    Text(m.heading, style = MaterialTheme.typography.headlineSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                if (m.line != null) {
                    Spacer(Modifier.height(8.dp))
                    Panel {
                        MediaRow(m.line, m.source, m.artwork, modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp))
                    }
                }
                Spacer(Modifier.height(18.dp))
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    when (m.state) {
                        QuickShareModel.State.WORKING -> TextAction("Cancel", onCancel)
                        QuickShareModel.State.SENT -> Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            SecondaryButton("Undo", onUndo, Modifier.weight(1f), icon = Icons.AutoMirrored.Outlined.Undo)
                            SecondaryButton("Change", onChange, Modifier.weight(1f), icon = Icons.Outlined.Edit)
                        }
                        QuickShareModel.State.CANT_UNDO -> {
                            PrimaryButton("Open remote", onRemote, icon = Icons.Outlined.SportsEsports)
                            TextAction("Done", onDone)
                        }
                        QuickShareModel.State.FAILED -> {
                            PrimaryButton("Change", onChange, icon = Icons.Outlined.Edit)
                            TextAction("Done", onDone)
                        }
                        else -> PrimaryButton("Done", onDone)
                    }
                }
            }
        }
    }
}

/** P27 Default TV for sharing: where shared links go when several TVs are paired. */
@Composable
fun ShareTvScreen(tvs: List<TvChoice>, askEachTime: Boolean, onPick: (String?) -> Unit = {}, onBack: () -> Unit = {}) {
    ScreenScaffold(header = { TitleBar("Default TV for sharing", NavIcon.Back, onBack) }) {
        Spacer(Modifier.height(12.dp))
        Text("Links you share go straight to this TV when there’s nothing to choose.", style = MaterialTheme.typography.bodyLarge, color = Cc.Secondary)
        Spacer(Modifier.height(18.dp))
        Panel {
            ChoiceRow("Ask each time", "Open the preview to pick a TV", askEachTime) { onPick(null) }
            tvs.forEach { t ->
                PanelDivider()
                ChoiceRow(t.name, t.status, t.selected) { onPick(t.tvId) }
            }
        }
        Spacer(Modifier.height(18.dp))
        InfoNote("A TV you pick in the share sheet’s top row is always used for that share.", Icons.Outlined.Info)
    }
}

@Composable
internal fun ChoiceRow(title: String, subtitle: String, selected: Boolean, icon: ImageVector = Icons.Outlined.Tv, onClick: () -> Unit) =
    PanelRow(title, subtitle, icon, titleColor = if (selected) Cc.Mint else Cc.Text, iconTint = if (selected) Cc.Mint else Cc.Secondary,
        onClick = onClick, chevron = false,
        trailing = { Icon(if (selected) Icons.Outlined.CheckCircle else Icons.Outlined.RadioButtonUnchecked, if (selected) "Selected" else null,
            tint = if (selected) Cc.Mint else Cc.Secondary) })

/** The Sharing section of More (P21): quick share and, with several TVs, the default TV. */
@Composable
fun SharingSection(quickShare: Boolean, shareTvSummary: String?, onQuickShare: (Boolean) -> Unit, onShareTv: () -> Unit) {
    SectionHeader("Sharing", color = Cc.Secondary)
    Spacer(Modifier.height(8.dp))
    Panel {
        ToggleRow("Quick share", "Send shared links straight to the TV when there’s nothing to choose",
            Icons.Outlined.Bolt, quickShare, onQuickShare)
        if (shareTvSummary != null) {
            PanelDivider()
            PanelRow("Default TV for sharing", shareTvSummary, Icons.Outlined.Tv, onClick = onShareTv)
        }
    }
}
