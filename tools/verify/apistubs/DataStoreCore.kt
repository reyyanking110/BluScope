// Minimal stand-in for androidx.datastore:core (Google Maven unreachable here).
package androidx.datastore.core

interface DataStore<T> { val data: kotlinx.coroutines.flow.Flow<T> }
