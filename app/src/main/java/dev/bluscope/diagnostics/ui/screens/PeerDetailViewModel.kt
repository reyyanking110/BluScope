package dev.bluscope.diagnostics.ui.screens

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.bluscope.diagnostics.bms.BmsReading
import dev.bluscope.diagnostics.capability.CapabilityAnalyzer
import dev.bluscope.diagnostics.core.model.DeviceInformation
import dev.bluscope.diagnostics.core.model.DiagnosticFinding
import dev.bluscope.diagnostics.core.model.LinkMetrics
import dev.bluscope.diagnostics.core.model.RssiSample
import dev.bluscope.diagnostics.core.model.Severity
import dev.bluscope.diagnostics.core.model.TelemetryValue
import dev.bluscope.diagnostics.core.signal.LinkAnalyzer
import dev.bluscope.diagnostics.data.DeviceProfileAssembler
import dev.bluscope.diagnostics.data.SessionRecorder
import dev.bluscope.diagnostics.export.ExportService
import dev.bluscope.diagnostics.export.ReportData
import dev.bluscope.diagnostics.export.ReportDataMapper
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class PeerDetailUiState(
    val loading: Boolean = true,
    val displayName: String? = null,
    val address: String = "",
    val transport: String = "",
    val samples: List<RssiSample> = emptyList(),
    val metrics: LinkMetrics = LinkMetrics(),
    val findings: List<DiagnosticFinding> = emptyList(),
    val distanceBandMeters: ClosedFloatingPointRange<Double>? = null,
    /** Device Information Service contents, when the device exposes it. */
    val deviceInformation: DeviceInformation? = null,
    /** Battery/telemetry values that were actually obtained, with provenance. */
    val telemetry: List<TelemetryValue> = emptyList(),
    val batteryInfo: dev.bluscope.diagnostics.core.model.BatteryInfo? = null,
    val batteryPercent: Double? = null,
    val batteryVoltage: Double? = null,
    val batteryTemperature: Double? = null,
    val casePercent: Double? = null,
    val caseVendor: String? = null,
    /** Capability verdicts, one per analysable capability. */
    val capabilities: List<CapabilityAnalyzer.Capability> = emptyList(),
    val bms: BmsReading? = null,
    val bmsProtocolLabel: String? = null,
    val bmsSupportLabel: String? = null,
    val vendorNotes: List<String> = emptyList(),
    val exportMessage: String? = null,
    val exportInProgress: Boolean = false,
    val error: String? = null,
) {
    val worstSeverity: Severity
        get() = findings.maxByOrNull { it.severity.rank }?.severity ?: Severity.INFO

    /** True when nothing beyond link metrics is available for this device. */
    val hasNoDeviceTelemetry: Boolean
        get() = telemetry.isEmpty() && deviceInformation == null && bms == null
}

