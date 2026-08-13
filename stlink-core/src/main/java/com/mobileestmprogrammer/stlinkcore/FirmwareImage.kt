package com.mobileestmprogrammer.stlinkcore

data class FirmwareImage(
    val ranges: List<FlashRange>,
) {
    init {
        require(ranges.isNotEmpty()) { "Firmware image must contain at least one range" }
        require(ranges.zipWithNext().all { (left, right) -> left.endAddress <= right.address }) {
            "Firmware ranges must be sorted and non-overlapping"
        }
    }

    val byteCount: Int = ranges.sumOf { it.bytes.size }
    val startAddress: UInt = ranges.first().address
    val endAddress: UInt = ranges.maxOf { it.endAddress }

    fun requireFitsInFlash(profile: Stm32FlashProfile, flashSizeBytes: Long?) {
        val base = profile.flashBaseAddress
        val end = flashSizeBytes?.let { base + it.toUInt() }
        ranges.forEach { range ->
            require(range.address >= base) {
                "Firmware starts before flash: 0x${range.address.toString(16).uppercase()} < 0x${base.toString(16).uppercase()}"
            }
            if (end != null) {
                require(range.endAddress <= end) {
                    "Firmware range 0x${range.address.toString(16).uppercase()}..0x${range.endAddress.toString(16).uppercase()} exceeds flash end 0x${end.toString(16).uppercase()}"
                }
            }
        }
    }

    companion object {
        fun fromBinary(baseAddress: UInt, bytes: ByteArray): FirmwareImage =
            FirmwareImage(listOf(FlashRange(baseAddress, bytes.copyOf())))

        fun fromIntelHex(text: String): FirmwareImage {
            val segments = mutableMapOf<UInt, Byte>()
            var upperAddress = 0u
            var sawEndOfFile = false

            text.lineSequence().forEachIndexed { index, rawLine ->
                val lineNumber = index + 1
                val line = rawLine.trim()
                if (line.isEmpty()) return@forEachIndexed
                require(line.startsWith(":")) { "Intel HEX line $lineNumber missing ':'" }
                require(line.length >= 11 && (line.length - 1) % 2 == 0) { "Intel HEX line $lineNumber has invalid length" }

                val record = line.drop(1).chunked(2).map { it.toInt(16) }
                val byteCount = record[0]
                require(record.size == byteCount + 5) { "Intel HEX line $lineNumber byte count mismatch" }
                val checksum = record.fold(0) { acc, value -> (acc + value) and 0xFF }
                require(checksum == 0) { "Intel HEX line $lineNumber checksum mismatch" }

                val offset = ((record[1] shl 8) or record[2]).toUInt()
                val type = record[3]
                val data = record.subList(4, 4 + byteCount)

                when (type) {
                    0x00 -> {
                        require(!sawEndOfFile) { "Intel HEX line $lineNumber has data after EOF" }
                        val base = upperAddress + offset
                        data.forEachIndexed { dataOffset, value ->
                            val address = base + dataOffset.toUInt()
                            require(segments.put(address, value.toByte()) == null) {
                                "Intel HEX line $lineNumber overlaps address 0x${address.toString(16).uppercase()}"
                            }
                        }
                    }
                    0x01 -> {
                        require(byteCount == 0) { "Intel HEX EOF line $lineNumber must have 0 data bytes" }
                        sawEndOfFile = true
                    }
                    0x02 -> {
                        require(byteCount == 2) { "Intel HEX extended segment line $lineNumber must have 2 data bytes" }
                        upperAddress = (((data[0] shl 8) or data[1]).toUInt() shl 4)
                    }
                    0x04 -> {
                        require(byteCount == 2) { "Intel HEX extended linear line $lineNumber must have 2 data bytes" }
                        upperAddress = (((data[0] shl 8) or data[1]).toUInt() shl 16)
                    }
                    0x03, 0x05 -> Unit
                    else -> error("Intel HEX line $lineNumber has unsupported record type 0x${type.toString(16).uppercase()}")
                }
            }

            require(sawEndOfFile) { "Intel HEX missing EOF record" }
            require(segments.isNotEmpty()) { "Intel HEX contains no data records" }
            return FirmwareImage(coalesceSegments(segments))
        }

        fun fromMotorolaSRecord(text: String): FirmwareImage {
            val segments = mutableMapOf<UInt, Byte>()
            var sawTermination = false

            text.lineSequence().forEachIndexed { index, rawLine ->
                val lineNumber = index + 1
                val line = rawLine.trim()
                if (line.isEmpty()) return@forEachIndexed
                require(line.length >= 4 && line[0] == 'S') { "S-record line $lineNumber missing S-record prefix" }
                val type = line[1]
                require(type in '0'..'9') { "S-record line $lineNumber has invalid record type" }
                require(line.length % 2 == 0) { "S-record line $lineNumber has invalid length" }

                val record = line.drop(2).chunked(2).map { it.toInt(16) }
                val byteCount = record[0]
                require(record.size == byteCount + 1) { "S-record line $lineNumber byte count mismatch" }
                val checksum = record.fold(0) { acc, value -> (acc + value) and 0xFF }
                require(checksum == 0xFF) { "S-record line $lineNumber checksum mismatch" }

                val addressBytes = when (type) {
                    '0', '1', '5', '9' -> 2
                    '2', '6', '8' -> 3
                    '3', '7' -> 4
                    else -> 0
                }
                require(byteCount >= addressBytes + 1) { "S-record line $lineNumber byte count too small" }
                val data = record.subList(1 + addressBytes, record.lastIndex)

                when (type) {
                    '0', '5', '6' -> Unit
                    '1', '2', '3' -> {
                        require(!sawTermination) { "S-record line $lineNumber has data after termination" }
                        val base = record.subList(1, 1 + addressBytes)
                            .fold(0u) { acc, value -> (acc shl 8) or value.toUInt() }
                        data.forEachIndexed { dataOffset, value ->
                            val address = base + dataOffset.toUInt()
                            require(segments.put(address, value.toByte()) == null) {
                                "S-record line $lineNumber overlaps address 0x${address.toString(16).uppercase()}"
                            }
                        }
                    }
                    '7', '8', '9' -> {
                        require(data.isEmpty()) { "S-record termination line $lineNumber must not contain data bytes" }
                        sawTermination = true
                    }
                    else -> error("S-record line $lineNumber has unsupported record type S$type")
                }
            }

            require(sawTermination) { "S-record missing termination record" }
            require(segments.isNotEmpty()) { "S-record contains no data records" }
            return FirmwareImage(coalesceSegments(segments))
        }

        fun fromElf(bytes: ByteArray): FirmwareImage {
            require(bytes.size >= ELF32_HEADER_SIZE) { "ELF header is truncated" }
            require(
                bytes[0] == 0x7F.toByte() &&
                    bytes[1] == 'E'.code.toByte() &&
                    bytes[2] == 'L'.code.toByte() &&
                    bytes[3] == 'F'.code.toByte(),
            ) { "ELF magic mismatch" }
            require(byteAt(bytes, 4) == ELF_CLASS_32) { "ELF must be 32-bit" }
            require(byteAt(bytes, 5) == ELF_DATA_LITTLE_ENDIAN) { "ELF must be little-endian" }
            require(byteAt(bytes, 6) == ELF_VERSION_CURRENT) { "ELF version must be 1" }
            require(readU16Le(bytes, 18) == ELF_MACHINE_ARM) { "ELF machine must be ARM" }

            val programRanges = loadRangesFromProgramHeaders(bytes)
            val ranges = programRanges.ifEmpty { loadRangesFromSections(bytes) }
            return FirmwareImage(sortedNonOverlappingRanges("ELF", ranges))
        }

        private fun loadRangesFromProgramHeaders(bytes: ByteArray): List<FlashRange> {
            val phOffset = readU32Le(bytes, 28).toLong()
            val phEntrySize = readU16Le(bytes, 42)
            val phCount = readU16Le(bytes, 44)
            if (phCount == 0) return emptyList()
            require(phEntrySize >= ELF32_PROGRAM_HEADER_SIZE) { "ELF program header entry is too small" }

            return buildList {
                repeat(phCount) { index ->
                    val entryOffset = phOffset + index.toLong() * phEntrySize.toLong()
                    requireSlice(bytes, entryOffset, ELF32_PROGRAM_HEADER_SIZE.toLong(), "ELF program header $index")
                    val type = readU32Le(bytes, entryOffset.toInt())
                    if (type != ELF_PROGRAM_LOAD) return@repeat

                    val fileOffset = readU32Le(bytes, entryOffset.toInt() + 4).toLong()
                    val virtualAddress = readU32Le(bytes, entryOffset.toInt() + 8)
                    val physicalAddress = readU32Le(bytes, entryOffset.toInt() + 12)
                    val fileSize = readU32Le(bytes, entryOffset.toInt() + 16).toLong()
                    val memorySize = readU32Le(bytes, entryOffset.toInt() + 20).toLong()
                    if (fileSize == 0L) return@repeat
                    require(memorySize >= fileSize) { "ELF PT_LOAD $index has file size larger than memory size" }

                    val address = if (physicalAddress != 0u) physicalAddress else virtualAddress
                    add(loadRange("ELF PT_LOAD $index", bytes, address, fileOffset, fileSize))
                }
            }
        }

        private fun loadRangesFromSections(bytes: ByteArray): List<FlashRange> {
            val sectionOffset = readU32Le(bytes, 32).toLong()
            val sectionEntrySize = readU16Le(bytes, 46)
            val sectionCount = readU16Le(bytes, 48)
            if (sectionCount == 0) return emptyList()
            require(sectionEntrySize >= ELF32_SECTION_HEADER_SIZE) { "ELF section header entry is too small" }

            return buildList {
                repeat(sectionCount) { index ->
                    val entryOffset = sectionOffset + index.toLong() * sectionEntrySize.toLong()
                    requireSlice(bytes, entryOffset, ELF32_SECTION_HEADER_SIZE.toLong(), "ELF section header $index")
                    val type = readU32Le(bytes, entryOffset.toInt() + 4)
                    val flags = readU32Le(bytes, entryOffset.toInt() + 8)
                    if (type != ELF_SECTION_PROGBITS || flags and ELF_SECTION_ALLOC == 0u) return@repeat

                    val address = readU32Le(bytes, entryOffset.toInt() + 12)
                    val fileOffset = readU32Le(bytes, entryOffset.toInt() + 16).toLong()
                    val size = readU32Le(bytes, entryOffset.toInt() + 20).toLong()
                    if (size == 0L) return@repeat
                    add(loadRange("ELF section $index", bytes, address, fileOffset, size))
                }
            }
        }

        private fun sortedNonOverlappingRanges(source: String, ranges: List<FlashRange>): List<FlashRange> {
            require(ranges.isNotEmpty()) { "$source contains no loadable flash data" }
            val sorted = ranges.sortedBy { it.address }
            sorted.zipWithNext().forEach { (left, right) ->
                require(left.endAddress <= right.address) {
                    "$source load ranges overlap at 0x${right.address.toString(16).uppercase()}"
                }
            }
            return sorted
        }

        private fun loadRange(
            source: String,
            bytes: ByteArray,
            address: UInt,
            fileOffset: Long,
            size: Long,
        ): FlashRange {
            requireSlice(bytes, fileOffset, size, source)
            val addressCapacity = UInt.MAX_VALUE.toULong() - address.toULong() + 1uL
            require(size.toULong() <= addressCapacity) { "$source exceeds 32-bit address space" }
            return FlashRange(
                address = address,
                bytes = bytes.copyOfRange(fileOffset.toInt(), (fileOffset + size).toInt()),
            )
        }

        private fun coalesceSegments(bytesByAddress: Map<UInt, Byte>): List<FlashRange> {
            val sorted = bytesByAddress.toSortedMap(compareBy { it })
            val ranges = mutableListOf<FlashRange>()
            var currentStart: UInt? = null
            var current = mutableListOf<Byte>()
            var expectedNext: UInt? = null

            sorted.forEach { (address, byte) ->
                if (currentStart == null || expectedNext != address) {
                    if (currentStart != null) {
                        ranges += FlashRange(currentStart!!, current.toByteArray())
                    }
                    currentStart = address
                    current = mutableListOf()
                }
                current += byte
                expectedNext = address + 1u
            }
            ranges += FlashRange(currentStart!!, current.toByteArray())
            return ranges
        }

        private fun byteAt(bytes: ByteArray, offset: Int): Int =
            bytes[offset].toInt() and 0xFF

        private fun readU16Le(bytes: ByteArray, offset: Int): Int {
            requireSlice(bytes, offset.toLong(), 2, "ELF 16-bit field")
            return byteAt(bytes, offset) or (byteAt(bytes, offset + 1) shl 8)
        }

        private fun readU32Le(bytes: ByteArray, offset: Int): UInt {
            requireSlice(bytes, offset.toLong(), 4, "ELF 32-bit field")
            return byteAt(bytes, offset).toUInt() or
                (byteAt(bytes, offset + 1).toUInt() shl 8) or
                (byteAt(bytes, offset + 2).toUInt() shl 16) or
                (byteAt(bytes, offset + 3).toUInt() shl 24)
        }

        private fun requireSlice(bytes: ByteArray, offset: Long, size: Long, label: String) {
            require(offset >= 0 && size >= 0 && offset <= bytes.size.toLong() && size <= bytes.size.toLong() - offset) {
                "$label outside ELF file"
            }
        }

        private const val ELF32_HEADER_SIZE = 52
        private const val ELF32_PROGRAM_HEADER_SIZE = 32
        private const val ELF32_SECTION_HEADER_SIZE = 40
        private const val ELF_CLASS_32 = 1
        private const val ELF_DATA_LITTLE_ENDIAN = 1
        private const val ELF_VERSION_CURRENT = 1
        private const val ELF_MACHINE_ARM = 40
        private const val ELF_PROGRAM_LOAD = 1u
        private const val ELF_SECTION_PROGBITS = 1u
        private const val ELF_SECTION_ALLOC = 0x2u
    }
}
