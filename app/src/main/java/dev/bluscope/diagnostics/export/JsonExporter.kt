package dev.bluscope.diagnostics.export

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * JSON export.
 *
 * Written with the JSON tree API rather than @Serializable data classes so that:
 *  - absent values serialise as JSON `null`, never as 0 or "" (a downstream consumer must
 *    be able to tell "not measured" from "measured zero");
 *  - the schema is explicit in one readable place, which matters when this feeds a ticket
 *    template or a support ticket parser;
 *  - no serializer is generated for domain classes, so the domain model stays free of
 *    export concerns.
 *
 * Schema is versioned by [SCHEMA_VERSION] so consumers can pin to a format.
 */
class JsonExporter {

    private val json = Json {
        // Pretty output: these reports are read by humans in tickets before they are
        // parsed by anything.
        prettyPrint = true
    }

    /**
     * The pretty-printed tree. `Json.encodeToString` only takes a `KSerializer` or a
     * `@Serializable` type, and `JsonElement` is neither, so the faithful path for
     * converting a tree to text is `JsonElement.toString()`, which delegates to the
     * configured `Json` instance and therefore honours [Json.prettyPrint].
     */
    fun export(data: ReportData): String = json.encodeToString(JsonElement.serializer(), toJson(data))

    fun toJson(data: ReportData): JsonObject = buildJsonObject {
        put("schemaVersion", SCHEMA_VERSION)
        put("generatedAtMillis", data.generatedAtMillis)
        put("generator", "BlueScope")

        putJsonObject("device") {
            put("name", data.deviceName)
            put("address", data.address)
            putJsonArray("transports") {
                data.transports.forEach { add(JsonPrimitive(it)) }
            }
        }

        putJsonArray("capabilities") {
            data.capabilities.forEach { capability ->
                add(
                    buildJsonObject {
                        put("id", capability.id)
                        put("label", capability.label)
                        put("state", capability.stateCode)
                        put("stateLabel", capability.state)
                        put("detail", capability.detail)
                        put("evidence", capability.evidence)
                    },
                )
            }
        }

        data.battery?.let { battery ->
            putJsonObject("battery") {
                put("levelPercent", battery.levelPercent)
                put("levelNote", battery.levelNote)
                put("voltageVolts", battery.voltageVolts)
                put("currentAmps", battery.currentAmps)
                put("temperatureCelsius", battery.temperatureCelsius)
                put("designCapacityMah", battery.designCapacityMah)
                put("charging", battery.charging)
                put("caseLevelPercent", battery.caseLevelPercent)
                put("caseVendor", battery.caseVendor)
                put("caseSource", battery.caseSource)
                put("provenance", "measured")
            }
        } ?: put("battery", JsonNull)

        data.deviceInformation?.let { info ->
            putJsonObject("deviceInformation") {
                put("manufacturer", info.manufacturer)
                put("model", info.model)
                put("serial", info.serial)
                put("hardware", info.hardware)
                put("firmware", info.firmware)
                put("software", info.software)
                put("systemId", info.systemId)
                put("pnpId", info.pnpId)
            }
        } ?: put("deviceInformation", JsonNull)

        putJsonArray("telemetry") {
            data.telemetry.forEach { row ->
                add(
                    buildJsonObject {
                        put("metric", row.metric)
                        put("value", row.value)
                        put("unit", row.unit)
                        put("provenance", row.provenance)
                        put("textValue", row.textValue)
                        put("note", row.note)
                    },
                )
            }
        }

        putJsonObject("link") {
            with(data.linkMetrics) {
                put("filteredRssiDbm", filteredRssiDbm)
                put("rawRssiDbm", rawRssiDbm)
                put("jitterDb", jitterDb)
                put("trendDbPerMinute", trendDbPerMinute)
                put("estimatedDistanceMetres", estimatedDistanceMetres)
                put("packetLossPercent", packetLossPercent)
                put("advertisingIntervalMillis", advertisingIntervalMillis)
                put("connectionIntervalMillis", connectionIntervalMillis)
                put("theoreticalThroughputKbps", theoreticalThroughputKbps)
                put("mtu", mtu)
                put("quality", quality)
            }
        }

        data.bms?.let { bms ->
            putJsonObject("bms") {
                put("protocol", bms.protocol)
                put("support", bms.support)
                put("packVoltageVolts", bms.packVoltageVolts)
                put("packCurrentAmps", bms.packCurrentAmps)
                put("stateOfChargePercent", bms.stateOfChargePercent)
                put("designCapacityAh", bms.designCapacityAh)
                put("cycleCount", bms.cycleCount)
                put("cellCount", bms.cellCount)
                putJsonArray("cellVoltagesVolts") {
                    bms.cellVoltagesVolts.forEach { add(JsonPrimitive(it)) }
                }
                putJsonArray("temperaturesCelsius") {
                    bms.temperaturesCelsius.forEach { add(JsonPrimitive(it)) }
                }
                putJsonArray("notes") { bms.notes.forEach { add(JsonPrimitive(it)) } }
            }
        } ?: put("bms", JsonNull)

        putJsonArray("findings") {
            data.findings.forEach { finding ->
                add(
                    buildJsonObject {
                        put("severity", finding.severity)
                        put("category", finding.category)
                        put("title", finding.title)
                        put("detail", finding.detail)
                        put("remediation", finding.remediation)
                        putJsonObject("evidence") {
                            finding.evidence.forEach { (key, value) -> put(key, value) }
                        }
                    },
                )
            }
        }

        putJsonArray("caveats") { data.caveats.forEach { add(JsonPrimitive(it)) } }
    }

    // --- Null-safe helpers ---------------------------------------------------------
    // kotlinx.serialization's put(key, String?) would emit JsonNull already, but the
    // numeric overloads require non-null. These keep absent values strictly null.

    private fun JsonObjectBuilder.put(key: String, value: Double?) {
        put(key, if (value == null) JsonNull else JsonPrimitive(value))
    }

    private fun JsonObjectBuilder.put(key: String, value: Int?) {
        put(key, if (value == null) JsonNull else JsonPrimitive(value))
    }

    private fun JsonObjectBuilder.put(key: String, value: Long?) {
        put(key, if (value == null) JsonNull else JsonPrimitive(value))
    }

    private fun JsonObjectBuilder.put(key: String, value: Boolean?) {
        put(key, if (value == null) JsonNull else JsonPrimitive(value))
    }

    companion object {
        const val SCHEMA_VERSION = 1
        const val FILE_EXTENSION = "json"
        const val MIME_TYPE = "application/json"
    }
}
