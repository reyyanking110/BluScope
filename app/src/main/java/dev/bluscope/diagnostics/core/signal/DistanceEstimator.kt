package dev.bluscope.diagnostics.core.signal

import dev.bluscope.diagnostics.core.model.PathLossDefaults
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Log-distance path-loss model distance estimate.
 *
 *   RSSI(d) = RSSI(d0) - 10 * n * log10(d / d0)
 *
 * Inverted to solve for d. This is an *estimate* and the UI must label it as such:
 * multipath, body absorption and antenna orientation can move the answer by a factor
 * of two or more indoors. We therefore expose a confidence band rather than a single
 * authoritative number.
 */
class DistanceEstimator(
    private val referenceRssi: Double = PathLossDefaults.RSSI_AT_ONE_METER,
    private val pathLossExponent: Double = PathLossDefaults.EXPONENT,
) {
    init {
        require(pathLossExponent > 0.0) { "path loss exponent must be positive" }
    }

    /**
     * @param filteredRssi smoothed RSSI in dBm.
     * @param txPower advertised transmit power at 1 m, when the peer reports it.
     *        Real hardware reports this in the advertisement (or scan response), and
     *        using it is far more accurate than a global constant.
     */
    fun estimateMeters(filteredRssi: Double, txPower: Int? = null): Double {
        val reference = txPower?.toDouble() ?: referenceRssi
        val exponent = (reference - filteredRssi) / (10.0 * pathLossExponent)
        return 10.0.pow(exponent).coerceIn(MIN_METERS, MAX_METERS)
    }

    /**
     * Approximate ±1 sigma distance band, derived by feeding the RSSI uncertainty
     * (in dB) through the same inverse model. Two dB of noise roughly doubles
     * the distance error at short range, which is why we surface it.
     */
    fun estimateBandMeters(filteredRssi: Double, rssiStdDevDb: Double?, txPower: Int? = null): ClosedFloatingPointRange<Double> {
        val center = estimateMeters(filteredRssi, txPower)
        val sigma = abs(rssiStdDevDb ?: DEFAULT_UNCERTAINTY_DB).coerceIn(1.0, MAX_UNCERTAINTY_DB)
        val near = estimateMeters(filteredRssi + sigma, txPower)
        val far = estimateMeters(filteredRssi - sigma, txPower)
        return near..far
    }

    fun metresLabel(meters: Double): String = when {
        meters < 1.0 -> "${(meters * 100).roundToInt()} cm"
        meters < 10.0 -> "${(meters * 10).roundToInt() / 10.0} m"
        else -> "${meters.roundToInt()} m"
    }

    companion object {
        const val MIN_METERS = 0.05
        const val MAX_METERS = 200.0
        const val DEFAULT_UNCERTAINTY_DB = 4.0
        const val MAX_UNCERTAINTY_DB = 12.0
    }
}
