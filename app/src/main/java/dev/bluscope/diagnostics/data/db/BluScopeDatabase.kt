package dev.bluscope.diagnostics.data.db

import androidx.room.Database
import androidx.room.RoomDatabase

@Database(
    entities = [
        ScanSessionEntity::class,
        PeerEntity::class,
        RssiSampleEntity::class,
        FindingEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
abstract class BluScopeDatabase : RoomDatabase() {
    abstract fun dao(): BluScopeDao

    companion object {
        const val NAME = "bluscope.db"
    }
}
