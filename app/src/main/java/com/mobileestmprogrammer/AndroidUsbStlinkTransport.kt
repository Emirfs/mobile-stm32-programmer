package com.mobileestmprogrammer

import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbConstants
import com.mobileestmprogrammer.stlinkcore.ProbeDescriptor
import com.mobileestmprogrammer.stlinkcore.StlinkProtocolException
import com.mobileestmprogrammer.stlinkcore.StlinkTransport

class AndroidUsbStlinkTransport(
    override val descriptor: ProbeDescriptor,
    private val connection: UsbDeviceConnection,
    private val claimedInterface: UsbInterface,
    private val outEndpoint: UsbEndpoint,
    private val inEndpoint: UsbEndpoint,
) : StlinkTransport {
    override fun write(bytes: ByteArray, timeoutMillis: Int) {
        val written = connection.bulkTransfer(outEndpoint, bytes, bytes.size, timeoutMillis)
        if (written != bytes.size) {
            throw StlinkProtocolException("USB write failed on endpoint ${outEndpoint.endpointNumber}: wrote $written of ${bytes.size} bytes")
        }
    }

    override fun read(maxLength: Int, timeoutMillis: Int): ByteArray {
        val buffer = ByteArray(maxLength)
        val read = connection.bulkTransfer(inEndpoint, buffer, buffer.size, timeoutMillis)
        if (read < 0) {
            throw StlinkProtocolException("USB read failed on endpoint ${inEndpoint.endpointNumber}: bulkTransfer returned $read")
        }
        return buffer.copyOf(read)
    }

    override fun close() {
        runCatching { connection.releaseInterface(claimedInterface) }
        connection.close()
    }

    companion object {
        fun findBulkEndpoints(endpoints: List<UsbEndpoint>): Pair<UsbEndpoint, UsbEndpoint> {
            val out = endpoints.firstOrNull {
                it.type == UsbConstants.USB_ENDPOINT_XFER_BULK && it.direction == UsbConstants.USB_DIR_OUT
            } ?: throw StlinkProtocolException("No bulk OUT endpoint found")

            val input = endpoints.firstOrNull {
                it.type == UsbConstants.USB_ENDPOINT_XFER_BULK && it.direction == UsbConstants.USB_DIR_IN
            } ?: throw StlinkProtocolException("No bulk IN endpoint found")

            return out to input
        }
    }
}
