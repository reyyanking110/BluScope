package dev.bluscope.diagnostics.bms

import dev.bluscope.diagnostics.gatt.ByteReader

/**
 * Xiaoxiang / JBD BMS frame decoder.
 *
 * Frame shape (basic-info response, command 0x03):
 *
 *   0xDD  cmd  status  length  payload[length]  checksumHi checksumLo  0x77
 *
 * Checksum is the 16-bit sum of all bytes from the 0xDD header through the payload,
 * negated (i.e. `0x10000 - sum`) and written big-endian. Status 0x00 means success;
 * any other value is a device-side error and the payload is not decoded.
 *
 * Offsets in the payload are fixed by the vendor de-facto specification: cell count is a
 * single byte at payload[21], cells follow as uint16 millivolts, then a 6-byte
 * temperature block (two temperatures, 0.1 K offset 2731), then current as a signed
 * int16 at 0.01 A, then remaining capacity and nominal capacity as uint16 in 10 mAh units,
 * then cycle count as uint16.
 *
 * Deviation from common community notes: they frequently cite a 33-byte frame; the layout
 * above is decoded from offsets and requires `length >= 27` before the current/capacity
 * block is read. Anything shorter yields a partial reading with an explicit note rather
 * than shifted values.
 */
class XiaoxiangDecoder {

    sealed interface Outcome {
        data class Decoded(val reading: BmsReading) : Outcome
        data class Rejected(val reason: String, val rawFrame: String) : Outcome
    }

