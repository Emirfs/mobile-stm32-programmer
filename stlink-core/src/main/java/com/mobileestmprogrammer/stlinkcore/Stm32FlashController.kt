package com.mobileestmprogrammer.stlinkcore

/**
 * Embedded flash controller driver for page-based STM32 families that can erase
 * through register writes over SWD. F0/F1/F3 share the 0x40022000 layout. L0/L1
 * use PECR/SR at 0x40023C00 and page erase is triggered by writing the page
 * address after setting PECR.ERASE|PROG.
 */
class Stm32FlashController(
    private val client: StlinkProbeClient,
    private val profile: Stm32FlashProfile,
    private val flashSizeBytes: Long? = null,
) {
    fun isLocked(): Boolean = when (profile.family) {
        Stm32Family.F0, Stm32Family.F1, Stm32Family.F3 ->
            (client.readDebug32(F_REG_CR).value and F_CR_LOCK) != 0u
        Stm32Family.F4, Stm32Family.F7 ->
            (client.readDebug32(S_REG_CR).value and S_CR_LOCK) != 0u
        Stm32Family.G0, Stm32Family.G4 ->
            (client.readDebug32(G_REG_CR).value and G_CR_LOCK) != 0u
        Stm32Family.L0, Stm32Family.L1 -> {
            val pecr = client.readDebug32(L_REG_PECR).value
            pecr and (L_PECR_PELOCK or L_PECR_PRGLOCK) != 0u
        }
        else -> unsupported()
    }

    fun unlock() {
        when (profile.family) {
            Stm32Family.F0, Stm32Family.F1, Stm32Family.F3 -> unlockF()
            Stm32Family.F4, Stm32Family.F7 -> unlockS()
            Stm32Family.G0, Stm32Family.G4 -> unlockG()
            Stm32Family.L0, Stm32Family.L1 -> unlockL()
            else -> unsupported()
        }
    }

    fun lock() {
        when (profile.family) {
            Stm32Family.F0, Stm32Family.F1, Stm32Family.F3 -> {
                val cr = client.readDebug32(F_REG_CR).value
                client.writeDebug32(F_REG_CR, cr or F_CR_LOCK)
            }
            Stm32Family.F4, Stm32Family.F7 -> {
                val cr = client.readDebug32(S_REG_CR).value
                client.writeDebug32(S_REG_CR, cr or S_CR_LOCK)
            }
            Stm32Family.G0, Stm32Family.G4 -> {
                val cr = client.readDebug32(G_REG_CR).value
                client.writeDebug32(G_REG_CR, cr or G_CR_LOCK)
            }
            Stm32Family.L0, Stm32Family.L1 -> {
                val pecr = client.readDebug32(L_REG_PECR).value
                client.writeDebug32(L_REG_PECR, pecr or L_PECR_PELOCK or L_PECR_PRGLOCK)
            }
            else -> unsupported()
        }
    }

    /** Erase the single flash page that contains [pageAddress]. Destructive. */
    fun erasePage(pageAddress: UInt) {
        when (profile.family) {
            Stm32Family.F0, Stm32Family.F1, Stm32Family.F3 -> erasePageF(pageAddress)
            Stm32Family.F4, Stm32Family.F7 -> eraseSectorS(pageAddress)
            Stm32Family.G0, Stm32Family.G4 -> erasePageG(pageAddress)
            Stm32Family.L0, Stm32Family.L1 -> erasePageL(pageAddress)
            else -> unsupported()
        }
    }

    /** Erase the entire main flash memory. Destructive. */
    fun massErase() {
        when (profile.family) {
            Stm32Family.F0, Stm32Family.F1, Stm32Family.F3 -> massEraseF()
            Stm32Family.F4, Stm32Family.F7 -> massEraseS()
            Stm32Family.G0, Stm32Family.G4 -> massEraseG()
            Stm32Family.L0, Stm32Family.L1 -> pageMassEraseL()
            else -> unsupported()
        }
    }

    fun readStatusRegister(): UInt = when (profile.family) {
        Stm32Family.F0, Stm32Family.F1, Stm32Family.F3 -> client.readDebug32(F_REG_SR).value
        Stm32Family.F4, Stm32Family.F7 -> client.readDebug32(S_REG_SR).value
        Stm32Family.G0, Stm32Family.G4 -> client.readDebug32(G_REG_SR).value
        Stm32Family.L0, Stm32Family.L1 -> client.readDebug32(L_REG_SR).value
        else -> unsupported()
    }

    fun readControlRegister(): UInt = when (profile.family) {
        Stm32Family.F0, Stm32Family.F1, Stm32Family.F3 -> client.readDebug32(F_REG_CR).value
        Stm32Family.F4, Stm32Family.F7 -> client.readDebug32(S_REG_CR).value
        Stm32Family.G0, Stm32Family.G4 -> client.readDebug32(G_REG_CR).value
        Stm32Family.L0, Stm32Family.L1 -> client.readDebug32(L_REG_PECR).value
        else -> unsupported()
    }

    fun readOptionByteRegister(): UInt = when (profile.family) {
        Stm32Family.F0, Stm32Family.F1, Stm32Family.F3 -> client.readDebug32(F_REG_OBR).value
        Stm32Family.F4, Stm32Family.F7 -> client.readDebug32(S_REG_OPTCR).value
        Stm32Family.G0, Stm32Family.G4 -> client.readDebug32(G_REG_OPTR).value
        Stm32Family.L0, Stm32Family.L1 -> client.readDebug32(L_REG_OBR).value
        else -> unsupported()
    }

    fun readOptions(): FlashOptionSummary {
        val raw = readOptionByteRegister()
        val level = when (profile.family) {
            Stm32Family.F0, Stm32Family.F1, Stm32Family.F3,
            Stm32Family.L0, Stm32Family.L1 ->
                if (raw and OBR_RDPRT != 0u) ReadProtectionLevel.LEVEL1 else ReadProtectionLevel.LEVEL0
            Stm32Family.F4, Stm32Family.F7,
            Stm32Family.G0, Stm32Family.G4 -> when (raw and 0xFFu) {
                0xAAu -> ReadProtectionLevel.LEVEL0
                0xCCu -> ReadProtectionLevel.LEVEL2
                else -> ReadProtectionLevel.LEVEL1
            }
            else -> ReadProtectionLevel.UNKNOWN
        }
        return FlashOptionSummary(
            rawRegister = raw,
            readProtectionLevel = level,
            readProtected = level != ReadProtectionLevel.LEVEL0,
        )
    }

    fun isReadProtected(): Boolean =
        readOptions().readProtected

    fun readFlash(address: UInt, byteCount: Int): ByteArray =
        client.readMemory32(address, byteCount)

    fun planProgram(image: FirmwareImage): FlashProgrammingPlan =
        FlashProgrammingPlan.forImage(image, profile, flashSizeBytes)

    fun program(
        image: FirmwareImage,
        eraseTouchedPages: Boolean = true,
        verify: Boolean = true,
        progress: ((ProgramProgress) -> Unit)? = null,
    ): ProgramResult {
        val plan = planProgram(image)
        if (eraseTouchedPages) {
            eraseTouchedRanges(plan, progress)
        }
        var written = 0
        image.ranges.forEachIndexed { index, range ->
            programRange(range)
            written += range.bytes.size
            progress?.invoke(
                ProgramProgress(
                    step = ProgramProgressStep.WRITE,
                    address = range.address,
                    byteCount = range.bytes.size,
                    completed = index + 1,
                    total = image.ranges.size,
                ),
            )
            if (verify) {
                val actual = client.readMemory32(range.address, range.bytes.size).copyOf(range.bytes.size)
                if (!actual.contentEquals(range.bytes)) {
                    throw StlinkProtocolException("verify failed at 0x${range.address.toString(16).uppercase()}: expected ${range.bytes.toHex()} got ${actual.toHex()}")
                }
                progress?.invoke(
                    ProgramProgress(
                        step = ProgramProgressStep.VERIFY,
                        address = range.address,
                        byteCount = range.bytes.size,
                        completed = index + 1,
                        total = image.ranges.size,
                    ),
                )
            }
        }
        return ProgramResult(bytesWritten = written, verified = verify)
    }
    /**
     * RDP Level-1 recovery for F0/F1/F3: erase option bytes, program RDP=0xAA
     * with its complement, then request option-byte reload. This is destructive:
     * STM32 hardware mass-erases main flash when RDP is lowered to level 0.
     */
    fun recoverReadProtectionLevel1() {
        when (profile.family) {
            Stm32Family.F0, Stm32Family.F1, Stm32Family.F3 -> recoverReadProtectionLevel1F()
            else -> unsupported()
        }
    }

    fun setReadProtectionLevel(level: ReadProtectionLevel) {
        require(level == ReadProtectionLevel.LEVEL0 || level == ReadProtectionLevel.LEVEL1) {
            "Only RDP Level 0 and Level 1 are supported; Level 2 is intentionally not programmable"
        }
        when (profile.family) {
            Stm32Family.F0, Stm32Family.F1, Stm32Family.F3 ->
                programOptionBytesF(
                    FOptionBytes.withReadProtection(readOptionBytesFOrDefault(), level),
                    "programRdp$level",
                )
            else -> unsupported()
        }
    }

    fun programOptionBytes(rawOptionBytes: ByteArray) {
        require(rawOptionBytes.size == FOptionBytes.SIZE_BYTES) {
            "F option byte payload must be ${FOptionBytes.SIZE_BYTES} bytes"
        }
        require((rawOptionBytes[0].toInt() and 0xFF) != 0xCC) {
            "RDP Level 2 (0xCC) is irreversible and is intentionally blocked"
        }
        when (profile.family) {
            Stm32Family.F0, Stm32Family.F1, Stm32Family.F3 ->
                programOptionBytesF(rawOptionBytes.copyOf(), "programOptionBytes")
            else -> unsupported()
        }
    }

    fun readRawOptionBytes(): ByteArray {
        return when (profile.family) {
            Stm32Family.F0, Stm32Family.F1, Stm32Family.F3 ->
                readOptionBytesFOrDefault()
            else -> unsupported()
        }
    }


    private fun eraseTouchedRanges(
        plan: FlashProgrammingPlan,
        progress: ((ProgramProgress) -> Unit)?,
    ) {
        plan.eraseUnits.forEachIndexed { index, unit ->
            erasePage(unit.address)
            progress?.invoke(
                ProgramProgress(
                    step = ProgramProgressStep.ERASE,
                    address = unit.address,
                    byteCount = unit.sizeBytes,
                    completed = index + 1,
                    total = plan.eraseUnits.size,
                ),
            )
        }
    }

    private fun programRange(range: FlashRange) {
        when (profile.family) {
            Stm32Family.F0, Stm32Family.F1, Stm32Family.F3 -> programRangeF(range)
            Stm32Family.F4, Stm32Family.F7 -> programRangeS(range)
            Stm32Family.G0, Stm32Family.G4 -> programRangeG(range)
            Stm32Family.L0, Stm32Family.L1 -> programRangeL(range)
            else -> unsupported()
        }
    }

    private fun programRangeF(range: FlashRange) {
        require(range.address % 2u == 0u) { "F flash programming address must be halfword-aligned" }
        unlockF()
        waitNotBusyF()
        clearStatusF()
        val chunks = paddedChunks(range, F_PROGRAM_CHUNK_BYTES, alignment = 4)
        chunks.forEach { chunk ->
            val cr = client.readDebug32(F_REG_CR).value
            client.writeDebug32(F_REG_CR, (cr and (F_CR_PER or F_CR_MER or F_CR_OPTER or F_CR_OPTPG).inv()) or F_CR_PG)
            runF0FlashLoader(chunk.address, chunk.bytes)
            waitNotBusyF(timeoutMillis = 10000)
            checkAndClearStatusF("program(0x${chunk.address.toString(16).uppercase()})")
        }
        client.writeDebug32(F_REG_CR, client.readDebug32(F_REG_CR).value and F_CR_PG.inv())
    }

    private fun programRangeS(range: FlashRange) {
        require(range.address % 4u == 0u) { "F4/F7 programming address must be word-aligned" }
        unlockS()
        waitNotBusyS()
        clearStatusS()
        val chunks = paddedChunks(range, S_PROGRAM_CHUNK_BYTES, alignment = 4)
        chunks.forEach { chunk ->
            val cr = client.readDebug32(S_REG_CR).value and (S_CR_MER or S_CR_SER or S_CR_SNB_MASK).inv()
            client.writeDebug32(S_REG_CR, cr or S_CR_PG or S_CR_PSIZE_X32)
            client.writeMemory32(chunk.address, chunk.bytes)
            waitNotBusyS(timeoutMillis = 10000)
            checkAndClearStatusS("program(0x${chunk.address.toString(16).uppercase()})")
        }
        client.writeDebug32(S_REG_CR, client.readDebug32(S_REG_CR).value and S_CR_PG.inv())
    }

    private fun programRangeG(range: FlashRange) {
        require(range.address % 8u == 0u) { "G0/G4 programming address must be doubleword-aligned" }
        unlockG()
        waitNotBusyG()
        clearStatusG()
        val chunks = paddedChunks(range, G_PROGRAM_CHUNK_BYTES, alignment = 8)
        chunks.forEach { chunk ->
            val cr = client.readDebug32(G_REG_CR).value and (G_CR_PER or G_CR_MER1 or G_CR_MER2).inv()
            client.writeDebug32(G_REG_CR, cr or G_CR_PG)
            client.writeMemory32(chunk.address, chunk.bytes)
            waitNotBusyG(timeoutMillis = 10000)
            checkAndClearStatusG("program(0x${chunk.address.toString(16).uppercase()})")
        }
        client.writeDebug32(G_REG_CR, client.readDebug32(G_REG_CR).value and G_CR_PG.inv())
    }

    private fun programRangeL(range: FlashRange) {
        require(range.address % 4u == 0u) { "L0/L1 programming address must be word-aligned" }
        unlockL()
        waitNotBusyL()
        val chunks = paddedChunks(range, L_PROGRAM_CHUNK_BYTES, alignment = 4)
        chunks.forEach { chunk ->
            val pecr = client.readDebug32(L_REG_PECR).value
            client.writeDebug32(L_REG_PECR, (pecr and L_PECR_LOCK_MASK.inv()) or L_PECR_PROG)
            client.writeMemory32(chunk.address, chunk.bytes)
            waitNotBusyL(timeoutMillis = 10000)
            checkAndClearStatusL("program(0x${chunk.address.toString(16).uppercase()})")
        }
        client.writeDebug32(L_REG_PECR, client.readDebug32(L_REG_PECR).value and L_PECR_PROG.inv())
    }

    private data class ProgramChunk(val address: UInt, val bytes: ByteArray)

    private fun paddedChunks(range: FlashRange, maxChunkBytes: Int, alignment: Int): List<ProgramChunk> {
        val chunks = mutableListOf<ProgramChunk>()
        var offset = 0
        while (offset < range.bytes.size) {
            val chunkSize = minOf(maxChunkBytes, range.bytes.size - offset)
            val raw = range.bytes.copyOfRange(offset, offset + chunkSize)
            val paddedSize = alignUp(raw.size, alignment)
            val padded = ByteArray(paddedSize) { 0xFF.toByte() }
            raw.copyInto(padded)
            chunks += ProgramChunk(range.address + offset.toUInt(), padded)
            offset += chunkSize
        }
        return chunks
    }

    private fun alignDown(address: UInt, alignment: UInt): UInt =
        address - ((address - profile.flashBaseAddress) % alignment)

    private fun alignUp(value: Int, alignment: Int): Int =
        ((value + alignment - 1) / alignment) * alignment
    private fun unlockF() {
        if (!isLocked()) return
        client.writeDebug32(F_REG_KEYR, F_KEY1)
        client.writeDebug32(F_REG_KEYR, F_KEY2)
        if (isLocked()) {
            throw StlinkProtocolException("FLASH unlock failed: CR.LOCK still set")
        }
    }

    private fun unlockS() {
        if (!isLocked()) return
        client.writeDebug32(S_REG_KEYR, F_KEY1)
        client.writeDebug32(S_REG_KEYR, F_KEY2)
        if (isLocked()) {
            throw StlinkProtocolException("FLASH unlock failed: S.CR.LOCK still set")
        }
    }

    private fun unlockG() {
        if (!isLocked()) return
        client.writeDebug32(G_REG_KEYR, F_KEY1)
        client.writeDebug32(G_REG_KEYR, F_KEY2)
        if (isLocked()) {
            throw StlinkProtocolException("FLASH unlock failed: G.CR.LOCK still set")
        }
    }

    private fun unlockL() {
        val pecr = client.readDebug32(L_REG_PECR).value
        if (pecr and L_PECR_PELOCK != 0u) {
            client.writeDebug32(L_REG_PEKEYR, L_PEKEY1)
            client.writeDebug32(L_REG_PEKEYR, L_PEKEY2)
        }
        if (client.readDebug32(L_REG_PECR).value and L_PECR_PRGLOCK != 0u) {
            client.writeDebug32(L_REG_PRGKEYR, L_PRGKEY1)
            client.writeDebug32(L_REG_PRGKEYR, L_PRGKEY2)
        }
        val after = client.readDebug32(L_REG_PECR).value
        if (after and (L_PECR_PELOCK or L_PECR_PRGLOCK) != 0u) {
            throw StlinkProtocolException("FLASH unlock failed: PECR=0x${after.toString(16).uppercase()}")
        }
    }

    private fun erasePageF(pageAddress: UInt) {
        unlockF()
        waitNotBusyF()
        client.writeDebug32(F_REG_CR, F_CR_PER)
        client.writeDebug32(F_REG_AR, pageAddress)
        client.writeDebug32(F_REG_CR, F_CR_PER or F_CR_STRT)
        waitNotBusyF()
        checkAndClearStatusF("erasePage(0x${pageAddress.toString(16).uppercase()})")
        client.writeDebug32(F_REG_CR, 0u)
    }

    private fun massEraseF() {
        unlockF()
        waitNotBusyF()
        clearStatusF()
        val cr = client.readDebug32(F_REG_CR).value and F_CR_PG.inv()
        client.writeDebug32(F_REG_CR, cr or F_CR_MER)
        client.writeDebug32(F_REG_CR, cr or F_CR_MER or F_CR_STRT)
        waitNotBusyF(timeoutMillis = 30000)
        checkAndClearStatusF("massErase")
        client.writeDebug32(F_REG_CR, client.readDebug32(F_REG_CR).value and F_CR_MER.inv())
    }

    private fun recoverReadProtectionLevel1F() {
        programOptionBytesF(
            FOptionBytes.withReadProtection(readOptionBytesFOrDefault(), ReadProtectionLevel.LEVEL0),
            "programRdpLevel0",
        )
    }

    private fun unlockOptionBytesF() {
        if (client.readDebug32(F_REG_CR).value and F_CR_OPTWRE != 0u) return
        client.writeDebug32(F_REG_OPTKEYR, F_KEY1)
        client.writeDebug32(F_REG_OPTKEYR, F_KEY2)
        if (client.readDebug32(F_REG_CR).value and F_CR_OPTWRE == 0u) {
            throw StlinkProtocolException("FLASH option unlock failed: CR.OPTWRE still clear")
        }
    }

    private fun readOptionBytesFOrDefault(): ByteArray =
        runCatching { client.readMemory32(F_OPTION_BYTES_BASE, FOptionBytes.SIZE_BYTES).copyOf(FOptionBytes.SIZE_BYTES) }
            .getOrElse { FOptionBytes.defaultLevel0() }

    private fun programOptionBytesF(rawOptionBytes: ByteArray, operation: String) {
        require(rawOptionBytes.size == FOptionBytes.SIZE_BYTES) {
            "F option byte payload must be ${FOptionBytes.SIZE_BYTES} bytes"
        }
        unlockF()
        unlockOptionBytesF()
        waitNotBusyF()
        clearStatusF()
        clearOptionOperationBitsF()

        try {
            var cr = client.readDebug32(F_REG_CR).value
            client.writeDebug32(F_REG_CR, (cr and F_CR_OPTPG.inv()) or F_CR_OPTER)
            client.writeDebug32(F_REG_CR, (cr and F_CR_OPTPG.inv()) or F_CR_OPTER or F_CR_STRT)
            waitNotBusyF(timeoutMillis = 5000)
            checkAndClearStatusF("optionErase")
            clearOptionOperationBitsF()

            cr = client.readDebug32(F_REG_CR).value
            client.writeDebug32(F_REG_CR, (cr and F_CR_OPTER.inv()) or F_CR_OPTPG)
            runF0FlashLoader(F_OPTION_BYTES_BASE, rawOptionBytes)
            waitNotBusyF(timeoutMillis = 5000)
            checkAndClearStatusF(operation)
            clearOptionOperationBitsF()

            client.writeDebug32(F_REG_CR, client.readDebug32(F_REG_CR).value or F_CR_OBL_LAUNCH)
        } catch (error: RuntimeException) {
            runCatching { clearOptionOperationBitsF() }
            throw error
        }
    }

    private fun runF0FlashLoader(targetAddress: UInt, bytes: ByteArray) {
        require(bytes.size % 4 == 0) { "F0 flash loader buffer must be 4-byte aligned" }
        val loaderAddress = profile.sramBaseAddress
        val bufferAddress = loaderAddress + F0_FLASH_LOADER.size.toUInt()
        client.forceDebugHalt()
        client.writeMemory32(loaderAddress, F0_FLASH_LOADER)
        client.writeMemory32(bufferAddress, bytes)
        client.writeCoreRegister(0, bufferAddress)
        client.writeCoreRegister(1, targetAddress)
        client.writeCoreRegister(2, bytes.size.toUInt())
        client.writeCoreRegister(3, 0u)
        client.writeCoreRegister(15, loaderAddress)
        client.runFlashLoaderCore()

        val deadline = System.currentTimeMillis() + F_FLASH_LOADER_TIMEOUT_MS
        while (System.currentTimeMillis() <= deadline) {
            if (client.isCoreHalted()) {
                val remaining = client.readCoreRegister(2)
                if (remaining != 0u) {
                    throw StlinkProtocolException("F0 flash loader stopped with R2=0x${remaining.toString(16).uppercase()}")
                }
                return
            }
            Thread.sleep(10)
        }
        throw StlinkProtocolException("F0 flash loader timeout")
    }

    private fun ByteArray.writeUInt16Le(offset: Int, value: UShort) {
        this[offset] = (value.toUInt() and 0xFFu).toByte()
        this[offset + 1] = ((value.toUInt() shr 8) and 0xFFu).toByte()
    }

    private fun clearOptionOperationBitsF() {
        val cr = client.readDebug32(F_REG_CR).value
        client.writeDebug32(F_REG_CR, cr and (F_CR_OPTER or F_CR_OPTPG).inv())
    }

    private fun UInt.toLittleEndianBytes(): ByteArray =
        byteArrayOf(
            (this and 0xFFu).toByte(),
            ((this shr 8) and 0xFFu).toByte(),
            ((this shr 16) and 0xFFu).toByte(),
            ((this shr 24) and 0xFFu).toByte(),
        )

    private fun erasePageL(pageAddress: UInt) {
        unlockL()
        waitNotBusyL()
        val pecr = client.readDebug32(L_REG_PECR).value
        client.writeDebug32(L_REG_PECR, (pecr and L_PECR_LOCK_MASK.inv()) or L_PECR_ERASE or L_PECR_PROG)
        client.writeDebug32(pageAddress, 0u)
        waitNotBusyL()
        checkAndClearStatusL("erasePage(0x${pageAddress.toString(16).uppercase()})")
        val after = client.readDebug32(L_REG_PECR).value
        client.writeDebug32(L_REG_PECR, after and (L_PECR_ERASE or L_PECR_PROG).inv())
    }

    private fun pageMassEraseL() {
        val pageSize = profile.pageSizeBytes ?: throw StlinkProtocolException("${profile.family} page erase requires page size")
        val bytes = flashSizeBytes ?: throw StlinkProtocolException("${profile.family} mass erase requires live flash size")
        var address = profile.flashBaseAddress
        val end = profile.flashBaseAddress + bytes.toUInt()
        while (address < end) {
            erasePageL(address)
            address += pageSize.toUInt()
        }
    }

    private fun eraseSectorS(sectorAddress: UInt) {
        unlockS()
        waitNotBusyS()
        clearStatusS()
        val sector = sectorNumberS(sectorAddress)
        var cr = client.readDebug32(S_REG_CR).value and (S_CR_PG or S_CR_MER or S_CR_SER or S_CR_SNB_MASK).inv()
        cr = cr or S_CR_SER or ((sector.toUInt() shl S_CR_SNB_SHIFT) and S_CR_SNB_MASK)
        client.writeDebug32(S_REG_CR, cr)
        client.writeDebug32(S_REG_CR, cr or S_CR_STRT)
        waitNotBusyS(timeoutMillis = 30000)
        checkAndClearStatusS("eraseSector(0x${sectorAddress.toString(16).uppercase()})")
        client.writeDebug32(S_REG_CR, client.readDebug32(S_REG_CR).value and (S_CR_SER or S_CR_SNB_MASK).inv())
    }

    private fun massEraseS() {
        unlockS()
        waitNotBusyS()
        clearStatusS()
        val cr = client.readDebug32(S_REG_CR).value and (S_CR_PG or S_CR_SER or S_CR_SNB_MASK).inv()
        client.writeDebug32(S_REG_CR, cr or S_CR_MER)
        client.writeDebug32(S_REG_CR, cr or S_CR_MER or S_CR_STRT)
        waitNotBusyS(timeoutMillis = 60000)
        checkAndClearStatusS("massErase")
        client.writeDebug32(S_REG_CR, client.readDebug32(S_REG_CR).value and S_CR_MER.inv())
    }

    private fun sectorNumberS(address: UInt): Int {
        val offset = address - profile.flashBaseAddress
        return when {
            offset < 0x4000u -> 0
            offset < 0x8000u -> 1
            offset < 0xC000u -> 2
            offset < 0x10000u -> 3
            offset < 0x20000u -> 4
            else -> 5 + ((offset - 0x20000u) / 0x20000u).toInt()
        }
    }

    private fun sectorStartS(address: UInt): UInt {
        val offset = address - profile.flashBaseAddress
        val sectorOffset = when {
            offset < 0x4000u -> 0u
            offset < 0x8000u -> 0x4000u
            offset < 0xC000u -> 0x8000u
            offset < 0x10000u -> 0xC000u
            offset < 0x20000u -> 0x10000u
            else -> 0x20000u + (((offset - 0x20000u) / 0x20000u) * 0x20000u)
        }
        return profile.flashBaseAddress + sectorOffset
    }

    private fun nextSectorStartS(sectorStart: UInt): UInt {
        val offset = sectorStart - profile.flashBaseAddress
        val nextOffset = when (offset) {
            0u -> 0x4000u
            0x4000u -> 0x8000u
            0x8000u -> 0xC000u
            0xC000u -> 0x10000u
            0x10000u -> 0x20000u
            else -> offset + 0x20000u
        }
        return profile.flashBaseAddress + nextOffset
    }

    private fun erasePageG(pageAddress: UInt) {
        val pageSize = profile.pageSizeBytes ?: throw StlinkProtocolException("${profile.family} page erase requires page size")
        unlockG()
        waitNotBusyG()
        clearStatusG()
        val page = ((pageAddress - profile.flashBaseAddress) / pageSize.toUInt()).toInt()
        val pageMask = if (profile.family == Stm32Family.G4) G_CR_G4_PNB_MASK else G_CR_G0_PNB_MASK
        var cr = client.readDebug32(G_REG_CR).value and (G_CR_PG or G_CR_MER1 or G_CR_MER2 or G_CR_PER or pageMask).inv()
        cr = cr or G_CR_PER or ((page.toUInt() shl G_CR_PNB_SHIFT) and pageMask)
        client.writeDebug32(G_REG_CR, cr)
        client.writeDebug32(G_REG_CR, cr or G_CR_STRT)
        waitNotBusyG(timeoutMillis = 30000)
        checkAndClearStatusG("erasePage(0x${pageAddress.toString(16).uppercase()})")
        client.writeDebug32(G_REG_CR, client.readDebug32(G_REG_CR).value and (G_CR_PER or pageMask).inv())
    }

    private fun massEraseG() {
        unlockG()
        waitNotBusyG()
        clearStatusG()
        val cr = client.readDebug32(G_REG_CR).value and (G_CR_PG or G_CR_PER or G_CR_MER1 or G_CR_MER2).inv()
        client.writeDebug32(G_REG_CR, cr or G_CR_MER1)
        client.writeDebug32(G_REG_CR, cr or G_CR_MER1 or G_CR_STRT)
        waitNotBusyG(timeoutMillis = 60000)
        checkAndClearStatusG("massErase")
        client.writeDebug32(G_REG_CR, client.readDebug32(G_REG_CR).value and (G_CR_MER1 or G_CR_MER2).inv())
    }

    private fun waitNotBusyF(timeoutMillis: Long = 5000) {
        val deadline = System.currentTimeMillis() + timeoutMillis
        while (true) {
            val sr = client.readDebug32(F_REG_SR).value
            if (sr and F_SR_BSY == 0u) return
            if (System.currentTimeMillis() > deadline) {
                throw StlinkProtocolException("FLASH busy timeout after ${timeoutMillis}ms (SR=0x${sr.toString(16).uppercase()})")
            }
        }
    }

    private fun waitNotBusyL(timeoutMillis: Long = 5000) {
        val deadline = System.currentTimeMillis() + timeoutMillis
        while (true) {
            val sr = client.readDebug32(L_REG_SR).value
            if (sr and L_SR_BSY == 0u) return
            if (System.currentTimeMillis() > deadline) {
                throw StlinkProtocolException("FLASH busy timeout after ${timeoutMillis}ms (SR=0x${sr.toString(16).uppercase()})")
            }
        }
    }

    private fun waitNotBusyS(timeoutMillis: Long = 5000) {
        val deadline = System.currentTimeMillis() + timeoutMillis
        while (true) {
            val sr = client.readDebug32(S_REG_SR).value
            if (sr and S_SR_BSY == 0u) return
            if (System.currentTimeMillis() > deadline) {
                throw StlinkProtocolException("FLASH busy timeout after ${timeoutMillis}ms (SR=0x${sr.toString(16).uppercase()})")
            }
        }
    }

    private fun waitNotBusyG(timeoutMillis: Long = 5000) {
        val deadline = System.currentTimeMillis() + timeoutMillis
        while (true) {
            val sr = client.readDebug32(G_REG_SR).value
            if (sr and G_SR_BSY == 0u) return
            if (System.currentTimeMillis() > deadline) {
                throw StlinkProtocolException("FLASH busy timeout after ${timeoutMillis}ms (SR=0x${sr.toString(16).uppercase()})")
            }
        }
    }

    private fun clearStatusF() {
        client.writeDebug32(F_REG_SR, F_SR_EOP or F_SR_PGERR or F_SR_WRPRTERR)
    }

    private fun clearStatusS() {
        client.writeDebug32(S_REG_SR, S_SR_ERROR_MASK)
    }

    private fun clearStatusG() {
        client.writeDebug32(G_REG_SR, G_SR_EOP or G_SR_ERROR_MASK)
    }

    private fun checkAndClearStatusF(operation: String) {
        val sr = client.readDebug32(F_REG_SR).value
        val errors = sr and (F_SR_PGERR or F_SR_WRPRTERR)
        clearStatusF()
        if (errors != 0u) {
            val what = buildString {
                if (sr and F_SR_WRPRTERR != 0u) append("WRPRTERR ")
                if (sr and F_SR_PGERR != 0u) append("PGERR ")
            }.trim()
            throw StlinkProtocolException("$operation failed: $what (SR=0x${sr.toString(16).uppercase()})")
        }
    }

    private fun checkAndClearStatusS(operation: String) {
        val sr = client.readDebug32(S_REG_SR).value
        val errors = sr and S_SR_ERROR_MASK
        clearStatusS()
        if (errors != 0u) {
            throw StlinkProtocolException("$operation failed: S_SR_ERROR_MASK=0x${errors.toString(16).uppercase()} (SR=0x${sr.toString(16).uppercase()})")
        }
    }

    private fun checkAndClearStatusG(operation: String) {
        val sr = client.readDebug32(G_REG_SR).value
        val errors = sr and G_SR_ERROR_MASK
        clearStatusG()
        if (errors != 0u) {
            throw StlinkProtocolException("$operation failed: G_SR_ERROR_MASK=0x${errors.toString(16).uppercase()} (SR=0x${sr.toString(16).uppercase()})")
        }
    }

    private fun checkAndClearStatusL(operation: String) {
        val sr = client.readDebug32(L_REG_SR).value
        val errors = sr and L_SR_ERROR_MASK
        client.writeDebug32(L_REG_SR, L_SR_EOP or L_SR_ERROR_MASK)
        if (errors != 0u) {
            throw StlinkProtocolException("$operation failed: ${describeLStatus(sr)} (SR=0x${sr.toString(16).uppercase()})")
        }
    }

    private fun describeLStatus(sr: UInt): String = buildString {
        if (sr and L_SR_WRPERR != 0u) append("WRPERR ")
        if (sr and L_SR_PGAERR != 0u) append("PGAERR ")
        if (sr and L_SR_SIZERR != 0u) append("SIZERR ")
        if (sr and L_SR_OPTVERR != 0u) append("OPTVERR ")
        if (sr and L_SR_RDERR != 0u) append("RDERR ")
        if (sr and L_SR_NOTZEROERR != 0u) append("NOTZEROERR ")
        if (sr and L_SR_FWWERR != 0u) append("FWWERR ")
    }.trim()

    private fun unsupported(): Nothing =
        throw StlinkProtocolException("FLASH ops unsupported for family=${profile.family}")

    companion object {
        fun isSupported(family: Stm32Family): Boolean =
            family == Stm32Family.F0 ||
                family == Stm32Family.F1 ||
                family == Stm32Family.F3 ||
                family == Stm32Family.F4 ||
                family == Stm32Family.F7 ||
                family == Stm32Family.G0 ||
                family == Stm32Family.G4 ||
                family == Stm32Family.L0 ||
                family == Stm32Family.L1

        private const val F_FLASH_BASE: UInt = 0x40022000u
        private val F_REG_KEYR: UInt = F_FLASH_BASE + 0x04u
        private val F_REG_OPTKEYR: UInt = F_FLASH_BASE + 0x08u
        private val F_REG_SR: UInt = F_FLASH_BASE + 0x0Cu
        private val F_REG_CR: UInt = F_FLASH_BASE + 0x10u
        private val F_REG_AR: UInt = F_FLASH_BASE + 0x14u
        private val F_REG_OBR: UInt = F_FLASH_BASE + 0x1Cu

        private const val F_KEY1: UInt = 0x45670123u
        private const val F_KEY2: UInt = 0xCDEF89ABu

        private const val F_CR_PG: UInt = 0x01u
        private const val F_CR_PER: UInt = 0x02u
        private const val F_CR_MER: UInt = 0x04u
        private const val F_CR_OPTPG: UInt = 0x10u
        private const val F_CR_OPTER: UInt = 0x20u
        private const val F_CR_STRT: UInt = 0x40u
        private const val F_CR_LOCK: UInt = 0x80u
        private const val F_CR_OPTWRE: UInt = 0x200u
        private const val F_CR_OBL_LAUNCH: UInt = 0x2000u

        private const val F_SR_BSY: UInt = 0x01u
        private const val F_SR_PGERR: UInt = 0x04u
        private const val F_SR_WRPRTERR: UInt = 0x10u
        private const val F_SR_EOP: UInt = 0x20u

        private const val F_OPTION_BYTES_BASE: UInt = 0x1FFFF800u
        private const val F_OB_RDP_LEVEL0_HALFWORD: UInt = 0x000055AAu
        private const val F_OB_USER_DEFAULT_HALFWORD: UInt = 0x00FF0000u
        private val F_OB_RDP_LEVEL0: UShort = 0x55AAu
        private val F_OB_DEFAULT_PROTECTION: UShort = 0x00FFu
        private const val F_FLASH_LOADER_TIMEOUT_MS: Long = 500
        private const val F_PROGRAM_CHUNK_BYTES: Int = 0x400

        private val F0_FLASH_LOADER: ByteArray = intArrayOf(
            0xC0, 0x46, 0xC0, 0x46,
            0x08, 0x4F, 0x1F, 0x44,
            0x08, 0x4D, 0x3D, 0x44,
            0x04, 0x88, 0x0C, 0x80,
            0x02, 0x30, 0x02, 0x31,
            0x06, 0x4F, 0x2C, 0x68,
            0x3C, 0x42, 0xFC, 0xD1,
            0x05, 0x4F, 0x3C, 0x42,
            0x01, 0xD1, 0x02, 0x3A,
            0xF2, 0xDC, 0x00, 0xBE,
            0x00, 0x20, 0x02, 0x40,
            0x0C, 0x00, 0x00, 0x00,
            0x01, 0x00, 0x00, 0x00,
            0x14, 0x00, 0x00, 0x00,
        ).map { it.toByte() }.toByteArray()

        private const val S_FLASH_BASE: UInt = 0x40023C00u
        private val S_REG_KEYR: UInt = S_FLASH_BASE + 0x04u
        private val S_REG_SR: UInt = S_FLASH_BASE + 0x0Cu
        private val S_REG_CR: UInt = S_FLASH_BASE + 0x10u
        private val S_REG_OPTCR: UInt = S_FLASH_BASE + 0x14u
        private const val S_CR_PG: UInt = 0x00000001u
        private const val S_CR_SER: UInt = 0x00000002u
        private const val S_CR_MER: UInt = 0x00000004u
        private const val S_CR_SNB_SHIFT: Int = 3
        private const val S_CR_SNB_MASK: UInt = 0x000000F8u
        private const val S_CR_STRT: UInt = 0x00010000u
        private const val S_CR_PSIZE_X32: UInt = 0x00000200u
        private const val S_CR_LOCK: UInt = 0x80000000u
        private const val S_SR_BSY: UInt = 0x00010000u
        private const val S_SR_ERROR_MASK: UInt = 0x000000F2u
        private const val S_PROGRAM_CHUNK_BYTES: Int = 0x400

        private const val G_FLASH_BASE: UInt = 0x40022000u
        private val G_REG_KEYR: UInt = G_FLASH_BASE + 0x08u
        private val G_REG_SR: UInt = G_FLASH_BASE + 0x10u
        private val G_REG_CR: UInt = G_FLASH_BASE + 0x14u
        private val G_REG_OPTR: UInt = G_FLASH_BASE + 0x20u
        private const val G_CR_PG: UInt = 0x00000001u
        private const val G_CR_PER: UInt = 0x00000002u
        private const val G_CR_MER1: UInt = 0x00000004u
        private const val G_CR_PNB_SHIFT: Int = 3
        private const val G_CR_G0_PNB_MASK: UInt = 0x00001FF8u
        private const val G_CR_G4_PNB_MASK: UInt = 0x00003FF8u
        private const val G_CR_MER2: UInt = 0x00008000u
        private const val G_CR_STRT: UInt = 0x00010000u
        private const val G_CR_LOCK: UInt = 0x80000000u
        private const val G_SR_EOP: UInt = 0x00000001u
        private const val G_SR_ERROR_MASK: UInt = 0x000003FAu
        private const val G_SR_BSY: UInt = 0x00010000u
        private const val G_PROGRAM_CHUNK_BYTES: Int = 0x400

        private const val L_FLASH_BASE: UInt = 0x40023C00u
        private val L_REG_PECR: UInt = L_FLASH_BASE + 0x04u
        private val L_REG_PEKEYR: UInt = L_FLASH_BASE + 0x0Cu
        private val L_REG_PRGKEYR: UInt = L_FLASH_BASE + 0x10u
        private val L_REG_SR: UInt = L_FLASH_BASE + 0x18u
        private val L_REG_OBR: UInt = L_FLASH_BASE + 0x1Cu

        private const val L_PEKEY1: UInt = 0x89ABCDEFu
        private const val L_PEKEY2: UInt = 0x02030405u
        private const val L_PRGKEY1: UInt = 0x8C9DAEBFu
        private const val L_PRGKEY2: UInt = 0x13141516u

        private const val L_PECR_PELOCK: UInt = 0x00000001u
        private const val L_PECR_PRGLOCK: UInt = 0x00000002u
        private const val L_PECR_PROG: UInt = 0x00000008u
        private const val L_PECR_ERASE: UInt = 0x00000200u
        private val L_PECR_LOCK_MASK: UInt = L_PECR_PELOCK or L_PECR_PRGLOCK

        private const val L_SR_BSY: UInt = 0x00000001u
        private const val L_SR_EOP: UInt = 0x00000002u
        private const val L_SR_WRPERR: UInt = 0x00000100u
        private const val L_SR_PGAERR: UInt = 0x00000200u
        private const val L_SR_SIZERR: UInt = 0x00000400u
        private const val L_SR_OPTVERR: UInt = 0x00000800u
        private const val L_SR_RDERR: UInt = 0x00002000u
        private const val L_SR_NOTZEROERR: UInt = 0x00010000u
        private const val L_SR_FWWERR: UInt = 0x00020000u
        private val L_SR_ERROR_MASK: UInt =
            L_SR_WRPERR or L_SR_PGAERR or L_SR_SIZERR or L_SR_OPTVERR or L_SR_RDERR or L_SR_NOTZEROERR or L_SR_FWWERR
        private const val L_PROGRAM_CHUNK_BYTES: Int = 0x400

        private const val OBR_RDPRT: UInt = 0x00000002u
    }
}
