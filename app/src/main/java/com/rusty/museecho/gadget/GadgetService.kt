package com.rusty.museecho.gadget

import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import com.rusty.museecho.BuildConfig
import com.rusty.museecho.MainActivity
import com.rusty.museecho.R
import com.rusty.museecho.ble.BleSetupServer
import com.rusty.museecho.protocol.ChatFeed
import com.rusty.museecho.protocol.Identity
import com.rusty.museecho.protocol.MuseApi
import com.rusty.museecho.protocol.OkHttpWsConnector
import com.rusty.museecho.protocol.PairingRecord
import com.rusty.museecho.protocol.PairingSession
import com.rusty.museecho.protocol.SetupController
import com.rusty.museecho.protocol.Store
import java.net.InetSocketAddress
import java.net.Socket
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Keeps the Echo Show connected to Muse as a gadget, in the background, from
 * boot. Also owns the BLE pairing window and push-to-talk turns, so the
 * activity is just a view onto [GadgetState].
 */
class GadgetService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var store: Store
    private lateinit var identity: Identity
    private lateinit var api: MuseApi
    private lateinit var runner: GadgetRunner
    private lateinit var commands: EchoCommands
    private lateinit var speaker: Speaker
    private lateinit var chat: ChatClient
    private var runnerJob: Job? = null
    private var pairingJob: Job? = null
    private var ble: BleSetupServer? = null
    private var setup: SetupController? = null
    private var turnJob: Job? = null

    /** The running on-device transcription of the previous turn, if any (see sendVoiceTurn). */
    private var transcribeJob: kotlinx.coroutines.Job? = null

    /**
     * The current note's streaming transcription session (round-3
     * lightweighting, see [StreamSession]): opened when a note that
     * will be transcribed starts recording, fed the note's sealed
     * head segments while recording continues, and finished with the
     * tail when recording stops. Null for notes that go as audio.
     */
    private var noteStream: StreamSession? = null

    /**
     * The current note's short-note gate (round-6 lightweighting,
     * see [ShortNoteGate]): sealed segments buffer here first, and
     * [noteStream] opens only when the note proves long. A short
     * note never opens a stream and is decoded one-shot at stop.
     */
    private var noteGate: ShortNoteGate? = null

    /** Screen on/off watcher: while the display is off, UI-bound state updates pause (see GadgetState). */
    private var screenReceiver: android.content.BroadcastReceiver? = null
    lateinit var timers: com.rusty.museecho.integrations.Timers
        private set
    lateinit var laptop: com.rusty.museecho.integrations.Laptop
        private set
    lateinit var roku: com.rusty.museecho.integrations.Roku
        private set
    private val recorder = VoiceRecorder(
        onLevel = { level -> GadgetState.pushMicLevel(level) },
        preferredSource = { Prefs(this).micSource.takeIf { it >= 0 } },
        onWorkingSource = { src -> Prefs(this).micSource = src },
        log = GadgetState::log,
    )

    /**
     * The device's thermal status (PowerManager's scale, see
     * [ThermalPolicy]), kept current by [watchThermalForStreamBatch];
     * read by the recorder's stream-batch provider (round-9
     * lightweighting, see [StreamBatchPolicy]).
     */
    @Volatile
    private var thermalStatus: Int = ThermalPolicy.STATUS_NONE

    /**
     * True while the app is under critical memory pressure (set from
     * [onTrimMemory] at [MemoryStages.STAGE_ALL] or deeper, cleared
     * by a lighter level); read by the stream-batch provider.
     */
    @Volatile
    private var memoryCritical = false
    private val imageHttp = SharedHttp.client(callSeconds = 30)
    lateinit var errors: ErrorLog
        private set
    /** Throttles the error cue sound (see [ErrorCue]). */
    private val errorCue = ErrorCue()

    /** The cue beeps' shared tone generators (round-9 lightweighting, see [CueTones]). */
    private val cueTones = CueTones()

    /** One thinking cue per wait, however many paths ask (see [ThinkingCueGate]). */
    private val thinkingCueGate = ThinkingCueGate()
    lateinit var notes: com.rusty.museecho.integrations.Notes
        private set
    lateinit var history: com.rusty.museecho.integrations.History
        private set
    lateinit var glance: com.rusty.museecho.integrations.Glance
        private set
    lateinit var frame: com.rusty.museecho.integrations.PhotoFrame
        private set
    lateinit var agenda: com.rusty.museecho.integrations.Agenda
        private set
    private lateinit var specialDays: com.rusty.museecho.integrations.SpecialDays
    private lateinit var reminders: com.rusty.museecho.integrations.Reminders
    private lateinit var assignments: com.rusty.museecho.integrations.Assignments
    // The weather clients ride the shared HTTP disk cache
    // (round-7 lightweighting, see SharedHttp.cachedClient); they
    // are built lazily so the cache directory — installed in
    // onCreate — is in place before the clients derive from it.
    private val weatherAlerts by lazy {
        com.rusty.museecho.integrations.WeatherAlerts(SharedHttp.cachedClient(callSeconds = 20))
    }
    lateinit var quickActions: com.rusty.museecho.integrations.QuickActions
        private set
    lateinit var quickSets: com.rusty.museecho.integrations.QuickActionTimes
        private set
    lateinit var routines: com.rusty.museecho.integrations.Routines
        private set
    private val weather by lazy {
        com.rusty.museecho.integrations.Weather(SharedHttp.cachedClient(callSeconds = 15))
    }
    lateinit var hub: com.rusty.museecho.integrations.Hub
        private set

    private val startedAt = System.currentTimeMillis()
    private var disconnectedSince = 0L
    private lateinit var wakeWord: WakeWord
    lateinit var life: BlobLife
    private var chime: android.media.Ringtone? = null

    /** Why this process's service was started (round-4 lightweighting). */
    private var startEntry: PreloadTiming.Entry = PreloadTiming.Entry.OTHER

    /** When the SenseVoice preload was first deferred, for the [PreloadTiming] cap. */
    @Volatile
    private var preloadDeferredSince = 0L

    /** A preload is owed once conditions (charging / screen off) allow it. */
    @Volatile
    private var preloadPending = false

    /**
     * The wake listener's last second of audio, captured at a wake
     * (round-4 lightweighting): prepended to the note's AUDIO send
     * paths only — see sendVoiceTurn for why the transcribed path
     * never sees it.
     */
    @Volatile
    private var pendingPreRoll: ByteArray? = null

    /**
     * Fires when the wake-word model has finished loading
     * (round-8 lightweighting): the SenseVoice preload waits on
     * it, so the two models' expansions never overlap at startup
     * (see [preloadSenseVoice]).
     */
    private val wakeModelReady = java.util.concurrent.CountDownLatch(1)

    /** The notification's current visible text; re-posts happen only on change. */
    @Volatile
    private var lastNotificationText: String? = null

    private var powerReceiver: android.content.BroadcastReceiver? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        startEntry = pendingEntry
        // Go foreground FIRST, before the long init below: the service is
        // started with startForegroundService(), and Android kills the
        // process if startForeground() is not called within a few seconds.
        // On a slow device (Echo Show 5: MT8163, 1 GB RAM) the first-run
        // init underneath can take longer than that window, which made the
        // app close immediately at every launch. startInForeground() only
        // needs GadgetState defaults and the NotificationManager, so it is
        // safe here; the later call site re-posts the notification once the
        // rest of init has run, and onStartCommand still retries while
        // foregroundStarted is false.
        startInForeground()
        // The recorder's stream batch follows the device's load
        // (round-9 lightweighting, see StreamBatchPolicy): enlarged
        // while the device is hot or memory is critical.
        recorder.streamBatchFrames = { StreamBatchPolicy.batchFrames(thermalStatus, memoryCritical) }
        watchThermalForStreamBatch()
        // The shared HTTP disk cache's home (round-7 lightweighting,
        // see SharedHttp.cachedClient): installed before any cached
        // client is built (the weather clients are lazy for this).
        SharedHttp.installCacheDir(java.io.File(cacheDir, "http-cache"))
        // The shared HTTP dispatcher's per-host cap follows the
        // device class (round-10 lightweighting, see
        // SharedHttp.configureForDevice / HttpConcurrency).
        SharedHttp.configureForDevice(
            runCatching {
                (getSystemService(android.app.ActivityManager::class.java) as? android.app.ActivityManager)?.isLowRamDevice
            }.getOrNull() == true,
        )
        errors = ErrorLog(java.io.File(filesDir, "errors.json")).also { it.installCrashHandler(this) }
        // Error entries carry what the user was just doing (screen / last
        // action), so a reported failure can be placed, not just read.
        ErrorLog.contextProvider = { GadgetState.contextDescription() }
        // A recorded error also makes a small sound (its own setting —
        // on by default, unlike UI sounds — and quiet hours decide, and
        // ErrorCue keeps a burst of errors to one cue a minute).
        ErrorLog.onAdded = {
            runCatching {
                val prefs = Prefs(this)
                if (errorCue.shouldPlay(System.currentTimeMillis(), prefs.errorCue, QuietHours.isQuiet(prefs))) {
                    errorChime()
                }
            }
        }
        // Housekeeping: error entries older than 30 days go once a
        // day (the housekeeping loop's prune, gated daily). The
        // startup pass that used to run here moved to stage two
        // (round-7 lightweighting, see the STAGE_TWO launch below):
        // the first frame needs the clock essentials, not a log
        // file read + parse, and the daily prune loses nothing by
        // running seconds after startup instead of inside it.
        // Stale transcription staging files from a crashed run go now
        // (round-4 lightweighting): the :stt service sweeps its own
        // cache too, but this process stages files as well.
        runCatching {
            val now = System.currentTimeMillis()
            cacheDir.listFiles()?.forEach { f ->
                if (SttFileSweep.isStagingName(f.name) &&
                    SttFileSweep.isStale(f.lastModified(), now)
                ) {
                    f.delete()
                }
            }
        }
        // Size the decoded-image cache for this device's memory
        // class (round-5 lightweighting, see ImageCachePolicy): the
        // Echo's small heap gets a small cap, a roomy phone a bigger
        // one. Before the first decode of the run. The same memory
        // class sizes the shared executor pool and the history
        // retention (round-8 lightweighting, see AppExecutorPolicy
        // and History.retentionFor).
        val memoryClassMb = runCatching {
            (getSystemService(android.app.ActivityManager::class.java) as? android.app.ActivityManager)?.memoryClass
        }.getOrNull() ?: 0
        runCatching {
            if (memoryClassMb > 0) {
                ImageCache.install(memoryClassMb)
                AppExecutors.install(memoryClassMb)
            }
        }
        // One shared per-second tick (round-5 lightweighting, see
        // SecondTick): the UI's clocks and countdown labels collect
        // it instead of each running its own timer loop. Aligned to
        // the wall-clock second so displayed times flip together.
        // While the display is off the driver suspends instead
        // (round-13 lightweighting, see TickWake): the tick's only
        // consumers are those on-screen displays, so advancing it
        // all night buys nothing — a screen-on or clock-change
        // signal wakes the driver and it catches the displays up
        // at once.
        scope.launch {
            while (true) {
                if (getSystemService(android.os.PowerManager::class.java)?.isInteractive == false) {
                    val wakeAt = TickWake.epoch.value
                    TickWake.epoch.first { it != wakeAt }
                    SecondTick.advance(System.currentTimeMillis())
                } else {
                    delay(SecondTick.delayToNextSecond(System.currentTimeMillis()))
                    SecondTick.advance(System.currentTimeMillis())
                }
            }
        }
        // The periodic backup export moves to the OS job scheduler
        // (round-4 lightweighting), so its wakeups batch with the
        // system's; housekeeping keeps a fallback for when the job
        // could not be scheduled.
        runCatching { com.rusty.museecho.integrations.ExportJob.schedule(this) }
        store = Store(filesDir)
        importDroppedFiles()
        identity = store.loadOrCreateIdentity()
        val ua = "musegadget/${BuildConfig.VERSION_NAME} (Echo Show 5; Android ${Build.VERSION.RELEASE}) museecho"
        api = MuseApi(ua, log = GadgetState::log)
        speaker = Speaker(
            this,
            { Prefs(this).ttsVoice.takeIf { v -> v.isNotBlank() } },
            { Prefs(this).ttsRateSystem },
            { Prefs(this).ttsPitch },
            { Prefs(this).ttsEngine },
            { ambientSpeechFactor() },
            { Prefs(this).ttsSentencePauseMs },
            { reason -> GadgetState.setSpeechNotice(reason) },
        )
        timers = com.rusty.museecho.integrations.Timers(java.io.File(filesDir, "timers.json"))
        laptop = com.rusty.museecho.integrations.Laptop(this)
        roku = com.rusty.museecho.integrations.Roku(this)
        importDroppedSettings()
        GadgetState.setMuseName(Prefs(this).museName)
        notes = com.rusty.museecho.integrations.Notes(java.io.File(filesDir, "notes.json"))
        history = com.rusty.museecho.integrations.History(
            java.io.File(filesDir, "history.json"),
            com.rusty.museecho.integrations.History.retentionFor(memoryClassMb),
        )
        glance = com.rusty.museecho.integrations.Glance(java.io.File(filesDir, "glance.json"))
        GadgetState.setMicOff(Prefs(this).micOff)
        WatchState.setServerPill(Prefs(this).showServerPill)
        GadgetState.setBlobEnergy(Prefs(this).blobEnergy)
        GadgetState.setClockFace(Prefs(this).clockFace)
        GadgetState.setFrameClock(Prefs(this).frameClock)
        GadgetState.setNightScene(Prefs(this).nightScene)
        GadgetState.setCaptionScale(Prefs(this).captionSize)
        GadgetState.setTheme(Prefs(this).theme)
        GadgetState.setBackground(Prefs(this).background)
        GadgetState.setDismissedAlerts(Prefs(this).dismissedAlerts)
        hub = com.rusty.museecho.integrations.Hub(this)
        agenda = com.rusty.museecho.integrations.Agenda(java.io.File(filesDir, "agenda.json"))
        GadgetState.agendaToday = {
            agenda.value.value.let { d -> if (BlobBrain.isToday(d.date, java.time.LocalDate.now())) d.items else emptyList() }
        }
        specialDays = com.rusty.museecho.integrations.SpecialDays(java.io.File(filesDir, "countdowns.json"))
        reminders = com.rusty.museecho.integrations.Reminders(java.io.File(filesDir, "reminders.json"))
        assignments = com.rusty.museecho.integrations.Assignments(java.io.File(filesDir, "assignments.json"))
        frame = com.rusty.museecho.integrations.PhotoFrame(
            java.io.File(getExternalFilesDir(null), "frame"), cacheDir = cacheDir)
        quickActions = com.rusty.museecho.integrations.QuickActions(java.io.File(filesDir, "quick_actions.json"))
        quickSets = com.rusty.museecho.integrations.QuickActionTimes(java.io.File(filesDir, "quick_action_sets.json"))
        routines = com.rusty.museecho.integrations.Routines(java.io.File(filesDir, "routines.json"))
        DayLog.init(java.io.File(filesDir, "daylog.json"))
        GadgetState.setPages(Prefs(this).pageOrder, Prefs(this).pagesHidden)
        GadgetState.setBlobName(Prefs(this).blobName)
        GadgetState.setStillUntil(Prefs(this).stillUntil)
        GadgetState.setRoomTheme(getSharedPreferences("museecho", MODE_PRIVATE).getString("room_theme", "") ?: "")
        Prefs(this).desktopColorsJson?.let { j ->
            runCatching {
                (kotlinx.serialization.json.Json.parseToJsonElement(j) as kotlinx.serialization.json.JsonObject)
                    .mapValues { (it.value as kotlinx.serialization.json.JsonPrimitive).content }
            }.getOrNull()?.let(GadgetState::setDesktopColors)
        }
        GadgetState.setDesktopWallpaper(java.io.File(filesDir, DESKTOP_WALLPAPER))
        // The wake listener starts HERE, early (round-4
        // lightweighting): WakeWord.start loads the Vosk model on
        // the listener's own thread, so constructing and applying it
        // now lets the model load run in parallel with the command
        // plumbing below instead of queueing behind all of it. The
        // listener only touches GadgetState, Prefs and the recorder,
        // all of which are ready at this point.
        wakeWord = WakeWord(
            // The shared model folder when it holds the model
            // (round-5 lightweighting, see SharedModels): one copy
            // of the wake model serves both apps.
            modelDir = WakeModel.dir(this),
            onWake = { scope.launch { onWake() } },
            log = GadgetState::log,
            onStopWord = { scope.launch { onStopWord() } },
            strict = { GadgetState.speaking.value },
            onLoud = ::onLoudNoise,
            noisy = { WatchState.tvPlaying.value || GadgetState.nowPlaying.value != null || GadgetState.laptopStatus.value?.playing == true },
            onLevel = { rms -> GadgetState.pushMicLevel(MicWaveform.normalizeRms(rms)) },
            preferredSource = { Prefs(this@GadgetService).micSource.takeIf { it >= 0 } },
            onWorkingSource = { src -> Prefs(this@GadgetService).micSource = src },
            onModelLoaded = { wakeModelReady.countDown() },
        )
        applyWakeWord()
        // While music or the TV plays, the wake grammar narrows to
        // the phrases alone (round-5 lightweighting, see WakeWord):
        // cheaper decoding per utterance, and lyrics or TV speech
        // have fewer wrong places to land. The full grammar returns
        // when playback stops.
        scope.launch {
            GadgetState.nowPlaying.collect {
                wakeWord.setPlaybackActive(it != null || WatchState.tvPlaying.value)
            }
        }
        scope.launch {
            WatchState.tvPlaying.collect {
                wakeWord.setPlaybackActive(it || GadgetState.nowPlaying.value != null)
            }
        }
        val home = HomeCommands(this, roku, timers, laptop, ::bringToFront, notes, glance, frame, quickActions,
            showFrame = {
                GadgetState.showFrame(true)
                bringToFront(force = true)
            },
            agenda = agenda, specialDays = specialDays, reminders = reminders, assignments = assignments)
        commands = EchoCommands(this, speaker, ::bringToFront, home, ::isQuietNow, { healthExtras() })
        runner = GadgetRunner(
            store = store,
            identity = identity,
            api = api,
            connector = OkHttpWsConnector(ua),
            displayName = Prefs(this).displayName,
            version = BuildConfig.VERSION_NAME,
            commands = commands.specs,
            runCommand = ::runWatched,
            onRegistered = { chat.runChat { runner.chatSession() } },
        )
        chat = ChatClient(identity.nodeId)
        scope.launch { chat.updates.collect { runCatching { onFeedUpdate(it) } } }
        startInForeground()
        runnerJob = scope.launch { runner.run() }
        scope.launch { tickTimers() }
        GadgetState.setStyle(BlobStyles.load(this))
        scope.launch { watchdog() }
        scope.launch { housekeeping() }
        scope.launch { refreshWeather() }
        // Round-4 lightweighting, two-stage startup: everything the
        // first screen and the connection need is running by now.
        // The ambient machinery — the TV/server/laptop watchers, the
        // quick-action and routine loops, the blob's life and chores,
        // the presence/desktop watchers, the journal, the frame and
        // reminder watchers — starts a beat later, in stage 2 below,
        // so launch isn't one long serial queue on a 1 GB device.
        // BlobLife and Chores are still CONSTRUCTED here (commands
        // can reference them immediately); only their start() calls
        // move to stage 2.
        life = BlobLife(this, scope, hub, ::isQuietNow, { frame.photos().size })
        chores = Chores(this, scope, hub, timers, frame, agenda, laptop, ::applySettings,
            say = { text -> if (Prefs(this).speakReplies) speaker.speak(text) },
            chime = ::softChime,
            toFront = { bringToFront(force = true) },
            isQuiet = ::isQuietNow,
        ).also {
            it.quickActionsNow = { quickActions.value.value }
            it.quickSetsNow = { quickSets.value.value }
            it.routinesNow = { routines.value.value.items }
        }
        // The blob's little sounds: its reactions, and taps from the screen.
        scope.launch { GadgetState.reaction.collect { r -> r?.let { BlobSounds.forReaction(it.reaction)?.let(::playBlobSound) } } }
        scope.launch { GadgetState.sounds.collect(::playBlobSound) }
        scope.launch { specialDays.value.collect { GadgetState.setSpecialDays(it.days) } }
        scope.launch { reminders.value.collect { GadgetState.setReminders(it) } }
        scope.launch { assignments.value.collect { GadgetState.setAssignments(it.items) } }
        GadgetState.setGuestUntil(Prefs(this).guestUntil)
        GadgetState.setLooks(Prefs(this))
        GadgetState.setGuestWifi(Prefs(this).guestWifiSsid.isNotBlank())
        GadgetState.setFrameMarks(Prefs(this).frameFavs, Prefs(this).frameHidden)
        watchVolume()
        watchLight()
        // Stage 2 (round-4 lightweighting): the deferred launches
        // from the stage split above. A boot / keep-alive start also
        // runs its model-presence check here instead of in stage 1 —
        // entry-point-aware init: nothing on the boot path needs the
        // model machinery until the user actually talks, and the
        // transcription preload itself is gated by requestPreload().
        scope.launch {
            delay(STAGE_TWO_DELAY_MS)
            scope.launch { watchTv() }
            scope.launch { watchServer() }
            scope.launch { watchMuseElsewhere() }
            scope.launch { watchLaptop() }
            scope.launch { pickQuickActions() }
            scope.launch { runRoutines() }
            scope.launch { wellnessNudges() }
            scope.launch { watchPresence() }
            scope.launch { watchDesktop() }
            runCatching { life.start() }
            scope.launch { postJournal() }
            runCatching { chores.start() }
            scope.launch { watchAlerts() }
            scope.launch { watchReminders() }
            scope.launch { watchFrame() }
            if (startEntry == PreloadTiming.Entry.BOOT || startEntry == PreloadTiming.Entry.KEEPALIVE) {
                runCatching { checkModelsAtStartup() }
            }
            // The startup error-log prune, deferred from onCreate
            // (round-7 lightweighting): stage two is where store
            // reads that no first frame waits on belong.
            runCatching { errors.pruneOld(System.currentTimeMillis()) }
            // Reclaim private model copies the shared folder has
            // superseded (round-8, see PrivateModelReclaim): a
            // background deletion of up to ~290 MB has no business
            // in stage 1 either.
            runCatching { reclaimPrivateModelCopies() }
            if (preloadPending) requestPreload()
        }
        scope.launch {
            // The first check waits a few seconds (round-2
            // lightweighting): launch and the SenseVoice preload get
            // the device to themselves first. The cadence after that
            // is the update mechanism's own, unchanged.
            delay(STARTUP_UPDATE_DELAY_MS)
            while (true) {
                checkForUpdate()
                delay(6 * 3600_000L)
            }
        }
        com.rusty.museecho.BootReceiver.scheduleKeepAlive(this)
        // The wake listener was constructed and applied earlier in
        // onCreate (round-4 lightweighting) so its model load overlaps
        // the rest of init. A user-initiated start still checks the
        // models now; a boot / keep-alive start defers that check to
        // stage 2 (entry-point-aware init).
        if (startEntry != PreloadTiming.Entry.BOOT && startEntry != PreloadTiming.Entry.KEEPALIVE) {
            checkModelsAtStartup()
        }
        // A model that finishes its background SHA-256 check becomes
        // usable at that moment: follow it with the recogniser preload
        // the download used to be followed by (see SenseVoiceModel).
        SenseVoiceModel.onVerified = { requestPreload() }
        // While the display is off, the waveform/status updates the UI
        // feeds on are paused (nothing is looking at them); the wake
        // listener and everything else keep running.
        screenReceiver = object : android.content.BroadcastReceiver() {
            override fun onReceive(c: android.content.Context?, intent: Intent?) {
                when (intent?.action) {
                    Intent.ACTION_SCREEN_OFF -> {
                        GadgetState.setUiUpdatesPaused(true)
                        // The light sensor's only consumers are
                        // on-screen (round-5 lightweighting): while
                        // the display is off, unsubscribe it. The
                        // last known room state stays in WatchState.
                        setLightWatching(false)
                        // A screen going off is one of the moments the
                        // deferred preload is waiting for (round-4
                        // lightweighting).
                        if (preloadPending) requestPreload()
                    }
                    Intent.ACTION_SCREEN_ON -> {
                        GadgetState.setUiUpdatesPaused(false)
                        setLightWatching(true)
                        // Wake the suspended ticks (round-13
                        // lightweighting, see TickWake): the clocks
                        // must be right the moment they're seen, and
                        // a deadline may need its fine tick again.
                        TickWake.bump()
                    }
                    Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED -> {
                        // The wall clock moved under the suspended
                        // ticks: wake them to re-read their
                        // deadlines against the new time (round-13
                        // lightweighting, see TickWake).
                        TickWake.bump()
                    }
                }
            }
        }
        registerReceiver(
            screenReceiver,
            android.content.IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_TIME_CHANGED)
                addAction(Intent.ACTION_TIMEZONE_CHANGED)
            },
        )
        // Power changes re-ask a deferred preload (round-4
        // lightweighting): plugging in is the other moment it waits
        // for, and power-save mode arriving holds it back.
        powerReceiver = object : android.content.BroadcastReceiver() {
            override fun onReceive(c: android.content.Context?, intent: Intent?) {
                if (preloadPending) requestPreload()
            }
        }
        registerReceiver(
            powerReceiver,
            android.content.IntentFilter().apply {
                addAction(Intent.ACTION_POWER_CONNECTED)
                addAction(Intent.ACTION_POWER_DISCONNECTED)
                addAction(android.os.PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
            },
        )
        requestPreload()
        // A small cue while Muse is thinking (after listening, before
        // the reply starts). It is fired directly where the talk state
        // enters WAITING (see enterWaiting) so a brief wait can't be
        // conflated away; this collector is the backstop, and the gate
        // keeps the two paths to one cue per wait.
        scope.launch {
            GadgetState.talk.collect { talk ->
                if (talk == Talk.WAITING) maybeThinkingCue() else thinkingCueGate.reset()
            }
        }
        scope.launch {
            GadgetState.link.collectLatest { updateNotification() }
        }
        // Tell the room when Muse goes away (and when it comes back):
        // a chime plus a bubble on screen, once per drop.
        val linkWatch = LinkWatch()
        scope.launch {
            GadgetState.link.collect { link ->
                when (linkWatch.onLink(link, store.loadPairing() != null)) {
                    LinkWatch.Event.DROPPED -> {
                        GadgetState.log("ミューズとの接続が切れました")
                        GadgetState.setAlertGlow(true)
                        GadgetState.say("ミューズとの接続が切れました", 30)
                        if (!QuietHours.isQuiet(Prefs(this@GadgetService))) softChime()
                    }
                    LinkWatch.Event.RESTORED -> {
                        GadgetState.log("ミューズとの接続が戻りました")
                        GadgetState.say("ミューズとの接続が戻りました", 20)
                        if (!QuietHours.isQuiet(Prefs(this@GadgetService))) softChime()
                    }
                    LinkWatch.Event.NONE -> Unit
                }
            }
        }
        GadgetState.log("ガジェット ${identity.nodeId} を開始しました")
        // The process died (crash, native abort) while the app was on screen: bring it back.
        if (getSharedPreferences("museecho", MODE_PRIVATE).getBoolean("ui_in_front", false) && !MainActivity.visible) {
            GadgetState.log("予期しない終了のあと、開き直しました")
            ErrorLog.scheduleRelaunch(this)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // A (re)start after the launch-time permission request lands here:
        // if the foreground start was refused at onCreate time, retry it now
        // that the permissions may have been granted.
        if (!foregroundStarted) startInForeground()
        when (intent?.action) {
            ACTION_PAIR -> startPairing()
            ACTION_STOP_PAIR -> stopPairing("ペアリングをキャンセルしました")
            ACTION_RECONNECT -> runner.poke()
            ACTION_IMPORT_PAIRING -> importReceivedPairing()
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        screenReceiver?.let { runCatching { unregisterReceiver(it) } }
        powerReceiver?.let { runCatching { unregisterReceiver(it) } }
        volumeReceiver?.let { runCatching { unregisterReceiver(it) } }
        lightListener?.let { getSystemService(android.hardware.SensorManager::class.java)?.unregisterListener(it) }
        stopPairing(null)
        stopChime()
        cueTones.release()
        recorder.cancel()
        recorder.releasePrepared()
        wakeWord.release()
        // Board stores coalesce their file writes (round-3
        // lightweighting); a clean stop flushes whatever is still
        // pending so nothing is lost.
        com.rusty.museecho.integrations.JsonFileState.flushAll()
        // The error log's buffered entries go too (round-7
        // lightweighting, see ErrorLog): a service stop is one of
        // its documented flush points.
        runCatching { errors.flush() }
        scope.cancel()
        commands.release()
        speaker.shutdown()
        instance = null
        super.onDestroy()
    }

    // -- Files dropped in with adb --------------------------------------------------

    /**
     * `adb push`ed files land in the app's external files dir, which adb can
     * write without root. Move them into private storage on start:
     * `sdk_token`, and `identity.json` + `pairing.json` from a Linux pairing.
     */
    private fun importDroppedFiles() {
        val drop = getExternalFilesDir(null) ?: return
        for (name in listOf(Store.SDK_TOKEN_FILE, Store.IDENTITY_FILE, Store.PAIRING_FILE)) {
            val file = java.io.File(drop, name)
            if (!file.isFile) continue
            runCatching {
                file.copyTo(java.io.File(filesDir, name), overwrite = true)
                file.delete()
                GadgetState.log("$name を読み込みました")
            }.onFailure { GadgetState.log("$name を読み込めませんでした： ${it.message}") }
        }
    }

    /**
     * A pairing transfer (QR receive) has dropped the three files into the
     * external files dir: import them like the startup path does. The
     * runner re-reads the pairing record on its own, but the identity (and
     * the chat session built on it) was captured at onCreate — when the
     * imported identity differs, restart the process the way [unpair]
     * does, so the app comes up on the imported identity, paired.
     */
    private fun importReceivedPairing() {
        importDroppedFiles()
        if (store.loadPairing() == null) return
        if (store.loadOrCreateIdentity().mac.equals(identity.mac, ignoreCase = true)) {
            runner.poke()
            return
        }
        GadgetState.log("受け取ったペアリング情報で再起動します")
        scope.launch {
            delay(1_000)
            getSharedPreferences("museecho", MODE_PRIVATE).edit().putLong("last_crash_relaunch", 0).commit()
            ErrorLog.scheduleRelaunch(this@GadgetService)
            android.os.Process.killProcess(android.os.Process.myPid())
        }
    }

    // -- Self-healing --------------------------------------------------------------------

    /**
     * Once a minute: apply quiet hours, restart the wake word if it died, and
     * kick the connection if it's been down a while (the runner's own backoff
     * can sit at a minute; a poke retries now).
     */
    private suspend fun watchdog() {
        while (true) {
            // Launched early in onCreate: wait until the rest of the service is set up.
            if (!::wakeWord.isInitialized || !::runner.isInitialized) {
                delay(500)
                continue
            }
            val prefs = Prefs(this)
            if (litSince > 0 && System.currentTimeMillis() - litSince >= 120_000) morningStartsEarly()
            // The SenseVoice recogniser's idle release is not here
            // anymore: the recogniser lives in the :stt process now,
            // whose own ticker watches its idle (see SttService).
            val quiet = QuietHours.isQuiet(prefs)
            reconcileQuietDim(prefs, quiet)
            if (quiet != GadgetState.quiet.value) {
                GadgetState.setQuiet(quiet)
                GadgetState.log(if (quiet) "おやすみ時間を開始しました" else "おやすみ時間を終了しました")
                applyWakeWord()
            } else if (prefs.wakeWordEnabled && !quiet && !wakeWord.listening && micAllowed() &&
                store.loadPairing() != null &&
                !WakePause.isActive(prefs.wakePauseUntil, System.currentTimeMillis()) &&
                GadgetState.talk.value != Talk.LISTENING
            ) {
                errors.add("ウェイクワードが止まっていたので再起動しました")
                applyWakeWord()
            }
            if (GadgetState.link.value == Link.CONNECTED || store.loadPairing() == null) {
                disconnectedSince = 0L
            } else {
                val now = System.currentTimeMillis()
                if (disconnectedSince == 0L) disconnectedSince = now
                if (now - disconnectedSince > RECONNECT_KICK_MS) {
                    errors.add("${(now - disconnectedSince) / 60_000} 分間切断していたので再接続します")
                    disconnectedSince = now
                    runner.poke()
                }
            }
            delay(60_000)
        }
    }

    /**
     * The slow housekeeping that used to ride the watchdog's minute
     * (round-2 lightweighting): none of it is timing the user can
     * see — the weekly restart, the sensitivity re-check (which has
     * its own hourly gate), the error-log prune, the scheduled
     * settings export — so it runs every [HOUSEKEEPING_INTERVAL_MS]
     * instead of waking with the minute loop. The watchdog keeps the
     * minute for what IS time-sensitive there: quiet hours, the wake
     * listener's revival, and the reconnect kick.
     */
    private suspend fun housekeeping() {
        // Start offset within the cadence (round-5 lightweighting,
        // see PeriodicStagger): the periodic loops no longer all
        // fire in the same minute after a boot.
        delay(PeriodicStagger.offsetMs("housekeeping", HOUSEKEEPING_INTERVAL_MS))
        while (true) {
            var powerSave = false
            if (::wakeWord.isInitialized && ::runner.isInitialized) {
                val prefs = Prefs(this)
                val quiet = QuietHours.isQuiet(prefs)
                powerSave = getSystemService(android.os.PowerManager::class.java)
                    ?.isPowerSaveMode == true
                runCatching { maybeWeeklyRestart(prefs, quiet) }
                runCatching { maybeAutoSensitivity(prefs) }
                runCatching { maybePruneErrors() }
                // The app cache as a whole is capped (round-5
                // lightweighting, see CacheCap): slideshow copies
                // and transcription staging can't grow it without
                // bound; the oldest files go first.
                runCatching { CacheCap.sweep(cacheDir, System.currentTimeMillis()) }
                // Scheduled settings export to the folder picked in
                // Setup; a no-op unless due. Round-4 lightweighting:
                // the export itself now rides the OS job scheduler
                // (ExportJob, scheduled in onCreate); this call is
                // only the fallback for when the job is not scheduled
                // (JobScheduler unavailable or refused).
                runCatching {
                    if (!com.rusty.museecho.integrations.ExportJob.isScheduled(this)) {
                        com.rusty.museecho.integrations.AutoExport.runIfDue(this)
                    }
                }
            }
            // Battery saver stretches this loop (round-4
            // lightweighting): nothing here is timing the user can
            // feel — timers and alarms have their own exact paths.
            delay(PowerSavePolicy.housekeepingDelayMs(HOUSEKEEPING_INTERVAL_MS, powerSave))
        }
    }

    @Volatile
    private var autoSensLastMs = 0L

    /**
     * Auto sensitivity (Setup option): once the listener has had a few
     * minutes to learn the room's noise floor — and then hourly — set the
     * wake sensitivity from it: eager in a quiet room, strict in a noisy
     * one (see [AutoSensitivity]). A change goes through [setWakeSensitivity],
     * exactly like a manual change.
     */
    private fun maybeAutoSensitivity(prefs: Prefs) {
        if (!prefs.wakeAutoSensitivity) return
        if (!::wakeWord.isInitialized || !wakeWord.listening) return
        val now = System.currentTimeMillis()
        if (now - startedAt < AUTO_SENS_WARMUP_MS) return
        if (now - autoSensLastMs < AUTO_SENS_INTERVAL_MS) return
        autoSensLastMs = now
        val derived = AutoSensitivity.forFloor(wakeWord.noiseFloor)
        if (derived != prefs.wakeSensitivity) {
            GadgetState.log("部屋の静かさに合わせて、ウェイクワードの感度を「${derived.label}」にしました")
            setWakeSensitivity(derived)
        }
    }

    @Volatile
    private var lastErrorPruneMs = 0L

    /** Once a day, drop error-log entries older than 30 days (see [ErrorLog.pruneOld]). */
    private fun maybePruneErrors() {
        val now = System.currentTimeMillis()
        if (now - lastErrorPruneMs < 24 * 3600_000L) return
        lastErrorPruneMs = now
        val dropped = runCatching { errors.pruneOld(now) }.getOrDefault(0)
        if (dropped > 0) GadgetState.log("古いエラー記録を${dropped}件整理しました")
    }

    /**
     * Delete the private wake/SenseVoice model copies when the
     * SHARED folder's copy is the one in use and verified
     * (round-8 lightweighting, see [PrivateModelReclaim] for the
     * exact checks): devices that downloaded the models before
     * the shared folder existed carry ~290 MB of duplicates.
     * Runs in stage 2; each model is decided independently, and
     * nothing is deleted unless the shared copy is verified for
     * its exact current fingerprint.
     */
    private fun reclaimPrivateModelCopies() {
        var freedTotal = 0L
        runCatching {
            val resolved = WakeModel.dir(this)
            val priv = WakeModel.privateDir(this)
            if (PrivateModelReclaim.shouldReclaim(priv, resolved, WakeModel.verifiedIn(resolved), WakeModel.presentIn(priv))) {
                freedTotal += PrivateModelReclaim.deleteRecursively(priv)
            }
        }
        runCatching {
            val resolved = SenseVoiceModel.dir(this)
            val priv = SenseVoiceModel.privateDir(this)
            if (PrivateModelReclaim.shouldReclaim(priv, resolved, SenseVoiceModel.verifiedIn(resolved), SenseVoiceModel.presentIn(priv))) {
                freedTotal += PrivateModelReclaim.deleteRecursively(priv)
            }
        }
        if (freedTotal > 0) {
            // The private copies are gone: the memoised resolutions
            // must be re-derived (round-9 lightweighting, see DirMemo).
            WakeModel.invalidateDirCache()
            SenseVoiceModel.invalidateDirCache()
            GadgetState.log("共有フォルダのモデルを使うため、古いモデルコピー（約${freedTotal / (1024 * 1024)}MB）を削除しました")
        }
    }

    /**
     * A light startup check of the downloaded wake-word model: if its
     * folder is there but incomplete (an interrupted download, a bad
     * copy), record it and point at the re-download in Setup — in the
     * log, the error record and an on-screen bubble. A model that was
     * never downloaded is normal and stays silent. The download verifies
     * itself (sizes, SHA-256); this only checks that the pieces are
     * still in place.
     */
    private fun checkModelsAtStartup() {
        // Skip the scan when nothing it reads has changed (round-5
        // lightweighting): the check runs when the model's files
        // (names, sizes, mtimes) differ from the last checked state,
        // or the app version changed. A model swapped or damaged
        // while the app was away changes the fingerprint and is
        // still caught at the next start.
        val dir = WakeModel.dir(this)
        // A model carrying a matching verified stamp (round-7
        // lightweighting, see WakeModel.VERIFIED_FILE) was already
        // proven — by a full load test — over exactly these files:
        // remember the fingerprint as checked and skip the scan.
        if (WakeModel.verifiedIn(dir)) {
            val parts = WakeModel.REQUIRED_PARTS.map { name ->
                val f = java.io.File(dir, name)
                Triple(name, if (f.isFile) f.length() else -1L, if (f.isFile) f.lastModified() else -1L)
            }
            getSharedPreferences("museecho", MODE_PRIVATE).edit()
                .putString("model_check_fp", ModelCheck.fingerprint(parts))
                .putInt("model_check_vc", BuildConfig.VERSION_CODE).apply()
            return
        }
        val parts = WakeModel.REQUIRED_PARTS.map { name ->
            val f = java.io.File(dir, name)
            Triple(name, if (f.isFile) f.length() else -1L, if (f.isFile) f.lastModified() else -1L)
        }
        val fingerprint = ModelCheck.fingerprint(parts)
        val prefs = getSharedPreferences("museecho", MODE_PRIVATE)
        if (prefs.getString("model_check_fp", null) == fingerprint &&
            prefs.getInt("model_check_vc", -1) == BuildConfig.VERSION_CODE
        ) {
            return
        }
        val wakePresent = dir.list()?.toSet().orEmpty()
        val corrupt = ModelCheck.isCorrupt(wakePresent, WakeModel.REQUIRED_PARTS)
        // Only a healthy state is remembered: while the model is
        // broken, the check (and its warning) still runs at every
        // start, exactly as before.
        if (!corrupt) {
            prefs.edit().putString("model_check_fp", fingerprint).putInt("model_check_vc", BuildConfig.VERSION_CODE).apply()
        }
        if (corrupt) {
            val missing = ModelCheck.missing(wakePresent, WakeModel.REQUIRED_PARTS)
            val msg = "ウェイクワードのモデルが壊れているようです（不足： ${missing.joinToString("・")}）。設定の「ウェイクワード」からモデルを入れ直してください"
            errors.add(msg)
            GadgetState.log(msg)
            GadgetState.say(msg, 30)
        }
    }

    /**
     * The weekly auto-restart: when the option is on and a week has passed,
     * restart during quiet hours via the same relaunch sequence as a
     * settings reset. The first tick with the option on only sets the
     * baseline, so enabling it never restarts the app immediately.
     */
    private fun maybeWeeklyRestart(prefs: Prefs, quiet: Boolean) {
        if (!prefs.autoRestartWeekly) return
        val now = System.currentTimeMillis()
        if (prefs.autoRestartLastMs <= 0L) {
            prefs.autoRestartLastMs = now
            return
        }
        if (!WeeklyRestart.isDue(true, prefs.autoRestartLastMs, now, quiet)) return
        GadgetState.log("週に1回の自動再起動をします")
        prefs.autoRestartLastMs = now
        getSharedPreferences("museecho", MODE_PRIVATE).edit().putLong("last_crash_relaunch", 0).commit()
        ErrorLog.scheduleRelaunch(this)
        android.os.Process.killProcess(android.os.Process.myPid())
    }

    /** Whether the "can't dim without permission" note was already logged this quiet period. */
    private var quietDimSkipLogged = false

    /**
     * Dim the screen while quiet hours run (Prefs.quietDim): on entering,
     * remember the current system brightness in Prefs.quietDimSaved and drop
     * to ~15%; on leaving, put the remembered value back. The saved value
     * lives in Prefs so a service restart mid-night doesn't lose it. Without
     * WRITE_SETTINGS this skips silently (one log line per quiet period).
     * Called every watchdog tick; once dimmed it doesn't touch the level
     * again until quiet ends, so a manual change while dimmed stands.
     *
     * The brightness MODE is saved and restored alongside the value
     * (Prefs.quietDimSavedMode): the dim forces MODE_MANUAL to take hold,
     * and restoring only the value used to leave a system that had been on
     * adaptive brightness stuck on manual forever.
     */
    private fun reconcileQuietDim(prefs: Prefs, quiet: Boolean) {
        if (quiet && prefs.quietDim) {
            if (prefs.quietDimSaved >= 0) return // already dimmed by us
            if (!android.provider.Settings.System.canWrite(this)) {
                if (!quietDimSkipLogged) {
                    quietDimSkipLogged = true
                    GadgetState.log("おやすみ時間の減光には「システム設定の変更」の許可が要るため、画面は暗くしませんでした")
                }
                return
            }
            val resolver = contentResolver
            val current = android.provider.Settings.System.getInt(
                resolver, android.provider.Settings.System.SCREEN_BRIGHTNESS, 128)
            val currentMode = android.provider.Settings.System.getInt(
                resolver, android.provider.Settings.System.SCREEN_BRIGHTNESS_MODE,
                android.provider.Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC)
            prefs.quietDimSaved = current
            prefs.quietDimSavedMode = currentMode
            android.provider.Settings.System.putInt(resolver, android.provider.Settings.System.SCREEN_BRIGHTNESS_MODE,
                android.provider.Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
            android.provider.Settings.System.putInt(resolver, android.provider.Settings.System.SCREEN_BRIGHTNESS,
                (255 * QUIET_DIM_FRACTION).toInt().coerceAtLeast(1))
            GadgetState.log("おやすみ時間なので画面を暗くしました")
        } else {
            quietDimSkipLogged = false
            val target = QuietDimRestore.restoreTarget(prefs.quietDimSaved, prefs.quietDimSavedMode) ?: return
            prefs.quietDimSaved = -1
            if (!android.provider.Settings.System.canWrite(this)) return
            android.provider.Settings.System.putInt(
                contentResolver, android.provider.Settings.System.SCREEN_BRIGHTNESS, target.first)
            android.provider.Settings.System.putInt(
                contentResolver, android.provider.Settings.System.SCREEN_BRIGHTNESS_MODE, target.second)
            GadgetState.log("おやすみ時間が終わったので画面の明るさを戻しました")
        }
    }

    /** Extra fields for device.health: how the app itself is doing. */
    /** Hold still for [minutes] (-1: until turned off; 0: off). */
    fun setStill(minutes: Int) {
        val until = when {
            minutes < 0 -> Long.MAX_VALUE
            minutes == 0 -> 0L
            else -> System.currentTimeMillis() + minutes * 60_000L
        }
        Prefs(this).stillUntil = until
        GadgetState.setStillUntil(until)
        GadgetState.log(if (until == 0L) "動きを再開しました" else "静止しています" + if (minutes > 0) "（あと $minutes 分）" else "")
    }

    fun healthReport() = runCatching { commands.healthReport() }.getOrNull()

    fun healthExtras() = kotlinx.serialization.json.buildJsonObject {
        put("app_uptime_s", (System.currentTimeMillis() - startedAt) / 1000)
        put("connected", GadgetState.link.value == Link.CONNECTED)
        put("reply_feed_open", chat.feedOpen)
        put("wake_word", when {
            !Prefs(this@GadgetService).wakeWordEnabled -> "off"
            GadgetState.quiet.value -> "paused for quiet hours"
            wakeWord.listening -> "listening"
            else -> "not running"
        })
        put("quiet_hours", GadgetState.quiet.value)
        put("recent_errors", kotlinx.serialization.json.JsonArray(errors.read().takeLast(10).map { kotlinx.serialization.json.JsonPrimitive(it) }))
    }

    fun isQuietNow() = QuietHours.isQuiet(Prefs(this))

    fun setWakeSensitivity(s: WakeWord.Sensitivity) {
        Prefs(this).wakeSensitivity = s
        applyWakeWord()
    }

    /** Make Rusty's phone ring (through echo-hub to the Puff app). What happened, in a few words. */
    suspend fun findPhone(): String {
        val listening = hub.findPhone()
        val said = when (listening) {
            null -> "Latitude に届かなくて、スマホを鳴らせません 😕"
            true -> "スマホを鳴らしています！📱"
            false -> "スマホに鳴らすよう頼みましたが、Puff アプリが最近チェックインしていません 🤔"
        }
        GadgetState.log("スマホを探す： ${listening ?: "ハブに届きません"}")
        GadgetState.react(if (listening == true) Reaction.HOP else Reaction.SHAKE)
        GadgetState.say(said, 20)
        return said
    }

    /**
     * The home-screen schedule button: read today's agenda and reminders
     * aloud from the copies held on the device (agenda.json / the
     * reminders store), so it works while Muse is unreachable. The text
     * also lands in the caption, so it can be read when no voice is
     * available. An explicit tap speaks even when "read replies aloud"
     * is off.
     */
    fun speakTodaySchedule() {
        val items = GadgetState.agendaToday()
        val day = reminders.value.value
        val rems = if (BlobBrain.isToday(day.date, java.time.LocalDate.now())) day.items else emptyList()
        val text = com.rusty.museecho.integrations.TodaySchedule.compose(items, rems)
        GadgetState.setReply(text)
        GadgetState.setReplySource("今日の予定")
        if (speaker.available) speaker.speak(text)
        GadgetState.log("今日の予定を読み上げました（予定${items.size}件・リマインダー${rems.size}件）")
    }

    private fun onStopWord() {
        // Only while speaking, and not when the Echo itself is saying "stop".
        if (!GadgetState.speaking.value) return
        if (STOP_WORD.containsMatchIn(speaker.current) || "ストップ" in speaker.current) return
        GadgetState.log("「止めて」を聞き取りました")
        speaker.stop()
        GadgetState.setFollowUp(false)
        // Barge-in: cutting the voice off usually means "listen to me
        // instead", so go straight into a hands-free note.
        if (Prefs(this).bargeIn && !startTalking(handsFree = true)) wakeWord.resume()
    }

    /** Mic switch on the screen: off means no wake word and no voice notes. */
    fun setMicOff(off: Boolean) {
        Prefs(this).micOff = off
        GadgetState.setMicOff(off)
        if (off && GadgetState.talk.value == Talk.LISTENING) {
            recorder.cancel()
            GadgetState.setFollowUp(false)
            GadgetState.setTalk(Talk.IDLE)
        }
        applyWakeWord()
    }

    private suspend fun refreshWeather() {
        // The last parsed weather, shown immediately on a cold
        // start (round-7 lightweighting): the stored WeatherNow
        // carries its fetch time (atMs), so it is presented AS
        // weather from that time — never as fresh — and the loop
        // below replaces it with a live fetch in the background.
        if (GadgetState.weather.value == null) {
            loadStoredWeather()?.let { GadgetState.setWeather(it) }
        }
        delay(WatcherCadence.firstDelayMs(PeriodicStagger.offsetMs("refreshWeather", 60_000L))) // first check waits for the first screen (round-11)
        while (true) {
            val prefs = Prefs(this)
            val fetched = weather.fetch(prefs.weatherLat, prefs.weatherLon)
            if (fetched != null) {
                GadgetState.setWeather(fetched)
                storeWeather(fetched)
                // Keep the source host warm for the next cycle
                // (round-8 lightweighting, see HostWarmer): its
                // DNS answer is resolved now, in the background,
                // and the shared pool holds the connection.
                HostWarmer.warm(FetchCadence.WEATHER_HOST)
                // Sleep until the source's next publication cycle
                // (round-8, see FetchCadence): Open-Meteo
                // republishes about hourly, so the old flat
                // 30-minute cadence fetched the same data twice.
                // The 30 minutes remain the floor.
                delay(FetchCadence.afterSuccessMs(fetched.atMs, System.currentTimeMillis()))
            } else {
                delay(if (GadgetState.weather.value == null) 2 * 60_000L else FetchCadence.WEATHER_FLOOR_MS)
            }
        }
    }

    /** The persisted parsed weather's file (see [refreshWeather]); additive, ignored by older builds. */
    private val weatherStoreFile: java.io.File get() = java.io.File(filesDir, "weather_last.json")

    private val weatherJson = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }

    /** The stored parsed weather, or null when none was ever stored (or it no longer parses). */
    private fun loadStoredWeather(): com.rusty.museecho.integrations.WeatherNow? = runCatching {
        val f = weatherStoreFile
        if (!f.isFile) return null
        weatherJson.decodeFromString(com.rusty.museecho.integrations.WeatherNow.serializer(), f.readText())
    }.getOrNull()

    /** Persist a freshly fetched parsed weather for the next cold start. Best-effort. */
    private fun storeWeather(w: com.rusty.museecho.integrations.WeatherNow) {
        runCatching {
            weatherStoreFile.writeText(
                weatherJson.encodeToString(com.rusty.museecho.integrations.WeatherNow.serializer(), w))
        }
    }

    /**
     * Poll the Latitude's health every three minutes (round-2
     * lightweighting: it was a minute; a server going down is
     * announced at most this much later, and nothing else rides the
     * poll); announce when it goes down.
     */
    private suspend fun watchServer() {
        delay(WatcherCadence.firstDelayMs(PeriodicStagger.offsetMs("watchServer", WatcherCadence.SERVER_MS))) // round-11 first-check floor
        var lastOverall: String? = null
        while (true) {
            // Paused during quiet hours (round-6 lightweighting, see
            // WatcherCadence): the loop only re-checks the clock.
            if (isQuietNow()) {
                delay(WatcherCadence.QUIET_POLL_MS)
                continue
            }
            val status = hub.status()
            WatchState.setServer(status)
            if (status != null && lastOverall != null && status.overall != lastOverall) {
                GadgetState.log("サーバーの状態： ${status.overall}")
            }
            lastOverall = status?.overall
            // Grid-aligned phase (round 10, see WatcherCadence.alignedDelay).
            delay(WatcherCadence.alignedDelay(System.currentTimeMillis(), WatcherCadence.SERVER_MS))
        }
    }

    /** Look for a newer build on the echo-hub; returns a line for the setup panel. */
    suspend fun checkForUpdate(): String {
        val latest = hub.latest() ?: run {
            GadgetState.setUpdate(null)
            return "${hub.host} の echo-hub に接続できません"
        }
        return if (latest.versionCode > BuildConfig.VERSION_CODE) {
            GadgetState.setUpdate(latest)
            GadgetState.log("アップデートがあります： ${latest.versionName}")
            "バージョン ${latest.versionName} があります: ${latest.notes}"
        } else {
            GadgetState.setUpdate(null)
            "最新です（${BuildConfig.VERSION_NAME}）"
        }
    }

    /** Download the waiting update and hand it to Android's installer. */
    fun installUpdate(onResult: (String) -> Unit) {
        val release = GadgetState.update.value ?: return onResult("待っている更新はありません")
        scope.launch {
            val msg = try {
                // Safety net: keep the pre-update settings on the device
                // before the new build goes on (see PreUpdateBackup).
                val saved = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    com.rusty.museecho.update.PreUpdateBackup.save(this@GadgetService)
                }
                if (saved) {
                    GadgetState.log("更新の前に、設定のバックアップを保存しました")
                }
                val apk = hub.download(release)
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { hub.install(apk) }
                "${release.versionName} をインストール中… 画面で確認してください"
            } catch (e: Exception) {
                errors.add("update failed: ${e.message}")
                "更新に失敗しました: ${e.message}"
            }
            GadgetState.log(msg)
            onResult(msg)
        }
    }

    fun reloadWeather() {
        scope.launch {
            val prefs = Prefs(this@GadgetService)
            weather.fetch(prefs.weatherLat, prefs.weatherLon)?.let { GadgetState.setWeather(it) }
        }
    }

    /** Apply a quiet-hours settings change now rather than at the next watchdog tick. */
    fun refreshQuiet() {
        GadgetState.setQuiet(isQuietNow())
        applyWakeWord()
    }

    // -- Timers -----------------------------------------------------------------------

    /** Which countdown numbers have been said for the running timers (see [TimerCountdown]). */
    private val timerCountdown = TimerCountdown()

    private suspend fun tickTimers() {
        while (true) {
            val rang = timers.tick()
            if (rang.isNotEmpty()) {
                GadgetState.log("鳴っています： ${rang.joinToString { it.label }}")
                bringToFront(force = true)
                DayLog.timerRang()
                val quiet = QuietHours.isQuiet(Prefs(this))
                if (quiet && rang.none { it.isAlarm }) {
                    // Overnight, timers get a soft beep; alarms still ring properly.
                    softChime(Prefs(this).timerVolume)
                } else {
                    startChime()
                    // Let the chime get going, then say what it's for.
                    delay(1_500)
                    if (!quiet) speaker.speak(rang.joinToString("。") { if (it.isAlarm) it.label else "${it.label} が終わりました" })
                }
                scope.launch {
                    delay(RING_MAX_MS)
                    if (timers.ringing.value.isNotEmpty()) timers.dismiss()
                }
            }
            if (timers.ringing.value.isEmpty()) stopChime()
            GadgetState.setRinging(timers.ringing.value.isNotEmpty())
            // A timer's last seconds, counted aloud (see TimerCountdown):
            // not in quiet hours, and never over speech or a ring.
            val cdPrefs = Prefs(this)
            if (cdPrefs.timerCountdownVoice && !QuietHours.isQuiet(cdPrefs) &&
                !GadgetState.speaking.value && timers.ringing.value.isEmpty()
            ) {
                val now = System.currentTimeMillis()
                val running = timers.items.value.filter { !it.isAlarm }
                timerCountdown.retainOnly(running.map { it.id }.toSet())
                for (item in running) {
                    val n = timerCountdown.next(item.id, item.dueAtMs, now) ?: continue
                    speaker.speak(TimerCountdown.word(n))
                }
            }
            // The tick suspends while the screen is off (round-13
            // lightweighting, see TimerTickPolicy.suspendMs): far
            // from any deadline the loop no longer wakes every
            // 30 s (the round-8 coarsening) just to find nothing
            // due — it sleeps until the deadline's fine window
            // opens, or, with no deadline at all, until a wake
            // signal. The wakes are the timer set changing (a newly
            // set short timer is never late) and the screen/time
            // signals (see TickWake). The suspension never crosses
            // the fine window, so a timer still rings at its exact
            // moment on the 1-second tick, exactly as before; where
            // suspension doesn't apply, the round-8 delay policy
            // answers as it always has.
            val snapshot = timers.items.value
            val screenOff = getSystemService(android.os.PowerManager::class.java)?.isInteractive == false
            val nearestDue = TimerTickPolicy.nearestDueInMs(snapshot.map { it.dueAtMs }, System.currentTimeMillis())
            val ringingNow = timers.ringing.value.isNotEmpty()
            val suspendMs = TimerTickPolicy.suspendMs(
                screenOff = screenOff,
                nearestDueInMs = nearestDue,
                ringing = ringingNow,
            )
            if (suspendMs != null) {
                val wakeAt = TickWake.epoch.value
                if (suspendMs == TimerTickPolicy.SUSPEND_INDEFINITE_MS) {
                    awaitTickWake(snapshot, wakeAt)
                } else {
                    kotlinx.coroutines.withTimeoutOrNull(suspendMs) { awaitTickWake(snapshot, wakeAt) }
                }
            } else {
                delay(
                    TimerTickPolicy.delayMs(
                        screenOff = screenOff,
                        nearestDueInMs = nearestDue,
                        ringing = ringingNow,
                    ),
                )
            }
        }
    }

    /**
     * Sleep until the timer set changes or a screen/time wake
     * signal lands (round-13 lightweighting, see [TickWake]) —
     * whichever comes first; the loser is cancelled.
     */
    private suspend fun awaitTickWake(snapshot: List<com.rusty.museecho.integrations.Countdown>, wakeAt: Int) {
        kotlinx.coroutines.coroutineScope {
            kotlinx.coroutines.selects.select {
                async { timers.items.first { it != snapshot } }.onAwait { }
                async { TickWake.epoch.first { it != wakeAt } }.onAwait { }
            }
        }
    }

    private fun startChime() {
        if (chime?.isPlaying == true) return
        val uri = android.media.RingtoneManager.getActualDefaultRingtoneUri(this, android.media.RingtoneManager.TYPE_ALARM)
            ?: android.media.RingtoneManager.getDefaultUri(android.media.RingtoneManager.TYPE_NOTIFICATION)
        chime = android.media.RingtoneManager.getRingtone(this, uri)?.apply {
            audioAttributes = android.media.AudioAttributes.Builder()
                .setUsage(android.media.AudioAttributes.USAGE_ALARM)
                .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                isLooping = true
                // The user's own timer/alarm volume, relative to the
                // device's alarm volume; speech volume doesn't affect it.
                volume = Prefs(this@GadgetService).timerVolume.coerceIn(0f, 1f)
            }
            play()
        }
    }

    private fun stopChime() {
        chime?.stop()
        chime = null
    }

    fun dismissRinging() {
        // Up and at 'em: a little party for getting up to an alarm.
        if (timers.ringing.value.any { it.isAlarm }) GadgetState.react(Reaction.CELEBRATE)
        timers.dismiss()
        stopChime()
        speaker.stop()
    }

    /** The ring screen's snooze button: silence now, ring again in five minutes. */
    fun snoozeRinging() {
        val added = timers.snooze()
        if (added.isEmpty()) return
        stopChime()
        speaker.stop()
        GadgetState.setRinging(false)
        GadgetState.log("スヌーズしました。5分後にまた鳴ります： ${added.joinToString { it.label }}")
    }

    /** `laptop_token` / `laptop_host` pushed with adb, like `sdk_token`. */
    private fun importDroppedSettings() {
        val drop = getExternalFilesDir(null) ?: return
        java.io.File(drop, "laptop_token").takeIf { it.isFile }?.let {
            laptop.token = it.readText().trim()
            it.delete()
            GadgetState.log("laptop_token を読み込みました")
        }
        java.io.File(drop, "laptop_host").takeIf { it.isFile }?.let {
            laptop.host = it.readText().trim()
            it.delete()
        }
    }

    // -- Public actions (called by the activity) ----------------------------------

    fun identity() = identity

    fun saveSdkToken(token: String): String? = runCatching { store.saveSdkToken(token); null }
        .getOrElse { it.message ?: "トークンが無効です" }

    fun hasSdkToken(): Boolean = runCatching { store.sdkToken() != null }.getOrDefault(false)

    fun isPaired(): Boolean = store.loadPairing() != null

    /**
     * Full unpair from Setup: forget the pairing, the SDK token and the
     * device identity, then restart the app so it comes up on the first-run
     * setup flow with a fresh identity. User preferences ([Prefs]) are NOT
     * touched — only the pairing state goes.
     */
    fun unpair() {
        store.deletePairing()
        store.deleteSdkToken()
        store.deleteIdentity()
        GadgetState.log("ペアリング・トークン・端末情報を消去しました。最初から設定し直してください")
        runner.poke()
        scope.launch {
            delay(1_500)
            getSharedPreferences("museecho", MODE_PRIVATE).edit().putLong("last_crash_relaunch", 0).commit()
            ErrorLog.scheduleRelaunch(this@GadgetService)
            android.os.Process.killProcess(android.os.Process.myPid())
        }
    }

    fun reconnect() = runner.poke()

    /** Send a typed message ([text]) or a voice note ([wav]); progress shows in [GadgetState]. */
    private val offline by lazy {
        OfflineAssistant(timers, { GadgetState.weather.value }, { GadgetState.museName.value }, device = offlineDevice,
            customCommands = { Prefs(this).customCommands })
    }

    /**
     * The offline assistant's device commands, done the way the Claude-facing
     * commands do them (EchoCommands' voice.configure / display.brightness):
     * AudioManager percent for the volume, Settings.System for brightness,
     * the level popup on screen, and a GadgetState page request for pages.
     */
    private val offlineDevice = object : OfflineAssistant.Device {
        private fun audio() = getSystemService(android.media.AudioManager::class.java)

        override fun goToPage(pageId: Int): Boolean {
            GadgetState.requestPage(pageId)
            return true
        }

        override fun adjustVolume(deltaPercent: Int): Int {
            val am = audio() ?: return 0
            val max = am.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC)
            if (max == 0) return 0
            val current = (am.getStreamVolume(android.media.AudioManager.STREAM_MUSIC) * 100 + max / 2) / max
            return setVolumePercent((current + deltaPercent).coerceIn(0, 100))
        }

        override fun setVolumePercent(percent: Int): Int {
            val am = audio() ?: return 0
            val max = am.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC)
            if (max == 0) return 0
            val pct = percent.coerceIn(0, 100)
            am.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, (pct * max + 50) / 100, 0)
            GadgetState.showLevel("volume", pct / 100f)
            return pct
        }

        override fun volumePercent(): Int {
            val am = audio() ?: return 0
            val max = am.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC)
            if (max == 0) return 0
            return (am.getStreamVolume(android.media.AudioManager.STREAM_MUSIC) * 100 + max / 2) / max
        }

        override fun adjustBrightness(deltaPercent: Int): Int? {
            val current = brightnessPercent() ?: return null
            return setBrightnessPercent((current + deltaPercent).coerceIn(0, 100))
        }

        override fun setBrightnessPercent(percent: Int): Int? {
            // Window-level only: switch the app to its manual brightness
            // mode at the requested level. The system brightness and its
            // mode (adaptive included) are never written from here, so no
            // WRITE_SETTINGS grant is needed either.
            val p = Prefs(this@GadgetService)
            val target = percent.coerceIn(0, 100)
            p.manualBrightness = target / 100f
            p.brightnessMode = BrightnessMode.MANUAL
            GadgetState.showLevel("brightness", target / 100f)
            return target
        }

        override fun brightnessPercent(): Int? {
            val p = Prefs(this@GadgetService)
            if (p.brightnessMode == BrightnessMode.MANUAL && p.manualBrightness >= 0f) {
                return Math.round(p.manualBrightness * 100)
            }
            // Following the system (or the sensor curve): report the level
            // the system is at right now — a read, nothing is written.
            val raw = android.provider.Settings.System.getInt(contentResolver, android.provider.Settings.System.SCREEN_BRIGHTNESS, 128)
            return (raw * 100 + 127) / 255
        }

        override fun currentPageId(): Int = GadgetState.idlePage.value

        override fun setScreenOff(off: Boolean): Boolean {
            GadgetState.setScreenOff(off)
            GadgetState.log(if (off) "画面を消しました" else "画面をつけました")
            return true
        }
    }

    /** Answer on the Echo itself when Muse is unreachable (timers, alarms, time, weather). */
    private suspend fun offlineTurn(text: String?, wav: ByteArray?) {
        GadgetState.setReplySource("オフライン")
        val heard = text?.takeIf { it.isNotBlank() } ?: wav?.let {
            enterWaiting()
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                runCatching { wakeWord.transcribe(it.copyOfRange(44, it.size)) }.getOrDefault("")
            }
        }.orEmpty()
        GadgetState.setHeard(heard)
        GadgetState.noteAction("オフライン命令")
        val answer = offline.answer(heard)
        GadgetState.log("オフライン： この場で答えました")
        history.add(com.rusty.museecho.integrations.Exchange(System.currentTimeMillis(), heard, answer, "Offline"))
        deliver(ChatFeed.Reply("offline-${System.currentTimeMillis()}", ChatFeed.Origin.THIS_DEVICE, null, answer,
            emptyList(), true, null, null), source = "Offline", wakeScreen = false)
    }

    fun talk(text: String?, wav: ByteArray?, label: String? = null) {
        GadgetState.noteAction("音声で質問")
        turnJob?.cancel()
        if (label == null) {
            DayLog.talked()
            GadgetState.lastHuman = System.currentTimeMillis()
        }
        turnJob = scope.launch {
            // Muse unreachable: answer what the Echo can on its own (not for preset requests).
            // Also straight away when the internet itself is down (rather than waiting to time out).
            if (label == null && (GadgetState.link.value != Link.CONNECTED || !chat.feedOpen || WatchState.internet.value == false)) {
                GadgetState.setTalk(Talk.SENDING)
                GadgetState.setReply("")
                GadgetState.setReplyImages(emptyList())
                offlineTurn(text, wav)
                return@launch
            }
            GadgetState.setTalk(Talk.SENDING)
            GadgetState.setReplySource(label)
            GadgetState.setHeard(if (label != null) "" else text ?: "")
            GadgetState.setReply("")
            GadgetState.setReplyImages(emptyList())
            GadgetState.setTurnActive(true)
            // Streamed caption partials are published at most once
            // per display frame (round-8 lightweighting, see
            // CaptionThrottle): the snapshots are cumulative, so a
            // skipped one loses nothing — and the final reply goes
            // through deliver(), unthrottled, as always.
            var lastPartialMs = 0L
            try {
                var heardText = if (label != null) label else text.orEmpty()
                val reply = chat.turn(text, wav) { heard, partial ->
                    if (heard.isNotEmpty() && label == null) {
                        heardText = heard
                        GadgetState.setHeard(heard)
                    }
                    if (partial == null || partial.text.isEmpty()) enterWaiting() else GadgetState.setTalk(Talk.REPLIED)
                    partial?.let {
                        val nowMs = System.currentTimeMillis()
                        if (CaptionThrottle.shouldPublish(lastPartialMs, nowMs)) {
                            lastPartialMs = nowMs
                            GadgetState.setReply(it.text)
                        }
                    }
                }
                if (reply != null) {
                    history.add(com.rusty.museecho.integrations.Exchange(System.currentTimeMillis(), heardText, reply.text, label))
                    deliver(reply, source = label, wakeScreen = false)
                } else {
                    GadgetState.setTalk(Talk.REPLIED)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                errors.add("チャットに失敗： ${e.message}")
                GadgetState.log("チャットに失敗： ${e.message}")
                if (label == null && (text != null || wav != null)) {
                    // Lost Muse mid-turn: fall back to what the Echo can do itself.
                    offlineTurn(text, wav)
                } else {
                    GadgetState.setReply(e.message ?: "何かおかしくなりました")
                    GadgetState.setTalk(Talk.ERROR)
                }
            } finally {
                GadgetState.setTurnActive(false)
            }
        }
    }

    /**
     * Show a finished reply: caption, pictures, speech (unless quiet), then
     * an optional follow-up listen. [source] labels replies that didn't come
     * from an Echo turn.
     */
    private suspend fun deliver(reply: ChatFeed.Reply, source: String?, wakeScreen: Boolean) {
        val prefs = Prefs(this)
        val quiet = QuietHours.isQuiet(prefs)
        GadgetState.setReplySource(source)
        GadgetState.setReply(reply.text)
        GadgetState.setTalk(Talk.REPLIED)
        // The blob takes its face from the reply's tone, unless Pixel already chose one.
        if ((GadgetState.mood.value?.untilMs ?: 0L) < System.currentTimeMillis()) {
            BlobBrain.tone(reply.text)?.let { tone ->
                GadgetState.setMood(tone.mood, 30)
                if (tone.hop) GadgetState.react(Reaction.HOP)
            }
        }
        // A plain yes or no gets a nod or a head shake.
        BlobBrain.yesNo(reply.text)?.let { yes -> GadgetState.react(if (yes) Reaction.NOD else Reaction.SHAKE) }
        // A new reply counts as activity: it wakes a sleeping screen for the usual idle time.
        GadgetState.lastTouch = System.currentTimeMillis()
        GadgetState.setAsleep(false)
        if (wakeScreen && !quiet) bringToFront(force = false)
        scope.launch { GadgetState.setReplyImages(downloadImages(reply.images)) }
        if (!prefs.speakReplies || quiet || reply.text.isBlank()) return
        // The raw reply goes in: the speech cleaning and the
        // sentence pre-split run inside speakAndWait on a background
        // thread (round-6 lightweighting, see Speaker/SpeechPieces),
        // not on this delivery path.
        // Hold the mic for the follow-up rather than letting the wake word take it.
        if (speaker.speakAndWait(reply.text) && prefs.followUp && GadgetState.talk.value == Talk.REPLIED &&
            !QuietHours.isQuiet(prefs) && GadgetState.link.value == Link.CONNECTED
        ) {
            GadgetState.setFollowUp(true)
            if (!startTalking(handsFree = true)) GadgetState.setFollowUp(false)
        }
    }

    private suspend fun downloadImages(urls: List<String>): List<android.graphics.Bitmap> =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            urls.take(4).mapNotNull { url ->
                runCatching {
                    imageHttp.newCall(okhttp3.Request.Builder().url(url).build()).execute().use { resp ->
                        val bytes = resp.body?.bytes()
                        if (!resp.isSuccessful || bytes == null || bytes.size > EchoCommands.MAX_IMAGE_BYTES) null
                        else EchoCommands.decodeScaled(bytes)
                    }
                }.getOrNull()
            }
        }

    /** Messages that didn't come from an Echo turn: replies sent to the Echo, gadget alerts, Muse's own. */
    private suspend fun onFeedUpdate(update: ChatFeed.Update) {
        val reply = (update as? ChatFeed.Update.Assistant)?.reply ?: return
        if (!reply.final) return
        val prefs = Prefs(this)
        val source = when (reply.origin) {
            // Replies to an Echo turn are handled by talk(); anything else tagged for the Echo shows here.
            ChatFeed.Origin.THIS_DEVICE -> if (turnJob?.isActive == true) return else GadgetState.museName.value
            ChatFeed.Origin.OTHER_GADGET -> if (!prefs.showGadgetAlerts) return else alertLabel(reply.prompt)
            // Guest mode: Muse's own messages (often personal reminders) wait in the history instead.
            ChatFeed.Origin.MUSE_INITIATED -> if (!prefs.showMuseInitiated) return else if (GadgetState.guestMode()) {
                history.add(com.rusty.museecho.integrations.Exchange(System.currentTimeMillis(), reply.prompt.orEmpty(), reply.text, GadgetState.museName.value))
                return
            } else GadgetState.museName.value
            ChatFeed.Origin.OTHER -> return
        }
        // Don't talk over someone mid-sentence or mid-turn.
        if (GadgetState.talk.value == Talk.LISTENING || turnJob?.isActive == true) return
        GadgetState.log("${reply.origin.name.lowercase().replace('_', ' ')} からのメッセージ")
        GadgetState.setHeard("")
        history.add(com.rusty.museecho.integrations.Exchange(System.currentTimeMillis(), reply.prompt.orEmpty(), reply.text, source))
        if (!QuietHours.isQuiet(prefs)) softChime()
        if (reply.origin != ChatFeed.Origin.THIS_DEVICE) {
            GadgetState.react(Reaction.HOP)
            GadgetState.setAlertGlow(true)
        }
        deliver(reply, source, wakeScreen = true)
    }

    /** Real alerts (from the ntfy forwarder) say so; anything else from a gadget is just "From the server". */
    private fun alertLabel(prompt: String?): String {
        val p = prompt.orEmpty()
        val isAlert = p.startsWith("URGENT server alert") || p.startsWith("Server notice")
        if (!isAlert) return "サーバーから"
        // "URGENT server alert from my homelab (Title): body" -> "Alert: Title"
        val title = ALERT_TITLE.find(p)?.groupValues?.get(1)
        return "警報" + (title?.let { ": ${it.take(80)}" } ?: "")
    }

    /**
     * Enter the WAITING talk state, sounding the thinking cue on the way
     * in. Firing here — at the moment the state is set, not only from a
     * StateFlow collector — means a wait too brief for the collector to
     * observe still gets its cue.
     */
    private fun enterWaiting() {
        if (GadgetState.talk.value != Talk.WAITING) maybeThinkingCue()
        GadgetState.setTalk(Talk.WAITING)
    }

    /** Play the thinking cue, at most once per wait (see [ThinkingCueGate]). */
    private fun maybeThinkingCue() {
        if (!thinkingCueGate.tryFire()) return
        val prefs = Prefs(this)
        if (ThinkingCue.shouldPlay(prefs.thinkingCue, QuietHours.isQuiet(prefs))) {
            thinkingChime()
        }
    }

    /** The "thinking" cue (see [ThinkingCue]): a short beep while Muse composes a reply, at the pairing chime's level so it is clearly audible. */
    private fun thinkingChime() {
        cueTones.beep(
            android.media.AudioManager.STREAM_NOTIFICATION,
            android.media.ToneGenerator.TONE_PROP_BEEP, 200, 50,
        )
    }

    /** The error cue (see [ErrorCue]): a short negative tone when an error is recorded. */
    private fun errorChime() {
        cueTones.beep(
            android.media.AudioManager.STREAM_NOTIFICATION,
            android.media.ToneGenerator.TONE_PROP_NACK, 200, 30,
        )
    }

    internal fun softChime(volumeScale: Float = 1.0f) {
        cueTones.beep(
            android.media.AudioManager.STREAM_NOTIFICATION,
            android.media.ToneGenerator.TONE_PROP_ACK, 200,
            (50 * volumeScale).toInt().coerceIn(0, 100),
        )
    }

    fun stopSpeaking() {
        GadgetState.noteAction("読み上げを止める")
        speaker.stop()
        GadgetState.setFollowUp(false)
    }

    /** Skip the sentence being read and carry on with the next one. */
    fun skipSentence() {
        GadgetState.noteAction("文をスキップ")
        speaker.skipSentence()
    }

    /**
     * Speech loudness for the room right now (1.0 = as set): with auto
     * volume on, the wake listener's learned noise floor scales speech
     * down in quiet rooms (see [AmbientVolume]).
     */
    private fun ambientSpeechFactor(): Float {
        val prefs = Prefs(this)
        if (!prefs.ttsAutoVolume) return 1.0f
        if (!::wakeWord.isInitialized) return 1.0f
        return AmbientVolume.factor(wakeWord.noiseFloor)
    }

    fun togglePlayback() = commands.togglePause()

    fun stopPlayback() = commands.stopPlayer()

    // -- Voice notes (push-to-talk and wake word) ---------------------------------------

    private fun micAllowed() = checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) ==
        android.content.pm.PackageManager.PERMISSION_GRANTED

    /**
     * Start a voice note. Every note ends on silence: once the user stops
     * speaking it is sent right away, whether it was started with the talk
     * button or hands-free. [handsFree] marks the turns nobody pressed a
     * button for (wake word, follow-ups, barge-in); it drives the listening
     * caption and the false-wake bookkeeping in [stopTalking], not the
     * recording end. A follow-up keeps Muse's answer on screen while it
     * listens.
     */
    fun startTalking(handsFree: Boolean = false): Boolean {
        val followUp = GadgetState.followUp.value
        if (GadgetState.micOff.value) {
            GadgetState.setFollowUp(false)
            return false
        }
        if (GadgetState.talk.value == Talk.LISTENING) return true
        if (!micAllowed()) {
            GadgetState.setReply("話すにはマイクの許可が必要です")
            GadgetState.setTalk(Talk.ERROR)
            return false
        }
        // A new voice turn retires the previous turn's on-screen
        // fallback reason (see GadgetState.audioFallback); this
        // turn's own outcome sets a new one if it falls back to
        // audio again.
        GadgetState.setAudioFallback(null)
        // Talking over the previous turn's still-running transcription
        // abandons it (round-2 lightweighting): the decode's result is
        // discarded, never delivered, and this turn proceeds. The
        // native decode in the :stt process can't be interrupted, but
        // nothing waits for it anymore.
        cancelTranscription()
        speaker.stop()
        wakeWord.pause()
        // The wake listener parked its open microphone as it fired
        // (round-5 lightweighting): hand it to the recorder instead
        // of making the note reopen the audio device.
        wakeWord.takeParkedMic()?.let { recorder.adoptPrepared(it) }
        // When this note is headed for on-device transcription, its
        // silence is dropped as it records (see LiveTrimmedNote); the
        // audio fallback then sends that same trimmed note.
        val trimLive = Prefs(this).transcribeOnDevice && SenseVoiceModel.usable(this)
        // Streaming transcription (round-3 lightweighting): the
        // note's final head segments are decoded in the :stt process
        // while recording continues, so most of the decode is done
        // by the time the user stops talking. Opening can decline
        // (download running, low memory, service unreachable) — the
        // note then takes the ordinary after-the-fact path.
        // Round 6: the stream no longer opens up front. Sealed
        // segments go through the note's ShortNoteGate first, and
        // the stream opens only when the note proves long (see
        // onSealedSegment); a short note is decoded one-shot at
        // stop time instead, with no stream open and no per-segment
        // IPC at all.
        noteStream?.abort()
        noteStream = null
        noteGate = null
        // The gate's one-shot/streaming boundary is the learned one
        // (round-7 lightweighting, see AdaptiveNoteThreshold): the
        // value measured decodes have been walking, persisted in
        // Prefs; a fresh install starts at the round-6 default.
        val gate = if (trimLive) ShortNoteGate(Prefs(this).noteGateThresholdBytes) else null
        noteGate = gate
        recorder.sealedConsumer = gate?.let { g -> { segment -> onSealedSegment(g, segment) } }
        val ok = recorder.start(endOnSilence = true, noiseFloor = wakeWord.noiseFloor, trimLive = trimLive) { scope.launch { stopTalking() } }
        if (!ok) {
            recorder.sealedConsumer = null
            if (noteGate === gate) noteGate = null
            wakeWord.resume()
            GadgetState.setReply("マイクを開けませんでした")
            GadgetState.setTalk(Talk.ERROR)
            return false
        }
        // Recogniser pre-warm (round-13 lightweighting): when this
        // note is headed for on-device transcription and the
        // recogniser is not resident — after the :stt idle release
        // or process exit, or before the first note — its 239 MB
        // load otherwise starts only when the note ends, and the
        // user waits out the whole load after talking. Ask for the
        // preload now, so the load runs in parallel with the
        // recording: preloadSenseVoice is fire-and-forget on the
        // service scope, so starting the recording never waits for
        // it, and the :stt process handles its requests on a single
        // thread, so this note's transcription queues behind the
        // in-flight load instead of starting a second one (the
        // engine's build is synchronised besides). A note that ends
        // in silence simply leaves the recogniser resident under
        // the ordinary idle-release rules, and a missing model or a
        // failed load leaves the audio fallback exactly as it was.
        if (trimLive) preloadSenseVoice()
        if (!followUp) {
            GadgetState.setHeard("")
            GadgetState.setReply("")
            GadgetState.setReplyImages(emptyList())
            GadgetState.setReplySource(null)
        }
        GadgetState.setHandsFree(handsFree)
        GadgetState.setTalk(Talk.LISTENING)
        return true
    }

    /**
     * One sealed segment of the current note, routed by its
     * [ShortNoteGate] (round-6 lightweighting): buffered while the
     * note is short; when the gate trips, the stream opens on the
     * shared background pool — opening can wait on the :stt bind,
     * which must never stall the recorder's thread — and everything
     * buffered so far is handed over. A stream that finishes
     * opening after its note ended is abandoned unopened.
     */
    private fun onSealedSegment(gate: ShortNoteGate, segment: ByteArray) {
        when (val offer = gate.offer(segment)) {
            is ShortNoteGate.Offer.OpenStream -> {
                val buffered = offer.buffered
                AppExecutors.scheduler.execute {
                    val stream = SenseVoice.openStream(this)
                    if (stream == null) {
                        gate.streamDeclined()
                        return@execute
                    }
                    if (noteGate !== gate) {
                        stream.abort()
                        return@execute
                    }
                    // Publish before the state flips to STREAMING,
                    // so a stop that reads the gate's verdict always
                    // finds the stream here.
                    noteStream = stream
                    val extra = gate.streamOpened()
                    if (extra == null) {
                        if (noteStream === stream) noteStream = null
                        stream.abort()
                        return@execute
                    }
                    buffered.forEach { stream.offer(it) }
                    extra.forEach { stream.offer(it) }
                }
            }
            is ShortNoteGate.Offer.Forward -> noteStream?.offer(offer.segment)
            ShortNoteGate.Offer.Buffered -> Unit
        }
    }

    fun stopTalking() {
        if (GadgetState.talk.value != Talk.LISTENING) return
        val pcm = recorder.stopPcm()
        recorder.summary?.let { GadgetState.log(it); recorder.summary = null }
        // The note's stream (if one was opened) leaves with the
        // note: finished by sendVoiceTurn when there is a note,
        // abandoned when there isn't. The note's gate resolves
        // first (round-6 lightweighting): a streamed note finishes
        // through its stream with the recorder's tail as before; a
        // short note never opened a stream, and the gate hands
        // back the whole note for the one-shot path.
        val gate = noteGate
        noteGate = null
        recorder.sealedConsumer = null
        var stream: StreamSession? = noteStream
        var sendPcm = pcm
        if (gate != null && pcm != null) {
            when (val f = gate.finish(pcm)) {
                is ShortNoteGate.Finish.Streamed -> stream = noteStream
                is ShortNoteGate.Finish.OneShot -> {
                    stream = null
                    sendPcm = f.pcm
                }
            }
        }
        noteStream = null
        // Pre-create the recorder for the next turn while the wake
        // listener is still paused (round-3 lightweighting), so the
        // next talk starts without recorder setup latency.
        recorder.prepare()
        val wasFollowUp = GadgetState.followUp.value
        val wasHandsFree = GadgetState.handsFree.value
        GadgetState.setFollowUp(false)
        wakeWord.resume()
        if (pcm == null) {
            // Nothing was said: the captured pre-roll goes nowhere —
            // the nothing-spoken gate judges the note alone, and an
            // empty note sends nothing, pre-roll included.
            pendingPreRoll = null
            stream?.abort()
            // A hands-free wake nobody spoke after (and not an unanswered
            // follow-up — that one followed a real conversation): most
            // likely the room tripped the phrase. A run of them earns a
            // sensitivity suggestion (see FalseWakeWatch).
            if (wasHandsFree && !wasFollowUp) noteNoSpeechWake()
            // Nobody answered the follow-up: leave Muse's reply up.
            GadgetState.setTalk(if (wasFollowUp) Talk.REPLIED else Talk.IDLE)
            return
        }
        // Somebody actually spoke: the streak of empty wakes is broken.
        if (::wakeWord.isInitialized) wakeWord.noteSpeechHeard()
        val prefs = Prefs(this)
        if (prefs.falseWakeEvents.isNotEmpty()) prefs.falseWakeEvents = ""
        sendVoiceTurn(sendPcm ?: pcm, stream)
    }

    /**
     * Send a finished voice note. When on-device transcription is on
     * (the 「端末で文字起こしする」 setting — off is the speed-priority
     * mode) and the SenseVoice model is on the device, the note is
     * first transcribed here, on the device, and sent as a text turn:
     * Muse's server-side transcription hears the user's Japanese as
     * English, and the on-device model's Japanese text never goes
     * through it. The transcription runs behind the usual WAITING
     * state, in the :stt process on SenseVoice's own recogniser —
     * nothing is shared with the Vosk wake listener, whose model and
     * recognisers are separate; the listener is still paused for the
     * duration of the decode so the two never fight over the CPU (or
     * the microphone), and re-applied afterwards through the usual
     * path. Any failure — setting off, no verified model, a model
     * download in progress, low memory, a transcription error, an
     * empty transcript — falls back to sending the audio exactly as
     * before, so a turn is never lost to the transcription attempt.
     * ([VoiceTurnRoute] decides.)
     */
    private fun sendVoiceTurn(pcm: ByteArray, stream: StreamSession? = null) {
        // The wake pre-roll (round-4 lightweighting) is consumed by
        // this turn whatever happens. It is prepended ONLY on the
        // audio send paths below: the ring holds the second around
        // the wake — mostly the wake phrase itself — and while the
        // recorder starts after the phrase, the phrase's tail can
        // still clip the request's first syllables. Sending that
        // audio to Muse is harmless (its transcription hears the
        // whole utterance, phrase included, as it always did when a
        // note ran long), but feeding it to the ON-DEVICE
        // transcription would put the wake phrase into the note's
        // text, so the transcribed path never sees it.
        val preRoll = pendingPreRoll
        pendingPreRoll = null
        val enabled = Prefs(this).transcribeOnDevice
        if (!enabled || !SenseVoiceModel.usable(this)) {
            // Not usable (yet): if the files are there but unverified,
            // start the background check so a later turn can transcribe.
            // (Reassemble before aborting: the sealed segments are
            // part of the note the audio fallback sends.)
            val whole = withPreRoll(preRoll, stream?.fullPcm(pcm) ?: pcm)
            stream?.abort()
            val present = SenseVoiceModel.present(this)
            if (enabled && present) SenseVoiceModel.ensureVerification(this)
            // Say on screen why this note went as audio (see
            // AudioFallback): the fallback used to be silent, so a
            // note the server then transcribed in English looked
            // like a mystery. The setting being off is a choice,
            // not a fallback — no line then.
            GadgetState.setAudioFallback(
                if (enabled) VoiceTurnRoute.unusableReason(present).text else null,
            )
            talk(null, VoiceRecorder.wav(whole))
            return
        }
        enterWaiting()
        transcribeJob = scope.launch {
            try {
                wakeWord.pause()
                val heard = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                    runCatching {
                        when {
                            // The note streamed: its head was
                            // decoded during the recording; only the
                            // tail is decoded now, and the fallback
                            // audio is the reassembled whole note.
                            stream != null -> stream.finish(pcm)
                            else -> transcribeOneShot(pcm)
                        }
                    }.getOrNull()
                }
                // A newer turn started over this decode (see
                // cancelTranscription): the transcript is discarded.
                if (!isActive) return@launch
                when (VoiceTurnRoute.decide(modelPresent = true, transcript = heard, enabled = enabled)) {
                    VoiceTurnRoute.Send.TEXT -> {
                        GadgetState.setAudioFallback(null)
                        talk(VoiceTurnRoute.textToSend(heard), null)
                    }
                    // The attempt ran and produced nothing: show the
                    // recorded reason on screen (the generic failure
                    // line when none was recorded), so the audio
                    // fallback is never silent.
                    VoiceTurnRoute.Send.AUDIO -> {
                        GadgetState.setAudioFallback(
                            (SenseVoice.lastFailure ?: AudioFallback.TRANSCRIBE_FAILED).text,
                        )
                        // A streamed note's fallback audio is the
                        // reassembled whole (segments + tail), not
                        // the tail the recorder handed back.
                        talk(
                            null,
                            VoiceRecorder.wav(withPreRoll(preRoll, stream?.fullPcm(pcm) ?: pcm)),
                        )
                    }
                }
            } finally {
                // Safety net: if this job was superseded before it
                // could finish the stream, the claim still ends here
                // (a no-op when finish already ran).
                stream?.abort()
                // Only the still-current transcription job restores
                // the wake listener; a superseded one leaves that to
                // the turn that replaced it.
                if (transcribeJob === currentCoroutineContext()[Job]) {
                    transcribeJob = null
                    wakeWord.resume()
                    applyWakeWord()
                }
            }
        }
    }

    /**
     * The one-shot transcription of a finished note, timed so the
     * short-note gate's boundary learns from it (round-7
     * lightweighting, see [AdaptiveNoteThreshold]): each decode's
     * real-time factor walks the persisted threshold a step toward
     * the boundary this device's speed earns. Only real decodes
     * teach — an empty transcript (a failure that fell back to
     * audio) says nothing about decode speed and is skipped.
     */
    private fun transcribeOneShot(pcm: ByteArray): String {
        val startedMs = System.currentTimeMillis()
        val heard = SenseVoice.transcribe(
            this, pcm, recorder.lastFrameRms(),
            ambientRms = wakeWord.noiseFloor.toDouble(),
        )
        if (heard.isNotBlank()) {
            val rtf = AdaptiveNoteThreshold.rtfOf(pcm.size, System.currentTimeMillis() - startedMs)
            if (rtf > 0.0) {
                val prefs = Prefs(this)
                prefs.noteGateThresholdBytes =
                    AdaptiveNoteThreshold.updatedThreshold(prefs.noteGateThresholdBytes, rtf)
            }
        }
        return heard
    }

    /**
     * Abandon the previous turn's running transcription (see
     * [startTalking]): cancel its job and tell the :stt process, so
     * the decode's result is discarded on both sides. The wake
     * listener is deliberately NOT resumed here — the new turn is
     * about to pause it again for its own recording.
     */
    private fun cancelTranscription() {
        val job = transcribeJob ?: return
        transcribeJob = null
        job.cancel()
        SenseVoice.cancelCurrent()
    }

    /**
     * Build the SenseVoice recogniser ahead of the first note (it is
     * then kept resident in the :stt process; see SenseVoice). Called
     * once the service is up, when the model download completes, and
     * when the model's background verification passes, so the first
     * usable note is followed by a ready recogniser rather than a
     * slow first note.
     */
    fun preloadSenseVoice() {
        preloadPending = false
        scope.launch {
            if (Prefs(this@GadgetService).transcribeOnDevice) {
                awaitWakeModelLoaded()
                runCatching { SenseVoice.preload(this@GadgetService) }
            }
        }
    }

    /**
     * Serialised model loading (round-8 lightweighting): the wake
     * model (48 MB) and the SenseVoice model (239 MB) both expand
     * into memory at startup; on a 1 GB device their peaks must
     * not overlap. When the wake listener is set to run and its
     * model is present, the preload waits — bounded — for the
     * listener's load to finish (see WakeWord's onModelLoaded).
     * When the listener is off, or its model was already loaded,
     * there is nothing to wait for; the bound (30 s) means a
     * wedged wake load can delay the preload, never block it.
     */
    private suspend fun awaitWakeModelLoaded() {
        if (!::wakeWord.isInitialized) return
        val prefs = Prefs(this)
        if (!prefs.wakeWordEnabled || prefs.micOff) return
        if (!wakeWord.modelPresent) return
        if (wakeModelReady.count == 0L) return
        withContext(Dispatchers.IO) {
            runCatching { wakeModelReady.await(30, java.util.concurrent.TimeUnit.SECONDS) }
        }
    }

    /** [pcm] with the wake pre-roll in front of it (audio send paths only). */
    private fun withPreRoll(preRoll: ByteArray?, pcm: ByteArray): ByteArray =
        if (preRoll == null || preRoll.isEmpty()) pcm else preRoll + pcm

    /**
     * Ask for the recogniser preload, honouring its preferred moments
     * (round-4 lightweighting): building the 230 MB recogniser
     * competes with whatever the user is doing, so a preload that
     * isn't urgent waits for charging or a screen-off moment instead
     * of barging in. A user-initiated start still preloads at once
     * (the user is here to talk), and a deferred preload is capped —
     * after [PreloadTiming.MAX_DEFER_MS] it goes ahead anyway, so
     * the first note of the day is never slow just because the
     * device never charged. Screen/power changes re-ask via the
     * receivers registered in onCreate.
     */
    private fun requestPreload() {
        if (!Prefs(this).transcribeOnDevice || !SenseVoiceModel.present(this)) {
            preloadPending = false
            preloadDeferredSince = 0L
            return
        }
        if (preloadDeferredSince == 0L) preloadDeferredSince = System.currentTimeMillis()
        val deferredMs = System.currentTimeMillis() - preloadDeferredSince
        val pm = getSystemService(android.os.PowerManager::class.java)
        val go = PreloadTiming.shouldPreloadNow(
            entry = startEntry,
            charging = isCharging(),
            screenOff = pm?.isInteractive == false,
            powerSave = pm?.isPowerSaveMode == true,
            deferredMs = deferredMs,
        )
        if (go) {
            preloadDeferredSince = 0L
            preloadSenseVoice()
        } else {
            preloadPending = true
            // The cap has to land even if no power/screen event ever
            // arrives: re-ask when it expires.
            scope.launch {
                delay(PreloadTiming.MAX_DEFER_MS)
                if (preloadPending) requestPreload()
            }
        }
    }

    /** Charging right now, from the sticky battery intent. */
    private fun isCharging(): Boolean {
        val intent = registerReceiver(null, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val status = intent?.getIntExtra(android.os.BatteryManager.EXTRA_STATUS, -1) ?: -1
        return status == android.os.BatteryManager.BATTERY_STATUS_CHARGING ||
            status == android.os.BatteryManager.BATTERY_STATUS_FULL
    }

    /**
     * System memory pressure: ask the :stt process to hand the
     * SenseVoice recogniser's memory back (see [SenseVoiceMemory]).
     * When on-device transcription is off this touches nothing — the
     * :stt process was never started and no recogniser code has run.
     */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // The stream batch's memory-pressure input (round-9
        // lightweighting, see StreamBatchPolicy): critical at
        // STAGE_ALL or deeper, cleared when a lighter level arrives.
        memoryCritical = MemoryStages.stageFor(level) >= MemoryStages.STAGE_ALL
        // Staged release (round-3 lightweighting): light pressure
        // sheds the decoded-image cache first — pure CPU to rebuild —
        // and only real pressure also hands the recogniser back.
        when (MemoryStages.stageFor(level)) {
            MemoryStages.STAGE_DEEP -> {
                ImageCache.clear()
                if (Prefs(this).transcribeOnDevice) SenseVoice.releaseForTrim(level)
                // The deepest rung (round-8 lightweighting): the
                // retained holders that are pure rebuild cost —
                // the blob's rendered sounds and the wake-grammar
                // cache files — go too.
                blobSounds.clearCache()
                runCatching { GrammarCache.clear(java.io.File(WakeModel.dir(this).parentFile ?: WakeModel.dir(this), "wake-grammar-cache")) }
            }
            MemoryStages.STAGE_ALL -> {
                ImageCache.clear()
                if (Prefs(this).transcribeOnDevice) SenseVoice.releaseForTrim(level)
            }
            MemoryStages.STAGE_IMAGES -> ImageCache.evictHalf()
            else -> if (Prefs(this).transcribeOnDevice) SenseVoice.releaseForTrim(level)
        }
    }

    /**
     * Thermal state for the stream batch (round-9 lightweighting,
     * see [StreamBatchPolicy]): the same watch [SttService] keeps
     * for the decoder in the :stt process, kept here for the
     * recorder's batch provider. API 29+ only, exactly like
     * SttService.watchThermal; below that the status stays NONE
     * and the batch stays normal.
     */
    private fun watchThermalForStreamBatch() {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.Q) return
        val pm = getSystemService(android.os.PowerManager::class.java) ?: return
        runCatching {
            thermalStatus = pm.currentThermalStatus
            pm.addThermalStatusListener(
                { r -> AppExecutors.scheduler.execute(r) },
                android.os.PowerManager.OnThermalStatusChangedListener { status -> thermalStatus = status },
            )
        }
    }

    /**
     * One more wake that heard no voice: record it, and when they bunch
     * up, suggest (never apply) a stricter wake sensitivity — on screen
     * and in the log, at most once an hour.
     */
    private fun noteNoSpeechWake() {
        // The segment gate's false-trigger backoff hears about it
        // too (round-9 lightweighting, see GateBackoff).
        if (::wakeWord.isInitialized) wakeWord.noteNoSpeechWake()
        val prefs = Prefs(this)
        val now = System.currentTimeMillis()
        val events = FalseWakeWatch.record(FalseWakeWatch.decode(prefs.falseWakeEvents), now)
        prefs.falseWakeEvents = FalseWakeWatch.encode(events)
        if (!FalseWakeWatch.shouldSuggest(events, prefs.wakeSensitivity, prefs.falseWakeSuggestedMs, now)) return
        prefs.falseWakeSuggestedMs = now
        val next = FalseWakeWatch.stricter(prefs.wakeSensitivity)
        val msg = "ウェイクワードが続けて反応しましたが、声が聞こえませんでした。テレビなどの音に反応しているかもしれません。" +
            "設定の「ウェイクワード」で感度を「${next.label}」に下げると、誤反応が減ります"
        GadgetState.log(msg)
        GadgetState.say(msg, 30)
    }

    fun micLevel(): Float = recorder.level

    // -- The blob's view of the room ------------------------------------------------------

    @Volatile
    private var lastStartle = 0L

    /** A bang the wake-word listener heard: the blob jumps, unless the Echo itself is making noise. */
    private fun onLoudNoise() {
        val now = System.currentTimeMillis()
        if (now - lastStartle < 20_000) return
        if (GadgetState.speaking.value || GadgetState.talk.value != Talk.IDLE || GadgetState.ringing.value ||
            GadgetState.nowPlaying.value != null || WatchState.tvPlaying.value) return
        lastStartle = now
        GadgetState.react(Reaction.STARTLE)
    }

    /** Commands on the laptop and TV make the blob look over, then nod (worked) or shake its head (didn't). */
    private suspend fun runWatched(command: String, params: kotlinx.serialization.json.JsonObject, timeoutMs: Long?): kotlinx.serialization.json.JsonObject {
        val watched = command.startsWith("laptop.") || command.startsWith("tv.")
        if (!watched) return commands.run(command, params, timeoutMs)
        GadgetState.setWorkingOn(command)
        try {
            val result = commands.run(command, params, timeoutMs)
            val ok = (result["ok"] as? kotlinx.serialization.json.JsonPrimitive)?.content == "true"
            GadgetState.react(if (ok) Reaction.NOD else Reaction.SHAKE)
            return result
        } finally {
            GadgetState.setWorkingOn(null)
        }
    }

    /** National Weather Service alerts: shown while active, and new ones announced once (overnight only the dangerous ones). */
    private suspend fun watchAlerts() {
        val prefs0 = Prefs(this)
        val announced = prefs0.announcedAlerts.toMutableSet()
        while (true) {
            val prefs = Prefs(this)
            val list = weatherAlerts.fetch(prefs.weatherLat, prefs.weatherLon)
            if (list != null) {
                val now = System.currentTimeMillis()
                val active = list.filter { it.endsMs == 0L || it.endsMs > now }
                GadgetState.setAlerts(active)
                // Forget closed banners once their alerts are over.
                val stillClosed = GadgetState.dismissedAlerts.value.intersect(active.map { it.id }.toSet())
                if (stillClosed != GadgetState.dismissedAlerts.value) {
                    GadgetState.setDismissedAlerts(stillClosed)
                    prefs.dismissedAlerts = stillClosed
                }
                val fresh = active.filter { it.id !in announced }
                if (fresh.isNotEmpty()) {
                    announced += fresh.map { it.id }
                    // Keep the remembered set small: only alerts still active.
                    announced.retainAll(active.map { it.id }.toSet())
                    prefs.announcedAlerts = announced
                    val quiet = QuietHours.isQuiet(prefs)
                    val worth = fresh.filter { !quiet || it.severity.equals("Extreme", true) }
                    if (worth.isNotEmpty()) {
                        GadgetState.log("気象警報： ${worth.joinToString { it.event }}")
                        GadgetState.react(Reaction.STARTLE)
                        if (prefs.speakReplies && GadgetState.talk.value == Talk.IDLE && !GadgetState.speaking.value) {
                            speaker.speak("天気警報。" + worth.joinToString("。") { alertSpoken(it) })
                        }
                    }
                }
            }
            delay(if (GadgetState.alerts.value.isEmpty()) 15 * 60_000L else 5 * 60_000L)
        }
    }

    private fun alertSpoken(a: com.rusty.museecho.integrations.WeatherAlert): String {
        val until = if (a.endsMs > 0) "（" + java.text.SimpleDateFormat("H時", java.util.Locale.JAPANESE).format(java.util.Date(a.endsMs)) + "まで）" else ""
        return "${a.event}$until"
    }

    /** Today's reminders: the blob taps its note and shows each one as its time comes. */
    private suspend fun watchReminders() {
        val shown = mutableSetOf<String>()
        while (true) {
            delay(30_000)
            val day = reminders.value.value
            val today = java.time.LocalDate.now().toString()
            if (day.date != today) {
                if (day.items.isNotEmpty() && day.date.isNotEmpty()) reminders.clear()
                continue
            }
            val cal = java.util.Calendar.getInstance()
            val nowMin = cal.get(java.util.Calendar.HOUR_OF_DAY) * 60 + cal.get(java.util.Calendar.MINUTE)
            day.items.forEach { r ->
                val at = BlobBrain.minutesOfDay(r.time) ?: return@forEach
                val key = "$today ${r.time} ${r.text}"
                if (nowMin in at..at + 5 && shown.add(key)) {
                    GadgetState.log("リマインダーの時間です")
                    GadgetState.react(Reaction.NUDGE)
                    GadgetState.say("リマインダー: ${r.text}", 300)
                    if (!QuietHours.isQuiet(Prefs(this))) softChime()
                    bringToFront(force = false)
                }
            }
            // Countdowns and schoolwork: forget what has passed.
            specialDays.prune(java.time.LocalDate.now())
            assignments.prune(java.time.LocalDate.now())
        }
    }

    lateinit var chores: Chores
        private set
    private val blobSounds = BlobSounds()

    /** Very quiet, and never while it could get in the way: quiet hours, talking, listening, music, ringing. */
    private fun playBlobSound(sound: BlobSound) {
        val ui = sound.name.startsWith("UI_")
        if (!(if (ui) Prefs(this).uiSounds else Prefs(this).blobSounds) || isQuietNow() || GadgetState.speaking.value || GadgetState.ringing.value ||
            GadgetState.talk.value == Talk.LISTENING || GadgetState.nowPlaying.value != null
        ) return
        blobSounds.play(sound)
    }

    /** Restores the newest Latitude backup, then restarts the app so everything reloads it. */
    fun restoreFromBackup(onResult: (String) -> Unit) {
        scope.launch {
            val problem = chores.restore()
            if (problem != null) {
                onResult(problem)
                return@launch
            }
            onResult("復元しました。再起動します…")
            delay(1_500)
            getSharedPreferences("museecho", MODE_PRIVATE).edit().putLong("last_crash_relaunch", 0).commit()
            ErrorLog.scheduleRelaunch(this@GadgetService)
            android.os.Process.killProcess(android.os.Process.myPid())
        }
    }

    /**
     * Settings changed from the laptop (echo-hub's /settings page). Only known keys; each is
     * saved and applied the same way as from Setup. Returns what was applied.
     */
    fun applySettings(changes: kotlinx.serialization.json.JsonObject): List<String> {
        val p = Prefs(this)
        val done = mutableListOf<String>()
        fun str(k: String) = (changes[k] as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it.isString }?.content
        fun bool(k: String) = (changes[k] as? kotlinx.serialization.json.JsonPrimitive)?.content?.toBooleanStrictOrNull()
        fun num(k: String) = (changes[k] as? kotlinx.serialization.json.JsonPrimitive)?.content?.toDoubleOrNull()
        str("clock_face")?.let { v -> p.clockFace = v; GadgetState.setClockFace(v); done += "clock_face" }
        str("frame_clock")?.let { v -> p.frameClock = v; GadgetState.setFrameClock(v); done += "frame_clock" }
        str("night_scene")?.let { v -> p.nightScene = v; GadgetState.setNightScene(v); done += "night_scene" }
        str("theme")?.let { v -> p.theme = v; GadgetState.setTheme(v); done += "theme" }
        str("background")?.let { v -> p.background = v; GadgetState.setBackground(v); done += "background" }
        (changes["page_order"] as? kotlinx.serialization.json.JsonArray)?.let { arr ->
            p.pageOrder = arr.mapNotNull { (it as? kotlinx.serialization.json.JsonPrimitive)?.content }
            GadgetState.setPages(p.pageOrder, p.pagesHidden); done += "page_order"
        }
        (changes["pages_hidden"] as? kotlinx.serialization.json.JsonArray)?.let { arr ->
            p.pagesHidden = arr.mapNotNull { (it as? kotlinx.serialization.json.JsonPrimitive)?.content }.toSet()
            GadgetState.setPages(p.pageOrder, p.pagesHidden); done += "pages_hidden"
        }
        num("still_minutes")?.let { v -> setStill(v.toInt()); done += "still_minutes" }
        num("quiet_minutes")?.let { v ->
            p.quietUntil = when { v < 0 -> Long.MAX_VALUE; v == 0.0 -> 0L; else -> System.currentTimeMillis() + (v * 60_000).toLong() }
            GadgetState.setQuiet(isQuietNow())
            done += "quiet_minutes"
        }
        str("blob_name")?.let { v -> p.blobName = v; GadgetState.setBlobName(p.blobName); done += "blob_name" }
        bool("blob_room")?.let { v -> p.blobRoom = v; life.loadRoom(); done += "blob_room" }
        bool("blob_friend")?.let { v -> p.blobFriend = v; if (!v) life.endVisit(); done += "blob_friend" }
        bool("day_night_look")?.let { v -> p.dayNightLook = v; GadgetState.setLooks(p); done += "day_night_look" }
        bool("ambience")?.let { v -> p.ambience = v; GadgetState.setLooks(p); done += "ambience" }
        bool("ui_sounds")?.let { v -> p.uiSounds = v; done += "ui_sounds" }
        bool("thinking_cue")?.let { v -> p.thinkingCue = v; done += "thinking_cue" }
        bool("error_cue")?.let { v -> p.errorCue = v; done += "error_cue" }
        bool("pairing_cue")?.let { v -> p.pairingCue = v; done += "pairing_cue" }
        str("guest_wifi_ssid")?.let { v -> p.guestWifiSsid = v; GadgetState.setGuestWifi(p.guestWifiSsid.isNotBlank()); done += "guest_wifi_ssid" }
        str("guest_wifi_pass")?.takeIf { it.isNotEmpty() }?.let { v -> p.guestWifiPass = v; done += "guest_wifi_pass" }
        str("guest_wifi_sec")?.takeIf { it in setOf("WPA", "WEP", "nopass") }?.let { v -> p.guestWifiSec = v; done += "guest_wifi_sec" }
        bool("weather_accents")?.let { v -> p.weatherAccents = v; GadgetState.setLooks(p); done += "weather_accents" }
        str("user_name")?.let { v -> p.userName = v; GadgetState.setLooks(p); done += "user_name" }
        bool("puff_sniffles")?.let { v -> p.puffSniffles = v; if (!v) life.friends.stopSniffles(); done += "puff_sniffles" }
        bool("puff_away_sleepovers")?.let { v -> p.puffAwaySleepovers = v; done += "puff_away_sleepovers" }
        bool("puff_house_build")?.let { v -> p.puffHouseBuild = v; done += "puff_house_build" }
        bool("laptop_break")?.let { v -> p.laptopBreak = v; done += "laptop_break" }
        bool("warm_evenings")?.let { v -> p.warmEvenings = v; if (!v) GadgetState.setWarmth(0f); done += "warm_evenings" }
        bool("bedtime_hint")?.let { v -> p.bedtimeHint = v; done += "bedtime_hint" }
        bool("room_sense")?.let { v -> p.roomSense = v; done += "room_sense" }
        bool("wellness_water")?.let { v -> p.wellnessWater = v; done += "wellness_water" }
        bool("wellness_stretch")?.let { v -> p.wellnessStretch = v; done += "wellness_stretch" }
        bool("wellness_eyes")?.let { v -> p.wellnessEyes = v; done += "wellness_eyes" }
        num("wellness_start")?.let { v -> p.wellnessStart = v.toInt().coerceIn(0, 23); done += "wellness_start" }
        num("wellness_end")?.let { v -> p.wellnessEnd = v.toInt().coerceIn(1, 24); done += "wellness_end" }
        (changes["routines"] as? kotlinx.serialization.json.JsonArray)?.let { arr ->
            val list = arr.mapNotNull { e ->
                val o = e as? kotlinx.serialization.json.JsonObject ?: return@mapNotNull null
                fun s(k: String) = (o[k] as? kotlinx.serialization.json.JsonPrimitive)?.content?.trim().orEmpty()
                com.rusty.museecho.integrations.Routine(
                    id = s("id").ifBlank { java.util.UUID.randomUUID().toString().take(8) },
                    time = s("time"), label = s("label"), prompt = s("prompt"),
                    days = (o["days"] as? kotlinx.serialization.json.JsonArray)?.mapNotNull { (it as? kotlinx.serialization.json.JsonPrimitive)?.content }.orEmpty(),
                    enabled = (o["enabled"] as? kotlinx.serialization.json.JsonPrimitive)?.content != "false",
                )
            }
            routines.set(list)
            done += "routines"
        }
        num("frame_delay_min")?.let { v -> p.frameDelayMin = v.toInt().coerceIn(0, 120); done += "frame_delay_min" }
        num("blob_energy")?.let { v -> p.blobEnergy = v.toFloat().coerceIn(0f, 1f); GadgetState.setBlobEnergy(p.blobEnergy); done += "blob_energy" }
        bool("blob_sounds")?.let { v -> p.blobSounds = v; done += "blob_sounds" }
        bool("speak_replies")?.let { v -> p.speakReplies = v; done += "speak_replies" }
        bool("follow_up")?.let { v -> p.followUp = v; done += "follow_up" }
        bool("come_to_front")?.let { v -> p.comeToFront = v; done += "come_to_front" }
        bool("return_to_front")?.let { v -> p.returnToFront = v; done += "return_to_front" }
        bool("show_server_pill")?.let { v -> p.showServerPill = v; WatchState.setServerPill(v); done += "show_server_pill" }
        val brightnessModeKey = str("brightness_mode")
        if (brightnessModeKey != null) {
            p.brightnessMode = BrightnessMode.fromKey(brightnessModeKey)
            done += "brightness_mode"
        } else {
            // Old backups / hub payloads only carry auto_brightness: true
            // meant the app's own sensor curve, false the system default.
            bool("auto_brightness")?.let { v ->
                p.brightnessMode = BrightnessMode.fromLegacyAuto(v)
                done += "brightness_mode"
            }
        }
        num("manual_brightness")?.let { v -> p.manualBrightness = v.toFloat().coerceIn(0f, 1f); done += "manual_brightness" }
        bool("laptop_notifications")?.let { v -> p.laptopNotifications = v; done += "laptop_notifications" }
        str("wake_sensitivity")?.let { v ->
            WakeWord.Sensitivity.entries.firstOrNull { it.name == v }?.let { setWakeSensitivity(it); done += "wake_sensitivity" }
        }
        num("guest_hours")?.let { v -> setGuestMode(v.toInt()); done += "guest_hours" }
        (changes["quick_actions"] as? kotlinx.serialization.json.JsonArray)?.let { arr ->
            val list = arr.mapNotNull { e ->
                val o = e as? kotlinx.serialization.json.JsonObject ?: return@mapNotNull null
                fun s(k: String) = (o[k] as? kotlinx.serialization.json.JsonPrimitive)?.content?.trim().orEmpty()
                if (s("label").isEmpty() || s("prompt").isEmpty()) null else com.rusty.museecho.integrations.QuickAction(s("label").take(20), s("prompt").take(300))
            }.take(4)
            if (list.isNotEmpty()) { quickActions.set(list); done += "quick_actions" }
        }
        // Morning / afternoon / evening sets (an empty list hands that part of the day back to the all-day buttons).
        (changes["quick_sets"] as? kotlinx.serialization.json.JsonObject)?.forEach { (period, v) ->
            val arr = v as? kotlinx.serialization.json.JsonArray ?: return@forEach
            val list = arr.mapNotNull { e ->
                val o = e as? kotlinx.serialization.json.JsonObject ?: return@mapNotNull null
                fun s(k: String) = (o[k] as? kotlinx.serialization.json.JsonPrimitive)?.content?.trim().orEmpty()
                if (s("label").isEmpty() || s("prompt").isEmpty()) null else com.rusty.museecho.integrations.QuickAction(s("label").take(18), s("prompt").take(500))
            }
            quickSets.set(period, list)
            done += "quick_sets.$period"
        }
        if (done.isNotEmpty()) GadgetState.log("ノートPCからの設定： ${done.joinToString()}")
        return done
    }

    /** Keeps the quick-action row on this part of the day's set (checked every minute and on edits). */
    private suspend fun pickQuickActions() {
        kotlinx.coroutines.flow.combine(quickActions.value, quickSets.value, kotlinx.coroutines.flow.flow {
            while (true) {
                emit(java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY))
                delay(60_000)
            }
        }.distinctUntilChanged()) { all, sets, hour -> sets.forHour(hour).ifEmpty { all } }
            .collect { GadgetState.setQuickNow(it) }
    }

    /** The forecast page's data (fetched while that page is on screen). */
    suspend fun fetchForecast(): com.rusty.museecho.integrations.Forecast? {
        val p = Prefs(this)
        return weather.forecast(p.weatherLat, p.weatherLon)
    }

    /** A reply to the laptop: onto its clipboard, with a desktop notification saying so. */
    suspend fun sendToLaptop(text: String): Boolean {
        val ok = laptop.command("SET_CLIPBOARD", stringArg = text)
        if (ok) {
            val preview = text.replace(WS_RUN, " ").take(120)
            laptop.command("DISPLAY_MESSAGE", stringArg = "From ${GadgetState.museName.value} (copied to the clipboard): $preview" +
                if (text.length > 120) "…" else "")
            GadgetState.log("ノートPCに返信を送りました")
        }
        return ok
    }

    /** Routines: each one asks Muse its request at its time (once per day per routine). */
    private suspend fun runRoutines() {
        val ran = HashSet<String>()
        while (true) {
            val now = java.time.LocalDateTime.now()
            val hhmm = "%02d:%02d".format(now.hour, now.minute)
            for (r in routines.value.value.items) {
                if (!r.enabled || r.time != hhmm) continue
                if (r.days.isNotEmpty() && now.dayOfWeek.name !in r.days) continue
                if (!ran.add("${now.toLocalDate()} ${r.id} $hhmm")) continue
                GadgetState.log("ルーティン： ${r.label}")
                bringToFront(force = false)
                talk(r.prompt, null, label = "⏰ ${r.label}")
            }
            delay(20_000)
        }
    }

    /**
     * Wellness nudges in the chosen hours: water hourly, a stretch every 50 minutes, eyes
     * every 20 (look 20 feet away for 20 seconds). A bubble and a little move; never spoken,
     * and skipped while something else is going on.
     */
    private suspend fun wellnessNudges() {
        var lastWater = System.currentTimeMillis()
        var lastStretch = System.currentTimeMillis()
        var lastEyes = System.currentTimeMillis()
        while (true) {
            delay(60_000)
            val p = Prefs(this)
            val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
            val now = System.currentTimeMillis()
            val inHours = hour >= p.wellnessStart && hour < p.wellnessEnd
            val busy = GadgetState.talk.value != Talk.IDLE || GadgetState.speaking.value || GadgetState.ringing.value ||
                GadgetState.screen.value !is Screen.Idle || isQuietNow()
            if (!inHours || busy) {
                // Restart the clocks so the first nudge comes a full interval into the window.
                if (!inHours) { lastWater = now; lastStretch = now; lastEyes = now }
                continue
            }
            when {
                p.wellnessWater && now - lastWater >= 60 * 60_000L -> {
                    lastWater = now
                    DayLog.nudged()
                    GadgetState.react(Reaction.NUDGE)
                    GadgetState.hold(HeldItem.COFFEE, "", 1)
                    GadgetState.say("💧 水を飲む時間です！", 30)
                }
                p.wellnessStretch && now - lastStretch >= 50 * 60_000L -> {
                    lastStretch = now
                    DayLog.nudged()
                    GadgetState.react(Reaction.STRETCH)
                    GadgetState.say("🙆 立って1分間ストレッチしましょう！", 30)
                }
                p.wellnessEyes && now - lastEyes >= 20 * 60_000L -> {
                    lastEyes = now
                    DayLog.nudged()
                    GadgetState.react(Reaction.PEEK)
                    GadgetState.say("👀 目を休めましょう: 20秒間、遠くを見てください。", 25)
                }
            }
        }
    }

    // -- Remote pages ---------------------------------------------------------------------

    fun tvAvailable() = roku.savedIp != null

    suspend fun tvKey(key: String): Boolean = roku.ip()?.let { roku.keypress(it, key) } ?: false

    suspend fun tvApps(): List<Pair<String, String>> = roku.ip()?.let { ip -> roku.apps(ip).map { it.id to it.name } }.orEmpty()

    suspend fun tvLaunch(id: String): Boolean = roku.ip()?.let { roku.launch(it, id) } ?: false

    suspend fun laptopShortcuts(): List<Pair<String, String>> = laptop.shortcuts().map { it.key to it.label }

    suspend fun laptopShortcut(key: String): String {
        val (ok, msg) = laptop.run(key)
        return if (ok) "✓ ${msg.ifBlank { "完了" }}".take(80) else "✗ ${msg.take(80)}"
    }

    /** The touch pad: a timer for [ms]. Returns null, or what was wrong. */
    fun addTimerByTouch(ms: Long): String? = runCatching {
        val t = timers.addTimer(ms, "")
        GadgetState.react(Reaction.HOP)
        GadgetState.say("⏱ ${t.label} を開始しました", 4)
        null
    }.getOrElse { it.message ?: "そのタイマーをセットできませんでした" }

    /** The touch pad: an alarm at [time] ("7:30 am") on [days] (none = once). */
    fun addAlarmByTouch(time: String, days: List<String>): String? = runCatching {
        val a = timers.addAlarm(time, "アラーム", days)
        GadgetState.react(Reaction.HOP)
        GadgetState.say("⏰ アラームをセットしました", 5)
        null
    }.getOrElse { it.message ?: "そのアラームをセットできませんでした" }

    /** Music on the laptop from its chip: a command, then a fresh status for the chip. */
    fun laptopMedia(command: String, intArg: Int = 0) {
        scope.launch {
            laptop.command(command, intArg)
            kotlinx.coroutines.delay(400)
            laptop.status()?.let { GadgetState.setLaptopStatus(it) }
        }
    }

    /** Guest mode for [hours] (0 turns it off). */
    fun setGuestMode(hours: Int) {
        val until = if (hours <= 0) 0L else System.currentTimeMillis() + hours.coerceAtMost(24) * 3_600_000L
        Prefs(this).guestUntil = until
        GadgetState.setGuestUntil(until)
        GadgetState.log(if (until == 0L) "ゲストモードをオフにしました" else "ゲストモードをオンにしました（$hours 時間）")
    }

    /** The blob acts out the quick action you tapped. */
    fun quickActionReaction(label: String) {
        val l = label.lowercase()
        when {
            // (A sleepover invites a friend instead; Pixel does that.)
            "sleepover" in l -> GadgetState.react(Reaction.HOP)
            "night" in l || "bed" in l || "sleep" in l -> goodnight()
            "movie" in l || "film" in l || "tv" in l -> {
                // Popcorn for the length of a film (not saved: Pixel's own style comes back after).
                val now = System.currentTimeMillis()
                val current = GadgetState.style.value.takeIf { it.active(now) } ?: BlobStyle()
                GadgetState.setStyle(current.copy(accessory = Accessory.POPCORN, untilMs = now + 3 * 3_600_000L))
                GadgetState.react(Reaction.HOP)
            }
            "out" in l || "leav" in l || "bye" in l -> {
                GadgetState.react(Reaction.WAVE)
                GadgetState.hold(HeldItem.SUITCASE, "", 10)
                GadgetState.say("バイバイ！👋", 10)
            }
            "what" in l || "news" in l || "brief" in l -> GadgetState.setMood(Mood.CURIOUS, 20)
            else -> GadgetState.react(Reaction.NOD)
        }
    }

    /** Yawn, wave, tuck in, then fade the screen out over a minute and sleep until touched. */
    /** Run [block] on the service's own scope (outlives a command's timeout). */
    fun scopeLaunch(block: suspend () -> Unit) = scope.launch { block() }

    fun goodnight() = scope.launch {
        // A one-line bedtime story first, in its bubble while it settles down.
        if (::life.isInitialized) GadgetState.say(life.friends.bedtimeStory(), 20)
        GadgetState.react(Reaction.YAWN)
        delay(Reaction.YAWN.ms)
        GadgetState.react(Reaction.WAVE)
        delay(Reaction.WAVE.ms)
        GadgetState.setTuckedIn(true)
        GadgetState.react(Reaction.TUCK_IN)
        delay(Reaction.TUCK_IN.ms + 4_000)
        val steps = 60
        for (i in 0..steps) {
            if (!GadgetState.tuckedIn.value) {
                GadgetState.setDim(null)
                return@launch
            }
            GadgetState.setDim(1f - 0.97f * i / steps)
            delay(1_000)
        }
        // Stays at the bottom of the fade (asleep) until a touch untucks it.
        if (GadgetState.tuckedIn.value) GadgetState.setDim(GOODNIGHT_DIM) else GadgetState.setDim(null)
    }

    // -- Room sense ----------------------------------------------------------------------

    /** The lights went off: at night, that's bedtime. */
    private fun onRoomDark() {
        if (!Prefs(this).roomSense) return
        val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        if (!(isQuietNow() || hour >= 21 || hour < 5)) return
        if (GadgetState.tuckedIn.value || GadgetState.asleep.value || GadgetState.ringing.value ||
            GadgetState.talk.value == Talk.LISTENING || GadgetState.talk.value == Talk.SENDING || GadgetState.speaking.value
        ) return
        GadgetState.log("部屋の様子： 夜で暗くなったので眠ります")
        DayLog.event("the lights went off, so I went to sleep", "sleep")
        goodnight()
    }

    /** The lights came on in the morning: wake up and stretch. */
    /**
     * Room sense: the lights are on on a morning that's still in quiet hours (before 7 by default). The
     * morning starts now: quiet hours end for today (normal brightness, wake word, voice), back tonight.
     */
    /** Since when the room's been lit (0 = it isn't); the light sensor only reports changes, so the watchdog times it. */
    @Volatile private var litSince = 0L
    private var lastLuxSaved = 0L

    private fun morningStartsEarly() {
        val p = Prefs(this)
        val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        if (!p.roomSense || hour !in 5..11 || !isQuietNow() || System.currentTimeMillis() < p.quietUntil) return
        val end = QuietHours.parse(p.quietEnd) ?: return
        val endMs = java.time.LocalDate.now().atTime(end).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        if (endMs <= System.currentTimeMillis()) return
        p.quietSkipUntil = endMs
        GadgetState.log("部屋の様子： おやすみ時間の終わり前に明かりがついたので、朝を始めます")
    }

    private fun onLightsOn() {
        if (!Prefs(this).roomSense) return
        val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        morningStartsEarly()
        if (hour !in 5..11 || !(GadgetState.tuckedIn.value || GadgetState.asleep.value)) return
        GadgetState.log("部屋の様子： 朝に明かりがついたので起きます")
        DayLog.event("the lights came on and I woke up", "wake")
        GadgetState.setTuckedIn(false)
        GadgetState.setDim(null)
        GadgetState.lastTouch = System.currentTimeMillis()
        GadgetState.setAsleep(false)
        scope.launch {
            delay(800)
            GadgetState.react(Reaction.YAWN)
            delay(Reaction.YAWN.ms)
            GadgetState.react(Reaction.STRETCH)
            GadgetState.say("おはよう！☀️", 20)
        }
    }

    // -- The settings page's journal -------------------------------------------------------

    @OptIn(kotlinx.coroutines.FlowPreview::class)
    private suspend fun postJournal() {
        delay(30_000)
        // Soon after Puff's world changes (a letter, a sticker…) so the phone hears quickly, and every 5 minutes anyway.
        scope.launch {
            GadgetState.friends.debounce(20_000).collect {
                if (System.currentTimeMillis() - lastJournalMs > 60_000) postJournalOnce()
            }
        }
        // And when the agenda or its leave times change, so the phone's alerts are current.
        scope.launch {
            GadgetState.leaveBy.drop(1).debounce(10_000).collect { postJournalOnce() }
        }
        scope.launch {
            agenda.value.drop(1).debounce(10_000).collect { postJournalOnce() }
        }
        while (true) {
            if (System.currentTimeMillis() - lastJournalMs > 4 * 60_000L) postJournalOnce()
            delay(5 * 60_000L)
        }
    }

    @Volatile private var lastJournalMs = 0L

    suspend fun postJournalOnce() {
        lastJournalMs = System.currentTimeMillis()
        val json = kotlinx.serialization.json.Json
        hub.postJournal(kotlinx.serialization.json.buildJsonObject {
            put("day", json.parseToJsonElement(json.encodeToString(DayFacts.serializer(), DayLog.today())))
            put("room", kotlinx.serialization.json.JsonArray(GadgetState.room.value.map { kotlinx.serialization.json.JsonPrimitive(it) }))
            put("friends", json.parseToJsonElement(json.encodeToString(FriendsData.serializer(), GadgetState.friends.value.copy(today = emptyMap()))))
            put("street", life.friends.streetInfo())
            // The agenda page, with when to leave for events that have an address (for the phone's agenda and alerts).
            put("agenda", agenda.value.value.let { d ->
                val leave = GadgetState.leaveBy.value
                fun items(list: List<com.rusty.museecho.integrations.AgendaItem>, withLeave: Boolean) = kotlinx.serialization.json.JsonArray(list.map { i ->
                    kotlinx.serialization.json.buildJsonObject {
                        put("time", i.time); put("title", i.title); put("location", i.location)
                        if (withLeave) leave["${i.title}|${i.time}"]?.let { put("leave_min", it) }
                    }
                })
                val isToday = BlobBrain.isToday(d.date, java.time.LocalDate.now())
                kotlinx.serialization.json.buildJsonObject {
                    put("date", d.date)
                    put("day", if (isToday) java.time.LocalDate.now().toString() else "")
                    put("updated_ms", d.updatedMs)
                    put("items", items(d.items, isToday))
                    put("upcoming", kotlinx.serialization.json.JsonArray(d.upcoming.map { u ->
                        kotlinx.serialization.json.buildJsonObject { put("date", u.date); put("items", items(u.items, false)) } }))
                }
            })
            // For the phone's remote.
            put("remote", kotlinx.serialization.json.buildJsonObject {
                put("tv", tvAvailable())
                put("laptop", laptop.configured)
                put("shortcuts", kotlinx.serialization.json.JsonArray(runCatching { laptopShortcuts() }.getOrDefault(emptyList()).map { (k, l) ->
                    kotlinx.serialization.json.buildJsonObject { put("key", k); put("label", l) } }))
            })
            put("catalog", kotlinx.serialization.json.buildJsonObject {
                put("stickers", kotlinx.serialization.json.JsonArray(FriendsBrain.STICKERS.map { s ->
                    kotlinx.serialization.json.buildJsonObject { put("id", s.id); put("emoji", s.emoji); put("title", s.title); put("who", s.who) } }))
            })
            put("today_activities", kotlinx.serialization.json.buildJsonObject {
                val today = java.time.LocalDate.now().toString()
                GadgetState.friends.value.today.filterKeys { it.startsWith("$today|") }.forEach { (k, v) ->
                    put(k.substringAfter('|'), kotlinx.serialization.json.JsonArray(v.map { kotlinx.serialization.json.JsonPrimitive(it) }))
                }
            })
            put("friend_album", kotlinx.serialization.json.JsonArray(GadgetState.friendAlbum.value.takeLast(60).map { a ->
                kotlinx.serialization.json.buildJsonObject { put("date", a.date); put("caption", a.caption) }
            }))
        })
    }

    // -- Who's home ----------------------------------------------------------------------

    /** Rusty's phone joining or leaving the home Wi-Fi (echo-hub watches for it), and visitors. Also counts TV minutes. */
    private suspend fun watchPresence() {
        delay(WatcherCadence.firstDelayMs(PeriodicStagger.offsetMs("watchPresence", 60_000L))) // round-11 first-check floor
        var last: com.rusty.museecho.integrations.Presence? = null
        var tvWas = false
        val greeted = HashSet<String>()
        var first = true
        while (true) {
            // Paused during quiet hours (round-6 lightweighting, see
            // WatcherCadence). The cadence itself stays a minute —
            // this watcher greets people as they arrive. On resume
            // the next poll counts as a first look, so whoever came
            // home during the night isn't greeted as a fresh arrival
            // and the night's visitors aren't announced in the
            // morning.
            if (isQuietNow()) {
                first = true
                last = null
                delay(WatcherCadence.QUIET_POLL_MS)
                continue
            }
            val tv = WatchState.tvPlaying.value
            if (tv) DayLog.tvMinute()
            if (tv != tvWas) DayLog.mark(if (tv) "tv_on" else "tv_off")
            tvWas = tv
            val p = hub.presence()
            val now = p?.takeIf { it.configured && it.home != null }
            val prev = last
            if (now != null) {
                if (prev?.home != null && prev.home != now.home) onPresence(now.home == true, prev.since)
                last = now
            }
            // A new phone on the Wi-Fi: say hi and offer guest mode (not if it's already on, or at night).
            // (Ones already there when the app starts were greeted before.)
            val fresh = p?.visitors?.filter { greeted.add(it.mac) }.orEmpty()
            if (!first) fresh.lastOrNull()?.let { onVisitor(it.name) }
            if (p != null) first = false
            delay(WatcherCadence.alignedDelay(System.currentTimeMillis(), WatcherCadence.PRESENCE_MS))
        }
    }

    private fun noteLightsOff() {
        if (::life.isInitialized) life.lightsOff()
    }

    private fun onVisitor(name: String) {
        val nice = name.substringBefore('.').replace('-', ' ').takeIf { it.isNotBlank() && !it.first().isDigit() }.orEmpty()
        GadgetState.log("Wi-Fi に訪問者${if (nice.isNotEmpty()) "： $nice" else ""}")
        DayLog.event("a visitor's phone joined the Wi-Fi", "visitor")
        if (isQuietNow() || GadgetState.guestMode()) return
        GadgetState.react(Reaction.WAVE)
        GadgetState.setMood(Mood.HAPPY, 60)
        GadgetState.say("あ、来客だ！こんにちは！👋", 30)
        GadgetState.setVisitorPrompt(nice)
    }

    private fun onPresence(home: Boolean, prevSince: Double?) {
        if (home) {
            val away = prevSince?.let { System.currentTimeMillis() - (it * 1000).toLong() }
            DayLog.event("you came home" + (away?.let { " after ${DayLog.awayFor(it)} out" } ?: ""), "home")
            GadgetState.setMood(Mood.NEUTRAL, 0)
            // Short trips (and not knowing how long) don't get the fuss.
            if (away == null || away < 20 * 60_000L) return
            GadgetState.log("スマホが帰宅しました（外出 ${DayLog.awayFor(away)}）")
            GadgetState.react(Reaction.HOP)
            GadgetState.setMood(Mood.HAPPY, 120)
            GadgetState.say("おかえり！🏠 ${DayLog.awayFor(away)}出かけていました。", 90)
        } else {
            GadgetState.log("スマホが出かけました")
            DayLog.event("you went out", "left")
            GadgetState.react(Reaction.WAVE)
            GadgetState.say("バイバイ！👋 またね。", 60)
            // Dozes while you're out (until you're back, or a few hours).
            scope.launch {
                delay(Reaction.WAVE.ms + 60_000)
                GadgetState.setMood(Mood.SLEEPY, 6 * 3600)
            }
        }
    }

    // -- The laptop's desktop ------------------------------------------------------------

    /** The laptop's colours and wallpaper from the echo-hub (sent by tools/desktop-sync). */
    private suspend fun watchDesktop() {
        delay(WatcherCadence.firstDelayMs(PeriodicStagger.offsetMs("watchDesktop", 60_000L))) // round-11 first-check floor
        while (true) {
            // Paused during quiet hours (round-6 lightweighting, see WatcherCadence).
            if (isQuietNow()) {
                delay(WatcherCadence.QUIET_POLL_MS)
                continue
            }
            val p = Prefs(this)
            hub.desktop()?.let { d ->
                val stamp = (d.updated_at * 1000).toLong()
                if (stamp > p.desktopUpdatedMs && d.colors.isNotEmpty()) {
                    if (d.wallpaper) hub.desktopWallpaper()?.let { bytes ->
                        val f = java.io.File(filesDir, DESKTOP_WALLPAPER)
                        val tmp = java.io.File(filesDir, "$DESKTOP_WALLPAPER.part")
                        runCatching { tmp.writeBytes(bytes); tmp.renameTo(f) }
                        GadgetState.setDesktopWallpaper(f)
                    }
                    p.desktopColorsJson = kotlinx.serialization.json.JsonObject(d.colors.mapValues { kotlinx.serialization.json.JsonPrimitive(it.value) }).toString()
                    GadgetState.setDesktopColors(d.colors)
                    p.desktopUpdatedMs = stamp
                    GadgetState.log("ノートPCのデスクトップの色を更新しました")
                }
            }
            delay(WatcherCadence.alignedDelay(System.currentTimeMillis(), WatcherCadence.DESKTOP_MS))
        }
    }

    private var volumeReceiver: android.content.BroadcastReceiver? = null

    /** Volume changes: covers its ears when it's loud, leans in when it's quiet, shows a mute sign at zero. */
    private fun watchVolume() {
        val audio = getSystemService(android.media.AudioManager::class.java) ?: return
        fun fraction() = audio.getStreamVolume(android.media.AudioManager.STREAM_MUSIC).toFloat() /
            audio.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        GadgetState.setMuted(fraction() == 0f)
        var settle: kotlinx.coroutines.Job? = null
        val receiver = object : android.content.BroadcastReceiver() {
            override fun onReceive(c: android.content.Context, i: Intent) {
                if (i.getIntExtra("android.media.EXTRA_VOLUME_STREAM_TYPE", -1) != android.media.AudioManager.STREAM_MUSIC) return
                GadgetState.showLevel("volume", fraction())
                // Wait for the presses to stop, then react once to where it ended up.
                settle?.cancel()
                settle = scope.launch {
                    delay(700)
                    val f = fraction()
                    GadgetState.setMuted(f == 0f)
                    when {
                        f >= 0.85f -> GadgetState.react(Reaction.COVER_EARS)
                        f > 0f && f <= 0.2f -> GadgetState.react(Reaction.LEAN_IN)
                    }
                }
            }
        }
        registerReceiver(receiver, android.content.IntentFilter("android.media.VOLUME_CHANGED_ACTION"))
        volumeReceiver = receiver
    }

    /** The laptop coming and going: the blob says hi when it shows up and waves bye when it leaves. */
    private suspend fun watchLaptop() {
        delay(WatcherCadence.firstDelayMs(PeriodicStagger.offsetMs("watchLaptop", 60_000L))) // round-11 first-check floor
        var was: Boolean? = null
        while (true) {
            if (laptop.configured && !isQuietNow()) {
                val online = laptop.online()
                if (was == false && online) {
                    GadgetState.react(Reaction.HOP)
                    GadgetState.say("ノートPCが来た！💻", 30)
                } else if (was == true && !online) {
                    GadgetState.react(Reaction.WAVE)
                    GadgetState.say("バイバイ、ノートPC！", 20)
                }
                was = online
            } else {
                was = null
            }
            // Longer cadence, and only a re-check during quiet hours
            // (round-6 lightweighting, see WatcherCadence): the poll
            // above already skipped its work while quiet.
            delay(WatcherCadence.alignedDelayFor(isQuietNow(), System.currentTimeMillis(), WatcherCadence.LAPTOP_MS))
        }
    }

    /** New photos in the frame (frame.add or pushed from the laptop) get an excited look. */
    private suspend fun watchFrame() {
        delay(WatcherCadence.firstDelayMs(PeriodicStagger.offsetMs("watchFrame", 60_000L))) // round-11 first-check floor
        var known = frame.photos().map { it.name }.toSet()
        var wasQuiet = false
        while (true) {
            // Longer cadence, paused during quiet hours (round-6
            // lightweighting, see WatcherCadence).
            delay(WatcherCadence.alignedDelayFor(isQuietNow(), System.currentTimeMillis(), WatcherCadence.FRAME_MS))
            if (isQuietNow()) {
                wasQuiet = true
                continue
            }
            val now = frame.photos().map { it.name }.toSet()
            if (wasQuiet) {
                // Photos that arrived during the night are simply
                // there in the morning, not "new".
                wasQuiet = false
                known = now
                continue
            }
            if ((now - known).isNotEmpty()) {
                GadgetState.react(Reaction.HOP)
                GadgetState.hold(HeldItem.CAMERA, "", 2)
                GadgetState.say(if ((now - known).size == 1) "お、新しい写真！" else "お、新しい写真が ${(now - known).size} 枚！", 20)
            }
            known = now
        }
    }

    /** Asks the echo-hub whether Muse is busy on the Latitude, so the blob can show it. */
    private suspend fun watchMuseElsewhere() {
        delay(WatcherCadence.firstDelayMs(PeriodicStagger.offsetMs("watchMuseElsewhere", 60_000L))) // round-11 first-check floor
        while (true) {
            val busy = !isQuietNow() && hub.activity()?.busy == true
            WatchState.setMuseBusy(busy)
            delay(if (isQuietNow()) 120_000 else 20_000)
        }
    }

    private var lightListener: android.hardware.SensorEventListener? = null
    private var lightManager: android.hardware.SensorManager? = null
    private var lightSensor: android.hardware.Sensor? = null

    @Volatile
    private var lightWatching = false

    /**
     * Subscribe or unsubscribe the light listener (round-5
     * lightweighting): its only consumers are on-screen — the night
     * logic, the dark-room looks, the sensor line in Setup — so
     * while the display is off the sensor hub needn't sample for
     * nobody. The screen receiver in onCreate drives this; the last
     * known room state stays in WatchState meanwhile (dark is held
     * for a minute anyway, so a brief off period changes nothing).
     */
    private fun setLightWatching(on: Boolean) {
        val listener = lightListener ?: return
        val manager = lightManager ?: return
        val sensor = lightSensor ?: return
        if (on == lightWatching) return
        lightWatching = on
        if (on) {
            manager.registerListener(listener, sensor, 5_000_000)
        } else {
            manager.unregisterListener(listener)
        }
    }

    /**
     * The light sensor, for "the room went dark" / "lights came on". The
     * screen's own glow reaches it too, so dark means very little light, held
     * for a minute; bright means clearly more than that.
     */
    private fun watchLight() {
        val sensors = getSystemService(android.hardware.SensorManager::class.java) ?: return
        val sensor = sensors.getDefaultSensor(android.hardware.Sensor.TYPE_LIGHT) ?: return
        lightManager = sensors
        lightSensor = sensor
        var darkSince = 0L
        val listener = object : android.hardware.SensorEventListener {
            override fun onSensorChanged(e: android.hardware.SensorEvent) {
                val lux = e.values.firstOrNull() ?: return
                WatchState.lux = lux
                val now = System.currentTimeMillis()
                // Remembered across restarts: this sensor only reports changes, so a restart in a steadily
                // lit (or dark) room would otherwise know nothing until a light is switched.
                if (now - lastLuxSaved > 30_000) {
                    lastLuxSaved = now
                    getSharedPreferences("museecho", MODE_PRIVATE).edit().putFloat("last_lux", lux).putLong("last_lux_at", now).apply()
                }
                val wasDark = WatchState.roomDark.value
                if (lux < DARK_LUX) {
                    litSince = 0L
                    if (darkSince == 0L) darkSince = now
                    if (wasDark != true && now - darkSince >= 60_000) {
                        WatchState.setRoomDark(true)
                        GadgetState.logLazy { "部屋が暗くなりました（%.0f ルクス）".format(lux) }
                        DayLog.mark("lights_off")
                        noteLightsOff()
                        onRoomDark()
                    }
                } else {
                    darkSince = 0L
                    // How long the room's been lit (the watchdog starts the morning early after a couple of minutes).
                    if (lux > LIGHT_LUX) { if (litSince == 0L) litSince = now } else litSince = 0L
                    if (lux > LIGHT_LUX && wasDark != false) {
                        WatchState.setRoomDark(false)
                        if (wasDark == true) {
                            GadgetState.logLazy { "明かりがつきました（%.0f ルクス）".format(lux) }
                            DayLog.mark("lights_on")
                            onLightsOn()
                        }
                    }
                }
            }
            override fun onAccuracyChanged(s: android.hardware.Sensor?, accuracy: Int) {}
        }
        lightListener = listener
        // Sampled every five seconds, not at the default rate
        // (round-3 lightweighting): the dark/bright decisions hold
        // their state for a full minute, so the default cadence was
        // waking the sensor hub hundreds of times for nothing.
        // Subscription goes through setLightWatching so the screen
        // receiver can pause it while the display is off (round 5).
        setLightWatching(true)
        // No fresh reading after a restart: start from the last one (if it's from the last 12 hours).
        scope.launch {
            delay(5_000)
            val prefs = getSharedPreferences("museecho", MODE_PRIVATE)
            val last = prefs.getFloat("last_lux", -1f)
            if (WatchState.lux < 0f && last >= 0f && System.currentTimeMillis() - prefs.getLong("last_lux_at", 0L) < 12 * 3600_000L) {
                WatchState.lux = last
                if (last > LIGHT_LUX && litSince == 0L) litSince = System.currentTimeMillis()
                GadgetState.logLazy { "光センサー： 前回の値（%.0f ルクス）から開始します".format(last) }
            }
        }
    }

    /** Polls the Roku now and then, so the blob can watch along. Never searches the network for it. */
    private suspend fun watchTv() {
        delay(WatcherCadence.firstDelayMs(PeriodicStagger.offsetMs("watchTv", 60_000L))) // round-11 first-check floor
        while (true) {
            // Paused during quiet hours (round-6 lightweighting, see
            // WatcherCadence): the TV counts as not playing — the
            // same value the poll published while quiet before — and
            // the loop only re-checks the clock. While playing the
            // cadence stays a minute (the flag narrows the wake
            // grammar); idle it stretches to three.
            if (isQuietNow()) {
                WatchState.setTvPlaying(false)
                delay(WatcherCadence.QUIET_POLL_MS)
                continue
            }
            val ip = roku.savedIp
            val playing = if (ip == null) false else roku.playing(ip) == true
            WatchState.setTvPlaying(playing)
            delay(WatcherCadence.alignedDelay(System.currentTimeMillis(), if (playing) WatcherCadence.TV_PLAYING_MS else WatcherCadence.TV_IDLE_MS))
        }
    }

    private fun onWake() {
        // Barge-in off: the phrase heard over a reply only stops the voice.
        if (GadgetState.speaking.value && !Prefs(this).bargeIn) {
            GadgetState.log("読み上げを止めました（割り込みはオフ）")
            speaker.stop()
            GadgetState.setFollowUp(false)
            wakeWord.resume()
            return
        }
        // Its own voice trailing off can sound like the phrase: ignore wakes right after speaking.
        if (System.currentTimeMillis() - GadgetState.speechEndedAt < WAKE_GRACE_MS) {
            GadgetState.log("ウェイクワードを無視しました（話し終えた直後）")
            wakeWord.resume()
            return
        }
        GadgetState.log("ウェイクワードを聞き取りました")
        // The cue beep stays BEFORE recording starts, deliberately:
        // CueTones.beep is a non-blocking startTone on a shared
        // generator (no construction, no wait), and the beep is the
        // user's "I heard you" — it costs the first frame nothing.
        cueTones.beep(
            android.media.AudioManager.STREAM_MUSIC,
            android.media.ToneGenerator.TONE_PROP_BEEP2, 150, 60,
        )
        // Keep the listener's last second (round-4 lightweighting):
        // if this turn ends up sent as audio, the second around the
        // wake rides in front of the note so the request's first
        // syllables survive the recorder's start-up gap. Consumed —
        // or dropped — by sendVoiceTurn / stopTalking.
        pendingPreRoll = wakeWord.recentAudio().takeIf { it.isNotEmpty() }
        if (!startTalking(handsFree = true)) {
            pendingPreRoll = null
            wakeWord.resume()
            return
        }
        // Bringing the app to the front moved AFTER recording has
        // started (round-12 lightweighting): it is a wake-lock
        // acquire plus a startActivity binder call — real IPC that
        // used to sit serially between the wake acceptance and the
        // recorder's first frame, and nothing about the recording
        // depends on it. It still runs on every accepted wake, in
        // the same call, just after startTalking has the microphone
        // rolling (the parked-mic handoff inside is untouched).
        bringToFront(force = true)
    }

    /** Pause wake-word listening for [minutes] from Setup (0 = resume now). */
    fun setWakePause(minutes: Int) {
        val prefs = Prefs(this)
        prefs.wakePauseUntil = WakePause.untilFrom(System.currentTimeMillis(), minutes)
        if (minutes > 0) GadgetState.log("ウェイクワードを${minutes}分間止めます")
        applyWakeWord()
    }

    /** (Re)apply the wake-word setting; returns an error message if it can't run. */
    fun applyWakeWord(): String? {
        val prefs = Prefs(this)
        // Mic off means no turn can start: the pre-created recorder
        // (round-3 lightweighting) goes back too.
        if (prefs.micOff) {
            recorder.releasePrepared()
            // Mic OFF also unloads the wake side entirely (round-7
            // lightweighting): release() drops the recognizer AND
            // the Vosk model, not just the listen loop — a user who
            // turned the mic off isn't woken, and the model's
            // memory is theirs back until mic ON reloads it through
            // the start below. The SenseVoice/:stt side is a
            // separate process and model, and is not touched.
            wakeWord.release()
            return null
        }
        if (WakePause.isActive(prefs.wakePauseUntil, System.currentTimeMillis())) {
            wakeWord.stop()
            return null
        }
        if (!prefs.wakeWordEnabled || QuietHours.isQuiet(prefs)) {
            wakeWord.stop()
            return null
        }
        // First-run setup (round-8 lightweighting): until pairing
        // completes there is nobody to talk to, and the setup flow
        // is already the heaviest moment of the app's life — the
        // wake model does not load during it. Pairing's completion
        // path calls applyWakeWord again (and the watchdog would
        // revive the listener within a minute regardless); every
        // start after setup passes straight through.
        if (store.loadPairing() == null) {
            wakeWord.stop()
            return null
        }
        // The grammar the listener would run under quiet hours is
        // the narrowed one (round-7, see WakeWord.setQuietHoursActive);
        // the flag is refreshed on every apply so a window that opens
        // or closes while the listener runs flips it with the rest.
        wakeWord.setQuietHoursActive(QuietHours.isQuiet(prefs))
        if (!micAllowed()) return "ウェイクワードにはマイクの許可が必要です"
        // The listener's low-memory shape (smaller buffers, model
        // unloaded on stop — see WakeMemory) is the user's setting,
        // and automatic on a low-RAM device like the Echo, where the
        // memory matters whether or not the setting was ever found.
        val lowMem = prefs.wakeLowMemory ||
            (getSystemService(android.content.Context.ACTIVITY_SERVICE) as? android.app.ActivityManager)?.isLowRamDevice == true
        val error = wakeWord.start(prefs.wakePhrase, prefs.wakeSensitivity, prefs.wakePhrase2, lowMem)
        if (error != null) GadgetState.log("ウェイクワード： $error")
        return error
    }

    fun wakeModelPresent() = wakeWord.modelPresent

    /** True once the SenseVoice transcription model is downloaded. */
    fun senseVoiceModelPresent() = SenseVoiceModel.present(this)

    /** The system TTS voices for the Setup picker: (name, label) pairs; empty until the engine is ready. */
    fun speakerVoices(): List<Pair<String, String>> = speaker.voiceChoices()

    /** Re-apply the Setup voice choice (and pitch) to the running TTS engine. */
    fun applySpeakerVoice() {
        speaker.applyPreferredVoice()
        speaker.applySpeechPitch()
    }

    /**
     * The Setup test button: speak the fixed sample with the saved voice at
     * the saved rate, so the effect of the two pickers is audible at once.
     * Returns null when speaking started, or why it couldn't. An explicit tap
     * speaks even when "read replies aloud" is off.
     */
    fun testSpeak(): String? {
        if (!speaker.available) {
            return "読み上げエンジンの準備ができていません"
        }
        speaker.applyPreferredVoice()
        speaker.speak("こんにちは。ミューズです。この声と速さで読み上げます。")
        return null
    }

    /** Whether the system TTS engine can speak Japanese (drives the Setup hint). */
    fun speakerJapanese(): Boolean = speaker.systemJapanese

    /**
     * The wake-word model just finished downloading: prove it works before
     * telling the user it does — load it fresh from disk and run silence
     * through a recogniser (see [WakeWord.testLoad]) — then start the
     * listener on it either way. The outcome lands in the log and an
     * on-screen bubble; a failure also goes to the error record.
     */
    fun onWakeModelDownloaded() {
        // The download just changed the model on disk: the memoised
        // directory resolution must not serve the pre-download
        // answer (round-9 lightweighting, see DirMemo).
        WakeModel.invalidateDirCache()
        kotlin.concurrent.thread(name = "wake-model-test", isDaemon = true) {
            // A model already carrying a matching verified stamp
            // (round-7 lightweighting) was proven over exactly these
            // files: the load test — a full model load — is skipped.
            if (WakeModel.verifiedIn(WakeModel.dir(this@GadgetService))) {
                GadgetState.log("ウェイクワードのモデルの動作確認：検証スタンプが一致したため省略しました")
                applyWakeWord()
                return@thread
            }
            val problem = wakeWord.testLoad()
            if (problem == null) {
                // Proven: stamp the model so later starts skip both
                // this test and the startup scan (see WakeModel).
                WakeModel.markVerified(WakeModel.dir(this@GadgetService))
                GadgetState.log("ウェイクワードのモデルの動作確認：正常でした")
                GadgetState.say("ウェイクワードのモデルをダウンロードしました。動作確認もできました", 20)
            } else {
                val msg = "ウェイクワードのモデルの動作確認に失敗しました（$problem）。設定の「ウェイクワード」からモデルを入れ直してください"
                errors.add(msg)
                GadgetState.log(msg)
                GadgetState.say(msg, 30)
            }
            applyWakeWord()
        }
    }

    /**
     * Reset every Setup preference to its default (see [Prefs.resetToDefaults])
     * and restart the app so everything reloads, like a restore does. Pairing,
     * the SDK token and identity are files, not prefs — they stay untouched
     * and the Echo remains paired.
     */
    fun resetSettings(onResult: (String) -> Unit) {
        scope.launch {
            val prefs = Prefs(this@GadgetService)
            // If quiet hours currently have the screen dimmed by us, put the
            // brightness back before the prefs remembering it are wiped.
            if (prefs.quietDimSaved >= 0) reconcileQuietDim(prefs, quiet = false)
            prefs.resetToDefaults()
            GadgetState.log("設定を初期状態に戻しました")
            onResult("設定を初期状態に戻しました。再起動します…")
            delay(1_500)
            getSharedPreferences("museecho", MODE_PRIVATE).edit().putLong("last_crash_relaunch", 0).commit()
            ErrorLog.scheduleRelaunch(this@GadgetService)
            android.os.Process.killProcess(android.os.Process.myPid())
        }
    }

    /** The full backup bundle (same payload as the Latitude backup), for the file export in Setup. */
    suspend fun exportBackup(): String = kotlinx.coroutines.withContext(Dispatchers.IO) {
        com.rusty.museecho.integrations.EchoBackup.collect(this@GadgetService, BuildConfig.VERSION_NAME)
    }

    /** Writes a backup bundle read from a file back, then restarts the app so everything reloads it. */
    fun importBackup(bundle: String, onResult: (String) -> Unit) {
        scope.launch {
            val problem = runCatching {
                val n = kotlinx.coroutines.withContext(Dispatchers.IO) { com.rusty.museecho.integrations.EchoBackup.apply(this@GadgetService, bundle) }
                GadgetState.log("ファイルから $n ファイルを復元しました")
                null
            }.getOrElse { "読み込みに失敗しました： ${it.message}" }
            if (problem != null) {
                onResult(problem)
                return@launch
            }
            onResult("復元しました。再起動します…")
            delay(1_500)
            getSharedPreferences("museecho", MODE_PRIVATE).edit().putLong("last_crash_relaunch", 0).commit()
            ErrorLog.scheduleRelaunch(this@GadgetService)
            android.os.Process.killProcess(android.os.Process.myPid())
        }
    }

    // -- Pairing --------------------------------------------------------------------

    private fun startPairing() {
        if (pairingJob?.isActive == true) return
        val sdkToken = runCatching { store.sdkToken() }.getOrNull()
        if (sdkToken == null) {
            GadgetState.setBle(BlePairing.FAILED, "先に SDK トークンを追加してください（gadgets.muse.ai → SDK tokens）")
            return
        }
        val pairing = PairingSession(
            nodeId = identity.nodeId,
            deviceId = identity.deviceId,
            mac = identity.mac,
            firmwareVersion = BuildConfig.VERSION_NAME,
            sdkToken = sdkToken,
        )
        // Close out any earlier attempt first: a GATT server left open by a
        // previous session can make the new one's openGattServer fail.
        stopPairing(null)
        lateinit var controller: SetupController
        val server = BleSetupServer(
            context = this,
            localName = identity.bleName,
            onWrite = { controller.onWrite(it) },
            onConnected = { GadgetState.setBle(BlePairing.CONNECTED, "スマホが接続しました - Muse アプリの案内に従ってください") },
            onDisconnect = {
                controller.onDisconnect()
                if (GadgetState.ble.value != BlePairing.DONE) {
                    GadgetState.setBle(BlePairing.ADVERTISING, "Muse アプリを待っています")
                }
            },
            log = { GadgetState.log("BLE： $it") },
        )
        controller = SetupController(
            pairing = pairing,
            identity = identity,
            version = BuildConfig.VERSION_NAME,
            transport = server,
            network = AndroidNetwork(this),
            provision = ::verifyAndSave,
            onComplete = {
                GadgetState.setBle(BlePairing.DONE, "ペアリング完了！")
                // Say so out loud and on screen, not just in Setup's status
                // line: pairing is the one moment the user is watching the
                // phone, not the Echo. The chime has its own setting (on
                // by default) and respects quiet hours; the bubble and
                // glow don't make noise.
                val prefs = Prefs(this@GadgetService)
                if (PairingCue.shouldPlay(prefs.pairingCue, QuietHours.isQuiet(prefs))) softChime()
                GadgetState.say("ペアリングが完了しました", 30)
                GadgetState.setAlertGlow(true)
                GadgetState.log("ペアリングが完了しました")
                scope.launch {
                    delay(2_000) // let the final status notification reach the phone
                    stopPairing(null)
                    // Pairing exists now: the wake model may load
                    // (it was deferred through setup, round-8).
                    applyWakeWord()
                    runner.poke()
                }
            },
            log = { GadgetState.log("セットアップ： $it") },
        )
        server.failure = { why ->
            GadgetState.setBle(BlePairing.UNSUPPORTED, "Bluetooth：$why")
            scope.launch { stopPairing(null) }
        }
        when (val result = server.start()) {
            is BleSetupServer.StartResult.Unsupported -> {
                controller.stop()
                GadgetState.setBle(BlePairing.UNSUPPORTED, result.why)
                GadgetState.log("ペアリングできません： ${result.why}")
                return
            }
            BleSetupServer.StartResult.Ok -> Unit
        }
        ble = server
        setup = controller
        GadgetState.setBle(BlePairing.ADVERTISING, "Muse アプリ → 設定 → デバイス → デバイスを追加 を開いて、${identity.bleName} を選んでください")
        pairingJob = scope.launch {
            delay(PAIRING_WINDOW_MS)
            if (GadgetState.ble.value != BlePairing.DONE) stopPairing("10分経ったのでペアリングを終了しました")
        }
    }

    private fun stopPairing(message: String?) {
        pairingJob?.cancel()
        pairingJob = null
        ble?.stop()
        ble = null
        setup?.stop()
        setup = null
        if (message != null) GadgetState.setBle(BlePairing.OFF, message)
        else if (GadgetState.ble.value != BlePairing.DONE && GadgetState.ble.value != BlePairing.UNSUPPORTED) {
            GadgetState.setBle(BlePairing.OFF)
        }
    }

    /** Check the device token the phone handed over, then save it (port of the CLI's `_verify_and_save`). */
    private fun verifyAndSave(credentials: SetupController.Credentials, commit: (() -> Boolean) -> Boolean) {
        val apiUrl = credentials.apiUrl.takeIf { it.startsWith("https://") } ?: ""
        val apiUrlV2 = credentials.apiUrlV2.takeIf { it.startsWith("https://") } ?: ""
        val (vms, status) = api.fetchVms(credentials.accessToken, MuseApi.apiRoot(apiUrlV2))
        if (vms.isEmpty()) {
            GadgetState.log("デバイストークンの確認に失敗（HTTP $status、VM 0台）")
            throw SetupController.ProvisionFailed("auth_failed")
        }
        val record = PairingRecord(
            access_token = credentials.accessToken,
            refresh_token = credentials.refreshToken,
            username = credentials.username,
            api_url = apiUrl,
            api_url_v2 = apiUrlV2,
            noise_host = credentials.noiseHost,
            access_token_saved_at = System.currentTimeMillis() / 1000,
        )
        if (!commit { store.savePairing(record); true }) throw SetupController.ProvisionFailed("error_storage")
    }

    // -- Screen ---------------------------------------------------------------------

    private fun bringToFront() = bringToFront(force = false)

    private fun bringToFront(force: Boolean) {
        if ((!force && !Prefs(this).comeToFront) || MainActivity.visible) return
        @Suppress("DEPRECATION")
        getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP, "museecho:show")
            .acquire(5_000)
        startActivity(Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
            .putExtra(MainActivity.EXTRA_AUTO, true))
    }

    // -- Notification ---------------------------------------------------------------

    /** True once startForeground has succeeded; retried from onStartCommand until then. */
    @Volatile
    private var foregroundStarted = false

    private fun startInForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Muse 接続", NotificationManager.IMPORTANCE_LOW))
        val notification = buildNotification()
        // The typed start enforces the Bluetooth / microphone runtime
        // permissions (API 34+). Without them it throws SecurityException —
        // on a fresh phone install that killed the service before it could
        // even save the SDK token. Degrade step by step instead of dying,
        // and let onStartCommand retry the full typed start once
        // MainActivity has asked for the permissions.
        val typed = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                // The microphone type keeps wake-word listening and voice notes
                // allowed while another app is in front.
                var type = ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && micAllowed()) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                startForeground(NOTIFICATION_ID, notification, type)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        }
        val started = typed.isSuccess || (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && runCatching {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        }.isSuccess) || runCatching {
            startForeground(NOTIFICATION_ID, notification)
        }.isSuccess
        if (started) {
            foregroundStarted = true
            lastNotificationText = notificationText()
        } else {
            GadgetState.log("前面サービスの開始に失敗： ${typed.exceptionOrNull()?.message}")
        }
    }

    /**
     * Re-post the foreground notification only when its visible text
     * actually changed (round-4 lightweighting): the link collector
     * fires on every state emission, and re-posting an identical
     * notification each time is pure binder traffic.
     */
    private fun updateNotification() {
        val text = notificationText()
        if (text == lastNotificationText) return
        lastNotificationText = text
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildNotification())
    }

    /** The notification's visible text, from the link state. */
    private fun notificationText(): String = when (GadgetState.link.value) {
        Link.CONNECTED -> "${GadgetState.linkDetail.value} に接続"
        Link.NOT_PAIRED -> "まだペアリングしていません"
        Link.NO_TOKEN -> "SDKトークンが必要です"
        Link.CONNECTING -> "接続中…"
        Link.RECONNECTING -> GadgetState.linkDetail.value.ifEmpty { "再接続中…" }
    }

    private fun buildNotification(): Notification {
        val text = notificationText()
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_muse)
            .setContentTitle("Muse Echo")
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .build()
    }

    companion object {
        const val WAKE_GRACE_MS = 2_500L
        const val GOODNIGHT_DIM = 0.03f
        /** System brightness level (fraction of 255) while quiet hours dim the screen. */
        const val QUIET_DIM_FRACTION = 0.15f
        const val DESKTOP_WALLPAPER = "desktop_wallpaper.jpg"
        /** Rough speaking rate of the voices, for pacing the brief's props. */
        const val DARK_LUX = 5f
        // Rusty's room with the lights on reads only 12-13 lux at the Echo; dark is under 5.
        const val LIGHT_LUX = 9f
        const val ACTION_PAIR = "com.rusty.museecho.PAIR"
        const val ACTION_STOP_PAIR = "com.rusty.museecho.STOP_PAIR"
        const val ACTION_RECONNECT = "com.rusty.museecho.RECONNECT"
        const val ACTION_IMPORT_PAIRING = "com.rusty.museecho.IMPORT_PAIRING"
        private const val CHANNEL = "muse"
        private const val NOTIFICATION_ID = 1
        const val PAIRING_WINDOW_MS = 10 * 60_000L
        const val RING_MAX_MS = 2 * 60_000L
        const val RECONNECT_KICK_MS = 5 * 60_000L
        /** The first automatic update check waits this long after launch (see onCreate). */
        const val STARTUP_UPDATE_DELAY_MS = 15_000L
        /** Housekeeping cadence: the slow half of the old watchdog (see housekeeping()). */
        const val HOUSEKEEPING_INTERVAL_MS = 3 * 60_000L
        /** Stage 2 of startup begins this long after onCreate (see onCreate). */
        /** Whitespace runs, compiled once (round-8 lightweighting). */
        private val WS_RUN = Regex("\\s+")
        /** Stop-word check, compiled once (round-8 lightweighting): runs against the spoken text on every barge-in check. */
        private val STOP_WORD = Regex("\\bstop\\b", RegexOption.IGNORE_CASE)
        /** Alert-title extraction, compiled once (round-8 lightweighting). */
        private val ALERT_TITLE = Regex("""\(([^)]*)\)""")
        const val STAGE_TWO_DELAY_MS = 1_500L
        /** Auto sensitivity waits this long after start for the noise floor to settle. */
        const val AUTO_SENS_WARMUP_MS = 3 * 60_000L
        /** …and re-checks the room at most this often after that. */
        const val AUTO_SENS_INTERVAL_MS = 3600_000L
        @Volatile
        var instance: GadgetService? = null
            private set

        /** Why the next service start happened, handed over by [start]. */
        @Volatile
        var pendingEntry: PreloadTiming.Entry = PreloadTiming.Entry.OTHER

        fun start(
            context: Context,
            action: String? = null,
            entry: PreloadTiming.Entry = PreloadTiming.Entry.OTHER,
        ) {
            pendingEntry = entry
            val intent = Intent(context, GadgetService::class.java).setAction(action)
            context.startForegroundService(intent)
        }
    }
}

