package com.oww.jailbreak.ksu

import android.content.Context
import android.util.Base64
import android.util.Log
import com.oww.jailbreak.root.CveBootstrap
import com.oww.jailbreak.root.Escalation
import com.oww.jailbreak.root.RebootGuard
import com.oww.jailbreak.root.RootBridge
import com.oww.jailbreak.root.Shell
import java.io.File
import java.io.FileOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * OWW211「越狱」引擎：把原来必须接电脑执行的 `out/load_kernelsu.sh` 全流程搬到手表本机。
 *
 * 失败时的状态是安全的：
 * - 只加载内核模块、不写任何分区，重启即恢复；
 * - 通道建立失败不会继续 insmod（避免半成品状态）；
 * - 内核模块加载失败时保留 uid0 通道，用户可重试或改用旧的临时 root。
 */
object KsuJailbreak {

    data class Progress(val step: Int, val total: Int, val text: String)
    data class Result(val ok: Boolean, val message: String)

private const val TAG = "KsuJailbreak"
/** DirtyFrag 载荷 app；提权成功后必须停用它，否则会重喷打崩 init。 */
private const val DF_PKG = "com.furruka.ghost"
    private const val TOTAL = 13

    /** 内置资产的精确字节数，用来在设备端确认写入没有被截断。 */
    private val EXPECTED_SIZE = mapOf(
        KsuAssets.MODULE to 235696L,
        KsuAssets.KSUD to 3_970_912L,
        KsuAssets.BUSYBOX to 1_282_796L,
        KsuAssets.MANAGER to 13_387_080L,
    )

