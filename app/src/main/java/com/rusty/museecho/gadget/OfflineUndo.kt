package com.rusty.museecho.gadget

/**
 * The inverse of an offline device command, for 「今のなし」 ("undo
 * that"): built from the state *before* the command runs, so undoing
 * restores what was there, not just the opposite step. Volume and
 * brightness undo to the exact previous level (a step that was clamped
 * at the top doesn't drift down on undo), a page change returns to the
 * page that was showing, mute un-mutes to the previous volume, and the
 * screen toggles back. Null when the command changed nothing that can
 * be restored (e.g. "go to" the page already showing).
 */
object OfflineUndo {
    /** Page labels for the undo answer, matching OfflineAssistant's page words. */
    val PAGE_LABELS = mapOf(0 to "ホーム", 1 to "カレンダー", 3 to "天気予報", 8 to "ブロブ", 9 to "ご近所")

    fun inverse(
        cmd: OfflineAssistant.DeviceCommand,
        volumeNow: Int,
        brightnessNow: Int?,
        pageNow: Int,
    ): OfflineAssistant.DeviceCommand? = when (cmd.kind) {
        OfflineAssistant.DeviceCommand.Kind.PAGE ->
            if (cmd.pageId != pageNow) {
                OfflineAssistant.DeviceCommand.page(pageNow, PAGE_LABELS[pageNow] ?: "前のページ")
            } else {
                null
            }
        OfflineAssistant.DeviceCommand.Kind.VOLUME -> when {
            cmd.mute || cmd.absolute >= 0 || cmd.delta != 0 ->
                OfflineAssistant.DeviceCommand.volumeSet(volumeNow)
            else -> null
        }
        OfflineAssistant.DeviceCommand.Kind.BRIGHTNESS -> when {
            cmd.absolute >= 0 -> brightnessNow?.let { OfflineAssistant.DeviceCommand.brightnessSet(it) }
            cmd.delta != 0 -> brightnessNow?.let { OfflineAssistant.DeviceCommand.brightnessSet(it) }
                ?: OfflineAssistant.DeviceCommand.brightness(-cmd.delta)
            else -> null
        }
        OfflineAssistant.DeviceCommand.Kind.SCREEN ->
            OfflineAssistant.DeviceCommand.screen(!cmd.screenOff)
    }

    /** The phrases that ask for the last device command to be undone (compact text). */
    fun isUndoPhrase(t: String): Boolean =
        t.contains("今のなし") || t.contains("いまのなし") || t.contains("今の無し") ||
            t.contains("元に戻して") || t.contains("もとに戻して") ||
            t == "取り消し" || t == "取り消して"
}
