package io.github.plasmabigscreensuite.couchloomcast.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.PlaylistAdd
import androidx.compose.material.icons.automirrored.outlined.QueueMusic
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.automirrored.outlined.VolumeDown
import androidx.compose.material.icons.automirrored.outlined.VolumeOff
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.DragIndicator
import androidx.compose.material.icons.outlined.Forward10
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.People
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.PowerSettingsNew
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material.icons.outlined.Repeat
import androidx.compose.material.icons.outlined.Replay10
import androidx.compose.material.icons.outlined.Shuffle
import androidx.compose.material.icons.outlined.SkipNext
import androidx.compose.material.icons.outlined.SkipPrevious
import androidx.compose.material.icons.outlined.Speaker
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.plasmabigscreensuite.couchloomcast.core.NowPlaying
import io.github.plasmabigscreensuite.couchloomcast.core.PhotoItem
import io.github.plasmabigscreensuite.couchloomcast.core.Photos
import io.github.plasmabigscreensuite.couchloomcast.core.QueueItem
import io.github.plasmabigscreensuite.couchloomcast.core.StartTime
import io.github.plasmabigscreensuite.couchloomcast.core.Status
import io.github.plasmabigscreensuite.couchloomcast.ui.components.Artwork
import io.github.plasmabigscreensuite.couchloomcast.ui.components.CcSlider
import io.github.plasmabigscreensuite.couchloomcast.ui.components.Dest
import io.github.plasmabigscreensuite.couchloomcast.ui.components.IconAction
import io.github.plasmabigscreensuite.couchloomcast.ui.components.InfoNote
import io.github.plasmabigscreensuite.couchloomcast.ui.components.NavIcon
import io.github.plasmabigscreensuite.couchloomcast.ui.components.Panel
import io.github.plasmabigscreensuite.couchloomcast.ui.components.Pill
import io.github.plasmabigscreensuite.couchloomcast.ui.components.RoomSelector
import io.github.plasmabigscreensuite.couchloomcast.ui.components.RoundButton
import io.github.plasmabigscreensuite.couchloomcast.ui.components.ScreenScaffold
import io.github.plasmabigscreensuite.couchloomcast.ui.components.SecondaryButton
import io.github.plasmabigscreensuite.couchloomcast.ui.components.TextAction
import io.github.plasmabigscreensuite.couchloomcast.ui.components.TitleBar
import io.github.plasmabigscreensuite.couchloomcast.ui.theme.Cc
import kotlin.math.roundToInt

data class RemoteModel(
    val room: RoomLine,
    val nowPlaying: NowPlaying?,
    val position: Double?,
    val canRemote: Boolean,
    val textEnabled: Boolean,
    val tvPower: String,
    val canWake: Boolean,
)

