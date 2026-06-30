package com.mobileestmprogrammer

import android.content.Context
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import com.mobileestmprogrammer.stlinkcore.ProbeDescriptor
import com.mobileestmprogrammer.stlinkcore.StlinkUsbIds

class StlinkUsbDiscovery(context: Context) {
    private val usbManager = context.getSystemService(Context.USB_SERVICE) as UsbManager

    fun discover(): List<UsbProbeCandidate> = usbManager.deviceList.values
        .filter { StlinkUsbIds.isLikelyStlink(it.vendorId, it.productId) }
        .map { device ->
            UsbProbeCandidate(
                device = device,
                descriptor = ProbeDescriptor(
                    deviceName = device.deviceName,
                    vendorId = device.vendorId,
                    productId = device.productId,
                    manufacturerName = device.manufacturerName,
                    productName = device.productName,
                    serialNumber = runCatching { device.serialNumber }.getOrNull(),
                ),
                hasPermission = usbManager.hasPermission(device),
            )
        }

    fun manager(): UsbManager = usbManager
}

data class UsbProbeCandidate(
    val device: UsbDevice,
    val descriptor: ProbeDescriptor,
    val hasPermission: Boolean,
)