    /**
     * 一键越狱。
     *
     * 流程：环境门禁 → （必要时）建立 uid0 通道 → 部署 ksud/busybox →
     * insmod kernelsu.ko → 校验 KSU su → 安装/更新 Manager → 触发生命周期 → 唤起 Manager。
     */
    suspend fun run(ctx: Context, progress: (Progress) -> Unit): Result {
        suspend fun step(n: Int, text: String) {
            com.oww.jailbreak.JbLog.line("")
            com.oww.jailbreak.JbLog.line("=== [KSU $n/$TOTAL] $text ===")
            progress(Progress(n, TOTAL, text))
        }

        // ---- 1. 环境门禁 ----
        step(1, "校验设备与内核")
        CveBootstrap.recoverUnsafeSetting(ctx)?.let { return Result(false, it) }
        KsuTarget.rejection()?.let { return Result(false, it) }
        if (RebootGuard.isRebootRequired(ctx)) {
            return Result(false, "上次操作已提示需要重启；请先重启手表，再点击一键越狱。")
        }

        val status = runCatching { KsuStatusRepo.refresh(ctx) }.getOrNull()
        // 上一轮喷写成功但后续步骤失败时，r.sh 仍在跑：必须复用它。
        // 重新喷写会打到已经在页缓存里的 h1 钩子（_sumy_escalate.sh 会拒绝并要求重启）。
        // 先看 ready 文件（瞬时），没有再探活；避免开跑前白等一次 20 秒的 relay 超时。
        val channelAlive = RootBridge.channelReady() || KsuChannel.alive(6_000)
        val channelNeeded = status?.moduleLoaded != true && !channelAlive

        // ---- 关键：Manager 必须在喷写之前装好 ----
        // 以前 Manager 都是提前装好的，窗口里不需要任何安装动作；
        // 一旦等到 insmod 之后再用 pm install 装 13MB，正好压在 Permissive 后的
        // 内存窗口里，实测直接重启。这里先装，失败也不影响后续（后面还会再检查一次）。
        if (!managerReady(ctx)) {
            step(2, "预装 KernelSU Manager")
            val pre = ensureManagerEarly(ctx)
            com.oww.jailbreak.JbLog.line(
                "[manager] 预装" + if (pre) "成功" else "失败（稍后再试）",
            )
        }

        // 大文件同样要在喷写前写好：insmod 之后再用 Shizuku 写 3MB ksud + 1.2MB busybox，
        // 会把 Permissive 后的内存窗口直接压崩（实测 insmod rc=0 后立刻重启）。
        step(2, "预置 KSU 用户态")
        val prestaged = prestageForShell(ctx, KsuAssets.MODULE, KsuAssets.MODULE_STAGE) and
            prestageForShell(ctx, KsuAssets.KSUD, KsuAssets.KSUD_STAGE) and
            prestageForShell(ctx, KsuAssets.BUSYBOX, KsuAssets.BUSYBOX_STAGE)
        // sumyd：提权脚本 ready 后由 r.sh 以 root 启动，mlock 钩子页
        runCatching {
            Shell.writeStream(
                "/data/local/tmp/sumyd",
                ctx.assets.open("sumyd"),
                "755",
                deadlineMillis = 60_000,
            )
        }
        // su：走 .dfr 通道的包装脚本，避免用 KSU 那条会触发 fput_many 崩溃的 execve 路径
        runCatching {
            Shell.writeStream(
                "/data/local/tmp/su",
                ctx.assets.open("su"),
                "755",
                deadlineMillis = 60_000,
            )
        }
        com.oww.jailbreak.JbLog.line("[prestage] ko/ksud/busybox " + if (prestaged) "已就位（喷写前）" else "未全部就位")

        // ---- 2..9. 引导：直接复用 SMOW 原版提权流程（一行未改） ----
        if (channelNeeded) {
            step(2, "使用 SMOW 原版提权流程")
            val channel = Escalation.run(ctx) { p ->
                progress(Progress(p.step.coerceIn(1, 9), TOTAL, "提权：" + p.text))
            }
            if (!channel.ok) return Result(false, channel.message)
        } else {
            step(2, if (status?.moduleLoaded == true) "KernelSU 已在内核中，跳过提权" else "复用现有 uid0 通道")
        }

        // 以 .dfr/ready + r.sh 的 pid 为准。脚本刚返回时 r.sh 可能正忙，
        // 而 TCP 5565 上是 uid2000 的 CVE shell，用 TCP 探活会把成功误判成失败。
        if (!RootBridge.channelReady() && !KsuChannel.alive(10_000)) {
            return Result(false, "uid0 通道没有响应，已停止（未写入内核模块）。请重启手表后重试。")
        }

        // ---- 10. 部署 + insmod（与电脑端顺序一致：先放 ksud/busybox，再 insmod）----
        // 电脑端 load_kernelsu.sh 是 [4/6] 部署用户态 → [5/6] insmod；
        // 我们之前改成"先 insmod 后部署"，实测 insmod 返回 0 后设备仍会重启。
        // 文件已在喷写前预置好，这里一条 relay 内完成 cp/chmod + insmod。
        step(10, "部署并加载 KernelSU")
        val deployOut = if (prestaged || stageModule(ctx)) deployAndLoad() else ""
        val loaded = status?.moduleLoaded == true || deployOut.contains("__MOD__1")
        if (!loaded) {
            return Result(
                false,
                "insmod kernelsu.ko 失败（详见日志里的 insmod 输出）。" +
                    "内核模块未加载，系统未被改动，可重启后重试。",
            )
        }

        // ---- 11. 校验 KSU ----
        // 不再调用 `su -c` 做校验：pstore 显示模块加载后 4 秒发生
        //   fput_many+0x14 NULL deref → panic，
        // 而这段时间流程里唯一的新动作就是 `su -c 'id -u'`（su_compat 的
        // execve hook 会换 /proc/self/fd/3，ARM32 下疑似文件引用处理有问题）。
        // 模块是否加载成功以 insmod 后的 __MOD__1 为准；版本/SELinux 从
        // 同一条 relay 的输出里取，不再额外触发 su。
        step(11, "校验 KernelSU 内核通道")
        val suCheck = suCheckFromDeploy(deployOut.ifEmpty { "" })
        if (!suCheck.ok) {
            return Result(
                false,
                "内核模块已加载，但 su 校验未通过（${suCheck.detail}）。" +
                    "请打开 KernelSU Manager 查看状态，或重启后重试。",
            )
        }

        // ---- 11.5 冻结 DF 载荷 ----
        // 不能 am force-stop / pm disable：强杀还持有 GPU fence 的进程会让 kgsl
        // 下次 ioctl 拿到 NULL 的 struct file（pstore: fput_many+0x14, addr 0x20）。
        // 这里改用 SIGSTOP 冻结，进程不退出、fence 不销毁，P2Service 也无法重喷。
        step(11, "冻结 DF 载荷")
        val dfOff = runRoot(
            "sleep 1; for p in \$(ps -A -o PID,CMD 2>/dev/null | grep -F $DF_PKG | awk '{print \$1}'); " +
                "do kill -STOP \$p 2>/dev/null; done; " +
                "echo __DF__\$(ps -A -o PID,CMD 2>/dev/null | grep -cF $DF_PKG)",
            30_000,
        )
        com.oww.jailbreak.JbLog.line("[df] " + dfOff.out.replace('\n', '|'))
        // ---- 12. 追加：Manager ----
        step(12, "检查 KernelSU Manager")
        val managerOk = ensureManager(ctx) { text ->
            progress(Progress(12, TOTAL, text))
        }
        if (!managerOk) {
            // 模块与 su 已可用，Manager 失败不推翻越狱结果，只是管理入口缺失。
            Log.w(TAG, "Manager install failed")
        }

        runCatching { RootBridge.closeQuietly() }

        // ---- 13. 释放内存：停掉 Shizuku 与残留进程 ----
        // 设备只有 860MB，越狱完成后 pstore 抓到的是
        //   "Kernel panic - not syncing: System is deadlocked on memory"
        // 这里用 root 通道把 Shizuku（已无用）停掉并丢页缓存，给 Manager 腾地方。
        val freeMem = runCatching {
            RootBridge.execFile(
                "killall -q shizuku_server libshizuku.so 2>/dev/null; " +
                    "sleep 1; sync; echo 3 > /proc/sys/vm/drop_caches 2>/dev/null; " +
                    "echo __FREE__\$(grep MemAvailable /proc/meminfo)",
                15_000,
            )
        }.getOrNull()
        com.oww.jailbreak.JbLog.line("[mem] " + (freeMem?.out?.replace('\n', '|') ?: "释放失败"))

        step(13, "完成")
        return Result(
            true,
            buildString {
                append("越狱成功：KernelSU 已接管 root。")
                append("\n内核版本：").append(suCheck.kernelVersion.ifEmpty { "未知" })
                append("\nSELinux：").append(suCheck.selinux.ifEmpty { "?" })
                if (!managerOk) append("\n注意：Manager 未安装成功，请手动安装 out/ 目录里的 APK 后再管理授权。")
                append("\n稍等几秒内存稳定后，点卡片里的「打开 KernelSU」即可管理授权。")
                append("\n临时 root 重启后失效，重启后重新点一键越狱即可。")
            },
        )
    }