/** P09 Remote: allow-listed keys only; text only with an authorized focused field; confirm power-off. */
@Composable
fun RemoteScreen(
    m: RemoteModel,
    onRoom: () -> Unit = {},
    onKey: (String) -> Unit = {},
    onControl: (String, Double?) -> Unit = { _, _ -> },
    onText: () -> Unit = {},
    onPower: () -> Unit = {},
    onNowPlaying: () -> Unit = {},
    onDest: (Dest) -> Unit = {},
    /** The assistant's button; null when the TV has none to offer. */
    mic: (@Composable () -> Unit)? = null,
) {
    var menu by remember { mutableStateOf(false) }
    val np = m.nowPlaying
    ScreenScaffold(header = {
        TitleBar("Remote", nav = null) {
            Box {
                IconAction(Icons.Outlined.MoreVert, "More remote options", { menu = true })
                DropdownMenu(menu, { menu = false }, containerColor = Cc.RaisedHigh) {
                    if (np != null && "stop" in np.capabilities) DropdownMenuItem({ Text("Stop") }, { menu = false; onControl("stop", null) },
                        leadingIcon = { Icon(Icons.Outlined.Stop, null) })
                    if (np != null && "next" in np.capabilities) DropdownMenuItem({ Text("Next") }, { menu = false; onControl("next", null) },
                        leadingIcon = { Icon(Icons.Outlined.SkipNext, null) })
                    if (np?.volume?.mode == "absolute" || np?.volume?.mode == "step") DropdownMenuItem(
                        { Text(if (np.volume.muted) "Unmute" else "Mute") }, { menu = false; onControl(if (np.volume.muted) "unmute" else "mute", null) },
                        leadingIcon = { Icon(Icons.AutoMirrored.Outlined.VolumeOff, null) })
                    if (m.tvPower == "standby" && m.canWake) DropdownMenuItem({ Text("Turn TV on") }, { menu = false; onPower() },
                        leadingIcon = { Icon(Icons.Outlined.PowerSettingsNew, null) })
                }
            }
        }
    }, bottomBar = Dest.Remote, onDest = onDest) {
        Spacer(Modifier.height(4.dp))
        if (mic == null) RoomSelector(m.room.name, m.room.status, m.room.online, onRoom)
        else Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            RoomSelector(m.room.name, m.room.status, m.room.online, onRoom, Modifier.weight(1f))
            mic()
        }
        if (np != null && np.media != null) {
            Spacer(Modifier.height(16.dp))
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Cc.Raised).border(1.dp, Cc.Hairline, RoundedCornerShape(18.dp))
                    .clickable(role = Role.Button, onClick = onNowPlaying).padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Artwork(np.media.artwork, Modifier.size(54.dp).clip(RoundedCornerShape(10.dp)))
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Text(np.media.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        if (np.duration != null && m.position != null) "${StartTime.format(m.position)}  /  ${StartTime.format(np.duration)}" else statusLabel(np.status),
                        style = MaterialTheme.typography.bodyMedium, color = Cc.Secondary)
                }
                Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = Cc.Secondary)
            }
        }
        Spacer(Modifier.height(18.dp))
        if (!m.canRemote) {
            InfoNote("Remote control isn’t allowed for this phone. Someone at the TV can turn it on under Phone permissions.", Icons.Outlined.WarningAmber, tint = Cc.Warning)
            Spacer(Modifier.height(12.dp))
        }
        DPad(enabled = m.canRemote, onKey = onKey, textEnabled = m.textEnabled, onText = onText, onPower = onPower)
        if (np != null) {
            val playing = np.status == Status.PLAYING
            val canSeek = "seek" in np.capabilities && !(np.media?.live ?: false)
            val canToggle = (playing && "pause" in np.capabilities) || (!playing && "play" in np.capabilities)
            Spacer(Modifier.height(18.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(36.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
                if (canSeek) RoundButton(Icons.Outlined.Replay10, "Back 10 seconds", { onControl("seek_by", -10.0) }, size = 50.dp)
                if (canToggle) RoundButton(if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, if (playing) "Pause" else "Play",
                    { onControl(if (playing) "pause" else "play", null) }, size = 64.dp, primary = true, iconSize = 32.dp)
                if (canSeek) RoundButton(Icons.Outlined.Forward10, "Forward 10 seconds", { onControl("seek_by", 10.0) }, size = 50.dp)
            }
            Spacer(Modifier.height(24.dp))
            VolumePanel(np, onControl)
        }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun DPad(enabled: Boolean, onKey: (String) -> Unit, textEnabled: Boolean, onText: () -> Unit, onPower: () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val ring = minOf(maxWidth - 96.dp, 244.dp)
        Box(Modifier.fillMaxWidth().height(ring), contentAlignment = Alignment.Center) {
            Box(Modifier.size(ring + 10.dp).clip(CircleShape).background(Cc.HeroHalo))
            Box(Modifier.size(ring).clip(CircleShape).background(Cc.Raised).border(1.dp, Cc.Hairline, CircleShape)) {
                val arrow = Modifier.size(64.dp)
                DKey(Icons.Outlined.KeyboardArrowUp, "Up", enabled, { onKey("up") }, arrow.align(Alignment.TopCenter))
                DKey(Icons.Outlined.KeyboardArrowDown, "Down", enabled, { onKey("down") }, arrow.align(Alignment.BottomCenter))
                DKey(Icons.AutoMirrored.Outlined.KeyboardArrowLeft, "Left", enabled, { onKey("left") }, arrow.align(Alignment.CenterStart))
                DKey(Icons.AutoMirrored.Outlined.KeyboardArrowRight, "Right", enabled, { onKey("right") }, arrow.align(Alignment.CenterEnd))
                Box(
                    Modifier.align(Alignment.Center).size(ring * 0.43f).clip(CircleShape).background(Cc.Canvas.copy(alpha = 0.35f)).padding(6.dp)
                        .clip(CircleShape).background(if (enabled) Cc.Mint else Cc.Mint.copy(alpha = 0.3f))
                        .clickable(enabled = enabled, role = Role.Button, onClickLabel = "OK") { onKey("ok") }
                        .semantics { contentDescription = "OK" },
                    contentAlignment = Alignment.Center,
                ) { Text("OK", style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.SemiBold), color = Cc.OnMint) }
            }
            Box(Modifier.align(Alignment.TopStart).padding(top = 24.dp)) { RoundButton(Icons.AutoMirrored.Outlined.Undo, "Back", { onKey("back") }, size = 52.dp, enabled = enabled) }
            Box(Modifier.align(Alignment.TopEnd).padding(top = 24.dp)) { RoundButton(Icons.Outlined.Home, "Home", { onKey("home") }, size = 52.dp, enabled = enabled) }
            Box(Modifier.align(Alignment.BottomStart).padding(bottom = 14.dp)) {
                RoundButton(Icons.Outlined.Keyboard, if (textEnabled) "Type on TV" else "Typing is available when the TV shows a text field", onText, size = 52.dp, enabled = textEnabled)
            }
            Box(Modifier.align(Alignment.BottomEnd).padding(bottom = 14.dp)) { RoundButton(Icons.Outlined.PowerSettingsNew, "TV power", onPower, size = 52.dp) }
        }
    }
}

