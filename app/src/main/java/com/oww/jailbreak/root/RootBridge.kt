package com.oww.jailbreak.root

import android.os.SystemClock
import android.util.Base64
import android.os.Process
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile
import java.net.InetSocketAddress
import java.net.Socket

/**
 * 与 OPPO Watch 3 上的临时 ROOT 通道通信。
 *
 * 链路（见 ../临时ROOT/run.sh）：
 *   DirtyFrag 写 liblog.so 页缓存 → 钩子 → init/installd 拉起 /data/local/tmp/r.sh(uid0)
 *   → r.sh 轮询 .dfr/cmd 执行命令、结果写 .dfr/out（App 可直接读写，目录是 0777）
 *   → rootshell 在 127.0.0.1:5555 提供交互通道（App 首选，快）
 */
object RootBridge {

    const val DIR = "/data/local/tmp/.dfr"
    const val CMD = "$DIR/cmd"
    const val OUT = "$DIR/out"
    const val READY = "$DIR/ready"
    const val RSH = "/data/local/tmp/r.sh"
    const val ROOTSHELL = "/data/local/tmp/rootshell"
    private val PORTS = intArrayOf(5555, 5556, 5565)

    @Volatile
    var port: Int = 5555
        private set

    private var sock: Socket? = null
    private var tcpRootVerified = false
    private var seq = 0

    /** A TCP shell is a single byte stream, so each request owns the socket until its marker arrives. */
    private val tcpLock = Mutex()

    /**
     * .dfr 是单槽文件通道（只有一个 cmd + 一个 out）。主页状态轮询、超级用户页检测、
     * su 部署等会并发写 cmd，互相覆盖导致读到别人的输出（超级用户页据此误判"未获得 root"）。
     * 所有走文件通道的命令必须串行执行。
     */
    private val fileLock = Mutex()
    // Cross-process lock shared with the su shim. The root daemon consumes one
    // global cmd/out slot, so an in-process Mutex alone cannot protect it.
    private val queueLock = File(DIR, "request.lock")
    private val queueCleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** TCP rootshell 不可用标记：一次失败后全局直接走文件通道，免去每次 3.6 秒白等。 */
    @Volatile
    var tcpDown: Boolean = false
        private set

    /** CVE shell 拉起后重新允许尝试 TCP rootshell。 */
    fun resetTcp() {
        tcpDown = false
        closeQuietly()
    }

    data class Exec(
        val out: String,
        val code: Int,
        val ms: Long,
        val err: String? = null,
        val truncated: Boolean = false,
        val resultUnknown: Boolean = false,
    ) {
        val ok get() = err == null
    }

    // ---------------------------------------------------------------- TCP

    private fun ensureOpen(): Socket {
        sock?.let {
            if (!it.isClosed && it.isConnected && (!RootDeviceCheck.requiresRootTcp() || tcpRootVerified)) return it
        }
        closeQuietly()
        var last: Exception? = null
        for (p in PORTS) {
            try {
                val s = Socket()
                s.tcpNoDelay = true
                s.connect(InetSocketAddress("127.0.0.1", p), 1200)
                s.soTimeout = 8000
                sock = s
                port = p
                s.getOutputStream().write("echo __SUMYBOOT__\$?\n".toByteArray())
                s.getOutputStream().flush()
                readUntil(s, "__SUMYBOOT__", 2500)
                if (RootDeviceCheck.requiresRootTcp()) {
                    // OWW211 must never fall back to a legacy uid2000 CVE service.
                    s.getOutputStream().write("id -u; echo __SUMYUID__\$?\n".toByteArray())
                    s.getOutputStream().flush()
                    val identity = readUntil(s, "__SUMYUID__", 2500)
                    if (!RootTargetPolicy.isRootTcpReply(identity)) {
                        throw IllegalStateException("此机型禁止使用 uid2000 TCP 通道，请启动并授权 Shizuku")
                    }
                    tcpRootVerified = true
                }
                return s
            } catch (e: Exception) {
                last = e
                closeQuietly()
            }
        }
        throw last ?: IllegalStateException("未连接到 root 通道")
    }

