package dev.bluscope.diagnostics.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.bluscope.diagnostics.bluetooth.BluetoothRadio
import dev.bluscope.diagnostics.bluetooth.ScanMode
import dev.bluscope.diagnostics.data.SettingsRepository
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class SettingsUiState(
    val simulation: Boolean = false,
    val scanMode: ScanMode = ScanMode.BALANCED,
    val showRawRssi: Boolean = true,
    val metricUnits: Boolean = true,
    val radioSummary: List<Pair<String, String>> = emptyList(),
)

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val settings: SettingsRepository,
    private val radio: BluetoothRadio,
) : ViewModel() {

    private val radioSummary = radio.description().let { d ->
        buildList {
            d.adapterName?.let { add("Adapter" to it) }
            add("LE" to if (d.supportsLe) "supported" else "unsupported")
            add("2M PHY" to if (d.supportsLe2M) "yes" else "no")
            add("Coded PHY" to if (d.supportsLeCoded) "yes" else "no")
            add("Extended advertising" to if (d.supportsExtendedAdvertising) "yes" else "no")
            add("Offloaded batching" to if (d.isOffloadedScanBatchingSupported) "yes" else "no")
            d.maxAdvertisingDataLength?.let { add("Max adv. data" to "$it bytes") }
        }
    }

    val state: StateFlow<SettingsUiState> = combine(
        settings.simulationMode,
        settings.scanModeName,
        settings.showRawRssi,
        settings.metricUnits,
    ) { simulation, modeName, raw, metric ->
        SettingsUiState(
            simulation = simulation,
            scanMode = runCatching { ScanMode.valueOf(modeName) }.getOrDefault(ScanMode.BALANCED),
            showRawRssi = raw,
            metricUnits = metric,
            radioSummary = radioSummary,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SettingsUiState(radioSummary = radioSummary))

    fun setSimulation(enabled: Boolean) = viewModelScope.launch { settings.setSimulationMode(enabled) }

    fun setScanMode(mode: ScanMode) = viewModelScope.launch { settings.setScanMode(mode.name) }

    fun setShowRawRssi(enabled: Boolean) = viewModelScope.launch { settings.setShowRawRssi(enabled) }

    fun setMetricUnits(enabled: Boolean) = viewModelScope.launch { settings.setMetricUnits(enabled) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    viewModel: SettingsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                title = { Text("Settings", fontWeight = FontWeight.SemiBold) },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SettingsCard("Scanning") {
                ToggleRow(
                    title = "Simulation mode",
                    subtitle = "Generate modelled signal data instead of using the radio. " +
                        "Useful on emulators and for demos.",
                    checked = state.simulation,
                    onCheckedChange = viewModel::setSimulation,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    "Scan profile",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ScanMode.entries.forEach { mode ->
                        FilterChip(
                            selected = state.scanMode == mode,
                            onClick = { viewModel.setScanMode(mode) },
                            label = { Text(mode.label) },
                        )
                    }
                }
            }

            SettingsCard("Presentation") {
                ToggleRow(
                    title = "Show raw RSSI",
                    subtitle = "Display the unfiltered reading alongside the smoothed value.",
                    checked = state.showRawRssi,
                    onCheckedChange = viewModel::setShowRawRssi,
                )
                ToggleRow(
                    title = "Metric units",
                    subtitle = "Metres rather than feet for distance estimates.",
                    checked = state.metricUnits,
                    onCheckedChange = viewModel::setMetricUnits,
                )
            }

            SettingsCard("Radio") {
                state.radioSummary.forEach { (label, value) ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            label,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(value, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }

            SettingsCard("About") {
                Text(
                    "BlueScope analyses Bluetooth signal quality, estimates range from path loss, " +
                        "detects interference patterns and explains what it finds. " +
                        "Distance values are estimates from RSSI, not measurements.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun SettingsCard(title: String, content: @Composable () -> Unit) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(
                title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(10.dp))
            content()
        }
    }
}

@Composable
private fun ToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
