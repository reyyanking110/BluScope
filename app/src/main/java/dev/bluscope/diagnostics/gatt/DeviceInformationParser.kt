package dev.bluscope.diagnostics.gatt

import dev.bluscope.diagnostics.core.model.DeviceInformation
import dev.bluscope.diagnostics.core.model.Metric
import dev.bluscope.diagnostics.core.model.Provenance
import dev.bluscope.diagnostics.core.model.TelemetryValue

/**
 * Parses the Device Information Service (0x180A).
 *
 * All of these characteristics are UTF-8 strings per the GATT Specification Supplement,
 * except the two binary ones:
 *  - System ID (0x2A23): 8 bytes — 40-bit manufacturer identifier + 24-bit OUI, both
 *    little-endian. Rendered as colon-separated hex the way the spec's examples read.
 *  - PnP ID (0x2A50): 3 bytes — vendor ID source (1 = Bluetooth SIG, 2 = USB), then
 *    16-bit vendor ID, 16-bit product ID, 16-bit product version, all little-endian.
 *
 * Devices omit whatever they like from 0x180A; a missing characteristic is reported as
 * missing, never as an empty string pretending to be data.
 */
class DeviceInformationParser {

    data class Result(
        val information: DeviceInformation,
        val telemetry: List<TelemetryValue>,
    )

    /**
     * @param payloads characteristic short-form UUID → raw value, for characteristics that
     *        were actually read successfully. Absent keys mean "not present or unreadable".
     */
    fun parse(payloads: Map<Int, ByteArray>): Result {
        val strings = mutableMapOf<Int, String>()
        payloads.forEach { (id, bytes) ->
            if (id == CharacteristicIds.SYSTEM_ID || id == CharacteristicIds.PNP_ID) return@forEach
            ByteReader(bytes).utf8()?.let { strings[id] = it }
        }

        val systemId = payloads[CharacteristicIds.SYSTEM_ID]?.let(::decodeSystemId)
        val pnpId = payloads[CharacteristicIds.PNP_ID]?.let(::decodePnpId)

        val information = DeviceInformation(
            manufacturer = strings[CharacteristicIds.MANUFACTURER_NAME],
            model = strings[CharacteristicIds.MODEL_NUMBER],
            serial = strings[CharacteristicIds.SERIAL_NUMBER],
            hardware = strings[CharacteristicIds.HARDWARE_REVISION],
            firmware = strings[CharacteristicIds.FIRMWARE_REVISION],
            software = strings[CharacteristicIds.SOFTWARE_REVISION],
            systemId = systemId,
            pnpId = pnpId,
            presentCharacteristics = payloads.keys,
        )

        val telemetry = buildList {
            information.manufacturer?.let {
                add(text(Metric.MANUFACTURER, it, CharacteristicIds.MANUFACTURER_NAME))
            }
            information.model?.let {
                add(text(Metric.MODEL, it, CharacteristicIds.MODEL_NUMBER))
            }
            information.serial?.let {
                add(text(Metric.SERIAL, it, CharacteristicIds.SERIAL_NUMBER))
            }
            information.firmware?.let {
                add(text(Metric.FIRMWARE, it, CharacteristicIds.FIRMWARE_REVISION))
            }
            information.hardware?.let {
                add(text(Metric.HARDWARE, it, CharacteristicIds.HARDWARE_REVISION))
            }
            information.software?.let {
                add(text(Metric.SOFTWARE, it, CharacteristicIds.SOFTWARE_REVISION))
            }
            information.systemId?.let {
                add(
                    TelemetryValue(
                        metric = Metric.SYSTEM_ID,
                        value = null,
                        unit = "",
                        provenance = Provenance.MEASURED,
                        raw = it,
                    ),
                )
            }
            information.pnpId?.let {
                add(
                    TelemetryValue(
                        metric = Metric.PNP_ID,
                        value = null,
                        unit = "",
                        provenance = Provenance.MEASURED,
                        raw = it,
                    ),
                )
            }
        }

        return Result(information, telemetry)
    }

    /**
     * 0x2A23 System ID: 8 bytes little-endian.
     * Bytes 0..4 are the 40-bit unique identifier, bytes 5..7 the 24-bit OUI.
     */
    fun decodeSystemId(bytes: ByteArray): String? {
        if (bytes.size < 8) return null
        val identifier = (0 until 5).joinToString("") {
            "%02X".format(bytes[4 - it])
        }
        val oui = (0 until 3).joinToString(":") {
            "%02X".format(bytes[7 - it])
        }
        return "$identifier / OUI $oui"
    }

    /**
     * 0x2A50 PnP ID: source(1) + vendorId(2) + productId(2) + productVersion(2), LE.
     */
    fun decodePnpId(bytes: ByteArray): String? {
        if (bytes.size < 7) return null
        val reader = ByteReader(bytes)
        val source = when (reader.u8(0)) {
            1 -> "Bluetooth SIG"
            2 -> "USB"
            else -> "unknown source ${reader.u8(0)}"
        }
        val vendor = reader.u16(1) ?: return null
        val product = reader.u16(3) ?: return null
        val version = reader.u16(5) ?: return null
        return "$source vendor 0x%04X, product 0x%04X, version 0x%04X".format(vendor, product, version)
    }

    /**
     * String-valued characteristic. `value` stays null because these are textual; `raw`
     * carries the payload so the UI renders text and the report can quote it verbatim.
     */
    private fun text(
        metric: Metric,
        value: String,
        characteristic: Int,
    ) = TelemetryValue(
        metric = metric,
        value = null,
        unit = "",
        provenance = Provenance.MEASURED,
        raw = value,
        note = "Read from GATT characteristic 0x%04X.".format(characteristic),
    )
}
