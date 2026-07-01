package com.mobileestmprogrammer.stlinkcore

object FOptionBytes {
    const val SIZE_BYTES: Int = 16
    private const val DEFAULT_USER_LOW_BYTE: Int = 0xFF
    private const val DEFAULT_USER_HIGH_BYTE: Int = 0x00
    private const val DEFAULT_WRP_LOW_BYTE: Int = 0xFF
    private const val DEFAULT_WRP_HIGH_BYTE: Int = 0x00

    fun parseHexBytes(text: String): ByteArray {
        val compact = text
            .replace("0x", "", ignoreCase = true)
            .filter { it.isDigit() || it.lowercaseChar() in 'a'..'f' }
        require(compact.length == SIZE_BYTES * 2) {
            "Option byte payload must contain exactly $SIZE_BYTES bytes / ${SIZE_BYTES * 2} hex digits"
        }
        return ByteArray(SIZE_BYTES) { index ->
            compact.substring(index * 2, index * 2 + 2).toInt(16).toByte()
        }
    }

    fun defaultLevel0(): ByteArray = buildPayload(ReadProtectionLevel.LEVEL0, current = null)

    fun withReadProtection(current: ByteArray?, level: ReadProtectionLevel): ByteArray =
        buildPayload(level, current)

    private fun buildPayload(level: ReadProtectionLevel, current: ByteArray?): ByteArray {
        require(level == ReadProtectionLevel.LEVEL0 || level == ReadProtectionLevel.LEVEL1) {
            "Only RDP Level 0 and Level 1 are supported; Level 2 is intentionally not programmable"
        }
        val payload = normalizedCurrent(current)
        val rdp = when (level) {
            ReadProtectionLevel.LEVEL0 -> 0xAA
            ReadProtectionLevel.LEVEL1 -> 0xFF
            else -> error("unsupported RDP level: $level")
        }
        payload[0] = rdp.toByte()
        payload[1] = (rdp xor 0xFF).toByte()
        return payload
    }

    private fun normalizedCurrent(current: ByteArray?): ByteArray {
        val payload = ByteArray(SIZE_BYTES)
        payload[2] = DEFAULT_USER_LOW_BYTE.toByte()
        payload[3] = DEFAULT_USER_HIGH_BYTE.toByte()
        for (offset in 4 until SIZE_BYTES step 2) {
            payload[offset] = DEFAULT_WRP_LOW_BYTE.toByte()
            payload[offset + 1] = DEFAULT_WRP_HIGH_BYTE.toByte()
        }
        if (current != null) {
            require(current.size == SIZE_BYTES) { "Option byte payload must be exactly $SIZE_BYTES bytes" }
            current.copyInto(payload)
            for (offset in 2 until SIZE_BYTES step 2) {
                if ((payload[offset].toInt() and 0xFF) == 0xFF && (payload[offset + 1].toInt() and 0xFF) == 0xFF) {
                    payload[offset + 1] = 0x00
                }
            }
        }
        return payload
    }
}
