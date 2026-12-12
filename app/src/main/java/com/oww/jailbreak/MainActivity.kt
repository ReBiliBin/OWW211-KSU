package com.oww.jailbreak

import android.app.Activity
import android.os.Bundle
import android.view.Gravity
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.oww.jailbreak.ksu.KsuAssets
import com.oww.jailbreak.ksu.KsuJailbreak
import com.oww.jailbreak.ksu.KsuStatusRepo
import com.oww.jailbreak.root.RootBridge
import com.oww.jailbreak.root.Shell
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 极简越狱界面：一个状态行、三个按钮、一个日志区。
 * 刻意不用 Compose / 不用前台 Service —— 手表只有 860MB RAM，
 * 喷写和 insmod 阶段任何多余的内存占用都可能把链路压崩。
 */
class MainActivity : Activity() {

    private val scope = MainScope()
    private val log = StringBuilder()

    private lateinit var statusView: TextView
    private lateinit var logView: TextView
    private lateinit var logScroll: ScrollView
    private lateinit var jailbreakButton: Button
    private lateinit var managerButton: Button
    private lateinit var unloadButton: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        Shell.init(this)
        buildUi()
        // 每次启动清空日志文件，并把全局日志接到界面（实时刷，和电脑端一样）
        runCatching { java.io.File(filesDir, "jailbreak.log").writeText("") }
        JbLog.setSink { line -> runOnUiThread { appendLog(line) } }
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            runCatching { requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1) }
        }
        refresh()
        // 调试入口：am start -n com.oww.jailbreak/.MainActivity --ez autostart true
        // 正常点击按钮的行为不受影响。
        if (intent?.getBooleanExtra("autostart", false) == true) {
            statusView.postDelayed({ runCatching { startJailbreak() } }, 1_500)
        }
    }

    override fun onDestroy() {
        JbLog.setSink(null)
        scope.cancel()
        super.onDestroy()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(8))
            setBackgroundColor(0xFFF7F7F7.toInt())
        }

        // 隐藏入口：点大标题进关于页
        val header = TextView(this).apply {
            text = "OWW 越狱"
            textSize = 20f
            setTextColor(0xFF111111.toInt())
            setPadding(0, 0, 0, dp(8))
            setOnClickListener {
                startActivity(android.content.Intent(this@MainActivity, AboutActivity::class.java))
            }
        }
        root.addView(header, LinearLayout.LayoutParams(-1, -2))

        statusView = TextView(this).apply {
            textSize = 13f
            setTextColor(0xFF111111.toInt())
            setBackgroundColor(0xFFE8F5E9.toInt())
            setPadding(dp(10), dp(8), dp(10), dp(8))
            text = "正在检测…"
        }
        root.addView(statusView, LinearLayout.LayoutParams(-1, -2))

        jailbreakButton = Button(this).apply { text = "一键越狱" }
        jailbreakButton.setOnClickListener { startJailbreak() }
        root.addView(jailbreakButton, LinearLayout.LayoutParams(-1, dp(44)).apply { topMargin = dp(8) })

        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        managerButton = Button(this).apply {
            text = "打开 KernelSU"
            isEnabled = false
            setOnClickListener { scope.launch { openManagerSafely() } }
        }
        unloadButton = Button(this).apply {
            text = "重启手表"
            setOnClickListener { rebootDevice() }
        }
        row.addView(managerButton, LinearLayout.LayoutParams(0, dp(40), 1f))
        row.addView(unloadButton, LinearLayout.LayoutParams(0, dp(40), 1f))
        root.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })

        logView = TextView(this).apply {
            textSize = 10f
            setTextColor(0xFF333333.toInt())
            gravity = Gravity.START
        }
        logScroll = ScrollView(this).apply { addView(logView) }
        root.addView(logScroll, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(6) })

        setContentView(root)
        val version = runCatching {
            packageManager.getPackageInfo(packageName, 0).versionName
        }.getOrDefault("")
        appendLog("OWW 越狱 v$version")
    }

    private fun appendLog(line: String) {
        log.append(line).append('\n')
        if (log.length > 20000) log.delete(0, log.length - 20000)
        logView.text = log
        // 每次写都 fsync：设备 panic 时脏页会丢，日志尾部必须可靠落盘
        runCatching {
            java.io.FileOutputStream(java.io.File(filesDir, "jailbreak.log"), true).use { fos ->
                fos.write((line + "\n").toByteArray())
                fos.flush()
                fos.fd.sync()
            }
        }
        // 自动滚到底：日志是流式的，用户不需要手动追
        logScroll.post { logScroll.fullScroll(ScrollView.FOCUS_DOWN) }
    }

    private fun setStatus(text: String, ok: Boolean) {
        statusView.text = text
        statusView.setBackgroundColor(if (ok) 0xFFE8F5E9.toInt() else 0xFFFFEBEE.toInt())
    }

    private fun refresh() {
        scope.launch {
            val ksu = withContext(Dispatchers.IO) {
                runCatching { KsuStatusRepo.refresh(this@MainActivity) }.getOrNull()
            }
            val shizukuRunning = runCatching { Shell.available() }.getOrDefault(false)
            val shizukuGranted = runCatching { Shell.hasPermission() }.getOrDefault(false)
            val managerInstalled = ksu?.managerInstalled == true

            managerButton.isEnabled = managerInstalled
            val text = buildString {
                append(if (ksu?.jailbroken == true) "已越狱" else "未越狱")
                if (ksu?.moduleLoaded == true) append(" · 模块在位")
                if (ksu?.ksuVersion?.isNotEmpty() == true) append(" · KSU ").append(ksu.ksuVersion)
                append("\nShizuku: ")
                append(
                    when {
                        !shizukuRunning -> "未运行"
                        shizukuGranted -> "已授权"
                        else -> "未授权"
                    },
                )
                append(" · Manager: ").append(if (managerInstalled) "已安装" else "未安装")
                if (ksu?.err?.isNotEmpty() == true) append("\n").append(ksu.err)
            }
            setStatus(text, ksu?.jailbroken == true)
        }
    }

    private fun startJailbreak() {
        val shizukuRunning = runCatching { Shell.available() }.getOrDefault(false)
        val shizukuGranted = runCatching { Shell.hasPermission() }.getOrDefault(false)
        if (!shizukuGranted) {
            if (shizukuRunning) {
                Shell.requestPermission(4321)
                appendLog("已申请 Shizuku 授权；批准后再点一次")
            } else {
                appendLog("Shizuku 未运行：先把 Shizuku 起起来并授权本应用")
            }
            return
        }
        appendLog("引导方式：Shizuku")
        jailbreakButton.isEnabled = false
        // 前台服务：避免 App 在越狱过程中被 lmkd 杀掉（日志会停在某一步）
        JailbreakService.start(this)
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    KsuJailbreak.run(this@MainActivity) { p ->
                        runOnUiThread {
                            statusView.text = "(${p.step}/${p.total}) ${p.text}"
                            statusView.setBackgroundColor(0xFFFFF8E1.toInt())
                            appendLog("(${p.step}/${p.total}) ${p.text}")
                        }
                    }
                }
                appendLog(result.message)
                setStatus(if (result.ok) "越狱成功" else "越狱未完成", result.ok)
                // 成功后主动退出：这台表只有 860MB，而崩溃都发生在「加载成功之后」的窗口。
                // App 自己挂着前台服务 + 每秒轮询，是这个窗口里最大的内存噪音源。
                if (result.ok) {
                    appendLog("3 秒后自动退出，把内存让给系统…")
                    kotlinx.coroutines.delay(3_000)
                    JailbreakService.stop(this@MainActivity)
                    finishAndRemoveTask()
                }
            } catch (c: CancellationException) {
                throw c
            } catch (e: Exception) {
                appendLog("异常：" + (e.message ?: e.javaClass.simpleName))
            } finally {
                JailbreakService.stop(this@MainActivity)
                jailbreakButton.isEnabled = true
                refresh()
            }
        }
    }

    private suspend fun openManagerSafely() {
        val before = memAvailableMb()
        val cleanup = withContext(Dispatchers.IO) {
            runCatching {
                RootBridge.execFile(
                    "killall -q shizuku_server libshizuku.so 2>/dev/null; " +
                        
                        "sleep 1; " +
                        "sync; echo 3 > /proc/sys/vm/drop_caches 2>/dev/null; " +
                        "echo __FREE__\$(grep MemAvailable /proc/meminfo)",
                    8_000,
                )
            }.getOrNull()
        }
        appendLog("[manager] 清理: " + (cleanup?.out?.replace('\n', ' ') ?: "无响应"))
        val after = memAvailableMb()
        appendLog("[manager] 可用内存 ${before}MB → ${after}MB")
        if (after in 1..200) {
            appendLog("[manager] 内存仍然偏低（${after}MB），先别开 Manager；等几秒再点一次")
            return
        }
        // 让本进程退到后台、停掉前台服务，把优先级和内存让给 Manager
        JailbreakService.stop(this)
        openManager()
    }

    private fun memAvailableMb(): Long = runCatching {
        java.io.File("/proc/meminfo").readLines()
            .firstOrNull { it.startsWith("MemAvailable:") }
            ?.filter { it.isDigit() }?.toLong()?.div(1024)
    }.getOrNull() ?: 0L

    /**
     * 临时 root 的唯一安全退出方式是重启。
     * 不要调 `ksud unload`：卸载 LKM 时 KSU 会尝试停 zygote/重启服务，
     * 而 liblog 里的 dfroot 钩子还在，init 会直接崩（实测点一次卸载必重启）。
     */
    private fun rebootDevice() {
        appendLog("正在重启（临时 root 会随之消失）…")
        scope.launch {
            withContext(Dispatchers.IO) {
                runCatching { Shell.exec("su -c reboot", 10_000) }
                runCatching { Shell.exec("reboot", 10_000) }
            }
        }
    }

    private fun openManager() {
        runCatching {
            val intent = packageManager.getLaunchIntentForPackage(KsuAssets.MANAGER_PACKAGE) ?: return@runCatching
            intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(intent)
        }
    }
}
