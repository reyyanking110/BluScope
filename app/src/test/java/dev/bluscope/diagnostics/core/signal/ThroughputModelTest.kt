package dev.bluscope.diagnostics.core.signal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ThroughputModelTest {

    private val model = ThroughputModel()

    @Test
    fun `rejects non-positive interval`() {
        assertNull(model.theoreticalKbps(0.0))
        assertNull(model.theoreticalKbps(-5.0))
    }

    @Test
    fun `shorter interval yields higher ceiling`() {
        val fast = model.theoreticalKbps(7.5, mtu = 247)!!.theoreticalKbps
        val slow = model.theoreticalKbps(150.0, mtu = 247)!!.theoreticalKbps
        assertTrue("fast=$fast slow=$slow", fast > slow)
    }

    @Test
    fun `default mtu yields small payload`() {
        val result = model.theoreticalKbps(30.0, mtu = 23)!!
        assertEquals(20, result.payloadBytesPerPacket) // 23 - 3 ATT header
    }

    @Test
    fun `large mtu is capped at the phy payload`() {
        val result = model.theoreticalKbps(30.0, mtu = 1000)!!
        assertEquals(ThroughputModel.ATT_PAYLOAD_DEFAULT, result.payloadBytesPerPacket)
    }

    @Test
    fun `ceiling can never exceed the PHY bitrate`() {
        // Hard physical bound: packets must fit inside the connection event, so the
        // modelled ceiling is capped at ACK_FACTOR * 1 Mbit/s. Anything above that would
        // mean the model is inventing airtime.
        val cases = listOf(
            7.5 to 247, 7.5 to 23, 15.0 to 247, 30.0 to 185, 150.0 to 23,
        )
        for ((interval, mtu) in cases) {
            val kbps = model.theoreticalKbps(interval, mtu = mtu)!!.theoreticalKbps
            assertTrue(
                "interval=$interval mtu=$mtu produced $kbps kbit/s",
                kbps <= ThroughputModel.PHY_BITRATE_BPS / 1000.0 * ThroughputModel.ACK_FACTOR,
            )
            assertTrue("interval=$interval mtu=$mtu produced $kbps kbit/s", kbps > 0.0)
        }
    }

    @Test
    fun `a fast wide link reaches a realistic LE 1M ceiling`() {
        // 7.5 ms interval + DLE payloads: field measurements land around 700-800 kbit/s
        // on the LE 1M PHY. The model should land in that neighbourhood, not at 20 kbit/s.
        val kbps = model.theoreticalKbps(7.5, mtu = 247)!!.theoreticalKbps
        assertTrue("kbps=$kbps", kbps in 400.0..850.0)
    }

    @Test
    fun `packets per event is at least one`() {
        val result = model.theoreticalKbps(7.5, mtu = 247)!!
        assertTrue(result.packetsPerEvent >= 1)
    }

    @Test
    fun `assumptions are documented for the report`() {
        val result = model.theoreticalKbps(50.0)!!
        assertTrue(result.assumptions.isNotEmpty())
        assertTrue(result.assumptions.any { it.contains("LE 1M") })
    }

    @Test
    fun `efficiency is bounded and skips missing data`() {
        assertNull(model.efficiencyPercent(null, 100.0))
        assertNull(model.efficiencyPercent(10.0, null))
        assertNull(model.efficiencyPercent(10.0, 0.0))
        assertEquals(50.0, model.efficiencyPercent(50.0, 100.0)!!, 1e-9)
        assertEquals(100.0, model.efficiencyPercent(200.0, 100.0)!!, 1e-9)
    }

    @Test
    fun `monotonic in mtu`() {
        val small = model.theoreticalKbps(30.0, mtu = 23)!!.theoreticalKbps
        val large = model.theoreticalKbps(30.0, mtu = 247)!!.theoreticalKbps
        assertTrue("small=$small large=$large", large > small)
    }

    @Test
    fun `result is never null for valid input`() {
        assertNotNull(model.theoreticalKbps(45.0))
    }
}
