package app.bedsync

import app.bedsync.control.Side
import app.bedsync.snore.SnoreAction
import app.bedsync.snore.SnoreDetector.Sound
import app.bedsync.snore.SnoreDetector.SnoringEnded
import app.bedsync.snore.SnoreDetector.SnoringStarted
import app.bedsync.snore.SnoreResponder
import app.bedsync.snore.SnoreResponse
import app.bedsync.snore.SnoreSettings
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val MIN = 60_000L

@OptIn(ExperimentalCoroutinesApi::class)
class SnoreResponderTest {
    private class Move(val time: Long, val side: Side, val code: Int, val durationMs: Long)

    private class FakeBeds(private val scope: TestScope) : SnoreResponder.Beds {
        val moves = mutableListOf<Move>()
        var failNext = 0

        override fun name(side: Side) = side.defaultName

        override suspend fun press(side: Side, code: Int): String? = record(Move(scope.currentTime, side, code, 0))

        override suspend fun move(side: Side, code: Int, label: String, durationMs: Long): String? {
            delay(durationMs)
            return record(Move(scope.currentTime - durationMs, side, code, durationMs))
        }

        private fun record(move: Move): String? {
            if (failNext > 0) {
                failNext--
                return "Right bed wasn't reachable"
            }
            moves += move
            return null
        }
    }

    private class Rig(scope: TestScope, settings: SnoreSettings) {
        val beds = FakeBeds(scope)
        val actions = mutableListOf<SnoreAction>()
        val responder = SnoreResponder(scope.backgroundScope, settings, { scope.currentTime }, beds) { actions += it }.also { it.start() }
    }

    private fun TestScope.at(minutes: Double) {
        advanceTimeBy((minutes * MIN).toLong() - currentTime)
        runCurrent()
    }

    private val started = SnoringStarted(0, 0, 4)
    private val sound = Sound(0, 1_000, -30.0)
    private val ended = SnoringEnded(0, 0, 0, 10, -30.0)

    @Test
    fun waitsBeforeTheFirstResponse() = runTest {
        val rig = Rig(this, SnoreSettings(startDelayMin = 20))
        at(5.0)
        rig.responder.onEvent(started)
        at(19.0)
        rig.responder.onEvent(sound)
        assertTrue(rig.beds.moves.isEmpty())
        assertEquals(20 * MIN, rig.responder.nextPossible.value)
        at(21.0)
        rig.responder.onEvent(sound)
        runCurrent()
        assertEquals(listOf(21 * MIN), rig.beds.moves.map { it.time })
        assertEquals(0x46, rig.beds.moves.single().code)
    }

    @Test
    fun respondsAgainOnlyAfterTheCooldown() = runTest {
        val rig = Rig(this, SnoreSettings(startDelayMin = 0, cooldownMin = 15))
        rig.responder.onEvent(started)
        for (minute in 1..40) {
            at(minute.toDouble())
            rig.responder.onEvent(sound)
        }
        assertEquals(listOf(0L, 15 * MIN, 30 * MIN), rig.beds.moves.map { it.time })
        assertEquals(3, rig.responder.responses.value)
    }

    @Test
    fun stopsAtTheNightlyMaximum() = runTest {
        val rig = Rig(this, SnoreSettings(startDelayMin = 0, cooldownMin = 10, maxResponses = 2))
        rig.responder.onEvent(started)
        for (minute in 1..60) {
            at(minute.toDouble())
            rig.responder.onEvent(sound)
        }
        assertEquals(2, rig.beds.moves.size)
        assertNull(rig.responder.nextPossible.value)
    }

    @Test
    fun movesOnlyTheChosenBed() = runTest {
        val rig = Rig(this, SnoreSettings(side = Side.RIGHT, startDelayMin = 0))
        rig.responder.onEvent(started)
        runCurrent()
        assertEquals(Side.RIGHT, rig.beds.moves.single().side)
        assertEquals("Right bed to the Anti-snore position", rig.actions.single().text)
    }

    @Test
    fun aFailedResponseIsTriedAgainTwoMinutesLater() = runTest {
        val rig = Rig(this, SnoreSettings(startDelayMin = 0))
        rig.beds.failNext = 1
        rig.responder.onEvent(started)
        at(1.0)
        rig.responder.onEvent(sound)
        assertTrue(rig.beds.moves.isEmpty())
        at(2.0)
        rig.responder.onEvent(sound)
        runCurrent()
        assertEquals(listOf(2 * MIN), rig.beds.moves.map { it.time })
        assertEquals(listOf(false, true), rig.actions.map { it.ok })
        assertEquals(1, rig.responder.responses.value)
    }

