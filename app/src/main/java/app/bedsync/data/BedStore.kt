package app.bedsync.data

import android.content.Context
import app.bedsync.control.Selection
import app.bedsync.control.Side
import java.util.Locale

/** One of the two bed slots: what the user calls it and which Bluetooth device it is. */
data class BedSlot(
    val side: Side,
    val name: String,
    val address: String?,
    val deviceName: String?,
) {
    val isSetUp: Boolean get() = address != null
}

/** Which optional buttons the remote shows. The GGRM handset has all of them. */
data class Features(
    val pillow: Boolean = true,
    val lumbar: Boolean = true,
    val massage: Boolean = true,
    val light: Boolean = true,
)

/** Keeps the beds, the sync switch and the selection between launches. */
class BedStore(context: Context) {
    private val prefs = context.getSharedPreferences("beds", Context.MODE_PRIVATE)

    private val Side.key get() = name.lowercase(Locale.ROOT)

    fun slot(side: Side) = BedSlot(
        side = side,
        name = prefs.getString("${side.key}.name", null) ?: side.defaultName,
        address = prefs.getString("${side.key}.address", null),
        deviceName = prefs.getString("${side.key}.device", null),
    )

    fun save(slot: BedSlot) {
        prefs.edit()
            .putString("${slot.side.key}.name", slot.name)
            .putString("${slot.side.key}.address", slot.address)
            .putString("${slot.side.key}.device", slot.deviceName)
            .apply()
    }

    var synced: Boolean
        get() = prefs.getBoolean("synced", false)
        set(value) = prefs.edit().putBoolean("synced", value).apply()

    var selection: Selection
        get() = prefs.getString("selection", null)
            ?.let { runCatching { Selection.valueOf(it) }.getOrNull() }
            ?: Selection.LEFT
        set(value) = prefs.edit().putString("selection", value.name).apply()

    var features: Features
        get() = Features(
            pillow = prefs.getBoolean("feature.pillow", true),
            lumbar = prefs.getBoolean("feature.lumbar", true),
            massage = prefs.getBoolean("feature.massage", true),
            light = prefs.getBoolean("feature.light", true),
        )
        set(value) = prefs.edit()
            .putBoolean("feature.pillow", value.pillow)
            .putBoolean("feature.lumbar", value.lumbar)
            .putBoolean("feature.massage", value.massage)
            .putBoolean("feature.light", value.light)
            .apply()
}
