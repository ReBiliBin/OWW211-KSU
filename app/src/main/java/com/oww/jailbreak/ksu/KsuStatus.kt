package com.oww.jailbreak.ksu

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import com.oww.jailbreak.root.RootBridge
import com.oww.jailbreak.root.Shell
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withContext

/**
 * KernelSU 运行状态快照。
 *
 * 判定口径刻意保守：
 * - `moduleLoaded` 只看 `/proc/modules`，不看 dmesg；
 * - `suUid == "0"` 必须真的通过 KSU 的 su 执行 `id -u` 成功，才算"越狱可用"；
 * - `suContext` 应为 `u:r:ksu:s0`，这是区分 KSU su 与系统/其它 su 的关键证据。
 */
data class KsuStatus(
    val checking: Boolean = true,
    val moduleLoaded: Boolean = false,
    val ksudDeployed: Boolean = false,
    val managerInstalled: Boolean = false,
    val managerVersion: String = "",
    val ksuVersion: String = "",
    val suUid: String = "",
    val suContext: String = "",
    val probedVia: String = "",
    val err: String = "",
) {
    /**
     * 是否已越狱 = 内核模块在位 + 用户态 ksud 就位。
     *
     * 刻意不把 `su` 校验作为必要条件：手表上常常只有 uid0 的 dfroot 通道，
     * 而从 uid0 里再调 `su` 会被 KSU 拒绝（allow_shell 只放行 uid2000），
     * 这不代表越狱失败。`suUid == "0"` 是更强的佐证，能拿到就显示。
     */
    /**
     * 内核模块在位就算越狱成功。
     *
     * 不能用 `[ -x /data/adb/ksud ]` 作为必要条件：/data/adb 是 0700 root，
     * uid2000 shell 一律看不到，会永远得到 0（实测：模块已加载、su 正常，
     * 但这里仍是 0，导致首页显示"未越狱"）。ksudDeployed 只作为附加信息。
     */
    val jailbroken: Boolean get() = moduleLoaded
    val suReady: Boolean get() = suUid == "0"
}

/**
 * 只读探测 KernelSU 状态。
 *
 * 探测优先走 Shizuku 的 uid2000 shell：`allow_shell=1` 时 shell 域可以直接 `su`，
 * 这样不必让本 App 先进 KSU 的 allowlist（本 App 不是被加冕的 Manager）。
 * 没有 Shizuku 时退回本地 dfroot 通道（uid0），再不行就只能报告"未知"。
 */
object KsuStatusRepo {

    private val _state = MutableStateFlow(KsuStatus())
    val state: StateFlow<KsuStatus> = _state.asStateFlow()

    private val refreshMutex = Mutex()
    @Volatile private var generation = 0L

    suspend fun refresh(ctx: Context): KsuStatus = withContext(Dispatchers.IO) {
        val started = generation
        refreshMutex.withLock {
            if (started != generation) return@withLock _state.value
            // 探测涉及 TCP/.dfr 多次往返，通道半死时可能长时间阻塞；首页不能被它拖住。
            val result = withTimeoutOrNull(PROBE_TIMEOUT_MS) { probe(ctx) }
                ?: KsuStatus(checking = false, err = "KernelSU 状态探测超时")
            generation++
            result
        }
    }

