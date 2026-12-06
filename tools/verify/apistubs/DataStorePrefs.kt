package androidx.datastore.preferences.core

import androidx.datastore.core.DataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

class Preferences internal constructor(internal val map: MutableMap<Key<*>, Any?>) {
    @Suppress("UNCHECKED_CAST")
    operator fun <T> get(key: Key<T>): T? = map[key] as T?
    companion object { val empty: Preferences = Preferences(mutableMapOf()) }
    class Key<T> internal constructor(val name: String)
}

fun booleanPreferencesKey(name: String): Preferences.Key<Boolean> = Preferences.Key(name)
fun stringPreferencesKey(name: String): Preferences.Key<String> = Preferences.Key(name)
fun intPreferencesKey(name: String): Preferences.Key<Int> = Preferences.Key(name)
fun longPreferencesKey(name: String): Preferences.Key<Long> = Preferences.Key(name)

class MutablePreferences internal constructor(internal val map: MutableMap<Preferences.Key<*>, Any?>) {
    operator fun <T> set(key: Preferences.Key<T>, value: T) { map[key] = value }
    operator fun <T> get(key: Preferences.Key<T>): T? { @Suppress("UNCHECKED_CAST") return map[key] as T? }
    fun toPreferences(): Preferences = Preferences(map.toMutableMap())
}

fun Preferences.toMutablePreferences(): MutablePreferences = MutablePreferences(map.toMutableMap())

suspend fun DataStore<Preferences>.edit(transform: suspend (MutablePreferences) -> Unit): Preferences {
    val mutable = Preferences.empty.toMutablePreferences()
    transform(mutable)
    return mutable.toPreferences()
}
