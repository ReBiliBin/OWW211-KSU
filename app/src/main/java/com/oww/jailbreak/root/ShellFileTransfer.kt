package com.oww.jailbreak.root

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.util.Base64
import java.util.UUID

/** Bounded file transfer for command transports that do not expose stdin. */
internal object ShellFileTransfer {
    // The encoded command stays below Android's per-argument size limit.
    const val CHUNK_BYTES = 48 * 1024

    data class Result(
        val out: String = "",
        val code: Int = 0,
        val err: String? = null,
        val resultUnknown: Boolean = false,
    ) {
        val ok: Boolean get() = err == null && code == 0 && !resultUnknown
    }

    fun quote(value: String): String = "'" + value.replace("'", "'\"'\"'") + "'"

    fun validArguments(path: String, mode: String): Boolean =
        path.isNotEmpty() && '\u0000' !in path && mode.matches(Regex("[0-7]{3,4}"))

    suspend fun write(
        path: String,
        input: InputStream,
        mode: String,
        execute: suspend (String, Int) -> Result,
        nowMillis: () -> Long = { System.nanoTime() / 1_000_000L },
        chunkBytes: Int = CHUNK_BYTES,
        deadlineMillis: Long = 60_000L,
    ): Result {
        var completed = false
        var unknown = false
        var inFlight = false
        return try {
            input.use { data ->
                if (!validArguments(path, mode)) return@use Result(code = -1, err = "写入路径或文件权限无效")
                val temporary = path + ".sumy-" + UUID.randomUUID() + ".tmp"
                val destination = quote(path)
                val staging = quote(temporary)
                val deadline = nowMillis() + deadlineMillis

                suspend fun run(command: String): Result {
                    val remaining = deadline - nowMillis()
                    if (remaining <= 0) return Result(code = 124, err = "文件传输超时")
                    inFlight = true
                    val result = execute(command, remaining.coerceAtMost(60_000L).toInt())
                    inFlight = false
                    unknown = unknown || result.resultUnknown
                    return if (result.resultUnknown && result.err == null) {
                        result.copy(err = "文件写入结果未知")
                    } else if (result.code != 0 && result.err == null) {
                        result.copy(err = "写入失败 exit " + result.code)
                    } else result
                }

                try {
                    val prepare = run("umask 077; [ ! -d " + destination + " ] && : > " + staging)
                    if (!prepare.ok) return@use prepare
                    val buffer = ByteArray(chunkBytes.coerceAtLeast(1))
                    val encoder = Base64.getEncoder()
                    while (true) {
                        var count = data.read(buffer)
                        if (count < 0) break
                        if (count == 0) {
                            val single = data.read()
                            if (single < 0) break
                            buffer[0] = single.toByte()
                            count = 1
                        }
                        val encoded = encoder.encodeToString(if (count == buffer.size) buffer else buffer.copyOf(count))
                        val append = run("printf '%s' '" + encoded + "' | base64 -d >> " + staging)
                        if (!append.ok) return@use append
                    }
                    val commit = run("[ ! -d " + destination + " ] && chmod " + mode + " " + staging +
                        " && mv -f " + staging + " " + destination + " && [ -f " + destination + " ]")
                    completed = commit.ok
                    commit
                } catch (cancelled: CancellationException) {
                    // A cancelled request may already be executing; do not submit more commands.
                    unknown = true
                    throw cancelled
                } catch (failure: Exception) {
                    Result(code = -1, err = failure.message ?: "写入失败", resultUnknown = unknown || inFlight)
                } finally {
                    if (!completed && !unknown && !inFlight) {
                        withContext(NonCancellable) {
                            runCatching { execute("rm -f " + staging, 2_000) }
                        }
                    }
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            // use() closes after the transfer body, so close failures need this
            // outer boundary as well. Preserve whether the destination committed.
            val prefix = if (completed) "文件已写入，但关闭输入流失败：" else "文件写入或关闭输入流失败："
            Result(code = if (completed) 0 else -1, err = prefix +
                (failure.message ?: failure.javaClass.simpleName), resultUnknown = unknown || inFlight)
        }
    }
}
