package com.rusty.museecho.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toAndroidRect
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rusty.museecho.gadget.BrightnessMode
import com.rusty.museecho.gadget.DownloadControl
import com.rusty.museecho.gadget.GadgetState
import com.rusty.museecho.gadget.WatchState
import com.rusty.museecho.gadget.Link
import com.rusty.museecho.gadget.Screen
import com.rusty.museecho.gadget.Talk
import com.rusty.museecho.integrations.Weather
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.delay

/** Whitespace runs for the caption word count, compiled once (round-8 lightweighting). */
private val WS_SPLIT = Regex("\\s+")

interface UiActions {
    fun toggleTalk()
    /** Stop the reply being spoken right now (either speech engine). */
    fun stopSpeaking()
    /** Skip the sentence being read right now and move to the next one. */
    fun skipSentence()
    /** The manual brightness percent (null = automatic), for the home-screen brightness button. */
    fun brightnessLevel(): Int?
    /** Step the screen brightness to the next level (wrapping); returns the new percent. */
    fun cycleBrightness(): Int
    fun sendText(text: String)
    fun micLevel(): Float
    fun dismissScreen()
    fun clearCaptions()
    fun pair()
    fun cancelPair()
    fun reconnect()
    fun unpair()
    fun saveToken(token: String): String?
    fun hasToken(): Boolean
    fun isPaired(): Boolean
    fun bleName(): String
    fun nodeId(): String
    fun dismissRinging()
    /** Snooze what's ringing: silence it and ring again in five minutes. */
    fun snoozeRinging()
    fun cancelTimer(id: String)
    /** Cancel every timer and alarm at once. */
    fun cancelAllTimers()
    fun blePairingSupported(): Boolean
    fun setMuseName(name: String)
    fun laptopHost(): String
    fun hasLaptopToken(): Boolean
    fun saveLaptop(host: String, token: String?)
    fun timers(): kotlinx.coroutines.flow.StateFlow<List<com.rusty.museecho.integrations.Countdown>>
    fun ringing(): kotlinx.coroutines.flow.StateFlow<List<com.rusty.museecho.integrations.Countdown>>
    fun showImage(bitmap: android.graphics.Bitmap)
    fun refreshQuiet()
    fun setMicOff(off: Boolean)
    /** Read today's schedule aloud from the on-device agenda (works offline). */
    fun speakTodaySchedule()
    fun findPhone()
    fun notes(): kotlinx.coroutines.flow.StateFlow<com.rusty.museecho.integrations.PinnedNote>
    fun removeNote(item: String)
    fun glance(): kotlinx.coroutines.flow.StateFlow<com.rusty.museecho.integrations.GlanceLine>
    fun history(): kotlinx.coroutines.flow.StateFlow<List<com.rusty.museecho.integrations.Exchange>>
    fun togglePlayback()
    fun stopPlayback()
    fun saveWeatherLocation(lat: Double, lon: Double)
    /** Ask the home-screen app to pin a Muse Echo icon; returns what happened. */
    fun pinToHomeScreen(): String
    fun agenda(): kotlinx.coroutines.flow.StateFlow<com.rusty.museecho.integrations.AgendaDay>
    fun installUpdate(onResult: (String) -> Unit)
    suspend fun checkForUpdate(): String
    fun hubHost(): String
    fun setHubHost(host: String)
    /** The buttons showing now (this part of the day's set, else the all-day ones). */
    fun quickActions(): kotlinx.coroutines.flow.StateFlow<List<com.rusty.museecho.integrations.QuickAction>>
    /** The all-day buttons, as edited in Setup. */
    fun allDayQuickActions(): List<com.rusty.museecho.integrations.QuickAction>
    fun runQuickAction(a: com.rusty.museecho.integrations.QuickAction)
    fun saveQuickActions(list: List<com.rusty.museecho.integrations.QuickAction>)
    fun framePhotos(): List<java.io.File>
    fun frameDelayMin(): Int
    fun setFrameDelayMin(min: Int)
    fun wakeSensitivity(): com.rusty.museecho.gadget.WakeWord.Sensitivity
    fun setWakeSensitivity(s: com.rusty.museecho.gadget.WakeWord.Sensitivity)
    fun wakeWordEnabled(): Boolean
    fun wakePhrase(): String
    fun wakeModelPresent(): Boolean
    fun setWakeWord(enabled: Boolean, phrase: String): String?
    /** The optional second wake phrase ("" = only one phrase). */
    fun wakePhrase2(): String
    /** Save the second wake phrase and re-apply the wake word; null = ok, else what went wrong. */
    fun setWakePhrase2(phrase: String): String?
    /** Wake-word listening is paused until this epoch ms (0 = not paused). */
    fun wakePauseUntil(): Long
    /** Pause wake-word listening for [minutes] from now (0 = resume now). */
    fun setWakePause(minutes: Int)
    /** Download the wake-word model; null on success, else what went wrong. Progress is 0..100.
     * Cancelling [control] aborts the download and returns the cancelled message. */
    suspend fun downloadWakeModel(control: DownloadControl, onProgress: (Int) -> Unit, onDetail: (String) -> Unit = {}): String?
    /** True once the SenseVoice transcription model is downloaded. */
    fun senseVoiceModelPresent(): Boolean
    /** Download the SenseVoice transcription model (~239 MB); null on success, else what went wrong. */
    suspend fun downloadSenseVoiceModel(control: DownloadControl, onProgress: (Int) -> Unit, onDetail: (String) -> Unit = {}): String?
    /** The system TTS voices for the voice picker: (name, label) pairs; empty until the engine is ready. */
    fun ttsVoices(): List<Pair<String, String>>
    /** Apply the saved TTS voice choice to the running engine. */
    fun applyTtsVoice()
    /** Speak the fixed sample with the saved voice and rate; null = speaking, else why not. */
    fun testSpeak(): String?
    /** True when the system TTS engine can speak Japanese. */
    fun systemJapaneseAvailable(): Boolean
    /** Copy the downloaded models into the picked folder (SAF tree URI); null on success, else what went wrong. */
    suspend fun backupModels(treeUri: String): String?
    /** Restore the models from the picked folder (SAF tree URI); null on success, else what went wrong. */
    suspend fun restoreModels(treeUri: String): String?
    /** The pairing-state files saved on this device (identity / pairing / token), by name. */
    fun pairingStateFiles(): List<String>
    /** Copy the pairing-state files into the picked folder (SAF tree URI), keeping their exact
     * names so another device can import them; returns the written file names and an error
     * (null on success). The files are the pairing keys themselves. */
    suspend fun exportPairing(treeUri: String): Pair<List<String>, String?>
    /** Reset all Setup preferences to defaults (pairing and token untouched), then restart the app. */
    fun resetSettings(onResult: (String) -> Unit)
    /** Restart the app as-is: settings and pairing are untouched. */
    fun restartApp()
    /** The full backup bundle as JSON text, for the file export in Setup; null when the service is down. */
    suspend fun exportBackup(): String?
    /** Restore a backup bundle read from a file; on success the app restarts. */
    fun importBackupFile(bundle: String, onResult: (String) -> Unit)
    /** The homelab page: fresh details from the echo-hub. */
    suspend fun homelab(): com.rusty.museecho.integrations.Homelab?
    /** Ask Muse something from a button (shown with [label] instead of what was "heard"). */
    fun ask(prompt: String, label: String)
    suspend fun backupNow(): String?
    fun restoreBackup(onResult: (String) -> Unit)
    fun lastBackupMs(): Long
    suspend fun syncPhotosNow(): Int
    /** Guest mode for [hours]; 0 turns it off. */
    fun setGuestMode(hours: Int)
    suspend fun forecast(): com.rusty.museecho.integrations.Forecast?
    fun tvAvailable(): Boolean
    suspend fun tvKey(key: String): Boolean
    suspend fun tvApps(): List<Pair<String, String>>
    suspend fun tvLaunch(id: String): Boolean
    fun laptopAvailable(): Boolean
    suspend fun laptopShortcuts(): List<Pair<String, String>>
    suspend fun laptopShortcut(key: String): String
    suspend fun restartContainer(name: String): Pair<Boolean, String>
    fun albumFile(shot: com.rusty.museecho.gadget.AlbumShot): java.io.File?
    suspend fun spotifySearch(q: String): Pair<List<com.rusty.museecho.integrations.SpotifyItem>, String?>
    suspend fun spotifyQueue(): Pair<com.rusty.museecho.integrations.SpotifyItem?, List<com.rusty.museecho.integrations.SpotifyItem>>?
    suspend fun spotify(uri: String, queue: Boolean): Pair<Boolean, String>
    suspend fun spotifyImage(url: String): android.graphics.Bitmap?
    /** Whether the laptop link is set up (for "Send to laptop"). */
    fun canSendToLaptop(): Boolean
    /** Puts [text] on the laptop's clipboard and shows a notification there. */
    fun sendToLaptop(text: String, onResult: (Boolean) -> Unit)
    /** The touch pad: start a timer / set an alarm ("7:30 am", days MONDAY.. or none). Null, or what went wrong. */
    fun addTimer(ms: Long): String?
    fun addAlarm(time: String, days: List<String>): String?
    /** Music on the laptop: PLAY / PAUSE / NEXT / PREVIOUS / SET_VOLUME / MUTE / UNMUTE. */
    fun laptopMedia(command: String, intArg: Int = 0)
}

/** Whether guest mode is on right now (turns itself off on time, even with nothing else changing). */
@Composable
internal fun rememberGuest(): Boolean {
    val until by GadgetState.guestUntil.collectAsStateWhileVisible()
    var on by remember(until) { mutableStateOf(until > System.currentTimeMillis()) }
    LaunchedEffect(until) {
        val left = until - System.currentTimeMillis()
        if (left > 0) {
            delay(left)
            on = false
        }
    }
    return on
}