    private fun readUntil(s: Socket, mk: String, timeoutMs: Int): String {
        val buf = StringBuilder()
        val tmp = ByteArray(4096)
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        var receivedBytes = 0
        while (true) {
            val remain = deadline - SystemClock.elapsedRealtime()
            if (remain <= 0) throw IllegalStateException("超时")
            s.soTimeout = minOf(remain, 500L).toInt()
            val n = try {
                s.getInputStream().read(tmp)
            } catch (e: java.net.SocketTimeoutException) {
                continue
            }
            if (n < 0) throw IllegalStateException("通道已断开")
            val previousLength = buf.length
            val remainingBytes = RootFileProtocol.MAX_OUTPUT_BYTES - receivedBytes
            val acceptedBytes = minOf(n, remainingBytes)
            if (acceptedBytes > 0) buf.append(String(tmp, 0, acceptedBytes))
            receivedBytes += acceptedBytes
            if (validIndex(buf, mk, (previousLength - mk.length + 1).coerceAtLeast(0)) >= 0) {
                return buf.toString()
            }
            if (acceptedBytes < n || receivedBytes >= RootFileProtocol.MAX_OUTPUT_BYTES) {
                throw IllegalStateException("TCP 响应超过 256 KiB 上限")
            }
        }
    }

    private fun validIndex(s: CharSequence, mk: String, startIndex: Int = 0): Int {
        var from = startIndex
        while (true) {
            val i = s.indexOf(mk, from, ignoreCase = false)
            if (i < 0) return -1
            var k = i + mk.length
            if (k < s.length && s[k] == '-') k++
            var digits = 0
            while (k < s.length && s[k].isDigit()) { k++; digits++ }
            if (digits > 0 && k < s.length && (s[k] == '\n' || s[k] == '\r')) return i
            from = i + 1
        }
    }

    /** 走 TCP 的 rootshell 执行命令。 */
    suspend fun exec(cmd: String, timeoutMs: Int = 12000): Exec = tcpLock.withLock { withContext(Dispatchers.IO) {
        val t0 = SystemClock.elapsedRealtime()
        var requestMayHaveBeenSent = false
        try {
            val s = ensureOpen()
            val id = ++seq
            val mk = "__SUMY${id}z"
            requestMayHaveBeenSent = true
            s.getOutputStream().write("(\n$cmd\n)\necho $mk\$?\n".toByteArray())
            s.getOutputStream().flush()
            val raw = readUntil(s, mk, timeoutMs)
            val idx = validIndex(raw, mk)
            if (idx < 0) throw IllegalStateException("TCP 响应标记无效")
            val body = raw.substring(0, idx)
            val tail = raw.substring(idx + mk.length).trim().takeWhile { it.isDigit() || it == '-' }
            val code = tail.toIntOrNull() ?: throw IllegalStateException("TCP 响应退出码无效")
            tcpDown = false
            Exec(body.trim(), code, SystemClock.elapsedRealtime() - t0)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            closeQuietly()
            // rootshell 没起（TCP 三端口全超时），记下来，后续调用直接走文件通道
            tcpDown = true
            Exec("", -1, SystemClock.elapsedRealtime() - t0, e.message ?: "通道异常", resultUnknown = requestMayHaveBeenSent)
        }
    } }

    fun closeQuietly() {
        try { sock?.close() } catch (_: Exception) {}
        sock = null
        tcpRootVerified = false
    }

    // ---------------------------------------------------------------- 文件通道

    fun dirUsable(): Boolean = File(DIR).let { it.isDirectory && it.canWrite() }

    fun readText(path: String, max: Int = 256 * 1024): String? = try {
        val f = File(path)
        if (!f.isFile || !f.canRead()) null else RandomAccessFile(f, "r").use {
            val len = minOf(it.length(), max.toLong()).toInt()
            if (len <= 0) "" else ByteArray(len).also { b -> it.readFully(b) }.let { b -> String(b) }
        }
    } catch (e: Exception) {
        null
    }

    /**
     * Fast local hint only. The ready file survives a reboot, so require the
     * recorded r.sh pid and command line to still match before treating it as usable. Callers
     * that need authoritative state should use liveRootAvailable().
     */
    fun channelReady(): Boolean {
        val text = readText(READY, 2048) ?: return false
        if (!text.lineSequence().any { it.trim() == "uid=0" }) return false
        // 重启后 ready 文件还在，pid 也可能被复用。用 uptime 判断这份 ready 是不是
        // 本次开机写的：ready 里的 uptime 大于当前系统 uptime ⇒ 上次开机的残留。
        val readyUp = text.lineSequence()
            .firstOrNull { it.startsWith("uptime=") }
            ?.removePrefix("uptime=")
            ?.trim()
            ?.split(' ')
            ?.firstOrNull()
            ?.toDoubleOrNull()
        val nowUp = runCatching {
            File("/proc/uptime").readText().trim().split(' ').firstOrNull()?.toDoubleOrNull()
        }.getOrNull()
        if (readyUp != null && nowUp != null && readyUp > nowUp + 10.0) return false
        val pid = text.lineSequence()
            .firstOrNull { it.startsWith("pid=") }
            ?.removePrefix("pid=")
            ?.trim()
            ?.toLongOrNull()
            ?: return false
        if (pid <= 1) return false
        val cmdline = runCatching {
            File("/proc/$pid/cmdline").readBytes().toString(Charsets.UTF_8)
        }.getOrNull() ?: return false
        return cmdline.split('\u0000').any { it == RSH }
    }

