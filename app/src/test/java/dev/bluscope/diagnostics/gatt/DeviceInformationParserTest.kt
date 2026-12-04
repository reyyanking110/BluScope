package dev.bluscope.diagnostics.gatt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceInformationParserTest {

    private val parser = DeviceInformationParser()

    private fun utf8(text: String) = text.toByteArray(Charsets.UTF_8)

    @Test
    fun `reads the string characteristics`() {
        val result = parser.parse(
            mapOf(
                CharacteristicIds.MANUFACTURER_NAME to utf8("Acme Corp"),
                CharacteristicIds.MODEL_NUMBER to utf8("AB-123"),
                CharacteristicIds.SERIAL_NUMBER to utf8("SN0001"),
                CharacteristicIds.HARDWARE_REVISION to utf8("HW1.2"),
                CharacteristicIds.FIRMWARE_REVISION to utf8("FW2.0.1"),
                CharacteristicIds.SOFTWARE_REVISION to utf8("SW3"),
            ),
        )
        with(result.information) {
            assertEquals("Acme Corp", manufacturer)
            assertEquals("AB-123", model)
            assertEquals("SN0001", serial)
            assertEquals("HW1.2", hardware)
            assertEquals("FW2.0.1", firmware)
            assertEquals("SW3", software)
        }
        assertTrue(result.telemetry.size >= 6)
    }

    @Test
    fun `missing characteristics stay null`() {
        val result = parser.parse(mapOf(CharacteristicIds.MANUFACTURER_NAME to utf8("Acme")))
        assertNotNull(result.information.manufacturer)
        assertNull(result.information.model)
        assertNull(result.information.serial)
        assertNull(result.information.firmware)
    }

    @Test
    fun `trailing NUL and whitespace are trimmed`() {
        val payload = byteArrayOf(0x41, 0x63, 0x6D, 0x65, 0x00, 0x00)
        val result = parser.parse(mapOf(CharacteristicIds.MANUFACTURER_NAME to payload))
        assertEquals("Acme", result.information.manufacturer)
    }

    @Test
    fun `empty payload does not produce an empty-string value`() {
        val result = parser.parse(mapOf(CharacteristicIds.MANUFACTURER_NAME to ByteArray(0)))
        assertNull(result.information.manufacturer)
    }

    @Test
    fun `system id decodes to identifier and OUI`() {
        // 8 bytes, little-endian: 5-byte identifier then 3-byte OUI.
        val bytes = byteArrayOf(
            0x01, 0x02, 0x03, 0x04, 0x05, // identifier, reversed below
            0xAA.toByte(), 0xBB.toByte(), 0xCC.toByte(), // OUI
        )
        val decoded = parser.decodeSystemId(bytes)
        assertNotNull(decoded)
        // Identifier is rendered most-significant first.
        assertTrue("was $decoded", decoded!!.startsWith("0504030201"))
        assertTrue("was $decoded", decoded.contains("CC:BB:AA"))
    }

    @Test
    fun `short system id is rejected`() {
        assertNull(parser.decodeSystemId(byteArrayOf(1, 2, 3)))
    }

    @Test
    fun `pnp id decodes source vendor product version`() {
        val bytes = byteArrayOf(
            0x02, // USB
            0x0D, 0x00, // vendor 0x000D
            0x34, 0x12, // product 0x1234
            0x01, 0x00, // version 0x0001
        )
        val decoded = parser.decodePnpId(bytes)
        assertNotNull(decoded)
        assertTrue("was $decoded", decoded!!.contains("USB"))
        assertTrue("was $decoded", decoded.contains("0x000D"))
        assertTrue("was $decoded", decoded.contains("0x1234"))
    }

    @Test
    fun `pnp id with bluetooth sig source is labelled`() {
        val bytes = byteArrayOf(0x01, 0x01, 0x00, 0x02, 0x00, 0x03, 0x00)
        val decoded = parser.decodePnpId(bytes)
        assertTrue("was $decoded", decoded!!.contains("Bluetooth SIG"))
    }

    @Test
    fun `short pnp payload is rejected`() {
        assertNull(parser.decodePnpId(byteArrayOf(0x02, 0x0D)))
    }

    @Test
    fun `present characteristics are recorded for capability analysis`() {
        val result = parser.parse(
            mapOf(
                CharacteristicIds.MANUFACTURER_NAME to utf8("A"),
                CharacteristicIds.MODEL_NUMBER to utf8("B"),
            ),
        )
        assertEquals(
            setOf(CharacteristicIds.MANUFACTURER_NAME, CharacteristicIds.MODEL_NUMBER),
            result.information.presentCharacteristics,
        )
    }

    @Test
    fun `empty input produces an empty but valid result`() {
        val result = parser.parse(emptyMap())
        assertTrue(result.information.isEmpty)
        assertTrue(result.telemetry.isEmpty())
    }
}