@Composable
fun MuseEchoApp(actions: UiActions) {
    // The chosen colour theme, applied before anything draws.
    val themeName by GadgetState.theme.collectAsStateWhileVisible()
    val desktopColors by GadgetState.desktopColors.collectAsStateWhileVisible()
    // Read here, in composition (a read only inside SideEffect wouldn't recompose on a change).
    val colors = remember(themeName, desktopColors) {
        val t = AppTheme.of(themeName)
        (if (t == AppTheme.LAPTOP_COLOURS) desktopTheme(desktopColors) else null) ?: t.colors
    }
    androidx.compose.runtime.SideEffect { Palette.theme = colors }
    MaterialTheme(colorScheme = darkColorScheme(primary = Palette.violet, background = Palette.night, surface = Palette.card)) {
        val screen by GadgetState.screen.collectAsStateWhileVisible()
        // The accents lean toward the weather (bluer in rain, golden in sun, cool white in snow).
        val weatherNowRoot by GadgetState.weather.collectAsStateWhileVisible()
        val looksRoot by GadgetState.looks.collectAsStateWhileVisible()
        LaunchedEffect(weatherNowRoot?.summary, looksRoot.weatherAccents) {
            Palette.weatherTint = if (!looksRoot.weatherAccents) null else weatherNowRoot?.summary?.lowercase()?.let { w ->
                when {
                    "snow" in w -> Color(0xFFE6F0FF)
                    "thunder" in w || "rain" in w || "drizzle" in w || "shower" in w -> Color(0xFF5B9BFF)
                    "fog" in w || "overcast" in w -> Color(0xFFB8C4D6)
                    "clear" in w || "sun" in w || "mostly clear" in w -> Color(0xFFFFC94D)
                    else -> null
                }
            }
        }
        // Not set up yet (no SDK token saved, or never paired): start with
        // the setup panel open, so pairing is the first thing the user can
        // do. Once paired, launches go straight to the home screen as usual.
        var showSetup by remember { mutableStateOf(!actions.hasToken() || !actions.isPaired()) }
        LaunchedEffect(showSetup) { if (showSetup) GadgetState.noteAction("設定を開く") }
        var showKeyboard by remember { mutableStateOf(false) }
        var showHistory by remember { mutableStateOf(false) }
        var showQuick by remember { mutableStateOf(false) }
        val density = androidx.compose.ui.platform.LocalDensity.current
        Box(
            Modifier.fillMaxSize().background(Palette.night).pointerInput(Unit) {
                // A swipe down from the very top edge opens the volume / brightness panel.
                val edge = with(density) { 30.dp.toPx() }
                val pull = with(density) { 70.dp.toPx() }
                awaitPointerEventScope {
                    while (true) {
                        val down = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial).changes
                            .firstOrNull { it.pressed && !it.previousPressed } ?: continue
                        if (down.position.y > edge) continue
                        while (true) {
                            val c = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial).changes.firstOrNull() ?: break
                            if (!c.pressed) break
                            if (c.position.y - down.position.y > pull) {
                                showQuick = true
                                break
                            }
                        }
                    }
                }
            },
        ) {
            val bgName by GadgetState.background.collectAsStateWhileVisible()
            // Parallax: the background drifts slower than the pages when you swipe, the ambience a little faster.
            androidx.compose.animation.Crossfade(targetState = AppBackground.of(bgName), animationSpec = tween(800), label = "bg",
                modifier = Modifier.graphicsLayer { translationX = -PagerScroll.pos * 34.dp.toPx(); scaleX = 1.09f; scaleY = 1.09f }) { bg ->
                AppBackgroundView(bg, actions)
            }
            Box(Modifier.fillMaxSize().graphicsLayer { translationX = -PagerScroll.pos * 70.dp.toPx() }) { AmbientLayer() }
            // A soft chime when a card or picture comes up.
            LaunchedEffect(screen) { if (screen !is Screen.Idle) GadgetState.chirp(com.rusty.museecho.gadget.BlobSound.UI_CHIME) }
            // A screen switch releases the previous screen's decoded
            // images promptly (round-6 lightweighting, see ImageCache).
            LaunchedEffect(screen) { com.rusty.museecho.gadget.ImageCache.advanceGeneration() }
            // Pictures and cards cut in instantly; the clock eases back afterwards.
            androidx.compose.animation.AnimatedContent(
                targetState = screen,
                transitionSpec = {
                    // Screen switches are always instant cuts (the
                    // former 「画面の切り替えアニメーションを減らす」
                    // setting is now permanently on and its toggle is
                    // gone): on the Echo's GPU the fade/scale
                    // transition is real work per frame.
                    androidx.compose.animation.EnterTransition.None togetherWith
                        androidx.compose.animation.ExitTransition.None
                },
                label = "screen",
            ) { s ->
                when (s) {
                    Screen.Idle -> IdlePages(actions)
                    is Screen.Image -> ImageScreen(s, actions::dismissScreen)
                    is Screen.Text -> TextScreen(s, actions::dismissScreen)
                    is Screen.Reader -> ReaderScreen(s, actions)
                }
            }
            // The status chips stop short of the icons on the right (their width varies), and the laptop
            // chip shrinks with an ellipsis rather than running into them.
            var iconsWidth by remember { mutableStateOf(0) }
            StatusRow(actions, iconsWidth, Modifier.align(Alignment.TopStart))
            UpdateChip(Modifier.align(Alignment.BottomCenter).padding(bottom = 92.dp), actions)
            Row(Modifier.align(Alignment.TopEnd).padding(6.dp).onSizeChanged { iconsWidth = it.width }) {
                // Guest Wi-Fi: a QR code visitors can scan to join.
                val guestWifi by GadgetState.guestWifi.collectAsStateWhileVisible()
                if (guestWifi) {
                    val ctxQr = androidx.compose.ui.platform.LocalContext.current
                    IconButton(onClick = { showWifiQr(ctxQr) }) { Icon(Icons.Filled.Wifi, "ゲストWi-Fiコード", tint = Palette.muted) }
                }
                val guest = rememberGuest()
                // Guest mode: hides personal things (agenda, notes, history, reminders) for 4 hours.
                IconButton(onClick = { actions.setGuestMode(if (guest) 0 else 4) }) {
                    Icon(if (guest) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                        if (guest) "ゲストモード中（タップで終了）" else "ゲストモード", tint = if (guest) Palette.coral else Palette.muted)
                }
                if (!guest) {
                    IconButton(onClick = actions::findPhone) {
                        Icon(Icons.Filled.PhoneAndroid, "スマホを探す", tint = Palette.muted)
                    }
                    IconButton(onClick = { showHistory = true }) {
                        Icon(Icons.Filled.History, "履歴", tint = Palette.muted)
                    }
                }
                IconButton(onClick = { showKeyboard = true }) {
                    Icon(Icons.Filled.Keyboard, "文字で入力", tint = Palette.muted)
                }
                IconButton(onClick = { showSetup = true }) {
                    Icon(Icons.Filled.Settings, "設定", tint = Palette.muted)
                }
            }
            Spotlight()
            HoldRingOverlay()
            QuickActionRow(Modifier.align(Alignment.BottomStart).padding(start = 20.dp, bottom = 30.dp), actions)
            Captions(Modifier.align(Alignment.BottomStart).padding(start = 20.dp, end = 120.dp, bottom = 18.dp), actions)
            TalkButton(Modifier.align(Alignment.BottomEnd).padding(18.dp), actions)
            ScheduleButton(Modifier.align(Alignment.BottomEnd).padding(end = 18.dp, bottom = 114.dp), actions)
            StopSpeechButton(Modifier.align(Alignment.BottomEnd).padding(end = 18.dp, bottom = 166.dp), actions)
            SkipSpeechButton(Modifier.align(Alignment.BottomEnd).padding(end = 18.dp, bottom = 218.dp), actions)
            BrightnessButton(Modifier.align(Alignment.BottomEnd).padding(end = 18.dp, bottom = 270.dp), actions)

            Column(Modifier.align(Alignment.TopCenter).padding(top = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                InternetBanner()
                AlertBanner()
                TimerChips(Modifier, actions)
                NowPlayingChip(Modifier.padding(top = 6.dp), actions)
                LaptopNotes()
                HomeEventChips(Modifier.padding(top = 6.dp))
            }
            IdleFrameWatcher(actions)
            Slideshow(actions)
            RingScreen(actions)
            val asleep by GadgetState.asleep.collectAsStateWhileVisible()
            val nightScene by GadgetState.nightScene.collectAsStateWhileVisible()
            AnimatedVisibility(asleep, enter = fadeIn(tween(1200)), exit = fadeOut(tween(400))) {
                NightScreen(NightScene.of(nightScene), actions)
            }
            val panelIn = fadeIn(tween(250)) + androidx.compose.animation.slideInVertically(tween(300)) { it / 12 }
            val panelOut = fadeOut(tween(200)) + androidx.compose.animation.slideOutVertically(tween(250)) { it / 12 }
            AnimatedVisibility(showHistory, enter = panelIn, exit = panelOut) { HistoryPanel(actions, onClose = { showHistory = false }) }
            AnimatedVisibility(showKeyboard, enter = panelIn, exit = panelOut) {
                TypeSheet(onSend = { actions.sendText(it); showKeyboard = false }, onClose = { showKeyboard = false })
            }
            AnimatedVisibility(showSetup, enter = panelIn, exit = panelOut) { SetupPanel(actions, onClose = { showSetup = false }) }
            QuickPanel(showQuick) { showQuick = false }
            val padOpen by GadgetState.timePad.collectAsStateWhileVisible()
            TimePad(padOpen, actions) { GadgetState.setTimePad(false) }
            VisitorPrompt(actions)
            // GitHub auto-update for this fork: checked once per launch, silent when offline.
            GithubUpdateGate()
            // One-time offer to fetch the wake-word model (no more adb push).
            WakeModelGate(actions)
            // Warm evenings: a faint orange wash from around sunset to sunrise (touches pass through).
            val warmth by GadgetState.warmth.collectAsStateWhileVisible()
            val warmNow by androidx.compose.animation.core.animateFloatAsState(warmth, tween(4000), label = "warm")
            if (warmNow > 0.01f) Box(Modifier.fillMaxSize().background(Color(0xFFFF8A3D).copy(alpha = 0.11f * warmNow)))
            // The night light: a soft warm glow over everything (fades in and out).
            val nightLight by GadgetState.nightLight.collectAsStateWhileVisible()
            val nightGlow by androidx.compose.animation.core.animateFloatAsState(if (nightLight) 1f else 0f, tween(1200), label = "nightLight")
            if (nightGlow > 0.01f) Box(Modifier.fillMaxSize().background(Color(0xFFFF9A4D).copy(alpha = 0.22f * nightGlow)))
            // Awake in the dark at night: everything turns dim red.
            val quietNow by GadgetState.quiet.collectAsStateWhileVisible()
            val darkRoom by WatchState.roomDark.collectAsStateWhileVisible()
            val asleepNow by GadgetState.asleep.collectAsStateWhileVisible()
            LaunchedEffect(quietNow, darkRoom, asleepNow) { Palette.nightRed = quietNow && darkRoom == true && !asleepNow }
            Vignette()
            EdgeGlow()
            LevelOverlay(Modifier.align(Alignment.TopCenter).padding(top = 64.dp))
            StartupSplash()
            CleaningOverlay()
            // The offline 「画面を消して」: black over everything until a
            // tap (or the voice command, which never stops listening).
            val screenOff by GadgetState.screenOff.collectAsStateWhileVisible()
            if (screenOff) {
                Box(Modifier.fillMaxSize().background(Color.Black).clickable { GadgetState.setScreenOff(false) })
            }
        }
    }
}

/**
 * The home face's clock cluster — greeting, date, the clock face
 * itself, the weather line and the glance line (round-10
 * lightweighting: clock isolation). Everything in here derives
 * from the per-second tick, so the tick lives HERE: this
 * composable reads the time state itself ([rememberNow]) and the
 * 1-second tick recomposes only this cluster, not the whole idle
 * face around it (the blob, its room, the friend layer and the
 * cards no longer redraw every second).
 */
@Composable
private fun HomeClockHeader(
    hasNote: Boolean,
    weather: com.rusty.museecho.integrations.WeatherNow?,
    glanceLine: com.rusty.museecho.integrations.GlanceLine,
) {
    val now = rememberNow()
    val faceName by GadgetState.clockFace.collectAsStateWhileVisible()
    // "Good evening, Rusty" and the date, set above the clock.
    val looks by GadgetState.looks.collectAsStateWhileVisible()
    val hourNow = java.util.Calendar.getInstance().apply { time = now }.get(java.util.Calendar.HOUR_OF_DAY)
    val greeting = when (hourNow) { in 5..11 -> "おはようございます"; in 12..16 -> "こんにちは"; in 17..21 -> "こんばんは"; else -> "こんばんは" }
    val who = looks.userName.trim()
    Text(if (hourNow in 5..21) { if (who.isEmpty()) greeting else "$greeting、${who}さん" } else "$greeting 🌙", color = Palette.ink, fontSize = if (hasNote) 17.sp else 20.sp,
        fontWeight = FontWeight.Medium)
    Text(SimpleDateFormat("M月d日（E）", Locale.JAPANESE).format(now), color = Palette.amber.copy(alpha = 0.85f), fontSize = 12.sp,
        letterSpacing = 2.sp, modifier = Modifier.padding(bottom = 4.dp))
    // Hold the clock for 3 seconds: the screen ignores touches for 30, so it can be wiped.
    ClockFaceView(ClockFace.of(faceName), now, compact = hasNote, modifier = Modifier.pointerInput(Unit) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false)
            // A quick tap opens the timer / alarm pad; holding 3 s starts cleaning mode.
            val letGo = withTimeoutOrNull(CLEAN_HOLD_MS) { if (waitForUpOrCancellation() != null) 1 else 0 }
            when (letGo) {
                null -> GadgetState.startCleaning(CLEAN_SECONDS)
                1 -> GadgetState.setTimePad(true)
                else -> {}
            }
        }
    })
    if (faceName != ClockFace.CLASSIC.name) Spacer(Modifier.height(8.dp))
    weather?.let { w ->
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
            WeatherIcon(skyOf(w.summary, hourNow !in 7..18), 28.dp)
            Text("  ${Weather.toC(w.tempF)}° ${Weather.summaryJa(w.summary)}  ·  最高 ${Weather.toC(w.highF)}° 最低 ${Weather.toC(w.lowF)}°", color = Palette.ink.copy(alpha = 0.85f), fontSize = 17.sp)
        }
    }
    val line = glanceLine.text.takeIf { glanceLine.untilMs == 0L || now.time < glanceLine.untilMs }.orEmpty()
    if (line.isNotEmpty()) {
        Text(line, color = Palette.amber, fontSize = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 2.dp))
    }
}

@Composable
private fun IdleFace(actions: UiActions) {
    val link by GadgetState.link.collectAsStateWhileVisible()
    val micOff by GadgetState.micOff.collectAsStateWhileVisible()
    val name by GadgetState.museName.collectAsStateWhileVisible()

    val note by actions.notes().collectAsStateWhileVisible()
    val glanceLine by actions.glance().collectAsStateWhileVisible()
    val weather by GadgetState.weather.collectAsStateWhileVisible()
    val hasNote = (note.items.isNotEmpty() || note.title.isNotEmpty()) && !rememberGuest()
    // Where the screen was last tapped, in the blob's own coordinates, so its eyes can look there.
    var rowCoords by remember { mutableStateOf<androidx.compose.ui.layout.LayoutCoordinates?>(null) }
    var blobCoords by remember { mutableStateOf<androidx.compose.ui.layout.LayoutCoordinates?>(null) }
    var lookAt by remember { mutableStateOf<Offset?>(null) }
    var lookAtMs by remember { mutableStateOf(0L) }
    var tapAt by remember { mutableStateOf<Offset?>(null) }
    var tapAtMs by remember { mutableStateOf(0L) }
    // The blob's centre and half-size in this page, for its room and its visiting friend.
    var blobCenter by remember { mutableStateOf(Offset.Unspecified) }
    var blobHalf by remember { mutableStateOf(0f) }
    val quickShowing = quickActionsShowing(actions)
    val chipsShowing by GadgetState.blobCards.collectAsStateWhileVisible()
    Box(Modifier.fillMaxSize()) {
    // Its room, behind it here as well as on the Blob page.
    BlobRoom(blobCenter, blobHalf, Modifier.fillMaxSize())
    Row(
        Modifier.fillMaxSize()
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    var downAt: Offset? = null
                    var downMs = 0L
                    while (true) {
                        // Only watches (Initial pass, nothing consumed): buttons and swipes still get it.
                        val e = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                        val change = e.changes.firstOrNull() ?: continue
                        val row = rowCoords
                        val blob = blobCoords
                        if (row == null || blob == null || !row.isAttached || !blob.isAttached) continue
                        if (change.pressed && !change.previousPressed) {
                            // Eyes follow the finger as soon as it touches.
                            downAt = change.position
                            downMs = System.currentTimeMillis()
                            val inBlob = blob.localPositionOf(row, change.position)
                            lookAt = inBlob
                            lookAtMs = downMs
                            // Press and hold the blob itself: talk while held, send on release (walkie-talkie).
                            val c = Offset(blob.size.width / 2f, blob.size.height / 2f)
                            if ((inBlob - c).getDistance() < blob.size.width * 0.34f) {
                                val start = change.position
                                HoldRing.startMs = System.currentTimeMillis()
                                val early = withTimeoutOrNull(HOLD_TO_TALK_MS) {
                                    while (true) {
                                        val c2 = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial).changes.firstOrNull() ?: continue
                                        if (!c2.pressed || (c2.position - start).getDistance() > 24f) return@withTimeoutOrNull c2
                                    }
                                    @Suppress("UNREACHABLE_CODE") null
                                }
                                HoldRing.startMs = 0L
                                if (early == null) {
                                    if (GadgetState.talk.value != Talk.LISTENING) actions.toggleTalk()
                                    do {
                                        val ev = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                                    } while (ev.changes.any { it.pressed })
                                    if (GadgetState.talk.value == Talk.LISTENING) actions.toggleTalk()
                                    downAt = null
                                } else if (!early.pressed) {
                                    // Let go quickly without moving: an ordinary tap.
                                    if ((early.position - start).getDistance() < 24f) {
                                        tapAt = blob.localPositionOf(row, early.position)
                                        tapAtMs = System.currentTimeMillis()
                                    }
                                    downAt = null
                                }
                            }
                        } else if (!change.pressed && change.previousPressed) {
                            // A real tap (short, didn't move) is what counts as poking the blob.
                            val start = downAt
                            if (start != null && (change.position - start).getDistance() < 24f &&
                                System.currentTimeMillis() - downMs < 500
                            ) {
                                tapAt = blob.localPositionOf(row, change.position)
                                tapAtMs = System.currentTimeMillis()
                            }
                            downAt = null
                        }
                    }
                }
            }
            .onGloballyPositioned { r ->
                rowCoords = r
                blobCoords?.takeIf { b -> b.isAttached && r.isAttached }?.let { b ->
                    blobCenter = r.localPositionOf(b, Offset(b.size.width / 2f, b.size.height / 2f))
                }
            }
            .padding(horizontal = if (hasNote) 24.dp else 40.dp)
            // Centred between the status chips at the top and the quick-action buttons at the bottom,
            // so however much shows under the clock, nothing slides under the buttons.
            .padding(top = 52.dp, bottom = if (quickShowing) 78.dp else 20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(if (hasNote) 170.dp else 220.dp).onGloballyPositioned {
            blobCoords = it
            blobHalf = it.size.width / 2f
            GadgetState.blobBounds[0] = it.boundsInWindow().toAndroidRect()
            // Measured against the whole page (the row's outer bounds), padding included.
            rowCoords?.takeIf { r -> r.isAttached && it.isAttached }?.let { r ->
                blobCenter = r.localPositionOf(it, Offset(it.size.width / 2f, it.size.height / 2f))
            }
        }, contentAlignment = Alignment.Center) {
            // Out at a friend's: the blob keeps running (its routines) but can't be seen; a window onto the visit instead.
            val away = GadgetState.trip.collectAsStateWhileVisible().value != null
            Blob(Modifier.fillMaxSize().graphicsLayer { alpha = if (away) 0f else 1f }, actions, lookAt, lookAtMs, tapAt, tapAtMs)
            if (away) TripCard(actions, Modifier.fillMaxSize())
        }
        Spacer(Modifier.width(if (hasNote) 20.dp else 36.dp))
        Column(Modifier.weight(1f)) {
            HomeClockHeader(hasNote, weather, glanceLine)
            Spacer(Modifier.height(10.dp))
            // The how-to line fills the space only when there are no chips there.
            val internetUp by WatchState.internet.collectAsStateWhileVisible()
            // Brief reconnects don't count: only after 20 seconds without Pixel.
            var linkDownLong by remember { mutableStateOf(false) }
            LaunchedEffect(link) { linkDownLong = false; if (link != Link.CONNECTED) { delay(20_000); linkDownLong = true } }
            val trouble = when {
                link == Link.NOT_PAIRED || link == Link.NO_TOKEN -> Trouble.NOT_PAIRED
                link != Link.CONNECTED && linkDownLong -> Trouble.NO_PIXEL
                internetUp == false -> Trouble.NO_INTERNET
                else -> null
            }
            if (trouble != null) TroubleCard(trouble, name)
            else if (chipsShowing.isEmpty() || link != Link.CONNECTED) Text(
                when {
                    link != Link.CONNECTED -> "$name に接続中…"
                    micOff -> "マイクはオフです"
                    else -> "マイクをタップして $name と話そう"
                },
                color = Palette.muted.copy(alpha = 0.8f), fontSize = 15.sp,
            )
            // Why the last note went as audio although on-device
            // transcription was on (see GadgetState.audioFallback):
            // stays up until the next voice turn, so the user can
            // see which gate sent the audio — and why the server's
            // transcription then came back in English — instead of
            // the fallback staying silent.
            val audioFallback by GadgetState.audioFallback.collectAsStateWhileVisible()
            if (audioFallback != null) Text(
                audioFallback!!,
                color = Palette.amber, fontSize = 13.sp,
                modifier = Modifier.padding(top = 6.dp),
            )
            BlobCards()
        }
        if (hasNote) NoteCard(note, actions)
    }
    // Visiting friends show up here too.
    FriendLayer(blobCenter, blobHalf, actions)
    BookshelfTapTarget(blobCenter, blobHalf)
    WindowTapTarget(blobCenter, blobHalf)
    SouvenirBadge(blobCenter, blobHalf)
    ShowLayer(blobCenter, blobHalf)
    }
}

