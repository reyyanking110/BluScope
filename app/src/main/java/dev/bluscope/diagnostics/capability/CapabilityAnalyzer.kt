package dev.bluscope.diagnostics.capability

import dev.bluscope.diagnostics.bms.BmsDetector
import dev.bluscope.diagnostics.bms.BmsProtocol
import dev.bluscope.diagnostics.core.model.DiagnosticFinding
import dev.bluscope.diagnostics.core.model.FindingCategory
import dev.bluscope.diagnostics.core.model.Severity
import dev.bluscope.diagnostics.core.model.Transport
import dev.bluscope.diagnostics.gatt.GattUuids

/**
 * Answers "what can this device actually do, and what can BlueScope actually read?"
 *
 * The distinction between those two questions is the whole design. A device may advertise
 * a Battery Service (it *can* report battery) while BlueScope has not connected yet (it
 * *cannot* read it). Conflating them is how diagnostic tools end up claiming capabilities
 * they have not verified.
 *
 * Consequently every capability is reported as [CapabilityState]:
 *  - [CapabilityState.SUPPORTED_AND_READ] — characteristic present AND a value was read.
 *  - [CapabilityState.PRESENT_NOT_READ]   — present in GATT, never read (no connection yet).
 *  - [CapabilityState.ABSENT]             — device does not expose it.
 *  - [CapabilityState.UNVERIFIED]         — never connected, so nothing is known.
 *
 * The analyzer is pure: give it inputs, get a deterministic answer. No I/O.
 */
