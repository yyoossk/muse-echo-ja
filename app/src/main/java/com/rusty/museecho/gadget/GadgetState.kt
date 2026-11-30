package com.rusty.museecho.gadget

import android.graphics.Bitmap
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** What the screen shows when it isn't the idle face. */
sealed class Screen {
    data object Idle : Screen()
    data class Image(val bitmap: Bitmap, val caption: String) : Screen()
    data class Text(val title: String, val body: String) : Screen()
    /** A long reply opened full screen ("Read more"): Markdown, scrolled by touch, closed with its button. */
    data class Reader(val title: String, val markdown: String) : Screen()
}

enum class Link { NOT_PAIRED, NO_TOKEN, CONNECTING, CONNECTED, RECONNECTING }

enum class Talk { IDLE, LISTENING, SENDING, WAITING, REPLIED, ERROR }

/** The blob's face. Pixel can set one for a while (blob.mood); otherwise it follows what's going on. */
enum class Mood { NEUTRAL, HAPPY, CURIOUS, WORRIED, SLEEPY, DROWSY, SURPRISED, SAD, WINK }

/** One-off blob animations: from Pixel (blob.react), events, or its own idle antics. */
enum class Reaction(val ms: Long) {
    HOP(900), NOD(900), SHAKE(900), WINK(1100), CELEBRATE(2800),
    YAWN(2600), STRETCH(2000), HICCUP(1300), PEEK(2600), WANDER(6000),
    WAVE(2000), STARTLE(1400), DIZZY(2600), NUDGE(3000), COVER_EARS(2200), LEAN_IN(2000),
    TEAR_PAGE(1800), TUCK_IN(3000),
}

/** Something the blob holds up (blob.hold, or its own forecast props). */
enum class HeldItem { NONE, FORTUNE, WATERING_CAN, PACKAGE, UMBRELLA, LETTER, GIFT, COFFEE, HEART, STAR, BALLOON, CAKE, SUNGLASSES, SUITCASE, CAMERA, BAG, CALENDAR, NOTE, SERVER, SUN, HOURGLASS }

data class Held(val item: HeldItem, val text: String, val untilMs: Long)

data class Bubble(val text: String, val untilMs: Long)

/** The blob's friend(s) visiting: what they're doing, who (Friend ids), until [untilMs]. */
data class FriendVisit(val activity: String, val startMs: Long, val untilMs: Long, val color: Long, val friendIds: List<String> = emptyList())

/** What the friends' visit looks like right now (the visit's script updates it as it goes). */
data class FriendScene(
    /** Tic-tac-toe: 9 cells of ' ', 'X' (the blob) or 'O' (the friend). */
    val board: String? = null,
    /** Catch: when the current throw started, and which way it's going. */
    val throwAt: Long = 0,
    val toFriend: Boolean = true,
    val teacups: Boolean = false,
    val snack: String = "",
    val book: Boolean = false,
    val popcorn: Boolean = false,
    val party: Boolean = false,
    val pillow: Boolean = false,
    /** The friend (id) who turned up sad, until cheered up. */
    val sadId: String? = null,
    /** Group photo day: everyone lined up, and when the camera flashed. */
    val groupPhoto: Boolean = false,
    val flashAt: Long = 0,
    /** Puff's surprise party: the lights are off while everyone hides. */
    val lightsOff: Boolean = false,
    /** Stargazing: a telescope and the night sky. */
    val stargaze: Boolean = false,
    /** Snakes and ladders: Puff's and the friend's squares (1-30), and the last roll. */
    val snakes: Triple<Int, Int, Int>? = null,
    /** Halloween costumes (witch hats) and snowballs instead of a ball. */
    val costume: Boolean = false,
    val snow: Boolean = false,
    /** Hide and seek: the room item the friend is behind (a Decor name). */
    val hidingAt: String? = null,
    val hug: Boolean = false,
    val apart: Boolean = false,
    /** Which friend (id) is blushing / giggling after a tap, until when. */
    val tappedId: String? = null,
    val tappedUntil: Long = 0,
)

data class MoodSet(val mood: Mood, val untilMs: Long)

data class ReactionEvent(val reaction: Reaction, val atMs: Long)

enum class BlePairing { OFF, ADVERTISING, CONNECTED, CONFIRMED, DONE, UNSUPPORTED, FAILED }

/**
 * Process-wide state shared by the foreground service and the activity. Both
 * live in the same process, so plain StateFlows are enough.
 */
object GadgetState {
    private val _link = MutableStateFlow(Link.NOT_PAIRED)
    val link: StateFlow<Link> = _link.asStateFlow()

    private val _linkDetail = MutableStateFlow("")
    val linkDetail: StateFlow<String> = _linkDetail.asStateFlow()

    private val _screen = MutableStateFlow<Screen>(Screen.Idle)
    val screen: StateFlow<Screen> = _screen.asStateFlow()

    private val _talk = MutableStateFlow(Talk.IDLE)
    val talk: StateFlow<Talk> = _talk.asStateFlow()

    /** What Muse heard (the transcript of the last voice note or the typed text). */
    private val _heard = MutableStateFlow("")
    val heard: StateFlow<String> = _heard.asStateFlow()

    /** Muse's latest reply, streamed in as it arrives. */
    private val _reply = MutableStateFlow("")
    val reply: StateFlow<String> = _reply.asStateFlow()

    /** Pictures that came with the reply (rich replies). */
    private val _replyImages = MutableStateFlow<List<Bitmap>>(emptyList())
    val replyImages: StateFlow<List<Bitmap>> = _replyImages.asStateFlow()

    fun setReplyImages(images: List<Bitmap>) {
        _replyImages.value = images
    }

