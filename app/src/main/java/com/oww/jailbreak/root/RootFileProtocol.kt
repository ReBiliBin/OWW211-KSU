package com.oww.jailbreak.root

import java.util.UUID

/** Helpers for correlating replies from the single-slot .dfr command channel. */
internal object RootFileProtocol {
    const val MAX_OUTPUT_BYTES = 256 * 1024
    const val RESPONSE_TAIL_BYTES = 1024

    data class Response(
        val out: String,
        val code: Int,
        val truncated: Boolean,
    )

    fun newMarker(): String = "__SUMY_DONE_" + UUID.randomUUID().toString().replace("-", "")

    /** Run the snippet in a child shell so an inner exit cannot skip its completion marker. */
    fun wrapCommand(command: String, marker: String): String = buildString {
        append("(\n")
        append(command)
        append("\n)\n")
        append("__sumy_exec_rc=\$?\n")
        append("printf '\\n")
        append(marker)
        append(":%s\\n' \"\$__sumy_exec_rc\"\n")
        append("exit \"\$__sumy_exec_rc\"")
    }

    /** Returns null until this request's marker and r.sh's final rc line are both present. */
    fun parseResponse(head: String, tail: String, totalBytes: Long, marker: String): Response? {
        val markerLine = Regex("(?m)^" + Regex.escape(marker) + ":(-?\\d+)\\r?$")
        val markerMatch = markerLine.find(tail) ?: return null
        val commandCode = markerMatch.groupValues[1].toIntOrNull() ?: return null
        val rshRcLine = Regex("(?m)^--- rc=(-?\\d+) ---\\r?$")
        val rshRc = rshRcLine.find(tail, markerMatch.range.last + 1) ?: return null
        if (rshRc.groupValues[1].toIntOrNull() != commandCode) return null

        val markerInHead = markerLine.find(head)
        val output = (if (markerInHead != null) head.substring(0, markerInHead.range.first) else head).trim()
        val truncated = totalBytes > MAX_OUTPUT_BYTES
        return Response(
            out = if (truncated) "$output\n[output truncated at 256 KiB]" else output,
            code = commandCode,
            truncated = truncated,
        )
    }
}
