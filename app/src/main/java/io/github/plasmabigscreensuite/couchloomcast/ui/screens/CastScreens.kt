package io.github.plasmabigscreensuite.couchloomcast.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.automirrored.outlined.PlaylistAdd
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.InsertDriveFile
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Replay
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SmartDisplay
import androidx.compose.material.icons.outlined.SportsEsports
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.Tv
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material.icons.outlined.WifiOff
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.plasmabigscreensuite.couchloomcast.core.ActionLabels
import io.github.plasmabigscreensuite.couchloomcast.core.Candidate
import io.github.plasmabigscreensuite.couchloomcast.core.CastProgress
import io.github.plasmabigscreensuite.couchloomcast.core.CastStage
import io.github.plasmabigscreensuite.couchloomcast.core.QuickShareText
import io.github.plasmabigscreensuite.couchloomcast.core.OutgoingCommand
import io.github.plasmabigscreensuite.couchloomcast.core.HistoryRow
import io.github.plasmabigscreensuite.couchloomcast.core.Media
import io.github.plasmabigscreensuite.couchloomcast.core.NowPlaying
import io.github.plasmabigscreensuite.couchloomcast.core.PlayerOption
import io.github.plasmabigscreensuite.couchloomcast.core.StartTime
import io.github.plasmabigscreensuite.couchloomcast.core.Status
import io.github.plasmabigscreensuite.couchloomcast.ui.components.Artwork
import io.github.plasmabigscreensuite.couchloomcast.ui.components.BrandHeader
import io.github.plasmabigscreensuite.couchloomcast.ui.components.CcSwitch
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
import io.github.plasmabigscreensuite.couchloomcast.ui.components.RoundButton
import io.github.plasmabigscreensuite.couchloomcast.ui.components.ScreenScaffold
import io.github.plasmabigscreensuite.couchloomcast.ui.components.SecondaryButton
import io.github.plasmabigscreensuite.couchloomcast.ui.components.SectionHeader
import io.github.plasmabigscreensuite.couchloomcast.ui.components.TextAction
import io.github.plasmabigscreensuite.couchloomcast.ui.components.TitleBar
import io.github.plasmabigscreensuite.couchloomcast.ui.theme.Cc

/** A room line for headers and selectors. */
data class RoomLine(val name: String, val status: String, val online: Boolean)

fun statusLabel(s: String): String = when (s) {
    Status.PLAYING -> "Now playing"
    Status.PAUSED -> "Paused"
    Status.READY -> "Ready"
    Status.OPENING -> "Opening…"
    Status.QUEUED -> "Queued"
    Status.AWAITING -> "Waiting for the TV"
    Status.ENDED -> "Ended"
    Status.DECLINED -> "Declined on the TV"
    Status.EXPIRED -> "Expired"
    Status.CANCELED -> "Canceled"
    Status.FAILED -> "Couldn’t play"
    else -> s
}

