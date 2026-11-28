package app.bedsync

import app.bedsync.control.Side
import app.bedsync.snore.SnoreAction
import app.bedsync.snore.SnoreEpisode
import app.bedsync.snore.SnoreLogFormat
import app.bedsync.snore.SnoreLogStore
import app.bedsync.snore.SnoreNight
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SnoreLogTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val night = SnoreNight(
        start = 1_000,
        end = 30_000_000,
        side = Side.RIGHT,
        response = "Go to the Anti-snore position",
        episodes = listOf(SnoreEpisode(2_000_000, 2_400_000, 38, -31), SnoreEpisode(5_000_000, 5_060_000, 9, -35)),
        actions = listOf(
            SnoreAction(2_100_000, Side.RIGHT, SnoreAction.Kind.RESPONSE, ok = true, "Right bed to the Anti-snore position"),
            SnoreAction(5_050_000, Side.RIGHT, SnoreAction.Kind.RESPONSE, ok = false, "Right bed wasn't reachable"),
        ),
    )

    @Test
    fun nightsSurviveTheRoundTrip() {
        val unfinished = SnoreNight(40_000_000, null, Side.LEFT, "Raise the head a little")
        assertEquals(listOf(night, unfinished), SnoreLogFormat.decode(SnoreLogFormat.encode(listOf(night, unfinished))))
    }

    @Test
    fun tabsAndNewlinesInTextDoNotBreakTheFile() {
        val odd = night.copy(actions = listOf(SnoreAction(1, Side.LEFT, SnoreAction.Kind.LOWER, ok = true, "a\tb\nc")))
        assertEquals("a b c", SnoreLogFormat.decode(SnoreLogFormat.encode(listOf(odd))).single().actions.single().text)
    }

    @Test
    fun unreadableLinesAreSkipped() {
        val text = SnoreLogFormat.encode(listOf(night)) + "episode\tnot-a-number\n" + "something else\n"
        assertEquals(listOf(night), SnoreLogFormat.decode(text))
    }

    @Test
    fun summaries() {
        assertEquals(460_000L, night.snoringMs)
        assertEquals(1, night.responses)
        assertEquals(5_060_000L, night.copy(end = null).lastSeen)
    }

    @Test
    fun theStoreKeepsTheLatestNights() {
        val store = SnoreLogStore(File(folder.root, "log/snore-log.tsv"), keepNights = 2)
        val nights = (1..3).map { night.copy(start = it.toLong()) }
        store.save(nights)
        assertEquals(nights.takeLast(2), store.load())
        assertEquals(listOf("snore-log.tsv"), File(folder.root, "log").list()!!.toList())
    }
}
