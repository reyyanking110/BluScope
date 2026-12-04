package dev.bluscope.diagnostics.bms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Frame-level tests for the BMS decoders.
 *
 * Frames are constructed byte-by-byte here (including a correct checksum) so the decoders
 * are exercised against structurally valid input, and then deliberate corruptions prove
 * they reject rather than half-decode. These are synthetic frames following the documented
 * layout — they are NOT captures from real hardware, which is called out in the test names.
 */
class BmsDecoderTest {

    private val xiaoxiang = XiaoxiangDecoder()
    private val daly = DalyDecoder()

    // --- Xiaoxiang --------------------------------------------------------------

    /**
     * Builds a Xiaoxiang basic-info frame with [cellCount] cells and the given values.
     * Offsets follow the decoder's documented layout.
     */
    private fun xiaoxiangFrame(
        cells: List<Int>,
        temperaturesRaw: List<Int> = listOf(2981, 2971),
        currentRaw: Int = -150, // -1.50 A
        remainingCapacity: Int = 5000,
        nominalCapacity: Int = 10000,
        cycles: Int = 42,
    ): ByteArray {
        // Payload must be at least MIN_LENGTH_FOR_CURRENT (27) bytes for the decode path.
        val builder = ArrayList<Byte>(64)
        val payload = ArrayList<Byte>(64)

        repeat(MinLengthPad) { payload += 0 }
        // Pad up to the cell-count offset (21) with zeros.
        while (payload.size < 21) payload += 0
        payload += cells.size.toByte()
        cells.forEach { mv ->
            payload += (mv and 0xFF).toByte()
            payload += ((mv shr 8) and 0xFF).toByte()
        }
        temperaturesRaw.forEach { t ->
            payload += (t and 0xFF).toByte()
            payload += ((t shr 8) and 0xFF).toByte()
        }
        payload += (currentRaw and 0xFF).toByte()
        payload += ((currentRaw shr 8) and 0xFF).toByte()
        payload += (remainingCapacity and 0xFF).toByte()
        payload += ((remainingCapacity shr 8) and 0xFF).toByte()
        payload += (nominalCapacity and 0xFF).toByte()
        payload += ((nominalCapacity shr 8) and 0xFF).toByte()
        payload += (cycles and 0xFF).toByte()
        payload += ((cycles shr 8) and 0xFF).toByte()

        builder += XiaoxiangDecoder.HEADER.toByte()
        builder += XiaoxiangDecoder.COMMAND_BASIC_INFO.toByte()
        builder += 0x00
        builder += payload.size.toByte()
        builder.addAll(payload)

        val checksum = xiaoxiang.checksum(builder.toByteArray(), 4, payload.size)
        builder += ((checksum shr 8) and 0xFF).toByte()
        builder += (checksum and 0xFF).toByte()
        builder += XiaoxiangDecoder.TRAILER.toByte()
        return builder.toByteArray()
    }

    @Test
    fun `synthetic xiaoxiang frame decodes cells and current`() {
        val frame = xiaoxiangFrame(cells = listOf(3300, 3310, 3290, 3305))
        val outcome = xiaoxiang.decode(frame)
        assertTrue("expected decode, got $outcome", outcome is XiaoxiangDecoder.Outcome.Decoded)
        val reading = (outcome as XiaoxiangDecoder.Outcome.Decoded).reading

        assertEquals(4, reading.cellCount)
        assertEquals(listOf(3.30, 3.31, 3.29, 3.305), reading.cellVoltagesVolts)
        assertEquals(3.30 + 3.31 + 3.29 + 3.305, reading.packVoltageVolts!!, 1e-9)
        assertEquals(-1.50, reading.packCurrentAmps!!, 1e-9)
        assertEquals(50.0, reading.stateOfChargePercent!!, 1e-9)
        assertEquals(42, reading.cycleCount)
        // Temperatures: raw 2981 * 0.1 K = 298.1 K; 298.1 - 273.1 = 25.0 °C
        assertEquals(25.0, reading.temperaturesCelsius.first(), 1e-6)
    }

