package com.oww.jailbreak.root

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Serializes initial deployment and foreground recovery without restarting a live daemon. */
internal class DaemonDeployment {
    private val mutex = Mutex()

    suspend fun ensureRunning(
        probe: suspend () -> Boolean?,
        stage: suspend () -> Boolean,
        start: suspend () -> Boolean,
    ): Boolean = mutex.withLock {
        // A caller can have waited behind the initial deployment since its last status snapshot.
        when (probe()) {
            true -> true
            null -> false
            false -> {
                if (!stage()) return@withLock false
                // Staging can take several shell round trips; do not launch a duplicate if
                // another owner made the daemon available in the meantime.
                when (probe()) {
                    true -> true
                    null -> false
                    false -> start()
                }
            }
        }
    }

    companion object {
        // Android ps reports argv[0], while sumyd sets this exact /proc comm with prctl.
        const val COUNT_COMMAND = "cat /proc/[0-9]*/comm 2>/dev/null | grep -c '^SuMyOWW212$'"
        const val PROBE_COMMAND = "echo DAEMON_\$(cat /proc/[0-9]*/comm 2>/dev/null | grep -c '^SuMyOWW212$')"
        private val probeLine = Regex("DAEMON_([0-9]+)")

        /** Missing or malformed output is unknown, not evidence that the daemon is absent. */
        fun runningFromOutput(output: String): Boolean? = output.lineSequence()
            .mapNotNull { probeLine.matchEntire(it.trim())?.groupValues?.get(1)?.toLongOrNull() }
            .lastOrNull()
            ?.let { it > 0 }
    }
}
