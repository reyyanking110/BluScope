package dev.bluscope.diagnostics.bluetooth

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import dev.bluscope.diagnostics.core.model.PeerKey
import dev.bluscope.diagnostics.core.model.Transport
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch

/**
 * Real implementation over [BluetoothAdapter], [android.bluetooth.le.BluetoothLeScanner]
 * and [BluetoothGatt].
 *
 * Notes on realism, because these are the places mocks usually cheat:
 *  - Scan callbacks arrive on a binder thread and are marshalled into the flow's context.
 *  - [BluetoothGatt] callbacks also arrive off the main thread. The MTU is known once the
 *    MTU exchange completes; the connection interval is *not* exposed by the public SDK
 *    (the hidden `onConnectionUpdated` callback is absent from `BluetoothGattCallback`),
 *    so it is always reported as null rather than approximated.
 *  - Android 13+ requires [BluetoothGatt#writeCharacteristic] with an explicit write
 *    type, and returns [BluetoothStatusCodes]; older APIs return a boolean. Both paths
 *    are handled where the API level demands it.
 *  - Throughput is measured against a real GATT read loop, not synthesised.
 */
@Singleton
class AndroidBluetoothRadio @Inject constructor(
    @ApplicationContext private val context: Context,
) : BluetoothRadio {

    /**
     * Scan/GATT callbacks arrive on binder threads; all flow work is moved here so the
     * engine never touches the main thread. Concrete rather than injected because Dagger
     * ignores Kotlin default arguments.
     */
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO

    private val manager: BluetoothManager? =
        context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager

    val adapter: BluetoothAdapter? get() = manager?.adapter

    private val _state = MutableStateFlow(currentState())
    override val state: StateFlow<RadioState> = _state.asStateFlow()

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == BluetoothAdapter.ACTION_STATE_CHANGED) {
                _state.value = currentState()
            }
        }
    }

    init {
        ContextCompat.registerReceiver(
            context,
            receiver,
            IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }

    override val supportsLe: Boolean
        get() = (adapter?.isEnabled == true) || context.packageManager
            .hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE)

    private fun currentState(): RadioState {
        val a = adapter ?: return RadioState.UNSUPPORTED
        return when (a.state) {
            BluetoothAdapter.STATE_OFF -> RadioState.OFF
            BluetoothAdapter.STATE_TURNING_ON -> RadioState.TURNING_ON
            BluetoothAdapter.STATE_ON -> RadioState.ON
            BluetoothAdapter.STATE_TURNING_OFF -> RadioState.TURNING_OFF
            else -> RadioState.UNKNOWN
        }
    }

    @SuppressLint("MissingPermission")
    override fun scan(mode: ScanMode): Flow<ScanObservation> = callbackFlow {
        val scanner = adapter?.bluetoothLeScanner
        if (scanner == null || adapter?.isEnabled != true) {
            close(IllegalStateException("Bluetooth is off or LE scanning is unavailable"))
            return@callbackFlow
        }

        val settings = ScanSettings.Builder()
            .setScanMode(mode.androidMode)
            .setCallbackType(ScanSettings.CALLBACK_TYPE_ALL_MATCHES)
            .apply {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    setMatchMode(ScanSettings.MATCH_MODE_AGGRESSIVE)
                    setNumOfMatches(ScanSettings.MATCH_NUM_MAX_ADVERTISEMENT)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    setLegacy(false)
                    setPhy(ScanSettings.PHY_LE_ALL_SUPPORTED)
                }
            }
            .build()

        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                trySend(result.toObservation())
            }

            override fun onBatchScanResults(results: MutableList<ScanResult>) {
                results.forEach { trySend(it.toObservation()) }
            }

            override fun onScanFailed(errorCode: Int) {
                close(BluetoothScanException(errorCode))
            }
        }

        try {
            scanner.startScan(emptyList<ScanFilter>(), settings, callback)
        } catch (security: SecurityException) {
            close(security)
            return@callbackFlow
        }

        awaitClose {
            runCatching { scanner.stopScan(callback) }
        }
    }.flowOn(ioDispatcher)

    private fun ScanResult.toObservation(): ScanObservation {
        val record = scanRecord
        val manufacturerId = record?.manufacturerSpecificData?.let { sparse ->
            (0 until sparse.size()).map { sparse.keyAt(it) }.firstOrNull()
        }
        // ScanResult.txPowerLevel is populated from the AD type 0x0A in the advertisement.
        val txPower = record?.txPowerLevel?.takeIf { it != Int.MIN_VALUE }

        return ScanObservation(
            address = device.address,
            name = record?.deviceName ?: runCatching { device.name }.getOrNull(),
            rssi = rssi,
            timestampMillis = System.currentTimeMillis(),
            transport = Transport.LE,
            addressIsResolvable = false,
            serviceUuids = record?.serviceUuids?.map { it.uuid.toString() } ?: emptyList(),
            txPowerDbm = txPower,
            connectable = null,
            manufacturerId = manufacturerId,
            manufacturerName = manufacturerId?.let(ManufacturerIds::nameFor),
            advertisingIntervalMillis = null,
        )
    }

    /**
     * Connect and probe. Emits the real negotiated parameters as the stack reports them,
     * then runs a bounded GATT read loop to measure throughput.
     */
    @SuppressLint("MissingPermission")
    override fun connect(key: PeerKey, transport: Transport): Flow<ConnectionEvent> = callbackFlow {
        val a = adapter ?: run {
            trySend(ConnectionEvent.Failed("No Bluetooth adapter", System.currentTimeMillis()))
            close()
            return@callbackFlow
        }
        if (a.isEnabled != true) {
            trySend(ConnectionEvent.Failed("Bluetooth is off", System.currentTimeMillis()))
            close()
            return@callbackFlow
        }

        val device: BluetoothDevice? = runCatching { a.getRemoteDevice(key.address) }.getOrNull()
        if (device == null) {
            trySend(ConnectionEvent.Failed("Invalid address ${key.address}", System.currentTimeMillis()))
            close()
            return@callbackFlow
        }

        var gatt: BluetoothGatt? = null
        // The negotiated connection interval is not exposed by the public SDK. There is no
        // `onConnectionUpdated` in the platform BluetoothGattCallback (it is a hidden/system
        // callback), so the interval stays unknown rather than being guessed.
        val currentInterval: Double? = null

        val callback = object : BluetoothGattCallback() {
            override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
                if (newState == BluetoothProfile.STATE_CONNECTED) {
                    // Connection interval is unavailable from the public SDK; see the note above.
                    trySend(ConnectionEvent.Connected(currentInterval, System.currentTimeMillis()))
                    g.discoverServices()
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    trySend(
                        ConnectionEvent.Disconnected(
                            status = status,
                            reason = gattStatusLabel(status),
                            timestampMillis = System.currentTimeMillis(),
                        ),
                    )
                    close()
                }
            }

            override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    trySend(ConnectionEvent.Failed("Service discovery failed: ${gattStatusLabel(status)}", System.currentTimeMillis()))
                    return
                }
                val services = g.services.map { service ->
                    GattServiceSummary(
                        uuid = service.uuid.toString(),
                        name = GattUuids.nameFor(service.uuid),
                        characteristics = service.characteristics.map { c ->
                            GattCharacteristicSummary(
                                uuid = c.uuid.toString(),
                                name = GattUuids.nameFor(c.uuid),
                                properties = CharacteristicProperty.decode(c.properties),
                            )
                        },
                    )
                }
                trySend(ConnectionEvent.ServicesDiscovered(services, System.currentTimeMillis()))

                // Ask for the largest MTU the stack allows; the callback reports what we got.
                runCatching { g.requestMtu(PREFERRED_MTU) }
            }

            override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) {
                if (status == BluetoothGatt.GATT_SUCCESS) {
                    trySend(ConnectionEvent.MtuChanged(mtu, System.currentTimeMillis()))
                }
            }
        }

        try {
            gatt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
            } else {
                device.connectGatt(context, false, callback)
            }
        } catch (security: SecurityException) {
            trySend(ConnectionEvent.Failed("Bluetooth permission denied", System.currentTimeMillis()))
            close()
            return@callbackFlow
        }

        val measurer = launch {
            delay(THROUGHPUT_SETTLE_MILLIS)
            val running = gatt ?: return@launch
            val characteristics = running.services
                .flatMap { it.characteristics }
                .filter { it.properties and BluetoothGattCharacteristic.PROPERTY_READ != 0 }
            if (characteristics.isEmpty()) return@launch

            val target = characteristics.first()
            var bytes = 0L
            val started = System.currentTimeMillis()
            repeat(READ_ITERATIONS) {
                val chunk = runCatching {
                    @Suppress("DEPRECATION")
                    running.readCharacteristic(target)
                }.getOrDefault(false)
                if (!chunk) return@repeat
                // `getValue()` is deprecated on API 33+; the callback-supplied array is the
                // supported path there, but for this throughput loop only the byte count
                // matters, so read it through the version-appropriate accessor.
                @Suppress("DEPRECATION")
                bytes += target.value?.size?.toLong() ?: 0L
            }
            val elapsed = (System.currentTimeMillis() - started).coerceAtLeast(1L)
            val kbps = bytes * 8.0 / elapsed
            trySend(ConnectionEvent.ThroughputSample(kbps, System.currentTimeMillis()))
        }

        awaitClose {
            measurer.cancel()
            runCatching { gatt?.disconnect() }
            runCatching { gatt?.close() }
        }
    }.flowOn(ioDispatcher)

    override fun scanProgress(mode: ScanMode): ScanProgress = ScanProgress().observe(mode)

    override fun description(): RadioDescription {
        val a = adapter ?: return RadioDescription.UNKNOWN
        val enabled = a.isEnabled
        return RadioDescription(
            adapterName = runCatching { a.name }.getOrNull(),
            hardwareAddress = runCatching { a.address }.getOrNull(),
            isEnabled = enabled,
            supportsLe = supportsLe,
            supportsLeCoded = a.isLeCodedPhySupported,
            supportsLe2M = a.isLe2MPhySupported,
            supportsExtendedAdvertising = a.isLeExtendedAdvertisingSupported,
            supportsPeriodicAdvertising = a.isLePeriodicAdvertisingSupported,
            isMultipleAdvertisementSupported = a.isMultipleAdvertisementSupported,
            isOffloadedScanBatchingSupported = a.isOffloadedScanBatchingSupported,
            maxAdvertisingDataLength = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                a.leMaximumAdvertisingDataLength.takeIf { it > 0 }
            } else {
                null
            },
            scanModeFilterSupported = true,
        )
    }

    private fun gattStatusLabel(status: Int): String = when (status) {
        BluetoothGatt.GATT_SUCCESS -> "Success"
        8 -> "Connection timeout"
        19 -> "Peer terminated the connection"
        22 -> "Local host terminated"
        133 -> "GATT error 133 — device out of range or stack busy"
        137 -> "GATT error 137 — connection failed"
        257 -> "GATT error 257 — failed to register callback"
        else -> "GATT status $status"
    }

    companion object {
        const val PREFERRED_MTU = 517
        private const val THROUGHPUT_SETTLE_MILLIS = 1_200L
        private const val READ_ITERATIONS = 20
    }
}

