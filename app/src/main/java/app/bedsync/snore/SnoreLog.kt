package app.bedsync.snore

import app.bedsync.control.Side
import java.io.File

/** One stretch of snoring. */
data class SnoreEpisode(val start: Long, val end: Long, val snores: Int, val peakDb: Int)

/** Something the app did, or tried to do, about snoring. */
data class SnoreAction(val time: Long, val side: Side, val kind: Kind, val ok: Boolean, val text: String) {
    enum class Kind { RESPONSE, LOWER }
}

/** One night of listening: from Start to Stop. [end] is null while listening, or if the app was killed. */
data class SnoreNight(
    val start: Long,
    val end: Long?,
    val side: Side,
    val response: String,
    val episodes: List<SnoreEpisode> = emptyList(),
    val actions: List<SnoreAction> = emptyList(),
) {
    val snoringMs: Long get() = episodes.sumOf { it.end - it.start }
    val responses: Int get() = actions.count { it.ok && it.kind == SnoreAction.Kind.RESPONSE }

    /** When the night's last recorded thing happened, for a night that never got its Stop. */
    val lastSeen: Long get() = end ?: maxOf(start, episodes.maxOfOrNull { it.end } ?: 0L, actions.maxOfOrNull { it.time } ?: 0L)
}

/**
 * The snore tracker's file: one line per night, episode or action, tab-separated, each episode
 * and action after the night it belongs to. Lines it can't read are skipped.
 */
object SnoreLogFormat {
    private const val HEADER = "# bed-sync snore log 1"

    fun encode(nights: List<SnoreNight>): String = buildString {
        appendLine(HEADER)
        for (night in nights) {
            appendLine(listOf("night", night.start, night.end ?: "", night.side, clean(night.response)).joinToString("\t"))
            night.episodes.forEach { appendLine(listOf("episode", it.start, it.end, it.snores, it.peakDb).joinToString("\t")) }
            night.actions.forEach {
                appendLine(listOf("action", it.time, it.side, it.kind, if (it.ok) 1 else 0, clean(it.text)).joinToString("\t"))
            }
        }
    }

    fun decode(text: String): List<SnoreNight> {
        val nights = mutableListOf<SnoreNight>()
        for (line in text.lineSequence()) {
            val f = line.split('\t')
            runCatching {
                when (f[0]) {
                    "night" -> nights += SnoreNight(f[1].toLong(), f[2].toLongOrNull(), Side.valueOf(f[3]), f[4])
                    "episode" -> nights.updateLast { it.copy(episodes = it.episodes + SnoreEpisode(f[1].toLong(), f[2].toLong(), f[3].toInt(), f[4].toInt())) }
                    "action" -> nights.updateLast {
                        it.copy(actions = it.actions + SnoreAction(f[1].toLong(), Side.valueOf(f[2]), SnoreAction.Kind.valueOf(f[3]), f[4] == "1", f[5]))
                    }
                }
            }
        }
        return nights
    }

    private fun MutableList<SnoreNight>.updateLast(change: (SnoreNight) -> SnoreNight) {
        if (isNotEmpty()) this[lastIndex] = change(last())
    }

    private fun clean(text: String) = text.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ')
}

/** Reads and writes the tracker's file, keeping the most recent [keepNights] nights. */
class SnoreLogStore(private val file: File, private val keepNights: Int = 90) {
    fun load(): List<SnoreNight> = if (file.exists()) SnoreLogFormat.decode(file.readText()) else emptyList()

    /** Writes under a temporary name and renames, so a crash never leaves half a file. */
    fun save(nights: List<SnoreNight>) {
        file.parentFile?.mkdirs()
        val temp = File(file.path + ".tmp")
        temp.writeText(SnoreLogFormat.encode(nights.takeLast(keepNights)))
        if (!temp.renameTo(file)) {
            file.delete()
            temp.renameTo(file)
        }
    }
}
