package com.mobileestmprogrammer.stlinkcore

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class FlashProgrammingPlanTest {
    @Test
    fun `page plan de-duplicates erase pages and includes boundary-crossed page`() {
        val profile = Stm32FlashProfiles.forDeviceId(0x440u)!!
        val image = FirmwareImage(
            listOf(
                FlashRange(0x08000010u, ByteArray(16) { 0x11.toByte() }),
                FlashRange(0x080003F0u, ByteArray(32) { 0x22.toByte() }),
            ),
        )

        val plan = FlashProgrammingPlan.forImage(image, profile, flashSizeBytes = 64L * 1024L)

        assertEquals(listOf(0x08000000u, 0x08000400u), plan.eraseUnits.map { it.address })
        assertEquals(listOf(1024, 1024), plan.eraseUnits.map { it.sizeBytes })
        assertEquals("48B write in 2 ranges; erase 2 blocks / 2048B", plan.summary)
    }

    @Test
    fun `sector plan uses non-uniform F4 and F7 sectors around base and boundary addresses`() {
        val profiles = listOf(
            Stm32FlashProfiles.forDeviceId(0x413u)!!,
            Stm32FlashProfiles.forDeviceId(0x449u)!!,
        )

        profiles.forEach { profile ->
            val image = FirmwareImage.fromBinary(0x08003FF0u, ByteArray(0xC020) { 0x5A.toByte() })

            val plan = FlashProgrammingPlan.forImage(image, profile, flashSizeBytes = 128L * 1024L)

            assertEquals(
                "${profile.family} sector starts",
                listOf(0x08000000u, 0x08004000u, 0x08008000u, 0x0800C000u, 0x08010000u),
                plan.eraseUnits.map { it.address },
            )
            assertEquals(
                "${profile.family} sector sizes",
                listOf(0x4000, 0x4000, 0x4000, 0x4000, 0x10000),
                plan.eraseUnits.map { it.sizeBytes },
            )
        }
    }

    @Test
    fun `forImage rejects firmware ending past known flash size`() {
        val profile = Stm32FlashProfiles.forDeviceId(0x440u)!!
        val image = FirmwareImage.fromBinary(0x080003FFu, ByteArray(2) { 0xAA.toByte() })

        val error = assertThrows(IllegalArgumentException::class.java) {
            FlashProgrammingPlan.forImage(image, profile, flashSizeBytes = 1024L)
        }

        assertEquals(
            "Firmware range 0x80003FF..0x8000401 exceeds flash end 0x8000400",
            error.message,
        )
    }
}
