package dev.bluscope.diagnostics.core.signal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class InterferenceAnalyzerTest {

    private val analyzer = InterferenceAnalyzer()

    @Test
    fun `steady strong signal is low congestion`() {
        val verdict = analyzer.analyze(rssiStdDevDb = 1.2, packetLossPercent = 1.0, filteredRssi = -55.0)
        assertEquals(InterferenceAnalyzer.Congestion.LOW, verdict.congestion)
    }

    @Test
    fun `strong signal with heavy loss points at congestion`() {
        val verdict = analyzer.analyze(rssiStdDevDb = 2.0, packetLossPercent = 25.0, filteredRssi = -62.0)
        assertEquals(InterferenceAnalyzer.Congestion.HIGH, verdict.congestion)
        assertTrue(verdict.explanation.contains("congestion"))
    }

    @Test
    fun `weak signal with heavy loss is not blamed on congestion`() {
        // Far away + lossy is a range problem; we must not send the operator chasing Wi-Fi.
        val verdict = analyzer.analyze(rssiStdDevDb = 2.0, packetLossPercent = 25.0, filteredRssi = -88.0)
        assertEquals(InterferenceAnalyzer.Congestion.LOW, verdict.congestion)
    }

    @Test
    fun `jitter escalates through the bands`() {
        assertEquals(
            InterferenceAnalyzer.Congestion.MODERATE,
            analyzer.analyze(4.5, 0.0, -65.0).congestion,
        )
        assertEquals(
            InterferenceAnalyzer.Congestion.HIGH,
            analyzer.analyze(8.0, 0.0, -65.0).congestion,
        )
        assertEquals(
            InterferenceAnalyzer.Congestion.SEVERE,
            analyzer.analyze(12.0, 0.0, -65.0).congestion,
        )
    }

    @Test
    fun `missing jitter degrades gracefully`() {
        val verdict = analyzer.analyze(null, null, null)
        assertEquals(InterferenceAnalyzer.Congestion.LOW, verdict.congestion)
        assertTrue(verdict.explanation.contains("insufficient"))
    }
}
