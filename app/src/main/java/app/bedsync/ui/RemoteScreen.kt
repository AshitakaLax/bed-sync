package app.bedsync.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bed
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.BluetoothDisabled
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.Spa
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.bedsync.control.BedController
import app.bedsync.control.LinkState
import app.bedsync.control.Selection
import app.bedsync.control.Side
import app.bedsync.data.BedSlot
import app.bedsync.data.Features
import app.bedsync.protocol.Codes
import app.bedsync.protocol.Motor
import app.bedsync.protocol.Position
import app.bedsync.ui.theme.StopRed
import app.bedsync.ui.theme.StopRedPressed
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RemoteScreen(
    controller: BedController,
    slots: Map<Side, BedSlot>,
    states: Map<Side, LinkState>,
    features: Features,
    bluetoothOn: Boolean,
    onOpenBeds: () -> Unit,
    onTurnOnBluetooth: () -> Unit,
    onOpenSnore: () -> Unit = {},
    /** The bed the snore response moves, while listening; null otherwise. */
    snoreListeningFor: String? = null,
) {
    val synced by controller.synced.collectAsStateWithLifecycle()
    val selection by controller.selection.collectAsStateWithLifecycle()
    val moving by controller.moving.collectAsStateWithLifecycle()
    val save by controller.saveProgress.collectAsStateWithLifecycle()
    val waitingFor by controller.waitingFor.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val haptic = LocalHapticFeedback.current

    LaunchedEffect(controller) {
        controller.messages.collect { message ->
            snackbar.currentSnackbarData?.dismiss()
            launch { snackbar.showSnackbar(message) }
        }
    }
    LaunchedEffect(save?.saved) {
        if (save?.saved == true) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Bed Sync", fontWeight = FontWeight.SemiBold) },
                actions = {
                    IconButton(onClick = onOpenSnore) {
                        Icon(Icons.Rounded.Bedtime, contentDescription = "Snore response")
                    }
                    TextButton(onClick = onOpenBeds) {
                        Icon(Icons.Rounded.Tune, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Beds")
                    }
                },
            )
        },
        bottomBar = { StopBar(onStop = controller::stopAll) },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Spacer(Modifier.height(4.dp))
            if (!bluetoothOn) {
                NoticeCard(
                    icon = Icons.Rounded.BluetoothDisabled,
                    title = "Bluetooth is off",
                    text = "Turn it on to reach your beds.",
                    action = "Turn on",
                    onAction = onTurnOnBluetooth,
                )
            } else if (slots.values.none { it.isSetUp }) {
                NoticeCard(
                    icon = Icons.Rounded.Bed,
                    title = "Add your beds",
                    text = "Choose which bed is on the left and which is on the right. It takes a minute.",
                    action = "Set up beds",
                    onAction = onOpenBeds,
                )
            }

            if (snoreListeningFor != null) {
                Card(
                    onClick = onOpenSnore,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                ) {
                    Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Bedtime, contentDescription = null, tint = MaterialTheme.colorScheme.secondary)
                        Spacer(Modifier.width(12.dp))
                        Text(
                            "Listening for snoring. Moves $snoreListeningFor.",
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }

            BedSelector(slots, states, selection, synced, moving, onSelect = controller::select)
            SyncCard(synced, selection, slots, onToggle = controller::setSynced)

            SectionHeader("Move", "Hold to move. Let go to stop.")
            Motor.entries
                .filter { it != Motor.PILLOW || features.pillow }
                .filter { it != Motor.LUMBAR || features.lumbar }
                .forEach { motor -> MotorRow(motor, controller, waitingFor) }

            SectionHeader("Positions", "Tap to go there. Hold for 3 seconds to save where the bed is now.")
            Position.entries.chunked(2).forEach { pair ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    pair.forEach { position ->
                        val mine = save?.takeIf { it.position == position }
                        PositionButton(
                            label = position.label,
                            canSave = position.save != null,
                            progress = mine?.fraction,
                            saved = mine?.saved == true,
                            onPress = { controller.pressPosition(position) },
                            onRelease = { controller.releasePosition(position) },
                            onCancel = { controller.cancelPosition(position) },
                            modifier = Modifier.weight(1f),
                            waiting = waitingFor == position.label,
                        )
                    }
                }
            }

            if (features.massage) {
                SectionHeader("Massage")
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TapButton("Head", { controller.tap(Codes.MASSAGE_HEAD, "Head massage") }, Modifier.weight(1f), Icons.Rounded.Spa, waitingFor == "Head massage")
                    TapButton("Foot", { controller.tap(Codes.MASSAGE_FOOT, "Foot massage") }, Modifier.weight(1f), Icons.Rounded.Spa, waitingFor == "Foot massage")
                    TapButton("Mode", { controller.tap(Codes.MASSAGE_MODE, "Massage mode") }, Modifier.weight(1f), waiting = waitingFor == "Massage mode")
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TapButton("Timer / off", { controller.tap(Codes.MASSAGE_TIMER_ALL_OFF, "Massage timer") }, Modifier.weight(1.4f), waiting = waitingFor == "Massage timer")
                    TapButton("10 min", { controller.tap(Codes.MASSAGE_10_MIN, "10 minutes") }, Modifier.weight(1f), waiting = waitingFor == "10 minutes")
                    TapButton("20 min", { controller.tap(Codes.MASSAGE_20_MIN, "20 minutes") }, Modifier.weight(1f), waiting = waitingFor == "20 minutes")
                    TapButton("30 min", { controller.tap(Codes.MASSAGE_30_MIN, "30 minutes") }, Modifier.weight(1f), waiting = waitingFor == "30 minutes")
                }
            }

            if (features.light) {
                SectionHeader("Light")
                TapButton("Under-bed light on / off", { controller.tap(Codes.LIGHT, "Light") }, Modifier.fillMaxWidth(), Icons.Rounded.Lightbulb, waitingFor == "Light")
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun NoticeCard(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    text: String,
    action: String,
    onAction: () -> Unit,
) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(32.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(text, style = MaterialTheme.typography.bodyMedium)
            }
            Button(onClick = onAction) { Text(action) }
        }
    }
}

