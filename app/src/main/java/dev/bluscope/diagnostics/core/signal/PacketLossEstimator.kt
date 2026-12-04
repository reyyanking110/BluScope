package dev.bluscope.diagnostics.core.signal

import dev.bluscope.diagnostics.core.model.RssiSample

/**
 * Estimates missed advertisements from the observed inter-arrival times.
 *
 * The idea is simple and honest: if a peer advertises every 100 ms, then over a
 * 10 s observation we *expect* ~100 frames. Any shortfall is either loss (RF) or
 * missed reception (scanner duty cycle), and both are real operational facts.
 *
 * Caveat handling — this matters more than the arithmetic. A passive scan with a
 * low duty cycle drops frames by design, so we only attribute loss to the RF link
 * when [scanDutyCycle] is high. Below [MIN_ATTRIBUTABLE_DUTY] the estimate is
 * reported with the caveat that the scanner itself is the likely culprit.
 */
class PacketLossEstimator(
    private val minObservations: Int = 8,
) {
    data class Result(
        val lossPercent: Double,
        val expectedFrames: Double,
        val observedFrames: Int,
        val attributableToRadio: Boolean,
        val caveat: String? = null,
    )

    /**
     * @param samples observations inside the window, ordered by time.
     * @param advertisingIntervalMillis peer's advertised interval, if known. When null
     *        we fall back to the median observed gap, which detects *bursty* loss but
     *        cannot detect steady-state loss.
     * @param scanDutyCycle fraction of wall time the scanner was actually listening (0..1).
     */
    fun estimate(
        samples: List<RssiSample>,
        advertisingIntervalMillis: Long?,
        scanDutyCycle: Double = 1.0,
    ): Result? {
        if (samples.size < minObservations) return null
        val windowMillis = (samples.last().timestampMillis - samples.first().timestampMillis).toDouble()
        if (windowMillis <= 0.0) return null

        val duty = scanDutyCycle.coerceIn(0.05, 1.0)
        // Unify to Double up front: mixing Long? and Double? here produces a
        // comparable-but-not-numeric union type that will not compile.
        val interval: Double = advertisingIntervalMillis?.toDouble()
            ?: medianGap(samples)?.coerceAtLeast(MIN_INTERVAL_MILLIS.toDouble())
            ?: return null

        val expected = (windowMillis / interval) * duty
        if (expected < minObservations) return null

        val observed = samples.size
        val loss = ((expected - observed) / expected * 100.0).coerceIn(0.0, 100.0)
        val attributable = duty >= MIN_ATTRIBUTABLE_DUTY

        val caveat = when {
            attributable -> null
            else -> "Scanner duty cycle is ${(duty * 100).toInt()}% — most of this shortfall " +
                "is the phone not listening, not the radio link."
        }

        return Result(
            lossPercent = loss,
            expectedFrames = expected,
            observedFrames = observed,
            attributableToRadio = attributable,
            caveat = caveat,
        )
    }

    /** Median inter-arrival gap in ms; used as the fallback interval basis. */
    private fun medianGap(samples: List<RssiSample>): Double? {
        if (samples.size < 2) return null
        val gaps = samples.zipWithNext { a, b -> (b.timestampMillis - a.timestampMillis).toDouble() }
            .filter { it > 0.0 }
        if (gaps.isEmpty()) return null
        val sorted = gaps.sorted()
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 1) sorted[mid] else (sorted[mid - 1] + sorted[mid]) / 2.0
    }

    companion object {
        const val MIN_INTERVAL_MILLIS = 20L
        const val MIN_ATTRIBUTABLE_DUTY = 0.5
    }
}
