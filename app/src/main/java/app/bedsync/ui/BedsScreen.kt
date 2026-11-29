package app.bedsync.ui

import android.os.Build
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Bed
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Widgets
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.bedsync.ble.BedScanner
import app.bedsync.control.LinkState
import app.bedsync.control.LinkStatus
import app.bedsync.control.Side
import app.bedsync.data.BedRepository
import app.bedsync.data.BedSlot
import app.bedsync.data.Features
import app.bedsync.quick.QuickAction
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BedsScreen(
    slots: Map<Side, BedSlot>,
    states: Map<Side, LinkState>,
    features: Features,
    onBack: () -> Unit,
    onChoose: (Side) -> Unit,
    onRename: (Side, String) -> Unit,
    onForget: (Side) -> Unit,
    onReconnect: (Side) -> Unit,
    onSwap: () -> Unit,
    onFeatures: (Features) -> Unit,
    onOpenLog: () -> Unit,
    /** Null where the launcher can't pin a widget for the app. */
    onAddWidget: (() -> Unit)? = null,
    /** Null before Android 13, which can't add a tile for the app. */
    onAddTile: ((QuickAction) -> Unit)? = null,
) {
    var renaming by remember { mutableStateOf<Side?>(null) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Your beds", fontWeight = FontWeight.SemiBold) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                "Pick which bed is on the left and which is on the right, then give them names you'll recognise.",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Side.entries.forEach { side ->
                BedSlotCard(
                    slot = slots.getValue(side),
                    state = states.getValue(side),
                    onChoose = { onChoose(side) },
                    onRename = { renaming = side },
                    onForget = { onForget(side) },
                    onReconnect = { onReconnect(side) },
                )
            }
            OutlinedButton(onClick = onSwap, enabled = slots.values.any { it.isSetUp }, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Rounded.SwapHoriz, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Swap left and right")
            }
            QuickControlsCard(onAddWidget, onAddTile)
            FeaturesCard(features, onFeatures)
            TipsCard()
            TextButton(onClick = onOpenLog, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                Text("Bluetooth log, for troubleshooting")
            }
            Spacer(Modifier.height(16.dp))
        }
    }
    renaming?.let { side ->
        RenameDialog(
            current = slots.getValue(side).name,
            onDone = {
                onRename(side, it)
                renaming = null
            },
            onDismiss = { renaming = null },
        )
    }
}

@Composable
private fun BedSlotCard(
    slot: BedSlot,
    state: LinkState,
    onChoose: () -> Unit,
    onRename: () -> Unit,
    onForget: () -> Unit,
    onReconnect: () -> Unit,
) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                slot.side.defaultName.uppercase(Locale.ROOT),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(slot.name, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
                IconButton(onClick = onRename) { Icon(Icons.Rounded.Edit, contentDescription = "Rename ${slot.name}") }
            }
            if (slot.isSetUp) {
                Text(
                    "${slot.deviceName ?: "Unnamed device"} · ${slot.address}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                StatusLine(state, long = true)
            } else {
                Text("No bed chosen yet.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onChoose) {
                    Icon(Icons.Rounded.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (slot.isSetUp) "Change bed" else "Choose bed")
                }
                if (slot.isSetUp) {
                    if (state.status != LinkStatus.CONNECTED) TextButton(onClick = onReconnect) { Text("Retry") }
                    TextButton(onClick = onForget) { Text("Forget") }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun QuickControlsCard(onAddWidget: (() -> Unit)?, onAddTile: ((QuickAction) -> Unit)?) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Quick controls", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(
                "Move the beds without opening the app, even from the lock screen. Tiles and the widget move the beds " +
                    "the remote has selected, with Sync as it is set; STOP stops both.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (onAddWidget != null) {
                OutlinedButton(onClick = onAddWidget, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Rounded.Widgets, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Add the widget to the home screen")
                }
            } else {
                Text(
                    "To add the widget, touch and hold the home screen, tap Widgets, and find Bed Sync.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            Text("Quick Settings tiles", style = MaterialTheme.typography.labelLarge)
            if (onAddTile != null) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    QuickAction.entries.forEach { action ->
                        AssistChip(
                            onClick = { onAddTile(action) },
                            label = { Text(action.label) },
                            leadingIcon = { Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp)) },
                        )
                    }
                }
            } else {
                Text(
                    "Swipe down twice from the top of the screen, tap the pencil, and drag the Bed Sync tiles into place.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}

@Composable
private fun FeaturesCard(features: Features, onChange: (Features) -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(Modifier.padding(vertical = 8.dp)) {
            Text(
                "Buttons to show",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
            FeatureRow("Pillow tilt", features.pillow) { onChange(features.copy(pillow = it)) }
            FeatureRow("Lumbar", features.lumbar) { onChange(features.copy(lumbar = it)) }
            FeatureRow("Massage", features.massage) { onChange(features.copy(massage = it)) }
            FeatureRow("Under-bed light", features.light) { onChange(features.copy(light = it)) }
        }
    }
}

@Composable
private fun FeatureRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .toggleable(value = checked, role = Role.Switch, onValueChange = onChange)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = null)
    }
}

