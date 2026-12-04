package dev.bluscope.diagnostics.gatt

import dev.bluscope.diagnostics.core.model.Provenance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BatteryParserTest {

    private val parser = BatteryParser()

    @Test
    fun `valid level is read verbatim`() {
        val value = parser.parseLevel(byteArrayOf(87))
        assertEquals(87.0, value.value!!, 1e-9)
        assertEquals("%", value.unit)
        assertEquals(Provenance.MEASURED, value.provenance)
        assertTrue(value.isAvailable)
    }

    @Test
    fun `boundaries are accepted`() {
        assertEquals(0.0, parser.parseLevel(byteArrayOf(0)).value!!, 1e-9)
        assertEquals(100.0, parser.parseLevel(byteArrayOf(100)).value!!, 1e-9)
    }

    @Test
    fun `out of range value is rejected not clamped`() {
        // 0x65 = 101. Clamping to 100 would hide a firmware bug on the device.
        val value = parser.parseLevel(byteArrayOf(101))
        assertNull(value.value)
        assertFalse(value.isAvailable)
        assertNotNull(value.note)
        assertTrue(value.note!!.contains("101"))
        assertTrue(value.note!!.contains("rejected"))
    }

    @Test
    fun `high bit is treated as unsigned`() {
        // 0xFF must be read as 255, not as -1, and therefore rejected as out of range.
        val value = parser.parseLevel(byteArrayOf(0xFF.toByte()))
        assertNull(value.value)
        assertTrue(value.note!!.contains("255"))
    }

    @Test
    fun `empty payload is unavailable rather than zero`() {
        val value = parser.parseLevel(ByteArray(0))
        assertNull(value.value)
        assertNotNull(value.note)
    }

    @Test
    fun `null payload is unavailable`() {
        val value = parser.parseLevel(null)
        assertNull(value.value)
        assertTrue(value.note!!.contains("could not be read"))
    }

    @Test
    fun `oversized payload uses byte zero and says so`() {
        val value = parser.parseLevel(byteArrayOf(55, 0x00, 0x00))
        assertEquals(55.0, value.value!!, 1e-9)
        assertNotNull(value.note)
        assertTrue(value.note!!.contains("single uint8"))
    }

    @Test
    fun `power state decodes charging flag`() {
        // bit0 present, bit2 charging
        val value = parser.parsePowerState(byteArrayOf(0b0000_0101))
        assertNotNull(value)
        assertEquals(1.0, value!!.value!!, 1e-9)
        assertTrue(value.note!!.contains("charging"))
    }

    @Test
    fun `power state decodes discharging`() {
        val value = parser.parsePowerState(byteArrayOf(0b0000_0011))
        assertEquals(0.0, value!!.value!!, 1e-9)
        assertTrue(value.note!!.contains("discharging"))
    }

    @Test
    fun `power state reports absence honestly`() {
        val value = parser.parsePowerState(byteArrayOf(0b0000_0000))
        assertNull(value!!.value)
        assertTrue(value.note!!.contains("no battery present"))
    }

    @Test
    fun `missing power state yields null`() {
        assertNull(parser.parsePowerState(null))
        assertNull(parser.parsePowerState(ByteArray(0)))
    }

    @Test
    fun `assembled battery omits fields the device did not expose`() {
        val info = parser.assemble(level = parser.parseLevel(byteArrayOf(64)))
        assertEquals(64.0, info.levelPercent.value!!, 1e-9)
        // The crucial assertion: no voltage/current/temperature is invented.
        assertNull(info.voltage)
        assertNull(info.current)
        assertNull(info.temperature)
        assertNull(info.designCapacityMah)
        assertNull(info.caseInfo)
    }

    @Test
    fun `runtime estimate requires both capacity and current`() {
        val info = parser.assemble(level = parser.parseLevel(byteArrayOf(50)))
        assertNull(info.runtimeEstimateHours(0.2))

        val withCapacity = info.copy(
            designCapacityMah = dev.bluscope.diagnostics.core.model.TelemetryValue(
                metric = dev.bluscope.diagnostics.core.model.Metric.BATTERY_CAPACITY_MAH,
                value = 1000.0,
                unit = "mAh",
                provenance = Provenance.MEASURED,
            ),
        )
        // 1000 mAh * 50% / 200 mA = 2.5 h
        val estimate = withCapacity.runtimeEstimateHours(0.2)
        assertNotNull(estimate)
        assertEquals(2.5, estimate!!.value!!, 1e-6)
        assertEquals(Provenance.ESTIMATED, estimate.provenance)
    }

    @Test
    fun `runtime estimate refuses zero or negative current`() {
        val info = parser.assemble(level = parser.parseLevel(byteArrayOf(50))).copy(
            designCapacityMah = dev.bluscope.diagnostics.core.model.TelemetryValue(
                metric = dev.bluscope.diagnostics.core.model.Metric.BATTERY_CAPACITY_MAH,
                value = 1000.0,
                unit = "mAh",
                provenance = Provenance.MEASURED,
            ),
        )
        assertNull(info.runtimeEstimateHours(0.0))
        assertNull(info.runtimeEstimateHours(-0.5))
        assertNull(info.runtimeEstimateHours(null))
    }
}