    @Test
    fun `cell spread is computed only for multi cell packs`() {
        val reading = (xiaoxiang.decode(
            xiaoxiangFrame(cells = listOf(3300, 3320, 3295)),
        ) as XiaoxiangDecoder.Outcome.Decoded).reading
        assertEquals(0.025, reading.cellSpreadVolts!!, 1e-9)

        val single = (xiaoxiang.decode(
            xiaoxiangFrame(cells = listOf(3300)),
        ) as XiaoxiangDecoder.Outcome.Decoded).reading
        assertNull(single.cellSpreadVolts)
    }

    @Test
    fun `bad checksum is rejected`() {
        val frame = xiaoxiangFrame(cells = listOf(3300, 3300))
        frame[10] = (frame[10].toInt() xor 0xFF).toByte()
        val outcome = xiaoxiang.decode(frame)
        assertTrue(outcome is XiaoxiangDecoder.Outcome.Rejected)
        assertTrue((outcome as XiaoxiangDecoder.Outcome.Rejected).reason.contains("Checksum"))
    }

    @Test
    fun `wrong header is rejected`() {
        val frame = xiaoxiangFrame(cells = listOf(3300))
        frame[0] = 0x00
        val outcome = xiaoxiang.decode(frame)
        assertTrue(outcome is XiaoxiangDecoder.Outcome.Rejected)
        assertTrue((outcome as XiaoxiangDecoder.Outcome.Rejected).reason.contains("0xDD"))
    }

    @Test
    fun `wrong trailer is rejected`() {
        val frame = xiaoxiangFrame(cells = listOf(3300))
        frame[frame.size - 1] = 0x00
        val outcome = xiaoxiang.decode(frame)
        assertTrue(outcome is XiaoxiangDecoder.Outcome.Rejected)
        assertTrue((outcome as XiaoxiangDecoder.Outcome.Rejected).reason.contains("trailer"))
    }

    @Test
    fun `device error status is rejected`() {
        val frame = xiaoxiangFrame(cells = listOf(3300))
        frame[2] = 0x80.toByte() // error status bit
        // Recompute checksum so the status byte is what fails, not the CRC.
        val payloadLength = frame[3].toInt()
        val checksum = xiaoxiang.checksum(frame, 4, payloadLength)
        val checksumOffset = 4 + payloadLength
        frame[checksumOffset] = ((checksum shr 8) and 0xFF).toByte()
        frame[checksumOffset + 1] = (checksum and 0xFF).toByte()

        val outcome = xiaoxiang.decode(frame)
        assertTrue(outcome is XiaoxiangDecoder.Outcome.Rejected)
        assertTrue((outcome as XiaoxiangDecoder.Outcome.Rejected).reason.contains("error status"))
    }

    @Test
    fun `implausible cell voltage is rejected`() {
        // 12.0 V per cell: not a real lithium cell.
        val frame = xiaoxiangFrame(cells = listOf(12000, 3300))
        val outcome = xiaoxiang.decode(frame)
        assertTrue(outcome is XiaoxiangDecoder.Outcome.Rejected)
        assertTrue((outcome as XiaoxiangDecoder.Outcome.Rejected).reason.contains("plausible"))
    }

    @Test
    fun `truncated frame is rejected not partially decoded`() {
        val frame = xiaoxiangFrame(cells = listOf(3300, 3300)).copyOfRange(0, 12)
        val outcome = xiaoxiang.decode(frame)
        assertTrue(outcome is XiaoxiangDecoder.Outcome.Rejected)
    }