/** Active weather alerts (National Weather Service), one chip each; tap for the details. */
@Composable
private fun AlertBanner() {
    val all by GadgetState.alerts.collectAsStateWhileVisible()
    val closed by GadgetState.dismissedAlerts.collectAsStateWhileVisible()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    // Closing a chip only hides the banner; the blob keeps worrying while the alert lasts.
    val alerts = all.filter { it.id !in closed }
    fun close(ids: Collection<String>) {
        val next = closed + ids
        GadgetState.setDismissedAlerts(next)
        com.rusty.museecho.gadget.Prefs(ctx).dismissedAlerts = next
    }
    androidx.compose.animation.AnimatedVisibility(
        visible = alerts.isNotEmpty(),
        enter = androidx.compose.animation.fadeIn() + androidx.compose.animation.expandVertically(),
        exit = androidx.compose.animation.fadeOut() + androidx.compose.animation.shrinkVertically(),
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            // Most serious first: only two fit.
            val rank = mapOf("extreme" to 0, "severe" to 1, "moderate" to 2, "minor" to 3)
            val warningsFirst = alerts.sortedWith(compareBy({ rank[it.severity.lowercase()] ?: 4 }, { if ("warning" in it.event.lowercase()) 0 else 1 }))
            warningsFirst.take(2).forEach { a ->
                val severe = a.severity.equals("Severe", true) || a.severity.equals("Extreme", true)
                val until = if (a.endsMs > 0) "（" + SimpleDateFormat("H時", Locale.JAPANESE).format(Date(a.endsMs)) + "まで）" else ""
                Row(
                    Modifier.padding(bottom = 4.dp).glass(RoundedCornerShape(50)),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("⚠ ${a.event}$until", color = if (severe) Palette.coral else Palette.amber, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.clickable {
                            GadgetState.show(Screen.Text(a.event, listOf(a.headline, a.description, a.instruction)
                                .filter { it.isNotBlank() }.joinToString("\n\n")))
                        }.padding(start = 14.dp, top = 5.dp, bottom = 5.dp, end = 6.dp))
                    // Close: hides this chip (a third alert, if any, moves up).
                    Text("✕", color = Palette.muted, fontSize = 14.sp,
                        modifier = Modifier.clickable { close(listOf(a.id)) }.padding(start = 6.dp, end = 12.dp, top = 5.dp, bottom = 5.dp))
                }
            }
        }
    }
}

/** The clock face, and the agenda one swipe to the left. */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun IdlePages(actions: UiActions) {
    // Guest mode leaves out the agenda page.
    val guest = rememberGuest()
    val order by GadgetState.pageOrder.collectAsStateWhileVisible()
    val hidden by GadgetState.pagesHidden.collectAsStateWhileVisible()
    // The clock first, then the other pages in the chosen order, minus hidden ones and ones that
    // aren't set up (TV, laptop). Guest mode leaves out the schedule and the laptop pages.
    val pages = buildList {
        add(0)
        HomePage.ordered(order).forEach { pg ->
            val ok = pg.name !in hidden && when (pg) {
                HomePage.AGENDA -> !guest
                HomePage.TV -> actions.tvAvailable()
                HomePage.LAPTOP, HomePage.SPOTIFY -> !guest && actions.laptopAvailable()
                else -> true
            }
            if (ok) add(pg.id)
        }
    }
    val pager = androidx.compose.foundation.pager.rememberPagerState(pageCount = { pages.size })
    LaunchedEffect(pager.currentPage, guest) {
        val id = pages.getOrElse(pager.currentPage) { 0 }
        GadgetState.setIdlePage(id)
        GadgetState.noteScreen(
            if (id == 0) "ホーム（時計）"
            else HomePage.entries.firstOrNull { it.id == id }?.label ?: "ページ$id",
        )
    }
    // A soft whoosh when a swipe lands on another page (not on start-up).
    var lastSettled by remember { mutableStateOf(-1) }
    LaunchedEffect(pager.settledPage) {
        if (lastSettled >= 0 && lastSettled != pager.settledPage) GadgetState.chirp(com.rusty.museecho.gadget.BlobSound.UI_WHOOSH)
        lastSettled = pager.settledPage
    }
    val talk by GadgetState.talk.collectAsStateWhileVisible()
    // A voice command asked for a page ("天気予報を開いて"): go there instead
    // of the clock, and keep the request until the conversation settles so
    // the talk-state changes below don't bounce straight back.
    val pageReq by GadgetState.pageRequest.collectAsStateWhileVisible()
    LaunchedEffect(pageReq) {
        val req = pageReq ?: return@LaunchedEffect
        val idx = pages.indexOf(req.pageId)
        if (idx >= 0 && idx != pager.currentPage) pager.animateScrollToPage(idx)
    }
    // Anything happening brings the clock back (unless a page was asked for).
    LaunchedEffect(talk) {
        if (talk != Talk.IDLE) {
            if (pageReq == null) pager.animateScrollToPage(0)
        } else {
            GadgetState.clearPageRequest()
        }
    }
    LaunchedEffect(pager.currentPage) {
        if (pager.currentPage != 0) {
            delay(120_000)
            pager.animateScrollToPage(0)
        }
    }
    // Swiping back and forth quickly makes the blob dizzy: count direction changes in the last 3 seconds.
    LaunchedEffect(pager) {
        var last = 0f
        var dir = 0
        val turns = ArrayDeque<Long>()
        androidx.compose.runtime.snapshotFlow { pager.currentPage + pager.currentPageOffsetFraction }.collect { pos ->
            PagerScroll.pos = pos
            val step = pos - last
            if (kotlin.math.abs(step) < 0.02f) return@collect
            last = pos
            val d = if (step > 0) 1 else -1
            if (dir != 0 && d != dir) {
                val now = System.currentTimeMillis()
                turns.addLast(now)
                while (turns.isNotEmpty() && now - turns.first() > 3_000) turns.removeFirst()
                if (turns.size >= 4) {
                    turns.clear()
                    GadgetState.react(com.rusty.museecho.gadget.Reaction.DIZZY)
                }
            }
            dir = d
        }
    }
    // Badges on the page dots: something down on the homelab, a new letter for Puff, an event within the hour.
    val server by WatchState.server.collectAsStateWhileVisible()
    val world by GadgetState.friends.collectAsStateWhileVisible()
    val day by actions.agenda().collectAsStateWhileVisible()
    val nowMinute = java.util.Calendar.getInstance().let { it.get(java.util.Calendar.HOUR_OF_DAY) * 60 + it.get(java.util.Calendar.MINUTE) }
    val badges = buildMap {
        if (server?.overall == "down") put(2, Palette.coral)
        if (world.letters.any { !it.read && !it.fromBlob } || world.letters.any { !it.read && it.friendId == "rusty" }) put(8, Palette.amber)
        if (com.rusty.museecho.gadget.BlobBrain.isToday(day.date, java.time.LocalDate.now()) &&
            day.items.any { com.rusty.museecho.gadget.BlobBrain.minutesOfDay(it.time)?.let { m -> m - nowMinute in 0..60 } == true }) put(1, Palette.teal)
    }
    Box(Modifier.fillMaxSize()) {
    androidx.compose.foundation.pager.HorizontalPager(state = pager, modifier = Modifier.fillMaxSize()) { page ->
        when (val id = pages.getOrElse(page) { 0 }) {
            0 -> IdleFace(actions)
            1 -> AgendaPage(actions)
            8 -> BlobPage(actions)
            else -> Box(Modifier.fillMaxSize()) {
                when (id) {
                    3 -> ForecastPage(actions)
                    4 -> TvRemotePage(actions)
                    5 -> LaptopPage(actions)
                    7 -> SpotifyPage(actions)
                    9 -> NeighbourhoodPage(actions)
                    else -> HomelabPage(actions)
                }
                // The blob keeps you company here too: a little copy, same mood, peeking at the page.
                PageBlob(Modifier.align(Alignment.BottomEnd).padding(end = 128.dp, bottom = 14.dp), actions)
            }
        }
    }
    if (pages.size > 1) PageDots(pages, pager.currentPage, badges, Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp))
    }
}

@Composable
private fun AgendaPage(actions: UiActions) {
    val day by actions.agenda().collectAsStateWhileVisible()
    val name by GadgetState.museName.collectAsStateWhileVisible()
    val today = SimpleDateFormat("M月d日（E）", Locale.JAPANESE).format(Date())
    val scroll = rememberScrollState()
    // A little blob keeps you company here, reading along as you scroll through the day.
    val frac = if (scroll.maxValue > 0) scroll.value.toFloat() / scroll.maxValue else 0f
    val nowMin = java.util.Calendar.getInstance().let { it.get(java.util.Calendar.HOUR_OF_DAY) * 60 + it.get(java.util.Calendar.MINUTE) }
    val isToday = com.rusty.museecho.gadget.BlobBrain.isToday(day.date, java.time.LocalDate.now())
    val soon = isToday &&
        day.items.any { item -> com.rusty.museecho.gadget.BlobBrain.minutesOfDay(item.time)?.let { it - nowMin in 0..60 } == true }
    Box(Modifier.fillMaxSize()) {
        Blob(
            Modifier.align(Alignment.TopEnd).padding(top = 70.dp, end = 30.dp).size(120.dp), actions,
            mini = true,
            gaze = Offset(-0.9f, -0.5f + frac),
            moodOverride = when {
                day.items.isEmpty() -> com.rusty.museecho.gadget.Mood.DROWSY
                soon -> com.rusty.museecho.gadget.Mood.HAPPY
                else -> null
            },
        )
    Column(Modifier.fillMaxSize().padding(start = 40.dp, end = 180.dp, top = 64.dp, bottom = 84.dp)) {
        // Pixel often writes the date as 2026-10-14: shown as a day.
        val heading = day.date.ifEmpty { today }.let { d ->
            runCatching { java.time.LocalDate.parse(d.trim().take(10)).format(java.time.format.DateTimeFormatter.ofPattern("M月d日（E）", Locale.JAPANESE)) }.getOrDefault(d)
        }
        Text(heading, color = Palette.amber, fontSize = 26.sp, fontWeight = FontWeight.SemiBold)
        if (!isToday) {
            Text("前の日のもの", color = Palette.coral, fontSize = 13.sp)
        }
        Spacer(Modifier.height(10.dp))
        if (day.items.isEmpty()) {
            EmptyState(EmptyArt.LAZY_DAY, "今日の予定はありません。$name が毎朝カレンダーを確認します。\n「今日の予定は？」と聞いてみてください。",
                Modifier.fillMaxWidth().padding(top = 8.dp))
        }
        Column(Modifier.verticalScroll(scroll)) {
            if (day.items.isNotEmpty()) TodayTimeline(day.items, if (isToday) nowMin else null)
            // Schoolwork due soon.
            val work by GadgetState.assignments.collectAsStateWhileVisible()
            if (work.isNotEmpty()) {
                Text("もうすぐ", color = Palette.amber, fontSize = 18.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(top = 14.dp, bottom = 2.dp))
                work.take(6).forEach { a ->
                    val days = dueInDays(a)
                    Row(Modifier.padding(vertical = 3.dp), verticalAlignment = Alignment.Top) {
                        Text(dueLabel(days), color = dueColor(days), fontSize = 16.sp, modifier = Modifier.width(110.dp))
                        Text((if (a.course.isNotBlank()) "${a.course}: " else "") + a.title + (if (a.time.isNotBlank()) " · ${a.time}" else ""),
                            color = Palette.ink.copy(alpha = 0.9f), fontSize = 17.sp, lineHeight = 22.sp)
                    }
                }
            }
            // The next few days, so an empty today still shows what's ahead.
            if (day.upcoming.isNotEmpty()) {
                Text("この後", color = Palette.amber, fontSize = 18.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(top = 14.dp, bottom = 2.dp))
                day.upcoming.forEach { up ->
                    Text(friendlyDate(up.date), color = Palette.muted, fontSize = 15.sp, modifier = Modifier.padding(top = 8.dp))
                    up.items.forEach { item ->
                        Row(Modifier.padding(vertical = 3.dp), verticalAlignment = Alignment.Top) {
                            Text(item.time, color = Palette.teal.copy(alpha = 0.8f), fontSize = 16.sp, modifier = Modifier.width(110.dp))
                            Text(item.title, color = Palette.ink.copy(alpha = 0.85f), fontSize = 17.sp, lineHeight = 22.sp)
                        }
                    }
                }
            }
        }
    }
    }
}