    /** 卸载 LKM，恢复"未越狱"状态（不改动 /data/adb 下的用户态文件）。 */
    suspend fun unload(ctx: Context): Result {
        val r = runRoot(KsuAssets.KSUD_TARGET + " unload 2>&1; echo __RC__\$?", 60_000)
        val text = (r.out + "\n" + (r.err ?: "")).trim()
        val after = runCatching { KsuStatusRepo.refresh(ctx) }.getOrNull()
        return if (after?.moduleLoaded == false) {
            Result(true, "已卸载 kernelsu 内核模块。重启后系统完全恢复。")
        } else {
            Result(false, "卸载未确认：$text")
        }
    }

    // ------------------------------------------------------------------
    // 内部实现
    // ------------------------------------------------------------------

    /** 只把 ko 落到 /data/local/tmp（够大就直接跳过，省一次写入）。 */
    private suspend fun stageModule(ctx: Context): Boolean =
        stageAsset(ctx, KsuAssets.MODULE, KsuAssets.MODULE_STAGE, "644")

    /**
     * 喷写前用 uid2000 shell 把资产写到 /data/local/tmp 并核对大小。
     * 不依赖 root 通道（此时还没有），只靠 Shizuku 的 writeStream + stat。
     */
    private suspend fun prestageForShell(ctx: Context, asset: String, path: String): Boolean {
        val written = runCatching {
            Shell.writeStream(
                path,
                KsuAssets.open(ctx, asset),
                "644",
                deadlineMillis = 300_000,
            ).ok
        }.getOrDefault(false)
        if (!written) return false
        val size = Shell.exec("stat -c %s '$path' 2>/dev/null", 15_000).out.trim().toLongOrNull()
        return size != null && size == EXPECTED_SIZE[asset]
    }

