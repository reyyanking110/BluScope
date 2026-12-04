package dev.bluscope.diagnostics.bluetooth

import dev.bluscope.diagnostics.gatt.CharacteristicIds
import dev.bluscope.diagnostics.gatt.GattUuids

/**
 * The result of one GATT collection session.
 *
 * Values are stored as raw bytes keyed by characteristic short-form UUID. Parsing is done
 * by the pure parsers in `gatt/`, which keeps the Android layer free of decoding logic and
 * lets every decoder be unit-tested without a radio.
 */
data class GattSession(
    val address: String,
    val connected: Boolean,
    val mtu: Int?,
    val connectionIntervalMillis: Double?,
    val serviceUuids: List<String>,
    val readValues: Map<Int, ByteArray>,
    /** Characteristics that were present but returned an error on read. */
    val failedReads: Map<Int, String>,
    val error: String? = null,
) {
    val hasBatteryLevel: Boolean get() = CharacteristicIds.BATTERY_LEVEL in readValues
    val hasDeviceInformation: Boolean get() = readValues.keys.any {
        it in DEVICE_INFO_IDS
    }
    val batteryServicePresent: Boolean
        get() = serviceUuids.any(GattUuids::isBatteryService)
    val deviceInformationPresent: Boolean
        get() = serviceUuids.any(GattUuids::isDeviceInformationService)

    /** Short-form UUIDs of every characteristic BlueScope knows how to decode. */
    fun telemetryCharacteristicCount(): Int = readValues.keys.count { it in DECODABLE_IDS }

    companion object {
        val DEVICE_INFO_IDS = setOf(
            CharacteristicIds.MANUFACTURER_NAME,
            CharacteristicIds.MODEL_NUMBER,
            CharacteristicIds.SERIAL_NUMBER,
            CharacteristicIds.HARDWARE_REVISION,
            CharacteristicIds.FIRMWARE_REVISION,
            CharacteristicIds.SOFTWARE_REVISION,
            CharacteristicIds.SYSTEM_ID,
            CharacteristicIds.PNP_ID,
        )

        val DECODABLE_IDS = DEVICE_INFO_IDS + setOf(
            CharacteristicIds.BATTERY_LEVEL,
            CharacteristicIds.BATTERY_POWER_STATE,
            CharacteristicIds.TEMPERATURE,
            CharacteristicIds.HUMIDITY,
            CharacteristicIds.PRESSURE,
        )

        val EMPTY = GattSession(
            address = "",
            connected = false,
            mtu = null,
            connectionIntervalMillis = null,
            serviceUuids = emptyList(),
            readValues = emptyMap(),
            failedReads = emptyMap(),
            error = "No session",
        )
    }
}

/** Marker interface implemented by the Android side, kept small for testability. */
interface GattProbe {
    /**
     * Connects, enumerates services, and reads every characteristic BlueScope can decode.
     *
     * Implementations must not fabricate a value for a characteristic that failed to read:
     * failures go into [GattSession.failedReads] with a reason.
     */
    suspend fun collect(address: String, timeoutMillis: Long = DEFAULT_TIMEOUT_MILLIS): GattSession

    companion object {
        const val DEFAULT_TIMEOUT_MILLIS = 15_000L
    }
}
