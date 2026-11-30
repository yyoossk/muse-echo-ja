package com.rusty.museecho.ui

import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.foundation.border
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.LaunchedEffect
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rusty.museecho.BuildConfig
import com.rusty.museecho.gadget.BlePairing
import com.rusty.museecho.gadget.BrightnessMode
import com.rusty.museecho.gadget.DownloadControl
import com.rusty.museecho.gadget.ErrorLog
import com.rusty.museecho.gadget.GadgetState
import com.rusty.museecho.gadget.Link
import com.rusty.museecho.gadget.BuiltinVoice
import com.rusty.museecho.gadget.Prefs
import com.rusty.museecho.gadget.TtsEngineChoice
import com.rusty.museecho.gadget.TtsRouting
import com.rusty.museecho.integrations.AutoExport
import com.rusty.museecho.integrations.AutoExportFreq
import com.rusty.museecho.update.GithubCheck
import com.rusty.museecho.update.GithubRelease
import com.rusty.museecho.update.GithubUpdater
import com.rusty.museecho.update.UpdateSkip
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/** The settings index: (section id, chip label) in column order. Sections that aren't showing are left out. */
private val SECTION_INDEX: List<Pair<String, String>> = listOf(
    "muse" to "Muse", "token" to "トークン", "pairing" to "ペアリング", "dispname" to "名前",
    "laptop" to "ノートPC", "quick" to "クイックアクション", "clockface" to "文字盤", "frame" to "フォトフレーム",
    "still" to "静止", "energy" to "元気", "wakesens" to "感度", "wake" to "ウェイクワード",
    "behaviour" to "動作", "weatherloc" to "天気の場所", "update" to "アップデート", "backup" to "バックアップ",
    "theme" to "テーマ", "background" to "背景", "pages" to "ページ", "home" to "ホームと部屋",
    "wellness" to "健康", "night" to "夜間画面", "quiet" to "おやすみ時間", "errors" to "エラー記録",
)

