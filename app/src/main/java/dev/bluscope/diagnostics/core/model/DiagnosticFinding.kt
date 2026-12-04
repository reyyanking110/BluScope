package dev.bluscope.diagnostics.core.model

/** Severity ordering matters: dashboards sort by [rank] descending. */
enum class Severity(val rank: Int, val label: String) {
    INFO(0, "Info"),
    NOTICE(1, "Notice"),
    WARNING(2, "Warning"),
    CRITICAL(3, "Critical"),
}

enum class FindingCategory(val label: String) {
    SIGNAL("Signal"),
    LINK("Link"),
    PROFILE("Profile"),
    SECURITY("Security"),
    POWER("Power"),
    INTERFERENCE("Interference"),
}

/**
 * A single explainable diagnostic conclusion.
 *
 * Findings are intentionally *derived* and carry [evidence] so the UI can show the
 * operator exactly which numbers produced the verdict. [remediation] is written for a
 * human standing next to the device, not for a developer reading a log.
 */
data class DiagnosticFinding(
    val id: String,
    val category: FindingCategory,
    val severity: Severity,
    val title: String,
    val detail: String,
    val evidence: Map<String, String> = emptyMap(),
    val remediation: String? = null,
) {
    companion object {
        fun bySeverityDescending(a: DiagnosticFinding, b: DiagnosticFinding): Int =
            b.severity.rank.compareTo(a.severity.rank)
    }
}

/** Aggregate verdict for a peer or for a scan session. */
data class DiagnosticReport(
    val peerKey: PeerKey?,
    val generatedAtMillis: Long,
    val findings: List<DiagnosticFinding>,
    val metrics: LinkMetrics,
) {
    val worstSeverity: Severity
        get() = findings.maxByOrNull { it.severity.rank }?.severity ?: Severity.INFO

    val isHealthy: Boolean
        get() = worstSeverity.rank < Severity.WARNING.rank

    val sorted: List<DiagnosticFinding>
        get() = findings.sortedWith(DiagnosticFinding::bySeverityDescending)
}
