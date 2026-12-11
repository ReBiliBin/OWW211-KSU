package com.oww.jailbreak.root

/** A failed or unavailable identity must not authorize device-specific writes. */
internal object RootTargetPolicy {
    /**
     * OWW211 只走 Shizuku：CVE-2024-31317 同样需要一次性 adb 授予
     * WRITE_SECURE_SETTINGS，前置成本一样，没理由用更不稳定的 CVE 路径。
     * OWW212 保留 CVE 自举（老代码路径）。
     */
    fun usesCveBootstrap(model: String): Boolean = model == "OWW212"
    fun requiresRootTcp(model: String): Boolean = !usesCveBootstrap(model)

    fun isRootTcpReply(reply: String): Boolean {
        val marker = "__SUMYUID__"
        val index = reply.indexOf(marker)
        if (index < 0 || reply.substring(0, index).trim() != "0") return false
        return reply.substring(index + marker.length).lineSequence().firstOrNull()?.trim() == "0"
    }

    fun rejection(model: String, firmware: String, kernel: String, sdk: Int): String? = when {
        model != "OWW212" && model != "OWW211" ->
            "仅支持 OWW212 / OWW211；当前型号：${model.ifBlank { "无法确认" }}。已阻止提权。"
        sdk != 30 -> "仅支持已适配的 Android 11 固件。已阻止提权。"
        firmware != "${model}_11_A.142" && !firmware.startsWith("${model}_11_A.142_") ->
            "固件不匹配（当前：${firmware.ifBlank { "无法确认" }}），仅接受 ${model}_11_A.142。"
        kernel != "5.4.134-perf-00522" && !kernel.startsWith("5.4.134-perf-00522-") ->
            "内核版本不匹配或无法确认，已阻止写入。"
        else -> null
    }
}
