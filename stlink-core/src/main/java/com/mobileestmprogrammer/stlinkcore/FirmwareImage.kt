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
    }
}
