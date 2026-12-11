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

/**
 * 隐藏的关于页：主页点大标题进入。
 * 只放开源组件声明、作者署名和免责说明，不做任何设备操作。
 */
class AboutActivity : Activity() {

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(10))
            setBackgroundColor(0xFFF7F7F7.toInt())
        }

        val title = TextView(this).apply {
            text = "关于"
            textSize = 20f
            setTextColor(0xFF111111.toInt())
        }
        root.addView(title)

        val body = TextView(this).apply {
            textSize = 11f
            setTextColor(0xFF333333.toInt())
            gravity = Gravity.START
            val vName = runCatching {
                packageManager.getPackageInfo(packageName, 0).versionName
            }.getOrNull() ?: "?"
            text = ABOUT
                .replace("__VERSION__", vName)
                .replace("__KSU__", KsuAssets.MANAGER_VERSION_CODE.toString())
                .replace(
                    "__AUTO__",
                    if (BuildConfig.AUTO_BUILD) {
                        "\n⚠ 自动构建版（非正式发布）\n" +
                            "组件取自上游最新 release，未经逐台验证，仅供测试。\n"
                    } else {
                        ""
                    },
                )
            setLineSpacing(0f, 1.15f)
            setPadding(0, dp(10), 0, dp(10))
            // GitHub 链接可点
            android.text.util.Linkify.addLinks(this, android.text.util.Linkify.WEB_URLS)
            movementMethod = android.text.method.LinkMovementMethod.getInstance()
        }
        val scroll = ScrollView(this).apply { addView(body) }
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        val back = Button(this).apply {
            text = "返回"
            setOnClickListener { finish() }
        }
        root.addView(back, LinearLayout.LayoutParams(-1, dp(40)))

        setContentView(root)
    }

    private companion object {
        val ABOUT = """
OWW 越狱 __VERSION__
__AUTO__
为 OPPO Watch 3 Pro（OWW211 / Android 11 / 5.4.134-00522）
在手表本机加载 KernelSU 临时 root。

作者
IceButBin With Gemini&Deepseek

内置 KernelSU
__KSU__（Manager 与内核模块版本一致）

项目主页
https://github.com/ReBiliBin/OWW211-KSU

开源组件声明
────────────────
• KernelSU / sKernelSU（GPL-3.0）
  kernelsu.ko 内核模块、ksud 用户态程序、
  KernelSU Manager 应用。
  https://github.com/tiann/KernelSU

• BusyBox（GPL-2.0）
  /data/adb/ksu/bin/busybox，提供 Shell 工具集。

• Shizuku API（Apache-2.0，RikkaApps）
  提供与 adb shell 等价的 uid2000 执行通道。
  https://github.com/RikkaApps/Shizuku-API

• HiddenApiBypass（Apache-2.0，LSPosed）
  用于 CVE 自举路径的相关 API 访问。
  https://github.com/LSPosed/AndroidHiddenApiBypass

• Kotlin / kotlinx.coroutines（Apache-2.0）
  https://kotlinlang.org

• DirtyFrag / dfroot 提权载荷
  来自 OPPOwatch3-pro-dfroot 项目
  （m.img、r.sh、blocks、dfroot.apk）。

• Android Open Source Project（Apache-2.0）
  系统组件与框架接口。

免责声明
────────────────
本工具仅用于作者自己的设备调试与学习。
越狱为纯内存临时生效，不写入任何分区，
重启后完全恢复；重启也是唯一安全的退出方式。
请勿在非 5.4.134-perf-00522-gb29f81177a79
内核的设备上尝试加载本内核模块。
"""
    }
}
