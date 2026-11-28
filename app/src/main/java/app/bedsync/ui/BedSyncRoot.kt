package app.bedsync.ui

import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.bedsync.ble.Permissions
import app.bedsync.control.Side
import app.bedsync.data.BedRepository

private enum class Screen { REMOTE, BEDS, LOG }

@Composable
fun BedSyncRoot(repository: BedRepository) {
    val context = LocalContext.current
    var screen by rememberSaveable { mutableStateOf(Screen.REMOTE) }
    var choosing by remember { mutableStateOf<Side?>(null) }
    var granted by remember { mutableStateOf(Permissions.granted(context)) }
    var asked by rememberSaveable { mutableStateOf(false) }

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        asked = true
        granted = Permissions.granted(context)
        if (granted) repository.activate()
    }
    val enableBluetooth = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {}

    // Back from the system settings page: pick up a permission granted there.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        val now = Permissions.granted(context)
        if (now && !granted) repository.activate()
        granted = now
    }

    BackHandler(enabled = screen != Screen.REMOTE) {
        screen = if (screen == Screen.LOG) Screen.BEDS else Screen.REMOTE
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        if (!granted) {
            PermissionScreen(
                askedBefore = asked,
                onAllow = { permissionLauncher.launch(Permissions.required) },
                onOpenSettings = {
                    context.startActivity(
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)),
                    )
                },
            )
            return@Surface
        }

        val slots by repository.slots.collectAsStateWithLifecycle()
        val left by repository.links.getValue(Side.LEFT).state.collectAsStateWithLifecycle()
        val right by repository.links.getValue(Side.RIGHT).state.collectAsStateWithLifecycle()
        val features by repository.features.collectAsStateWithLifecycle()
        val bluetoothOn by repository.bluetoothOn.collectAsStateWithLifecycle()
        val states = mapOf(Side.LEFT to left, Side.RIGHT to right)

        when (screen) {
            Screen.REMOTE -> RemoteScreen(
                controller = repository.controller,
                slots = slots,
                states = states,
                features = features,
                bluetoothOn = bluetoothOn,
                onOpenBeds = { screen = Screen.BEDS },
                onTurnOnBluetooth = { enableBluetooth.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)) },
            )
            Screen.BEDS -> BedsScreen(
                slots = slots,
                states = states,
                features = features,
                onBack = { screen = Screen.REMOTE },
                onChoose = { choosing = it },
                onRename = repository::rename,
                onForget = repository::forget,
                onReconnect = repository::reconnect,
                onSwap = repository::swap,
                onFeatures = repository::setFeatures,
                onOpenLog = { screen = Screen.LOG },
            )
            Screen.LOG -> LogScreen(repository.log, onBack = { screen = Screen.BEDS })
        }
        choosing?.let { side -> ChooseBedSheet(repository, side, onDismiss = { choosing = null }) }
    }
}

@Composable
private fun PermissionScreen(askedBefore: Boolean, onAllow: () -> Unit, onOpenSettings: () -> Unit) {
    Column(
        Modifier
            .fillMaxSize()
            .padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(Icons.Rounded.Bluetooth, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(72.dp))
        Spacer(Modifier.height(24.dp))
        Text("Bed Sync needs Bluetooth", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
        Spacer(Modifier.height(12.dp))
        Text(
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                "It uses Bluetooth to find your beds and send them commands. It does not use your location."
            } else {
                "It uses Bluetooth to find your beds and send them commands. Android 11 and older call this permission Location; the app does not track where you are."
            },
            style = MaterialTheme.typography.bodyLarge,
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(28.dp))
        Button(onClick = onAllow, modifier = Modifier.fillMaxWidth().height(52.dp)) { Text("Allow Bluetooth") }
        if (askedBefore) {
            Spacer(Modifier.height(8.dp))
            TextButton(onClick = onOpenSettings) { Text("Open app settings") }
        }
    }
}
