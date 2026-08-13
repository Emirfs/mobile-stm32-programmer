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
import android.graphics.drawable.GradientDrawable
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.provider.OpenableColumns
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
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
import com.mobileestmprogrammer.stlinkcore.FlashProgrammingPlan
import com.mobileestmprogrammer.stlinkcore.ProbeDescriptor
import com.mobileestmprogrammer.stlinkcore.ReadProtectionLevel
import com.mobileestmprogrammer.stlinkcore.StlinkProbeClient
import com.mobileestmprogrammer.stlinkcore.ProgramProgress
import com.mobileestmprogrammer.stlinkcore.ProgramProgressStep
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
    private lateinit var operationView: TextView
    private lateinit var firmwareStatusView: TextView
    private lateinit var binBaseAddressInput: EditText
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

    @Suppress("DEPRECATION")
    private fun buildContent(): LinearLayout {
        window.statusBarColor = COLOR_ST_BLUE
        window.navigationBarColor = COLOR_BACKGROUND

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(COLOR_BACKGROUND)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }
        applySystemBarPadding(root)

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            background = roundedBackground(COLOR_ST_BLUE, COLOR_ST_BLUE, radiusDp = 18)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(10) }
        }
        header.addView(TextView(this).apply {
            text = "STM32CubeProgrammer Mobile"
            textSize = 21f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
        })
        header.addView(TextView(this).apply {
            text = "Android USB Host  •  ST-LINK  •  SWD"
            textSize = 13f
            setTextColor(Color.rgb(220, 238, 255))
            setPadding(0, dp(2), 0, 0)
        })
        root.addView(header)

        val statusCard = card("Connection state", "Canlı durum: ST-LINK, hedef MCU, flash ve çalışan işlem burada görünür.")
        statusView = TextView(this).apply {
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(COLOR_TEXT)
            setTextIsSelectable(true)
        }
        operationView = TextView(this).apply {
            textSize = 13f
            setTextColor(COLOR_MUTED)
            setPadding(0, dp(6), 0, 0)
            setTextIsSelectable(true)
        }
        statusCard.addView(statusView)
        statusCard.addView(operationView)
        statusCard.addView(helpText("Akış: 1) Scan ST-LINK  2) Connect SWD  3) Load ELF/HEX/SREC/BIN  4) Program + Verify"))
        root.addView(statusCard)

        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        controls.addView(card(
            "Connection",
            "Scan USB'deki ST-LINK'i bulur. Connect USB izni alır, DFU'dan çıkar, VREF'i ölçer ve SWD'ye bağlanır.",
            buttonRow(
                simpleButton("Scan ST-LINK") { scanProbes() },
                primaryButton("Connect SWD") { requestOrOpenFirstProbe() },
                simpleButton("Clear Log") { logView.text = "" },
            ),
            helpText("Kablo kontrolü: VREF/3V3, GND, SWDIO, SWCLK; NRST önerilir."),
        ))

        controls.addView(card(
            "Target tools",
            "CubeProgrammer tarzı hedef işlemleri: kimlik oku, bellek penceresi oku, option byte/RDP durumunu denetle.",
            buttonRow(
                actionButton("Read Info") { readFlashInfoAction() },
                actionButton("Dump 256 B") { dumpFlashStartAction() },
                actionButton("Read 4 KB") { readFlashWindowAction() },
            ),
            buttonRow(
                actionButton("Option Bytes") { readOptionsAction() },
                actionButton("FLASH Regs") { readFlashRegsAction() },
                actionButton("RDP Recover") { rdpRecoverAction() },
            ),
            buttonRow(
                actionButton("Reset MCU") { resetTargetAction() },
                actionButton("Halt Core") { haltCoreAction() },
                actionButton("Run Core") { runCoreAction() },
            ),
        ))

        firmwareStatusView = TextView(this).apply {
            textSize = 13f
            setTextColor(COLOR_TEXT)
            setPadding(0, 0, 0, dp(6))
            setTextIsSelectable(true)
        }
        binBaseAddressInput = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
            setSingleLine(true)
            setText("0x08000000")
            setSelectAllOnFocus(true)
        }
        controls.addView(card(
            "Erasing & Programming",
            "ELF/HEX/SREC dosyaları adreslerini kendi taşır. BIN için başlangıç adresini seç, sonra silme planını onaylayıp verify yaptır.",
            firmwareStatusView,
            labeledInputRow("BIN base", binBaseAddressInput),
            buttonRow(
                simpleButton("Open ELF/HEX/SREC/BIN") { openFirmwarePicker() },
                primaryActionButton("Program + Verify") { confirmProgramFirmware() },
            ),
        ))

        controls.addView(card(
            "Danger zone",
            "Kalıcı/destructive işlemler. Mass erase ve RDP/OB değişiklikleri hedefi resetleyebilir veya erişimi değiştirebilir.",
            buttonRow(
                dangerActionButton("Erase First Page") { erasePage0Action() },
                dangerActionButton("Mass Erase / RDP Recover") { massEraseAction() },
            ),
            buttonRow(
                dangerActionButton("Set RDP L0") { confirmSetRdp(ReadProtectionLevel.LEVEL0) },
                dangerActionButton("Set RDP L1") { confirmSetRdp(ReadProtectionLevel.LEVEL1) },
                dangerActionButton("Set OB Hex") { showOptionBytesDialog() },
            ),
        ))

        val controlsScrollView = ScrollView(this).apply {
            isFillViewport = false
            addView(controls)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1.45f,
            ).apply { bottomMargin = dp(8) }
        }
        root.addView(controlsScrollView)

        val logHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(4))
        }
        logHeader.addView(TextView(this).apply {
            text = "Log Console"
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(COLOR_TEXT)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        logHeader.addView(TextView(this).apply {
            text = "auto-scroll"
            textSize = 12f
            gravity = Gravity.END
            setTextColor(COLOR_MUTED)
        })
        root.addView(logHeader)

        logView = TextView(this).apply {
            textSize = 12f
            typeface = Typeface.MONOSPACE
            setTextColor(Color.rgb(225, 232, 238))
            setTextIsSelectable(true)
            setLineSpacing(0f, 1.05f)
            setPadding(dp(12), dp(10), dp(12), dp(34))
        }
        logScrollView = ScrollView(this).apply {
            isFillViewport = true
            background = roundedBackground(Color.rgb(14, 19, 26), Color.rgb(48, 60, 74), radiusDp = 14)
            addView(logView)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1.2f,
            )
        }
        root.addView(logScrollView)

        setActionsEnabled(false)
        setStatus(connected = false)
        setOperation("Idle — ST-LINK bekleniyor", busyNow = false)
        updateFirmwareStatus()
        return root
    }
    private fun buttonRow(vararg buttons: Button): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            buttons.forEachIndexed { index, button ->
                button.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    topMargin = dp(5)
                    if (index > 0) leftMargin = dp(6)
                }
                addView(button)
            }
        }

    private fun labeledInputRow(label: String, input: EditText): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(2), 0, dp(2))
            val labelView = TextView(this@MainActivity).apply {
                text = label
                textSize = 13f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(COLOR_TEXT)
                setPadding(0, 0, dp(12), 0)
            }
            labelView.layoutParams = LinearLayout.LayoutParams(
                0,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                0.35f,
            )
            input.layoutParams = LinearLayout.LayoutParams(
                0,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                0.65f,
            )
            addView(labelView)
            addView(input)
        }

    private fun card(title: String, description: String, vararg children: View): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBackground(Color.WHITE, Color.rgb(214, 224, 234), radiusDp = 16)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(10) }
            addView(sectionTitle(title))
            addView(helpText(description))
            children.forEach { addView(it) }
        }

    private fun sectionTitle(label: String): TextView =
        TextView(this).apply {
            text = label
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(COLOR_ST_BLUE)
            setPadding(0, 0, 0, dp(3))
        }

    private fun helpText(textValue: String): TextView =
        TextView(this).apply {
            text = textValue
            textSize = 12f
            setTextColor(COLOR_MUTED)
            setPadding(0, 0, 0, dp(6))
        }

    private fun simpleButton(label: String, onClick: () -> Unit): Button =
        styledButton(label, COLOR_BUTTON, COLOR_ST_BLUE, COLOR_ST_BLUE, onClick)

    private fun primaryButton(label: String, onClick: () -> Unit): Button =
        styledButton(label, COLOR_ST_BLUE, Color.WHITE, COLOR_ST_BLUE, onClick)

    private fun actionButton(label: String, onClick: () -> Unit): Button =
        simpleButton(label, onClick).also { actionButtons.add(it) }

    private fun primaryActionButton(label: String, onClick: () -> Unit): Button =
        primaryButton(label, onClick).also { actionButtons.add(it) }

    private fun dangerActionButton(label: String, onClick: () -> Unit): Button =
        styledButton(label, Color.rgb(255, 242, 232), COLOR_DANGER, COLOR_DANGER, onClick).also { actionButtons.add(it) }

    private fun styledButton(
        label: String,
        backgroundColor: Int,
        textColor: Int,
        strokeColor: Int,
        onClick: () -> Unit,
    ): Button =
        Button(this).apply {
            text = label
            isAllCaps = false
            minHeight = dp(44)
            setPadding(dp(6), 0, dp(6), 0)
            setTextColor(textColor)
            background = roundedBackground(backgroundColor, strokeColor, strokeWidthDp = 1, radiusDp = 10)
            setOnClickListener { onClick() }
        }

    private fun roundedBackground(
        fillColor: Int,
        strokeColor: Int,
        strokeWidthDp: Int = 0,
        radiusDp: Int,
    ): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radiusDp).toFloat()
            setColor(fillColor)
            if (strokeWidthDp > 0) setStroke(dp(strokeWidthDp), strokeColor)
        }

    @Suppress("DEPRECATION")
    private fun applySystemBarPadding(view: View) {
        val horizontal = dp(16)
        val top = dp(12)
        val bottom = dp(14)
        view.setPadding(horizontal, top, horizontal, bottom)
        view.setOnApplyWindowInsetsListener { target, insets ->
            val bars = if (Build.VERSION.SDK_INT >= 30) {
                insets.getInsets(WindowInsets.Type.systemBars())
            } else {
                null
            }
            target.setPadding(
                horizontal,
                top + (bars?.top ?: insets.stableInsetTop),
                horizontal,
                bottom + (bars?.bottom ?: insets.stableInsetBottom),
            )
            insets
        }
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()


    private fun openFirmwarePicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/octet-stream", "application/x-elf", "text/*"))
        }
        startActivityForResult(intent, REQUEST_FIRMWARE_PICK)
    }

    private fun loadFirmware(uri: Uri) {
        runCatching {
            val name = displayName(uri) ?: uri.lastPathSegment ?: "firmware"
            val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: error("Could not open firmware stream")
            val image = when {
                name.endsWith(".elf", ignoreCase = true) ->
                    FirmwareImage.fromElf(bytes)
                name.endsWith(".srec", ignoreCase = true) ||
                    name.endsWith(".s19", ignoreCase = true) ||
                    name.endsWith(".s28", ignoreCase = true) ||
                    name.endsWith(".s37", ignoreCase = true) ||
                    name.endsWith(".mot", ignoreCase = true) ->
                    FirmwareImage.fromMotorolaSRecord(bytes.toString(Charsets.US_ASCII))
                name.endsWith(".hex", ignoreCase = true) ->
                    FirmwareImage.fromIntelHex(bytes.toString(Charsets.US_ASCII))
                name.endsWith(".bin", ignoreCase = true) ->
                    FirmwareImage.fromBinary(readBinBaseAddress(), bytes)
                else -> error("Unsupported firmware extension for $name; use .elf, .hex, .srec/.s19/.s28/.s37/.mot or .bin")
            }
            targetFlashInfo?.let { image.requireFitsInFlash(it.profile, it.flashSizeBytes) }
            selectedFirmware = image
            selectedFirmwareName = name
            updateFirmwareStatus()
            appendLog("Firmware loaded: ${firmwareDescription(name, image)}")
        }.onFailure { error ->
            appendLog("Firmware load failed: ${error.message}")
            updateFirmwareStatus()
        }
    }

    private fun readBinBaseAddress(): UInt =
        parseAddress(binBaseAddressInput.text?.toString().orEmpty())

    private fun parseAddress(text: String): UInt {
        val normalized = text.trim().removePrefix("0x").removePrefix("0X")
        require(normalized.isNotEmpty()) { "Address is empty" }
        require(normalized.length <= 8 && normalized.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) {
            "Address must be hex, example 0x08000000"
        }
        return normalized.toULong(16).toUInt()
    }

    private fun firmwareDescription(name: String, image: FirmwareImage): String {
        val crc = firmwareCrc32(image)
        val plan = targetFlashInfo
            ?.let { runCatching { FlashProgrammingPlan.forImage(image, it.profile, it.flashSizeBytes) }.getOrNull() }
        return buildString {
            append(name)
            append(" ")
            append(image.byteCount)
            append("B crc32=0x")
            append(crc.toString(16).uppercase().padStart(8, '0'))
            append(" 0x")
            append(image.startAddress.toString(16).uppercase())
            append("..0x")
            append(image.endAddress.toString(16).uppercase())
            append(" ranges=")
            append(image.ranges.size)
            if (plan != null) {
                append(" | ")
                append(plan.summary)
            }
        }
    }

    private fun updateFirmwareStatus() {
        if (!::firmwareStatusView.isInitialized) return
        runOnUiThread {
            val image = selectedFirmware
            val name = selectedFirmwareName
            firmwareStatusView.text = if (image != null && name != null) {
                "Firmware: ${firmwareDescription(name, image)}"
            } else {
                "Firmware: none loaded. .elf/.hex/.srec use file addresses; .bin uses BIN base."
            }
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
                !connected -> "Disconnected — ST-LINK bağla, Scan sonra Connect SWD"
                flash != null -> "Connected — ${flash.profile.name} | ${flash.flashSizeKb} KB flash"
                connectedDebugId != null -> "Connected — deviceId=0x${connectedDebugId!!.deviceId.toString(16).uppercase().padStart(3, '0')} (flash profile yok)"
                else -> "Connected — ST-LINK hazır, hedef kimliği bekleniyor"
            }
        }
    }

    private fun setOperation(message: String, busyNow: Boolean = busy) {
        if (!::operationView.isInitialized) return
        runOnUiThread {
            operationView.text = "Now: $message"
            operationView.setTextColor(if (busyNow) COLOR_ST_BLUE else COLOR_MUTED)
            operationView.typeface = if (busyNow) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }
    }

    private fun updateBinBaseDefault(baseAddress: UInt) {
        if (!::binBaseAddressInput.isInitialized) return
        val base = "0x${baseAddress.toString(16).uppercase().padStart(8, '0')}"
        runOnUiThread {
            val current = binBaseAddressInput.text?.toString()?.trim().orEmpty()
            if (current.isEmpty() || current.equals("0x08000000", ignoreCase = true)) {
                binBaseAddressInput.setText(base)
            }
        }
    }

    private fun scanProbes() {
        setOperation("USB taranıyor", busyNow = true)
        val candidates = discovery.discover()
        lastCandidate = candidates.firstOrNull()
        appendLog("Scan: ${candidates.size} ST-LINK-like USB device(s)")
        candidates.forEachIndexed { index, candidate ->
            appendLog("[$index] ${candidate.descriptor.displayName} permission=${candidate.hasPermission}")
        }
        if (candidates.isEmpty()) {
            appendLog("No ST-LINK found. Connect ST-LINK through USB-C OTG and grant permission.")
            setOperation("Idle — ST-LINK bulunamadı", busyNow = false)
        } else {
            setOperation("Idle — ${candidates.size} ST-LINK bulundu", busyNow = false)
        }
    }

    private fun requestOrOpenFirstProbe() {
        val candidate = discovery.discover().firstOrNull()
        if (candidate == null) {
            appendLog("No ST-LINK device to open")
            setOperation("Idle — önce ST-LINK bağla", busyNow = false)
            return
        }
        lastCandidate = candidate

        setOperation("ST-LINK USB açılıyor", busyNow = true)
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
        setOperation("Android USB izni bekleniyor", busyNow = true)
        discovery.manager().requestPermission(candidate.device, permissionIntent)
    }

    
    private fun openDevice(device: UsbDevice) {
        transport?.close()
        transport = null
        val manager = discovery.manager()
        val connection = manager.openDevice(device)
        if (connection == null) {
            appendLog("Failed to open USB device ${device.deviceName}")
            setOperation("Idle — USB cihaz açılamadı", busyNow = false)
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
            setOperation("Idle — ST-LINK açılamadı", busyNow = false)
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
        setOperation("ST-LINK firmware okunuyor", busyNow = true)
        Thread {
            val client = StlinkProbeClient(created)
            val result = runCatching {
                setOperation("GET_VERSION", busyNow = true)
                val version = client.readVersion()
                appendLogOnUi("GET_VERSION OK: $version")

                setOperation("ST-LINK mode okunuyor", busyNow = true)
                val initialMode = client.readCurrentMode()
                appendLogOnUi("GET_CURRENT_MODE OK: $initialMode")

                if (initialMode.code == 0x00) {
                    setOperation("DFU modundan çıkılıyor", busyNow = true)
                    client.exitDfuMode()
                    appendLogOnUi("DFU_EXIT sent")
                    Thread.sleep(250)

                    runCatching { client.readCurrentMode() }
                        .onSuccess { mode -> appendLogOnUi("GET_CURRENT_MODE after DFU_EXIT OK: $mode") }
                        .onFailure { error -> appendLogOnUi("GET_CURRENT_MODE after DFU_EXIT failed: ${error.message}") }
                }

                setOperation("Target VREF ölçülüyor", busyNow = true)
                val targetVoltage = client.readTargetVoltage()
                appendLogOnUi("GET_TARGET_VOLTAGE OK: $targetVoltage")
                if (targetVoltage.millivolts == 0) {
                    error("Target voltage is 0mV. Connect/power STM32 target and wire ST-LINK VREF to target 3V3 before ENTER_SWD.")
                }

                setOperation("SWD attach deneniyor", busyNow = true)
                val enteredSwd = enterSwdWithRecovery(client, version)
                if (!enteredSwd) {
                    error("ENTER_SWD failed at all tested SWD speeds. Check SWDIO/SWCLK/GND/NRST wiring or target debug lock.")
                }

                setOperation("Core ID okunuyor", busyNow = true)
                val coreId = client.readCoreId(version)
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
                    setOperation("STM32 flash profili eşleşiyor", busyNow = true)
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
                        updateBinBaseDefault(flashInfo.profile.flashBaseAddress)
                        updateFirmwareStatus()
                    }
                }

                connectedClient = client
                connectedVersion = version
                connectedDebugId = bestDebugId
                setActionsEnabled(true)
                setStatus(connected = true)
                appendLogOnUi("Target identified. Use Target tools or Erasing & Programming panel.")
            }
            result.onFailure { error ->
                setActionsEnabled(false)
                setStatus(connected = false)
                appendLogOnUi("Connect failed: ${error.message}")
            }
            setOperation(
                if (result.isSuccess) "Idle — target bağlı" else "Idle — connect failed",
                busyNow = false,
            )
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
            updateBinBaseDefault(info.profile.flashBaseAddress)
            updateFirmwareStatus()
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

    private fun confirmProgramFirmware() {
        val image = selectedFirmware
        val name = selectedFirmwareName ?: "firmware"
        if (image == null) {
            appendLog("No firmware loaded. Tap Open ELF/HEX/SREC/BIN first.")
            return
        }
        val profile = targetFlashInfo?.profile ?: connectedProfile
        if (profile == null) {
            appendLog("No target profile. Connect target before programming.")
            return
        }
        val plan = runCatching { FlashProgrammingPlan.forImage(image, profile, targetFlashInfo?.flashSizeBytes) }
            .getOrElse { error ->
                appendLog("Program preflight failed: ${error.message}")
                return
            }
        AlertDialog.Builder(this)
            .setTitle("Program and verify?")
            .setMessage(
                "Firmware: ${firmwareDescription(name, image)}\n\n" +
                    "Plan: ${plan.summary}\n\n" +
                    "This erases only touched flash pages/sectors, writes firmware, verifies read-back, then resets target.",
            )
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Program") { _, _ -> programFirmwareAction() }
            .show()
    }

    private fun programFirmwareAction() = runTargetAction("PROGRAM_FIRMWARE") { client ->
        val image = selectedFirmware
            ?: run { appendLogOnUi("No firmware loaded. Tap Open ELF/HEX/SREC/BIN first."); return@runTargetAction }
        val name = selectedFirmwareName ?: "firmware"
        val flash = flashController(client) ?: return@runTargetAction
        val plan = flash.planProgram(image)
        appendLogOnUi(
            "Programming $name: ${plan.summary} " +
                "0x${image.startAddress.toString(16).uppercase()}..0x${image.endAddress.toString(16).uppercase()}",
        )
        val result = try {
            flash.program(
                image = image,
                eraseTouchedPages = true,
                verify = true,
                progress = { progress -> appendProgramProgress(progress) },
            )
        } finally {
            runCatching { flash.lock() }
                .onFailure { error -> appendLogOnUi("FLASH lock after program failed: ${error.message}") }
        }
        appendLogOnUi("PROGRAM OK: bytes=${result.bytesWritten} verified=${result.verified}")
        connectedVersion?.let {
            runCatching { client.resetSystem(it) }
                .onSuccess { appendLogOnUi("Target reset after program") }
                .onFailure { error -> appendLogOnUi("Post-program reset failed: ${error.message}") }
        }
    }

    private fun appendProgramProgress(progress: ProgramProgress) {
        val verb = when (progress.step) {
            ProgramProgressStep.ERASE -> "ERASE"
            ProgramProgressStep.WRITE -> "WRITE"
            ProgramProgressStep.VERIFY -> "VERIFY"
        }
        setOperation("$verb ${progress.completed}/${progress.total} — 0x${progress.address.toString(16).uppercase()}", busyNow = true)
        appendLogOnUi(
            "$verb ${progress.completed}/${progress.total}: " +
                "0x${progress.address.toString(16).uppercase()} ${progress.byteCount}B",
        )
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

    private fun firmwareCrc32(image: FirmwareImage): Long {
        val crc = CRC32()
        image.ranges.forEach { range -> crc.update(range.bytes) }
        return crc.value
    }

    /** Run [block] on a worker thread, serialized via [busy], with a connected client guard. */
    private fun runTargetAction(name: String, block: (StlinkProbeClient) -> Unit) {
        val client = connectedClient
        if (client == null) {
            appendLog("$name: not connected")
            setOperation("Idle — önce Connect SWD yap", busyNow = false)
            return
        }
        if (busy) {
            appendLog("$name: busy, wait for current operation")
            setOperation("Busy — devam eden işlem bitmeli", busyNow = true)
            return
        }
        busy = true
        setActionsEnabled(false)
        setOperation("$name çalışıyor", busyNow = true)
        appendLog("$name started")
        Thread {
            val result = runCatching { block(client) }
            result.onFailure { error -> appendLogOnUi("$name failed: ${error.message}") }
            busy = false
            setActionsEnabled(true)
            setOperation(
                if (result.isSuccess) "Idle — $name complete" else "Idle — $name failed",
                busyNow = false,
            )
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
            message.contains("NOT erased", ignoreCase = true) -> LogLevel("ERR", Color.rgb(255, 95, 95))
        message.contains("RDP", ignoreCase = true) ||
            message.contains("erase", ignoreCase = true) ||
            message.contains("recover", ignoreCase = true) ||
            message.contains("warning", ignoreCase = true) -> LogLevel("WARN", Color.rgb(255, 190, 80))
        message.contains("OK") ||
            message.contains("ERASED", ignoreCase = true) ||
            message.contains("matched", ignoreCase = true) ||
            message.contains("identified", ignoreCase = true) ||
            message.contains("complete", ignoreCase = true) -> LogLevel("OK", Color.rgb(95, 225, 135))
        else -> LogLevel("INFO", Color.rgb(215, 224, 232))
    }

    private fun appendLogOnUi(message: String) {
        runOnUiThread { appendLog(message) }
    }

    data class LogLevel(val label: String, val color: Int)

    companion object {
        private const val ACTION_USB_PERMISSION = "com.mobileestmprogrammer.USB_PERMISSION"
        private const val REQUEST_FIRMWARE_PICK = 20
        private val LOG_TIME_FORMAT = SimpleDateFormat("HH:mm:ss", Locale.US)
        private val COLOR_ST_BLUE = Color.rgb(0, 96, 160)
        private val COLOR_BACKGROUND = Color.rgb(239, 243, 248)
        private val COLOR_BUTTON = Color.rgb(244, 249, 253)
        private val COLOR_TEXT = Color.rgb(28, 36, 46)
        private val COLOR_MUTED = Color.rgb(92, 105, 120)
        private val COLOR_DANGER = Color.rgb(190, 55, 35)
    }
}
