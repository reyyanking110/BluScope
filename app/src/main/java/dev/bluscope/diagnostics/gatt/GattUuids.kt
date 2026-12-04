package dev.bluscope.diagnostics.gatt

/**
 * Bluetooth SIG assigned numbers, with honest coverage.
 *
 * Design rules:
 *  - Only UUIDs from published SIG assigned-number tables are listed. A vendor-specific
 *    UUID is never guessed: an unknown UUID is reported as unknown, with its raw form.
 *  - Both 16-bit short form and the 128-bit base-UUID expansion are supported, because
 *    Android hands back `UUID.toString()` in the long form.
 *
 * Sources: Bluetooth SIG Assigned Numbers (service UUIDs, characteristic UUIDs) and the
 * GATT Specification Supplement. Where a layout is not published there, it is deliberately
 * NOT decoded here.
 */
object GattUuids {

    /** The SIG base UUID used to expand 16- and 32-bit UUIDs to 128 bits. */
    private const val BASE_UUID_SUFFIX = "-0000-1000-8000-00805f9b34fb"

    private val services: Map<Int, String> = mapOf(
        0x1800 to "Generic Access",
        0x1801 to "Generic Attribute",
        0x1805 to "Current Time Service",
        0x1809 to "Health Thermometer",
        0x180A to "Device Information",
        0x180D to "Heart Rate",
        0x180F to "Battery Service",
        0x1810 to "Blood Pressure",
        0x1812 to "Human Interface Device",
        0x1815 to "Automation IO",
        0x1816 to "Cycling Speed and Cadence",
        0x1818 to "Cycling Power",
        0x181A to "Environmental Sensing",
        0x181C to "User Data",
        0x181D to "Weight Scale",
        0x181F to "Continuous Glucose Monitoring",
        0x1826 to "Fitness Machine",
        0x1827 to "Mesh Provisioning",
        0x1828 to "Mesh Proxy",
        0xFD6F to "Exposure Notification",
        0xFE59 to "Nordic Secure DFU",
        0xFE9F to "Google Fast Pair",
    )

    /** Service UUIDs that carry battery information, in the order they are preferred. */
    val BATTERY_SERVICES: Set<Int> = setOf(0x180F)

    val DEVICE_INFORMATION_SERVICE: Int = 0x180A
    val ENVIRONMENTAL_SENSING_SERVICE: Int = 0x181A

    private val characteristics: Map<Int, String> = mapOf(
        0x2A00 to "Device Name",
        0x2A01 to "Appearance",
        0x2A04 to "Peripheral Preferred Connection Parameters",
        0x2A05 to "Service Changed",
        0x2A19 to "Battery Level",
        0x2A1A to "Battery Power State",
        0x2A23 to "System ID",
        0x2A24 to "Model Number String",
        0x2A25 to "Serial Number String",
        0x2A26 to "Firmware Revision String",
        0x2A27 to "Hardware Revision String",
        0x2A28 to "Software Revision String",
        0x2A29 to "Manufacturer Name String",
        0x2A2A to "IEEE 11073-20601 Regulatory Certification Data List",
        0x2A50 to "PnP ID",
        0x2A63 to "Cycling Power Measurement",
        0x2A6D to "Pressure",
        0x2A6E to "Temperature",
        0x2A6F to "Humidity",
        0x2A37 to "Heart Rate Measurement",
        0x2A5B to "CSC Measurement",
    )

    /**
     * Extracts the 16-bit form of a SIG UUID, or null when the UUID is either
     * vendor-specific or a 32-bit SIG UUID.
     */
    fun shortForm(uuid: String): Int? {
        val normalised = uuid.trim().lowercase()
        if (normalised.length == 4) return normalised.toIntOrNull(16)
        if (normalised.length == 8) return normalised.toIntOrNull(16)?.takeIf { it <= 0xFFFF }
        if (normalised.length != 36 || !normalised.endsWith(BASE_UUID_SUFFIX)) return null
        // The 16-bit value lives in the first 8 hex digits, low 16 bits significant.
        val high = normalised.substring(0, 4)
        val low = normalised.substring(4, 8)
        if (high != "0000") return null
        return low.toIntOrNull(16)
    }

    fun serviceName(uuid: String): String? = shortForm(uuid)?.let { services[it] }

    fun characteristicName(uuid: String): String? = shortForm(uuid)?.let { characteristics[it] }

    fun isBatteryService(uuid: String): Boolean = shortForm(uuid)?.let { it in BATTERY_SERVICES } == true

    fun isDeviceInformationService(uuid: String): Boolean = shortForm(uuid) == DEVICE_INFORMATION_SERVICE

    /**
     * Human label for a UUID. Never invents a vendor name: an unassigned UUID is rendered
     * in its canonical form so it can at least be pasted into a bug report.
     */
    fun label(uuid: String, kind: Kind): String {
        val short = shortForm(uuid)
        return when (kind) {
            Kind.SERVICE -> serviceName(uuid)
            Kind.CHARACTERISTIC -> characteristicName(uuid)
        } ?: when {
            short != null -> "Unassigned SIG UUID 0x%04X".format(short)
            else -> "Vendor-specific UUID"
        }
    }

    enum class Kind { SERVICE, CHARACTERISTIC }
}

/** Well-known characteristic UUIDs referenced by the parsers. */
object CharacteristicIds {
    const val BATTERY_LEVEL = 0x2A19
    const val BATTERY_POWER_STATE = 0x2A1A
    const val MANUFACTURER_NAME = 0x2A29
    const val MODEL_NUMBER = 0x2A24
    const val SERIAL_NUMBER = 0x2A25
    const val HARDWARE_REVISION = 0x2A27
    const val FIRMWARE_REVISION = 0x2A26
    const val SOFTWARE_REVISION = 0x2A28
    const val SYSTEM_ID = 0x2A23
    const val PNP_ID = 0x2A50
    const val TEMPERATURE = 0x2A6E
    const val HUMIDITY = 0x2A6F
    const val PRESSURE = 0x2A6D
}
