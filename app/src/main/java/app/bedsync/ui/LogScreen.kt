package app.bedsync.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.bedsync.ble.BleLog
import app.bedsync.control.Side
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Every frame sent and received, so a problem with a bed can be seen and shared. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LogScreen(log: BleLog, onBack: () -> Unit) {
    val entries by log.entries.collectAsStateWithLifecycle()
    val clipboard = LocalClipboardManager.current
    val list = rememberLazyListState()
    val format = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
    fun line(entry: BleLog.Entry): String {
        val who = when (entry.side) {
            Side.LEFT -> "L"
            Side.RIGHT -> "R"
            null -> "-"
        }
        return "${format.format(Date(entry.timeMs))}  $who  ${entry.text}"
    }
    LaunchedEffect(entries.size) {
        if (entries.isNotEmpty()) list.scrollToItem(entries.lastIndex)
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Bluetooth log", fontWeight = FontWeight.SemiBold) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back") }
                },
                actions = {
                    IconButton(onClick = { clipboard.setText(AnnotatedString(entries.joinToString("\n", transform = ::line))) }) {
                        Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy log")
                    }
                    IconButton(onClick = log::clear) { Icon(Icons.Rounded.DeleteSweep, contentDescription = "Clear log") }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            state = list,
            modifier = Modifier
                .padding(padding)
                .fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            if (entries.isEmpty()) {
                item { Text("Nothing yet. Connect to a bed and press a button.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            items(entries) { entry ->
                Text(line(entry), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
