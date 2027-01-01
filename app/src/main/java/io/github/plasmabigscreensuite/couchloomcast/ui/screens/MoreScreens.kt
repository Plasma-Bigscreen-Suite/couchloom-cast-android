package io.github.plasmabigscreensuite.couchloomcast.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material.icons.outlined.PowerSettingsNew
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Replay
import androidx.compose.material.icons.outlined.ScreenShare
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material.icons.outlined.Sensors
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.SmartDisplay
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material.icons.outlined.StopCircle
import androidx.compose.material.icons.outlined.Tv
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.plasmabigscreensuite.couchloomcast.core.HistoryGroups
import io.github.plasmabigscreensuite.couchloomcast.core.ImmichAlbumSummary
import io.github.plasmabigscreensuite.couchloomcast.core.MirrorDetails
import io.github.plasmabigscreensuite.couchloomcast.core.MirrorProfile
import io.github.plasmabigscreensuite.couchloomcast.core.PhotoItem
import io.github.plasmabigscreensuite.couchloomcast.core.StartTime
import io.github.plasmabigscreensuite.couchloomcast.ui.components.Artwork
import io.github.plasmabigscreensuite.couchloomcast.ui.components.Dest
import io.github.plasmabigscreensuite.couchloomcast.ui.components.HeroIcon
import io.github.plasmabigscreensuite.couchloomcast.ui.components.IconAction
import io.github.plasmabigscreensuite.couchloomcast.ui.components.InfoNote
import io.github.plasmabigscreensuite.couchloomcast.ui.components.MediaRow
import io.github.plasmabigscreensuite.couchloomcast.ui.components.NavIcon
import io.github.plasmabigscreensuite.couchloomcast.ui.components.Panel
import io.github.plasmabigscreensuite.couchloomcast.ui.components.PanelDivider
import io.github.plasmabigscreensuite.couchloomcast.ui.components.PanelRow
import io.github.plasmabigscreensuite.couchloomcast.ui.components.Pill
import io.github.plasmabigscreensuite.couchloomcast.ui.components.PrimaryButton
import io.github.plasmabigscreensuite.couchloomcast.ui.components.ProgressLine
import io.github.plasmabigscreensuite.couchloomcast.ui.components.RoomSelector
import io.github.plasmabigscreensuite.couchloomcast.ui.components.ScreenScaffold
import io.github.plasmabigscreensuite.couchloomcast.ui.components.SecondaryButton
import io.github.plasmabigscreensuite.couchloomcast.ui.components.SectionHeader
import io.github.plasmabigscreensuite.couchloomcast.ui.components.TextAction
import io.github.plasmabigscreensuite.couchloomcast.ui.components.TitleBar
import io.github.plasmabigscreensuite.couchloomcast.ui.components.ToggleRow
import io.github.plasmabigscreensuite.couchloomcast.mirror.audio.MirrorAudio
import io.github.plasmabigscreensuite.couchloomcast.ui.theme.Cc