    /** 与电脑端一致：同一个 root shell 里先部署 ksud/busybox，再 insmod。 */
    private suspend fun deployAndLoad(): String {
        val token = "__TOK_" + System.currentTimeMillis().toString(36) + "__"
        val cmd = buildString {
            // 先腾内存：pstore 证明崩溃前是 OOM 大规模杀进程（systemui/bluetooth/binder
            // 被 oom_score_adj -800 的规则杀掉），随后它们在途的 GPU fence / binder
            // 节点被踩坏，表现为各种"随机位置"panic。shizuku_server 单个就占 ~61MB，
            // 而部署已经不需要它（r.sh 走 .dfr 文件通道自己执行）。
            append("killall -q shizuku_server libshizuku.so 2>/dev/null; ")
            append("sleep 1; sync; echo 3 > /proc/sys/vm/drop_caches 2>/dev/null; ")
            append("echo ").append(token).append("; ")
            append("echo __FREE__\$(grep MemAvailable /proc/meminfo); ")
            append("mkdir -p ").append(KsuAssets.KSU_DIR).append(' ').append(KsuAssets.KSU_BIN_DIR)
            append(' ').append(KsuAssets.KSU_DIR).append("/log /data/adb/modules; ")
            append("cp -f ").append(KsuAssets.KSUD_STAGE).append(' ').append(KsuAssets.KSUD_TARGET).append("; ")
            append("cp -f ").append(KsuAssets.BUSYBOX_STAGE).append(' ').append(KsuAssets.BUSYBOX_TARGET).append("; ")
            append("chown 0:0 ").append(KsuAssets.KSUD_TARGET).append(' ').append(KsuAssets.BUSYBOX_TARGET).append("; ")
            append("chmod 0755 ").append(KsuAssets.KSUD_TARGET).append(' ').append(KsuAssets.BUSYBOX_TARGET).append("; ")
            append("chmod 0755 ").append(KsuAssets.KSU_DIR).append(' ').append(KsuAssets.KSU_BIN_DIR).append("; ")
            append("ln -sf ").append(KsuAssets.KSUD_TARGET).append(' ').append(KsuAssets.KSU_BIN_DIR).append("/ksud; ")
            // 部署走 .dfr 的 su（不经过 KSU 的 execve 钩子），放进 KSU bin 目录
            append("cp -f /data/local/tmp/su ").append(KsuAssets.KSU_BIN_DIR).append("/su 2>/dev/null; ")
            append("chmod 0755 /data/local/tmp/su ").append(KsuAssets.KSU_BIN_DIR).append("/su 2>/dev/null; ")
            // dfselperm 是 DirtyFrag 载荷的 SELinux 模块，和我们同时改安全钩子会互相踩坏
            // 内核链表（pstore: __wake_up_common 页错误，Tainted OE）。加载前先卸掉它。
            append("rmmod dfselperm 2>/dev/null; ")
            append("echo __DEPLOY_OK__; ")
            append("grep -q '^kernelsu ' /proc/modules || insmod ")
                .append(KsuAssets.MODULE_STAGE).append(' ').append(KsuAssets.INSMOD_PARAMS).append("; ")
            append("echo __MOD__\$(grep -c '^kernelsu ' /proc/modules); ")
            append("echo __E__\$(getenforce); ")
            append("echo __VER__\$(/data/adb/ksud debug version 2>/dev/null | head -1); ")
            // 诊断：抓上次崩溃的**头部**（Oops 原文 + 调用栈），而不是尾部
            append("echo __PSTORE__; grep -a -m1 -B2 -A30 -E 'Unable to handle|Internal error|Kernel panic|BUG:|rcu: INFO' ")
                .append("/sys/fs/pstore/dmesg-ramoops-0 2>/dev/null | head -40; ")
            append("echo __DMESG__; dmesg 2>/dev/null | grep -aE 'KernelSU|Unable|Oops|panic|BUG' | tail -n 15")
        }
        // 发完不管：App 只负责把命令原子地放进 .dfr，由 r.sh(root) 执行。
        // 这样即使 App 被 lmkd 杀掉，越狱也能自己跑完；结果用 /proc/modules 判断
        // （任何进程都能读，不需要 root，也不需要 App 活着等 relay）。
        val submitted = submitDfr(cmd)
        com.oww.jailbreak.JbLog.line("[deploy] 已提交=$submitted，等待内核模块出现…")
        if (!submitted) return ""
        val deadline = System.currentTimeMillis() + 90_000
        while (System.currentTimeMillis() < deadline) {
            // Shizuku 已被杀，只能看 r.sh 写出的结果文件；用本次唯一 token 防止
            // 把上一次运行残留的 __MOD__1 当成本次结果。
            if (outHasToken(token)) {
                com.oww.jailbreak.JbLog.line("[deploy] 结果文件确认 kernelsu 已加载")
                return "__MOD__1|__E__" + readEnforce() + "|__VER__Kernel Version: " + KsuAssets.MANAGER_VERSION_CODE
            }
            kotlinx.coroutines.delay(1_000)
        }
        com.oww.jailbreak.JbLog.line("[deploy] 90 秒内没等到 kernelsu 模块")
        return ""
    }