    /** Where the current caption came from, when it isn't an Echo turn ("From the server", "Muse"). */
    private val _replySource = MutableStateFlow<String?>(null)
    val replySource: StateFlow<String?> = _replySource.asStateFlow()

    fun setReplySource(source: String?) {
        _replySource.value = source
    }

    /** Why the current reply isn't being spoken (no Japanese voice, no
     * model, …), shown as a caption line under the reply; null when the
     * reply has a voice or the reason has been seen already. */
    private val _speechNotice = MutableStateFlow<String?>(null)
    val speechNotice: StateFlow<String?> = _speechNotice.asStateFlow()

    fun setSpeechNotice(text: String?) {
        _speechNotice.value = text
    }

    /** Which sentence of the reply is being read ("3 / 8 文"), for long
     * replies; null when there is nothing to count (see [SpeechProgress]). */
    private val _speechProgress = MutableStateFlow<String?>(null)
    val speechProgress: StateFlow<String?> = _speechProgress.asStateFlow()

    fun setSpeechProgress(index: Int, total: Int) {
        _speechProgress.value = SpeechProgress.label(index, total)
    }

    fun clearSpeechProgress() {
        _speechProgress.value = null
    }

    /** The built-in voice's model is loading right now (the startup
     * preload, or the first reply that needs it); shown on the home
     * screen so the wait doesn't look like a hang. */
    private val _builtinPreparing = MutableStateFlow(false)
    val builtinPreparing: StateFlow<Boolean> = _builtinPreparing.asStateFlow()

    fun setBuiltinPreparing(on: Boolean) {
        _builtinPreparing.value = on
    }

    /** True while quiet hours are in effect. */
    private val _quiet = MutableStateFlow(false)
    val quiet: StateFlow<Boolean> = _quiet.asStateFlow()

    fun setQuiet(quiet: Boolean) {
        _quiet.value = quiet
    }

    /** The Echo is speaking right now (the orb pulses with it). */
    private val _speaking = MutableStateFlow(false)
    val speaking: StateFlow<Boolean> = _speaking.asStateFlow()

    fun setSpeaking(on: Boolean) {
        if (_speaking.value && !on) speechEndedAt = System.currentTimeMillis()
        _speaking.value = on
    }

    /** When the Echo last stopped speaking (its own voice can echo into the wake word). */
    @Volatile
    var speechEndedAt = 0L

    /** Mic switched off on screen: no wake word, no voice notes. */
    private val _micOff = MutableStateFlow(false)
    val micOff: StateFlow<Boolean> = _micOff.asStateFlow()

    fun setMicOff(off: Boolean) {
        _micOff.value = off
    }

    /**
     * What the microphone is hearing, as a rolling waveform for the home
     * screen (see [MicWaveform]): the wake-word listener and the note
     * recorder push every buffer they already read, so the strip costs
     * no extra capture. When the pushes stop (mic off, quiet hours),
     * [micWaveAt] goes stale and the strip hides itself.
     */
    private val micWaveform = MicWaveform()
    private val _micWave = MutableStateFlow(List(MicWaveform.SLOTS) { 0f })
    val micWave: StateFlow<List<Float>> = _micWave.asStateFlow()

    /** When the last mic level arrived. */
    @Volatile
    var micWaveAt = 0L
        private set

    fun pushMicLevel(level: Float) {
        val now = System.currentTimeMillis()
        micWaveform.push(level.coerceIn(0f, 1f), now)
        micWaveAt = now
        _micWave.value = micWaveform.snapshot(now)
    }

    /** The screen is off (the offline 「画面を消して」 command): the UI is
     * covered in black until a tap or 「画面をつけて」 brings it back.
     * Listening continues — that's how the voice way back works. */
    private val _screenOff = MutableStateFlow(false)
    val screenOff: StateFlow<Boolean> = _screenOff.asStateFlow()

    fun setScreenOff(off: Boolean) {
        _screenOff.value = off
    }

    /** What audio.play_url is playing, if anything. */
    private val _nowPlaying = MutableStateFlow<String?>(null)
    val nowPlaying: StateFlow<String?> = _nowPlaying.asStateFlow()

    fun setNowPlaying(title: String?) {
        _nowPlaying.value = title
    }

    private val _weather = MutableStateFlow<com.rusty.museecho.integrations.WeatherNow?>(null)
    val weather: StateFlow<com.rusty.museecho.integrations.WeatherNow?> = _weather.asStateFlow()

    fun setWeather(w: com.rusty.museecho.integrations.WeatherNow?) {
        _weather.value = w
    }

    /** Homelab health from the Latitude's echo-hub (null until first fetched or if unreachable). */
    private val _server = MutableStateFlow<com.rusty.museecho.integrations.ServerStatus?>(null)
    val server: StateFlow<com.rusty.museecho.integrations.ServerStatus?> = _server.asStateFlow()

    fun setServer(s: com.rusty.museecho.integrations.ServerStatus?) {
        _server.value = s
    }

    /** Whether the server status pill is shown (a setup toggle). */
    private val _serverPill = MutableStateFlow(true)
    val serverPill: StateFlow<Boolean> = _serverPill.asStateFlow()

    fun setServerPill(on: Boolean) {
        _serverPill.value = on
    }

    /** A newer Muse Echo build waiting on the echo-hub. */
    private val _update = MutableStateFlow<com.rusty.museecho.integrations.Release?>(null)
    val update: StateFlow<com.rusty.museecho.integrations.Release?> = _update.asStateFlow()

    fun setUpdate(r: com.rusty.museecho.integrations.Release?) {
        _update.value = r
    }

