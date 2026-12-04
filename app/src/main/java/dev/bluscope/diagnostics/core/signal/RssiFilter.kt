package dev.bluscope.diagnostics.core.signal

import dev.bluscope.diagnostics.core.model.RssiSample
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Streaming RSSI smoother.
 *
 * BLE RSSI is notoriously noisy: a stationary device can swing 10 dB between
 * consecutive advertisements. We keep three views of the same stream because they
 * answer different questions:
 *
 *  - [current] (EMA)     : "where is the link right now?" — low lag, still smooth.
 *  - [median]            : "is this spike real?"      — rejects impulse outliers.
 *  - [stdDev]            : "how jittery is the room?" — a congestion/interference proxy.
 *
 * The class is deliberately allocation-light and single-threaded; the owner
 * ([dev.bluscope.diagnostics.core.signal.LinkAnalyzer]) confines it to one coroutine.
 *
 * @param alpha EMA weight for a new sample. 0.2 ≈ ~5-sample time constant.
 * @param windowSize number of recent samples retained for the median / std-dev window.
 */
class RssiFilter(
    private val alpha: Double = DEFAULT_ALPHA,
    private val windowSize: Int = DEFAULT_WINDOW,
) {
    init {
        require(alpha in 0.0..1.0) { "alpha must be within [0,1], was $alpha" }
        require(windowSize >= 3) { "windowSize must be >= 3, was $windowSize" }
    }

    private val window = ArrayDeque<Int>(windowSize)
    private var ema: Double? = null
    private var samplesSeen: Long = 0L

    /** Exponentially smoothed RSSI in dBm, or null before the first sample. */
    val current: Double?
        get() = ema

    /** Number of samples pushed through the filter. */
    val count: Long
        get() = samplesSeen

    /** True once enough data exists for the derived statistics to mean anything. */
    val hasUsableStatistics: Boolean
        get() = window.size >= MIN_STATS_SAMPLES

    /** Median of the retained window — robust against single-frame spikes. */
    val median: Double?
        get() {
            if (window.isEmpty()) return null
            val sorted = window.sorted()
            val mid = sorted.size / 2
            return if (sorted.size % 2 == 1) {
                sorted[mid].toDouble()
            } else {
                (sorted[mid - 1] + sorted[mid]) / 2.0
            }
        }

    /** Sample standard deviation (n-1) of the window, in dB. Null below 2 samples. */
    val stdDev: Double?
        get() {
            if (window.size < 2) return null
            val mean = window.average()
            val variance = window.sumOf { (it - mean) * (it - mean) } / (window.size - 1)
            return sqrt(variance)
        }

    /**
     * Feeds one sample and returns the smoothed value.
     *
     * Spike rejection: if the new reading differs from the running median by more than
     * [OUTLIER_DB] *and* the window is already populated, the value is blended at a
     * reduced weight instead of being trusted outright. This keeps a genuine fast fade
     * visible (it will still pull the EMA over a few frames) while preventing a single
     * corrupted frame from moving the needle.
     */
    fun push(sample: RssiSample): Double = push(sample.rssi)

    fun push(rssi: Int): Double {
        require(rssi in -127..20) { "RSSI out of physical range: $rssi" }
        samplesSeen++

        val medianBefore = median
        val suspectedOutlier = medianBefore != null &&
            window.size >= MIN_STATS_SAMPLES &&
            abs(rssi - medianBefore) > OUTLIER_DB

        val effectiveAlpha = if (suspectedOutlier) alpha * OUTLIER_DAMPING else alpha
        val previous = ema
        val next = if (previous == null) rssi.toDouble() else previous + effectiveAlpha * (rssi - previous)
        ema = next

        window.addLast(rssi)
        while (window.size > windowSize) window.removeFirst()

        return next
    }

    /** Forget everything. Used when a peer's session is disposed. */
    fun reset() {
        window.clear()
        ema = null
        samplesSeen = 0
    }

    companion object {
        const val DEFAULT_ALPHA = 0.25
        const val DEFAULT_WINDOW = 15
        const val MIN_STATS_SAMPLES = 4
        const val OUTLIER_DB = 15.0
        const val OUTLIER_DAMPING = 0.25
    }
}
