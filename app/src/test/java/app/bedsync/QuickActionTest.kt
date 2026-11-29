package app.bedsync

import app.bedsync.control.BedController
import app.bedsync.control.BedPort
import app.bedsync.control.LinkState
import app.bedsync.control.LinkStatus
import app.bedsync.control.Selection
import app.bedsync.control.Side
import app.bedsync.control.WriteKind
import app.bedsync.protocol.Codes
import app.bedsync.quick.QuickAction
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The tiles' and widget's actions, sent through the remote's controller. */
@OptIn(ExperimentalCoroutinesApi::class)
class QuickActionTest {
    private class Port(override val side: Side, private val clock: () -> Long, status: LinkStatus = LinkStatus.CONNECTED) : BedPort {
        val sent = mutableListOf<Int>()
        override val state = MutableStateFlow(LinkState(status))
        override val repeatIntervalMs = 150L

        override fun sendCode(code: Int, kind: WriteKind): Boolean {
            if (state.value.status != LinkStatus.CONNECTED) return false
            sent += code
            return true
        }
    }

    private fun TestScope.controller(left: Port, right: Port, synced: Boolean, selection: Selection) =
        BedController(mapOf(Side.LEFT to left, Side.RIGHT to right), backgroundScope, synced = synced, selection = selection)

    private fun TestScope.settle() {
        advanceTimeBy(1_000)
        runCurrent()
    }

    @Test
    fun eachActionSendsItsCodeToTheBedsTheRemoteControls() = runTest {
        val expected = mapOf(
            QuickAction.FLAT to 0x31,
            QuickAction.ZERO_G to 0x45,
            QuickAction.ANTI_SNORE to 0x46,
            QuickAction.MEMORY to 0x2E,
            QuickAction.LIGHT to Codes.LIGHT,
        )
        for ((action, code) in expected) {
            val left = Port(Side.LEFT, { currentTime })
            val right = Port(Side.RIGHT, { currentTime })
            assertTrue(action.perform(controller(left, right, synced = false, selection = Selection.RIGHT)))
            settle()
            assertEquals("$action", listOf(code, Codes.STOP), right.sent)
            assertTrue("$action", left.sent.isEmpty())
        }
    }

    @Test
    fun syncSendsTheActionToBothBeds() = runTest {
        val left = Port(Side.LEFT, { currentTime })
        val right = Port(Side.RIGHT, { currentTime })
        QuickAction.FLAT.perform(controller(left, right, synced = true, selection = Selection.LEFT))
        settle()
        assertEquals(listOf(0x31, Codes.STOP), left.sent)
        assertEquals(left.sent, right.sent)
    }

    @Test
    fun stopReachesBothBedsWhateverIsSelected() = runTest {
        val left = Port(Side.LEFT, { currentTime })
        val right = Port(Side.RIGHT, { currentTime })
        QuickAction.STOP.perform(controller(left, right, synced = false, selection = Selection.LEFT))
        settle()
        assertEquals(listOf(Codes.STOP, Codes.STOP), left.sent)
        assertEquals(listOf(Codes.STOP, Codes.STOP), right.sent)
    }

    @Test
    fun anActionWaitsForABedStillConnecting() = runTest {
        val left = Port(Side.LEFT, { currentTime })
        val right = Port(Side.RIGHT, { currentTime }, LinkStatus.CONNECTING)
        assertTrue(QuickAction.ZERO_G.perform(controller(left, right, synced = false, selection = Selection.RIGHT)))
        advanceTimeBy(3_000)
        right.state.value = LinkState(LinkStatus.CONNECTED)
        settle()
        assertEquals(listOf(0x45, Codes.STOP), right.sent)
    }

    @Test
    fun theWidgetSaysWhatItDid() {
        assertEquals("Flat: both beds", QuickAction.FLAT.done("both beds"))
        assertEquals("Stopped both beds", QuickAction.STOP.done("both beds"))
    }
}
