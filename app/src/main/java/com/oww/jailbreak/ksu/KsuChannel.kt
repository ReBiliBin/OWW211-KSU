package com.oww.jailbreak.ksu

import android.os.SystemClock
import com.oww.jailbreak.root.RootBridge

/**
 * uid0 通道探活。
 *
 * 手表上有两种"root 通道"，必须分清：
 * - 5555/5565 的 TCP rootshell：CVE 自举后 5565 上是 **uid2000** 的 rootshell，不能当 root 用；
 * - `.dfr` 文件通道：r.sh 以 uid0 运行，`id -u` 必须返回 0。
 *
 * 所以先试 TCP（普通 dfroot 通道），不成立再走一次 `.dfr` 实测 `id -u`。
 * 结果缓存 [TTL_MS]：越狱流程里连续十几条命令，不能每条都花 1~3 秒探活。
 */
internal object KsuChannel {
    private const val TTL_MS = 20_000L

    @Volatile private var verifiedAtMs = 0L

    suspend fun alive(timeoutMs: Int = 8_000): Boolean {
        // ready 文件 + r.sh 存活是最便宜、最准的信号：有就立刻返回，绝不先碰 TCP。
        if (RootBridge.channelReady()) return true
        val now = SystemClock.elapsedRealtime()
        val cached = verifiedAtMs
        if (cached != 0L && now - cached in 0 until TTL_MS) return true
        val ok = probe(timeoutMs)
        verifiedAtMs = if (ok) now else 0L
        return ok
    }

    fun invalidate() {
        verifiedAtMs = 0L
    }

    private suspend fun probe(timeoutMs: Int): Boolean {
        if (runCatching { RootBridge.liveRootAvailable(timeoutMs) }.getOrDefault(false)) return true
        return runCatching {
            val r = RootBridge.execRoot("id -u", timeoutMs)
            r.ok && r.out.lineSequence()
                .map { it.trim() }
                .lastOrNull { it.isNotEmpty() } == "0"
        }.getOrDefault(false)
    }
}
