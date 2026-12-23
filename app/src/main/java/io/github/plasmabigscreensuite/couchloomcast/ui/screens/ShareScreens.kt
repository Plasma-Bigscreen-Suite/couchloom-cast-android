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
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.Refresh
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
import io.github.plasmabigscreensuite.couchloomcast.core.CastProgress
import io.github.plasmabigscreensuite.couchloomcast.core.CastStage
import io.github.plasmabigscreensuite.couchloomcast.core.OutgoingCommand
import io.github.plasmabigscreensuite.couchloomcast.core.PendingShare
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
    /** A sentence under the heading: the reason, or what to do. */
    val note: String? = null,
    /** What was shared. */
    val line: String? = null,
    val source: String? = null,
    val artwork: String? = null,
    /** The choice buttons' words ([State.CHOOSE], [State.PICTURE_ONLY]). */
    val filesLabel: String = "",
) {
    enum class State {
        /** Nothing is sent yet: Cancel. */
        WORKING,
        /** The TV has it and is not done: Undo and Change. */
        PENDING,
        /** The outcome is being looked up; another cast now could double it. */
        CHECKING,
        /** On the TV: Undo and Change. */
        SENT,
        /** It plays, but its app isn't on the screen. */
        PARTIAL,
        /** Nothing was sent, or it is known not to have arrived: Try again. */
        RETRY,
        /** Nobody knows: the remote, no other try. */
        UNCONFIRMED,
        UNDONE, CANT_UNDO, FAILED, REFUSED, CHOOSE, PICTURE_ONLY,
    }
}

private fun stateOf(stage: CastStage): QuickShareModel.State = when (stage) {
    CastStage.CHECKING -> QuickShareModel.State.CHECKING
    CastStage.PARTIAL -> QuickShareModel.State.PARTIAL
    CastStage.NOT_RECEIVED -> QuickShareModel.State.RETRY
    CastStage.UNCONFIRMED -> QuickShareModel.State.UNCONFIRMED
    CastStage.ENDED, CastStage.CANCELED -> QuickShareModel.State.UNDONE
    CastStage.DECLINED, CastStage.EXPIRED, CastStage.FAILED -> QuickShareModel.State.FAILED
    else -> if (stage.pending) QuickShareModel.State.PENDING else QuickShareModel.State.SENT
}

private fun filesLabel(files: PendingShare.Files): String {
    val one = files.items.size == 1
    fun all(prefix: String) = files.items.all { it.mimeType?.startsWith(prefix) == true }
    val what = when {
        all("image/") -> if (one) "the picture" else "${files.items.size} pictures"
        all("video/") -> if (one) "the video" else "${files.items.size} videos"
        else -> if (one) "the file" else "${files.items.size} files"
    }
    return "Send $what"
}

/** The sheet's words for a quick share in [q], with the TV's latest word on it in [cmd]. */
fun quickShareModel(q: QuickShareUi, cmd: OutgoingCommand?): QuickShareModel {
    val tv = q.tvName ?: "your TV"
    val media = q.media
    val stage = cmd?.let(CastProgress::stage)
    fun m(state: QuickShareModel.State, heading: String, note: String? = null) =
        QuickShareModel(state, tv, heading, note, media?.let(QuickShareText::title) ?: q.url, media?.let { QuickShareText.source(it, cmd?.playerName) }, media?.artwork)
    // What happened to the cast also ends a sheet that said Undo is not possible while it was still opening.
    val sent = q.phase == QuickShareUi.Phase.SENT || (q.phase == QuickShareUi.Phase.CANT_UNDO && stage == CastStage.FAILED)
    if (sent && cmd != null && stage != null) {
        val heading = CastProgress.headline(cmd)
        val note = q.message?.takeIf { stage == CastStage.PARTIAL } ?: CastProgress.note(cmd) ?: "On $tv".takeIf { tv !in heading }
        val state = stateOf(stage)
        return if (state == QuickShareModel.State.PARTIAL && !CastProgress.canShow(cmd)) m(QuickShareModel.State.UNCONFIRMED, heading, note) else m(state, heading, note)
    }
    return when (q.phase) {
        QuickShareUi.Phase.CHOOSE -> QuickShareModel(QuickShareModel.State.CHOOSE, tv, "What do you want to cast?",
            "This share has a link and " + (if (q.files!!.items.size == 1) "a file." else "files."), q.url, filesLabel = filesLabel(q.files))
        QuickShareUi.Phase.PICTURE_ONLY -> QuickShareModel(QuickShareModel.State.PICTURE_ONLY, tv, "Only a picture was shared",
            "${q.app!!.title} didn’t give a link, so the TV can’t tell what to open. Copy the link in ${q.app.title}, then use Link in Couchloom Cast.",
            filesLabel = filesLabel(q.files!!))
        QuickShareUi.Phase.CONNECTING -> m(QuickShareModel.State.WORKING, "Connecting to $tv…")
        QuickShareUi.Phase.CHECKING -> m(QuickShareModel.State.WORKING, "Checking where this opens…")
        QuickShareUi.Phase.REVIEW -> m(QuickShareModel.State.WORKING, "Opening Couchloom Cast…")
        QuickShareUi.Phase.OFFLINE -> m(QuickShareModel.State.RETRY, "$tv didn’t answer", "Nothing was sent. Check that the TV is on and on the same network.")
        QuickShareUi.Phase.BLOCKED -> m(QuickShareModel.State.FAILED, "Can’t open this on $tv", q.message)
        QuickShareUi.Phase.REFUSED -> QuickShareModel(QuickShareModel.State.REFUSED, tv, "Nothing to send", q.message)
        QuickShareUi.Phase.UNDOING -> m(QuickShareModel.State.CHECKING, "Undoing…")
        QuickShareUi.Phase.UNDONE -> m(QuickShareModel.State.UNDONE, "Canceled on $tv", "Nothing plays from this share.")
        QuickShareUi.Phase.STOPPED -> m(QuickShareModel.State.UNDONE, "Stopped on $tv", "Playback stopped.")
        QuickShareUi.Phase.CANT_UNDO -> m(QuickShareModel.State.CANT_UNDO, "Can’t undo this one",
            q.message ?: "It’s already open or opening on $tv. Use the remote to go back.")
        QuickShareUi.Phase.SENDING, QuickShareUi.Phase.SENT -> m(QuickShareModel.State.CHECKING, "Sending to $tv…")
    }
}