    /** The photo-frame slideshow is showing (asked for now, or started by the idle timer). */
    private val _frameShowing = MutableStateFlow(false)
    val frameShowing: StateFlow<Boolean> = _frameShowing.asStateFlow()

    fun showFrame(on: Boolean) {
        _frameShowing.value = on
    }

    /** Overnight: backlight off and the screen black until a tap, alarm or alert. */
    private val _asleep = MutableStateFlow(false)
    val asleep: StateFlow<Boolean> = _asleep.asStateFlow()

    fun setAsleep(on: Boolean) {
        _asleep.value = on
    }

    /** When the laptop started a new album (the blob spins a little record for a while). */
    @Volatile
    var vinylAt = 0L

    /** Last time someone touched the screen (for the idle slideshow). */
    @Volatile
    var lastTouch = System.currentTimeMillis()

    /**
     * Last time a person actually used the Echo (a touch, or talking to it). Unlike [lastTouch],
     * messages arriving don't count, so background asks to Pixel still find a quiet moment.
     */
    @Volatile
    var lastHuman = System.currentTimeMillis()

    /** A timer or alarm is ringing (the ring screen must stay bright). */
    private val _ringing = MutableStateFlow(false)
    val ringing: StateFlow<Boolean> = _ringing.asStateFlow()

    fun setRinging(on: Boolean) {
        _ringing.value = on
    }

    /** The current note ends by itself when you stop talking (wake word / follow-up). */
    private val _handsFree = MutableStateFlow(false)
    val handsFree: StateFlow<Boolean> = _handsFree.asStateFlow()

    fun setHandsFree(on: Boolean) {
        _handsFree.value = on
    }

    /** A follow-up listen (no wake word) is in progress. */
    private val _followUp = MutableStateFlow(false)
    val followUp: StateFlow<Boolean> = _followUp.asStateFlow()

    fun setFollowUp(on: Boolean) {
        _followUp.value = on
    }

    private val _ble = MutableStateFlow(BlePairing.OFF)
    val ble: StateFlow<BlePairing> = _ble.asStateFlow()

    private val _bleDetail = MutableStateFlow("")
    val bleDetail: StateFlow<String> = _bleDetail.asStateFlow()

    /** What the screen calls the Muse (set by Muse via display.set_profile, or in setup). */
    private val _museName = MutableStateFlow("Muse")
    val museName: StateFlow<String> = _museName.asStateFlow()

    fun setMuseName(name: String) {
        _museName.value = name.ifBlank { "Muse" }
    }

    private val _mood = MutableStateFlow<MoodSet?>(null)
    val mood: StateFlow<MoodSet?> = _mood.asStateFlow()

    /** Show [mood] for [seconds]; NEUTRAL clears it. */
    fun setMood(mood: Mood, seconds: Int) {
        _mood.value = if (mood == Mood.NEUTRAL) null else MoodSet(mood, System.currentTimeMillis() + seconds * 1000L)
    }

    private val _reaction = MutableStateFlow<ReactionEvent?>(null)
    val reaction: StateFlow<ReactionEvent?> = _reaction.asStateFlow()

    fun react(reaction: Reaction) {
        _reaction.value = ReactionEvent(reaction, System.currentTimeMillis())
    }

    /** Something arrived while nobody was looking; the blob glows until the screen is touched. */
    private val _alertGlow = MutableStateFlow(false)
    val alertGlow: StateFlow<Boolean> = _alertGlow.asStateFlow()

    fun setAlertGlow(on: Boolean) {
        _alertGlow.value = on
    }

    /** A silent speech bubble beside the blob (blob.say, or its morning check-in). */
    private val _bubble = MutableStateFlow<Bubble?>(null)
    val bubble: StateFlow<Bubble?> = _bubble.asStateFlow()

    fun say(text: String, seconds: Int) {
        _bubble.value = if (text.isBlank()) null else Bubble(text.trim(), System.currentTimeMillis() + seconds * 1000L)
    }

    private val _style = MutableStateFlow(BlobStyle())
    val style: StateFlow<BlobStyle> = _style.asStateFlow()

    fun setStyle(style: BlobStyle) {
        _style.value = style
    }

    /** The living-room Roku is playing something (polled while it's on). */
    private val _tvPlaying = MutableStateFlow(false)
    val tvPlaying: StateFlow<Boolean> = _tvPlaying.asStateFlow()

    fun setTvPlaying(on: Boolean) {
        _tvPlaying.value = on
    }

    /** A laptop.* or tv.* command Pixel is running right now (the blob looks over). */
    private val _workingOn = MutableStateFlow<String?>(null)
    val workingOn: StateFlow<String?> = _workingOn.asStateFlow()

    fun setWorkingOn(command: String?) {
        _workingOn.value = command
    }

    private val _held = MutableStateFlow<Held?>(null)
    val held: StateFlow<Held?> = _held.asStateFlow()

    fun hold(item: HeldItem, text: String, minutes: Int) {
        _held.value = if (item == HeldItem.NONE) null else Held(item, text.trim(), System.currentTimeMillis() + minutes * 60_000L)
    }

    /** Muse is busy on the Latitude right now (an SSH session or a gadget command), per the echo-hub. */
    private val _museBusy = MutableStateFlow(false)
    val museBusy: StateFlow<Boolean> = _museBusy.asStateFlow()

    fun setMuseBusy(on: Boolean) {
        _museBusy.value = on
    }

    /** The room's lights are off (the Echo's light sensor, with some hysteresis). Null: no sensor. */
    private val _roomDark = MutableStateFlow<Boolean?>(null)
    val roomDark: StateFlow<Boolean?> = _roomDark.asStateFlow()

