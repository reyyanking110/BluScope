package dev.bluscope.diagnostics.data.db

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/** One scan session = one period of continuous scanning by the operator. */
@Entity(tableName = "scan_sessions")
data class ScanSessionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val startedAtMillis: Long,
    val endedAtMillis: Long? = null,
    val scanModeLabel: String,
    val peerCount: Int = 0,
    val note: String? = null,
)

@Entity(
    tableName = "peers",
    foreignKeys = [
        ForeignKey(
            entity = ScanSessionEntity::class,
            parentColumns = ["id"],
            childColumns = ["sessionId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("sessionId"), Index(value = ["sessionId", "canonicalKey"], unique = true)],
)
data class PeerEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sessionId: Long,
    val canonicalKey: String,
    val address: String,
    val displayName: String?,
    val transport: String,
    val firstSeenMillis: Long,
    val lastSeenMillis: Long,
    val latestRssi: Int?,
    val filteredRssi: Double?,
    val estimatedDistanceMeters: Double?,
    val sampleCount: Int,
    val worstSeverity: String,
    val manufacturerName: String?,
    val txPowerDbm: Int?,
)

@Entity(
    tableName = "rssi_samples",
    foreignKeys = [
        ForeignKey(
            entity = PeerEntity::class,
            parentColumns = ["id"],
            childColumns = ["peerId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("peerId"), Index(value = ["peerId", "timestampMillis"])],
)
data class RssiSampleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val peerId: Long,
    val rssi: Int,
    val timestampMillis: Long,
    val source: String,
)

/** Findings are persisted so a report can be reopened and audited later. */
@Entity(
    tableName = "findings",
    foreignKeys = [
        ForeignKey(
            entity = PeerEntity::class,
            parentColumns = ["id"],
            childColumns = ["peerId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("peerId")],
)
data class FindingEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val peerId: Long,
    val findingId: String,
    val category: String,
    val severity: String,
    val title: String,
    val detail: String,
    val remediation: String?,
    val evidenceJson: String,
    val generatedAtMillis: Long,
)

/** A peer + its sample count, for the scan list. */
data class PeerSummary(
    val id: Long,
    val canonicalKey: String,
    val address: String,
    val displayName: String?,
    val transport: String,
    val latestRssi: Int?,
    val filteredRssi: Double?,
    val estimatedDistanceMeters: Double?,
    val sampleCount: Int,
    val worstSeverity: String,
    val lastSeenMillis: Long,
    val manufacturerName: String?,
)
