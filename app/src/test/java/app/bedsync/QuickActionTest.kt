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
import app.bedsync.quick.QuickActionRunner
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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

    /** Connects the way the repository does: waits up to 15 seconds for the link to be ready. */
    private fun TestScope.runner(left: Port, right: Port, synced: Boolean = false, selection: Selection = Selection.BOTH): QuickActionRunner {
        val ports = mapOf(Side.LEFT to left, Side.RIGHT to right)
        return QuickActionRunner(
            controller(left, right, synced, selection),
            connect = { side -> withTimeoutOrNull(15_000) { ports.getValue(side).state.first { it.status == LinkStatus.CONNECTED } } != null },
            name = { if (it == Side.LEFT) "Left bed" else "Right bed" },
        )
    }

    @Test
    fun stopReachesAConnectedBedWithoutWaitingForTheOther() = runTest {
        val left = Port(Side.LEFT, { currentTime })
        val right = Port(Side.RIGHT, { currentTime }, LinkStatus.RETRYING)
        val result = async { runner(left, right).run(QuickAction.STOP, setOf(Side.LEFT, Side.RIGHT)) }
        advanceTimeBy(200)
        runCurrent()
        assertTrue("the left bed stops at once", left.sent.isNotEmpty())
        assertTrue(left.sent.all { it == Codes.STOP })
        advanceTimeBy(20_000)
        assertEquals("Right bed isn't reachable, so it may still be moving.", result.await())
        assertTrue(right.sent.isEmpty())
    }

    @Test
    fun stopReachesABedTheMomentItConnects() = runTest {
        val left = Port(Side.LEFT, { currentTime })
        val right = Port(Side.RIGHT, { currentTime }, LinkStatus.CONNECTING)
        val result = async { runner(left, right).run(QuickAction.STOP, setOf(Side.LEFT, Side.RIGHT)) }
        advanceTimeBy(4_000)
        right.state.value = LinkState(LinkStatus.CONNECTED)
        advanceTimeBy(200)
        runCurrent()
        assertTrue(right.sent.isNotEmpty())
        assertTrue(right.sent.all { it == Codes.STOP })
        advanceTimeBy(2_000)
        assertNull(result.await())
    }

    @Test
    fun otherActionsWaitForEveryBedAndSendNothingIfOneIsUnreachable() = runTest {
        val left = Port(Side.LEFT, { currentTime })
        val right = Port(Side.RIGHT, { currentTime }, LinkStatus.RETRYING)
        val result = async { runner(left, right, synced = true).run(QuickAction.FLAT, setOf(Side.LEFT, Side.RIGHT)) }
        advanceTimeBy(20_000)
        assertEquals("Right bed isn't reachable.", result.await())
        assertTrue("synced beds stay level", left.sent.isEmpty())
    }

    @Test
    fun otherActionsGoOutOnceEveryBedIsConnected() = runTest {
        val left = Port(Side.LEFT, { currentTime })
        val right = Port(Side.RIGHT, { currentTime }, LinkStatus.CONNECTING)
        val result = async { runner(left, right, synced = true).run(QuickAction.FLAT, setOf(Side.LEFT, Side.RIGHT)) }
        advanceTimeBy(3_000)
        assertTrue(left.sent.isEmpty())
        right.state.value = LinkState(LinkStatus.CONNECTED)
        advanceTimeBy(2_000)
        assertNull(result.await())
        assertEquals(listOf(0x31, Codes.STOP), left.sent)
        assertEquals(left.sent, right.sent)
    }

    @Test
    fun theWidgetSaysWhatItDid() {
        assertEquals("Flat: both beds", QuickAction.FLAT.done("both beds"))
        assertEquals("Stopped both beds", QuickAction.STOP.done("both beds"))
    }
}
