package io.github.plasmabigscreensuite.couchloomcast.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.Tag
import androidx.compose.material.icons.outlined.Tv
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material.icons.outlined.WifiOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.plasmabigscreensuite.couchloomcast.core.Pin
import io.github.plasmabigscreensuite.couchloomcast.ui.components.Artwork
import io.github.plasmabigscreensuite.couchloomcast.ui.components.BrandHeader
import io.github.plasmabigscreensuite.couchloomcast.ui.components.HeroIcon
import io.github.plasmabigscreensuite.couchloomcast.ui.components.IconAction
import io.github.plasmabigscreensuite.couchloomcast.ui.components.InfoNote
import io.github.plasmabigscreensuite.couchloomcast.ui.components.NavIcon
import io.github.plasmabigscreensuite.couchloomcast.ui.components.Panel
import io.github.plasmabigscreensuite.couchloomcast.ui.components.PanelDivider
import io.github.plasmabigscreensuite.couchloomcast.ui.components.PanelRow
import io.github.plasmabigscreensuite.couchloomcast.ui.components.Pill
import io.github.plasmabigscreensuite.couchloomcast.ui.components.PrimaryButton
import io.github.plasmabigscreensuite.couchloomcast.ui.components.ScreenScaffold
import io.github.plasmabigscreensuite.couchloomcast.ui.components.SecondaryButton
import io.github.plasmabigscreensuite.couchloomcast.ui.components.SectionHeader
import io.github.plasmabigscreensuite.couchloomcast.ui.components.TextAction
import io.github.plasmabigscreensuite.couchloomcast.ui.components.TitleBar
import io.github.plasmabigscreensuite.couchloomcast.ui.theme.Cc
import io.github.plasmabigscreensuite.couchloomcast.ui.theme.CouchloomMark

/** P01-equivalent onboarding inside the app (the P01 web page itself belongs to the web client). */
@Composable
fun WelcomeScreen(
    version: String,
    heroArtwork: String? = null,
    heroRoom: String? = null,
    onFind: () -> Unit = {},
    onScan: () -> Unit = {},
    onHelp: () -> Unit = {},
) {
    ScreenScaffold(header = { BrandHeader(onHelp) }, footer = {
        PrimaryButton("Find your TV", onFind, icon = Icons.Outlined.Tv)
        SecondaryButton("Scan the TV code", onScan, icon = Icons.Outlined.QrCodeScanner)
    }) {
        Spacer(Modifier.height(12.dp))
        Box(Modifier.fillMaxWidth().aspectRatio(1.72f).clip(RoundedCornerShape(20.dp))) {
            if (heroArtwork != null) Artwork(heroArtwork, Modifier.fillMaxSize())
            else Box(
                Modifier.fillMaxSize().background(Brush.linearGradient(listOf(Color(0xFF1B3B45), Color(0xFF1E2140), Color(0xFF0F1822)))),
                contentAlignment = Alignment.Center,
            ) { Icon(CouchloomMark, null, Modifier.size(width = 112.dp, height = 98.dp), tint = Color.Unspecified) }
            if (heroRoom != null) Pill(heroRoom, Icons.Outlined.Tv, fg = Cc.Text, modifier = Modifier.align(Alignment.BottomStart).padding(14.dp))
        }
        Spacer(Modifier.height(24.dp))
        Text("Cast from your phone", style = MaterialTheme.typography.displaySmall)
        Spacer(Modifier.height(10.dp))
        Text("Share a link, show your photos or use your phone as the TV remote.", style = MaterialTheme.typography.bodyLarge, color = Cc.Secondary)
        Spacer(Modifier.height(20.dp))
        Panel { PanelRow("Android & GrapheneOS", "No Google Play services needed.\nVersion $version", Icons.Outlined.PhoneAndroid, iconTint = Cc.Mint) }
        Spacer(Modifier.height(8.dp))
        TextAction("How pairing works", onHelp)
    }
}