/** P21 More / preferences. Only functions this platform supports. */
@Composable
fun MoreScreen(
    tvSummary: String,
    privateSession: Boolean,
    mediaControls: Boolean,
    nearbyDiscovery: Boolean,
    onTvs: () -> Unit = {},
    onHistory: () -> Unit = {},
    onMirror: () -> Unit = {},
    onPrivate: (Boolean) -> Unit = {},
    onMediaControls: (Boolean) -> Unit = {},
    onNearby: (Boolean) -> Unit = {},
    onSetup: () -> Unit = {},
    onSystemSettings: () -> Unit = {},
    onDest: (Dest) -> Unit = {},
    /** The installed version and update state; null hides the App updates row. */
    updateSummary: String? = null,
    onUpdates: () -> Unit = {},
    quickShare: Boolean = true,
    shareTvSummary: String? = null,
    onQuickShare: (Boolean) -> Unit = {},
    onShareTv: () -> Unit = {},
) {
    ScreenScaffold(header = {
        TitleBar("More", nav = null) { IconAction(Icons.Outlined.Settings, "App permissions in Android settings", onSystemSettings) }
    }, bottomBar = Dest.More, onDest = onDest) {
        Spacer(Modifier.height(14.dp))
        Panel {
            PanelRow("Your TVs", tvSummary, Icons.Outlined.Tv, onClick = onTvs)
            PanelDivider()
            PanelRow("Cast history", null, Icons.Outlined.History, onClick = onHistory)
            PanelDivider()
            PanelRow("Mirror screen", null, Icons.Outlined.ScreenShare, onClick = onMirror)
        }
        Spacer(Modifier.height(26.dp))
        SectionHeader("Privacy & controls", color = Cc.Secondary)
        Spacer(Modifier.height(8.dp))
        Panel {
            ToggleRow("Private session", "Keep new casts out of history", Icons.Outlined.VisibilityOff, privateSession, onPrivate)
            PanelDivider()
            ToggleRow("Media controls", "Show on the lock screen", Icons.Outlined.NotificationsActive, mediaControls, onMediaControls)
            PanelDivider()
            ToggleRow("Nearby discovery", "Find TVs on this network", Icons.Outlined.Sensors, nearbyDiscovery, onNearby)
        }
        Spacer(Modifier.height(26.dp))
        SharingSection(quickShare, shareTvSummary, onQuickShare, onShareTv)
        Spacer(Modifier.height(26.dp))
        SectionHeader(if (updateSummary != null) "Help & updates" else "Help", color = Cc.Secondary)
        Spacer(Modifier.height(8.dp))
        Panel {
            PanelRow("Phone setup & shortcuts", null, Icons.AutoMirrored.Outlined.MenuBook, onClick = onSetup)
            if (updateSummary != null) {
                PanelDivider()
                PanelRow("App updates", updateSummary, Icons.Outlined.SystemUpdate, onClick = onUpdates)
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

/** P11 Cast history: grouped by day; replay goes through P08; Clear all is confirmed by the caller. */
@Composable
fun HistoryScreen(
    groups: List<HistoryGroups.Group>,
    timeOf: (io.github.plasmabigscreensuite.couchloomcast.core.HistoryRow) -> String,
    privateSession: Boolean,
    historyAvailable: Boolean,
    onPrivate: (Boolean) -> Unit = {},
    onReplay: (String) -> Unit = {},
    onOptions: (String) -> Unit = {},
    onClearAll: () -> Unit = {},
    onBack: () -> Unit = {},
) {
    ScreenScaffold(header = {
        TitleBar("Cast history", NavIcon.Back, onBack) {
            if (groups.isNotEmpty()) Text("Clear all", style = MaterialTheme.typography.titleSmall, color = Cc.Mint,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button, onClick = onClearAll).padding(12.dp))
        }
    }) {
        Spacer(Modifier.height(14.dp))
        Panel { ToggleRow("Private session", "New casts won’t appear in history.", Icons.Outlined.VisibilityOff, privateSession, onPrivate) }
        Spacer(Modifier.height(12.dp))
        if (!historyAvailable) {
            Spacer(Modifier.height(20.dp))
            InfoNote("History is off on this TV. Someone at the TV can turn it on in TV preferences.", Icons.Outlined.Info)
        } else if (groups.isEmpty()) {
            Spacer(Modifier.height(20.dp))
            InfoNote("Nothing yet. Things you cast appear here.", Icons.Outlined.Info)
        }
        groups.forEachIndexed { i, g ->
            Spacer(Modifier.height(if (i == 0) 28.dp else 34.dp))
            SectionHeader(g.label, color = if (i == 0) Cc.Mint else Cc.Secondary)
            Spacer(Modifier.height(4.dp))
            g.rows.forEach { r ->
                MediaRow(r.title, listOfNotNull(r.player, timeOf(r)).joinToString("  ·  "), r.artwork, onClick = { onOptions(r.historyId) },
                    trailing = { IconAction(Icons.Outlined.Replay, "Replay ${r.title}", { onReplay(r.historyId) }, tint = Cc.Secondary) })
            }
        }
        Spacer(Modifier.height(40.dp))
        InfoNote("Tap a title for options. Replay opens a preview before sending it to the TV.", Icons.Outlined.Info)
        Spacer(Modifier.height(16.dp))
    }
}

data class TvRowModel(val tvId: String, val name: String, val status: String, val active: Boolean, val preferred: Boolean, val problem: Boolean)

/** P12 Your TVs. */
@Composable
fun YourTvsScreen(
    tvs: List<TvRowModel>,
    selected: TvRowModel?,
    wakeOnCast: Boolean,
    canWake: Boolean,
    onSelect: (String) -> Unit = {},
    onPlayers: () -> Unit = {},
    onWake: (Boolean) -> Unit = {},
    onPreferred: (Boolean) -> Unit = {},
    onForget: (String) -> Unit = {},
    onPair: () -> Unit = {},
    onBack: () -> Unit = {},
) {
    ScreenScaffold(header = { TitleBar("Your TVs", NavIcon.Back, onBack) { IconAction(Icons.Outlined.Add, "Pair another TV", onPair) } }, footer = {
        SecondaryButton("Pair another TV", onPair, icon = Icons.Outlined.Add)
    }) {
        Spacer(Modifier.height(24.dp))
        SectionHeader("Paired TVs")
        Spacer(Modifier.height(8.dp))
        Panel {
            tvs.forEachIndexed { i, t ->
                if (i > 0) PanelDivider()
                PanelRow(t.name, t.status, Icons.Outlined.Tv, titleColor = if (t.active) Cc.Mint else Cc.Text,
                    iconTint = if (t.problem) Cc.Warning else Cc.Secondary, onClick = { onSelect(t.tvId) }, chevron = !t.active, minHeight = 76.dp,
                    modifier = Modifier.semantics { this.selected = t.active },
                    trailing = if (t.active) { { Icon(Icons.Outlined.CheckCircle, "Selected", tint = Cc.Mint) } } else null)
            }
        }
        if (selected != null) {
            Spacer(Modifier.height(36.dp))
            SectionHeader(selected.name, color = Cc.Secondary)
            Spacer(Modifier.height(8.dp))
            Panel {
                PanelRow("Default players", null, Icons.Outlined.SmartDisplay, onClick = onPlayers)
                PanelDivider()
                ToggleRow("Wake TV when casting", if (canWake) "Switch to this HDMI input" else "Allowed from the TV under Phone permissions",
                    Icons.Outlined.PowerSettingsNew, wakeOnCast && canWake, onWake, enabled = canWake)
                PanelDivider()
                ToggleRow("Preferred TV", "Use for shortcuts", Icons.Outlined.StarOutline, selected.preferred, onPreferred)
            }
            Spacer(Modifier.height(8.dp))
            TextAction("Forget this TV", { onForget(selected.tvId) }, color = Cc.Warning)
        }
    }
}

/** Album list for the Immich picker. Read-only, receiver-proxied. */
@Composable
fun AlbumsScreen(albums: List<ImmichAlbumSummary>, loading: Boolean, error: String?, onOpen: (String) -> Unit, onBack: () -> Unit) {
    ScreenScaffold(header = { TitleBar("Photos", NavIcon.Back, onBack, subtitle = "Immich on your TV") }) {
        Spacer(Modifier.height(12.dp))
        when {
            loading -> Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Cc.Mint) }
            error == "forbidden" -> InfoNote("This phone can’t see albums on this TV. Someone at the TV can allow private albums under Phone permissions.",
                Icons.Outlined.Lock, tint = Cc.Warning)
            error != null -> InfoNote("Albums aren’t available right now. Check Immich in the TV’s Connections.", Icons.Outlined.WarningAmber, tint = Cc.Warning)
            albums.isEmpty() -> InfoNote("No albums shared with this TV.", Icons.Outlined.Info)
        }
        albums.forEach { a -> MediaRow(a.title, "${a.count} items", a.thumb, onClick = { onOpen(a.id) }) }
    }
}

/** P13 Immich picker. */
@Composable
fun ImmichPickerScreen(
    title: String,
    items: List<PhotoItem>,
    selected: Set<String>,
    live: Boolean,
    actionLabel: String?,
    onToggle: (String) -> Unit = {},
    onSelectAll: (Boolean) -> Unit = {},
    onLive: (Boolean) -> Unit = {},
    onSend: () -> Unit = {},
    onWholeAlbum: () -> Unit = {},
    onBack: () -> Unit = {},
) {
    val all = items.isNotEmpty() && selected.size == items.size
    ScreenScaffold(header = {
        TitleBar(title, NavIcon.Back, onBack, subtitle = "Immich  ·  ${items.size} items") {
            IconAction(Icons.Outlined.MoreVert, "Album options", onWholeAlbum)
        }
    }, footer = {
        PrimaryButton(actionLabel ?: "Choose photos to show", onSend, icon = Icons.Outlined.Tv, enabled = actionLabel != null)
        if (!all) TextAction("Show the whole album as a slideshow", onWholeAlbum)
    }) {
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Pill("Display only", Icons.Outlined.Visibility, bg = Cc.MintTint, fg = Cc.Mint, modifier = Modifier.semantics { contentDescription = "Display only. Nothing in Immich changes." })
            Spacer(Modifier.weight(1f))
            Text(if (all) "Select none" else "Select all", style = MaterialTheme.typography.titleSmall, color = Cc.Mint,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button) { onSelectAll(!all) }.padding(10.dp))
        }
        Spacer(Modifier.height(12.dp))
        items.chunked(3).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 8.dp)) {
                row.forEach { p ->
                    val sel = p.assetId in selected
                    val n = items.indexOf(p) + 1
                    Box(
                        Modifier.weight(1f).aspectRatio(1f).clip(RoundedCornerShape(10.dp))
                            .then(if (sel) Modifier.border(2.5.dp, Cc.Mint, RoundedCornerShape(10.dp)) else Modifier)
                            .clickable(role = Role.Checkbox) { onToggle(p.assetId) }
                            .semantics {
                                contentDescription = (if (p.kind == "video") "Video ${StartTime.format(p.duration)}" else "Photo") + " $n of ${items.size}"
                                this.selected = sel
                            },
                    ) {
                        Artwork(p.thumb, Modifier.fillMaxSize().padding(if (sel) 2.5.dp else 0.dp).clip(RoundedCornerShape(8.dp)))
                        Box(Modifier.align(Alignment.TopEnd).padding(8.dp).size(24.dp).clip(CircleShape)
                            .background(if (sel) Cc.Mint else Color(0x40000000)).border(1.5.dp, if (sel) Cc.Mint else Color.White.copy(alpha = 0.7f), CircleShape),
                            contentAlignment = Alignment.Center) {
                            if (sel) Icon(Icons.Filled.Check, null, Modifier.size(16.dp), tint = Cc.OnMint)
                        }
                        if (p.kind == "video") Pill(StartTime.format(p.duration), Icons.Filled.PlayArrow, fg = Cc.Text, modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp))
                    }
                }
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
        Spacer(Modifier.height(10.dp))
        ToggleRowFlat("Live album", if (all) "Show new items as they arrive" else "Only for the whole album", live && all, all, onLive)
        androidx.compose.material3.HorizontalDivider(color = Cc.Hairline)
        Spacer(Modifier.height(16.dp))
        InfoNote("Only the items you choose appear on TV. Your originals stay in Immich.", Icons.Outlined.VerifiedUser)
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun ToggleRowFlat(title: String, subtitle: String, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Box(Modifier.padding(horizontal = 0.dp)) {
        ToggleRow(title, subtitle, Icons.Outlined.Sensors, checked, onChange, enabled = enabled)
    }
}

