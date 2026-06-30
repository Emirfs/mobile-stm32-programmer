package com.mobileestmprogrammer.stlinkcore

/**
 * Static flash characteristics for an STM32 target, keyed by the DBGMCU device ID
 * (the low 12 bits of the IDCODE register). Enough to drive page/sector erase and
 * write-by-block programming once the SWD link is up.
 */
data class Stm32FlashProfile(
    val deviceId: UInt,
    val name: String,
    val family: Stm32Family,
    val flashBaseAddress: UInt = 0x08000000u,
    val sramBaseAddress: UInt = 0x20000000u,
    /** Address of the factory flash-size register (KB count, 16-bit). */
    val flashSizeRegister: UInt,
    /**
     * Uniform erase page size in bytes for page-based families.
     * Null for sector-based families (F2/F4/F7) whose sectors are non-uniform.
     */
    val pageSizeBytes: Int?,
) {
    val isPageBased: Boolean get() = pageSizeBytes != null

    override fun toString(): String =
        "$name (deviceId=0x${deviceId.toString(16).uppercase().padStart(3, '0')} family=$family " +
            "flashBase=0x${flashBaseAddress.toString(16).uppercase()} " +
            "flashSizeReg=0x${flashSizeRegister.toString(16).uppercase()} " +
            (pageSizeBytes?.let { "page=${it}B" } ?: "sector-based") + ")"
}

/** Live target flash geometry: static profile plus the value read from the flash-size register. */
data class TargetFlashInfo(
    val profile: Stm32FlashProfile,
    val flashSizeKb: Int,
) {
    val flashSizeBytes: Long get() = flashSizeKb.toLong() * 1024L
    val flashEndAddress: UInt get() = (profile.flashBaseAddress + flashSizeBytes.toUInt())
    val pageCount: Int? get() = profile.pageSizeBytes?.let { (flashSizeBytes / it).toInt() }

    override fun toString(): String =
        "${profile.name} flash=${flashSizeKb}KB " +
            "range=0x${profile.flashBaseAddress.toString(16).uppercase()}..0x${flashEndAddress.toString(16).uppercase()} " +
            (profile.pageSizeBytes?.let { "pages=$pageCount x ${it}B" } ?: "sector-based")
}

enum class Stm32Family {
    F0,
    F1,
    F3,
    F4,
    F7,
    L0,
    L1,
    G0,
    G4,
    UNKNOWN,
}

object Stm32FlashProfiles {
    // Flash-size register addresses per family (factory-programmed KB count).
    private const val FLASH_SIZE_F0: UInt = 0x1FFFF7CCu
    private const val FLASH_SIZE_F1: UInt = 0x1FFFF7E0u
    private const val FLASH_SIZE_F3: UInt = 0x1FFFF7CCu
    private const val FLASH_SIZE_F4: UInt = 0x1FFF7A22u
    private const val FLASH_SIZE_F7: UInt = 0x1FF0F442u
    private const val FLASH_SIZE_L0: UInt = 0x1FF8007Cu
    private const val FLASH_SIZE_L1: UInt = 0x1FF8004Cu
    private const val FLASH_SIZE_G0: UInt = 0x1FFF75E0u
    private const val FLASH_SIZE_G4: UInt = 0x1FFF75E0u

