package com.rusty.museecho.gadget

import org.junit.Assert.assertEquals
import org.junit.Test

class ErrorSeverityTest {

    @Test
    fun crashEntriesAreCrashes() {
        assertEquals(ErrorSeverity.CRASH, ErrorSeverity.of("2026-11-30 01:02:03  CRASH in main: IllegalStateException: x @ Foo.bar"))
    }

    @Test
    fun failureWordingIsAnError() {
        assertEquals(ErrorSeverity.ERROR, ErrorSeverity.of("2026-11-30 01:02:03  チャットに失敗： timeout"))
        assertEquals(ErrorSeverity.ERROR, ErrorSeverity.of("2026-11-30 01:02:03  update failed: 404"))
        assertEquals(ErrorSeverity.ERROR, ErrorSeverity.of("2026-11-30 01:02:03  内蔵音声の自動テストで異常が見つかりました"))
        assertEquals(ErrorSeverity.ERROR, ErrorSeverity.of("2026-11-30 01:02:03  ウェイクワードのモデルが壊れているようです"))
    }

    @Test
    fun recoveryNotesAreWarnings() {
        assertEquals(ErrorSeverity.WARNING, ErrorSeverity.of("2026-11-30 01:02:03  ウェイクワードが止まっていたので再起動しました"))
        assertEquals(ErrorSeverity.WARNING, ErrorSeverity.of("2026-11-30 01:02:03  12 分間切断していたので再接続します"))
    }
}
