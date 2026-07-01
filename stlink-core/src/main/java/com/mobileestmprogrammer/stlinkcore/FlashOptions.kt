package com.mobileestmprogrammer.stlinkcore

enum class ReadProtectionLevel {
    LEVEL0,
    LEVEL1,
    LEVEL2,
    UNKNOWN,
}

data class FlashOptionSummary(
    val rawRegister: UInt,
    val readProtectionLevel: ReadProtectionLevel,
    val readProtected: Boolean,
) {
    override fun toString(): String =
        "raw=0x${rawRegister.toString(16).uppercase()} rdp=$readProtectionLevel protected=$readProtected"
}
