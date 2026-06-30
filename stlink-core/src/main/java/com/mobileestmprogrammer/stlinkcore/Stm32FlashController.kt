package com.mobileestmprogrammer.stlinkcore

/**
 * Embedded flash controller driver for STM32F0/F1/F3, which share the same FLASH
 * peripheral register layout (base 0x40022000). Erase is done entirely via 32-bit
 * register writes over SWD, so it needs no SRAM loader.
 *
 * NOT compatible with F2/F4/F7 (sector model, different base/keys) or L0/L1/G0/G4.
 * Use [isSupported] before constructing for a given family.
 */
class Stm32FlashController(
    private val client: StlinkProbeClient,
) {
    fun isLocked(): Boolean = (client.readDebug32(REG_CR).value and CR_LOCK) != 0u

    fun unlock() {
        if (!isLocked()) return
        client.writeDebug32(REG_KEYR, KEY1)
        client.writeDebug32(REG_KEYR, KEY2)
        if (isLocked()) {
            throw StlinkProtocolException("FLASH unlock failed: CR.LOCK still set")
        }
    }

    fun lock() {
        val cr = client.readDebug32(REG_CR).value
        client.writeDebug32(REG_CR, cr or CR_LOCK)
    }

    /** Erase the single flash page that contains [pageAddress]. Destructive. */
    fun erasePage(pageAddress: UInt) {
        unlock()
        waitNotBusy()
        client.writeDebug32(REG_CR, CR_PER)
        client.writeDebug32(REG_AR, pageAddress)
        client.writeDebug32(REG_CR, CR_PER or CR_STRT)
        waitNotBusy()
        checkAndClearStatus("erasePage(0x${pageAddress.toString(16).uppercase()})")
        client.writeDebug32(REG_CR, 0u)
    }

    /** Erase the entire main flash memory. Destructive. */
    fun massErase() {
        unlock()
        waitNotBusy()
        client.writeDebug32(REG_CR, CR_MER)
        client.writeDebug32(REG_CR, CR_MER or CR_STRT)
        waitNotBusy(timeoutMillis = 30000)
        checkAndClearStatus("massErase")
        client.writeDebug32(REG_CR, 0u)
    }

    fun readStatusRegister(): UInt = client.readDebug32(REG_SR).value

    fun readControlRegister(): UInt = client.readDebug32(REG_CR).value

    fun readOptionByteRegister(): UInt = client.readDebug32(REG_OBR).value

    private fun waitNotBusy(timeoutMillis: Long = 5000) {
        val deadline = System.currentTimeMillis() + timeoutMillis
        while (true) {
            val sr = client.readDebug32(REG_SR).value
            if (sr and SR_BSY == 0u) return
            if (System.currentTimeMillis() > deadline) {
                throw StlinkProtocolException("FLASH busy timeout after ${timeoutMillis}ms (SR=0x${sr.toString(16).uppercase()})")
            }
        }
    }

    private fun checkAndClearStatus(operation: String) {
        val sr = client.readDebug32(REG_SR).value
        val errors = sr and (SR_PGERR or SR_WRPRTERR)
        // Write 1 to clear sticky EOP/error flags.
        client.writeDebug32(REG_SR, SR_EOP or SR_PGERR or SR_WRPRTERR)
        if (errors != 0u) {
            val what = buildString {
                if (sr and SR_WRPRTERR != 0u) append("WRPRTERR ")
                if (sr and SR_PGERR != 0u) append("PGERR ")
            }.trim()
            throw StlinkProtocolException("$operation failed: $what (SR=0x${sr.toString(16).uppercase()})")
        }
    }

    companion object {
        fun isSupported(family: Stm32Family): Boolean =
            family == Stm32Family.F0 || family == Stm32Family.F1 || family == Stm32Family.F3

        private const val FLASH_BASE: UInt = 0x40022000u
        private val REG_KEYR: UInt = FLASH_BASE + 0x04u
        private val REG_SR: UInt = FLASH_BASE + 0x0Cu
        private val REG_CR: UInt = FLASH_BASE + 0x10u
        private val REG_AR: UInt = FLASH_BASE + 0x14u
        private val REG_OBR: UInt = FLASH_BASE + 0x1Cu

        private const val KEY1: UInt = 0x45670123u
        private const val KEY2: UInt = 0xCDEF89ABu

        private const val CR_PG: UInt = 0x01u
        private const val CR_PER: UInt = 0x02u
        private const val CR_MER: UInt = 0x04u
        private const val CR_STRT: UInt = 0x40u
        private const val CR_LOCK: UInt = 0x80u

        private const val SR_BSY: UInt = 0x01u
        private const val SR_PGERR: UInt = 0x04u
        private const val SR_WRPRTERR: UInt = 0x10u
        private const val SR_EOP: UInt = 0x20u
    }
}
