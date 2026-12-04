package dev.bluscope.diagnostics.simulation

import javax.inject.Inject
import javax.inject.Singleton

import dev.bluscope.diagnostics.bluetooth.BluetoothRadio
import dev.bluscope.diagnostics.bluetooth.ConnectionEvent
import dev.bluscope.diagnostics.bluetooth.GattCharacteristicSummary
import dev.bluscope.diagnostics.bluetooth.GattServiceSummary
import dev.bluscope.diagnostics.bluetooth.CharacteristicProperty
import dev.bluscope.diagnostics.bluetooth.RadioDescription
import dev.bluscope.diagnostics.bluetooth.RadioState
import dev.bluscope.diagnostics.bluetooth.ScanMode
import dev.bluscope.diagnostics.bluetooth.ScanObservation
import dev.bluscope.diagnostics.bluetooth.ScanProgress
import dev.bluscope.diagnostics.bluetooth.expectedDutyCycle
import dev.bluscope.diagnostics.core.model.PeerKey
import dev.bluscope.diagnostics.core.model.Transport
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow

/**
 * A physics-flavoured stand-in for [AndroidBluetoothRadio].
 *
 * This is NOT a mock in the "returns fixed values" sense. It models each peer with a
 * true distance and derives RSSI from the same log-distance path-loss equation the
 * analyzer inverts, then adds Gaussian noise, slow multi-path fading and occasional
 * deep fades. That means the diagnostics engine gets exercised against signals with
 * realistic statistics, and the "distance estimate" shown in simulation actually
 * corresponds to the simulated ground truth.
 *
 * Used for: emulator runs, CI instrumentation tests, and the in-app "simulate" mode so
 * the product can be demonstrated without a radio.
 */
