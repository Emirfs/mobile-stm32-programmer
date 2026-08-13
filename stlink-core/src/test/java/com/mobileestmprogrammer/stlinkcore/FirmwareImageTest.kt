package com.mobileestmprogrammer.stlinkcore

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.util.Locale

private const val ELF32_HEADER_SIZE = 52
private const val ELF32_PROGRAM_HEADER_SIZE = 32
private const val ET_EXEC = 2
private const val EM_ARM = 40
private const val PT_LOAD = 1
private const val PT_NOTE = 4
private const val PF_X = 0x1
private const val PF_R = 0x4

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
    fun `elf loadable segment uses physical flash address and file bytes only`() {
        val image = FirmwareImage.fromElf(
            elf32ArmLittleEndian(
                ElfSegment(
                    physicalAddress = 0x08004000u,
                    virtualAddress = 0x20000000u,
                    bytes = bytes(0xDE, 0xAD, 0xBE, 0xEF),
                    memorySize = 8,
                ),
                ElfSegment(
                    physicalAddress = 0x08005000u,
                    bytes = bytes(0x99, 0x88),
                    type = PT_NOTE,
                ),
                ElfSegment(
                    physicalAddress = 0x08006000u,
                    bytes = bytes(),
                    memorySize = 16,
                ),
            ),
        )

        assertEquals(1, image.ranges.size)
        assertEquals(0x08004000u, image.startAddress)
        assertEquals(0x08004004u, image.endAddress)
        assertEquals(4, image.byteCount)
        assertEquals(0x08004000u, image.ranges.single().address)
        assertArrayEquals(bytes(0xDE, 0xAD, 0xBE, 0xEF), image.ranges.single().bytes)
    }

    @Test
    fun `elf rejects unsupported headers before reading load ranges`() {
        val validElf = elf32ArmLittleEndian(
            ElfSegment(
                physicalAddress = 0x08000000u,
                bytes = bytes(0x01),
            ),
        )
        val cases = listOf(
            ElfRejection("bad magic", validElf.withByte(0, 0x00), "ELF magic mismatch"),
            ElfRejection("64-bit class", validElf.withByte(4, 0x02), "ELF must be 32-bit"),
            ElfRejection("big endian", validElf.withByte(5, 0x02), "ELF must be little-endian"),
            ElfRejection("wrong machine", validElf.withShort(18, 0x03), "ELF machine must be ARM"),
        )

        cases.forEach { case ->
            val error = assertThrows(IllegalArgumentException::class.java) {
                FirmwareImage.fromElf(case.bytes)
            }

            assertEquals(case.name, case.expectedMessage, error.message)
        }
    }

    @Test
    fun `elf rejects file with no loadable flash data`() {
        val error = assertThrows(IllegalArgumentException::class.java) {
            FirmwareImage.fromElf(
                elf32ArmLittleEndian(
                    ElfSegment(
                        physicalAddress = 0x08000000u,
                        bytes = bytes(0x11, 0x22),
                        type = PT_NOTE,
                    ),
                    ElfSegment(
                        physicalAddress = 0x08001000u,
                        bytes = bytes(),
                        memorySize = 16,
                    ),
                ),
            )
        }

        assertEquals("ELF contains no loadable flash data", error.message)
    }

    @Test
    fun `elf rejects overlapping loadable flash ranges`() {
        val error = assertThrows(IllegalArgumentException::class.java) {
            FirmwareImage.fromElf(
                elf32ArmLittleEndian(
                    ElfSegment(
                        physicalAddress = 0x08000000u,
                        bytes = bytes(0x01, 0x02, 0x03, 0x04),
                    ),
                    ElfSegment(
                        physicalAddress = 0x08000002u,
                        bytes = bytes(0xAA, 0xBB),
                    ),
                ),
            )
        }

        assertEquals("ELF load ranges overlap at 0x8000002", error.message)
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
    fun `motorola s-record S3 data maps into STM32 flash address space`() {
        val image = FirmwareImage.fromMotorolaSRecord(
            srec(
                s3Record(0x08000010u, 0xDE, 0xAD, 0xBE, 0xEF),
                s7Termination(0x08000010u),
            ),
        )

        assertEquals(1, image.ranges.size)
        assertEquals(0x08000010u, image.startAddress)
        assertEquals(0x08000014u, image.endAddress)
        assertEquals(0x08000010u, image.ranges.single().address)
        assertArrayEquals(bytes(0xDE, 0xAD, 0xBE, 0xEF), image.ranges.single().bytes)
    }

    @Test
    fun `motorola s-record S1 and S2 data records use their declared address widths`() {
        val s1Image = FirmwareImage.fromMotorolaSRecord(
            srec(
                s1Record(0x1234u, 0x11, 0x22),
                s9Termination(0x1234u),
            ),
        )
        val s2Image = FirmwareImage.fromMotorolaSRecord(
            srec(
                s2Record(0x012345u, 0x33, 0x44),
                s8Termination(0x012345u),
            ),
        )

        assertEquals(0x00001234u, s1Image.ranges.single().address)
        assertArrayEquals(bytes(0x11, 0x22), s1Image.ranges.single().bytes)
        assertEquals(0x00012345u, s2Image.ranges.single().address)
        assertArrayEquals(bytes(0x33, 0x44), s2Image.ranges.single().bytes)
    }

    @Test
    fun `motorola s-record coalesces contiguous data records into one flash range`() {
        val image = FirmwareImage.fromMotorolaSRecord(
            srec(
                s3Record(0x08000000u, 0x01, 0x02),
                s3Record(0x08000002u, 0x03, 0x04),
                s7Termination(0x08000000u),
            ),
        )

        assertEquals(1, image.ranges.size)
        assertEquals(0x08000000u, image.ranges.single().address)
        assertArrayEquals(bytes(0x01, 0x02, 0x03, 0x04), image.ranges.single().bytes)
    }

    @Test
    fun `motorola s-record rejects checksum mismatch before accepting data`() {
        val badChecksum = s3Record(0x08000000u, 0x01).dropLast(2) + "00"

        val error = assertThrows(IllegalArgumentException::class.java) {
            FirmwareImage.fromMotorolaSRecord(srec(badChecksum, s7Termination(0x08000000u)))
        }

        assertEquals("S-record line 1 checksum mismatch", error.message)
    }

    @Test
    fun `motorola s-record rejects overlapping data records`() {
        val error = assertThrows(IllegalArgumentException::class.java) {
            FirmwareImage.fromMotorolaSRecord(
                srec(
                    s3Record(0x08000000u, 0x11, 0x22),
                    s3Record(0x08000001u, 0x33, 0x44),
                    s7Termination(0x08000000u),
                ),
            )
        }

        assertEquals("S-record line 2 overlaps address 0x8000001", error.message)
    }

    @Test
    fun `motorola s-record rejects data without termination record`() {
        val error = assertThrows(IllegalArgumentException::class.java) {
            FirmwareImage.fromMotorolaSRecord(
                srec(
                    s3Record(0x08000000u, 0xAA),
                ),
            )
        }

        assertEquals("S-record missing termination record", error.message)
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

    private data class ElfSegment(
        val physicalAddress: UInt,
        val bytes: ByteArray,
        val virtualAddress: UInt = physicalAddress,
        val memorySize: Int = bytes.size,
        val type: Int = PT_LOAD,
        val flags: Int = PF_R or PF_X,
    )

    private data class ElfRejection(
        val name: String,
        val bytes: ByteArray,
        val expectedMessage: String,
    )

    private fun elf32ArmLittleEndian(vararg segments: ElfSegment): ByteArray {
        val programHeadersOffset = ELF32_HEADER_SIZE
        val dataStart = ELF32_HEADER_SIZE + ELF32_PROGRAM_HEADER_SIZE * segments.size
        var nextDataOffset = dataStart
        val segmentOffsets = segments.map { segment ->
            nextDataOffset.also { nextDataOffset += segment.bytes.size }
        }
        val elf = ByteArray(nextDataOffset)

        elf[0] = 0x7F
        elf[1] = 'E'.code.toByte()
        elf[2] = 'L'.code.toByte()
        elf[3] = 'F'.code.toByte()
        elf[4] = 1.toByte()
        elf[5] = 1.toByte()
        elf[6] = 1.toByte()

        elf.putShort(16, ET_EXEC)
        elf.putShort(18, EM_ARM)
        elf.putInt(20, 1)
        elf.putUInt(24, segments.firstOrNull()?.physicalAddress ?: 0u)
        elf.putInt(28, programHeadersOffset)
        elf.putShort(40, ELF32_HEADER_SIZE)
        elf.putShort(42, ELF32_PROGRAM_HEADER_SIZE)
        elf.putShort(44, segments.size)

        segments.forEachIndexed { index, segment ->
            val headerOffset = programHeadersOffset + index * ELF32_PROGRAM_HEADER_SIZE
            elf.putInt(headerOffset, segment.type)
            elf.putInt(headerOffset + 4, segmentOffsets[index])
            elf.putUInt(headerOffset + 8, segment.virtualAddress)
            elf.putUInt(headerOffset + 12, segment.physicalAddress)
            elf.putInt(headerOffset + 16, segment.bytes.size)
            elf.putInt(headerOffset + 20, segment.memorySize)
            elf.putInt(headerOffset + 24, segment.flags)
            elf.putInt(headerOffset + 28, 4)
            segment.bytes.copyInto(elf, segmentOffsets[index])
        }

        return elf
    }

    private fun ByteArray.withByte(index: Int, value: Int): ByteArray = copyOf().also { copy ->
        copy[index] = value.toByte()
    }

    private fun ByteArray.withShort(index: Int, value: Int): ByteArray = copyOf().also { copy ->
        copy.putShort(index, value)
    }

    private fun ByteArray.putUInt(index: Int, value: UInt) {
        putInt(index, value.toInt())
    }

    private fun ByteArray.putShort(index: Int, value: Int) {
        this[index] = (value and 0xFF).toByte()
        this[index + 1] = ((value ushr 8) and 0xFF).toByte()
    }

    private fun ByteArray.putInt(index: Int, value: Int) {
        this[index] = (value and 0xFF).toByte()
        this[index + 1] = ((value ushr 8) and 0xFF).toByte()
        this[index + 2] = ((value ushr 16) and 0xFF).toByte()
        this[index + 3] = ((value ushr 24) and 0xFF).toByte()
    }

    private fun hex(vararg records: String): String = records.joinToString("\n")

    private fun srec(vararg records: String): String = records.joinToString("\n")

    private fun s1Record(address: UInt, vararg values: Int): String = sRecord(
        type = '1',
        addressByteCount = 2,
        address = address,
        data = values,
    )

    private fun s2Record(address: UInt, vararg values: Int): String = sRecord(
        type = '2',
        addressByteCount = 3,
        address = address,
        data = values,
    )

    private fun s3Record(address: UInt, vararg values: Int): String = sRecord(
        type = '3',
        addressByteCount = 4,
        address = address,
        data = values,
    )

    private fun s7Termination(address: UInt): String = sRecord(
        type = '7',
        addressByteCount = 4,
        address = address,
        data = intArrayOf(),
    )

    private fun s8Termination(address: UInt): String = sRecord(
        type = '8',
        addressByteCount = 3,
        address = address,
        data = intArrayOf(),
    )

    private fun s9Termination(address: UInt): String = sRecord(
        type = '9',
        addressByteCount = 2,
        address = address,
        data = intArrayOf(),
    )

    private fun sRecord(type: Char, addressByteCount: Int, address: UInt, data: IntArray): String {
        val addressBytes = (addressByteCount - 1 downTo 0).map { shift ->
            ((address shr (shift * 8)) and 0xFFu).toInt()
        }
        val fields = listOf(addressByteCount + data.size + 1) + addressBytes + data.map { it and 0xFF }
        val checksum = fields.sum().inv() and 0xFF
        return (fields + checksum).joinToString(prefix = "S$type", separator = "") { value ->
            String.format(Locale.US, "%02X", value and 0xFF)
        }
    }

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
