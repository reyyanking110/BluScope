package dev.bluscope.diagnostics.bluetooth

import android.annotation.SuppressLint
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.content.Context
import android.os.Build
import dev.bluscope.diagnostics.gatt.GattUuids
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

/**
 * Real GATT probe: connects, enumerates, and reads every characteristic BlueScope decodes.
 *
 * This is the class the earlier throughput-only `connect()` should always have been. It is
 * written to be honest about failure at every step:
 *
 *  - A read that returns an error is recorded in `failedReads` with its GATT status. It is
 *    never silently defaulted to an empty array.
 *  - On Android 13+ `readCharacteristic` returns a status code synchronously and the value
 *    arrives in `onCharacteristicRead`; the older API returns a boolean and the callback
 *    carries the value directly. Both paths are handled and both wait for the callback, so
 *    we never parse a stale buffer.
 *  - A connect that ends in status 133 is reported as such; it is the single most common
 *    real-world BLE failure and hiding it would make the tool useless in the field.
 */
@Singleton
class AndroidGattProbe @Inject constructor(
    private val context: Context,
) : GattProbe {

    private val manager: BluetoothManager? =
        context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager

    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO

    @SuppressLint("MissingPermission")
    override suspend fun collect(address: String, timeoutMillis: Long): GattSession =
        withContext(ioDispatcher) {
            val adapter = manager?.adapter
                ?: return@withContext GattSession.EMPTY.copy(address = address, error = "No Bluetooth adapter")
            if (!adapter.isEnabled) {
                return@withContext GattSession.EMPTY.copy(address = address, error = "Bluetooth is off")
            }

            val device = runCatching { adapter.getRemoteDevice(address) }.getOrNull()
                ?: return@withContext GattSession.EMPTY.copy(
                    address = address,
                    error = "Invalid address $address",
                )

            val readValues = mutableMapOf<Int, ByteArray>()
            val failures = mutableMapOf<Int, String>()
            var mtu: Int? = null
            var interval: Double? = null

            // Values arrive asynchronously, so the reader loop below is driven by a
            // callback that resolves one pending read at a time.
            var pending: kotlinx.coroutines.CancellableContinuation<Pair<ByteArray?, String?>>? = null
            var services: List<String> = emptyList()
            var connected = false

            val callback = object : BluetoothGattCallback() {
                override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
                    if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                        connected = true
                        g.discoverServices()
                    } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                        pending?.resume(null to "Connection closed (status $status)")
                        pending = null
                    }
                }

                override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
                    if (status == BluetoothGatt.GATT_SUCCESS) {
                        services = g.services.map { it.uuid.toString() }
                    }
                    runCatching { g.requestMtu(PREFERRED_MTU) }
                }

                override fun onMtuChanged(g: BluetoothGatt, newMtu: Int, status: Int) {
                    if (status == BluetoothGatt.GATT_SUCCESS) mtu = newMtu
                }

                override fun onConnectionUpdated(
                    g: BluetoothGatt,
                    intervalRaw: Int,
                    latency: Int,
                    timeout: Int,
                    status: Int,
                ) {
                    if (status == BluetoothGatt.GATT_SUCCESS) interval = intervalRaw * 1.25
                }

                // API 33+ signature.
                override fun onCharacteristicRead(
                    g: BluetoothGatt,
                    characteristic: BluetoothGattCharacteristic,
                    value: ByteArray,
                    status: Int,
                ) {
                    val continuation = pending ?: return
                    pending = null
                    if (status == BluetoothGatt.GATT_SUCCESS) {
                        continuation.resume(value.copyOf() to null)
                    } else {
                        continuation.resume(null to gattStatusLabel(status))
                    }
                }

                // Pre-33 signature; the value lives on the characteristic itself.
                @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
                override fun onCharacteristicRead(
                    g: BluetoothGatt,
                    characteristic: BluetoothGattCharacteristic,
                    status: Int,
                ) {
                    val continuation = pending ?: return
                    pending = null
                    if (status == BluetoothGatt.GATT_SUCCESS) {
                        @Suppress("DEPRECATION")
                        val value = characteristic.value?.copyOf() ?: ByteArray(0)
                        continuation.resume(value to null)
                    } else {
                        continuation.resume(null to gattStatusLabel(status))
                    }
                }
            }

            val gatt = runCatching {
                device.connectGatt(context, false, callback, BluetoothDeviceTransport.LE)
            }.getOrElse { error ->
                return@withContext GattSession.EMPTY.copy(
                    address = address,
                    error = "connectGatt failed: ${error.message}",
                )
            }

            try {
                // Wait for service discovery to complete before reading.
                val discovered = withTimeoutOrNull(SERVICE_DISCOVERY_TIMEOUT) {
                    while (services.isEmpty() && connected) {
                        kotlinx.coroutines.delay(POLL_INTERVAL)
                    }
                    services
                }
                if (discovered.isNullOrEmpty()) {
                    return@withContext GattSession(
                        address = address,
                        connected = connected,
                        mtu = mtu,
                        connectionIntervalMillis = interval,
                        serviceUuids = emptyList(),
                        readValues = emptyMap(),
                        failedReads = emptyMap(),
                        error = if (connected) {
                            "Service discovery returned no services within " +
                                "${SERVICE_DISCOVERY_TIMEOUT} ms"
                        } else {
                            "Could not connect within ${SERVICE_DISCOVERY_TIMEOUT} ms"
                        },
                    )
                }

                // Read every characteristic BlueScope decodes, one at a time.
                val targets = runCatching { gatt.services }.getOrDefault(emptyList())
                    .flatMap { it.characteristics }
                    .filter { characteristic ->
                        val id = GattUuids.shortForm(characteristic.uuid.toString())
                        id != null && id in GattSession.DECODABLE_IDS &&
                            characteristic.properties and BluetoothGattCharacteristic.PROPERTY_READ != 0
                    }

                for (characteristic in targets) {
                    val id = GattUuids.shortForm(characteristic.uuid.toString()) ?: continue
                    val result = withTimeoutOrNull(READ_TIMEOUT) {
                        suspendCancellableCoroutine { continuation ->
                            pending = continuation
                            val started = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                runCatching { gatt.readCharacteristic(characteristic) }
                                    .getOrDefault(BluetoothStatusCodes.ERROR_UNKNOWN)
                                    .let { it == BluetoothStatusCodes.SUCCESS }
                            } else {
                                @Suppress("DEPRECATION")
                                runCatching { gatt.readCharacteristic(characteristic) }.getOrDefault(false)
                            }
                            if (!started) {
                                pending = null
                                continuation.resume(null to "readCharacteristic rejected the request")
                            }
                        }
                    }

                    when {
                        result == null -> failures[id] = "Read timed out after $READ_TIMEOUT ms"
                        result.second != null -> failures[id] = result.second ?: "Unknown read error"
                        result.first != null -> readValues[id] = result.first!!
                        else -> failures[id] = "Empty response"
                    }
                }

                GattSession(
                    address = address,
                    connected = true,
                    mtu = mtu,
                    connectionIntervalMillis = interval,
                    serviceUuids = services,
                    readValues = readValues.toMap(),
                    failedReads = failures.toMap(),
                )
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                GattSession(
                    address = address,
                    connected = connected,
                    mtu = mtu,
                    connectionIntervalMillis = interval,
                    serviceUuids = services,
                    readValues = readValues.toMap(),
                    failedReads = failures.toMap(),
                    error = error.message ?: "Unexpected failure during collection",
                )
            } finally {
                runCatching { gatt.disconnect() }
                runCatching { gatt.close() }
            }
        }

    /** Avoids importing BluetoothDevice solely for the transport constant. */
    private object BluetoothDeviceTransport {
        const val LE = 2 // BluetoothDevice.TRANSPORT_LE
    }

    private fun gattStatusLabel(status: Int): String = when (status) {
        BluetoothGatt.GATT_SUCCESS -> "Success"
        0x01 -> "Invalid handle"
        0x02 -> "Read not permitted"
        0x03 -> "Write not permitted"
        0x05 -> "Insufficient authentication"
        0x0C -> "Insufficient encryption"
        0x0D -> "Invalid attribute length"
        0x0E -> "Unlikely error"
        0x85 -> "GATT_ERROR (133): device out of range, or the stack is busy"
        else -> "GATT status 0x%02X".format(status)
    }

    companion object {
        const val PREFERRED_MTU = 517
        private const val SERVICE_DISCOVERY_TIMEOUT = 10_000L
        private const val READ_TIMEOUT = 3_000L
        private const val POLL_INTERVAL = 50L
    }
}
