package dev.bluscope.diagnostics.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface BluScopeDao {

    // --- Sessions ---------------------------------------------------------------

    @Insert
    suspend fun insertSession(session: ScanSessionEntity): Long

    @Query("UPDATE scan_sessions SET endedAtMillis = :endedAt WHERE id = :sessionId")
    suspend fun endSession(sessionId: Long, endedAt: Long)

    @Query("UPDATE scan_sessions SET peerCount = :count WHERE id = :sessionId")
    suspend fun updatePeerCount(sessionId: Long, count: Int)

    @Query("SELECT * FROM scan_sessions ORDER BY startedAtMillis DESC")
    fun observeSessions(): Flow<List<ScanSessionEntity>>

    @Query("SELECT * FROM scan_sessions WHERE id = :sessionId")
    suspend fun sessionById(sessionId: Long): ScanSessionEntity?

    @Query("SELECT COUNT(*) FROM peers WHERE sessionId = :sessionId")
    suspend fun peerCount(sessionId: Long): Int

    @Query("DELETE FROM scan_sessions WHERE id = :sessionId")
    suspend fun deleteSession(sessionId: Long)

    // --- Peers ------------------------------------------------------------------

    @Upsert
    suspend fun upsertPeer(peer: PeerEntity): Long

    @Query("SELECT * FROM peers WHERE sessionId = :sessionId AND canonicalKey = :canonicalKey LIMIT 1")
    suspend fun peerByKey(sessionId: Long, canonicalKey: String): PeerEntity?

    @Query(
        """
        SELECT id, canonicalKey, address, displayName, transport, latestRssi, filteredRssi,
               estimatedDistanceMeters, sampleCount, worstSeverity, lastSeenMillis, manufacturerName
        FROM peers
        WHERE sessionId = :sessionId
        ORDER BY COALESCE(filteredRssi, latestRssi) DESC, lastSeenMillis DESC
        """,
    )
    fun observePeers(sessionId: Long): Flow<List<PeerSummary>>

    @Query("SELECT * FROM peers WHERE id = :peerId")
    suspend fun peerById(peerId: Long): PeerEntity?

    // --- Samples / findings -----------------------------------------------------

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertSamples(samples: List<RssiSampleEntity>)

    @Query("SELECT * FROM rssi_samples WHERE peerId = :peerId ORDER BY timestampMillis ASC")
    suspend fun samplesFor(peerId: Long): List<RssiSampleEntity>

    @Query("SELECT * FROM rssi_samples WHERE peerId = :peerId ORDER BY timestampMillis ASC")
    fun observeSamples(peerId: Long): Flow<List<RssiSampleEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertFindings(findings: List<FindingEntity>)

    @Query("DELETE FROM findings WHERE peerId = :peerId")
    suspend fun clearFindings(peerId: Long)

    @Query("SELECT * FROM findings WHERE peerId = :peerId")
    suspend fun findingsFor(peerId: Long): List<FindingEntity>

    /** Replaces all findings for a peer in one transaction so the UI never shows a mix. */
    @Transaction
    suspend fun replaceFindings(peerId: Long, findings: List<FindingEntity>) {
        clearFindings(peerId)
        insertFindings(findings)
    }
}
