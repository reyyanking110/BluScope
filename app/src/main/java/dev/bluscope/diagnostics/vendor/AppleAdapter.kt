package dev.bluscope.diagnostics.vendor

import dev.bluscope.diagnostics.core.model.Metric
import dev.bluscope.diagnostics.core.model.Provenance
import dev.bluscope.diagnostics.core.model.TelemetryValue
import dev.bluscope.diagnostics.gatt.ByteReader

/**
 * Apple (company ID 0x004C).
 *
 * Honest scope statement: Apple's proximity-pairing payloads are **not publicly
 * documented**. The widely-referenced byte layouts floating around (the "0x07 battery
 * bits", the 0x10/0x0F status bytes on AirPods) come from community reverse engineering
 * and vary by product generation, firmware and payload subtype. Different sources
 * disagree on the bit positions, and Apple has never published a specification.
 *
 * BlueScope therefore does NOT decode a case percentage from Apple advertisements. Doing
 * so would be fabrication dressed up as telemetry, and a wrong battery reading in a
 * charging-case diagnostic is worse than no reading.
 *
 * What this adapter does do:
 *  - identify the vendor so the capability analyzer can name it;
 *  - report whether the device advertises as a proximity-pairing candidate;
 *  - surface the raw payload bytes into the report so a human can compare them against
 *    the actual product's documentation.
 */
class AppleAdapter : VendorAdapter {

    override val id = "apple"
    override val displayName = "Apple"
    override val manufacturerId = COMPANY_ID

    override fun matches(input: VendorInput): Boolean = input.manufacturerId == COMPANY_ID

    /**
     * Returns an identification-only result. Deliberately no [decodeCase].
     *
     * If a verified layout for a specific product family is ever established (and can be
     * cited), it should be added as a *separate* adapter keyed to that product — not
     * folded into a generic Apple decoder that pretends all Apple devices behave alike.
     */
    override fun decodeExtra(input: VendorInput): VendorResult? {
        if (!matches(input)) return null
        val payload = input.manufacturerPayload ?: return VendorResult(
            adapterId = id,
            adapterName = displayName,
            confidence = Confidence.IDENTIFIED_ONLY,
            notes = listOf("Apple vendor identified from the scan record; no payload available."),
        )

        val reader = ByteReader(payload)
        val type = reader.u8(0)
        return VendorResult(
            adapterId = id,
            adapterName = displayName,
            confidence = Confidence.IDENTIFIED_ONLY,
            extra = listOf(
                TelemetryValue(
                    metric = Metric.CASE_BATTERY_PERCENT,
                    value = null,
                    unit = "%",
                    provenance = Provenance.ADVERTISED,
                    raw = reader.hex(),
                    note = "Apple payload type 0x%02X. Layout is not publicly documented; "
                        .format(type ?: 0) +
                        "BlueScope does not decode a battery level from it.",
                ),
            ),
            notes = listOf(
                "Apple proximity-pairing payloads are undocumented and vary by product " +
                    "generation. No case or earbud battery level is reported for this device.",
                "Raw payload is included above for comparison against vendor documentation.",
            ),
        )
    }

    companion object {
        const val COMPANY_ID = 0x004C
        /** Payload type byte values seen in the wild; used only for labelling, never decoding. */
        const val TYPE_PROXIMITY_PAIRING = 0x07
        const val TYPE_NEARBY = 0x10
        const val TYPE_NEARBY_ALT = 0x0F
    }
}
