package dev.bluscope.diagnostics.gatt

import dev.bluscope.diagnostics.core.model.BatteryInfo
import dev.bluscope.diagnostics.core.model.Metric
import dev.bluscope.diagnostics.core.model.Provenance
import dev.bluscope.diagnostics.core.model.TelemetryValue

/**
 * Parses the SIG Battery Service.
 *
 * What the spec actually defines (and therefore all this class can legitimately read):
 *  - Battery Level (0x2A19, GATT Service 0x180F): **uint8, 0..100, units percent**.
 *    This is the only mandatory characteristic. A value above 100 is a protocol error,
 *    not a bigger battery, so it is rejected rather than clamped silently.
 *  - Battery Power State (0x2A1A, optional): uint8 bitfield — present/charging/discharging
 *    flags plus charge/discharge level fields. Absent on most devices.
 *
 * What it deliberately does NOT do:
 *  - Invent voltage, current, temperature or capacity from the percentage. Those are not
 *    in 0x180F. They are only reported when a *vendor* characteristic carries them, and
 *    that decoding lives in the vendor adapters, one per known format.
 */
class BatteryParser {

    /**
     * @param payload raw bytes of 0x2A19. Exactly one byte is expected.
     */
    fun parseLevel(payload: ByteArray?): TelemetryValue {
        if (payload == null) {
            return unavailable("Characteristic could not be read")
        }
        if (payload.size < 1) {
            return unavailable("Empty payload")
        }
        val raw = payload[0].toInt() and 0xFF
        if (raw > 100) {
            return TelemetryValue(
                metric = Metric.BATTERY_PERCENT,
                value = null,
                unit = "%",
                provenance = Provenance.MEASURED,
                raw = "%02X".format(payload[0]),
                note = "Device reported $raw%, which exceeds the 0..100 range defined by " +
                    "GATT 0x2A19. Value rejected rather than clamped.",
            )
        }
        return TelemetryValue(
            metric = Metric.BATTERY_PERCENT,
            value = raw.toDouble(),
            unit = "%",
            provenance = Provenance.MEASURED,
            raw = "%02X".format(payload[0]),
            note = if (payload.size > 1) {
                "Payload was ${payload.size} bytes; 0x2A19 defines a single uint8, so only " +
                    "byte 0 was used."
            } else {
                null
            },
        )
    }

    /**
     * Battery Power State (0x2A1A) is a bitfield:
     *   bit0 present, bit1 discharging, bit2 charging, bit3 level (0=ok,1=warning,2=critical),
     *   bit4-5 charge level, bit6-7 discharge level (implemented/not).
     * Only the flags are decoded; the level nibbles describe charge *state*, not percentage.
     */
    fun parsePowerState(payload: ByteArray?): TelemetryValue? {
        if (payload == null || payload.size < 1) return null
        val bits = payload[0].toInt() and 0xFF
        val present = bits and 0x01 != 0
        val discharging = bits and 0x02 != 0
        val charging = bits and 0x04 != 0

        if (!present) {
            return TelemetryValue(
                metric = Metric.POWER_STATE,
                value = null,
                unit = "",
                provenance = Provenance.MEASURED,
                raw = "%02X".format(payload[0]),
                note = "Device reports no battery present.",
            )
        }

        val state = when {
            charging && discharging -> "charging and discharging"
            charging -> "charging"
            discharging -> "discharging"
            else -> "idle"
        }
        return TelemetryValue(
            metric = Metric.POWER_STATE,
            value = if (charging) 1.0 else 0.0,
            unit = "",
            provenance = Provenance.MEASURED,
            raw = "%02X".format(payload[0]),
            note = "Battery present; $state.",
        )
    }

    /**
     * Assembles a [BatteryInfo] from whatever was actually read.
     *
     * The vendor-supplied values are passed in nullable on purpose: a caller that has no
     * vendor adapter passes null and gets an honest BatteryInfo with only the level.
     */
    fun assemble(
        level: TelemetryValue,
        voltage: TelemetryValue? = null,
        current: TelemetryValue? = null,
        temperature: TelemetryValue? = null,
        capacityMah: TelemetryValue? = null,
        powerState: TelemetryValue? = null,
        caseInfo: dev.bluscope.diagnostics.core.model.CaseInfo? = null,
    ): BatteryInfo = BatteryInfo(
        levelPercent = level,
        voltage = voltage,
        current = current,
        temperature = temperature,
        designCapacityMah = capacityMah,
        charging = chargingFrom(powerState),
        powerState = powerState,
        caseInfo = caseInfo,
    )

    private fun chargingFrom(powerState: TelemetryValue?): TelemetryValue? {
        if (powerState == null || powerState.value == null) return null
        return TelemetryValue(
            metric = Metric.BATTERY_CHARGING,
            value = powerState.value,
            unit = "",
            provenance = Provenance.MEASURED,
            raw = powerState.raw,
            note = powerState.note,
        )
    }

    private fun unavailable(note: String) = TelemetryValue(
        metric = Metric.BATTERY_PERCENT,
        value = null,
        unit = "%",
        provenance = Provenance.MEASURED,
        note = note,
    )
}