/** Large media card used on P05 and P10. Only a confirmed `playing` status shows "Now playing". */
@Composable
fun NowPlayingCard(np: NowPlaying, fraction: Float, onOpen: () -> Unit, onToggle: () -> Unit, modifier: Modifier = Modifier, height: Int = 208) {
    val media = np.media
    val playing = np.status == Status.PLAYING
    val canToggle = (playing && "pause" in np.capabilities) || (np.status == Status.PAUSED && "play" in np.capabilities)
    Box(
        modifier.fillMaxWidth().height(height.dp).clip(RoundedCornerShape(20.dp))
            .clickable(onClickLabel = "Open controls", role = Role.Button, onClick = onOpen),
    ) {
        Artwork(media?.artwork, Modifier.fillMaxSize())
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color(0x330C1118), 0.45f to Color(0x100C1118), 1f to Color(0xE60C1118))))
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to Color(0x990C1118), 0.6f to Color.Transparent)))
        Pill(statusLabel(np.status), if (playing) Icons.Outlined.GraphicEq else null, fg = if (playing) Cc.Mint else Cc.Text,
            modifier = Modifier.padding(start = 14.dp, top = 14.dp).semantics { liveRegion = LiveRegionMode.Polite })
        Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(start = 18.dp, end = 18.dp, bottom = 18.dp)) {
            Row(verticalAlignment = Alignment.Bottom) {
                Column(Modifier.weight(1f)) {
                    Text(media?.title ?: "Private", style = MaterialTheme.typography.headlineMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(listOfNotNull(np.player?.name, np.sender?.name).joinToString("  ·  "), style = MaterialTheme.typography.bodyLarge,
                        color = Cc.Text.copy(alpha = 0.92f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (canToggle) {
                    Spacer(Modifier.width(12.dp))
                    RoundButton(if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, if (playing) "Pause" else "Play",
                        onToggle, size = 50.dp, primary = true, iconSize = 28.dp)
                }
            }
            if (np.duration != null) {
                Spacer(Modifier.height(14.dp))
                ProgressLine(fraction, Modifier.semantics { contentDescription = "${(fraction * 100).toInt()} percent played" })
            }
        }
    }
}

/** P05 Dashboard. */
@Composable
fun DashboardScreen(
    room: RoomLine,
    nowPlaying: NowPlaying?,
    fraction: Float,
    recent: List<HistoryRow>,
    recentSubtitle: (HistoryRow) -> String,
    onRoom: () -> Unit = {},
    onHelp: () -> Unit = {},
    onNowPlaying: () -> Unit = {},
    onToggle: () -> Unit = {},
    onLink: () -> Unit = {},
    onPhotos: () -> Unit = {},
    onFile: () -> Unit = {},
    onViewAll: () -> Unit = {},
    onReplay: (String) -> Unit = {},
    onDest: (Dest) -> Unit = {},
    /** The assistant's tile; null when the TV has none to offer. */
    mic: (@Composable (Modifier) -> Unit)? = null,
) {
    ScreenScaffold(header = { BrandHeader(onHelp) }, bottomBar = Dest.Home, onDest = onDest) {
        Spacer(Modifier.height(10.dp))
        RoomSelector(room.name, room.status, room.online, onRoom)
        Spacer(Modifier.height(20.dp))
        if (nowPlaying != null && !nowPlaying.private) NowPlayingCard(nowPlaying, fraction, onNowPlaying, onToggle)
        else Panel {
            Column(Modifier.padding(20.dp)) {
                Text("Nothing on the TV yet", style = MaterialTheme.typography.titleMedium)
                Text("Share a link from any app, or pick photos or a file below.", style = MaterialTheme.typography.bodyMedium, color = Cc.Secondary)
            }
        }
        Spacer(Modifier.height(28.dp))
        SectionHeader("Send to TV")
        // Four words side by side fit up to here.
        val largeText = LocalDensity.current.fontScale > 1.3f
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            QuickTile("Link", Icons.Outlined.Link, onLink, Modifier.weight(1f))
            QuickTile("Photos", Icons.Outlined.PhotoLibrary, onPhotos, Modifier.weight(1f))
            QuickTile("File", Icons.Outlined.InsertDriveFile, onFile, Modifier.weight(1f))
            if (!largeText) mic?.invoke(Modifier.weight(1f))
        }
        if (largeText && mic != null) { Spacer(Modifier.height(10.dp)); mic(Modifier.fillMaxWidth()) }
        Spacer(Modifier.height(30.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Recent casts", style = MaterialTheme.typography.headlineSmall.copy(fontSize = 21.sp), modifier = Modifier.weight(1f))
            Text("View all", style = MaterialTheme.typography.titleSmall, color = Cc.Mint,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button, onClick = onViewAll).padding(8.dp))
        }
        Spacer(Modifier.height(8.dp))
        if (recent.isEmpty()) Text("Casts appear here when history is on for this TV.", style = MaterialTheme.typography.bodyMedium, color = Cc.Secondary)
        recent.forEach { r ->
            MediaRow(r.title, recentSubtitle(r), r.artwork, trailing = { IconAction(Icons.Outlined.Replay, "Replay ${r.title}", { onReplay(r.historyId) }, tint = Cc.Secondary) })
        }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun QuickTile(label: String, icon: ImageVector, onClick: () -> Unit, modifier: Modifier) {
    Column(
        modifier.heightIn(min = 88.dp).clip(RoundedCornerShape(18.dp)).background(Cc.Raised).border(1.dp, Cc.Hairline, RoundedCornerShape(18.dp))
            .clickable(onClickLabel = "Send $label", role = Role.Button, onClick = onClick).padding(vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        Icon(icon, null, Modifier.size(26.dp), tint = Cc.Mint)
        Spacer(Modifier.height(8.dp))
        Text(label, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold))
    }
}

/** Send a link from inside the app (the Dashboard's Link action). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LinkEntryScreen(
    room: RoomLine,
    initial: String = "",
    clipboardDenied: Boolean = false,
    onRoom: () -> Unit = {},
    onPaste: () -> String? = { null },
    onPreview: (String) -> Unit = {},
    onBack: () -> Unit = {},
) {
    var text by rememberSaveable { mutableStateOf(initial) }
    var pasteFailed by rememberSaveable { mutableStateOf(clipboardDenied) }
    // On a phone on its side, two actions above the keyboard would leave no room for the field.
    val cramped = WindowInsets.isImeVisible && LocalWindowInfo.current.containerDpSize.height < 480.dp
    ScreenScaffold(header = { TitleBar("Send a link", NavIcon.Back, onBack) }, footer = {
        PrimaryButton("Preview on phone", { onPreview(text) }, icon = Icons.AutoMirrored.Outlined.ArrowForward, enabled = text.isNotBlank())
        if (!cramped) TextAction("Paste from clipboard", { val p = onPaste(); if (p != null) { text = p; pasteFailed = false } else pasteFailed = true },
            icon = Icons.Outlined.ContentPaste)
    }) {
        Spacer(Modifier.height(10.dp))
        RoomSelector(room.name, room.status, room.online, onRoom)
        Spacer(Modifier.height(24.dp))
        Text("Paste a video, song, movie or public stream. You’ll see where it will open before you cast.",
            style = MaterialTheme.typography.bodyLarge, color = Cc.Secondary)
        Spacer(Modifier.height(20.dp))
        OutlinedTextField(
            value = text, onValueChange = { text = it.take(2048) }, label = { Text("Link") }, singleLine = true,
            leadingIcon = { Icon(Icons.Outlined.Link, null) },
            trailingIcon = if (text.isNotEmpty()) { { IconAction(Icons.Filled.Close, "Clear", { text = "" }, tint = Cc.Mint, size = 22.dp) } } else null,
            supportingText = if (pasteFailed) { { Text("Nothing to paste. Type or paste the link here instead.") } } else null,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go, autoCorrectEnabled = false),
            keyboardActions = KeyboardActions(onGo = { if (text.isNotBlank()) onPreview(text) }),
            colors = fieldColors(), modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(16.dp))
        InfoNote("Previewing never starts playback. Private pages may need a sign-in on the TV.", Icons.Outlined.Info)
    }
}

/** Several links in one share: the person picks one. */
@Composable
fun ChooseLinkScreen(links: List<String>, onPick: (Int) -> Unit, onClose: () -> Unit) {
    ScreenScaffold(header = { TitleBar("Choose a link", NavIcon.Close, onClose) }) {
        Spacer(Modifier.height(12.dp))
        Text("The shared text has ${links.size} links.", style = MaterialTheme.typography.bodyLarge, color = Cc.Secondary)
        Spacer(Modifier.height(16.dp))
        Panel {
            links.forEachIndexed { i, l ->
                if (i > 0) PanelDivider()
                PanelRow(l, null, Icons.Outlined.Link, onClick = { onPick(i) })
            }
        }
    }
}

data class PreviewModel(
    val tvName: String,
    val candidate: Candidate?,
    val playerName: String?,
    val startTimeOn: Boolean,
    val interrupt: String,
    val loading: Boolean,
    val problem: String?,
    val offline: Boolean,
    val sending: Boolean,
    val ambiguous: Int = 0,
    /** The TV's choices that came with its [problem]: the person picks one (P26). */
    val choices: List<Candidate> = emptyList(),
    /** Why the chosen player can't open it now, as the TV reports. */
    val playerProblem: String? = null,
    /** What the TV offers next to a search, by index: recordings on other services, and the search itself once one is chosen. */
    val others: List<IndexedValue<Candidate>> = emptyList(),
)

/** P08 Media preview. Labels follow the sender's real permission. */
@Composable
fun PreviewScreen(
    m: PreviewModel,
    onClose: () -> Unit = {},
    onTv: () -> Unit = {},
    onPlayer: () -> Unit = {},
    onStartTime: (Boolean) -> Unit = {},
    onAction: (String) -> Unit = {},
    onRetry: () -> Unit = {},
    onChoose: (Int) -> Unit = {},
) {
    if (!m.loading && m.choices.isNotEmpty()) return PreviewChoices(m, onChoose, onClose)
    val c = m.candidate
    val primary = c?.let { ActionLabels.primary(it.actions, m.interrupt) }
    val search = c?.media?.isSearch == true && primary?.action == "play_now"
    val canQueue = c != null && ActionLabels.canQueue(c.actions, m.interrupt)
    ScreenScaffold(header = { TitleBar("Preview", NavIcon.Close, onClose) }, footer = {
        when {
            m.offline -> PrimaryButton("Try again", onRetry, icon = Icons.Outlined.Refresh)
            c != null && m.problem == null -> {
                if (primary != null) PrimaryButton(if (m.sending) "Sending…" else if (search) "Open search" else primary.label, { onAction(primary.action) },
                    icon = if (search) Icons.Outlined.Search else Icons.Filled.PlayArrow, enabled = !m.sending)
                if (canQueue) {
                    if (primary == null) PrimaryButton("Add to queue", { onAction("queue") }, icon = Icons.AutoMirrored.Outlined.PlaylistAdd, enabled = !m.sending)
                    else SecondaryButton("Add to queue", { onAction("queue") }, icon = Icons.AutoMirrored.Outlined.PlaylistAdd, enabled = !m.sending)
                }
                // The TV offers no action either way: without an app there is nothing to allow.
                if (primary == null && !canQueue) InfoNote(
                    if (c.players.isEmpty()) "No installed app on ${m.tvName} can open this. Nothing was sent."
                    else "This phone can’t send to ${m.tvName}. Someone at the TV can change that under Phone permissions.",
                    Icons.Outlined.Info, tint = Cc.Warning)
            }
            else -> {}
        }
    }) {
        Spacer(Modifier.height(14.dp))
        if (m.loading) {
            Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(20.dp)).background(Cc.Raised), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = Cc.Mint)
            }
            Spacer(Modifier.height(16.dp))
            Text("Checking where this will open…", style = MaterialTheme.typography.bodyLarge, color = Cc.Secondary)
            return@ScreenScaffold
        }
        if (c == null || m.problem != null) {
            Spacer(Modifier.height(24.dp))
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                HeroIcon(if (m.offline) Icons.Outlined.WifiOff else Icons.Outlined.WarningAmber, tint = Cc.Warning)
            }
            Spacer(Modifier.height(20.dp))
            Text(m.problem ?: "This link can’t be cast.", style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
            Text("Nothing was sent. What’s playing on ${m.tvName} keeps playing.", style = MaterialTheme.typography.bodyLarge, color = Cc.Secondary,
                textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
            return@ScreenScaffold
        }
        val media = c.media
        // A search rarely has a picture; without one its other matches fit on the screen.
        if (!media.isSearch || media.artwork != null) Box(Modifier.fillMaxWidth().aspectRatio(1.78f).clip(RoundedCornerShape(20.dp))) {
            Artwork(media.artwork, Modifier.fillMaxSize())
            media.duration?.let {
                Pill(StartTime.format(it), fg = Cc.Text, modifier = Modifier.align(Alignment.BottomEnd).padding(12.dp))
            }
            if (media.live) Pill("Live", fg = Cc.Warning, modifier = Modifier.align(Alignment.BottomEnd).padding(12.dp))
        }
        Spacer(Modifier.height(18.dp))
        Text(media.label, style = MaterialTheme.typography.headlineMedium)
        Spacer(Modifier.height(10.dp))
        Text(listOfNotNull(QuickShareText.source(media, m.playerName), media.subtitle?.substringBefore(" · ")?.takeIf { !media.isSearch }).joinToString("  ·  "), style = MaterialTheme.typography.bodyLarge, color = Cc.Secondary)
        if (m.ambiguous > 1) {
            Spacer(Modifier.height(6.dp))
            Text("${m.ambiguous} possible matches; the TV will ask which one.", style = MaterialTheme.typography.bodyMedium, color = Cc.Warning)
        }
        Spacer(Modifier.height(26.dp))
        Panel {
            PanelRow(m.tvName, "Cast to", Icons.Outlined.Tv, onClick = onTv)
            PanelDivider()
            PanelRow(m.playerName ?: "No compatible player", "Open with", Icons.Outlined.SmartDisplay, onClick = if (c.players.size > 1) onPlayer else null,
                chevron = c.players.size > 1)
            val st = c.startTime
            if (st != null && !media.live) {
                PanelDivider()
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 72.dp).clickable(role = Role.Switch) { onStartTime(!m.startTimeOn) }
                        .semantics(mergeDescendants = true) {}.padding(horizontal = 16.dp, vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Outlined.History, null, Modifier.size(24.dp), tint = Cc.Secondary)
                    Spacer(Modifier.width(18.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text("Start at ${StartTime.format(st)}", style = MaterialTheme.typography.titleMedium)
                        Text(if (c.startTimeSource == "link") "Time included in the link" else "Saved progress", style = MaterialTheme.typography.bodyMedium, color = Cc.Secondary)
                    }
                    CcSwitch(m.startTimeOn, null)
                }
            }
        }
        m.playerProblem?.let { Spacer(Modifier.height(10.dp)); InfoNote(it, Icons.Outlined.WarningAmber, tint = Cc.Warning) }
        c.notes.forEach { Spacer(Modifier.height(10.dp)); InfoNote(it, Icons.Outlined.Info) }
        if (m.others.isNotEmpty()) {
            Spacer(Modifier.height(28.dp))
            SectionHeader("Or choose another")
            Spacer(Modifier.height(10.dp))
            ChoiceList(m.others, onChoose)
        }
    }
}