    /** Execute a real command through the channel; never trusts .dfr/ready. */
    suspend fun liveRootAvailable(timeoutMs: Int = 4000): Boolean {
        val r = execSmart("id -u", timeoutMs)
        return r.ok && r.out.lineSequence().any { it.trim() == "0" }
    }

    fun readyPid(): String =
        readText(READY, 2048)?.lines()?.firstOrNull { it.startsWith("pid=") }?.removePrefix("pid=")?.trim() ?: ""

    fun rshExists(): Boolean = File(RSH).isFile
    fun rootshellExists(): Boolean = File(ROOTSHELL).isFile

    /**
     * 需要 uid0 的命令：通过 uid2000 Shell 把命令写进 legacy r.sh 的 .dfr/cmd，
     * 再读 .dfr/out。App 自己写 .dfr 会被 SELinux 拒绝，这是 CVE 模式下唯一可用的 root 中继。
     */
    suspend fun execRoot(cmd: String, timeoutMs: Int = 12000): Exec {
        if (!Shell.hasAnyShell()) return execSmart(cmd, timeoutMs)
        val b64 = Base64.encodeToString(cmd.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        val relay = "D=" + DIR + "; " +
            // 锁目录在 App 被杀/内核 panic 时会残留，导致后续 relay 永远等锁（实测卡死）。
            // 等待 5 秒仍拿不到就强制清掉过期锁。
            "n=0; while ! mkdir \$D/request.lock 2>/dev/null; do " +
            "n=\$((n+1)); [ \$n -gt 50 ] && { rm -rf \$D/request.lock; n=0; }; sleep 0.1; done; " +
            "trap 'rm -rf \$D/request.lock' EXIT; " +
            "rm -f \$D/out; " +
            "echo " + b64 + " | base64 -d > \$D/cmd.app; mv -f \$D/cmd.app \$D/cmd; " +
            "i=0; while [ \$i -lt " + ((timeoutMs / 200).coerceAtLeast(20)) + " ]; do " +
            "[ -f \$D/out ] && break; sleep 0.2; i=\$((i+1)); done; " +
            "cat \$D/out 2>/dev/null; rm -rf \$D/request.lock"
        val r = Shell.exec(relay, timeoutMs + 10_000)
        if (!r.ok) return Exec(r.out, r.code, r.ms, r.err)
        val text = r.out
        val rc = text.lineSequence().lastOrNull { it.contains("--- rc=") }
            ?.substringAfter("--- rc=")?.substringBefore(" ---")?.trim()?.toIntOrNull() ?: 0
        val body = text.lineSequence().filterNot { it.startsWith("--- rc=") }.joinToString("\n").trim()
        return Exec(body, rc, r.ms)
    }

    /**
     * 执行命令：TCP 优先，失败自动走 .dfr 文件通道。
     * 各页面判断 root 状态应该用这个，而不是只走 TCP 的 exec ——
     * r.sh 活着但 rootshell 没起时，TCP 不通但文件通道是通的。
     */
    suspend fun execSmart(cmd: String, timeoutMs: Int = 8000): Exec {
        if (!tcpDown) {
            val tcp = exec(cmd, minOf(timeoutMs, 4000))
            if (tcp.ok) return tcp
            if (tcp.resultUnknown) {
                return tcp.copy(err = "TCP 已发送命令但未收到完整响应，结果未知；为避免重复执行，未自动重试。")
            }
        }
        val f = execFile(cmd, timeoutMs)
        if (!f.ok && !f.resultUnknown) {
            // 文件通道也不通（r.sh 死了），下次重新试 TCP
            tcpDown = false
        }
        return f
    }

    private fun readFileResponse(file: File, marker: String): RootFileProtocol.Response? = try {
        RandomAccessFile(file, "r").use { raf ->
            val totalBytes = raf.length()
            val tailSize = minOf(totalBytes, RootFileProtocol.RESPONSE_TAIL_BYTES.toLong()).toInt()
            if (tailSize == 0) return null
            val tailBytes = ByteArray(tailSize)
            raf.seek(totalBytes - tailSize)
            raf.readFully(tailBytes)
            val tail = String(tailBytes, Charsets.UTF_8)
            if (RootFileProtocol.parseResponse("", tail, totalBytes, marker) == null) return null

            val headSize = minOf(totalBytes, RootFileProtocol.MAX_OUTPUT_BYTES.toLong()).toInt()
            val headBytes = ByteArray(headSize)
            raf.seek(0)
            raf.readFully(headBytes)
            RootFileProtocol.parseResponse(String(headBytes, Charsets.UTF_8), tail, totalBytes, marker)
        }
    } catch (_: Exception) {
        null
    }

    private suspend fun acquireQueueLock(timeoutMs: Int): Boolean = withContext(Dispatchers.IO) {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        val pidFile = File(queueLock, "pid")
        while (SystemClock.elapsedRealtime() < deadline) {
            if (queueLock.mkdir()) {
                runCatching {
                    queueLock.setReadable(true, false)
                    queueLock.setWritable(true, false)
                    queueLock.setExecutable(true, false)
                    pidFile.writeText(Process.myPid().toString())
                    pidFile.setReadable(true, false)
                    pidFile.setWritable(true, false)
                }.onFailure {
                    pidFile.delete()
                    queueLock.delete()
                    return@withContext false
                }
                return@withContext true
            }

            val owner = runCatching { pidFile.readText().trim().toIntOrNull() }.getOrNull()
            // Another UID's /proc entry may be hidden; only ESRCH proves it is gone.
            val ownerGone = if (owner != null && owner > 0) {
                try {
                    Os.kill(owner, 0)
                    false
                } catch (e: ErrnoException) {
                    e.errno == OsConstants.ESRCH
                } catch (_: Exception) {
                    false
                }
            } else {
                false
            }
            if (ownerGone) {
                pidFile.delete()
                queueLock.delete()
                continue
            }
            // A process can be killed between mkdir() and writing its pid.
            if (owner == null && queueLock.isDirectory &&
                System.currentTimeMillis() - queueLock.lastModified() > 2_000L
            ) {
                queueLock.deleteRecursively()
                continue
            }
            delay(50)
        }
        false
    }

    private fun releaseQueueLock() {
        val pidFile = File(queueLock, "pid")
        val owner = runCatching { pidFile.readText().trim().toIntOrNull() }.getOrNull()
        if (owner == Process.myPid()) {
            pidFile.delete()
            queueLock.delete()
        }
    }

    private fun releaseQueueLockWhenComplete(out: File, marker: String) {
        queueCleanupScope.launch {
            while (true) {
                if (readFileResponse(out, marker) != null) {
                    releaseQueueLock()
                    return@launch
                }
                delay(500)
            }
        }
    }

    /**
     * Both supported daemons consume cmd/out. Keep this path shared with the su
     * session launcher: its cross-process lock, atomic publication, unique reply
     * marker and bounded reader also work with a daemon that has no q consumer.
     * A leftover q directory is not proof of a running queue implementation.
     */
    suspend fun execFile(cmd: String, timeoutMs: Int = 12000): Exec = fileLock.withLock {
        withContext(Dispatchers.IO) {
            val t0 = SystemClock.elapsedRealtime()
            if (!dirUsable()) {
                return@withContext Exec("", -1, 0, "通道目录不可写")
            }
            if (!acquireQueueLock(maxOf(2_000, timeoutMs))) {
                return@withContext Exec("", -1, SystemClock.elapsedRealtime() - t0, "Root 通道正被另一个请求使用")
            }
            var releaseLock = true
            var submitted = false
            var requestMarker: String? = null
            try {
                val marker = RootFileProtocol.newMarker()
                requestMarker = marker
                val out = File(OUT)
                val tmp = File(DIR, "cmd.app")
                tmp.writeText(RootFileProtocol.wrapCommand(cmd, marker) + "\n")
                out.delete()
                val target = File(CMD)
                if (!tmp.renameTo(target)) return@withContext Exec("", -1, 0, "投递命令失败")
                submitted = true

                val deadline = SystemClock.elapsedRealtime() + maxOf(4000, timeoutMs)
                while (SystemClock.elapsedRealtime() < deadline) {
                    val response = readFileResponse(out, marker)
                    if (response != null) {
                        return@withContext Exec(
                            response.out,
                            response.code,
                            SystemClock.elapsedRealtime() - t0,
                            truncated = response.truncated,
                        )
                    }
                    kotlinx.coroutines.delay(200)
                }
                releaseLock = false
                releaseQueueLockWhenComplete(out, marker)
                Exec("", -1, SystemClock.elapsedRealtime() - t0, "通道无响应；命令结果未知", resultUnknown = true)
            } catch (e: CancellationException) {
                if (submitted) {
                    releaseLock = false
                    requestMarker?.let { releaseQueueLockWhenComplete(File(OUT), it) }
                }
                throw e
            } catch (e: Exception) {
                Exec(
                    "", -1, SystemClock.elapsedRealtime() - t0, e.message ?: "通道异常",
                    resultUnknown = submitted,
                )
            } finally {
                if (releaseLock) releaseQueueLock()
            }
        }
    }

    /**
     * 直接把字节流塞进 rootshell 的 stdin，不走 base64。
     * 适用 CVE rootshell：它把 socket stdin 原样交给 dd，16MB 一次传完。
     */
    suspend fun upload(path: String, data: java.io.InputStream, size: Long, mode: String = "644", timeoutMs: Int = 300_000): Exec =
        tcpLock.withLock { withContext(Dispatchers.IO) {
            val t0 = SystemClock.elapsedRealtime()
            if (size <= 0) return@withContext Exec("", -1, 0, "文件为空")
            val bs = 65536
            val count = ((size + bs - 1) / bs).toInt()
            val tmp = path + ".sumy-upload"
            fun q(v: String) = "'" + v.replace("'", "'\\''") + "'"
            val cmd = "rm -f " + q(tmp) + "; dd of=" + q(tmp) + " bs=" + bs + " count=" + count +
                " 2>/dev/null; rc=\$?; truncate -s " + size + " " + q(tmp) + " 2>/dev/null; " +
                "if [ \$rc = 0 ] && [ -f " + q(tmp) + " ]; then chmod " + mode + " " + q(tmp) +
                " && mv -f " + q(tmp) + " " + q(path) + " && stat -c %s " + q(path) +
                "; else rm -f " + q(tmp) + "; echo __SUMY_UPLOAD_FAIL__; fi"
            try {
                val sock = ensureOpen()
                val mk = "__SUMYUP" + System.nanoTime() + "__"
                sock.getOutputStream().write((cmd + "\necho " + mk + "\$?\n").toByteArray())
                sock.getOutputStream().flush()
                val buf = ByteArray(64 * 1024)
                var sent = 0L
                while (sent < size) {
                    val n = data.read(buf, 0, minOf(buf.size.toLong(), size - sent).toInt())
                    if (n < 0) break
                    sock.getOutputStream().write(buf, 0, n)
                    sent += n
                }
                // dd 按 64K 对齐；不足部分补 0，再用 truncate 截回真实大小。
                var pad = count.toLong() * bs - sent
                while (pad > 0) {
                    val n = minOf(pad, buf.size.toLong()).toInt()
                    java.util.Arrays.fill(buf, 0, n, 0.toByte())
                    sock.getOutputStream().write(buf, 0, n)
                    pad -= n
                }
                sock.getOutputStream().flush()
                val raw = readUntil(sock, mk, timeoutMs)
                val idx = validIndex(raw, mk)
                if (idx < 0) Exec("", -1, SystemClock.elapsedRealtime() - t0, "上传响应标记无效")
                else {
                    val body = raw.substring(0, idx).trim()
                    Exec(body, 0, SystemClock.elapsedRealtime() - t0)
                }
            } catch (e: Exception) {
                closeQuietly()
                Exec("", -1, SystemClock.elapsedRealtime() - t0, e.message ?: "上传失败")
            }
        } }

    /** 让 uid0 的 r.sh 重新拉起 rootshell —— 手表上不接电脑也能做的一次自救。 */
    suspend fun reviveShell(): Exec = execFile(
        "if [ -x $ROOTSHELL ]; then setsid $ROOTSHELL 5555 >/dev/null 2>&1 </dev/null & echo started; " +
            "else echo missing-rootshell; fi", 8000
    )
}
