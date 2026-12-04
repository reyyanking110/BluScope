package dev.bluscope.diagnostics.core.signal

import dev.bluscope.diagnostics.core.model.DiagnosticFinding
import dev.bluscope.diagnostics.core.model.DeviceObservation
import dev.bluscope.diagnostics.core.model.FindingCategory
import dev.bluscope.diagnostics.core.model.LinkMetrics
import dev.bluscope.diagnostics.core.model.LinkQuality
import dev.bluscope.diagnostics.core.model.Severity
import dev.bluscope.diagnostics.core.model.Transport
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The diagnostic brain: composes the signal primitives into [LinkMetrics] plus a list of
 * human-readable [DiagnosticFinding]s.
 *
 * Design rules this class follows:
 *  - Pure and deterministic. Same observation in, same report out. No clocks, no I/O.
 *    This is what makes the whole engine testable without radio hardware.
 *  - Every threshold is a named constant, and every finding carries its evidence so
 *    the UI can justify itself.
 *  - Missing data produces *no* finding rather than a fabricated one.
 */
class LinkAnalyzer(
    private val distanceEstimator: DistanceEstimator = DistanceEstimator(),
    private val trendEstimator: RssiTrendEstimator = RssiTrendEstimator(),
    private val lossEstimator: PacketLossEstimator = PacketLossEstimator(),
    private val throughputModel: ThroughputModel = ThroughputModel(),
    private val interferenceAnalyzer: InterferenceAnalyzer = InterferenceAnalyzer(),
) {
    data class Analysis(
        val metrics: LinkMetrics,
        val findings: List<DiagnosticFinding>,
        val filteredRssi: Double?,
        val distanceBandMeters: ClosedFloatingPointRange<Double>?,
    ) {
        /**
         * The shareable artefact: a peer-scoped report with a generation timestamp.
         * Built here rather than in the UI so the export and the screen can never
         * disagree about what was found.
         */
        fun toReport(
            peerKey: dev.bluscope.diagnostics.core.model.PeerKey?,
            generatedAtMillis: Long = System.currentTimeMillis(),
        ) = dev.bluscope.diagnostics.core.model.DiagnosticReport(
            peerKey = peerKey,
            generatedAtMillis = generatedAtMillis,
            findings = findings,
            metrics = metrics,
        )
    }

    /**
     * @param scanDutyCycle fraction of wall time the scanner was listening (0..1).
     *        Passed through to the loss model so a low-power scan is not reported as a
     *        broken radio link.
     */
    fun analyze(observation: DeviceObservation, scanDutyCycle: Double = 1.0): Analysis {
        val findings = mutableListOf<DiagnosticFinding>()

        // --- Smoothing ------------------------------------------------------------
        val filter = RssiFilter()
        observation.samples.forEach { filter.push(it) }
        val filtered = filter.current
        val stdDev = filter.stdDev
        val median = filter.median

        // --- Distance -------------------------------------------------------------
        val distance = filtered?.let { distanceEstimator.estimateMeters(it, observation.txPowerDbm) }
        val band = if (filtered != null) {
            distanceEstimator.estimateBandMeters(filtered, stdDev, observation.txPowerDbm)
        } else {
            null
        }

        // --- Trend ----------------------------------------------------------------
        val trend = trendEstimator.estimate(observation.samples)

        // --- Loss -----------------------------------------------------------------
        val loss = lossEstimator.estimate(
            samples = observation.samples,
            advertisingIntervalMillis = observation.advertisingIntervalMillis,
            scanDutyCycle = scanDutyCycle,
        )

        // --- Throughput ceiling ---------------------------------------------------
        val throughput = observation.connectionIntervalMillis?.let { model(it) }

        // --- Verdicts -------------------------------------------------------------
        val quality = LinkQuality.fromRssi(filtered)
        addSignalFindings(findings, observation, filtered, stdDev, median, quality, distance, band)
        addTrendFindings(findings, trend)
        addLossFindings(findings, loss)
        addInterferenceFindings(findings, interferenceAnalyzer.analyze(stdDev, loss?.lossPercent, filtered), filtered, loss?.lossPercent)
        addTransportFindings(findings, observation)
        addThroughputFindings(findings, throughput)

        val metrics = LinkMetrics(
            rawRssiDbm = observation.latestRssi,
            filteredRssiDbm = filtered,
            estimatedDistanceMeters = distance,
            rssiStdDevDb = stdDev,
            rssiTrendDbPerMinute = trend,
            packetLossPercent = loss?.lossPercent,
            advertisingIntervalMillis = observation.advertisingIntervalMillis,
            connectionIntervalMillis = observation.connectionIntervalMillis,
            measuredThroughputKbps = null,
            theoreticalThroughputKbps = throughput?.theoreticalKbps,
            mtu = observation.mtu,
            txPowerDbm = observation.txPowerDbm,
            quality = quality,
        )

        return Analysis(metrics, findings, filtered, band)
    }

    // ---------------------------------------------------------------------------------
    // Finding generators
    // ---------------------------------------------------------------------------------

    private fun addSignalFindings(
        out: MutableList<DiagnosticFinding>,
        observation: DeviceObservation,
        filtered: Double?,
        stdDev: Double?,
        median: Double?,
        quality: LinkQuality,
        distance: Double?,
        band: ClosedFloatingPointRange<Double>?,
    ) {
        if (filtered == null) {
            out += DiagnosticFinding(
                id = "signal.no-data",
                category = FindingCategory.SIGNAL,
                severity = Severity.INFO,
                title = "No RSSI captured yet",
                detail = "The scanner has not received an advertisement with a signal level for this peer.",
                remediation = "Keep the scan running for at least five seconds.",
            )
            return
        }

        val distanceLabel = distance?.let { distanceEstimator.metresLabel(it) } ?: "unknown"
        val bandLabel = band?.let {
            "${distanceEstimator.metresLabel(it.start)} – ${distanceEstimator.metresLabel(it.endInclusive)}"
        }

        when {
            quality == LinkQuality.UNUSABLE || (filtered <= CRITICAL_RSSI_DBM) -> out += DiagnosticFinding(
                id = "signal.critical",
                category = FindingCategory.SIGNAL,
                severity = Severity.CRITICAL,
                title = "Link is effectively out of range",
                detail = "Filtered signal is ${dbm(filtered)}, which is below the ${CRITICAL_RSSI_DBM.toInt()} dBm " +
                    "floor where BLE connections normally fail outright. Estimated distance: $distanceLabel.",
                evidence = evidence(filtered, stdDev, median, distance, bandLabel, observation),
                remediation = "Move within a few metres of the device before attempting a connection.",
            )

            quality == LinkQuality.POOR -> out += DiagnosticFinding(
                id = "signal.poor",
                category = FindingCategory.SIGNAL,
                severity = Severity.WARNING,
                title = "Weak signal — expect retries and slow GATT operations",
                detail = "Filtered signal is ${dbm(filtered)}. At this level the radio must retransmit often, " +
                    "so writes may take seconds and reads may time out. Estimated distance: $distanceLabel.",
                evidence = evidence(filtered, stdDev, median, distance, bandLabel, observation),
                remediation = "Reduce distance, or remove the metal/water mass between phone and device.",
            )

            quality == LinkQuality.FAIR -> out += DiagnosticFinding(
                id = "signal.fair",
                category = FindingCategory.SIGNAL,
                severity = Severity.NOTICE,
                title = "Workable signal, limited headroom",
                detail = "Filtered signal is ${dbm(filtered)}. Connections will work but have little margin " +
                    "against a hand or body blocking the path. Estimated distance: $distanceLabel.",
                evidence = evidence(filtered, stdDev, median, distance, bandLabel, observation),
                remediation = "Fine for pairing; test the real use case at the distance you care about.",
            )

            else -> out += DiagnosticFinding(
                id = "signal.healthy",
                category = FindingCategory.SIGNAL,
                severity = Severity.INFO,
                title = "${quality.label} signal",
                detail = "Filtered signal is ${dbm(filtered)}, estimated $distanceLabel away" +
                    (bandLabel?.let { " (±$it)" } ?: "") + ".",
                evidence = evidence(filtered, stdDev, median, distance, bandLabel, observation),
            )
        }

        // Signal jitter widens the range estimate; say so when the band gets wide.
        if (band != null && band.start > 0.0 && band.endInclusive / band.start > BAND_RATIO_NOTICE) {
            out += DiagnosticFinding(
                id = "signal.distance-uncertain",
                category = FindingCategory.SIGNAL,
                severity = Severity.INFO,
                title = "Distance estimate is coarse here",
                detail = "Signal jitter makes the range estimate span " +
                    "${distanceEstimator.metresLabel(band.start)} – " +
                    "${distanceEstimator.metresLabel(band.endInclusive)}. " +
                    "Treat RSSI-derived range as directional, not precise.",
                evidence = mapOf("jitter" to (stdDev?.let { "±${fmt(it)} dB" } ?: "insufficient samples")),
            )
        }
    }

    private fun addTrendFindings(out: MutableList<DiagnosticFinding>, trendDbPerMinute: Double?) {
        if (trendDbPerMinute == null) return
        val fastFade = RssiTrendEstimator.FAST_FADE_DB_PER_MINUTE
        when {
            trendDbPerMinute <= -fastFade -> out += DiagnosticFinding(
                id = "link.fast-fade",
                category = FindingCategory.LINK,
                severity = Severity.WARNING,
                title = "Signal is falling fast",
                detail = "RSSI is dropping at about ${fmt(trendDbPerMinute)} dB per minute. " +
                    "The peer is moving away, or something has come between you.",
                evidence = mapOf("trend" to "${fmt(trendDbPerMinute)} dB/min", "threshold" to "-${fastFade} dB/min"),
                remediation = "Confirm the device is stationary. If it is, check for obstruction or a shifting antenna.",
            )
            trendDbPerMinute >= fastFade -> out += DiagnosticFinding(
                id = "link.improving",
                category = FindingCategory.LINK,
                severity = Severity.INFO,
                title = "Signal is improving",
                detail = "RSSI is rising at about ${fmt(trendDbPerMinute)} dB per minute.",
                evidence = mapOf("trend" to "${fmt(trendDbPerMinute)} dB/min"),
            )
        }
    }

    private fun addLossFindings(out: MutableList<DiagnosticFinding>, loss: PacketLossEstimator.Result?) {
        if (loss == null) return
        val severity = when {
            !loss.attributableToRadio -> Severity.INFO
            loss.lossPercent >= 30.0 -> Severity.CRITICAL
            loss.lossPercent >= 10.0 -> Severity.WARNING
            else -> Severity.INFO
        }
        out += DiagnosticFinding(
            id = "link.packet-loss",
            category = FindingCategory.LINK,
            severity = severity,
            title = "Estimated ${loss.lossPercent.roundToInt()}% of advertisements missed",
            detail = buildString {
                append("Saw ${loss.observedFrames} frames where the advertised interval predicts ")
                append("${loss.expectedFrames.roundToInt()}. ")
                loss.caveat?.let { append(it) }
            }.trim(),
            evidence = mapOf(
                "observed" to loss.observedFrames.toString(),
                "expected" to loss.expectedFrames.roundToInt().toString(),
                "attributable to radio" to loss.attributableToRadio.toString(),
            ),
            remediation = when {
                !loss.attributableToRadio -> "Raise the scan window if you need an accurate loss figure."
                loss.lossPercent >= 10.0 -> "Treat reliability as degraded. Shorten the distance or reduce 2.4 GHz contention."
                else -> null
            },
        )
    }

    private fun addInterferenceFindings(
        out: MutableList<DiagnosticFinding>,
        verdict: InterferenceAnalyzer.Verdict,
        filtered: Double?,
        loss: Double?,
    ) {
        val severity = when (verdict.congestion) {
            InterferenceAnalyzer.Congestion.SEVERE -> Severity.WARNING
            InterferenceAnalyzer.Congestion.HIGH -> Severity.WARNING
            InterferenceAnalyzer.Congestion.MODERATE -> Severity.NOTICE
            InterferenceAnalyzer.Congestion.LOW -> return
        }
        out += DiagnosticFinding(
            id = "interference.${verdict.congestion.name.lowercase()}",
            category = FindingCategory.INTERFERENCE,
            severity = severity,
            title = "Channel looks ${verdict.congestion.name.lowercase()}ly congested",
            detail = verdict.explanation,
            evidence = buildMap {
                put("jitter (dB)", fmt(verdict.jitterDb))
                filtered?.let { put("filtered RSSI", dbm(it)) }
                loss?.let { put("packet loss", "${fmt(it)}%") }
            },
            remediation = "If throughput matters, try the LE 2M PHY or move away from Wi-Fi access points.",
        )
    }

    private fun addTransportFindings(out: MutableList<DiagnosticFinding>, observation: DeviceObservation) {
        if (observation.transport == Transport.CLASSIC) {
            out += DiagnosticFinding(
                id = "profile.classic-only",
                category = FindingCategory.PROFILE,
                severity = Severity.INFO,
                title = "Classic Bluetooth device",
                detail = "This peer is not advertising over LE, so BLE-specific metrics (advertising " +
                    "interval, LE PHY) do not apply. Classic range and throughput behave differently.",
                remediation = "Expect longer range but higher power draw than a comparable LE device.",
            )
        }
        if (observation.connectable == false) {
            out += DiagnosticFinding(
                id = "profile.non-connectable",
                category = FindingCategory.PROFILE,
                severity = Severity.NOTICE,
                title = "Device is advertising non-connectable",
                detail = "The peer is broadcasting beacons but will not accept a connection in this mode.",
                remediation = "Put it into pairing mode if you need to connect.",
            )
        }
    }

    private fun addThroughputFindings(out: MutableList<DiagnosticFinding>, throughput: ThroughputModel.Result?) {
        if (throughput == null) return
        if (throughput.theoreticalKbps < LOW_THROUGHPUT_KBPS) {
            out += DiagnosticFinding(
                id = "link.low-throughput-ceiling",
                category = FindingCategory.LINK,
                severity = Severity.NOTICE,
                title = "Negotiated connection interval caps throughput",
                detail = "At this interval the theoretical maximum is about " +
                    "${fmt(throughput.theoreticalKbps)} kbit/s. Any application needing more must " +
                    "reduce the connection interval or raise the MTU.",
                evidence = mapOf(
                    "theoretical max" to "${fmt(throughput.theoreticalKbps)} kbit/s",
                    "packets per event" to throughput.packetsPerEvent.toString(),
                    "payload per packet" to "${throughput.payloadBytesPerPacket} B",
                ),
                remediation = "Request a shorter connection interval (7.5–15 ms) for bulk transfers.",
            )
        }
    }

    // ---------------------------------------------------------------------------------
    // Helpers
    // ---------------------------------------------------------------------------------

    private fun model(intervalMillis: Double): ThroughputModel.Result? =
        throughputModel.theoreticalKbps(intervalMillis)

    private fun evidence(
        filtered: Double?,
        stdDev: Double?,
        median: Double?,
        distance: Double?,
        bandLabel: String?,
        observation: DeviceObservation,
    ): Map<String, String> = buildMap {
        filtered?.let { put("filtered RSSI", dbm(it)) }
        median?.let { put("median RSSI", dbm(it)) }
        stdDev?.let { put("jitter", "±${fmt(it)} dB") }
        distance?.let { put("est. distance", distanceEstimator.metresLabel(it)) }
        bandLabel?.let { put("range band", it) }
        put("samples", observation.sampleCount.toString())
        observation.txPowerDbm?.let { put("peer TX power", "$it dBm") }
    }

    private fun dbm(value: Double): String = "${fmt(value)} dBm"

    private fun fmt(value: Double?): String = value?.let { String.format(java.util.Locale.US, "%.1f", it) } ?: "—"

    private fun fmt(value: Double): String = String.format(java.util.Locale.US, "%.1f", value)

    companion object {
        const val CRITICAL_RSSI_DBM = -90.0
        const val LOW_THROUGHPUT_KBPS = 40.0
        const val BAND_RATIO_NOTICE = 3.0
    }
}
