package app.bedsync

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import app.bedsync.control.BedController
import app.bedsync.control.BedPort
import app.bedsync.control.LinkState
import app.bedsync.control.LinkStatus
import app.bedsync.control.Selection
import app.bedsync.control.Side
import app.bedsync.control.WriteKind
import app.bedsync.data.BedSlot
import app.bedsync.data.Features
import app.bedsync.ui.BedsScreen
import app.bedsync.ui.RemoteScreen
import app.bedsync.ui.SnoreScreen
import app.bedsync.snore.SnoreAction
import app.bedsync.snore.SnoreEpisode
import app.bedsync.snore.SnoreMonitor
import app.bedsync.snore.SnoreNight
import app.bedsync.snore.SnoreResponse
import app.bedsync.snore.SnoreSettings
import java.util.Calendar
import app.bedsync.ui.theme.BedSyncTheme
import app.bedsync.protocol.Position
import android.view.LayoutInflater
import android.widget.TextView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Renders the screens to app/build/screenshots so the layout can be checked by eye. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class ScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private class StubPort(override val side: Side, status: LinkStatus) : BedPort {
        override val state = MutableStateFlow(LinkState(status))
        override val repeatIntervalMs = 150L
        override fun sendCode(code: Int, kind: WriteKind) = true
    }

    private val slots = mapOf(
        Side.LEFT to BedSlot(Side.LEFT, "Left bed", "C4:3A:1F:00:12:01", "QRRM1201"),
        Side.RIGHT to BedSlot(Side.RIGHT, "Right bed", "C4:3A:1F:00:12:02", "QRRM1202"),
    )

    private fun remote(
        name: String,
        synced: Boolean,
        selection: Selection,
        right: LinkStatus = LinkStatus.CONNECTED,
        listeningFor: String? = null,
    ) {
        val ports = mapOf(Side.LEFT to StubPort(Side.LEFT, LinkStatus.CONNECTED), Side.RIGHT to StubPort(Side.RIGHT, right))
        val controller = BedController(ports, MainScope(), synced = synced, selection = selection)
        compose.setContent {
            BedSyncTheme {
                RemoteScreen(
                    controller = controller,
                    slots = slots,
                    states = ports.mapValues { it.value.state.value },
                    features = Features(),
                    bluetoothOn = true,
                    onOpenBeds = {},
                    onTurnOnBluetooth = {},
                    snoreListeningFor = listeningFor,
                )
            }
        }
        compose.onRoot().captureRoboImage("build/screenshots/$name.png")
    }

    @Test
    fun remoteSynced() = remote("remote_synced", synced = true, selection = Selection.LEFT)

    @Test
    fun remoteWhileListening() = remote("remote_listening", synced = false, selection = Selection.LEFT, listeningFor = "Right bed")

    @Test
    fun remoteBothNotSynced() = remote("remote_both", synced = false, selection = Selection.BOTH, right = LinkStatus.RETRYING)

    @Test
    @Config(qualifiers = "w411dp-h1700dp-xxhdpi")
    fun remoteWholePage() = remote("remote_whole_page", synced = false, selection = Selection.RIGHT)

    @Test
    @Config(qualifiers = "w411dp-h1500dp-xxhdpi")
    fun beds() {
        compose.setContent {
            BedSyncTheme {
                BedsScreen(
                    slots = slots + (Side.RIGHT to BedSlot(Side.RIGHT, "Right bed", null, null)),
                    states = mapOf(Side.LEFT to LinkState(LinkStatus.CONNECTED, "W1"), Side.RIGHT to LinkState(LinkStatus.NOT_SET)),
                    features = Features(),
                    onBack = {},
                    onChoose = {},
                    onRename = { _, _ -> },
                    onForget = {},
                    onReconnect = {},
                    onSwap = {},
                    onFeatures = {},
                    onOpenLog = {},
                    onAddWidget = {},
                    onAddTile = {},
                )
            }
        }
        compose.onRoot().captureRoboImage("build/screenshots/beds.png")
    }

    /** 27 November 2026 at [hour]:[minute], in the test's time zone. */
    private fun at(day: Int, hour: Int, minute: Int): Long =
        Calendar.getInstance().apply { clear(); set(2026, Calendar.NOVEMBER, day, hour, minute) }.timeInMillis

    private val history = listOf(
        SnoreNight(
            start = at(26, 23, 5),
            end = at(27, 6, 35),
            side = Side.RIGHT,
            response = SnoreResponse.ANTI_SNORE.label,
            episodes = listOf(
                SnoreEpisode(at(27, 1, 10), at(27, 1, 16), 94, -31),
                SnoreEpisode(at(27, 2, 40), at(27, 2, 52), 180, -28),
                SnoreEpisode(at(27, 4, 0), at(27, 4, 3), 41, -35),
            ),
            actions = listOf(
                SnoreAction(at(27, 1, 11), Side.RIGHT, SnoreAction.Kind.RESPONSE, ok = true, "Right bed to the Anti-snore position"),
                SnoreAction(at(27, 2, 41), Side.RIGHT, SnoreAction.Kind.RESPONSE, ok = false, "Right bed wasn't reachable"),
                SnoreAction(at(27, 2, 43), Side.RIGHT, SnoreAction.Kind.RESPONSE, ok = true, "Right bed to the Anti-snore position"),
            ),
        ),
        SnoreNight(
            start = at(27, 23, 12),
            end = null,
            side = Side.RIGHT,
            response = SnoreResponse.ANTI_SNORE.label,
            episodes = listOf(SnoreEpisode(at(28, 0, 40), at(28, 0, 44), 61, -33)),
            actions = listOf(SnoreAction(at(28, 0, 41), Side.RIGHT, SnoreAction.Kind.RESPONSE, ok = true, "Right bed to the Anti-snore position")),
        ),
    )

    private fun snore(name: String, live: SnoreMonitor.Live, settings: SnoreSettings, nights: List<SnoreNight>, expandFirst: Boolean = false) {
        compose.setContent {
            BedSyncTheme {
                SnoreScreen(
                    live = live,
                    settings = settings,
                    nights = nights,
                    slots = slots,
                    states = mapOf(Side.LEFT to LinkState(LinkStatus.CONNECTED), Side.RIGHT to LinkState(LinkStatus.CONNECTED)),
                    onBack = {},
                    onStart = {},
                    onStop = {},
                    onSettings = {},
                    onClearHistory = {},
                    now = at(28, 1, 5),
                )
            }
        }
        if (expandFirst) compose.onNodeWithText("Thu 26 Nov").performClick()
        compose.onRoot().captureRoboImage("build/screenshots/$name.png")
    }

    @Test
    @Config(qualifiers = "w411dp-h2300dp-xxhdpi")
    fun snoreListening() = snore(
        "snore_listening",
        SnoreMonitor.Live(
            listening = true, since = at(27, 23, 12), levelDb = -34.0, backgroundDb = -55.0, snoring = true,
            snores = 73, episodes = 1, responses = 1, nextResponseAt = at(28, 0, 56),
        ),
        SnoreSettings(side = Side.RIGHT),
        history,
        expandFirst = true,
    )

    @Test
    @Config(qualifiers = "w411dp-h2000dp-xxhdpi")
    fun snoreNotListening() = snore(
        "snore_settings",
        SnoreMonitor.Live(),
        SnoreSettings(side = Side.RIGHT, response = SnoreResponse.RAISE_HEAD, raiseSeconds = 4),
        emptyList(),
    )

    @Test
    fun aButtonWaitingForItsBedToConnect() {
        val ports = mapOf(Side.LEFT to StubPort(Side.LEFT, LinkStatus.CONNECTED), Side.RIGHT to StubPort(Side.RIGHT, LinkStatus.CONNECTING))
        val controller = BedController(ports, MainScope(), synced = false, selection = Selection.RIGHT)
        controller.pressPosition(Position.ZERO_G)
        compose.setContent {
            BedSyncTheme {
                RemoteScreen(
                    controller = controller,
                    slots = slots,
                    states = ports.mapValues { it.value.state.value },
                    features = Features(),
                    bluetoothOn = true,
                    onOpenBeds = {},
                    onTurnOnBluetooth = {},
                )
            }
        }
        compose.onRoot().captureRoboImage("build/screenshots/remote_waiting.png")
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-xxhdpi")
    fun widget() {
        compose.setContent {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color(0xFF39507A))
                    .padding(16.dp),
            ) {
                AndroidView(
                    modifier = Modifier.fillMaxWidth().height(84.dp),
                    factory = { context ->
                        LayoutInflater.from(context).inflate(R.layout.widget_bed, null).apply {
                            findViewById<TextView>(R.id.widget_status).text = "Bed Sync · both beds"
                        }
                    },
                )
            }
        }
        compose.onRoot().captureRoboImage("build/screenshots/widget.png")
    }
}
