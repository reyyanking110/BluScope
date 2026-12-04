package dev.bluscope.diagnostics.core.signal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DistanceEstimatorTest {

    private val estimator = DistanceEstimator(referenceRssi = -59.0, pathLossExponent = 2.0)

    @Test
    fun `reference rssi maps to one meter`() {
        assertEquals(1.0, estimator.estimateMeters(-59.0), 0.01)
    }

    @Test
    fun `each 6 dB of loss doubles free space distance`() {
        // 10 * n * log10(2) = 6.02 dB for n = 2.
        val oneMetre = estimator.estimateMeters(-59.0)
        val twoMetres = estimator.estimateMeters(-59.0 - 6.0206)
        assertEquals(2.0, twoMetres / oneMetre, 0.01)
    }

    @Test
    fun `stronger signal means closer`() {
        val near = estimator.estimateMeters(-40.0)
        val far = estimator.estimateMeters(-90.0)
        assertTrue("near=$near far=$far", near < far)
    }

    @Test
    fun `higher path loss exponent compresses estimated distance`() {
        val indoor = DistanceEstimator(referenceRssi = -59.0, pathLossExponent = 3.0)
        // In a cluttered space the same RSSI implies a *closer* device than free space.
        assertTrue(
            indoor.estimateMeters(-75.0) < estimator.estimateMeters(-75.0),
        )
    }

    @Test
    fun `uses advertised tx power when available`() {
        // Reference -70 dBm at 1 m, observed -69 dBm: 1 dB *stronger* than the reference,
        // so the peer is (by the model) slightly closer than 1 m: 10^(-1/20) = 0.891 m.
        val withTx = estimator.estimateMeters(-69.0, txPower = -70)
        assertEquals(0.891, withTx, 0.005)

        // Whereas the same RSSI against the -59 dBm default reference would be ~3.2 m.
        val withDefaultReference = estimator.estimateMeters(-69.0)
        assertTrue("withTx=$withTx default=$withDefaultReference", withTx < withDefaultReference)
    }

    @Test
    fun `distance is clamped to a sane range`() {
        assertTrue(estimator.estimateMeters(0.0) >= DistanceEstimator.MIN_METERS)
        assertTrue(estimator.estimateMeters(-127.0) <= DistanceEstimator.MAX_METERS)
    }

    @Test
    fun `band widens with jitter and contains the point estimate`() {
        val quiet = estimator.estimateBandMeters(-70.0, rssiStdDevDb = 1.0)
        val noisy = estimator.estimateBandMeters(-70.0, rssiStdDevDb = 8.0)

        val centre = estimator.estimateMeters(-70.0)
        assertTrue(centre in quiet)
        assertTrue(centre in noisy)
        assertTrue(
            "noisy band ${noisy.start}..${noisy.endInclusive} should be wider than quiet",
            noisy.endInclusive - noisy.start > quiet.endInclusive - quiet.start,
        )
    }

    @Test
    fun `missing jitter falls back to a default uncertainty`() {
        val band = estimator.estimateBandMeters(-70.0, rssiStdDevDb = null)
        assertTrue(band.start < band.endInclusive)
    }

    @Test
    fun `labels use sensible units`() {
        assertEquals("50 cm", estimator.metresLabel(0.5))
        assertEquals("1.5 m", estimator.metresLabel(1.53))
        assertEquals("27 m", estimator.metresLabel(26.8))
    }
}