/** What the setup protocol needs to know about the network (port of `network.py`). */
class AndroidNetwork(private val context: Context) : SetupController.Network {
    override fun isOnline(): Boolean = try {
        Socket().use { it.connect(InetSocketAddress("api.muse.ai", 443), 5_000) }
        true
    } catch (e: Exception) {
        false
    }

    /**
     * The single scan entry offered when the device is already online. It is
     * marked open so the apps skip the password field; whatever credentials
     * come back are ignored.
     */
    override fun currentConnectionEntry(): JsonObject {
        @Suppress("DEPRECATION")
        val ssid = runCatching {
            context.applicationContext.getSystemService(android.net.wifi.WifiManager::class.java)
                .connectionInfo?.ssid?.removeSurrounding("\"")
        }.getOrNull()?.takeIf { it.isNotEmpty() && it != "<unknown ssid>" }
        return buildJsonObject {
            put("ssid", ssid ?: "Use current connection")
            put("rssi", -40)
            put("secure", false)
        }
    }
}

/** Small user preferences. */
class Prefs(context: Context) {
    private val prefs = context.getSharedPreferences("museecho", Context.MODE_PRIVATE)

    var speakReplies: Boolean
        get() = prefs.getBoolean("speak_replies", true)
        set(v) = prefs.edit().putBoolean("speak_replies", v).apply()

