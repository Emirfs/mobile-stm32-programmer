package com.mobileestmprogrammer

import android.app.Activity
import android.app.AlertDialog
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.content.IntentFilter
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.provider.OpenableColumns
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.CRC32
import com.mobileestmprogrammer.stlinkcore.FOptionBytes
import com.mobileestmprogrammer.stlinkcore.FirmwareImage
import com.mobileestmprogrammer.stlinkcore.ProbeDescriptor
import com.mobileestmprogrammer.stlinkcore.ReadProtectionLevel
import com.mobileestmprogrammer.stlinkcore.StlinkProbeClient
import com.mobileestmprogrammer.stlinkcore.StlinkVersion
import com.mobileestmprogrammer.stlinkcore.Stm32FlashController
import com.mobileestmprogrammer.stlinkcore.Stm32DebugId
import com.mobileestmprogrammer.stlinkcore.Stm32FlashProfiles
import com.mobileestmprogrammer.stlinkcore.Stm32FlashProfile
import com.mobileestmprogrammer.stlinkcore.TargetFlashInfo
import com.mobileestmprogrammer.stlinkcore.toHex

class MainActivity : Activity() {
    private lateinit var discovery: StlinkUsbDiscovery
    private lateinit var logView: TextView
    private lateinit var logScrollView: ScrollView
    private lateinit var statusView: TextView
    private val actionButtons = mutableListOf<Button>()
    private var lastCandidate: UsbProbeCandidate? = null
    private var transport: AndroidUsbStlinkTransport? = null

    @Volatile private var busy: Boolean = false
    private var connectedClient: StlinkProbeClient? = null
    private var connectedVersion: StlinkVersion? = null
    private var connectedDebugId: Stm32DebugId? = null
    private var connectedProfile: Stm32FlashProfile? = null
    private var targetFlashInfo: TargetFlashInfo? = null
    private var selectedFirmware: FirmwareImage? = null
    private var selectedFirmwareName: String? = null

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