@Composable
private fun DKey(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, enabled: Boolean, onClick: () -> Unit, modifier: Modifier) {
    Box(modifier.clip(CircleShape).clickable(enabled = enabled, role = Role.Button, onClickLabel = label, onClick = onClick).semantics { contentDescription = label },
        contentAlignment = Alignment.Center) {
        Icon(icon, null, Modifier.size(34.dp), tint = if (enabled) Cc.Text else Cc.Secondary.copy(alpha = 0.4f))
    }
}

/** Volume by `volume.mode`: slider for absolute, −/+/mute for step, nothing for none. Never a guessed percentage. */
@Composable
fun VolumePanel(np: NowPlaying, onControl: (String, Double?) -> Unit) {
    val v = np.volume ?: return
    when (v.mode) {
        "absolute" -> {
            var local by remember(v.level) { mutableFloatStateOf((v.level ?: 0.0).toFloat()) }
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Cc.Raised).border(1.dp, Cc.Hairline, RoundedCornerShape(18.dp))
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconAction(if (v.muted) Icons.AutoMirrored.Outlined.VolumeOff else Icons.AutoMirrored.Outlined.VolumeUp, if (v.muted) "Unmute" else "Mute",
                    { onControl(if (v.muted) "unmute" else "mute", null) }, tint = Cc.Mint)
                CcSlider(local, { local = it }, onValueChangeFinished = { onControl("volume_set", local.toDouble()) },
                    modifier = Modifier.weight(1f).padding(horizontal = 6.dp).semantics { contentDescription = "Volume on ${v.target ?: "the TV"}" },
                    inactive = Color(0xFF3A4753))
                Text("${(local * 100).roundToInt()}", style = MaterialTheme.typography.titleMedium, modifier = Modifier.width(48.dp), textAlign = TextAlign.Center)
            }
        }
        "step" -> Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Cc.Raised).padding(8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            RoundButton(Icons.Outlined.Remove, "Volume down", { onControl("volume_down", null) }, size = 48.dp)
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(v.target ?: "Volume", style = MaterialTheme.typography.titleSmall)
                Text(if (v.muted) "Muted" else "Step volume", style = MaterialTheme.typography.bodySmall, color = Cc.Secondary)
            }
            Row {
                RoundButton(Icons.AutoMirrored.Outlined.VolumeOff, if (v.muted) "Unmute" else "Mute", { onControl(if (v.muted) "unmute" else "mute", null) }, size = 48.dp)
                Spacer(Modifier.width(8.dp))
                RoundButton(Icons.Outlined.Add, "Volume up", { onControl("volume_up", null) }, size = 48.dp)
            }
        }
        else -> {}
    }
}