/**
 * Today as a timeline: a line down the left with a dot for each event, events that are over faded,
 * and a glowing "now" marker between the last one that's started and the next.
 */
@Composable
private fun TodayTimeline(items: List<com.rusty.museecho.integrations.AgendaItem>, nowMin: Int?) {
    val mins = items.map { com.rusty.museecho.gadget.BlobBrain.minutesOfDay(it.time) }
    // Where "now" goes: after the last event that has started (timed events only).
    val nowAfter = if (nowMin == null) -2 else mins.indexOfLast { it != null && it <= nowMin }
    val pulse by androidx.compose.animation.core.rememberInfiniteTransition(label = "now").animateFloat(0.45f, 1f,
        androidx.compose.animation.core.infiniteRepeatable(tween(1400), androidx.compose.animation.core.RepeatMode.Reverse), label = "nowPulse")
    @Composable
    fun NowMarker() {
        Row(Modifier.height(30.dp), verticalAlignment = Alignment.CenterVertically) {
            Canvas(Modifier.width(24.dp).fillMaxHeight()) {
                drawCircle(Palette.amber.copy(alpha = 0.25f * pulse), 11.dp.toPx(), center)
                drawCircle(Palette.amber, 5.dp.toPx(), center)
            }
            Box(Modifier.weight(1f).height(2.dp).background(Brush.horizontalGradient(listOf(Palette.amber.copy(alpha = pulse), Color.Transparent))))
            Text("  現在 · " + SimpleDateFormat("H:mm", Locale.JAPANESE).format(Date()), color = Palette.amber, fontSize = 14.sp)
        }
    }
    Column {
        if (nowAfter == -1) NowMarker()
        items.forEachIndexed { i, item ->
            val past = nowMin != null && mins[i]?.let { m ->
                // Over once the next event has started (or an hour on, for the last one).
                val next = mins.drop(i + 1).firstOrNull { it != null }
                nowMin >= (next ?: (m + 60))
            } == true
            val alpha = if (past) 0.45f else 1f
            Row(Modifier.height(androidx.compose.foundation.layout.IntrinsicSize.Min), verticalAlignment = Alignment.Top) {
                // The line and this event's dot.
                Canvas(Modifier.width(24.dp).fillMaxHeight()) {
                    val x = size.width / 2
                    drawLine(Palette.muted.copy(alpha = 0.35f), Offset(x, if (i == 0) 16.dp.toPx() else 0f),
                        Offset(x, if (i == items.lastIndex) 16.dp.toPx() else size.height), 2.dp.toPx())
                    drawCircle(if (past) Palette.muted else Palette.teal, 6.dp.toPx(), Offset(x, 16.dp.toPx()))
                    if (!past) drawCircle(Palette.night, 2.5f.dp.toPx(), Offset(x, 16.dp.toPx()))
                }
                Column(Modifier.padding(start = 8.dp, top = 4.dp, bottom = 10.dp).alpha(alpha)) {
                    Text(item.time.ifBlank { "終日" }, color = Palette.teal, fontSize = 15.sp)
                    Text(item.title, color = Palette.ink, fontSize = 20.sp, lineHeight = 26.sp)
                    if (item.location.isNotBlank()) Text("📍 ${item.location}", color = Palette.muted, fontSize = 13.sp)
                }
            }
            if (i == nowAfter) NowMarker()
        }
    }
}

/** Days until an assignment is due (0 = today), or null if its date is unreadable. */
internal fun dueInDays(a: com.rusty.museecho.integrations.Assignment): Int? = runCatching {
    java.time.temporal.ChronoUnit.DAYS.between(java.time.LocalDate.now(), java.time.LocalDate.parse(a.due)).toInt()
}.getOrNull()

internal fun dueLabel(days: Int?): String = when {
    days == null -> "?"
    days == 0 -> "今日"
    days == 1 -> "明日"
    days < 0 -> "${-days}日遅れ"
    days < 7 -> java.time.LocalDate.now().plusDays(days.toLong()).format(java.time.format.DateTimeFormatter.ofPattern("E", Locale.JAPANESE)) + "曜日"
    else -> "あと${days}日"
}

/** Red on the day, amber the day before, teal otherwise. */
internal fun dueColor(days: Int?): Color = when {
    days == null -> Palette.muted
    days <= 0 -> Palette.coral
    days == 1 -> Palette.amber
    else -> Palette.teal
}

/** Download (and upload) speed from the Latitude's tests over the last two weeks. */
@Composable
private fun SpeedChart(tests: List<com.rusty.museecho.integrations.SpeedTest>) {
    val last = tests.last()
    Text("インターネット  ↓ ${last.down?.toInt() ?: "?"} / ↑ ${last.up?.toInt() ?: "?"} Mbps", color = Palette.ink, fontSize = 14.sp,
        modifier = Modifier.padding(top = 8.dp))
    Canvas(Modifier.fillMaxWidth().height(46.dp).padding(top = 4.dp)) {
        val max = (tests.maxOf { it.down ?: 0.0 } * 1.1).coerceAtLeast(1.0)
        fun line(pick: (com.rusty.museecho.integrations.SpeedTest) -> Double?, color: Color) {
            val pts = tests.mapIndexedNotNull { i, t -> pick(t)?.let { v -> Offset(size.width * i / (tests.size - 1), size.height * (1f - (v / max).toFloat())) } }
            if (pts.size < 2) return
            val path = androidx.compose.ui.graphics.Path().apply { moveTo(pts[0].x, pts[0].y); pts.drop(1).forEach { lineTo(it.x, it.y) } }
            drawPath(path, color, style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round))
        }
        drawLine(Palette.card, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx())
        line({ it.up }, Palette.violet.copy(alpha = 0.7f))
        line({ it.down }, Palette.teal)
    }
}

/** "2026-10-11" as "Tomorrow" / "Monday, Oct 12"; other text as it is. */
private fun friendlyDate(date: String): String {
    val d = runCatching { java.time.LocalDate.parse(date.trim().take(10)) }.getOrNull() ?: return date
    val today = java.time.LocalDate.now()
    return when (d) {
        today -> "今日"
        today.plusDays(1) -> "明日"
        else -> d.format(java.time.format.DateTimeFormatter.ofPattern("M月d日（E）", Locale.JAPANESE))
    }
}

private const val HOLD_TO_TALK_MS = 380L
private const val CLEAN_HOLD_MS = 3_000L
private const val CLEAN_SECONDS = 30
private const val CAPTION_ASIDE_MS = 8_000L
private const val REPLY_CLEAR_MS = 30_000L

/** The Latitude in detail: Kuma monitors with 24-hour uptime, disk, memory, load, battery, containers and the last backup. */
@Composable
private fun HomelabPage(actions: UiActions) {
    val lab by WatchState.homelab.collectAsStateWhileVisible()
    var confirmRestart by remember { mutableStateOf<String?>(null) }
    var restartNote by remember { mutableStateOf<String?>(null) }
    var restarting by remember { mutableStateOf(emptySet<String>()) }
    val scope = rememberCoroutineScope()
    // "Restart <container>?" — only after a press and hold, and only once confirmed.
    confirmRestart?.let { name ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { confirmRestart = null },
            title = { Text("$name を再起動しますか？") },
            text = { Text("Latitude 上のコンテナを再起動します（数秒で戻ります）。") },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = {
                    confirmRestart = null
                    restartNote = "$name を再起動中…"
                    restarting = restarting + name
                    scope.launch {
                        val (ok, msg) = actions.restartContainer(name)
                        delay(4_000)
                        restarting = restarting - name
                        restartNote = if (ok) "✓ $name を再起動しました" else "✗ $msg"
                        actions.homelab()?.let { WatchState.setHomelab(it) }
                    }
                }) { Text("再起動") }
            },
            dismissButton = { androidx.compose.material3.TextButton(onClick = { confirmRestart = null }) { Text("キャンセル") } },
        )
    }
    var failed by remember { mutableStateOf(false) }
    // Fresh while the page is on screen.
    LaunchedEffect(Unit) {
        while (true) {
            // The watcher's cached result first (round-8
            // lightweighting, see WatcherFreshness): while the
            // cached value is younger than this page's own 30 s
            // cadence, opening the page shows it as-is instead of
            // refetching on every single visit.
            if (com.rusty.museecho.gadget.WatcherFreshness.isFresh(WatchState.homelabAtMs, System.currentTimeMillis(), 30_000)) {
                failed = false
            } else {
                val h = actions.homelab()
                if (h != null) WatchState.setHomelab(h)
                failed = h == null
            }
            delay(30_000)
        }
    }
    Column(Modifier.fillMaxSize().padding(start = 40.dp, end = 40.dp, top = 64.dp, bottom = 84.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("ホームラボ", color = Palette.amber, fontSize = 26.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.width(12.dp))
            val h = lab
            if (h != null) {
                val (color, label) = when (h.overall) {
                    "up" -> Palette.teal to "すべて正常"
                    "down" -> Palette.coral to "一部ダウン"
                    else -> Palette.amber to "確認中"
                }
                Box(Modifier.size(10.dp).background(color, CircleShape))
                Text("  $label", color = Palette.muted, fontSize = 15.sp)
            }
            if (failed && h == null) Text("Latitude に届きません", color = Palette.coral, fontSize = 15.sp)
        }
        val h = lab
        if (h == null) {
            if (!failed) Row(Modifier.fillMaxSize().padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                ShimmerLines(5, Modifier.weight(1.1f))
                ShimmerLines(4, Modifier.weight(1f))
            }
            return@Column
        }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxSize()) {
            // Services: tap one to have Pixel look into it.
            Column(Modifier.weight(1.1f).verticalScroll(rememberScrollState())) {
                Text("サービス · 24時間の稼働率（タップで確認）", color = Palette.muted, fontSize = 13.sp, modifier = Modifier.padding(bottom = 4.dp))
                h.monitors.forEach { m ->
                    val color = when (m.status) { "up" -> Palette.teal; "down" -> Palette.coral; else -> Palette.amber }
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable {
                            actions.ask("Check on ${m.name} on the Latitude and tell me in a sentence or two how it's doing " +
                                "(Kuma says ${m.status}). Don't change anything.", "${m.name} を確認中")
                        }.padding(vertical = 7.dp, horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(10.dp).background(color, CircleShape))
                        Text(m.name, color = Palette.ink, fontSize = 18.sp, modifier = Modifier.padding(start = 10.dp).weight(1f),
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(m.uptime_24h?.let { "%.1f%%".format(it) } ?: "—", color = Palette.muted, fontSize = 16.sp)
                    }
                }
                if (h.overall == "up" && h.containers.all { it.state == "running" && it.health != "unhealthy" })
                    EmptyState(EmptyArt.HAPPY_SERVER, "Latitude は平常通り", Modifier.fillMaxWidth().padding(top = 12.dp))
            }
            Spacer(Modifier.width(24.dp))
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                @Composable
                fun meter(label: String, pct: Double?, detail: String) {
                    val p = ((pct ?: 0.0) / 100).toFloat().coerceIn(0f, 1f)
                    val color = when { p >= 0.9f -> Palette.coral; p >= 0.75f -> Palette.amber; else -> Palette.teal }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(label, color = Palette.muted, fontSize = 14.sp, modifier = Modifier.width(70.dp))
                        Box(Modifier.weight(1f).height(8.dp).glass(RoundedCornerShape(50))) {
                            Box(Modifier.fillMaxWidth(p).height(8.dp).background(color, RoundedCornerShape(50)))
                        }
                        Text(detail, color = Palette.ink, fontSize = 14.sp, modifier = Modifier.padding(start = 8.dp).width(80.dp))
                    }
                    Spacer(Modifier.height(8.dp))
                }
                meter("ディスク", h.disk.used_pct, "${h.disk.total_gb.toInt()} GB 中 ${h.disk.used_pct.toInt()}%")
                meter("メモリ", h.memory.used_pct, "${h.memory.used_pct?.toInt() ?: "?"}%")
                val load = h.load.firstOrNull() ?: 0.0
                meter("負荷", 100.0 * load / h.cpus.coerceAtLeast(1), "%.2f".format(load))
                h.battery?.let { b -> meter("バッテリー", b.percent.toDouble().let { 100 - it }, "${b.percent}%${if (b.on_ac) " ⚡" else "（バッテリー駆動！）"}") }
                if (h.speed.size >= 2) SpeedChart(h.speed)
                val backupLine = h.backup.at?.let { at ->
                    val then = runCatching { java.time.OffsetDateTime.parse(at).toInstant().toEpochMilli() }.getOrNull()
                    val ago = then?.let { ((System.currentTimeMillis() - it) / 3_600_000).toInt() }
                    (if (h.backup.ok) "✓ " else "✗ ") + (ago?.let { if (it < 48) "${it}時間前" else "${it / 24}日前" } ?: at)
                } ?: "まだなし"
                Text("バックアップ  $backupLine${if (h.backup.running) "（実行中）" else ""}",
                    color = if (h.backup.ok) Palette.ink else Palette.coral, fontSize = 15.sp, modifier = Modifier.padding(top = 2.dp))
                h.uptime_s?.let { Text("稼働 ${it / 86_400}日 ${(it % 86_400) / 3600}時間", color = Palette.muted, fontSize = 14.sp, modifier = Modifier.padding(top = 4.dp)) }

                Text("コンテナ（長押しで再起動）", color = Palette.muted, fontSize = 13.sp, modifier = Modifier.padding(top = 10.dp, bottom = 4.dp))
                restartNote?.let { Text(it, color = Palette.teal, fontSize = 13.sp) }
                ServerRack(h.containers, restarting) { confirmRestart = it }
            }
        }
    }
}

/**
 * The containers as a little server rack: one unit each, with a status light (green and flickering
 * like activity when up, pulsing red when down or unhealthy, blinking amber while restarting).
 * Press and hold a unit to restart it.
 */