data class NearbyTv(val key: String, val name: String, val status: String, val paired: Boolean)

/** P02 Find a TV. */
@Composable
fun FindTvScreen(
    nearby: List<NearbyTv>,
    searching: Boolean,
    discoveryProblem: String?,
    onBack: () -> Unit = {},
    onHelp: () -> Unit = {},
    onRefresh: () -> Unit = {},
    onPick: (String) -> Unit = {},
    onScan: () -> Unit = {},
    onCode: () -> Unit = {},
    onAddress: () -> Unit = {},
    onFixPermission: (() -> Unit)? = null,
) {
    ScreenScaffold(header = {
        TitleBar("Find a TV", NavIcon.Back, onBack) { IconAction(Icons.AutoMirrored.Outlined.HelpOutline, "Help", onHelp) }
    }) {
        Spacer(Modifier.height(24.dp))
        Text("Choose your TV", style = MaterialTheme.typography.displaySmall)
        Spacer(Modifier.height(10.dp))
        Text("Keep your phone and TV on the same Wi-Fi network.", style = MaterialTheme.typography.bodyLarge, color = Cc.Secondary)
        Spacer(Modifier.height(22.dp))
        SectionHeader("Nearby") {
            if (searching) Box(Modifier.size(Cc.Target).semantics { contentDescription = "Searching" }, contentAlignment = Alignment.Center) {
                CircularProgressIndicator(Modifier.size(20.dp), color = Cc.Mint, strokeWidth = 2.dp)
            }
            else IconAction(Icons.Outlined.Sync, "Search again", onRefresh, tint = Cc.Mint, size = 24.dp)
        }
        Spacer(Modifier.height(8.dp))
        when {
            discoveryProblem != null -> Panel {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    InfoNote(discoveryProblem, Icons.Outlined.WifiOff, tint = Cc.Warning, textColor = Cc.Text)
                    if (onFixPermission != null) TextAction("Allow nearby discovery", onFixPermission)
                }
            }
            nearby.isEmpty() -> Panel {
                Box(Modifier.fillMaxWidth().padding(20.dp).semantics { liveRegion = LiveRegionMode.Polite }) {
                    Text(if (searching) "Looking for TVs on this network…" else "No TVs found. Try the code or address below.",
                        style = MaterialTheme.typography.bodyMedium, color = Cc.Secondary)
                }
            }
            else -> Panel {
                nearby.forEachIndexed { i, tv ->
                    if (i > 0) PanelDivider()
                    PanelRow(tv.name, tv.status, Icons.Outlined.Tv, titleColor = if (i == 0) Cc.Mint else Cc.Text,
                        iconTint = Cc.Secondary, onClick = { onPick(tv.key) }, minHeight = 76.dp)
                }
            }
        }
        Spacer(Modifier.height(34.dp))
        SectionHeader("Other ways to connect", color = Cc.Secondary)
        Spacer(Modifier.height(8.dp))
        Panel {
            PanelRow("Scan the TV code", null, Icons.Outlined.QrCodeScanner, onClick = onScan, minHeight = 64.dp)
            PanelDivider()
            PanelRow("Enter pairing code", null, Icons.Outlined.Tag, onClick = onCode, minHeight = 64.dp)
            PanelDivider()
            PanelRow("Enter TV address", null, Icons.Outlined.Language, onClick = onAddress, minHeight = 64.dp)
        }
        Spacer(Modifier.height(20.dp))
        InfoNote("On your TV, open Couchloom Cast and select Pair a phone.", Icons.Outlined.Info)
        Spacer(Modifier.height(16.dp))
    }
}