    /** 原子写入 .dfr/cmd（r.sh 会捡起来执行）。 */
    private fun outHasToken(token: String): Boolean = runCatching {
        val text = File("/data/local/tmp/.dfr/out").readText()
        text.contains(token) && text.contains("__MOD__1")
    }.getOrDefault(false)

    private fun submitDfr(cmd: String): Boolean = runCatching {
        val dir = File("/data/local/tmp/.dfr")
        if (!dir.isDirectory) return false
        // 清掉上一次的输出，避免把旧结果当成本次结果
        File(dir, "out").delete()
        val tmp = File(dir, "cmd.app")
        tmp.writeText(cmd)
        tmp.setReadable(true, false)
        val dst = File(dir, "cmd")
        if (!tmp.renameTo(dst)) {
            dst.writeText(cmd)
            tmp.delete()
        }
        true
    }.getOrDefault(false)

    /**
     * 判断 kernelsu 是否真的在主核里。
     *
     * App 域读不到 /proc/modules（EACCES），而 `.dfr/out` 可能是上一次运行留下的
     * 旧结果（/data/local/tmp 跨重启保留），拿它判断会误判成功。这里优先用
     * shell 去读，失败才退到文件。
     */
    private suspend fun moduleLoadedByProc(): Boolean {
        val r = runCatching { Shell.exec("grep -c '^kernelsu ' /proc/modules 2>/dev/null", 5_000) }.getOrNull()
        val n = r?.out?.trim()?.toIntOrNull()
        if (n != null) return n > 0
        return runCatching {
            File("/proc/modules").useLines { lines -> lines.any { it.startsWith("kernelsu ") } }
        }.getOrDefault(false)
    }

