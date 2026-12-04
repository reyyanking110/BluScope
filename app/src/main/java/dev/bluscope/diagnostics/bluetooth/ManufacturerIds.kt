package dev.bluscope.diagnostics.bluetooth

/**
 * Small lookup of Bluetooth SIG company identifiers that show up constantly on a scan.
 *
 * Deliberately partial: this covers the vendors a field engineer is likely to meet, and
 * unknown IDs fall back to a numeric label rather than a guess. Full registry:
 * https://www.bluetooth.com/specifications/assigned-numbers/company-identifiers/
 */
object ManufacturerIds {
    private val names = mapOf(
        0x0000 to "Ericsson",
        0x0001 to "Nokia",
        0x0002 to "Intel",
        0x0006 to "Microsoft",
        0x000A to "Cambridge Silicon Radio",
        0x004C to "Apple",
        0x0075 to "Samsung",
        0x0087 to "Garmin",
        0x00E0 to "Google",
        0x0157 to "Anhui Huami (Amazfit)",
        0x0171 to "Amazon",
        0x02E5 to "Espressif",
        0x038F to "Xiaomi",
        0x0499 to "Ruuvi",
        0x06A3 to "Nordic Semiconductor",
        0x0822 to "Xiaomi (Mi)",
        0x0AEA to "Tile",
        0x0D53 to "Logitech",
        0x004F to "Logitech",
        0x0059 to "Nordic Semiconductor",
    )

    fun nameFor(id: Int): String? = names[id]

    fun label(id: Int): String = nameFor(id) ?: "Vendor 0x%04X".format(id)
}
