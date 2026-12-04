package dev.bluscope.diagnostics.bms

/**
 * Identifies which BMS protocol a device is likely speaking, using only evidence that is
 * actually available before connecting.
 *
 * The detector is intentionally conservative. It returns [BmsProtocol.UNKNOWN] unless the
 * device matches a known signature — a vendor GATT service UUID, a known name pattern, or
 * a captured frame that passes a decoder's structural validation. It never infers a
 * protocol from "looks like a battery".
 */
class BmsDetector(
    private val xiaoxiang: XiaoxiangDecoder = XiaoxiangDecoder(),
    private val daly: DalyDecoder = DalyDecoder(),
) {
    data class Detection(
        val protocol: BmsProtocol,
        /** What triggered the match. Empty when nothing matched. */
        val evidence: List<String>,
        /** Present only when a frame was supplied and decoded successfully. */
        val reading: BmsReading? = null,
    )

    /**
     * @param name advertised device name, if any.
     * @param serviceUuids short-form service UUIDs the device advertises.
     * @param capturedFrame optional first frame observed after subscribing.
     */
    fun detect(
        name: String?,
        serviceUuids: Set<Int> = emptySet(),
        capturedFrame: ByteArray? = null,
    ): Detection {
        val evidence = mutableListOf<String>()

        // 1. A frame that decodes is the strongest possible evidence.
        if (capturedFrame != null && capturedFrame.isNotEmpty()) {
            val header = capturedFrame[0].toInt() and 0xFF
            if (header == XiaoxiangDecoder.HEADER) {
                when (val outcome = xiaoxiang.decode(capturedFrame)) {
                    is XiaoxiangDecoder.Outcome.Decoded -> return Detection(
                        protocol = BmsProtocol.XIAOXIANG_JBD,
                        evidence = listOf("Captured frame decoded as a valid Xiaoxiang/JBD response."),
                        reading = outcome.reading,
                    )
                    is XiaoxiangDecoder.Outcome.Rejected ->
                        evidence += "0xDD frame rejected by the Xiaoxiang decoder: ${outcome.reason}"
                }
            }
            if (header == DalyDecoder.START_BYTE) {
                when (val outcome = daly.decode(capturedFrame)) {
                    is DalyDecoder.Outcome.Decoded -> return Detection(
                        protocol = BmsProtocol.DALY,
                        evidence = listOf("Captured frame decoded as a valid Daly response."),
                        reading = outcome.reading,
                    )
                    is DalyDecoder.Outcome.Rejected ->
                        evidence += "0x01 frame rejected by the Daly decoder: ${outcome.reason}"
                }
            }
        }

        // 2. Name patterns. These are weak evidence and are reported as such.
        val normalised = name?.lowercase()
        if (normalised != null) {
            when {
                "jbd" in normalised || "xiaoxiang" in normalised || "sp04" in normalised -> {
                    evidence += "Device name contains a Xiaoxiang/JBD identifier."
                    return Detection(BmsProtocol.XIAOXIANG_JBD, evidence)
                }
                "daly" in normalised -> {
                    evidence += "Device name contains \"daly\"."
                    return Detection(BmsProtocol.DALY, evidence)
                }
                "jk" in normalised && ("bms" in normalised || "bd" in normalised) -> {
                    evidence += "Device name suggests a JK/Jikong BMS."
                    return Detection(BmsProtocol.JK_BMS, evidence)
                }
                "renogy" in normalised || "epever" in normalised -> {
                    evidence += "Device name suggests Renogy/EPEver."
                    return Detection(BmsProtocol.RENOGY, evidence)
                }
                "victron" in normalised -> {
                    evidence += "Device name suggests Victron."
                    return Detection(BmsProtocol.VICTRON, evidence)
                }
                "bms" in normalised -> {
                    evidence += "Device name mentions BMS but matches no known vendor."
                    return Detection(BmsProtocol.UNKNOWN, evidence)
                }
            }
        }

        // 3. Vendor service UUIDs. Kept empty rather than invented: BlueScope only lists
        //    UUIDs it can cite, and none of the BMS vendors publish SIG-assigned ones.
        if (serviceUuids.isNotEmpty()) {
            evidence += "Device advertises ${serviceUuids.size} service UUID(s); none are " +
                "a published BMS signature, so no protocol is asserted."
        }

        return Detection(BmsProtocol.UNKNOWN, evidence)
    }
}