@Composable
private fun ServerRack(containers: List<com.rusty.museecho.integrations.HomelabContainer>, restarting: Set<String>, onRestart: (String) -> Unit) {
    val clock = rememberIconClock()
    Column(Modifier.fillMaxWidth().background(Color(0xFF15131C), RoundedCornerShape(8.dp))
        .border(2.dp, Color(0xFF2E2A38), RoundedCornerShape(8.dp)).padding(6.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        containers.forEachIndexed { i, c ->
            val state = when {
                c.name in restarting || c.state == "restarting" || c.health == "starting" -> 2
                c.state != "running" || c.health == "unhealthy" -> 1
                else -> 0
            }
            Row(Modifier.fillMaxWidth().height(24.dp).background(Color(0xFF221F2C), RoundedCornerShape(3.dp))
                .pointerInput(c.name) { detectTapGestures(onLongPress = { onRestart(c.name) }) }.padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Canvas(Modifier.size(width = 36.dp, height = 24.dp)) {
                    val t = clock.value + i * 0.77f
                    // Rack screws, then the light.
                    drawCircle(Color(0xFF4A4458), 2.dp.toPx(), Offset(3.dp.toPx(), size.height / 2))
                    val led = Offset(size.width - 8.dp.toPx(), size.height / 2)
                    val (col, a) = when (state) {
                        1 -> Palette.coral to (0.45f + 0.55f * kotlin.math.abs(kotlin.math.sin(t * 3f)))
                        2 -> Palette.amber to (if ((t * 2.5f).toInt() % 2 == 0) 1f else 0.2f)
                        else -> Color(0xFF5FE08A) to (if (kotlin.math.sin(t * 7.3f) * kotlin.math.sin(t * 3.1f) > 0.6f) 0.45f else 1f)
                    }
                    drawCircle(col.copy(alpha = 0.25f * a), 6.dp.toPx(), led)
                    drawCircle(col.copy(alpha = a), 3.dp.toPx(), led)
                }
                Text(c.name, color = if (state == 1) Palette.coral else Palette.ink.copy(alpha = 0.9f), fontSize = 13.sp,
                    fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                // Vent slots on the right of each unit.
                Canvas(Modifier.size(width = 30.dp, height = 24.dp)) {
                    for (k in 0 until 4) drawLine(Color(0xFF3A3546), Offset(k * 7.dp.toPx() + 2.dp.toPx(), 7.dp.toPx()), Offset(k * 7.dp.toPx() + 2.dp.toPx(), size.height - 7.dp.toPx()), 2.dp.toPx())
                }
            }
        }
    }
}

/** Homelab health from the echo-hub: a dot by the status chip; tap for details. */
@Composable
private fun ServerLight(modifier: Modifier) {
    val status by WatchState.server.collectAsStateWhileVisible()
    val s = status ?: return
    var open by remember { mutableStateOf(false) }
    val down = s.monitors.filter { it.status == "down" }
    val (color, label) = when (s.overall) {
        "up" -> Palette.teal to "サーバー正常"
        "down" -> Palette.coral to "サーバー: ${down.size}件ダウン"
        else -> Palette.amber to "サーバー: 要確認"
    }
    Column(modifier) {
        Row(
            Modifier.glass(RoundedCornerShape(50)).clickable { open = !open }
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(8.dp).background(color, CircleShape))
            Spacer(Modifier.width(8.dp))
            Text(label, color = Palette.ink, fontSize = 13.sp)
        }
        if (open) {
            Column(Modifier.padding(top = 6.dp).glass(RoundedCornerShape(12.dp)).padding(10.dp)) {
                s.monitors.forEach { m ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(7.dp).background(when (m.status) {
                            "up" -> Palette.teal
                            "down" -> Palette.coral
                            else -> Palette.amber
                        }, CircleShape))
                        Spacer(Modifier.width(8.dp))
                        Text("${m.name}: ${when (m.status) { "up" -> "正常"; "down" -> "ダウン"; else -> "確認中" }}", color = Palette.ink, fontSize = 13.sp)
                    }
                }
            }
        }
    }
}

/** "Update ready" chip; tapping it downloads the build and opens Android's install confirmation. */
@Composable
private fun UpdateChip(modifier: Modifier, actions: UiActions) {
    val update by GadgetState.update.collectAsStateWhileVisible()
    val u = update ?: return
    var msg by remember(u) { mutableStateOf<String?>(null) }
    Text(msg ?: "更新 ${u.versionName} の準備ができました。タップでインストール", color = Palette.night, fontSize = 13.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = modifier.background(Palette.amber, RoundedCornerShape(50)).clickable {
            msg = "ダウンロード中…"
            actions.installUpdate { msg = it }
        }.padding(horizontal = 12.dp, vertical = 6.dp))
}

/** The pinned note: tap a line to tick it off. */
@Composable
private fun NoteCard(note: com.rusty.museecho.integrations.PinnedNote, actions: UiActions) {
    Column(
        Modifier.width(220.dp).heightIn(max = 300.dp).glass(RoundedCornerShape(16.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        if (note.title.isNotEmpty()) {
            Text(note.title, color = Palette.amber, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(4.dp))
        }
        Column(Modifier.verticalScroll(rememberScrollState())) {
            note.items.forEach { item ->
                Text("•  $item", color = Palette.ink, fontSize = 15.sp, lineHeight = 20.sp,
                    modifier = Modifier.fillMaxWidth().clickable { actions.removeNote(item) }.padding(vertical = 3.dp))
            }
        }
    }
}

@Composable
private fun NowPlayingChip(modifier: Modifier, actions: UiActions) {
    val playing by GadgetState.nowPlaying.collectAsStateWhileVisible()
    val title = playing ?: return
    Row(
        modifier.glass(RoundedCornerShape(50)).padding(start = 12.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("♪  $title", color = Palette.ink, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 220.dp))
        IconButton(onClick = actions::togglePlayback, modifier = Modifier.size(36.dp)) {
            Icon(Icons.Filled.PlayArrow, "一時停止 / 再開", tint = Palette.muted, modifier = Modifier.size(20.dp))
        }
        IconButton(onClick = actions::stopPlayback, modifier = Modifier.size(36.dp)) {
            Icon(Icons.Filled.Stop, "停止", tint = Palette.muted, modifier = Modifier.size(20.dp))
        }
    }
}

/** One display row of the history panel (round-4 lightweighting: keyed lazy rows). */
private sealed class HistoryRow(val key: String) {
    class Day(val label: String) : HistoryRow("day-$label")
    class Entry(val e: com.rusty.museecho.integrations.Exchange, key: String) : HistoryRow(key)
}

/** Today's (and earlier) exchanges on the Echo, newest first. */
@Composable
private fun HistoryPanel(actions: UiActions, onClose: () -> Unit) {
    val items by actions.history().collectAsStateWhileVisible()
    val day = SimpleDateFormat("M月d日（E）", Locale.JAPANESE)
    val time = SimpleDateFormat("H:mm", Locale.JAPANESE)
    Box(Modifier.fillMaxSize().background(Palette.night)) {
        Column(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("履歴", color = Palette.ink, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onClose) { Text("完了") }
            }
            if (items.isEmpty()) Body("まだ何もありません。", Palette.muted)
            // As a chat: what you said on the right, Pixel's answers on the left, days as little pills.
            // Round-4 lightweighting: a keyed LazyColumn instead of a
            // fully-composed scrolling column — only the visible rows
            // compose, and a new exchange redraws just its own row
            // instead of the whole list. The row keys are stable: an
            // exchange's key is its timestamp plus its occurrence
            // index among exchanges sharing that timestamp, counted
            // over the chronological list, so appending an exchange
            // never renames an existing row.
            val rows = remember(items) {
                val seen = HashMap<Long, Int>()
                val keyed = items.map { e ->
                    val n = seen.getOrDefault(e.at, 0)
                    seen[e.at] = n + 1
                    e to "ex-${e.at}-$n"
                }
                val out = ArrayList<HistoryRow>()
                var lastDay = ""
                for ((e, key) in keyed.asReversed()) {
                    // The stored day label (round-11, see
                    // HistoryDisplay); entries written before the
                    // precompute existed have it empty and are
                    // formatted here, exactly as all entries were.
                    val d = e.dayLabel.ifEmpty { day.format(Date(e.at)) }
                    if (d != lastDay) {
                        out.add(HistoryRow.Day(d))
                        lastDay = d
                    }
                    out.add(HistoryRow.Entry(e, key))
                }
                out
            }
            LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                // Day pills and exchange rows are different kinds
                // (round-10 lightweighting): contentType lets the
                // list recycle each kind's rows separately.
                items(rows, key = { it.key }, contentType = { row ->
                    when (row) {
                        is HistoryRow.Day -> "day"
                        is HistoryRow.Entry -> "entry"
                    }
                }) { row ->
                    when (row) {
                        is HistoryRow.Day -> Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                            Text(row.label, color = Palette.muted, fontSize = 12.sp, modifier = Modifier.glass(RoundedCornerShape(50)).padding(horizontal = 12.dp, vertical = 4.dp))
                        }
                        is HistoryRow.Entry -> {
                            val e = row.e
                            // Stored time label when present (round-11); on-the-fly for older entries.
                            val at = e.timeLabel.ifEmpty { time.format(Date(e.at)) }
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                if (e.heard.isNotEmpty()) Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
                                    Text(e.heard, color = Palette.ink, fontSize = 16.sp, lineHeight = 22.sp,
                                        modifier = Modifier.widthIn(max = 520.dp).background(Palette.violet.copy(alpha = 0.55f),
                                            RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomStart = 18.dp, bottomEnd = 4.dp)).padding(horizontal = 14.dp, vertical = 9.dp))
                                    Text(at, color = Palette.muted, fontSize = 11.sp, modifier = Modifier.padding(end = 6.dp, top = 2.dp))
                                }
                                if (e.reply.isNotBlank()) Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.Start) {
                                    Text(com.rusty.museecho.gadget.Markdown.toAnnotated(e.reply), color = Palette.ink, fontSize = 16.sp, lineHeight = 22.sp,
                                        modifier = Modifier.widthIn(max = 620.dp).glass(RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomStart = 4.dp, bottomEnd = 18.dp))
                                            .padding(horizontal = 14.dp, vertical = 9.dp))
                                    Text(listOfNotNull(e.source ?: GadgetState.museName.value, if (e.heard.isEmpty()) at else null).joinToString("  ·  "),
                                        color = Palette.muted, fontSize = 11.sp, modifier = Modifier.padding(start = 6.dp, top = 2.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun rememberNow(): Date {
    // The one shared per-second tick (round-5 lightweighting, see
    // SecondTick): every clock and countdown label on screen
    // subscribes to the service's single driver loop instead of
    // each running its own timer.
    val tick by com.rusty.museecho.gadget.SecondTick.nowMs.collectAsState()
    return remember(tick) { Date(tick) }
}

/**
 * Shaped captions, cached by their text (round-6 lightweighting):
 * the same reply is shaped again every time its surface
 * recomposes or is revisited (the caption, the reader, the history
 * row all shape the same string), and shaping is a full Markdown
 * parse. The cache is bounded by rough byte size — the shaped
 * string's characters plus span allowance — so a long session of
 * long replies can't grow it without limit.
 */
private object CaptionShapeCache {
    private const val CAP_BYTES = 512L * 1024
    private val cache = com.rusty.museecho.gadget.LruByteCache<String, androidx.compose.ui.text.AnnotatedString>(CAP_BYTES) {
        it.text.length * 4L + 256L
    }

    fun get(text: String): androidx.compose.ui.text.AnnotatedString? = cache[text]

    fun put(text: String, shaped: androidx.compose.ui.text.AnnotatedString) = cache.put(text, shaped)
}

/**
 * A long text shaped for display off the UI thread (round-5
 * lightweighting): Markdown.toAnnotated parses and spans the whole
 * text, which for a long reply is real work on the composition
 * thread. The plain text shows until the shaped text lands (a
 * moment later), then swaps in. Round 6: the shaped result is
 * cached per text (see CaptionShapeCache), so a repeat shows the
 * shaped text at once and never re-parses.
 */
@Composable
private fun rememberAnnotatedAsync(text: String): androidx.compose.ui.text.AnnotatedString {
    val shaped by androidx.compose.runtime.produceState(
        initialValue = CaptionShapeCache.get(text) ?: androidx.compose.ui.text.AnnotatedString(text), text,
    ) {
        value = CaptionShapeCache.get(text) ?: kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            com.rusty.museecho.gadget.Markdown.toAnnotated(text).also { CaptionShapeCache.put(text, it) }
        }
    }
    return shaped
}

@Composable
private fun ImageScreen(s: Screen.Image, onDismiss: () -> Unit) {
    Box(Modifier.fillMaxSize().background(Color.Black).clickable(onClick = onDismiss)) {
        Image(s.bitmap.asImageBitmap(), contentDescription = s.caption, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        if (s.caption.isNotEmpty()) {
            Text(s.caption, color = Color.White, fontSize = 18.sp, modifier = Modifier.align(Alignment.BottomCenter)
                .padding(bottom = 16.dp).background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(10.dp))
                .padding(horizontal = 14.dp, vertical = 6.dp))
        }
    }
}

@Composable
private fun TextScreen(s: Screen.Text, onDismiss: () -> Unit) {
    // A sheet of paper lifted off the dimmed screen: soft grain, a serif title, ink-dark text.
    val paper = if (Palette.nightRed) Color(0xFF2A1210) else Color(0xFFF4EEE2)
    val ink = if (Palette.nightRed) Palette.ink else Color(0xFF2B2622)
    val grain = remember { List(260) { Triple(Math.random().toFloat(), Math.random().toFloat(), Math.random().toFloat()) } }
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)).clickable(onClick = onDismiss)
            .padding(start = 48.dp, end = 130.dp, top = 52.dp, bottom = 36.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.widthIn(max = 700.dp).fillMaxWidth()
                .graphicsLayer { rotationZ = -0.6f; shadowElevation = 18.dp.toPx(); shape = RoundedCornerShape(6.dp); clip = true }
                .background(paper).drawBehind {
                    // The paper's grain: faint flecks, the same every time.
                    grain.forEach { (gx, gy, ga) -> drawCircle(Color(0xFF8A7A62).copy(alpha = 0.05f + 0.06f * ga), 1.1f, Offset(gx * size.width, gy * size.height)) }
                }.padding(horizontal = 30.dp, vertical = 24.dp),
        ) {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (s.title.isNotEmpty()) {
                    Text(s.title, color = if (Palette.nightRed) Palette.amber else Color(0xFF7A4A1E), fontSize = 28.sp,
                        fontWeight = FontWeight.SemiBold, fontFamily = androidx.compose.ui.text.font.FontFamily.Serif)
                    Box(Modifier.padding(vertical = 10.dp).width(60.dp).height(2.dp).background(Color(0xFF7A4A1E).copy(alpha = 0.4f)))
                }
                Text(s.body, color = ink, fontSize = if (s.body.length < 120) 30.sp else 22.sp, lineHeight = if (s.body.length < 120) 38.sp else 30.sp,
                    fontFamily = androidx.compose.ui.text.font.FontFamily.Serif)
            }
        }
    }
}

/**
 * The top-left status cluster: connection chips, the mic waveform
 * and the mic on/off button.
 *
 * It is its own composable on purpose (round-3 lightweighting):
 * the mic-off state changes far more often than the screen around
 * it, and it used to be collected by the root — every flip
 * recomposed the whole screen tree. Now only this cluster
 * recomposes for it. (The waveform and the captions were already
 * leaf-scoped the same way: MicWaveStrip collects
 * GadgetState.micWave itself, and Captions collects the caption
 * flows in its own composable.)
 */
