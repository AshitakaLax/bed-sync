package app.bedsync

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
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
import app.bedsync.ui.theme.BedSyncTheme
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

    private fun remote(name: String, synced: Boolean, selection: Selection, right: LinkStatus = LinkStatus.CONNECTED) {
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
                )
            }
        }
        compose.onRoot().captureRoboImage("build/screenshots/$name.png")
    }

    @Test
    fun remoteSynced() = remote("remote_synced", synced = true, selection = Selection.LEFT)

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
                )
            }
        }
        compose.onRoot().captureRoboImage("build/screenshots/beds.png")
    }
}
