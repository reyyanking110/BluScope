package dev.bluscope.diagnostics.data

import dev.bluscope.diagnostics.bms.BmsReading
import dev.bluscope.diagnostics.capability.CapabilityAnalyzer
import dev.bluscope.diagnostics.core.model.CaseInfo
import dev.bluscope.diagnostics.core.model.DeviceInformation
import dev.bluscope.diagnostics.core.model.DeviceProfile
import dev.bluscope.diagnostics.core.model.PeerKey
import dev.bluscope.diagnostics.core.model.TelemetryValue
import dev.bluscope.diagnostics.core.model.Transport
import dev.bluscope.diagnostics.gatt.BatteryParser
import dev.bluscope.diagnostics.gatt.DeviceInformationParser
import dev.bluscope.diagnostics.gatt.GattUuids
import dev.bluscope.diagnostics.vendor.VendorAdapter
import dev.bluscope.diagnostics.vendor.VendorInput
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Turns raw collection results into a [DeviceProfile] plus a capability report.
 *
 * This is the single place where "what came off the wire" becomes "what we claim". Keeping
 * it in one deterministic function means the UI, the exports and the tests all see exactly
 * the same interpretation — there is no second code path that could disagree.
 */
@Singleton
class DeviceProfileAssembler @Inject constructor(
    private val batteryParser: BatteryParser,
    private val deviceInformationParser: DeviceInformationParser,
    private val capabilityAnalyzer: CapabilityAnalyzer,
    // @JvmSuppressWildcards is required: without it Kotlin emits
    // `Set<? extends VendorAdapter>` in the generic signature, which is a *different* Dagger
    // key from the declared `Set<VendorAdapter>` multibinding, so the injection fails.
    private val vendorAdapters: Set<@JvmSuppressWildcards VendorAdapter>,
) {

    data class Output(
        val profile: DeviceProfile,
        val capability: CapabilityAnalyzer.Result,
        /** Present only when a BMS frame was captured AND decoded. */
        val bms: BmsReading? = null,
        /** Vendor results that actually produced data, for the report. */
        val vendorNotes: List<String> = emptyList(),
    )

    fun assemble(
        key: PeerKey,
        name: String?,
        advertisedServiceUuids: List<String>,
        gatt: dev.bluscope.diagnostics.bluetooth.GattSession? = null,
        classicProfiles: Set<String> = emptySet(),
        seenOverClassic: Boolean = false,
        manufacturerId: Int? = null,
        manufacturerPayload: ByteArray? = null,
        bmsFrame: ByteArray? = null,
        collectedAtMillis: Long? = null,
    ): Output {
        val reads = gatt?.readValues.orEmpty()
        val discovered = gatt?.serviceUuids.orEmpty()

        // --- Battery ---------------------------------------------------------------
        val batteryInfo = if (reads.containsKey(0x2A19)) {
            val level = batteryParser.parseLevel(reads[0x2A19])
            val powerState = reads[0x2A1A]?.let(batteryParser::parsePowerState)
            batteryParser.assemble(level = level, powerState = powerState)
        } else {
            null
        }

        // --- Device information ----------------------------------------------------
        val disPayloads = reads.filterKeys { it in DEVICE_INFORMATION_IDS }
        val disResult = if (disPayloads.isEmpty()) null else deviceInformationParser.parse(disPayloads)
        val information: DeviceInformation? = disResult?.information

        // --- Vendor adapters -------------------------------------------------------
        val advertisedShort = advertisedServiceUuids.mapNotNull(GattUuids::shortForm).toSet()
        val vendorInput = VendorInput(
            address = key.address,
            name = name,
            manufacturerId = manufacturerId,
            manufacturerPayload = manufacturerPayload,
            sigBatteryPercent = batteryInfo?.levelPercent?.value,
            deviceInformation = reads.filterKeys { it in DEVICE_INFORMATION_IDS },
            advertisedServices = advertisedShort,
        )

        val vendorResults = vendorAdapters
            .filter { it.matches(vendorInput) }
            .mapNotNull { adapter ->
                // Case decoding is only attempted where an adapter implemented it.
                val case = adapter.decodeCase(vendorInput)
                val extra = adapter.decodeExtra(vendorInput)
                when {
                    case != null && case.hasCaseData -> case
                    extra != null -> extra
                    else -> null
                }
            }

        val caseInfo = vendorResults.firstOrNull { it.hasCaseData }?.let { result ->
            CaseInfo(
                levelPercent = result.caseLevel,
                voltage = result.caseVoltage,
                charging = result.caseCharging,
                vendor = result.adapterName,
                source = "Vendor adapter \"${result.adapterId}\" (${result.confidence.name.lowercase()})",
            )
        }

        val telemetry = buildList {
            batteryInfo?.let { add(it.levelPercent) }
            disResult?.let { addAll(it.telemetry) }
            vendorResults.forEach { addAll(it.extra) }
        }

        // --- Capability analysis ---------------------------------------------------
        val capability = capabilityAnalyzer.analyze(
            CapabilityAnalyzer.Input(
                address = key.address,
                name = name,
                seenOverLe = true,
                seenOverClassic = seenOverClassic,
                advertisedServiceUuids = advertisedShort,
                advertisedServiceUuidStrings = advertisedServiceUuids,
                discoveredServiceUuids = discovered,
                readCharacteristics = reads,
                classicProfiles = classicProfiles,
                connectionAttempted = gatt?.connected == true,
                bmsFrame = bmsFrame,
                manufacturerId = manufacturerId,
                activeVendorAdapter = vendorResults.firstOrNull()?.adapterId,
            ),
        )

        val bmsReading = dev.bluscope.diagnostics.bms.BmsDetector()
            .detect(name, advertisedShort, bmsFrame)
            .reading

        val profile = DeviceProfile(
            key = key,
            displayName = name,
            transports = capability.transports,
            information = information ?: DeviceInformation(),
            battery = batteryInfo?.copy(caseInfo = caseInfo),
            telemetry = telemetry,
            activeAdapter = vendorResults.firstOrNull()?.adapterId,
            discoveredServiceUuids = discovered,
            classicProfiles = classicProfiles,
            collectedAtMillis = collectedAtMillis,
        )

        return Output(
            profile = profile,
            capability = capability,
            bms = bmsReading,
            vendorNotes = vendorResults.flatMap { it.notes },
        )
    }

    /** True when the profile contains at least one real, measured value. */
    fun hasMeasuredData(profile: DeviceProfile): Boolean =
        profile.battery?.levelPercent?.isAvailable == true ||
            profile.telemetry.any { it.value != null || it.raw != null }

    /**
     * Numeric telemetry for a vendor-supplied case voltage, when one exists. Kept here so
     * the UI never has to reach into the vendor layer.
     */
    fun caseVoltage(profile: DeviceProfile): Double? =
        profile.battery?.caseInfo?.voltage?.value

    fun transportLabels(profile: DeviceProfile): List<String> =
        profile.transports.map { it.name }.sorted()

    private companion object {
        val DEVICE_INFORMATION_IDS = setOf(
            dev.bluscope.diagnostics.gatt.CharacteristicIds.MANUFACTURER_NAME,
            dev.bluscope.diagnostics.gatt.CharacteristicIds.MODEL_NUMBER,
            dev.bluscope.diagnostics.gatt.CharacteristicIds.SERIAL_NUMBER,
            dev.bluscope.diagnostics.gatt.CharacteristicIds.HARDWARE_REVISION,
            dev.bluscope.diagnostics.gatt.CharacteristicIds.FIRMWARE_REVISION,
            dev.bluscope.diagnostics.gatt.CharacteristicIds.SOFTWARE_REVISION,
            dev.bluscope.diagnostics.gatt.CharacteristicIds.SYSTEM_ID,
            dev.bluscope.diagnostics.gatt.CharacteristicIds.PNP_ID,
        )
    }
}

/** Small helper so callers do not need the Transport enum for simple labels. */
internal fun Transport.label(): String = when (this) {
    Transport.LE -> "LE"
    Transport.CLASSIC -> "Classic"
    Transport.DUAL -> "LE + Classic"
}

/** Convenience for the UI: does this telemetry row carry anything displayable? */
internal fun TelemetryValue.displayable(): Boolean = isAvailable || !raw.isNullOrBlank()
