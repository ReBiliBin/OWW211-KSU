package com.oww.jailbreak.phone.adb

import android.content.Context
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import io.github.muntashirakon.adb.AdbConnection
import io.github.muntashirakon.adb.AdbStream
import java.io.Closeable
import java.io.InputStream
import java.util.concurrent.TimeUnit

/**
 * 手机侧的 ADB 会话：USB（OTG）或 TCP 二选一。
 *
 * 协议实现来自 vendor 的 LibADB（Apache-2.0），USB 传输是本项目补的。
 */
class PhoneAdb(private val ctx: Context) {

    private var conn: AdbConnection? = null
    private var transport: Closeable? = null

    val connected: Boolean get() = runCatching { conn?.isConnected == true }.getOrDefault(false)

    /** USB OTG 连接；返回 null 表示设备上没有 ADB 接口。 */
    fun connectUsb(manager: UsbManager, device: UsbDevice, timeoutSec: Long = 20): Boolean {
        close()
        val usb = UsbAdbTransport.open(manager, device) ?: return false
        transport = usb
        val keys = AdbKeys.loadOrCreate(ctx)
        val c = AdbConnection(
            "usb", 0, keys, Build.VERSION.SDK_INT, usb.input, usb.output, usb,
        )
        conn = c
        return runCatching { c.connect(timeoutSec, TimeUnit.SECONDS, false) }.getOrDefault(false)
    }

    fun connectTcp(host: String, port: Int, timeoutSec: Long = 20): Boolean {
        close()
        val keys = AdbKeys.loadOrCreate(ctx)
        val c = AdbConnection(host, port, keys, Build.VERSION.SDK_INT)
        conn = c
        return runCatching { c.connect(timeoutSec, TimeUnit.SECONDS, false) }.getOrDefault(false)
    }

    /** 再试一次认证（手表上点了「允许」之后调用）。 */
    fun retryConnect(timeoutSec: Long = 20): Boolean {
        val c = conn ?: return false
        return runCatching { c.connect(timeoutSec, TimeUnit.SECONDS, true) }.getOrDefault(false)
    }

    fun close() {
        runCatching { conn?.close() }
        conn = null
        runCatching { transport?.close() }
        transport = null
    }

    /** 执行一条 shell 命令并返回完整输出。 */
    fun shell(cmd: String): String {
        val c = conn ?: return ""
        val stream: AdbStream = c.open("shell:$cmd")
        return stream.use { s ->
            s.openInputStream().use { input -> input.readBytes().toString(Charsets.UTF_8) }
        }
    }

    /** 把本地流写到手表上的路径（用 shell cat，避免额外实现 sync 协议）。 */
    fun push(input: InputStream, remotePath: String): Boolean {
        val c = conn ?: return false
        c.open("shell:cat > $remotePath").use { stream ->
            stream.openOutputStream().use { out ->
                input.copyTo(out, 32 * 1024)
            }
        }
        return true
    }

    fun pushAsset(assetName: String, remotePath: String): Boolean = ctx.assets.open(assetName).use { push(it, remotePath) }

    fun isRoot(): Boolean = shell("id -u").trim() == "0"
}