    var comeToFront: Boolean
        get() = prefs.getBoolean("come_to_front", true)
        set(v) = prefs.edit().putBoolean("come_to_front", v).apply()

    var displayName: String
        get() = prefs.getString("display_name", null) ?: "Echo Show"
        set(v) = prefs.edit().putString("display_name", v).apply()

    var museName: String
        get() = prefs.getString("muse_name", null) ?: "Muse"
        set(v) = prefs.edit().putString("muse_name", v).apply()

    /** Hands-free wake word (see WakeWord). */
    var wakeWordEnabled: Boolean
        get() = prefs.getBoolean("wake_word", WAKE_WORD_ENABLED_DEFAULT)
        set(v) = prefs.edit().putBoolean("wake_word", v).apply()

    /** After Muse answers, listen briefly for a reply without the wake word. */
    var followUp: Boolean
        get() = prefs.getBoolean("follow_up", true)
        set(v) = prefs.edit().putBoolean("follow_up", v).apply()

    /** Show messages Muse sends on its own (reminders, scheduled tasks). */
    var showMuseInitiated: Boolean
        get() = prefs.getBoolean("show_muse_initiated", true)
        set(v) = prefs.edit().putBoolean("show_muse_initiated", v).apply()

    /** Announce messages from other gadgets (e.g. the Latitude's alerts) and Muse's answers. */
    var showGadgetAlerts: Boolean
        get() = prefs.getBoolean("show_gadget_alerts", true)
        set(v) = prefs.edit().putBoolean("show_gadget_alerts", v).apply()

