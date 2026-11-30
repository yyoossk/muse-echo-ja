package com.rusty.museecho.gadget

/**
 * What the user was just doing — the screen on show and the last thing
 * they did — kept so an error record can say where it happened. A report
 * that reads "ウェイクワードが止まっていた" is a guess; the same line
 * with "直前の状態：画面：天気予報／操作：音声で質問（3秒前）" is a
 * diagnosis. Fed from the few places that mark a real user action (page
 * changes, talking, offline commands, stopping speech, opening Setup);
 * read by [ErrorLog] through its context provider.
 */
object LastContext {
    @Volatile
    private var screen: String? = null

    @Volatile
    private var action: String? = null

    @Volatile
    private var actionAtMs: Long = 0

    fun noteScreen(name: String) {
        screen = name
    }

    fun noteAction(label: String, nowMs: Long) {
        action = label
        actionAtMs = nowMs
    }

    /** The context line for an error recorded at [nowMs]; null when nothing is known yet. */
    fun describe(nowMs: Long): String? =
        format(screen, action, if (actionAtMs > 0) ((nowMs - actionAtMs) / 1000).coerceAtLeast(0) else null)

    /** The line itself, kept separate so the wording is unit-testable. */
    fun format(screen: String?, action: String?, actionSecondsAgo: Long?): String? {
        val parts = mutableListOf<String>()
        screen?.takeIf { it.isNotBlank() }?.let { parts += "画面：$it" }
        action?.takeIf { it.isNotBlank() }?.let { a ->
            parts += if (actionSecondsAgo != null) "操作：$a（${actionSecondsAgo}秒前）" else "操作：$a"
        }
        return if (parts.isEmpty()) null else "直前の状態：" + parts.joinToString("／")
    }

    /** Test hook: forget everything (the object is process-wide). */
    fun reset() {
        screen = null
        action = null
        actionAtMs = 0
    }
}
