package com.mobileestmprogrammer.stlinkcore

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class FOptionBytesTest {
    @Test
    fun `parseHexBytes accepts spaced 0x-prefixed hex as exactly sixteen bytes`() {
        val parsed = FOptionBytes.parseHexBytes(
            "0xAA 0x55 0xFE 0x01 0x10 0xEF 0x20 0xDF " +
                "0x30 0xCF 0x40 0xBF 0x50 0xAF 0x60 0x9F",
        )

        assertArrayEquals(
            bytes(0xAA, 0x55, 0xFE, 0x01, 0x10, 0xEF, 0x20, 0xDF, 0x30, 0xCF, 0x40, 0xBF, 0x50, 0xAF, 0x60, 0x9F),
            parsed,
        )
    }

    @Test
    fun `parseHexBytes rejects payloads that are not exactly sixteen bytes`() {
        assertThrows(IllegalArgumentException::class.java) {
            FOptionBytes.parseHexBytes("0xAA 0x55 0xFF")
        }

        assertThrows(IllegalArgumentException::class.java) {
            FOptionBytes.parseHexBytes(
                "0xAA 0x55 0xFE 0x01 0x10 0xEF 0x20 0xDF " +
                    "0x30 0xCF 0x40 0xBF 0x50 0xAF 0x60 0x9F 0x70",
            )
        }
    }

    @Test
    fun `defaultLevel0 builds AA55 RDP with erased option bytes normalized to valid complements`() {
        assertArrayEquals(
            bytes(0xAA, 0x55, 0xFF, 0x00, 0xFF, 0x00, 0xFF, 0x00, 0xFF, 0x00, 0xFF, 0x00, 0xFF, 0x00, 0xFF, 0x00),
            FOptionBytes.defaultLevel0(),
        )
    }

    @Test
    fun `withReadProtection level1 sets FF00 RDP while preserving current user and write protection bytes`() {
        val current = bytes(0xAA, 0x55, 0xA5, 0x5A, 0x01, 0xFE, 0x23, 0xDC, 0x45, 0xBA, 0x67, 0x98, 0x89, 0x76, 0xAB, 0x54)

        val level1 = FOptionBytes.withReadProtection(current, ReadProtectionLevel.LEVEL1)

        assertArrayEquals(
            bytes(0xFF, 0x00, 0xA5, 0x5A, 0x01, 0xFE, 0x23, 0xDC, 0x45, 0xBA, 0x67, 0x98, 0x89, 0x76, 0xAB, 0x54),
            level1,
        )
    }

    @Test
    fun `withReadProtection rejects current payloads that are not sixteen bytes`() {
        assertThrows(IllegalArgumentException::class.java) {
            FOptionBytes.withReadProtection(bytes(0xAA, 0x55, 0xFF), ReadProtectionLevel.LEVEL0)
        }
    }

    @Test
    fun `withReadProtection rejects level2 because RDP2 is irreversible`() {
        assertThrows(IllegalArgumentException::class.java) {
            FOptionBytes.withReadProtection(FOptionBytes.defaultLevel0(), ReadProtectionLevel.LEVEL2)
        }
    }

    private fun bytes(vararg values: Int): ByteArray = values.map { it.toByte() }.toByteArray()
}
