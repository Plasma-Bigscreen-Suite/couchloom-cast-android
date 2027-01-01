package io.github.plasmabigscreensuite.couchloomcast.ui.screens

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.QueryStats
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.plasmabigscreensuite.couchloomcast.core.MirrorDetails
import io.github.plasmabigscreensuite.couchloomcast.core.MirrorProfile
import io.github.plasmabigscreensuite.couchloomcast.ui.components.InfoNote
import io.github.plasmabigscreensuite.couchloomcast.ui.components.NavIcon
import io.github.plasmabigscreensuite.couchloomcast.ui.components.Panel
import io.github.plasmabigscreensuite.couchloomcast.ui.components.PanelDivider
import io.github.plasmabigscreensuite.couchloomcast.ui.components.PanelRow
import io.github.plasmabigscreensuite.couchloomcast.ui.components.ScreenScaffold
import io.github.plasmabigscreensuite.couchloomcast.ui.components.SectionHeader
import io.github.plasmabigscreensuite.couchloomcast.ui.components.TitleBar
import io.github.plasmabigscreensuite.couchloomcast.ui.components.ToggleRow
import io.github.plasmabigscreensuite.couchloomcast.ui.theme.Cc

/** P28 Mirroring quality: used from the next time mirroring starts. */
@Composable
fun MirrorQualityScreen(selected: MirrorProfile, onPick: (MirrorProfile) -> Unit = {}, onBack: () -> Unit = {}) {
    ScreenScaffold(header = { TitleBar("Mirroring quality", NavIcon.Back, onBack) }) {
        Spacer(Modifier.height(12.dp))
        Text("Used the next time you mirror your screen.", style = MaterialTheme.typography.bodyLarge, color = Cc.Secondary)
        Spacer(Modifier.height(18.dp))
        Panel {
            MirrorProfile.entries.forEachIndexed { i, p ->
                if (i > 0) PanelDivider()
                ChoiceRow(p.label, p.summary, p == selected, Icons.Outlined.Tune) { onPick(p) }
            }
        }
        Spacer(Modifier.height(18.dp))
        InfoNote("If your phone or TV can’t do the chosen quality, the closest one that works is used.", Icons.Outlined.Info)
    }
}

/** The quality row of the mirror screen: a choice before mirroring, what is in use while it runs. */
@Composable
fun MirrorQualityRow(profile: MirrorProfile, inUse: String?, onQuality: () -> Unit) {
    if (inUse == null) PanelRow("Quality", profile.label, Icons.Outlined.Tune, onClick = onQuality)
    else PanelRow("Quality", inUse, Icons.Outlined.Tune)
}

/** Connection details while mirroring, off until asked for: measured values, or "Not available". */
@Composable
fun MirrorDetailsPanel(open: Boolean, sections: List<MirrorDetails.Section>, waiting: Boolean = false, onOpen: (Boolean) -> Unit) {
    Panel {
        ToggleRow("Connection details", "Measure the video while you mirror", Icons.Outlined.QueryStats, open, onOpen)
        if (open && sections.isEmpty()) {
            PanelDivider()
            PanelRow(if (waiting) "Nothing to measure while mirroring waits" else "Measuring…")
        }
    }
    if (open) sections.forEach { s ->
        Spacer(Modifier.height(22.dp))
        SectionHeader(s.title, color = Cc.Secondary)
        Spacer(Modifier.height(8.dp))
        Panel(Modifier.padding(bottom = 2.dp)) {
            s.rows.forEachIndexed { i, r ->
                if (i > 0) PanelDivider()
                Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.padding(horizontal = 16.dp, vertical = 9.dp)) {
                    Text(r.label, style = MaterialTheme.typography.bodyMedium, color = Cc.Secondary, modifier = Modifier.weight(0.4f))
                    Text(r.value, style = MaterialTheme.typography.bodyMedium, color = if (r.value == MirrorDetails.MISSING) Cc.Secondary else Cc.Text,
                        textAlign = TextAlign.End, modifier = Modifier.weight(0.6f))
                }
            }
        }
    }
}
