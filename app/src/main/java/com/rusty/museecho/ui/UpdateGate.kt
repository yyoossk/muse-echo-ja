package com.rusty.museecho.ui

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.rusty.museecho.BuildConfig
import com.rusty.museecho.update.GithubRelease
import com.rusty.museecho.update.GithubUpdater
import kotlinx.coroutines.launch

/** Process-level guards: check once per launch, and a tag the user put off is not offered again this launch. */
private object UpdateGateState {
    var checked = false
    var dismissedTag: String? = null
}

private enum class UpdateStage { NONE, OFFER, NEED_PERMISSION, DOWNLOADING, FAILED }

/**
 * The GitHub auto-update prompt, checked once when the app starts. Silent
 * when offline, up to date, or the check fails in any way.
 */
@Composable
fun GithubUpdateGate() {
    // On the Amazon Echo the auto-update feature is removed (user's
    // instruction, 2026-12-06): no automatic check ever runs and no
    // offer can appear. The manual 「更新を確認」 in Setup calls
    // GithubUpdater.checkDetailed() directly and is unaffected, on
    // every device.
    if (com.rusty.museecho.gadget.DeviceKind.isEchoDevice()) return
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var release by remember { mutableStateOf<GithubRelease?>(null) }
    var stage by remember { mutableStateOf(UpdateStage.NONE) }

    LaunchedEffect(Unit) {
        if (UpdateGateState.checked) return@LaunchedEffect
        UpdateGateState.checked = true
        // Round-2 lightweighting: the automatic check waits a few
        // seconds after launch, so startup and the recogniser preload
        // are not competing with it. The manual check in Setup is
        // unaffected, and the check still runs once per launch.
        kotlinx.coroutines.delay(15_000L)
        // The user's update-check window: outside it, the automatic check
        // stays silent (the manual check in Setup always runs).
        val prefs = com.rusty.museecho.gadget.Prefs(ctx.applicationContext)
        if (!com.rusty.museecho.update.UpdateWindow.isAllowed(
                prefs.updateWindowEnabled, prefs.updateWindowStart, prefs.updateWindowEnd,
                java.time.LocalTime.now(),
            )
        ) {
            com.rusty.museecho.gadget.GadgetState.log("更新確認の時間帯ではないため、自動の更新確認を省略しました")
            return@LaunchedEffect
        }
        // Only a validated network earns the attempt (round-9
        // lightweighting, see UpdateGatePolicy): without one the
        // check waits for connectivity instead of firing a request
        // that can only fail.
        val appCtx = ctx.applicationContext
        suspend fun runUpdateCheck() {
            val found = GithubUpdater(appCtx).check()
            if (found != null && found.tag != UpdateGateState.dismissedTag &&
                found.tag != com.rusty.museecho.update.UpdateSkip.skippedTag(appCtx)
            ) {
                release = found
                stage = UpdateStage.OFFER
            }
        }
        if (com.rusty.museecho.update.UpdateGatePolicy.shouldAttempt(
                com.rusty.museecho.update.isValidated(appCtx))
        ) {
            runUpdateCheck()
        } else {
            com.rusty.museecho.gadget.GadgetState.log("ネットワークが未検証のため、自動の更新確認を接続待ちにしました")
            com.rusty.museecho.update.awaitValidated(appCtx) {
                scope.launch { runUpdateCheck() }
            }
        }
    }

    fun startUpdate() {
        val rel = release ?: return
        val updater = GithubUpdater(ctx.applicationContext)
        if (!updater.canInstall()) {
            stage = UpdateStage.NEED_PERMISSION
            return
        }
        stage = UpdateStage.DOWNLOADING
        scope.launch {
            try {
                // Safety net first: keep the pre-update settings on the
                // device before the new build goes on. Never blocks: a
                // failed save just means no backup this time.
                val saved = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    com.rusty.museecho.update.PreUpdateBackup.save(ctx.applicationContext)
                }
                if (saved) com.rusty.museecho.gadget.GadgetState.log("更新の前に、設定のバックアップを保存しました")
                val apk = updater.download(rel)
                updater.install(apk)
                stage = UpdateStage.NONE
            } catch (e: Exception) {
                stage = UpdateStage.FAILED
            }
        }
    }

    when (stage) {
        UpdateStage.OFFER -> {
            val rel = release
            if (rel == null) {
                stage = UpdateStage.NONE
            } else {
                AlertDialog(
                    onDismissRequest = {
                        UpdateGateState.dismissedTag = rel.tag
                        stage = UpdateStage.NONE
                    },
                    title = { Text("新しいバージョンがあります") },
                    text = {
                        androidx.compose.foundation.layout.Column {
                            Text("新しいバージョン（タグ ${rel.tag}）が公開されています。\n" +
                                "今のバージョン: タグ ${BuildConfig.BUILD_TAG}（${BuildConfig.VERSION_NAME}）")
                            TextButton(onClick = {
                                com.rusty.museecho.update.UpdateSkip.skip(ctx.applicationContext, rel.tag)
                                stage = UpdateStage.NONE
                            }) { Text("この版は表示しない") }
                        }
                    },
                    confirmButton = { TextButton(onClick = { startUpdate() }) { Text("更新する") } },
                    dismissButton = {
                        TextButton(onClick = {
                            UpdateGateState.dismissedTag = rel.tag
                            stage = UpdateStage.NONE
                        }) { Text("あとで") }
                    },
                )
            }
        }
        UpdateStage.NEED_PERMISSION -> AlertDialog(
            onDismissRequest = { stage = UpdateStage.NONE },
            title = { Text("インストールの許可が必要です") },
            text = {
                Text("更新をインストールするには、このアプリからのインストールを許可してください。\n" +
                    "設定画面で「このアプリからのインストールを許可」をオンにしてから、もう一度お試しください。")
            },
            confirmButton = {
                TextButton(onClick = {
                    runCatching { ctx.startActivity(GithubUpdater(ctx.applicationContext).installPermissionIntent()) }
                    stage = UpdateStage.NONE
                }) { Text("設定を開く") }
            },
            dismissButton = { TextButton(onClick = { stage = UpdateStage.NONE }) { Text("キャンセル") } },
        )
        UpdateStage.DOWNLOADING -> AlertDialog(
            onDismissRequest = {},
            title = { Text("更新をダウンロード中…") },
            text = {
                androidx.compose.foundation.layout.Row(
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator()
                    Text("  ダウンロードが終わると、インストールの確認画面が出ます。",
                        modifier = androidx.compose.ui.Modifier.padding(start = 12.dp))
                }
            },
            confirmButton = {},
        )
        UpdateStage.FAILED -> AlertDialog(
            onDismissRequest = { stage = UpdateStage.NONE },
            title = { Text("更新に失敗しました") },
            text = { Text("通信状態を確認して、もう一度お試しください。") },
            confirmButton = { TextButton(onClick = { stage = UpdateStage.NONE }) { Text("閉じる") } },
        )
        UpdateStage.NONE -> {}
    }
}
