package io.github.plasmabigscreensuite.couchloomcast.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.PlaylistPlay
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.HelpOutline
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.SportsEsports
import androidx.compose.material.icons.outlined.Tv
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.plasmabigscreensuite.couchloomcast.ui.theme.Cc
import io.github.plasmabigscreensuite.couchloomcast.ui.theme.CouchloomMark
import io.github.plasmabigscreensuite.couchloomcast.ui.theme.SectionLabel

// ---- artwork ------------------------------------------------------------------------------------

/** Loads receiver-served artwork (`/api/v1/art/…`) over the pinned connection; tests load fixtures. */
fun interface ArtworkLoader {
    suspend fun load(ref: String): ImageBitmap?
}

val LocalArtworkLoader = staticCompositionLocalOf<ArtworkLoader> { ArtworkLoader { null } }

/** Synchronous loader for screenshot tests so the first frame already has the picture. */
fun interface ImmediateArtwork { fun get(ref: String): ImageBitmap? }
val LocalImmediateArtwork = staticCompositionLocalOf<ImmediateArtwork?> { null }

@Composable
fun Artwork(ref: String?, modifier: Modifier = Modifier, contentScale: ContentScale = ContentScale.Crop, description: String? = null) {
    val immediate = LocalImmediateArtwork.current
    val loader = LocalArtworkLoader.current
    val bitmap: ImageBitmap? = if (ref == null) null else if (immediate != null) immediate.get(ref) else {
        val state by produceState<ImageBitmap?>(null, ref) { value = runCatching { loader.load(ref) }.getOrNull() }
        state
    }
    Box(modifier.background(Brush.linearGradient(listOf(Color(0xFF223140), Color(0xFF16202A))))) {
        if (bitmap != null) {
            Image(bitmap, description, Modifier.fillMaxSize(), contentScale = contentScale)
        } else {
            Icon(Icons.Outlined.Image, null, Modifier.align(Alignment.Center).size(28.dp), tint = Cc.Secondary.copy(alpha = 0.5f))
        }
    }
}

// ---- insets and background ---------------------------------------------------------------------------

/** Screenshot tests provide the 390×844 reference insets; on devices the system bars apply. */
val LocalFakeInsets = staticCompositionLocalOf<PaddingValues?> { null }

@Composable
fun screenInsets(): PaddingValues = LocalFakeInsets.current ?: WindowInsets.systemBars.asPaddingValues()

@Composable
fun CcBackground(modifier: Modifier = Modifier, tint: Color = Color(0xFF16303A), glow: Brush? = null, content: @Composable BoxScope.() -> Unit) {
    Box(
        modifier
            .fillMaxSize()
            .background(Cc.Canvas)
            .background(glow ?: Brush.verticalGradient(0f to tint.copy(alpha = 0.6f), 0.4f to Cc.Canvas, 1f to Cc.Canvas)),
        content = content,
    )
}

// ---- headers -------------------------------------------------------------------------------------------

@Composable
fun BrandHeader(onHelp: (() -> Unit)?, modifier: Modifier = Modifier, trailing: @Composable (() -> Unit)? = null) {
    Row(modifier.fillMaxWidth().height(56.dp).padding(horizontal = Cc.SideMargin), verticalAlignment = Alignment.CenterVertically) {
        Icon(CouchloomMark, null, Modifier.size(width = 32.dp, height = 28.dp), tint = Color.Unspecified)
        Spacer(Modifier.width(10.dp))
        Text("Couchloom Cast", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f).semantics { heading() })
        when {
            trailing != null -> trailing()
            onHelp != null -> IconAction(Icons.Outlined.HelpOutline, "Help", onHelp)
        }
    }
}

