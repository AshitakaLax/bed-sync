package app.bedsync

import app.bedsync.control.BedController
import app.bedsync.control.BedPort
import app.bedsync.control.LinkState
import app.bedsync.control.LinkStatus
import app.bedsync.control.Selection
import app.bedsync.control.Side
import app.bedsync.control.WriteKind
import app.bedsync.protocol.Codes
import app.bedsync.protocol.Motor
import app.bedsync.protocol.Position
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private const val STOP = Codes.STOP

/** Runs everything due in the next second. advanceUntilIdle() skips backgroundScope, where the controller runs. */
@OptIn(ExperimentalCoroutinesApi::class)
private fun TestScope.settle() {
    advanceTimeBy(1_000)
    runCurrent()
}

@OptIn(ExperimentalCoroutinesApi::class)
class BedControllerTest {
    private class FakePort(
        override val side: Side,
        private val clock: () -> Long,
        connected: Boolean = true,
    ) : BedPort {
        val sent = mutableListOf<Pair<Long, Int>>()
        override val state = MutableStateFlow(LinkState(if (connected) LinkStatus.CONNECTED else LinkStatus.OFF))
        override val repeatIntervalMs = 150L

        override fun sendCode(code: Int, kind: WriteKind): Boolean {
            if (state.value.status != LinkStatus.CONNECTED) return false
            sent += clock() to code
            return true
        }

        var wakes = 0

        override fun wake() {
            wakes++
        }

        fun disconnect() {
            state.value = LinkState(LinkStatus.RETRYING)
        }

        fun connecting() {
            state.value = LinkState(LinkStatus.CONNECTING)
        }

        fun connect() {
            state.value = LinkState(LinkStatus.CONNECTED)
        }
    }

    private class Rig(scope: TestScope, synced: Boolean, selection: Selection, rightConnected: Boolean = true) {
        val left = FakePort(Side.LEFT, { scope.currentTime })
        val right = FakePort(Side.RIGHT, { scope.currentTime }, rightConnected)
        val messages = mutableListOf<String>()
        val controller = BedController(
            ports = mapOf(Side.LEFT to left, Side.RIGHT to right),
            scope = scope.backgroundScope,
            synced = synced,
            selection = selection,
        )

        init {
            scope.backgroundScope.launch(UnconfinedTestDispatcher(scope.testScheduler)) {
                controller.messages.collect { messages += it }
            }
        }
    }

    @Test
    fun tapGoesOnlyToTheSelectedBed() = runTest {
        val rig = Rig(this, synced = false, selection = Selection.LEFT)
        assertTrue(rig.controller.pressPosition(Position.FLAT))
        settle()
        assertEquals(listOf(0L to 0x31, 150L to STOP), rig.left.sent)
        assertTrue(rig.right.sent.isEmpty())
    }

    @Test
    fun bothSelectionControlsBothBeds() = runTest {
        val rig = Rig(this, synced = false, selection = Selection.BOTH)
        rig.controller.tap(Codes.LIGHT, "Light")
        settle()
        assertEquals(listOf(0L to Codes.LIGHT, 150L to STOP), rig.left.sent)
        assertEquals(rig.left.sent, rig.right.sent)
    }

    @Test
    fun syncMirrorsAHoldOnOneBedToTheOther() = runTest {
        val rig = Rig(this, synced = true, selection = Selection.LEFT)
        assertTrue(rig.controller.startHold(Motor.HEAD.up, "Head up"))
        advanceTimeBy(400)
        rig.controller.endHold()
        settle()
        val expected = listOf(0L to 0x24, 150L to 0x24, 300L to 0x24, 450L to STOP)
        assertEquals(expected, rig.left.sent)
        assertEquals(expected, rig.right.sent)
    }

    @Test
    fun withoutSyncTheOtherBedStaysStill() = runTest {
        val rig = Rig(this, synced = false, selection = Selection.RIGHT)
        rig.controller.startHold(Motor.FEET.down, "Feet down")
        advanceTimeBy(200)
        rig.controller.endHold()
        settle()
        assertEquals(listOf(0L to 0x27, 150L to 0x27, 250L to STOP), rig.right.sent)
        assertTrue(rig.left.sent.isEmpty())
    }

