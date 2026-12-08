package dev.bluscope.diagnostics.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BluetoothSearching
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.bluscope.diagnostics.bluetooth.RadioState
import dev.bluscope.diagnostics.core.model.LinkQuality
import dev.bluscope.diagnostics.core.model.Severity
import dev.bluscope.diagnostics.data.ScanStatus
import dev.bluscope.diagnostics.data.db.PeerSummary
import dev.bluscope.diagnostics.ui.components.MetricRow
import dev.bluscope.diagnostics.ui.components.StatusPill
import dev.bluscope.diagnostics.ui.theme.BluScopeColors
import dev.bluscope.diagnostics.ui.theme.NumericStyle

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScanScreen(
    onOpenPeer: (Long) -> Unit,
    onOpenSettings: () -> Unit,
    viewModel: ScanViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("BlueScope", fontWeight = FontWeight.SemiBold)
                        Text(
                            text = radioSubtitle(state.radioState, state.simulation),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                actions = {
                    IconButton(onClick = onOpenSettings) {
                        Icon(Icons.Default.Settings, contentDescription = "Settings")
                    }
                },
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = viewModel::toggleScan,
                icon = {
                    Icon(
                        imageVector = if (state.isScanning) Icons.Default.Pause else Icons.Default.BluetoothSearching,
                        contentDescription = null,
                    )
                },
                text = { Text(if (state.isScanning) "Stop scan" else "Start scan") },
            )
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            ScanHeader(state)
            when {
                state.radioState == RadioState.OFF || state.radioState == RadioState.UNSUPPORTED ->
                    EmptyState(
                        title = if (state.radioState == RadioState.UNSUPPORTED) {
                            "No Bluetooth radio"
                        } else {
                            "Bluetooth is off"
                        },
                        body = "BlueScope needs an enabled Bluetooth radio to scan. " +
                            "Turn Bluetooth on in system settings, or enable simulation mode in Settings.",
                    )

                state.peers.isEmpty() && state.isScanning -> Box(
                    Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator()
                        Spacer(Modifier.height(12.dp))
                        Text(
                            "Listening for advertisements…",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                state.peers.isEmpty() -> EmptyState(
                    title = "No peers yet",
                    body = "Start a scan to collect signal data. BlueScope analyses each peer " +
                        "as it is observed and explains anything it finds unusual.",
                )

                else -> LazyColumn(
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(state.peers, key = { it.id }) { peer ->
                        PeerCard(peer = peer, onClick = { onOpenPeer(peer.id) })
                    }
                    item { Spacer(Modifier.height(88.dp)) }
                }
            }
        }
    }
}

@Composable
private fun ScanHeader(state: ScanUiState) {
    val statusColor = when (state.status) {
        is ScanStatus.Running -> BluScopeColors.Healthy
        is ScanStatus.Starting -> BluScopeColors.Notice
        is ScanStatus.Failed -> BluScopeColors.Critical
        else -> BluScopeColors.Info
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        StatusPill(
            text = when (val s = state.status) {
                is ScanStatus.Running -> "Scanning · ${s.mode.label}"
                is ScanStatus.Starting -> "Starting"
                is ScanStatus.Failed -> "Error"
                is ScanStatus.Finished -> "Stopped"
                ScanStatus.Idle -> "Idle"
            },
            color = statusColor,
        )
        if (state.simulation) {
            StatusPill(text = "Simulated", color = BluScopeColors.Warning)
        }
        Spacer(Modifier.weight(1f))
        Text(
            text = "${state.peers.size} peers",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    (state.status as? ScanStatus.Failed)?.let {
        Text(
            text = it.reason,
            style = MaterialTheme.typography.bodySmall,
            color = BluScopeColors.Critical,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
    }
}

@Composable
private fun PeerCard(peer: PeerSummary, onClick: () -> Unit) {
    val quality = LinkQuality.fromRssi(peer.filteredRssi ?: peer.latestRssi?.toDouble())
    val severity = runCatching { Severity.valueOf(peer.worstSeverity) }.getOrDefault(Severity.INFO)
    val accent = BluScopeColors.forSeverity(severity)

    Card(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SignalGlyph(rssi = peer.latestRssi)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = peer.displayName ?: "Unnamed device",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = buildString {
                            append(peer.address)
                            peer.manufacturerName?.let { append(" · $it") }
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = peer.latestRssi?.let { "$it dBm" } ?: "—",
                        style = NumericStyle,
                        color = BluScopeColors.forRssi(peer.latestRssi),
                    )
                    Text(
                        text = quality.label,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            MetricRow("Transport", peer.transport)
            peer.filteredRssi?.let { MetricRow("Filtered", "%.1f dBm".format(it)) }
            peer.estimatedDistanceMeters?.let { MetricRow("Est. distance", "%.1f m".format(it)) }
            MetricRow("Samples", peer.sampleCount.toString())
            if (severity != Severity.INFO) {
                Spacer(Modifier.height(6.dp))
                StatusPill(text = "${severity.label} finding", color = accent)
            }
        }
    }
}

/** Four-bar signal glyph, the visual shorthand every operator already reads. */
@Composable
private fun SignalGlyph(rssi: Int?, modifier: Modifier = Modifier) {
    val color = BluScopeColors.forRssi(rssi)
    val filled = when {
        rssi == null -> 0
        rssi >= -60 -> 4
        rssi >= -70 -> 3
        rssi >= -80 -> 2
        else -> 1
    }
    Row(
        modifier = modifier.height(24.dp),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        repeat(4) { index ->
            val barHeight = (6 + index * 5).dp
            Box(
                Modifier
                    .width(4.dp)
                    .height(barHeight)
                    .clip(RoundedCornerShape(1.dp))
                    .background(
                        if (index < filled) color else color.copy(alpha = 0.18f),
                    ),
            )
        }
    }
}

@Composable
private fun EmptyState(title: String, body: String) {
    Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                imageVector = Icons.Default.BluetoothSearching,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                modifier = Modifier.size(48.dp),
            )
            Spacer(Modifier.height(12.dp))
            Text(title, style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(6.dp))
            Text(
                body,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

private fun radioSubtitle(state: RadioState, simulation: Boolean): String = when {
    simulation -> "Simulation mode — modelled signal, no radio"
    state == RadioState.ON -> "Bluetooth ready"
    state == RadioState.OFF -> "Bluetooth off"
    state == RadioState.UNSUPPORTED -> "No Bluetooth hardware"
    state == RadioState.TURNING_ON -> "Turning Bluetooth on…"
    state == RadioState.TURNING_OFF -> "Turning Bluetooth off…"
    else -> "Radio state unknown"
}
