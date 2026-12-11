package com.oww.jailbreak.ksu

import android.os.Build
import android.system.Os

/**
 * 越狱目标门禁。
 *
 * 比 [com.oww.jailbreak.root.RootTargetPolicy] 更严格：这里要加载的是与内核 ABI 强绑定的
 * `kernelsu.ko`（vermagic + 12,242 条 __versions CRC + 3 处结构体偏移），换成别的 5.4.134
 * 子版本都可能把内核打崩，所以只接受实机验证过的那一版。
 */
internal object KsuTarget {
    const val EXPECTED_KERNEL = "5.4.134-perf-00522-gb29f81177a79"

    /** 目前只在 OWW211 上实机验证过 LKM；其它机型宁可不动，留给后续开发者。 */
    private val VERIFIED_MODELS = setOf("OWW211")

    fun kernelRelease(): String = runCatching { Os.uname().release }.getOrDefault("")

    fun firmware(): String = Build.DISPLAY.orEmpty()

    fun rejection(): String? {
        val model = Build.MODEL.orEmpty()
        val kernel = kernelRelease()
        val firmware = firmware()
        return when {
            model !in VERIFIED_MODELS ->
                "KernelSU LKM 目前只对 OWW211 实机验证过；当前型号 ${model.ifBlank { "未知" }}，" +
                    "为避免变砖已停止越狱。"
            Build.VERSION.SDK_INT != 30 ->
                "仅支持已适配的 Android 11 固件（当前 API ${Build.VERSION.SDK_INT}）。"
            !firmware.startsWith("${model}_11_A.142") ->
                "固件不匹配（当前：${firmware.ifBlank { "无法确认" }}），仅接受 ${model}_11_A.142。"
            kernel != EXPECTED_KERNEL ->
                "内核版本不匹配：期望 $EXPECTED_KERNEL，当前 ${kernel.ifBlank { "无法确认" }}。" +
                    "kernelsu.ko 与内核 ABI 强绑定，加载不匹配的内核会直接 panic。"
            else -> null
        }
    }
}