@Composable
fun IconAction(icon: ImageVector, label: String, onClick: () -> Unit, tint: Color = Cc.Text, size: Dp = 26.dp) {
    Box(
        Modifier.size(Cc.Target).clip(CircleShape).clickable(onClickLabel = label, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { Icon(icon, null, Modifier.size(size), tint = tint) }
}

enum class NavIcon { Back, Close, Down }

@Composable
fun TitleBar(
    title: String,
    nav: NavIcon? = NavIcon.Back,
    onNav: () -> Unit = {},
    subtitle: String? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(start = if (nav == null) Cc.SideMargin else 8.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (nav != null) {
            val (icon, label) = when (nav) {
                NavIcon.Back -> Icons.AutoMirrored.Outlined.ArrowBack to "Back"
                NavIcon.Close -> Icons.Outlined.Close to "Close"
                NavIcon.Down -> Icons.Outlined.KeyboardArrowDown to "Minimize"
            }
            IconAction(icon, label, onNav)
            Spacer(Modifier.width(8.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = if (nav == null) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.headlineSmall,
                maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() })
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = Cc.Secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        actions()
    }
}

@Composable
fun SectionHeader(text: String, modifier: Modifier = Modifier, color: Color = Cc.Mint, trailing: @Composable (() -> Unit)? = null) {
    Row(modifier.fillMaxWidth().heightIn(min = 32.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text.uppercase(), style = SectionLabel, color = color, modifier = Modifier.weight(1f).semantics { heading() })
        trailing?.invoke()
    }
}

// ---- room selector ----------------------------------------------------------------------------------------

@Composable
fun RoomSelector(name: String, status: String, online: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val dot = if (online) Cc.Mint else Cc.Warning
    Row(
        modifier.fillMaxWidth().heightIn(min = 66.dp).clip(RoundedCornerShape(16.dp))
            .background(Cc.MintTint.copy(alpha = if (online) 1f else 0.5f))
            .border(1.dp, if (online) Cc.MintEdge else Cc.Hairline, RoundedCornerShape(16.dp))
            .clickable(onClickLabel = "Choose a TV", role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) { stateDescription = status }
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Outlined.Tv, null, Modifier.size(26.dp), tint = Cc.Mint)
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(7.dp).clip(CircleShape).background(dot))
                Spacer(Modifier.width(8.dp))
                Text(status, style = MaterialTheme.typography.bodyMedium, color = dot)
            }
        }
        Icon(Icons.Outlined.KeyboardArrowDown, null, Modifier.size(24.dp), tint = Cc.Secondary)
    }
}

// ---- panels and rows -----------------------------------------------------------------------------------------

@Composable
fun Panel(modifier: Modifier = Modifier, highlight: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.fillMaxWidth().clip(RoundedCornerShape(Cc.PanelRadius))
            .background(if (highlight) Cc.MintTint else Cc.Raised)
            .border(if (highlight) 2.dp else 1.dp, if (highlight) Cc.Mint else Cc.Hairline, RoundedCornerShape(Cc.PanelRadius)),
        content = content,
    )
}

@Composable
fun PanelDivider() = HorizontalDivider(Modifier.padding(horizontal = 16.dp), thickness = 1.dp, color = Cc.Hairline)

@Composable
fun PanelRow(
    title: String,
    subtitle: String? = null,
    icon: ImageVector? = null,
    titleColor: Color = Cc.Text,
    iconTint: Color = Cc.Secondary,
    onClick: (() -> Unit)? = null,
    chevron: Boolean = onClick != null,
    trailing: @Composable (() -> Unit)? = null,
    minHeight: Dp = 64.dp,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier.fillMaxWidth().heightIn(min = minHeight)
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .semantics(mergeDescendants = true) {}
            .padding(horizontal = 16.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, null, Modifier.size(24.dp), tint = iconTint)
            Spacer(Modifier.width(18.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = titleColor, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = Cc.Secondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (trailing != null) { Spacer(Modifier.width(8.dp)); trailing() }
        else if (chevron) Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, Modifier.size(22.dp), tint = Cc.Secondary)
    }
}

@Composable
fun ToggleRow(title: String, subtitle: String?, icon: ImageVector?, checked: Boolean, onChange: (Boolean) -> Unit, enabled: Boolean = true) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp)
            .clickable(enabled = enabled, role = Role.Switch, onClickLabel = title) { onChange(!checked) }
            .semantics(mergeDescendants = true) { stateDescription = if (checked) "On" else "Off" }
            .padding(horizontal = 16.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, null, Modifier.size(24.dp), tint = Cc.Secondary)
            Spacer(Modifier.width(18.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = if (enabled) Cc.Text else Cc.Secondary)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = Cc.Secondary)
        }
        Spacer(Modifier.width(12.dp))
        CcSwitch(checked, null, enabled)
    }
}

