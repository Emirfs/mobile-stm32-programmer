package com.mobileestmprogrammer.stlinkcore

data class FirmwareImage(
    val ranges: List<FlashRange>,
) {
    init {
        require(ranges.isNotEmpty()) { "Firmware image must contain at least one range" }
    }

    val byteCount: Int = ranges.sumOf { it.bytes.size }

    companion object {
        fun fromBinary(baseAddress: UInt, bytes: ByteArray): FirmwareImage =
            FirmwareImage(listOf(FlashRange(baseAddress, bytes.copyOf())))
    }
}
