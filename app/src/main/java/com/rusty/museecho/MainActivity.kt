package com.rusty.museecho

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import com.rusty.museecho.gadget.GadgetService
import com.rusty.museecho.gadget.GadgetState
import com.rusty.museecho.gadget.WatchState
import com.rusty.museecho.gadget.Screen
import com.rusty.museecho.gadget.Talk
import com.rusty.museecho.protocol.Store
import com.rusty.museecho.ui.MuseEchoApp
import com.rusty.museecho.ui.UiActions
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private var autoLaunched = false
    private var pendingTalk = false
    private var retreatJob: Job? = null

    private val micPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted && pendingTalk) startTalking()
        else if (!granted) GadgetState.setReply("プッシュトゥトークにはマイクの許可が必要です")
        pendingTalk = false
    }

    /**
     * First-launch runtime permissions: Bluetooth (pairing), microphone
     * (voice), camera (the QR pairing scanner) and notifications. The Echo got these granted over adb; a phone
     * install has to ask, and until now nothing did — so the gadget service's
     * foreground start was refused and even saving the SDK token failed with
     * "service not started". Whatever the user answers, (re)start the service
     * afterwards: once the permissions exist, its foreground start can
     * succeed, and a service that is already running retries going foreground
     * from onStartCommand.
     */
    private val startupPermissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        ensureGadgetService()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestStartupPermissions()
        ensureGadgetService()
        autoLaunched = intent?.getBooleanExtra(EXTRA_AUTO, false) == true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        setContent {
            MuseEchoApp(actions)
        }
        watchForRetreat()
        dimDuringQuietHours()
        autoBrightness()
        // Started at boot only to bring the service up from the foreground.
        if (intent?.getBooleanExtra(EXTRA_BOOT, false) == true) moveTaskToBack(true)
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        if (intent.getBooleanExtra(EXTRA_AUTO, false)) autoLaunched = true
    }

    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        // Screen-cleaning mode: every touch is ignored until it ends.
        if (GadgetState.cleaning()) return true
        if (ev.action == android.view.MotionEvent.ACTION_DOWN) {
            if (!GadgetState.asleep.value) GadgetState.chirp(com.rusty.museecho.gadget.BlobSound.UI_TAP)
            val away = System.currentTimeMillis() - GadgetState.lastTouch
            GadgetState.lastTouch = System.currentTimeMillis()
            GadgetState.lastHuman = System.currentTimeMillis()
            GadgetState.setAlertGlow(false)
            // The first touch of the morning: a hug, the weather and what's first today.
            val hourNow = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
            val prefsM = getSharedPreferences("museecho", MODE_PRIVATE)
            val todayStr = java.time.LocalDate.now().toString()
            if (hourNow in 5..11 && !GadgetState.quiet.value && prefsM.getString("morning_hello", "") != todayStr) {
                prefsM.edit().putString("morning_hello", todayStr).apply()
                GadgetService.instance?.life?.friends?.morningHello()
            } else
            // Back after a while: the blob waves hello.
            if (away > 30 * 60_000L && !GadgetState.quiet.value) {
                GadgetState.react(com.rusty.museecho.gadget.Reaction.WAVE)
                // ...with a hello for the time of day.
                val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
                GadgetState.say(when (hour) {
                    in 5..10 -> "おはよう！☀️"
                    in 11..16 -> "おかえり！"
                    in 17..21 -> "こんばんは！🌙"
                    else -> "こんにちは！👋"
                }, 6)
            }
            // Night: a tap in a dark room gives the soft night light rather than the screen (back to sleep after 2 min).
            sleepAfterNightLight = false
            if (GadgetState.quiet.value && WatchState.roomDark.value != false) {
                GadgetState.startNightLight()
                applyImmediateBrightness(NIGHT_LIGHT_LEVEL)
            }
            // Tucked in for the night: a touch gets it up again.
            if (GadgetState.tuckedIn.value) {
                GadgetState.setTuckedIn(false)
                GadgetState.setDim(null)
            }
            // The first tap on a sleeping screen only wakes it.
            if (GadgetState.asleep.value) {
                GadgetState.setAsleep(false)
                applyImmediateBrightness(if (GadgetState.nightLight.value) NIGHT_LIGHT_LEVEL else 0.05f)
                return true
            }
            // The photo frame handles its own touches (a tap ends it, press and hold for favourite / hide).
        }
        // A tap anywhere cuts Muse off mid-sentence.
        if (ev.action == android.view.MotionEvent.ACTION_DOWN && GadgetState.speaking.value) {
            GadgetService.instance?.stopSpeaking()
            return true
        }
        return super.dispatchTouchEvent(ev)
    }

    override fun onResume() {
        super.onResume()
        // The system may have killed the service while this activity stayed
        // on screen (the Echo is memory-tight): bring it back.
        ensureGadgetService()
        visible = true
        current = java.lang.ref.WeakReference(this)
        // Remembered across a crash: if the process dies while this is on screen, the service reopens it.
        getSharedPreferences("museecho", MODE_PRIVATE).edit().putBoolean("ui_in_front", true).commit()
    }

    override fun onPause() {
        visible = false
        getSharedPreferences("museecho", MODE_PRIVATE).edit().putBoolean("ui_in_front", false).apply()
        super.onPause()
    }

    /**
     * When Muse pulled this app to the front (over whatever was on screen),
     * step back once the screen has been idle for a while.
     */
    private fun watchForRetreat() {
        lifecycleScope.launch {
            combine(GadgetState.screen, GadgetState.talk, GadgetState.reply) { screen, talk, reply ->
                // The reply is part of the key so a fresh reply restarts the countdown.
                (screen is Screen.Idle && (talk == Talk.IDLE || talk == Talk.REPLIED || talk == Talk.ERROR)) to reply
            }.collectLatest { (idle, _) ->
                if (!idle || !autoLaunched) return@collectLatest
                delay(RETREAT_AFTER_MS)
                autoLaunched = false
                moveTaskToBack(true)
            }
        }
    }

    /**
     * Overnight: dim this window when idle, and after the configured idle
     * minutes switch the backlight off entirely (the screen stays awake, so a
     * tap still lands). Anything happening on screen lights it again.
     */
    private fun dimDuringQuietHours() {
        lifecycleScope.launch {
            while (true) {
                val quiet = GadgetState.quiet.value
                val calm = GadgetState.screen.value is Screen.Idle && !GadgetState.ringing.value &&
                    (GadgetState.talk.value == Talk.IDLE || GadgetState.talk.value == Talk.REPLIED) &&
                    !GadgetState.speaking.value && !GadgetState.frameShowing.value
                val offAfter = com.rusty.museecho.gadget.Prefs(this@MainActivity).nightOffMin
                val idleMs = System.currentTimeMillis() - GadgetState.lastTouch
                val dim = GadgetState.dim.value
                // The night light's two minutes are up (with no touch since): back to sleep until the next tap.
                if (GadgetState.nightLight.value && System.currentTimeMillis() - GadgetState.nightLightStart >= GadgetState.NIGHT_LIGHT_MS) {
                    GadgetState.endNightLight()
                    if (quiet) sleepAfterNightLight = true
                }
                // Asleep overnight after a while, or after saying goodnight once the fade has finished.
                val asleep = (quiet && calm && offAfter > 0 && idleMs >= offAfter * 60_000L) ||
                    (quiet && sleepAfterNightLight) ||
                    (GadgetState.tuckedIn.value && dim != null && dim <= com.rusty.museecho.gadget.GadgetService.GOODNIGHT_DIM)
                if (asleep != GadgetState.asleep.value) GadgetState.setAsleep(asleep)
                // Overrides win; otherwise the auto-brightness ticker below follows the room.
                brightnessOverride = when {
                    // Asleep: backlight off, or the faintest glow for the night screensaver.
                    asleep -> if (GadgetState.nightScene.value == "BLACK") WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_OFF else 0.02f
                    GadgetState.nightLight.value -> NIGHT_LIGHT_LEVEL
                    dim != null -> dim
                    quiet && calm -> 0.05f
                    else -> null
                }
                applyBrightness()
                // Wake promptly when something happens; otherwise check every few seconds.
                kotlinx.coroutines.withTimeoutOrNull(5_000) {
                    combine(GadgetState.talk, GadgetState.ringing, GadgetState.screen, GadgetState.quiet, GadgetState.dim) { a, b, c, d, e -> listOf(a, b, c, d, e) }
                        .drop(1).first()
                }
            }
        }
    }

    private val NIGHT_LIGHT_LEVEL = 0.08f

    /** The night light ran out with no touch since: asleep again until the next tap. */
    @Volatile
    private var sleepAfterNightLight = false

    /** Set by the quiet-hours / goodnight logic; null means "normal", where auto brightness applies. */
    @Volatile
    private var brightnessOverride: Float? = null
    private var autoLevel = -1f

    private fun applyBrightness() {
        val p = com.rusty.museecho.gadget.Prefs(this)
        // The mode decides (see BrightnessControl): in system mode the
        // target is always BRIGHTNESS_OVERRIDE_NONE, whatever override or
        // sensor level is pending — the window follows the system.
        val target = com.rusty.museecho.gadget.BrightnessControl.target(
            p.brightnessMode, brightnessOverride, autoLevel, p.manualBrightness,
        ) ?: WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        if (abs(window.attributes.screenBrightness - target) > 0.008f) {
            window.attributes = window.attributes.apply { screenBrightness = target }
        }
    }

    /**
     * A one-off brightness level from the touch handler (the night light,
     * waking from asleep). In system mode the window must stay on the
     * system's brightness, so this re-applies the decision (which clears
     * any override to BRIGHTNESS_OVERRIDE_NONE) instead of writing [level].
     * The state transitions around it happen either way.
     */
    private fun applyImmediateBrightness(level: Float) {
        if (com.rusty.museecho.gadget.Prefs(this).brightnessMode ==
            com.rusty.museecho.gadget.BrightnessMode.SYSTEM
        ) {
            applyBrightness()
            return
        }
        window.attributes = window.attributes.apply { screenBrightness = level }
    }

    /**
     * Auto brightness from the light sensor: brightness follows the log of the room's lux
     * (people see light roughly logarithmically), eased over a couple of seconds so it never
     * jumps, and only stepping when the change is noticeable (the screen's own glow reaches
     * the sensor, so tiny wobbles are ignored). The level computed here only drives the
     * window in APP_AUTO mode — in system mode applyBrightness always follows the system —
     * but the day/night look (Palette.lift) tracks the room in every mode.
     */
    private fun autoBrightness() {
        lifecycleScope.launch {
            var smoothedLux = -1f
            while (true) {
                delay(250)
                val lux = WatchState.lux
                if (lux < 0f) {
                    if (brightnessOverride == null) applyBrightness()
                    continue
                }
                smoothedLux = if (smoothedLux < 0f) lux else smoothedLux + (lux - smoothedLux) * 0.15f
                // The day / night look: deep under ~6 lux (lamp-lit evenings read 12), airy by ~150 (daylight).
                val lift = if (!GadgetState.looks.value.dayNight) 0.5f
                    else ((kotlin.math.log10(smoothedLux + 1f) - kotlin.math.log10(6f)) / (kotlin.math.log10(150f) - kotlin.math.log10(6f))).coerceIn(0f, 1f)
                if (kotlin.math.abs(lift - com.rusty.museecho.ui.Palette.lift) > 0.05f) com.rusty.museecho.ui.Palette.lift = lift
                val target = (0.06f + 0.94f * (kotlin.math.log10(smoothedLux + 1f) / kotlin.math.log10(400f))).coerceIn(0.06f, 1f)
                autoLevel = if (autoLevel < 0f) target else autoLevel + (target - autoLevel) * 0.12f
                if (brightnessOverride == null) applyBrightness()
            }
        }
    }

    /**
     * The single ensure-service path: (re)start the gadget service through
     * the same foreground-service route used at launch. Safe to call when
     * the service is already running — the start command is simply
     * delivered again, and a running service retries going foreground from
     * onStartCommand. Called from onCreate and onResume: on the
     * memory-tight Echo the system can kill the service while this
     * activity lives on, and without a nudge nothing would bring it back
     * until the activity is recreated.
     */
    private fun ensureGadgetService() {
        // Round-4 lightweighting: why the service is being started
        // rides along — a boot start defers the heavy init a
        // user-initiated start does eagerly.
        val entry = if (intent?.getBooleanExtra(EXTRA_BOOT, false) == true) {
            runCatching {
                com.rusty.museecho.gadget.PreloadTiming.Entry.valueOf(
                    intent?.getStringExtra(EXTRA_ENTRY) ?: "",
                )
            }.getOrDefault(com.rusty.museecho.gadget.PreloadTiming.Entry.BOOT)
        } else {
            com.rusty.museecho.gadget.PreloadTiming.Entry.UI
        }
        runCatching { GadgetService.start(this, entry = entry) }
            .onFailure { GadgetState.log("サービスを開始できませんでした: ${it.message}") }
    }

    /** Runtime permissions the gadget still needs; empty when all are granted. */
    private fun missingStartupPermissions(): Array<String> {
        val wanted = mutableListOf(
            Manifest.permission.RECORD_AUDIO,
            // The QR pairing scanner's camera, asked here with all the
            // others at first launch — not lazily when the dialog opens.
            Manifest.permission.CAMERA,
            // The shared model folder (round-5 lightweighting, see
            // SharedModels): asked with all the others at first
            // launch so the model download can write the one shared
            // copy. On Android 11+ this legacy permission is a no-op
            // grant-wise; the shared folder then depends on the
            // all-files-access state, and the app falls back to its
            // private copy where it can't write (see SharedModels).
            Manifest.permission.WRITE_EXTERNAL_STORAGE,
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            wanted += Manifest.permission.BLUETOOTH_SCAN
            wanted += Manifest.permission.BLUETOOTH_ADVERTISE
            wanted += Manifest.permission.BLUETOOTH_CONNECT
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            wanted += Manifest.permission.POST_NOTIFICATIONS
        }
        return wanted.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }.toTypedArray()
    }

    private fun requestStartupPermissions() {
        val missing = missingStartupPermissions()
        if (missing.isNotEmpty()) runCatching { startupPermissions.launch(missing) }
    }

    private fun startTalking() {
        GadgetService.instance?.startTalking()
    }

    private fun stopTalking() {
        GadgetService.instance?.stopTalking()
    }

    private val actions = object : UiActions {
        override fun toggleTalk() {
            if (GadgetState.talk.value == Talk.LISTENING) {
                stopTalking()
                return
            }
            if (ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.RECORD_AUDIO)
                == PackageManager.PERMISSION_GRANTED
            ) {
                startTalking()
            } else {
                pendingTalk = true
                micPermission.launch(Manifest.permission.RECORD_AUDIO)
            }
        }

        override fun sendText(text: String) {
            GadgetService.instance?.talk(text, null)
        }

        override fun micLevel(): Float = GadgetService.instance?.micLevel() ?: 0f

        override fun brightnessLevel(): Int? {
            val p = com.rusty.museecho.gadget.Prefs(this@MainActivity)
            return if (p.brightnessMode != com.rusty.museecho.gadget.BrightnessMode.MANUAL || p.manualBrightness < 0f) null
            else Math.round(p.manualBrightness * 100)
        }

        override fun cycleBrightness(): Int {
            val p = com.rusty.museecho.gadget.Prefs(this@MainActivity)
            val next = com.rusty.museecho.gadget.BrightnessSteps.next(brightnessLevel())
            // The same Prefs the swipe-down panel writes; applyBrightness()
            // picks the change up on its next pass.
            p.manualBrightness = next / 100f
            p.brightnessMode = com.rusty.museecho.gadget.BrightnessMode.MANUAL
            return next
        }

        override fun dismissScreen() = GadgetState.show(Screen.Idle)

        override fun clearCaptions() {
            GadgetService.instance?.stopSpeaking()
            GadgetState.setHeard("")
            GadgetState.setReply("")
            GadgetState.setTalk(Talk.IDLE)
        }

        override fun pair() = GadgetService.start(this@MainActivity, GadgetService.ACTION_PAIR)
        override fun cancelPair() = GadgetService.start(this@MainActivity, GadgetService.ACTION_STOP_PAIR)
        override fun reconnect() = GadgetService.start(this@MainActivity, GadgetService.ACTION_RECONNECT)
        override fun unpair() {
            val svc = GadgetService.instance
            if (svc != null) {
                svc.unpair()
            } else {
                // The service isn't up: clear the same pairing files directly
                // and restart, so the app comes up on the setup flow.
                val store = Store(filesDir)
                store.deletePairing()
                store.deleteSdkToken()
                store.deleteIdentity()
                getSharedPreferences("museecho", android.content.Context.MODE_PRIVATE).edit()
                    .putLong("last_crash_relaunch", 0).commit()
                com.rusty.museecho.gadget.ErrorLog.scheduleRelaunch(this@MainActivity)
                android.os.Process.killProcess(android.os.Process.myPid())
            }
        }

        override fun saveToken(token: String): String? =
            GadgetService.instance?.saveSdkToken(token) ?: runCatching {
                // The service isn't up (its foreground start may still be
                // waiting on the permissions asked for at launch): write the
                // token file directly and kick the service — it reads the
                // file when it starts.
                Store(filesDir).saveSdkToken(token)
                ensureGadgetService()
                null
            }.getOrElse { it.message ?: "ガジェットサービスがまだ起動していません" }

        // Token / pairing state lives in files the service reads from the
        // same dir, so it can be answered even before the service is up.
        override fun hasToken(): Boolean = GadgetService.instance?.hasSdkToken()
            ?: runCatching { Store(filesDir).sdkToken() != null }.getOrDefault(false)
        override fun isPaired(): Boolean = GadgetService.instance?.isPaired()
            ?: runCatching { Store(filesDir).loadPairing() != null }.getOrDefault(false)
        override fun bleName(): String = GadgetService.instance?.identity()?.bleName ?: "MuseGadget…"
        override fun nodeId(): String = GadgetService.instance?.identity()?.nodeId ?: ""
        override fun dismissRinging() {
            GadgetService.instance?.dismissRinging()
        }

        override fun snoozeRinging() {
            GadgetService.instance?.snoozeRinging()
        }

        override fun cancelTimer(id: String) {
            GadgetService.instance?.timers?.cancel(id)
        }

        override fun cancelAllTimers() {
            val timers = GadgetService.instance?.timers ?: return
            timers.cancel("all")
            if (timers.ringing.value.isNotEmpty()) timers.dismiss()
        }

        override fun blePairingSupported(): Boolean =
            // The FEATURE_BLUETOOTH_LE flag alone is not proof: some ROMs
            // (the Echo's LineageOS build) never declare it although the
            // adapter fully supports BLE. An adapter being present is
            // enough to try — BleSetupServer's start result then decides
            // with the real failure (off, no advertiser, …).
            packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE) ||
                (getSystemService(android.bluetooth.BluetoothManager::class.java)?.adapter != null)

        override fun setMuseName(name: String) {
            if (name.isBlank()) return
            com.rusty.museecho.gadget.Prefs(this@MainActivity).museName = name
            GadgetState.setMuseName(name)
        }

        override fun laptopHost(): String = GadgetService.instance?.laptop?.host ?: com.rusty.museecho.integrations.Laptop.DEFAULT_HOST
        override fun hasLaptopToken(): Boolean = GadgetService.instance?.laptop?.configured == true
        override fun saveLaptop(host: String, token: String?) {
            val laptop = GadgetService.instance?.laptop ?: return
            if (host.isNotBlank()) laptop.host = host
            if (token != null) laptop.token = token
        }

        private val none = kotlinx.coroutines.flow.MutableStateFlow<List<com.rusty.museecho.integrations.Countdown>>(emptyList())
        override fun timers() = GadgetService.instance?.timers?.items ?: none
        override fun ringing() = GadgetService.instance?.timers?.ringing ?: none

        override fun showImage(bitmap: android.graphics.Bitmap) = GadgetState.show(Screen.Image(bitmap, ""))
        override fun setMicOff(off: Boolean) {
            GadgetService.instance?.setMicOff(off)
        }

        override fun findPhone() {
            GadgetService.instance?.let { s -> lifecycleScope.launch { s.findPhone() } }
        }

        override fun speakTodaySchedule() {
            GadgetService.instance?.speakTodaySchedule()
        }

        private val emptyNote = kotlinx.coroutines.flow.MutableStateFlow(com.rusty.museecho.integrations.PinnedNote())
        private val emptyGlance = kotlinx.coroutines.flow.MutableStateFlow(com.rusty.museecho.integrations.GlanceLine())
        private val emptyHistory = kotlinx.coroutines.flow.MutableStateFlow(emptyList<com.rusty.museecho.integrations.Exchange>())
        override fun notes() = GadgetService.instance?.notes?.value ?: emptyNote
        override fun removeNote(item: String) {
            GadgetService.instance?.notes?.remove(listOf(item))
        }

        override fun glance() = GadgetService.instance?.glance?.value ?: emptyGlance
        override fun history() = GadgetService.instance?.history?.value ?: emptyHistory
        override fun togglePlayback() {
            GadgetService.instance?.togglePlayback()
        }

        override fun stopPlayback() {
            GadgetService.instance?.stopPlayback()
        }

        override fun saveWeatherLocation(lat: Double, lon: Double) {
            val prefs = com.rusty.museecho.gadget.Prefs(this@MainActivity)
            prefs.weatherLat = lat
            prefs.weatherLon = lon
            GadgetService.instance?.reloadWeather()
        }

        override suspend fun homelab() = GadgetService.instance?.hub?.homelab()

        override fun ask(prompt: String, label: String) {
            GadgetService.instance?.talk(prompt, null, label = label)
        }

        override suspend fun backupNow(): String? = GadgetService.instance?.chores?.backupNow() ?: "サービスが動いていません"

        override fun restoreBackup(onResult: (String) -> Unit) {
            GadgetService.instance?.restoreFromBackup(onResult) ?: onResult("サービスが動いていません")
        }

        override fun lastBackupMs() = GadgetService.instance?.chores?.lastBackupMs() ?: 0L

        override suspend fun syncPhotosNow() = GadgetService.instance?.chores?.syncPhotos() ?: 0

        override fun laptopMedia(command: String, intArg: Int) {
            GadgetService.instance?.laptopMedia(command, intArg)
        }

        override suspend fun forecast() = GadgetService.instance?.fetchForecast()

        override fun tvAvailable() = GadgetService.instance?.tvAvailable() == true
        override suspend fun tvKey(key: String) = GadgetService.instance?.tvKey(key) ?: false
        override suspend fun tvApps() = GadgetService.instance?.tvApps().orEmpty()
        override suspend fun tvLaunch(id: String) = GadgetService.instance?.tvLaunch(id) ?: false
        override fun laptopAvailable() = GadgetService.instance?.laptop?.configured == true
        override suspend fun laptopShortcuts() = GadgetService.instance?.laptopShortcuts().orEmpty()
        override suspend fun laptopShortcut(key: String) = GadgetService.instance?.laptopShortcut(key) ?: "✗ 動いていません"
        override suspend fun restartContainer(name: String) =
            GadgetService.instance?.hub?.restartContainer(name) ?: (false to "サービスが動いていません")

        override fun albumFile(shot: com.rusty.museecho.gadget.AlbumShot) =
            GadgetService.instance?.life?.album?.file(shot)?.takeIf { it.isFile }

        override suspend fun spotifySearch(q: String) =
            GadgetService.instance?.laptop?.spotifySearch(q) ?: (emptyList<com.rusty.museecho.integrations.SpotifyItem>() to "サービスが動いていません")
        override suspend fun spotifyQueue() = GadgetService.instance?.laptop?.spotifyQueue()
        override suspend fun spotify(uri: String, queue: Boolean) =
            GadgetService.instance?.laptop?.spotify(uri, queue) ?: (false to "サービスが動いていません")
        override suspend fun spotifyImage(url: String) = GadgetService.instance?.laptop?.image(url)

        override fun canSendToLaptop() = GadgetService.instance?.laptop?.configured == true

        override fun sendToLaptop(text: String, onResult: (Boolean) -> Unit) {
            val svc = GadgetService.instance ?: return onResult(false)
            lifecycleScope.launch { onResult(svc.sendToLaptop(text)) }
        }

        override fun addTimer(ms: Long): String? = GadgetService.instance?.addTimerByTouch(ms) ?: "サービスが動いていません"

        override fun addAlarm(time: String, days: List<String>): String? =
            GadgetService.instance?.addAlarmByTouch(time, days) ?: "サービスが動いていません"

        override fun setGuestMode(hours: Int) {
            GadgetService.instance?.setGuestMode(hours)
        }

        override fun pinToHomeScreen(): String {
            if (!androidx.core.content.pm.ShortcutManagerCompat.isRequestPinShortcutSupported(this@MainActivity)) {
                return "ホーム画面アプリがショートカット追加に対応していません。アプリ一覧から Muse Echo を探してください。"
            }
            val info = androidx.core.content.pm.ShortcutInfoCompat.Builder(this@MainActivity, "open-museecho")
                .setShortLabel("Muse Echo")
                .setIcon(androidx.core.graphics.drawable.IconCompat.createWithResource(this@MainActivity, R.mipmap.ic_launcher))
                .setIntent(android.content.Intent(this@MainActivity, MainActivity::class.java).setAction(android.content.Intent.ACTION_MAIN))
                .build()
            androidx.core.content.pm.ShortcutManagerCompat.requestPinShortcut(this@MainActivity, info, null)
            return "ホーム画面に Muse Echo の追加をお願いしました。そちらで確認してください。"
        }

        private val emptyAgenda = kotlinx.coroutines.flow.MutableStateFlow(com.rusty.museecho.integrations.AgendaDay())
        override fun agenda() = GadgetService.instance?.agenda?.value ?: emptyAgenda
        override fun installUpdate(onResult: (String) -> Unit) {
            GadgetService.instance?.installUpdate { m -> runOnUiThread { onResult(m) } } ?: onResult("動いていません")
        }

        override suspend fun checkForUpdate() = GadgetService.instance?.checkForUpdate() ?: "動いていません"
        override fun hubHost() = GadgetService.instance?.hub?.host ?: com.rusty.museecho.integrations.Hub.DEFAULT_HOST
        override fun setHubHost(host: String) {
            GadgetService.instance?.hub?.host = host
        }

        private val emptyActions = kotlinx.coroutines.flow.MutableStateFlow(com.rusty.museecho.integrations.QuickActions.DEFAULTS)
        override fun quickActions() = GadgetState.quickNow

        override fun allDayQuickActions() = GadgetService.instance?.quickActions?.value?.value.orEmpty()
        override fun runQuickAction(a: com.rusty.museecho.integrations.QuickAction) {
            GadgetService.instance?.quickActionReaction(a.label)
            GadgetService.instance?.talk(a.prompt, null, label = a.label)
        }

        override fun saveQuickActions(list: List<com.rusty.museecho.integrations.QuickAction>) {
            GadgetService.instance?.quickActions?.set(list)
        }

        override fun framePhotos(): List<java.io.File> = GadgetService.instance?.frame?.photos().orEmpty()
        override fun frameDelayMin() = com.rusty.museecho.gadget.Prefs(this@MainActivity).frameDelayMin
        override fun setFrameDelayMin(min: Int) {
            com.rusty.museecho.gadget.Prefs(this@MainActivity).frameDelayMin = min
        }

        override fun wakeSensitivity() = com.rusty.museecho.gadget.Prefs(this@MainActivity).wakeSensitivity
        override fun setWakeSensitivity(s: com.rusty.museecho.gadget.WakeWord.Sensitivity) {
            GadgetService.instance?.setWakeSensitivity(s)
        }

        override fun refreshQuiet() {
            GadgetService.instance?.refreshQuiet()
        }

        override fun wakeWordEnabled(): Boolean = com.rusty.museecho.gadget.Prefs(this@MainActivity).wakeWordEnabled
        override fun wakePhrase(): String = com.rusty.museecho.gadget.Prefs(this@MainActivity).wakePhrase
        override fun wakeModelPresent(): Boolean =
            GadgetService.instance?.wakeModelPresent() ?: com.rusty.museecho.gadget.WakeModel.present(this@MainActivity)

        override fun stopSpeaking() {
            GadgetService.instance?.stopSpeaking()
        }

        override fun senseVoiceModelPresent(): Boolean =
            GadgetService.instance?.senseVoiceModelPresent()
                ?: com.rusty.museecho.gadget.SenseVoiceModel.present(this@MainActivity)

        override suspend fun downloadSenseVoiceModel(
            control: com.rusty.museecho.gadget.DownloadControl,
            onProgress: (Int) -> Unit,
            onDetail: (String) -> Unit,
        ): String? {
            // Same notification mirroring as the wake-model download.
            // On success the service preloads the recogniser (below).
            val label = "音声の文字起こしモデル"
            var lastPct = 0
            var lastDetail: String? = null
            val problem = com.rusty.museecho.gadget.SenseVoiceModel.download(
                applicationContext, control,
                onProgress = { p ->
                    lastPct = p
                    com.rusty.museecho.gadget.DownloadNotify.progress(applicationContext, label, p, lastDetail)
                    onProgress(p)
                },
                onDetail = { d ->
                    lastDetail = d
                    com.rusty.museecho.gadget.DownloadNotify.progress(applicationContext, label, lastPct, d)
                    onDetail(d)
                },
            )
            when {
                problem == null -> com.rusty.museecho.gadget.DownloadNotify.finished(applicationContext, label, ok = true)
                problem == com.rusty.museecho.gadget.DownloadControl.CANCELLED_MESSAGE ->
                    com.rusty.museecho.gadget.DownloadNotify.clear(applicationContext)
                else -> com.rusty.museecho.gadget.DownloadNotify.finished(applicationContext, label, ok = false)
            }
            // A finished download leaves a ready recogniser behind, so
            // the first note after it doesn't pay the model load.
            if (problem == null) GadgetService.instance?.preloadSenseVoice()
            return problem
        }

        override fun skipSentence() {
            GadgetService.instance?.skipSentence()
        }

        override suspend fun downloadWakeModel(
            control: com.rusty.museecho.gadget.DownloadControl,
            onProgress: (Int) -> Unit,
            onDetail: (String) -> Unit,
        ): String? {
            // Mirror the progress into a notification, so the user can
            // leave the settings screen while the model comes down.
            val label = "ウェイクワードのモデル"
            var lastPct = 0
            var lastDetail: String? = null
            val problem = com.rusty.museecho.gadget.WakeModel.download(
                applicationContext, control,
                onProgress = { p ->
                    lastPct = p
                    com.rusty.museecho.gadget.DownloadNotify.progress(applicationContext, label, p, lastDetail)
                    onProgress(p)
                },
                onDetail = { d ->
                    lastDetail = d
                    com.rusty.museecho.gadget.DownloadNotify.progress(applicationContext, label, lastPct, d)
                    onDetail(d)
                },
            )
            when {
                problem == null -> com.rusty.museecho.gadget.DownloadNotify.finished(applicationContext, label, ok = true)
                problem == com.rusty.museecho.gadget.DownloadControl.CANCELLED_MESSAGE ->
                    com.rusty.museecho.gadget.DownloadNotify.clear(applicationContext)
                else -> com.rusty.museecho.gadget.DownloadNotify.finished(applicationContext, label, ok = false)
            }
            // Prove the fresh model loads and recognises, tell the user,
            // then (re)start the listener on it.
            if (problem == null) GadgetService.instance?.onWakeModelDownloaded()
            return problem
        }

        override fun systemJapaneseAvailable(): Boolean =
            GadgetService.instance?.speakerJapanese() ?: false

        override fun ttsVoices(): List<Pair<String, String>> = GadgetService.instance?.speakerVoices().orEmpty()

        override fun applyTtsVoice() {
            GadgetService.instance?.applySpeakerVoice()
        }

        override fun testSpeak(): String? {
            val service = GadgetService.instance
            if (service == null) {
                // The system stopped the service while the UI stayed open:
                // start it again instead of leaving a dead end, and ask for
                // one more tap once it is up.
                ensureGadgetService()
                return "サービスを起動しました。少し待ってもう一度押してください。"
            }
            return service.testSpeak()
        }

        override suspend fun backupModels(treeUri: String): String? =
            com.rusty.museecho.gadget.ModelBackup.backup(applicationContext, android.net.Uri.parse(treeUri))

        override suspend fun restoreModels(treeUri: String): String? {
            val problem = com.rusty.museecho.gadget.ModelBackup.restore(
                applicationContext, android.net.Uri.parse(treeUri))
            if (problem == null) {
                // Point the listener at the restored model.
                GadgetService.instance?.applyWakeWord()
            }
            return problem
        }

        override fun pairingStateFiles(): List<String> =
            com.rusty.museecho.gadget.PairingExport.stateFiles(applicationContext.filesDir).map { it.name }

        override suspend fun exportPairing(treeUri: String): Pair<List<String>, String?> =
            com.rusty.museecho.gadget.PairingExport.export(
                applicationContext, android.net.Uri.parse(treeUri))

        override fun resetSettings(onResult: (String) -> Unit) {
            GadgetService.instance?.resetSettings(onResult) ?: onResult("サービスが動いていません")
        }

        override fun restartApp() {
            // The same relaunch sequence as a settings reset / restore: clear
            // the crash-relaunch guard so the reopen isn't suppressed, then
            // schedule the reopen and die.
            getSharedPreferences("museecho", android.content.Context.MODE_PRIVATE).edit()
                .putLong("last_crash_relaunch", 0).commit()
            com.rusty.museecho.gadget.ErrorLog.scheduleRelaunch(this@MainActivity)
            android.os.Process.killProcess(android.os.Process.myPid())
        }

        override suspend fun exportBackup(): String? = GadgetService.instance?.exportBackup()

        override fun importBackupFile(bundle: String, onResult: (String) -> Unit) {
            GadgetService.instance?.importBackup(bundle, onResult) ?: onResult("サービスが動いていません")
        }
        override fun wakePhrase2(): String =
            com.rusty.museecho.gadget.Prefs(this@MainActivity).wakePhrase2

        override fun setWakePhrase2(phrase: String): String? {
            com.rusty.museecho.gadget.Prefs(this@MainActivity).wakePhrase2 = phrase
            return GadgetService.instance?.applyWakeWord()
        }

        override fun wakePauseUntil(): Long =
            com.rusty.museecho.gadget.Prefs(this@MainActivity).wakePauseUntil

        override fun setWakePause(minutes: Int) {
            val svc = GadgetService.instance
            if (svc != null) {
                svc.setWakePause(minutes)
            } else {
                // Service isn't up: just store the deadline; its applyWakeWord
                // honours it when it next runs.
                val prefs = com.rusty.museecho.gadget.Prefs(this@MainActivity)
                prefs.wakePauseUntil =
                    com.rusty.museecho.gadget.WakePause.untilFrom(System.currentTimeMillis(), minutes)
            }
        }

        override fun setWakeWord(enabled: Boolean, phrase: String): String? {
            val prefs = com.rusty.museecho.gadget.Prefs(this@MainActivity)
            prefs.wakeWordEnabled = enabled
            if (phrase.isNotBlank()) prefs.wakePhrase = phrase
            if (enabled && ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED
            ) {
                micPermission.launch(Manifest.permission.RECORD_AUDIO)
            }
            return GadgetService.instance?.applyWakeWord()
        }
    }

    companion object {
        const val EXTRA_AUTO = "auto"
        const val EXTRA_BOOT = "boot"

        /** Why this launch happened (a PreloadTiming.Entry name), set by BootReceiver. */
        const val EXTRA_ENTRY = "entry"
        const val RETREAT_AFTER_MS = 60_000L

        @Volatile
        var visible = false

        @Volatile
        private var current: java.lang.ref.WeakReference<MainActivity>? = null

        /** A JPEG of what's on screen right now (for the laptop's live view), or null if the app isn't showing. */
        /** The whole window as a bitmap (null when the app isn't on screen). */
        suspend fun captureBitmap(): android.graphics.Bitmap? {
            val activity = current?.get()?.takeIf { visible } ?: return null
            return kotlinx.coroutines.suspendCancellableCoroutine { cont ->
                activity.runOnUiThread {
                    val view = activity.window.decorView
                    if (view.width <= 0 || view.height <= 0) { cont.resume(null) {}; return@runOnUiThread }
                    val bmp = android.graphics.Bitmap.createBitmap(view.width, view.height, android.graphics.Bitmap.Config.ARGB_8888)
                    android.view.PixelCopy.request(activity.window, bmp, { result ->
                        cont.resume(if (result == android.view.PixelCopy.SUCCESS) bmp else null) {}
                    }, android.os.Handler(android.os.Looper.getMainLooper()))
                }
            }
        }

        /**
         * A touch from the phone's live view, replayed in this window as if a finger did it: a tap,
         * or a swipe from (x, y) to (x2, y2). Coordinates are fractions of the screen. Only while the
         * app is showing (it can't touch anything else).
         */
        fun remoteTouch(kind: String, x: Float, y: Float, x2: Float, y2: Float) {
            val activity = current?.get()?.takeIf { visible } ?: return
            activity.runOnUiThread {
                val v = activity.window.decorView
                val w = v.width.toFloat(); val h = v.height.toFloat()
                if (w <= 0f || h <= 0f) return@runOnUiThread
                val start = android.os.SystemClock.uptimeMillis()
                fun ev(action: Int, t: Long, fx: Float, fy: Float) {
                    val e = android.view.MotionEvent.obtain(start, t, action, fx * w, fy * h, 0)
                    e.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
                    activity.dispatchTouchEvent(e)
                    e.recycle()
                }
                ev(android.view.MotionEvent.ACTION_DOWN, start, x, y)
                if (kind == "swipe") {
                    // A quick, smooth drag (so pagers see a fling).
                    val steps = 10
                    for (i in 1..steps) {
                        val p = i / steps.toFloat()
                        val at = start + i * 22L
                        v.postDelayed({ ev(android.view.MotionEvent.ACTION_MOVE, at, x + (x2 - x) * p, y + (y2 - y) * p) }, i * 22L)
                    }
                    v.postDelayed({ ev(android.view.MotionEvent.ACTION_UP, start + steps * 22L + 10, x2, y2) }, steps * 22L + 10)
                } else {
                    v.postDelayed({ ev(android.view.MotionEvent.ACTION_UP, start + 70, x, y) }, 70)
                }
            }
        }

        /** Text typed on the phone, typed here into whatever field has focus (as key presses); Enter after it if asked. */
        fun remoteType(text: String, enter: Boolean) {
            val activity = current?.get()?.takeIf { visible } ?: return
            activity.runOnUiThread {
                val map = android.view.KeyCharacterMap.load(android.view.KeyCharacterMap.VIRTUAL_KEYBOARD)
                map.getEvents(text.take(300).toCharArray())?.forEach { activity.dispatchKeyEvent(it) }
                if (enter) {
                    activity.dispatchKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_ENTER))
                    activity.dispatchKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_ENTER))
                }
            }
        }

        suspend fun capture(): ByteArray? {
            val activity = current?.get()?.takeIf { visible } ?: return null
            return kotlinx.coroutines.suspendCancellableCoroutine { cont ->
                activity.runOnUiThread {
                    val view = activity.window.decorView
                    if (view.width <= 0 || view.height <= 0) { cont.resume(null) {}; return@runOnUiThread }
                    val bmp = android.graphics.Bitmap.createBitmap(view.width, view.height, android.graphics.Bitmap.Config.ARGB_8888)
                    android.view.PixelCopy.request(activity.window, bmp, { result ->
                        val jpeg = if (result == android.view.PixelCopy.SUCCESS) {
                            java.io.ByteArrayOutputStream().also { out ->
                                android.graphics.Bitmap.createScaledBitmap(bmp, view.width * 2 / 3, view.height * 2 / 3, true)
                                    .compress(android.graphics.Bitmap.CompressFormat.JPEG, 72, out)
                            }.toByteArray()
                        } else null
                        cont.resume(jpeg) {}
                    }, android.os.Handler(android.os.Looper.getMainLooper()))
                }
            }
        }
    }
}