    private suspend fun probe(ctx: Context): KsuStatus {
        Log.d(TAG, "probe start")
        val manager = managerInfo(ctx)
        val viaShell = runCatching {
            Shell.available() && Shell.hasPermission()
        }.getOrDefault(false)

        var raw = ""
        var via = ""
        // 已有 .dfr 通道时直接让 App 写 cmd 文件（Permissive 下允许），
        // 避免先试 TCP 三个端口、每个都等超时，首页会卡 20 多秒。
        if (RootBridge.channelReady()) {
            val r = RootBridge.execFile(probeCommand(withSu = false), 8_000)
            if (r.ok) {
                raw = r.out
                via = "dfroot-file"
            }
        }
        if (viaShell) {
            // 不再在探测里调 `su -c`：pstore 显示模块加载后 su 路径会触发
            // fput_many NULL deref 崩溃。模块是否在跑看 /proc/modules 就够了。
            val r = Shell.exec(probeCommand(withSu = false), 8_000)
            if (r.ok) {
                if (raw.isEmpty()) {
                    raw = r.out
                    via = "shizuku"
                }
            }
        }
        if (via.isEmpty() && KsuChannel.alive(2_500)) {
            // uid0 通道里不能验证 su，只取模块/ksud/内核版本。
            val r = RootBridge.execRoot(probeCommand(withSu = false), 8_000)
            if (r.ok) {
                raw = r.out
                via = "dfroot"
            }
        }
        Log.d(TAG, "probe raw=${raw.replace('\n', '|').take(200)} via=$via")

        val fields = parse(raw)
        val err = when {
            fields != null -> ""
            viaShell -> "探测命令未返回预期结果"
            else -> "没有可用的 shell 通道（Shizuku 未授权，dfroot 通道也未建立）"
        }
        return KsuStatus(
            checking = false,
            moduleLoaded = fields?.get("MOD") == "1",
            ksudDeployed = fields?.get("KSUD") == "1",
            managerInstalled = manager.first,
            managerVersion = manager.second,
            ksuVersion = fields?.get("KVER").orEmpty()
                .substringAfter("Kernel Version:", "").trim(),
            suUid = fields?.get("SU").orEmpty(),
            suContext = fields?.get("CTX").orEmpty(),
            probedVia = via,
            err = err,
        )
    }

    private fun parse(raw: String): Map<String, String>? {
        if (raw.isBlank()) return null
        val map = raw.lineSequence()
            .mapNotNull { line ->
                val m = MARKER.matchEntire(line.trim()) ?: return@mapNotNull null
                m.groupValues[1] to m.groupValues[2].trim()
            }
            .toMap()
        if (map.isEmpty()) return null
        return map
    }

    private fun managerInfo(ctx: Context): Pair<Boolean, String> = try {
        val info = if (Build.VERSION.SDK_INT >= 33) {
            ctx.packageManager.getPackageInfo(
                KsuAssets.MANAGER_PACKAGE,
                PackageManager.PackageInfoFlags.of(0L),
            )
        } else {
            @Suppress("DEPRECATION")
            ctx.packageManager.getPackageInfo(KsuAssets.MANAGER_PACKAGE, 0)
        }
        true to (info.versionName.orEmpty() + " (" + info.versionCode + ")")
    } catch (_: Exception) {
        false to ""
    }

    private val MARKER = Regex("^__(MOD|KSUD|SU|CTX|KVER)__(.*)$")

    private const val TAG = "KsuStatusRepo"
    private const val PROBE_TIMEOUT_MS = 15_000L

    /**
     * 一次 shell 往返取全部信息。
     *
     * - `/proc/modules` 判断 LKM 是否在位；
     * - `/data/adb/ksud debug version` 直接读内核 supercall（实测 uid2000/uid0 都能跑）；
     * - 只有确认为 uid2000 shell 通道时才跑 `su -c`，否则会把"root 调 su 被拒"误判成故障。
     */
    private fun probeCommand(withSu: Boolean): String = buildString {
        append("echo \"__MOD__\$(grep -c '^kernelsu ' /proc/modules 2>/dev/null)\"; ")
        append("echo \"__KSUD__\$([ -x ").append(KsuAssets.KSUD_TARGET).append(" ] && echo 1 || echo 0)\"; ")
        append("echo \"__KVER__\$(").append(KsuAssets.KSUD_TARGET)
            .append(" debug version 2>/dev/null | head -1)\"; ")
        if (withSu) {
            append("echo \"__SU__\$(su -c 'id -u' 2>/dev/null | head -1)\"; ")
            append("echo \"__CTX__\$(su -c 'cat /proc/self/attr/current' 2>/dev/null | head -1)\"")
        } else {
            append("echo \"__SU__\"; echo \"__CTX__\"")
        }
    }
}
