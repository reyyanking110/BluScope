package dev.bluscope.diagnostics.core.model

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReportFormatterTest {

    private fun report(
        findings: List<DiagnosticFinding> = emptyList(),
        metrics: LinkMetrics = LinkMetrics(),
        key: PeerKey = PeerKey("AA:BB:CC:DD:EE:FF", "Sensor"),
    ) = DiagnosticReport(
        peerKey = key,
        generatedAtMillis = 1_700_000_000_000L,
        findings = findings,
        metrics = metrics,
    )

    private val warning = DiagnosticFinding(
        id = "signal.poor",
        category = FindingCategory.SIGNAL,
        severity = Severity.WARNING,
        title = "Weak signal — expect retries and slow GATT operations",
        detail = "Filtered signal is -84.0 dBm.",
        evidence = mapOf("filtered RSSI" to "-84.0 dBm", "samples" to "18"),
        remediation = "Reduce distance, or remove the metal mass between phone and device.",
    )

    private val critical = warning.copy(
        id = "link.fast-fade",
        category = FindingCategory.LINK,
        severity = Severity.CRITICAL,
        title = "Signal is falling fast",
    )

    @Test
    fun `header identifies the device and verdict`() {
        val text = ReportFormatter.format(report(listOf(warning)), deviceLabel = "Kitchen sensor")
        assertTrue(text.contains("Kitchen sensor"))
        assertTrue(text.contains("AA:BB:CC:DD:EE:FF"))
        assertTrue(text.contains("Warning"))
    }

    @Test
    fun `missing metrics render as an em dash and never as zero`() {
        val text = ReportFormatter.format(report())
        assertTrue("expected placeholders for absent metrics", text.contains("—"))
        // A zero would be a lie here: nothing was measured.
        assertFalse("empty report must not invent 0.00 m", text.contains("0.00 m"))
        assertFalse(text.contains("0.0 %"))
    }

    @Test
    fun `every finding carries evidence and remediation into the text`() {
        val text = ReportFormatter.format(report(listOf(warning)))
        assertTrue(text.contains("Evidence:"))
        assertTrue(text.contains("filtered RSSI: -84.0 dBm"))
        assertTrue(text.contains("samples: 18"))
        assertTrue(text.contains("Suggested action:"))
        assertTrue(text.contains("Reduce distance"))
    }

    @Test
    fun `findings are ordered worst first`() {
        val text = ReportFormatter.format(report(listOf(warning, critical)))
        val criticalIndex = text.indexOf("Signal is falling fast")
        val warningIndex = text.indexOf("Weak signal")
        assertTrue("critical should precede warning", criticalIndex < warningIndex)
    }

    @Test
    fun `caveats are stated inline`() {
        val text = ReportFormatter.format(report())
        assertTrue(text.contains("estimate, not a measurement"))
        assertTrue(text.contains("theoretical ceilings"))
    }

    @Test
    fun `formats populated metrics with real units`() {
        val metrics = LinkMetrics(
            rawRssiDbm = -72,
            filteredRssiDbm = -71.45,
            rssiStdDevDb = 2.345,
            rssiTrendDbPerMinute = -3.2,
            estimatedDistanceMeters = 4.567,
            packetLossPercent = 12.34,
            advertisingIntervalMillis = 100,
            connectionIntervalMillis = 45.0,
            theoreticalThroughputKbps = 88.8,
            quality = LinkQuality.GOOD,
        )
        val text = ReportFormatter.format(report(metrics = metrics))
        assertTrue(text.contains("-71.5 dBm"))
        assertTrue(text.contains("±2.35 dB"))
        assertTrue(text.contains("-3.20 dB/min"))
        assertTrue(text.contains("4.57 m"))
        assertTrue(text.contains("12.3 %"))
        assertTrue(text.contains("100.0 ms"))
        assertTrue(text.contains("88.8 kbit/s"))
        assertTrue(text.contains("Good"))
    }

    @Test
    fun `empty finding list is stated explicitly`() {
        val text = ReportFormatter.format(report())
        assertTrue(text.contains("No findings were recorded"))
    }

    @Test
    fun `unnamed peer falls back to address`() {
        val text = ReportFormatter.format(
            report(key = PeerKey("11:22:33:44:55:66", null)),
        )
        assertTrue(text.startsWith("BlueScope diagnostic report"))
        assertTrue(text.contains("11:22:33:44:55:66"))
    }
}
