package app.bedsync

import android.app.Application
import app.bedsync.data.BedRepository
import app.bedsync.snore.SnoreMonitor

class BedSyncApp : Application() {
    lateinit var beds: BedRepository
        private set

    lateinit var snore: SnoreMonitor
        private set

    override fun onCreate() {
        super.onCreate()
        beds = BedRepository(this)
        snore = SnoreMonitor(this, beds)
    }
}