    @Test
    fun syncRefusesWhenTheOtherBedIsOffline() = runTest {
        val rig = Rig(this, synced = true, selection = Selection.LEFT, rightConnected = false)
        assertFalse(rig.controller.startHold(Motor.HEAD.up, "Head up"))
        settle()
        assertTrue(rig.left.sent.isEmpty())
        assertEquals(1, rig.messages.size)
        assertTrue(rig.messages.single().startsWith("Sync is on"))
    }

    @Test
    fun turningSyncOffLetsOneBedMoveAlone() = runTest {
        val rig = Rig(this, synced = true, selection = Selection.LEFT, rightConnected = false)
        rig.controller.setSynced(false)
        assertTrue(rig.controller.tap(Codes.LIGHT, "Light"))
        settle()
        assertEquals(2, rig.left.sent.size)
    }

    @Test
    fun losingOneBedDuringASyncedMoveStopsBoth() = runTest {
        val rig = Rig(this, synced = true, selection = Selection.LEFT)
        rig.controller.startHold(Motor.HEAD.up, "Head up")
        advanceTimeBy(200)
        rig.right.disconnect()
        advanceTimeBy(200)
        runCurrent()
        assertEquals(STOP, rig.left.sent.last().second)
        assertEquals(1, rig.messages.size)
        assertTrue(rig.messages.single().contains("both beds stopped"))
        assertEquals(null, rig.controller.moving.value)
        // The later release must not send anything more.
        val count = rig.left.sent.size
        rig.controller.endHold()
        settle()
        assertEquals(count, rig.left.sent.size)
    }

    @Test
    fun shortPressOnAPositionRecallsIt() = runTest {
        val rig = Rig(this, synced = false, selection = Selection.LEFT)
        rig.controller.pressPosition(Position.ZERO_G)
        advanceTimeBy(500)
        rig.controller.releasePosition(Position.ZERO_G)
        settle()
        assertEquals(listOf(500L to 0x45, 650L to STOP), rig.left.sent)
    }

    @Test
    fun holdingAPositionForThreeSecondsSavesIt() = runTest {
        val rig = Rig(this, synced = true, selection = Selection.LEFT)
        rig.controller.pressPosition(Position.MEMORY)
        advanceTimeBy(3_001)
        assertTrue(rig.controller.saveProgress.value!!.saved)
        advanceTimeBy(499)
        rig.controller.releasePosition(Position.MEMORY)
        settle()
        val expected = listOf(3_000L to 0x2B, 3_650L to STOP)
        assertEquals(expected, rig.left.sent)
        assertEquals(expected, rig.right.sent)
        assertEquals(listOf("Memory saved on both beds."), rig.messages)
    }

    @Test
    fun slidingOffAPositionSendsNothing() = runTest {
        val rig = Rig(this, synced = false, selection = Selection.LEFT)
        rig.controller.pressPosition(Position.ANTI_SNORE)
        advanceTimeBy(1_000)
        rig.controller.cancelPosition(Position.ANTI_SNORE)
        settle()
        assertTrue(rig.left.sent.isEmpty())
    }

    @Test
    fun aHeldMotorStopsByItselfAfterThirtySeconds() = runTest {
        val rig = Rig(this, synced = false, selection = Selection.LEFT)
        rig.controller.startHold(Motor.FEET.up, "Feet up")
        advanceTimeBy(30_001)
        assertEquals(30_000L to STOP, rig.left.sent.last())
        assertTrue(rig.messages.single().startsWith("Stopped after 30 seconds"))
    }

    @Test
    fun stopReachesBothBedsWhateverIsSelected() = runTest {
        val rig = Rig(this, synced = false, selection = Selection.LEFT)
        rig.controller.stopAll()
        settle()
        assertEquals(listOf(0L to STOP, 100L to STOP), rig.left.sent)
        assertEquals(listOf(0L to STOP, 100L to STOP), rig.right.sent)
    }

    @Test
    fun aSecondPressIsIgnoredWhileOneIsHeld() = runTest {
        val rig = Rig(this, synced = false, selection = Selection.LEFT)
        assertTrue(rig.controller.startHold(Motor.HEAD.up, "Head up"))
        assertFalse(rig.controller.startHold(Motor.FEET.up, "Feet up"))
        assertFalse(rig.controller.tap(Codes.LIGHT, "Light"))
        rig.controller.endHold()
        settle()
        assertTrue(rig.left.sent.none { it.second == 0x26 || it.second == Codes.LIGHT })
    }

