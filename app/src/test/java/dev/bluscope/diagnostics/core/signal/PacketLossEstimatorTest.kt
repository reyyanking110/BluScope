package dev.bluscope.diagnostics.core.signal

import dev.bluscope.diagnostics.core.model.RssiSample
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PacketLossEstimatorTest {

    private val estimator = PacketLossEstimator()

    private fun series(count: Int, intervalMillis: Long, start: Long = 0L) =
        (0 until count).map { index ->
            RssiSample(rssi = -70, timestampMillis = start + index * intervalMillis)
        }

    @Test
    fun `too few samples yields null`() {
        assertNull(estimator.estimate(series(3, 100), 100L))
    }

    @Test
    fun `exactly on schedule reports no loss`() {
        // 20 samples at 100 ms => 1900 ms window, 19 expected gaps, 20 observed frames.
        val result = estimator.estimate(series(20, 100), 100L)!!
        assertTrue("loss was ${result.lossPercent}", result.lossPercent < 1.0)
    }

    @Test
    fun `half the frames missing reports about fifty percent`() {
        // Advertised every 100 ms but only every other frame is observed.
        val result = estimator.estimate(series(11, 200), 100L)!!
        assertTrue("loss was ${result.lossPercent}", result.lossPercent in 40.0..60.0)
        assertTrue(result.attributableToRadio)
    }

    @Test
    fun `low duty cycle is attributed to the scanner, not the radio`() {
        // A long enough window that the expected frame count clears the data floor even
        // at 20% duty: 29 s / 100 ms * 0.2 = 58 expected frames.
        val result = estimator.estimate(series(30, 1_000), 100L, scanDutyCycle = 0.2)!!
        assertFalse(result.attributableToRadio)
        assertNotNull(result.caveat)
        assertTrue(result.caveat!!.contains("duty cycle"))
        // 30 observed against ~58 expected is roughly half missing.
        assertTrue("loss was ${result.lossPercent}", result.lossPercent in 40.0..60.0)
    }

    @Test
    fun `too little expected data at low duty yields null rather than a wild estimate`() {
        // 10% duty over ~2 s predicts 2 frames: not enough to say anything honest.
        assertNull(estimator.estimate(series(11, 200), 100L, scanDutyCycle = 0.1))
    }

    @Test
    fun `falls back to median observed gap when interval is unknown`() {
        val result = estimator.estimate(series(20, 100), advertisingIntervalMillis = null)
        assertNotNull(result)
        // Steady 100 ms cadence => fallback interval equals the cadence => ~0% loss.
        assertTrue(result!!.lossPercent < 1.0)
    }

    @Test
    fun `bursty gaps raise loss above zero`() {
        val timestamps = listOf(0L, 100, 200, 900, 1000, 1100, 1800, 1900, 2000, 2700)
        val samples = timestamps.map { RssiSample(rssi = -70, timestampMillis = it) }
        val result = estimator.estimate(samples, advertisingIntervalMillis = null)!!
        assertTrue("loss was ${result.lossPercent}", result.lossPercent > 10.0)
    }

    @Test
    fun `window too short relative to interval yields null`() {
        // 8 samples at 5 s intervals with a 5 s advertised interval is only ~7 frames expected.
        assertNull(estimator.estimate(series(8, 5_000), 5_000L))
    }

    @Test
    fun `expected frame count is reported for the evidence panel`() {
        val result = estimator.estimate(series(20, 100), 100L)!!
        assertEquals(1900.0 / 100.0, result.expectedFrames, 0.001)
        assertEquals(20, result.observedFrames)
    }
}