    /** Photo-frame slideshow after this many idle minutes (0 = off). */
    var frameDelayMin: Int
        get() = prefs.getInt("frame_delay_min", 5)
        set(v) = prefs.edit().putInt("frame_delay_min", v).apply()

    /** Quiet hours: turn the screen off after this many idle minutes (0 = just dim). */
    var nightOffMin: Int
        get() = prefs.getInt("night_off_min", 5)
        set(v) = prefs.edit().putInt("night_off_min", v).apply()

    /** Show the server status pill by the connection chip. */
    var dismissedAlerts: Set<String>
        get() = prefs.getStringSet("dismissed_alerts", emptySet()) ?: emptySet()
        set(v) = prefs.edit().putStringSet("dismissed_alerts", v.toSet()).apply()

    var announcedAlerts: Set<String>
        get() = prefs.getStringSet("announced_alerts", emptySet()) ?: emptySet()
        set(v) = prefs.edit().putStringSet("announced_alerts", v.toSet()).apply()

    /** Come back to the front after a minute behind another app. */
    /** The manual brightness level (0..1) used in BrightnessMode.MANUAL (-1: unset). */
    var manualBrightness: Float
        get() = prefs.getFloat("manual_brightness", -1f)
        set(v) = prefs.edit().putFloat("manual_brightness", v).apply()