/** Pairing, SDK token, preferences and the connection log, as a two-column overlay. */
@Composable
fun SetupPanel(actions: UiActions, onClose: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember { Prefs(context) }
    val link by GadgetState.link.collectAsState()
    val linkDetail by GadgetState.linkDetail.collectAsState()
    val ble by GadgetState.ble.collectAsState()
    val bleDetail by GadgetState.bleDetail.collectAsState()
    val log by GadgetState.log.collectAsState()
    // Re-read on each link change: pairing and token state live in files.
    val paired = remember(link, ble) { actions.isPaired() }
    var hasToken by remember(link, ble) { mutableStateOf(actions.hasToken()) }
    var token by remember { mutableStateOf("") }
    var tokenMessage by remember { mutableStateOf<String?>(null) }
    var speak by remember { mutableStateOf(prefs.speakReplies) }
    var front by remember { mutableStateOf(prefs.comeToFront) }
    var confirmUnpair by remember { mutableStateOf(false) }
    var pairingExportMsg by remember { mutableStateOf<String?>(null) }
    var pairingExported by remember { mutableStateOf<List<String>?>(null) }
    var showPairing by remember { mutableStateOf(false) }
    var followUp by remember { mutableStateOf(prefs.followUp) }
    var museMsgs by remember { mutableStateOf(prefs.showMuseInitiated) }
    var gadgetAlerts by remember { mutableStateOf(prefs.showGadgetAlerts) }
    var serverPill by remember { mutableStateOf(prefs.showServerPill) }
    var quietOn by remember { mutableStateOf(prefs.quietEnabled) }
    var quietStart by remember { mutableStateOf(prefs.quietStart) }
    var quietEnd by remember { mutableStateOf(prefs.quietEnd) }
    var quietStartWknd by remember { mutableStateOf(prefs.quietStartWeekend) }
    var quietEndWknd by remember { mutableStateOf(prefs.quietEndWeekend) }
    var quietDimOn by remember { mutableStateOf(prefs.quietDim) }
    var quietMessage by remember { mutableStateOf<String?>(null) }
    var brief by remember { mutableStateOf(prefs.morningBrief) }
    var wakeSens by remember { mutableStateOf(actions.wakeSensitivity()) }
    var frameDelay by remember { mutableStateOf(actions.frameDelayMin()) }
    var nightOff by remember { mutableStateOf(prefs.nightOffMin) }
    var hubHost by remember { mutableStateOf(actions.hubHost()) }
    var updateMessage by remember { mutableStateOf<String?>(null) }
    val pendingUpdate by GadgetState.update.collectAsState()
    val photoCount = remember { actions.framePhotos().size }
    val savedActions = remember { actions.allDayQuickActions() }
    val qaLabels = remember { androidx.compose.runtime.mutableStateListOf(*Array(4) { savedActions.getOrNull(it)?.label.orEmpty() }) }
    val qaPrompts = remember { androidx.compose.runtime.mutableStateListOf(*Array(4) { savedActions.getOrNull(it)?.prompt.orEmpty() }) }
    var qaMessage by remember { mutableStateOf<String?>(null) }
    val uiScope = androidx.compose.runtime.rememberCoroutineScope()
    var weatherMessage by remember { mutableStateOf<String?>(null) }
    // Not remembered: recomputed on every recomposition, so a stale "false"
    // (from before Bluetooth was toggled or the stack recovered) can't
    // outlive its cause while the panel stays open.
    val bleOk = actions.blePairingSupported()
    val museName by GadgetState.museName.collectAsState()
    var nameField by remember { mutableStateOf(museName) }
    var laptopHost by remember { mutableStateOf(actions.laptopHost()) }
    var laptopToken by remember { mutableStateOf("") }
    var hasLaptopToken by remember { mutableStateOf(actions.hasLaptopToken()) }
    var laptopMessage by remember { mutableStateOf<String?>(null) }
    var wakeOn by remember { mutableStateOf(actions.wakeWordEnabled()) }
    var wakePhrase by remember { mutableStateOf(actions.wakePhrase()) }
    var wakeMessage by remember { mutableStateOf<String?>(null) }
    var wakeModel by remember { mutableStateOf(actions.wakeModelPresent()) }
    // The settings column's scroll position and where each section starts,
    // for the index at the top of the column.
    val settingsScroll = rememberScrollState()
    val sectionOffsets = remember { mutableStateMapOf<String, Int>() }

    // Collapsible sections: a section's rows are composed only while the
    // section is open, so opening the panel no longer builds all 100+
    // settings rows up front — on the Echo (MT8163, 1 GB) that first
    // composition was the slow part. The open sections are kept as a
    // comma-separated id list in rememberSaveable state; null means
    // "nothing toggled yet", in which case only the first section is open.
    var expandedCsv by rememberSaveable { mutableStateOf<String?>(null) }
    val firstSectionId = if (paired && !showPairing) "muse" else "token"
    fun sectionExpanded(id: String): Boolean =
        expandedCsv?.let { id in it.split(',') } ?: (id == firstSectionId)
    fun setSectionExpanded(id: String, open: Boolean) {
        val current = expandedCsv?.split(',')?.filter { it.isNotEmpty() } ?: listOf(firstSectionId)
        val next = if (open) (current + id).distinct() else current - id
        expandedCsv = next.joinToString(",")
    }

    /**
     * One collapsible settings section. The header row (the section title
     * plus a ▸/▾ affordance, in the panel's existing style) is always
     * composed and records its offset in the settings column for the
     * index; the body runs only while the section is open.
     */
    @Composable
    fun Section(id: String, title: String, content: @Composable () -> Unit) {
        val open = sectionExpanded(id)
        Row(
            Modifier.fillMaxWidth().clickable { setSectionExpanded(id, !open) }
                .onGloballyPositioned { sectionOffsets[id] = it.positionInParent().y.roundToInt() },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.weight(1f)) { SectionTitle(title) }
            Text(
                if (open) "▾" else "▸",
                color = Palette.muted, fontSize = 14.sp,
                modifier = Modifier.padding(top = 10.dp, bottom = 4.dp),
            )
        }
        if (open) content()
    }

    val pairingExportLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            context.contentResolver.takePersistableUriPermission(
                uri,
                android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        }
        pairingExportMsg = "書き出しています…"
        pairingExported = null
        uiScope.launch {
            val (written, error) = actions.exportPairing(uri.toString())
            if (error != null) {
                pairingExportMsg = error
            } else {
                pairingExportMsg = null
                pairingExported = written
            }
        }
    }

    /**
     * The pairing-info export button and its result lines, shared by the
     * paired summary at the top of the panel and the pairing section: pair
     * on a device whose Bluetooth works, export, and move the files to a
     * device that cannot host the pairing itself.
     */
    @Composable
    fun PairingExportRow() {
        TextButton(onClick = {
            if (actions.pairingStateFiles().isEmpty()) {
                pairingExported = null
                pairingExportMsg = "まだ書き出すペアリング情報がありません。先にこの端末でペアリングしてください。"
            } else {
                pairingExportLauncher.launch(null)
            }
        }) { Text("ペアリング情報を書き出す") }
        pairingExportMsg?.let { Body(it, Palette.muted) }
        pairingExported?.let { names ->
            Body("ペアリング情報を書き出しました（${names.joinToString("、")}）。", Palette.teal)
            Body("これらのファイルはペアリングの鍵そのものです。取り扱いに注意してください。" +
                "同じ情報を2台で同時に使わないでください（移した先で使うときは、元の端末のアプリは止めてください）。", Palette.amber)
        }
    }

    Box(Modifier.fillMaxSize().background(Palette.night)) {
        Row(Modifier.fillMaxSize().padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 12.dp)) {
            Column(Modifier.weight(1.15f).fillMaxHeight().verticalScroll(settingsScroll)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Muse ガジェットの設定", color = Palette.ink, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = onClose) { Text("完了") }
                }
                Body("この Echo Show は ${actions.bleName()}（${actions.nodeId()}）です。", Palette.muted)
                var pinMessage by remember { mutableStateOf<String?>(null) }
                TextButton(onClick = { pinMessage = actions.pinToHomeScreen() }) { Text("Muse Echo をホーム画面に追加") }
                pinMessage?.let { Body(it, Palette.muted) }

                // The index: one chip per section that's actually showing;
                // tapping scrolls the column to it.
                Body("目次（タップでその項目へ移動）", Palette.muted)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(vertical = 4.dp),
                ) {
                    SECTION_INDEX.filter { it.first in sectionOffsets }.forEach { (id, label) ->
                        Text(
                            label,
                            color = Palette.ink,
                            fontSize = 13.sp,
                            modifier = Modifier
                                .background(Palette.card, RoundedCornerShape(50))
                                .clickable {
                                    // Expand the target section first, so the
                                    // jump lands with its rows visible (a
                                    // collapsed section is only its header).
                                    // The header's own offset doesn't move
                                    // when it expands, so it can be read now.
                                    setSectionExpanded(id, true)
                                    uiScope.launch { settingsScroll.animateScrollTo(sectionOffsets[id] ?: 0) }
                                }
                                .padding(horizontal = 12.dp, vertical = 7.dp),
                        )
                    }
                }

                if (paired && !showPairing) {
                    Section("muse", "Muse") {
                        Body("ペアリング済み ✓  ${if (link == Link.CONNECTED) "$museName に接続しました。" else linkDetail.ifEmpty { "接続中…" }}", Palette.teal)
                        if (confirmUnpair) {
                            Body("トークンとペアリングが消えて、最初の設定画面に戻ります（アプリが再起動します）。設定はそのまま残ります。", Palette.amber)
                        }
                        Spacer(Modifier.height(6.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = actions::reconnect) { Text("再接続") }
                            if (confirmUnpair) {
                                Button(onClick = { actions.unpair(); confirmUnpair = false }) { Text("本当に解除する") }
                            } else {
                                OutlinedButton(onClick = { confirmUnpair = true }) { Text("ペアリング解除") }
                            }
                            TextButton(onClick = { showPairing = true }) { Text("トークンとペアリング…") }
                        }
                        PairingExportRow()
                    }
                } else {
                    Section("token", "1 · SDKトークン") {
                        if (hasToken) {
                            Body("保存済み ✓ 下で差し替えられます。", Palette.teal)
                        } else {
                            Body("gadgets.muse.ai → Account → SDK tokens で取得して、ここに貼ってください。" +
                                "または: adb push sdk_token /sdcard/Android/data/com.rusty.museecho/files/ してアプリを再起動。")
                        }
                        Spacer(Modifier.height(6.dp))
                        OutlinedButton(onClick = {
                            runCatching {
                                context.startActivity(
                                    android.content.Intent(android.content.Intent.ACTION_VIEW,
                                        android.net.Uri.parse("https://gadgets.muse.ai"))
                                        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                            }
                        }) { Text("トークンの取得ページを開く（gadgets.muse.ai）") }
                        Body("開いたページで Account → SDK tokens を選ぶと、トークンを発行してコピーできます。コピーしたら、この画面に戻って下の欄に貼ってください。", Palette.muted)
                        Spacer(Modifier.height(6.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(
                                value = token, onValueChange = { token = it; tokenMessage = null },
                                placeholder = { Text("mgst_…") }, singleLine = true, modifier = Modifier.weight(1f),
                            )
                            Spacer(Modifier.width(8.dp))
                            Button(onClick = {
                                tokenMessage = actions.saveToken(token)
                                if (tokenMessage == null) {
                                    hasToken = true
                                    token = ""
                                    tokenMessage = "保存しました"
                                }
                            }, enabled = token.isNotBlank()) { Text("保存") }
                        }
                        tokenMessage?.let { Body(it, if (it == "保存しました") Palette.teal else Palette.coral) }
                    }

                    Section("pairing", "2 · Muse アプリとペアリング") {
                        when {
                            !bleOk && !paired -> Body("この Echo のシステムではアプリが Bluetooth LE を使えないため、代わりにノートPCからペアリングしてください。" +
                                "muse-echo プロジェクトの tools/pair-via-linux.sh を実行し、表示される Muse アプリの手順に従ってください。ペアリングは自動でここにコピーされます。")
                            paired && ble != BlePairing.ADVERTISING && ble != BlePairing.CONNECTED ->
                                Body("ペアリング済み ✓  ${if (link == Link.CONNECTED) "$linkDetail に接続しました。" else linkDetail}", Palette.teal)
                            else -> Body("スマホで: Muse アプリ → 設定 → デバイス → 開発者モードをオンにして、" +
                                "デバイスを追加（+）で ${actions.bleName()} を選んでください。コミュニティ製デバイスという警告が出ますが続行してください。Wi-Fi を聞かれたら、表示されたネットワークを選んでください（パスワード不要）。")
                        }
                        if (bleDetail.isNotEmpty()) {
                            Spacer(Modifier.height(4.dp))
                            Body(bleDetail, when (ble) {
                                BlePairing.UNSUPPORTED, BlePairing.FAILED -> Palette.coral
                                BlePairing.DONE -> Palette.teal
                                else -> Palette.amber
                            })
                        }
                        if (ble == BlePairing.UNSUPPORTED && bleOk) {
                            Body("代替手段: Bluetooth のある Linux マシンからペアリングしてコピーすることもできます" +
                                "（プロジェクトの tools/pair-via-linux.sh）。", Palette.muted)
                        }
                        // When pairing fails, walk the likely causes one by
                        // one instead of leaving a bare error (see PairingGuide).
                        var showPairGuide by remember { mutableStateOf(false) }
                        if (com.rusty.museecho.gadget.PairingGuide.shouldShow(ble == BlePairing.FAILED, showPairGuide)) {
                            Spacer(Modifier.height(4.dp))
                            Body("ペアリングできないときは、上から順に確認してください。", Palette.amber)
                            com.rusty.museecho.gadget.PairingGuide.steps.forEachIndexed { i, step ->
                                Body("${i + 1}. $step", Palette.muted)
                            }
                        } else if (!paired) {
                            TextButton(onClick = { showPairGuide = true }) { Text("ペアリングできないときの確認手順") }
                        }
                        Spacer(Modifier.height(6.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (ble == BlePairing.ADVERTISING || ble == BlePairing.CONNECTED) {
                                OutlinedButton(onClick = actions::cancelPair) { Text("ペアリングを止める") }
                            } else if (bleOk) {
                                Button(onClick = actions::pair, enabled = hasToken) { Text(if (paired) "もう一度ペアリング" else "ペアリング開始") }
                            }
                            if (paired) {
                                OutlinedButton(onClick = actions::reconnect) { Text("再接続") }
                                if (confirmUnpair) {
                                    Button(onClick = { actions.unpair(); confirmUnpair = false }) { Text("本当に解除する") }
                                } else {
                                    OutlinedButton(onClick = { confirmUnpair = true }) { Text("ペアリング解除") }
                                }
                            }
                        }
                        if (paired && confirmUnpair) {
                            Body("トークンとペアリングが消えて、最初の設定画面に戻ります（アプリが再起動します）。設定はそのまま残ります。", Palette.amber)
                        }
                        PairingExportRow()
                    }

                }

                Section("dispname", "画面での名前") {
                    Body("画面であなたの Muse を何と呼ぶか。Muse 自身も設定できます（display.set_profile）。", Palette.muted)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(value = nameField, onValueChange = { nameField = it.take(32) }, singleLine = true,
                            modifier = Modifier.weight(1f))
                        Spacer(Modifier.width(8.dp))
                        Button(onClick = { actions.setMuseName(nameField.trim()) },
                            enabled = nameField.isNotBlank() && nameField.trim() != museName) { Text("保存") }
                    }
                }

                Section("laptop", "ノートPC連携") {
                    Body(if (hasLaptopToken) "設定済み ✓  Muse がノートPCのショートカットを実行できます。" else
                        "Muse が Sofa のコーディングモードで使うノートPCのショートカットを実行できるようにします。ノートPCの " +
                            "~/.config/sofa-laptop-companion/token のトークンを貼ってください。", if (hasLaptopToken) Palette.teal else Palette.ink)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(value = laptopHost, onValueChange = { laptopHost = it }, singleLine = true,
                            label = { Text("ホスト:ポート") }, modifier = Modifier.weight(0.9f))
                        Spacer(Modifier.width(8.dp))
                        OutlinedTextField(value = laptopToken, onValueChange = { laptopToken = it }, singleLine = true,
                            label = { Text("トークン") }, modifier = Modifier.weight(1f))
                        Spacer(Modifier.width(8.dp))
                        Button(onClick = {
                            actions.saveLaptop(laptopHost, laptopToken.ifBlank { null })
                            if (laptopToken.isNotBlank()) hasLaptopToken = true
                            laptopToken = ""
                            laptopMessage = "保存しました"
                        }) { Text("保存") }
                    }
                    laptopMessage?.let { Body(it, Palette.teal) }
                }

                Section("quick", "クイックアクション") {
                    Body("ホーム画面のボタンです。各ボタンは $museName にお願いを送ります。$museName 側からも変更できます。", Palette.muted)
                    for (i in 0 until 4) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 2.dp)) {
                            OutlinedTextField(value = qaLabels[i], onValueChange = { qaLabels[i] = it.take(18) }, singleLine = true,
                                label = { Text("ボタン") }, modifier = Modifier.width(130.dp))
                            Spacer(Modifier.width(6.dp))
                            OutlinedTextField(value = qaPrompts[i], onValueChange = { qaPrompts[i] = it.take(500) }, singleLine = true,
                                label = { Text("お願い") }, modifier = Modifier.weight(1f))
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = {
                            actions.saveQuickActions((0 until 4).map { com.rusty.museecho.integrations.QuickAction(qaLabels[it], qaPrompts[it]) })
                            qaMessage = "保存しました"
                        }) { Text("保存") }
                        TextButton(onClick = {
                            com.rusty.museecho.integrations.QuickActions.DEFAULTS.forEachIndexed { i, a -> qaLabels[i] = a.label; qaPrompts[i] = a.prompt }
                            qaMessage = "既定に戻しました。保存すると確定します"
                        }) { Text("既定に戻す") }
                    }
                    qaMessage?.let { Body(it, Palette.teal) }
                }

                Section("clockface", "時計の文字盤") {
                    ClockFacePicker()
                }

                Section("frame", "フォトフレーム") {
                    Body(if (photoCount == 0) "まだ写真がありません。ノートPCの「Pictures/Echo Frame」に画像を入れると（Syncthing が " +
                        "15分以内に運んできます）、または $museName が追加できます（frame.add）。" else
                        "写真 $photoCount 枚。Echo がこの時間だけ何もなければ始まり、タップで終わります。ノートPCの " +
                        "「Pictures/Echo Frame」フォルダの新しい画像は自動で届きます。", Palette.muted)
                    Body("スライドショー時計", Palette.ink)
                    FrameClockPicker(actions)
                    var syncMsg by remember { mutableStateOf<String?>(null) }
                    TextButton(onClick = {
                        syncMsg = "Latitude を確認中…"
                        uiScope.launch {
                            val n = actions.syncPhotosNow()
                            syncMsg = if (n == 0) "最新です。" else "${n}枚追加しました。"
                        }
                    }) { Text("今すぐ写真を同期") }
                    syncMsg?.let { Body(it, Palette.muted) }
                    ChoiceRow(
                        options = listOf(0 to "オフ", 2 to "2分", 5 to "5分", 15 to "15分", 30 to "30分").map { (m, l) -> m.toString() to l },
                        selected = frameDelay.toString(),
                    ) {
                        frameDelay = it.toInt()
                        actions.setFrameDelayMin(frameDelay)
                    }
                }

                Section("still", "静止") {
                    val stillUntil by GadgetState.stillUntil.collectAsState()
                    val stillOn = stillUntil > System.currentTimeMillis()
                    Body(when {
                        !stillOn -> "${GadgetState.BlobCalled()} と友だちは、待機中に呼吸したり漂ったりそわそわします。しばらく止める:"
                        stillUntil == Long.MAX_VALUE -> "オフにするまで静止しています。（反応・会話・ゲーム・訪問では動きます）"
                        else -> "${java.text.SimpleDateFormat("H:mm", java.util.Locale.JAPANESE).format(java.util.Date(stillUntil))} まで静止しています。（反応・会話・ゲーム・訪問では動きます）"
                    }, Palette.muted)
                    ChoiceRow(options = listOf("0" to "オフ", "30" to "30分", "60" to "1時間", "120" to "2時間", "-1" to "自分でオフにするまで"),
                        selected = if (!stillOn) "0" else "") {
                        com.rusty.museecho.gadget.GadgetService.instance?.setStill(it.toInt())
                    }
                }

                Section("energy", "${GadgetState.BlobCalled()}の元気") {
                    val ctx = androidx.compose.ui.platform.LocalContext.current
                    val energy by GadgetState.blobEnergy.collectAsState()
                    androidx.compose.material3.Slider(
                        value = energy,
                        onValueChange = { GadgetState.setBlobEnergy(it) },
                        onValueChangeFinished = { com.rusty.museecho.gadget.Prefs(ctx).blobEnergy = GadgetState.blobEnergy.value },
                        steps = 3,
                    )
                    Body(when {
                        energy < 0.2f -> "穏やか: ゆっくり呼吸し、1時間に1回くらい何かします。"
                        energy < 0.45f -> "のんびり: 30分に1回くらい何かします。"
                        energy < 0.7f -> "普通: 20分に1回くらい何かします。"
                        energy < 0.9f -> "活発: 呼吸が速く、10分ごとに何かします。"
                        else -> "ハイテンション: 跳ね回って、数分ごとに何かします。"
                    }, Palette.muted)
                    var sounds by remember { mutableStateOf(com.rusty.museecho.gadget.Prefs(ctx).blobSounds) }
                    ToggleRow("${GadgetState.BlobCalled()}の音", "跳ねたり、あくびしたり、喜んだりするときの小さな音。おやすみ時間と会話中は鳴りません。", sounds) {
                        sounds = it
                        com.rusty.museecho.gadget.Prefs(ctx).blobSounds = it
                    }
                }

                Section("wakesens", "ウェイクワードの感度") {
                    ChoiceRow(
                        options = com.rusty.museecho.gadget.WakeWord.Sensitivity.entries.map { it.name to it.label },
                        selected = wakeSens.name,
                    ) {
                        wakeSens = com.rusty.museecho.gadget.WakeWord.Sensitivity.valueOf(it)
                        actions.setWakeSensitivity(wakeSens)
                    }
                    Body(when (wakeSens) {
                        com.rusty.museecho.gadget.WakeWord.Sensitivity.LOW -> "近距離ではっきりした \"${actions.wakePhrase()}\" が必要です。誤作動が一番少ないです。"
                        com.rusty.museecho.gadget.WakeWord.Sensitivity.MEDIUM -> "部屋の向こうからでも聞き取ります。フレーズ全体をはっきり言う必要があります。既定におすすめです。"
                        com.rusty.museecho.gadget.WakeWord.Sensitivity.HIGH -> "一番起きやすいです。小さな声や遠くの声、最後の単語だけでも反応します。誤作動は一番多いです。"
                    }, Palette.muted)
                    var wakeAutoSens by remember { mutableStateOf(prefs.wakeAutoSensitivity) }
                    ToggleRow("感度を自動で合わせる", "起動してしばらく経つと、部屋の静かさに合わせて感度を自動で選びます（静かな部屋では敏感に、騒がしい部屋では厳しめに）。オンの間は、上の感度の選択が自動で変わります", wakeAutoSens) {
                        wakeAutoSens = it
                        prefs.wakeAutoSensitivity = it
                    }
                    var wakeLowMem by remember { mutableStateOf(prefs.wakeLowMemory) }
                    ToggleRow("省メモリモード", "メモリの少ない端末（Echo Show など）向けに、聞き取りのメモリ使用を抑えます。聞き取りを止めるたびに音声モデルを手放すため、再開した直後の反応が少し遅くなります", wakeLowMem) {
                        wakeLowMem = it
                        prefs.wakeLowMemory = it
                        actions.setWakeWord(actions.wakeWordEnabled(), actions.wakePhrase())
                    }
                }

                Section("wake", "ウェイクワード") {
                    ChoiceRow(
                        options = listOf("ねえ ミューズ", "ミューズ", "ねえ ${museName.lowercase()}").distinct().map { it to "\"$it\"" },
                        selected = wakePhrase.trim().lowercase(),
                    ) {
                        wakePhrase = it
                        wakeMessage = actions.setWakeWord(wakeOn, it)
                    }
                    Body(if (wakeModel) "フレーズを言ってから話しかけてください。話し終わると送信されます。認識は Echo 上でオフラインで行います。" else
                        "オフライン音声モデルがまだ Echo に入っていません。", if (wakeModel) Palette.muted else Palette.coral)
                    Body("モデル：${if (wakeModel) "あり" else "なし"}", if (wakeModel) Palette.teal else Palette.coral)
                    var modelProgress by remember { mutableStateOf<Int?>(null) }
                    var modelDetail by remember { mutableStateOf<String?>(null) }
                    var modelMessage by remember { mutableStateOf<String?>(null) }
                    var modelControl by remember { mutableStateOf<DownloadControl?>(null) }
                    if (modelProgress != null) {
                        LinearProgressIndicator(
                            progress = { (modelProgress ?: 0) / 100f },
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        )
                        Body("ダウンロード中… ${modelProgress}%", Palette.muted)
                        modelDetail?.let { Body(it, Palette.muted) }
                        OutlinedButton(onClick = { modelControl?.cancel() }) { Text("ダウンロードを中止") }
                    } else {
                        OutlinedButton(onClick = {
                            modelMessage = null
                            modelProgress = 0
                            val control = DownloadControl()
                            modelControl = control
                            val replacing = wakeModel
                            uiScope.launch {
                                // WakeModel.download always installs fresh, so the
                                // same path serves the first download and a forced
                                // re-download over a present (maybe broken) model.
                                val problem = actions.downloadWakeModel(control, { p -> modelProgress = p }) { d -> modelDetail = d }
                                modelProgress = null
                                modelDetail = null
                                modelControl = null
                                if (problem == null) {
                                    wakeModel = true
                                    modelMessage = if (replacing) "モデルを入れ直しました。ウェイクワードが使えます。"
                                        else "モデルをダウンロードしました。ウェイクワードが使えます。"
                                } else {
                                    modelMessage = problem
                                }
                            }
                        }) { Text(if (wakeModel) "モデルを入れ直す（約48MB）" else "モデルをダウンロード（約48MB）") }
                    }
                    modelMessage?.let { Body(it, if (it.contains("しました")) Palette.teal else Palette.coral) }
                    Body("フレーズは自由に変えられますが、Vosk日本語モデルの語彙に無い単語は検出できません。「ミューズ」だけでも使えますが、会話やテレビの音で誤作動しやすくなります。", Palette.muted)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(value = wakePhrase, onValueChange = { wakePhrase = it.take(40) }, singleLine = true,
                            label = { Text("フレーズ") }, modifier = Modifier.weight(1f))
                        Spacer(Modifier.width(8.dp))
                        Switch(checked = wakeOn, enabled = wakeModel, onCheckedChange = {
                            wakeOn = it
                            wakeMessage = actions.setWakeWord(it, wakePhrase)
                        })
                    }
                    if (wakeOn && wakePhrase.trim().lowercase() != actions.wakePhrase()) {
                        TextButton(onClick = { wakeMessage = actions.setWakeWord(true, wakePhrase) }) { Text("このフレーズを使う") }
                    }
                    wakeMessage?.let { Body(it, if (it.contains("✓")) Palette.teal else Palette.coral) }

                    var wakePhrase2 by remember { mutableStateOf(actions.wakePhrase2()) }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(value = wakePhrase2, onValueChange = { wakePhrase2 = it.take(40) }, singleLine = true,
                            label = { Text("フレーズ2（任意）") }, modifier = Modifier.weight(1f))
                    }
                    Body("2つ目のフレーズも登録できます。どちらを言っても反応します。空欄にすると1つだけになります。", Palette.muted)
                    if (wakePhrase2.trim().lowercase() != actions.wakePhrase2()) {
                        TextButton(onClick = { wakeMessage = actions.setWakePhrase2(wakePhrase2) }) { Text("フレーズ2を使う") }
                    }

                    var pauseUntil by remember { mutableStateOf(actions.wakePauseUntil()) }
                    LaunchedEffect(Unit) {
                        while (true) {
                            pauseUntil = actions.wakePauseUntil()
                            kotlinx.coroutines.delay(20_000)
                        }
                    }
                    Body("ウェイクワードを一時停止", Palette.ink)
                    if (com.rusty.museecho.gadget.WakePause.isActive(pauseUntil, System.currentTimeMillis())) {
                        Body("一時停止中です（${com.rusty.museecho.gadget.WakePause.remainingText(pauseUntil, System.currentTimeMillis())}で自動で再開します）。", Palette.amber)
                        OutlinedButton(onClick = {
                            actions.setWakePause(0)
                            pauseUntil = 0L
                        }) { Text("今すぐ再開") }
                    } else {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            com.rusty.museecho.gadget.WakePause.DURATIONS_MIN.forEach { min ->
                                OutlinedButton(onClick = {
                                    actions.setWakePause(min)
                                    pauseUntil = actions.wakePauseUntil()
                                }) { Text(if (min < 60) "${min}分止める" else "${min / 60}時間止める") }
                            }
                        }
                        Body("止めている間は呼びかけに反応しません。時間が来ると自動で再開します。", Palette.muted)
                    }

                    Spacer(Modifier.height(8.dp))
                    Body("オフライン命令のカスタム登録", Palette.ink)
                    Body("ミューズに届かないときのオフライン命令に、自分の言い方を登録できます。1行に1つ「言い方=操作」で書いてください。操作は次のものから選べます： " +
                        com.rusty.museecho.gadget.CustomCommands.ACTIONS.joinToString("、") { it.second } +
                        "。登録した言い方は、もとの言い方より優先されます。", Palette.muted)
                    var customText by remember {
                        mutableStateOf(com.rusty.museecho.gadget.CustomCommands.formatLines(prefs.customCommands))
                    }
                    var customMsg by remember { mutableStateOf<String?>(null) }
                    OutlinedTextField(
                        value = customText, onValueChange = { customText = it; customMsg = null },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 72.dp),
                        placeholder = { Text("例：\nでんきつけて=画面を明るくする") },
                    )
                    TextButton(onClick = {
                        val entries = com.rusty.museecho.gadget.CustomCommands.parseLines(customText)
                        prefs.customCommands = entries
                        customText = com.rusty.museecho.gadget.CustomCommands.formatLines(entries)
                        customMsg = "保存しました（${entries.size}件）"
                    }) { Text("命令を保存") }
                    customMsg?.let { Body(it, Palette.teal) }
                }

                Section("behaviour", "動作") {
                    ToggleRow("Muse の返事を読み上げる", "読み上げエンジンが必要です（例: F-Droid の RHVoice）", speak) {
                        speak = it
                        prefs.speakReplies = it
                    }
                    var bargeIn by remember { mutableStateOf(prefs.bargeIn) }
                    ToggleRow("読み上げ中の割り込み", "読み上げ中に「ストップ」や呼びかけで止めて、そのまま聞き取りを始めます", bargeIn) {
                        bargeIn = it
                        prefs.bargeIn = it
                    }
                    var autoVolume by remember { mutableStateOf(prefs.ttsAutoVolume) }
                    ToggleRow("周囲の騒がしさで音量を自動調整", "静かな部屋では読み上げを少し小さくし、騒がしい部屋では通常の音量にします", autoVolume) {
                        autoVolume = it
                        prefs.ttsAutoVolume = it
                    }
                    var timerVolume by remember { mutableStateOf(prefs.timerVolume) }
                    Body("タイマーとアラームの音量", Palette.ink)
                    ChoiceRow(
                        options = listOf("0.25" to "25%", "0.5" to "50%", "0.75" to "75%", "1.0" to "100%（端末のアラーム音量）"),
                        selected = timerVolume.toString(),
                    ) {
                        timerVolume = it.toFloatOrNull() ?: 1.0f
                        prefs.timerVolume = timerVolume
                    }
                    Body("読み上げの音量とは別に、タイマーとアラームの鳴る音だけの音量です。", Palette.muted)
                    var timerCountdown by remember { mutableStateOf(prefs.timerCountdownVoice) }
                    ToggleRow("タイマーの最後を声でカウントダウン", "タイマーが終わる3秒前から「三、二、一」と声で数えます（おやすみ時間中は数えません）", timerCountdown) {
                        timerCountdown = it
                        prefs.timerCountdownVoice = it
                    }
                    var ttsVoice by remember { mutableStateOf(prefs.ttsVoice) }
                    val voiceOptions = remember { actions.ttsVoices() }
                    Body("読み上げの声", Palette.ink)
                    if (voiceOptions.isEmpty()) {
                        Body("音声エンジンの準備ができてから、声を選べます（今は自動）。", Palette.muted)
                    } else {
                        ChoiceRow(
                            options = listOf("" to "自動") + voiceOptions,
                            selected = ttsVoice,
                        ) {
                            ttsVoice = it
                            prefs.ttsVoice = it
                            actions.applyTtsVoice()
                        }
                    }
                    var ttsRateSystem by remember { mutableStateOf(prefs.ttsRateSystem) }
                    Body("読み上げの速さ（システムの声）： ${com.rusty.museecho.gadget.SpeechRate.label(ttsRateSystem)}", Palette.ink)
                    androidx.compose.material3.Slider(
                        value = com.rusty.museecho.gadget.SpeechRate.clamp(ttsRateSystem),
                        onValueChange = { ttsRateSystem = it },
                        onValueChangeFinished = { prefs.ttsRateSystem = com.rusty.museecho.gadget.SpeechRate.clamp(ttsRateSystem) },
                        valueRange = com.rusty.museecho.gadget.SpeechRate.MIN..com.rusty.museecho.gadget.SpeechRate.MAX,
                        steps = 29,
                    )
                    var ttsRateBuiltin by remember { mutableStateOf(prefs.ttsRateBuiltin) }
                    Body("読み上げの速さ（内蔵の声）： ${com.rusty.museecho.gadget.SpeechRate.label(ttsRateBuiltin)}", Palette.ink)
                    androidx.compose.material3.Slider(
                        value = com.rusty.museecho.gadget.SpeechRate.clamp(ttsRateBuiltin),
                        onValueChange = { ttsRateBuiltin = it },
                        onValueChangeFinished = { prefs.ttsRateBuiltin = com.rusty.museecho.gadget.SpeechRate.clamp(ttsRateBuiltin) },
                        valueRange = com.rusty.museecho.gadget.SpeechRate.MIN..com.rusty.museecho.gadget.SpeechRate.MAX,
                        steps = 29,
                    )
                    Body("速さは声ごとに別々に保存されます。スライダーで細かく調整できます。", Palette.muted)
                    var ttsPitch by remember { mutableStateOf(prefs.ttsPitch) }
                    Body("読み上げの声の高さ", Palette.ink)
                    ChoiceRow(
                        options = listOf("0.5" to "0.5倍（低い）", "0.75" to "0.75倍", "1.0" to "1.0倍（普通）", "1.25" to "1.25倍", "1.5" to "1.5倍（高い）"),
                        selected = ttsPitch.toString(),
                    ) {
                        ttsPitch = it.toFloatOrNull() ?: 1.0f
                        prefs.ttsPitch = ttsPitch
                        actions.applyTtsVoice()
                    }
                    Body("声の高さはシステムの声だけに効きます（内蔵の声は速さだけです）。", Palette.muted)
                    Body("声の雰囲気プリセット", Palette.ink)
                    ChoiceRow(
                        options = listOf("CUSTOM" to "カスタム") + com.rusty.museecho.gadget.VoiceMood.entries.map { it.name to it.label },
                        selected = com.rusty.museecho.gadget.VoiceMood.match(ttsRateSystem, ttsRateBuiltin, ttsPitch)?.name ?: "CUSTOM",
                    ) { key ->
                        com.rusty.museecho.gadget.VoiceMood.entries.firstOrNull { it.name == key }?.let { mood ->
                            ttsRateSystem = mood.rate
                            ttsRateBuiltin = mood.rate
                            ttsPitch = mood.pitch
                            prefs.ttsRateSystem = mood.rate
                            prefs.ttsRateBuiltin = mood.rate
                            prefs.ttsPitch = mood.pitch
                            actions.applyTtsVoice()
                        }
                    }
                    Body("速さと高さをまとめて変えます。あとから上のスライダーで細かく調整もできます。", Palette.muted)
                    var ttsPause by remember { mutableStateOf(prefs.ttsSentencePauseMs) }
                    Body("文の間の間", Palette.ink)
                    ChoiceRow(
                        options = listOf("0" to "なし", "300" to "短い（0.3秒）", "600" to "普通（0.6秒）", "1000" to "長い（1秒）"),
                        selected = ttsPause.toString(),
                    ) {
                        ttsPause = it.toIntOrNull() ?: 0
                        prefs.ttsSentencePauseMs = ttsPause
                    }
                    Body("返事を読み上げるとき、文と文の間に空ける間です。どちらの声にも効きます。", Palette.muted)
                    var testMsg by remember { mutableStateOf<String?>(null) }
                    OutlinedButton(onClick = { testMsg = actions.testSpeak() }) { Text("試しに読み上げる") }
                    testMsg?.let { Body(it, Palette.coral) }
                    var ttsEngine by remember { mutableStateOf(prefs.ttsEngine) }
                    Body("読み上げエンジン", Palette.ink)
                    ChoiceRow(
                        options = listOf("AUTO" to "自動", "SYSTEM" to "システム", "BUILTIN" to "内蔵"),
                        selected = ttsEngine.name,
                    ) {
                        ttsEngine = TtsEngineChoice.fromName(it)
                        prefs.ttsEngine = ttsEngine
                    }
                    Body("自動は、日本語のシステム音声があるときはそれを使い、無いときは内蔵の声で読み上げます。内蔵の声は、端末に日本語の音声が無くても読み上げられます。", Palette.muted)
                    var builtinModel by remember { mutableStateOf(actions.builtinModelPresent()) }
                    // No Japanese voice anywhere (the system engine has none and
                    // no built-in model is downloaded): replies stay captions
                    // only. Warn here, and keep the model UI below visible even
                    // when the engine choice is システム, so the way out is on
                    // this same screen. The condition is TtsRouting's, the same
                    // facts the routing itself decides from.
                    val noJapaneseVoice = TtsRouting.captionsOnly(actions.systemJapaneseAvailable(), builtinModel)
                    if (noJapaneseVoice) {
                        Body("この端末には日本語の読み上げ音声がありません。このままでは Muse の返事は字幕だけで、声は出ません。", Palette.coral)
                        Body("読み上げるには、下の「内蔵モデルをダウンロード」で内蔵の声を入れるか、端末に日本語の音声合成（TTS）アプリをインストールしてください。", Palette.muted)
                    }
                    if (ttsEngine != TtsEngineChoice.SYSTEM || noJapaneseVoice) {
                        var builtinVoice by remember { mutableStateOf(prefs.builtinVoice) }
                        Body("内蔵の声", Palette.ink)
                        ChoiceRow(
                            options = BuiltinVoice.entries.map { it.name to it.label },
                            selected = builtinVoice.name,
                        ) {
                            builtinVoice = BuiltinVoice.fromName(it)
                            prefs.builtinVoice = builtinVoice
                            builtinModel = actions.builtinModelPresent()
                        }
                        var builtinBoost by remember { mutableStateOf(prefs.ttsBuiltinBoost) }
                        Body("内蔵音声の音量ブースト", Palette.ink)
                        ChoiceRow(
                            options = listOf("1.0" to "なし", "1.5" to "1.5倍", "2.0" to "2倍", "3.0" to "3倍"),
                            selected = builtinBoost.toString(),
                        ) {
                            builtinBoost = it.toFloatOrNull() ?: 1.0f
                            prefs.ttsBuiltinBoost = builtinBoost
                        }
                        Body("内蔵の声が小さいときに音量を底上げします。上げすぎると音が割れることがあります。", Palette.muted)
                        var ttsNormalize by remember { mutableStateOf(prefs.ttsNormalize) }
                        ToggleRow("内蔵音声の音量をそろえる", "文ごとに音量が上下しないよう、文の音量を平均に寄せます", ttsNormalize) {
                            ttsNormalize = it
                            prefs.ttsNormalize = it
                        }
                        var ttsClarity by remember { mutableStateOf(prefs.ttsClarity) }
                        ToggleRow("内蔵音声をはっきりさせる", "高い音を少し強めて、声を聞き取りやすくします", ttsClarity) {
                            ttsClarity = it
                            prefs.ttsClarity = it
                        }
                        var ttsFast by remember { mutableStateOf(prefs.ttsFastMode) }
                        ToggleRow("内蔵音声の高速モード", "速さ優先で合成します（声が少し速くなります）。遅い端末で返事が遅いときに", ttsFast) {
                            ttsFast = it
                            prefs.ttsFastMode = it
                        }
                        var ttsPreload by remember { mutableStateOf(prefs.ttsPreload) }
                        ToggleRow("内蔵の声を先読みする", "起動時に内蔵の声を読み込んで、最初の返事を速くします（メモリを使います）", ttsPreload) {
                            ttsPreload = it
                            prefs.ttsPreload = it
                        }
                        Body("内蔵モデル：${if (builtinModel) "あり" else "なし"}", if (builtinModel) Palette.teal else Palette.coral)
                        var ttsProgress by remember { mutableStateOf<Int?>(null) }
                        var ttsDetail by remember { mutableStateOf<String?>(null) }
                        var ttsMessage by remember { mutableStateOf<String?>(null) }
                        var ttsControl by remember { mutableStateOf<DownloadControl?>(null) }
                        if (ttsProgress != null) {
                            LinearProgressIndicator(
                                progress = { (ttsProgress ?: 0) / 100f },
                                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            )
                            Body("ダウンロード中… ${ttsProgress}%", Palette.muted)
                            ttsDetail?.let { Body(it, Palette.muted) }
                            OutlinedButton(onClick = { ttsControl?.cancel() }) { Text("ダウンロードを中止") }
                        } else {
                            OutlinedButton(onClick = {
                                ttsMessage = null
                                ttsProgress = 0
                                val control = DownloadControl()
                                ttsControl = control
                                val replacing = builtinModel
                                uiScope.launch {
                                    val problem = actions.downloadBuiltinModel(control, { p -> ttsProgress = p }) { d -> ttsDetail = d }
                                    ttsProgress = null
                                    ttsDetail = null
                                    ttsControl = null
                                    if (problem == null) {
                                        builtinModel = true
                                        ttsMessage = if (replacing) "内蔵モデルを入れ直しました。" else "内蔵モデルをダウンロードしました。"
                                    } else {
                                        ttsMessage = problem
                                    }
                                }
                            }) { Text(if (builtinModel) "内蔵モデルを入れ直す（${builtinVoice.sizeHint}）" else "内蔵モデルをダウンロード（${builtinVoice.sizeHint}）") }
                        }
                        ttsMessage?.let { Body(it, if (it.contains("しました")) Palette.teal else Palette.coral) }

                        Spacer(Modifier.height(8.dp))
                        Body("読み方辞書（内蔵の声だけ）", Palette.ink)
                        Body("内蔵の声が読み間違える言葉に、読み方を教えます。1行に1つ「元の言葉=読み方」で書いてください。字幕は元の言葉のまま出ます。", Palette.muted)
                        var dictText by remember {
                            mutableStateOf(com.rusty.museecho.gadget.ReadingDictionary.formatLines(prefs.readingDictionary))
                        }
                        var dictMsg by remember { mutableStateOf<String?>(null) }
                        OutlinedTextField(
                            value = dictText, onValueChange = { dictText = it; dictMsg = null },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 72.dp),
                            placeholder = { Text("例：\n重箱=じゅうばこ") },
                        )
                        TextButton(onClick = {
                            val entries = com.rusty.museecho.gadget.ReadingDictionary.parseLines(dictText)
                            prefs.readingDictionary = entries
                            dictText = com.rusty.museecho.gadget.ReadingDictionary.formatLines(entries)
                            dictMsg = "保存しました（${entries.size}件）"
                        }) { Text("辞書を保存") }
                        dictMsg?.let { Body(it, Palette.teal) }
                    }
                    var captionSize by remember { mutableStateOf(prefs.captionSize) }
                    Body("字幕の大きさ", Palette.ink)
                    ChoiceRow(
                        options = listOf("0.85" to "小", "1.0" to "中", "1.3" to "大"),
                        selected = captionSize.toString(),
                    ) {
                        captionSize = it.toFloatOrNull() ?: 1.0f
                        prefs.captionSize = captionSize
                        GadgetState.setCaptionScale(captionSize)
                    }
                    ToggleRow("前面に出る", "Muse が何か表示したら他のアプリより前に出て、1分何もなければ戻ります", front) {
                        front = it
                        prefs.comeToFront = it
                    }
                    var brightMode by remember { mutableStateOf(prefs.brightnessMode) }
                    var brightLevel by remember { mutableStateOf(prefs.manualBrightness.takeIf { it >= 0f } ?: 0.6f) }
                    Body("画面の明るさ", Palette.ink)
                    ChoiceRow(
                        options = listOf("system" to "システムに従う", "manual" to "手動で調整", "app_auto" to "アプリの自動調整"),
                        selected = brightMode.key,
                    ) { key ->
                        brightMode = BrightnessMode.fromKey(key)
                        prefs.brightnessMode = brightMode
                        if (brightMode == BrightnessMode.MANUAL && prefs.manualBrightness < 0f) {
                            prefs.manualBrightness = brightLevel
                        }
                    }
                    Body(when (brightMode) {
                        BrightnessMode.SYSTEM -> "端末の明るさ設定そのままです。システムの明るさ自動調整がオンなら、そちらに従います。"
                        BrightnessMode.MANUAL -> "下のスライダーの明るさに固定します。"
                        BrightnessMode.APP_AUTO -> "部屋の明るさに合わせます。暗い所では暗く、明るい所では明るく。"
                    }, Palette.muted)
                    if (brightMode == BrightnessMode.MANUAL) {
                        androidx.compose.material3.Slider(
                            value = brightLevel,
                            onValueChange = { brightLevel = it; prefs.manualBrightness = it },
                            valueRange = 0.04f..1f,
                        )
                        Body("明るさ ${(brightLevel * 100).roundToInt()}%", Palette.muted)
                    }
                    val guestOn = rememberGuest()
                    ToggleRow("ゲストモード", "予定・メモ・履歴・リマインダーを4時間隠します（上の目のボタンでも同じ）", guestOn) {
                        actions.setGuestMode(if (it) 4 else 0)
                    }
                    var laptopNotes by remember { mutableStateOf(prefs.laptopNotifications) }
                    ToggleRow("ノートPCの通知", "ノートPCの通知を小さく表示します（おやすみ時間とゲストモードでは表示しません）", laptopNotes) {
                        laptopNotes = it
                        prefs.laptopNotifications = it
                    }
                    if (laptopNotes) {
                        var muted by remember { mutableStateOf(prefs.laptopMutedApps) }
                        val known = prefs.laptopKnownApps.sorted()
                        if (known.isEmpty()) Body("ノートPCが通知を送るとアプリがここに表示されます。不要なものはオフにしてください。", Palette.muted)
                        known.forEach { app ->
                            ToggleRow("   $app", "", app !in muted) { on ->
                                muted = if (on) muted - app else muted + app
                                prefs.laptopMutedApps = muted
                            }
                        }
                    }
                    Body("Change all of this from the laptop too: open http://${actions.hubHost()}/settings", Palette.muted)
                    var stayFront by remember { mutableStateOf(prefs.returnToFront) }
                    ToggleRow("前面を保つ", "他のアプリ（やうっかりタップ）で画面が変わっても、1分で戻ります", stayFront) {
                        stayFront = it
                        prefs.returnToFront = it
                    }
                    ToggleRow("続けて聞き取り", "$museName が答えた後、数秒間はウェイクワードなしで返事を聞き取ります", followUp) {
                        followUp = it
                        prefs.followUp = it
                    }
                    ToggleRow("$museName からのメッセージ", "リマインダーのように $museName が自分から送るものを表示して読み上げます", museMsgs) {
                        museMsgs = it
                        prefs.showMuseInitiated = it
                    }
                    ToggleRow("サーバー状態の表示", "接続表示の隣に Latitude の状態を表示します", serverPill) {
                        serverPill = it
                        prefs.showServerPill = it
                        GadgetState.setServerPill(it)
                    }
                    ToggleRow("ガジェット通知", "他のガジェット（サーバー）からのメッセージと $museName の答えを知らせます", gadgetAlerts) {
                        gadgetAlerts = it
                        prefs.showGadgetAlerts = it
                    }

                    ToggleRow("朝のブリーフィング", "おやすみ時間が終わって最初の \"${actions.wakePhrase()}\" で、天気・今日の予定・サーバー状態を伝えます（太陽アイコンのタップでも）", brief) {
                        brief = it
                        prefs.morningBrief = it
                    }
                }

                Section("weatherloc", "天気の場所") {
                    var weatherPref by remember {
                        mutableStateOf(
                            prefs.weatherPrefecture.ifBlank {
                                com.rusty.museecho.integrations.Prefectures.match(prefs.weatherLat, prefs.weatherLon)?.name ?: ""
                            },
                        )
                    }
                    Body("天気は、選んだ都道府県の県庁所在地の予報を表示します。", Palette.muted)
                    // One tappable row, not all 47 chips at once: the list
                    // opens in a dialog and closes on selection.
                    var weatherPickerOpen by remember { mutableStateOf(false) }
                    Row(
                        Modifier.fillMaxWidth().clickable { weatherPickerOpen = true }.padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            weatherPref.ifBlank { "選んでください" },
                            color = if (weatherPref.isBlank()) Palette.muted else Palette.ink,
                            fontSize = 15.sp,
                            modifier = Modifier.weight(1f),
                        )
                        Text("変更", color = Palette.muted, fontSize = 13.sp)
                    }
                    if (weatherPickerOpen) {
                        AlertDialog(
                            onDismissRequest = { weatherPickerOpen = false },
                            title = { Text("天気の場所") },
                            text = {
                                Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                                    com.rusty.museecho.integrations.Prefectures.ALL.forEach { p ->
                                        val on = p.name == weatherPref
                                        Text(
                                            p.name,
                                            color = if (on) Palette.teal else Palette.ink,
                                            fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                                            fontSize = 15.sp,
                                            modifier = Modifier.fillMaxWidth().clickable {
                                                weatherPref = p.name
                                                prefs.weatherPrefecture = p.name
                                                actions.saveWeatherLocation(p.lat, p.lon)
                                                weatherMessage = "保存しました（${p.name}・${p.capital}）"
                                                weatherPickerOpen = false
                                            }.padding(vertical = 10.dp),
                                        )
                                    }
                                }
                            },
                            confirmButton = {
                                TextButton(onClick = { weatherPickerOpen = false }) { Text("閉じる") }
                            },
                        )
                    }
                    weatherMessage?.let { Body(it, Palette.teal) }
                }

                Section("update", "アップデート") {
                    Body("新しいビルドは Latitude の echo-hub から来ます。インストールのたびに Android が確認します。" +
                        "これはバージョン ${com.rusty.museecho.BuildConfig.VERSION_NAME} です。", Palette.muted)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(value = hubHost, onValueChange = { hubHost = it.take(60) }, singleLine = true,
                            label = { Text("echo-hub") }, modifier = Modifier.width(220.dp))
                        Spacer(Modifier.width(8.dp))
                        TextButton(onClick = {
                            actions.setHubHost(hubHost)
                            updateMessage = "確認中…"
                            uiScope.launch { updateMessage = actions.checkForUpdate() }
                        }) { Text("今すぐ確認") }
                        if (pendingUpdate != null) {
                            Button(onClick = {
                                updateMessage = "ダウンロード中…"
                                actions.installUpdate { updateMessage = it }
                            }) { Text("インストール") }
                        }
                    }
                    updateMessage?.let { Body(it, Palette.muted) }

                    Spacer(Modifier.height(8.dp))
                    Body("このアプリ自体の新しい版は GitHub で確認します（今のタグ： ${BuildConfig.BUILD_TAG}）。更新するときは、その前に設定のバックアップを自動で保存します。", Palette.muted)
                    var ghMessage by remember { mutableStateOf<String?>(null) }
                    var ghRelease by remember { mutableStateOf<GithubRelease?>(null) }
                    var ghBusy by remember { mutableStateOf(false) }
                    TextButton(onClick = {
                        ghMessage = "確認中…"
                        uiScope.launch {
                            when (val r = GithubUpdater(context.applicationContext).checkDetailed()) {
                                is GithubCheck.Available ->
                                    if (r.release.tag == UpdateSkip.skippedTag(context.applicationContext)) {
                                        ghMessage = "タグ ${r.release.tag} は「この版は表示しない」設定です（今のタグ： ${BuildConfig.BUILD_TAG}）"
                                    } else {
                                        ghMessage = null
                                        ghRelease = r.release
                                    }
                                is GithubCheck.UpToDate -> ghMessage = "最新版です（タグ ${r.latestTag ?: BuildConfig.BUILD_TAG}）"
                                is GithubCheck.Failed -> ghMessage = r.message
                            }
                        }
                    }) { Text("更新を確認") }
                    ghMessage?.let { Body(it, Palette.muted) }
                    ghRelease?.let { rel ->
                        AlertDialog(
                            onDismissRequest = { if (!ghBusy) ghRelease = null },
                            title = { Text("新しいバージョンがあります") },
                            text = {
                                Column {
                                    Text("新しいバージョン（タグ ${rel.tag}）が公開されています。\n" +
                                        "今のバージョン： タグ ${BuildConfig.BUILD_TAG}（${BuildConfig.VERSION_NAME}）")
                                    TextButton(onClick = {
                                        UpdateSkip.skip(context.applicationContext, rel.tag)
                                        ghRelease = null
                                        ghMessage = "タグ ${rel.tag} は表示しないようにしました"
                                    }) { Text("この版は表示しない") }
                                }
                            },
                            confirmButton = {
                                TextButton(enabled = !ghBusy, onClick = {
                                    val updater = GithubUpdater(context.applicationContext)
                                    if (!updater.canInstall()) {
                                        ghRelease = null
                                        ghMessage = "インストールの許可が必要です。設定で「このアプリからのインストールを許可」をオンにしてください。"
                                        runCatching { context.startActivity(updater.installPermissionIntent()) }
                                    } else {
                                        ghBusy = true
                                        ghMessage = "ダウンロード中…"
                                        uiScope.launch {
                                            try {
                                                // Safety net first: keep the
                                                // pre-update settings on the device.
                                                val saved = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                                    com.rusty.museecho.update.PreUpdateBackup.save(context.applicationContext)
                                                }
                                                if (saved) {
                                                    GadgetState.log("更新の前に、設定のバックアップを保存しました")
                                                }
                                                val apk = updater.download(rel)
                                                updater.install(apk)
                                                ghMessage = "インストールの確認画面を出しました。"
                                            } catch (e: Exception) {
                                                ghMessage = "更新に失敗しました： ${e.message ?: "通信エラー"}"
                                            }
                                            ghBusy = false
                                            ghRelease = null
                                        }
                                    }
                                }) { Text("更新する") }
                            },
                            dismissButton = { TextButton(onClick = { ghRelease = null }) { Text("あとで") } },
                        )
                    }

                    Spacer(Modifier.height(8.dp))
                    var updWindow by remember { mutableStateOf(prefs.updateWindowEnabled) }
                    ToggleRow("更新確認の時間帯を決める", "自動の更新確認を、下の時間帯の中だけにします（手動の確認はいつでもできます）", updWindow) {
                        updWindow = it
                        prefs.updateWindowEnabled = it
                    }
                    if (updWindow) {
                        var updStart by remember { mutableStateOf(prefs.updateWindowStart) }
                        var updEnd by remember { mutableStateOf(prefs.updateWindowEnd) }
                        var updMsg by remember { mutableStateOf<String?>(null) }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(value = updStart, onValueChange = { updStart = it.take(5) }, singleLine = true,
                                label = { Text("開始") }, modifier = Modifier.weight(1f, fill = false).widthIn(max = 100.dp))
                            Spacer(Modifier.width(8.dp))
                            OutlinedTextField(value = updEnd, onValueChange = { updEnd = it.take(5) }, singleLine = true,
                                label = { Text("終了") }, modifier = Modifier.weight(1f, fill = false).widthIn(max = 100.dp))
                            Spacer(Modifier.width(8.dp))
                            TextButton(onClick = {
                                val s = com.rusty.museecho.gadget.QuietHours.parse(updStart)
                                val e = com.rusty.museecho.gadget.QuietHours.parse(updEnd)
                                if (s == null || e == null) {
                                    updMsg = "時刻は「08:00」の形で入力してください"
                                } else {
                                    prefs.updateWindowStart = "%02d:%02d".format(s.hour, s.minute)
                                    prefs.updateWindowEnd = "%02d:%02d".format(e.hour, e.minute)
                                    updStart = prefs.updateWindowStart
                                    updEnd = prefs.updateWindowEnd
                                    updMsg = "保存しました"
                                }
                            }) { Text("保存") }
                        }
                        updMsg?.let { Body(it, Palette.muted) }
                    }
                }

                Section("backup", "バックアップ") {
                    var backupMsg by remember { mutableStateOf<String?>(null) }
                    var confirmRestore by remember { mutableStateOf(false) }
                    val last = actions.lastBackupMs()
                    Body(if (last == 0L) "設定・ペアリング・メモなどを毎晩（午前3時ごろ）Latitude にバックアップします。まだバックアップがありません。"
                        else "毎晩 Latitude にバックアップしています。最終: " +
                            SimpleDateFormat("M月d日（E）H:mm", Locale.JAPANESE).format(Date(last)), Palette.muted)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = {
                            backupMsg = "バックアップ中…"
                            uiScope.launch { backupMsg = actions.backupNow() ?: "バックアップしました。" }
                        }) { Text("今すぐバックアップ") }
                        TextButton(onClick = { confirmRestore = true }) { Text("バックアップから復元…") }
                    }
                    if (confirmRestore) {
                        Body("この Echo の設定・ペアリング・メモを、Latitude の最新バックアップで置き換えますか？アプリが再起動します。", Palette.amber)
                        Row {
                            TextButton(onClick = {
                                confirmRestore = false
                                backupMsg = "復元中…"
                                actions.restoreBackup { backupMsg = it }
                            }) { Text("復元") }
                            TextButton(onClick = { confirmRestore = false }) { Text("キャンセル") }
                        }
                    }
                    backupMsg?.let { Body(it, Palette.muted) }

                    Spacer(Modifier.height(4.dp))
                    Body("ハブが無い場合は、設定・ペアリング・メモなどを1つのファイルに書き出して保管できます（中身はハブへのバックアップと同じです）。", Palette.muted)
                    var fileMsg by remember { mutableStateOf<String?>(null) }
                    val exportLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
                        androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/json"),
                    ) { uri ->
                        if (uri == null) return@rememberLauncherForActivityResult
                        fileMsg = "書き出し中…"
                        uiScope.launch {
                            val json = actions.exportBackup()
                            fileMsg = if (json == null) {
                                "サービスが動いていません"
                            } else {
                                runCatching {
                                    val out = context.contentResolver.openOutputStream(uri) ?: error("ファイルを開けませんでした")
                                    out.use { it.write(json.toByteArray(Charsets.UTF_8)) }
                                    "ファイルに書き出しました。"
                                }.getOrElse { "書き出しに失敗しました： ${it.message}" }
                            }
                        }
                    }
                    val importLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
                        androidx.activity.result.contract.ActivityResultContracts.OpenDocument(),
                    ) { uri ->
                        if (uri == null) return@rememberLauncherForActivityResult
                        fileMsg = "読み込み中…"
                        uiScope.launch {
                            val json = runCatching {
                                context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                            }.getOrNull()
                            if (json.isNullOrBlank()) {
                                fileMsg = "ファイルを読み取れませんでした"
                            } else {
                                actions.importBackupFile(json) { msg -> fileMsg = msg }
                            }
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { exportLauncher.launch("muse-echo-backup.json") }) { Text("ファイルに書き出し") }
                        TextButton(onClick = { importLauncher.launch(arrayOf("application/json")) }) { Text("ファイルから読み込み") }
                    }
                    fileMsg?.let { Body(it, Palette.muted) }

                    Spacer(Modifier.height(8.dp))
                    Body("自動書き出し", Palette.ink)
                    Body("選んだフォルダへ、上のファイル書き出しと同じ内容を設定ファイルとして定期的に自動で書き出します。", Palette.muted)
                    var autoTreeUri by remember { mutableStateOf(prefs.autoExportTreeUri) }
                    var autoFreq by remember { mutableStateOf(prefs.autoExportFreq) }
                    val autoLastMs = remember { prefs.autoExportLastMs }
                    val autoTreeLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
                        androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree(),
                    ) { uri ->
                        if (uri != null) {
                            runCatching {
                                context.contentResolver.takePersistableUriPermission(
                                    uri,
                                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
                                        android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                                )
                            }
                            prefs.autoExportTreeUri = uri.toString()
                            autoTreeUri = uri.toString()
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { autoTreeLauncher.launch(null) }) {
                            Text(if (autoTreeUri.isBlank()) "保存先フォルダを選ぶ" else "保存先フォルダを変える")
                        }
                        if (autoTreeUri.isNotBlank()) {
                            TextButton(onClick = {
                                prefs.autoExportTreeUri = ""
                                autoTreeUri = ""
                            }) { Text("解除") }
                        }
                    }
                    if (autoTreeUri.isNotBlank()) {
                        val folderName = remember(autoTreeUri) { AutoExport.folderName(context, autoTreeUri) }
                        Body("保存先：${folderName ?: "選択済み"}", Palette.muted)
                    }
                    Body("書き出す間隔", Palette.ink)
                    ChoiceRow(
                        options = AutoExportFreq.entries.map { it.name to it.label },
                        selected = autoFreq.name,
                    ) {
                        autoFreq = AutoExportFreq.fromName(it)
                        prefs.autoExportFreq = autoFreq
                    }
                    var autoKeep by remember { mutableStateOf(prefs.autoExportKeep) }
                    Body("残す件数", Palette.ink)
                    ChoiceRow(
                        options = listOf("3" to "3件", "5" to "5件", "10" to "10件", "20" to "20件"),
                        selected = autoKeep.toString(),
                    ) {
                        autoKeep = it.toIntOrNull() ?: 5
                        prefs.autoExportKeep = autoKeep
                    }
                    Body("自動書き出しのファイルは、新しいものをこの件数だけ残して、古いものから消します。", Palette.muted)
                    if (autoLastMs > 0L) {
                        Body("前回の自動書き出し：" +
                            SimpleDateFormat("yyyy年M月d日 H:mm", Locale.JAPANESE).format(Date(autoLastMs)), Palette.muted)
                    }

                    Spacer(Modifier.height(8.dp))
                    Body("モデルの控え", Palette.ink)
                    Body("ダウンロードしたモデル（ウェイクワードと内蔵音声）をフォルダに控えておくと、アプリを入れ直したときに、ダウンロードし直さずに戻せます。", Palette.muted)
                    var modelBackupMsg by remember { mutableStateOf<String?>(null) }
                    fun takeModelTreePermission(uri: android.net.Uri) {
                        runCatching {
                            context.contentResolver.takePersistableUriPermission(
                                uri,
                                android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
                                    android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                            )
                        }
                    }
                    val modelBackupLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
                        androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree(),
                    ) { uri ->
                        if (uri == null) return@rememberLauncherForActivityResult
                        takeModelTreePermission(uri)
                        modelBackupMsg = "控えています…（モデルの大きさによっては時間がかかります）"
                        uiScope.launch {
                            modelBackupMsg = actions.backupModels(uri.toString())
                                ?: "モデルをフォルダに控えました。"
                        }
                    }
                    val modelRestoreLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
                        androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree(),
                    ) { uri ->
                        if (uri == null) return@rememberLauncherForActivityResult
                        takeModelTreePermission(uri)
                        modelBackupMsg = "モデルを戻しています…"
                        uiScope.launch {
                            modelBackupMsg = actions.restoreModels(uri.toString())
                                ?: "モデルを控えから戻しました。"
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { modelBackupLauncher.launch(null) }) { Text("モデルをフォルダに控える") }
                        TextButton(onClick = { modelRestoreLauncher.launch(null) }) { Text("控えからモデルを戻す") }
                    }
                    modelBackupMsg?.let { Body(it, Palette.muted) }

                    Spacer(Modifier.height(8.dp))
                    Body("設定だけを最初の状態に戻します。ペアリングとトークンはそのまま残ります。", Palette.muted)
                    var resetMsg by remember { mutableStateOf<String?>(null) }
                    var confirmReset by remember { mutableStateOf(false) }
                    TextButton(onClick = { confirmReset = true }) { Text("設定を初期状態に戻す") }
                    resetMsg?.let { Body(it, Palette.muted) }
                    if (confirmReset) {
                        AlertDialog(
                            onDismissRequest = { confirmReset = false },
                            title = { Text("設定を初期状態に戻しますか？") },
                            text = {
                                Text("音声・表示・おやすみ時間などの設定が最初の状態に戻ります。\n" +
                                    "ペアリングとトークンは消えません。アプリが再起動します。")
                            },
                            confirmButton = {
                                TextButton(onClick = {
                                    confirmReset = false
                                    resetMsg = "戻しています…"
                                    actions.resetSettings { resetMsg = it }
                                }) { Text("戻す") }
                            },
                            dismissButton = { TextButton(onClick = { confirmReset = false }) { Text("やめる") } },
                        )
                    }

                    Spacer(Modifier.height(8.dp))
                    Body("アプリを再起動します。設定とペアリングはそのままです。", Palette.muted)
                    TextButton(onClick = { actions.restartApp() }) { Text("アプリを再起動") }
                    var autoRestart by remember { mutableStateOf(prefs.autoRestartWeekly) }
                    ToggleRow("週に1回の自動再起動", "おやすみ時間中に、1週間以上動いていたら自動で再起動します", autoRestart) {
                        autoRestart = it
                        prefs.autoRestartWeekly = it
                    }
                }

                Section("theme", "テーマ") {
                    val themeName by GadgetState.theme.collectAsState()
                    ChoiceRow(options = AppTheme.entries.map { it.name to it.label }, selected = themeName) {
                        GadgetState.setTheme(it)
                        prefs.theme = it
                    }
                }
                Section("background", "背景") {
                    val bgName by GadgetState.background.collectAsState()
                    val themeName by GadgetState.theme.collectAsState()
                    ChoiceRow(options = AppBackground.entries.map { it.name to it.label }, selected = bgName) {
                        GadgetState.setBackground(it)
                        prefs.background = it
                    }
                    Body(AppBackground.of(bgName).blurb, Palette.muted)
                    if (themeName == AppTheme.LAPTOP_COLOURS.name || bgName == AppBackground.LAPTOP_WALLPAPER.name) {
                        Body("ノートPCは muse-echo リポジトリの tools/desktop-sync でこれらを送ります（そこの install.sh）。", Palette.muted)
                    }
                }

                Section("pages", "ページ") {
                    Body("時計からスワイプして行くページです。↑ ↓ で並び替え、オフにすると隠れます。", Palette.muted)
                    PagesEditor()
                }

                Section("home", "ホームと部屋") {
                    val currentName by GadgetState.blobName.collectAsState()
                    var nameField by remember(currentName) { mutableStateOf(currentName) }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(value = nameField, onValueChange = { nameField = it.take(16) }, singleLine = true,
                            label = { Text(if (currentName.isBlank()) "ブロブの名前" else "名前") }, modifier = Modifier.weight(1f, fill = false).widthIn(max = 220.dp))
                        Spacer(Modifier.width(8.dp))
                        TextButton(onClick = {
                            prefs.blobName = nameField
                            GadgetState.setBlobName(prefs.blobName)
                        }, enabled = nameField.trim() != currentName) { Text("保存") }
                    }
                    if (currentName.isBlank()) Body("空のままだと、${GadgetState.museName.value} がそのうち名前を決めます。", Palette.muted)
                    var roomSense by remember { mutableStateOf(prefs.roomSense) }
                    var diaryOn by remember { mutableStateOf(prefs.diary) }
                    var thingOn by remember { mutableStateOf(prefs.dailyThing) }
                    ToggleRow("部屋の明るさ感知", "夜に電気が消えると Echo が眠ります。朝に電気がつくと ${GadgetState.blobCalled()} が起きます。", roomSense) {
                        roomSense = it; prefs.roomSense = it
                    }
                    ToggleRow("${GadgetState.BlobCalled()}の日記", "毎晩 ${GadgetState.museName.value} が ${GadgetState.blobCalled()} の一日を書きます", diaryOn) {
                        diaryOn = it; prefs.diary = it; GadgetState.setDiaryOn(it)
                    }
                    ToggleRow("今日のひとこと", "毎朝、小さな看板に言葉・豆知識・歴史のひとつ", thingOn) {
                        thingOn = it; prefs.dailyThing = it; if (!it) GadgetState.setDailyThing(null)
                    }
                    var roomOn by remember { mutableStateOf(prefs.blobRoom) }
                    var friendOn by remember { mutableStateOf(prefs.blobFriend) }
                    var breakOn by remember { mutableStateOf(prefs.laptopBreak) }
                    var warmOn by remember { mutableStateOf(prefs.warmEvenings) }
                    var bedOn by remember { mutableStateOf(prefs.bedtimeHint) }
                    ToggleRow("${GadgetState.BlobCalled()}の部屋", "週を重ねて集めたものが、後ろに薄く描かれます", roomOn) {
                        roomOn = it; prefs.blobRoom = it; com.rusty.museecho.gadget.GadgetService.instance?.life?.loadRoom()
                    }
                    ToggleRow("友だちの訪問", "友だちがおしゃべりやゲーム、昼寝に立ち寄ります", friendOn) {
                        friendOn = it; prefs.blobFriend = it
                    }
                    ToggleRow("ノートPCの休憩", "ノートPCを2時間使うと声かけ、夜更けには切り上げのヒント", breakOn) {
                        breakOn = it; prefs.laptopBreak = it
                    }
                    ToggleRow("夕方の暖色", "日没から日の出まで画面が少し暖かい色になります", warmOn) {
                        warmOn = it; prefs.warmEvenings = it; if (!it) GadgetState.setWarmth(0f)
                    }
                    var dayNightOn by remember { mutableStateOf(prefs.dayNightLook) }
                    var ambienceOn by remember { mutableStateOf(prefs.ambience) }
                    var uiSoundsOn by remember { mutableStateOf(prefs.uiSounds) }
                    var thinkingCueOn by remember { mutableStateOf(prefs.thinkingCue) }
                    var errorCueOn by remember { mutableStateOf(prefs.errorCue) }
                    var pairingCueOn by remember { mutableStateOf(prefs.pairingCue) }
                    ToggleRow("昼と夜の見た目", "明るい部屋では軽やかに、暗い部屋では深くまぶしさ控えめに（光センサーから）", dayNightOn) {
                        dayNightOn = it; prefs.dayNightLook = it; GadgetState.setLooks(prefs); if (!it) Palette.lift = 0.5f
                    }
                    ToggleRow("雰囲気", "昼は薄い塵、夕方はホタル、冬は雪", ambienceOn) {
                        ambienceOn = it; prefs.ambience = it; GadgetState.setLooks(prefs)
                    }
                    var weatherAccOn by remember { mutableStateOf(prefs.weatherAccents) }
                    ToggleRow("天気の色", "雨では青く、晴れでは金色に、雪では冷たい白にアクセントが寄ります", weatherAccOn) {
                        weatherAccOn = it; prefs.weatherAccents = it; GadgetState.setLooks(prefs)
                    }
                    ToggleRow("UI の音", "柔らかいクリック、ページ間の風の音、カードのチャイム（おやすみ時間は鳴りません）", uiSoundsOn) {
                        uiSoundsOn = it; prefs.uiSounds = it
                    }
                    ToggleRow("考え中の合図音", "返事を待っている間に短い音で知らせます（おやすみ時間は鳴りません）", thinkingCueOn) {
                        thinkingCueOn = it; prefs.thinkingCue = it
                    }
                    ToggleRow("エラーの合図音", "エラーが記録されたときに短い音で知らせます（おやすみ時間は鳴りません）", errorCueOn) {
                        errorCueOn = it; prefs.errorCue = it
                    }
                    ToggleRow("ペアリング完了の合図音", "ペアリングが終わったときに音で知らせます（おやすみ時間は鳴りません）", pairingCueOn) {
                        pairingCueOn = it; prefs.pairingCue = it
                    }
                    ToggleRow("就寝リマインダー", "普段電気が消える時間を覚え、それよりずっと遅くまで起きていると声をかけます", bedOn) {
                        bedOn = it; prefs.bedtimeHint = it
                    }
                    Body("おかえり機能: ノートPCの設定ページ（http://${actions.hubHost()}/settings）でスマホを選んでください。", Palette.muted)
                }

                Section("wellness", "健康リマインダー") {
                    var water by remember { mutableStateOf(prefs.wellnessWater) }
                    var stretch by remember { mutableStateOf(prefs.wellnessStretch) }
                    var eyes by remember { mutableStateOf(prefs.wellnessEyes) }
                    ToggleRow("💧 水を飲む", "1時間ごと", water) { water = it; prefs.wellnessWater = it }
                    ToggleRow("🙆 立って伸びをする", "50分ごと", stretch) { stretch = it; prefs.wellnessStretch = it }
                    ToggleRow("👀 目を休める", "20分ごと（20秒間、遠くを見る）", eyes) { eyes = it; prefs.wellnessEyes = it }
                    var wStart by remember { mutableStateOf(prefs.wellnessStart) }
                    var wEnd by remember { mutableStateOf(prefs.wellnessEnd) }
                    Body("${wStart}時から ${wEnd}時まで。${GadgetState.blobCalled()} からの吹き出しのみで、読み上げません。", Palette.muted)
                    ChoiceRow(options = listOf(8, 9, 10, 12).map { it.toString() to "$it 時から" }, selected = wStart.toString()) {
                        wStart = it.toInt(); prefs.wellnessStart = wStart
                    }
                    ChoiceRow(options = listOf(17, 19, 21, 23).map { it.toString() to "$it 時まで" }, selected = wEnd.toString()) {
                        wEnd = it.toInt(); prefs.wellnessEnd = wEnd
                    }
                }

                Section("night", "夜間画面") {
                    val nightScene by GadgetState.nightScene.collectAsState()
                    ChoiceRow(options = NightScene.entries.map { it.name to it.label }, selected = nightScene) {
                        GadgetState.setNightScene(it)
                        prefs.nightScene = it
                    }
                    Body(NightScene.of(nightScene).blurb.replace("{name}", GadgetState.BlobCalled()) + "。夜に画面が眠っている間の表示です。タップで起きます。", Palette.muted)
                }

                Section("quiet", "おやすみ時間") {
                    Body("ウェイクワードなし、読み上げなし、画面は暗く、タイマーの音は小さく。アラームは鳴ります。", Palette.muted)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(value = quietStart, onValueChange = { quietStart = it.take(5) }, singleLine = true,
                            label = { Text("開始") }, modifier = Modifier.weight(1f, fill = false).widthIn(max = 100.dp))
                        Spacer(Modifier.width(8.dp))
                        OutlinedTextField(value = quietEnd, onValueChange = { quietEnd = it.take(5) }, singleLine = true,
                            label = { Text("終了") }, modifier = Modifier.weight(1f, fill = false).widthIn(max = 100.dp))
                        Spacer(Modifier.width(8.dp))
                        TextButton(onClick = {
                            val s1 = com.rusty.museecho.gadget.QuietHours.parse(quietStart)
                            val e1 = com.rusty.museecho.gadget.QuietHours.parse(quietEnd)
                            val s2 = if (quietStartWknd.isBlank()) null else com.rusty.museecho.gadget.QuietHours.parse(quietStartWknd)
                            val e2 = if (quietEndWknd.isBlank()) null else com.rusty.museecho.gadget.QuietHours.parse(quietEndWknd)
                            if (s1 == null || e1 == null ||
                                (quietStartWknd.isNotBlank() && s2 == null) || (quietEndWknd.isNotBlank() && e2 == null)
                            ) {
                                quietMessage = "22:00 のような24時間表記で入力してください"
                            } else {
                                prefs.quietStart = "%02d:%02d".format(s1.hour, s1.minute)
                                prefs.quietEnd = "%02d:%02d".format(e1.hour, e1.minute)
                                prefs.quietStartWeekend = s2?.let { "%02d:%02d".format(it.hour, it.minute) } ?: ""
                                prefs.quietEndWeekend = e2?.let { "%02d:%02d".format(it.hour, it.minute) } ?: ""
                                quietMessage = "保存しました"
                                actions.refreshQuiet()
                            }
                        }) { Text("保存") }
                        Spacer(Modifier.weight(1f))
                        Switch(checked = quietOn, onCheckedChange = {
                            quietOn = it
                            prefs.quietEnabled = it
                            actions.refreshQuiet()
                        })
                    }
                    quietMessage?.let { Body(it, if (it == "保存しました") Palette.teal else Palette.coral) }
                    Body("週末（土・日）は別の時間にできます。空欄なら平日と同じです。上の「保存」で一緒に保存されます。", Palette.muted)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(value = quietStartWknd, onValueChange = { quietStartWknd = it.take(5) }, singleLine = true,
                            label = { Text("週末の開始") }, modifier = Modifier.weight(1f, fill = false).widthIn(max = 120.dp))
                        Spacer(Modifier.width(8.dp))
                        OutlinedTextField(value = quietEndWknd, onValueChange = { quietEndWknd = it.take(5) }, singleLine = true,
                            label = { Text("週末の終了") }, modifier = Modifier.weight(1f, fill = false).widthIn(max = 120.dp))
                    }
                    ToggleRow("おやすみ時間中は画面を暗くする", "おやすみ時間に入ると画面の明るさを約15%に下げ、終わると元の明るさに戻します", quietDimOn) {
                        quietDimOn = it
                        prefs.quietDim = it
                    }
                    Body("おやすみ時間中、何も操作がなければ画面をオフにするまでの時間:", Palette.muted)
                    ChoiceRow(
                        options = listOf(0 to "しない（暗くするだけ）", 2 to "2分", 5 to "5分", 15 to "15分").map { (m, l) -> m.toString() to l },
                        selected = nightOff.toString(),
                    ) {
                        nightOff = it.toInt()
                        prefs.nightOffMin = nightOff
                    }
                }

                Section("errors", "エラー記録") {
                    // The same file GadgetService's ErrorLog writes (errors.json);
                    // read directly so the record shows even while the service is down.
                    val errorLog = remember { ErrorLog(java.io.File(context.filesDir, "errors.json")) }
                    var errorEntries by remember { mutableStateOf(errorLog.read()) }
                    Body("アプリで起きたエラーの記録です（新しい順、最大${ErrorLog.MAX}件）。赤は異常終了、オレンジは失敗、その他は注意です。", Palette.muted)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { errorEntries = errorLog.read() }) { Text("再読み込み") }
                        TextButton(onClick = {
                            errorLog.clear()
                            errorEntries = emptyList()
                        }) { Text("エラー記録を消す") }
                    }
                    if (errorEntries.isEmpty()) {
                        Body("記録はありません。", Palette.muted)
                    } else {
                        Column(
                            Modifier.fillMaxWidth().heightIn(max = 180.dp).verticalScroll(rememberScrollState())
                                .background(Palette.card, RoundedCornerShape(8.dp)).padding(8.dp),
                        ) {
                            errorEntries.asReversed().forEach { entry ->
                                // Colour by severity (see ErrorSeverity), so a
                                // crash stands out from the recovery notes.
                                Mono(entry, when (com.rusty.museecho.gadget.ErrorSeverity.of(entry)) {
                                    com.rusty.museecho.gadget.ErrorSeverity.CRASH -> Palette.coral
                                    com.rusty.museecho.gadget.ErrorSeverity.ERROR -> Palette.amber
                                    com.rusty.museecho.gadget.ErrorSeverity.WARNING -> Palette.muted
                                })
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.width(16.dp))
            Column(
                Modifier.weight(1f).fillMaxHeight().glass(RoundedCornerShape(14.dp)).padding(10.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("ログ", color = Palette.amber, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = { GadgetState.clearLog() }) { Text("ログを消す") }
                }
                Spacer(Modifier.height(4.dp))
                log.asReversed().forEach { Mono(it) }
            }
        }
    }
}

