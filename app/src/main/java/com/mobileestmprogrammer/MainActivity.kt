package com.mobileestmprogrammer

import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Bundle
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.mobileestmprogrammer.stlinkcore.ProbeDescriptor
import com.mobileestmprogrammer.stlinkcore.StlinkProbeClient

class MainActivity : Activity() {
    private lateinit var discovery: StlinkUsbDiscovery
    private lateinit var logView: TextView
    private var lastCandidate: UsbProbeCandidate? = null
    private var transport: AndroidUsbStlinkTransport? = null

    private val usbPermissionReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != ACTION_USB_PERMISSION) return

            val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
            val device = intent.usbDeviceExtra()
            appendLog("USB permission result: granted=$granted device=${device?.deviceName}")

            if (granted && device != null) {
                openDevice(device)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        discovery = StlinkUsbDiscovery(this)
        registerUsbReceiver()
        setContentView(buildContent())
        appendLog("Mobile STM Programmer started")
        appendLog("Mode: Android USB Host -> ST-LINK -> SWD")
        scanProbes()
    }

    override fun onDestroy() {
        transport?.close()
        runCatching { unregisterReceiver(usbPermissionReceiver) }
        super.onDestroy()
    }

    private fun buildContent(): LinearLayout {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 32, 32, 32)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }

        val title = TextView(this).apply {
            text = "Mobile STM Programmer"
            textSize = 22f
        }
        root.addView(title)

        root.addView(Button(this).apply {
            text = "Scan ST-LINK"
            setOnClickListener { scanProbes() }
        })

        root.addView(Button(this).apply {
            text = "Request Permission / Open First Probe"
            setOnClickListener { requestOrOpenFirstProbe() }
        })

        logView = TextView(this).apply {
            textSize = 14f
            setTextIsSelectable(true)
        }
        root.addView(ScrollView(this).apply {
            addView(logView)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f,
            )
        })

        return root
    }

    private fun scanProbes() {
        val candidates = discovery.discover()
        lastCandidate = candidates.firstOrNull()
        appendLog("Scan: ${candidates.size} ST-LINK-like USB device(s)")
        candidates.forEachIndexed { index, candidate ->
            appendLog("[$index] ${candidate.descriptor.displayName} permission=${candidate.hasPermission}")
        }
        if (candidates.isEmpty()) {
            appendLog("No ST-LINK found. Connect ST-LINK through USB-C OTG and grant permission.")
        }
    }

    private fun requestOrOpenFirstProbe() {
        val candidate = discovery.discover().firstOrNull()
        if (candidate == null) {
            appendLog("No ST-LINK device to open")
            return
        }
        lastCandidate = candidate

        if (candidate.hasPermission) {
            openDevice(candidate.device)
            return
        }

        val permissionIntent = PendingIntent.getBroadcast(
            this,
            0,
            Intent(ACTION_USB_PERMISSION).setPackage(packageName),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
        )
        appendLog("Requesting USB permission for ${candidate.descriptor.displayName}")
        discovery.manager().requestPermission(candidate.device, permissionIntent)
    }

    private fun openDevice(device: UsbDevice) {
        transport?.close()
        transport = null
        val manager = discovery.manager()
        val connection = manager.openDevice(device)
        if (connection == null) {
            appendLog("Failed to open USB device ${device.deviceName}")
            return
        }

        val opened = runCatching {
            val probe = discovery.discover().firstOrNull { it.device.deviceName == device.deviceName }
            val descriptor = probe?.descriptor ?: ProbeDescriptor(
                deviceName = device.deviceName,
                vendorId = device.vendorId,
                productId = device.productId,
                manufacturerName = device.manufacturerName,
                productName = device.productName,
                serialNumber = runCatching { device.serialNumber }.getOrNull(),
            )
            createTransport(descriptor, device, connection)
        }

        opened.onSuccess { created ->
            transport = created
            appendLog("Opened ST-LINK USB transport: ${created.descriptor.displayName}")
            queryProbeVersion(created)
        }.onFailure { error ->
            connection.close()
            appendLog("Open failed: ${error.message}")
        }
    }

    private fun queryProbeVersion(created: AndroidUsbStlinkTransport) {
        Thread {
            val client = StlinkProbeClient(created)
            val version = runCatching { client.readVersion() }.getOrElse { error ->
                appendLogOnUi("GET_VERSION failed: ${error.message}")
                return@Thread
            }
            appendLogOnUi("GET_VERSION OK: $version")

            val initialMode = runCatching { client.readCurrentMode() }.getOrElse { error ->
                appendLogOnUi("GET_CURRENT_MODE failed: ${error.message}")
                return@Thread
            }
            appendLogOnUi("GET_CURRENT_MODE OK: $initialMode")

            if (initialMode.code == 0x00) {
                runCatching { client.exitDfuMode() }.getOrElse { error ->
                    appendLogOnUi("DFU_EXIT failed: ${error.message}")
                    return@Thread
                }
                appendLogOnUi("DFU_EXIT sent")
                Thread.sleep(250)

                runCatching { client.readCurrentMode() }
                    .onSuccess { mode -> appendLogOnUi("GET_CURRENT_MODE after DFU_EXIT OK: $mode") }
                    .onFailure { error -> appendLogOnUi("GET_CURRENT_MODE after DFU_EXIT failed: ${error.message}") }
            }

            val targetVoltage = runCatching { client.readTargetVoltage() }.getOrElse { error ->
                appendLogOnUi("GET_TARGET_VOLTAGE failed: ${error.message}")
                return@Thread
            }
            appendLogOnUi("GET_TARGET_VOLTAGE OK: $targetVoltage")
            if (targetVoltage.millivolts == 0) {
                appendLogOnUi("Target voltage is 0mV. Connect/power STM32 target and wire ST-LINK VREF to target 3V3 before ENTER_SWD.")
                return@Thread
            }

            var enteredSwd = false
            val swdFrequenciesKhz = listOf(100, 50, 25, 5)
            for (frequencyKhz in swdFrequenciesKhz) {
                val setFrequencyResult = runCatching { client.setSwdFrequencyKhz(frequencyKhz) }
                if (setFrequencyResult.isFailure) {
                    appendLogOnUi("SWD_SET_FREQ_${frequencyKhz}KHZ failed: ${setFrequencyResult.exceptionOrNull()?.message}")
                    continue
                }
                appendLogOnUi("SWD_SET_FREQ_${frequencyKhz}KHZ OK")

                val resetHeld = runCatching { client.driveNrstLow() }
                    .onSuccess { appendLogOnUi("DRIVE_NRST_LOW OK") }
                    .onFailure { error -> appendLogOnUi("DRIVE_NRST_LOW failed, continuing without reset hold: ${error.message}") }
                    .isSuccess
                if (resetHeld) {
                    Thread.sleep(100)
                }

                val enterResult = runCatching { client.enterSwd(version) }
                if (resetHeld) {
                    runCatching { client.driveNrstHigh() }
                        .onSuccess { appendLogOnUi("DRIVE_NRST_HIGH OK") }
                        .onFailure { error -> appendLogOnUi("DRIVE_NRST_HIGH failed: ${error.message}") }
                    Thread.sleep(100)
                }

                enterResult
                    .onSuccess {
                        appendLogOnUi("ENTER_SWD OK at ${frequencyKhz}kHz")
                        enteredSwd = true
                    }
                    .onFailure { error ->
                        appendLogOnUi("ENTER_SWD failed at ${frequencyKhz}kHz: ${error.message}")
                    }

                if (enteredSwd) {
                    break
                }
            }

            if (!enteredSwd) {
                appendLogOnUi("ENTER_SWD failed at all tested SWD speeds. Check SWDIO/SWCLK/GND/NRST wiring or target debug lock.")
                return@Thread
            }

            val coreId = runCatching { client.readCoreId(version) }.getOrElse { error ->
                appendLogOnUi("READ_CORE_ID failed: ${error.message}")
                return@Thread
            }
            appendLogOnUi("READ_CORE_ID OK: $coreId")
            runCatching { client.readStm32DebugIds() }
                .onSuccess { debugIds ->
                    debugIds.forEach { debugId -> appendLogOnUi("STM32_DBGMCU_IDCODE candidate OK: $debugId") }
                    val bestDebugId = debugIds.firstOrNull { it.rawIdCode != 0u } ?: debugIds.first()
                    appendLogOnUi("STM32_DBGMCU_IDCODE selected: $bestDebugId")
                }
                .onFailure { error -> appendLogOnUi("STM32_DBGMCU_IDCODE candidates failed: ${error.message}") }

            runCatching { client.readCpuid() }
                .onSuccess { cpuid -> appendLogOnUi("SCB_CPUID OK: $cpuid") }
                .onFailure { error -> appendLogOnUi("SCB_CPUID failed: ${error.message}") }

            appendLogOnUi("Next implementation step: load STM32 flash profile from DBGMCU device ID")
        }.start()
    }

    private fun createTransport(
        descriptor: ProbeDescriptor,
        device: UsbDevice,
        connection: UsbDeviceConnection,
    ): AndroidUsbStlinkTransport {
        val interfaces = (0 until device.interfaceCount).map { device.getInterface(it) }
        val interfaceWithEndpoints = interfaces.firstOrNull { iface ->
            runCatching { AndroidUsbStlinkTransport.findBulkEndpoints(iface.endpoints()) }.isSuccess
        } ?: error("No USB interface with bulk IN/OUT endpoints found")

        if (!connection.claimInterface(interfaceWithEndpoints, true)) {
            error("USB interface ${interfaceWithEndpoints.id} could not be claimed")
        }

        val (outEndpoint, inEndpoint) = AndroidUsbStlinkTransport.findBulkEndpoints(interfaceWithEndpoints.endpoints())
        appendInterfaceSummary(device, interfaceWithEndpoints, outEndpoint, inEndpoint)

        return AndroidUsbStlinkTransport(
            descriptor = descriptor,
            connection = connection,
            claimedInterface = interfaceWithEndpoints,
            outEndpoint = outEndpoint,
            inEndpoint = inEndpoint,
        )
    }

    private fun appendInterfaceSummary(
        device: UsbDevice,
        claimed: UsbInterface,
        outEndpoint: UsbEndpoint,
        inEndpoint: UsbEndpoint,
    ) {
        appendLog("USB interfaces=${device.interfaceCount}; claimed=${claimed.id}")
        appendLog("Bulk OUT endpoint=${outEndpoint.endpointNumber} maxPacket=${outEndpoint.maxPacketSize}")
        appendLog("Bulk IN endpoint=${inEndpoint.endpointNumber} maxPacket=${inEndpoint.maxPacketSize}")
    }

    private fun UsbInterface.endpoints(): List<UsbEndpoint> =
        (0 until endpointCount).map { getEndpoint(it) }

    private fun Intent.usbDeviceExtra(): UsbDevice? = if (Build.VERSION.SDK_INT >= 33) {
        getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
    } else {
        @Suppress("DEPRECATION")
        getParcelableExtra(UsbManager.EXTRA_DEVICE)
    }

    private fun registerUsbReceiver() {
        val filter = IntentFilter(ACTION_USB_PERMISSION)
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(usbPermissionReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(usbPermissionReceiver, filter)
        }
    }

    private fun appendLog(message: String) {
        if (::logView.isInitialized) {
            logView.append(message)
            logView.append("\n")
        }
    }

    private fun appendLogOnUi(message: String) {
        runOnUiThread { appendLog(message) }
    }

    companion object {
        private const val ACTION_USB_PERMISSION = "com.mobileestmprogrammer.USB_PERMISSION"
    }
}
