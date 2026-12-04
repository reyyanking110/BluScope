package dev.bluscope.diagnostics.export

import java.util.Locale

/**
 * CSV export.
 *
 * Shape: a long-format "section, key, value, unit, provenance" table rather than a wide
 * one-row-per-device sheet. Long format was chosen deliberately:
 *  - it survives schema growth without breaking a consumer's column mapping;
 *  - it keeps the provenance and unit attached to every single number, which a wide
 *    sheet cannot do without exploding into dozens of columns;
 *  - it diff's and sorts usefully in a spreadsheet.
 *
 * RFC 4180 quoting is applied (fields with commas, quotes or newlines are quoted and
 * inner quotes doubled). Empty cells are emitted as empty, never as "0" — a spreadsheet
 * reading a missing measurement as zero is exactly the failure this project avoids.
 */
class CsvExporter {

    fun export(data: ReportData): String = buildString {
        appendLine(csvLine("section", "key", "value", "unit", "provenance", "note"))

        appendLine(csvLine("meta", "schemaVersion", "1", "", "", ""))
        appendLine(csvLine("meta", "generatedAtMillis", data.generatedAtMillis.toString(), "", "", ""))
        appendLine(csvLine("device", "name", data.deviceName ?: "", "", "", ""))
        appendLine(csvLine("device", "address", data.address, "", "", ""))
        appendLine(csvLine("device", "transports", data.transports.joinToString("+"), "", "", ""))

        data.capabilities.forEach { capability ->
            appendLine(
                csvLine(
                    "capability",
                    capability.label,
                    capability.state,
                    "",
                    "",
                    "${capability.detail} ${capability.evidence}".trim(),
                ),
            )
        }

        data.battery?.let { battery ->
            appendLine(
                csvLine(
                    "battery",
                    "levelPercent",
                    num(battery.levelPercent, 1),
                    "%",
                    "measured",
                    battery.levelNote ?: "",
                ),
            )
            appendLine(csvLine("battery", "voltageVolts", num(battery.voltageVolts, 3), "V", "measured", ""))
            appendLine(csvLine("battery", "currentAmps", num(battery.currentAmps, 3), "A", "measured", ""))
            appendLine(csvLine("battery", "temperatureCelsius", num(battery.temperatureCelsius, 1), "°C", "measured", ""))
            appendLine(csvLine("battery", "designCapacityMah", num(battery.designCapacityMah, 0), "mAh", "measured", ""))
            appendLine(csvLine("battery", "charging", battery.charging?.toString() ?: "", "", "measured", ""))
            appendLine(csvLine("battery", "caseLevelPercent", num(battery.caseLevelPercent, 1), "%", "advertised", battery.caseSource ?: ""))
            appendLine(csvLine("battery", "caseVendor", battery.caseVendor ?: "", "", "", ""))
        }

        data.deviceInformation?.let { info ->
            appendLine(csvLine("deviceInformation", "manufacturer", info.manufacturer ?: "", "", "measured", ""))
            appendLine(csvLine("deviceInformation", "model", info.model ?: "", "", "measured", ""))
            appendLine(csvLine("deviceInformation", "serial", info.serial ?: "", "", "measured", ""))
            appendLine(csvLine("deviceInformation", "hardware", info.hardware ?: "", "", "measured", ""))
            appendLine(csvLine("deviceInformation", "firmware", info.firmware ?: "", "", "measured", ""))
            appendLine(csvLine("deviceInformation", "software", info.software ?: "", "", "measured", ""))
            appendLine(csvLine("deviceInformation", "systemId", info.systemId ?: "", "", "measured", ""))
            appendLine(csvLine("deviceInformation", "pnpId", info.pnpId ?: "", "", "measured", ""))
        }

        data.telemetry.forEach { row ->
            appendLine(
                csvLine(
                    "telemetry",
                    row.metric,
                    row.textValue ?: num(row.value, 3),
                    row.unit,
                    row.provenance,
                    row.note ?: "",
                ),
            )
        }

        with(data.linkMetrics) {
            appendLine(csvLine("link", "filteredRssiDbm", num(filteredRssiDbm, 1), "dBm", "measured", ""))
            appendLine(csvLine("link", "rawRssiDbm", rawRssiDbm?.toString() ?: "", "dBm", "measured", ""))
            appendLine(csvLine("link", "jitterDb", num(jitterDb, 2), "dB", "estimated", ""))
            appendLine(csvLine("link", "trendDbPerMinute", num(trendDbPerMinute, 2), "dB/min", "estimated", ""))
            appendLine(csvLine("link", "estimatedDistanceMetres", num(estimatedDistanceMetres, 2), "m", "estimated", ""))
            appendLine(csvLine("link", "packetLossPercent", num(packetLossPercent, 1), "%", "estimated", ""))
            appendLine(csvLine("link", "advertisingIntervalMillis", advertisingIntervalMillis?.toString() ?: "", "ms", "measured", ""))
            appendLine(csvLine("link", "connectionIntervalMillis", num(connectionIntervalMillis, 2), "ms", "measured", ""))
            appendLine(csvLine("link", "theoreticalThroughputKbps", num(theoreticalThroughputKbps, 1), "kbit/s", "estimated", ""))
            appendLine(csvLine("link", "mtu", mtu?.toString() ?: "", "bytes", "measured", ""))
            appendLine(csvLine("link", "quality", quality, "", "", ""))
        }

        data.bms?.let { bms ->
            appendLine(csvLine("bms", "protocol", bms.protocol, "", "", ""))
            appendLine(csvLine("bms", "support", bms.support, "", "", ""))
            appendLine(csvLine("bms", "packVoltageVolts", num(bms.packVoltageVolts, 2), "V", "measured", ""))
            appendLine(csvLine("bms", "packCurrentAmps", num(bms.packCurrentAmps, 2), "A", "measured", ""))
            appendLine(csvLine("bms", "stateOfChargePercent", num(bms.stateOfChargePercent, 1), "%", "measured", ""))
            appendLine(csvLine("bms", "designCapacityAh", num(bms.designCapacityAh, 2), "Ah", "measured", ""))
            appendLine(csvLine("bms", "cycleCount", bms.cycleCount?.toString() ?: "", "", "measured", ""))
            appendLine(csvLine("bms", "cellCount", bms.cellCount.toString(), "", "measured", ""))
            bms.cellVoltagesVolts.forEachIndexed { index, volts ->
                appendLine(csvLine("bmsCell", "cell${index + 1}Volts", num(volts, 3), "V", "measured", ""))
            }
            bms.temperaturesCelsius.forEachIndexed { index, celsius ->
                appendLine(csvLine("bmsTemperature", "sensor${index + 1}Celsius", num(celsius, 1), "°C", "measured", ""))
            }
            bms.notes.forEachIndexed { index, note ->
                appendLine(csvLine("bms", "note${index + 1}", note, "", "", ""))
            }
        }

        data.findings.forEach { finding ->
            appendLine(
                csvLine(
                    "finding",
                    finding.title,
                    finding.severity,
                    "",
                    "",
                    listOfNotNull(finding.detail, finding.remediation)
                        .joinToString(" | "),
                ),
            )
        }

        data.caveats.forEachIndexed { index, caveat ->
            appendLine(csvLine("caveat", "caveat${index + 1}", caveat, "", "", ""))
        }
    }

    /** RFC 4180 field joining with minimal quoting. */
    internal fun csvLine(vararg fields: String): String =
        fields.joinToString(",") { escape(it) }

    internal fun escape(field: String): String {
        val needsQuoting = field.any { it == ',' || it == '"' || it == '\n' || it == '\r' }
        return if (needsQuoting) {
            "\"" + field.replace("\"", "\"\"") + "\""
        } else {
            field
        }
    }

    /** Locale-stable numeric rendering; empty string when the value is absent. */
    internal fun num(value: Double?, decimals: Int): String {
        if (value == null) return ""
        return String.format(Locale.US, "%.${decimals}f", value)
    }

    companion object {
        const val FILE_EXTENSION = "csv"
        const val MIME_TYPE = "text/csv"
    }
}