    fun setRoomDark(dark: Boolean) {
        _roomDark.value = dark
    }

    /** How lively the blob is, 0 (calm) to 1 (hyper); a setup slider. */
    private val _blobEnergy = MutableStateFlow(0.5f)
    val blobEnergy: StateFlow<Float> = _blobEnergy.asStateFlow()

    fun setBlobEnergy(v: Float) {
        _blobEnergy.value = v.coerceIn(0f, 1f)
    }

    /** The speaker is muted (media volume 0). */
    private val _muted = MutableStateFlow(false)
    val muted: StateFlow<Boolean> = _muted.asStateFlow()

    fun setMuted(on: Boolean) {
        _muted.value = on
    }

    /** Active National Weather Service alerts here. */
    private val _alerts = MutableStateFlow<List<com.rusty.museecho.integrations.WeatherAlert>>(emptyList())
    val alerts: StateFlow<List<com.rusty.museecho.integrations.WeatherAlert>> = _alerts.asStateFlow()

    fun setAlerts(list: List<com.rusty.museecho.integrations.WeatherAlert>) {
        _alerts.value = list
    }

    /** Alerts whose banner was closed (the blob still frets about them while they last). */
    private val _dismissedAlerts = MutableStateFlow<Set<String>>(emptySet())
    val dismissedAlerts: StateFlow<Set<String>> = _dismissedAlerts.asStateFlow()

    fun setDismissedAlerts(ids: Set<String>) {
        _dismissedAlerts.value = ids
    }

    /** Said goodnight: tucked in under a blanket until the next touch. */
    private val _tuckedIn = MutableStateFlow(false)
    val tuckedIn: StateFlow<Boolean> = _tuckedIn.asStateFlow()

    fun setTuckedIn(on: Boolean) {
        _tuckedIn.value = on
    }

    /** Screen brightness the goodnight fade has reached (null: not fading). */
    private val _dim = MutableStateFlow<Float?>(null)
    val dim: StateFlow<Float?> = _dim.asStateFlow()

    fun setDim(level: Float?) {
        _dim.value = level
    }

    /** What the blob is holding up while it presents the morning brief. */
    private val _presenting = MutableStateFlow<HeldItem?>(null)
    val presenting: StateFlow<HeldItem?> = _presenting.asStateFlow()

    fun setPresenting(item: HeldItem?) {
        _presenting.value = item
    }

    /** Big days Muse is counting down to (mirrored from the service's store). */
    private val _specialDays = MutableStateFlow<List<com.rusty.museecho.integrations.SpecialDay>>(emptyList())
    val specialDays: StateFlow<List<com.rusty.museecho.integrations.SpecialDay>> = _specialDays.asStateFlow()

    fun setSpecialDays(list: List<com.rusty.museecho.integrations.SpecialDay>) {
        _specialDays.value = list
    }

    /** Today's reminders from Muse (mirrored from the service's store). */
    private val _reminders = MutableStateFlow(com.rusty.museecho.integrations.ReminderDay())
    val reminders: StateFlow<com.rusty.museecho.integrations.ReminderDay> = _reminders.asStateFlow()

    fun setReminders(day: com.rusty.museecho.integrations.ReminderDay) {
        _reminders.value = day
    }

    /** The internet answers (null: not checked yet). Wi-Fi can be up while this is false. */
    private val _internet = MutableStateFlow<Boolean?>(null)
    val internet: StateFlow<Boolean?> = _internet.asStateFlow()

    fun setInternet(on: Boolean?) {
        _internet.value = on
    }

    /** When to leave for today's events: "title|time" to minutes after midnight. */
    private val _leaveBy = MutableStateFlow<Map<String, Int>>(emptyMap())
    val leaveBy: StateFlow<Map<String, Int>> = _leaveBy.asStateFlow()

    fun setLeaveBy(map: Map<String, Int>) {
        _leaveBy.value = map
    }

    /** A turn the Echo started is in flight (its reply streams into the caption). */
    private val _turnActive = MutableStateFlow(false)
    val turnActive: StateFlow<Boolean> = _turnActive.asStateFlow()

    fun setTurnActive(on: Boolean) {
        _turnActive.value = on
    }

    /** The homelab page's data, fetched while it's on screen. */
    private val _homelab = MutableStateFlow<com.rusty.museecho.integrations.Homelab?>(null)
    val homelab: StateFlow<com.rusty.museecho.integrations.Homelab?> = _homelab.asStateFlow()

    fun setHomelab(h: com.rusty.museecho.integrations.Homelab?) {
        _homelab.value = h
    }

    /** Which idle page is showing: 0 clock, 1 agenda, 2 homelab. */
    private val _idlePage = MutableStateFlow(0)
    val idlePage: StateFlow<Int> = _idlePage.asStateFlow()

    /** Note the screen on show / the last user action, for error records (see [LastContext]). */
    fun noteScreen(name: String) = LastContext.noteScreen(name)

    fun noteAction(label: String) = LastContext.noteAction(label, System.currentTimeMillis())

    /** The "what just happened" line [ErrorLog] appends to new entries. */
    fun contextDescription(): String? = LastContext.describe(System.currentTimeMillis())

    fun setIdlePage(p: Int) {
        _idlePage.value = p
    }

    /** A page the pager should move to (HomePage id, 0 = the clock), asked for by a voice command. */
    data class PageRequest(val pageId: Int, val atMs: Long)

    private val _pageRequest = MutableStateFlow<PageRequest?>(null)
    val pageRequest: StateFlow<PageRequest?> = _pageRequest.asStateFlow()