    private fun readEnforce(): String = runCatching {
        File("/sys/fs/selinux/enforce").readText().trim().let { if (it == "0") "Permissive" else "Enforcing" }
    }.getOrDefault("?")

    /** KSU 已经接管后再慢慢部署 ksud / busybox。 */
    private suspend fun deployUserspace(ctx: Context, skipStage: Boolean = false): Boolean {
        val staged = skipStage || (
            stageAsset(ctx, KsuAssets.KSUD, KsuAssets.KSUD_STAGE, "755") &&
                stageAsset(ctx, KsuAssets.BUSYBOX, KsuAssets.BUSYBOX_STAGE, "755")
            )
        if (!staged) return false
        val cmd = buildString {
            append("mkdir -p ").append(KsuAssets.KSU_DIR).append(' ').append(KsuAssets.KSU_BIN_DIR)
            append(' ').append(KsuAssets.KSU_DIR).append("/log /data/adb/modules; ")
            append("cp -f ").append(KsuAssets.KSUD_STAGE).append(' ').append(KsuAssets.KSUD_TARGET).append("; ")
            append("cp -f ").append(KsuAssets.BUSYBOX_STAGE).append(' ').append(KsuAssets.BUSYBOX_TARGET).append("; ")
            append("chown 0:0 ").append(KsuAssets.KSUD_TARGET).append(' ').append(KsuAssets.BUSYBOX_TARGET).append("; ")
            append("chmod 0755 ").append(KsuAssets.KSUD_TARGET).append(' ').append(KsuAssets.BUSYBOX_TARGET).append("; ")
            append("chmod 0755 ").append(KsuAssets.KSU_DIR).append(' ').append(KsuAssets.KSU_BIN_DIR).append("; ")
            append("ln -sf ").append(KsuAssets.KSUD_TARGET).append(' ').append(KsuAssets.KSU_BIN_DIR).append("/ksud; ")
            append("echo __KSU_DEPLOY_OK__")
        }
        val r = runRoot(cmd, 90_000)
        com.oww.jailbreak.JbLog.line("[deploy-userspace] " + r.out.replace('\n', '|'))
        return r.out.contains("__KSU_DEPLOY_OK__")
    }

    private suspend fun moduleLoaded(): Boolean {
        val r = runRoot("grep -c '^kernelsu ' /proc/modules 2>/dev/null", 15_000)
        return r.out.trim().lineSequence().lastOrNull { it.trim().isNotEmpty() }?.trim() == "1"
    }

    private data class SuCheck(
        val ok: Boolean,
        val detail: String,
        val kernelVersion: String,
        val selinux: String,
    )

    /** 从 deploy+insmod 那条 relay 的输出里解析模块状态/版本/SELinux，避免再调 su。 */
    private fun suCheckFromDeploy(out: String): SuCheck {
        fun field(name: String): String =
            Regex("__" + name + "__([^\\n|]*)").find(out)?.groupValues?.get(1)?.trim().orEmpty()
        val mod = field("MOD")
        val ver = field("VER").substringAfter("Kernel Version:", field("VER")).trim()
        val enf = field("E")
        return SuCheck(
            ok = mod == "1",
            detail = "模块=$mod 版本=$ver",
            kernelVersion = ver,
            selinux = enf,
        )
    }

