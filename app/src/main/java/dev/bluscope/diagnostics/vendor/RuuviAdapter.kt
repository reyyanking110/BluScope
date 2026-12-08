package dev.bluscope.diagnostics.vendor

import dev.bluscope.diagnostics.core.model.Metric
import dev.bluscope.diagnostics.core.model.Provenance
import dev.bluscope.diagnostics.core.model.TelemetryValue
import dev.bluscope.diagnostics.gatt.ByteReader

/**
 * Ruuvi (company ID 0x0499) — the one adapter here that decodes a **published** format.
 *
 * RuuviTag advertises a manufacturer-specific payload whose data-format byte (the first
 * byte after the company ID) identifies the layout. Format 5 ("RAWv2", 24 bytes) is
 * documented in the open-source Ruuvi sensor specification.
 *
 * BlueScope implements ONLY what is unambiguous in that layout, and only when the length
 * matches. Fields it cannot validate (acceleration, sequence/tx-power trailing bytes) are
 * not reported. This adapter reports *environmental telemetry*, not a battery percentage
 * — RAWv2 carries a voltage in millivolts, not a state-of-charge estimate, and converting
 * one to the other would require a discharge curve BlueScope does not have.
 */
class RuuviAdapter : VendorAdapter {

    override val id = "ruuvi"
    override val displayName = "Ruuvi"
    override val manufacturerId = COMPANY_ID

    override fun matches(input: VendorInput): Boolean = input.manufacturerId == COMPANY_ID

    override fun decodeExtra(input: VendorInput): VendorResult? {
        if (!matches(input)) return null
        val payload = input.manufacturerPayload
            ?: return VendorResult(
                adapterId = id,
                adapterName = displayName,
                confidence = Confidence.IDENTIFIED_ONLY,
                notes = listOf("Ruuvi vendor identified; no manufacturer payload present."),
            )

        val reader = ByteReader(payload)
        val format = reader.u8(0)

        if (format != FORMAT_RAW_V2) {
            return VendorResult(
                adapterId = id,
                adapterName = displayName,
                confidence = Confidence.IDENTIFIED_ONLY,
                extra = listOf(
                    TelemetryValue(
                        metric = Metric.TEMPERATURE,
                        value = null,
                        unit = "°C",
                        provenance = Provenance.ADVERTISED,
                        raw = reader.hex(),
                        note = "Ruuvi data format $format is not implemented; only RAWv2 " +
                            "(format 5) is decoded.",
                    ),
                ),
                notes = listOf("Unsupported Ruuvi data format $format."),
            )
        }

        // RAWv2 layout, offsets validated against the documented 24-byte structure.
        if (payload.size < FORMAT_RAW_V2_LENGTH) {
            return VendorResult(
                adapterId = id,
                adapterName = displayName,
                confidence = Confidence.NONE,
                notes = listOf(
                    "Ruuvi RAWv2 payload was ${payload.size} bytes; " +
                        "$FORMAT_RAW_V2_LENGTH expected. Rejected rather than padded.",
                ),
            )
        }

        val temperature = reader.s16(TEMP_OFFSET)?.let { it / 200.0 }
        val humidity = reader.u16(HUMIDITY_OFFSET)?.let { it * 0.0025 }
        // RAWv2 pressure is a uint16 in units of 1/50000 of a bar, offset by 50000 Pa:
        //     pressure_pa = raw * 50000 + 50000
        // Treating it as a plain Pa value (the earlier bug) under-reports by 10x.
        val pressurePa = reader.u16(PRESSURE_OFFSET)?.let { it * 50_000L + 50_000L }
        val voltageMv = reader.u16(VOLTAGE_OFFSET)?.let { it and 0x7FFF }

        return VendorResult(
            adapterId = id,
            adapterName = displayName,
            confidence = Confidence.CERTAIN,
            extra = listOfNotNull(
                temperature?.let {
                    TelemetryValue(
                        metric = Metric.TEMPERATURE,
                        value = it,
                        unit = "°C",
                        provenance = Provenance.ADVERTISED,
                        raw = ByteReader(payload.copyOfRange(TEMP_OFFSET, TEMP_OFFSET + 2)).hex(),
                        note = "Ruuvi RAWv2 temperature field.",
                    )
                },
                humidity?.takeIf { it in 0.0..100.0 }?.let {
                    TelemetryValue(
                        metric = Metric.HUMIDITY,
                        value = it,
                        unit = "%",
                        provenance = Provenance.ADVERTISED,
                        raw = ByteReader(payload.copyOfRange(HUMIDITY_OFFSET, HUMIDITY_OFFSET + 2)).hex(),
                        note = "Ruuvi RAWv2 humidity field.",
                    )
                },
                pressurePa?.takeIf { it in 30_000L..110_000L }?.let {
                    TelemetryValue(
                        metric = Metric.PRESSURE,
                        value = it / 100.0,
                        unit = "hPa",
                        provenance = Provenance.ADVERTISED,
                        raw = ByteReader(payload.copyOfRange(PRESSURE_OFFSET, PRESSURE_OFFSET + 2)).hex(),
                        note = "Ruuvi RAWv2 pressure field.",
                    )
                },
                voltageMv?.takeIf { it in 1000..5000 }?.let {
                    TelemetryValue(
                        metric = Metric.BATTERY_VOLTAGE,
                        value = it / 1000.0,
                        unit = "V",
                        provenance = Provenance.ADVERTISED,
                        raw = ByteReader(payload.copyOfRange(VOLTAGE_OFFSET, VOLTAGE_OFFSET + 2)).hex(),
                        note = "Ruuvi RAWv2 supply voltage field (millivolts).",
                    )
                },
            ),
            notes = listOf(
                "Decoded from the documented Ruuvi RAWv2 format.",
                "No state-of-charge percentage is reported: RAWv2 carries voltage, and " +
                    "converting voltage to a percentage needs a discharge curve BlueScope " +
                    "does not have.",
            ),
        )
    }

    companion object {
        const val COMPANY_ID = 0x0499
        const val FORMAT_RAW_V2 = 5
        const val FORMAT_RAW_V2_LENGTH = 24

        // Offsets within the manufacturer payload, counting the format byte at 0.
        private const val TEMP_OFFSET = 1
        private const val HUMIDITY_OFFSET = 3
        private const val PRESSURE_OFFSET = 5
        private const val VOLTAGE_OFFSET = 13
    }
}