    @Test
    fun `short payload is rejected rather than reading shifted offsets`() {
        val builder = ArrayList<Byte>()
        builder += XiaoxiangDecoder.HEADER.toByte()
        builder += XiaoxiangDecoder.COMMAND_BASIC_INFO.toByte()
        builder += 0x00
        builder += 10 // payload length 10 < MIN_LENGTH_FOR_CURRENT
        repeat(10) { builder += 0 }
        val checksum = xiaoxiang.checksum(builder.toByteArray(), 4, 10)
        builder += ((checksum shr 8) and 0xFF).toByte()
        builder += (checksum and 0xFF).toByte()
        builder += XiaoxiangDecoder.TRAILER.toByte()

        val outcome = xiaoxiang.decode(builder.toByteArray())
        assertTrue(outcome is XiaoxiangDecoder.Outcome.Rejected)
        assertTrue(
            (outcome as XiaoxiangDecoder.Outcome.Rejected).reason.contains("shifted offsets"),
        )
    }

    // --- Daly -------------------------------------------------------------------

    private fun dalyFrame(
        packVoltageRaw: Int = 480, // 48.0 V
        currentRaw: Int = 30000 + 125, // +12.5 A
        socRaw: Int = 875, // 87.5 %
        remainingRaw: Int = 1200, // 120.0 Ah
        nominalRaw: Int = 1500, // 150.0 Ah
        cycles: Int = 310,
        maxCellMv: Int = 3320,
        minCellMv: Int = 3310,
        maxTempRaw: Int = 300, // 30.0 - 40 = -10? see note below
        minTempRaw: Int = 270,
    ): ByteArray {
        val payload = ArrayList<Byte>()
        fun u16(value: Int) {
            payload += (value and 0xFF).toByte()
            payload += ((value shr 8) and 0xFF).toByte()
        }
        u16(maxCellMv)
        u16(minCellMv)
        u16(maxTempRaw)
        u16(minTempRaw)
        u16(packVoltageRaw)
        u16(currentRaw)
        u16(socRaw)
        u16(remainingRaw)
        u16(nominalRaw)
        u16(cycles)
        // Cell table padding to reach MIN_LENGTH.
        while (payload.size < DalyDecoder.MIN_LENGTH) payload += 0

        val builder = ArrayList<Byte>()
        builder += DalyDecoder.START_BYTE.toByte()
        builder += DalyDecoder.COMMAND_DATA_INFO.toByte()
        builder += 0x00
        builder += payload.size.toByte()
        builder.addAll(payload)
        val checksum = daly.checksum(builder.toByteArray(), builder.size)
        builder += ((checksum shr 8) and 0xFF).toByte()
        builder += (checksum and 0xFF).toByte()
        return builder.toByteArray()
    }

    @Test
    fun `synthetic daly frame decodes pack values`() {
        val outcome = daly.decode(dalyFrame())
        assertTrue("expected decode, got $outcome", outcome is DalyDecoder.Outcome.Decoded)
        val reading = (outcome as DalyDecoder.Outcome.Decoded).reading

        assertEquals(48.0, reading.packVoltageVolts!!, 1e-9)
        assertEquals(12.5, reading.packCurrentAmps!!, 1e-9)
        assertEquals(87.5, reading.stateOfChargePercent!!, 1e-9)
        assertEquals(150.0, reading.designCapacityAh!!, 1e-9)
        assertEquals(310, reading.cycleCount)
    }

    @Test
    fun `daly does not invent a cell table from max and min`() {
        val reading = (daly.decode(dalyFrame()) as DalyDecoder.Outcome.Decoded).reading
        // The frame carries only max/min; presenting two synthetic cells would misreport
        // a 16-cell pack as a 2-cell pack.
        assertTrue(reading.cellVoltagesVolts.isEmpty())
        assertEquals(0, reading.cellCount)
        assertTrue(reading.decodeNotes.any { it.contains("maximum and minimum") })
    }

