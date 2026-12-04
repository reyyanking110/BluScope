package dev.bluscope.diagnostics.gatt

import kotlin.math.roundToLong

/**
 * Bounds-checked little-endian reader for GATT characteristic payloads.
 *
 * Every accessor returns null instead of throwing or zero-filling when the payload is
 * too short. This is the single most important rule in the parsing layer: a truncated or
 * malformed value must surface as "unavailable", never as a plausible-looking number.
 * Zero-filling a short buffer is how tools end up reporting 0% battery on a healthy device.
 */
class ByteReader(private val bytes: ByteArray) {

    val size: Int get() = bytes.size

    fun u8(offset: Int): Int? {
        if (offset < 0 || offset >= bytes.size) return null
        return bytes[offset].toInt() and 0xFF
    }

    fun u16(offset: Int): Int? {
        if (offset < 0 || offset + 2 > bytes.size) return null
        val lo = bytes[offset].toInt() and 0xFF
        val hi = bytes[offset + 1].toInt() and 0xFF
        return lo or (hi shl 8)
    }

    fun s16(offset: Int): Short? {
        val raw = u16(offset) ?: return null
        return raw.toShort()
    }

    fun u24(offset: Int): Int? {
        if (offset < 0 || offset + 3 > bytes.size) return null
        val b0 = bytes[offset].toInt() and 0xFF
        val b1 = bytes[offset + 1].toInt() and 0xFF
        val b2 = bytes[offset + 2].toInt() and 0xFF
        return b0 or (b1 shl 8) or (b2 shl 16)
    }

    fun u32(offset: Int): Long? {
        if (offset < 0 || offset + 4 > bytes.size) return null
        var value = 0L
        for (i in 3 downTo 0) {
            value = (value shl 8) or (bytes[offset + i].toLong() and 0xFF)
        }
        return value
    }

    /** IEEE-11073 16-bit SFLOAT: 12-bit mantissa, 4-bit base-10 exponent. */
    fun sfloat(offset: Int): Double? {
        val raw = u16(offset) ?: return null
        val mantissa = raw and 0x0FFF
        var exponent = (raw shr 12) and 0x0F
        if (exponent >= 0x8) exponent -= 0x10

        // 0x07FF is the spec's NaN, 0x0800 is NRes, 0x07FE is +INFINITY, 0x0802 is -INFINITY.
        return when (raw) {
            0x07FF, 0x0800, 0x07FE, 0x0802 -> null
            else -> {
                val signedMantissa = if (mantissa >= 0x0800) mantissa - 0x1000 else mantissa
                signedMantissa * Math.pow(10.0, exponent.toDouble())
            }
        }
    }

    /** UTF-8 string, trimmed of the trailing NUL some devices append. */
    fun utf8(offset: Int = 0, length: Int = bytes.size - offset): String? {
        if (offset < 0 || length < 0 || offset + length > bytes.size) return null
        return String(bytes, offset, length, Charsets.UTF_8).trimEnd('\u0000').trim()
            .takeIf { it.isNotEmpty() }
    }

    fun hex(): String = bytes.joinToString(" ") { "%02X".format(it) }

    companion object {
        /** Scale helper that keeps floating-point noise out of displayed values. */
        fun round(value: Double, decimals: Int): Double {
            var factor = 1.0
            repeat(decimals) { factor *= 10.0 }
            return (value * factor).roundToLong() / factor
        }
    }
}
