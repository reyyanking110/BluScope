// Type-only stand-ins for androidx.room (the real artifact + KSP are unreachable here).
// Signatures mirror the published API so misuse in the app still fails to compile.
package androidx.room

import kotlin.reflect.KClass

@Retention(AnnotationRetention.RUNTIME) @Target(AnnotationTarget.CLASS)
annotation class Entity(
    val tableName: String = "",
    val indices: Array<Index> = [],
    val foreignKeys: Array<ForeignKey> = [],
    val primaryKeys: Array<String> = [],
)
@Retention(AnnotationRetention.RUNTIME)
@Target(AnnotationTarget.FIELD, AnnotationTarget.FUNCTION, AnnotationTarget.VALUE_PARAMETER, AnnotationTarget.PROPERTY_GETTER)
annotation class PrimaryKey(val autoGenerate: Boolean = false)
@Retention(AnnotationRetention.RUNTIME)
@Target(AnnotationTarget.FIELD, AnnotationTarget.FUNCTION, AnnotationTarget.PROPERTY_GETTER)
annotation class ColumnInfo(val name: String = "", val typeAffinity: Int = 0)
@Retention(AnnotationRetention.RUNTIME) @Target(AnnotationTarget.CLASS)
annotation class Index(vararg val value: String, val unique: Boolean = false)
@Retention(AnnotationRetention.RUNTIME) @Target(AnnotationTarget.CLASS)
annotation class ForeignKey(
    val entity: KClass<*>,
    val parentColumns: Array<String> = [],
    val childColumns: Array<String> = [],
    val onDelete: Int = NO_ACTION,
    val onUpdate: Int = NO_ACTION,
    val deferred: Boolean = false,
) {
    companion object {
        const val NO_ACTION = 1
        const val RESTRICT = 2
        const val SET_NULL = 3
        const val SET_DEFAULT = 4
        const val CASCADE = 5
    }
}
@Retention(AnnotationRetention.RUNTIME) @Target(AnnotationTarget.CLASS) annotation class Dao
@Retention(AnnotationRetention.RUNTIME) @Target(AnnotationTarget.CLASS)
annotation class Database(val entities: Array<KClass<*>> = [], val version: Int = 1, val exportSchema: Boolean = true)
@Retention(AnnotationRetention.RUNTIME) @Target(AnnotationTarget.FUNCTION) annotation class Insert(val onConflict: Int = 3)
@Retention(AnnotationRetention.RUNTIME) @Target(AnnotationTarget.FUNCTION) annotation class Upsert
@Retention(AnnotationRetention.RUNTIME) @Target(AnnotationTarget.FUNCTION) annotation class Query(val value: String)
@Retention(AnnotationRetention.RUNTIME) @Target(AnnotationTarget.FUNCTION) annotation class Transaction

object OnConflictStrategy { const val ABORT = 3; const val REPLACE = 1; const val IGNORE = 5 }

abstract class RoomDatabase {
    abstract fun close()
    open fun clearAllTables() {}
}

object Room {
    /** Mirrors `Room.databaseBuilder(Context, Class<T>, String)`. */
    @JvmStatic
    fun <T : RoomDatabase> databaseBuilder(context: android.content.Context, klass: Class<T>, name: String?): Builder<T> = Builder()

    class Builder<T : RoomDatabase> {
        fun fallbackToDestructiveMigrationOnDowngrade(): Builder<T> = this
        fun fallbackToDestructiveMigration(): Builder<T> = this
        fun allowMainThreadQueries(): Builder<T> = this
        fun setJournalMode(mode: Int): Builder<T> = this
        fun build(): T = throw UnsupportedOperationException("stub")
    }
}
