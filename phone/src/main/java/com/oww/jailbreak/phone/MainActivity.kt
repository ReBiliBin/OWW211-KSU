package com.oww.jailbreak.phone

import android.app.Activity
import android.app.AlertDialog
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
import java.io.File

class MainActivity : Activity() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var adb: PhoneAdb
    private lateinit var status: TextView
    private lateinit var logView: TextView

    private val usbReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            if (intent.action != ACTION_USB_PERMISSION) return
            val device = intent.getParcelableExtra<UsbDevice>(UsbManager.EXTRA_DEVICE)
            val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
            if (granted && device != null) doConnectUsb(device) else log("USB 权限被拒绝")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        installCrashLogger()
        adb = PhoneAdb(this)
        buildUi()
        if (Build.VERSION.SDK_INT >= 33) {
            runCatching {
                registerReceiver(usbReceiver, IntentFilter(ACTION_USB_PERMISSION), Context.RECEIVER_NOT_EXPORTED)
            }
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            runCatching { registerReceiver(usbReceiver, IntentFilter(ACTION_USB_PERMISSION)) }
        }
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(usbReceiver) }
        adb.close()
        scope.cancel()
        super.onDestroy()
    }

    private fun installCrashLogger() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                File(filesDir, "crash.log").appendText(
                    "=== ${System.currentTimeMillis()} ${thread.name} ===\n" +
                        throwable.stackTraceToString() + "\n",
                )
            }
            previous?.uncaughtException(thread, throwable)
        }
        val text = runCatching { File(filesDir, "crash.log").takeIf { it.isFile }?.readText() }.getOrNull()
        if (!text.isNullOrBlank()) logViewFlag = text
    }

    private var logViewFlag: String? = null

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 60, 48, 32)
        }
        status = TextView(this).apply {
            text = "未连接"
            textSize = 20f
            setPadding(0, 0, 0, 24)
        }
        root.addView(status)
        root.addView(button("① 连接 USB（OTG 线）") { connectUsb() })
        root.addView(button("② 配对无线调试（首次）") { askPair() })
        root.addView(button("③ 连接无线（IP:端口）") { askConnect() })
        root.addView(button("④ 一键越狱") { safeLaunch { runJailbreak() } })
        root.addView(button("断开") { adb.close(); updateStatus() })

        logView = TextView(this).apply {
            textSize = 13f
            setTextIsSelectable(true)
            setPadding(0, 24, 0, 0)
        }
        val logScroll = ScrollView(this).apply {
            addView(logView)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f,
            )
        }
        root.addView(logScroll)
        setContentView(root)
        logViewFlag?.let { log("上次崩溃日志：\n" + it.takeLast(2000)) }
    }

    private fun button(text: String, onClick: () -> Unit) = Button(this).apply {
        this.text = text
        setOnClickListener { runCatching { onClick() }.onFailure { log("异常：${it.stackTraceToString().take(800)}") } }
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

    /** 所有挂起操作统一兜异常，避免协程崩溃直接杀掉进程。 */
    private fun safeLaunch(block: suspend () -> Unit) {
        scope.launch {
            try {
                block()
            } catch (t: Throwable) {
                log("出错了：${t.message ?: t.javaClass.simpleName}\n" + t.stackTraceToString().take(1200))
            } finally {
                updateStatus()
            }
        }
    }

    private fun connectUsb() {
        log("[usb] 点击了连接 USB")
        val manager = getSystemService(Context.USB_SERVICE) as UsbManager
        log("[usb] 设备数=" + manager.deviceList.size)
        val device = manager.deviceList.values.firstOrNull { UsbTransportFinder.hasAdb(it) }
        log("[usb] 找到 ADB 设备=" + (device != null))
        if (device == null) {
            log("没找到手表：用 OTG 线接好，并在手表开发者选项里打开 USB 调试")
            return
        }
        if (manager.hasPermission(device)) {
            doConnectUsb(device)
        } else {
            val pi = PendingIntent.getBroadcast(
                this, 0, Intent(ACTION_USB_PERMISSION).setPackage(packageName),
                PendingIntent.FLAG_IMMUTABLE,
            )
            manager.requestPermission(device, pi)
        }
    }

    private fun doConnectUsb(device: UsbDevice) = safeLaunch {
        val ok = withContext(Dispatchers.IO) {
            adb.connectUsb(getSystemService(Context.USB_SERVICE) as UsbManager, device)
        }
        log(if (ok) "USB 已连接" else "USB 认证失败：手表若弹窗请点允许，然后再点一次连接")
        if (ok) probe()
    }

    private fun askPair() {
        val host = field("手表 IP", "192.168.1.92")
        val port = field("配对端口（配对弹窗里的）", "")
        val code = field("配对码", "")
        val view = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(host); addView(port); addView(code)
        }
        AlertDialog.Builder(this)
            .setTitle("无线调试配对")
            .setView(view)
            .setPositiveButton("配对") { _, _ ->
                safeLaunch {
                    val ok = withContext(Dispatchers.IO) {
                        adb.pair(host.text.toString().trim(), port.text.toString().trim().toIntOrNull() ?: -1, code.text.toString().trim())
                    }
                    log(if (ok) "配对成功，接下来用主界面那个端口连接" else "配对失败：检查 IP / 配对端口 / 配对码，且弹窗别关")
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun askConnect() {
        val host = field("手表 IP", "192.168.1.92")
        val port = field("端口（无线调试主界面显示的）", "5555")
        val view = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(host); addView(port)
        }
        AlertDialog.Builder(this)
            .setTitle("连接无线")
            .setView(view)
            .setPositiveButton("连接") { _, _ ->
                safeLaunch {
                    val ok = withContext(Dispatchers.IO) {
                        adb.connectTcp(host.text.toString().trim(), port.text.toString().trim().toIntOrNull() ?: 5555)
                    }
                    log(if (ok) "已连接" else "连接失败：确认端口、同一个 WiFi、并在手表上允许过调试")
                    if (ok) probe()
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun field(hint: String, def: String) = EditText(this).apply {
        this.hint = hint
        setText(def)
        inputType = InputType.TYPE_CLASS_TEXT
    }

    private suspend fun probe() {
        val out = withContext(Dispatchers.IO) {
            runCatching { adb.shell("getprop ro.product.model; uname -r; id -u") }.getOrElse { "探测失败：$it" }
        }
        log("设备信息：\n$out")
    }

    private suspend fun runJailbreak() {
        if (!adb.connected) {
            log("先连接手表")
            return
        }
        val flow = JailbreakFlow(this, adb) { line -> log(line) }
        withContext(Dispatchers.IO) {
            runCatching { flow.run() }.onFailure { log("流程异常：${it.stackTraceToString().take(1200)}") }
        }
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