    @Deprecated("Uses platform file picker result for minSdk 26 compatibility.")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_FIRMWARE_PICK && resultCode == RESULT_OK) {
            val uri = data?.data
            if (uri == null) {
                appendLog("Firmware picker returned no URI")
                return
            }
            loadFirmware(uri)
        }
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

        root.addView(sectionTitle("Connection"))
        root.addView(buttonRow(
            simpleButton("Scan") { scanProbes() },
            simpleButton("Connect") { requestOrOpenFirstProbe() },
            simpleButton("Clear Log") { logView.text = "" },
        ))

        root.addView(sectionTitle("Target"))
        root.addView(buttonRow(
            actionButton("Info") { readFlashInfoAction() },
            actionButton("Dump 256B") { dumpFlashStartAction() },
            actionButton("Read 4KB") { readFlashWindowAction() },
        ))
        root.addView(buttonRow(
            actionButton("Options") { readOptionsAction() },
            actionButton("FLASH Regs") { readFlashRegsAction() },
            actionButton("RDP Recover") { rdpRecoverAction() },
        ))
        root.addView(buttonRow(
            actionButton("Reset") { resetTargetAction() },
            actionButton("Halt") { haltCoreAction() },
            actionButton("Run") { runCoreAction() },
        ))

        root.addView(sectionTitle("Firmware"))
        root.addView(buttonRow(
            simpleButton("Load .hex/.bin") { openFirmwarePicker() },
            actionButton("Program + Verify") { programFirmwareAction() },
        ))

        root.addView(sectionTitle("Danger zone"))
        root.addView(buttonRow(
            actionButton("Erase Page 0") { erasePage0Action() },
            actionButton("Mass Erase / RDP Recover") { massEraseAction() },
        ))
        root.addView(buttonRow(
            actionButton("Set RDP L0") { confirmSetRdp(ReadProtectionLevel.LEVEL0) },
            actionButton("Set RDP L1") { confirmSetRdp(ReadProtectionLevel.LEVEL1) },
            actionButton("Set OB Hex") { showOptionBytesDialog() },
        ))

        root.addView(sectionTitle("Event log"))

        logView = TextView(this).apply {
            textSize = 12f
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
        }
        logScrollView = ScrollView(this).apply {
            addView(logView)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f,
            )
        }
        root.addView(logScrollView)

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

    private fun sectionTitle(label: String): TextView =
        TextView(this).apply {
            text = label
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(40, 40, 40))
            setPadding(0, 14, 0, 4)
        }

    private fun simpleButton(label: String, onClick: () -> Unit): Button =
        Button(this).apply {
            text = label
            setOnClickListener { onClick() }
        }

    private fun actionButton(label: String, onClick: () -> Unit): Button =
        simpleButton(label, onClick).also { actionButtons.add(it) }

    private fun openFirmwarePicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/octet-stream", "text/*"))
        }
        startActivityForResult(intent, REQUEST_FIRMWARE_PICK)
    }

    private fun loadFirmware(uri: Uri) {
        runCatching {
            val name = displayName(uri) ?: uri.lastPathSegment ?: "firmware"
            val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: error("Could not open firmware stream")
            val image = when {
                name.endsWith(".hex", ignoreCase = true) ->
                    FirmwareImage.fromIntelHex(bytes.toString(Charsets.US_ASCII))
                name.endsWith(".bin", ignoreCase = true) ->
                    FirmwareImage.fromBinary(targetFlashInfo?.profile?.flashBaseAddress ?: 0x08000000u, bytes)
                else -> error("Unsupported firmware extension for $name; use .hex or .bin")
            }
            selectedFirmware = image
            selectedFirmwareName = name
            appendLog(
                "Firmware loaded: $name ${image.byteCount}B " +
                    "0x${image.startAddress.toString(16).uppercase()}..0x${image.endAddress.toString(16).uppercase()} " +
                    "ranges=${image.ranges.size}",
            )
        }.onFailure { error ->
            appendLog("Firmware load failed: ${error.message}")
        }
    }

    private fun displayName(uri: Uri): String? =
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }


    private fun confirmSetRdp(level: ReadProtectionLevel) {
        val destructive = if (level == ReadProtectionLevel.LEVEL0) {
            "Lowering RDP to Level 0 can trigger target mass erase. Reconnect after option-byte reload."
        } else {
            "RDP Level 1 locks external flash reads. Clearing it later requires destructive recovery/mass erase."
        }
        AlertDialog.Builder(this)
            .setTitle("Set $level?")
            .setMessage("$destructive\n\nContinue?")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Set") { _, _ -> setReadProtectionAction(level) }
            .show()
    }

    private fun showOptionBytesDialog() {
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
            setSingleLine(false)
            minLines = 2
            setText(FOptionBytes.defaultLevel0().toHex())
        }
        AlertDialog.Builder(this)
            .setTitle("Set raw F option bytes")
            .setMessage(
                "Enter exactly 16 bytes as hex. Applies to F0/F1/F3 option bytes at 0x1FFFF800. " +
                    "RDP Level 2 (0xCC) is blocked. Wrong bytes can lock/debug-protect target.",
            )
            .setView(input)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Program") { _, _ -> programOptionBytesAction(input.text.toString()) }
            .show()
    }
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
        connectedProfile = null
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

            val enteredSwd = enterSwdWithRecovery(client, version)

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
                connectedProfile = Stm32FlashProfiles.forDebugId(bestDebugId)
                connectedProfile
                    ?.let { profile -> appendLogOnUi("STM32_FLASH_PROFILE matched: $profile") }
                    ?: appendLogOnUi(
                        "STM32_FLASH_PROFILE unknown for deviceId=0x" +
                            bestDebugId.deviceId.toString(16).uppercase().padStart(3, '0') +
                            " — add it to Stm32FlashProfiles",
                    )

                runCatching { client.enableDebugInLowPower(bestDebugId) }
                    .onSuccess { appendLogOnUi("DBGMCU low-power debug bits enabled") }
                    .onFailure { error -> appendLogOnUi("DBGMCU low-power debug enable skipped: ${error.message}") }

                val flashInfo = runCatching { client.readTargetFlashInfo(bestDebugId) }
                    .onFailure { error -> appendLogOnUi("STM32_FLASH_INFO read failed: ${error.message}") }
                    .getOrNull()
                if (flashInfo != null) {
                    appendLogOnUi("STM32_FLASH_INFO: $flashInfo")
                    targetFlashInfo = flashInfo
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

    private fun enterSwdWithRecovery(client: StlinkProbeClient, version: StlinkVersion): Boolean {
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
                .onFailure { error -> appendLogOnUi("DRIVE_NRST_LOW failed, trying normal SWD attach: ${error.message}") }
                .isSuccess
            if (resetHeld) {
                Thread.sleep(100)
            }

            val enterResult = runCatching { client.enterSwd(version) }
            if (enterResult.isSuccess) {
                runCatching {
                    client.enableResetVectorCatch()
                    client.forceDebugHalt()
                }
                    .onSuccess { appendLogOnUi("Core halt prepared before reset release") }
                    .onFailure { error -> appendLogOnUi("Core halt before reset release failed: ${error.message}") }
            }

            if (resetHeld) {
                runCatching { client.driveNrstHigh() }
                    .onSuccess { appendLogOnUi("DRIVE_NRST_HIGH OK") }
                    .onFailure { error -> appendLogOnUi("DRIVE_NRST_HIGH failed: ${error.message}") }
                Thread.sleep(100)
            }

            enterResult
                .onSuccess {
                    runCatching { client.forceDebugHalt() }
                        .onSuccess { appendLogOnUi("FORCE_DEBUG_HALT OK") }
                        .onFailure { error -> appendLogOnUi("FORCE_DEBUG_HALT failed: ${error.message}") }
                    appendLogOnUi("ENTER_SWD OK at ${frequencyKhz}kHz (under-reset halt path)")
                    return true
                }
                .onFailure { error ->
                    appendLogOnUi("ENTER_SWD under reset failed at ${frequencyKhz}kHz: ${error.message}")
                }

            val normalEnter = runCatching { client.enterSwd(version) }
            normalEnter
                .onSuccess {
                    appendLogOnUi("ENTER_SWD OK at ${frequencyKhz}kHz (normal path)")
                    return true
                }
                .onFailure { error ->
                    appendLogOnUi("ENTER_SWD normal failed at ${frequencyKhz}kHz: ${error.message}")
                }
        }
        return false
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
        val base = targetFlashInfo?.profile?.flashBaseAddress ?: connectedProfile?.flashBaseAddress ?: 0x08000000u
        val bytes = client.readMemory32(base, 256)
        appendLogOnUi("MEMORY DUMP 0x${base.toString(16).uppercase()} (${bytes.size} bytes):")
        bytes.toList().chunked(16).forEachIndexed { row, line ->
            val rowAddr = base + (row * 16).toUInt()
            appendLogOnUi("  0x${rowAddr.toString(16).uppercase()}: ${line.toByteArray().toHex()}")
        }
    }

    private fun readFlashWindowAction() = runTargetAction("READ_FLASH_4KB") { client ->
        val flash = flashController(client) ?: return@runTargetAction
        val base = targetFlashInfo?.profile?.flashBaseAddress ?: connectedProfile?.flashBaseAddress ?: 0x08000000u
        val limit = targetFlashInfo?.flashSizeBytes?.coerceAtMost(4096)?.toInt() ?: 4096
        val bytes = flash.readFlash(base, limit)
        val crc = crc32(bytes)
        appendLogOnUi("FLASH READ 0x${base.toString(16).uppercase()} ${bytes.size}B crc32=0x${crc.toString(16).uppercase().padStart(8, '0')}")
        bytes.copyOf(minOf(256, bytes.size)).toList().chunked(16).forEachIndexed { row, line ->
            val rowAddr = base + (row * 16).toUInt()
            appendLogOnUi("  0x${rowAddr.toString(16).uppercase()}: ${line.toByteArray().toHex()}")
        }
    }


    private fun resetTargetAction() = runTargetAction("RESET_TARGET") { client ->
        val version = connectedVersion
            ?: run { appendLogOnUi("No ST-LINK version. Reconnect first."); return@runTargetAction }
        client.resetSystem(version)
        appendLogOnUi("RESETSYS OK")
    }

    private fun haltCoreAction() = runTargetAction("HALT_CORE") { client ->
        client.forceDebugHalt()
        appendLogOnUi("FORCE_DEBUG_HALT OK")
    }

    private fun runCoreAction() = runTargetAction("RUN_CORE") { client ->
        runCatching { client.disableResetVectorCatch() }
        client.runCore()
        appendLogOnUi("RUN_CORE OK")
    }

    private fun flashController(client: StlinkProbeClient): Stm32FlashController? {
        val profile = targetFlashInfo?.profile ?: connectedProfile
        val family = profile?.family
        if (profile == null || !Stm32FlashController.isSupported(profile.family)) {
            appendLogOnUi("FLASH ops unsupported for family=$family (supported: F0/F1/F3/F4/F7/G0/G4/L0/L1)")
            return null
        }
        return Stm32FlashController(
            client = client,
            profile = profile,
            flashSizeBytes = targetFlashInfo?.flashSizeBytes,
        )
    }

    private fun readOptionsAction() = runTargetAction("READ_OPTIONS") { client ->
        val flash = flashController(client) ?: return@runTargetAction
        appendLogOnUi("FLASH_OPTIONS ${flash.readOptions()} locked=${flash.isLocked()}")
    }

    private fun rdpRecoverAction() = runTargetAction("RDP_RECOVER") { client ->
        val flash = flashController(client) ?: return@runTargetAction
        val options = flash.readOptions()
        appendLogOnUi("RDP before recover: $options")
        if (!options.readProtected) {
            appendLogOnUi("RDP already Level 0; no recovery needed")
            return@runTargetAction
        }
        flash.recoverReadProtectionLevel1()
        appendLogOnUi("RDP Level 0 option-byte reload requested. Reconnect target, then run Options.")
    }

    private fun setReadProtectionAction(level: ReadProtectionLevel) = runTargetAction("SET_RDP_$level") { client ->
        val flash = flashController(client) ?: return@runTargetAction
        appendLogOnUi("Setting RDP to $level via option bytes ...")
        flash.setReadProtectionLevel(level)
        appendLogOnUi("RDP $level option-byte reload requested. Reconnect target, then run Options.")
    }

    private fun programOptionBytesAction(hexText: String) = runTargetAction("PROGRAM_OPTION_BYTES") { client ->
        val flash = flashController(client) ?: return@runTargetAction
        val payload = FOptionBytes.parseHexBytes(hexText)
        appendLogOnUi("Programming raw option bytes: ${payload.toHex()}")
        flash.programOptionBytes(payload)
        appendLogOnUi("Option-byte reload requested. Reconnect target, then run Options.")
    }

    private fun programFirmwareAction() = runTargetAction("PROGRAM_FIRMWARE") { client ->
        val image = selectedFirmware
            ?: run { appendLogOnUi("No firmware loaded. Tap Load .hex/.bin first."); return@runTargetAction }
        val name = selectedFirmwareName ?: "firmware"
        val flash = flashController(client) ?: return@runTargetAction
        appendLogOnUi(
            "Programming $name ${image.byteCount}B ranges=${image.ranges.size} " +
                "0x${image.startAddress.toString(16).uppercase()}..0x${image.endAddress.toString(16).uppercase()}",
        )
        val result = flash.program(image, eraseTouchedPages = true, verify = true)
        flash.lock()
        appendLogOnUi("PROGRAM OK: bytes=${result.bytesWritten} verified=${result.verified}")
        connectedVersion?.let {
            runCatching { client.resetSystem(it) }
                .onSuccess { appendLogOnUi("Target reset after program") }
                .onFailure { error -> appendLogOnUi("Post-program reset failed: ${error.message}") }
        }
    }

    private fun readFlashRegsAction() = runTargetAction("READ_FLASH_REGS") { client ->
        val flash = flashController(client) ?: return@runTargetAction
        val sr = flash.readStatusRegister()
        val cr = flash.readControlRegister()
        val options = flash.readOptions()
        appendLogOnUi("FLASH_SR=0x${sr.toString(16).uppercase()} CR/PECR=0x${cr.toString(16).uppercase()} OPTIONS=$options locked=${flash.isLocked()}")
    }

    private fun erasePage0Action() = runTargetAction("ERASE_PAGE0") { client ->
        val flash = flashController(client) ?: return@runTargetAction
        val base = targetFlashInfo?.profile?.flashBaseAddress ?: 0x08000000u
        appendLogOnUi("Erasing page at 0x${base.toString(16).uppercase()} ...")
        flash.erasePage(base)
        flash.lock()
        verifyErased(client, base, 64)
    }

    private fun massEraseAction() = runTargetAction("MASS_ERASE_RDP_RECOVER") { client ->
        val flash = flashController(client) ?: return@runTargetAction
        val base = targetFlashInfo?.profile?.flashBaseAddress ?: connectedProfile?.flashBaseAddress ?: 0x08000000u
        appendLogOnUi("Mass erasing entire flash / RDP Level-1 recovery ...")
        flash.massErase()
        flash.lock()
        val optionsAfterErase = flash.readOptions()
        appendLogOnUi("FLASH after erase: SR=0x${flash.readStatusRegister().toString(16).uppercase()} CR/PECR=0x${flash.readControlRegister().toString(16).uppercase()} OPTIONS=$optionsAfterErase locked=${flash.isLocked()}")
        if (optionsAfterErase.readProtected) {
            appendLogOnUi("RDP still active after MER. Programming RDP Level 0 option bytes; target will reload option bytes/reset. Reconnect after this step.")
            flash.recoverReadProtectionLevel1()
            appendLogOnUi("RDP Level 0 option-byte reload requested. Reconnect target, then run Options.")
            return@runTargetAction
        }
        runCatching { connectedVersion?.let { client.resetSystem(it) } }
            .onSuccess { appendLogOnUi("Target reset after mass erase"); Thread.sleep(250) }
            .onFailure { error -> appendLogOnUi("Post-erase reset failed: ${error.message}") }
        verifyErased(client, base, 64)
    }

    private fun verifyErased(client: StlinkProbeClient, address: UInt, byteCount: Int) {
        val data = client.readMemory32(address, byteCount)
        val allErased = data.all { it.toInt() and 0xFF == 0xFF }
        appendLogOnUi("Verify 0x${address.toString(16).uppercase()} (${data.size}B): ${if (allErased) "ERASED (all 0xFF)" else "NOT erased: ${data.toHex()}"}")
    }

    private fun crc32(bytes: ByteArray): Long {
        val crc = CRC32()
        crc.update(bytes)
        return crc.value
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
            val level = logLevel(message)
            val timestamp = LOG_TIME_FORMAT.format(Date())
            val line = "$timestamp  ${level.label.padEnd(4)}  $message\n"
            val span = SpannableString(line)
            span.setSpan(ForegroundColorSpan(level.color), 0, line.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            span.setSpan(StyleSpan(Typeface.BOLD), timestamp.length + 2, timestamp.length + 6, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            logView.append(span)
            if (::logScrollView.isInitialized) {
                logScrollView.post { logScrollView.fullScroll(View.FOCUS_DOWN) }
            }
        }
    }

    private fun logLevel(message: String): LogLevel = when {
        message.contains("failed", ignoreCase = true) ||
            message.contains("error", ignoreCase = true) ||
            message.contains("NOT erased", ignoreCase = true) -> LogLevel("ERR", Color.rgb(190, 30, 30))
        message.contains("RDP", ignoreCase = true) ||
            message.contains("erase", ignoreCase = true) ||
            message.contains("recover", ignoreCase = true) ||
            message.contains("warning", ignoreCase = true) -> LogLevel("WARN", Color.rgb(180, 105, 0))
        message.contains("OK") ||
            message.contains("ERASED", ignoreCase = true) ||
            message.contains("matched", ignoreCase = true) ||
            message.contains("identified", ignoreCase = true) -> LogLevel("OK", Color.rgb(20, 125, 55))
        else -> LogLevel("INFO", Color.rgb(50, 50, 50))
    }

    private fun appendLogOnUi(message: String) {
        runOnUiThread { appendLog(message) }
    }

    data class LogLevel(val label: String, val color: Int)

    companion object {
        private const val ACTION_USB_PERMISSION = "com.mobileestmprogrammer.USB_PERMISSION"
        private const val REQUEST_FIRMWARE_PICK = 20
        private val LOG_TIME_FORMAT = SimpleDateFormat("HH:mm:ss", Locale.US)
    }
}