    @Test
    fun anAutomaticPressMovesOnlyItsBedEvenWhenSynced() = runTest {
        val rig = Rig(this, synced = true, selection = Selection.LEFT)
        assertEquals(BedController.AutoResult.DONE, rig.controller.tapOn(Side.RIGHT, Position.ANTI_SNORE.recall))
        settle()
        assertEquals(listOf(0L to 0x46, 150L to STOP), rig.right.sent)
        assertTrue(rig.left.sent.isEmpty())
    }

    @Test
    fun aPressWaitsUntilAnAutomaticTapHasSentItsStop() = runTest {
        val rig = Rig(this, synced = false, selection = Selection.RIGHT)
        rig.controller.tapOn(Side.RIGHT, Position.ANTI_SNORE.recall)
        advanceTimeBy(50)
        assertFalse(rig.controller.startHold(Motor.HEAD.up, "Head up"))
        settle()
        assertTrue(rig.controller.startHold(Motor.HEAD.up, "Head up"))
        runCurrent()
        rig.controller.endHold()
        settle()
        assertEquals(listOf(0x46, STOP, 0x24, STOP), rig.right.sent.map { it.second })
    }

    @Test
    fun anAutomaticMoveRunsForItsDurationOnItsBedOnly() = runTest {
        val rig = Rig(this, synced = true, selection = Selection.BOTH)
        val result = async { rig.controller.moveOn(Side.RIGHT, Motor.HEAD.up, "Snore response", 400) }
        settle()
        assertEquals(BedController.AutoResult.DONE, result.await())
        assertEquals(listOf(0L to 0x24, 150L to 0x24, 300L to 0x24, 450L to STOP), rig.right.sent)
        assertTrue(rig.left.sent.isEmpty())
    }

    @Test
    fun anAutomaticMoveWaitsForTheUser() = runTest {
        val rig = Rig(this, synced = false, selection = Selection.RIGHT)
        rig.controller.startHold(Motor.FEET.up, "Feet up")
        assertEquals(BedController.AutoResult.BUSY, rig.controller.moveOn(Side.RIGHT, Motor.HEAD.up, "Snore response", 400))
        assertEquals(BedController.AutoResult.BUSY, rig.controller.tapOn(Side.RIGHT, 0x46))
        rig.controller.endHold()
        settle()
    }

    @Test
    fun stopInterruptsAnAutomaticMove() = runTest {
        val rig = Rig(this, synced = false, selection = Selection.LEFT)
        val result = async { rig.controller.moveOn(Side.RIGHT, Motor.HEAD.up, "Snore response", 4_000) }
        advanceTimeBy(500)
        rig.controller.stopAll()
        settle()
        assertEquals(BedController.AutoResult.INTERRUPTED, result.await())
        assertEquals(STOP, rig.right.sent.last().second)
        assertTrue(rig.right.sent.none { it.first > 600 && it.second == 0x24 })
    }

    @Test
    fun anAutomaticMoveNeedsItsBedConnected() = runTest {
        val rig = Rig(this, synced = false, selection = Selection.LEFT, rightConnected = false)
        assertEquals(BedController.AutoResult.NOT_CONNECTED, rig.controller.tapOn(Side.RIGHT, 0x46))
        assertEquals(BedController.AutoResult.NOT_CONNECTED, rig.controller.moveOn(Side.RIGHT, 0x24, "Snore response", 400))
    }

    // Presses made while a bed is still connecting.

    @Test
    fun aTapWaitsForItsBedToConnect() = runTest {
        val rig = Rig(this, synced = false, selection = Selection.RIGHT)
        rig.right.connecting()
        assertTrue(rig.controller.tap(Codes.LIGHT, "Light"))
        assertEquals("Light", rig.controller.waitingFor.value)
        advanceTimeBy(2_000)
        rig.right.connect()
        settle()
        assertEquals(listOf(2_000L to Codes.LIGHT, 2_150L to STOP), rig.right.sent)
        assertEquals(null, rig.controller.waitingFor.value)
        assertTrue(rig.messages.isEmpty())
    }