/** P26: the TV's problem with what it can open instead; nothing is sent until the person picks one. */
@Composable
private fun PreviewChoices(m: PreviewModel, onChoose: (Int) -> Unit, onClose: () -> Unit) {
    ScreenScaffold(header = { TitleBar("Preview", NavIcon.Close, onClose) }) {
        Spacer(Modifier.height(14.dp))
        Panel(modifier = Modifier.border(1.dp, Cc.Warning.copy(alpha = 0.3f), RoundedCornerShape(Cc.PanelRadius))) {
            Row(Modifier.padding(18.dp).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
                Icon(Icons.Outlined.WarningAmber, null, Modifier.size(24.dp), tint = Cc.Warning)
                Spacer(Modifier.width(14.dp))
                Column {
                    Text(m.problem ?: "", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(6.dp))
                    Text("Nothing was sent. Choose what to open on ${m.tvName}.", style = MaterialTheme.typography.bodyLarge, color = Cc.Secondary)
                }
            }
        }
        Spacer(Modifier.height(28.dp))
        SectionHeader("Choose one")
        Spacer(Modifier.height(10.dp))
        ChoiceList(m.choices.withIndex().toList(), onChoose)
    }
}

/** One panel per candidate: what it is and where it opens. */
@Composable
private fun ChoiceList(choices: List<IndexedValue<Candidate>>, onChoose: (Int) -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
    choices.forEach { (i, c) ->
        val player = c.players.firstOrNull { it.default } ?: c.players.firstOrNull()
        Panel {
            MediaRow(c.media.label, listOfNotNull(c.media.subtitle?.takeIf { !c.media.isSearch }, QuickShareText.source(c.media, player?.name)).joinToString("  ·  "), c.media.artwork,
                modifier = Modifier.padding(horizontal = 16.dp), onClick = { onChoose(i) },
                trailing = { Icon(Icons.AutoMirrored.Outlined.ArrowForward, "Choose ${c.media.label}", tint = Cc.Mint) })
            (c.notes.firstOrNull() ?: player?.let { "Opens in ${it.name}" })?.let {
                PanelDivider()
                InfoNote(it, if (player?.verified == false) Icons.Outlined.Language else Icons.Outlined.SmartDisplay,
                    Modifier.padding(16.dp), tint = Cc.Secondary)
            }
        }
    }
}

