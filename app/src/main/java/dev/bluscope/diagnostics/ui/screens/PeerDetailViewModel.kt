package dev.bluscope.diagnostics.ui.screens

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.bluscope.diagnostics.core.model.DiagnosticFinding
import dev.bluscope.diagnostics.core.model.LinkMetrics
import dev.bluscope.diagnostics.core.model.RssiSample
import dev.bluscope.diagnostics.core.model.Severity
import dev.bluscope.diagnostics.core.signal.LinkAnalyzer
import dev.bluscope.diagnostics.data.SessionRecorder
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
    val error: String? = null,
) {
    val worstSeverity: Severity
        get() = findings.maxByOrNull { it.severity.rank }?.severity ?: Severity.INFO
}

@HiltViewModel
class PeerDetailViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val recorder: SessionRecorder,
    private val analyzer: LinkAnalyzer,
) : ViewModel() {

    private val peerId: Long = savedStateHandle.get<Long>("peerId") ?: -1L

    private val _state = MutableStateFlow(PeerDetailUiState())
    val state: StateFlow<PeerDetailUiState> = _state.asStateFlow()

    /** The last rendered report, kept so sharing cannot re-derive a different verdict. */
    private var lastReport: dev.bluscope.diagnostics.core.model.DiagnosticReport? = null

    /** Plain-text report for the system share sheet; null until analysis has run. */
    fun buildShareText(): String? = lastReport?.let {
        dev.bluscope.diagnostics.core.model.ReportFormatter.format(it, _state.value.displayName)
    }

    init {
        load()
        // Re-analyze on a cadence so the detail screen tracks the live session.
        viewModelScope.launch {
            while (true) {
                kotlinx.coroutines.delay(REFRESH_MILLIS)
                load(showLoading = false)
            }
        }
    }

    private fun load(showLoading: Boolean = true) {
        if (peerId < 0) {
            _state.value = PeerDetailUiState(loading = false, error = "Unknown peer")
            return
        }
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
                Triple(peer, analysis, samples)
            }.onSuccess { (peer, analysis, samples) ->
                lastReport = analysis.toReport(peer.key, System.currentTimeMillis())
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
                        error = null,
                    )
                }
            }.onFailure { error ->
                _state.update { it.copy(loading = false, error = error.message) }
            }
        }
    }

    companion object {
        const val REFRESH_MILLIS = 1_500L
    }
}