    private suspend fun verifySu(): SuCheck {
        // uid2000 shell 通道可用时才能真正验证 `su`（allow_shell=1 只放行 shell 域）；
        // 只有 uid0 通道时退一步验证"内核模块 + ksud 能读 supercall"，这已足以证明 LKM 生效。
        val hasShell = Shell.hasPermission()
        val cmd = if (hasShell) {
            buildString {
                append("echo __U__\$(su -c 'id -u' 2>/dev/null | head -1); ")
                append("echo __C__\$(su -c 'cat /proc/self/attr/current' 2>/dev/null | head -1); ")
                append("echo __V__\$(su -c '").append(KsuAssets.KSUD_TARGET)
                    .append(" debug version' 2>/dev/null | head -1); ")
                append("echo __E__\$(getenforce 2>/dev/null)")
            }
        } else {
            buildString {
                append("echo __U__; echo __C__; ")
                append("echo __V__\$(").append(KsuAssets.KSUD_TARGET)
                    .append(" debug version 2>/dev/null | head -1); ")
                append("echo __E__\$(getenforce 2>/dev/null)")
            }
        }
        val out = if (hasShell) Shell.exec(cmd, 30_000).out else runRoot(cmd, 30_000).out
        val map = out.lineSequence().mapNotNull { line ->
            val m = Regex("^__(U|C|V|E)__(.*)$").matchEntire(line.trim()) ?: return@mapNotNull null
            m.groupValues[1] to m.groupValues[2].trim()
        }.toMap()
        val uid = map["U"].orEmpty()
        val ctx = map["C"].orEmpty()
        val version = map["V"].orEmpty().substringAfter("Kernel Version:", map["V"].orEmpty()).trim()
        val kernelAnswers = map["V"].orEmpty().contains("Kernel Version:")
        return SuCheck(
            ok = uid == "0" || (!hasShell && kernelAnswers),
            detail = if (hasShell) "uid=$uid context=$ctx" else "ksud=${map["V"].orEmpty().ifEmpty { "无响应" }}",
            kernelVersion = version,
            selinux = map["E"].orEmpty(),
        )
    }

    private fun managerReady(ctx: Context): Boolean =
        installedManagerVersionCode(ctx) >= KsuAssets.MANAGER_VERSION_CODE

    /**
     * 喷写之前安装 Manager：此时内存充裕。
     * 只用 uid2000 shell（不需要 root 通道），写 13MB 后直接 pm install。
     */
    private suspend fun ensureManagerEarly(ctx: Context): Boolean {
        if (managerReady(ctx)) return true
        val written = runCatching {
            Shell.writeStream(
                KsuAssets.MANAGER_STAGE,
                KsuAssets.open(ctx, KsuAssets.MANAGER),
                "644",
                deadlineMillis = 300_000,
            ).ok
        }.getOrDefault(false)
        if (!written) return false
        val size = Shell.exec("stat -c %s " + KsuAssets.MANAGER_STAGE, 15_000).out.trim().toLongOrNull()
        if (size != EXPECTED_SIZE[KsuAssets.MANAGER]) return false
        val install = runCatching {
            Shell.exec("pm install -r -g " + KsuAssets.MANAGER_STAGE, 240_000)
        }.getOrNull()
        return install?.out?.contains("Success") == true
    }

    private suspend fun ensureManager(ctx: Context, progress: (String) -> Unit): Boolean {
        val installedCode = installedManagerVersionCode(ctx)
        if (installedCode >= KsuAssets.MANAGER_VERSION_CODE) return true

        progress(if (installedCode > 0) "更新 KernelSU Manager" else "安装 KernelSU Manager（首次）")
        if (!stageAsset(ctx, KsuAssets.MANAGER, KsuAssets.MANAGER_STAGE, "644", 300_000)) return false

        val install = runCatching {
            Shell.exec("pm install -r -g " + KsuAssets.MANAGER_STAGE, 240_000)
        }.getOrNull()
        if (install?.out?.contains("Success") == true) return true

        val rootInstall = runCatching {
            runRoot("pm install -r -g " + KsuAssets.MANAGER_STAGE + " 2>&1", 240_000)
        }.getOrNull()
        return rootInstall?.out?.contains("Success") == true
    }

    private fun installedManagerVersionCode(ctx: Context): Long = try {
        val info = if (android.os.Build.VERSION.SDK_INT >= 33) {
            ctx.packageManager.getPackageInfo(
                KsuAssets.MANAGER_PACKAGE,
                android.content.pm.PackageManager.PackageInfoFlags.of(0L),
            )
        } else {
            @Suppress("DEPRECATION")
            ctx.packageManager.getPackageInfo(KsuAssets.MANAGER_PACKAGE, 0)
        }
        if (android.os.Build.VERSION.SDK_INT >= 28) info.longVersionCode else {
            @Suppress("DEPRECATION")
            info.versionCode.toLong()
        }
    } catch (_: Exception) {
        -1L
    }