@Composable
fun CcSwitch(checked: Boolean, onChange: ((Boolean) -> Unit)?, enabled: Boolean = true) {
    // The reference switch is about 44 × 26; Material's is 52 × 32. Scale the drawing only: the row stays the touch target.
    Switch(
        checked = checked, onCheckedChange = onChange, enabled = enabled, modifier = Modifier.scale(0.84f),
        colors = SwitchDefaults.colors(
            checkedThumbColor = Cc.OnMint, checkedTrackColor = Cc.Mint, checkedBorderColor = Cc.Mint,
            uncheckedThumbColor = Color(0xFFE8EEF2), uncheckedTrackColor = Color(0xFF33404C), uncheckedBorderColor = Color(0xFF33404C),
        ),
    )
}

@Composable
fun MediaRow(
    title: String,
    subtitle: String?,
    artwork: String?,
    modifier: Modifier = Modifier,
    thumb: Dp = 56.dp,
    onClick: (() -> Unit)? = null,
    leading: @Composable (() -> Unit)? = null,
    trailing: @Composable (() -> Unit)? = null,
) {
    Row(
        modifier.fillMaxWidth().heightIn(min = 72.dp)
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .padding(vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        leading?.invoke()
        Artwork(artwork, Modifier.size(thumb).clip(RoundedCornerShape(12.dp)))
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = Cc.Secondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        trailing?.invoke()
    }
}

@Composable
fun InfoNote(text: String, icon: ImageVector, modifier: Modifier = Modifier, tint: Color = Cc.Mint, textColor: Color = Cc.Secondary) {
    Row(modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.Top) {
        Icon(icon, null, Modifier.padding(top = 1.dp).size(20.dp), tint = tint)
        Spacer(Modifier.width(12.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, color = textColor)
    }
}

// ---- buttons --------------------------------------------------------------------------------------------------

@Composable
fun PrimaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, icon: ImageVector? = null, enabled: Boolean = true) =
    CcButton(text, onClick, modifier, icon, enabled, bg = Cc.Mint, fg = Cc.OnMint, border = null)

@Composable
fun SecondaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, icon: ImageVector? = null, enabled: Boolean = true) =
    CcButton(text, onClick, modifier, icon, enabled, bg = Cc.RaisedHigh, fg = Cc.Text, border = Cc.Hairline)

@Composable
fun TextAction(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, icon: ImageVector? = null, color: Color = Cc.Mint) =
    CcButton(text, onClick, modifier, icon, true, bg = Color.Transparent, fg = color, border = null)

@Composable
private fun CcButton(text: String, onClick: () -> Unit, modifier: Modifier, icon: ImageVector?, enabled: Boolean, bg: Color, fg: Color, border: Color?) {
    val shape = RoundedCornerShape(Cc.ButtonRadius)
    Row(
        modifier.fillMaxWidth().heightIn(min = Cc.ButtonHeight).clip(shape)
            .background(if (enabled) bg else bg.copy(alpha = 0.35f))
            .then(if (border != null) Modifier.border(1.dp, border, shape) else Modifier)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val c = if (enabled) fg else fg.copy(alpha = 0.5f)
        if (icon != null) { Icon(icon, null, Modifier.size(22.dp), tint = c); Spacer(Modifier.width(10.dp)) }
        Text(text, style = MaterialTheme.typography.labelLarge, color = c, textAlign = TextAlign.Center)
    }
}

@Composable
fun RoundButton(icon: ImageVector, label: String, onClick: () -> Unit, size: Dp = 56.dp, primary: Boolean = false, enabled: Boolean = true, iconSize: Dp = 26.dp) {
    Box(
        Modifier.size(size.coerceAtLeast(Cc.Target)).clip(CircleShape)
            .background(if (primary) Cc.Mint else Cc.Raised)
            .clickable(enabled = enabled, onClickLabel = label, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, null, Modifier.size(iconSize), tint = (if (primary) Cc.OnMint else Cc.Text).copy(alpha = if (enabled) 1f else 0.4f))
    }
}

@Composable
fun ProgressLine(fraction: Float, modifier: Modifier = Modifier, color: Color = Cc.Mint, track: Color = Color(0x40FFFFFF), height: Dp = 4.dp) {
    Box(modifier.fillMaxWidth().height(height).clip(CircleShape).background(track)) {
        Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).height(height).clip(CircleShape).background(color))
    }
}

@Composable
fun Pill(text: String, icon: ImageVector? = null, bg: Color = Color(0xB30C1118), fg: Color = Cc.Mint, modifier: Modifier = Modifier) {
    Row(modifier.clip(CircleShape).background(bg).padding(horizontal = 11.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) { Icon(icon, null, Modifier.size(16.dp), tint = fg); Spacer(Modifier.width(6.dp)) }
        Text(text, style = MaterialTheme.typography.labelSmall, color = fg)
    }
}

