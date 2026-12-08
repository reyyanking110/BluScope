package dev.bluscope.diagnostics.core.signal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RssiFilterTest {

    @Test
    fun `first sample seeds the EMA exactly`() {
        val filter = RssiFilter(alpha = 0.25)
        assertEquals(-70.0, filter.push(-70), 1e-9)
        assertEquals(-70.0, filter.current!!, 1e-9)
    }

    @Test
    fun `ema moves toward new samples by alpha`() {
        val filter = RssiFilter(alpha = 0.5)
        filter.push(-80)
        // -80 + 0.5 * (-60 - -80) = -70
        assertEquals(-70.0, filter.push(-60), 1e-9)
        // -70 + 0.5 * (-60 - -70) = -65
        assertEquals(-65.0, filter.push(-60), 1e-9)
    }

    @Test
    fun `constant input converges to that constant`() {
        val filter = RssiFilter(alpha = 0.3)
        repeat(60) { filter.push(-67) }
        assertEquals(-67.0, filter.current!!, 1e-6)
    }

    @Test
    fun `spike is damped rather than followed`() {
        val filter = RssiFilter(alpha = 0.3, windowSize = 9)
        repeat(10) { filter.push(-70) }
        val before = filter.current!!
        val after = filter.push(-20) // absurd 50 dB spike

        // A full-weight update would have moved 15 dB; damping must keep it far smaller.
        val moved = after - before
        assertTrue("spike moved EMA by $moved dB, expected < 5", moved < 5.0)
        assertTrue("EMA should still move slightly upward", moved > 0.0)
    }

    @Test
    fun `sustained change is eventually followed`() {
        val filter = RssiFilter(alpha = 0.3, windowSize = 9)
        repeat(10) { filter.push(-70) }
        // A genuine, sustained -85 dBm environment must be believed.
        repeat(30) { filter.push(-85) }
        assertTrue("EMA should converge near -85 but was ${filter.current}", filter.current!! < -83.0)
    }

    @Test
    fun `std dev is null for a single sample and zero for a flat series`() {
        val filter = RssiFilter()
        filter.push(-60)
        assertNull(filter.stdDev)
        repeat(10) { filter.push(-60) }
        assertEquals(0.0, filter.stdDev!!, 1e-9)
    }

    @Test
    fun `std dev reflects spread`() {
        val filter = RssiFilter(windowSize = 11)
        listOf(-60, -70).forEach { value ->
            repeat(5) { filter.push(value) }
        }
        // Alternating -60/-70 has population sigma 5.0, sample sigma ~5.24.
        assertTrue("sigma was ${filter.stdDev}", filter.stdDev!! in 4.5..5.5)
    }

    @Test
    fun `median ignores a single outlier`() {
        val filter = RssiFilter(windowSize = 7)
        listOf(-70, -71, -70, -69, -122, -70, -71).forEach { filter.push(it) }
        assertEquals(-70.0, filter.median!!, 1e-9)
    }

    @Test
    fun `window is bounded and evicts oldest`() {
        val filter = RssiFilter(windowSize = 5)
        repeat(50) { filter.push(-60) }
        // Median stays correct because all values are equal, but the count tracks all pushes.
        assertEquals(50L, filter.count)
        assertEquals(-60.0, filter.median!!, 1e-9)
    }

    @Test
    fun `hasUsableStatistics gates on minimum window`() {
        val filter = RssiFilter(windowSize = 10)
        repeat(3) { filter.push(-60) }
        assertTrue(!filter.hasUsableStatistics)
        filter.push(-60)
        assertTrue(filter.hasUsableStatistics)
    }

    @Test
    fun `rejects physically impossible rssi`() {
        val filter = RssiFilter()
        listOf(-200, 30).forEach { value ->
            runCatching { filter.push(value) }
                .onSuccess { throw AssertionError("$value should have been rejected") }
        }
    }

    @Test
    fun `reset clears all state`() {
        val filter = RssiFilter()
        repeat(5) { filter.push(-60) }
        assertNotNull(filter.current)
        filter.reset()
        assertNull(filter.current)
        assertNull(filter.median)
        assertEquals(0L, filter.count)
    }

    @Test
    fun `invalid configuration is rejected`() {
        runCatching { RssiFilter(alpha = 1.5) }
            .onSuccess { throw AssertionError("alpha > 1 must be rejected") }
        runCatching { RssiFilter(windowSize = 2) }
            .onSuccess { throw AssertionError("window < 3 must be rejected") }
    }
}
