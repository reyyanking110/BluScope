package dev.bluscope.diagnostics.bluetooth

import dev.bluscope.diagnostics.core.model.PeerKey
import dev.bluscope.diagnostics.core.model.Transport
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/**
 * The seam between the diagnostic engine and Android's Bluetooth stack.
 *
 * Everything above this interface is pure Kotlin and unit-testable on the JVM; the
 * single Android implementation lives in [AndroidBluetoothRadio]. Keeping the seam
 * this narrow is what makes the engine verifiable without radio hardware.
 */
interface BluetoothRadio {

    /** Current radio state, updated from the broadcast receiver. */
    val state: StateFlow<RadioState>

    /** True when the platform actually reports BLE capability (not just BT classic). */
    val supportsLe: Boolean

    /**
     * Continuous stream of scan observations.
     *
     * The flow is cold: each collection starts a fresh scan and stops it on
     * cancellation. Observations are emitted per advertisement, not per device —
     * de-duplication is the engine's job because it needs the sample history.
     */
    fun scan(mode: ScanMode): Flow<ScanObservation>

    /** Connect to a peer and hold the link open, emitting connection-level metrics. */
    fun connect(key: PeerKey, transport: Transport): Flow<ConnectionEvent>

    /** Human-readable radio summary for the diagnostics dashboard. */
    fun description(): RadioDescription

    /**
     * The scan profile's expected telemetry for [mode]. Exposed on the interface so the
     * coordinator derives the duty cycle from the radio it is actually driving rather
     * than assuming one.
     */
    fun scanProgress(mode: ScanMode): ScanProgress
}

/**
 * Live scan telemetry.
 *
 * [dutyCycle] matters more than it looks: it is the fraction of wall time the scanner
 * actually has its receiver on. A balanced scan listens roughly half the time, so a
 * peer advertising every 100 ms will legitimately appear far less often. Feeding this
 * into [dev.bluscope.diagnostics.core.signal.PacketLossEstimator] is what stops the app
 * blaming the radio for the phone's own power saving.
 */
data class ScanProgress(
    val elapsedMillis: Long = 0L,
    val dutyCycle: Double = 1.0,
    val observedFrames: Int = 0,
) {
    fun observe(mode: ScanMode): ScanProgress = copy(dutyCycle = mode.expectedDutyCycle())
}

/** Platform scan windows: continuous, ~50%, and ~10% listening respectively. */
fun ScanMode.expectedDutyCycle(): Double = when (this) {
    ScanMode.LOW_LATENCY -> 1.0
    ScanMode.BALANCED -> 0.5
    ScanMode.LOW_POWER -> 0.1
}

enum class ScanMode(val label: String, val androidMode: Int) {
    /** Balanced window: ~2 s scan, ~2 s idle. Best battery/latency trade-off. */
    BALANCED("Balanced", 0),

    /** Low latency, high duty cycle. Used when the operator wants live trace data. */
    LOW_LATENCY("Live", 1),

    /** Low power, ~0.5 s window per 5 s. For long unattended captures. */
    LOW_POWER("Low power", 2),
}

data class ScanObservation(
    val address: String,
    val name: String?,
    val rssi: Int,
    val timestampMillis: Long,
    val transport: Transport,
    val addressIsResolvable: Boolean,
    val serviceUuids: List<String> = emptyList(),
    val txPowerDbm: Int? = null,
    val connectable: Boolean? = null,
    val manufacturerId: Int? = null,
    val manufacturerName: String? = null,
    val advertisingIntervalMillis: Long? = null,
)

sealed interface ConnectionEvent {
    data class Connected(
        val connectionIntervalMillis: Double?,
        val timestampMillis: Long,
    ) : ConnectionEvent

    data class MtuChanged(val mtu: Int, val timestampMillis: Long) : ConnectionEvent

    data class ServicesDiscovered(
        val services: List<GattServiceSummary>,
        val timestampMillis: Long,
    ) : ConnectionEvent

    data class ThroughputSample(
        val kbps: Double,
        val timestampMillis: Long,
    ) : ConnectionEvent

    data class Disconnected(
        val status: Int,
        val reason: String,
        val timestampMillis: Long,
    ) : ConnectionEvent

    data class Failed(val reason: String, val timestampMillis: Long) : ConnectionEvent
}

data class GattServiceSummary(
    val uuid: String,
    val name: String?,
    val characteristics: List<GattCharacteristicSummary>,
)

data class GattCharacteristicSummary(
    val uuid: String,
    val name: String?,
    val properties: Set<CharacteristicProperty>,
)

enum class CharacteristicProperty(val label: String) {
    READ("read"),
    WRITE("write"),
    WRITE_NO_RESPONSE("write without response"),
    NOTIFY("notify"),
    INDICATE("indicate"),
    ;

    companion object {
        fun decode(mask: Int): Set<CharacteristicProperty> = buildSet {
            if (mask and 0x02 != 0) add(READ)
            if (mask and 0x08 != 0) add(WRITE)
            if (mask and 0x04 != 0) add(WRITE_NO_RESPONSE)
            if (mask and 0x10 != 0) add(NOTIFY)
            if (mask and 0x20 != 0) add(INDICATE)
        }
    }
}

enum class RadioState {
    UNKNOWN,
    UNSUPPORTED,
    OFF,
    TURNING_ON,
    ON,
    TURNING_OFF,
}

data class RadioDescription(
    val adapterName: String?,
    val hardwareAddress: String?,
    val isEnabled: Boolean,
    val supportsLe: Boolean,
    val supportsLeCoded: Boolean,
    val supportsLe2M: Boolean,
    val supportsExtendedAdvertising: Boolean,
    val supportsPeriodicAdvertising: Boolean,
    val isMultipleAdvertisementSupported: Boolean,
    val isOffloadedScanBatchingSupported: Boolean,
    val maxAdvertisingDataLength: Int?,
    val scanModeFilterSupported: Boolean,
) {
    companion object {
        val UNKNOWN = RadioDescription(
            adapterName = null,
            hardwareAddress = null,
            isEnabled = false,
            supportsLe = false,
            supportsLeCoded = false,
            supportsLe2M = false,
            supportsExtendedAdvertising = false,
            supportsPeriodicAdvertising = false,
            isMultipleAdvertisementSupported = false,
            isOffloadedScanBatchingSupported = false,
            maxAdvertisingDataLength = null,
            scanModeFilterSupported = false,
        )
    }
}