/** A row of mutually exclusive options, like a segmented control. */
@Composable
private fun ChoiceRow(options: List<Pair<String, String>>, selected: String, onSelect: (String) -> Unit) {
    // FlowRow, not a plain Row: in a Row, a chip that no longer fits in the
    // settings column is measured with only the leftover width, which squeezes
    // its label into a one-character-wide vertical strip at the log panel's
    // edge. FlowRow wraps whole chips to the next line instead.
    FlowRow(
        Modifier.padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        options.forEach { (key, label) ->
            val on = key == selected
            Text(
                label,
                color = if (on) Palette.night else Palette.ink,
                fontSize = 13.sp,
                fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                modifier = Modifier
                    .background(if (on) Palette.violet else Palette.card, RoundedCornerShape(50))
                    .clickable { onSelect(key) }
                    .padding(horizontal = 12.dp, vertical = 7.dp),
            )
        }
    }
}

@Composable
private fun ToggleRow(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Body(title)
            Text(subtitle, color = Palette.muted, fontSize = 12.sp)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

/** The clock styles side by side, each a live miniature; tap one to use it. */
@Composable
private fun ClockFacePicker() {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val current by GadgetState.clockFace.collectAsState()
    var now by remember { mutableStateOf(java.util.Date()) }
    LaunchedEffect(Unit) {
        while (true) {
            kotlinx.coroutines.delay(1000L - System.currentTimeMillis() % 1000L)
            now = java.util.Date()
        }
    }
    androidx.compose.foundation.layout.FlowRow(
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(10.dp),
        verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(10.dp),
    ) {
        ClockFace.entries.forEach { face ->
            val selected = face.name == current
            Column(
                Modifier.width(150.dp)
                    .background(if (selected) Palette.violet.copy(alpha = 0.22f) else Palette.card, RoundedCornerShape(14.dp))
                    .border(if (selected) 2.dp else 0.dp, if (selected) Palette.violet else Color.Transparent, RoundedCornerShape(14.dp))
                    .clickable {
                        GadgetState.setClockFace(face.name)
                        com.rusty.museecho.gadget.Prefs(ctx).clockFace = face.name
                    }
                    .padding(10.dp),
            ) {
                Box(Modifier.fillMaxWidth().height(72.dp), contentAlignment = Alignment.CenterStart) {
                    ClockFaceView(face, now, scale = 0.42f)
                }
                Text(face.label, color = Palette.ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Text(face.blurb, color = Palette.muted, fontSize = 11.sp, maxLines = 2)
            }
        }
    }
}

/** The slideshow clock styles as live miniatures over one of the frame's own photos; tap one to use it. */
@Composable
private fun FrameClockPicker(actions: UiActions) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val current by GadgetState.frameClock.collectAsState()
    val weather by GadgetState.weather.collectAsState()
    var now by remember { mutableStateOf(java.util.Date()) }
    var photo by remember { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
    LaunchedEffect(Unit) {
        photo = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            actions.framePhotos().randomOrNull()?.let { f ->
                runCatching {
                    android.graphics.BitmapFactory.decodeFile(f.path, android.graphics.BitmapFactory.Options().apply { inSampleSize = 4 })?.asImageBitmap()
                }.getOrNull()
            }
        }
        while (true) {
            kotlinx.coroutines.delay(1000L - System.currentTimeMillis() % 1000L)
            now = java.util.Date()
        }
    }
    androidx.compose.foundation.layout.FlowRow(
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(10.dp),
        verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(10.dp),
    ) {
        FrameClock.entries.forEach { style ->
            val selected = style.name == current
            Column(
                Modifier.width(205.dp)
                    .background(if (selected) Palette.violet.copy(alpha = 0.22f) else Palette.card, RoundedCornerShape(14.dp))
                    .border(if (selected) 2.dp else 0.dp, if (selected) Palette.violet else Color.Transparent, RoundedCornerShape(14.dp))
                    .clickable {
                        GadgetState.setFrameClock(style.name)
                        com.rusty.museecho.gadget.Prefs(ctx).frameClock = style.name
                    }
                    .padding(8.dp),
            ) {
                // A 2:1 miniature of the Echo's screen: the photo (or a dusky gradient) and the clock on it.
                Box(Modifier.fillMaxWidth().height(92.dp).clip(RoundedCornerShape(8.dp))
                    .background(androidx.compose.ui.graphics.Brush.linearGradient(listOf(Color(0xFF5B7DB8), Color(0xFFE8A27A))))) {
                    photo?.let {
                        androidx.compose.foundation.Image(it, contentDescription = null, modifier = Modifier.fillMaxSize(),
                            contentScale = androidx.compose.ui.layout.ContentScale.Crop)
                    }
                    FrameClockOverlay(style, now, weather, scale = 0.2f)
                }
                Text(style.label, color = Palette.ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 6.dp))
                Text(style.blurb, color = Palette.muted, fontSize = 11.sp, maxLines = 2)
            }
        }
    }
}


