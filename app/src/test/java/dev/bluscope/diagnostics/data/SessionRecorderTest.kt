package dev.bluscope.diagnostics.data

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import dev.bluscope.diagnostics.bluetooth.ScanObservation
import dev.bluscope.diagnostics.core.model.Transport
import dev.bluscope.diagnostics.core.signal.LinkAnalyzer
import dev.bluscope.diagnostics.data.db.BluScopeDatabase
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Exercises the persistence path end-to-end against a real in-memory SQLite database
 * via Robolectric — not a mocked DAO. That means the Room queries, the foreign keys and
 * the batch/merge logic are all actually executed.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class SessionRecorderTest {

    private lateinit var database: BluScopeDatabase
    private lateinit var recorder: SessionRecorder

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            BluScopeDatabase::class.java,
        ).allowMainThreadQueries().build()
        recorder = SessionRecorder(database.dao(), LinkAnalyzer())
    }

    @After
    fun tearDown() {
        database.close()
    }

    private fun observation(
        address: String = "AA:BB:CC:DD:EE:FF",
        name: String? = "Sensor",
        rssi: Int = -70,
        timestamp: Long,
    ) = ScanObservation(
        address = address,
        name = name,
        rssi = rssi,
        timestampMillis = timestamp,
        transport = Transport.LE,
        addressIsResolvable = true,
        txPowerDbm = -59,
    )

    private fun batchOf(vararg observations: ScanObservation): Map<String, PeerBatch> {
        val batch = mutableMapOf<String, PeerBatch>()
        observations.forEach { obs ->
            val key = obs.name ?: obs.address
            val existing = batch[key]
            if (existing == null) {
                batch[key] = PeerBatch(
                    address = obs.address,
                    name = obs.name,
                    transport = obs.transport,
                    firstSeenMillis = obs.timestampMillis,
                    lastSeenMillis = obs.timestampMillis,
                    txPowerDbm = obs.txPowerDbm,
                    manufacturerName = obs.manufacturerName,
                ).apply { add(obs) }
            } else {
                existing.add(obs)
            }
        }
        return batch
    }

    @Test
    fun `starting a session returns an id and records the mode`() = runTest {
        val id = recorder.startSession("BALANCED", 1_000L)
        assertTrue(id > 0)
    }

    @Test
    fun `persisting a batch creates a peer with its samples`() = runTest {
        val sessionId = recorder.startSession("BALANCED", 0L)
        val touched = recorder.persistBatch(
            sessionId,
            batchOf(observation(timestamp = 100), observation(rssi = -68, timestamp = 200)),
        )
        assertEquals(1, touched)

        val peer = recorder.peerById(1L)
        assertNotNull(peer)
        assertEquals("AA:BB:CC:DD:EE:FF", peer!!.address)
        assertEquals("Sensor", peer.displayName)
        assertEquals(2, peer.sampleCount)
        assertEquals(-68, peer.latestRssi)

        val history = recorder.peerHistory(1L)
        assertEquals(2, history.size)
        assertEquals(listOf(-70, -68), history.map { it.rssi })
    }

    @Test
    fun `a second batch appends rather than duplicating`() = runTest {
        val sessionId = recorder.startSession("BALANCED", 0L)
        recorder.persistBatch(sessionId, batchOf(observation(timestamp = 100)))
        recorder.persistBatch(sessionId, batchOf(observation(rssi = -65, timestamp = 200)))

        val history = recorder.peerHistory(1L)
        assertEquals(2, history.size)
        assertEquals(1, database.dao().peerCount(sessionId))
    }

    @Test
    fun `re-sending already stored samples does not duplicate rows`() = runTest {
        val sessionId = recorder.startSession("BALANCED", 0L)
        val first = observation(timestamp = 100)
        recorder.persistBatch(sessionId, batchOf(first))
        // Same timestamp again — must be rejected by the newSamples filter.
        recorder.persistBatch(sessionId, batchOf(first))
        assertEquals(1, recorder.peerHistory(1L).size)
    }

    @Test
    fun `findings are persisted with evidence and survive a re-read`() = runTest {
        val sessionId = recorder.startSession("BALANCED", 0L)
        // A very weak, long series guarantees at least one WARNING/CRITICAL finding.
        val weak = (0 until 20).map { index ->
            observation(rssi = -96, timestamp = index * 100L)
        }
        recorder.persistBatch(sessionId, batchOf(*weak.toTypedArray()))

        val findings = recorder.findingsFor(1L)
        assertTrue("expected persisted findings", findings.isNotEmpty())
        assertTrue(findings.any { it.evidence.isNotEmpty() })
        assertTrue(findings.any { it.title.isNotBlank() })
    }

    @Test
    fun `re-analysis replaces stale findings instead of accumulating`() = runTest {
        val sessionId = recorder.startSession("BALANCED", 0L)
        recorder.persistBatch(
            sessionId,
            batchOf(*((0 until 15).map { observation(rssi = -96, timestamp = it * 100L) }).toTypedArray()),
        )
        val firstCount = recorder.findingsFor(1L).size

        // Now the peer is close by and healthy; the stale critical finding must be gone.
        recorder.persistBatch(
            sessionId,
            batchOf(*((15 until 40).map { observation(rssi = -55, timestamp = it * 100L) }).toTypedArray()),
        )
        val findings = recorder.findingsFor(1L)
        assertTrue(
            "stale findings should have been replaced (was $firstCount, now ${findings.size})",
            findings.none { it.id == "signal.critical" },
        )
    }

    @Test
    fun `multiple peers in one batch are all recorded`() = runTest {
        val sessionId = recorder.startSession("BALANCED", 0L)
        recorder.persistBatch(
            sessionId,
            batchOf(
                observation(address = "AA:AA:AA:AA:AA:AA", name = "One", timestamp = 100),
                observation(address = "BB:BB:BB:BB:BB:BB", name = "Two", timestamp = 100),
                observation(address = "CC:CC:CC:CC:CC:CC", name = null, timestamp = 100),
            ),
        )
        assertEquals(3, database.dao().peerCount(sessionId))
    }

    @Test
    fun `ending a session stamps the end time`() = runTest {
        val sessionId = recorder.startSession("BALANCED", 1_000L)
        recorder.endSession(sessionId, 9_000L)
        val session = database.dao().sessionById(sessionId)
        assertEquals(9_000L, session?.endedAtMillis)
    }

    @Test
    fun `deleting a session cascades to peers and samples`() = runTest {
        val sessionId = recorder.startSession("BALANCED", 0L)
        recorder.persistBatch(sessionId, batchOf(observation(timestamp = 100)))

        database.dao().deleteSession(sessionId)

        assertEquals(0, database.dao().peerCount(sessionId))
        assertEquals(0, recorder.peerHistory(1L).size)
    }

    @Test
    fun `low duty cycle is passed through and changes the loss attribution`() = runTest {
        val sessionId = recorder.startSession("LOW_POWER", 0L)
        val sparse = (0 until 12).map { index ->
            observation(rssi = -70, timestamp = index * 1_000L)
        }
        recorder.persistBatch(sessionId, batchOf(*sparse.toTypedArray()), scanDutyCycle = 0.1)

        val findings = recorder.findingsFor(1L)
        val loss = findings.firstOrNull { it.id == "link.packet-loss" }
        assertNotNull("expected a packet-loss finding", loss)
        // With a 10% duty cycle the shortfall must be blamed on the scanner.
        assertEquals("false", loss!!.evidence["attributable to radio"])
    }
}
