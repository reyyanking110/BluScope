package dev.bluscope.diagnostics.core.signal

/**
 * First-principles BLE throughput model.
 *
 * Useful because it converts "the connection interval is 150 ms" into "you can never
 * exceed 35 kbit/s on this link", which is an *explainable* cause for a slow GATT
 * read that no amount of app-side tuning will fix.
 *
 * Model (LE 1M PHY, unacknowledged-payload accounting):
 *
 *   packetsPerEvent = floor(connectionInterval / packetDuration)
 *   payloadPerPacket = MTU - ATT_OVERHEAD     (ATT notification, no extra headers)
 *   bytesPerSecond = packetsPerEvent * payloadPerPacket * packetsPerEventFrequency
 *
 * We assume one connection event per interval and no retransmissions. Real stacks
 * pack more than one packet per event up to a limit, so the result is a *ceiling*,
 * and we present it as such. The [ACK_FACTOR] term accounts for the empty ACK that
 * is needed to close each event when data remains queued.
 */
class ThroughputModel(
    private val phyPayloadBytesPerPacket: Int = ATT_PAYLOAD_DEFAULT,
) {
    data class Result(
        val theoreticalKbps: Double,
        val packetsPerEvent: Int,
        val payloadBytesPerPacket: Int,
        val assumptions: List<String>,
    )

    /**
     * @param connectionIntervalMillis negotiated connection interval.
     * @param mtu negotiated ATT MTU (default 23 if unknown).
     */
    fun theoreticalKbps(connectionIntervalMillis: Double, mtu: Int = 23): Result? {
        if (connectionIntervalMillis <= 0.0) return null

        val payload = (mtu - ATT_HEADER_BYTES).coerceIn(1, phyPayloadBytesPerPacket)
        val perPacketSeconds = (payload + PACKET_OVERHEAD_BYTES) * 8.0 / PHY_BITRATE_BPS
        val usable = connectionIntervalMillis / 1000.0 * ACK_FACTOR
        val packetsPerEvent = (usable / perPacketSeconds).toInt().coerceIn(1, MAX_PACKETS_PER_EVENT)

        val bytesPerSecond = packetsPerEvent * payload / (connectionIntervalMillis / 1000.0)
        val kbps = bytesPerSecond * 8.0 / 1000.0

        return Result(
            theoreticalKbps = kbps,
            packetsPerEvent = packetsPerEvent,
            payloadBytesPerPacket = payload,
            assumptions = listOf(
                "LE 1M PHY (1 Mbit/s raw)",
                "${packetsPerEvent} packet(s) per connection event",
                "${mtu - ATT_HEADER_BYTES} byte ATT payload per packet",
                "No retransmissions — this is a ceiling, not a promise",
            ),
        )
    }

    /**
     * Efficiency of the link versus its own ceiling.
     * @return percentage in 0..100, or null when either input is missing.
     */
    fun efficiencyPercent(measuredKbps: Double?, theoreticalKbps: Double?): Double? {
        if (measuredKbps == null || theoreticalKbps == null || theoreticalKbps <= 0.0) return null
        return (measuredKbps / theoreticalKbps * 100.0).coerceIn(0.0, 100.0)
    }

    companion object {
        const val PHY_BITRATE_BPS = 1_000_000.0
        const val ATT_HEADER_BYTES = 3
        const val PACKET_OVERHEAD_BYTES = 6 // preamble + access address + header + CRC
        const val ATT_PAYLOAD_DEFAULT = 251
        const val ACK_FACTOR = 0.85
        const val MAX_PACKETS_PER_EVENT = 32
    }
}
