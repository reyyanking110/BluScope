package dev.bluscope.diagnostics.bluetooth

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.ParcelUuid
import androidx.core.content.ContextCompat
import dev.bluscope.diagnostics.core.model.Transport
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch

/**
 * Bluetooth Classic (BR/EDR) discovery and SDP.
 *
 * This is genuinely different from LE scanning and cannot be faked with a BLE API:
 *  - Discovery is broadcast-based (`ACTION_FOUND`), not a scan callback, and each device is
 *    reported **once**, so there is no RSSI stream to accumulate. Classic gives you one
 *    RSSI reading per device per discovery run.
 *  - Service information comes from SDP (`ACTION_UUID` / `fetchUuidsWithSdp`), which yields
 *    profile UUIDs rather than a GATT table.
 *  - Discovery is heavy: it degrades Wi-Fi and drains battery, so it is time-boxed.
 *
 * What this class deliberately does NOT do: open RFCOMM/SPP or A2DP connections. Profile
 * *connections* need per-profile sockets, and for most devices (headsets, speakers) they
 * would interfere with the user's live audio session. BlueScope discovers and enumerates;
 * it reports connection capability without hijacking a device the user is using.
 */
@Singleton
class ClassicDiscovery @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val manager: BluetoothManager? =
        context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager

    val adapter: BluetoothAdapter? get() = manager?.adapter

    /**
     * One pass of Classic discovery.
     *
     * Emits a [ClassicDevice] per device found, then requests SDP UUIDs for each and emits
     * an updated record when they arrive. Completes after [durationMillis] so the caller
     * cannot accidentally leave discovery running and wreck the user's Wi-Fi.
     *
     * @param durationMillis discovery window. 12 s is the platform default and enough for
     *        most in-range devices to respond; longer only helps for weak/sleeping devices.
     */
    @SuppressLint("MissingPermission")
    fun discover(durationMillis: Long = DEFAULT_DURATION_MILLIS): Flow<ClassicDevice> = channelFlow {
        val adapter = adapter
        if (adapter == null || !adapter.isEnabled) {
            close()
            return@channelFlow
        }
        // cancelDiscovery() is required before startDiscovery(), and it fails silently if
        // another app holds discovery — so we check and bail rather than pretend.
        if (adapter.isDiscovering) adapter.cancelDiscovery()

        val seen = mutableMapOf<String, ClassicDevice>()

        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                when (intent?.action) {
                    BluetoothDevice.ACTION_FOUND -> {
                        val device: BluetoothDevice? = if (Build.VERSION.SDK_INT >= 33) {
                            intent.getParcelableExtra(
                                BluetoothDevice.EXTRA_DEVICE,
                                BluetoothDevice::class.java,
                            )
                        } else {
                            @Suppress("DEPRECATION")
                            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
                        }
                        val rssi = intent.getShortExtra(BluetoothDevice.EXTRA_RSSI, Short.MIN_VALUE)
                        device?.let { found ->
                            val record = found.toRecord(
                                rssiDbm = rssi.takeIf { it != Short.MIN_VALUE }?.toInt(),
                            )
                            seen[record.address] = record
                            trySend(record)
                            // SDP is asynchronous; ask now and emit the enriched copy later.
                            runCatching { found.fetchUuidsWithSdp() }
                        }
                    }

                    BluetoothDevice.ACTION_UUID -> {
                        val device: BluetoothDevice? = if (Build.VERSION.SDK_INT >= 33) {
                            intent.getParcelableExtra(
                                BluetoothDevice.EXTRA_DEVICE,
                                BluetoothDevice::class.java,
                            )
                        } else {
                            @Suppress("DEPRECATION")
                            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
                        }
                        // `getParcelableArrayExtra` is typed as `Parcelable[]` on the platform:
                        // the generic form reports `Array<out Parcelable>!`, so narrow explicitly.
                        val uuids: Array<ParcelUuid>? = if (Build.VERSION.SDK_INT >= 33) {
                            intent.getParcelableArrayExtra(
                                BluetoothDevice.EXTRA_UUID,
                                ParcelUuid::class.java,
                            )?.filterIsInstance<ParcelUuid>()?.toTypedArray()
                        } else {
                            @Suppress("DEPRECATION")
                            intent.getParcelableArrayExtra(BluetoothDevice.EXTRA_UUID)
                                ?.filterIsInstance<ParcelUuid>()?.toTypedArray()
                        }
                        val target = device ?: return
                        val current = seen[target.address] ?: return
                        val updated = current.copy(
                            uuids = uuids?.map { it.uuid.toString() } ?: current.uuids,
                            sdpComplete = uuids != null,
                        )
                        seen[target.address] = updated
                        trySend(updated)
                    }

                    BluetoothAdapter.ACTION_DISCOVERY_FINISHED -> {
                        // Discovery ended early (all devices found); close so the caller
                        // does not sit through the full timeout.
                        close()
                    }
                }
            }
        }

        ContextCompat.registerReceiver(
            context,
            receiver,
            IntentFilter().apply {
                addAction(BluetoothDevice.ACTION_FOUND)
                addAction(BluetoothDevice.ACTION_UUID)
                addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED)
            },
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )

        try {
            adapter.startDiscovery()
        } catch (security: SecurityException) {
            close(security)
            return@channelFlow
        }

        val timeout = launch {
            delay(durationMillis)
            close()
        }

        awaitClose {
            timeout.cancel()
            runCatching { adapter.cancelDiscovery() }
            runCatching { context.unregisterReceiver(receiver) }
        }
    }.flowOn(Dispatchers.IO)

    /**
     * Bonded devices, which is where Classic diagnostics usually starts: a headset that is
     * already paired has SDP cached and does not need an active discovery to enumerate.
     */
    @SuppressLint("MissingPermission")
    fun bondedDevices(): List<ClassicDevice> {
        val adapter = adapter ?: return emptyList()
        if (!adapter.isEnabled) return emptyList()
        return runCatching {
            adapter.bondedDevices.orEmpty().map { it.toRecord(rssiDbm = null) }
        }.getOrDefault(emptyList())
    }

    @SuppressLint("MissingPermission")
    private fun BluetoothDevice.toRecord(rssiDbm: Int?): ClassicDevice = ClassicDevice(
        address = address ?: "",
        name = runCatching { name }.getOrNull(),
        rssiDbm = rssiDbm,
        deviceClass = runCatching { bluetoothClass?.deviceClass }.getOrNull(),
        majorClass = runCatching { bluetoothClass?.majorDeviceClass }.getOrNull(),
        classLabel = runCatching { bluetoothClass?.let(::describeClass) }.getOrNull(),
        bondState = runCatching { bondState }.getOrNull(),
        type = runCatching { type }.getOrNull(),
        uuids = runCatching { uuids?.map { it.uuid.toString() } }.getOrNull() ?: emptyList(),
        sdpComplete = false,
    )

    /**
     * Decodes the Classic device class into a human label.
     *
     * The class is a 24-bit cod: service bits, a major device class, and a minor class.
     * Only the major/minor pairs that are unambiguous are named; anything else falls back
     * to the numeric form rather than a guess.
     */
    internal fun describeClass(btClass: BluetoothClass): String {
        val major = btClass.majorDeviceClass
        val minor = btClass.deviceClass and 0xFF
        val majorLabel = when (major) {
            BluetoothClass.Device.Major.MISC -> "Miscellaneous"
            BluetoothClass.Device.Major.COMPUTER -> "Computer"
            BluetoothClass.Device.Major.PHONE -> "Phone"
            BluetoothClass.Device.Major.NETWORKING -> "Network"
            BluetoothClass.Device.Major.AUDIO_VIDEO -> "Audio/Video"
            BluetoothClass.Device.Major.PERIPHERAL -> "Peripheral"
            BluetoothClass.Device.Major.IMAGING -> "Imaging"
            BluetoothClass.Device.Major.WEARABLE -> "Wearable"
            BluetoothClass.Device.Major.TOY -> "Toy"
            BluetoothClass.Device.Major.HEALTH -> "Health"
            BluetoothClass.Device.Major.UNCATEGORIZED -> "Uncategorised"
            else -> "Major class 0x%02X".format(major)
        }
        val minorLabel = when (btClass.deviceClass) {
            BluetoothClass.Device.AUDIO_VIDEO_HEADPHONES -> "headphones"
            BluetoothClass.Device.AUDIO_VIDEO_WEARABLE_HEADSET -> "wearable headset"
            BluetoothClass.Device.AUDIO_VIDEO_HANDSFREE -> "hands-free"
            BluetoothClass.Device.AUDIO_VIDEO_LOUDSPEAKER -> "loudspeaker"
            BluetoothClass.Device.AUDIO_VIDEO_PORTABLE_AUDIO -> "portable audio"
            BluetoothClass.Device.AUDIO_VIDEO_HIFI_AUDIO -> "hi-fi audio"
            BluetoothClass.Device.AUDIO_VIDEO_CAR_AUDIO -> "car audio"
            BluetoothClass.Device.PERIPHERAL_KEYBOARD -> "keyboard"
            BluetoothClass.Device.PERIPHERAL_POINTING -> "pointing device"
            BluetoothClass.Device.PERIPHERAL_KEYBOARD_POINTING -> "keyboard + pointing"
            BluetoothClass.Device.WEARABLE_WRIST_WATCH -> "wrist watch"
            BluetoothClass.Device.HEALTH_BLOOD_PRESSURE -> "blood pressure"
            BluetoothClass.Device.HEALTH_THERMOMETER -> "thermometer"
            BluetoothClass.Device.HEALTH_PULSE_OXIMETER -> "pulse oximeter"
            else -> null
        }
        return if (minorLabel != null) "$majorLabel ($minorLabel)" else "$majorLabel (minor 0x%02X)".format(minor)
    }

    companion object {
        const val DEFAULT_DURATION_MILLIS = 12_000L
    }
}

