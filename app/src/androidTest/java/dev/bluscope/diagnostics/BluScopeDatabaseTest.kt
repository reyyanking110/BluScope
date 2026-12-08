package dev.bluscope.diagnostics

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.bluscope.diagnostics.data.db.BluScopeDatabase
import dev.bluscope.diagnostics.data.db.PeerEntity
import dev.bluscope.diagnostics.data.db.RssiSampleEntity
import dev.bluscope.diagnostics.data.db.ScanSessionEntity
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * On-device database test. Verifies the schema actually creates on SQLite and that the
 * foreign-key cascade behaves — something an in-memory JVM test cannot fully prove.
 */
@RunWith(AndroidJUnit4::class)
class BluScopeDatabaseTest {

    private lateinit var database: BluScopeDatabase

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            BluScopeDatabase::class.java,
        ).build()
    }

    @After
    fun tearDown() = database.close()

    @Test
    fun schemaCreatesAndCascades() = runBlocking {
        val dao = database.dao()
        val sessionId = dao.insertSession(
            ScanSessionEntity(startedAtMillis = 1_000L, scanModeLabel = "BALANCED"),
        )
        assertTrue(sessionId > 0)

        val peerId = dao.upsertPeer(
            PeerEntity(
                sessionId = sessionId,
                canonicalKey = "addr:AA:BB:CC:DD:EE:FF",
                address = "AA:BB:CC:DD:EE:FF",
                displayName = "Peer",
                transport = "LE",
                firstSeenMillis = 1_000L,
                lastSeenMillis = 2_000L,
                latestRssi = -70,
                filteredRssi = -70.5,
                estimatedDistanceMeters = 3.0,
                sampleCount = 3,
                worstSeverity = "INFO",
                manufacturerName = null,
                txPowerDbm = -59,
            ),
        )
        assertTrue(peerId > 0)

        dao.insertSamples(
            (0 until 3).map { index ->
                RssiSampleEntity(
                    peerId = peerId,
                    rssi = -70 + index,
                    timestampMillis = 1_000L + index * 100L,
                    source = "ADVERTISEMENT",
                )
            },
        )
        assertEquals(3, dao.samplesFor(peerId).size)
        assertEquals(1, dao.peerCount(sessionId))

        // Cascades must clean up children so a long-lived install does not leak rows.
        dao.deleteSession(sessionId)
        assertEquals(0, dao.peerCount(sessionId))
        assertEquals(0, dao.samplesFor(peerId).size)
    }

    @Test
    fun uniquePeerKeyPerSessionIsEnforced() = runBlocking {
        val dao = database.dao()
        val sessionId = dao.insertSession(
            ScanSessionEntity(startedAtMillis = 0L, scanModeLabel = "BALANCED"),
        )
        val peer = PeerEntity(
            sessionId = sessionId,
            canonicalKey = "addr:11:22:33:44:55:66",
            address = "11:22:33:44:55:66",
            displayName = null,
            transport = "LE",
            firstSeenMillis = 0L,
            lastSeenMillis = 0L,
            latestRssi = -60,
            filteredRssi = -60.0,
            estimatedDistanceMeters = 1.0,
            sampleCount = 1,
            worstSeverity = "INFO",
            manufacturerName = null,
            txPowerDbm = null,
        )
        dao.upsertPeer(peer)
        // A second insert with id = 0 must create a *new* row for a different key only;
        // re-using the same key in the same session violates the unique index.
        val result = runCatching {
            dao.upsertPeer(peer.copy(address = "11:22:33:44:55:66"))
        }
        assertTrue("duplicate canonical key should be rejected", result.isFailure)
    }
}
