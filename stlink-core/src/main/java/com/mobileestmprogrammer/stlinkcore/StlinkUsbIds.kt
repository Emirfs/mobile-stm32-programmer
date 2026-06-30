package com.mobileestmprogrammer.stlinkcore

object StlinkUsbIds {
    const val ST_MICROELECTRONICS_VENDOR_ID: Int = 0x0483

    val knownProductIds: Set<Int> = setOf(
        0x3744,
        0x3748,
        0x374B,
        0x374E,
        0x374F,
        0x3752,
        0x3753,
        0x3754
    )

    fun isStVendor(vendorId: Int): Boolean = vendorId == ST_MICROELECTRONICS_VENDOR_ID

    fun isLikelyStlink(vendorId: Int, productId: Int): Boolean =
        isStVendor(vendorId) && (productId in knownProductIds || productId in 0x3740..0x375F)
}
