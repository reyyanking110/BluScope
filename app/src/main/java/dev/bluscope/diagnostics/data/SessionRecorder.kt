package dev.bluscope.diagnostics.data

import dev.bluscope.diagnostics.bluetooth.ScanObservation
import dev.bluscope.diagnostics.core.model.DiagnosticFinding
import dev.bluscope.diagnostics.core.model.PeerKey
import dev.bluscope.diagnostics.core.model.RssiSample
import dev.bluscope.diagnostics.core.model.SampleSource
import dev.bluscope.diagnostics.core.model.Severity
import dev.bluscope.diagnostics.core.model.Transport
import dev.bluscope.diagnostics.core.signal.LinkAnalyzer
import dev.bluscope.diagnostics.data.db.BluScopeDao
import dev.bluscope.diagnostics.data.db.FindingEntity
import dev.bluscope.diagnostics.data.db.PeerEntity
import dev.bluscope.diagnostics.data.db.RssiSampleEntity
import dev.bluscope.diagnostics.data.db.ScanSessionEntity
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Owns the lifecycle of a scan session and turns raw observations into stored history.
 *
 * Two things make this more than a dumb writer:
 *  1. **Batching.** Advertisements can arrive at tens of hertz per device. Writing each
 *     one to SQLite would dominate CPU and drain the battery we are trying to measure,
 *     so samples are buffered and flushed on a fixed cadence ([FLUSH_INTERVAL_MILLIS]).
 *  2. **Incremental analysis.** Each flush re-runs [LinkAnalyzer] for the affected peer
 *     and replaces its persisted findings, which keeps the detail screen current
 *     without recomputing everything on every single frame.
 */
@Singleton
class SessionRecorder @Inject constructor(
    private val dao: BluScopeDao,
    private val analyzer: LinkAnalyzer,
) {
    private val json = Json { encodeDefaults = true }

    suspend fun startSession(modeLabel: String, startedAtMillis: Long): Long =
        dao.insertSession(
            ScanSessionEntity(startedAtMillis = startedAtMillis, scanModeLabel = modeLabel),
        )

    suspend fun endSession(sessionId: Long, endedAtMillis: Long) {
        dao.endSession(sessionId, endedAtMillis)
    }

    fun observePeers(sessionId: Long) = dao.observePeers(sessionId)

    fun observeSessions(): Flow<List<ScanSessionEntity>> = dao.observeSessions()

    fun observeSamples(peerId: Long): Flow<List<RssiSampleEntity>> = dao.observeSamples(peerId)

    suspend fun findingsFor(peerId: Long): List<DiagnosticFinding> =
        dao.findingsFor(peerId).map { it.toDomain() }

    suspend fun peerById(peerId: Long): PeerEntity? = dao.peerById(peerId)

    suspend fun peerHistory(peerId: Long): List<RssiSample> =
        dao.samplesFor(peerId).map { it.toSample() }

    /**
     * Persists one flush of buffered observations, then refreshes analysis for each
     * affected peer. Returns the number of peers touched.
     */
    suspend fun persistBatch(
        sessionId: Long,
        batch: Map<String, PeerBatch>,
        scanDutyCycle: Double = 1.0,
    ): Int {
        var touched = 0
        for ((canonical, peerBatch) in batch) {
            val existing = dao.peerByKey(sessionId, canonical)
            val history = if (existing != null) {
                dao.samplesFor(existing.id).map { it.toSample() }
            } else {
                emptyList()
            }

            val merged = (history + peerBatch.samples).takeLast(MAX_SAMPLES_PER_PEER)
            val observation = peerBatch.toObservation(canonical, merged)
            val analysis = analyzer.analyze(observation, scanDutyCycle)

            val peerId = dao.upsertPeer(
                PeerEntity(
                    id = existing?.id ?: 0,
                    sessionId = sessionId,
                    canonicalKey = canonical,
                    address = peerBatch.address,
                    displayName = peerBatch.name,
                    transport = peerBatch.transport.name,
                    firstSeenMillis = existing?.firstSeenMillis ?: peerBatch.firstSeenMillis,
                    lastSeenMillis = peerBatch.lastSeenMillis,
                    latestRssi = observation.latestRssi,
                    filteredRssi = analysis.filteredRssi,
                    estimatedDistanceMeters = analysis.metrics.estimatedDistanceMeters,
                    sampleCount = merged.size,
                    worstSeverity = analysis.findings
                        .maxByOrNull { it.severity.rank }?.severity?.name ?: Severity.INFO.name,
                    manufacturerName = peerBatch.manufacturerName,
                    txPowerDbm = peerBatch.txPowerDbm,
                ),
            )

            val fresh = newSamples(existing, peerBatch.samples)
            if (fresh.isNotEmpty()) {
                dao.insertSamples(
                    fresh.map { sample ->
                        RssiSampleEntity(
                            peerId = peerId,
                            rssi = sample.rssi,
                            timestampMillis = sample.timestampMillis,
                            source = sample.source.name,
                        )
                    },
                )
            }

            dao.replaceFindings(
                peerId = peerId,
                findings = analysis.findings.map { it.toEntity(peerId) },
            )
            touched++
        }
        if (touched > 0) {
            dao.updatePeerCount(sessionId, dao.peerCount(sessionId))
        }
        return touched
    }

    /**
     * Sample de-duplication: only rows strictly newer than the peer's stored maximum are
     * inserted. Without this, re-flushing the in-memory buffer would write duplicates.
     */
    private fun newSamples(existing: PeerEntity?, samples: List<RssiSample>): List<RssiSample> {
        if (existing == null) return samples
        val lastKnown = existing.lastSeenMillis
        return samples.filter { it.timestampMillis > lastKnown }
    }

    private fun FindingEntity.toDomain(): DiagnosticFinding = DiagnosticFinding(
        id = findingId,
        category = runCatching { dev.bluscope.diagnostics.core.model.FindingCategory.valueOf(category) }
            .getOrDefault(dev.bluscope.diagnostics.core.model.FindingCategory.SIGNAL),
        severity = runCatching { Severity.valueOf(severity) }.getOrDefault(Severity.INFO),
        title = title,
        detail = detail,
        remediation = remediation,
        evidence = runCatching {
            json.parseToJsonElement(evidenceJson).jsonObject.mapValues { (_, v) -> v.jsonPrimitive.content }
        }.getOrDefault(emptyMap()),
    )

    private fun DiagnosticFinding.toEntity(peerId: Long) = FindingEntity(
        peerId = peerId,
        findingId = id,
        category = category.name,
        severity = severity.name,
        title = title,
        detail = detail,
        remediation = remediation,
        evidenceJson = JsonObject(evidence.mapValues { JsonPrimitive(it.value) }).toString(),
        generatedAtMillis = System.currentTimeMillis(),
    )

    private fun RssiSampleEntity.toSample() = RssiSample(
        rssi = rssi,
        timestampMillis = timestampMillis,
        source = runCatching { SampleSource.valueOf(source) }.getOrDefault(SampleSource.ADVERTISEMENT),
    )

    companion object {
        /** 1 s cadence: invisible to the operator, negligible battery cost. */
        const val FLUSH_INTERVAL_MILLIS = 1_000L

        /** Ring-buffer cap per peer so a long session cannot fill the device. */
        const val MAX_SAMPLES_PER_PEER = 600
    }
}