@Composable
private fun StatusRow(actions: UiActions, iconsWidth: Int, modifier: Modifier = Modifier) {
    val micOff by GadgetState.micOff.collectAsStateWhileVisible()
    val density = androidx.compose.ui.platform.LocalDensity.current
    Row(
        modifier.padding(14.dp).padding(end = with(density) { iconsWidth.toDp() } + 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        StatusTray(actions)
        MicWaveStrip()
        // Mic on/off, beside the status chips and the
        // waveform it gates: off stops the wake word and
        // voice notes (GadgetService.setMicOff).
        IconButton(onClick = { actions.setMicOff(!micOff) }) {
            Icon(if (micOff) Icons.Filled.MicOff else Icons.Filled.Mic, if (micOff) "マイクをオンにする" else "マイクをオフにする",
                tint = if (micOff) Palette.coral else Palette.muted)
        }
    }
}

/**
 * The status chips folded into one small row of dots (Pixel link, server, laptop); tap it to open
 * the full chips for a few seconds. A problem shows in full on its own (in colour) either way.
 */
@Composable
private fun RowScope.StatusTray(actions: UiActions) {
    var open by remember { mutableStateOf(false) }
    LaunchedEffect(open) { if (open) { delay(10_000); open = false } }
    val link by GadgetState.link.collectAsStateWhileVisible()
    val micOff by GadgetState.micOff.collectAsStateWhileVisible()
    val showPill by WatchState.serverPill.collectAsStateWhileVisible()
    val server by WatchState.server.collectAsStateWhileVisible()
    val laptop by GadgetState.laptopStatus.collectAsStateWhileVisible()
    val quiet by GadgetState.quiet.collectAsStateWhileVisible()
    val guest = rememberGuest()
    val linkProblem = micOff || link != Link.CONNECTED
    val serverProblem = showPill && server?.overall?.let { it != "up" } == true
    androidx.compose.animation.AnimatedContent(open, transitionSpec = { fadeIn(tween(250)) togetherWith fadeOut(tween(200)) }, label = "tray") { full ->
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (full || linkProblem) StatusChip(Modifier)
            if (showPill && (full || serverProblem)) ServerLight(Modifier)
            if (full) LaptopChip(Modifier.weight(1f, fill = false), actions)
            if (!full) {
                // The folded tray: a dot each for what's fine.
                Row(Modifier.glass(RoundedCornerShape(50)).clickable { open = true }.padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (!linkProblem) Box(Modifier.size(8.dp).background(Palette.teal, CircleShape))
                    if (showPill && !serverProblem) Box(Modifier.size(8.dp).background(Palette.teal, CircleShape))
                    laptop?.takeIf { !guest && !quiet }?.let { l ->
                        val low = l.batteryPercent != null && l.batteryPercent <= 15 && !l.charging
                        Text("💻" + (l.batteryPercent?.let { " $it%" } ?: ""), color = if (low) Palette.coral else Palette.ink, fontSize = 12.sp)
                    }
                    Text("⋯", color = Palette.muted, fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun StatusChip(modifier: Modifier) {
    val link by GadgetState.link.collectAsStateWhileVisible()
    val detail by GadgetState.linkDetail.collectAsStateWhileVisible()
    val name by GadgetState.museName.collectAsStateWhileVisible()
    val micOff by GadgetState.micOff.collectAsStateWhileVisible()
    val (color, label) = if (micOff) Palette.coral to "マイクオフ" else when (link) {
        Link.CONNECTED -> Palette.teal to "${if (detail.isEmpty() || detail == "Muse") name else detail} に接続"
        Link.CONNECTING -> Palette.amber to "接続中"
        Link.RECONNECTING -> Palette.amber to detail.ifEmpty { "再接続中" }
        Link.NOT_PAIRED -> Palette.coral to "未ペアリング"
        Link.NO_TOKEN -> Palette.coral to "SDKトークンが必要"
    }
    Row(
        modifier.glass(RoundedCornerShape(50)).padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(8.dp).background(color, CircleShape))
        Spacer(Modifier.width(8.dp))
        Text(label, color = Palette.ink, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 260.dp))
    }
}

/**
 * A small scrolling waveform of what the microphone is hearing right
 * now, in the status row: it dances while you talk and sits flat in
 * silence, so you can see the mic is alive before you even say the
 * wake phrase. Fed by the buffers the wake-word listener and the note
 * recorder already read (see MicWaveform) — no capture of its own —
 * and it fades away when levels stop arriving (mic off, quiet hours).
 */
@Composable
private fun MicWaveStrip() {
    // The levels are held as a State and read inside the Canvas's
    // draw lambda (round-9 lightweighting): a new level then only
    // redraws this strip (in its own graphics layer) instead of
    // recomposing it — the fade and the bars are unchanged.
    val levelsState = GadgetState.micWave.collectAsStateWhileVisible()
    var fresh by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        while (true) {
            fresh = System.currentTimeMillis() - GadgetState.micWaveAt < MIC_WAVE_FRESH_MS
            delay(200)
        }
    }
    AnimatedVisibility(fresh, enter = fadeIn(), exit = fadeOut()) {
        Canvas(
            Modifier.glass(RoundedCornerShape(50))
                .graphicsLayer { clip = true; shape = RoundedCornerShape(50) }
                .padding(horizontal = 10.dp, vertical = 7.dp)
                .width(104.dp).height(18.dp),
        ) {
            val levels = levelsState.value
            val n = levels.size
            if (n == 0) return@Canvas
            val barW = size.width / n
            val mid = size.height / 2f
            val minH = 1.5.dp.toPx()
            levels.forEachIndexed { i, lv ->
                val h = (size.height * lv.coerceIn(0f, 1f)).coerceAtLeast(minH)
                val x = i * barW + barW / 2f
                drawLine(
                    color = Palette.teal,
                    start = Offset(x, mid - h / 2f),
                    end = Offset(x, mid + h / 2f),
                    strokeWidth = (barW * 0.55f).coerceAtLeast(1f),
                    cap = androidx.compose.ui.graphics.StrokeCap.Round,
                )
            }
        }
    }
}

/** How long after the last mic level the waveform strip still counts as live. */
private const val MIC_WAVE_FRESH_MS = 800L

@Composable
private fun Captions(modifier: Modifier, actions: UiActions) {
    val heard by GadgetState.heard.collectAsStateWhileVisible()
    val reply by GadgetState.reply.collectAsStateWhileVisible()
    val talk by GadgetState.talk.collectAsStateWhileVisible()
    val images by GadgetState.replyImages.collectAsStateWhileVisible()
    val source by GadgetState.replySource.collectAsStateWhileVisible()
    val followUp by GadgetState.followUp.collectAsStateWhileVisible()
    val handsFree by GadgetState.handsFree.collectAsStateWhileVisible()
    val page by GadgetState.idlePage.collectAsStateWhileVisible()
    val speaking by GadgetState.speaking.collectAsStateWhileVisible()
    val speechNotice by GadgetState.speechNotice.collectAsStateWhileVisible()
    val capScale by GadgetState.captionScale.collectAsStateWhileVisible()
    // A voice that works again retires the "captions only" reason line.
    LaunchedEffect(speaking) { if (speaking) GadgetState.setSpeechNotice(null) }
    // On the agenda and homelab pages the caption sits smaller, and steps aside after a few
    // seconds once nothing is happening, so the page underneath stays readable.
    val compact = page != 0
    var stepAside by remember { mutableStateOf(false) }
    LaunchedEffect(reply, heard, talk, compact, speaking) {
        stepAside = false
        if (compact && !speaking && (talk == Talk.IDLE || talk == Talk.REPLIED || talk == Talk.ERROR)) {
            delay(CAPTION_ASIDE_MS)
            stepAside = true
        }
    }
    // A finished reply clears itself 30 seconds after it's done (and done being spoken); it's
    // still in the history panel.
    LaunchedEffect(reply, heard, talk, speaking) {
        if (speaking || !(talk == Talk.REPLIED || talk == Talk.ERROR || talk == Talk.IDLE)) return@LaunchedEffect
        if (heard.isEmpty() && reply.isEmpty()) return@LaunchedEffect
        delay(REPLY_CLEAR_MS)
        GadgetState.setHeard("")
        GadgetState.setReply("")
        GadgetState.setReplyImages(emptyList())
        GadgetState.setSpeechNotice(null)
        GadgetState.setTalk(Talk.IDLE)
    }
    val visible = (heard.isNotEmpty() || reply.isNotEmpty() || talk != Talk.IDLE) && !stepAside
    AnimatedVisibility(visible, modifier, enter = fadeIn(), exit = fadeOut()) {
        Column(
            Modifier.then(if (compact) Modifier.fillMaxWidth(0.62f) else Modifier.fillMaxWidth()).animateContentSize()
                .then(if (!compact) Modifier.drawBehind {
                    // The bubble's tail, up toward Puff (above and to the left on the home screen).
                    val tail = androidx.compose.ui.graphics.Path().apply {
                        moveTo(46.dp.toPx(), 1.dp.toPx()); lineTo(30.dp.toPx(), -18.dp.toPx()); lineTo(72.dp.toPx(), 1.dp.toPx()); close()
                    }
                    drawPath(tail, Palette.card.copy(alpha = 0.55f))
                    drawPath(tail, Color.White.copy(alpha = 0.14f), style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()))
                } else Modifier)
                .glass(RoundedCornerShape(18.dp))
                .clickable(onClick = actions::clearCaptions).padding(horizontal = 18.dp, vertical = 12.dp),
        ) {
            val name = GadgetState.museName.value
            val status = when {
                talk == Talk.LISTENING && followUp -> "返事を聞き取り中…"
                talk == Talk.LISTENING && handsFree -> "聞き取り中…話し終わると送信します"
                talk == Talk.LISTENING -> "聞き取り中…もう一度ボタンを押すと送信"
                talk == Talk.SENDING -> "$name へ送信中…"
                talk == Talk.WAITING -> "$name が考え中…"
                else -> null
            }
            source?.let { Text(it, color = Palette.amber, fontSize = (13f * capScale).sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            if (heard.isNotEmpty()) Text("“$heard”", color = Palette.muted, fontSize = (15f * capScale).sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (status != null) Text(status, color = Palette.amber, fontSize = (15f * capScale).sp)
            if (reply.isNotEmpty() || images.isNotEmpty()) {
                Row(verticalAlignment = Alignment.Top) {
                    if (reply.isNotEmpty()) {
                        val replyScroll = rememberScrollState()
                        // Long replies scroll by themselves, teleprompter-style: along with the voice while it's
                        // speaking (about 2.6 words a second), at a reading pace otherwise. A touch stops it.
                        LaunchedEffect(reply.length > 0 && (talk == Talk.REPLIED || talk == Talk.IDLE), speaking) {
                            delay(2_500)
                            val words = reply.split(WS_SPLIT).size
                            while (replyScroll.value < replyScroll.maxValue && !replyScroll.isScrollInProgress) {
                                val perSec = if (speaking) 2.6f else 3.5f
                                val total = (words / perSec * 1000f).coerceAtLeast(4_000f)
                                val step = (replyScroll.maxValue / (total / 100f)).coerceAtLeast(1f)
                                replyScroll.scrollBy(step)
                                delay(100)
                            }
                        }
                        Column(Modifier.weight(1f).heightIn(max = if (compact) 56.dp else 150.dp).verticalScroll(replyScroll)) {
                            // Long replies shrink a step or two so they
                            // aren't cut off (see CaptionShrink).
                            val shrink = com.rusty.museecho.gadget.CaptionShrink.factor(reply.length)
                            Text(rememberReveal(rememberAnnotatedAsync(reply), Palette.ink.copy(alpha = 0.4f)),
                                color = if (talk == Talk.ERROR) Palette.coral else Palette.ink,
                                fontSize = (if (compact) 15f else 20f).times(capScale).times(shrink).sp, lineHeight = (if (compact) 20f else 27f).times(capScale).times(shrink).sp,
                                maxLines = if (compact) 2 else Int.MAX_VALUE, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    images.take(3).forEach { bitmap ->
                        Spacer(Modifier.width(10.dp))
                        Image(bitmap.asImageBitmap(), contentDescription = "$name からの画像",
                            modifier = Modifier.size(width = 120.dp, height = 90.dp).clip(RoundedCornerShape(10.dp))
                                .clickable { actions.showImage(bitmap) },
                            contentScale = ContentScale.Crop)
                    }
                }
                // No voice for this reply: say why, right under it, so a
                // silent Echo isn't a mystery (no Japanese voice, no model…).
                speechNotice?.let {
                    Text(it, color = Palette.amber, fontSize = (13f * capScale).sp, modifier = Modifier.padding(top = 6.dp))
                }
                // Where the voice is inside a long reply ("読み上げ： 3 / 8 文").
                val speechProgress by GadgetState.speechProgress.collectAsStateWhileVisible()
                if (speaking) {
                    speechProgress?.let {
                        Text("読み上げ： $it", color = Palette.muted, fontSize = (13f * capScale).sp, modifier = Modifier.padding(top = 4.dp))
                    }
                }
                // Once the reply is complete: open it full screen, or send it to the laptop.
                val done = talk == Talk.REPLIED || talk == Talk.IDLE
                if (done && reply.isNotBlank() && !compact) {
                    var sent by remember(reply) { mutableStateOf<String?>(null) }
                    Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (reply.length > READ_MORE_CHARS) {
                            CaptionButton("📖 全文を読む") { GadgetState.show(Screen.Reader(source ?: name, reply)) }
                        }
                        if (actions.canSendToLaptop()) {
                            CaptionButton(sent ?: "💻 ノートPCへ送る") {
                                sent = "送信中…"
                                actions.sendToLaptop(com.rusty.museecho.gadget.Markdown.toAnnotated(reply).text) { ok ->
                                    sent = if (ok) "✓ ノートPCのクリップボードへ" else "✗ ノートPCが応答しません"
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private const val READ_MORE_CHARS = 220

@Composable
private fun CaptionButton(label: String, onClick: () -> Unit) {
    val capScale by GadgetState.captionScale.collectAsStateWhileVisible()
    Text(label, color = Palette.ink, fontSize = (14f * capScale).sp,
        modifier = Modifier.pressable(onClick = onClick).background(Palette.night.copy(alpha = 0.6f), RoundedCornerShape(50))
            .padding(horizontal = 14.dp, vertical = 7.dp))
}

/** A long reply, full screen and bigger: scroll by touch; ✕ closes; can go to the laptop too. */
@Composable
private fun ReaderScreen(s: Screen.Reader, actions: UiActions) {
    var sent by remember { mutableStateOf<String?>(null) }
    Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(Palette.dusk, Palette.night)))) {
        Column(Modifier.fillMaxSize().padding(start = 48.dp, end = 110.dp, top = 56.dp).verticalScroll(rememberScrollState())) {
            Text(s.title, color = Palette.amber, fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(12.dp))
            Text(rememberAnnotatedAsync(s.markdown), color = Palette.ink, fontSize = 25.sp, lineHeight = 36.sp)
            Spacer(Modifier.height(48.dp))
        }
        Column(Modifier.align(Alignment.TopEnd).padding(top = 64.dp, end = 18.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.size(56.dp).glass(CircleShape).clickable(onClick = actions::dismissScreen),
                contentAlignment = Alignment.Center) { Text("✕", color = Palette.ink, fontSize = 22.sp) }
            if (actions.canSendToLaptop()) {
                Box(Modifier.size(56.dp).glass(CircleShape).clickable {
                    sent = "…"
                    actions.sendToLaptop(com.rusty.museecho.gadget.Markdown.toAnnotated(s.markdown).text) { ok -> sent = if (ok) "✓" else "✗" }
                }, contentAlignment = Alignment.Center) { Text(sent ?: "💻", color = Palette.ink, fontSize = 22.sp) }
            }
        }
    }
}

/**
 * Read today's schedule aloud, from the agenda held on the device — it
 * works while Muse is unreachable too. Sits above the talk button; the
 * stop-speaking button moves one row up while speech is playing.
 */
@Composable
private fun ScheduleButton(modifier: Modifier, actions: UiActions) {
    val capScale by GadgetState.captionScale.collectAsStateWhileVisible()
    Row(
        modifier.glass(RoundedCornerShape(50)).pressable(onClick = actions::speakTodaySchedule)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.Event, "今日の予定を読み上げ", tint = Palette.teal, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(6.dp))
        Text("今日の予定", color = Palette.ink, fontSize = (15f * capScale).sp)
    }
}

/**
 * Shown only while the Echo is speaking (either engine — the state is
 * [GadgetState.speaking], the same one the orb pulses with): one tap stops
 * the voice at once, and the button goes away when the speech ends.
 */
@Composable
private fun StopSpeechButton(modifier: Modifier, actions: UiActions) {
    val speaking by GadgetState.speaking.collectAsStateWhileVisible()
    val capScale by GadgetState.captionScale.collectAsStateWhileVisible()
    AnimatedVisibility(speaking, modifier, enter = fadeIn(), exit = fadeOut()) {
        Row(
            Modifier.glass(RoundedCornerShape(50)).pressable(onClick = actions::stopSpeaking)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Filled.Stop, "読み上げを止める", tint = Palette.coral, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(6.dp))
            Text("読み上げを止める", color = Palette.ink, fontSize = (15f * capScale).sp)
        }
    }
}

/** Shown with the stop button while speaking: jump past the sentence
 * being read to the next one, without losing the rest of the reply. */
@Composable
private fun SkipSpeechButton(modifier: Modifier, actions: UiActions) {
    val speaking by GadgetState.speaking.collectAsStateWhileVisible()
    val capScale by GadgetState.captionScale.collectAsStateWhileVisible()
    AnimatedVisibility(speaking, modifier, enter = fadeIn(), exit = fadeOut()) {
        Row(
            Modifier.glass(RoundedCornerShape(50)).pressable(onClick = actions::skipSentence)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Filled.SkipNext, "次の文へ", tint = Palette.ink, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(6.dp))
            Text("次の文へ", color = Palette.ink, fontSize = (15f * capScale).sp)
        }
    }
}

/**
 * Screen brightness without opening the swipe-down panel: each tap
 * steps to the next level (see BrightnessSteps), and the label shows
 * where it stands — a percent, or 自動 while the light sensor drives it.
 */
@Composable
private fun BrightnessButton(modifier: Modifier, actions: UiActions) {
    val capScale by GadgetState.captionScale.collectAsStateWhileVisible()
    var level by remember { mutableStateOf(actions.brightnessLevel()) }
    Row(
        modifier.glass(RoundedCornerShape(50)).pressable(onClick = { level = actions.cycleBrightness() })
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.WbSunny, "明るさ", tint = Palette.amber, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(6.dp))
        Text(if (level != null) "明るさ ${level}%" else "明るさ 自動", color = Palette.ink, fontSize = (15f * capScale).sp)
    }
}

@Composable
private fun TalkButton(modifier: Modifier, actions: UiActions) {
    val talk by GadgetState.talk.collectAsStateWhileVisible()
    val link by GadgetState.link.collectAsStateWhileVisible()
    val listening = talk == Talk.LISTENING
    var level by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(listening) {
        while (listening) {
            level = level * 0.6f + actions.micLevel() * 0.4f
            delay(50)
        }
        level = 0f
    }
    val micOff by GadgetState.micOff.collectAsStateWhileVisible()
    // Works offline too: the Echo answers the basics itself.
    val enabled = (link != Link.NOT_PAIRED && !micOff) || listening
    val thinking = talk == Talk.SENDING || talk == Talk.WAITING
    var holdStart by remember { mutableStateOf(0L) }
    var holdP by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(holdStart) {
        holdP = 0f
        if (holdStart == 0L) return@LaunchedEffect
        while (holdP < 1f) {
            androidx.compose.runtime.withFrameMillis { }
            holdP = ((System.currentTimeMillis() - holdStart) / HOLD_TO_TALK_MS.toFloat()).coerceIn(0f, 1f)
        }
    }
    // The voice ring: waves rippling out with your voice while listening, a shimmer going round while Pixel thinks.
    val ringPhase = if (listening || thinking) androidx.compose.animation.core.rememberInfiniteTransition(label = "ring")
        .animateFloat(0f, 1f, androidx.compose.animation.core.infiniteRepeatable(tween(if (listening) 1400 else 1800, easing = androidx.compose.animation.core.LinearEasing)), label = "ringP").value
        else 0f
    Box(
        modifier.size(84.dp).drawBehind {
            val c = center
            val r = size.minDimension / 2
            if (listening) for (k in 0 until 3) {
                val p = (ringPhase + k / 3f) % 1f
                val rr = r * (1.02f + p * (0.25f + level * 0.9f))
                drawCircle(Palette.coral.copy(alpha = (1f - p) * (0.35f + level * 0.5f)), rr, c, style = androidx.compose.ui.graphics.drawscope.Stroke(3.dp.toPx()))
            }
            if (thinking) rotate(ringPhase * 360f) {
                drawArc(Brush.sweepGradient(listOf(Color.Transparent, Palette.teal.copy(alpha = 0.9f), Palette.violet.copy(alpha = 0.9f), Color.Transparent), c),
                    0f, 300f, false, c - Offset(r * 1.12f, r * 1.12f), Size(r * 2.24f, r * 2.24f), style = androidx.compose.ui.graphics.drawscope.Stroke(4.dp.toPx()))
            }
            // Holding: the ring fills, then it listens until you let go.
            if (holdP > 0f && holdP < 1f) drawArc(Color.White.copy(alpha = 0.9f), -90f, 360f * holdP, false,
                c - Offset(r * 1.1f, r * 1.1f), Size(r * 2.2f, r * 2.2f), style = androidx.compose.ui.graphics.drawscope.Stroke(4.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round))
        }.scale(1f + level * 0.35f).clip(CircleShape)
            .background(if (listening) Palette.coral else if (enabled) Palette.violet else Palette.card)
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                awaitEachGesture {
                    awaitFirstDown()
                    holdStart = System.currentTimeMillis()
                    val up = withTimeoutOrNull(HOLD_TO_TALK_MS) { waitForUpOrCancellation() }
                    holdStart = 0L
                    if (up != null) actions.toggleTalk()
                    else {
                        // Held: talk while held, send on letting go (walkie-talkie, like holding Puff).
                        if (GadgetState.talk.value != Talk.LISTENING) actions.toggleTalk()
                        waitForUpOrCancellation()
                        if (GadgetState.talk.value == Talk.LISTENING) actions.toggleTalk()
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(if (listening) Icons.Filled.Stop else if (micOff) Icons.Filled.MicOff else Icons.Filled.Mic, if (listening) "送信" else "話す",
            tint = if (enabled) Color.White else Palette.muted, modifier = Modifier.size(38.dp))
    }
}

@Composable
private fun TypeSheet(onSend: (String) -> Unit, onClose: () -> Unit) {
    var text by remember { mutableStateOf("") }
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.6f)).clickable(onClick = onClose), contentAlignment = Alignment.TopCenter) {
        Row(
            Modifier.padding(top = 30.dp).widthIn(max = 640.dp).fillMaxWidth().glass(RoundedCornerShape(16.dp))
                .clickable(enabled = false) {}.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = text, onValueChange = { text = it }, modifier = Modifier.weight(1f),
                placeholder = { Text("Muse へのメッセージ") }, singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { if (text.isNotBlank()) onSend(text.trim()) }),
            )
            TextButton(onClick = { if (text.isNotBlank()) onSend(text.trim()) }) { Text("送信") }
        }
    }
}

/** Running timers and upcoming alarms, as small chips at the top; tap one to cancel it. */
@Composable
private fun TimerChips(modifier: Modifier, actions: UiActions) {
    val items by actions.timers().collectAsStateWhileVisible()
    val now = rememberNow()
    // Alarms only show when they're within the next 12 hours, to keep the face calm.
    val shown = items.filter { !it.isAlarm || it.dueAtMs - now.time < 12 * 3600_000L }.take(3)
    if (shown.isEmpty()) return
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        shown.forEach { item ->
            Row(
                Modifier.glass(RoundedCornerShape(50))
                    .clickable { actions.cancelTimer(item.id) }.padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(if (item.isAlarm) "⏰" else "⏱", fontSize = 13.sp)
                Spacer(Modifier.width(6.dp))
                Text(
                    if (item.isAlarm) "${item.label} · ${SimpleDateFormat("H:mm", Locale.JAPANESE).format(Date(item.dueAtMs))}"
                    else "${item.label} · ${com.rusty.museecho.integrations.Timers.clock(item.dueAtMs - now.time)}",
                    color = Palette.ink, fontSize = 13.sp, maxLines = 1,
                )
            }
        }
        if (items.size >= 2) {
            Row(
                Modifier.glass(RoundedCornerShape(50))
                    .clickable { actions.cancelAllTimers() }.padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("全部消す", color = Palette.ink, fontSize = 13.sp, maxLines = 1)
            }
        }
    }
}

/** Preset requests, tap to send; hidden while a conversation is on screen. */
@Composable
private fun QuickActionRow(modifier: Modifier, actions: UiActions) {
    val list by actions.quickActions().collectAsStateWhileVisible()
    val talk by GadgetState.talk.collectAsStateWhileVisible()
    val heard by GadgetState.heard.collectAsStateWhileVisible()
    val reply by GadgetState.reply.collectAsStateWhileVisible()
    val link by GadgetState.link.collectAsStateWhileVisible()
    val screen by GadgetState.screen.collectAsStateWhileVisible()
    // Only over the plain home screen: never on top of a picture, a text card or a reply.
    val show = !(list.isEmpty() || talk != Talk.IDLE || heard.isNotEmpty() || reply.isNotEmpty() || link != Link.CONNECTED ||
        screen !is Screen.Idle)
    val asleep by GadgetState.asleep.collectAsStateWhileVisible()
    val appear = remember { List(8) { androidx.compose.animation.core.Animatable(0f) } }
    LaunchedEffect(show && !asleep) {
        if (!(show && !asleep)) { appear.forEach { it.snapTo(0f) }; return@LaunchedEffect }
        appear.take(list.size).forEachIndexed { i, a ->
            launch { delay(i * 80L); a.animateTo(1f, androidx.compose.animation.core.spring(dampingRatio = 0.6f, stiffness = 300f)) }
        }
    }
    AnimatedVisibility(show, modifier, enter = fadeIn(tween(150)), exit = fadeOut(tween(200))) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        list.forEachIndexed { i, a ->
            val p = appear.getOrNull(i)?.value ?: 1f
            Text(a.label, color = Palette.ink, fontSize = 15.sp, maxLines = 1,
                modifier = Modifier.graphicsLayer { alpha = p; translationY = (1f - p) * 18.dp.toPx() }
                    .pressable { actions.runQuickAction(a) }.glass(RoundedCornerShape(50)).padding(horizontal = 16.dp, vertical = 10.dp))
        }
    }
    }
}

/** Whether the quick-action row is on screen (the blob's cards sit above it then). */
@Composable
private fun quickActionsShowing(actions: UiActions): Boolean {
    val list by actions.quickActions().collectAsStateWhileVisible()
    val talk by GadgetState.talk.collectAsStateWhileVisible()
    val heard by GadgetState.heard.collectAsStateWhileVisible()
    val reply by GadgetState.reply.collectAsStateWhileVisible()
    val link by GadgetState.link.collectAsStateWhileVisible()
    val screen by GadgetState.screen.collectAsStateWhileVisible()
    return !(list.isEmpty() || talk != Talk.IDLE || heard.isNotEmpty() || reply.isNotEmpty() || link != Link.CONNECTED ||
        screen !is Screen.Idle)
}

/**
 * The blob's cards (an event soon, when to leave, reminders, schoolwork, countdowns, server
 * signs) as a row of chips under the clock, beside the blob rather than over it. Hidden while
 * a reply caption is up.
 */
@Composable
private fun BlobCards() {
    val cards by GadgetState.blobCards.collectAsStateWhileVisible()
    val heard by GadgetState.heard.collectAsStateWhileVisible()
    val reply by GadgetState.reply.collectAsStateWhileVisible()
    val talk by GadgetState.talk.collectAsStateWhileVisible()
    val captions = heard.isNotEmpty() || reply.isNotEmpty() || talk != Talk.IDLE
    AnimatedVisibility(
        cards.isNotEmpty() && !captions,
        enter = fadeIn(tween(300)) + androidx.compose.animation.expandVertically(tween(300)),
        exit = fadeOut(tween(200)) + androidx.compose.animation.shrinkVertically(tween(250)),
    ) {
        androidx.compose.foundation.layout.FlowRow(
            Modifier.padding(top = 2.dp).animateContentSize(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            cards.forEach { (text, color) ->
                androidx.compose.runtime.key(text) {
                    Text(text, color = Palette.night, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.background(Color(color), RoundedCornerShape(50))
                            .padding(horizontal = 11.dp, vertical = 5.dp))
                }
            }
        }
    }
}

/** The laptop's battery and what it's playing, beside the status chips while it's home (not in guest mode). */
@Composable
private fun LaptopChip(modifier: Modifier = Modifier, actions: UiActions) {
    val st by GadgetState.laptopStatus.collectAsStateWhileVisible()
    val guest = rememberGuest()
    // Still polled overnight (for the wind-down nudge), but the chip stays hidden then, as before.
    val quiet by GadgetState.quiet.collectAsStateWhileVisible()
    val s = st
    AnimatedVisibility(s != null && !guest && !quiet, modifier, enter = fadeIn(), exit = fadeOut()) {
        if (s == null) return@AnimatedVisibility
        val battery = s.batteryPercent?.let { p -> "$p%" + if (s.charging) " ⚡" else "" }
        val playing = if (s.playing && s.track.isNotBlank()) "▶ " + s.track + (if (s.artist.isNotBlank()) " – ${s.artist}" else "") else null
        var open by remember { mutableStateOf(false) }
        Box {
            Text(listOfNotNull("💻", battery, playing).joinToString("  "),
                color = if (s.batteryPercent != null && s.batteryPercent <= 15 && !s.charging) Palette.coral else Palette.ink,
                fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.glass(RoundedCornerShape(50))
                    .clickable { open = !open }
                    .padding(horizontal = 12.dp, vertical = 6.dp))
            if (open) LaptopMusicPopup(s, actions) { open = false }
        }
    }
}

/** Play / pause, skip and volume for whatever the laptop is playing; closes itself after a while. */
@Composable
private fun LaptopMusicPopup(s: com.rusty.museecho.integrations.LaptopStatus, actions: UiActions, onClose: () -> Unit) {
    var touched by remember { mutableStateOf(0) }
    LaunchedEffect(touched) {
        delay(12_000)
        onClose()
    }
    androidx.compose.ui.window.Popup(
        alignment = Alignment.TopStart, offset = androidx.compose.ui.unit.IntOffset(0, 120),
        onDismissRequest = onClose,
    ) {
        Column(
            Modifier.width(320.dp).glass(RoundedCornerShape(18.dp)).padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(if (s.track.isNotBlank()) s.track else "再生していません", color = Palette.ink, fontSize = 16.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (s.artist.isNotBlank()) Text(s.artist, color = Palette.muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                @Composable
                fun key(label: String, size: Int, command: String) {
                    Box(
                        Modifier.size(size.dp).background(Palette.violet.copy(alpha = if (size > 50) 1f else 0.35f), CircleShape)
                            .clickable { touched++; actions.laptopMedia(command) },
                        contentAlignment = Alignment.Center,
                    ) { Text(label, color = Palette.ink, fontSize = (size / 2.4).sp) }
                }
                key("⏮", 46, "PREVIOUS")
                key(if (s.playing) "⏸" else "▶", 60, if (s.playing) "PAUSE" else "PLAY")
                key("⏭", 46, "NEXT")
            }
            var vol by remember(s.volume) { mutableStateOf(s.volume.toFloat()) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (s.muted) "🔇" else "🔊", fontSize = 20.sp,
                    modifier = Modifier.clickable { touched++; actions.laptopMedia(if (s.muted) "UNMUTE" else "MUTE") }.padding(6.dp))
                androidx.compose.material3.Slider(
                    value = vol, onValueChange = { vol = it; touched++ }, valueRange = 0f..100f,
                    onValueChangeFinished = { actions.laptopMedia("SET_VOLUME", vol.toInt()) },
                    modifier = Modifier.weight(1f),
                )
                Text("${vol.toInt()}%", color = Palette.muted, fontSize = 13.sp, modifier = Modifier.width(44.dp).padding(start = 6.dp))
            }
        }
    }
}

/**
 * Swipe down from the top edge: the Echo's own volume (with mute) and screen brightness
 * (with auto). Closes with a tap outside or after 15 seconds untouched.
 */
@Composable
private fun QuickPanel(open: Boolean, onClose: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val audio = remember { ctx.getSystemService(android.media.AudioManager::class.java) }
    var touched by remember { mutableStateOf(0) }
    LaunchedEffect(open, touched) {
        if (open) {
            delay(15_000)
            onClose()
        }
    }
    AnimatedVisibility(open, enter = fadeIn(tween(200)), exit = fadeOut(tween(200))) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f)).clickable(onClick = onClose))
    }
    AnimatedVisibility(open,
        enter = androidx.compose.animation.slideInVertically(tween(260)) { -it } + fadeIn(tween(200)),
        exit = androidx.compose.animation.slideOutVertically(tween(220)) { -it } + fadeOut(tween(200))) {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.padding(top = 10.dp).width(560.dp).glass(RoundedCornerShape(22.dp))
                    .clickable(enabled = false) {}.padding(horizontal = 22.dp, vertical = 16.dp),
            ) {
                val max = audio.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                var vol by remember(open) { mutableStateOf(audio.getStreamVolume(android.media.AudioManager.STREAM_MUSIC).toFloat()) }
                var muted by remember(open) { mutableStateOf(audio.isStreamMute(android.media.AudioManager.STREAM_MUSIC)) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (muted || vol == 0f) "🔇" else "🔊", fontSize = 26.sp, modifier = Modifier.clickable {
                        touched++
                        audio.adjustStreamVolume(android.media.AudioManager.STREAM_MUSIC,
                            if (muted) android.media.AudioManager.ADJUST_UNMUTE else android.media.AudioManager.ADJUST_MUTE, 0)
                        muted = !muted
                    }.padding(8.dp))
                    ChunkySlider(vol / max, onChange = { f ->
                        val v = kotlin.math.round(f * max)
                        vol = v; touched++
                        audio.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, v.toInt(), 0)
                        if (muted && v > 0f) muted = false
                    }, modifier = Modifier.weight(1f))
                    Text("${(100 * vol / max).toInt()}%", color = Palette.muted, fontSize = 15.sp, modifier = Modifier.width(52.dp).padding(start = 8.dp))
                }
                val prefs = remember { com.rusty.museecho.gadget.Prefs(ctx) }
                var brightMode by remember(open) { mutableStateOf(prefs.brightnessMode) }
                var bright by remember(open) { mutableStateOf(prefs.manualBrightness.takeIf { it >= 0f } ?: 0.6f) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("☀️", fontSize = 26.sp, modifier = Modifier.padding(8.dp))
                    ChunkySlider((bright - 0.04f) / 0.96f, onChange = { f ->
                        // Picking a brightness by hand switches to manual mode.
                        bright = 0.04f + f * 0.96f; touched++
                        prefs.manualBrightness = bright
                        if (brightMode != BrightnessMode.MANUAL) {
                            brightMode = BrightnessMode.MANUAL
                            prefs.brightnessMode = brightMode
                        }
                    }, modifier = Modifier.weight(1f), colors = listOf(Palette.amber.copy(alpha = 0.7f), Palette.amber))
                    // Tapping the label cycles the three modes (same modes as Setup).
                    TextButton(onClick = {
                        touched++
                        brightMode = when (brightMode) {
                            BrightnessMode.SYSTEM -> BrightnessMode.MANUAL
                            BrightnessMode.MANUAL -> BrightnessMode.APP_AUTO
                            BrightnessMode.APP_AUTO -> BrightnessMode.SYSTEM
                        }
                        prefs.brightnessMode = brightMode
                    }) {
                        Text(when (brightMode) {
                            BrightnessMode.SYSTEM -> "システム"
                            BrightnessMode.MANUAL -> "手動"
                            BrightnessMode.APP_AUTO -> "自動"
                        }, color = if (brightMode == BrightnessMode.MANUAL) Palette.muted else Palette.teal, fontSize = 15.sp)
                    }
                }
            }
        }
    }
}