/** P10 Shared queue. */
@Composable
fun QueueScreen(
    tvName: String,
    contributors: Int,
    nowPlaying: NowPlaying?,
    fraction: Float,
    items: List<QueueItem>,
    pendingItemId: String?,
    notice: String?,
    onToggle: () -> Unit = {},
    onNowPlaying: () -> Unit = {},
    onMoveUp: (String) -> Unit = {},
    onMoveDown: (String) -> Unit = {},
    onMoveTo: (String, Int) -> Unit = { _, _ -> },
    onRemove: (String) -> Unit = {},
    onRetry: (String) -> Unit = {},
    onAddLink: () -> Unit = {},
    onPeople: () -> Unit = {},
    onDest: (Dest) -> Unit = {},
) {
    ScreenScaffold(header = {
        TitleBar("Shared queue", nav = null, subtitle = "$tvName  ·  $contributors ${if (contributors == 1) "person" else "people"}") {
            IconAction(Icons.Outlined.People, "Who added what", onPeople)
        }
    }, bottomBar = Dest.Queue, onDest = onDest) {
        Spacer(Modifier.height(16.dp))
        if (nowPlaying != null && !nowPlaying.private) NowPlayingCard(nowPlaying, fraction, onNowPlaying, onToggle, height = 182)
        Spacer(Modifier.height(24.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Up next", style = MaterialTheme.typography.headlineSmall.copy(fontSize = 21.sp), modifier = Modifier.weight(1f))
            Text("${items.size} ${if (items.size == 1) "item" else "items"}", style = MaterialTheme.typography.bodyMedium, color = Cc.Secondary)
        }
        if (notice != null) {
            Spacer(Modifier.height(10.dp))
            Box(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) { InfoNote(notice, Icons.Outlined.WarningAmber, tint = Cc.Warning, textColor = Cc.Text) }
        }
        Spacer(Modifier.height(6.dp))
        if (items.isEmpty()) Text("Nothing queued. Share something and choose Add to queue.", style = MaterialTheme.typography.bodyMedium, color = Cc.Secondary,
            modifier = Modifier.padding(vertical = 12.dp))
        val rowPx = with(LocalDensity.current) { 84.dp.toPx() }
        items.forEachIndexed { i, item ->
            QueueRow(item, i, items.size, pending = item.itemId == pendingItemId, rowPx = rowPx,
                onMoveUp = { onMoveUp(item.itemId) }, onMoveDown = { onMoveDown(item.itemId) },
                onDrop = { to -> onMoveTo(item.itemId, to) }, onRemove = { onRemove(item.itemId) }, onRetry = { onRetry(item.itemId) })
            if (i < items.lastIndex) androidx.compose.material3.HorizontalDivider(Modifier.padding(start = 24.dp), color = Cc.Hairline)
        }
        Spacer(Modifier.height(20.dp))
        SecondaryButton("Add a link", onAddLink, icon = Icons.AutoMirrored.Outlined.PlaylistAdd)
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun QueueRow(
    item: QueueItem, index: Int, count: Int, pending: Boolean, rowPx: Float,
    onMoveUp: () -> Unit, onMoveDown: () -> Unit, onDrop: (Int) -> Unit, onRemove: () -> Unit, onRetry: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    var drag by remember { mutableFloatStateOf(0f) }
    val canMove = "move" in item.can
    val actions = buildList {
        if (canMove && index > 0) add(CustomAccessibilityAction("Move up") { onMoveUp(); true })
        if (canMove && index < count - 1) add(CustomAccessibilityAction("Move down") { onMoveDown(); true })
        if ("remove" in item.can) add(CustomAccessibilityAction("Remove") { onRemove(); true })
        if ("retry" in item.can) add(CustomAccessibilityAction("Retry") { onRetry(); true })
    }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 84.dp)
            .offset { IntOffset(0, drag.roundToInt()) }
            .graphicsLayer { alpha = if (pending) 0.6f else 1f; shadowElevation = if (drag != 0f) 12f else 0f }
            .semantics(mergeDescendants = true) {
                customActions = actions
                stateDescription = if (pending) "Moving, waiting for the TV" else "Position ${index + 1} of $count"
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(width = 24.dp, height = 56.dp)
                .then(if (canMove) Modifier.pointerInput(item.itemId, index) {
                    detectDragGesturesAfterLongPress(
                        onDragEnd = { val to = (index + (drag / rowPx).roundToInt()).coerceIn(0, count - 1); drag = 0f; if (to != index) onDrop(to) },
                        onDragCancel = { drag = 0f },
                    ) { change, amount -> change.consume(); drag += amount.y }
                } else Modifier),
            contentAlignment = Alignment.CenterStart,
        ) { Icon(Icons.Outlined.DragIndicator, null, Modifier.size(20.dp), tint = Cc.Secondary.copy(alpha = if (canMove) 0.7f else 0.2f)) }
        Artwork(item.media.artwork, Modifier.size(56.dp).clip(RoundedCornerShape(12.dp)))
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(item.media.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(if (pending) "Moving…" else listOfNotNull(item.player?.name, item.sender?.name).joinToString("  ·  "),
                style = MaterialTheme.typography.bodyMedium, color = if (pending) Cc.Mint else Cc.Secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(item.media.duration?.let { StartTime.format(it) } ?: if (item.media.live) "Live" else "", style = MaterialTheme.typography.bodyMedium, color = Cc.Secondary)
        Box {
            IconAction(Icons.Outlined.MoreVert, "Options for ${item.media.title}", { menu = true }, tint = Cc.Secondary, size = 24.dp)
            DropdownMenu(menu, { menu = false }, containerColor = Cc.RaisedHigh) {
                if (canMove && index > 0) DropdownMenuItem({ Text("Move up") }, { menu = false; onMoveUp() }, leadingIcon = { Icon(Icons.Outlined.KeyboardArrowUp, null) })
                if (canMove && index < count - 1) DropdownMenuItem({ Text("Move down") }, { menu = false; onMoveDown() }, leadingIcon = { Icon(Icons.Outlined.KeyboardArrowDown, null) })
                if ("retry" in item.can) DropdownMenuItem({ Text("Retry") }, { menu = false; onRetry() })
                if ("remove" in item.can) DropdownMenuItem({ Text("Remove from queue") }, { menu = false; onRemove() }, leadingIcon = { Icon(Icons.Outlined.Remove, null) })
                if (item.can.isEmpty()) DropdownMenuItem({ Text("Added by ${item.sender?.name ?: "someone else"}") }, { menu = false }, enabled = false)
            }
        }
    }
}

/** P17 Music controls. Shuffle, repeat and seek only when the receiver lists them. */
@Composable
fun MusicScreen(
    tvName: String,
    np: NowPlaying,
    position: Double?,
    onControl: (String, Double?) -> Unit = { _, _ -> },
    onQueue: () -> Unit = {},
    onClose: () -> Unit = {},
) {
    val media = np.media
    val caps = np.capabilities
    val playing = np.status == Status.PLAYING
    val peach = Color(0xFFFF9B85)
    // A violet glow behind the artwork, as in the reference.
    val glow = Brush.verticalGradient(
        0f to Cc.Canvas, 0.1f to Color(0xFF191A26), 0.24f to Color(0xFF5C2948), 0.5f to Color(0xFF3E2040),
        0.68f to Color(0xFF1E1A30), 0.85f to Cc.Canvas, 1f to Cc.Canvas,
    )
    ScreenScaffold(glow = glow, header = {
        TitleBar("Now playing", NavIcon.Down, onClose, subtitle = "$tvName  ·  ${np.player?.name ?: ""}") {
            IconAction(Icons.Outlined.MoreHoriz, "More", onQueue)
        }
    }) {
        Spacer(Modifier.height(18.dp))
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Artwork(media?.artwork, Modifier.fillMaxWidth(0.88f).aspectRatio(1f).clip(RoundedCornerShape(18.dp)), description = "Album art")
        }
        Spacer(Modifier.height(30.dp))
        Column(Modifier.padding(horizontal = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(media?.title ?: "", style = MaterialTheme.typography.displaySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(6.dp))
                Text(media?.subtitle ?: "", style = MaterialTheme.typography.bodyLarge.copy(fontSize = 18.sp), color = Cc.Secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            RoundButton(Icons.AutoMirrored.Outlined.QueueMusic, "Queue", onQueue, size = 52.dp)
        }
        Spacer(Modifier.height(20.dp))
        val d = np.duration
        if (d != null && d > 0) {
            var scrub by remember(position) { mutableFloatStateOf(((position ?: 0.0) / d).toFloat().coerceIn(0f, 1f)) }
            if ("seek" in caps) {
                CcSlider(scrub, { scrub = it }, onValueChangeFinished = { onControl("seek", scrub * d) },
                    modifier = Modifier.semantics { contentDescription = "Seek" }, active = peach)
            } else {
                Spacer(Modifier.height(12.dp)); io.github.plasmabigscreensuite.couchloomcast.ui.components.ProgressLine(scrub, color = peach); Spacer(Modifier.height(12.dp))
            }
            Row {
                Text(StartTime.format(scrub * d), style = MaterialTheme.typography.bodyMedium, color = Cc.Secondary, modifier = Modifier.weight(1f))
                Text(StartTime.format(d), style = MaterialTheme.typography.bodyMedium, color = Cc.Secondary)
            }
        }
        Spacer(Modifier.height(18.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            if ("shuffle" in caps) IconAction(Icons.Outlined.Shuffle, "Shuffle", { onControl("shuffle", null) }) else Spacer(Modifier.size(48.dp))
            if ("previous" in caps) IconAction(Icons.Filled.SkipPrevious, "Previous", { onControl("previous", null) }, size = 36.dp) else Spacer(Modifier.size(48.dp))
            RoundButton(if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, if (playing) "Pause" else "Play",
                { onControl(if (playing) "pause" else "play", null) }, size = 72.dp, primary = true, iconSize = 38.dp,
                enabled = if (playing) "pause" in caps else "play" in caps)
            if ("next" in caps) IconAction(Icons.Filled.SkipNext, "Next", { onControl("next", null) }, size = 36.dp) else Spacer(Modifier.size(48.dp))
            if ("repeat" in caps) IconAction(Icons.Outlined.Repeat, "Repeat", { onControl("repeat", null) }) else Spacer(Modifier.size(48.dp))
        }
        Spacer(Modifier.height(22.dp))
        val v = np.volume
        if (v != null && v.mode == "absolute") {
            var lvl by remember(v.level) { mutableFloatStateOf((v.level ?: 0.0).toFloat()) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.AutoMirrored.Outlined.VolumeDown, null, tint = Cc.Secondary)
                CcSlider(lvl, { lvl = it }, onValueChangeFinished = { onControl("volume_set", lvl.toDouble()) },
                    modifier = Modifier.weight(1f).padding(horizontal = 12.dp).semantics { contentDescription = "Volume on ${v.target ?: tvName}" },
                    active = Cc.Text)
                Icon(Icons.AutoMirrored.Outlined.VolumeUp, null, tint = Cc.Secondary)
            }
        } else if (v != null && v.mode == "step") VolumePanel(np, onControl)
        if (v?.target != null) {
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Speaker, null, Modifier.size(16.dp), tint = Cc.Secondary)
                Spacer(Modifier.width(6.dp))
                Text("Playing on ${v.target}", style = MaterialTheme.typography.bodySmall, color = Cc.Secondary)
            }
        }
        }
        Spacer(Modifier.height(12.dp))
    }
}

/** P14 Photo controls, synchronized with the TV slideshow (T10–T11). Only authorized items arrive here. */
@Composable
fun PhotoControlsScreen(
    tvName: String,
    photos: Photos,
    showLocation: Boolean,
    onControl: (String, Int?) -> Unit = { _, _ -> },
    onOptions: () -> Unit = {},
    onClose: () -> Unit = {},
) {
    val items = photos.items
    val idx = photos.index.coerceIn(0, (items.size - 1).coerceAtLeast(0))
    val current: PhotoItem? = items.getOrNull(idx)
    ScreenScaffold(header = {
        TitleBar(photos.album?.title ?: "Photos", NavIcon.Down, onClose, subtitle = "$tvName  ·  Immich") {
            IconAction(Icons.Outlined.Tune, "Slideshow options", onOptions)
        }
    }) {
        Spacer(Modifier.height(14.dp))
        Box(
            Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(20.dp))
                .pointerInput(idx) {
                    var total = 0f
                    detectHorizontalDragGestures(onDragEnd = {
                        if (total < -80) onControl("next", null) else if (total > 80) onControl("previous", null); total = 0f
                    // The detector only ends by cancellation, so the block closes on its last line.
                    }) { _, d -> total += d } }
                .semantics {
                    contentDescription = "Photo ${idx + 1} of ${items.size}" + (current?.location?.takeIf { showLocation }?.let { ", $it" } ?: "")
                    customActions = listOf(
                        CustomAccessibilityAction("Next photo") { onControl("next", null); true },
                        CustomAccessibilityAction("Previous photo") { onControl("previous", null); true },
                    )
                },
        ) {
            Artwork(current?.thumb, Modifier.fillMaxSize())
            Pill("${idx + 1} of ${items.size}", fg = Cc.Text, modifier = Modifier.align(Alignment.BottomStart).padding(14.dp))
            if (current?.kind == "video") Pill(StartTime.format(current.duration), Icons.Filled.PlayArrow, fg = Cc.Text, modifier = Modifier.align(Alignment.BottomEnd).padding(14.dp))
        }
        Spacer(Modifier.height(18.dp))
        Text(current?.location?.takeIf { showLocation } ?: (photos.album?.title ?: ""), style = MaterialTheme.typography.headlineSmall.copy(fontSize = 24.sp))
        Spacer(Modifier.height(8.dp))
        Text("Swipe to change the photo on TV", style = MaterialTheme.typography.bodyMedium.copy(fontSize = 15.sp), color = Cc.Secondary)
        Spacer(Modifier.height(22.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            val start = (idx - 2).coerceIn(0, (items.size - 5).coerceAtLeast(0))
            items.drop(start).take(5).forEachIndexed { k, it ->
                val i = start + k
                val sel = i == idx
                Box(
                    Modifier.weight(1f).aspectRatio(1f).clip(RoundedCornerShape(10.dp))
                        .then(if (sel) Modifier.border(3.dp, Cc.Mint, RoundedCornerShape(10.dp)) else Modifier)
                        .clickable(role = Role.Button, onClickLabel = "Show photo ${i + 1}") { onControl("goto", i) },
                ) { Artwork(it.thumb, Modifier.fillMaxSize().padding(if (sel) 3.dp else 0.dp).clip(RoundedCornerShape(8.dp))) }
            }
        }
        Spacer(Modifier.height(28.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(40.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
            RoundButton(Icons.Filled.SkipPrevious, "Previous photo", { onControl("previous", null) }, size = 46.dp, iconSize = 28.dp)
            RoundButton(if (photos.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, if (photos.playing) "Pause slideshow" else "Play slideshow",
                { onControl(if (photos.playing) "pause" else "play", null) }, size = 64.dp, primary = true, iconSize = 34.dp)
            RoundButton(Icons.Filled.SkipNext, "Next photo", { onControl("next", null) }, size = 46.dp, iconSize = 28.dp)
        }
        Spacer(Modifier.height(18.dp))
        val o = photos.options
        Text("Slideshow  ·  ${o.duration} seconds  ·  ${o.transition.replaceFirstChar { it.uppercase() }}", style = MaterialTheme.typography.bodyMedium.copy(fontSize = 15.sp),
            color = Cc.Mint, textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().heightIn(min = Cc.Target).clip(RoundedCornerShape(12.dp))
                .clickable(role = Role.Button, onClickLabel = "Slideshow options", onClick = onOptions).padding(vertical = 14.dp))
    }
}

