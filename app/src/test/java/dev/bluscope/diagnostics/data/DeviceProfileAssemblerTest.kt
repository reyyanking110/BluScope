package dev.bluscope.diagnostics.data

import dev.bluscope.diagnostics.bluetooth.GattSession
import dev.bluscope.diagnostics.bms.BmsProtocol
import dev.bluscope.diagnostics.capability.CapabilityAnalyzer
import dev.bluscope.diagnostics.core.model.Metric
import dev.bluscope.diagnostics.core.model.PeerKey
import dev.bluscope.diagnostics.core.model.Transport
import dev.bluscope.diagnostics.gatt.BatteryParser
import dev.bluscope.diagnostics.gatt.CharacteristicIds
import dev.bluscope.diagnostics.gatt.DeviceInformationParser
import dev.bluscope.diagnostics.vendor.AppleAdapter
import dev.bluscope.diagnostics.vendor.RuuviAdapter
import dev.bluscope.diagnostics.vendor.VendorAdapter
import dev.bluscope.diagnostics.vendor.XiaomiAdapter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * End-to-end tests for the interpretation layer: raw GATT bytes in, DeviceProfile and
 * capability verdicts out. These are the tests that would catch a regression where the
 * app starts claiming data it never read.
 */
class DeviceProfileAssemblerTest {

    private val adapters: Set<VendorAdapter> = setOf(AppleAdapter(), XiaomiAdapter(), RuuviAdapter())
    private val assembler = DeviceProfileAssembler(
        batteryParser = BatteryParser(),
        deviceInformationParser = DeviceInformationParser(),
        capabilityAnalyzer = CapabilityAnalyzer(),
        vendorAdapters = adapters,
    )

    private val key = PeerKey("AA:BB:CC:DD:EE:FF", "Test Device")
    private val batteryService = "0000180f-0000-1000-8000-00805f9b34fb"
    private val disService = "0000180a-0000-1000-8000-00805f9b34fb"

    private fun session(
        reads: Map<Int, ByteArray> = emptyMap(),
        services: List<String> = listOf(batteryService, disService),
        connected: Boolean = true,
    ) = GattSession(
        address = key.address,
        connected = connected,
        mtu = 247,
        connectionIntervalMillis = 45.0,
        serviceUuids = services,
        readValues = reads,
        failedReads = emptyMap(),
    )

    @Test
    fun `scan-only peer yields unverified capabilities and no battery`() {
        val output = assembler.assemble(
            key = key,
            name = "Test Device",
            advertisedServiceUuids = listOf(batteryService),
            gatt = null,
        )
        // Advertised the battery service: present but not read, never "verified".
        assertEquals(
            CapabilityStateOf.PRESENT_NOT_READ,
            output.capability.state(CapabilityAnalyzer.ID_BATTERY),
        )
        assertNull(output.profile.battery)
        assertTrue(output.profile.telemetry.isEmpty())
        assertFalse(assembler.hasMeasuredData(output.profile))
    }

    @Test
    fun `battery level read is decoded and verified`() {
        val output = assembler.assemble(
            key = key,
            name = "Test Device",
            advertisedServiceUuids = listOf(batteryService),
            gatt = session(reads = mapOf(CharacteristicIds.BATTERY_LEVEL to byteArrayOf(73))),
        )
        val level = output.profile.battery?.levelPercent
        assertNotNull(level)
        assertEquals(73.0, level!!.value!!, 1e-9)
        assertEquals(
            CapabilityStateOf.SUPPORTED_AND_READ,
            output.capability.state(CapabilityAnalyzer.ID_BATTERY),
        )
        assertTrue(assembler.hasMeasuredData(output.profile))
    }

    @Test
    fun `device information strings reach the profile`() {
        val output = assembler.assemble(
            key = key,
            name = "Test Device",
            advertisedServiceUuids = listOf(disService),
            gatt = session(
                reads = mapOf(
                    CharacteristicIds.MANUFACTURER_NAME to "Acme".toByteArray(),
                    CharacteristicIds.MODEL_NUMBER to "X-1".toByteArray(),
                    CharacteristicIds.FIRMWARE_REVISION to "2.3.4".toByteArray(),
                ),
            ),
        )
        val info = output.profile.information
        assertEquals("Acme", info.manufacturer)
        assertEquals("X-1", info.model)
        assertEquals("2.3.4", info.firmware)
    }

