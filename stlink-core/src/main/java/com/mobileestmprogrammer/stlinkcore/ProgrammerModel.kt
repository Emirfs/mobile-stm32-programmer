package com.mobileestmprogrammer.stlinkcore

data class TargetConnectionRequest(
    val connectUnderReset: Boolean,
    val swdFrequencyKhz: Int,
)

data class TargetIdentity(
    val coreId: UInt,
    val debugId: UInt?,
    val targetVoltageMillivolts: Int?,
)

data class FlashRange(
    val address: UInt,
    val bytes: ByteArray,
) {
    init {
        require(bytes.isNotEmpty()) { "Flash range must not be empty" }
    }

    val endAddress: UInt get() = address + bytes.size.toUInt()
}

data class ProgramResult(
    val bytesWritten: Int,
    val verified: Boolean,
)

interface Stm32Programmer {
    fun connect(request: TargetConnectionRequest): TargetIdentity
    fun massErase()
    fun write(range: FlashRange)
    fun read(address: UInt, length: Int): ByteArray
    fun reset(runAfterReset: Boolean)
}
