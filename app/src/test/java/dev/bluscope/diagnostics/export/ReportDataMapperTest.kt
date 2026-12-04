package dev.bluscope.diagnostics.export

import dev.bluscope.diagnostics.bms.BmsProtocol
import dev.bluscope.diagnostics.bms.BmsReading
import dev.bluscope.diagnostics.capability.CapabilityAnalyzer
import dev.bluscope.diagnostics.capability.CapabilityState
import dev.bluscope.diagnostics.core.model.BatteryInfo
import dev.bluscope.diagnostics.core.model.CaseInfo
import dev.bluscope.diagnostics.core.model.DeviceInformation
import dev.bluscope.diagnostics.core.model.DiagnosticFinding
import dev.bluscope.diagnostics.core.model.FindingCategory
import dev.bluscope.diagnostics.core.model.LinkMetrics
import dev.bluscope.diagnostics.core.model.Metric
import dev.bluscope.diagnostics.core.model.Provenance
import dev.bluscope.diagnostics.core.model.Severity
import dev.bluscope.diagnostics.core.model.TelemetryValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Fixtures shared by the exporter tests. */
object ReportFixtures {

    val measuredLevel = TelemetryValue(
        metric = Metric.BATTERY_PERCENT,
        value = 87.0,
        unit = "%",
        provenance = Provenance.MEASURED,
        raw = "57",
    )

    val battery = BatteryInfo(
        levelPercent = measuredLevel,
        voltage = TelemetryValue(
            metric = Metric.BATTERY_VOLTAGE,
            value = 4.02,
            unit = "V",
            provenance = Provenance.MEASURED,
        ),
        temperature = TelemetryValue(
            metric = Metric.BATTERY_TEMPERATURE,
            value = 31.5,
            unit = "°C",
            provenance = Provenance.MEASURED,
        ),
        caseInfo = CaseInfo(
            levelPercent = TelemetryValue(
                metric = Metric.CASE_BATTERY_PERCENT,
                value = 55.0,
                unit = "%",
                provenance = Provenance.ADVERTISED,
            ),
            voltage = null,
            charging = null,
            vendor = "TestVendor",
            source = "Test advertisement",
        ),
    )

    val information = DeviceInformation(
        manufacturer = "Acme, Inc.",
        model = "AB-1",
        serial = "SN123",
        firmware = "1.2.3",
        presentCharacteristics = setOf(0x2A29, 0x2A24, 0x2A25),
    )

    val capability = CapabilityAnalyzer.Capability(
        id = CapabilityAnalyzer.ID_BATTERY,
        label = "Battery level",
        state = CapabilityState.SUPPORTED_AND_READ,
        detail = "Battery percentage was read.",
        evidence = "GATT read of 0x2A19.",
    )

    val finding = DiagnosticFinding(
        id = "signal.poor",
        category = FindingCategory.SIGNAL,
        severity = Severity.WARNING,
        title = "Weak signal",
        detail = "Filtered signal is -84.0 dBm.",
        remediation = "Move closer.",
        evidence = mapOf("filtered RSSI" to "-84.0 dBm"),
    )

    val metrics = LinkMetrics(
        filteredRssiDbm = -71.4,
        rawRssiDbm = -70,
        rssiStdDevDb = 2.1,
        estimatedDistanceMeters = 3.4,
        packetLossPercent = 8.0,
        advertisingIntervalMillis = 100,
        theoreticalThroughputKbps = 88.8,
        mtu = 247,
    )

    val bms = BmsReading(
        protocol = BmsProtocol.XIAOXIANG_JBD,
        packVoltageVolts = 13.24,
        packCurrentAmps = -1.5,
        stateOfChargePercent = 50.0,
        designCapacityAh = 100.0,
        cycleCount = 42,
        cellVoltagesVolts = listOf(3.30, 3.31, 3.29, 3.34),
        temperaturesCelsius = listOf(24.9, 23.9),
    )

