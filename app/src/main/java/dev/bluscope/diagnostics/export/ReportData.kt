package dev.bluscope.diagnostics.export

import dev.bluscope.diagnostics.bms.BmsReading
import dev.bluscope.diagnostics.capability.CapabilityAnalyzer
import dev.bluscope.diagnostics.core.model.BatteryInfo
import dev.bluscope.diagnostics.core.model.DeviceInformation
import dev.bluscope.diagnostics.core.model.DiagnosticFinding
import dev.bluscope.diagnostics.core.model.LinkMetrics
import dev.bluscope.diagnostics.core.model.Metric
import dev.bluscope.diagnostics.core.model.Provenance
import dev.bluscope.diagnostics.core.model.TelemetryValue

/**
 * The complete, flattened dataset behind every export.
 *
 * Building this once and feeding JSON/CSV/PDF from it guarantees the three formats cannot
 * disagree — a real failure mode when each exporter walks the domain model separately.
 * It is also deliberately Android-free, so the exporters' *content* is unit-testable on
 * the JVM even though the PDF renderer is not.
 */
data class ReportData(
    val generatedAtMillis: Long,
    val deviceName: String?,
    val address: String,
    val transports: List<String>,
    val capabilities: List<CapabilityRow>,
    val battery: BatteryRows?,
    val deviceInformation: DeviceInfoRows?,
    val telemetry: List<TelemetryRow>,
    val linkMetrics: MetricsRows,
    val findings: List<FindingRow>,
    val bms: BmsRows?,
    val caveats: List<String>,
) {
    data class CapabilityRow(
        val id: String,
        val label: String,
        val state: String,
        val stateCode: String,
        val detail: String,
        val evidence: String,
    )

    data class BatteryRows(
        val levelPercent: Double?,
        val levelNote: String?,
        val voltageVolts: Double?,
        val currentAmps: Double?,
        val temperatureCelsius: Double?,
        val designCapacityMah: Double?,
        val charging: Boolean?,
        val caseLevelPercent: Double?,
        val caseVendor: String?,
        val caseSource: String?,
    )

    data class DeviceInfoRows(
        val manufacturer: String?,
        val model: String?,
        val serial: String?,
        val hardware: String?,
        val firmware: String?,
        val software: String?,
        val systemId: String?,
        val pnpId: String?,
    )

    data class TelemetryRow(
        val metric: String,
        val value: Double?,
        val unit: String,
        val provenance: String,
        val textValue: String?,
        val note: String?,
    )

    data class MetricsRows(
        val filteredRssiDbm: Double?,
        val rawRssiDbm: Int?,
        val jitterDb: Double?,
        val trendDbPerMinute: Double?,
        val estimatedDistanceMetres: Double?,
        val packetLossPercent: Double?,
        val advertisingIntervalMillis: Long?,
        val connectionIntervalMillis: Double?,
        val theoreticalThroughputKbps: Double?,
        val mtu: Int?,
        val quality: String,
    )

    data class FindingRow(
        val severity: String,
        val category: String,
        val title: String,
        val detail: String,
        val remediation: String?,
        val evidence: Map<String, String>,
    )

    data class BmsRows(
        val protocol: String,
        val support: String,
        val packVoltageVolts: Double?,
        val packCurrentAmps: Double?,
        val stateOfChargePercent: Double?,
        val designCapacityAh: Double?,
        val cycleCount: Int?,
        val cellCount: Int,
        val cellVoltagesVolts: List<Double>,
        val temperaturesCelsius: List<Double>,
        val notes: List<String>,
    )
}

/**
 * Maps the domain model into [ReportData].
 *
 * Pure and dependency-free so it can be exercised by JVM unit tests that assert the three
 * exporters receive identical, correctly-typed data.
 */
object ReportDataMapper {

