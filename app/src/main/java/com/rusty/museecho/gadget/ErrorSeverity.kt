package com.rusty.museecho.gadget

/**
 * How bad one error-log entry is, so the Setup viewer can colour the
 * record: a crash is not the same weight as the watchdog quietly
 * restarting something. Entries are plain text (see [ErrorLog]), so the
 * severity is read back out of the wording the writers already use —
 * the crash handler's "CRASH" prefix, and the failure words （失敗 /
 * 異常 / 壊れ / failed) in the messages recorded for real problems.
 * Anything else in the record is a notice worth keeping (a recovery, a
 * long disconnection), shown as a warning. Pure logic, unit-tested.
 */
enum class ErrorSeverity {
    CRASH, ERROR, WARNING;

    companion object {
        fun of(entry: String): ErrorSeverity = when {
            entry.contains("CRASH") -> CRASH
            entry.contains("失敗") || entry.contains("異常") || entry.contains("壊れ") ||
                entry.contains("failed", ignoreCase = true) -> ERROR
            else -> WARNING
        }
    }
}