/** Reorder and hide the swipe pages (the clock always stays first). */
@Composable
private fun PagesEditor() {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val orderNames by GadgetState.pageOrder.collectAsState()
    val hidden by GadgetState.pagesHidden.collectAsState()
    val order = HomePage.ordered(orderNames)
    fun save(newOrder: List<HomePage>, newHidden: Set<String>) {
        val p = com.rusty.museecho.gadget.Prefs(ctx)
        p.pageOrder = newOrder.map { it.name }
        p.pagesHidden = newHidden
        GadgetState.setPages(p.pageOrder, p.pagesHidden)
    }
    order.forEachIndexed { i, pg ->
        Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("${i + 1}.", color = Palette.muted, fontSize = 14.sp, modifier = Modifier.width(26.dp))
            Body(if (pg == HomePage.BLOB) GadgetState.BlobCalled() else pg.label, if (pg.name in hidden) Palette.muted else Palette.ink)
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { save(order.toMutableList().apply { add(i - 1, removeAt(i)) }, hidden) }, enabled = i > 0) { Text("↑") }
            TextButton(onClick = { save(order.toMutableList().apply { add(i + 1, removeAt(i)) }, hidden) }, enabled = i < order.size - 1) { Text("↓") }
            Switch(checked = pg.name !in hidden, onCheckedChange = { on -> save(order, if (on) hidden - pg.name else hidden + pg.name) })
        }
    }
}