    /**
     * How the window brightness is decided (see [BrightnessMode]). The
     * default is SYSTEM for every install, old ones included: the legacy
     * auto_brightness key no longer takes part in the decision.
     */
    var brightnessMode: BrightnessMode
        get() = BrightnessMode.fromKey(prefs.getString("brightness_mode", null))
        set(v) = prefs.edit().putString("brightness_mode", v.key).apply()

    /** Legacy key (the old app-auto switch). Kept so old backups still parse; nothing decides from it. */
    var autoBrightness: Boolean
        get() = prefs.getBoolean("auto_brightness", true)
        set(v) = prefs.edit().putBoolean("auto_brightness", v).apply()

    var guestUntil: Long
        get() = prefs.getLong("guest_until", 0L)
        set(v) = prefs.edit().putLong("guest_until", v).apply()

    var frameFavs: Set<String>
        get() = prefs.getStringSet("frame_favs", emptySet()) ?: emptySet()
        set(v) = prefs.edit().putStringSet("frame_favs", v.toSet()).apply()

    var frameHidden: Set<String>
        get() = prefs.getStringSet("frame_hidden", emptySet()) ?: emptySet()
        set(v) = prefs.edit().putStringSet("frame_hidden", v.toSet()).apply()

    var laptopNotifications: Boolean
        get() = prefs.getBoolean("laptop_notifications", true)
        set(v) = prefs.edit().putBoolean("laptop_notifications", v).apply()

