package com.oww.jailbreak.phone.adb

import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/**
 * 把 Android USB 主机的 bulk 端点包装成 adb 需要的字节流。
 *
 * 手表（以及所有开启 USB 调试的 Android 设备）会暴露一个 class=0xFF
 * subclass=0x42 protocol=0x01 的接口，两个 bulk 端点就是 adb 通道。
 */
class UsbAdbTransport private constructor(
    private val usb: UsbDeviceConnection,
    private val iface: UsbInterface,
    private val epIn: UsbEndpoint,
    private val epOut: UsbEndpoint,
) : Closeable {

    val input: InputStream = object : InputStream() {
        private val buf = ByteArray(1)
        override fun read(): Int {
            val n = read(buf, 0, 1)
            return if (n <= 0) -1 else buf[0].toInt() and 0xFF
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len <= 0) return 0
            val tmp = ByteArray(minOf(len, 16 * 1024))
            val n = usb.bulkTransfer(epIn, tmp, tmp.size, READ_TIMEOUT_MS)
            if (n <= 0) return -1
            System.arraycopy(tmp, 0, b, off, n)
            return n
        }
    }

    val output: OutputStream = object : OutputStream() {
        override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)

        override fun write(b: ByteArray, off: Int, len: Int) {
            var sent = 0
            while (sent < len) {
                val chunk = minOf(len - sent, 16 * 1024)
                val n = usb.bulkTransfer(epOut, b.copyOfRange(off + sent, off + sent + chunk), chunk, WRITE_TIMEOUT_MS)
                if (n <= 0) throw IOException("usb bulk write failed: $n")
                sent += n
            }
        }

        override fun flush() = Unit
    }

    override fun close() {
        runCatching { usb.releaseInterface(iface) }
        runCatching { usb.close() }
    }

    companion object {
        private const val READ_TIMEOUT_MS = 5_000
        private const val WRITE_TIMEOUT_MS = 5_000

        /** 找出手表上的 ADB 接口。 */
        fun findAdbInterface(device: UsbDevice): Pair<UsbInterface, UsbEndpoint>? {
            for (i in 0 until device.interfaceCount) {
                val itf = device.getInterface(i)
                if (itf.interfaceClass != 0xFF || itf.interfaceSubclass != 0x42 || itf.interfaceProtocol != 0x01) {
                    continue
                }
                var inEp: UsbEndpoint? = null
                var outEp: UsbEndpoint? = null
                for (e in 0 until itf.endpointCount) {
                    val ep = itf.getEndpoint(e)
                    if (ep.type != UsbConstants.USB_ENDPOINT_XFER_BULK) continue
                    if (ep.direction == UsbConstants.USB_DIR_IN) inEp = ep else outEp = ep
                }
                if (inEp != null && outEp != null) return itf to inEp
            }
            return null
        }

        fun open(manager: UsbManager, device: UsbDevice): UsbAdbTransport? {
            val found = findAdbInterface(device) ?: return null
            val (iface, _) = found
            var inEp: UsbEndpoint? = null
            var outEp: UsbEndpoint? = null
            for (e in 0 until iface.endpointCount) {
                val ep = iface.getEndpoint(e)
                if (ep.type != UsbConstants.USB_ENDPOINT_XFER_BULK) continue
                if (ep.direction == UsbConstants.USB_DIR_IN) inEp = ep else outEp = ep
            }
            val connection = manager.openDevice(device) ?: return null
            if (!connection.claimInterface(iface, true)) {
                connection.close()
                return null
            }
            return UsbAdbTransport(connection, iface, inEp!!, outEp!!)
        }
    }
}