/** Left, Both, Right: which bed the buttons control. */
@Composable
private fun BedSelector(
    slots: Map<Side, BedSlot>,
    states: Map<Side, LinkState>,
    selection: Selection,
    synced: Boolean,
    moving: BedController.Moving?,
    onSelect: (Selection) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        BedChoice(Side.LEFT, slots, states, selection, synced, moving, onSelect, Modifier.weight(1f).fillMaxHeight())
        BothChoice(selected = selection == Selection.BOTH, onClick = { onSelect(Selection.BOTH) }, modifier = Modifier.weight(0.7f).fillMaxHeight())
        BedChoice(Side.RIGHT, slots, states, selection, synced, moving, onSelect, Modifier.weight(1f).fillMaxHeight())
    }
}

@Composable
private fun BedChoice(
    side: Side,
    slots: Map<Side, BedSlot>,
    states: Map<Side, LinkState>,
    selection: Selection,
    synced: Boolean,
    moving: BedController.Moving?,
    onSelect: (Selection) -> Unit,
    modifier: Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val chosen = selection.side == side
    val mirrors = synced && selection.side == side.other
    val included = chosen || selection == Selection.BOTH || mirrors
    val badge = when {
        moving != null && side in moving.targets -> "Moving"
        mirrors -> "Copies"
        chosen -> "Controlling"
        selection == Selection.BOTH -> "Included"
        else -> null
    }
    Card(
        onClick = { onSelect(if (side == Side.LEFT) Selection.LEFT else Selection.RIGHT) },
        modifier = modifier,
        colors = CardDefaults.cardColors(
            containerColor = when {
                chosen || selection == Selection.BOTH -> colors.primaryContainer
                mirrors -> colors.secondaryContainer
                else -> colors.surfaceContainer
            },
        ),
        border = if (included) null else BorderStroke(1.dp, colors.outlineVariant),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Rounded.Bed, contentDescription = null, modifier = Modifier.size(20.dp))
                Text(
                    slots.getValue(side).name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            StatusLine(states.getValue(side))
            Text(
                badge ?: " ",
                style = MaterialTheme.typography.labelSmall,
                color = if (mirrors) colors.secondary else colors.primary,
            )
        }
    }
}

