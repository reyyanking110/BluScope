package dev.bluscope.diagnostics.core.signal

import dev.bluscope.diagnostics.core.model.RssiSample
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RssiTrendEstimatorTest {

    private val estimator = RssiTrendEstimator()

    private fun samples(vararg pairs: Pair<Long, Int>): List<RssiSample> =
        pairs.map { (t, rssi) -> RssiSample(rssi = rssi, timestampMillis = t) }

    @Test
    fun `too few samples yields null`() {
        assertNull(estimator.estimate(samples(0L to -60, 1_000L to -61)))
    }

    @Test
    fun `short time span yields null even with many samples`() {
        val dense = (0 until 20).map { RssiSample(rssi = -60, timestampMillis = it * 100L) }
        assertNull(estimator.estimate(dense))
    }

    @Test
    fun `flat signal has zero slope`() {
        val flat = (0 until 10).map { RssiSample(rssi = -70, timestampMillis = it * 1_000L) }
        assertEquals(0.0, estimator.estimate(flat)!!, 1e-6)
    }

    @Test
    fun `perfect fade produces exact db per minute`() {
        // -60 at t=0 falling 1 dB per second  =>  -60 dB/minute.
        val fading = (0 until 10).map {
            RssiSample(rssi = -60 - it, timestampMillis = it * 1_000L)
        }
        assertEquals(-60.0, estimator.estimate(fading)!!, 0.5)
    }

    @Test
    fun `rising signal is positive`() {
        val rising = (0 until 10).map {
            RssiSample(rssi = -80 + it * 2, timestampMillis = it * 1_000L)
        }
        val slope = estimator.estimate(rising)!!
        assertTrue("slope was $slope", slope > 100.0)
    }

    @Test
    fun `noise around a flat mean stays near zero`() {
        val jitter = listOf(-70, -72, -69, -71, -70, -68, -71, -70, -69, -71)
            .mapIndexed { index, rssi ->
                RssiSample(rssi = rssi, timestampMillis = index * 1_000L)
            }
        val slope = estimator.estimate(jitter)!!
        assertTrue("noise produced $slope dB/min", kotlin.math.abs(slope) < 40.0)
    }

    @Test
    fun `identical timestamps yield null instead of dividing by zero`() {
        val sameTime = (0 until 6).map { RssiSample(rssi = -70 + it, timestampMillis = 1_000L) }
        assertNull(estimator.estimate(sameTime))
    }
}
