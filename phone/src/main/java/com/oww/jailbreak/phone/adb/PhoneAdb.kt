package com.oww.jailbreak.phone.adb

import android.content.Context
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import io.github.muntashirakon.adb.AbsAdbConnectionManager
import io.github.muntashirakon.adb.AdbConnection
import io.github.muntashirakon.adb.AdbStream
import java.io.Closeable
import java.io.InputStream
import java.security.PrivateKey
import java.security.cert.Certificate

/**
 * 手机侧的 ADB 会话：USB（OTG）或 WiFi/配对。
 *
 * 协议来自 vendor 的 LibADB（Apache-2.0）；USB 传输是本项目补的。
 */
class PhoneAdb(private val ctx: Context) {

    /** LibADB 的连接管理器：负责 TCP 连接、无线调试配对、shell 流。 */
    private class Manager(ctx: Context) : AbsAdbConnectionManager() {
        private val keys = AdbKeys.loadOrCreate(ctx)

        init {
            setApi(Build.VERSION.SDK_INT)
        }

        override fun getPrivateKey(): PrivateKey = keys.privateKey

        override fun getCertificate(): Certificate = keys.certificate

        override fun getDeviceName(): String = "OWW-Jailbreak"
    }

    private val manager = Manager(ctx)

    private var usbConn: AdbConnection? = null
    private var usbTransport: Closeable? = null

    val connected: Boolean
        get() = usbConn != null || runCatching { manager.isConnected }.getOrDefault(false)

    /** 无线调试：配对（首次需要）。 */
    fun pair(host: String, port: Int, code: String): Boolean =
        runCatching { manager.pair(host, port, code) }.getOrDefault(false)

    /** 无线连接（配对之后，端口用手表主界面显示的那个）。 */
    fun connectTcp(host: String, port: Int): Boolean =
        runCatching { manager.connect(host, port) }.getOrDefault(false)

    /** USB OTG 连接。 */
    fun connectUsb(usbManager: UsbManager, device: UsbDevice): Boolean {
        closeUsb()
        val transport = UsbAdbTransport.open(usbManager, device) ?: return false
        usbTransport = transport
        val keys = AdbKeys.loadOrCreate(ctx)
        val c = AdbConnection("usb", 0, keys, Build.VERSION.SDK_INT, transport.input, transport.output, transport)
        usbConn = c
        return runCatching { c.connect(20, java.util.concurrent.TimeUnit.SECONDS, false) }.getOrDefault(false)
    }

    fun close() {
        closeUsb()
        runCatching { manager.disconnect() }
    }

    private fun closeUsb() {
        runCatching { usbConn?.close() }
        usbConn = null
        runCatching { usbTransport?.close() }
        usbTransport = null
    }

    /** 执行 shell 命令并返回输出。 */
    fun shell(cmd: String): String {
        val c = usbConn
        if (c != null) {
            c.open("shell:$cmd").use { s: AdbStream ->
                return s.openInputStream().use { it.readBytes().toString(Charsets.UTF_8) }
            }
        }
        val s = manager.openStream("shell:$cmd")
        return s.use { it.openInputStream().use { input -> input.readBytes().toString(Charsets.UTF_8) } }
    }

    /** 推送数据到手表路径。 */
    fun push(input: InputStream, remotePath: String): Boolean {
        val c = usbConn
        if (c != null) {
            c.open("shell:cat > $remotePath").use { s ->
                s.openOutputStream().use { out -> input.copyTo(out, 32 * 1024) }
            }
            return true
        }
        val s = manager.openStream("shell:cat > $remotePath")
        s.use { st ->
            st.openOutputStream().use { out -> input.copyTo(out, 32 * 1024) }
        }
        return true
    }

    fun pushAsset(assetName: String, remotePath: String): Boolean =
        ctx.assets.open(assetName).use { push(it, remotePath) }
}