    /** Laptop apps whose notifications stay off the Echo. */
    var laptopMutedApps: Set<String>
        get() = prefs.getStringSet("laptop_muted_apps", emptySet()) ?: emptySet()
        set(v) = prefs.edit().putStringSet("laptop_muted_apps", v.toSet()).apply()

    /** Laptop apps seen so far, for the setup list. */
    var laptopKnownApps: Set<String>
        get() = prefs.getStringSet("laptop_known_apps", emptySet()) ?: emptySet()
        set(v) = prefs.edit().putStringSet("laptop_known_apps", v.toSet()).apply()

    var returnToFront: Boolean
        get() = prefs.getBoolean("return_to_front", true)
        set(v) = prefs.edit().putBoolean("return_to_front", v).apply()

    var blobSounds: Boolean
        get() = prefs.getBoolean("blob_sounds", true)
        set(v) = prefs.edit().putBoolean("blob_sounds", v).apply()

    var theme: String
        get() = prefs.getString("theme", "MIDNIGHT") ?: "MIDNIGHT"
        set(v) = prefs.edit().putString("theme", v).apply()

    var background: String
        get() = prefs.getString("background", "PLAIN") ?: "PLAIN"
        set(v) = prefs.edit().putString("background", v).apply()

    /** Lights off at night: go to sleep; lights on in the morning: wake up. */
    var pageOrder: List<String>
        get() = prefs.getString("page_order", "")!!.split(',').filter { it.isNotEmpty() }
        set(v) = prefs.edit().putString("page_order", v.joinToString(",")).apply()