/** P04 Pairing approval: the same code as the TV, a timer and Cancel. */
@Composable
fun PairingWaitScreen(
    deviceName: String,
    tvName: String,
    code: String,
    remainingSeconds: Long,
    onCancel: () -> Unit = {},
) {
    ScreenScaffold(header = { TitleBar("Pair a phone", NavIcon.Close, onCancel) }, footer = {
        SecondaryButton("Cancel pairing", onCancel)
    }) {
        Spacer(Modifier.height(40.dp))
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { HeroIcon(Icons.Outlined.Devices) }
        Spacer(Modifier.height(36.dp))
        Text("Check your TV", style = MaterialTheme.typography.displaySmall, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(12.dp))
        Text("Approve $deviceName on $tvName. Make sure both screens show this code.",
            style = MaterialTheme.typography.bodyLarge, color = Cc.Secondary, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp))
        Spacer(Modifier.height(44.dp))
        Box(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp).heightIn(min = 96.dp).clip(RoundedCornerShape(18.dp)).background(Color(0xFF1D2D38))
                .border(1.dp, Cc.Hairline, RoundedCornerShape(18.dp))
                .semantics { contentDescription = "Pairing code " + code.toCharArray().joinToString(" ") },
            contentAlignment = Alignment.Center,
        ) {
            Text(code, style = MaterialTheme.typography.displaySmall.copy(fontSize = 33.sp, letterSpacing = 2.5.sp, fontWeight = FontWeight.Bold))
        }
        Spacer(Modifier.height(30.dp))
        val expired = remainingSeconds <= 0
        Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
            horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.Schedule, null, Modifier.size(20.dp), tint = if (expired) Cc.Warning else Cc.Mint)
            Spacer(Modifier.width(8.dp))
            Text(if (expired) "This code has expired" else "Expires in %d:%02d".format(remainingSeconds / 60, remainingSeconds % 60),
                style = MaterialTheme.typography.bodyMedium.copy(fontSize = 15.sp), color = if (expired) Cc.Warning else Cc.Mint)
        }
    }
}

/** First contact by discovery or address: show which TV answered before asking for its code. */
@Composable
fun VerifyTvScreen(
    tvName: String,
    pin: String,
    hintMatched: Boolean,
    address: String,
    onContinue: () -> Unit = {},
    onCancel: () -> Unit = {},
) {
    ScreenScaffold(header = { TitleBar("Is this your TV?", NavIcon.Close, onCancel) }, footer = {
        PrimaryButton("Continue", onContinue)
        SecondaryButton("Cancel", onCancel)
    }) {
        Spacer(Modifier.height(32.dp))
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { HeroIcon(Icons.Outlined.VerifiedUser) }
        Spacer(Modifier.height(28.dp))
        Text(tvName, style = MaterialTheme.typography.displaySmall, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(8.dp))
        Text(address, style = MaterialTheme.typography.bodyMedium, color = Cc.Secondary, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(24.dp))
        Panel {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("TV identity", style = MaterialTheme.typography.titleSmall, color = Cc.Secondary)
                Text(Pin.display(pin), style = MaterialTheme.typography.titleLarge.copy(fontFamily = FontFamily.Monospace))
                Text(
                    if (hintMatched) "Matches the TV found on this network. Next, type the code shown on the TV; this phone and the TV will then show the same confirmation code."
                    else "Next, type the code shown on the TV. Pairing only completes if both screens then show the same confirmation code.",
                    style = MaterialTheme.typography.bodyMedium, color = Cc.Secondary,
                )
            }
        }
    }
}

