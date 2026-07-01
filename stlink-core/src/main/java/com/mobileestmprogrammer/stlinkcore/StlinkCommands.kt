package com.mobileestmprogrammer.stlinkcore

object StlinkCommands {
    const val COMMAND_SIZE = 16

    const val GET_VERSION = 0xF1
    const val DEBUG_COMMAND = 0xF2
    const val DFU_COMMAND = 0xF3
    const val GET_CURRENT_MODE = 0xF5
    const val GET_TARGET_VOLTAGE = 0xF7
    const val GET_VERSION_APIV3 = 0xFB

    const val DFU_EXIT = 0x07

    const val DEBUG_READMEM_32BIT = 0x07
    const val DEBUG_WRITEMEM_32BIT = 0x08
    const val DEBUG_READMEM_8BIT = 0x0C
    const val DEBUG_WRITEMEM_8BIT = 0x0D

    const val DEBUG_APIV1_RESETSYS = 0x03
    const val DEBUG_APIV2_ENTER = 0x30
    const val DEBUG_APIV2_READ_IDCODES = 0x31
    const val DEBUG_APIV2_WRITEDEBUGREG = 0x35
    const val DEBUG_APIV2_RESETSYS = 0x32
    const val DEBUG_APIV2_READREG = 0x33
    const val DEBUG_APIV2_WRITEREG = 0x34
    const val DEBUG_APIV2_READDEBUGREG = 0x36
    const val DEBUG_APIV2_GETLASTRWSTATUS = 0x3B
    const val DEBUG_APIV2_SWD_SET_FREQ = 0x43
    const val DEBUG_APIV2_DRIVE_NRST = 0x3C
    const val DRIVE_NRST_LOW = 0x00
    const val DRIVE_NRST_HIGH = 0x01
    const val DEBUG_ENTER_SWD = 0xA3

    const val DEBUG_ERR_OK = 0x80

    fun singleByte(command: Int): ByteArray = ByteArray(COMMAND_SIZE).also { buffer ->
        buffer[0] = command.toByte()
    }

    fun command(vararg bytes: Int): ByteArray = ByteArray(COMMAND_SIZE).also { buffer ->
        bytes.forEachIndexed { index, value ->
            buffer[index] = value.toByte()
        }
    }

    fun debugCommand(vararg bytes: Int): ByteArray = ByteArray(COMMAND_SIZE).also { buffer ->
        buffer[0] = DEBUG_COMMAND.toByte()
        bytes.forEachIndexed { index, value ->
            buffer[index + 1] = value.toByte()
        }
    }
}

data class StlinkVersion(
    val stlinkVersion: Int,
    val jtagVersion: Int,
    val swimVersion: Int,
    val vendorId: Int,
    val productId: Int,
    val raw: ByteArray,
    val jtagApi: JtagApi,
) {
    override fun toString(): String =
        "ST-LINK/V$stlinkVersion JTAG=$jtagVersion SWIM=$swimVersion API=$jtagApi VID=0x${vendorId.hex4()} PID=0x${productId.hex4()} raw=${raw.toHex()}"
}

enum class JtagApi {
    V1,
    V2,
    V3,
}

data class CoreIdResult(
    val coreId: UInt,
    val raw: ByteArray,
) {
    override fun toString(): String =
        "coreId=0x${coreId.toString(16).uppercase().padStart(8, '0')} raw=${raw.toHex()}"
}

data class DebugRead32(
    val address: UInt,
    val value: UInt,
    val raw: ByteArray,
) {
    override fun toString(): String =
        "addr=0x${address.toString(16).uppercase().padStart(8, '0')} value=0x${value.toString(16).uppercase().padStart(8, '0')} raw=${raw.toHex()}"
}

data class Stm32DebugId(
    val address: UInt,
    val rawIdCode: UInt,
) {
    val deviceId: UInt = rawIdCode and 0x0FFFu
    val revisionId: UInt = (rawIdCode shr 16) and 0xFFFFu

    override fun toString(): String =
        "addr=0x${address.toString(16).uppercase().padStart(8, '0')} raw=0x${rawIdCode.toString(16).uppercase().padStart(8, '0')} deviceId=0x${deviceId.toString(16).uppercase().padStart(3, '0')} revisionId=0x${revisionId.toString(16).uppercase().padStart(4, '0')}"
}



data class StlinkMode(
    val code: Int,
    val raw: ByteArray,
) {
    val name: String = when (code) {
        0x00 -> "DFU"
        0x01 -> "MASS"
        0x02 -> "DEBUG"
        else -> "UNKNOWN"
    }

    override fun toString(): String = "$name(0x${code.toString(16).uppercase().padStart(2, '0')}) raw=${raw.toHex()}"
}

data class TargetVoltage(
    val millivolts: Int,
    val factor: UInt,
    val reading: UInt,
    val raw: ByteArray,
) {
    override fun toString(): String =
        "${millivolts}mV factor=0x${factor.toString(16).uppercase().padStart(8, '0')} reading=0x${reading.toString(16).uppercase().padStart(8, '0')} raw=${raw.toHex()}"
}



fun ByteArray.toHex(): String = joinToString(" ") { byte ->
    (byte.toInt() and 0xFF).toString(16).uppercase().padStart(2, '0')
}

private fun Int.hex4(): String = toString(16).uppercase().padStart(4, '0')
