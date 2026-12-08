package dev.bluscope.diagnostics.vendor

import dev.bluscope.diagnostics.gatt.ByteReader

/**
 * Xiaomi (company IDs 0x038F, 0x0822) and Huami/Amazfit (0x0157).
 *
 * Same position as [AppleAdapter], for the same reason: Xiaomi's Mi Band / earbud
 * service-data payloads are not published. The byte offsets commonly cited in community
 * notes differ between accessory generations and are not reproducible enough to ship.
 *
 * Consequence: earbud and case battery for Xiaomi wearables is reported as
 * unavailable-with-explanation, not guessed. Users see why.
 */
class XiaomiAdapter : VendorAdapter {

    override val id = "xiaomi"
    override val displayName = "Xiaomi / Huami"
    override val manufacturerId: Int? = COMPANY_ID_XIAOMI

    private val companyIds = setOf(COMPANY_ID_XIAOMI, COMPANY_ID_XIAOMI_MI, COMPANY_ID_HUAMI)

    override fun matches(input: VendorInput): Boolean = input.manufacturerId in companyIds

    override fun decodeExtra(input: VendorInput): VendorResult? {
        if (!matches(input)) return null
        val id = input.manufacturerId
        val reader = input.manufacturerPayload?.let(::ByteReader)
        return VendorResult(
            adapterId = this.id,
            adapterName = displayName,
            confidence = Confidence.IDENTIFIED_ONLY,
            extra = listOfNotNull(
                reader?.let {
                    dev.bluscope.diagnostics.core.model.TelemetryValue(
                        metric = dev.bluscope.diagnostics.core.model.Metric.CASE_BATTERY_PERCENT,
                        value = null,
                        unit = "%",
                        provenance = dev.bluscope.diagnostics.core.model.Provenance.ADVERTISED,
                        raw = it.hex(),
                        note = "Company ID 0x%04X. Payload layout is not published; "
                            .format(id ?: 0) + "no case battery level is decoded.",
                    )
                },
            ),
            notes = listOf(
                "Xiaomi/Huami accessory payloads are undocumented and differ per generation.",
                "No earbud or case battery level is reported for this device.",
            ),
        )
    }

    companion object {
        const val COMPANY_ID_XIAOMI = 0x038F
        const val COMPANY_ID_XIAOMI_MI = 0x0822
        const val COMPANY_ID_HUAMI = 0x0157
    }
}