    fun requestPage(pageId: Int) {
        _pageRequest.value = PageRequest(pageId, System.currentTimeMillis())
    }

    fun clearPageRequest() {
        _pageRequest.value = null
    }

    /** The cards under the blob (soon events, labels, signs), shown above the quick actions. */
    private val _blobCards = MutableStateFlow<List<Pair<String, Long>>>(emptyList())
    val blobCards: StateFlow<List<Pair<String, Long>>> = _blobCards.asStateFlow()

    fun setBlobCards(cards: List<Pair<String, Long>>) {
        _blobCards.value = cards
    }

    /** Little blob sounds asked for by the screen (a tap); the service plays them if allowed. */
    private val _sounds = kotlinx.coroutines.flow.MutableSharedFlow<BlobSound>(extraBufferCapacity = 4)
    val sounds: kotlinx.coroutines.flow.SharedFlow<BlobSound> = _sounds

    fun chirp(sound: BlobSound) {
        _sounds.tryEmit(sound)
    }

    /**
     * A short forced look from the settings page's blob playground: [kind] is accessory, prop,
     * color, weather, holiday or state, shown until [untilMs] without changing any setting.
     */
    data class BlobPreview(val kind: String, val value: String, val untilMs: Long)

    private val _preview = MutableStateFlow<BlobPreview?>(null)
    val preview: StateFlow<BlobPreview?> = _preview.asStateFlow()

    fun preview(kind: String, value: String, ms: Long) {
        _preview.value = BlobPreview(kind, value, System.currentTimeMillis() + ms)
    }

    /** The quick-action buttons showing now: the set for this part of the day, or the all-day ones. */
    private val _quickNow = MutableStateFlow<List<com.rusty.museecho.integrations.QuickAction>>(emptyList())
    val quickNow: StateFlow<List<com.rusty.museecho.integrations.QuickAction>> = _quickNow.asStateFlow()

    fun setQuickNow(list: List<com.rusty.museecho.integrations.QuickAction>) {
        _quickNow.value = list
    }

    private val _forecast = MutableStateFlow<com.rusty.museecho.integrations.Forecast?>(null)
    val forecast: StateFlow<com.rusty.museecho.integrations.Forecast?> = _forecast.asStateFlow()

    fun setForecast(f: com.rusty.museecho.integrations.Forecast?) {
        _forecast.value = f
    }

    /** Whole-app colour theme and background (AppTheme / AppBackground names). */
    private val _theme = MutableStateFlow("MIDNIGHT")
    val theme: StateFlow<String> = _theme.asStateFlow()
    private val _background = MutableStateFlow("PLAIN")
    val background: StateFlow<String> = _background.asStateFlow()

    fun setTheme(name: String) {
        _theme.value = name
    }

    fun setBackground(name: String) {
        _background.value = name
    }

    /** The laptop's desktop colours (matugen names to "#rrggbb"), for the Laptop colours theme. */
    private val _desktopColors = MutableStateFlow<Map<String, String>>(emptyMap())
    val desktopColors: StateFlow<Map<String, String>> = _desktopColors.asStateFlow()

    fun setDesktopColors(c: Map<String, String>) {
        _desktopColors.value = c
    }

    /** The laptop's wallpaper, saved on the Echo (the file, and when it last changed). */
    private val _desktopWallpaper = MutableStateFlow<Pair<java.io.File, Long>?>(null)
    val desktopWallpaper: StateFlow<Pair<java.io.File, Long>?> = _desktopWallpaper.asStateFlow()

    fun setDesktopWallpaper(f: java.io.File?) {
        _desktopWallpaper.value = f?.takeIf { it.isFile }?.let { it to it.lastModified() }
    }

    /** The blob's diary (newest last). */
    private val _diary = MutableStateFlow<List<DiaryEntry>>(emptyList())
    val diary: StateFlow<List<DiaryEntry>> = _diary.asStateFlow()

    fun setDiary(list: List<DiaryEntry>) {
        _diary.value = list
    }

    private val _diaryOn = MutableStateFlow(true)
    val diaryOn: StateFlow<Boolean> = _diaryOn.asStateFlow()

    fun setDiaryOn(on: Boolean) {
        _diaryOn.value = on
    }

    /** Today's thing of the day (null: none yet, or switched off). */
    private val _dailyThing = MutableStateFlow<DailyThing?>(null)
    val dailyThing: StateFlow<DailyThing?> = _dailyThing.asStateFlow()

    fun setDailyThing(t: DailyThing?) {
        _dailyThing.value = t
    }

    /** What's in the blob's room so far (Decor names). Empty: room switched off or nothing yet. */
    private val _room = MutableStateFlow<Set<String>>(emptySet())
    val room: StateFlow<Set<String>> = _room.asStateFlow()

    fun setRoom(items: Set<String>) {
        _room.value = items
    }

    /** The swipe pages' order (HomePage names) and the hidden ones. */
    private val _pageOrder = MutableStateFlow<List<String>>(emptyList())
    val pageOrder: StateFlow<List<String>> = _pageOrder.asStateFlow()
    private val _pagesHidden = MutableStateFlow<Set<String>>(emptySet())
    val pagesHidden: StateFlow<Set<String>> = _pagesHidden.asStateFlow()

    fun setPages(order: List<String>, hidden: Set<String>) {
        _pageOrder.value = order
        _pagesHidden.value = hidden
    }

    /** The blob's photo album (oldest first). */
    private val _album = MutableStateFlow<List<AlbumShot>>(emptyList())
    val album: StateFlow<List<AlbumShot>> = _album.asStateFlow()

    fun setAlbum(list: List<AlbumShot>) {
        _album.value = list
    }

