// Type-faithful stand-ins for androidx.core. core-ktx is on Google Maven, which is
// unreachable here; these mirror the documented public signatures used by the app.
package androidx.core.content

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import java.io.File

object ContextCompat {
    const val RECEIVER_EXPORTED: Int = 2
    const val RECEIVER_NOT_EXPORTED: Int = 4
    const val RECEIVER_VISIBLE_TO_INSTANT_APPS: Int = 1

    @JvmStatic
    fun checkSelfPermission(context: Context, permission: String): Int =
        context.checkSelfPermission(permission)

    @JvmStatic
    fun registerReceiver(
        context: Context,
        receiver: BroadcastReceiver?,
        filter: IntentFilter,
        flags: Int,
    ): Intent? = context.registerReceiver(receiver, filter)

    @JvmStatic
    fun registerReceiver(
        context: Context,
        receiver: BroadcastReceiver?,
        filter: IntentFilter,
        broadcastPermission: String?,
        scheduler: Handler?,
        flags: Int,
    ): Intent? = null
}

class FileProvider private constructor() {
    companion object {
        @JvmStatic
        fun getUriForFile(context: Context, authority: String, file: File): Uri =
            Uri.fromFile(file)
    }
}
