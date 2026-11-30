package com.rusty.museecho.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.rusty.museecho.gadget.DownloadControl
import com.rusty.museecho.gadget.Prefs
import com.rusty.museecho.gadget.WakeModel
import kotlinx.coroutines.launch

/**
 * First-launch offer: the wake word needs the Vosk Japanese model, which
 * used to mean a manual adb push. Offer the download once (either answer is
 * remembered); after that it lives in Setup's ウェイクワード section. The
 * file check is direct, so the offer never depends on the service running.
 */
@Composable
fun WakeModelGate(actions: UiActions) {
    val ctx = LocalContext.current
    val prefs = remember { Prefs(ctx) }
    var show by remember { mutableStateOf(!prefs.wakeModelOffered && !WakeModel.present(ctx)) }
    var progress by remember { mutableStateOf<Int?>(null) }
    var detail by remember { mutableStateOf<String?>(null) }
    var control by remember { mutableStateOf<DownloadControl?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    if (!show) return

    fun dismiss() {
        prefs.wakeModelOffered = true
        show = false
    }

    AlertDialog(
        onDismissRequest = { if (progress == null) dismiss() },
        title = { Text("ウェイクワードの音声モデル") },
        text = {
            Column {
                Text("「${actions.wakePhrase()}」での呼びかけには、日本語の音声モデル（約48MB）が必要です。\n" +
                    "今ダウンロードしますか？（あとから設定の「ウェイクワード」でもできます）")
                if (progress != null) {
                    LinearProgressIndicator(
                        progress = { (progress ?: 0) / 100f },
                        modifier = Modifier.padding(top = 12.dp),
                    )
                    Text("ダウンロード中… ${progress}%", modifier = Modifier.padding(top = 6.dp))
                    detail?.let { Text(it, modifier = Modifier.padding(top = 2.dp)) }
                }
                error?.let { Text(it, modifier = Modifier.padding(top = 8.dp)) }
            }
        },
        confirmButton = {
            TextButton(
                enabled = progress == null,
                onClick = {
                    error = null
                    progress = 0
                    val c = DownloadControl()
                    control = c
                    scope.launch {
                        val problem = actions.downloadWakeModel(c, { p -> progress = p }) { d -> detail = d }
                        progress = null
                        detail = null
                        control = null
                        if (problem == null) {
                            dismiss()
                        } else {
                            error = problem
                        }
                    }
                },
            ) { Text("ダウンロード") }
        },
        dismissButton = {
            if (progress != null) {
                // While downloading, the second button cancels the transfer.
                TextButton(onClick = { control?.cancel() }) { Text("中止") }
            } else {
                TextButton(onClick = { dismiss() }) { Text("あとで") }
            }
        },
    )
}