@Composable
private fun TipsCard() {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Good to know", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            listOf(
                "A bed accepts one phone at a time. Close the SVEN & SON app before using this one.",
                "Sync copies the moves you make in this app. Moves made with the handheld remote are not copied.",
                "This app lets go of the beds 30 seconds after you leave it, so other phones can connect.",
                "If a bed stops answering, tap Retry, or turn Bluetooth off and on.",
            ).forEach { tip ->
                Row {
                    Text("•  ", style = MaterialTheme.typography.bodyMedium)
                    Text(tip, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun RenameDialog(current: String, onDone: (String) -> Unit, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf(current) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Rename bed") },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it.take(24) },
                singleLine = true,
                label = { Text("Name") },
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
            )
        },
        confirmButton = { TextButton(onClick = { onDone(text) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Lists nearby devices so the user can pick the bed for [side]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChooseBedSheet(repository: BedRepository, side: Side, onDismiss: () -> Unit) {
    DisposableEffect(side) {
        repository.beginChoosingBed()
        onDispose { repository.endChoosingBed() }
    }
    val found by repository.scanner.found.collectAsStateWithLifecycle()
    val scanning by repository.scanner.scanning.collectAsStateWithLifecycle()
    val problem by repository.scanner.problem.collectAsStateWithLifecycle()
    val slots by repository.slots.collectAsStateWithLifecycle()
    var showAll by remember { mutableStateOf(false) }
    val shown = found.filter { showAll || it.likelyBed }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Choose the ${side.defaultName.lowercase(Locale.ROOT)}", style = MaterialTheme.typography.headlineSmall)
            Text(
                "Make sure the bed has power. Richmat beds usually appear with a name that starts with four letters ending in RM, such as QRRM.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (scanning) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    Text("Looking for beds…", style = MaterialTheme.typography.bodyMedium)
                } else {
                    Text("Finished looking.", style = MaterialTheme.typography.bodyMedium)
                    TextButton(onClick = repository.scanner::start) { Text("Look again") }
                }
            }
            problem?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
            Row(
                Modifier.toggleable(value = showAll, role = Role.Checkbox, onValueChange = { showAll = it }),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(checked = showAll, onCheckedChange = null)
                Spacer(Modifier.width(8.dp))
                Text("Show every Bluetooth device", style = MaterialTheme.typography.bodyMedium)
            }
            HorizontalDivider()
            if (shown.isEmpty()) {
                Text(
                    when {
                        scanning -> "Nothing yet. Beds can take a few seconds to show up."
                        Build.VERSION.SDK_INT < Build.VERSION_CODES.S ->
                            "No beds found. On Android 11 and older, Location must be on to find Bluetooth devices."
                        else -> "No beds found. Check the bed has power, then look again, or show every device."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 12.dp),
                )
            }
            LazyColumn(Modifier.heightIn(max = 420.dp)) {
                items(shown, key = { it.address }) { device ->
                    val owner = slots.values.firstOrNull { it.address == device.address }
                    val takenByOther = owner != null && owner.side != side
                    DeviceRow(device, owner, takenByOther) {
                        repository.assign(side, device.address, device.name)
                        onDismiss()
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun DeviceRow(device: BedScanner.Found, owner: BedSlot?, takenByOther: Boolean, onPick: () -> Unit) {
    val signal = when {
        device.rssi > -60 -> "strong signal"
        device.rssi > -80 -> "good signal"
        else -> "weak signal"
    }
    val note = when {
        takenByOther -> "Already your ${owner!!.side.defaultName.lowercase(Locale.ROOT)}"
        owner != null -> "Current choice"
        else -> null
    }
    ListItem(
        headlineContent = { Text(device.name ?: "Unnamed device", fontWeight = FontWeight.SemiBold) },
        supportingContent = { Text(listOfNotNull(device.address, signal, note).joinToString(" · ")) },
        leadingContent = {
            Icon(if (device.likelyBed) Icons.Rounded.Bed else Icons.Rounded.Bluetooth, contentDescription = null)
        },
        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        modifier = Modifier
            .clickable(enabled = !takenByOther, onClick = onPick)
            .padding(vertical = 2.dp),
    )
}
