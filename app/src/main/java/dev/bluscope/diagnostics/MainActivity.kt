package dev.bluscope.diagnostics

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import dagger.hilt.android.AndroidEntryPoint
import dev.bluscope.diagnostics.bluetooth.BluetoothPermissions
import dev.bluscope.diagnostics.ui.BluScopeNavHost
import dev.bluscope.diagnostics.ui.theme.BluScopeTheme

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        requestScanPermissions()

        setContent {
            BluScopeTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    BluScopeNavHost()
                }
            }
        }
    }

    /**
     * Asks for whatever [BluetoothPermissions] says this API level needs, but only when
     * something is actually missing — re-prompting on every launch is hostile.
     */
    private fun requestScanPermissions() {
        val missing = BluetoothPermissions.missing(this)
        if (missing.isNotEmpty()) {
            permissionLauncher.launch(missing.toTypedArray())
        }
    }
}