    @Test
    fun `daly negative current decodes through the offset`() {
        val reading = (daly.decode(
            dalyFrame(currentRaw = 30000 - 250),
        ) as DalyDecoder.Outcome.Decoded).reading
        assertEquals(-25.0, reading.packCurrentAmps!!, 1e-9)
    }

    @Test
    fun `daly bad checksum is rejected`() {
        val frame = dalyFrame()
        frame[6] = (frame[6].toInt() xor 0x01).toByte()
        val outcome = daly.decode(frame)
        assertTrue(outcome is DalyDecoder.Outcome.Rejected)
        assertTrue((outcome as DalyDecoder.Outcome.Rejected).reason.contains("Checksum"))
    }

    @Test
    fun `daly wrong start byte is rejected`() {
        val frame = dalyFrame()
        frame[0] = 0x02
        assertTrue(daly.decode(frame) is DalyDecoder.Outcome.Rejected)
    }

    @Test
    fun `daly implausible pack voltage is rejected`() {
        val frame = dalyFrame(packVoltageRaw = 5000) // 500.0 V
        val outcome = daly.decode(frame)
        assertTrue(outcome is DalyDecoder.Outcome.Rejected)
        assertTrue((outcome as DalyDecoder.Outcome.Rejected).reason.contains("plausible"))
    }

    @Test
    fun `daly short payload is rejected`() {
        val builder = ArrayList<Byte>()
        builder += DalyDecoder.START_BYTE.toByte()
        builder += DalyDecoder.COMMAND_DATA_INFO.toByte()
        builder += 0x00
        builder += 10
        repeat(10) { builder += 0 }
        val checksum = daly.checksum(builder.toByteArray(), builder.size)
        builder += ((checksum shr 8) and 0xFF).toByte()
        builder += (checksum and 0xFF).toByte()

        val outcome = daly.decode(builder.toByteArray())
        assertTrue(outcome is DalyDecoder.Outcome.Rejected)
    }

    // --- Detection --------------------------------------------------------------

    @Test
    fun `detector recognises a decodable frame over name heuristics`() {
        val detector = BmsDetector()
        val detection = detector.detect(
            name = "Daly BMS",
            capturedFrame = xiaoxiangFrame(cells = listOf(3300, 3300)),
        )
        // The frame is authoritative: it decodes as Xiaoxiang despite the name saying Daly.
        assertEquals(BmsProtocol.XIAOXIANG_JBD, detection.protocol)
        assertNotNull(detection.reading)
    }

    @Test
    fun `detector falls back to name evidence`() {
        val detector = BmsDetector()
        assertEquals(BmsProtocol.DALY, detector.detect("Daly-16S").protocol)
        assertEquals(BmsProtocol.XIAOXIANG_JBD, detector.detect("JBD-SP04S034").protocol)
        assertEquals(BmsProtocol.RENOGY, detector.detect("Renogy BT-1").protocol)
        assertEquals(BmsProtocol.VICTRON, detector.detect("Victron SmartShunt").protocol)
    }

    @Test
    fun `detector refuses to guess for an unknown device`() {
        val detector = BmsDetector()
        val detection = detector.detect("ESP32-Weather", setOf(0x180F))
        assertEquals(BmsProtocol.UNKNOWN, detection.protocol)
        assertNull(detection.reading)
        assertTrue(detection.evidence.any { it.contains("no protocol is asserted") })
    }

    @Test
    fun `detector does not assert a protocol from a corrupted frame`() {
        val detector = BmsDetector()
        val corrupted = xiaoxiangFrame(cells = listOf(3300)).also {
            it[8] = (it[8].toInt() xor 0xFF).toByte()
        }
        val detection = detector.detect("Unknown battery", capturedFrame = corrupted)
        assertEquals(BmsProtocol.UNKNOWN, detection.protocol)
        assertTrue(detection.evidence.any { it.contains("rejected") })
    }

    private companion object {
        /** Extra leading bytes before the cell-count offset, all zero. */
        const val MinLengthPad = 0
    }
}