    @Test
    fun aHoldStillHeldWhenItsBedConnectsStartsMoving() = runTest {
        val rig = Rig(this, synced = false, selection = Selection.RIGHT)
        rig.right.connecting()
        assertTrue(rig.controller.startHold(Motor.HEAD.up, "Head up"))
        advanceTimeBy(1_000)
        rig.right.connect()
        advanceTimeBy(400)
        rig.controller.endHold()
        settle()
        assertEquals(listOf(1_000L to 0x24, 1_150L to 0x24, 1_300L to 0x24, 1_450L to STOP), rig.right.sent)
    }

    @Test
    fun aHoldLetGoBeforeItsBedConnectsNeverMoves() = runTest {
        val rig = Rig(this, synced = false, selection = Selection.RIGHT)
        rig.right.connecting()
        rig.controller.startHold(Motor.HEAD.up, "Head up")
        advanceTimeBy(500)
        rig.controller.endHold()
        assertEquals(null, rig.controller.waitingFor.value)
        rig.right.connect()
        settle()
        assertTrue(rig.right.sent.isEmpty())
    }

    @Test
    fun aQuickPositionTapRecallsOnceConnected() = runTest {
        val rig = Rig(this, synced = false, selection = Selection.RIGHT)
        rig.right.connecting()
        rig.controller.pressPosition(Position.ZERO_G)
        advanceTimeBy(200)
        rig.controller.releasePosition(Position.ZERO_G)
        advanceTimeBy(800)
        rig.right.connect()
        settle()
        assertEquals(listOf(1_000L to 0x45, 1_150L to STOP), rig.right.sent)
        assertEquals(null, rig.controller.saveProgress.value)
    }

    @Test
    fun aPositionHeldThroughConnectingStartsItsSave() = runTest {
        val rig = Rig(this, synced = false, selection = Selection.RIGHT)
        rig.right.connecting()
        rig.controller.pressPosition(Position.MEMORY)
        advanceTimeBy(1_000)
        rig.right.connect()
        advanceTimeBy(3_100)
        assertTrue(rig.controller.saveProgress.value!!.saved)
        rig.controller.releasePosition(Position.MEMORY)
        settle()
        assertEquals(listOf(4_000L to 0x2B, 4_250L to STOP), rig.right.sent)
    }

    @Test
    fun aBedThatNeverConnectsIsReportedAfterTenSeconds() = runTest {
        val rig = Rig(this, synced = true, selection = Selection.LEFT)
        rig.right.connecting()
        assertTrue(rig.controller.tap(Codes.LIGHT, "Light"))
        advanceTimeBy(BedController.CONNECT_WAIT_MS + 1)
        runCurrent()
        assertTrue(rig.left.sent.isEmpty())
        assertEquals(listOf("Sync is on, so both beds need to be connected. Right bed didn't connect in time. Try again in a moment."), rig.messages)
        assertEquals(null, rig.controller.waitingFor.value)
    }

    @Test
    fun aBedBetweenRetriesIsWokenAndOthersAreRefusedMeanwhile() = runTest {
        val rig = Rig(this, synced = false, selection = Selection.RIGHT)
        rig.right.disconnect()
        assertTrue(rig.controller.tap(Codes.LIGHT, "Light"))
        assertEquals(1, rig.right.wakes)
        assertFalse(rig.controller.startHold(Motor.HEAD.up, "Head up"))
        assertEquals(BedController.AutoResult.BUSY, rig.controller.tapOn(Side.LEFT, 0x46))
        rig.right.connect()
        settle()
        assertEquals(Codes.LIGHT, rig.right.sent.first().second)
    }

    @Test
    fun stopCancelsAPressWaitingToConnect() = runTest {
        val rig = Rig(this, synced = false, selection = Selection.RIGHT)
        rig.right.connecting()
        rig.controller.tap(Codes.LIGHT, "Light")
        rig.controller.stopAll()
        rig.right.connect()
        settle()
        assertTrue(rig.right.sent.none { it.second == Codes.LIGHT })
    }

    @Test
    fun aBedThatIsOffIsRefusedAtOnceWithTheReason() = runTest {
        val rig = Rig(this, synced = false, selection = Selection.RIGHT)
        rig.right.state.value = LinkState(LinkStatus.OFF, "Bluetooth is off")
        assertFalse(rig.controller.tap(Codes.LIGHT, "Light"))
        assertEquals(listOf("Right bed isn't connected (Bluetooth is off)."), rig.messages)
    }
}
