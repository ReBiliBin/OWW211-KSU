package com.oww.jailbreak.phone.adb

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** ADB 协议常量与帧编解码。 */
object AdbProtocol {
    const val A_VERSION = 0x01000000
    const val A_MAXDATA = 256 * 1024

    const val A_CNXN = 0x4e584e43
    const val A_AUTH = 0x48545541
    const val A_OPEN = 0x4e45504f
    const val A_OKAY = 0x59414b4f
    const val A_CLSE = 0x45534c43
    const val A_WRTE = 0x45545257
    const val A_STLS = 0x534c5453

    const val AUTH_TOKEN = 1
    const val AUTH_SIGNATURE = 2
    const val AUTH_RSAPUBLICKEY = 3

    /** 24 字节头。 */
    fun header(command: Int, arg0: Int, arg1: Int, data: ByteArray): ByteArray {
        val check = data.fold(0) { acc, b -> acc + (b.toInt() and 0xFF) }
        val buf = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(command)
        buf.putInt(arg0)
        buf.putInt(arg1)
        buf.putInt(data.size)
        buf.putInt(check)
        buf.putInt(command.inv())
        return buf.array()
    }

    class Message(
        val command: Int,
        val arg0: Int,
        val arg1: Int,
        val payload: ByteArray,
    ) {
        val isOkay get() = command == A_OKAY
        val isWrite get() = command == A_WRTE
        val isClose get() = command == A_CLSE
    }

    fun parseHeader(bytes: ByteArray): Message {
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val command = buf.int
        val arg0 = buf.int
        val arg1 = buf.int
        @Suppress("UNUSED_VARIABLE") val length = buf.int
        @Suppress("UNUSED_VARIABLE") val check = buf.int
        val magic = buf.int
        require(magic == command.inv()) { "bad adb magic" }
        return Message(command, arg0, arg1, ByteArray(0))
    }
}
