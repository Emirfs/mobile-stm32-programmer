package com.mobileestmprogrammer.stlinkcore

interface StlinkTransport : AutoCloseable {
    val descriptor: ProbeDescriptor

    fun write(bytes: ByteArray, timeoutMillis: Int)

    fun read(maxLength: Int, timeoutMillis: Int): ByteArray

    fun transact(command: ByteArray, responseLength: Int, timeoutMillis: Int): ByteArray {
        write(command, timeoutMillis)
        return if (responseLength == 0) ByteArray(0) else read(responseLength, timeoutMillis)
    }
}

class StlinkProtocolException(message: String) : RuntimeException(message)
