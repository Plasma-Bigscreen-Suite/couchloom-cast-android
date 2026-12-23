package io.github.plasmabigscreensuite.couchloomcast.ui.screens

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Autorenew
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.InstallMobile
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.plasmabigscreensuite.couchloomcast.ui.components.InfoNote
import io.github.plasmabigscreensuite.couchloomcast.ui.components.NavIcon
import io.github.plasmabigscreensuite.couchloomcast.ui.components.Panel
import io.github.plasmabigscreensuite.couchloomcast.ui.components.PanelDivider
import io.github.plasmabigscreensuite.couchloomcast.ui.components.PanelRow
import io.github.plasmabigscreensuite.couchloomcast.ui.components.PrimaryButton
import io.github.plasmabigscreensuite.couchloomcast.ui.components.ScreenScaffold
import io.github.plasmabigscreensuite.couchloomcast.ui.components.SecondaryButton
import io.github.plasmabigscreensuite.couchloomcast.ui.components.SectionHeader
import io.github.plasmabigscreensuite.couchloomcast.ui.components.TitleBar
import io.github.plasmabigscreensuite.couchloomcast.ui.components.ToggleRow
import io.github.plasmabigscreensuite.couchloomcast.ui.theme.Cc
import io.github.plasmabigscreensuite.couchloomcast.update.UpdateUi
import io.github.plasmabigscreensuite.couchloomcast.update.UpdateUi.Phase

/** App updates: the installed version, the last check, the update button and the automatic-update switches. */
@Composable
fun UpdatesScreen(
    u: UpdateUi,
    checked: String,
    onCheck: () -> Unit = {},
    onUpdate: () -> Unit = {},
    onConfirm: () -> Unit = {},
    onAllow: () -> Unit = {},
    onAuto: (Boolean) -> Unit = {},
    onWifiOnly: (Boolean) -> Unit = {},
    onBack: () -> Unit = {},
) {
    ScreenScaffold(header = { TitleBar("App updates", NavIcon.Back, onBack) }, footer = if (!u.enabled) null else ({
        when {
            u.phase == Phase.CHECKING -> PrimaryButton("Checking…", {}, enabled = false)
            u.phase == Phase.DOWNLOADING -> PrimaryButton("Downloading…", {}, enabled = false)
            u.phase == Phase.INSTALLING -> PrimaryButton("Installing…", {}, enabled = false)
            u.phase == Phase.CONFIRM -> PrimaryButton("Install version ${u.available}", onConfirm, icon = Icons.Outlined.InstallMobile)
            u.phase == Phase.ALLOW_INSTALLS -> PrimaryButton("Allow installs from this app", onAllow, icon = Icons.Outlined.VerifiedUser)
            u.available != null -> {
                PrimaryButton("Update now", onUpdate, icon = Icons.Outlined.SystemUpdate)
                SecondaryButton("Check again", onCheck)
            }
            else -> PrimaryButton("Check for updates", onCheck, icon = Icons.Outlined.Autorenew)
        }
    })) {
        Spacer(Modifier.height(14.dp))
        Panel {
            PanelRow("Couchloom Cast ${u.installed}", if (u.enabled) checked else "Development build", Icons.Outlined.SystemUpdate, chevron = false,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        }
        val result = if (u.enabled) u.result else "This build was made for development and never updates itself. Install a release from GitHub to get updates."
        if (result != null) {
            Spacer(Modifier.height(14.dp))
            val warn = u.phase == Phase.ALLOW_INSTALLS || result.contains("Nothing was installed") || result.contains("wasn’t installed")
            InfoNote(result, if (warn) Icons.Outlined.WarningAmber else Icons.Outlined.Info,
                tint = if (warn) Cc.Warning else Cc.Mint, textColor = if (warn) Cc.Text else Cc.Secondary)
        }
        Spacer(Modifier.height(26.dp))
        SectionHeader("Automatic updates", color = Cc.Secondary)
        Spacer(Modifier.height(8.dp))
        Panel {
            ToggleRow("Automatic updates", "Checks once a day, overnight, and installs when the app isn’t in use",
                Icons.Outlined.Autorenew, u.auto, onAuto, enabled = u.enabled)
            PanelDivider()
            ToggleRow("Only on Wi-Fi", "Download updates on unmetered networks", Icons.Outlined.Wifi, u.wifiOnly, onWifiOnly,
                enabled = u.enabled && u.auto)
        }
        Spacer(Modifier.height(20.dp))
        InfoNote("Updates come from this app’s releases on GitHub. Before Android installs one, the app checks its SHA-256 checksum and that it is signed with the same key as the app you have. Nothing about you or this phone is sent.",
            Icons.Outlined.VerifiedUser)
        Spacer(Modifier.height(16.dp))
    }
}
