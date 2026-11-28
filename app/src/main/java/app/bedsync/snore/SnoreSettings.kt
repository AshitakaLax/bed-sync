package app.bedsync.snore

import app.bedsync.control.Side

enum class SnoreResponse(val label: String) {
    ANTI_SNORE("Go to the Anti-snore position"),
    RAISE_HEAD("Raise the head a little"),
}

/** What to do when snoring is heard, and the limits that keep it from happening too often. */
data class SnoreSettings(
    val side: Side = Side.LEFT,
    val response: SnoreResponse = SnoreResponse.ANTI_SNORE,
    /** How long the head motor runs for each raise. */
    val raiseSeconds: Int = 4,
    /** With [SnoreResponse.RAISE_HEAD]: lower the head again after this many quiet minutes; 0 never. */
    val lowerAfterQuietMin: Int = 20,
    /** No response in the first minutes, so there is time to fall asleep. */
    val startDelayMin: Int = 20,
    val cooldownMin: Int = 15,
    val maxResponses: Int = 4,
    val sensitivity: Sensitivity = Sensitivity.MEDIUM,
) {
    companion object {
        val RAISE_SECONDS = 2..10
        val LOWER_AFTER_CHOICES = listOf(0, 10, 20, 30)
        val START_DELAY_CHOICES = listOf(0, 10, 20, 30, 45)
        val COOLDOWN_CHOICES = listOf(10, 15, 30, 60)
        val MAX_CHOICES = listOf(1, 2, 4, 8)
    }
}