    var pagesHidden: Set<String>
        get() = prefs.getString("pages_hidden", "")!!.split(',').filter { it.isNotEmpty() }.toSet()
        set(v) = prefs.edit().putString("pages_hidden", v.joinToString(",")).apply()

    var blobName: String
        get() = prefs.getString("blob_name", "") ?: ""
        set(v) = prefs.edit().putString("blob_name", v.trim().take(16)).apply()

    /** The blob's own birthday ("MM-dd"): the day the Muse Echo first came alive. */
    var blobBirthday: String
        get() = prefs.getString("blob_birthday", null) ?: "10-05"
        set(v) = prefs.edit().putString("blob_birthday", v).apply()

    /** Hold still until (epoch ms; Long.MAX_VALUE = until turned off; 0 = off). */
    var stillUntil: Long
        get() = prefs.getLong("still_until", 0L)
        set(v) = prefs.edit().putLong("still_until", v).apply()

    /** Quiet now, from the phone (epoch ms; Long.MAX_VALUE = until turned off; 0 = off), on top of the nightly hours. */
    var quietUntil: Long
        get() = prefs.getLong("quiet_until", 0L)
        set(v) = prefs.edit().putLong("quiet_until", v).apply()

    /** The morning started early (the lights came on before quiet hours ended): not quiet until this (epoch ms). */
    var quietSkipUntil: Long
        get() = prefs.getLong("quiet_skip_until", 0L)
        set(v) = prefs.edit().putLong("quiet_skip_until", v).apply()

