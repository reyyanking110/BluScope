package dev.bluscope.diagnostics.core.signal

import dev.bluscope.diagnostics.core.model.DeviceObservation
import dev.bluscope.diagnostics.core.model.LinkQuality
import dev.bluscope.diagnostics.core.model.PeerKey
import dev.bluscope.diagnostics.core.model.RssiSample
import dev.bluscope.diagnostics.core.model.Severity
import dev.bluscope.diagnostics.core.model.Transport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LinkAnalyzerTest {

    private val analyzer = LinkAnalyzer()

    private fun observation(
        rssiSeries: List<Int>,
        intervalMillis: Long = 100L,
        transport: Transport = Transport.LE,
        txPower: Int? = null,
        connectionInterval: Double? = null,
        mtu: Int? = null,
    ) = DeviceObservation(
        key = PeerKey("AA:BB:CC:DD:EE:FF"),
        displayName = "Test Peer",
        transport = transport,
        firstSeenMillis = 0L,
        lastSeenMillis = (rssiSeries.size - 1) * intervalMillis,
        samples = rssiSeries.mapIndexed { index, rssi ->
            RssiSample(rssi = rssi, timestampMillis = index * intervalMillis)
        },
        txPowerDbm = txPower,
        advertisingIntervalMillis = intervalMillis,
        connectionIntervalMillis = connectionInterval,
        mtu = mtu,
    )

    @Test
    fun `healthy link produces an info-only report`() {
        val analysis = analyzer.analyze(observation(List(20) { -58 }))
        assertTrue(
            "expected no warnings, got ${analysis.findings.map { it.severity }}",
            analysis.findings.all { it.severity.rank <= Severity.NOTICE.rank },
        )
        assertEquals(LinkQuality.EXCELLENT, analysis.metrics.quality)
    }

    @Test
    fun `out of range link is critical`() {
        val analysis = analyzer.analyze(observation(List(15) { -97 }))
        assertEquals(LinkQuality.UNUSABLE, analysis.metrics.quality)
        assertTrue(analysis.findings.any { it.severity == Severity.CRITICAL })
        assertTrue(analysis.findings.any { it.id == "signal.critical" })
    }

    @Test
    fun `weak but usable link warns`() {
        val analysis = analyzer.analyze(observation(List(15) { -84 }))
        assertTrue(analysis.findings.any { it.id == "signal.poor" && it.severity == Severity.WARNING })
    }

    @Test
    fun `mid range link is a notice not a warning`() {
        val analysis = analyzer.analyze(observation(List(15) { -75 }))
        val fair = analysis.findings.first { it.id == "signal.fair" }
        assertEquals(Severity.NOTICE, fair.severity)
    }

    @Test
    fun `every signal finding carries evidence`() {
        val analysis = analyzer.analyze(observation(List(12) { -72 }))
        val signalFindings = analysis.findings.filter { it.category == dev.bluscope.diagnostics.core.model.FindingCategory.SIGNAL }
        assertTrue(signalFindings.isNotEmpty())
        assertTrue(
            "signal findings must justify themselves",
            signalFindings.all { it.evidence.isNotEmpty() },
        )
        assertTrue(signalFindings.any { it.evidence.containsKey("samples") })
    }

    @Test
    fun `no samples produces an explicit no-data finding, not a fabricated verdict`() {
        val empty = DeviceObservation(
            key = PeerKey("AA:BB:CC:DD:EE:FF"),
            displayName = null,
            transport = Transport.LE,
            firstSeenMillis = 0L,
            lastSeenMillis = 0L,
            samples = emptyList(),
        )
        val analysis = analyzer.analyze(empty)
        assertEquals(1, analysis.findings.size)
        assertEquals("signal.no-data", analysis.findings.first().id)
        assertNull(analysis.metrics.filteredRssiDbm)
        assertNull(analysis.metrics.estimatedDistanceMeters)
        assertEquals(LinkQuality.UNKNOWN, analysis.metrics.quality)
    }

    @Test
    fun `fast fade is detected from a collapsing signal`() {
        // Losing 1 dB per 100 ms = 600 dB/min. The series spans 5.9 s, which clears the
        // 4 s minimum window the trend estimator requires before it will fit a line.
        val fading = (0 until 60).map { -60 - it }
        val analysis = analyzer.analyze(observation(fading))
        val fade = analysis.findings.firstOrNull { it.id == "link.fast-fade" }
        assertNotNull("expected a fast-fade finding", fade)
        assertEquals(Severity.WARNING, fade!!.severity)
    }

    @Test
    fun `steady signal does not report a fade`() {
        val analysis = analyzer.analyze(observation(List(60) { -70 + (it % 2) }))
        assertTrue(analysis.findings.none { it.id == "link.fast-fade" })
    }

    @Test
    fun `short windows do not claim a trend`() {
        // A dramatic 19 dB drop over 1.9 s is real, but the estimator refuses to fit a
        // line to less than 4 s of data - a two-second window is mostly noise.
        val shortFade = (0 until 20).map { -60 - it }
        val analysis = analyzer.analyze(observation(shortFade))
        assertTrue(analysis.findings.none { it.id == "link.fast-fade" })
    }

    @Test
    fun `dropouts are reported as packet loss`() {
        // Advertised every 100 ms, observed every 300 ms => ~66% loss.
        val analysis = analyzer.analyze(observation(List(10) { -65 }, intervalMillis = 300L))
        val loss = analysis.findings.firstOrNull { it.id == "link.packet-loss" }
        assertNotNull(loss)
        assertTrue(loss!!.title.contains("%"))
    }

    @Test
    fun `connection interval drives the throughput ceiling finding`() {
        val analysis = analyzer.analyze(
            observation(
                List(20) { -60 },
                connectionInterval = 150.0,
                mtu = 23,
            ),
        )
        assertNotNull(analysis.metrics.theoreticalThroughputKbps)
        assertTrue(analysis.findings.any { it.id == "link.low-throughput-ceiling" })
    }

    @Test
    fun `fast connection interval does not warn about throughput`() {
        val analysis = analyzer.analyze(
            observation(List(20) { -60 }, connectionInterval = 7.5, mtu = 247),
        )
        assertTrue(analysis.findings.none { it.id == "link.low-throughput-ceiling" })
    }

    @Test
    fun `classic transport is called out`() {
        val analysis = analyzer.analyze(observation(List(12) { -60 }, transport = Transport.CLASSIC))
        assertTrue(analysis.findings.any { it.id == "profile.classic-only" })
    }

    @Test
    fun `distance estimate is present when tx power is advertised`() {
        val analysis = analyzer.analyze(observation(List(20) { -69 }, txPower = -59))
        val distance = analysis.metrics.estimatedDistanceMeters
        assertNotNull(distance)
        // -69 dBm against a -59 dBm @1m reference with n = 2 is ~3.2 m.
        assertTrue("distance was $distance", distance!! in 2.5..4.0)
        assertNotNull(analysis.distanceBandMeters)
    }

    @Test
    fun `analysis is deterministic`() {
        val input = observation(List(30) { -70 + (it % 5) })
        val first = analyzer.analyze(input)
        val second = analyzer.analyze(input)
        assertEquals(first.findings.map { it.id }, second.findings.map { it.id })
        assertEquals(first.metrics.filteredRssiDbm, second.metrics.filteredRssiDbm)
    }

    @Test
    fun `findings are sorted worst first for display`() {
        val analysis = analyzer.analyze(observation(List(20) { -95 }))
        val severities = analysis.findings.sortedWith(dev.bluscope.diagnostics.core.model.DiagnosticFinding::bySeverityDescending)
            .map { it.severity.rank }
        assertEquals(severities.sortedDescending(), severities)
    }

    @Test
    fun `analysis can be turned into a shareable report`() {
        val input = observation(List(20) { -95 })
        val analysis = analyzer.analyze(input)
        val report = analysis.toReport(peerKey = input.key, generatedAtMillis = 1234L)

        assertEquals(input.key, report.peerKey)
        assertEquals(1234L, report.generatedAtMillis)
        assertEquals(analysis.metrics, report.metrics)
        assertEquals(analysis.findings.size, report.findings.size)

        // The aggregate verdict must agree with the individual findings.
        assertEquals(Severity.CRITICAL, report.worstSeverity)
        assertTrue(!report.isHealthy)
        // And the ordered view puts the worst first.
        assertEquals(Severity.CRITICAL, report.sorted.first().severity)
    }

    @Test
    fun `healthy analysis reports healthy`() {
        val input = observation(List(30) { -55 })
        val report = analyzer.analyze(input).toReport(input.key)
        assertTrue("findings were ${report.findings.map { it.id }}", report.isHealthy)
    }
}