    /** Where the full-size blob is on screen, in window pixels, per page (0 clock, 8 Blob page). */
    val blobBounds = java.util.concurrent.ConcurrentHashMap<Int, android.graphics.Rect>()

    /** The window-box garden's stage: 0 soil, 1 sprouts, 2 leaves and buds, 3 flowers. */
    private val _garden = MutableStateFlow(0)
    val garden: StateFlow<Int> = _garden.asStateFlow()

    fun setGarden(stage: Int) {
        _garden.value = stage
    }


    /**
     * "Hold still": no idle motion (breathing, drifting, idle antics, energy hops, friends bobbing)
     * until this time; Long.MAX_VALUE means until turned off, 0 means off.
     */
    private val _stillUntil = MutableStateFlow(0L)
    val stillUntil: StateFlow<Long> = _stillUntil.asStateFlow()

    fun setStillUntil(ms: Long) {
        _stillUntil.value = ms
    }

    fun holdingStill() = _stillUntil.value > System.currentTimeMillis()

    /** The room's seasonal decorations (a RoomTheme name). */
    private val _roomTheme = MutableStateFlow("")
    val roomTheme: StateFlow<String> = _roomTheme.asStateFlow()

    fun setRoomTheme(name: String) {
        _roomTheme.value = name
    }

    /** Today's agenda items (for the morning hello). */
    @Volatile
    var agendaToday: () -> List<com.rusty.museecho.integrations.AgendaItem> = { emptyList() }

    /** The look settings the screens follow (from Prefs). */
    data class Looks(val dayNight: Boolean = true, val ambience: Boolean = true, val userName: String = "", val weatherAccents: Boolean = true)
    private val _looks = MutableStateFlow(Looks())
    val looks: StateFlow<Looks> = _looks.asStateFlow()

    fun setLooks(p: Prefs) {
        _looks.value = Looks(p.dayNightLook, p.ambience, p.userName, p.weatherAccents)
    }

    /** The volume / brightness popup: which ("volume" or "brightness"), the level 0..1, and when. */
    data class LevelPopup(val kind: String, val level: Float, val atMs: Long)
    private val _levelPopup = MutableStateFlow<LevelPopup?>(null)
    val levelPopup: StateFlow<LevelPopup?> = _levelPopup.asStateFlow()

    fun showLevel(kind: String, level: Float) {
        _levelPopup.value = LevelPopup(kind, level.coerceIn(0f, 1f), System.currentTimeMillis())
    }

    /** Night light: a tap in a dark room at night gives a soft warm glow (and a drowsy Puff) for a couple of minutes. */
    private val _nightLight = MutableStateFlow(false)
    val nightLight: StateFlow<Boolean> = _nightLight.asStateFlow()
    @Volatile var nightLightStart = 0L
    const val NIGHT_LIGHT_MS = 2 * 60_000L

    fun startNightLight() {
        nightLightStart = System.currentTimeMillis()
        _nightLight.value = true
    }

    fun endNightLight() {
        _nightLight.value = false
    }

    /** A sniffly day: a rosy nose, sneezes, and (once Rusty's tucked it in) a blanket. */
    private val _sniffles = MutableStateFlow(false)
    val sniffles: StateFlow<Boolean> = _sniffles.asStateFlow()
    private val _sickBlanket = MutableStateFlow(false)
    val sickBlanket: StateFlow<Boolean> = _sickBlanket.asStateFlow()

    fun setSniffles(on: Boolean, blanket: Boolean) {
        _sniffles.value = on
        _sickBlanket.value = on && blanket
    }

    /** Something Puff brought Rusty back from a trip (emoji, what, from whom), shown for the day. */
    data class Souvenir(val emoji: String, val what: String, val from: String, val date: String)
    private val _souvenir = MutableStateFlow<Souvenir?>(null)
    val souvenir: StateFlow<Souvenir?> = _souvenir.asStateFlow()

    fun setSouvenir(s: Souvenir?) {
        _souvenir.value = s
    }

    /** A festival shown on the street for a while (the playground), until [Pair.second]. */
    private val _festivalPreview = MutableStateFlow<Pair<String, Long>?>(null)
    val festivalPreview: StateFlow<Pair<String, Long>?> = _festivalPreview.asStateFlow()

    fun previewFestival(name: String, untilMs: Long) {
        _festivalPreview.value = name to untilMs
    }

    /** A snowman in Puff's room since the first snow (until it thaws). */
    private val _snowman = MutableStateFlow(false)
    val snowman: StateFlow<Boolean> = _snowman.asStateFlow()

    fun setSnowman(on: Boolean) {
        _snowman.value = on
    }

    /** A friend's relative, over for the day (shown as friend id "guest"). */
    private val _guest = MutableStateFlow<Friend?>(null)
    val guest: StateFlow<Friend?> = _guest.asStateFlow()

    fun setGuest(f: Friend?) {
        _guest.value = f
    }

    /** Puff's away visiting a friend (its id) until [Trip.untilMs]. */
    data class Trip(val friendId: String, val untilMs: Long, val overnight: Boolean = false)

    private val _trip = MutableStateFlow<Trip?>(null)
    val trip: StateFlow<Trip?> = _trip.asStateFlow()

    fun setTrip(t: Trip?) {
        _trip.value = t
    }

    /** The main blob's own name (Pixel picks it; changeable in Setup). Empty until named. */
    private val _blobName = MutableStateFlow("")
    val blobName: StateFlow<String> = _blobName.asStateFlow()

    fun setBlobName(n: String) {
        _blobName.value = n
    }

    /** The blob's name, or "ブロブ" until it has one. */
    fun blobCalled(): String = _blobName.value.ifBlank { "ブロブ" }