class CapabilityAnalyzer(
    private val bmsDetector: BmsDetector = BmsDetector(),
) {

    data class Input(
        val address: String,
        val name: String? = null,
        /** True when the device was observed over LE. */
        val seenOverLe: Boolean = false,
        /** True when the device was discovered over Classic (SDP/BR-EDR). */
        val seenOverClassic: Boolean = false,
        /** Service UUIDs from the advertisement (short-form ints where SIG-assigned). */
        val advertisedServiceUuids: Set<Int> = emptySet(),
        /** Raw advertised service UUID strings, for vendor-specific ones. */
        val advertisedServiceUuidStrings: List<String> = emptyList(),
        /** Services discovered after a successful GATT connection. */
        val discoveredServiceUuids: List<String> = emptyList(),
        /** Characteristics for which a raw value was successfully read, keyed by short UUID. */
        val readCharacteristics: Map<Int, ByteArray> = emptyMap(),
        /** Classic profiles the device supports (human labels from SDP). */
        val classicProfiles: Set<String> = emptySet(),
        /** True when a connection was attempted and succeeded at least once. */
        val connectionAttempted: Boolean = false,
        /** Optional first BMS frame, when the caller captured one. */
        val bmsFrame: ByteArray? = null,
        /** Manufacturer ID from the advertisement, used only for vendor identification. */
        val manufacturerId: Int? = null,
        /** Vendor adapter that produced decoded extra telemetry, for the report. */
        val activeVendorAdapter: String? = null,
    )

    data class Capability(
        val id: String,
        val label: String,
        val state: CapabilityState,
        val detail: String,
        /** Provenance of the claim, e.g. "GATT service 0x180F discovered". */
        val evidence: String,
    )

    data class Result(
        val capabilities: List<Capability>,
        val transports: Set<Transport>,
        val bmsProtocol: BmsProtocol,
        val bmsEvidence: List<String>,
        val findings: List<DiagnosticFinding>,
    ) {
        fun state(id: String): CapabilityState =
            capabilities.firstOrNull { it.id == id }?.state ?: CapabilityState.UNVERIFIED

        val readableNow: List<Capability>
            get() = capabilities.filter { it.state == CapabilityState.SUPPORTED_AND_READ }
    }

    fun analyze(input: Input): Result {
        val discovered = input.discoveredServiceUuids.mapNotNull(GattUuids::shortForm).toSet()
        val allServices = discovered + input.advertisedServiceUuids
        val connected = input.connectionAttempted

        val capabilities = buildList {
            add(batteryCapability(allServices, input.readCharacteristics, connected))
            add(deviceInformationCapability(allServices, input.readCharacteristics, connected))
            add(batteryPowerStateCapability(input.readCharacteristics, connected))
            add(environmentalCapability(allServices, input.readCharacteristics, connected))
            add(caseCapability(input.activeVendorAdapter, connected))
            add(bmsCapability(input))
            add(gattEnumerationCapability(discovered, connected))
            add(classicCapability(input.seenOverClassic, input.classicProfiles))
        }

        val bms = bmsDetector.detect(
            name = input.name,
            serviceUuids = allServices,
            capturedFrame = input.bmsFrame,
        )

        val transports = buildSet {
            if (input.seenOverLe) add(Transport.LE)
            if (input.seenOverClassic) add(Transport.CLASSIC)
            if (size == 2) {
                remove(Transport.LE)
                remove(Transport.CLASSIC)
                add(Transport.DUAL)
            }
        }.ifEmpty { setOf(Transport.LE) }

        return Result(
            capabilities = capabilities,
            transports = transports,
            bmsProtocol = bms.protocol,
            bmsEvidence = bms.evidence,
            findings = findingsFor(capabilities, bms.protocol, connected),
        )
    }

    // ---------------------------------------------------------------------------------
    // Individual capability checks
    // ---------------------------------------------------------------------------------

    private fun batteryCapability(
        services: Set<Int>,
        reads: Map<Int, ByteArray>,
        connected: Boolean,
    ): Capability {
        val levelRead = 0x2A19 in reads
        val present = 0x180F in services
        return when {
            levelRead -> Capability(
                id = ID_BATTERY,
                label = "Battery level",
                state = CapabilityState.SUPPORTED_AND_READ,
                detail = "Battery percentage was read from characteristic 0x2A19.",
                evidence = "GATT read of 0x2A19 returned ${reads[0x2A19]?.size ?: 0} byte(s).",
            )
            present -> Capability(
                id = ID_BATTERY,
                label = "Battery level",
                state = CapabilityState.PRESENT_NOT_READ,
                detail = "The device exposes the Battery Service (0x180F) but its level " +
                    "has not been read yet.",
                evidence = "Service 0x180F present; no 0x2A19 value captured.",
            )
            connected -> Capability(
                id = ID_BATTERY,
                label = "Battery level",
                state = CapabilityState.ABSENT,
                detail = "Connected and enumerated services; the device does not expose the " +
                    "Battery Service (0x180F).",
                evidence = "Service discovery complete; 0x180F not found.",
            )
            else -> Capability(
                id = ID_BATTERY,
                label = "Battery level",
                state = CapabilityState.UNVERIFIED,
                detail = "Not connected yet, and the advertisement lists no Battery Service.",
                evidence = "No 0x180F in advertisement. Connect to enumerate services.",
            )
        }
    }

    private fun deviceInformationCapability(
        services: Set<Int>,
        reads: Map<Int, ByteArray>,
        connected: Boolean,
    ): Capability {
        val disCharacteristics = listOf(
            0x2A29, 0x2A24, 0x2A25, 0x2A27, 0x2A26, 0x2A28,
        )
        val readCount = disCharacteristics.count { it in reads }
        val present = 0x180A in services
        return when {
            readCount > 0 -> Capability(
                id = ID_DEVICE_INFO,
                label = "Device information",
                state = CapabilityState.SUPPORTED_AND_READ,
                detail = "$readCount of ${disCharacteristics.size} Device Information " +
                    "characteristics were read.",
                evidence = "GATT reads: ${disCharacteristics.filter { it in reads }.joinToString { "0x%04X".format(it) }}".trimEnd(),
            )
            present -> Capability(
                id = ID_DEVICE_INFO,
                label = "Device information",
                state = CapabilityState.PRESENT_NOT_READ,
                detail = "The device exposes the Device Information Service (0x180A) but no " +
                    "characteristic values have been read.",
                evidence = "Service 0x180A present; no 0x2A2x values captured.",
            )
            connected -> Capability(
                id = ID_DEVICE_INFO,
                label = "Device information",
                state = CapabilityState.ABSENT,
                detail = "The device does not expose the Device Information Service.",
                evidence = "Service discovery complete; 0x180A not found.",
            )
            else -> Capability(
                id = ID_DEVICE_INFO,
                label = "Device information",
                state = CapabilityState.UNVERIFIED,
                detail = "Not connected yet; device identity characteristics are unknown.",
                evidence = "No connection. Connect to enumerate 0x180A.",
            )
        }
    }

    private fun batteryPowerStateCapability(reads: Map<Int, ByteArray>, connected: Boolean): Capability =
        when {
            reads.containsKey(0x2A1A) -> Capability(
                id = ID_POWER_STATE,
                label = "Battery power state",
                state = CapabilityState.SUPPORTED_AND_READ,
                detail = "Charging/discharging state was read from 0x2A1A.",
                evidence = "GATT read of 0x2A1A.",
            )
            connected -> Capability(
                id = ID_POWER_STATE,
                label = "Battery power state",
                state = CapabilityState.ABSENT,
                detail = "No Battery Power State characteristic (0x2A1A). This is optional " +
                    "in the SIG specification and most devices omit it, so charging state " +
                    "is genuinely unavailable rather than unknown.",
                evidence = "0x2A1A not present after enumeration.",
            )
            else -> Capability(
                id = ID_POWER_STATE,
                label = "Battery power state",
                state = CapabilityState.UNVERIFIED,
                detail = "Not connected yet; charging state is unknown.",
                evidence = "No connection.",
            )
        }

    private fun environmentalCapability(
        services: Set<Int>,
        reads: Map<Int, ByteArray>,
        connected: Boolean,
    ): Capability {
        val readAny = listOf(0x2A6E, 0x2A6F, 0x2A6D).any { it in reads }
        return when {
            readAny -> Capability(
                id = ID_ENVIRONMENT,
                label = "Environmental sensing",
                state = CapabilityState.SUPPORTED_AND_READ,
                detail = "Temperature/humidity/pressure values were read.",
                evidence = "GATT reads of 0x2A6E-family characteristics.",
            )
            hasEnvironmentalService(services) -> Capability(
                id = ID_ENVIRONMENT,
                label = "Environmental sensing",
                state = CapabilityState.PRESENT_NOT_READ,
                detail = "Environmental Sensing Service (0x181A) present but not read.",
                evidence = "Service 0x181A present.",
            )
            connected -> Capability(
                id = ID_ENVIRONMENT,
                label = "Environmental sensing",
                state = CapabilityState.ABSENT,
                detail = "No Environmental Sensing Service exposed.",
                evidence = "0x181A not found after enumeration.",
            )
            else -> Capability(
                id = ID_ENVIRONMENT,
                label = "Environmental sensing",
                state = CapabilityState.UNVERIFIED,
                detail = "Not connected yet.",
                evidence = "No connection.",
            )
        }
    }

    private fun hasEnvironmentalService(services: Set<Int>) = 0x181A in services

    private fun caseCapability(activeAdapter: String?, connected: Boolean): Capability =
        when {
            activeAdapter != null -> Capability(
                id = ID_CASE,
                label = "Earbud charging case",
                state = CapabilityState.UNVERIFIED,
                detail = "Vendor adapter \"$activeAdapter\" matched and reported what it could. " +
                    "Case battery is only shown when the adapter decoded it from a " +
                    "documented layout.",
                evidence = "Vendor adapter matched.",
            )
            else -> Capability(
                id = ID_CASE,
                label = "Earbud charging case",
                state = CapabilityState.ABSENT,
                detail = "No vendor adapter claimed case battery for this device, so no case " +
                    "telemetry is reported. BlueScope does not infer case capacity from the " +
                    "main device battery.",
                evidence = "No matching vendor adapter with case support.",
            )
        }

    private fun bmsCapability(input: Input): Capability {
        val detection = bmsDetector.detect(input.name, input.advertisedServiceUuids, input.bmsFrame)
        return when (detection.protocol.support) {
            BmsProtocol.Support.DECODABLE -> Capability(
                id = ID_BMS,
                label = "Battery management system",
                state = if (detection.reading != null) {
                    CapabilityState.SUPPORTED_AND_READ
                } else {
                    CapabilityState.PRESENT_NOT_READ
                },
                detail = "${detection.protocol.displayName} is supported. " +
                    detection.protocol.operatorNote,
                evidence = detection.evidence.joinToString(" ").ifEmpty { "Name/vendor match." },
            )
            BmsProtocol.Support.RECOGNISED -> Capability(
                id = ID_BMS,
                label = "Battery management system",
                state = CapabilityState.PRESENT_NOT_READ,
                detail = detection.protocol.operatorNote,
                evidence = detection.evidence.joinToString(" "),
            )
            BmsProtocol.Support.UNKNOWN -> Capability(
                id = ID_BMS,
                label = "Battery management system",
                state = CapabilityState.UNVERIFIED,
                detail = "No BMS protocol identified. BlueScope will not guess at a frame " +
                    "format for an unidentified device.",
                evidence = detection.evidence.joinToString(" ").ifEmpty { "No BMS signature matched." },
            )
        }
    }

    private fun gattEnumerationCapability(discovered: Set<Int>, connected: Boolean): Capability =
        when {
            connected && discovered.isNotEmpty() -> Capability(
                id = ID_GATT,
                label = "GATT enumeration",
                state = CapabilityState.SUPPORTED_AND_READ,
                detail = "${discovered.size} services discovered and enumerated.",
                evidence = "Service discovery completed.",
            )
            connected -> Capability(
                id = ID_GATT,
                label = "GATT enumeration",
                state = CapabilityState.ABSENT,
                detail = "Connected but the device exposed no readable services.",
                evidence = "Service discovery returned no services.",
            )
            else -> Capability(
                id = ID_GATT,
                label = "GATT enumeration",
                state = CapabilityState.UNVERIFIED,
                detail = "Not connected yet; the service table is unknown.",
                evidence = "No connection.",
            )
        }

    private fun classicCapability(seenOverClassic: Boolean, profiles: Set<String>): Capability =
        when {
            seenOverClassic && profiles.isNotEmpty() -> Capability(
                id = ID_CLASSIC,
                label = "Bluetooth Classic",
                state = CapabilityState.SUPPORTED_AND_READ,
                detail = "Discovered over Classic with ${profiles.size} profile(s): " +
                    profiles.joinToString(", "),
                evidence = "SDP discovery completed.",
            )
            seenOverClassic -> Capability(
                id = ID_CLASSIC,
                label = "Bluetooth Classic",
                state = CapabilityState.PRESENT_NOT_READ,
                detail = "Seen over Classic but no SDP profiles were retrieved.",
                evidence = "Classic discovery returned no UUIDs.",
            )
            else -> Capability(
                id = ID_CLASSIC,
                label = "Bluetooth Classic",
                state = CapabilityState.ABSENT,
                detail = "Not observed over Classic. Most modern wearables are LE-only, which " +
                    "is not a fault.",
                evidence = "No Classic discovery record for this address.",
            )
        }

    // ---------------------------------------------------------------------------------
    // Findings
    // ---------------------------------------------------------------------------------

    private fun findingsFor(
        capabilities: List<Capability>,
        protocol: BmsProtocol,
        connected: Boolean,
    ): List<DiagnosticFinding> = buildList {
        if (!connected) {
            add(
                DiagnosticFinding(
                    id = "capability.unverified",
                    category = FindingCategory.PROFILE,
                    severity = Severity.INFO,
                    title = "Capabilities not verified",
                    detail = "This device has not been connected to, so BlueScope can only " +
                        "report what the advertisement claims. Battery, device information " +
                        "and GATT capabilities are marked unverified until they are read.",
                    remediation = "Connect to the device to enumerate its services and read " +
                        "battery and device information.",
                ),
            )
        }

        if (protocol.support == BmsProtocol.Support.RECOGNISED) {
            add(
                DiagnosticFinding(
                    id = "bms.recognised-not-supported",
                    category = FindingCategory.POWER,
                    severity = Severity.NOTICE,
                    title = "${protocol.displayName} is recognised but not decoded",
                    detail = protocol.operatorNote,
                    evidence = mapOf("transport" to protocol.transport),
                    remediation = "Use the vendor's own app for cell-level battery data.",
                ),
            )
        }

        capabilities.firstOrNull { it.id == ID_CASE && it.state == CapabilityState.ABSENT }?.let {
            add(
                DiagnosticFinding(
                    id = "capability.no-case-data",
                    category = FindingCategory.POWER,
                    severity = Severity.INFO,
                    title = "No earbud case battery reported",
                    detail = "Case battery is only shown for vendor formats BlueScope can " +
                        "actually decode. It is not inferred from the main battery level.",
                ),
            )
        }
    }

    companion object {
        const val ID_BATTERY = "battery.level"
        const val ID_DEVICE_INFO = "device.information"
        const val ID_POWER_STATE = "battery.power_state"
        const val ID_ENVIRONMENT = "environment.sensing"
        const val ID_CASE = "earbud.case"
        const val ID_BMS = "battery.bms"
        const val ID_GATT = "gatt.enumeration"
        const val ID_CLASSIC = "transport.classic"
    }
}

/** Capability verification state. */
enum class CapabilityState(val label: String) {
    /** Present and a value was actually obtained. */
    SUPPORTED_AND_READ("Verified"),

    /** Present in the device's GATT table but not yet read. */
    PRESENT_NOT_READ("Present, not read"),

    /** Confirmed absent after enumeration. */
    ABSENT("Not supported"),

    /** Nothing known — not connected, or no evidence either way. */
    UNVERIFIED("Unverified"),
}
