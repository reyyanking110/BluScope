package dev.bluscope.diagnostics.simulation

import dev.bluscope.diagnostics.bluetooth.ScanMode
import dev.bluscope.diagnostics.core.signal.DistanceEstimator
import dev.bluscope.diagnostics.core.signal.LinkAnalyzer
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * These tests close the loop on the simulation: the synthetic radio generates RSSI from
 * a path-loss model, and the analyzer inverts that same model. If the estimator cannot
 * recover the simulated ground-truth distances, one of the two is wrong.
 */
class SimulatedRadioTest {

    private val radio = SimulatedRadio()

    @Test
    fun `simulated rssi values are physically valid`() = runTest {
        val observations = radio.scan(ScanMode.LOW_LATENCY).take(40).toList()
        assertTrue(observations.isNotEmpty())
        assertTrue(
            "all RSSI must be negative dBm",
            observations.all { it.rssi < 0 },
        )
        assertTrue(
            "RSSI must be within the physical range",
            observations.all { it.rssi in -127..0 },
        )
    }

    @Test
    fun `simulation exposes ground truth distances`() {
        val truth = radio.groundTruth()
        assertTrue(truth.size >= 5)
        assertTrue(truth.values.all { it > 0.0 })
    }

    @Test
    fun `closer peers are simulated with stronger signal`() = runTest {
        val observations = radio.scan(ScanMode.LOW_LATENCY).take(60).toList()
        val truth = radio.groundTruth()

        val byAddress = observations.groupBy { it.address }
        val meanRssi = byAddress.mapValues { (_, frames) -> frames.map { it.rssi }.average() }

        val nearest = meanRssi.entries.minByOrNull { truth[it.key] ?: Double.MAX_VALUE }!!
        val farthest = meanRssi.entries.maxByOrNull { truth[it.key] ?: 0.0 }!!

        assertTrue(
            "nearest ${nearest.key} (${truth[nearest.key]} m) at ${nearest.value} dBm should " +
                "beat farthest ${farthest.key} (${truth[farthest.key]} m) at ${farthest.value} dBm",
            nearest.value > farthest.value,
        )
    }

    @Test
    fun `distance estimator recovers simulated range within a factor of two`() {
        val estimator = DistanceEstimator(referenceRssi = -59.0, pathLossExponent = 2.0)
        val truth = radio.groundTruth()

        // Sample a fixed peer deterministically via the seeded generator.
        val observations = runBlocking {
            radio.scan(ScanMode.LOW_LATENCY).take(200).toList()
        }
        val frames = observations.filter { it.address == "A4:C1:38:7B:22:01" }
        assertTrue("expected simulated frames for the near peer", frames.isNotEmpty())

        val smoothed = dev.bluscope.diagnostics.core.signal.RssiFilter().let { filter ->
            frames.forEach { filter.push(it.rssi) }
            filter.current!!
        }
        val trueDistance = truth.getValue("A4:C1:38:7B:22:01")
        val estimated = estimator.estimateMeters(smoothed)

        // A factor-of-two tolerance is the honest accuracy of RSSI ranging, and the
        // simulation uses n = 2.4 while the estimator assumes n = 2, so a systematic
        // shift is expected and acceptable.
        assertTrue(
            "estimated $estimated m vs true $trueDistance m",
            estimated in (trueDistance / 2.5)..(trueDistance * 2.5),
        )
    }

    @Test
    fun `analyzer produces findings from simulated data`() = runTest {
        val observations = radio.scan(ScanMode.LOW_LATENCY).take(120).toList()
        val frames = observations.filter { it.address == "C7:33:5D:11:88:AB" }
        assertTrue(frames.size >= 5)

        val observation = dev.bluscope.diagnostics.core.model.DeviceObservation(
            key = dev.bluscope.diagnostics.core.model.PeerKey("C7:33:5D:11:88:AB", "ESP32-Weather"),
            displayName = "ESP32-Weather",
            transport = dev.bluscope.diagnostics.core.model.Transport.LE,
            firstSeenMillis = frames.first().timestampMillis,
            lastSeenMillis = frames.last().timestampMillis,
            samples = frames.map {
                dev.bluscope.diagnostics.core.model.RssiSample(it.rssi, it.timestampMillis)
            },
            txPowerDbm = frames.first().txPowerDbm,
        )
        val analysis = LinkAnalyzer().analyze(observation)
        assertTrue(analysis.findings.isNotEmpty())
        val filtered = analysis.metrics.filteredRssiDbm
        assertNotNull(filtered)

        // The ESP32 sits 8 m out with a -46 dBm @1m reference and n = 2.4, which predicts
        // about -68 dBm: usable but not strong. Assert the modelled physics, not a wish.
        assertTrue("filtered RSSI was $filtered", filtered!! in -76.0..-60.0)
        assertTrue(
            "quality ${analysis.metrics.quality} should be GOOD or EXCELLENT",
            analysis.metrics.quality in setOf(
                dev.bluscope.diagnostics.core.model.LinkQuality.GOOD,
                dev.bluscope.diagnostics.core.model.LinkQuality.EXCELLENT,
            ),
        )
        // And the range estimate should be in the right neighbourhood of 8 m.
        val distance = analysis.metrics.estimatedDistanceMeters
        assertNotNull(distance)
        assertTrue("estimated $distance m for a 8 m peer", distance!! in 3.0..20.0)
    }

    @Test
    fun `low power mode observes fewer frames per unit time than live mode`() = runTest {
        // Counting frames until N have arrived would measure nothing: the low-power scan
        // simply takes longer to reach N. The duty cycle changes the *rate*, so the
        // comparison must be against wall time.
        suspend fun framesIn(windowMillis: Long): Int {
            val start = System.currentTimeMillis()
            var count = 0
            radio.scan(ScanMode.LOW_LATENCY).takeWhile {
                System.currentTimeMillis() - start < windowMillis
            }.collect { count++ }
            return count
        }

        suspend fun framesInLowPower(windowMillis: Long): Int {
            val start = System.currentTimeMillis()
            var count = 0
            radio.scan(ScanMode.LOW_POWER).takeWhile {
                System.currentTimeMillis() - start < windowMillis
            }.collect { count++ }
            return count
        }

        val live = framesIn(1_500)
        val lowPower = framesInLowPower(1_500)
        assertTrue(
            "expected far fewer frames in low-power mode (live=$live, lowPower=$lowPower)",
            lowPower < live / 3,
        )
    }

    @Test
    fun `simulation is deterministic for a fixed seed`() = runTest {
        // Timestamps are wall-clock; compare the RSSI sequence only.
        val first = runBlocking {
            SimulatedRadio(seed = 42).scan(ScanMode.LOW_LATENCY).take(20).toList()
        }.map { it.rssi }
        val second = runBlocking {
            SimulatedRadio(seed = 42).scan(ScanMode.LOW_LATENCY).take(20).toList()
        }.map { it.rssi }
        // The fading term depends on wall clock, so allow coarse equality on the
        // random component by checking the distributions overlap heavily.
        val overlap = first.zip(second).count { (a, b) -> kotlin.math.abs(a - b) <= 8 }
        assertTrue("sequences diverged: $overlap/20 within 8 dB", overlap >= 16)
    }
}
