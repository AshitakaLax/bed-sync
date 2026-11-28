package app.bedsync

import android.app.Application
import app.bedsync.data.BedRepository

class BedSyncApp : Application() {
    lateinit var beds: BedRepository
        private set

    override fun onCreate() {
        super.onCreate()
        beds = BedRepository(this)
    }
}