    fun decode(frame: ByteArray): Outcome {
        val raw = frame.toHex()
        val reader = ByteReader(frame)

        val header = reader.u8(0)
        if (header != HEADER) {
            return Outcome.Rejected("Expected header 0xDD, found 0x%02X".format(header ?: -1), raw)
        }
        val command = reader.u8(1)
        if (command != COMMAND_BASIC_INFO) {
            return Outcome.Rejected("Unsupported command 0x%02X (only 0x03 is decoded)".format(command ?: -1), raw)
        }
        val status = reader.u8(2)
        if (status != 0x00) {
            return Outcome.Rejected("BMS reported error status 0x%02X".format(status ?: -1), raw)
        }
        val length = reader.u8(3) ?: return Outcome.Rejected("Truncated: no length byte", raw)

        val payloadStart = 4
        val payloadEnd = payloadStart + length
        // Header(1) + cmd(1) + status(1) + length(1) + payload + checksum(2) + trailer(1)
        if (frame.size < payloadEnd + 3) {
            return Outcome.Rejected(
                "Truncated frame: length byte says $length payload bytes, " +
                    "but only ${frame.size - payloadEnd - 3} remain after the checksum and trailer.",
                raw,
            )
        }

        val trailer = reader.u8(payloadEnd + 2)
        if (trailer != TRAILER) {
            return Outcome.Rejected(
                "Expected trailer 0x77, found 0x%02X".format(trailer ?: -1),
                raw,
            )
        }

        // Checksum is transmitted big-endian, which is NOT what ByteReader.u16 does
        // (that is little-endian for GATT payloads). Read the two bytes in order.
        val expected = ((reader.u8(payloadEnd) ?: return Outcome.Rejected("Truncated checksum", raw)) shl 8) or
            (reader.u8(payloadEnd + 1) ?: return Outcome.Rejected("Truncated checksum", raw))
        val actual = checksum(frame, payloadStart, length)
        if (expected == null || expected != actual) {
            return Outcome.Rejected(
                "Checksum mismatch: frame says 0x%04X, computed 0x%04X".format(expected ?: -1, actual),
                raw,
            )
        }

        // --- Payload decode from here on is offset-based; verify before each block. ---
        if (length < MIN_LENGTH_FOR_CURRENT) {
            return Outcome.Rejected(
                "Payload carries $length bytes; at least $MIN_LENGTH_FOR_CURRENT are needed " +
                    "for current and capacity. Cell data alone is not decoded to avoid the " +
                    "risk of reading shifted offsets.",
                raw,
            )
        }

        val cellCount = reader.u8(payloadStart + OFFSET_CELL_COUNT) ?: 0
        if (cellCount !in 1..MAX_CELLS) {
            return Outcome.Rejected(
                "Cell count $cellCount is outside the plausible 1..$MAX_CELLS range",
                raw,
            )
        }

        val cells = (0 until cellCount).mapNotNull { index ->
            reader.u16(payloadStart + OFFSET_CELLS + index * 2)?.let { it / 1000.0 }
        }
        if (cells.size != cellCount) {
            return Outcome.Rejected(
                "Frame claims $cellCount cells but only ${cells.size} were present",
                raw,
            )
        }
        // A cell voltage outside 1..5 V is not a real lithium cell reading.
        if (cells.any { it !in MIN_CELL_VOLTS..MAX_CELL_VOLTS }) {
            return Outcome.Rejected(
                "Cell voltage outside the plausible ${MIN_CELL_VOLTS}..${MAX_CELL_VOLTS} V range: $cells",
                raw,
            )
        }

        // Temperatures follow the cells that were actually present in this frame, so the
        // offset must be derived from cellCount rather than from MAX_CELLS.
        val temperaturesStart = OFFSET_CELLS + cellCount * 2
        val temps = (0 until TEMPERATURE_SENSORS).mapNotNull { index ->
            reader.u16(payloadStart + temperaturesStart + index * 2)?.let { raw01K ->
                (raw01K * 0.1) - KELVIN_OFFSET
            }
        }.filter { it in -40.0..125.0 }

        val currentOffset = temperaturesStart + TEMPERATURE_SENSORS * 2
        val currentRaw = reader.s16(payloadStart + currentOffset)
        val remaining = reader.u16(payloadStart + currentOffset + 2)
        val nominal = reader.u16(payloadStart + currentOffset + 4)
        val cycles = reader.u16(payloadStart + currentOffset + 6)

        val voltage = cells.sum()
        val soc = if (nominal != null && nominal > 0 && remaining != null) {
            (remaining.toDouble() / nominal.toDouble()) * 100.0
        } else {
            null
        }

        return Outcome.Decoded(
            BmsReading(
                protocol = BmsProtocol.XIAOXIANG_JBD,
                packVoltageVolts = voltage,
                packCurrentAmps = currentRaw?.let { it * 0.01 },
                stateOfChargePercent = soc?.coerceIn(0.0, 100.0),
                designCapacityAh = nominal?.let { it * CAPACITY_SCALE },
                cycleCount = cycles,
                cellVoltagesVolts = cells,
                temperaturesCelsius = temps,
                rawFrame = raw,
                decodeNotes = listOf(
                    "Pack voltage is the sum of the reported cell voltages.",
                    "State of charge is computed from remaining/nominal capacity reported " +
                        "by the BMS, not estimated by BlueScope.",
                ),
            ),
        )
    }

    /**
     * 16-bit checksum over header..payload, negated, big-endian on the wire.
     */
    internal fun checksum(frame: ByteArray, payloadStart: Int, length: Int): Int {
        var sum = 0
        val end = payloadStart + length
        for (i in 0 until end.coerceAtMost(frame.size)) {
            sum += frame[i].toInt() and 0xFF
        }
        return (0x10000 - (sum and 0xFFFF)) and 0xFFFF
    }

    private fun ByteArray.toHex(): String = joinToString(" ") { "%02X".format(it) }

    companion object {
        const val HEADER = 0xDD
        const val TRAILER = 0x77
        const val COMMAND_BASIC_INFO = 0x03

        /** Header through cycle count inclusive. */
        const val MIN_LENGTH_FOR_CURRENT = 27

        const val MAX_CELLS = 32
        const val MIN_CELL_VOLTS = 1.0
        const val MAX_CELL_VOLTS = 5.0
        const val TEMPERATURE_SENSORS = 2
        const val KELVIN_OFFSET = 273.1

        /** Capacities are transmitted in 10 mAh units. */
        const val CAPACITY_SCALE = 0.01

        // Offsets relative to the start of the payload.
        private const val OFFSET_CELL_COUNT = 21
        private const val OFFSET_CELLS = 22
    }
}
