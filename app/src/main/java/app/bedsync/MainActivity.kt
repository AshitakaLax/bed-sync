package app.bedsync

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import app.bedsync.ui.BedSyncRoot
import app.bedsync.ui.theme.BedSyncTheme

class MainActivity : ComponentActivity() {
    private val repository get() = (application as BedSyncApp).beds

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            BedSyncTheme {
                BedSyncRoot(repository, (application as BedSyncApp).snore)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        repository.activate()
    }

    override fun onStop() {
        repository.deactivate()
        super.onStop()
    }
}