data class TvChoice(val tvId: String, val name: String, val status: String, val selected: Boolean, val online: Boolean)

/** Choose the TV explicitly; nothing is sent to a different TV without this choice. */
@Composable
fun ChooseTvScreen(tvs: List<TvChoice>, onPick: (String) -> Unit, onPairAnother: () -> Unit, onClose: () -> Unit) {
    ScreenScaffold(header = { TitleBar("Choose a TV", NavIcon.Close, onClose) }, footer = {
        SecondaryButton("Pair another TV", onPairAnother)
    }) {
        Spacer(Modifier.height(12.dp))
        Panel {
            tvs.forEachIndexed { i, t ->
                if (i > 0) PanelDivider()
                PanelRow(t.name, t.status, Icons.Outlined.Tv, titleColor = if (t.selected) Cc.Mint else Cc.Text, iconTint = if (t.selected) Cc.Mint else Cc.Secondary,
                    onClick = { onPick(t.tvId) }, chevron = false,
                    trailing = { Icon(if (t.selected) Icons.Outlined.CheckCircle else Icons.Outlined.RadioButtonUnchecked, if (t.selected) "Selected" else null,
                        tint = if (t.selected) Cc.Mint else Cc.Secondary) })
            }
        }
    }
}

/** P23 Player override: one-time by default; remembered only with the toggle and permission. */
@Composable
fun PlayerOverrideScreen(
    media: Media,
    tvName: String,
    players: List<PlayerOption>,
    selected: String?,
    remember: Boolean,
    canRemember: Boolean,
    typeLabel: String,
    onSelect: (String) -> Unit = {},
    onRemember: (Boolean) -> Unit = {},
    onUse: () -> Unit = {},
    onBack: () -> Unit = {},
) {
    val sel = players.firstOrNull { it.id == selected }
    ScreenScaffold(header = { TitleBar("Open with", NavIcon.Back, onBack) }, footer = {
        PrimaryButton("Use ${sel?.name ?: "this app"}", onUse, icon = Icons.Filled.Check, enabled = sel != null)
    }) {
        Spacer(Modifier.height(10.dp))
        MediaRow(media.title, listOfNotNull(media.source, tvName).joinToString("  ·  "), media.artwork,
            trailing = { Icon(Icons.Outlined.Link, "Link", tint = Cc.Secondary) })
        Spacer(Modifier.height(30.dp))
        SectionHeader("Available on this TV")
        Spacer(Modifier.height(10.dp))
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            players.forEach { p ->
                val isSel = p.id == selected
                Panel(highlight = isSel) {
                    PanelRow(
                        p.name,
                        p.note ?: p.problem ?: when {
                            p.default -> "Current default"
                            !p.verified -> "Opens the page; playback isn’t confirmed"
                            else -> "Plays on the TV"
                        },
                        if (p.verified) Icons.Outlined.SmartDisplay else Icons.Outlined.Language,
                        titleColor = if (isSel) Cc.Mint else Cc.Text, iconTint = if (isSel) Cc.Mint else Cc.Secondary,
                        onClick = { onSelect(p.id) }, chevron = false, minHeight = 76.dp,
                        trailing = { Icon(if (isSel) Icons.Outlined.CheckCircle else Icons.Outlined.RadioButtonUnchecked, if (isSel) "Selected" else null,
                            tint = if (isSel) Cc.Mint else Cc.Secondary) },
                    )
                }
            }
        }
        Spacer(Modifier.height(40.dp))
        Panel {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 72.dp).clickable(enabled = canRemember, role = Role.Switch) { onRemember(!remember) }
                    .semantics(mergeDescendants = true) {}.padding(horizontal = 16.dp, vertical = 13.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Outlined.PushPin, null, Modifier.size(24.dp), tint = Cc.Secondary)
                Spacer(Modifier.width(18.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text("Always use this app", style = MaterialTheme.typography.titleMedium, color = if (canRemember) Cc.Text else Cc.Secondary)
                    Text(if (canRemember) "For $typeLabel on $tvName" else "Someone at the TV can allow this phone to set defaults",
                        style = MaterialTheme.typography.bodyMedium, color = Cc.Secondary)
                }
                CcSwitch(remember && canRemember, null, enabled = canRemember)
            }
        }
        Spacer(Modifier.height(36.dp))
        InfoNote("Only compatible apps installed on this TV are shown.", Icons.Outlined.Info)
    }
}