    @Test
    fun noResponseWithoutSnoring() = runTest {
        val rig = Rig(this, SnoreSettings(startDelayMin = 0))
        rig.responder.onEvent(sound)
        rig.responder.onEvent(started)
        rig.responder.onEvent(ended)
        at(30.0)
        rig.responder.onEvent(sound)
        assertEquals(1, rig.beds.moves.size)
    }

    @Test
    fun raisedHeadIsLoweredAfterQuiet() = runTest {
        val rig = Rig(this, SnoreSettings(response = SnoreResponse.RAISE_HEAD, raiseSeconds = 4, startDelayMin = 0, cooldownMin = 15, lowerAfterQuietMin = 20))
        rig.responder.onEvent(started)
        at(16.0)
        rig.responder.onEvent(sound)
        at(17.0)
        rig.responder.onEvent(ended)
        at(38.0)
        val moves = rig.beds.moves.map { Triple(it.time, it.code, it.durationMs) }
        // Two raises of 4 s, then one lowering of 8 s twenty minutes after the snoring ended.
        assertEquals(listOf(Triple(0L, 0x24, 4_000L), Triple(16 * MIN, 0x24, 4_000L), Triple(37 * MIN, 0x25, 8_000L)), moves)
        assertEquals(SnoreAction.Kind.LOWER, rig.actions.last().kind)
    }

    @Test
    fun snoringAgainCancelsTheLowering() = runTest {
        val rig = Rig(this, SnoreSettings(response = SnoreResponse.RAISE_HEAD, startDelayMin = 0, lowerAfterQuietMin = 20))
        rig.responder.onEvent(started)
        at(1.0)
        rig.responder.onEvent(ended)
        at(10.0)
        rig.responder.onEvent(started)
        at(40.0)
        assertTrue(rig.beds.moves.none { it.code == 0x25 })
    }

    @Test
    fun theAntiSnorePositionIsNeverUndone() = runTest {
        val rig = Rig(this, SnoreSettings(startDelayMin = 0, lowerAfterQuietMin = 20))
        rig.responder.onEvent(started)
        at(1.0)
        rig.responder.onEvent(ended)
        at(60.0)
        assertEquals(1, rig.beds.moves.size)
    }

    @Test
    fun snoringDuringTheLoweringDoesNotBlockLaterResponses() = runTest {
        val rig = Rig(this, SnoreSettings(response = SnoreResponse.RAISE_HEAD, raiseSeconds = 4, startDelayMin = 0, cooldownMin = 15, lowerAfterQuietMin = 20))
        rig.responder.onEvent(started)
        at(1.0)
        rig.responder.onEvent(ended)
        // The lowering runs from 21:00 to 21:04; snoring comes back a second into it.
        at(21.0 + 1.0 / 60)
        rig.responder.onEvent(started)
        at(37.0)
        rig.responder.onEvent(sound)
        runCurrent()
        at(38.0)
        assertEquals(listOf(0L to 0x24, 21 * MIN to 0x25, 37 * MIN to 0x24), rig.beds.moves.map { it.time to it.code })
    }

    @Test
    fun aLongRaiseIsLoweredInFull() = runTest {
        val rig = Rig(this, SnoreSettings(response = SnoreResponse.RAISE_HEAD, raiseSeconds = 10, startDelayMin = 0, cooldownMin = 10, lowerAfterQuietMin = 20))
        rig.responder.onEvent(started)
        for (minute in listOf(10, 20, 30)) {
            at(minute.toDouble())
            rig.responder.onEvent(sound)
        }
        at(31.0)
        rig.responder.onEvent(ended)
        at(60.0)
        // 40 s raised, lowered as 25 s and then 15 s.
        assertEquals(listOf(25_000L, 15_000L), rig.beds.moves.filter { it.code == 0x25 }.map { it.durationMs })
        assertEquals("Lowered the head of Left bed (40 s)", rig.actions.single { it.kind == SnoreAction.Kind.LOWER }.text)
    }

    @Test
    fun stoppingEndsAMoveInProgress() = runTest {
        val rig = Rig(this, SnoreSettings(response = SnoreResponse.RAISE_HEAD, raiseSeconds = 10, startDelayMin = 0))
        rig.responder.onEvent(started)
        advanceTimeBy(2_000)
        rig.responder.stop()
        at(5.0)
        assertTrue(rig.beds.moves.isEmpty())
        assertFalse(rig.actions.any { it.ok })
    }
}