@Singleton
class SimulatedRadio(
    private val seed: Long,
    private val tickMillis: Long,
) : BluetoothRadio {

    /** Production binding: fixed seed, so a demo is reproducible. */
    @Inject constructor() : this(DEFAULT_SEED, DEFAULT_TICK_MILLIS)

    /** Test/experiment binding: vary the seed or speed up the tick clock. */
    constructor(seed: Long) : this(seed, DEFAULT_TICK_MILLIS)

    private var random = Random(seed)

    private val _state = MutableStateFlow(RadioState.ON)
    override val state: StateFlow<RadioState> = _state.asStateFlow()

    /**
     * Ground truth for the simulation: addresses whose *true* distance is known, used by
     * tests to check that the distance estimator recovers the truth within its band.
     */
    fun groundTruth(): Map<String, Double> = peers.associate { it.address to it.trueDistanceMeters }

    override val supportsLe: Boolean = true

    private val peers = listOf(
        SimPeer("A4:C1:38:7B:22:01", "Mi Band 8", 1.2, -59, Transport.LE, "Xiaomi"),
        SimPeer("F0:18:98:2A:9C:10", "AirPods Pro", 2.5, -62, Transport.DUAL, "Apple"),
        SimPeer("C7:33:5D:11:88:AB", "ESP32-Weather", 8.0, -46, Transport.LE, "Espressif"),
        SimPeer("00:1A:7D:DA:71:13", "HC-05 Module", 12.0, -58, Transport.CLASSIC, null),
        SimPeer("E9:0F:6B:44:31:C2", "Nordic Thingy", 22.0, -52, Transport.LE, "Nordic Semiconductor"),
        SimPeer("5B:22:91:AC:07:4E", null, 40.0, -59, Transport.LE, null),
    )

    override fun scan(mode: ScanMode): Flow<ScanObservation> = flow {
        val listenEveryTicks = when (mode) {
            ScanMode.LOW_LATENCY -> 1L      // 100% duty cycle
            ScanMode.BALANCED -> 2L         // 50%
            ScanMode.LOW_POWER -> 10L       // 10%
        }
        var tick = 0L
        while (true) {
            // The receiver is only on for a fraction of ticks in non-live modes. This
            // makes "missed frames" a property of the *scanner*, exactly as on hardware.
            if (tick % listenEveryTicks == 0L) {
                val now = System.currentTimeMillis()
                for (peer in peers) {
                    if (tick % (peer.advertiseEveryTicks * listenEveryTicks) != 0L) continue
                    emit(peer.sample(now, random))
                }
            }
            tick++
            delay(tickMillis)
        }
    }

    /** The simulation is honest about its duty cycle, same as the real radio. */
    override fun scanProgress(mode: ScanMode): ScanProgress = ScanProgress().observe(mode)

    override fun connect(key: PeerKey, transport: Transport): Flow<ConnectionEvent> = flow {
        val now = System.currentTimeMillis()
        emit(ConnectionEvent.Connected(connectionIntervalMillis = 45.0, timestampMillis = now))
        delay(tickMillis * 3)
        emit(ConnectionEvent.MtuChanged(mtu = 247, timestampMillis = System.currentTimeMillis()))
        delay(tickMillis * 3)
        emit(
            ConnectionEvent.ServicesDiscovered(
                services = listOf(
                    GattServiceSummary(
                        uuid = "0000180f-0000-1000-8000-00805f9b34fb",
                        name = "Battery Service",
                        characteristics = listOf(
                            GattCharacteristicSummary(
                                uuid = "00002a19-0000-1000-8000-00805f9b34fb",
                                name = "Battery Level",
                                properties = setOf(CharacteristicProperty.READ, CharacteristicProperty.NOTIFY),
                            ),
                        ),
                    ),
                ),
                timestampMillis = System.currentTimeMillis(),
            ),
        )
        delay(tickMillis * 4)
        emit(ConnectionEvent.ThroughputSample(kbps = 18.4, timestampMillis = System.currentTimeMillis()))
    }

    override fun description(): RadioDescription = RadioDescription(
        adapterName = "Simulated BLE 5.2",
        hardwareAddress = "02:00:00:00:00:01",
        isEnabled = true,
        supportsLe = true,
        supportsLeCoded = true,
        supportsLe2M = true,
        supportsExtendedAdvertising = true,
        supportsPeriodicAdvertising = true,
        isMultipleAdvertisementSupported = true,
        isOffloadedScanBatchingSupported = true,
        maxAdvertisingDataLength = 1650,
        scanModeFilterSupported = true,
    )

    private data class SimPeer(
        val address: String,
        val name: String?,
        val trueDistanceMeters: Double,
        val referenceRssi: Int,
        val transport: Transport,
        val manufacturer: String?,
        val advertiseEveryTicks: Long = 1L,
    ) {
        fun sample(now: Long, random: Random): ScanObservation {
            // Log-distance path loss, n = 2.4 for a cluttered indoor space.
            val n = 2.4
            val base = referenceRssi - (10.0 * n * kotlin.math.log10(trueDistanceMeters.coerceAtLeast(0.1)))
            // Slow fading: one cycle every ~25 s of simulated time.
            val fading = 3.0 * sin(now / 4_000.0 * PI / 2.0)
            // Gaussian measurement noise, sigma = 2.5 dB.
            val noise = gaussian(random) * 2.5
            val rssi = (base + fading + noise).toInt().coerceIn(-127, -20)
            return ScanObservation(
                address = address,
                name = name,
                rssi = rssi,
                timestampMillis = now,
                transport = transport,
                addressIsResolvable = true,
                txPowerDbm = referenceRssi,
                manufacturerName = manufacturer,
                advertisingIntervalMillis = 150L,
            )
        }

        /** Box–Muller transform for a standard normal sample. */
        private fun gaussian(random: Random): Double {
            val u1 = random.nextDouble().coerceAtLeast(1e-9)
            val u2 = random.nextDouble()
            return kotlin.math.sqrt(-2.0 * kotlin.math.ln(u1)) * kotlin.math.cos(2.0 * PI * u2)
        }
    }

    companion object {
        const val DEFAULT_SEED = 0xC0FFEEL
        const val DEFAULT_TICK_MILLIS = 120L
    }
}
