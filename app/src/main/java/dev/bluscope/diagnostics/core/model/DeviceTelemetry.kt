package dev.bluscope.diagnostics.core.model

/**
 * Where a telemetry value came from. This is not decoration: the UI and the reports use
 * it to show the operator which numbers are measured, which are estimated models, and
 * which were inferred rather than reported.
 */
enum class Provenance(val label: String) {
    /** Read directly from a GATT characteristic defined by the Bluetooth SIG. */
    MEASURED("measured"),

    /** Decoded from advertisement data (a manufacturer- or service-specific payload). */
    ADVERTISED("advertised"),

    /** Derived from other measurements by a documented model (e.g. RSSI → distance). */
    ESTIMATED("estimated"),

    /** Inferred from a device pattern. Never presented as a measurement. */
    INFERRED("inferred"),
}

/**
 * A single telemetry reading.
 *
 * [value] is nullable and [provenance] is mandatory, so it is structurally impossible to
 * emit a numeric reading without saying where it came from. [raw] preserves the original
 * bytes for audit when the reading came off the wire.
 */
data class TelemetryValue(
    val metric: Metric,
    val value: Double?,
    val unit: String,
    val provenance: Provenance,
    val raw: String? = null,
    val note: String? = null,
) {
    val isAvailable: Boolean get() = value != null
}

/** Metrics BlueScope can report. Anything not in this enum is not reported at all. */
enum class Metric(val label: String, val unit: String) {
    BATTERY_PERCENT("Battery level", "%"),
    BATTERY_VOLTAGE("Battery voltage", "V"),
    BATTERY_CURRENT("Battery current", "A"),
    BATTERY_TEMPERATURE("Battery temperature", "°C"),
    BATTERY_CAPACITY_MAH("Design capacity", "mAh"),
    BATTERY_CHARGING("Charging", ""),
    BATTERY_RUNTIME_ESTIMATE("Estimated runtime", "h"),
    CASE_BATTERY_PERCENT("Case battery level", "%"),
    CASE_BATTERY_VOLTAGE("Case battery voltage", "V"),
    CASE_CHARGING("Case charging", ""),
    TEMPERATURE("Ambient temperature", "°C"),
    HUMIDITY("Relative humidity", "%"),
    PRESSURE("Pressure", "hPa"),
    FIRMWARE("Firmware revision", ""),
    HARDWARE("Hardware revision", ""),
    SOFTWARE("Software revision", ""),
    MODEL("Model number", ""),
    SERIAL("Serial number", ""),
    MANUFACTURER("Manufacturer", ""),
    PNP_ID("PnP identifier", ""),
    SYSTEM_ID("System ID", ""),
    POWER_STATE("Power state", ""),
}

/**
 * Battery information as a coherent whole.
 *
 * Note what is deliberately NOT a field: state-of-health, cycle count, cell chemistry and
 * the like. Those are not exposed by the Battery Service (0x180F), which defines exactly one
 * characteristic — Battery Level (0x2A19), a single uint8 percentage. Reporting them would
 * require vendor-specific decoding that BlueScope does not perform, so the model does not
 * give anywhere to put them.
 */
data class BatteryInfo(
    val levelPercent: TelemetryValue,
    val voltage: TelemetryValue? = null,
    val current: TelemetryValue? = null,
    val temperature: TelemetryValue? = null,
    val designCapacityMah: TelemetryValue? = null,
    val charging: TelemetryValue? = null,
    val powerState: TelemetryValue? = null,
    /** Present only when a vendor adapter actually decoded a case battery. */
    val caseInfo: CaseInfo? = null,
) {
    /** Runtime estimate from design capacity and current draw. Null unless both are real. */
    fun runtimeEstimateHours(currentAmps: Double?): TelemetryValue? {
        val capacity = designCapacityMah?.value ?: return null
        val current = currentAmps ?: return null
        if (current <= 0.0) return null
        val usableMah = capacity * (levelPercent.value ?: return null) / 100.0
        return TelemetryValue(
            metric = Metric.BATTERY_RUNTIME_ESTIMATE,
            value = ByteReaderRound.round(usableMah / (current * 1000.0), 2),
            unit = "h",
            provenance = Provenance.ESTIMATED,
            note = "From design capacity and measured current draw, not from the device.",
        )
    }
}

/** Earbud charging case, when a vendor adapter can actually decode it. */
data class CaseInfo(
    val levelPercent: TelemetryValue?,
    val voltage: TelemetryValue?,
    val charging: TelemetryValue?,
    val vendor: String,
    /** How the value was obtained, e.g. "Apple manufacturer-specific advertisement (0x004C)". */
    val source: String,
) {
    val hasAnyValue: Boolean
        get() = listOf(levelPercent, voltage, charging).any { it?.isAvailable == true }
}

/** Device Information Service (0x180A) contents. All strings are plain SIG reads. */
data class DeviceInformation(
    val manufacturer: String? = null,
    val model: String? = null,
    val serial: String? = null,
    val hardware: String? = null,
    val firmware: String? = null,
    val software: String? = null,
    val systemId: String? = null,
    val pnpId: String? = null,
    /** Which characteristics the device actually exposed, in UUID short form. */
    val presentCharacteristics: Set<Int> = emptySet(),
) {
    val isEmpty: Boolean
        get() = listOf(manufacturer, model, serial, hardware, firmware, software, systemId, pnpId)
            .all { it == null }
}

/** Internal rounding helper so the model package stays free of gatt/ imports. */
internal object ByteReaderRound {
    fun round(value: Double, decimals: Int): Double {
        var factor = 1.0
        repeat(decimals) { factor *= 10.0 }
        return kotlin.math.round(value * factor) / factor
    }
}

/**
 * Everything BlueScope learned about one device. Composed by the capability analyzer and
 * rendered by the detail screen and the report exporters.
 */
data class DeviceProfile(
    val key: PeerKey,
    val displayName: String?,
    val transports: Set<Transport>,
    val information: DeviceInformation = DeviceInformation(),
    val battery: BatteryInfo? = null,
    val telemetry: List<TelemetryValue> = emptyList(),
    /** Vendor adapter that produced extra telemetry, if any. */
    val activeAdapter: String? = null,
    /** Services discovered during a GATT session; empty when never connected. */
    val discoveredServiceUuids: List<String> = emptyList(),
    /** True when the device was reachable over Classic rather than LE. */
    val classicProfiles: Set<String> = emptySet(),
    /** Timestamp of the last successful data collection. */
    val collectedAtMillis: Long? = null,
)