    /** The same, for the start of a sentence or a title ("Puff", or "The blob" until named). */
    fun BlobCalled(): String = blobCalled().replaceFirstChar { it.uppercase() }


    /** The blob's friend, while it's visiting. */
    private val _friend = MutableStateFlow<FriendVisit?>(null)
    val friend: StateFlow<FriendVisit?> = _friend.asStateFlow()

    fun setFriend(v: FriendVisit?) {
        _friend.value = v
    }

    /** What each visiting friend is saying right now (friend id to text; "" = the first friend). */
    private val _friendSay = MutableStateFlow<Map<String, String>>(emptyMap())
    val friendSay: StateFlow<Map<String, String>> = _friendSay.asStateFlow()

    /** [text] for friend [id] (null clears it). */
    fun setFriendSay(text: String?, id: String = "") {
        _friendSay.update { if (text == null) it - id else it + (id to text) }
    }

    fun clearFriendSay() {
        _friendSay.value = emptyMap()
    }

    private val _friendScene = MutableStateFlow(FriendScene())
    val friendScene: StateFlow<FriendScene> = _friendScene.asStateFlow()

    fun scene(change: (FriendScene) -> FriendScene) {
        _friendScene.update(change)
    }

    /** All the friends, their diaries and postcards. */
    private val _friends = MutableStateFlow(FriendsData())
    val friends: StateFlow<FriendsData> = _friends.asStateFlow()

    fun setFriends(d: FriendsData) {
        _friends.value = d
    }

    /** Room items a friend moved (Decor name to sideways shift, in room units). */
    private val _roomShift = MutableStateFlow<Map<String, Float>>(emptyMap())
    val roomShift: StateFlow<Map<String, Float>> = _roomShift.asStateFlow()

    fun setRoomShift(m: Map<String, Float>) {
        _roomShift.value = m
    }

    /** The friends' own album (every visit gets a picture, unlike the one-a-day album). */
    private val _friendAlbum = MutableStateFlow<List<AlbumShot>>(emptyList())
    val friendAlbum: StateFlow<List<AlbumShot>> = _friendAlbum.asStateFlow()

    fun setFriendAlbum(list: List<AlbumShot>) {
        _friendAlbum.value = list
    }

    /** A new phone on the Wi-Fi: offer guest mode (its name, or "" for unnamed). Null: nothing to ask. */
    private val _visitorPrompt = MutableStateFlow<String?>(null)
    val visitorPrompt: StateFlow<String?> = _visitorPrompt.asStateFlow()

    fun setVisitorPrompt(name: String?) {
        _visitorPrompt.value = name
    }

    /** This week on the Latitude, as Pixel wrote it (text, when). */
    private val _weekRecap = MutableStateFlow<Pair<String, Long>?>(null)
    val weekRecap: StateFlow<Pair<String, Long>?> = _weekRecap.asStateFlow()

    fun setWeekRecap(r: Pair<String, Long>?) {
        _weekRecap.value = r
    }

    /** Warm evening tint over the screen, 0 (off) to 1 (full). */
    private val _warmth = MutableStateFlow(0f)
    val warmth: StateFlow<Float> = _warmth.asStateFlow()

    fun setWarmth(v: Float) {
        _warmth.value = v
    }

    /** The touch timer / alarm pad is open (tap the clock). */
    private val _timePad = MutableStateFlow(false)
    val timePad: StateFlow<Boolean> = _timePad.asStateFlow()

    fun setTimePad(open: Boolean) {
        _timePad.value = open
    }

    /** What the screen shows when it sleeps overnight (a NightScene name). */
    private val _nightScene = MutableStateFlow("BLACK")
    val nightScene: StateFlow<String> = _nightScene.asStateFlow()

    fun setNightScene(name: String) {
        _nightScene.value = name
    }

    /** Caption text scale from Setup (0.85 / 1.0 / 1.3), applied where captions are drawn. */
    private val _captionScale = MutableStateFlow(1.0f)
    val captionScale: StateFlow<Float> = _captionScale.asStateFlow()

    fun setCaptionScale(scale: Float) {
        _captionScale.value = scale
    }

    /** The laptop settings page wants live pictures of the screen until this time. */
    @Volatile
    var screenWantedUntil = 0L
    /** The phone is watching: pictures every second rather than every two. */
    @Volatile var screenFastUntil = 0L
    /** Whether a guest Wi-Fi network is set up (for the QR code button). */
    private val _guestWifi = MutableStateFlow(false)
    val guestWifi: StateFlow<Boolean> = _guestWifi.asStateFlow()
    fun setGuestWifi(on: Boolean) { _guestWifi.value = on }

    /** The phone's remote is open: check the inbox often so its buttons respond quickly. */
    @Volatile var fastInboxUntil = 0L

    /** Screen-cleaning mode: touches are ignored until this time. */
    private val _cleaningUntil = MutableStateFlow(0L)
    val cleaningUntil: StateFlow<Long> = _cleaningUntil.asStateFlow()

    fun startCleaning(seconds: Int) {
        _cleaningUntil.value = System.currentTimeMillis() + seconds * 1000L
    }

    fun cleaning(now: Long = System.currentTimeMillis()) = _cleaningUntil.value > now

    /** Room light from the sensor, lux (-1 until it reports). */
    @Volatile
    var lux = -1f

    /** Guest mode: personal things are hidden until this time (0 = off). */
    private val _guestUntil = MutableStateFlow(0L)
    val guestUntil: StateFlow<Long> = _guestUntil.asStateFlow()

    fun setGuestUntil(ms: Long) {
        _guestUntil.value = ms
    }