/** Code entry, always scoped to the TV just verified. */
@Composable
fun CodeEntryScreen(
    tvName: String,
    error: String?,
    busy: Boolean,
    onSubmit: (String) -> Unit = {},
    onCancel: () -> Unit = {},
) {
    var text by rememberSaveable { mutableStateOf("") }
    ScreenScaffold(header = { TitleBar("Enter pairing code", NavIcon.Close, onCancel) }, footer = {
        PrimaryButton(if (busy) "Checking…" else "Pair with $tvName", { onSubmit(text) }, enabled = !busy && text.count { it.isLetterOrDigit() } == 8)
    }) {
        Spacer(Modifier.height(24.dp))
        Text("On $tvName, open Pair a phone and type the code you see.", style = MaterialTheme.typography.bodyLarge, color = Cc.Secondary)
        Spacer(Modifier.height(20.dp))
        OutlinedTextField(
            value = text, onValueChange = { v -> text = v.uppercase().filter { it.isLetterOrDigit() || it == '-' }.take(9) },
            label = { Text("Pairing code") }, placeholder = { Text("7KQ4-MXD2") }, singleLine = true,
            isError = error != null, supportingText = error?.let { { Text(it) } },
            textStyle = MaterialTheme.typography.titleLarge.copy(letterSpacing = 3.sp),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Done, autoCorrectEnabled = false),
            keyboardActions = KeyboardActions(onDone = { onSubmit(text) }),
            colors = fieldColors(), modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** Manual address when discovery fails (client isolation, mDNS blocked, permission denied). */
@Composable
fun AddressEntryScreen(onSubmit: (String) -> Unit = {}, onCancel: () -> Unit = {}, error: String? = null) {
    var text by rememberSaveable { mutableStateOf("") }
    ScreenScaffold(header = { TitleBar("Enter TV address", NavIcon.Back, onCancel) }, footer = {
        PrimaryButton("Connect", { onSubmit(text) }, enabled = text.isNotBlank())
    }) {
        Spacer(Modifier.height(24.dp))
        Text("The TV shows its address under Pair a phone. You’ll check its code next, so a wrong address can’t pair.",
            style = MaterialTheme.typography.bodyLarge, color = Cc.Secondary)
        Spacer(Modifier.height(20.dp))
        OutlinedTextField(
            value = text, onValueChange = { text = it.trim().take(80) }, label = { Text("Address") }, placeholder = { Text("192.168.1.20 or tv.home.arpa") },
            singleLine = true, isError = error != null, supportingText = error?.let { { Text(it) } },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go, autoCorrectEnabled = false),
            keyboardActions = KeyboardActions(onGo = { onSubmit(text) }), colors = fieldColors(), modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** Pairing ended without approval, or the TV's identity did not match. */
@Composable
fun PairingProblemScreen(title: String, body: String, primary: String, onPrimary: () -> Unit, onClose: () -> Unit, warning: Boolean = false) {
    ScreenScaffold(header = { TitleBar(title, NavIcon.Close, onClose) }, footer = {
        PrimaryButton(primary, onPrimary)
        SecondaryButton("Close", onClose)
    }) {
        Spacer(Modifier.height(48.dp))
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            HeroIcon(Icons.Outlined.ErrorOutline, tint = if (warning) Cc.Warning else Cc.Mint, ring = if (warning) Color(0xFF2A2420) else Cc.Raised)
        }
        Spacer(Modifier.height(28.dp))
        Text(body, style = MaterialTheme.typography.bodyLarge, color = Cc.Secondary, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth()
            .semantics { liveRegion = LiveRegionMode.Polite })
    }
}

@Composable
fun BusyScreen(title: String, message: String, onClose: () -> Unit) {
    ScreenScaffold(header = { TitleBar(title, NavIcon.Close, onClose) }) {
        Spacer(Modifier.height(80.dp))
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Cc.Mint) }
        Spacer(Modifier.height(20.dp))
        Text(message, style = MaterialTheme.typography.bodyLarge, color = Cc.Secondary, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
    }
}

@Composable
fun fieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = Cc.Mint, unfocusedBorderColor = Color(0xFF33404C), focusedLabelColor = Cc.Mint, cursorColor = Cc.Mint,
    focusedContainerColor = Cc.Raised, unfocusedContainerColor = Cc.Raised, errorBorderColor = Cc.Warning, errorLabelColor = Cc.Warning,
    errorSupportingTextColor = Cc.Warning,
)

