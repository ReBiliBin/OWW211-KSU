package com.oww.jailbreak.phone

import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.oww.jailbreak.phone.adb.PhoneAdb

class MainActivity : Activity() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var adb: PhoneAdb
    private lateinit var status: TextView
    private lateinit var logView: TextView

    private var pendingDevice: UsbDevice? = null

    private val usbReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            when (intent.action) {
                ACTION_USB_PERMISSION -> {
                    val device = intent.getParcelableExtra<UsbDevice>(UsbManager.EXTRA_DEVICE)
                    if (intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false) && device != null) {
                        doConnectUsb(device)
                    } else {
                        log("USB 权限被拒绝")
                    }
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        adb = PhoneAdb(this)
        buildUi()
        runCatching { registerReceiver(usbReceiver, IntentFilter(ACTION_USB_PERMISSION)) }
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(usbReceiver) }
        adb.close()
        scope.cancel()
        super.onDestroy()
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 32, 32, 32)
        }
        status = TextView(this).apply {
            text = "未连接"
            textSize = 16f
        }
        root.addView(status)
        root.addView(button("连接 USB（OTG 线接手表）") { connectUsb() })
        root.addView(button("连接 WiFi（手表需开启 TCP adb）") { askTcp() })
        root.addView(button("一键越狱") { scope.launch { runJailbreak() } })
        root.addView(button("断开") { adb.close(); updateStatus() })
        logView = TextView(this).apply { textSize = 12f; setTextIsSelectable(true) }
        root.addView(ScrollView(this).apply {
            addView(logView, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f)
        })
        setContentView(ScrollView(this).apply { addView(root) })
    }

    private fun button(text: String, onClick: () -> Unit): Button =
        Button(this).apply {
            this.text = text
            setOnClickListener { onClick() }
        }

    private fun log(line: String) {
        status.post {
            logView.append(line + "\n")
            (logView.parent?.parent as? ScrollView)?.fullScroll(ScrollView.FOCUS_DOWN)
        }
    }

    private fun updateStatus() {
        status.text = if (adb.connected) "已连接" else "未连接"
    }

    private fun connectUsb() {
        val manager = getSystemService(Context.USB_SERVICE) as UsbManager
        val device = manager.deviceList.values.firstOrNull { UsbTransportFinder.hasAdb(it) }
        if (device == null) {
            log("没找到手表：请用 OTG 线连接手表，并在手表上打开「USB 调试」")
            return
        }
        pendingDevice = device
        if (manager.hasPermission(device)) {
            doConnectUsb(device)
        } else {
            val flags = PendingIntent.FLAG_IMMUTABLE
            val pi = PendingIntent.getBroadcast(this, 0, Intent(ACTION_USB_PERMISSION).setPackage(packageName), flags)
            manager.requestPermission(device, pi)
        }
    }

    private fun doConnectUsb(device: UsbDevice) {
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                (getSystemService(Context.USB_SERVICE) as UsbManager).let { m ->
                    adb.connectUsb(m, device)
                }
            }
            log(if (ok) "USB 连接成功" else "USB 认证失败：如果手表弹了「允许 USB 调试」，点允许后重新点连接")
            if (ok) probe()
            updateStatus()
        }
    }

    private fun askTcp() {
        val input = EditText(this).apply {
            hint = "192.168.1.92:5555"
            inputType = InputType.TYPE_CLASS_TEXT
        }
        android.app.AlertDialog.Builder(this)
            .setTitle("手表地址")
            .setView(input)
            .setPositiveButton("连接") { _, _ ->
                val text = input.text.toString().trim()
                val host = text.substringBeforeLast(':', text)
                val port = text.substringAfterLast(':', "5555").toIntOrNull() ?: 5555
                scope.launch {
                    val ok = withContext(Dispatchers.IO) { adb.connectTcp(host, port) }
                    log(if (ok) "WiFi 连接成功" else "WiFi 连接失败（第一次需要在手表上允许 USB 调试）")
                    if (ok) probe()
                    updateStatus()
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private suspend fun probe() {
        val out = withContext(Dispatchers.IO) { adb.shell("getprop ro.product.model; uname -r; id -u") }
        log("设备信息：\n$out")
    }

    private suspend fun runJailbreak() {
        if (!adb.connected) {
            log("先连接手表")
            return
        }
        val flow = com.oww.jailbreak.phone.JailbreakFlow(this, adb) { line -> log(line) }
        withContext(Dispatchers.IO) { flow.run() }
    }

    companion object {
        private const val ACTION_USB_PERMISSION = "com.oww.jailbreak.phone.USB_PERMISSION"
    }
}

/** 判断某个 USB 设备是否暴露了 ADB 接口。 */
object UsbTransportFinder {
    fun hasAdb(device: UsbDevice): Boolean {
        for (i in 0 until device.interfaceCount) {
            val itf = device.getInterface(i)
            if (itf.interfaceClass == 0xFF && itf.interfaceSubclass == 0x42 && itf.interfaceProtocol == 0x01) return true
        }
        return false
    }
}