    fun guestMode(now: Long = System.currentTimeMillis()) = _guestUntil.value > now

    /** The laptop's battery and what it's playing, while it's home. */
    private val _laptopStatus = MutableStateFlow<com.rusty.museecho.integrations.LaptopStatus?>(null)
    val laptopStatus: StateFlow<com.rusty.museecho.integrations.LaptopStatus?> = _laptopStatus.asStateFlow()

    fun setLaptopStatus(s: com.rusty.museecho.integrations.LaptopStatus?) {
        _laptopStatus.value = s
    }

    /** Recent laptop notifications shown as chips (newest last). */
    private val _laptopNotes = MutableStateFlow<List<com.rusty.museecho.integrations.LaptopNotification>>(emptyList())
    val laptopNotes: StateFlow<List<com.rusty.museecho.integrations.LaptopNotification>> = _laptopNotes.asStateFlow()

    fun addLaptopNote(n: com.rusty.museecho.integrations.LaptopNotification) {
        _laptopNotes.update { (it + n).takeLast(3) }
    }

    fun dismissLaptopNote(id: Int) {
        _laptopNotes.update { list -> list.filterNot { it.id == id } }
    }

    /** Schoolwork due soon (mirrored from the service's store). */
    private val _assignments = MutableStateFlow<List<com.rusty.museecho.integrations.Assignment>>(emptyList())
    val assignments: StateFlow<List<com.rusty.museecho.integrations.Assignment>> = _assignments.asStateFlow()

    fun setAssignments(list: List<com.rusty.museecho.integrations.Assignment>) {
        _assignments.value = list
    }

    /** Photo-frame favourites and hidden photos (file names). */
    private val _frameFavs = MutableStateFlow<Set<String>>(emptySet())
    val frameFavs: StateFlow<Set<String>> = _frameFavs.asStateFlow()
    private val _frameHidden = MutableStateFlow<Set<String>>(emptySet())
    val frameHidden: StateFlow<Set<String>> = _frameHidden.asStateFlow()

    fun setFrameMarks(favs: Set<String>, hidden: Set<String>) {
        _frameFavs.value = favs
        _frameHidden.value = hidden
    }

    /** The photo slideshow's clock style (a FrameClock name). */
    private val _frameClock = MutableStateFlow("CORNER")
    val frameClock: StateFlow<String> = _frameClock.asStateFlow()

    fun setFrameClock(name: String) {
        _frameClock.value = name
    }

    /** The idle screen's clock style (a ClockFace name). */
    private val _clockFace = MutableStateFlow("CLASSIC")
    val clockFace: StateFlow<String> = _clockFace.asStateFlow()

    fun setClockFace(name: String) {
        _clockFace.value = name
    }

    /** Loudness of music from audio.play_url, 0..1, or -1 when unknown. */
    @Volatile
    var musicLevel: () -> Float = { -1f }

    /** Loudness of the Echo's own voice, 0..1, or -1 when unknown (system TTS). */
    @Volatile
    var outputLevel: () -> Float = { -1f }

    private val _log = MutableStateFlow<List<String>>(emptyList())
    val log: StateFlow<List<String>> = _log.asStateFlow()

    /** Bumped whenever the screen content should bring the app to the front. */
    private val _attention = MutableStateFlow(0)
    val attention: StateFlow<Int> = _attention.asStateFlow()

    fun setLink(link: Link, detail: String = "") {
        _link.value = link
        _linkDetail.value = detail
    }

    fun show(screen: Screen) {
        _screen.value = screen
        if (screen !is Screen.Idle) _attention.update { it + 1 }
    }

    fun setTalk(talk: Talk) {
        _talk.value = talk
        if (talk == Talk.LISTENING || talk == Talk.SENDING) lastChat = System.currentTimeMillis()
    }

    /** When someone last talked to Pixel through the Echo (the blob gets bored after a while). */
    @Volatile
    var lastChat = System.currentTimeMillis()

    fun setHeard(text: String) {
        _heard.value = text
    }

    fun setReply(text: String) {
        _reply.value = text
        if (text.isNotEmpty()) _attention.update { it + 1 }
    }

    fun setBle(state: BlePairing, detail: String = "") {
        _ble.value = state
        _bleDetail.value = detail
    }

    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.US)

    fun log(line: String) {
        android.util.Log.i("MuseEcho", line)
        val stamped = "${timeFormat.format(Date())}  $line"
        _log.update { (it + stamped).takeLast(200) }
    }

    /** Empty the on-screen log (the Setup panel's 「ログを消す」 button). */
    fun clearLog() {
        _log.value = emptyList()
    }

    // -- Fun things: the mail truck, trivia night ----------------------

    /** When the mail truck last pulled up with a letter from Rusty (it drives across for a few seconds). */
    @Volatile var mailTruckAt = 0L

    /** Trivia night: Pixel's questions and how it's going (null: not playing). */
    data class TriviaQ(val q: String, val options: List<String>, val answer: Int)
    data class TriviaGame(val theme: String, val questions: List<TriviaQ> = emptyList(), val at: Int = 0, val score: Int = 0,
        /** The option tapped for the current question (shown for a moment before the next), or -1. */
        val picked: Int = -1, val loading: Boolean = true, val failed: Boolean = false, val lastTouchMs: Long = System.currentTimeMillis()) {
        val done get() = !loading && questions.isNotEmpty() && at >= questions.size
    }
    private val _trivia = MutableStateFlow<TriviaGame?>(null)
    val trivia: StateFlow<TriviaGame?> = _trivia.asStateFlow()
    fun setTrivia(g: TriviaGame?) { _trivia.value = g }
}
