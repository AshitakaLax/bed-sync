package app.bedsync.quick

import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Context
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.annotation.RequiresApi
import app.bedsync.BedSyncApp
import app.bedsync.R

/**
 * A Quick Settings tile for one action. It works from the lock screen too, and says under its name
 * which beds it moves, following the remote's selection and Sync.
 */
abstract class QuickTile(private val action: QuickAction) : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        val tile = qsTile ?: return
        val beds = (application as BedSyncApp).beds
        tile.state = Tile.STATE_INACTIVE
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = beds.describe(beds.quickTargets(action)).replaceFirstChar { it.uppercase() }
        }
        tile.updateTile()
    }

    override fun onClick() {
        super.onClick()
        QuickActionService.start(this, action)
    }
}

class FlatTile : QuickTile(QuickAction.FLAT)

class ZeroGTile : QuickTile(QuickAction.ZERO_G)

class AntiSnoreTile : QuickTile(QuickAction.ANTI_SNORE)

class MemoryTile : QuickTile(QuickAction.MEMORY)

class LightTile : QuickTile(QuickAction.LIGHT)

class StopTile : QuickTile(QuickAction.STOP)

/** Each tile's class, name and icon, for asking Android to add it to Quick Settings. */
object QuickTiles {
    data class Info(val action: QuickAction, val service: Class<out TileService>, val label: Int, val icon: Int)

    val all = listOf(
        Info(QuickAction.FLAT, FlatTile::class.java, R.string.tile_flat, R.drawable.ic_tile_flat),
        Info(QuickAction.ZERO_G, ZeroGTile::class.java, R.string.tile_zero_g, R.drawable.ic_tile_zero_g),
        Info(QuickAction.ANTI_SNORE, AntiSnoreTile::class.java, R.string.tile_anti_snore, R.drawable.ic_tile_anti_snore),
        Info(QuickAction.MEMORY, MemoryTile::class.java, R.string.tile_memory, R.drawable.ic_tile_memory),
        Info(QuickAction.LIGHT, LightTile::class.java, R.string.tile_light, R.drawable.ic_tile_light),
        Info(QuickAction.STOP, StopTile::class.java, R.string.tile_stop, R.drawable.ic_tile_stop),
    )

    /** Shows Android's "Add tile to Quick Settings?" prompt (Android 13 and later). */
    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    fun requestAdd(context: Context, action: QuickAction) {
        val tile = all.first { it.action == action }
        context.getSystemService(StatusBarManager::class.java).requestAddTileService(
            ComponentName(context, tile.service),
            context.getString(tile.label),
            Icon.createWithResource(context, tile.icon),
            context.mainExecutor,
        ) {}
    }
}