@Composable
private fun BothChoice(selected: Boolean, onClick: () -> Unit, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    Card(
        onClick = onClick,
        modifier = modifier,
        colors = CardDefaults.cardColors(containerColor = if (selected) colors.primaryContainer else colors.surfaceContainer),
        border = if (selected) null else BorderStroke(1.dp, colors.outlineVariant),
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .padding(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Row {
                Icon(Icons.Rounded.Bed, contentDescription = null, modifier = Modifier.size(18.dp))
                Icon(Icons.Rounded.Bed, contentDescription = null, modifier = Modifier.size(18.dp))
            }
            Text("Both", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun SyncCard(synced: Boolean, selection: Selection, slots: Map<Side, BedSlot>, onToggle: (Boolean) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val subtitle = when {
        !synced -> "Off. Each bed moves on its own."
        selection.side != null ->
            "On. ${slots.getValue(selection.side.other).name} copies every move of ${slots.getValue(selection.side).name}."
        else -> "On. Both beds move together."
    }
    Card(
        colors = CardDefaults.cardColors(containerColor = if (synced) colors.secondaryContainer else colors.surfaceContainer),
        modifier = Modifier.toggleable(value = synced, role = Role.Switch, onValueChange = onToggle),
    ) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(
                if (synced) Icons.Rounded.Link else Icons.Rounded.LinkOff,
                contentDescription = null,
                tint = if (synced) colors.secondary else colors.onSurfaceVariant,
                modifier = Modifier.size(28.dp),
            )
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text("Sync beds", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = if (synced) colors.onSecondaryContainer else colors.onSurfaceVariant)
            }
            Spacer(Modifier.width(8.dp))
            Switch(
                checked = synced,
                onCheckedChange = null,
                colors = SwitchDefaults.colors(checkedTrackColor = colors.secondary, checkedThumbColor = colors.onSecondary),
            )
        }
    }
}

@Composable
private fun MotorRow(motor: Motor, controller: BedController, waitingFor: String?) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(motor.label, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(0.9f))
        HoldButton(
            icon = Icons.Rounded.KeyboardArrowUp,
            description = "${motor.label} up",
            onPress = { controller.startHold(motor.up, "${motor.label} up") },
            onRelease = controller::endHold,
            modifier = Modifier.weight(1f),
            waiting = waitingFor == "${motor.label} up",
        )
        HoldButton(
            icon = Icons.Rounded.KeyboardArrowDown,
            description = "${motor.label} down",
            onPress = { controller.startHold(motor.down, "${motor.label} down") },
            onRelease = controller::endHold,
            modifier = Modifier.weight(1f),
            waiting = waitingFor == "${motor.label} down",
        )
    }
}

/** Always visible. Acts on touch-down, not on release, so it is as quick as possible. */
@Composable
private fun StopBar(onStop: () -> Unit) {
    val haptic = LocalHapticFeedback.current
    var pressed by remember { mutableStateOf(false) }
    Surface(color = MaterialTheme.colorScheme.background) {
        Box(
            Modifier
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(horizontal = 16.dp, vertical = 10.dp),
        ) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = if (pressed) StopRedPressed else StopRed,
                contentColor = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(64.dp)
                    .semantics {
                        role = Role.Button
                        onClick(label = "Stop both beds") {
                            onStop()
                            true
                        }
                    }
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false)
                            onStop()
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            pressed = true
                            waitForUpOrCancellation()
                            pressed = false
                        }
                    },
            ) {
                Row(horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Stop, contentDescription = null, modifier = Modifier.size(30.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("STOP", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                }
            }
        }
    }
}
