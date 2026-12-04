package dev.bluscope.diagnostics.core.model

/**
 * A single received-signal-strength observation for a Bluetooth peer.
 *
 * [rssi] is in dBm and, per the Bluetooth spec, is always <= 0 for a real link.
 * [timestampMillis] is a monotonic-ish wall clock stamp used only for ordering and
 * for computing time-weighted statistics.
 */
data class RssiSample(
    val rssi: Int,
    val timestampMillis: Long,
    val source: SampleSource = SampleSource.ADVERTISEMENT,
) {
    init {
        require(rssi in -127..20) { "RSSI out of physical range: $rssi" }
    }
}

enum class SampleSource {
    /** Obtained passively from scan results. */
    ADVERTISEMENT,

    /** Measured while an active connection was held open. */
    CONNECTION,
}

/**
 * Transport a peer was discovered on. The same physical device can appear on both,
 * which is why the engine keys observations by [PeerKey] rather than by address alone.
 */
enum class Transport {
    LE,
    CLASSIC,
    DUAL,
}

/**
 * Stable identity for a peer. Randomised LE addresses rotate, so when the platform
 * exposes a resolvable identity we prefer that name-based key; otherwise we fall back
 * to the hardware address.
 */
data class PeerKey(
    val address: String,
    val resolvedName: String? = null,
) {
    val canonical: String get() = resolvedName?.let { "name:$it" } ?: "addr:${address.uppercase()}"

    companion object {
        fun of(address: String, name: String?, addressIsResolvable: Boolean): PeerKey {
            val usableName = name?.trim()?.takeIf { it.isNotEmpty() }
            return if (addressIsResolvable && usableName != null) {
                PeerKey(address.uppercase(), usableName)
            } else {
                PeerKey(address.uppercase(), null)
            }
        }
    }
}

/** Immutable snapshot of what the scanner knows about a peer. */
data class DeviceObservation(
    val key: PeerKey,
    val displayName: String?,
    val transport: Transport,
    val firstSeenMillis: Long,
    val lastSeenMillis: Long,
    val samples: List<RssiSample>,
    val advertisedServiceUuids: List<String> = emptyList(),
    val txPowerDbm: Int? = null,
    val connectable: Boolean? = null,
    val manufacturerId: Int? = null,
    val manufacturerName: String? = null,
    /** Advertised interval in ms, when the collector could decode it. */
    val advertisingIntervalMillis: Long? = null,
    /** Negotiated GATT connection interval in ms — only known after a connection. */
    val connectionIntervalMillis: Double? = null,
    /** Negotiated ATT MTU — only known after a connection. */
    val mtu: Int? = null,
) {
    val sampleCount: Int get() = samples.size
    val latestRssi: Int? get() = samples.lastOrNull()?.rssi
    val observationWindowMillis: Long get() = (lastSeenMillis - firstSeenMillis).coerceAtLeast(0L)
}
