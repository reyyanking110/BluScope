package dev.bluscope.diagnostics.bms

import dev.bluscope.diagnostics.gatt.ByteReader

/**
 * Daly Smart BMS frame decoder.
 *
 * Request frames start with the host address 0xA5; responses start with 0x01. The
 * data-info response (command 0x90) carries the live pack data:
 *
 *   0x01 0x90 status length payload[length] checksum(2)
 *
 * The checksum is the plain 16-bit sum of all bytes from index 0 through the payload,
 * written big-endian — note this differs from Xiaoxiang, which negates the sum.
 *
 * Payload layout (offsets fixed by the de-facto specification used by every open-source
 * Daly driver): max cell voltage (uint16 mV), min cell voltage (uint16 mV), max/min
 * temperature (uint16, offset 40, 0.1 °C), pack voltage (uint16, 0.1 V), pack current
 * (uint16, 0.1 A, signed via a 30000 offset), SOC (uint16, 0.1 %), remaining capacity
 * (uint16, 0.1 Ah), nominal capacity (uint16, 0.1 Ah), cycle count (uint16), then a
 * 32-entry cell table (uint16 mV, zero-padded).
 *
 * Because Daly reports only max/min cell voltages — not the full table in this frame —
 * [BmsReading.cellVoltagesVolts] is left EMPTY unless real per-cell data is present.
 * Reporting two synthetic "cells" would misrepresent the pack.
 */
class DalyDecoder {

    sealed interface Outcome {
        data class Decoded(val reading: BmsReading) : Outcome
        data class Rejected(val reason: String, val rawFrame: String) : Outcome
    }

    fun decode(frame: ByteArray): Outcome {
        val raw = frame.joinToString(" ") { "%02X".format(it) }
        val reader = ByteReader(frame)

        val start = reader.u8(0)
        if (start != START_BYTE) {
            return Outcome.Rejected("Expected response start 0x01, found 0x%02X".format(start ?: -1), raw)
        }
        val command = reader.u8(1)
        if (command != COMMAND_DATA_INFO) {
            return Outcome.Rejected(
                "Unsupported Daly command 0x%02X (only 0x90 is decoded)".format(command ?: -1),
                raw,
            )
        }
        val length = reader.u8(3) ?: return Outcome.Rejected("Truncated: no length byte", raw)

        val payloadStart = 4
        val payloadEnd = payloadStart + length
        if (frame.size < payloadEnd + 2) {
            return Outcome.Rejected(
                "Truncated frame: length byte says $length payload bytes, " +
                    "only ${frame.size - payloadEnd} remain for the checksum.",
                raw,
            )
        }

        // Big-endian on the wire, unlike the little-endian fields inside the payload.
        val expected = ((reader.u8(payloadEnd) ?: return Outcome.Rejected("Truncated checksum", raw)) shl 8) or
            (reader.u8(payloadEnd + 1) ?: return Outcome.Rejected("Truncated checksum", raw))
        val actual = checksum(frame, payloadEnd)
        if (expected == null || expected != actual) {
            return Outcome.Rejected(
                "Checksum mismatch: frame says 0x%04X, computed 0x%04X".format(expected ?: -1, actual),
                raw,
            )
        }

        if (length < MIN_LENGTH) {
            return Outcome.Rejected(
                "Payload carries $length bytes; $MIN_LENGTH are required before the " +
                    "pack fields can be read at fixed offsets.",
                raw,
            )
        }

        val packVolts = reader.u16(payloadStart + OFFSET_PACK_VOLTAGE)?.let { it * 0.1 }
        val currentRaw = reader.u16(payloadStart + OFFSET_CURRENT)
        val socRaw = reader.u16(payloadStart + OFFSET_SOC)?.let { it * 0.1 }
        val remaining = reader.u16(payloadStart + OFFSET_REMAINING)?.let { it * 0.1 }
        val nominal = reader.u16(payloadStart + OFFSET_NOMINAL)?.let { it * 0.1 }
        val cycles = reader.u16(payloadStart + OFFSET_CYCLES)

        if (packVolts == null || packVolts !in MIN_PACK_VOLTS..MAX_PACK_VOLTS) {
            return Outcome.Rejected(
                "Pack voltage ${packVolts ?: "absent"} V is outside the plausible " +
                    "${MIN_PACK_VOLTS}..${MAX_PACK_VOLTS} V range",
                raw,
            )
        }

        // Daly encodes current with a 30000 offset and 0.1 A resolution.
        val amps = currentRaw?.let { (it - CURRENT_OFFSET) * 0.1 }

        val maxCell = reader.u16(payloadStart + OFFSET_MAX_CELL)?.let { it / 1000.0 }
        val minCell = reader.u16(payloadStart + OFFSET_MIN_CELL)?.let { it / 1000.0 }
        val maxTemp = reader.u16(payloadStart + OFFSET_MAX_TEMP)?.let { it * 0.1 - TEMP_OFFSET }
        val minTemp = reader.u16(payloadStart + OFFSET_MIN_TEMP)?.let { it * 0.1 - TEMP_OFFSET }

        return Outcome.Decoded(
            BmsReading(
                protocol = BmsProtocol.DALY,
                packVoltageVolts = packVolts,
                packCurrentAmps = amps,
                stateOfChargePercent = socRaw?.takeIf { it in 0.0..100.0 },
                designCapacityAh = nominal,
                cycleCount = cycles,
                // Deliberately empty: this frame carries only max/min, not a cell table.
                cellVoltagesVolts = emptyList(),
                temperaturesCelsius = listOfNotNull(maxTemp, minTemp)
                    .filter { it in -40.0..125.0 },
                rawFrame = raw,
                decodeNotes = buildList {
                    add(
                        "This Daly frame reports only the maximum and minimum cell " +
                            "voltage ($maxCell V / $minCell V), not a per-cell table.",
                    )
                    add(
                        "BlueScope leaves the cell list empty rather than presenting two " +
                            "synthetic cells for a multi-cell pack.",
                    )
                    remaining?.let { add("Remaining capacity reported by the BMS: $it Ah.") }
                },
            ),
        )
    }

    /** Plain 16-bit sum over bytes 0 until [endExclusive]. */
    internal fun checksum(frame: ByteArray, endExclusive: Int): Int {
        var sum = 0
        for (i in 0 until endExclusive.coerceAtMost(frame.size)) {
            sum += frame[i].toInt() and 0xFF
        }
        return sum and 0xFFFF
    }

    companion object {
        const val START_BYTE = 0x01
        const val HOST_ADDRESS = 0xA5
        const val COMMAND_DATA_INFO = 0x90

        /** Through the cycle count field. */
        const val MIN_LENGTH = 97

        const val CURRENT_OFFSET = 30000
        const val TEMP_OFFSET = 40.0
        const val MIN_PACK_VOLTS = 1.0
        const val MAX_PACK_VOLTS = 120.0

        private const val OFFSET_MAX_CELL = 0
        private const val OFFSET_MIN_CELL = 2
        private const val OFFSET_MAX_TEMP = 4
        private const val OFFSET_MIN_TEMP = 6
        private const val OFFSET_PACK_VOLTAGE = 8
        private const val OFFSET_CURRENT = 10
        private const val OFFSET_SOC = 12
        private const val OFFSET_REMAINING = 14
        private const val OFFSET_NOMINAL = 16
        private const val OFFSET_CYCLES = 18
    }
}