/**
 * Buffered view of everything seen for one peer between two flushes.
 * Mutable on purpose — it is a write-side accumulator, not a domain object.
 */
class PeerBatch(
    val address: String,
    var name: String?,
    val transport: Transport,
    val firstSeenMillis: Long,
    var lastSeenMillis: Long,
    var txPowerDbm: Int?,
    var manufacturerName: String?,
) {
    private val buffer = mutableListOf<RssiSample>()

    val samples: List<RssiSample> get() = buffer

    fun add(observation: ScanObservation) {
        buffer += RssiSample(
            rssi = observation.rssi,
            timestampMillis = observation.timestampMillis,
            source = SampleSource.ADVERTISEMENT,
        )
        lastSeenMillis = maxOf(lastSeenMillis, observation.timestampMillis)
        name = observation.name ?: name
        txPowerDbm = observation.txPowerDbm ?: txPowerDbm
        manufacturerName = observation.manufacturerName ?: manufacturerName
    }

    fun toObservation(canonical: String, history: List<RssiSample>) = DeviceObservationBuilder.build(
        canonicalKey = canonical,
        address = address,
        name = name,
        transport = transport,
        samples = history,
        txPowerDbm = txPowerDbm,
        manufacturerName = manufacturerName,
    )
}

internal object DeviceObservationBuilder {
    fun build(
        canonicalKey: String,
        address: String,
        name: String?,
        transport: Transport,
        samples: List<RssiSample>,
        txPowerDbm: Int?,
        manufacturerName: String?,
    ) = dev.bluscope.diagnostics.core.model.DeviceObservation(
        key = PeerKey(address, name),
        displayName = name,
        transport = transport,
        firstSeenMillis = samples.firstOrNull()?.timestampMillis ?: 0L,
        lastSeenMillis = samples.lastOrNull()?.timestampMillis ?: 0L,
        samples = samples,
        txPowerDbm = txPowerDbm,
        manufacturerName = manufacturerName,
    )
}
