package com.oww.jailbreak.root

import android.content.Context
import android.provider.Settings
import java.io.File

/**
 * 记录“提示过需要重启”的那次 BootID。
 *
 * 规则：
 * - 提示重启时 mark() 保存当前 BootID；
 * - App 下次启动 onAppStart()：
 *   - 记录为空：什么都不做；
 *   - BootID 未变：保留记录，用户点提权时直接提示重启；
 *   - BootID 已变：清除记录，正常进入。
 * - 用户点提权时通过 isRebootRequired() 判断，不执行任何提权操作。
 */
object RebootGuard {
    private const val PREFS = "reboot_guard"
    private const val KEY = "pending_boot_id"

    private fun currentBootId(ctx: Context): String {
        val fromProc = runCatching {
            File("/proc/sys/kernel/random/boot_id").readText().trim()
        }.getOrNull()
        if (!fromProc.isNullOrBlank()) return fromProc
        return runCatching {
            Settings.Global.getString(ctx.contentResolver, Settings.Global.BOOT_COUNT)
        }.getOrNull().orEmpty()
    }

    private fun prefs(ctx: Context) =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun markRebootRequired(ctx: Context) {
        val id = currentBootId(ctx)
        if (id.isBlank()) return
        prefs(ctx).edit().putString(KEY, id).apply()
    }

    /** App 启动时只做“记录为空/已重启清理”，不执行其它操作。 */
    fun onAppStart(ctx: Context) {
        val saved = prefs(ctx).getString(KEY, null) ?: return
        val now = currentBootId(ctx)
        if (now.isNotBlank() && saved != now) {
            prefs(ctx).edit().remove(KEY).apply()
        }
    }

    /** true 表示上次提示重启后还没有真正重启，本轮禁止提权。 */
    fun isRebootRequired(ctx: Context): Boolean {
        val saved = prefs(ctx).getString(KEY, null) ?: return false
        val now = currentBootId(ctx)
        if (now.isBlank()) return true
        if (saved != now) {
            prefs(ctx).edit().remove(KEY).apply()
            return false
        }
        return true
    }

    fun clear(ctx: Context) {
        prefs(ctx).edit().remove(KEY).apply()
    }
}
