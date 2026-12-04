package dev.bluscope.diagnostics.data

import dev.bluscope.diagnostics.bluetooth.BluetoothRadio
import dev.bluscope.diagnostics.bluetooth.ScanMode
import dev.bluscope.diagnostics.bluetooth.ScanObservation
import dev.bluscope.diagnostics.bluetooth.expectedDutyCycle
import dev.bluscope.diagnostics.core.model.PeerKey
import dev.bluscope.diagnostics.core.model.Transport
import dev.bluscope.diagnostics.di.ApplicationScope
import dev.bluscope.diagnostics.simulation.SimulatedRadio
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Orchestrates a live scan.
 *
 * Responsibilities kept deliberately narrow:
 *  - own the buffer of "peer → samples since last flush"
 *  - decide *when* to persist (fixed cadence, not per advertisement)
 *  - expose a hot [liveObservations] stream for charts that need every frame
 *
 * The hot stream uses a small replay buffer with DROP_OLDEST because a chart that
 * cannot keep up should skip frames, not stall the scanner.
 */
@Singleton
class ScanCoordinator @Inject constructor(
    private val radio: BluetoothRadio,
    private val simulationRadio: SimulatedRadio,
    private val recorder: SessionRecorder,
    private val settings: SettingsRepository,
    @ApplicationScope private val scope: CoroutineScope,
) {
    private val _status = MutableStateFlow<ScanStatus>(ScanStatus.Idle)
    val status: StateFlow<ScanStatus> = _status.asStateFlow()

    private val _liveObservations = MutableSharedFlow<ScanObservation>(
        replay = 0,
        extraBufferCapacity = 256,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val liveObservations: SharedFlow<ScanObservation> = _liveObservations.asSharedFlow()

    private var scanJob: Job? = null
    private var flushJob: Job? = null
    private val buffer = mutableMapOf<String, PeerBatch>()

    /** Last known scan duty cycle, threaded into the loss estimator via the recorder. */
    var dutyCycle: Double = 1.0
        private set

    val currentSessionId: Long? get() = (_status.value as? ScanStatus.Running)?.sessionId

    /**
     * Starts a scan. If one is already running the call is a no-op, which is what the
     * UI needs when the screen is recreated during rotation.
     */
    fun start(mode: ScanMode, label: String = mode.label): Boolean {
        if (scanJob?.isActive == true) return false

        _status.value = ScanStatus.Starting(mode)
        scanJob = scope.launch {
            val sessionId = recorder.startSession(label, System.currentTimeMillis())
            _status.value = ScanStatus.Running(sessionId, mode, startedAtMillis = System.currentTimeMillis())

            flushJob = launch { flushLoop(sessionId) }

            val simulation = settings.simulationMode.first()
            val activeRadio: BluetoothRadio = if (simulation) simulationRadio else radio
            // Both radios honour the profile's listen window, so the duty cycle is a
            // property of the scan mode, not of which radio is driving it.
            dutyCycle = mode.expectedDutyCycle()

            try {
                activeRadio.scan(mode).collect { observation ->
                    accumulate(observation)
                    _liveObservations.tryEmit(observation)
                }
                _status.value = ScanStatus.Finished(
                    sessionId = sessionId,
                    reason = "Scan stream completed",
                )
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _status.value = ScanStatus.Failed(error.message ?: "Scan failed")
            } finally {
                flushJob?.cancel()
                flush(sessionId)
                recorder.endSession(sessionId, System.currentTimeMillis())
            }
        }
        return true
    }

    fun stop() {
        scanJob?.cancel()
        scanJob = null
    }

    private suspend fun flushLoop(sessionId: Long) {
        while (true) {
            delay(SessionRecorder.FLUSH_INTERVAL_MILLIS)
            flush(sessionId)
        }
    }

    private suspend fun flush(sessionId: Long) {
        val batch = synchronized(buffer) {
            if (buffer.isEmpty()) return
            val copy = buffer.toMap()
            buffer.clear()
            copy
        }
        runCatching { recorder.persistBatch(sessionId, batch, dutyCycle) }
    }

    private fun accumulate(observation: ScanObservation) {
        val key = PeerKey.of(
            address = observation.address,
            name = observation.name,
            addressIsResolvable = observation.addressIsResolvable,
        )
        synchronized(buffer) {
            val existing = buffer[key.canonical]
            if (existing == null) {
                buffer[key.canonical] = PeerBatch(
                    address = observation.address,
                    name = observation.name,
                    transport = observation.transport,
                    firstSeenMillis = observation.timestampMillis,
                    lastSeenMillis = observation.timestampMillis,
                    txPowerDbm = observation.txPowerDbm,
                    manufacturerName = observation.manufacturerName,
                ).apply { add(observation) }
            } else {
                existing.add(observation)
            }
        }
    }

    /** Visible for tests: how many peers are buffered but not yet written. */
    internal fun bufferedPeerCount(): Int = synchronized(buffer) { buffer.size }

    /** Seeds the buffer directly — the simulation mode uses this instead of a radio. */
    internal fun injectForTest(observation: ScanObservation) {
        accumulate(observation)
    }

    internal fun transportOf(batch: PeerBatch): Transport = batch.transport
}

sealed interface ScanStatus {
    data object Idle : ScanStatus
    data class Starting(val mode: ScanMode) : ScanStatus
    data class Running(
        val sessionId: Long,
        val mode: ScanMode,
        val startedAtMillis: Long,
    ) : ScanStatus

    data class Finished(val sessionId: Long, val reason: String) : ScanStatus
    data class Failed(val reason: String) : ScanStatus
}
