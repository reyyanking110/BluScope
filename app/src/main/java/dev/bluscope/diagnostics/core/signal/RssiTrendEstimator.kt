package dev.bluscope.diagnostics.core.signal

import dev.bluscope.diagnostics.core.model.RssiSample

/**
 * Least-squares slope of RSSI over time, expressed in dB per minute.
 *
 * This is the difference between "the link is weak" and "the link is *collapsing*".
 * A device sitting at -85 dBm that is flat is a placement problem; one sliding from
 * -70 to -85 dBm over 20 seconds is walking away, and the UI should say so.
 *
 * Requires samples to be spread over at least [MIN_SPAN_MILLIS] to be meaningful —
 * without a time baseline the slope is dominated by noise.
 */
class RssiTrendEstimator(
    private val minSpanMillis: Long = MIN_SPAN_MILLIS,
    private val minSamples: Int = MIN_SAMPLES,
) {
    /**
     * @return slope in dB/minute, or null when the window is too short to be trusted.
     */
    fun estimate(samples: List<RssiSample>): Double? {
        if (samples.size < minSamples) return null
        val first = samples.first().timestampMillis
        val span = samples.last().timestampMillis - first
        if (span < minSpanMillis) return null

        val n = samples.size.toDouble()
        val meanT = samples.sumOf { (it.timestampMillis - first).toDouble() } / n
        val meanR = samples.sumOf { it.rssi.toDouble() } / n

        var covariance = 0.0
        var variance = 0.0
        for (sample in samples) {
            val dt = (sample.timestampMillis - first) - meanT
            val dr = sample.rssi - meanR
            covariance += dt * dr
            variance += dt * dt
        }
        if (variance == 0.0) return null

        val dbPerMillis = covariance / variance
        return dbPerMillis * MILLIS_PER_MINUTE
    }

    companion object {
        /** 4 seconds of data is the shortest window we will fit a line through. */
        const val MIN_SPAN_MILLIS = 4_000L
        const val MIN_SAMPLES = 5
        private const val MILLIS_PER_MINUTE = 60_000.0

        /** Slope magnitude beyond this is treated as a fast fade. */
        const val FAST_FADE_DB_PER_MINUTE = 6.0
    }
}
