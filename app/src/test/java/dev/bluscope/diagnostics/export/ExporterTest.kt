package dev.bluscope.diagnostics.export

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class JsonExporterTest {

    private val exporter = JsonExporter()
    private val json = Json { ignoreUnknownKeys = true }

    private fun parsed(data: ReportData) =
        json.parseToJsonElement(exporter.export(data)).jsonObject

    @Test
    fun `output is valid json with a schema version`() {
        val root = parsed(ReportFixtures.full())
        assertEquals("1", root["schemaVersion"]!!.jsonPrimitive.content)
        assertEquals("BlueScope", root["generator"]!!.jsonPrimitive.content)
    }

    @Test
    fun `absent values serialise as null not zero`() {
        val root = parsed(ReportFixtures.empty())
        assertTrue(root["battery"] is JsonNull)
        assertTrue(root["bms"] is JsonNull)
        assertTrue(root["deviceInformation"] is JsonNull)

        val link = root["link"]!!.jsonObject
        assertTrue("filteredRssiDbm must be null", link["filteredRssiDbm"] is JsonNull)
        assertTrue(link["mtu"] is JsonNull)
    }

    @Test
    fun `present values serialise with correct numbers`() {
        val root = parsed(ReportFixtures.full())
        val battery = root["battery"]!!.jsonObject
        assertEquals("87.0", battery["levelPercent"]!!.jsonPrimitive.content)
        assertEquals("4.02", battery["voltageVolts"]!!.jsonPrimitive.content)
        assertTrue(battery["currentAmps"] is JsonNull)
        assertEquals("55.0", battery["caseLevelPercent"]!!.jsonPrimitive.content)
    }

    @Test
    fun `bms arrays are serialised`() {
        val root = parsed(ReportFixtures.full())
        val bms = root["bms"]!!.jsonObject
        assertEquals("4", bms["cellCount"]!!.jsonPrimitive.content)
        val cells = bms["cellVoltagesVolts"]!!.let { json.parseToJsonElement(it.toString()) }
        assertTrue(cells.toString().contains("3.3"))
    }

    @Test
    fun `findings include evidence`() {
        val root = parsed(ReportFixtures.full())
        val findings = root["findings"].toString()
        assertTrue(findings.contains("Weak signal"))
        assertTrue(findings.contains("filtered RSSI"))
    }

    @Test
    fun `caveats accompany every export`() {
        val root = parsed(ReportFixtures.empty())
        val caveats = root["caveats"].toString()
        assertTrue(caveats.contains("estimate"))
        assertTrue(caveats.contains("provenance"))
    }

    @Test
    fun `quotes and commas in strings survive serialisation`() {
        val data = ReportFixtures.full().copy(deviceName = "Odd \"Name\", with commas")
        val root = parsed(data)
        assertEquals(
            "Odd \"Name\", with commas",
            root["device"]!!.jsonObject["name"]!!.jsonPrimitive.content,
        )
    }
}

class CsvExporterTest {

    private val exporter = CsvExporter()

    @Test
    fun `header row is present and stable`() {
        val csv = exporter.export(ReportFixtures.full())
        val header = csv.lineSequence().first()
        assertEquals("section,key,value,unit,provenance,note", header)
    }

    @Test
    fun `absent values produce empty cells`() {
        val csv = exporter.export(ReportFixtures.empty())
        val linkLine = csv.lineSequence().first { it.startsWith("link,filteredRssiDbm") }
        // value column empty, not "0"
        assertTrue("was: $linkLine", linkLine.startsWith("link,filteredRssiDbm,,"))
    }

    @Test
    fun `battery rows carry units and provenance`() {
        val csv = exporter.export(ReportFixtures.full())
        val level = csv.lineSequence().first { it.startsWith("battery,levelPercent") }
        assertEquals("battery,levelPercent,87.0,%,measured,", level)
        val voltage = csv.lineSequence().first { it.startsWith("battery,voltageVolts") }
        assertEquals("battery,voltageVolts,4.020,V,measured,", voltage)
    }

    @Test
    fun `bms cells get one row each`() {
        val csv = exporter.export(ReportFixtures.full())
        val cells = csv.lineSequence().filter { it.startsWith("bmsCell,") }.toList()
        assertEquals(4, cells.size)
        assertTrue(cells.first().contains("3.300"))
    }

    @Test
    fun `fields containing commas are quoted`() {
        val csv = exporter.export(ReportFixtures.full())
        // Device name in the fixture is "Test Sensor, v2"
        val nameLine = csv.lineSequence().first { it.startsWith("device,name,") }
        assertTrue("was: $nameLine", nameLine.contains("\"Test Sensor, v2\""))
    }

    @Test
    fun `embedded quotes are doubled per rfc4180`() {
        assertEquals("\"He said \"\"hi\"\"\"", exporter.escape("He said \"hi\""))
    }

    @Test
    fun `newlines are quoted so they cannot break the grid`() {
        assertTrue(exporter.escape("line1\nline2").startsWith("\""))
    }

    @Test
    fun `plain fields are not quoted`() {
        assertEquals("simple", exporter.escape("simple"))
    }

    @Test
    fun `numbers use dot decimal separator regardless of locale`() {
        // Regression guard: a comma decimal separator would corrupt every CSV row.
        assertEquals("3.14", exporter.num(3.14159, 2))
        assertEquals("", exporter.num(null, 2))
    }

    @Test
    fun `every line has six columns`() {
        val csv = exporter.export(ReportFixtures.full())
        csv.lineSequence().filter { it.isNotBlank() }.forEach { line ->
            val columns = countColumns(line)
            assertEquals("wrong column count in: $line", 6, columns)
        }
    }

    /** Counts commas outside of quoted regions. */
    private fun countColumns(line: String): Int {
        var inQuotes = false
        var count = 1
        var index = 0
        while (index < line.length) {
            val char = line[index]
            when {
                char == '"' && inQuotes && index + 1 < line.length && line[index + 1] == '"' -> index++
                char == '"' -> inQuotes = !inQuotes
                char == ',' && !inQuotes -> count++
            }
            index++
        }
        return count
    }
}
