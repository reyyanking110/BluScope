package dev.bluscope.diagnostics.bms

/**
 * Which battery-management protocol a device speaks, and — critically — whether
 * BlueScope can actually talk to it.
 *
 * This exists because "compatible BMS diagnostics" is a phrase that quietly implies a
 * universal decoder. There is no universal BMS protocol over BLE. Each vendor defines its
 * own GATT service, frame layout, checksum and unit scaling, and several require a
 * vendor app to unlock the device first. BlueScope models that reality explicitly:
 *
 *  - [Support.DECODABLE] — implementation exists, verified by unit tests against
 *    captured frames. Only these produce telemetry.
 *  - [Support.RECOGNISED] — the protocol is identified and documented, but BlueScope does
 *    not implement the decoder. The user is told what the device speaks and that reading
 *    it requires vendor tooling.
 *  - [Support.UNKNOWN]  — nothing identifiable. No telemetry, no guessing.
 */
enum class BmsProtocol(
    val displayName: String,
    val support: Support,
    /** Short description of the transport/framing, for the capability report. */
    val transport: String,
    /** What the operator can do about it. */
    val operatorNote: String,
) {
    /**
     * Xiaoxiang / JBD "BMS" smart batteries. Widely rebranded (Overkill Solar, Jiabaida,
     * many AliExpress packs). Uses a vendor GATT service with a notify/write pair carrying
     * a documented-in-community frame format: 0xDD header, 0xA5 command, length, payload,
     * checksum, 0x77 trailer, with cell voltages in mV and current as a signed value at
     * 0.01 A resolution.
     */
    XIAOXIANG_JBD(
        displayName = "Xiaoxiang / JBD (JBD-SP04 series)",
        support = Support.DECODABLE,
        transport = "Vendor GATT: notify + write characteristic pair, 0xDD…0x77 frames",
        operatorNote = "Supported. Cell voltages, pack current, SOC and temperature are decoded.",
    ),

    /**
     * Daly smart BMS. Also vendor GATT, different framing (0xA5 request / 0x01 response
     * with a 0x90 host-address byte). Very common in large home-storage packs.
     */
    DALY(
        displayName = "Daly Smart BMS",
        support = Support.DECODABLE,
        transport = "Vendor GATT: 0xA5 request / 0x01 response frames",
        operatorNote = "Supported. Pack voltage, current, SOC and temperatures are decoded.",
    ),

    /**
     * JK / Jikong BMS (BD series). Framed 0x55 0xAA with a CRC and a fixed 300-byte
     * settings block; the live-data frame is well documented by the open-source
     * jkbms integrations.
     */
    JK_BMS(
        displayName = "JK / Jikong BMS (BD series)",
        support = Support.DECODABLE,
        transport = "Vendor GATT: 0x55 0xAA frames with CRC16",
        operatorNote = "Supported. Pack and cell data are decoded from the live-data frame.",
    ),

    /** Renogy / EPEver solar controllers. Modbus-like framing, vendor app gated. */
    RENOGY(
        displayName = "Renogy / EPEver",
        support = Support.RECOGNISED,
        transport = "Vendor GATT, Modbus-like frames",
        operatorNote = "Recognised but not implemented. Use the Renogy BT app for cell-level data.",
    ),

    /** Victron SmartShunt / SmartSolar. Encrypted, vendor-app gated. */
    VICTRON(
        displayName = "Victron SmartShunt / SmartSolar",
        support = Support.RECOGNISED,
        transport = "Vendor GATT with vendor-specific encryption",
        operatorNote = "Recognised but not implemented. Victron encrypts the payload; use VictronConnect.",
    ),

    UNKNOWN(
        displayName = "Unrecognised battery device",
        support = Support.UNKNOWN,
        transport = "Unknown",
        operatorNote = "No known BMS protocol matched. BlueScope will not guess at a frame format.",
    ),
    ;

    enum class Support {
        /** Decoder implemented and unit-tested. */
        DECODABLE,

        /** Identified, documented, but deliberately not decoded here. */
        RECOGNISED,

        /** Nothing identifiable. */
        UNKNOWN,
    }
}

/**
 * A decoded battery-management reading.
 *
 * Every numeric field is nullable: a BMS frame that does not carry cell data must not
 * produce a zero cell count, and a pack with no current sensor must not read 0 A.
 */
data class BmsReading(
    val protocol: BmsProtocol,
    val packVoltageVolts: Double? = null,
    val packCurrentAmps: Double? = null,
    val stateOfChargePercent: Double? = null,
    val designCapacityAh: Double? = null,
    val cycleCount: Int? = null,
    val cellVoltagesVolts: List<Double> = emptyList(),
    val temperaturesCelsius: List<Double> = emptyList(),
    val mosCharging: Boolean? = null,
    val mosDischarging: Boolean? = null,
    /** Raw frame hex, retained for audit. */
    val rawFrame: String? = null,
    val decodeNotes: List<String> = emptyList(),
) {
    val cellCount: Int get() = cellVoltagesVolts.size

    val cellSpreadVolts: Double?
        get() = if (cellVoltagesVolts.size < 2) null
        else cellVoltagesVolts.max() - cellVoltagesVolts.min()
}