/** What the sheet's buttons do. */
data class QuickShareActions(
    val onUndo: () -> Unit = {},
    val onChange: () -> Unit = {},
    val onRemote: () -> Unit = {},
    val onRetry: () -> Unit = {},
    val onShow: () -> Unit = {},
    val onLink: () -> Unit = {},
    val onFiles: () -> Unit = {},
    val onClose: () -> Unit = {},
)

/**
 * P25 Quick share: a sheet over the app the link came from. It follows the cast until the TV has it open
 * and offers what makes sense at each step; it never imitates the system share sheet.
 */
@Composable
fun QuickShareSheet(m: QuickShareModel, actions: QuickShareActions = QuickShareActions()) {
    val insets = screenInsets()
    Box(Modifier.fillMaxSize().background(Cc.Scrim)
        .clickable(interactionSource = null, indication = null, onClickLabel = "Close", onClick = actions.onClose)) {
        Column(
            Modifier.align(Alignment.BottomCenter).widthIn(max = 560.dp).fillMaxWidth()
                .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)).background(Cc.Canvas)
                .border(1.dp, Cc.Hairline, RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                // The sheet itself takes taps, so only the scrim closes it.
                .clickable(interactionSource = null, indication = null, onClick = {})
                .semantics { paneTitle = "Couchloom Cast" }
                .padding(bottom = insets.calculateBottomPadding() + 12.dp),
        ) {
            BrandHeader(onHelp = null, trailing = { IconAction(Icons.Outlined.Close, "Close", actions.onClose) })
            Column(Modifier.padding(horizontal = Cc.SideMargin)) {
                Row(Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }, verticalAlignment = Alignment.CenterVertically) {
                    SheetIcon(m.state)
                    Spacer(Modifier.width(14.dp))
                    Text(m.heading, style = MaterialTheme.typography.headlineSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                if (m.note != null) {
                    Spacer(Modifier.height(6.dp))
                    Text(m.note, style = MaterialTheme.typography.bodyLarge, color = Cc.Secondary)
                }
                if (m.line != null) {
                    Spacer(Modifier.height(8.dp))
                    Panel {
                        MediaRow(m.line, m.source, m.artwork, modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp))
                    }
                }
                Spacer(Modifier.height(18.dp))
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { SheetButtons(m, actions) }
            }
        }
    }
}

@Composable
private fun SheetIcon(state: QuickShareModel.State) = when (state) {
    QuickShareModel.State.WORKING, QuickShareModel.State.PENDING, QuickShareModel.State.CHECKING ->
        CircularProgressIndicator(Modifier.size(24.dp), color = Cc.Mint, strokeWidth = 3.dp)
    QuickShareModel.State.SENT, QuickShareModel.State.UNDONE -> Icon(Icons.Outlined.CheckCircle, null, Modifier.size(24.dp), tint = Cc.Mint)
    QuickShareModel.State.CHOOSE -> Icon(Icons.Outlined.Tv, null, Modifier.size(24.dp), tint = Cc.Mint)
    else -> Icon(Icons.Outlined.WarningAmber, null, Modifier.size(24.dp), tint = Cc.Warning)
}

@Composable
private fun SheetButtons(m: QuickShareModel, a: QuickShareActions) {
    when (m.state) {
        QuickShareModel.State.WORKING -> TextAction("Cancel", a.onClose)
        QuickShareModel.State.CHECKING -> TextAction("Close", a.onClose)
        QuickShareModel.State.PENDING, QuickShareModel.State.SENT -> Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            SecondaryButton("Undo", a.onUndo, Modifier.weight(1f), icon = Icons.AutoMirrored.Outlined.Undo)
            SecondaryButton("Change", a.onChange, Modifier.weight(1f), icon = Icons.Outlined.Edit)
        }
        QuickShareModel.State.PARTIAL -> {
            PrimaryButton("Try opening it again", a.onShow, icon = Icons.Outlined.Refresh)
            TextAction("Done", a.onClose)
        }
        QuickShareModel.State.RETRY -> {
            PrimaryButton("Try again", a.onRetry, icon = Icons.Outlined.Refresh)
            SecondaryButton("Change", a.onChange, icon = Icons.Outlined.Edit)
        }
        QuickShareModel.State.CANT_UNDO, QuickShareModel.State.UNCONFIRMED -> {
            PrimaryButton("Open remote", a.onRemote, icon = Icons.Outlined.SportsEsports)
            TextAction("Done", a.onClose)
        }
        QuickShareModel.State.FAILED -> {
            PrimaryButton("Change", a.onChange, icon = Icons.Outlined.Edit)
            TextAction("Done", a.onClose)
        }
        QuickShareModel.State.CHOOSE -> {
            PrimaryButton("Open the link", a.onLink, icon = Icons.Outlined.Link)
            SecondaryButton(m.filesLabel, a.onFiles, icon = Icons.Outlined.PhotoLibrary)
        }
        QuickShareModel.State.PICTURE_ONLY -> {
            PrimaryButton("Done", a.onClose)
            TextAction(m.filesLabel, a.onFiles)
        }
        else -> PrimaryButton("Done", a.onClose)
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