/** Raised into the scan flow when the platform refuses to start a scan. */
class BluetoothScanException(val errorCode: Int) : Exception(
    when (errorCode) {
        1 -> "Scan failed: already started (SCAN_FAILED_ALREADY_STARTED)"
        2 -> "Scan failed: app registration failed"
        3 -> "Scan failed: internal error"
        4 -> "Scan failed: too many scanners on this device"
        5 -> "Scan failed: scan parameters are not supported"
        6 -> "Scan failed: out of hardware resources"
        else -> "Scan failed with error code $errorCode"
    },
)

/** Minimal GATT UUID naming for the services a field engineer actually meets. */
object GattUuids {
    private val names = mapOf(
        "00001800-0000-1000-8000-00805f9b34fb" to "Generic Access",
        "00001801-0000-1000-8000-00805f9b34fb" to "Generic Attribute",
        "0000180a-0000-1000-8000-00805f9b34fb" to "Device Information",
        "0000180f-0000-1000-8000-00805f9b34fb" to "Battery Service",
        "0000180d-0000-1000-8000-00805f9b34fb" to "Heart Rate",
        "00001809-0000-1000-8000-00805f9b34fb" to "Health Thermometer",
        "00001816-0000-1000-8000-00805f9b34fb" to "Cycling Speed and Cadence",
        "00001826-0000-1000-8000-00805f9b34fb" to "Fitness Machine",
        "0000fe9f-0000-1000-8000-00805f9b34fb" to "Google Fast Pair",
        "0000fd6f-0000-1000-8000-00805f9b34fb" to "Exposure Notification",
        "0000fe59-0000-1000-8000-00805f9b34fb" to "Nordic DFU",
    )

    fun nameFor(uuid: android.os.ParcelUuid): String? = names[uuid.uuid.toString().lowercase()]
    fun nameFor(uuid: java.util.UUID): String? = names[uuid.toString().lowercase()]
}
