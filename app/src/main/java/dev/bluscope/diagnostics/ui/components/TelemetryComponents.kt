package dev.bluscope.diagnostics.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.bluscope.diagnostics.capability.CapabilityAnalyzer
import dev.bluscope.diagnostics.capability.CapabilityState
import dev.bluscope.diagnostics.core.model.BatteryInfo
import dev.bluscope.diagnostics.core.model.DeviceInformation
import dev.bluscope.diagnostics.core.model.Metric
import dev.bluscope.diagnostics.core.model.Provenance
import dev.bluscope.diagnostics.core.model.TelemetryValue
import dev.bluscope.diagnostics.ui.theme.BluScopeColors
import dev.bluscope.diagnostics.ui.theme.NumericStyle
import java.util.Locale

/**
 * Telemetry presentation.
 *
 * The single rule this file enforces visually: a value that was not obtained is rendered
 * as "Not reported" with an explanation, never as 0, "—" or an empty row that looks like
 * zero. Each value also shows its provenance chip so "measured" and "estimated" are
 * distinguishable at a glance.
 */
object TelemetryText {

    fun render(value: TelemetryValue): String = when {
        value.value != null -> {
            val unit = if (value.unit.isNotBlank()) " ${value.unit}" else ""
            String.format(Locale.US, "%.1f", value.value) + unit
        }
        !value.raw.isNullOrBlank() -> value.raw
        else -> UNAVAILABLE
    }

    const val UNAVAILABLE = "Not reported"
}

@Composable
fun ProvenanceChip(provenance: Provenance) {
    val color = when (provenance) {
        Provenance.MEASURED -> BluScopeColors.Healthy
        Provenance.ADVERTISED -> BluScopeColors.Notice
        Provenance.ESTIMATED -> BluScopeColors.Warning
        Provenance.INFERRED -> BluScopeColors.Info
    }
    StatusPill(text = provenance.label, color = color)
}

@Composable
fun SectionCard(title: String, content: @Composable () -> Unit) {
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(8.dp))
            content()
        }
    }
}

/**
 * Battery card. Shows only what the device reported, and says why when something is
 * missing rather than leaving a bare blank.
 */