    @Test
    fun `absent battery service after connection is reported absent`() {
        val output = assembler.assemble(
            key = key,
            name = "Test Device",
            advertisedServiceUuids = emptyList(),
            gatt = session(services = listOf(disService)),
        )
        assertEquals(
            CapabilityStateOf.ABSENT,
            output.capability.state(CapabilityAnalyzer.ID_BATTERY),
        )
    }

    @Test
    fun `battery voltage is null when the device does not expose it`() {
        val output = assembler.assemble(
            key = key,
            name = "Test Device",
            advertisedServiceUuids = listOf(batteryService),
            gatt = session(reads = mapOf(CharacteristicIds.BATTERY_LEVEL to byteArrayOf(50))),
        )
        // The central anti-fabrication assertion for the whole feature set.
        assertNull(output.profile.battery?.voltage)
        assertNull(output.profile.battery?.current)
        assertNull(output.profile.battery?.temperature)
        assertNull(output.profile.battery?.designCapacityMah)
    }

    @Test
    fun `ruuvi advertisement produces advertised telemetry`() {
        val payload = ByteArray(24).also {
            it[0] = 0x05
            it[1] = (2750 and 0xFF).toByte()
            it[2] = ((2750 shr 8) and 0xFF).toByte()
            it[13] = (3027 and 0xFF).toByte()
            it[14] = ((3027 shr 8) and 0xFF).toByte()
        }
        val output = assembler.assemble(
            key = key,
            name = "Ruuvi 1234",
            advertisedServiceUuids = emptyList(),
            gatt = null,
            manufacturerId = RuuviAdapter.COMPANY_ID,
            manufacturerPayload = payload,
        )
        val metrics = output.profile.telemetry.map { it.metric }
        assertTrue(metrics.contains(Metric.TEMPERATURE))
        assertTrue(metrics.contains(Metric.BATTERY_VOLTAGE))
        // Never a state of charge derived from voltage.
        assertFalse(metrics.contains(Metric.BATTERY_PERCENT))
    }

    @Test
    fun `apple advertisement produces no case battery`() {
        val output = assembler.assemble(
            key = key,
            name = "AirPods",
            advertisedServiceUuids = emptyList(),
            gatt = null,
            manufacturerId = AppleAdapter.COMPANY_ID,
            manufacturerPayload = byteArrayOf(0x07, 0x19, 0x4A),
        )
        assertNull(output.profile.battery?.caseInfo?.levelPercent?.value)
        assertTrue(output.vendorNotes.any { note -> note.contains("undocumented") })
    }

    @Test
    fun `classic-only device reports dual transport and profiles`() {
        val output = assembler.assemble(
            key = key,
            name = "Headset",
            advertisedServiceUuids = emptyList(),
            gatt = null,
            seenOverClassic = true,
            classicProfiles = setOf("Headset (HSP)"),
        )
        assertEquals(
            CapabilityStateOf.SUPPORTED_AND_READ,
            output.capability.state(CapabilityAnalyzer.ID_CLASSIC),
        )
        assertTrue(output.profile.transports.contains(Transport.DUAL))
    }

    @Test
    fun `recognised bms yields protocol but no reading`() {
        val output = assembler.assemble(
            key = key,
            name = "Victron SmartShunt",
            advertisedServiceUuids = emptyList(),
            gatt = null,
        )
        assertEquals(BmsProtocol.VICTRON, output.capability.bmsProtocol)
        assertNull(output.bms)
    }

    @Test
    fun `no telemetry is ever produced from an empty session`() {
        val output = assembler.assemble(
            key = key,
            name = null,
            advertisedServiceUuids = emptyList(),
            gatt = session(reads = emptyMap(), services = emptyList()),
        )
        assertTrue(output.profile.telemetry.isEmpty())
        assertNull(output.profile.battery)
        assertTrue(output.profile.information.isEmpty)
    }

    /** Local alias to keep assertions readable. */
    private object CapabilityStateOf {
        val SUPPORTED_AND_READ = dev.bluscope.diagnostics.capability.CapabilityState.SUPPORTED_AND_READ
        val PRESENT_NOT_READ = dev.bluscope.diagnostics.capability.CapabilityState.PRESENT_NOT_READ
        val ABSENT = dev.bluscope.diagnostics.capability.CapabilityState.ABSENT
    }
}
