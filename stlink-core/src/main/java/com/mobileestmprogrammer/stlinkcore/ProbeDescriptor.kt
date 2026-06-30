package com.mobileestmprogrammer.stlinkcore

data class ProbeDescriptor(
    val deviceName: String,
    val vendorId: Int,
    val productId: Int,
    val manufacturerName: String?,
    val productName: String?,
    val serialNumber: String?,
) {
    val displayName: String
        get() = buildString {
            append(productName ?: "ST-LINK probe")
            append(" VID=0x")
            append(vendorId.toString(16).uppercase().padStart(4, '0'))
            append(" PID=0x")
            append(productId.toString(16).uppercase().padStart(4, '0'))
            serialNumber?.let { append(" SN=").append(it) }
        }
}

enum class ProbeOpenState {
    NotOpened,
    PermissionRequired,
    Opened,
    Failed,
}
