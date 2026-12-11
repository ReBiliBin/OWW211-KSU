package com.oww.jailbreak.root

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Owns temporary setting writes and restores a verified safe baseline before returning. */
internal class HiddenApiSettingsGuard(
    private val store: Store,
    private val journal: Journal,
) {
    interface Store {
        fun read(): String?
        fun write(value: String?): Boolean
    }

    /** save/clear must durably commit, not enqueue an asynchronous preference write. */
    interface Journal {
        fun load(): Baseline?
        fun save(baseline: Baseline): Boolean
        fun clear(): Boolean
    }

    data class Baseline(val value: String?)

    enum class Outcome(val safe: Boolean) {
        UNCHANGED(true), RESTORED(true), READ_FAILED(false), WRITE_FAILED(false),
        VERIFY_FAILED(false), JOURNAL_FAILED(false), UNKNOWN_UNSAFE_VALUE(false),
    }

    class Failure(val outcome: Outcome) : Exception("Hidden API setting: $outcome")

    private val mutex = Mutex()

    suspend fun recover(): Outcome = withContext(NonCancellable) {
        mutex.withLock { recoverLocked() }
    }

    suspend fun <T> withTemporarySetting(action: suspend (write: (String) -> Unit) -> T): T =
        mutex.withLock {
            val recovered = withContext(NonCancellable) { recoverLocked() }
            if (!recovered.safe) throw Failure(recovered)
            val baseline = try {
                store.read()
            } catch (_: Exception) {
                throw Failure(Outcome.READ_FAILED)
            }
            if (isUnsafeBaseline(baseline)) throw Failure(Outcome.UNKNOWN_UNSAFE_VALUE)
            if (!attempt { journal.save(Baseline(baseline)) }) throw Failure(Outcome.JOURNAL_FAILED)
            val ownedValues = mutableSetOf(baseline)
            try {
                action { value ->
                    ownedValues += value
                    if (!attempt { store.write(value) }) throw Failure(Outcome.WRITE_FAILED)
                    if (!attempt { store.read() == value }) throw Failure(Outcome.VERIFY_FAILED)
                }
            } finally {
                // A cancelled UI job must still finish restoration and its read-back.
                val restored = withContext(NonCancellable) {
                    val current = try { store.read() } catch (_: Exception) { null }
                    if (!current.isNullOrEmpty() && current !in ownedValues && !isUnsafeBaseline(current)) {
                        if (attempt { journal.clear() }) Outcome.UNCHANGED else Outcome.JOURNAL_FAILED
                    } else {
                        restoreLocked(baseline, true)
                    }
                }
                if (!restored.safe) throw Failure(restored)
            }
        }

    private fun recoverLocked(): Outcome {
        val pending: Baseline?
        val current: String?
        try {
            pending = journal.load()
            current = store.read()
        } catch (_: Exception) {
            return Outcome.READ_FAILED
        }
        if (pending != null) {
            // Preserve a normal value changed by another owner while this process was absent.
            if (!current.isNullOrEmpty() && !isUnsafeBaseline(current) && current != pending.value) {
                return if (attempt { journal.clear() }) Outcome.UNCHANGED else Outcome.JOURNAL_FAILED
            }
            if (isUnsafeBaseline(current) && !isLegacyPayload(current)) {
                return Outcome.UNKNOWN_UNSAFE_VALUE
            }
            val original = pending.value
            return restoreLocked(if (isUnsafeBaseline(original)) "" else original, true)
        }
        return when {
            isLegacyPayload(current) -> restoreLocked("", false)
            isUnsafeBaseline(current) -> Outcome.UNKNOWN_UNSAFE_VALUE
            else -> Outcome.UNCHANGED
        }
    }

    private fun restoreLocked(baseline: String?, clearJournal: Boolean): Outcome {
        if (!attempt { store.write(baseline) }) return Outcome.WRITE_FAILED
        // Preserve null (missing) versus empty; a read must exactly match the saved baseline.
        if (!attempt { store.read() == baseline }) return Outcome.VERIFY_FAILED
        if (clearJournal && !attempt { journal.clear() }) return Outcome.JOURNAL_FAILED
        return Outcome.RESTORED
    }

    private inline fun attempt(block: () -> Boolean): Boolean = try {
        block()
    } catch (_: Exception) {
        false
    }

    companion object {
        // Exact truncated residue reported on affected watches, or this tool's fixed multiline header.
        // A normal exemption sharing only the method-name prefix must remain untouched.
        fun isLegacyPayload(value: String?): Boolean = value == "LClass1;->method1(" ||
            value?.startsWith("LClass1;->method1(\n12\n--runtime-args\n--invoke-with\n") == true
        private fun isUnsafeBaseline(value: String?): Boolean =
            isLegacyPayload(value) || value?.any { it == '\n' || it == '\r' || it == '\u0000' } == true
    }
}