    fun full(): ReportData = ReportDataMapper.build(
        address = "AA:BB:CC:DD:EE:FF",
        deviceName = "Test Sensor, v2",
        generatedAtMillis = 1_700_000_000_000L,
        transports = listOf("LE"),
        capabilities = listOf(capability),
        battery = battery,
        information = information,
        telemetry = listOf(measuredLevel),
        metrics = metrics,
        findings = listOf(finding),
        bms = bms,
    )

    /** A device that exposed nothing at all. */
    fun empty(): ReportData = ReportDataMapper.build(
        address = "11:22:33:44:55:66",
        deviceName = null,
        generatedAtMillis = 1_700_000_000_000L,
        transports = listOf("LE"),
        capabilities = emptyList(),
        battery = null,
        information = null,
        telemetry = emptyList(),
        metrics = LinkMetrics(),
        findings = emptyList(),
        bms = null,
    )
}

class ReportDataMapperTest {

    @Test
    fun `maps battery values without inventing absent ones`() {
        val data = ReportFixtures.full()
        val battery = data.battery!!
        assertEquals(87.0, battery.levelPercent!!, 1e-9)
        assertEquals(4.02, battery.voltageVolts!!, 1e-9)
        assertEquals(31.5, battery.temperatureCelsius!!, 1e-9)
        // Not supplied by the fixture, so must stay null.
        assertNull(battery.currentAmps)
        assertNull(battery.designCapacityMah)
        assertNull(battery.charging)
    }

    @Test
    fun `maps case information when present`() {
        val battery = ReportFixtures.full().battery!!
        assertEquals(55.0, battery.caseLevelPercent!!, 1e-9)
        assertEquals("TestVendor", battery.caseVendor)
    }

    @Test
    fun `findings are ordered worst first`() {
        val worst = ReportFixtures.finding.copy(id = "x", severity = Severity.CRITICAL, title = "Critical")
        val data = ReportDataMapper.build(
            address = "AA",
            deviceName = null,
            generatedAtMillis = 0L,
            transports = listOf("LE"),
            capabilities = emptyList(),
            battery = null,
            information = null,
            telemetry = emptyList(),
            metrics = LinkMetrics(),
            findings = listOf(ReportFixtures.finding, worst),
            bms = null,
        )
        assertEquals("Critical", data.findings.first().title)
    }

    @Test
    fun `bms cells and temperatures survive mapping`() {
        val bms = ReportFixtures.full().bms!!
        assertEquals(4, bms.cellCount)
        assertEquals(listOf(3.30, 3.31, 3.29, 3.34), bms.cellVoltagesVolts)
        assertEquals(2, bms.temperaturesCelsius.size)
        assertEquals(42, bms.cycleCount)
    }

    @Test
    fun `identified but undecoded bms still appears with no numbers`() {
        val data = ReportDataMapper.build(
            address = "AA",
            deviceName = "Victron SmartShunt",
            generatedAtMillis = 0L,
            transports = listOf("LE"),
            capabilities = emptyList(),
            battery = null,
            information = null,
            telemetry = emptyList(),
            metrics = LinkMetrics(),
            findings = emptyList(),
            bms = null,
            bmsProtocolLabel = BmsProtocol.VICTRON.displayName,
            bmsSupportLabel = "RECOGNISED",
            bmsEvidence = listOf("Name match"),
        )
        val bms = data.bms
        assertNotNull(bms)
        assertEquals("RECOGNISED", bms!!.support)
        assertNull(bms.packVoltageVolts)
        assertNull(bms.stateOfChargePercent)
        assertEquals(0, bms.cellCount)
    }

    @Test
    fun `standard caveats are always present`() {
        val caveats = ReportFixtures.empty().caveats
        assertTrue(caveats.size >= 5)
        assertTrue(caveats.any { it.contains("never inferred") })
        assertTrue(caveats.any { it.contains("estimate") })
        assertTrue(caveats.any { it.contains("provenance") })
    }

    @Test
    fun `empty device maps to nulls not zeros`() {
        val data = ReportFixtures.empty()
        assertNull(data.battery)
        assertNull(data.deviceInformation)
        assertNull(data.bms)
        assertTrue(data.telemetry.isEmpty())
        assertTrue(data.findings.isEmpty())
        assertNull(data.linkMetrics.filteredRssiDbm)
    }
}