data class PendingCastLine(val title: String, val artwork: String?, val state: String)

/** P22 Offline recovery. */
@Composable
fun OfflineScreen(
    tvName: String,
    pending: PendingCastLine?,
    checking: Boolean,
    onRetry: () -> Unit = {},
    onChooseTv: () -> Unit = {},
    onClose: () -> Unit = {},
) {
    ScreenScaffold(header = { TitleBar("Connection lost", NavIcon.Close, onClose) }, footer = {
        PrimaryButton(if (checking) "Checking…" else "Try again", onRetry, icon = Icons.Outlined.Sync, enabled = !checking)
        SecondaryButton("Choose another TV", onChooseTv, icon = Icons.Outlined.Tv)
    }) {
        Spacer(Modifier.height(36.dp))
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { HeroIcon(Icons.Outlined.WifiOff, tint = Cc.Warning, ring = Color(0xFF2A2721)) }
        Spacer(Modifier.height(30.dp))
        Text("$tvName is offline", style = MaterialTheme.typography.headlineSmall.copy(fontSize = 27.sp), textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth()
            .semantics { liveRegion = LiveRegionMode.Polite })
        Spacer(Modifier.height(12.dp))
        Text("Check that your TV is on and connected to the same Wi-Fi network as this phone.", style = MaterialTheme.typography.bodyLarge,
            color = Cc.Secondary, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp))
        if (pending != null) {
            Spacer(Modifier.height(36.dp))
            Panel {
                MediaRow(pending.title, pending.state, pending.artwork, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    trailing = { Icon(Icons.Outlined.Schedule, null, tint = Cc.Secondary) })
            }
            Spacer(Modifier.height(34.dp))
            InfoNote("Reconnect to review your cast. We’ll wait for you to press Play.", Icons.Outlined.Info)
        }
    }
}