@Composable
fun HeroIcon(icon: ImageVector, tint: Color = Cc.Mint, ring: Color = Cc.HeroDisc, halo: Color = Cc.HeroHalo) {
    Box(Modifier.size(122.dp).clip(CircleShape).background(halo), contentAlignment = Alignment.Center) {
        Box(Modifier.size(94.dp).clip(CircleShape).background(ring), contentAlignment = Alignment.Center) {
            Icon(icon, null, Modifier.size(42.dp), tint = tint)
        }
    }
}

// ---- bottom navigation ----------------------------------------------------------------------------------------

enum class Dest(val route: String, val label: String, val icon: ImageVector) {
    Home("home", "Home", Icons.Outlined.Home),
    Remote("remote", "Remote", Icons.Outlined.SportsEsports),
    Queue("queue", "Queue", Icons.AutoMirrored.Outlined.PlaylistPlay),
    More("more", "More", Icons.Outlined.GridView),
}

@Composable
fun BottomBar(current: Dest, onSelect: (Dest) -> Unit, bottomInset: Dp = 0.dp) {
    Column(Modifier.fillMaxWidth().background(Cc.Bar)) {
        HorizontalDivider(thickness = 1.dp, color = Cc.Hairline.copy(alpha = 0.06f))
        Row(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 6.dp + bottomInset).padding(horizontal = 8.dp)) {
            Dest.entries.forEach { d ->
                val active = d == current
                Column(
                    Modifier.weight(1f).clip(RoundedCornerShape(16.dp))
                        .clickable(role = Role.Tab, onClickLabel = d.label) { onSelect(d) }
                        .semantics { stateDescription = if (active) "Selected" else "" }
                        .padding(vertical = 2.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(
                        Modifier.widthIn(min = 56.dp).height(32.dp).clip(CircleShape).background(if (active) Cc.NavActive else Color.Transparent),
                        contentAlignment = Alignment.Center,
                    ) { Icon(d.icon, null, Modifier.size(24.dp), tint = if (active) Cc.Mint else Cc.Secondary) }
                    Spacer(Modifier.height(5.dp))
                    Text(d.label, style = MaterialTheme.typography.bodySmall.copy(fontWeight = if (active) androidx.compose.ui.text.font.FontWeight.SemiBold else null),
                        color = if (active) Cc.Mint else Cc.Secondary, maxLines = 1)
                }
            }
        }
    }
}

/** Gives screenshots and devices the same layout: content between the status bar and the gesture area. */
@Composable
fun ProvideInsets(insets: PaddingValues?, content: @Composable () -> Unit) =
    CompositionLocalProvider(LocalFakeInsets provides insets, content = content)

// ---- slider ---------------------------------------------------------------------------------------------------

/**
 * Material slider with the reference look: a 4-unit rounded track and an 18-unit round thumb, drawn under
 * a transparent Material slider so gestures, semantics and touch size stay Material's.
 */
@Composable
fun CcSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    onValueChangeFinished: (() -> Unit)? = null,
    active: Color = Cc.Mint,
    inactive: Color = Color(0x40FFFFFF),
    thumb: Color = active,
    enabled: Boolean = true,
) {
    val f = value.coerceIn(0f, 1f)
    androidx.compose.foundation.layout.BoxWithConstraints(modifier, contentAlignment = Alignment.CenterStart) {
        val thumbSize = 18.dp
        val travel = maxWidth - thumbSize
        Box(Modifier.padding(horizontal = thumbSize / 2).fillMaxWidth().height(4.dp).clip(CircleShape).background(inactive)) {
            Box(Modifier.fillMaxWidth(f).height(4.dp).clip(CircleShape).background(active))
        }
        Box(Modifier.padding(start = travel * f).size(thumbSize).clip(CircleShape).background(thumb))
        val clear = Color.Transparent
        androidx.compose.material3.Slider(
            value = f, onValueChange = onValueChange, modifier = Modifier.fillMaxWidth(), enabled = enabled,
            onValueChangeFinished = onValueChangeFinished,
            colors = androidx.compose.material3.SliderDefaults.colors(
                thumbColor = clear, activeTrackColor = clear, inactiveTrackColor = clear, activeTickColor = clear, inactiveTickColor = clear,
                disabledThumbColor = clear, disabledActiveTrackColor = clear, disabledInactiveTrackColor = clear,
            ),
        )
    }
}
