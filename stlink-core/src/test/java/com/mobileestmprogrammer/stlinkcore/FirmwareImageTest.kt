package com.mobileestmprogrammer.stlinkcore

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.util.Locale

class FirmwareImageTest {
    @Test
    fun `binary image uses requested base address and owns byte copy`() {
        val source = bytes(0x01, 0x02, 0x7F, 0x80)

        val image = FirmwareImage.fromBinary(0x08004000u, source)
        source[0] = 0x55

        assertEquals(0x08004000u, image.startAddress)
        assertEquals(0x08004004u, image.endAddress)
        assertEquals(4, image.byteCount)
        assertEquals(1, image.ranges.size)
        assertEquals(0x08004000u, image.ranges.single().address)
        assertArrayEquals(bytes(0x01, 0x02, 0x7F, 0x80), image.ranges.single().bytes)
    }

    @Test
    fun `intel hex extended linear address maps data into STM32 flash address space`() {
        val image = FirmwareImage.fromIntelHex(
            hex(
                extendedLinearAddress(0x0800),
                dataRecord(0x0010, 0xDE, 0xAD, 0xBE, 0xEF),
                eofRecord(),
            ),
        )

        assertEquals(1, image.ranges.size)
        assertEquals(0x08000010u, image.ranges.single().address)
        assertEquals(0x08000014u, image.ranges.single().endAddress)
        assertArrayEquals(bytes(0xDE, 0xAD, 0xBE, 0xEF), image.ranges.single().bytes)
    }

    @Test
    fun `intel hex coalesces contiguous data records into one flash range`() {
        val image = FirmwareImage.fromIntelHex(
            hex(
                extendedLinearAddress(0x0800),
                dataRecord(0x0000, 0x01, 0x02),
                dataRecord(0x0002, 0x03, 0x04),
                eofRecord(),
            ),
        )

        assertEquals(1, image.ranges.size)
        assertEquals(0x08000000u, image.ranges.single().address)
        assertArrayEquals(bytes(0x01, 0x02, 0x03, 0x04), image.ranges.single().bytes)
    }

    @Test
    fun `intel hex rejects checksum mismatch before accepting data`() {
        val badChecksum = dataRecord(0x0000, 0x01).dropLast(2) + "00"

        val error = assertThrows(IllegalArgumentException::class.java) {
            FirmwareImage.fromIntelHex(hex(badChecksum, eofRecord()))
        }

        assertEquals("Intel HEX line 1 checksum mismatch", error.message)
    }

    @Test
    fun `intel hex rejects overlapping data records`() {
        val error = assertThrows(IllegalArgumentException::class.java) {
            FirmwareImage.fromIntelHex(
                hex(
                    extendedLinearAddress(0x0800),
                    dataRecord(0x0000, 0x11, 0x22),
                    dataRecord(0x0001, 0x33, 0x44),
                    eofRecord(),
                ),
            )
        }

        assertEquals("Intel HEX line 3 overlaps address 0x8000001", error.message)
    }

    @Test
    fun `requireFitsInFlash rejects image ending past known target flash size`() {
        val profile = Stm32FlashProfiles.forDeviceId(0x440u)!!
        val image = FirmwareImage.fromBinary(0x080003FFu, bytes(0xAA, 0xBB))

        val error = assertThrows(IllegalArgumentException::class.java) {
            image.requireFitsInFlash(profile, flashSizeBytes = 1024L)
        }

        assertEquals(
            "Firmware range 0x80003FF..0x8000401 exceeds flash end 0x8000400",
            error.message,
        )
    }

    private fun hex(vararg records: String): String = records.joinToString("\n")

    private fun extendedLinearAddress(upper16Bits: Int): String = record(
        offset = 0x0000,
        type = 0x04,
        data = intArrayOf((upper16Bits shr 8) and 0xFF, upper16Bits and 0xFF),
    )

    private fun dataRecord(offset: Int, vararg values: Int): String = record(
        offset = offset,
        type = 0x00,
        data = values,
    )

    private fun eofRecord(): String = record(
        offset = 0x0000,
        type = 0x01,
        data = intArrayOf(),
    )

    private fun record(offset: Int, type: Int, data: IntArray): String {
        val fields = listOf(data.size, (offset shr 8) and 0xFF, offset and 0xFF, type) + data.map { it and 0xFF }
        val checksum = (-fields.sum()) and 0xFF
        return (fields + checksum).joinToString(prefix = ":", separator = "") { value ->
            String.format(Locale.US, "%02X", value and 0xFF)
        }
    }

    private fun bytes(vararg values: Int): ByteArray = values.map { it.toByte() }.toByteArray()
}
