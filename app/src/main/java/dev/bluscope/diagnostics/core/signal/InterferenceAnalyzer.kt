package dev.bluscope.diagnostics.core.signal

/**
 * Turns RSSI jitter into an interference verdict.
 *
 * A stable RSSI with healthy level means a clean link. A *stable strong* RSSI that
 * still loses packets points at congestion rather than range — that distinction is
 * what stops an operator from moving a device that was never too far away.
 */
class InterferenceAnalyzer {
    enum class Congestion { LOW, MODERATE, HIGH, SEVERE }

    data class Verdict(
        val congestion: Congestion,
        val jitterDb: Double?,
        val explanation: String,
    )

    fun analyze(rssiStdDevDb: Double?, packetLossPercent: Double?, filteredRssi: Double?): Verdict {
        val jitter = rssiStdDevDb
        val loss = packetLossPercent ?: 0.0
        val strong = (filteredRssi ?: -100.0) >= STRONG_RSSI_DBM

        val congestion = when {
            jitter == null -> Congestion.LOW
            jitter >= SEVERE_JITTER_DB -> Congestion.SEVERE
            jitter >= HIGH_JITTER_DB -> Congestion.HIGH
            jitter >= MODERATE_JITTER_DB -> Congestion.MODERATE
            loss >= 15.0 && strong -> Congestion.HIGH
            else -> Congestion.LOW
        }

        val explanation = when {
            congestion == Congestion.LOW ->
                "Signal is steady (${jitter?.let { "±${"%.1f".format(it)} dB" } ?: "insufficient data"})."
            strong && loss >= 15.0 ->
                "Signal is strong but frames are being dropped. That points at 2.4 GHz congestion " +
                    "(Wi-Fi, microwave, dense BLE traffic) rather than distance."
            else ->
                "RSSI is swinging ±${jitter?.let { "%.1f".format(it) } ?: "?"} dB between frames, " +
                    "which usually means multipath or a crowded channel."
        }

        return Verdict(congestion, jitter, explanation)
    }

    companion object {
        const val STRONG_RSSI_DBM = -70.0
        const val MODERATE_JITTER_DB = 4.0
        const val HIGH_JITTER_DB = 7.0
        const val SEVERE_JITTER_DB = 11.0
    }
}
