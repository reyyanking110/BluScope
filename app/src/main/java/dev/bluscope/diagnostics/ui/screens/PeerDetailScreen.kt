package dev.bluscope.diagnostics.ui.screens

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.bluscope.diagnostics.core.model.LinkQuality
import dev.bluscope.diagnostics.core.model.Severity
import dev.bluscope.diagnostics.ui.components.FindingCard
import dev.bluscope.diagnostics.ui.components.MetricRow
import dev.bluscope.diagnostics.ui.components.RssiSparkline
import dev.bluscope.diagnostics.ui.components.StatusPill
import dev.bluscope.diagnostics.ui.theme.BluScopeColors
import dev.bluscope.diagnostics.ui.theme.NumericStyle

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PeerDetailScreen(
    onBack: () -> Unit,
    viewModel: PeerDetailViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val shareReport: () -> Unit = {
        viewModel.buildShareText()?.let { text ->
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, "BlueScope report")
                putExtra(Intent.EXTRA_TEXT, text)
            }
            context.startActivity(Intent.createChooser(intent, "Share diagnostic report"))
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                title = {
                    Column {
                        Text(
                            text = state.displayName ?: "Unnamed device",
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = state.address,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                actions = {
                    if (!state.loading) {
                        StatusPill(
                            text = state.worstSeverity.label,
                            color = BluScopeColors.forSeverity(state.worstSeverity),
                        )
                        IconButton(onClick = shareReport, enabled = !state.loading) {
                            Icon(Icons.Default.Share, contentDescription = "Share report")
                        }
                    }
                },
            )
        },
    ) { padding ->
        if (state.error != null) {
            Column(
                Modifier.padding(padding).fillMaxSize().padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("Could not load peer", style = MaterialTheme.typography.titleMedium)
                state.error?.let {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            return@Scaffold
        }

        LazyColumn(
            modifier = Modifier.padding(padding).fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                SignalCard(state)
            }
            item {
                MetricsCard(state)
            }
            if (state.findings.isNotEmpty()) {
                item {
                    Text(
                        "Diagnosis",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
                items(state.findings, key = { it.id }) { finding ->
                    FindingCard(finding)
                }
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}

@Composable
private fun SignalCard(state: PeerDetailUiState) {
    val metrics = state.metrics
    val qualityColor = when (metrics.quality) {
        LinkQuality.EXCELLENT -> BluScopeColors.Healthy
        LinkQuality.GOOD -> BluScopeColors.Healthy
        LinkQuality.FAIR -> BluScopeColors.Warning
        LinkQuality.POOR -> BluScopeColors.Warning
        LinkQuality.UNUSABLE -> BluScopeColors.Critical
        LinkQuality.UNKNOWN -> BluScopeColors.Info
    }

    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = metrics.filteredRssiDbm?.let { "%.1f".format(it) } ?: "—",
                        style = NumericStyle.copy(
                            fontSize = MaterialTheme.typography.displaySmall.fontSize,
                            fontWeight = FontWeight.Bold,
                        ),
                        color = BluScopeColors.forRssi(metrics.filteredRssiDbm?.toInt()),
                    )
                    Text(
                        "filtered dBm",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    StatusPill(text = metrics.quality.label, color = qualityColor)
                    Spacer(Modifier.height(6.dp))
                    metrics.estimatedDistanceMeters?.let {
                        Text(
                            "≈ ${"%.1f".format(it)} m",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            RssiSparkline(
                samples = state.samples,
                modifier = Modifier.fillMaxWidth().height(120.dp),
                lineColor = BluScopeColors.SignalBlue,
            )
            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                Text(
                    "-100 dBm",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    "-30 dBm",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            state.distanceBandMeters?.let { band ->
                Spacer(Modifier.height(8.dp))
                Text(
                    "Range band ${"%.1f".format(band.start)} – ${"%.1f".format(band.endInclusive)} m " +
                        "(RSSI-derived, ±1σ)",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun MetricsCard(state: PeerDetailUiState) {
    val m = state.metrics
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(
                "Link metrics",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(4.dp))
            MetricRow("Raw RSSI", m.rawRssiDbm?.let { "$it dBm" } ?: "—")
            MetricRow("Filtered RSSI", m.filteredRssiDbm?.let { "%.2f dBm".format(it) } ?: "—")
            MetricRow("Jitter (σ)", m.rssiStdDevDb?.let { "± %.2f dB".format(it) } ?: "—")
            MetricRow(
                "Trend",
                m.rssiTrendDbPerMinute?.let { "%+.2f dB/min".format(it) } ?: "—",
            )
            MetricRow("Est. distance", m.estimatedDistanceMeters?.let { "%.2f m".format(it) } ?: "—")
            MetricRow("Packet loss", m.packetLossPercent?.let { "%.1f %%".format(it) } ?: "—")
            MetricRow("Advert interval", m.advertisingIntervalMillis?.let { "$it ms" } ?: "—")
            MetricRow(
                "Connection interval",
                m.connectionIntervalMillis?.let { "%.2f ms".format(it) } ?: "—",
            )
            MetricRow(
                "Throughput ceiling",
                m.theoreticalThroughputKbps?.let { "%.1f kbit/s".format(it) } ?: "—",
            )
            MetricRow("MTU", m.mtu?.toString() ?: "—")
            MetricRow("Peer TX power", m.txPowerDbm?.let { "$it dBm" } ?: "—")
            MetricRow("Transport", state.transport)
            MetricRow("Samples", state.samples.size.toString())
        }
    }
}
