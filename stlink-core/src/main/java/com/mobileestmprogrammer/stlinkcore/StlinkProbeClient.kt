package com.mobileestmprogrammer.stlinkcore

class StlinkProbeClient(
    private val transport: StlinkTransport,
) {
    fun readVersion(): StlinkVersion {
        val response = transport.transact(
            command = StlinkCommands.singleByte(StlinkCommands.GET_VERSION),
            responseLength = 6,
            timeoutMillis = 3000,
        )
        if (response.size != 6) {
            throw StlinkProtocolException("GET_VERSION expected 6 bytes, got ${response.size}: ${response.toHex()}")
        }
        return parseV2Version(response)
    }

    fun readCurrentMode(): StlinkMode {
        val response = transport.transact(
            command = StlinkCommands.singleByte(StlinkCommands.GET_CURRENT_MODE),
            responseLength = 2,
            timeoutMillis = 3000,
        )
        if (response.isEmpty()) {
            throw StlinkProtocolException("GET_CURRENT_MODE returned empty response")
        }
        return StlinkMode(
            code = response[0].toInt() and 0xFF,
            raw = response.copyOf(),
        )
    }

    fun readTargetVoltage(): TargetVoltage {
        val response = transport.transact(
            command = StlinkCommands.singleByte(StlinkCommands.GET_TARGET_VOLTAGE),
            responseLength = 8,
            timeoutMillis = 3000,
        )
        if (response.size != 8) {
            throw StlinkProtocolException("GET_TARGET_VOLTAGE expected 8 bytes, got ${response.size}: ${response.toHex()}")
        }
        val factor = response.readUInt32Le(0)
        val reading = response.readUInt32Le(4)
        val millivolts = if (factor != 0u && reading != 0u) {
            ((2400L * reading.toLong()) / factor.toLong()).toInt()
        } else {
            0
        }
        return TargetVoltage(
            millivolts = millivolts,
            factor = factor,
            reading = reading,
            raw = response.copyOf(),
        )
    }

    fun setSwdFrequencyKhz(khz: Int) {
        val divisor = when (khz) {
            5 -> 798
            15 -> 265
            25 -> 158
            50 -> 79
            100 -> 40
            125 -> 31
            240 -> 15
            480 -> 7
            950 -> 3
            1200 -> 2
            1800 -> 1
            4000 -> 0
            else -> throw IllegalArgumentException("Unsupported SWD frequency: $khz kHz")
        }
        val response = transport.transact(
            command = StlinkCommands.debugCommand(
                StlinkCommands.DEBUG_APIV2_SWD_SET_FREQ,
                divisor and 0xFF,
                (divisor shr 8) and 0xFF,
            ),
            responseLength = 2,
            timeoutMillis = 3000,
        )
        checkStatus("SWD_SET_FREQ_${khz}KHZ", response)
    }

    fun driveNrstLow() {
        driveNrst(StlinkCommands.DRIVE_NRST_LOW, "DRIVE_NRST_LOW")
    }

    fun driveNrstHigh() {
        driveNrst(StlinkCommands.DRIVE_NRST_HIGH, "DRIVE_NRST_HIGH")
    }

    private fun driveNrst(value: Int, name: String) {
        val response = transport.transact(
            command = StlinkCommands.debugCommand(
                StlinkCommands.DEBUG_APIV2_DRIVE_NRST,
                value,
            ),
            responseLength = 2,
            timeoutMillis = 3000,
        )
        checkStatus(name, response)
    }

    fun exitDfuMode() {
        transport.write(
            StlinkCommands.command(StlinkCommands.DFU_COMMAND, StlinkCommands.DFU_EXIT),
            timeoutMillis = 3000,
        )
    }

    fun enterSwd(version: StlinkVersion) {
        require(version.jtagApi != JtagApi.V1) { "JTAG API V1 is not supported by this Android backend yet" }
        val response = transport.transact(
            command = StlinkCommands.debugCommand(
                StlinkCommands.DEBUG_APIV2_ENTER,
                StlinkCommands.DEBUG_ENTER_SWD,
            ),
            responseLength = 2,
            timeoutMillis = 3000,
        )
        checkStatus("ENTER_SWD", response)
    }

    fun readCoreId(version: StlinkVersion): CoreIdResult {
        require(version.jtagApi != JtagApi.V1) { "JTAG API V1 is not supported by this Android backend yet" }
        val response = transport.transact(
            command = StlinkCommands.debugCommand(StlinkCommands.DEBUG_APIV2_READ_IDCODES),
            responseLength = 12,
            timeoutMillis = 3000,
        )
        checkStatus("READ_IDCODES", response)
        val coreId = response.readUInt32Le(offset = 4)
        return CoreIdResult(coreId = coreId, raw = response.copyOf())
    }

    fun readDebug32(address: UInt): DebugRead32 {
        val response = transport.transact(
            command = StlinkCommands.debugCommand(
                StlinkCommands.DEBUG_APIV2_READDEBUGREG,
                (address and 0xFFu).toInt(),
                ((address shr 8) and 0xFFu).toInt(),
                ((address shr 16) and 0xFFu).toInt(),
                ((address shr 24) and 0xFFu).toInt(),
            ),
            responseLength = 8,
            timeoutMillis = 3000,
        )
        checkStatus("READDEBUGREG_0x${address.toString(16).uppercase()}", response)
        return DebugRead32(
            address = address,
            value = response.readUInt32Le(offset = 4),
            raw = response.copyOf(),
        )
    }

    fun writeDebug32(address: UInt, value: UInt) {
        val response = transport.transact(
            command = StlinkCommands.debugCommand(
                StlinkCommands.DEBUG_APIV2_WRITEDEBUGREG,
                (address and 0xFFu).toInt(),
                ((address shr 8) and 0xFFu).toInt(),
                ((address shr 16) and 0xFFu).toInt(),
                ((address shr 24) and 0xFFu).toInt(),
                (value and 0xFFu).toInt(),
                ((value shr 8) and 0xFFu).toInt(),
                ((value shr 16) and 0xFFu).toInt(),
                ((value shr 24) and 0xFFu).toInt(),
            ),
            responseLength = 2,
            timeoutMillis = 3000,
        )
        checkStatus("WRITEDEBUGREG_0x${address.toString(16).uppercase()}", response)
    }

    fun resetSystem(version: StlinkVersion) {
        val command = if (version.jtagApi == JtagApi.V1) {
            StlinkCommands.DEBUG_APIV1_RESETSYS
        } else {
            StlinkCommands.DEBUG_APIV2_RESETSYS
        }
        val response = transport.transact(
            command = StlinkCommands.debugCommand(command),
            responseLength = 2,
            timeoutMillis = 3000,
        )
        checkStatus("RESETSYS", response)
    }

    fun forceDebugHalt() {
        writeDebug32(
            DHCSR_ADDRESS,
            DHCSR_DBGKEY or DHCSR_C_HALT or DHCSR_C_DEBUGEN,
        )
    }

    fun runCore() {
        writeDebug32(DHCSR_ADDRESS, DHCSR_DBGKEY or DHCSR_C_DEBUGEN)
    }

    fun runFlashLoaderCore() {
        writeDebug32(DHCSR_ADDRESS, DHCSR_DBGKEY or DHCSR_C_DEBUGEN or DHCSR_C_MASKINTS)
    }

    fun isCoreHalted(): Boolean =
        readDebug32(DHCSR_ADDRESS).value and DHCSR_S_HALT != 0u

    fun writeCoreRegister(index: Int, value: UInt) {
        require(index in 0..31) { "core register index out of range: $index" }
        val response = transport.transact(
            command = StlinkCommands.debugCommand(
                StlinkCommands.DEBUG_APIV2_WRITEREG,
                index,
                (value and 0xFFu).toInt(),
                ((value shr 8) and 0xFFu).toInt(),
                ((value shr 16) and 0xFFu).toInt(),
                ((value shr 24) and 0xFFu).toInt(),
            ),
            responseLength = 2,
            timeoutMillis = 3000,
        )
        checkStatus("WRITEREG_R$index", response)
    }

    fun readCoreRegister(index: Int): UInt {
        require(index in 0..31) { "core register index out of range: $index" }
        val response = transport.transact(
            command = StlinkCommands.debugCommand(StlinkCommands.DEBUG_APIV2_READREG, index),
            responseLength = 8,
            timeoutMillis = 3000,
        )
        checkStatus("READREG_R$index", response)
        return response.readUInt32Le(offset = 4)
    }

    fun enableResetVectorCatch() {
        writeDebug32(DEMCR_ADDRESS, DEMCR_VC_CORERESET)
    }

    fun disableResetVectorCatch() {
        writeDebug32(DEMCR_ADDRESS, 0u)
    }

    fun enableDebugInLowPower(debugId: Stm32DebugId) {
        val controlAddress = debugId.address + 0x04u
        val current = readDebug32(controlAddress).value
        writeDebug32(controlAddress, current or DBGMCU_CR_DBG_LOW_POWER)
    }

    fun readStm32DebugIds(): List<Stm32DebugId> =
        DBGMCU_IDCODE_ADDRESSES.map { address ->
            Stm32DebugId(address = address, rawIdCode = readDebug32(address).value)
        }

    fun readBestStm32DebugId(): Stm32DebugId {
        val candidates = readStm32DebugIds()
        return candidates.firstOrNull { it.rawIdCode != 0u } ?: candidates.first()
    }

    fun readCpuid(): DebugRead32 = readDebug32(CPUID_ADDRESS)

    /** Read the factory flash-size register (low 16 bits = flash size in KB). */
    fun readFlashSizeKb(profile: Stm32FlashProfile): Int =
        (readDebug32(profile.flashSizeRegister).value and 0xFFFFu).toInt()

    /** Resolve flash profile from device ID and read its live flash size. */
    fun readTargetFlashInfo(debugId: Stm32DebugId): TargetFlashInfo? {
        val profile = Stm32FlashProfiles.forDebugId(debugId) ?: return null
        return TargetFlashInfo(profile = profile, flashSizeKb = readFlashSizeKb(profile))
    }

    /**
     * Read [byteCount] bytes of target memory starting at [address] using 32-bit reads.
     * Address must be word-aligned; byteCount is rounded up to a multiple of 4.
     * Large requests are split into [MAX_READ_CHUNK] transfers.
     */
    fun readMemory32(address: UInt, byteCount: Int): ByteArray {
        require(byteCount > 0) { "byteCount must be positive" }
        require(address % 4u == 0u) { "address 0x${address.toString(16)} must be word-aligned" }
        val aligned = (byteCount + 3) and 3.inv()
        val out = ByteArray(aligned)
        var offset = 0
        while (offset < aligned) {
            val chunk = minOf(MAX_READ_CHUNK, aligned - offset)
            val chunkAddress = address + offset.toUInt()
            val data = transport.transact(
                command = StlinkCommands.debugCommand(
                    StlinkCommands.DEBUG_READMEM_32BIT,
                    (chunkAddress and 0xFFu).toInt(),
                    ((chunkAddress shr 8) and 0xFFu).toInt(),
                    ((chunkAddress shr 16) and 0xFFu).toInt(),
                    ((chunkAddress shr 24) and 0xFFu).toInt(),
                    chunk and 0xFF,
                    (chunk shr 8) and 0xFF,
                ),
                responseLength = chunk,
                timeoutMillis = 3000,
            )
            if (data.size != chunk) {
                throw StlinkProtocolException(
                    "READMEM_32BIT at 0x${chunkAddress.toString(16).uppercase()} expected $chunk bytes, got ${data.size}",
                )
            }
            data.copyInto(out, offset)
            offset += chunk
        }
        return out
    }

    fun writeMemory32(address: UInt, bytes: ByteArray) {
        require(bytes.isNotEmpty()) { "bytes must not be empty" }
        require(address % 4u == 0u) { "address 0x${address.toString(16)} must be word-aligned" }
        require(bytes.size % 4 == 0) { "WRITEMEM_32BIT byte count must be a multiple of 4, got ${bytes.size}" }
        var offset = 0
        while (offset < bytes.size) {
            val chunk = minOf(MAX_WRITE_CHUNK, bytes.size - offset)
            val chunkAddress = address + offset.toUInt()
            val chunkBytes = bytes.copyOfRange(offset, offset + chunk)
            transport.write(
                StlinkCommands.debugCommand(
                    StlinkCommands.DEBUG_WRITEMEM_32BIT,
                    (chunkAddress and 0xFFu).toInt(),
                    ((chunkAddress shr 8) and 0xFFu).toInt(),
                    ((chunkAddress shr 16) and 0xFFu).toInt(),
                    ((chunkAddress shr 24) and 0xFFu).toInt(),
                    chunk and 0xFF,
                    (chunk shr 8) and 0xFF,
                ),
                timeoutMillis = 3000,
            )
            transport.write(chunkBytes, timeoutMillis = 3000)
            checkLastReadWriteStatus("WRITEMEM_32BIT_0x${chunkAddress.toString(16).uppercase()}")
            offset += chunk
        }
    }

    fun enterSwdAndReadCoreId(): Pair<StlinkVersion, CoreIdResult> {
        val version = readVersion()
        enterSwd(version)
        val coreId = readCoreId(version)
        return version to coreId
    }

    private fun checkLastReadWriteStatus(commandName: String) {
        val response = transport.transact(
            command = StlinkCommands.debugCommand(StlinkCommands.DEBUG_APIV2_GETLASTRWSTATUS),
            responseLength = 2,
            timeoutMillis = 3000,
        )
        checkStatus(commandName, response)
    }

    private fun checkStatus(commandName: String, response: ByteArray) {
        if (response.isEmpty()) {
            throw StlinkProtocolException("$commandName returned empty response")
        }
        val status = response[0].toInt() and 0xFF
        if (status != StlinkCommands.DEBUG_ERR_OK) {
            throw StlinkProtocolException("$commandName status 0x${status.toString(16).uppercase().padStart(2, '0')} response=${response.toHex()}")
        }
    }

    private fun ByteArray.readUInt32Le(offset: Int): UInt {
        require(size >= offset + 4) { "Need 4 bytes at offset $offset, got $size" }
        return ((this[offset].toUInt() and 0xFFu) or
            ((this[offset + 1].toUInt() and 0xFFu) shl 8) or
            ((this[offset + 2].toUInt() and 0xFFu) shl 16) or
            ((this[offset + 3].toUInt() and 0xFFu) shl 24))
    }

    private fun parseV2Version(raw: ByteArray): StlinkVersion {
        val b0 = raw[0].toInt() and 0xFF
        val b1 = raw[1].toInt() and 0xFF
        val b2 = raw[2].toInt() and 0xFF
        val b3 = raw[3].toInt() and 0xFF
        val b4 = raw[4].toInt() and 0xFF
        val b5 = raw[5].toInt() and 0xFF

        val stlinkVersion = (b0 and 0xF0) shr 4
        val jtagVersion = ((b0 and 0x0F) shl 2) or ((b1 and 0xC0) shr 6)
        val swimVersion = b1 and 0x3F
        val vendorId = (b3 shl 8) or b2
        val productId = (b5 shl 8) or b4

        return StlinkVersion(
            stlinkVersion = stlinkVersion,
            jtagVersion = jtagVersion,
            swimVersion = swimVersion,
            vendorId = vendorId,
            productId = productId,
            raw = raw.copyOf(),
            jtagApi = if (stlinkVersion == 1 && jtagVersion <= 11) JtagApi.V1 else JtagApi.V2,
        )
    }

    companion object {
        private val DBGMCU_IDCODE_ADDRESSES: List<UInt> = listOf(
            0xE0042000u,
            0x40015800u,
        )
        private const val CPUID_ADDRESS: UInt = 0xE000ED00u
        private const val DHCSR_ADDRESS: UInt = 0xE000EDF0u
        private const val DHCSR_DBGKEY: UInt = 0xA05F0000u
        private const val DHCSR_C_DEBUGEN: UInt = 0x00000001u
        private const val DHCSR_C_HALT: UInt = 0x00000002u
        private const val DHCSR_C_MASKINTS: UInt = 0x00000008u
        private const val DHCSR_S_HALT: UInt = 0x00020000u
        private const val DEMCR_ADDRESS: UInt = 0xE000EDFCu
        private const val DEMCR_VC_CORERESET: UInt = 0x00000001u
        private const val DBGMCU_CR_DBG_LOW_POWER: UInt = 0x00000007u
        private const val MAX_READ_CHUNK: Int = 0x400
        private const val MAX_WRITE_CHUNK: Int = 0x400
    }
}
