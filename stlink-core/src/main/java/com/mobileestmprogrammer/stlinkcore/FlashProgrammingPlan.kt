package com.mobileestmprogrammer.stlinkcore

/** One flash erase operation needed before programming firmware data. */
data class FlashEraseUnit(
    val address: UInt,
    val sizeBytes: Int,
    val label: String,
)

data class FlashProgrammingPlan(
    val profile: Stm32FlashProfile,
    val flashSizeBytes: Long?,
    val image: FirmwareImage,
    val eraseUnits: List<FlashEraseUnit>,
) {
    val eraseByteCount: Long = eraseUnits.sumOf { it.sizeBytes.toLong() }

    val summary: String = buildString {
        append(image.byteCount)
        append("B write in ")
        append(image.ranges.size)
        append(if (image.ranges.size == 1) " range" else " ranges")
        append("; erase ")
        append(eraseUnits.size)
        append(if (eraseUnits.size == 1) " block" else " blocks")
        if (eraseUnits.isNotEmpty()) {
            append(" / ")
            append(eraseByteCount)
            append("B")
        }
    }

    companion object {
        fun forImage(
            image: FirmwareImage,
            profile: Stm32FlashProfile,
            flashSizeBytes: Long?,
        ): FlashProgrammingPlan {
            image.requireFitsInFlash(profile, flashSizeBytes)
            val units = linkedMapOf<UInt, FlashEraseUnit>()
            image.ranges.forEach { range ->
                eraseUnitsForRange(range, profile, flashSizeBytes).forEach { unit ->
                    units.putIfAbsent(unit.address, unit)
                }
            }
            return FlashProgrammingPlan(
                profile = profile,
                flashSizeBytes = flashSizeBytes,
                image = image,
                eraseUnits = units.values.sortedBy { it.address },
            )
        }

        private fun eraseUnitsForRange(
            range: FlashRange,
            profile: Stm32FlashProfile,
            flashSizeBytes: Long?,
        ): List<FlashEraseUnit> = when (profile.family) {
            Stm32Family.F4, Stm32Family.F7 -> sectorEraseUnits(range, profile, flashSizeBytes)
            else -> pageEraseUnits(range, profile)
        }

        private fun pageEraseUnits(range: FlashRange, profile: Stm32FlashProfile): List<FlashEraseUnit> {
            val pageSize = profile.pageSizeBytes
                ?: throw StlinkProtocolException("${profile.family} programming requires erase geometry")
            val out = mutableListOf<FlashEraseUnit>()
            var address = alignDown(range.address, profile.flashBaseAddress, pageSize.toUInt())
            while (address < range.endAddress) {
                out += FlashEraseUnit(
                    address = address,
                    sizeBytes = pageSize,
                    label = "page 0x${address.toString(16).uppercase()}",
                )
                address += pageSize.toUInt()
            }
            return out
        }

        private fun sectorEraseUnits(
            range: FlashRange,
            profile: Stm32FlashProfile,
            flashSizeBytes: Long?,
        ): List<FlashEraseUnit> {
            val flashEnd = flashSizeBytes?.let { profile.flashBaseAddress + it.toUInt() }
            val out = mutableListOf<FlashEraseUnit>()
            var address = sectorStart(range.address, profile.flashBaseAddress)
            while (address < range.endAddress) {
                val next = nextSectorStart(address, profile.flashBaseAddress)
                val sizeEnd = if (flashEnd != null && next > flashEnd) flashEnd else next
                out += FlashEraseUnit(
                    address = address,
                    sizeBytes = (sizeEnd - address).toInt(),
                    label = "sector ${sectorNumber(address, profile.flashBaseAddress)} @ 0x${address.toString(16).uppercase()}",
                )
                address = next
            }
            return out
        }

        private fun alignDown(address: UInt, flashBase: UInt, alignment: UInt): UInt =
            address - ((address - flashBase) % alignment)

        private fun sectorNumber(address: UInt, flashBase: UInt): Int {
            val offset = address - flashBase
            return when {
                offset < 0x4000u -> 0
                offset < 0x8000u -> 1
                offset < 0xC000u -> 2
                offset < 0x10000u -> 3
                offset < 0x20000u -> 4
                else -> 5 + ((offset - 0x20000u) / 0x20000u).toInt()
            }
        }

        private fun sectorStart(address: UInt, flashBase: UInt): UInt {
            val offset = address - flashBase
            val sectorOffset = when {
                offset < 0x4000u -> 0u
                offset < 0x8000u -> 0x4000u
                offset < 0xC000u -> 0x8000u
                offset < 0x10000u -> 0xC000u
                offset < 0x20000u -> 0x10000u
                else -> 0x20000u + (((offset - 0x20000u) / 0x20000u) * 0x20000u)
            }
            return flashBase + sectorOffset
        }

        private fun nextSectorStart(sectorStart: UInt, flashBase: UInt): UInt {
            val offset = sectorStart - flashBase
            val nextOffset = when (offset) {
                0u -> 0x4000u
                0x4000u -> 0x8000u
                0x8000u -> 0xC000u
                0xC000u -> 0x10000u
                0x10000u -> 0x20000u
                else -> offset + 0x20000u
            }
            return flashBase + nextOffset
        }
    }
}

enum class ProgramProgressStep {
    ERASE,
    WRITE,
    VERIFY,
}

data class ProgramProgress(
    val step: ProgramProgressStep,
    val address: UInt,
    val byteCount: Int,
    val completed: Int,
    val total: Int,
)
