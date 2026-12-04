package dev.bluscope.diagnostics.vendor

import dev.bluscope.diagnostics.core.model.Metric
import dev.bluscope.diagnostics.core.model.Provenance
import dev.bluscope.diagnostics.core.model.TelemetryValue
import dev.bluscope.diagnostics.gatt.ByteReader

/**
 * Inputs a vendor adapter is allowed to see.
 *
 * Everything is nullable or empty-by-default because a device may expose none of it. An
 * adapter that receives no advertisement payload must return no case information rather
 * than a default — see [VendorAdapter.decodeCase].
 */
data class VendorInput(
    val address: String,
    /** Human name from the scan record, if any. */
    val name: String? = null,
    /** Bluetooth SIG company identifier from the manufacturer-specific advertisement field. */
    val manufacturerId: Int? = null,
    /** Raw manufacturer-specific advertisement payload (without the 2-byte company ID). */
    val manufacturerPayload: ByteArray? = null,
    /** Raw 16-bit service-data payloads keyed by short-form service UUID. */
    val serviceData: Map<Int, ByteArray> = emptyMap(),
    /** Battery level read from the SIG battery service, when available. */
    val sigBatteryPercent: Double? = null,
    /** Device Information payloads that were read, keyed by short-form characteristic UUID. */
    val deviceInformation: Map<Int, ByteArray> = emptyMap(),
    /** Short-form service UUIDs the device advertised. */
    val advertisedServices: Set<Int> = emptySet(),
)

/**
 * Result of a vendor decode.
 *
 * [confidence] is deliberately not a percentage of "how sure we are" in the abstract: it
 * is [Confidence.CERTAIN] only when the format is a published, unambiguous layout that
 * BlueScope implements and the payload length matches. Anything less is reported as such
 * and, importantly, is never presented to the user as a measurement.
 */
data class VendorResult(
    val adapterId: String,
    val adapterName: String,
    val confidence: Confidence,
    val caseLevel: TelemetryValue? = null,
    val caseVoltage: TelemetryValue? = null,
    val caseCharging: TelemetryValue? = null,
    val extra: List<TelemetryValue> = emptyList(),
    val notes: List<String> = emptyList(),
) {
    val hasCaseData: Boolean
        get() = listOf(caseLevel, caseVoltage, caseCharging).any { it?.isAvailable == true }
}

enum class Confidence {
    /** Published layout, implemented here, payload length validated. */
    CERTAIN,

    /** Vendor identified, layout known to exist, but BlueScope does not decode it. */
    IDENTIFIED_ONLY,

    /** Not decodable from the data available. */
    NONE,
}

/**
 * A vendor-specific telemetry decoder.
 *
 * Contract for implementers — this is what prevents fabricated data:
 *  1. Only implement a layout you can cite. If the wire format is not published or not
 *     reverse-engineered with enough confidence to be reproducible, do NOT implement
 *     `decodeCase`; leave the default and return [Confidence.IDENTIFIED_ONLY].
 *  2. Validate payload length before indexing. Return fewer values, not padded ones.
 *  3. Never derive a numeric battery percentage from a non-battery field.
 *  4. Every value you return must carry [Provenance.MEASURED] or [Provenance.ADVERTISED]
 *     with the raw bytes attached.
 */
interface VendorAdapter {

    /** Stable identifier used in reports, e.g. "apple". */
    val id: String

    /** Human name, e.g. "Apple". */
    val displayName: String

    /** Company identifier this adapter keys on, when it is manufacturer-based. */
    val manufacturerId: Int?

    /** True when [input] looks like this vendor's device. Must be cheap and side-effect free. */
    fun matches(input: VendorInput): Boolean

    /**
     * Decodes case/accessory battery information.
     *
     * Default implementation returns null: an adapter that has not implemented decoding
     * says nothing rather than guessing.
     */
    fun decodeCase(input: VendorInput): VendorResult? = null

    /** Optional extra telemetry (e.g. temperature) this adapter can decode. */
    fun decodeExtra(input: VendorInput): VendorResult? = null
}

/** Shared helpers for adapters. */
internal object AdapterSupport {

    /**
     * Reads a percentage byte, rejecting out-of-range values instead of clamping.
     * Returns null so callers can omit the field entirely.
     */
    fun percent(reader: ByteReader, offset: Int, note: String): TelemetryValue? {
        val raw = reader.u8(offset) ?: return null
        if (raw > 100) return null
        return TelemetryValue(
            metric = Metric.CASE_BATTERY_PERCENT,
            value = raw.toDouble(),
            unit = "%",
            provenance = Provenance.ADVERTISED,
            raw = "%02X".format(raw),
            note = note,
        )
    }

    /** Bit flags helper that keeps adapters declarative. */
    fun flag(reader: ByteReader, offset: Int, mask: Int): Boolean? {
        val value = reader.u8(offset) ?: return null
        return value and mask != 0
    }
}
