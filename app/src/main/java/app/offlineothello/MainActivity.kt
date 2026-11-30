package app.offlineothello

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.os.PowerManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.core.content.ContextCompat
import app.offlineothello.ui.AppViewModel
import app.offlineothello.ui.OfflineOthelloRoot

class MainActivity : ComponentActivity() {

    private val viewModel: AppViewModel by viewModels {
        AppViewModel.factory(applicationContext)
    }

    /** Tells the game when battery saver is turned on or off while the app is open. */
    private val batterySaverChanges = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = reportBatterySaver()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent { OfflineOthelloRoot(viewModel) }
    }

    /** Whether [batterySaverChanges] is registered, so [onStop] only unregisters what [onStart] did. */
    private var hearsBatterySaver = false

    override fun onStart() {
        super.onStart()
        hearsBatterySaver = try {
            ContextCompat.registerReceiver(
                this,
                batterySaverChanges,
                IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED),
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            true
        } catch (refused: RuntimeException) {
            // Before Android 13 this rests on a permission the app grants itself. Should a phone refuse
            // it, the game still opens, and battery saver is read each time the app comes back.
            false
        }
        reportBatterySaver()
        viewModel.onAppForeground()
    }

    override fun onStop() {
        if (hearsBatterySaver) unregisterReceiver(batterySaverChanges)
        hearsBatterySaver = false
        viewModel.onAppBackground()
        super.onStop()
    }

    private fun reportBatterySaver() {
        viewModel.onBatterySaverChanged(getSystemService(PowerManager::class.java).isPowerSaveMode)
    }
}
