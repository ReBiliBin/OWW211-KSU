package com.oww.jailbreak

/**
 * 全局日志出口：Shell / Escalation / KsuJailbreak 都往这里写，
 * 界面把它实时显示出来（等价于电脑端脚本一行行刷屏的效果）。
 *
 * 用回调而不是 StateFlow：日志行可能一秒几十条，Flow 在手表上会拖慢 UI。
 */
object JbLog {
    @Volatile
    private var sink: ((String) -> Unit)? = null

    fun setSink(s: ((String) -> Unit)?) {
        sink = s
    }

    fun line(text: String) {
        val s = sink ?: return
        runCatching { s(text) }
    }

    /** 命令 + 输出，统一格式，和电脑端观感一致。 */
    fun command(cmd: String, output: String, rc: Int, ms: Long) {
        line("$ " + cmd.replace('\n', ' ').take(300))
        if (output.isNotBlank()) {
            output.trimEnd().lineSequence().forEach { line("   " + it) }
        }
        line("   [rc=$rc ${ms}ms]")
    }
}
