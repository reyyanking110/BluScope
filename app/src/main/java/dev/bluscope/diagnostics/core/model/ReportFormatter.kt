package dev.bluscope.diagnostics.core.model

import java.util.Locale

/**
 * Renders a [DiagnosticReport] as plain text for sharing.
 *
 * Deliberately plain text, not JSON or HTML: this is what gets pasted into a ticket, a
 * chat message, or an email to a colleague standing next to the device. Pure Kotlin so
 * it is unit-testable and works identically on every API level.
 *
 * Rules the formatter follows:
 *  - Never invent a value. A missing metric renders as "—", never as 0.
 *  - Always show the evidence, because that is what makes the finding actionable.
 *  - State the estimate caveats inline rather than in a footer nobody reads.
 */
object ReportFormatter {

    private const val MISSING = "—"

    fun format(report: DiagnosticReport, deviceLabel: String? = null): String = buildString {
        val title = deviceLabel ?: report.peerKey?.resolvedName ?: report.peerKey?.address ?: "Unknown device"
        appendLine("BlueScope diagnostic report")
        appendLine("=".repeat(28))
        appendLine("Device   : $title")
        report.peerKey?.address?.let { appendLine("Address  : $it") }
        appendLine("Verdict  : ${report.worstSeverity.label}")
        appendLine("Findings : ${report.findings.size}")
        appendLine()

        appendLine("Link metrics")
        appendLine("-".repeat(28))
        with(report.metrics) {
            appendLine("Filtered RSSI      : ${dbm(filteredRssiDbm)}")
            appendLine("Raw RSSI           : ${dbm(rawRssiDbm?.toDouble())}")
            appendLine("Jitter (1σ)        : ${sigma(rssiStdDevDb)}")
            appendLine("Trend              : ${trend(rssiTrendDbPerMinute)}")
            appendLine("Est. distance      : ${metres(estimatedDistanceMeters)}")
            appendLine("Packet loss        : ${percent(packetLossPercent)}")
            appendLine("Advert interval    : ${millis(advertisingIntervalMillis)}")
            appendLine("Conn. interval     : ${millis(connectionIntervalMillis)}")
            appendLine("Throughput ceiling : ${kbps(theoreticalThroughputKbps)}")
            appendLine("Quality            : ${quality.label}")
        }
        appendLine()
        appendLine("Note: distance is derived from RSSI and is an estimate, not a measurement.")
        appendLine("Throughput figures are theoretical ceilings assuming no retransmissions.")
        appendLine()

        if (report.findings.isEmpty()) {
            appendLine("No findings were recorded.")
        } else {
            appendLine("Findings (worst first)")
            appendLine("-".repeat(28))
            report.sorted.forEachIndexed { index, finding ->
                appendLine("${index + 1}. [${finding.severity.label}] ${finding.title}")
                appendLine("   ${finding.detail}")
                if (finding.evidence.isNotEmpty()) {
                    appendLine("   Evidence:")
                    finding.evidence.forEach { (key, value) ->
                        appendLine("     · $key: $value")
                    }
                }
                finding.remediation?.let { appendLine("   Suggested action: $it") }
                appendLine()
            }
        }

        appendLine("Generated ${report.generatedAtMillis} (epoch ms) by BlueScope")
    }

    private fun dbm(value: Double?): String =
        value?.let { String.format(Locale.US, "%.1f dBm", it) } ?: MISSING

    private fun sigma(value: Double?): String =
        value?.let { String.format(Locale.US, "±%.2f dB", it) } ?: MISSING

    private fun trend(value: Double?): String =
        value?.let { String.format(Locale.US, "%+.2f dB/min", it) } ?: MISSING

    private fun metres(value: Double?): String =
        value?.let { String.format(Locale.US, "%.2f m", it) } ?: MISSING

    private fun percent(value: Double?): String =
        value?.let { String.format(Locale.US, "%.1f %%", it) } ?: MISSING

    private fun millis(value: Number?): String =
        value?.let { String.format(Locale.US, "%.1f ms", it.toDouble()) } ?: MISSING

    private fun kbps(value: Double?): String =
        value?.let { String.format(Locale.US, "%.1f kbit/s", it) } ?: MISSING
}
