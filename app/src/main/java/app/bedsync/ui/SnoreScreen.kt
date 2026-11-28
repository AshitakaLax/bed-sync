package app.bedsync.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.bedsync.control.LinkState
import app.bedsync.control.Side
import app.bedsync.data.BedSlot
import app.bedsync.snore.Sensitivity
import app.bedsync.snore.SnoreAction
import app.bedsync.snore.SnoreMonitor
import app.bedsync.snore.SnoreNight
import app.bedsync.snore.SnoreResponse
import app.bedsync.snore.SnoreSettings
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SnoreScreen(
    live: SnoreMonitor.Live,
    settings: SnoreSettings,
    nights: List<SnoreNight>,
    slots: Map<Side, BedSlot>,
    states: Map<Side, LinkState>,
    onBack: () -> Unit,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onSettings: (SnoreSettings) -> Unit,
    onClearHistory: () -> Unit,
    now: Long = System.currentTimeMillis(),
) {
    val times = rememberTimeFormat()
    var confirmClear by remember { mutableStateOf(false) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Snore response", fontWeight = FontWeight.SemiBold) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back") }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            Modifier.padding(padding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item { ListenCard(live, settings, slots, states, times, now, onStart, onStop) }
            item { SettingsCard(settings, slots, locked = live.listening || live.startingUp, onSettings) }
            item { PrivacyNote() }
            item {
                Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Snore tracker", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                        Text("Every night you listened, newest first.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (nights.isNotEmpty()) TextButton(onClick = { confirmClear = true }) { Text("Clear") }
                }
            }
            if (nights.isEmpty()) {
                item {
                    Text(
                        "Nothing yet. Nights appear here once you've listened.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            items(nights.asReversed(), key = { it.start }) { night ->
                NightCard(night, current = live.listening && night.end == null && night == nights.last(), times, now)
            }
        }
    }
    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Clear the snore tracker?") },
            text = { Text("This deletes every night's record from this phone.") },
            confirmButton = {
                TextButton(onClick = {
                    onClearHistory()
                    confirmClear = false
                }) { Text("Clear") }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } },
        )
    }
}

/** Times in the phone's own 12- or 24-hour style. */
@Composable
private fun rememberTimeFormat(): DateFormat {
    val context = LocalContext.current
    return remember(context) { android.text.format.DateFormat.getTimeFormat(context) }
}

private fun DateFormat.at(ms: Long): String = format(Date(ms))

private fun span(ms: Long): String {
    val minutes = ms / 60_000
    return when {
        minutes < 1 -> "under a minute"
        minutes < 60 -> "$minutes min"
        minutes % 60 == 0L -> "${minutes / 60} h"
        else -> "${minutes / 60} h ${minutes % 60} min"
    }
}

@Composable
private fun ListenCard(
    live: SnoreMonitor.Live,
    settings: SnoreSettings,
    slots: Map<Side, BedSlot>,
    states: Map<Side, LinkState>,
    times: DateFormat,
    now: Long,
    onStart: () -> Unit,
    onStop: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val bed = slots.getValue(settings.side)
    Card(colors = CardDefaults.cardColors(containerColor = if (live.listening) colors.secondaryContainer else colors.surfaceContainer)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Bedtime, contentDescription = null, tint = if (live.listening) colors.secondary else colors.primary, modifier = Modifier.size(30.dp))
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        when {
                            live.listening -> "Listening since ${times.at(live.since ?: now)}"
                            live.startingUp -> "Starting…"
                            else -> "Not listening"
                        },
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                    if (live.listening) {
                        Text(
                            if (live.snoring) "Snoring now" else "Quiet",
                            style = MaterialTheme.typography.labelLarge,
                            color = if (live.snoring) colors.secondary else colors.onSurfaceVariant,
                        )
                    }
                }
                if (live.startingUp) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
            }
            if (live.listening) {
                SoundMeter(live)
                Text(
                    "${live.snores} ${if (live.snores == 1) "snore" else "snores"} · " +
                        "${live.episodes} snoring ${if (live.episodes == 1) "spell" else "spells"} · " +
                        "${live.responses} ${if (live.responses == 1) "response" else "responses"}",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(nextResponseText(live, times, now), style = MaterialTheme.typography.bodyMedium, color = colors.onSecondaryContainer)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${bed.name}: ", style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
                    StatusLine(states.getValue(settings.side))
                }
                if (!live.modelReady) {
                    Warning("The snore model couldn't load on this phone, so music or talk may be taken for snoring. Consider Low sensitivity.")
                }
                OutlinedButton(onClick = onStop, modifier = Modifier.fillMaxWidth().height(52.dp)) { Text("Stop listening") }
            } else {
                Text(
                    "Start when you go to bed. If Bed Sync hears snoring, it moves ${bed.name}: " +
                        settings.response.label.replaceFirstChar { it.lowercase() } + ". Leave the phone near the bed, charging.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                )
                if (!bed.isSetUp) Warning("${bed.name} isn't set up yet, so snoring will be tracked but nothing will move.")
                live.problem?.let { Warning(it) }
                Button(onClick = onStart, enabled = !live.startingUp, modifier = Modifier.fillMaxWidth().height(52.dp)) {
                    Text("Start listening")
                }
            }
        }
    }
}

