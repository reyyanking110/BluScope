package dev.bluscope.diagnostics.vendor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * These tests encode the project's anti-fabrication contract. The most important
 * assertions here are the NEGATIVE ones: adapters for unpublished formats must not
 * produce a number, and must say why.
 */
class VendorAdapterTest {

    private val apple = AppleAdapter()
    private val xiaomi = XiaomiAdapter()
    private val ruuvi = RuuviAdapter()

    // --- Apple ------------------------------------------------------------------

    @Test
    fun `apple matches on company id`() {
        assertTrue(apple.matches(VendorInput(address = "AA:BB", manufacturerId = 0x004C)))
        assertFalse(apple.matches(VendorInput(address = "AA:BB", manufacturerId = 0x0075)))
    }

    @Test
    fun `apple never reports a case battery level`() {
        // A proximity-pairing payload that a naive implementation would decode as 74%.
        val input = VendorInput(
            address = "AA:BB:CC:DD:EE:FF",
            name = "AirPods Pro",
            manufacturerId = 0x004C,
            manufacturerPayload = byteArrayOf(0x07, 0x19, 0x01, 0x4A, 0x74, 0x02, 0x00),
        )
        val result = apple.decodeCase(input)
        assertNull("Apple decoding is deliberately unimplemented", result)

        val extra = apple.decodeExtra(input)
        assertNotNull(extra)
        assertNull("no case level may be produced", extra!!.caseLevel)
        assertFalse(extra.hasCaseData)
        assertEquals(Confidence.IDENTIFIED_ONLY, extra.confidence)
        assertTrue(extra.notes.any { it.contains("undocumented") })
    }

    @Test
    fun `apple surfaces the raw payload without interpreting it`() {
        val payload = byteArrayOf(0x07, 0x19, 0x01)
        val result = apple.decodeExtra(
            VendorInput(address = "AA:BB", manufacturerId = 0x004C, manufacturerPayload = payload),
        )!!
        val value = result.extra.first()
        assertNull(value.value)
        assertEquals("07 19 01", value.raw)
        assertTrue(value.note!!.contains("0x07"))
    }

    @Test
    fun `apple handles a missing payload`() {
        val result = apple.decodeExtra(VendorInput(address = "AA:BB", manufacturerId = 0x004C))!!
        assertEquals(Confidence.IDENTIFIED_ONLY, result.confidence)
        assertTrue(result.extra.isEmpty())
    }

    // --- Xiaomi -----------------------------------------------------------------

    @Test
    fun `xiaomi matches all its company ids`() {
        listOf(0x038F, 0x0822, 0x0157).forEach { id ->
            assertTrue("should match 0x%04X".format(id), xiaomi.matches(VendorInput("AA:BB", manufacturerId = id)))
        }
        assertFalse(xiaomi.matches(VendorInput("AA:BB", manufacturerId = 0x004C)))
    }

    @Test
    fun `xiaomi never reports a case battery level`() {
        val input = VendorInput(
            address = "AA:BB",
            manufacturerId = 0x038F,
            manufacturerPayload = byteArrayOf(0x0A, 0x05, 0x32),
        )
        assertNull(xiaomi.decodeCase(input))
        assertNull(xiaomi.decodeExtra(input)!!.caseLevel)
    }

    // --- Ruuvi (the one published format) ---------------------------------------

    /** RAWv2 payload, 24 bytes, per the documented Ruuvi sensor format. */
    private fun rawV2(
        temperature: Int = 2750, // 13.75 °C at /200 scaling
        humidity: Int = 20000, // 50.00 % at *0.0025
        pressure: Int = 1, // 1*50000+50000 Pa = 100000 Pa = 1000 hPa
        voltageMv: Int = 3027,
    ): ByteArray {
        val payload = ByteArray(24)
        payload[0] = 0x05 // format RAWv2
        payload[1] = (temperature and 0xFF).toByte()
        payload[2] = ((temperature shr 8) and 0xFF).toByte()
        payload[3] = (humidity and 0xFF).toByte()
        payload[4] = ((humidity shr 8) and 0xFF).toByte()
        payload[5] = (pressure and 0xFF).toByte()
        payload[6] = ((pressure shr 8) and 0xFF).toByte()
        payload[13] = (voltageMv and 0xFF).toByte()
        payload[14] = ((voltageMv shr 8) and 0xFF).toByte()
        return payload
    }

