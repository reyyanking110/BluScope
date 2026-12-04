package dev.bluscope.diagnostics.core.model

/**
 * Numeric view of a link. Every field is nullable because a Bluetooth stack genuinely
 * cannot always report it — a missing value must never be rendered as a zero.
 */
data class LinkMetrics(
    val rawRssiDbm: Int? = null,
    val filteredRssiDbm: Double? = null,
    val estimatedDistanceMeters: Double? = null,
    val pathLossExponent: Double = PathLossDefaults.EXPONENT,
    val rssiStdDevDb: Double? = null,
    val rssiTrendDbPerMinute: Double? = null,
    val packetLossPercent: Double? = null,
    val advertisingIntervalMillis: Long? = null,
    val connectionIntervalMillis: Double? = null,
    val measuredThroughputKbps: Double? = null,
    val theoreticalThroughputKbps: Double? = null,
    val mtu: Int? = null,
    val txPowerDbm: Int? = null,
    val quality: LinkQuality = LinkQuality.UNKNOWN,
) {
    val dataEfficiencyPercent: Double?
        get() {
            val theoretical = theoreticalThroughputKbps ?: return null
            val measured = measuredThroughputKbps ?: return null
            if (theoretical <= 0.0) return null
            return (measured / theoretical * 100.0).coerceIn(0.0, 100.0)
        }
}

object PathLossDefaults {
    /** Free-space path loss exponent. */
    const val EXPONENT = 2.0

    /** Reference RSSI at 1 m for a typical BLE beacon (often the advertised TX power). */
    const val RSSI_AT_ONE_METER = -59.0
}

enum class LinkQuality(val label: String) {
    EXCELLENT("Excellent"),
    GOOD("Good"),
    FAIR("Fair"),
    POOR("Poor"),
    UNUSABLE("Unusable"),
    UNKNOWN("Unknown"),
    ;

    companion object {
        /**
         * Buckets a filtered RSSI value into a quality class. Thresholds are the ones
         * commonly used in BLE field work: -60 dBm is "near", -80 dBm is the edge of
         * usable, and anything under -90 dBm is lossy in practice.
         */
        fun fromRssi(rssiDbm: Double?): LinkQuality = when {
            rssiDbm == null -> UNKNOWN
            rssiDbm >= -60.0 -> EXCELLENT
            rssiDbm >= -70.0 -> GOOD
            rssiDbm >= -80.0 -> FAIR
            rssiDbm >= -90.0 -> POOR
            else -> UNUSABLE
        }
    }
}