@Composable
fun BatteryCard(battery: BatteryInfo?, casePercent: Double?, caseVendor: String?) {
    SectionCard("Battery") {
        if (battery == null) {
            Text(
                "This device has not reported a battery level. The SIG Battery Service " +
                    "(0x180F) is optional; devices without it simply have no battery " +
                    "characteristic to read.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            return@SectionCard
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = battery.levelPercent.value?.let { String.format(Locale.US, "%.0f%%", it) }
                    ?: TelemetryText.UNAVAILABLE,
                style = NumericStyle.copy(
                    fontSize = MaterialTheme.typography.headlineMedium.fontSize,
                    fontWeight = FontWeight.Bold,
                ),
                color = battery.levelPercent.value?.let {
                    if (it <= 20.0) BluScopeColors.Warning else BluScopeColors.Healthy
                } ?: MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.width(10.dp))
            ProvenanceChip(battery.levelPercent.provenance)
        }
        battery.levelPercent.note?.let {
            Text(
                it,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(8.dp))

        // Only fields that exist are listed. Absent ones are called out once, below.
        battery.voltage?.let { MetricRow("Voltage", TelemetryText.render(it)) }
        battery.current?.let { MetricRow("Current", TelemetryText.render(it)) }
        battery.temperature?.let { MetricRow("Temperature", TelemetryText.render(it)) }
        battery.designCapacityMah?.let { MetricRow("Design capacity", TelemetryText.render(it)) }
        battery.powerState?.let {
            MetricRow("Power state", it.note ?: TelemetryText.render(it))
        }

        val missing = buildList {
            if (battery.voltage == null) add("voltage")
            if (battery.current == null) add("current")
            if (battery.temperature == null) add("temperature")
            if (battery.designCapacityMah == null) add("capacity")
        }
        if (missing.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Text(
                "Not exposed by this device: ${missing.joinToString(", ")}. These are not " +
                    "part of the SIG Battery Service, so BlueScope does not estimate them.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        if (casePercent != null) {
            Spacer(Modifier.height(8.dp))
            MetricRow(
                "Case battery",
                String.format(Locale.US, "%.0f%%", casePercent) + (caseVendor?.let { " · $it" } ?: ""),
            )
        }
    }
}

@Composable
fun DeviceInformationCard(info: DeviceInformation?) {
    SectionCard("Device information") {
        if (info == null) {
            Text(
                "No Device Information Service (0x180A) data. Devices that omit it have no " +
                    "manufacturer, model or firmware characteristics to read.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            return@SectionCard
        }
        info.manufacturer?.let { MetricRow("Manufacturer", it) }
        info.model?.let { MetricRow("Model", it) }
        info.serial?.let { MetricRow("Serial", it) }
        info.hardware?.let { MetricRow("Hardware", it) }
        info.firmware?.let { MetricRow("Firmware", it) }
        info.software?.let { MetricRow("Software", it) }
        info.systemId?.let { MetricRow("System ID", it) }
        info.pnpId?.let { MetricRow("PnP ID", it) }
    }
}

/**
 * Capability table. This is the honest answer to "what can this device do?".
 */
@Composable
fun CapabilityCard(capabilities: List<CapabilityAnalyzer.Capability>) {
    SectionCard("Capabilities") {
        if (capabilities.isEmpty()) {
            Text(
                "No capability information collected yet.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            return@SectionCard
        }
        capabilities.forEach { capability ->
            val color = colorFor(capability.state)
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(capability.label, style = MaterialTheme.typography.bodyMedium)
                    Text(
                        capability.detail,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.width(8.dp))
                StatusPill(text = capability.state.label, color = color)
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            "\"Verified\" means the value was actually read. \"Present, not read\" means the " +
                "device exposes it but no value was obtained. \"Unverified\" means BlueScope " +
                "has no evidence either way.",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private fun colorFor(state: CapabilityState): Color = when (state) {
    CapabilityState.SUPPORTED_AND_READ -> BluScopeColors.Healthy
    CapabilityState.PRESENT_NOT_READ -> BluScopeColors.Notice
    CapabilityState.ABSENT -> BluScopeColors.Info
    CapabilityState.UNVERIFIED -> BluScopeColors.Warning
}

@Composable
fun TelemetryCard(telemetry: List<TelemetryValue>) {
    SectionCard("Telemetry") {
        if (telemetry.isEmpty()) {
            Text(
                "No telemetry characteristics were read from this device.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            return@SectionCard
        }
        telemetry.forEach { value ->
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(value.metric.label, style = MaterialTheme.typography.bodySmall)
                    value.note?.let {
                        Text(
                            it,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Text(TelemetryText.render(value), style = NumericStyle)
                Spacer(Modifier.width(8.dp))
                ProvenanceChip(value.provenance)
            }
        }
    }
}

/** Metric label helper for callers that build rows manually. */
fun metricLabel(metric: Metric): String = metric.label

/** Reason a metric is unavailable, used by callers that want the UI wording. */
fun unavailableReason(metric: Metric): String = when (metric) {
    Metric.BATTERY_VOLTAGE,
    Metric.BATTERY_CURRENT,
    Metric.BATTERY_TEMPERATURE,
    Metric.BATTERY_CAPACITY_MAH,
    -> "Not part of the SIG Battery Service; no vendor characteristic exposed it."
    Metric.CASE_BATTERY_PERCENT,
    Metric.CASE_BATTERY_VOLTAGE,
    -> "Requires a vendor payload layout BlueScope can cite. Not decoded for this device."
    else -> "The device did not report this value."
}

/** Row spacing helper used by the cards above. */
@Composable
fun RowGap(height: Int = 6) {
    Spacer(Modifier.height(height.dp))
}

/** Compact arrangement used by the capability and telemetry lists. */
val CompactArrangement = Arrangement.spacedBy(4.dp)