private fun nextResponseText(live: SnoreMonitor.Live, times: DateFormat, now: Long): String {
    val next = live.nextResponseAt
    return when {
        next == null -> "No more responses tonight: the nightly limit is reached."
        next <= now -> "Will respond if snoring is heard."
        live.responses == 0 -> "First response possible from ${times.at(next)}."
        else -> "Next response possible from ${times.at(next)}."
    }
}

@Composable
private fun SoundMeter(live: SnoreMonitor.Live) {
    // -80 dB (a silent room) to -10 dB (very loud).
    fun fraction(db: Double) = ((db + 80) / 70).toFloat().coerceIn(0f, 1f)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Sound level", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        LinearProgressIndicator(
            progress = { fraction(live.levelDb) },
            modifier = Modifier.fillMaxWidth().height(8.dp),
            color = if (live.snoring) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary,
            trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
            drawStopIndicator = {},
        )
    }
}

@Composable
private fun Warning(text: String) {
    Row(verticalAlignment = Alignment.Top) {
        Icon(Icons.Rounded.WarningAmber, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SettingsCard(settings: SnoreSettings, slots: Map<Side, BedSlot>, locked: Boolean, onChange: (SnoreSettings) -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("When snoring is heard", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            if (locked) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Lock, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Stop listening to change these.", style = MaterialTheme.typography.bodyMedium)
                }
            }

            Setting("Move this bed", "Only this bed moves, even when Sync is on. One phone can't tell who is snoring.") {
                Side.entries.forEach { side ->
                    Choice(slots.getValue(side).name, settings.side == side, !locked) { onChange(settings.copy(side = side)) }
                }
            }

            Column {
                SnoreResponse.entries.forEach { response ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .selectable(settings.response == response, enabled = !locked, role = Role.RadioButton) {
                                onChange(settings.copy(response = response))
                            }
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = settings.response == response, onClick = null, enabled = !locked)
                        Spacer(Modifier.width(8.dp))
                        Text(response.label, style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }

            if (settings.response == SnoreResponse.RAISE_HEAD) {
                Column {
                    Text("How far", style = MaterialTheme.typography.labelLarge)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = { onChange(settings.copy(raiseSeconds = settings.raiseSeconds - 1)) },
                            enabled = !locked && settings.raiseSeconds > SnoreSettings.RAISE_SECONDS.first,
                        ) { Icon(Icons.Rounded.Remove, contentDescription = "Less") }
                        Text("${settings.raiseSeconds} seconds of the head motor", style = MaterialTheme.typography.bodyLarge)
                        IconButton(
                            onClick = { onChange(settings.copy(raiseSeconds = settings.raiseSeconds + 1)) },
                            enabled = !locked && settings.raiseSeconds < SnoreSettings.RAISE_SECONDS.last,
                        ) { Icon(Icons.Rounded.Add, contentDescription = "More") }
                    }
                }
                Setting("Lower it again after quiet for") {
                    SnoreSettings.LOWER_AFTER_CHOICES.forEach { minutes ->
                        Choice(if (minutes == 0) "Never" else "$minutes min", settings.lowerAfterQuietMin == minutes, !locked) {
                            onChange(settings.copy(lowerAfterQuietMin = minutes))
                        }
                    }
                }
            }

            Setting("Wait after starting", "Time to fall asleep: snoring is tracked but nothing moves.") {
                SnoreSettings.START_DELAY_CHOICES.forEach { minutes ->
                    Choice(if (minutes == 0) "None" else "$minutes min", settings.startDelayMin == minutes, !locked) {
                        onChange(settings.copy(startDelayMin = minutes))
                    }
                }
            }
            Setting("Time between responses") {
                SnoreSettings.COOLDOWN_CHOICES.forEach { minutes ->
                    Choice("$minutes min", settings.cooldownMin == minutes, !locked) { onChange(settings.copy(cooldownMin = minutes)) }
                }
            }
            Setting("Most responses a night") {
                SnoreSettings.MAX_CHOICES.forEach { count ->
                    Choice("$count", settings.maxResponses == count, !locked) { onChange(settings.copy(maxResponses = count)) }
                }
            }
            Setting("Sensitivity", "Higher hears quieter snoring sooner, but is easier to fool.") {
                Sensitivity.entries.forEach { level ->
                    Choice(level.label, settings.sensitivity == level, !locked) { onChange(settings.copy(sensitivity = level)) }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Setting(title: String, hint: String? = null, choices: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, style = MaterialTheme.typography.labelLarge)
        if (hint != null) Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { choices() }
    }
}

@Composable
private fun Choice(label: String, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    FilterChip(selected = selected, onClick = onClick, enabled = enabled, label = { Text(label) })
}

@Composable
private fun PrivacyNote() {
    Text(
        "Sound is analysed on this phone as it arrives. It is never recorded, saved or sent anywhere; the tracker keeps only times and loudness.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 4.dp),
    )
}

@Composable
private fun NightCard(night: SnoreNight, current: Boolean, times: DateFormat, now: Long) {
    var open by rememberSaveable(night.start) { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val end = if (current) now else night.lastSeen
    val date = remember(night.start) { SimpleDateFormat("EEE d MMM", Locale.getDefault()).format(Date(night.start)) }
    Card(
        colors = CardDefaults.cardColors(containerColor = colors.surfaceContainer),
        modifier = Modifier.clickable { open = !open },
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(if (current) "Tonight · $date" else date, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        "${times.at(night.start)} – ${if (current) "now" else times.at(end)} · ${span(end - night.start)}" +
                            if (!current && night.end == null) " · stopped unexpectedly" else "",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                    )
                }
                Icon(if (open) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, contentDescription = if (open) "Hide details" else "Show details")
            }
            Text(
                "${night.episodes.size} snoring ${if (night.episodes.size == 1) "spell" else "spells"} · " +
                    "${span(night.snoringMs)} snoring · ${night.responses} ${if (night.responses == 1) "response" else "responses"}",
                style = MaterialTheme.typography.bodyMedium,
            )
            NightTimeline(night, end)
            if (open) {
                val rows = night.episodes.map { it.start to "Snoring for ${span(it.end - it.start)} (${it.snores} snores)" } +
                    night.actions.map { it.time to (if (it.ok) "" else "Failed: ") + it.text }
                if (rows.isEmpty()) Text("No snoring heard.", style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                rows.sortedBy { it.first }.forEach { (time, text) ->
                    Row {
                        Text(times.at(time), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant, modifier = Modifier.width(76.dp))
                        Text(text, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
    }
}

/** The night as a bar: snoring spells in teal, responses as ticks above, failures in red. */
@Composable
private fun NightTimeline(night: SnoreNight, end: Long) {
    val colors = MaterialTheme.colorScheme
    val length = (end - night.start).coerceAtLeast(1L).toFloat()
    Canvas(
        Modifier
            .fillMaxWidth()
            .height(26.dp),
    ) {
        val barTop = size.height * 0.4f
        val barHeight = size.height * 0.6f
        fun x(time: Long) = ((time - night.start) / length).coerceIn(0f, 1f) * size.width
        drawRoundRect(colors.surfaceContainerHighest, Offset(0f, barTop), Size(size.width, barHeight), CornerRadius(6f, 6f))
        night.episodes.forEach { episode ->
            val left = x(episode.start)
            drawRect(colors.secondary, Offset(left, barTop), Size((x(episode.end) - left).coerceAtLeast(3f), barHeight))
        }
        night.actions.forEach { action ->
            val color = when {
                !action.ok -> colors.error
                action.kind == SnoreAction.Kind.LOWER -> colors.onSurfaceVariant
                else -> colors.primary
            }
            drawRect(color, Offset(x(action.time) - 2f, 0f), Size(4f, size.height))
        }
    }
}
