package app.bedsync

import android.app.Application
import app.bedsync.data.BedRepository
import app.bedsync.quick.BedWidget
import app.bedsync.snore.SnoreMonitor
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

class BedSyncApp : Application() {
    lateinit var beds: BedRepository
        private set

    lateinit var snore: SnoreMonitor
        private set

    override fun onCreate() {
        super.onCreate()
        beds = BedRepository(this)
        snore = SnoreMonitor(this, beds)
        // The widget says which beds it moves, so it follows the remote's selection, Sync and bed names.
        beds.scope.launch {
            combine(beds.controller.selection, beds.controller.synced, beds.slots) { _, _, _ -> }
                .collect { BedWidget.refresh(this@BedSyncApp) }
        }
    }
}
