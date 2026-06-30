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
import com.mobileestmprogrammer.stlinkcore.StlinkVersion
import com.mobileestmprogrammer.stlinkcore.Stm32DebugId
import com.mobileestmprogrammer.stlinkcore.Stm32FlashProfiles
import com.mobileestmprogrammer.stlinkcore.TargetFlashInfo
import com.mobileestmprogrammer.stlinkcore.toHex

class MainActivity : Activity() {
    private lateinit var discovery: StlinkUsbDiscovery
    private lateinit var logView: TextView
    private lateinit var statusView: TextView
    private val actionButtons = mutableListOf<Button>()
    private var lastCandidate: UsbProbeCandidate? = null
    private var transport: AndroidUsbStlinkTransport? = null

    @Volatile private var busy: Boolean = false
    private var connectedClient: StlinkProbeClient? = null
    private var connectedVersion: StlinkVersion? = null
    private var connectedDebugId: Stm32DebugId? = null
    private var targetFlashInfo: TargetFlashInfo? = null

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

        statusView = TextView(this).apply {
            textSize = 14f
            setPadding(0, 8, 0, 16)
            setTextIsSelectable(true)
        }
        root.addView(statusView)

        // Connection controls.
        root.addView(buttonRow(
            simpleButton("Scan") { scanProbes() },
            simpleButton("Connect") { requestOrOpenFirstProbe() },
            simpleButton("Clear Log") { logView.text = "" },
        ))

        // Target action controls (enabled once a target is identified).
        root.addView(buttonRow(
            actionButton("Read Flash Info") { readFlashInfoAction() },
            actionButton("Dump 256B @ flash base") { dumpFlashStartAction() },
        ))

        logView = TextView(this).apply {
            textSize = 13f
            typeface = android.graphics.Typeface.MONOSPACE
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

        setActionsEnabled(false)
        setStatus(connected = false)
        return root
    }

    private fun buttonRow(vararg buttons: Button): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            buttons.forEach { button ->
                button.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                addView(button)
            }
        }

    private fun simpleButton(label: String, onClick: () -> Unit): Button =
        Button(this).apply {
            text = label
            setOnClickListener { onClick() }
        }

    private fun actionButton(label: String, onClick: () -> Unit): Button =
        simpleButton(label, onClick).also { actionButtons.add(it) }

    private fun setActionsEnabled(enabled: Boolean) {
        runOnUiThread { actionButtons.forEach { it.isEnabled = enabled } }
    }

    private fun setStatus(connected: Boolean) {
        runOnUiThread {
            val flash = targetFlashInfo
            statusView.text = when {
                !connected -> "Status: disconnected — connect ST-LINK and tap Connect"
                flash != null -> "Connected: ${flash.profile.name} | ${flash.flashSizeKb}KB flash"
                connectedDebugId != null -> "Connected: deviceId=0x${connectedDebugId!!.deviceId.toString(16).uppercase().padStart(3, '0')} (no flash profile)"
                else -> "Connected: probe ready, target not identified"
            }
        }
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
        connectedClient = null
        connectedVersion = null
        connectedDebugId = null
        targetFlashInfo = null
        setActionsEnabled(false)
        setStatus(connected = false)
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
            val bestDebugId = runCatching { client.readStm32DebugIds() }
                .map { debugIds ->
                    debugIds.forEach { debugId -> appendLogOnUi("STM32_DBGMCU_IDCODE candidate OK: $debugId") }
                    val best = debugIds.firstOrNull { it.rawIdCode != 0u } ?: debugIds.first()
                    appendLogOnUi("STM32_DBGMCU_IDCODE selected: $best")
                    best
                }
                .getOrElse { error ->
                    appendLogOnUi("STM32_DBGMCU_IDCODE candidates failed: ${error.message}")
                    null
                }

            runCatching { client.readCpuid() }
                .onSuccess { cpuid -> appendLogOnUi("SCB_CPUID OK: $cpuid") }
                .onFailure { error -> appendLogOnUi("SCB_CPUID failed: ${error.message}") }

            if (bestDebugId != null) {
                val flashInfo = runCatching { client.readTargetFlashInfo(bestDebugId) }.getOrNull()
                if (flashInfo != null) {
                    appendLogOnUi("STM32_FLASH_PROFILE matched: ${flashInfo.profile}")
                    appendLogOnUi("STM32_FLASH_INFO: $flashInfo")
                    targetFlashInfo = flashInfo
                } else {
                    appendLogOnUi(
                        "STM32_FLASH_PROFILE unknown for deviceId=0x" +
                            bestDebugId.deviceId.toString(16).uppercase().padStart(3, '0') +
                            " — add it to Stm32FlashProfiles",
                    )
                }
            }

            connectedClient = client
            connectedVersion = version
            connectedDebugId = bestDebugId
            setActionsEnabled(true)
            setStatus(connected = true)
            appendLogOnUi("Target identified. Use action buttons to read flash info or dump memory.")
        }.start()
    }

    private fun readFlashInfoAction() = runTargetAction("READ_FLASH_INFO") { client ->
        val debugId = connectedDebugId
            ?: run { appendLogOnUi("No target device ID. Reconnect first."); return@runTargetAction }
        val info = client.readTargetFlashInfo(debugId)
        if (info != null) {
            targetFlashInfo = info
            appendLogOnUi("STM32_FLASH_INFO: $info")
            setStatus(connected = true)
        } else {
            appendLogOnUi("No flash profile for deviceId=0x${debugId.deviceId.toString(16).uppercase().padStart(3, '0')}")
        }
    }

    private fun dumpFlashStartAction() = runTargetAction("DUMP_FLASH") { client ->
        val base = targetFlashInfo?.profile?.flashBaseAddress ?: 0x08000000u
        val bytes = client.readMemory32(base, 256)
        appendLogOnUi("MEMORY DUMP 0x${base.toString(16).uppercase()} (${bytes.size} bytes):")
        bytes.toList().chunked(16).forEachIndexed { row, line ->
            val rowAddr = base + (row * 16).toUInt()
            appendLogOnUi("  0x${rowAddr.toString(16).uppercase()}: ${line.toByteArray().toHex()}")
        }
    }

    /** Run [block] on a worker thread, serialized via [busy], with a connected client guard. */
    private fun runTargetAction(name: String, block: (StlinkProbeClient) -> Unit) {
        val client = connectedClient
        if (client == null) {
            appendLog("$name: not connected")
            return
        }
        if (busy) {
            appendLog("$name: busy, wait for current operation")
            return
        }
        busy = true
        setActionsEnabled(false)
        Thread {
            runCatching { block(client) }
                .onFailure { error -> appendLogOnUi("$name failed: ${error.message}") }
            busy = false
            setActionsEnabled(true)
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