/** P18 Ready in Stremio TV: the app shows the title; the person chooses a source on the TV. No playing indicator. */
@Composable
fun ReadyInAppScreen(
    media: Media,
    tvName: String,
    playerName: String,
    onRemote: () -> Unit = {},
    onAnotherMatch: (() -> Unit)? = null,
    onClose: () -> Unit = {},
) {
    ScreenScaffold(header = { TitleBar(if (media.type == "episode" || media.type == "series") "Episode details" else "Movie details", NavIcon.Close, onClose) }, footer = {
        PrimaryButton("Open remote", onRemote, icon = Icons.Outlined.SportsEsports)
        if (onAnotherMatch != null) TextAction("Choose another match", onAnotherMatch, icon = Icons.Outlined.Search)
    }) {
        Spacer(Modifier.height(18.dp))
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Artwork(media.artwork, Modifier.width(206.dp).aspectRatio(0.69f).clip(RoundedCornerShape(16.dp)), description = "${media.title} poster")
        }
        Spacer(Modifier.height(24.dp))
        Text(media.title, style = MaterialTheme.typography.displaySmall.copy(fontSize = 32.sp), textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(6.dp))
        Text(media.subtitle ?: "", style = MaterialTheme.typography.bodyLarge.copy(fontSize = 18.sp), color = Cc.Secondary, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(32.dp))
        Panel(highlight = false, modifier = Modifier.border(1.dp, Cc.MintEdge, RoundedCornerShape(Cc.PanelRadius))) {
            Row(Modifier.background(Cc.MintTint).padding(18.dp).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
                Icon(Icons.Outlined.CheckCircle, null, Modifier.size(24.dp), tint = Cc.Mint)
                Spacer(Modifier.width(14.dp))
                Column {
                    Text("Ready in $playerName", style = MaterialTheme.typography.titleMedium, color = Cc.Mint)
                    Spacer(Modifier.height(6.dp))
                    Text("Choose a source on $tvName to start the ${if (media.type == "movie") "movie" else "episode"}.", style = MaterialTheme.typography.bodyLarge)
                }
            }
        }
    }
}