@HiltViewModel
class PeerDetailViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val recorder: SessionRecorder,
    private val analyzer: LinkAnalyzer,
    private val assembler: DeviceProfileAssembler,
    private val exportService: ExportService,
) : ViewModel() {

    private val peerId: Long = savedStateHandle.get<Long>("peerId") ?: -1L

    private val _state = MutableStateFlow(PeerDetailUiState())
    val state: StateFlow<PeerDetailUiState> = _state.asStateFlow()

    /** The last rendered report, kept so sharing cannot re-derive a different verdict. */
    private var lastReportData: ReportData? = null

    /** Plain-text report, kept for the legacy share action and for copy-to-clipboard. */
    private var lastReport: dev.bluscope.diagnostics.core.model.DiagnosticReport? = null

    init {
        refresh()
    }

    /** Manual refresh; the screen calls this rather than polling on a timer. */
    fun refresh(showLoading: Boolean = true) {
        if (peerId < 0) {
            _state.value = PeerDetailUiState(loading = false, error = "Unknown peer")
            return
        }
        if (showLoading) _state.update { it.copy(loading = true) }
        viewModelScope.launch {
            runCatching {
                val peer = recorder.peerById(peerId) ?: error("Peer no longer stored")
                val samples = recorder.peerHistory(peerId)
                val observation = dev.bluscope.diagnostics.core.model.DeviceObservation(
                    key = dev.bluscope.diagnostics.core.model.PeerKey(peer.address, peer.displayName),
                    displayName = peer.displayName,
                    transport = runCatching {
                        dev.bluscope.diagnostics.core.model.Transport.valueOf(peer.transport)
                    }.getOrDefault(dev.bluscope.diagnostics.core.model.Transport.LE),
                    firstSeenMillis = peer.firstSeenMillis,
                    lastSeenMillis = peer.lastSeenMillis,
                    samples = samples,
                    txPowerDbm = peer.txPowerDbm,
                    manufacturerName = peer.manufacturerName,
                )
                val analysis = analyzer.analyze(observation)

                // Assemble the device profile from whatever the collector stored. With no
                // stored GATT session this yields "unverified" capabilities rather than
                // invented ones, which is the correct answer for a scan-only peer.
                val profileOutput = assembler.assemble(
                    key = observation.key,
                    name = peer.displayName,
                    advertisedServiceUuids = emptyList(),
                    gatt = null,
                    collectedAtMillis = peer.lastSeenMillis,
                )

                AnalysisBundle(peer, samples, analysis, profileOutput)
            }.onSuccess { bundle ->
                val (peer, samples, analysis, profileOutput) = bundle
                val profile = profileOutput.profile

                lastReport = analysis.toReport(
                    dev.bluscope.diagnostics.core.model.PeerKey(peer.address, peer.displayName),
                    System.currentTimeMillis(),
                )
                lastReportData = ReportDataMapper.build(
                    address = peer.address,
                    deviceName = peer.displayName,
                    generatedAtMillis = System.currentTimeMillis(),
                    transports = assembler.transportLabels(profile),
                    capabilities = profileOutput.capability.capabilities,
                    battery = profile.battery,
                    information = profile.information.takeIf { !it.isEmpty },
                    telemetry = profile.telemetry,
                    metrics = analysis.metrics,
                    findings = analysis.findings,
                    bms = profileOutput.bms,
                    bmsProtocolLabel = profileOutput.capability.bmsProtocol
                        .takeIf { it != dev.bluscope.diagnostics.bms.BmsProtocol.UNKNOWN }
                        ?.displayName,
                    bmsSupportLabel = profileOutput.capability.bmsProtocol.support.name,
                    bmsEvidence = profileOutput.capability.bmsEvidence,
                )

                _state.update {
                    it.copy(
                        loading = false,
                        displayName = peer.displayName,
                        address = peer.address,
                        transport = peer.transport,
                        samples = samples,
                        metrics = analysis.metrics,
                        findings = analysis.findings.sortedWith(DiagnosticFinding::bySeverityDescending),
                        distanceBandMeters = analysis.distanceBandMeters,
                        deviceInformation = profile.information.takeIf { info -> !info.isEmpty },
                        telemetry = profile.telemetry.filter { row -> row.isAvailable || !row.raw.isNullOrBlank() },
                        batteryInfo = profile.battery,
                        batteryPercent = profile.battery?.levelPercent?.value,
                        batteryVoltage = profile.battery?.voltage?.value,
                        batteryTemperature = profile.battery?.temperature?.value,
                        casePercent = profile.battery?.caseInfo?.levelPercent?.value,
                        caseVendor = profile.battery?.caseInfo?.vendor,
                        capabilities = profileOutput.capability.capabilities,
                        bms = profileOutput.bms,
                        bmsProtocolLabel = profileOutput.capability.bmsProtocol
                            .takeIf { protocol -> protocol != dev.bluscope.diagnostics.bms.BmsProtocol.UNKNOWN }
                            ?.displayName,
                        bmsSupportLabel = profileOutput.capability.bmsProtocol.support.name,
                        vendorNotes = profileOutput.vendorNotes,
                        error = null,
                    )
                }
            }.onFailure { error ->
                _state.update { it.copy(loading = false, error = error.message) }
            }
        }
    }

    /** Plain-text report for the system share sheet; null until analysis has run. */
    fun buildShareText(): String? = lastReport?.let {
        dev.bluscope.diagnostics.core.model.ReportFormatter.format(it, _state.value.displayName)
    }

    /** Exports in the requested format and reports the resulting intent for the UI to fire. */
    fun export(format: ExportService.Format, onReady: (android.content.Intent) -> Unit) {
        val data = lastReportData ?: run {
            _state.update { it.copy(exportMessage = "Nothing to export yet") }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(exportInProgress = true, exportMessage = null) }
            runCatching {
                val exported = exportService.export(data, format)
                exportService.pruneOldExports()
                exported
            }.onSuccess { exported ->
                _state.update {
                    it.copy(
                        exportInProgress = false,
                        exportMessage = "${exported.format.label} written (${exported.byteCount} bytes)",
                    )
                }
                onReady(exportService.shareIntent(exported))
            }.onFailure { error ->
                _state.update {
                    it.copy(
                        exportInProgress = false,
                        exportMessage = "Export failed: ${error.message}",
                    )
                }
            }
        }
    }

    fun clearExportMessage() {
        _state.update { it.copy(exportMessage = null) }
    }

    private data class AnalysisBundle(
        val peer: dev.bluscope.diagnostics.data.db.PeerEntity,
        val samples: List<RssiSample>,
        val analysis: dev.bluscope.diagnostics.core.signal.LinkAnalyzer.Analysis,
        val profileOutput: DeviceProfileAssembler.Output,
    )
}
