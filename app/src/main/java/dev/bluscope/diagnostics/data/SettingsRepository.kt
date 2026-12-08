package dev.bluscope.diagnostics.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore(name = "bluscope_settings")

/** Operator preferences. All defaults are the ones we would ship to a field team. */
@Singleton
class SettingsRepository @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private object Keys {
        val SIMULATION = booleanPreferencesKey("simulation_mode")
        val SCAN_MODE = stringPreferencesKey("scan_mode")
        val SHOW_RAW_RSSI = booleanPreferencesKey("show_raw_rssi")
        val UNITS_METRIC = booleanPreferencesKey("units_metric")
    }

    val simulationMode: Flow<Boolean> = context.dataStore.data.map { it[Keys.SIMULATION] ?: false }

    val scanModeName: Flow<String> = context.dataStore.data.map { it[Keys.SCAN_MODE] ?: "BALANCED" }

    val showRawRssi: Flow<Boolean> = context.dataStore.data.map { it[Keys.SHOW_RAW_RSSI] ?: true }

    val metricUnits: Flow<Boolean> = context.dataStore.data.map { it[Keys.UNITS_METRIC] ?: true }

    suspend fun setSimulationMode(enabled: Boolean) {
        context.dataStore.edit { it[Keys.SIMULATION] = enabled }
    }

    suspend fun setScanMode(name: String) {
        context.dataStore.edit { it[Keys.SCAN_MODE] = name }
    }

    suspend fun setShowRawRssi(enabled: Boolean) {
        context.dataStore.edit { it[Keys.SHOW_RAW_RSSI] = enabled }
    }

    suspend fun setMetricUnits(enabled: Boolean) {
        context.dataStore.edit { it[Keys.UNITS_METRIC] = enabled }
    }
}