    fun build(
        address: String,
        deviceName: String?,
        generatedAtMillis: Long,
        transports: List<String>,
        capabilities: List<CapabilityAnalyzer.Capability>,
        battery: BatteryInfo?,
        information: DeviceInformation?,
        telemetry: List<TelemetryValue>,
        metrics: LinkMetrics,
        findings: List<DiagnosticFinding>,
        bms: BmsReading?,
        bmsProtocolLabel: String? = null,
        bmsSupportLabel: String? = null,
        bmsEvidence: List<String> = emptyList(),
    ): ReportData {
        return ReportData(
            generatedAtMillis = generatedAtMillis,
            deviceName = deviceName,
            address = address,
            transports = transports,
            capabilities = capabilities.map {
                ReportData.CapabilityRow(
                    id = it.id,
                    label = it.label,
                    state = it.state.label,
                    stateCode = it.state.name,
                    detail = it.detail,
                    evidence = it.evidence,
                )
            },
            battery = battery?.let {
                ReportData.BatteryRows(
                    levelPercent = it.levelPercent.value,
                    levelNote = it.levelPercent.note,
                    voltageVolts = it.voltage?.value,
                    currentAmps = it.current?.value,
                    temperatureCelsius = it.temperature?.value,
                    designCapacityMah = it.designCapacityMah?.value,
                    charging = it.charging?.value?.let { flag -> flag > 0.5 },
                    caseLevelPercent = it.caseInfo?.levelPercent?.value,
                    caseVendor = it.caseInfo?.vendor,
                    caseSource = it.caseInfo?.source,
                )
            },
            deviceInformation = information?.let {
                ReportData.DeviceInfoRows(
                    manufacturer = it.manufacturer,
                    model = it.model,
                    serial = it.serial,
                    hardware = it.hardware,
                    firmware = it.firmware,
                    software = it.software,
                    systemId = it.systemId,
                    pnpId = it.pnpId,
                )
            },
            telemetry = telemetry.map {
                ReportData.TelemetryRow(
                    metric = it.metric.label,
                    value = it.value,
                    unit = it.unit,
                    provenance = it.provenance.label,
                    textValue = if (it.value == null) it.raw else null,
                    note = it.note,
                )
            },
            linkMetrics = ReportData.MetricsRows(
                filteredRssiDbm = metrics.filteredRssiDbm,
                rawRssiDbm = metrics.rawRssiDbm,
                jitterDb = metrics.rssiStdDevDb,
                trendDbPerMinute = metrics.rssiTrendDbPerMinute,
                estimatedDistanceMetres = metrics.estimatedDistanceMeters,
                packetLossPercent = metrics.packetLossPercent,
                advertisingIntervalMillis = metrics.advertisingIntervalMillis,
                connectionIntervalMillis = metrics.connectionIntervalMillis,
                theoreticalThroughputKbps = metrics.theoreticalThroughputKbps,
                mtu = metrics.mtu,
                quality = metrics.quality.label,
            ),
            findings = findings.sortedWith(DiagnosticFinding::bySeverityDescending).map {
                ReportData.FindingRow(
                    severity = it.severity.label,
                    category = it.category.label,
                    title = it.title,
                    detail = it.detail,
                    remediation = it.remediation,
                    evidence = it.evidence,
                )
            },
            bms = bms?.let {
                ReportData.BmsRows(
                    protocol = bmsProtocolLabel ?: it.protocol.displayName,
                    support = bmsSupportLabel ?: it.protocol.support.name,
                    packVoltageVolts = it.packVoltageVolts,
                    packCurrentAmps = it.packCurrentAmps,
                    stateOfChargePercent = it.stateOfChargePercent,
                    designCapacityAh = it.designCapacityAh,
                    cycleCount = it.cycleCount,
                    cellCount = it.cellCount,
                    cellVoltagesVolts = it.cellVoltagesVolts,
                    temperaturesCelsius = it.temperaturesCelsius,
                    notes = it.decodeNotes + bmsEvidence,
                )
            } ?: bmsProtocolLabel?.let {
                // Protocol identified but not decoded: still worth reporting, with no numbers.
                ReportData.BmsRows(
                    protocol = it,
                    support = bmsSupportLabel ?: "RECOGNISED",
                    packVoltageVolts = null,
                    packCurrentAmps = null,
                    stateOfChargePercent = null,
                    designCapacityAh = null,
                    cycleCount = null,
                    cellCount = 0,
                    cellVoltagesVolts = emptyList(),
                    temperaturesCelsius = emptyList(),
                    notes = bmsEvidence,
                )
            },
            caveats = standardCaveats(),
        )
    }

    /**
     * Stated in every export, in every format. These are not boilerplate: each one
     * corresponds to a real way the numbers can be misread.
     */
    fun standardCaveats(): List<String> = listOf(
        "Distance is derived from RSSI via a log-distance path-loss model and is an " +
            "estimate, not a measurement.",
        "Throughput figures are theoretical ceilings assuming no retransmissions.",
        "Battery voltage, current, temperature and capacity are reported only when a " +
            "device actually exposes them. They are never inferred from battery percentage.",
        "Case/earbud battery levels are reported only for vendor payload formats BlueScope " +
            "implements; otherwise they are reported as unavailable.",
        "Capabilities marked unverified have not been confirmed against the device.",
        "All readings carry a provenance label: measured, advertised, estimated or inferred.",
    )

    /** Convenience for the exporters' unit tests. */
    fun provenanceOf(value: TelemetryValue): Provenance = value.provenance

    fun metricLabel(metric: Metric): String = metric.label
}
