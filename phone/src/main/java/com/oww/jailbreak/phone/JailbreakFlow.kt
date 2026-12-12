package com.oww.jailbreak.phone

import android.content.Context
import com.oww.jailbreak.phone.adb.PhoneAdb

/**
 * 手机端越狱流程：等价于电脑端的 run.sh + load_kernelsu.sh，全部通过 adb shell 完成。
 *
 * 手表侧不需要装任何东西；KSU Manager 由本流程安装。
 */
class JailbreakFlow(
    private val ctx: Context,
    private val adb: PhoneAdb,
    private val log: (String) -> Unit,
) {

    fun run(): Boolean {
        log("=== 1/6 检查设备 ===")
        val kernel = adb.shell("uname -r").trim()
        val model = adb.shell("getprop ro.product.model").trim()
        log("机型=$model 内核=$kernel")
        if (!kernel.startsWith("5.4.134-perf-00522")) {
            log("✗ 内核不匹配，已停止（本工具只支持 5.4.134-perf-00522）")
            return false
        }
        val uid = adb.shell("id -u").trim()
        log("shell uid=$uid")
        if (uid != "2000") {
            log("✗ 需要 adb shell 身份（uid 2000）")
            return false
        }

        log("=== 2/6 推送载荷 ===")
        if (!pushAll()) return false

        log("=== 3/6 执行提权（DirtyFrag 喷雾）===")
        val esc = adb.shell(
            "chmod 755 /data/local/tmp/su /data/local/tmp/sumyd /data/local/tmp/r.sh " +
                "/data/local/tmp/_sumy_escalate.sh /data/local/tmp/ksud /data/local/tmp/busybox; " +
                "sh /data/local/tmp/_sumy_escalate.sh 2>&1 | tail -n 40",
        )
        log(esc.takeLast(1500))
        if (!waitReady()) {
            log("✗ uid0 通道没有就绪，请重启手表后重试")
            return false
        }
        log("✓ uid0 通道就绪")

        log("=== 4/6 加载 KernelSU 内核模块 ===")
        val token = "p" + System.currentTimeMillis().toString(36)
        adb.shell("sh /data/local/tmp/ksu_load.sh $token >/dev/null 2>&1")
        // 通过 root 通道执行（root 身份才能 insmod）
        adb.shell("rm -f /data/local/tmp/.dfr/out; echo 'sh /data/local/tmp/ksu_load.sh $token' > /data/local/tmp/.dfr/cmd")
        val loaded = waitLoaded(token)
        if (!loaded) {
            log("✗ 内核模块没有加载成功，请看手表上的 /data/local/tmp/ksu_load.log")
            return false
        }
        log("✓ kernelsu 已加载")

        log("=== 5/6 安装 KernelSU Manager ===")
        val install = adb.shell("pm install -r -g /data/local/tmp/manager.apk 2>&1 | tail -n 3")
        log(install.trim())

        log("=== 6/6 完成 ===")
        log("临时 root 重启后失效；重启后再点一次即可。")
        return true
    }

    private fun pushAll(): Boolean {
        val files = listOf(
            "ksu/kernelsu.ko" to "/data/local/tmp/kernelsu.ko",
            "ksu/ksud" to "/data/local/tmp/ksud",
            "ksu/busybox" to "/data/local/tmp/busybox",
            "ksu/manager.apk" to "/data/local/tmp/manager.apk",
            "su" to "/data/local/tmp/su",
            "sumyd" to "/data/local/tmp/sumyd",
            "r.sh" to "/data/local/tmp/r.sh",
            "_sumy_escalate.sh" to "/data/local/tmp/_sumy_escalate.sh",
            "ksu_load.sh" to "/data/local/tmp/ksu_load.sh",
            "m.img" to "/data/local/tmp/m.img",
        )
        for ((asset, remote) in files) {
            log("推送 $asset …")
            if (!runCatching { adb.pushAsset(asset, remote) }.getOrDefault(false)) {
                log("✗ 推送失败：$asset")
                return false
            }
        }
        val blocks = runCatching { ctx.assets.list("blocks")?.toList().orEmpty() }.getOrDefault(emptyList())
        if (blocks.isNotEmpty()) {
            adb.shell("mkdir -p /data/local/tmp/blocks")
            for (b in blocks) {
                if (!runCatching { adb.pushAsset("blocks/$b", "/data/local/tmp/blocks/$b") }.getOrDefault(false)) {
                    log("✗ 推送失败：blocks/$b")
                    return false
                }
            }
        }
        val size = adb.shell("ls -l /data/local/tmp/kernelsu.ko /data/local/tmp/m.img 2>&1").trim()
        log(size)
        return true
    }

    private fun waitReady(timeoutMs: Long = 120_000): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val r = adb.shell("cat /data/local/tmp/.dfr/ready 2>/dev/null | head -3")
            if (r.contains("uid=0")) return true
            Thread.sleep(2_000)
        }
        return false
    }

    private fun waitLoaded(token: String, timeoutMs: Long = 150_000): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val out = adb.shell("cat /data/local/tmp/ksu_load.log 2>/dev/null | tail -n 5")
            if (out.contains("__DONE__")) {
                log(out.trim())
                return out.contains("__LOADED__")
            }
            Thread.sleep(2_000)
        }
        val tail = adb.shell("tail -n 10 /data/local/tmp/ksu_load.log 2>/dev/null")
        log(tail.trim())
        return false
    }
}