    @Test
    fun `ruuvi decodes the documented rawv2 fields`() {
        val result = ruuvi.decodeExtra(
            VendorInput(address = "AA:BB", manufacturerId = RuuviAdapter.COMPANY_ID, manufacturerPayload = rawV2()),
        )!!
        assertEquals(Confidence.CERTAIN, result.confidence)

        val byMetric = result.extra.associateBy { it.metric }
        assertEquals(13.75, byMetric.getValue(dev.bluscope.diagnostics.core.model.Metric.TEMPERATURE).value!!, 1e-6)
        assertEquals(50.0, byMetric.getValue(dev.bluscope.diagnostics.core.model.Metric.HUMIDITY).value!!, 1e-6)
        assertEquals(1000.0, byMetric.getValue(dev.bluscope.diagnostics.core.model.Metric.PRESSURE).value!!, 1e-6)
        assertEquals(3.027, byMetric.getValue(dev.bluscope.diagnostics.core.model.Metric.BATTERY_VOLTAGE).value!!, 1e-6)
    }

    @Test
    fun `ruuvi reports voltage but not a guessed percentage`() {
        val result = ruuvi.decodeExtra(
            VendorInput(address = "AA:BB", manufacturerId = RuuviAdapter.COMPANY_ID, manufacturerPayload = rawV2()),
        )!!
        val metrics = result.extra.map { it.metric }
        assertTrue(metrics.contains(dev.bluscope.diagnostics.core.model.Metric.BATTERY_VOLTAGE))
        assertFalse(
            "no state-of-charge may be derived from voltage",
            metrics.contains(dev.bluscope.diagnostics.core.model.Metric.BATTERY_PERCENT),
        )
        assertTrue(result.notes.any { it.contains("discharge curve") })
    }

    @Test
    fun `ruuvi rejects a truncated payload rather than padding it`() {
        val short = rawV2().copyOfRange(0, 10)
        val result = ruuvi.decodeExtra(
            VendorInput(address = "AA:BB", manufacturerId = RuuviAdapter.COMPANY_ID, manufacturerPayload = short),
        )!!
        assertEquals(Confidence.NONE, result.confidence)
        assertTrue(result.extra.isEmpty())
        assertTrue(result.notes.any { it.contains("Rejected") })
    }

    @Test
    fun `ruuvi refuses an unimplemented format`() {
        val payload = ByteArray(24).also { it[0] = 0x03 } // RAWv1-ish, not implemented
        val result = ruuvi.decodeExtra(
            VendorInput(address = "AA:BB", manufacturerId = RuuviAdapter.COMPANY_ID, manufacturerPayload = payload),
        )!!
        assertEquals(Confidence.IDENTIFIED_ONLY, result.confidence)
        assertTrue(result.extra.all { it.value == null })
        assertTrue(result.extra.first().note!!.contains("not implemented"))
    }

    @Test
    fun `ruuvi drops implausible field values instead of reporting them`() {
        // Humidity raw 60000 => 150 %, impossible; the field must vanish.
        val payload = rawV2(humidity = 60000)
        val result = ruuvi.decodeExtra(
            VendorInput(address = "AA:BB", manufacturerId = RuuviAdapter.COMPANY_ID, manufacturerPayload = payload),
        )!!
        val metrics = result.extra.map { it.metric }
        assertFalse(metrics.contains(dev.bluscope.diagnostics.core.model.Metric.HUMIDITY))
    }

    @Test
    fun `all adapters identify as their declared company`() {
        assertEquals(0x004C, apple.manufacturerId)
        assertEquals(0x038F, xiaomi.manufacturerId)
        assertEquals(0x0499, ruuvi.manufacturerId)
        assertTrue(apple.id.isNotBlank() && apple.displayName.isNotBlank())
    }
}
