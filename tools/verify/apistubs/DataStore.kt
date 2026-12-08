package androidx.datastore.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import kotlin.properties.ReadOnlyProperty
import kotlin.reflect.KProperty

/** Mirrors `androidx.datastore.preferences.preferencesDataStore` (property delegate). */
fun preferencesDataStore(name: String): ReadOnlyProperty<Context, DataStore<Preferences>> =
    object : ReadOnlyProperty<Context, DataStore<Preferences>> {
        override fun getValue(thisRef: Context, property: KProperty<*>): DataStore<Preferences> = Store
    }

private val Store: DataStore<Preferences> = object : DataStore<Preferences> {
    override val data = kotlinx.coroutines.flow.MutableStateFlow(Preferences.empty)
}
