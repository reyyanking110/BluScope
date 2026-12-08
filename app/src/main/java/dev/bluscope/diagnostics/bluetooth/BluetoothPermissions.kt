package dev.bluscope.diagnostics.bluetooth

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat

/**
 * Permission policy in one place.
 *
 * Two things matter here and are easy to get wrong:
 *
 * 1. The required permission set differs by API level. From 31 the split
 *    BLUETOOTH_SCAN / BLUETOOTH_CONNECT permissions replace the location gate; below 31
 *    LE scanning genuinely requires fine location.
 *
 * 2. `neverForLocation` is asserted for BLUETOOTH_SCAN, which is only honest while the
 *    app genuinely does not infer physical location. BlueScope derives *distance* from
 *    RSSI, which is a property of the link, not a geolocation — so the assertion holds.
 *    If a future feature ever geotags a scan, that flag must be removed rather than
 *    silently violated.
 */
object BluetoothPermissions {

    /** Permissions that must be held for scanning to work on this device. */
    fun required(apiLevel: Int = Build.VERSION.SDK_INT): List<String> = when {
        apiLevel >= Build.VERSION_CODES.S -> listOf(
            Manifest.permission.BLUETOOTH_SCAN,
            Manifest.permission.BLUETOOTH_CONNECT,
        )
        else -> listOf(Manifest.permission.ACCESS_FINE_LOCATION)
    }

    fun missing(context: Context): List<String> = required().filter {
        ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
    }

    fun allGranted(context: Context): Boolean = missing(context).isEmpty()
}