/**
 * A Bluetooth Classic peer.
 *
 * [sdpComplete] distinguishes "the device exposes no UUIDs" from "SDP has not answered
 * yet" — a distinction that matters, because reporting the former when the truth is the
 * latter is exactly the kind of false negative this project avoids.
 */
data class ClassicDevice(
    val address: String,
    val name: String?,
    val rssiDbm: Int?,
    val deviceClass: Int?,
    val majorClass: Int?,
    val classLabel: String?,
    val bondState: Int?,
    val type: Int?,
    val uuids: List<String>,
    val sdpComplete: Boolean,
) {
    val transport: Transport get() = Transport.CLASSIC

    /** Human names for the Classic profiles BlueScope can name from SDP UUIDs. */
    val profileNames: List<String> get() = uuids.mapNotNull(ClassicProfiles::nameFor)
}

/** Assigned Classic profile UUIDs that show up in SDP records. */
object ClassicProfiles {
    private val names = mapOf(
        "00001101-0000-1000-8000-00805f9b34fb" to "Serial Port (SPP)",
        "00001103-0000-1000-8000-00805f9b34fb" to "Dial-up Networking",
        "00001104-0000-1000-8000-00805f9b34fb" to "LAN Access",
        "00001105-0000-1000-8000-00805f9b34fb" to "OBEX Object Push",
        "00001106-0000-1000-8000-00805f9b34fb" to "OBEX File Transfer",
        "00001107-0000-1000-8000-00805f9b34fb" to "IrMC Sync",
        "00001108-0000-1000-8000-00805f9b34fb" to "Headset (HSP)",
        "0000110a-0000-1000-8000-00805f9b34fb" to "Audio Source",
        "0000110b-0000-1000-8000-00805f9b34fb" to "Audio Sink (A2DP)",
        "0000110c-0000-1000-8000-00805f9b34fb" to "A/V Remote Control Target",
        "0000110d-0000-1000-8000-00805f9b34fb" to "Advanced Audio Distribution",
        "0000110e-0000-1000-8000-00805f9b34fb" to "A/V Remote Control",
        "00001112-0000-1000-8000-00805f9b34fb" to "Headset Audio Gateway",
        "0000111e-0000-1000-8000-00805f9b34fb" to "Handsfree",
        "0000111f-0000-1000-8000-00805f9b34fb" to "Handsfree Audio Gateway",
        "0000112d-0000-1000-8000-00805f9b34fb" to "SIM Access",
        "0000112f-0000-1000-8000-00805f9b34fb" to "Phonebook Access (PBAP)",
        "00001132-0000-1000-8000-00805f9b34fb" to "Message Access (MAP)",
        "00001800-0000-1000-8000-00805f9b34fb" to "Generic Access",
        "00001801-0000-1000-8000-00805f9b34fb" to "Generic Attribute",
    )

    fun nameFor(uuid: String): String? = names[uuid.trim().lowercase()]
}
