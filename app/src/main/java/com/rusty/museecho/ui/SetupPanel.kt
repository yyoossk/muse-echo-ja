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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rusty.museecho.gadget.BlePairing
import com.rusty.museecho.gadget.GadgetState
import com.rusty.museecho.gadget.Link
import com.rusty.museecho.gadget.Prefs
import kotlinx.coroutines.launch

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
    var showPairing by remember { mutableStateOf(false) }
    var followUp by remember { mutableStateOf(prefs.followUp) }
    var museMsgs by remember { mutableStateOf(prefs.showMuseInitiated) }
    var gadgetAlerts by remember { mutableStateOf(prefs.showGadgetAlerts) }
    var serverPill by remember { mutableStateOf(prefs.showServerPill) }
    var quietOn by remember { mutableStateOf(prefs.quietEnabled) }
    var quietStart by remember { mutableStateOf(prefs.quietStart) }
    var quietEnd by remember { mutableStateOf(prefs.quietEnd) }
    var quietMessage by remember { mutableStateOf<String?>(null) }
    var brief by remember { mutableStateOf(prefs.morningBrief) }
    var voiceChoice by remember { mutableStateOf(actions.voiceLevel()) }
    val voiceStatus by actions.voiceStatus().collectAsState()
    var speedResult by remember { mutableStateOf<String?>(null) }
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
    var lat by remember { mutableStateOf("%.4f".format(prefs.weatherLat)) }
    var lon by remember { mutableStateOf("%.4f".format(prefs.weatherLon)) }
    var weatherMessage by remember { mutableStateOf<String?>(null) }
    val bleOk = remember { actions.blePairingSupported() }
    val museName by GadgetState.museName.collectAsState()
    var nameField by remember { mutableStateOf(museName) }
    var laptopHost by remember { mutableStateOf(actions.laptopHost()) }
    var laptopToken by remember { mutableStateOf("") }
    var hasLaptopToken by remember { mutableStateOf(actions.hasLaptopToken()) }
    var laptopMessage by remember { mutableStateOf<String?>(null) }
    var wakeOn by remember { mutableStateOf(actions.wakeWordEnabled()) }
    var wakePhrase by remember { mutableStateOf(actions.wakePhrase()) }
    var wakeMessage by remember { mutableStateOf<String?>(null) }
    val wakeModel = remember { actions.wakeModelPresent() }

    Box(Modifier.fillMaxSize().background(Palette.night)) {
        Row(Modifier.fillMaxSize().padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 12.dp)) {
            Column(Modifier.weight(1.15f).fillMaxHeight().verticalScroll(rememberScrollState())) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Muse ガジェットの設定", color = Palette.ink, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = onClose) { Text("完了") }
                }
                Body("この Echo Show は ${actions.bleName()}（${actions.nodeId()}）です。", Palette.muted)
                var pinMessage by remember { mutableStateOf<String?>(null) }
                TextButton(onClick = { pinMessage = actions.pinToHomeScreen() }) { Text("Muse Echo をホーム画面に追加") }
                pinMessage?.let { Body(it, Palette.muted) }

                if (paired && !showPairing) {
                    SectionTitle("Muse")
                    Body("Paired ✓  ${if (link == Link.CONNECTED) "$museName に接続しました。" else linkDetail.ifEmpty { "接続中…" }}", Palette.teal)
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = actions::reconnect) { Text("再接続") }
                        if (confirmUnpair) {
                            Button(onClick = { actions.unpair(); confirmUnpair = false }) { Text("本当に解除する") }
                        } else {
                            OutlinedButton(onClick = { confirmUnpair = true }) { Text("ペアリング解除") }
                        }
                        TextButton(onClick = { showPairing = true }) { Text("トークンとペアリング…") }
                    }
                } else {
                    SectionTitle("1 · SDKトークン")
                    if (hasToken) {
                        Body("保存済み ✓ 下で差し替えられます。", Palette.teal)
                    } else {
                        Body("gadgets.muse.ai → Account → SDK tokens で取得して、ここに貼ってください。" +
                            "または: adb push sdk_token /sdcard/Android/data/com.rusty.museecho/files/ してアプリを再起動。")
                    }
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

                    SectionTitle("2 · Muse アプリとペアリング")
                    when {
                        !bleOk && !paired -> Body("この Echo のシステムではアプリが Bluetooth LE を使えないため、代わりにノートPCからペアリングしてください。" +
                            "muse-echo プロジェクトの tools/pair-via-linux.sh を実行し、表示される Muse アプリの手順に従ってください。ペアリングは自動でここにコピーされます。")
                        paired && ble != BlePairing.ADVERTISING && ble != BlePairing.CONNECTED ->
                            Body("Paired ✓  ${if (link == Link.CONNECTED) "$linkDetail に接続しました。" else linkDetail}", Palette.teal)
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
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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

                }

                SectionTitle("画面での名前")
                Body("画面であなたの Muse を何と呼ぶか。Muse 自身も設定できます（display.set_profile）。", Palette.muted)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(value = nameField, onValueChange = { nameField = it.take(32) }, singleLine = true,
                        modifier = Modifier.weight(1f))
                    Spacer(Modifier.width(8.dp))
                    Button(onClick = { actions.setMuseName(nameField.trim()) },
                        enabled = nameField.isNotBlank() && nameField.trim() != museName) { Text("保存") }
                }

                SectionTitle("ノートPC連携")
                Body(if (hasLaptopToken) "Set up ✓  Muse can run your laptop shortcuts." else
                    "Lets Muse run the laptop shortcuts Sofa's Coding Mode uses. Paste the token from " +
                        "~/.config/sofa-laptop-companion/token on the laptop.", if (hasLaptopToken) Palette.teal else Palette.ink)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(value = laptopHost, onValueChange = { laptopHost = it }, singleLine = true,
                        label = { Text("Host:port") }, modifier = Modifier.weight(0.9f))
                    Spacer(Modifier.width(8.dp))
                    OutlinedTextField(value = laptopToken, onValueChange = { laptopToken = it }, singleLine = true,
                        label = { Text("Token") }, modifier = Modifier.weight(1f))
                    Spacer(Modifier.width(8.dp))
                    Button(onClick = {
                        actions.saveLaptop(laptopHost, laptopToken.ifBlank { null })
                        if (laptopToken.isNotBlank()) hasLaptopToken = true
                        laptopToken = ""
                        laptopMessage = "保存しました"
                    }) { Text("保存") }
                }
                laptopMessage?.let { Body(it, Palette.teal) }

                SectionTitle("クイックアクション")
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
                        qaMessage = "Saved"
                    }) { Text("保存") }
                    TextButton(onClick = {
                        com.rusty.museecho.integrations.QuickActions.DEFAULTS.forEachIndexed { i, a -> qaLabels[i] = a.label; qaPrompts[i] = a.prompt }
                        qaMessage = "Defaults restored; Save to keep them"
                    }) { Text("既定に戻す") }
                }
                qaMessage?.let { Body(it, Palette.teal) }

                SectionTitle("時計の文字盤")
                ClockFacePicker()

                SectionTitle("フォトフレーム")
                Body(if (photoCount == 0) "No photos yet. Drop pictures in \"Pictures/Echo Frame\" on the laptop (Syncthing " +
                    "brings them over within 15 minutes), or $museName can add some (frame.add)." else
                    "$photoCount photos. Starts after the Echo's been idle this long; a tap ends it. New pictures in the " +
                    "laptop's \"Pictures/Echo Frame\" folder arrive by themselves.", Palette.muted)
                Body("スライドショー時計", Palette.ink)
                FrameClockPicker(actions)
                var syncMsg by remember { mutableStateOf<String?>(null) }
                TextButton(onClick = {
                    syncMsg = "Checking the Latitude…"
                    uiScope.launch {
                        val n = actions.syncPhotosNow()
                        syncMsg = if (n == 0) "Up to date." else "Added $n photo${if (n == 1) "" else "s"}."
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

                SectionTitle("音声の種類")
                Body("高いほど自然ですが Echo では遅くなります。Low は会話についてこられますが、Medium は数秒待ってから話し始め、High はこのチップでは遅すぎます。各レベルは初回だけダウンロードします。" +
                    "日本語の声は「システム」が本線です（システムTTSが日本語を優先します）。内蔵の Piper は英語専用です。", Palette.muted)
                ChoiceRow(
                    options = listOf("SYSTEM" to "システム") + com.rusty.museecho.gadget.NeuralVoice.Level.entries.map {
                        it.name to (it.label + if (actions.voiceInstalled(it)) "" else " · ${it.sizeMb} MB")
                    },
                    selected = voiceChoice,
                ) {
                    voiceChoice = it
                    speedResult = null
                    actions.setVoiceLevel(it)
                }
                val voiceLine = when (val st = voiceStatus) {
                    is com.rusty.museecho.gadget.NeuralVoice.Status.Downloading -> "ダウンロード中 ${st.level.label}… ${st.percent}%" to Palette.amber
                    is com.rusty.museecho.gadget.NeuralVoice.Status.Ready -> "${st.level.label} の声の準備ができました" to Palette.teal
                    is com.rusty.museecho.gadget.NeuralVoice.Status.Failed -> "${st.level.label}: ${st.why}" to Palette.coral
                    com.rusty.museecho.gadget.NeuralVoice.Status.Idle -> (if (voiceChoice == "SYSTEM") "システムの声を使用中" else "読み込み中…") to Palette.muted
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Body(voiceLine.first, voiceLine.second)
                    Spacer(Modifier.weight(1f))
                    if (voiceStatus is com.rusty.museecho.gadget.NeuralVoice.Status.Ready) {
                        TextButton(onClick = {
                            speedResult = "音なしでテスト中…"
                            uiScope.launch { speedResult = actions.voiceSpeedTest() }
                        }) { Text("速度をテスト") }
                    }
                }
                speedResult?.let { Body(it, Palette.muted) }

                SectionTitle("静止")
                val stillUntil by GadgetState.stillUntil.collectAsState()
                val stillOn = stillUntil > System.currentTimeMillis()
                Body(when {
                    !stillOn -> "${GadgetState.BlobCalled()} and its friends breathe, drift and fidget when idle. Stop that for a while:"
                    stillUntil == Long.MAX_VALUE -> "Holding still until you turn it off. (Reactions, talking, games and visits still move.)"
                    else -> "Holding still until ${java.text.SimpleDateFormat("h:mm a", java.util.Locale.US).format(java.util.Date(stillUntil))}. (Reactions, talking, games and visits still move.)"
                }, Palette.muted)
                ChoiceRow(options = listOf("0" to "Off", "30" to "30 min", "60" to "1 hour", "120" to "2 hours", "-1" to "Until I turn it off"),
                    selected = if (!stillOn) "0" else "") {
                    com.rusty.museecho.gadget.GadgetService.instance?.setStill(it.toInt())
                }

                SectionTitle("${GadgetState.BlobCalled()}'s energy")
                val ctx = androidx.compose.ui.platform.LocalContext.current
                val energy by GadgetState.blobEnergy.collectAsState()
                androidx.compose.material3.Slider(
                    value = energy,
                    onValueChange = { GadgetState.setBlobEnergy(it) },
                    onValueChangeFinished = { com.rusty.museecho.gadget.Prefs(ctx).blobEnergy = GadgetState.blobEnergy.value },
                    steps = 3,
                )
                Body(when {
                    energy < 0.2f -> "Calm: slow breaths, antics about once an hour."
                    energy < 0.45f -> "Mellow: an antic every half hour or so."
                    energy < 0.7f -> "Normal: an antic every 20 minutes or so."
                    energy < 0.9f -> "Lively: quicker breathing, antics every 10 minutes."
                    else -> "Hyper: bouncy, and up to something every few minutes."
                }, Palette.muted)
                var sounds by remember { mutableStateOf(com.rusty.museecho.gadget.Prefs(ctx).blobSounds) }
                ToggleRow("${GadgetState.BlobCalled()}'s sounds", "Tiny, quiet chirps when it hops, yawns or celebrates. Never during quiet hours or while talking.", sounds) {
                    sounds = it
                    com.rusty.museecho.gadget.Prefs(ctx).blobSounds = it
                }

                SectionTitle("ウェイクワードの感度")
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

                SectionTitle("ウェイクワード")
                ChoiceRow(
                    options = listOf("ねえ ミューズ", "ミューズ", "ねえ ${museName.lowercase()}").distinct().map { it to "\"$it\"" },
                    selected = wakePhrase.trim().lowercase(),
                ) {
                    wakePhrase = it
                    wakeMessage = actions.setWakeWord(wakeOn, it)
                }
                Body(if (wakeModel) "フレーズを言ってから話しかけてください。話し終わると送信されます。認識は Echo 上でオフラインで行います。" else
                    "オフライン音声モデルがまだ Echo に入っていません。", if (wakeModel) Palette.muted else Palette.coral)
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
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = {
                        wakeMessage = "音なしでテスト中…"
                        uiScope.launch { wakeMessage = actions.testWakePhrase(wakePhrase) }
                    }) { Text("フレーズをテスト") }
                }
                if (wakeOn && wakePhrase.trim().lowercase() != actions.wakePhrase()) {
                    TextButton(onClick = { wakeMessage = actions.setWakeWord(true, wakePhrase) }) { Text("このフレーズを使う") }
                }
                wakeMessage?.let { Body(it, if (it.contains("✓")) Palette.teal else Palette.coral) }

                SectionTitle("動作")
                ToggleRow("Muse の返事を読み上げる", "読み上げエンジンが必要です（例: F-Droid の RHVoice）", speak) {
                    speak = it
                    prefs.speakReplies = it
                }
                ToggleRow("前面に出る", "Muse が何か表示したら他のアプリより前に出て、1分何もなければ戻ります", front) {
                    front = it
                    prefs.comeToFront = it
                }
                var autoBright by remember { mutableStateOf(prefs.autoBrightness) }
                ToggleRow("明るさ自動調整", "部屋の明るさに合わせます。暗い所では暗く、明るい所では明るく", autoBright) {
                    autoBright = it
                    prefs.autoBrightness = it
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
                    if (known.isEmpty()) Body("Apps appear here as the laptop sends notifications; switch off any you don't want.", Palette.muted)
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

                SectionTitle("天気の場所")
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(value = lat, onValueChange = { lat = it.take(10) }, singleLine = true,
                        label = { Text("緯度") }, modifier = Modifier.width(130.dp))
                    Spacer(Modifier.width(8.dp))
                    OutlinedTextField(value = lon, onValueChange = { lon = it.take(10) }, singleLine = true,
                        label = { Text("経度") }, modifier = Modifier.width(130.dp))
                    Spacer(Modifier.width(8.dp))
                    TextButton(onClick = {
                        val la = lat.trim().toDoubleOrNull()
                        val lo = lon.trim().toDoubleOrNull()
                        weatherMessage = if (la == null || lo == null || la !in -90.0..90.0 || lo !in -180.0..180.0) {
                            "Enter decimal coordinates, e.g. 30.3322 and -81.6557"
                        } else {
                            actions.saveWeatherLocation(la, lo)
                            "Saved"
                        }
                    }) { Text("保存") }
                }
                weatherMessage?.let { Body(it, if (it == "保存しました") Palette.teal else Palette.coral) }

                SectionTitle("アップデート")
                Body("New builds come from the Latitude's echo-hub; Android asks you to confirm each install. " +
                    "This is version ${com.rusty.museecho.BuildConfig.VERSION_NAME}.", Palette.muted)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(value = hubHost, onValueChange = { hubHost = it.take(60) }, singleLine = true,
                        label = { Text("echo-hub") }, modifier = Modifier.width(220.dp))
                    Spacer(Modifier.width(8.dp))
                    TextButton(onClick = {
                        actions.setHubHost(hubHost)
                        updateMessage = "Checking…"
                        uiScope.launch { updateMessage = actions.checkForUpdate() }
                    }) { Text("今すぐ確認") }
                    if (pendingUpdate != null) {
                        Button(onClick = {
                            updateMessage = "Downloading…"
                            actions.installUpdate { updateMessage = it }
                        }) { Text("インストール") }
                    }
                }
                updateMessage?.let { Body(it, Palette.muted) }

                SectionTitle("バックアップ")
                var backupMsg by remember { mutableStateOf<String?>(null) }
                var confirmRestore by remember { mutableStateOf(false) }
                val last = actions.lastBackupMs()
                Body(if (last == 0L) "Backs up settings, pairing, notes and the rest to the Latitude each night (around 3 a.m.). No backup yet."
                    else "Backed up to the Latitude each night. Last: " +
                        SimpleDateFormat("EEE MMM d, h:mm a", Locale.US).format(Date(last)), Palette.muted)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = {
                        backupMsg = "Backing up…"
                        uiScope.launch { backupMsg = actions.backupNow() ?: "Backed up." }
                    }) { Text("今すぐバックアップ") }
                    TextButton(onClick = { confirmRestore = true }) { Text("バックアップから復元…") }
                }
                if (confirmRestore) {
                    Body("この Echo の設定・ペアリング・メモを、Latitude の最新バックアップで置き換えますか？アプリが再起動します。", Palette.amber)
                    Row {
                        TextButton(onClick = {
                            confirmRestore = false
                            backupMsg = "Restoring…"
                            actions.restoreBackup { backupMsg = it }
                        }) { Text("復元") }
                        TextButton(onClick = { confirmRestore = false }) { Text("キャンセル") }
                    }
                }
                backupMsg?.let { Body(it, Palette.muted) }

                SectionTitle("テーマ")
                val themeName by GadgetState.theme.collectAsState()
                ChoiceRow(options = AppTheme.entries.map { it.name to it.label }, selected = themeName) {
                    GadgetState.setTheme(it)
                    prefs.theme = it
                }
                SectionTitle("背景")
                val bgName by GadgetState.background.collectAsState()
                ChoiceRow(options = AppBackground.entries.map { it.name to it.label }, selected = bgName) {
                    GadgetState.setBackground(it)
                    prefs.background = it
                }
                Body(AppBackground.of(bgName).blurb, Palette.muted)
                if (themeName == AppTheme.LAPTOP_COLOURS.name || bgName == AppBackground.LAPTOP_WALLPAPER.name) {
                    Body("The laptop sends these with tools/desktop-sync in the muse-echo repo (install.sh there).", Palette.muted)
                }

                SectionTitle("ページ")
                Body("時計からスワイプして行くページです。↑ ↓ で並び替え、オフにすると隠れます。", Palette.muted)
                PagesEditor()

                SectionTitle("ホームと部屋")
                val currentName by GadgetState.blobName.collectAsState()
                var nameField by remember(currentName) { mutableStateOf(currentName) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(value = nameField, onValueChange = { nameField = it.take(16) }, singleLine = true,
                        label = { Text(if (currentName.isBlank()) "The blob's name" else "Name") }, modifier = Modifier.width(220.dp))
                    Spacer(Modifier.width(8.dp))
                    TextButton(onClick = {
                        prefs.blobName = nameField
                        GadgetState.setBlobName(prefs.blobName)
                    }, enabled = nameField.trim() != currentName) { Text("保存") }
                }
                if (currentName.isBlank()) Body("${GadgetState.museName.value} will pick one soon if you leave it empty.", Palette.muted)
                var roomSense by remember { mutableStateOf(prefs.roomSense) }
                var diaryOn by remember { mutableStateOf(prefs.diary) }
                var thingOn by remember { mutableStateOf(prefs.dailyThing) }
                ToggleRow("Room sense", "Lights off at night: the Echo goes to sleep. Lights on in the morning: ${GadgetState.blobCalled()} wakes up.", roomSense) {
                    roomSense = it; prefs.roomSense = it
                }
                ToggleRow("${GadgetState.BlobCalled()}'s diary", "Each evening ${GadgetState.museName.value} writes ${GadgetState.blobCalled()}'s day", diaryOn) {
                    diaryOn = it; prefs.diary = it; GadgetState.setDiaryOn(it)
                }
                ToggleRow("Thing of the day", "A word, fact or bit of history on a little sign each morning", thingOn) {
                    thingOn = it; prefs.dailyThing = it; if (!it) GadgetState.setDailyThing(null)
                }
                var roomOn by remember { mutableStateOf(prefs.blobRoom) }
                var friendOn by remember { mutableStateOf(prefs.blobFriend) }
                var breakOn by remember { mutableStateOf(prefs.laptopBreak) }
                var warmOn by remember { mutableStateOf(prefs.warmEvenings) }
                var bedOn by remember { mutableStateOf(prefs.bedtimeHint) }
                ToggleRow("${GadgetState.BlobCalled()}'s room", "Things it collects over the weeks, drawn faintly behind it", roomOn) {
                    roomOn = it; prefs.blobRoom = it; com.rusty.museecho.gadget.GadgetService.instance?.life?.loadRoom()
                }
                ToggleRow("Friend visits", "Its friends drop by to chat, play games or nap", friendOn) {
                    friendOn = it; prefs.blobFriend = it
                }
                ToggleRow("Laptop breaks", "A nudge after 2 hours at the laptop, and a wind-down hint late at night", breakOn) {
                    breakOn = it; prefs.laptopBreak = it
                }
                ToggleRow("Warm evenings", "The screen turns a little warmer from sunset to sunrise", warmOn) {
                    warmOn = it; prefs.warmEvenings = it; if (!it) GadgetState.setWarmth(0f)
                }
                var dayNightOn by remember { mutableStateOf(prefs.dayNightLook) }
                var ambienceOn by remember { mutableStateOf(prefs.ambience) }
                var uiSoundsOn by remember { mutableStateOf(prefs.uiSounds) }
                ToggleRow("Day and night look", "Airier in a bright room, deeper and lower-glare in a dim one (from the light sensor)", dayNightOn) {
                    dayNightOn = it; prefs.dayNightLook = it; GadgetState.setLooks(prefs); if (!it) Palette.lift = 0.5f
                }
                ToggleRow("Ambience", "Faint dust motes by day, fireflies in the evening, snow in winter", ambienceOn) {
                    ambienceOn = it; prefs.ambience = it; GadgetState.setLooks(prefs)
                }
                var weatherAccOn by remember { mutableStateOf(prefs.weatherAccents) }
                ToggleRow("Weather colours", "Accents lean bluer in rain, golden in sun, cool white in snow", weatherAccOn) {
                    weatherAccOn = it; prefs.weatherAccents = it; GadgetState.setLooks(prefs)
                }
                ToggleRow("UI sounds", "Soft clicks, a whoosh between pages, a chime for cards (never in quiet hours)", uiSoundsOn) {
                    uiSoundsOn = it; prefs.uiSounds = it
                }
                ToggleRow("Bedtime reminder", "Learns when the lights usually go off and mentions it if you're up much later", bedOn) {
                    bedOn = it; prefs.bedtimeHint = it
                }
                Body("Welcome home: pick your phone on the laptop settings page (http://${actions.hubHost()}/settings).", Palette.muted)

                SectionTitle("健康リマインダー")
                var water by remember { mutableStateOf(prefs.wellnessWater) }
                var stretch by remember { mutableStateOf(prefs.wellnessStretch) }
                var eyes by remember { mutableStateOf(prefs.wellnessEyes) }
                ToggleRow("💧 水を飲む", "1時間ごと", water) { water = it; prefs.wellnessWater = it }
                ToggleRow("🙆 立って伸びをする", "50分ごと", stretch) { stretch = it; prefs.wellnessStretch = it }
                ToggleRow("👀 目を休める", "20分ごと（20秒間、遠くを見る）", eyes) { eyes = it; prefs.wellnessEyes = it }
                var wStart by remember { mutableStateOf(prefs.wellnessStart) }
                var wEnd by remember { mutableStateOf(prefs.wellnessEnd) }
                Body("Between ${wStart}:00 and ${wEnd}:00. A bubble from ${GadgetState.blobCalled()}, never spoken.", Palette.muted)
                ChoiceRow(options = listOf(8, 9, 10, 12).map { it.toString() to "from $it:00" }, selected = wStart.toString()) {
                    wStart = it.toInt(); prefs.wellnessStart = wStart
                }
                ChoiceRow(options = listOf(17, 19, 21, 23).map { it.toString() to "until $it:00" }, selected = wEnd.toString()) {
                    wEnd = it.toInt(); prefs.wellnessEnd = wEnd
                }

                SectionTitle("夜間画面")
                val nightScene by GadgetState.nightScene.collectAsState()
                ChoiceRow(options = NightScene.entries.map { it.name to it.label }, selected = nightScene) {
                    GadgetState.setNightScene(it)
                    prefs.nightScene = it
                }
                Body(NightScene.of(nightScene).blurb.replace("{name}", GadgetState.BlobCalled()) + " when the screen sleeps overnight. A tap wakes it.", Palette.muted)

                SectionTitle("おやすみ時間")
                Body("ウェイクワードなし、読み上げなし、画面は暗く、タイマーの音は小さく。アラームは鳴ります。", Palette.muted)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(value = quietStart, onValueChange = { quietStart = it.take(5) }, singleLine = true,
                        label = { Text("開始") }, modifier = Modifier.width(100.dp))
                    Spacer(Modifier.width(8.dp))
                    OutlinedTextField(value = quietEnd, onValueChange = { quietEnd = it.take(5) }, singleLine = true,
                        label = { Text("終了") }, modifier = Modifier.width(100.dp))
                    Spacer(Modifier.width(8.dp))
                    TextButton(onClick = {
                        val s1 = com.rusty.museecho.gadget.QuietHours.parse(quietStart)
                        val e1 = com.rusty.museecho.gadget.QuietHours.parse(quietEnd)
                        if (s1 == null || e1 == null) {
                            quietMessage = "Use 24-hour times like 22:00"
                        } else {
                            prefs.quietStart = "%02d:%02d".format(s1.hour, s1.minute)
                            prefs.quietEnd = "%02d:%02d".format(e1.hour, e1.minute)
                            quietMessage = "Saved"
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
                Body("During quiet hours, turn the screen off after it's been idle for:", Palette.muted)
                ChoiceRow(
                    options = listOf(0 to "Never (just dim)", 2 to "2 min", 5 to "5 min", 15 to "15 min").map { (m, l) -> m.toString() to l },
                    selected = nightOff.toString(),
                ) {
                    nightOff = it.toInt()
                    prefs.nightOffMin = nightOff
                }
            }
            Spacer(Modifier.width(16.dp))
            Column(
                Modifier.weight(1f).fillMaxHeight().glass(RoundedCornerShape(14.dp)).padding(10.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                Text("Log", color = Palette.amber, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(4.dp))
                log.asReversed().forEach { Mono(it) }
            }
        }
    }
}

/** A row of mutually exclusive options, like a segmented control. */
@Composable
private fun ChoiceRow(options: List<Pair<String, String>>, selected: String, onSelect: (String) -> Unit) {
    Row(Modifier.padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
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
