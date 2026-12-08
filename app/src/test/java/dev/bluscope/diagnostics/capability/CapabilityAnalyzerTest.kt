package dev.bluscope.diagnostics.capability

import dev.bluscope.diagnostics.bms.BmsProtocol
import dev.bluscope.diagnostics.core.model.Transport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CapabilityAnalyzerTest {

    private val analyzer = CapabilityAnalyzer()

    private fun base(
        connected: Boolean = false,
        discovered: List<String> = emptyList(),
        reads: Map<Int, ByteArray> = emptyMap(),
        advertised: Set<Int> = emptySet(),
        name: String? = null,
        classic: Boolean = false,
        classicProfiles: Set<String> = emptySet(),
    ) = CapabilityAnalyzer.Input(
        address = "AA:BB:CC:DD:EE:FF",
        name = name,
        seenOverLe = true,
        seenOverClassic = classic,
        advertisedServiceUuids = advertised,
        discoveredServiceUuids = discovered,
        readCharacteristics = reads,
        classicProfiles = classicProfiles,
        connectionAttempted = connected,
    )

    private val batteryService = "0000180f-0000-1000-8000-00805f9b34fb"
    private val disService = "0000180a-0000-1000-8000-00805f9b34fb"

    @Test
    fun `unconnected device marks capabilities unverified`() {
        val result = analyzer.analyze(base())
        assertEquals(CapabilityState.UNVERIFIED, result.state(CapabilityAnalyzer.ID_BATTERY))
        assertEquals(CapabilityState.UNVERIFIED, result.state(CapabilityAnalyzer.ID_DEVICE_INFO))
        assertEquals(CapabilityState.UNVERIFIED, result.state(CapabilityAnalyzer.ID_GATT))
        assertTrue(result.findings.any { it.id == "capability.unverified" })
    }

    @Test
    fun `advertised but unconnected battery is present-not-read`() {
        val result = analyzer.analyze(base(advertised = setOf(0x180F)))
        assertEquals(CapabilityState.PRESENT_NOT_READ, result.state(CapabilityAnalyzer.ID_BATTERY))
    }

    @Test
    fun `read battery level is verified`() {
        val result = analyzer.analyze(
            base(
                connected = true,
                discovered = listOf(batteryService),
                reads = mapOf(0x2A19 to byteArrayOf(88)),
            ),
        )
        assertEquals(CapabilityState.SUPPORTED_AND_READ, result.state(CapabilityAnalyzer.ID_BATTERY))
        assertTrue(result.readableNow.any { it.id == CapabilityAnalyzer.ID_BATTERY })
    }

    @Test
    fun `absent battery service after enumeration is reported absent not unverified`() {
        // This distinction is the core of the design: connected + enumerated + not found
        // is a definite answer, unlike never having connected.
        val result = analyzer.analyze(
            base(connected = true, discovered = listOf(disService)),
        )
        assertEquals(CapabilityState.ABSENT, result.state(CapabilityAnalyzer.ID_BATTERY))
    }

    @Test
    fun `device information reads are verified`() {
        val result = analyzer.analyze(
            base(
                connected = true,
                discovered = listOf(disService),
                reads = mapOf(
                    0x2A29 to "Acme".toByteArray(),
                    0x2A24 to "X1".toByteArray(),
                ),
            ),
        )
        val capability = result.capabilities.first { it.id == CapabilityAnalyzer.ID_DEVICE_INFO }
        assertEquals(CapabilityState.SUPPORTED_AND_READ, capability.state)
        assertTrue(capability.detail.contains("2 of"))
    }

    @Test
    fun `power state absence is explained as spec-optional`() {
        val result = analyzer.analyze(
            base(connected = true, discovered = listOf(batteryService), reads = mapOf(0x2A19 to byteArrayOf(50))),
        )
        val powerState = result.capabilities.first { it.id == CapabilityAnalyzer.ID_POWER_STATE }
        assertEquals(CapabilityState.ABSENT, powerState.state)
        assertTrue(powerState.detail.contains("optional"))
    }

    @Test
    fun `no vendor adapter means no case capability`() {
        val result = analyzer.analyze(base(connected = true))
        val caseCapability = result.capabilities.first { it.id == CapabilityAnalyzer.ID_CASE }
        assertEquals(CapabilityState.ABSENT, caseCapability.state)
        assertTrue(result.findings.any { it.id == "capability.no-case-data" })
    }

    @Test
    fun `recognised but unimplemented bms is surfaced as a notice`() {
        val result = analyzer.analyze(base(name = "Renogy BT-1", connected = true))
        assertEquals(BmsProtocol.RENOGY, result.bmsProtocol)
        assertTrue(result.findings.any { it.id == "bms.recognised-not-supported" })
        // Must not claim readable data for an unimplemented protocol.
        assertFalse(result.readableNow.any { it.id == CapabilityAnalyzer.ID_BMS })
    }

    @Test
    fun `decodable bms without a frame is present-not-read`() {
        val result = analyzer.analyze(base(name = "Daly 16S", connected = true))
        assertEquals(BmsProtocol.DALY, result.bmsProtocol)
        assertEquals(CapabilityState.PRESENT_NOT_READ, result.state(CapabilityAnalyzer.ID_BMS))
    }

    @Test
    fun `unknown device asserts no protocol and no data`() {
        val result = analyzer.analyze(base(name = "Random Sensor", connected = true))
        assertEquals(BmsProtocol.UNKNOWN, result.bmsProtocol)
        assertEquals(CapabilityState.UNVERIFIED, result.state(CapabilityAnalyzer.ID_BMS))
        assertFalse(result.readableNow.any { it.id == CapabilityAnalyzer.ID_BMS })
    }

    @Test
    fun `classic profiles are reported when sdp returned them`() {
        val result = analyzer.analyze(
            base(classic = true, classicProfiles = setOf("Headset (HSP)", "Audio Sink (A2DP)")),
        )
        val capability = result.capabilities.first { it.id == CapabilityAnalyzer.ID_CLASSIC }
        assertEquals(CapabilityState.SUPPORTED_AND_READ, capability.state)
        assertTrue(capability.detail.contains("Headset"))
    }

    @Test
    fun `classic seen without profiles is present-not-read`() {
        val result = analyzer.analyze(base(classic = true))
        assertEquals(
            CapabilityState.PRESENT_NOT_READ,
            result.state(CapabilityAnalyzer.ID_CLASSIC),
        )
    }

    @Test
    fun `dual transport is reported as DUAL`() {
        val result = analyzer.analyze(base(classic = true))
        assertEquals(setOf(Transport.DUAL), result.transports)
    }

    @Test
    fun `le only device is reported as LE`() {
        val result = analyzer.analyze(base())
        assertEquals(setOf(Transport.LE), result.transports)
    }

    @Test
    fun `every capability carries evidence`() {
        val result = analyzer.analyze(
            base(connected = true, discovered = listOf(batteryService), reads = mapOf(0x2A19 to byteArrayOf(1))),
        )
        assertTrue(result.capabilities.isNotEmpty())
        assertTrue(
            "each capability must justify itself: " +
                result.capabilities.filter { it.evidence.isBlank() }.map { it.id },
            result.capabilities.all { it.evidence.isNotBlank() },
        )
    }
}
