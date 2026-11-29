package app.bedsync.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.bedsync.control.LinkState
import app.bedsync.control.LinkStatus
import app.bedsync.ui.theme.Connected
import app.bedsync.ui.theme.Offline
import app.bedsync.ui.theme.Waiting

/**
 * Reports a press and its end. [onPress] may refuse the press by returning false. [onEnd] gets
 * true when the finger lifted on the button, and false when it slid off or the button went away.
 */
private fun Modifier.pressAndRelease(
    onPress: () -> Boolean,
    onEnd: (lifted: Boolean) -> Unit,
    setPressed: (Boolean) -> Unit,
): Modifier = pointerInput(Unit) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false)
        if (!onPress()) return@awaitEachGesture
        setPressed(true)
        var lifted = false
        try {
            lifted = waitForUpOrCancellation() != null
        } finally {
            setPressed(false)
            onEnd(lifted)
        }
    }
}

/** A button that acts for as long as it is held, like the handset's arrow keys. */
@Composable
fun HoldButton(
    icon: ImageVector,
    description: String,
    onPress: () -> Boolean,
    onRelease: () -> Unit,
    modifier: Modifier = Modifier,
    waiting: Boolean = false,
) {
    val haptic = LocalHapticFeedback.current
    var pressed by remember { mutableStateOf(false) }
    val press by rememberUpdatedState(onPress)
    val release by rememberUpdatedState(onRelease)
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = if (pressed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = if (pressed) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
        modifier = modifier
            .height(68.dp)
            .semantics {
                role = Role.Button
                contentDescription = description
            }
            .pressAndRelease(
                onPress = {
                    press().also { if (it) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
                },
                onEnd = { release() },
                setPressed = { pressed = it },
            ),
    ) {
        Box(contentAlignment = Alignment.Center) {
            if (waiting) Connecting(28.dp) else Icon(icon, contentDescription = null, modifier = Modifier.size(36.dp))
        }
    }
}

/**
 * A preset button: a tap goes to the position; holding fills the button over three seconds and
 * then saves. [progress] is null unless this button is being held.
 */
@Composable
fun PositionButton(
    label: String,
    canSave: Boolean,
    progress: Float?,
    saved: Boolean,
    onPress: () -> Boolean,
    onRelease: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    waiting: Boolean = false,
) {
    var pressed by remember { mutableStateOf(false) }
    val press by rememberUpdatedState(onPress)
    val release by rememberUpdatedState(onRelease)
    val cancel by rememberUpdatedState(onCancel)
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = if (pressed) colors.primaryContainer else colors.surfaceContainerHigh,
        modifier = modifier
            .height(76.dp)
            .semantics {
                role = Role.Button
                contentDescription = if (canSave) "$label. Tap to go, hold to save" else label
            }
            .pressAndRelease(
                onPress = { press() },
                onEnd = { lifted -> if (lifted) release() else cancel() },
                setPressed = { pressed = it },
            ),
    ) {
        Box {
            if (progress != null) {
                Box(
                    Modifier
                        .fillMaxHeight()
                        .fillMaxWidth(progress)
                        .background(if (saved) colors.secondary.copy(alpha = 0.45f) else colors.primary.copy(alpha = 0.35f)),
                )
            }
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp)
                    .align(Alignment.Center),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(label, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
                if (waiting) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Connecting(12.dp)
                        Text("Connecting…", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                    }
                } else if (canSave) {
                    Text(
                        text = when {
                            saved -> "Saved"
                            progress != null -> "Keep holding to save"
                            else -> "Hold to save"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}

/** A plain one-press button for massage and light. */
@Composable
fun TapButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    waiting: Boolean = false,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = modifier.height(60.dp),
    ) {
        Row(
            Modifier.padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (waiting) {
                Connecting(18.dp)
            } else if (icon != null) {
                Icon(icon, contentDescription = null, modifier = Modifier.size(22.dp))
            }
            Text(label, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center)
        }
    }
}

/** Shown on a button whose press is waiting for its bed to connect. */
@Composable
private fun Connecting(size: androidx.compose.ui.unit.Dp) {
    CircularProgressIndicator(Modifier.size(size), strokeWidth = 2.dp, color = LocalContentColor.current)
}

@Composable
fun SectionHeader(title: String, hint: String? = null) {
    Column(Modifier.padding(top = 8.dp)) {
        Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        if (hint != null) {
            Text(hint, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

fun LinkState.shortText(): String = when (status) {
    LinkStatus.NOT_SET -> "Not set up"
    LinkStatus.OFF -> detail ?: "Not connected"
    LinkStatus.CONNECTING -> "Connecting…"
    LinkStatus.RETRYING -> "Searching…"
    LinkStatus.CONNECTED -> "Connected"
}

fun LinkState.longText(): String = when (status) {
    LinkStatus.RETRYING -> detail ?: "Searching…"
    else -> shortText()
}

fun LinkState.color(): Color = when (status) {
    LinkStatus.CONNECTED -> Connected
    LinkStatus.CONNECTING, LinkStatus.RETRYING -> Waiting
    LinkStatus.NOT_SET, LinkStatus.OFF -> Offline
}

@Composable
fun StatusLine(state: LinkState, long: Boolean = false) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(
            Modifier
                .size(9.dp)
                .clip(CircleShape)
                .background(state.color()),
        )
        Text(
            if (long) state.longText() else state.shortText(),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = if (long) 2 else 1,
        )
    }
}