/** Shown while touches are locked for wiping the screen, with the seconds left. */
@Composable
private fun CleaningOverlay() {
    val until by GadgetState.cleaningUntil.collectAsStateWhileVisible()
    var left by remember { mutableStateOf(0) }
    LaunchedEffect(until) {
        while (true) {
            left = ((until - System.currentTimeMillis() + 999) / 1000).toInt().coerceAtLeast(0)
            if (left == 0) break
            delay(250)
        }
    }
    AnimatedVisibility(left > 0, enter = fadeIn(tween(300)), exit = fadeOut(tween(400))) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.82f)), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("🧽", fontSize = 64.sp)
                Text("お掃除モード", color = Palette.ink, fontSize = 28.sp, fontWeight = FontWeight.Light)
                Text("あと $left 秒、タッチは無視されます", color = Palette.muted, fontSize = 16.sp, modifier = Modifier.padding(top = 4.dp))
            }
        }
    }
}

/** The laptop's desktop notifications as quiet chips: each fades after 20 s; tap to read it in full. */
@Composable
private fun LaptopNotes() {
    val notes by GadgetState.laptopNotes.collectAsStateWhileVisible()
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.animateContentSize()) {
        notes.forEach { n ->
            androidx.compose.runtime.key(n.id) {
                LaunchedEffect(n.id) {
                    delay((n.atMs + 20_000 - System.currentTimeMillis()).coerceAtLeast(0))
                    GadgetState.dismissLaptopNote(n.id)
                }
                val shown = remember { androidx.compose.animation.core.MutableTransitionState(false).apply { targetState = true } }
                AnimatedVisibility(shown, enter = fadeIn(tween(300)) + androidx.compose.animation.expandVertically()) {
                    Text("💻 ${n.app}: ${n.title.ifBlank { n.text }}", color = Palette.ink, fontSize = 13.sp, maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 4.dp).widthIn(max = 420.dp)
                            .glass(RoundedCornerShape(50))
                            .clickable {
                                GadgetState.dismissLaptopNote(n.id)
                                GadgetState.show(Screen.Text("💻 ${n.app}", listOf(n.title, n.text).filter { it.isNotBlank() }.joinToString("\n\n")))
                            }
                            .padding(horizontal = 12.dp, vertical = 5.dp))
                }
            }
        }
    }
}