    private val PROFILES: Map<UInt, Stm32FlashProfile> = listOf(
        // --- STM32F0 (Cortex-M0), 1 KB or 2 KB pages ---
        Stm32FlashProfile(0x444u, "STM32F03x", Stm32Family.F0, flashSizeRegister = FLASH_SIZE_F0, pageSizeBytes = 1024),
        Stm32FlashProfile(0x445u, "STM32F04x", Stm32Family.F0, flashSizeRegister = FLASH_SIZE_F0, pageSizeBytes = 1024),
        Stm32FlashProfile(0x440u, "STM32F05x/F030x8", Stm32Family.F0, flashSizeRegister = FLASH_SIZE_F0, pageSizeBytes = 1024),
        Stm32FlashProfile(0x448u, "STM32F07x", Stm32Family.F0, flashSizeRegister = FLASH_SIZE_F0, pageSizeBytes = 2048),
        Stm32FlashProfile(0x442u, "STM32F09x/F030xC", Stm32Family.F0, flashSizeRegister = FLASH_SIZE_F0, pageSizeBytes = 2048),

        // --- STM32F1 (Cortex-M3) ---
        Stm32FlashProfile(0x412u, "STM32F1 low-density", Stm32Family.F1, flashSizeRegister = FLASH_SIZE_F1, pageSizeBytes = 1024),
        Stm32FlashProfile(0x410u, "STM32F1 medium-density", Stm32Family.F1, flashSizeRegister = FLASH_SIZE_F1, pageSizeBytes = 1024),
        Stm32FlashProfile(0x414u, "STM32F1 high-density", Stm32Family.F1, flashSizeRegister = FLASH_SIZE_F1, pageSizeBytes = 2048),
        Stm32FlashProfile(0x418u, "STM32F1 connectivity", Stm32Family.F1, flashSizeRegister = FLASH_SIZE_F1, pageSizeBytes = 2048),
        Stm32FlashProfile(0x420u, "STM32F1 value medium", Stm32Family.F1, flashSizeRegister = FLASH_SIZE_F1, pageSizeBytes = 1024),
        Stm32FlashProfile(0x428u, "STM32F1 value high", Stm32Family.F1, flashSizeRegister = FLASH_SIZE_F1, pageSizeBytes = 2048),
        Stm32FlashProfile(0x430u, "STM32F1 XL-density", Stm32Family.F1, flashSizeRegister = FLASH_SIZE_F1, pageSizeBytes = 2048),

        // --- STM32F3 (Cortex-M4), 2 KB pages ---
        Stm32FlashProfile(0x422u, "STM32F303xB/C", Stm32Family.F3, flashSizeRegister = FLASH_SIZE_F3, pageSizeBytes = 2048),
        Stm32FlashProfile(0x432u, "STM32F37x", Stm32Family.F3, flashSizeRegister = FLASH_SIZE_F3, pageSizeBytes = 2048),
        Stm32FlashProfile(0x438u, "STM32F303x6/8/F3x8", Stm32Family.F3, flashSizeRegister = FLASH_SIZE_F3, pageSizeBytes = 2048),
        Stm32FlashProfile(0x439u, "STM32F302x6/8", Stm32Family.F3, flashSizeRegister = FLASH_SIZE_F3, pageSizeBytes = 2048),
        Stm32FlashProfile(0x446u, "STM32F303xD/E", Stm32Family.F3, flashSizeRegister = FLASH_SIZE_F3, pageSizeBytes = 2048),

        // --- STM32F4 (Cortex-M4), sector-based ---
        Stm32FlashProfile(0x413u, "STM32F405/407/415/417", Stm32Family.F4, flashSizeRegister = FLASH_SIZE_F4, pageSizeBytes = null),
        Stm32FlashProfile(0x419u, "STM32F42x/43x", Stm32Family.F4, flashSizeRegister = FLASH_SIZE_F4, pageSizeBytes = null),
        Stm32FlashProfile(0x423u, "STM32F401xB/C", Stm32Family.F4, flashSizeRegister = FLASH_SIZE_F4, pageSizeBytes = null),
        Stm32FlashProfile(0x431u, "STM32F411", Stm32Family.F4, flashSizeRegister = FLASH_SIZE_F4, pageSizeBytes = null),
        Stm32FlashProfile(0x433u, "STM32F401xD/E", Stm32Family.F4, flashSizeRegister = FLASH_SIZE_F4, pageSizeBytes = null),
        Stm32FlashProfile(0x441u, "STM32F412", Stm32Family.F4, flashSizeRegister = FLASH_SIZE_F4, pageSizeBytes = null),
        Stm32FlashProfile(0x458u, "STM32F410", Stm32Family.F4, flashSizeRegister = FLASH_SIZE_F4, pageSizeBytes = null),
        Stm32FlashProfile(0x463u, "STM32F413/423", Stm32Family.F4, flashSizeRegister = FLASH_SIZE_F4, pageSizeBytes = null),

        // --- STM32F7 (Cortex-M7), sector-based ---
        Stm32FlashProfile(0x449u, "STM32F74x/75x", Stm32Family.F7, flashSizeRegister = FLASH_SIZE_F7, pageSizeBytes = null),
        Stm32FlashProfile(0x451u, "STM32F76x/77x", Stm32Family.F7, flashSizeRegister = FLASH_SIZE_F7, pageSizeBytes = null),
        Stm32FlashProfile(0x452u, "STM32F72x/73x", Stm32Family.F7, flashSizeRegister = FLASH_SIZE_F7, pageSizeBytes = null),

        // --- STM32L0 (Cortex-M0+), 128 B pages ---
        Stm32FlashProfile(0x457u, "STM32L01x/02x", Stm32Family.L0, flashSizeRegister = FLASH_SIZE_L0, pageSizeBytes = 128),
        Stm32FlashProfile(0x425u, "STM32L031/041", Stm32Family.L0, flashSizeRegister = FLASH_SIZE_L0, pageSizeBytes = 128),
        Stm32FlashProfile(0x417u, "STM32L05x/06x", Stm32Family.L0, flashSizeRegister = FLASH_SIZE_L0, pageSizeBytes = 128),
        Stm32FlashProfile(0x447u, "STM32L07x/08x", Stm32Family.L0, flashSizeRegister = FLASH_SIZE_L0, pageSizeBytes = 128),

        // --- STM32L1 (Cortex-M3), 256 B pages ---
        Stm32FlashProfile(0x416u, "STM32L1 medium-density", Stm32Family.L1, flashSizeRegister = FLASH_SIZE_L1, pageSizeBytes = 256),
        Stm32FlashProfile(0x429u, "STM32L1 medium-density+", Stm32Family.L1, flashSizeRegister = FLASH_SIZE_L1, pageSizeBytes = 256),
        Stm32FlashProfile(0x427u, "STM32L1 high-density", Stm32Family.L1, flashSizeRegister = FLASH_SIZE_L1, pageSizeBytes = 256),
        Stm32FlashProfile(0x436u, "STM32L1 high-density+", Stm32Family.L1, flashSizeRegister = FLASH_SIZE_L1, pageSizeBytes = 256),
        Stm32FlashProfile(0x437u, "STM32L1 XL-density", Stm32Family.L1, flashSizeRegister = FLASH_SIZE_L1, pageSizeBytes = 256),

        // --- STM32G0 (Cortex-M0+), 2 KB pages ---
        Stm32FlashProfile(0x466u, "STM32G03x/04x", Stm32Family.G0, flashSizeRegister = FLASH_SIZE_G0, pageSizeBytes = 2048),
        Stm32FlashProfile(0x460u, "STM32G07x/08x", Stm32Family.G0, flashSizeRegister = FLASH_SIZE_G0, pageSizeBytes = 2048),
        Stm32FlashProfile(0x456u, "STM32G0B1/0C1", Stm32Family.G0, flashSizeRegister = FLASH_SIZE_G0, pageSizeBytes = 2048),

        // --- STM32G4 (Cortex-M4), 2 KB pages ---
        Stm32FlashProfile(0x468u, "STM32G431/441", Stm32Family.G4, flashSizeRegister = FLASH_SIZE_G4, pageSizeBytes = 2048),
        Stm32FlashProfile(0x469u, "STM32G47x/48x", Stm32Family.G4, flashSizeRegister = FLASH_SIZE_G4, pageSizeBytes = 2048),
        Stm32FlashProfile(0x479u, "STM32G491/4A1", Stm32Family.G4, flashSizeRegister = FLASH_SIZE_G4, pageSizeBytes = 2048),
    ).associateBy { it.deviceId }

    /** Look up a flash profile by raw DBGMCU device ID, or null if unknown. */
    fun forDeviceId(deviceId: UInt): Stm32FlashProfile? = PROFILES[deviceId and 0x0FFFu]

    /** Convenience: resolve from a parsed DBGMCU IDCODE. */
    fun forDebugId(debugId: Stm32DebugId): Stm32FlashProfile? = forDeviceId(debugId.deviceId)
}
