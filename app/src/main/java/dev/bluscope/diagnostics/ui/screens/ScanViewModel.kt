package dev.bluscope.diagnostics.ui.screens

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.bluscope.diagnostics.bluetooth.BluetoothRadio
import dev.bluscope.diagnostics.bluetooth.RadioState
import dev.bluscope.diagnostics.bluetooth.ScanMode
import dev.bluscope.diagnostics.bluetooth.ScanObservation
import dev.bluscope.diagnostics.data.ScanCoordinator
import dev.bluscope.diagnostics.data.ScanStatus
import dev.bluscope.diagnostics.data.SessionRecorder
import dev.bluscope.diagnostics.data.SettingsRepository
import dev.bluscope.diagnostics.data.db.PeerSummary
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class ScanUiState(
    val radioState: RadioState = RadioState.UNKNOWN,
    val status: ScanStatus = ScanStatus.Idle,
    val peers: List<PeerSummary> = emptyList(),
    val scanMode: ScanMode = ScanMode.BALANCED,
    val latestObservation: ScanObservation? = null,
    val simulation: Boolean = false,
) {
    val isScanning: Boolean get() = status is ScanStatus.Running || status is ScanStatus.Starting
    val sessionId: Long? get() = (status as? ScanStatus.Running)?.sessionId
}

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class ScanViewModel @Inject constructor(
    private val radio: BluetoothRadio,
    private val coordinator: ScanCoordinator,
    // Peers are queried from the repository; the coordinator owns scanning, not storage.
    private val recorder: SessionRecorder,
    private val settings: SettingsRepository,
) : ViewModel() {

    private val _latest = MutableStateFlow<ScanObservation?>(null)

    /** Peers for the active session; re-subscribes whenever the session changes. */
    private val peersFlow = coordinator.status.flatMapLatest { status ->
        when (status) {
            is ScanStatus.Running -> recorder.observePeers(status.sessionId)
            else -> flowOf(emptyList())
        }
    }

    /** Throttled "latest frame" signal; combining it keeps the header live without
     *  rebuilding the whole list on every advertisement. */
    private val latestTicker = _latest.sample(LATEST_FRAME_TICK_MILLIS)

    /**
     * kotlinx.coroutines provides typed `combine` overloads for 2..5 flows only; at six the
     * compiler falls back to the vararg overload, whose `transform` receives an
     * `Array<T>` and cannot be destructured. So the first three flows are combined into a
     * tuple and the remaining three with a second typed call.
     */
    private data class HeaderSnapshot(
        val radioState: RadioState,
        val status: ScanStatus,
        val peers: List<PeerSummary>,
    )

    private val headerFlow: Flow<HeaderSnapshot> = combine(
        radio.state,
        coordinator.status,
        peersFlow,
    ) { radioState, status, peers -> HeaderSnapshot(radioState, status, peers) }

    val uiState: StateFlow<ScanUiState> = combine(
        headerFlow,
        settings.simulationMode,
        settings.scanModeName,
        latestTicker,
    ) { header, simulation, modeName, latest ->
        ScanUiState(
            radioState = header.radioState,
            status = header.status,
            peers = header.peers,
            scanMode = runCatching { ScanMode.valueOf(modeName) }.getOrDefault(ScanMode.BALANCED),
            latestObservation = latest,
            simulation = simulation,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = ScanUiState(),
    )

    init {
        // Drive the "latest frame" ticker off the hot stream so the header shows live rate.
        viewModelScope.launch {
            coordinator.liveObservations.collect { _latest.value = it }
        }
    }

    fun toggleScan() {
        if (uiState.value.isScanning) {
            coordinator.stop()
        } else {
            coordinator.start(uiState.value.scanMode)
        }
    }

    fun setScanMode(mode: ScanMode) {
        viewModelScope.launch { settings.setScanMode(mode.name) }
    }

    fun setSimulation(enabled: Boolean) {
        viewModelScope.launch { settings.setSimulationMode(enabled) }
    }

    override fun onCleared() {
        coordinator.stop()
        super.onCleared()
    }

    private companion object {
        /** 250 ms is fast enough to feel live and slow enough not to thrash the UI. */
        const val LATEST_FRAME_TICK_MILLIS = 250L
    }
}
