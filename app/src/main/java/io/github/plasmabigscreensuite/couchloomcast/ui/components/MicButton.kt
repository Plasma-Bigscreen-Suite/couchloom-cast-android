package io.github.plasmabigscreensuite.couchloomcast.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.plasmabigscreensuite.couchloomcast.ui.theme.Cc

/** How the assistant's button looks and answers. */
data class MicModel(
    /** What TalkBack says it is, and how to use it or why it can't be used. */
    val label: String,
    val state: String,
    /** A press speaks at once. Otherwise a tap opens the panel, which explains or asks first. */
    val live: Boolean,
    /** Drawn dimmed: the assistant can't be used now. */
    val dimmed: Boolean = false,
    /** Only typed requests are possible here. */
    val typing: Boolean = false,
) {
    val icon: ImageVector get() = if (typing) Icons.Outlined.Keyboard else Icons.Outlined.Mic
}

/** What the assistant's button does. */
data class MicActions(
    val onDown: () -> Unit = {},
    val onUp: () -> Unit = {},
    /** The button went away under the finger: nobody meant to send what was said. */
    val onAbort: () -> Unit = {},
    val onOpen: () -> Unit = {},
)

/**
 * One button for tap and hold: it reports finger down and finger up and leaves the difference to the
 * voice session. The finger may slide while it holds; scrolling never takes the press away. TalkBack,
 * a switch and a hardware key make a tap, so holding is never needed.
 */
fun Modifier.pressToTalk(a: MicActions, enabled: Boolean = true): Modifier = composed {
    val haptics = LocalHapticFeedback.current
    val actions by rememberUpdatedState(a)
    val on by rememberUpdatedState(enabled)
    val presses = remember { MutableInteractionSource() }
    fun down() { haptics.performHapticFeedback(HapticFeedbackType.ContextClick); actions.onDown() }
    fun tap(): Boolean { if (on) { down(); actions.onUp() }; return on }
    Modifier
        .indication(presses, ripple())
        .onKeyEvent { e -> e.type == KeyEventType.KeyUp && (e.key == Key.Enter || e.key == Key.DirectionCenter || e.key == Key.Spacebar) && tap() }
        .focusable(interactionSource = presses)
        .semantics { onClick { tap() } }
        .pointerInput(Unit) {
            awaitEachGesture {
                val first = awaitFirstDown()
                first.consume()
                if (!on) return@awaitEachGesture
                val press = PressInteraction.Press(first.position)
                presses.tryEmit(press)
                down()
                var lifted = false
                try {
                    do {
                        val e = awaitPointerEvent()
                        // A gesture that Android or a disappearing button ends arrives as an "up" that is already used.
                        lifted = e.changes.none { it.pressed || it.isConsumed }
                        e.changes.forEach { it.consume() }
                    } while (e.changes.any { it.pressed })
                } finally {
                    presses.tryEmit(PressInteraction.Release(press))
                    if (lifted) actions.onUp() else actions.onAbort()
                }
            }
        }
}

private fun Modifier.mic(m: MicModel, a: MicActions): Modifier =
    (if (m.live) pressToTalk(a) else clickable(onClick = a.onOpen))
        .semantics(mergeDescendants = true) { role = Role.Button; contentDescription = m.label; stateDescription = m.state }

/** The button beside the TV's name on the remote (P09). */
@Composable
fun MicButton(m: MicModel, a: MicActions, size: Dp = 66.dp) {
    val shape = RoundedCornerShape(16.dp)
    val alpha = if (m.dimmed) 0.5f else 1f
    Box(
        Modifier.size(size).clip(shape).background(Cc.MintTint.copy(alpha = alpha)).border(1.dp, if (m.dimmed) Cc.Hairline else Cc.MintEdge, shape).mic(m, a),
        contentAlignment = Alignment.Center,
    ) { Icon(m.icon, null, Modifier.size(28.dp), tint = if (m.dimmed) Cc.Secondary else Cc.Mint) }
}

/** The assistant's tile next to Link, Photos and File on the dashboard (P05). */
@Composable
fun MicTile(m: MicModel, a: MicActions, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(18.dp)
    Column(
        modifier.heightIn(min = 88.dp).clip(shape).background(Cc.Raised).border(1.dp, Cc.Hairline, shape).mic(m, a).padding(vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        Icon(m.icon, null, Modifier.size(26.dp), tint = if (m.dimmed) Cc.Secondary else Cc.Mint)
        Spacer(Modifier.height(8.dp))
        Text("Ask", style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold), color = if (m.dimmed) Cc.Secondary else Cc.Text)
    }
}

/** The round button in the assistant's panel. It stays in place for the whole turn, so a finger can hold it. */
@Composable
fun TalkButton(icon: ImageVector, label: String, a: MicActions, enabled: Boolean, size: Dp = 76.dp) {
    Box(
        Modifier.size(size).clip(CircleShape).background(if (enabled) Cc.Mint else Cc.Mint.copy(alpha = 0.3f)).pressToTalk(a, enabled)
            .semantics(mergeDescendants = true) {
                role = Role.Button; contentDescription = label
                if (!enabled) this[androidx.compose.ui.semantics.SemanticsProperties.Disabled] = Unit
            },
        contentAlignment = Alignment.Center,
    ) { Icon(icon, null, Modifier.size(34.dp), tint = Cc.OnMint) }
}