/** A chip when the internet itself is down (Wi-Fi may still be up); the Echo answers offline meanwhile. */
@Composable
private fun InternetBanner() {
    val internet by WatchState.internet.collectAsStateWhileVisible()
    AnimatedVisibility(internet == false, enter = fadeIn() + androidx.compose.animation.expandVertically(),
        exit = fadeOut() + androidx.compose.animation.shrinkVertically()) {
        Text("📡 インターネットなし: オフラインで回答中", color = Palette.amber, fontSize = 14.sp,
            modifier = Modifier.padding(bottom = 4.dp).glass(RoundedCornerShape(50)).padding(horizontal = 14.dp, vertical = 5.dp))
    }
}

/** Starts the photo frame after the configured idle time, when nothing else is going on. */
@Composable
private fun IdleFrameWatcher(actions: UiActions) {
    LaunchedEffect(Unit) {
        while (true) {
            delay(15_000)
            val minutes = actions.frameDelayMin()
            val busy = GadgetState.talk.value != Talk.IDLE || GadgetState.speaking.value || GadgetState.ringing.value ||
                GadgetState.screen.value !is Screen.Idle || GadgetState.quiet.value
            if (busy) GadgetState.lastTouch = System.currentTimeMillis()
            if (minutes > 0 && !busy && !GadgetState.frameShowing.value &&
                System.currentTimeMillis() - GadgetState.lastTouch >= minutes * 60_000L && actions.framePhotos().isNotEmpty()
            ) {
                GadgetState.showFrame(true)
            }
        }
    }
}

/** The photo frame: a slow crossfading slideshow with the clock; any tap ends it. */
@Composable
private fun Slideshow(actions: UiActions) {
    val showing by GadgetState.frameShowing.collectAsStateWhileVisible()
    AnimatedVisibility(showing, enter = fadeIn(tween(900)), exit = fadeOut(tween(600))) { SlideshowContent(actions) }
}

/** Full-screen while a timer or alarm rings; any tap silences it. */
@Composable
private fun RingScreen(actions: UiActions) {
    val ringingNow by actions.ringing().collectAsStateWhileVisible()
    // Keep the last labels while it fades out.
    var ringing by remember { mutableStateOf(ringingNow) }
    if (ringingNow.isNotEmpty() && ringingNow != ringing) ringing = ringingNow
    AnimatedVisibility(ringingNow.isNotEmpty(), enter = fadeIn(tween(250)) + androidx.compose.animation.scaleIn(tween(250), initialScale = 1.05f),
        exit = fadeOut(tween(400))) { RingContent(ringing, actions) }
}

@Composable
private fun RingContent(ringing: List<com.rusty.museecho.integrations.Countdown>, actions: UiActions) {
    val transition = rememberInfiniteTransition(label = "ring")
    val pulse by transition.animateFloat(0.85f, 1.1f, infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "pulse")
    Box(
        Modifier.fillMaxSize().background(Brush.radialGradient(listOf(Palette.coral.copy(alpha = 0.55f), Palette.night)))
            .clickable(onClick = actions::dismissRinging),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(if (ringing.any { it.isAlarm }) "⏰" else "⏱", fontSize = 64.sp, modifier = Modifier.scale(pulse))
            Spacer(Modifier.height(8.dp))
            Text(ringing.joinToString(" · ") { it.label }, color = Palette.ink, fontSize = 34.sp,
                fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
            Spacer(Modifier.height(6.dp))
            Text("どこかをタップすると止まります", color = Palette.muted, fontSize = 16.sp)
            Spacer(Modifier.height(14.dp))
            androidx.compose.material3.Button(onClick = actions::snoozeRinging) {
                Text("5分後にもう一度", fontSize = 17.sp)
            }
        }
    }
}

@Composable
internal fun SectionTitle(text: String) {
    Text(text, color = Palette.amber, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 10.dp, bottom = 4.dp))
}

@Composable
internal fun Body(text: String, color: Color = Palette.ink) {
    Text(text, color = color, fontSize = 14.sp, lineHeight = 19.sp)
}

@Composable
internal fun Mono(text: String, color: Color = Palette.muted) {
    Text(text, color = color, fontSize = 11.sp, lineHeight = 14.sp, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, textAlign = TextAlign.Start)
}

/** A new phone joined the Wi-Fi: offer guest mode for 4 hours. Goes away by itself after 10 minutes. */
@Composable
private fun VisitorPrompt(actions: UiActions) {
    val who by GadgetState.visitorPrompt.collectAsStateWhileVisible()
    val name = who ?: return
    LaunchedEffect(name) {
        delay(10 * 60_000L)
        GadgetState.setVisitorPrompt(null)
    }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = { GadgetState.setVisitorPrompt(null) },
        title = { Text(if (name.isNotEmpty()) "$name さん、こんにちは！👋" else "お客さんです！👋") },
        text = { Text("ゲストモードを4時間オンにしますか？予定・メモ・リマインダー・ノートPCを隠します。") },
        confirmButton = {
            androidx.compose.material3.TextButton(onClick = {
                actions.setGuestMode(4)
                GadgetState.setVisitorPrompt(null)
            }) { Text("ゲストモード") }
        },
        dismissButton = { androidx.compose.material3.TextButton(onClick = { GadgetState.setVisitorPrompt(null) }) { Text("やめておく") } },
    )
}

/** The guest Wi-Fi as a QR code (phones join by scanning it), shown full screen. */
private fun showWifiQr(ctx: android.content.Context) {
    val p = com.rusty.museecho.gadget.Prefs(ctx)
    if (p.guestWifiSsid.isBlank()) return
    fun esc(v: String) = v.replace("\\", "\\\\").replace(";", "\\;").replace(",", "\\,").replace(":", "\\:").replace("\"", "\\\"")
    val content = "WIFI:T:${p.guestWifiSec};S:${esc(p.guestWifiSsid)};" + (if (p.guestWifiSec != "nopass") "P:${esc(p.guestWifiPass)};" else "") + ";"
    val size = 520
    val matrix = com.google.zxing.qrcode.QRCodeWriter().encode(content, com.google.zxing.BarcodeFormat.QR_CODE, size, size,
        mapOf(com.google.zxing.EncodeHintType.MARGIN to 2))
    val bmp = android.graphics.Bitmap.createBitmap(size, size, android.graphics.Bitmap.Config.RGB_565)
    for (x in 0 until size) for (y in 0 until size) bmp.setPixel(x, y, if (matrix[x, y]) android.graphics.Color.BLACK else android.graphics.Color.WHITE)
    GadgetState.lastTouch = System.currentTimeMillis()
    GadgetState.show(Screen.Image(bmp, "📶 スキャンで「${p.guestWifiSsid}」に接続 · タップで閉じる"))
}