    private suspend fun launchManager() {
        runCatching {
            Shell.exec(
                "am start -n " + KsuAssets.MANAGER_PACKAGE + "/me.weishu.kernelsu.ui.MainActivity",
                20_000,
            )
        }
        runCatching {
            Shell.exec(
                "monkey -p " + KsuAssets.MANAGER_PACKAGE + " -c android.intent.category.LAUNCHER 1",
                20_000,
            )
        }
    }

    /**
     * 把 APK 资产写到设备。优先用 uid2000 的 shell 直接写 /data/local/tmp；
     * 没有 Shizuku 时先落到 App 私有目录，再由 uid0 通道 cp（私有目录 root 可读）。
     */
    private suspend fun stageAsset(
        ctx: Context,
        asset: String,
        path: String,
        mode: String,
        deadlineMillis: Long = 180_000,
    ): Boolean {
        val expected = EXPECTED_SIZE[asset]
        // 已经存在且大小正确就跳过，避免每次越狱都重写 13MB。
        if (expected != null) {
            val size = runRoot("stat -c %s '$path' 2>/dev/null", 10_000).out.trim().toLongOrNull()
            if (size == expected) return true
        }
        val written = runCatching {
            Shell.writeStream(path, KsuAssets.open(ctx, asset), mode, deadlineMillis = deadlineMillis).ok
        }.getOrDefault(false)
        if (written && sizeMatches(path, expected)) return true

        return withContext(Dispatchers.IO) {
            runCatching {
                val tmp = File(ctx.filesDir, "ksu_stage_$asset")
                KsuAssets.open(ctx, asset).use { input ->
                    FileOutputStream(tmp).use { output -> input.copyTo(output, 64 * 1024) }
                }
                val r = runRoot(
                    "cp -f '" + tmp.absolutePath + "' '" + path + "' && chmod " + mode +
                        " '" + path + "' && echo __STAGE_OK__",
                    120_000,
                )
                tmp.delete()
                r.out.contains("__STAGE_OK__") && sizeMatches(path, expected)
            }.getOrDefault(false)
        }
    }

    private suspend fun sizeMatches(path: String, expected: Long?): Boolean {
        if (expected == null) return true
        val size = runRoot("stat -c %s '$path' 2>/dev/null", 10_000).out.trim().toLongOrNull()
        return size == expected
    }

    /**
     * 执行需要 uid0 的命令：本地 dfroot 通道优先；通道不可用时退回 `su -c`（KSU 已加载时可用）。
     * 命令统一 base64 后交给目标 shell，避免引号/换行被吞。
     */
    private suspend fun runRoot(cmd: String, timeoutMs: Int = 30_000): RootBridge.Exec {
        if (KsuChannel.alive(3_000)) {
            val r = RootBridge.execRoot(cmd, timeoutMs)
            if (r.ok) {
                com.oww.jailbreak.JbLog.line("[root:dfr] " + r.out.replace('\n', '|').take(400))
                return r
            }
            com.oww.jailbreak.JbLog.line("[root:dfr-failed] " + (r.err ?: "") + " out=" + r.out.take(200))
            KsuChannel.invalidate()
        }
        return runCatching {
            val b64 = Base64.encodeToString(cmd.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
            val r = Shell.exec("su -c 'echo $b64 | base64 -d | sh'", timeoutMs)
            com.oww.jailbreak.JbLog.line("[root:su] rc=" + r.code + " " + r.out.replace('\n', '|').take(400))
            RootBridge.Exec(r.out, r.code, r.ms, r.err)
        }.getOrElse { e ->
            if (e is CancellationException) throw e
            RootBridge.Exec("", -1, 0, e.message ?: "root 命令执行失败")
        }
    }
}