    var blobRoom: Boolean
        get() = prefs.getBoolean("blob_room", true)
        set(v) = prefs.edit().putBoolean("blob_room", v).apply()

    var blobFriend: Boolean
        get() = prefs.getBoolean("blob_friend", true)
        set(v) = prefs.edit().putBoolean("blob_friend", v).apply()

    /** Looks: the room's light shifts the UI lighter / deeper; faint drifting ambience; soft UI sounds. */
    var dayNightLook: Boolean
        get() = prefs.getBoolean("day_night_look", true)
        set(v) = prefs.edit().putBoolean("day_night_look", v).apply()
    var ambience: Boolean
        get() = prefs.getBoolean("ambience", true)
        set(v) = prefs.edit().putBoolean("ambience", v).apply()
    var uiSounds: Boolean
        get() = prefs.getBoolean("ui_sounds", false)
        set(v) = prefs.edit().putBoolean("ui_sounds", v).apply()
    /**
     * The adopted cue sounds each have their own switch, ON by default:
     * they must not ride on [uiSounds], whose default is off — that gate
     * silently disabled the thinking and error cues on fresh installs.
     */
    var thinkingCue: Boolean
        get() = prefs.getBoolean("thinking_cue", ThinkingCue.DEFAULT_ON)
        set(v) = prefs.edit().putBoolean("thinking_cue", v).apply()
    var errorCue: Boolean
        get() = prefs.getBoolean("error_cue", ErrorCue.DEFAULT_ON)
        set(v) = prefs.edit().putBoolean("error_cue", v).apply()
    var pairingCue: Boolean
        get() = prefs.getBoolean("pairing_cue", PairingCue.DEFAULT_ON)
        set(v) = prefs.edit().putBoolean("pairing_cue", v).apply()
    var weatherAccents: Boolean
        get() = prefs.getBoolean("weather_accents", true)
        set(v) = prefs.edit().putBoolean("weather_accents", v).apply()
    /** Guest Wi-Fi for the QR code visitors scan (security WPA, WEP or nopass). The password never leaves the Echo. */
    var guestWifiSsid: String
        get() = prefs.getString("guest_wifi_ssid", "") ?: ""
        set(v) = prefs.edit().putString("guest_wifi_ssid", v.trim().take(32)).apply()
    var guestWifiPass: String
        get() = prefs.getString("guest_wifi_pass", "") ?: ""
        set(v) = prefs.edit().putString("guest_wifi_pass", v.take(63)).apply()
    var guestWifiSec: String
        get() = prefs.getString("guest_wifi_sec", "WPA") ?: "WPA"
        set(v) = prefs.edit().putString("guest_wifi_sec", v).apply()

    /** What the greeting calls you. */
    var userName: String
        get() = prefs.getString("user_name", null) ?: ""
        set(v) = prefs.edit().putString("user_name", v.trim().take(20)).apply()

    /** Puff's world extras that can be switched off: sniffly days, overnight stays at friends', new friends via a week-long house build. */
    var puffSniffles: Boolean
        get() = prefs.getBoolean("puff_sniffles", true)
        set(v) = prefs.edit().putBoolean("puff_sniffles", v).apply()
    var puffAwaySleepovers: Boolean
        get() = prefs.getBoolean("puff_away_sleepovers", true)
        set(v) = prefs.edit().putBoolean("puff_away_sleepovers", v).apply()
    var puffHouseBuild: Boolean
        get() = prefs.getBoolean("puff_house_build", true)
        set(v) = prefs.edit().putBoolean("puff_house_build", v).apply()

    /** Break and wind-down nudges from laptop use. */
    var laptopBreak: Boolean
        get() = prefs.getBoolean("laptop_break", true)
        set(v) = prefs.edit().putBoolean("laptop_break", v).apply()

    var warmEvenings: Boolean
        get() = prefs.getBoolean("warm_evenings", true)
        set(v) = prefs.edit().putBoolean("warm_evenings", v).apply()

    var bedtimeHint: Boolean
        get() = prefs.getBoolean("bedtime_hint", true)
        set(v) = prefs.edit().putBoolean("bedtime_hint", v).apply()

    var roomSense: Boolean
        get() = prefs.getBoolean("room_sense", true)
        set(v) = prefs.edit().putBoolean("room_sense", v).apply()

    var desktopColorsJson: String?
        get() = prefs.getString("desktop_colors", null)
        set(v) = prefs.edit().putString("desktop_colors", v).apply()

    var desktopUpdatedMs: Long
        get() = prefs.getLong("desktop_updated_ms", 0L)
        set(v) = prefs.edit().putLong("desktop_updated_ms", v).apply()

    var wellnessWater: Boolean
        get() = prefs.getBoolean("wellness_water", false)
        set(v) = prefs.edit().putBoolean("wellness_water", v).apply()

    var wellnessStretch: Boolean
        get() = prefs.getBoolean("wellness_stretch", false)
        set(v) = prefs.edit().putBoolean("wellness_stretch", v).apply()

    var wellnessEyes: Boolean
        get() = prefs.getBoolean("wellness_eyes", false)
        set(v) = prefs.edit().putBoolean("wellness_eyes", v).apply()

    var wellnessStart: Int
        get() = prefs.getInt("wellness_start", 9)
        set(v) = prefs.edit().putInt("wellness_start", v).apply()

    var wellnessEnd: Int
        get() = prefs.getInt("wellness_end", 21)
        set(v) = prefs.edit().putInt("wellness_end", v).apply()

    var nightScene: String
        get() = prefs.getString("night_scene", "BLACK") ?: "BLACK"
        set(v) = prefs.edit().putString("night_scene", v).apply()

    var frameClock: String
        get() = prefs.getString("frame_clock", "CORNER") ?: "CORNER"
        set(v) = prefs.edit().putString("frame_clock", v).apply()

    var clockFace: String
        get() = prefs.getString("clock_face", "CLASSIC") ?: "CLASSIC"
        set(v) = prefs.edit().putString("clock_face", v).apply()

    /**
     * The blob's energy (the settings slider's five stops). The
     * default is the calm stop （穏やか, 0.0 — the slider's first
     * position) since the user asked for a quieter blob out of the
     * box; a value the user picked stays as picked.
     */
    var blobEnergy: Float
        get() = prefs.getFloat("blob_energy", 0.0f)
        set(v) = prefs.edit().putFloat("blob_energy", v).apply()

    var showServerPill: Boolean
        get() = prefs.getBoolean("show_server_pill", true)
        set(v) = prefs.edit().putBoolean("show_server_pill", v).apply()

    var micOff: Boolean
        get() = prefs.getBoolean("mic_off", MIC_OFF_DEFAULT)
        set(v) = prefs.edit().putBoolean("mic_off", v).apply()

    /**
     * The learned one-shot/streaming boundary for the short-note
     * gate, in PCM bytes (round-7 lightweighting, see
     * [AdaptiveNoteThreshold]): starts at the round-6 default and
     * is walked by measured decode speeds, always within the
     * adaptive range's clamps. Additive key — older builds simply
     * never read it.
     */
    var noteGateThresholdBytes: Int
        get() = prefs.getInt("note_gate_threshold_bytes", ShortNoteGate.THRESHOLD_BYTES)
            .coerceIn(AdaptiveNoteThreshold.MIN_BYTES, AdaptiveNoteThreshold.MAX_BYTES)
        set(v) = prefs.edit().putInt(
            "note_gate_threshold_bytes",
            v.coerceIn(AdaptiveNoteThreshold.MIN_BYTES, AdaptiveNoteThreshold.MAX_BYTES),
        ).apply()

    /**
     * The AudioSource value (see MicInput) that last delivered real
     * input on THIS device; -1 = none known yet. Device-specific, so it
     * is deliberately kept out of the settings export/import (Chores):
     * a source that works here may be the dead one on another device.
     */
    var micSource: Int
        get() = prefs.getInt("mic_source", -1)
        set(v) = prefs.edit().putInt("mic_source", v).apply()

    /**
     * Transcribe voice notes on this device (SenseVoice) and send them
     * as Japanese text; OFF is the speed-priority mode — the note goes
     * as audio exactly as before. Device-local like [micSource]: it is
     * in EchoBackup's KEEP_LOCAL, so a backup restored onto another
     * device never carries this device's choice with it.
     */
    var transcribeOnDevice: Boolean
        get() = prefs.getBoolean("transcribe_on_device", TRANSCRIBE_ON_DEVICE_DEFAULT)
        set(v) = prefs.edit().putBoolean("transcribe_on_device", v).apply()

    /** Weather location; defaults to Jacksonville, FL (Sofa's setting). */
    var weatherLat: Double
        get() = prefs.getFloat("weather_lat", 30.3322f).toDouble()
        set(v) = prefs.edit().putFloat("weather_lat", v.toFloat()).apply()

    var weatherLon: Double
        get() = prefs.getFloat("weather_lon", -81.6557f).toDouble()
        set(v) = prefs.edit().putFloat("weather_lon", v.toFloat()).apply()

    /** The prefecture picked for the weather location in Setup ("" = none picked yet). */
    var weatherPrefecture: String
        get() = prefs.getString("weather_prefecture", null) ?: ""
        set(v) = prefs.edit().putString("weather_prefecture", v).apply()

    var quietEnabled: Boolean
        get() = prefs.getBoolean("quiet_enabled", QuietHours.DEFAULT_ENABLED)
        set(v) = prefs.edit().putBoolean("quiet_enabled", v).apply()

    var quietStart: String
        get() = prefs.getString("quiet_start", null) ?: "22:00"
        set(v) = prefs.edit().putString("quiet_start", v).apply()

    var quietEnd: String
        get() = prefs.getString("quiet_end", null) ?: "07:00"
        set(v) = prefs.edit().putString("quiet_end", v).apply()

    /** Weekend (Sat/Sun) quiet window; blank = same as the weekday window. */
    var quietStartWeekend: String
        get() = prefs.getString("quiet_start_weekend", null) ?: ""
        set(v) = prefs.edit().putString("quiet_start_weekend", v).apply()

    var quietEndWeekend: String
        get() = prefs.getString("quiet_end_weekend", null) ?: ""
        set(v) = prefs.edit().putString("quiet_end_weekend", v).apply()

    /** Dim the screen to a low level while quiet hours run (see GadgetService's watchdog). */
    var quietDim: Boolean
        get() = prefs.getBoolean("quiet_dim", true)
        set(v) = prefs.edit().putBoolean("quiet_dim", v).apply()

    /** The system brightness (0..255) saved when the quiet dim took over; -1 = not dimmed by us. */
    var quietDimSaved: Int
        get() = prefs.getInt("quiet_dim_saved", -1)
        set(v) = prefs.edit().putInt("quiet_dim_saved", v).apply()

    /**
     * The SCREEN_BRIGHTNESS_MODE (0 = manual, 1 = automatic) saved alongside
     * [quietDimSaved] and restored with it, so a system that was on adaptive
     * brightness returns to adaptive. Dims saved by older versions have no
     * mode stored; those restore as automatic (the mode the dim forced off).
     */
    var quietDimSavedMode: Int
        get() = prefs.getInt("quiet_dim_saved_mode", QuietDimRestore.MODE_AUTOMATIC)
        set(v) = prefs.edit().putInt("quiet_dim_saved_mode", v).apply()

    var wakeSensitivity: WakeWord.Sensitivity
        get() = runCatching { WakeWord.Sensitivity.valueOf(prefs.getString("wake_sensitivity", null) ?: "HIGH") }
            .getOrDefault(WakeWord.Sensitivity.HIGH)
        set(v) = prefs.edit().putString("wake_sensitivity", v.name).apply()

    /** Legacy leftover from the removed in-app voice choice; always "SYSTEM" now. Kept so old settings files still parse. */
    var voiceLevel: String
        get() = prefs.getString("voice_level", null) ?: "SYSTEM"
        set(v) = prefs.edit().putString("voice_level", v).apply()

    var wakePhrase: String
        get() = prefs.getString("wake_phrase", null) ?: "ねえ ミューズ"
        set(v) = prefs.edit().putString("wake_phrase", v.trim().lowercase()).apply()

    /** An optional second wake phrase; either it or [wakePhrase] wakes the Echo ("" = only one phrase). */
    var wakePhrase2: String
        get() = prefs.getString("wake_phrase_2", null) ?: ""
        set(v) = prefs.edit().putString("wake_phrase_2", v.trim().lowercase()).apply()

    /** Wake-word listening is paused until this epoch ms (0 = not paused); see [WakePause]. */
    var wakePauseUntil: Long
        get() = prefs.getLong("wake_pause_until", 0L)
        set(v) = prefs.edit().putLong("wake_pause_until", v).apply()

    /** Low-memory wake-word listening for memory-tight devices; see [WakeMemory]. */
    var wakeLowMemory: Boolean
        get() = prefs.getBoolean("wake_low_memory", false)
        set(v) = prefs.edit().putBoolean("wake_low_memory", v).apply()

    /**
     * Barge-in: while a reply is being read aloud, the stop word or the
     * wake phrase cuts the speech off and starts listening, instead of
     * only stopping the voice.
     */
    var bargeIn: Boolean
        get() = prefs.getBoolean("barge_in", true)
        set(v) = prefs.edit().putBoolean("barge_in", v).apply()

    /** Speech volume follows the room's noise level (see [AmbientVolume]). */
    var ttsAutoVolume: Boolean
        get() = prefs.getBoolean("tts_auto_volume", true)
        set(v) = prefs.edit().putBoolean("tts_auto_volume", v).apply()

    /**
     * Timer / alarm sound volume as a relative scale (1.0 = the device's
     * alarm volume as-is), kept separate from the speech volume: the ring
     * can stay loud while replies stay quiet, or the other way round.
     */
    var timerVolume: Float
        get() = prefs.getFloat("timer_volume", 1.0f)
        set(v) = prefs.edit().putFloat("timer_volume", v).apply()

    /** Count a timer's last seconds aloud (see [TimerCountdown]). */
    var timerCountdownVoice: Boolean
        get() = prefs.getBoolean("timer_countdown_voice", true)
        set(v) = prefs.edit().putBoolean("timer_countdown_voice", v).apply()

    /** The system TTS voice the user picked in Setup (a Voice.name); blank = automatic. */
    var ttsVoice: String
        get() = prefs.getString("tts_voice", null) ?: ""
        set(v) = prefs.edit().putString("tts_voice", v).apply()

    /** The system TTS speech rate the user picked in Setup (1.0 = the engine's normal speed). */
    var ttsRate: Float
        get() = prefs.getFloat("tts_rate", 1.0f)
        set(v) = prefs.edit().putFloat("tts_rate", v).apply()

    /**
     * The speech rate for the system voice. Until the user picks one, it
     * falls back to the old shared [ttsRate], so an existing choice
     * carries over.
     */
    var ttsRateSystem: Float
        get() = if (prefs.contains("tts_rate_system")) prefs.getFloat("tts_rate_system", 1.0f) else ttsRate
        set(v) = prefs.edit().putFloat("tts_rate_system", v).apply()

    /** The system TTS pitch the user picked in Setup (1.0 = the voice's natural pitch). */
    var ttsPitch: Float
        get() = prefs.getFloat("tts_pitch", 1.0f)
        set(v) = prefs.edit().putFloat("tts_pitch", v).apply()

    /** Pause between sentences while speaking, in ms (0 = the engine's own pacing) (see [SentencePause]). */
    var ttsSentencePauseMs: Int
        get() = prefs.getInt("tts_sentence_pause_ms", 0)
        set(v) = prefs.edit().putInt("tts_sentence_pause_ms", v).apply()

    /** How replies are spoken: 自動 (default, system voice when it can speak Japanese) / システム. A stored 内蔵 value falls back to 自動. */
    var ttsEngine: TtsEngineChoice
        get() = TtsEngineChoice.fromName(prefs.getString("tts_engine", null))
        set(v) = prefs.edit().putString("tts_engine", v.name).apply()

    /** Let the automatic update check run only inside this daily window (see UpdateWindow). */
    var updateWindowEnabled: Boolean
        get() = prefs.getBoolean("update_window_enabled", false)
        set(v) = prefs.edit().putBoolean("update_window_enabled", v).apply()

    var updateWindowStart: String
        get() = prefs.getString("update_window_start", null) ?: "08:00"
        set(v) = prefs.edit().putString("update_window_start", v).apply()

    var updateWindowEnd: String
        get() = prefs.getString("update_window_end", null) ?: "22:00"
        set(v) = prefs.edit().putString("update_window_end", v).apply()

    /** Recent hands-free wakes nobody spoke after, as CSV epoch ms (see [FalseWakeWatch]). */
    var falseWakeEvents: String
        get() = prefs.getString("false_wake_events", null) ?: ""
        set(v) = prefs.edit().putString("false_wake_events", v).apply()

    /** When the false-wake sensitivity suggestion was last shown (epoch ms; 0 = never). */
    var falseWakeSuggestedMs: Long
        get() = prefs.getLong("false_wake_suggested_ms", 0L)
        set(v) = prefs.edit().putLong("false_wake_suggested_ms", v).apply()

    /** Caption text scale picked in Setup: 0.85 （小） / 1.0 （中） / 1.3 （大）. */
    var captionSize: Float
        get() = prefs.getFloat("caption_size", 1.0f)
        set(v) = prefs.edit().putFloat("caption_size", v).apply()

    /** Derive the wake sensitivity from the room's noise floor instead of the manual choice (see [AutoSensitivity]). */
    var wakeAutoSensitivity: Boolean
        get() = prefs.getBoolean("wake_auto_sensitivity", false)
        set(v) = prefs.edit().putBoolean("wake_auto_sensitivity", v).apply()

    /** The user's own offline voice commands (see [CustomCommands]). */
    var customCommands: List<CustomCommands.Entry>
        get() = CustomCommands.decode(prefs.getString("custom_commands", null))
        set(v) = prefs.edit().putString("custom_commands", CustomCommands.encode(v)).apply()

    /** The first-launch offer to download the wake-word model has been shown (either answer). */
    var wakeModelOffered: Boolean
        get() = prefs.getBoolean("wake_model_offered", false)
        set(v) = prefs.edit().putBoolean("wake_model_offered", v).apply()

    /** Folder (SAF tree URI) the scheduled export writes to; blank = not chosen. */
    var autoExportTreeUri: String
        get() = prefs.getString("auto_export_tree_uri", null) ?: ""
        set(v) = prefs.edit().putString("auto_export_tree_uri", v).apply()

    /** How often the scheduled export runs: なし / 毎日 / 毎週. */
    var autoExportFreq: com.rusty.museecho.integrations.AutoExportFreq
        get() = com.rusty.museecho.integrations.AutoExportFreq.fromName(prefs.getString("auto_export_freq", null))
        set(v) = prefs.edit().putString("auto_export_freq", v.name).apply()

    /** How many scheduled exports to keep in the folder; older ones are deleted. */
    var autoExportKeep: Int
        get() = prefs.getInt("auto_export_keep", 5)
        set(v) = prefs.edit().putInt("auto_export_keep", v).apply()

    /** The weekly auto-restart option (see [WeeklyRestart]). */
    var autoRestartWeekly: Boolean
        get() = prefs.getBoolean("auto_restart_weekly", false)
        set(v) = prefs.edit().putBoolean("auto_restart_weekly", v).apply()

    /** When the app last (auto-)restarted for the weekly restart, or when the option was switched on (epoch ms; 0 = never). */
    var autoRestartLastMs: Long
        get() = prefs.getLong("auto_restart_last_ms", 0L)
        set(v) = prefs.edit().putLong("auto_restart_last_ms", v).apply()

    /** When the scheduled export last succeeded (epoch ms; 0 = never). */
    var autoExportLastMs: Long
        get() = prefs.getLong("auto_export_last_ms", 0L)
        set(v) = prefs.edit().putLong("auto_export_last_ms", v).apply()

    /**
     * When the scheduled export last tried (epoch ms; 0 = never). Failed
     * tries count too, so a broken folder isn't retried — and logged —
     * on every watchdog tick.
     */
    var autoExportLastTryMs: Long
        get() = prefs.getLong("auto_export_last_try_ms", 0L)
        set(v) = prefs.edit().putLong("auto_export_last_try_ms", v).apply()

    /**
     * Back to factory defaults: remove every key this class manages, so each
     * getter falls back to its built-in default. Only Prefs keys go — the
     * "museecho" file is shared, and the keys other stores keep in it are NOT
     * touched: hub_host (Hub), laptop_token (Laptop), hub_backup_key, the
     * update-skip tag (UpdateSkip), last_backup_ms / last_version_seen,
     * ui_in_front and last_crash_relaunch. Pairing and identity never lived
     * here at all: the SDK token, identity.json and pairing.json are files.
     */
    fun resetToDefaults() {
        val e = prefs.edit()
        RESET_KEYS.forEach { e.remove(it) }
        e.apply()
    }

    companion object {
        /**
         * The mic is on from the start: wake-word listening is ON unless
         * the user turned it off, and the mic is off only if the user
         * switched it off. (Wake-word listening used to default off, so
         * a fresh install ignored the wake word until the user found
         * the toggle — the opposite of the intended design.) Nothing
         * writes "wake_word" / "mic_off" except the user's own toggles,
         * so these defaults are also what existing installs fall back
         * to when they never touched them.
         */
        const val WAKE_WORD_ENABLED_DEFAULT = true
        const val MIC_OFF_DEFAULT = false

        /** On-device transcription is on unless the user chose the speed-priority mode. */
        const val TRANSCRIBE_ON_DEVICE_DEFAULT = true

        /** Every SharedPreferences key owned by [Prefs] (see [resetToDefaults]). */
        private val RESET_KEYS = listOf(
            "ambience", "announced_alerts", "auto_brightness", "auto_export_freq", "auto_export_keep",
            "auto_export_last_ms", "auto_export_last_try_ms", "auto_export_tree_uri",
            "auto_restart_last_ms", "auto_restart_weekly",
            "background", "bedtime_hint",
            "blob_birthday", "blob_energy", "blob_friend", "blob_name", "blob_room", "blob_sounds",
            "brightness_mode",
            "caption_size", "clock_face", "come_to_front", "custom_commands", "daily_thing", "daily_thing_json",
            "day_night_look", "desktop_colors", "desktop_updated_ms", "diary", "dismissed_alerts",
            "display_name", "error_cue", "follow_up", "frame_clock", "frame_delay_min", "frame_favs",
            "frame_hidden", "guest_until", "guest_wifi_pass", "guest_wifi_sec", "guest_wifi_ssid",
            "laptop_break", "laptop_known_apps", "laptop_muted_apps", "laptop_notifications",
            "manual_brightness", "mic_off", "mic_source", "morning_brief", "muse_name", "night_off_min",
            "night_scene", "page_order", "pages_hidden", "pairing_cue", "puff_away_sleepovers", "puff_house_build",
            "puff_sniffles", "quiet_dim", "quiet_dim_saved", "quiet_dim_saved_mode", "quiet_enabled", "quiet_end",
            "quiet_end_weekend", "quiet_skip_until", "quiet_start", "quiet_start_weekend",
            "quiet_until", "return_to_front", "room_sense", "show_gadget_alerts",
            "show_muse_initiated", "show_server_pill", "speak_replies", "still_until", "theme",
            "thing_history", "thinking_cue", "barge_in", "false_wake_events", "false_wake_suggested_ms", "timer_countdown_voice", "timer_volume", "transcribe_on_device", "tts_auto_volume", "tts_engine", "tts_pitch", "tts_rate", "tts_rate_system", "tts_sentence_pause_ms", "tts_voice", "ui_sounds", "update_window_enabled", "update_window_end", "update_window_start", "user_name", "voice_level",
            "wake_auto_sensitivity", "wake_low_memory", "wake_model_offered", "wake_pause_until", "wake_phrase", "wake_phrase_2", "wake_sensitivity", "wake_word", "warm_evenings",
            "weather_accents", "weather_lat", "weather_lon", "weather_prefecture", "wellness_end", "wellness_eyes",
            "wellness_start", "wellness_stretch", "wellness_water",
        )
    }
}