/** After sending: how far the TV has got, from its own reports ([CastProgress]). */
@Composable
fun CommandStatusScreen(cmd: OutgoingCommand, onDone: () -> Unit = {}, onQueueInstead: () -> Unit = {}, onCancel: () -> Unit = {}, onShow: () -> Unit = {}) {
    val stage = CastProgress.stage(cmd)
    ScreenScaffold(header = { TitleBar("Cast to ${cmd.tvName}", NavIcon.Close, onDone) }, footer = {
        if (stage == CastStage.AWAITING) {
            PrimaryButton("Add to queue instead", onQueueInstead, icon = Icons.AutoMirrored.Outlined.PlaylistAdd)
            SecondaryButton("Cancel request", onCancel)
        } else {
            if (CastProgress.canShow(cmd)) SecondaryButton("Try opening it again", onShow, icon = Icons.Outlined.Refresh)
            PrimaryButton("Done", onDone)
        }
    }) {
        Spacer(Modifier.height(16.dp))
        MediaRow(cmd.title, cmd.tvName, cmd.artwork)
        Spacer(Modifier.height(16.dp))
        Panel {
            Column(Modifier.padding(18.dp).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
                Text(CastProgress.headline(cmd), style = MaterialTheme.typography.titleMedium, color = if (stage.pending || stage.success) Cc.Mint else Cc.Warning)
                val note = CastProgress.note(cmd) ?: when (stage) {
                    CastStage.AWAITING -> "Someone at the TV can play this now, queue it or decline."
                    CastStage.QUEUED -> "It will play when its turn comes."
                    else -> null
                }
                if (note != null) {
                    Spacer(Modifier.height(6.dp))
                    Text(note, style = MaterialTheme.typography.bodyLarge, color = Cc.Secondary)
                }
            }
        }
    }
}