data class TransferModel(
    val room: RoomLine,
    val name: String,
    val kind: String,
    val size: String,
    val percent: Int,
    val phase: String,
    val message: String?,
    val preview: String?,
    val duration: String?,
)

/** P15 Local transfer. */
@Composable
fun TransferScreen(
    m: TransferModel,
    onRoom: () -> Unit = {},
    onCancel: () -> Unit = {},
    onRetry: () -> Unit = {},
    onDone: () -> Unit = {},
    onBack: () -> Unit = {},
) {
    ScreenScaffold(header = { TitleBar("Send a file", NavIcon.Back, onBack) }, footer = {
        when (m.phase) {
            "failed" -> { PrimaryButton("Try again", onRetry, icon = Icons.Outlined.Refresh); SecondaryButton("Close", onDone) }
            "canceled" -> PrimaryButton("Done", onDone)
            "ready" -> PrimaryButton("Review on phone", onDone, icon = Icons.AutoMirrored.Outlined.ArrowForward)
            else -> SecondaryButton("Cancel transfer", onCancel, icon = Icons.Outlined.Close)
        }
    }) {
        Spacer(Modifier.height(10.dp))
        RoomSelector(m.room.name, m.room.status, m.room.online, onRoom)
        Spacer(Modifier.height(26.dp))
        Box(Modifier.fillMaxWidth().aspectRatio(1.56f).clip(RoundedCornerShape(20.dp))) {
            Artwork(m.preview, Modifier.fillMaxSize())
            if (m.duration != null) Pill(m.duration, Icons.Filled.PlayArrow, fg = Cc.Text, modifier = Modifier.align(Alignment.BottomEnd).padding(12.dp))
        }
        Spacer(Modifier.height(30.dp))
        Text(m.name, style = MaterialTheme.typography.headlineSmall.copy(fontSize = 24.sp))
        Spacer(Modifier.height(10.dp))
        Text("${m.kind}  ·  ${m.size}", style = MaterialTheme.typography.bodyMedium.copy(fontSize = 15.sp), color = Cc.Secondary)
        Spacer(Modifier.height(36.dp))
        val label = when (m.phase) {
            "preparing" -> "Preparing"
            "validating" -> "The TV is checking the file"
            "ready" -> "Ready on the TV"
            "failed" -> "Not sent"
            "canceled" -> "Canceled"
            else -> "Sending to TV"
        }
        Row(Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
            Text(label, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            if (m.phase == "sending" || m.phase == "validating") Text("${m.percent}%", style = MaterialTheme.typography.titleMedium, color = Cc.Mint)
        }
        Spacer(Modifier.height(16.dp))
        ProgressLine(m.percent / 100f, height = 6.dp, color = if (m.phase == "failed") Cc.Warning else Cc.Mint, track = Color(0xFF2A3640))
        if (m.message != null) {
            Spacer(Modifier.height(14.dp))
            InfoNote(m.message, Icons.Outlined.WarningAmber, tint = Cc.Warning, textColor = Cc.Text)
        }
        Spacer(Modifier.height(28.dp))
        InfoNote("The TV keeps a temporary copy for playback. Nothing is saved to Immich.", Icons.Outlined.Lock)
    }
}

/** P19 Screen mirroring. Continue invokes the real Android consent prompt, every time. */
@Composable
fun MirrorScreen(
    tvName: String,
    phase: String,
    message: String?,
    /** Live, while the TV shows something else. */
    waiting: Boolean = false,
    onContinue: () -> Unit = {},
    onStop: () -> Unit = {},
    onClose: () -> Unit = {},
    profile: MirrorProfile = MirrorProfile.AUTO,
    /** What the running session uses. */
    quality: String? = null,
    onQuality: () -> Unit = {},
    detailsOpen: Boolean = false,
    details: List<MirrorDetails.Section> = emptyList(),
    onDetails: (Boolean) -> Unit = {},
    audio: MirrorAudio.Switch = MirrorAudio.Switch(checked = false, enabled = true, text = MirrorAudio.OFFER),
    onAudio: (Boolean) -> Unit = {},
) {
    ScreenScaffold(header = { TitleBar("Mirror screen", NavIcon.Close, onClose) }, footer = {
        when (phase) {
            "live", "connecting" -> PrimaryButton("Stop mirroring", onStop, icon = Icons.Outlined.StopCircle)
            else -> PrimaryButton(if (phase == "failed") "Try again" else "Continue to Android", onContinue, icon = Icons.AutoMirrored.Outlined.ArrowForward)
        }
    }) {
        Spacer(Modifier.height(26.dp))
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { HeroIcon(Icons.Outlined.ScreenShare) }
        Spacer(Modifier.height(30.dp))
        Text(when (phase) { "live" -> if (waiting) "Waiting for $tvName" else "Mirroring to $tvName"; "connecting" -> "Connecting to $tvName…"; else -> "Mirror to $tvName" },
            style = MaterialTheme.typography.headlineSmall.copy(fontSize = 27.sp), textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth()
                .semantics { liveRegion = LiveRegionMode.Polite })
        Spacer(Modifier.height(14.dp))
        Text(if (waiting) "The TV is showing something else. Your screen comes back when Couchloom Cast is open on the TV again."
            else "Your phone screen will be visible to everyone watching the TV.", style = MaterialTheme.typography.bodyLarge, color = Cc.Secondary,
            textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(horizontal = 28.dp))
        if (message != null) {
            Spacer(Modifier.height(14.dp))
            InfoNote(message, Icons.Outlined.WarningAmber, tint = Cc.Warning, textColor = Cc.Text)
        }
        Spacer(Modifier.height(26.dp))
        Panel {
            MirrorQualityRow(profile, quality.takeIf { phase == "live" }, onQuality)
            PanelDivider()
            ToggleRow("Share device audio", audio.text, Icons.AutoMirrored.Outlined.VolumeUp, audio.checked, onAudio, enabled = audio.enabled)
        }
        if (audio.explainPermission) {
            Spacer(Modifier.height(12.dp))
            InfoNote(MirrorAudio.PERMISSION, Icons.Outlined.Info, Modifier.padding(horizontal = 16.dp))
        }
        Spacer(Modifier.height(16.dp))
        Panel {
            PanelRow("Hide private notifications", "Turn on Do Not Disturb first.", Icons.Outlined.NotificationsOff, chevron = false, minHeight = 74.dp)
            PanelDivider()
            PanelRow("Choose what to share", "Android will ask for permission.", Icons.Outlined.Devices, chevron = false, minHeight = 74.dp)
            PanelDivider()
            PanelRow("Stop at any time", "Use the phone or TV controls.", Icons.Outlined.StopCircle, chevron = false, minHeight = 74.dp)
        }
        if (phase == "live") {
            Spacer(Modifier.height(16.dp))
            MirrorDetailsPanel(detailsOpen, details, waiting, onDetails)
        }
        Spacer(Modifier.height(30.dp))
        Text("Some apps block screen sharing or audio.", style = MaterialTheme.typography.bodyMedium, color = Cc.Secondary,
            textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
    }
}

/** Phone setup & shortcuts: pinned shortcuts, GrapheneOS and permission notes. */
@Composable
fun SetupHelpScreen(
    version: String,
    pinSupported: Boolean,
    onPinRemote: () -> Unit = {},
    onPinLink: () -> Unit = {},
    onPinRoom: () -> Unit = {},
    onBack: () -> Unit = {},
) {
    ScreenScaffold(header = { TitleBar("Phone setup & shortcuts", NavIcon.Back, onBack) }) {
        Spacer(Modifier.height(12.dp))
        SectionHeader("Shortcuts")
        Spacer(Modifier.height(8.dp))
        if (pinSupported) Panel {
            PanelRow("Add Remote to home screen", null, Icons.Outlined.Add, onClick = onPinRemote)
            PanelDivider()
            PanelRow("Add Send a link to home screen", null, Icons.Outlined.Add, onClick = onPinLink)
            PanelDivider()
            PanelRow("Add your preferred TV", null, Icons.Outlined.Add, onClick = onPinRoom)
        } else InfoNote("Your launcher doesn’t support pinned shortcuts. Long-press the app icon for Remote and Send a link.", Icons.Outlined.Info)
        Spacer(Modifier.height(24.dp))
        SectionHeader("How it works")
        Spacer(Modifier.height(8.dp))
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            InfoNote("Share a link, photo or video from any app and choose Couchloom Cast. You always see a preview before anything is sent.", Icons.Outlined.Info)
            InfoNote("Pairing is approved on the TV. The TV’s identity is pinned, so this phone only talks to the TV you approved.", Icons.Outlined.VerifiedUser)
            InfoNote("Works without Google Play services. On GrapheneOS, keep the Network permission on for this app; Android may also ask for Nearby devices to find TVs.", Icons.Outlined.Sensors)
            InfoNote("If your Wi-Fi isolates devices, discovery can’t see the TV. Use Enter TV address with the address shown on the TV.", Icons.Outlined.WarningAmber)
        }
        Spacer(Modifier.height(24.dp))
        Text("Couchloom Cast $version", style = MaterialTheme.typography.bodySmall, color = Cc.Secondary)
        Spacer(Modifier.height(16.dp))
    }
}

/** Re-pair prompt after an identity change, and the revoked state. */
@Composable
fun TvTrustScreen(tvName: String, revoked: Boolean, onRepair: () -> Unit, onForget: () -> Unit, onClose: () -> Unit) {
    ScreenScaffold(header = { TitleBar(if (revoked) "Removed from TV" else "TV identity changed", NavIcon.Close, onClose) }, footer = {
        PrimaryButton("Pair again", onRepair)
        SecondaryButton("Forget $tvName", onForget)
    }) {
        Spacer(Modifier.height(40.dp))
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { HeroIcon(Icons.Outlined.WarningAmber, tint = Cc.Warning, ring = Color(0xFF2A2721)) }
        Spacer(Modifier.height(28.dp))
        Text(
            if (revoked) "$tvName removed this phone. Nothing more will be sent until you pair again and someone at the TV approves."
            else "$tvName answered with a different identity than the one you approved. This can happen after a reinstall or key rotation, or if another device is pretending to be your TV. Nothing was sent. Pair again and check the code on the TV.",
            style = MaterialTheme.typography.bodyLarge, color = Cc.Secondary, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(10.dp))
        Box(Modifier.fillMaxWidth().size(0.dp).width(0.dp))
    }
}

/** Source picker: phone media (system picker, no storage permission) is distinct from Immich on the TV. */
@Composable
fun SourcePickerScreen(pendingFiles: Int, onPhone: () -> Unit, onImmich: () -> Unit, onSendPending: () -> Unit, onBack: () -> Unit) {
    ScreenScaffold(header = { TitleBar("Photos and files", NavIcon.Back, onBack) }) {
        Spacer(Modifier.height(16.dp))
        if (pendingFiles > 0) {
            Panel(highlight = true) {
                PanelRow(if (pendingFiles == 1) "Send the shared item" else "Send the next of $pendingFiles shared items",
                    "A temporary copy goes to the TV for playback", Icons.Outlined.Tv, titleColor = Cc.Mint, iconTint = Cc.Mint, onClick = onSendPending)
            }
            Spacer(Modifier.height(16.dp))
        }
        Panel {
            PanelRow("From this phone", "Android’s photo picker. Only what you pick is shared.", Icons.Outlined.Devices, onClick = onPhone, minHeight = 76.dp)
            PanelDivider()
            PanelRow("From Immich on the TV", "Albums the TV can show. Nothing is uploaded.", Icons.Outlined.Visibility, onClick = onImmich, minHeight = 76.dp)
        }
    }
}
