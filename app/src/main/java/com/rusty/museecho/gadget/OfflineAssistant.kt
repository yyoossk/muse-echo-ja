package com.rusty.museecho.gadget

import com.rusty.museecho.integrations.Timers
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * What the Echo can do by itself when Muse is unreachable: timers, alarms,
 * the time and date, and the last weather it fetched. Works on typed text or
 * an offline transcript (Vosk speaks in lowercase words: "set a timer for
 * five minutes", "set an alarm for seven thirty a m").
 */
class OfflineAssistant(
    private val timers: Timers,
    private val weather: () -> com.rusty.museecho.integrations.WeatherNow?,
    private val name: () -> String,
    private val device: Device? = null,
    /** The user's own registered phrases (see [CustomCommands]); read fresh each turn. */
    private val customCommands: () -> List<CustomCommands.Entry> = { emptyList() },
    private val now: () -> Long = System::currentTimeMillis,
) {
    /**
     * The device itself, for the commands that until now only Muse could
     * run: moving between pages, the speaker volume and the screen
     * brightness. Page ids are the ui HomePage ids (0 is the clock/home).
     * Implemented by GadgetService with the same AudioManager / Settings
     * calls the Claude-facing commands (EchoCommands) use.
     */
    interface Device {
        /** Show the page with this HomePage id (0 = clock/home). False when that page isn't available. */
        fun goToPage(pageId: Int): Boolean

        /** Move the speaker volume by [deltaPercent]; returns the new percent. */
        fun adjustVolume(deltaPercent: Int): Int

        /** Set the speaker volume outright; returns the new percent. */
        fun setVolumePercent(percent: Int): Int

        /** The speaker volume right now, 0..100 (for undo snapshots). */
        fun volumePercent(): Int

        /** Move the screen brightness by [deltaPercent]; returns the new percent, or null when it can't be changed. */
        fun adjustBrightness(deltaPercent: Int): Int?

        /** Set the screen brightness outright; returns the new percent, or null when it can't be changed. */
        fun setBrightnessPercent(percent: Int): Int?

        /** The screen brightness right now, 0..100, or null when it can't be read (for undo snapshots). */
        fun brightnessPercent(): Int?

        /** The HomePage id showing right now (for undo snapshots). */
        fun currentPageId(): Int

        /** Turn the screen off (black until tapped or told otherwise) or back on. */
        fun setScreenOff(off: Boolean): Boolean
    }

    /** A parsed Japanese device command; [deviceCommandJa] builds these from compact text. */
    data class DeviceCommand(
        val kind: Kind,
        val pageId: Int = 0,
        val pageLabel: String = "",
        val delta: Int = 0,
        val mute: Boolean = false,
        /** An outright level for VOLUME / BRIGHTNESS (-1 = use [delta] / [mute]). */
        val absolute: Int = -1,
        /** For Kind.SCREEN: true turns the screen off, false back on. */
        val screenOff: Boolean = false,
    ) {
        enum class Kind { PAGE, VOLUME, BRIGHTNESS, SCREEN }

        companion object {
            fun page(id: Int, label: String) = DeviceCommand(Kind.PAGE, pageId = id, pageLabel = label)
            fun volume(delta: Int) = DeviceCommand(Kind.VOLUME, delta = delta)
            fun volumeSet(percent: Int) = DeviceCommand(Kind.VOLUME, absolute = percent)
            fun mute() = DeviceCommand(Kind.VOLUME, mute = true)
            fun brightness(delta: Int) = DeviceCommand(Kind.BRIGHTNESS, delta = delta)
            fun brightnessSet(percent: Int) = DeviceCommand(Kind.BRIGHTNESS, absolute = percent)
            fun screen(off: Boolean) = DeviceCommand(Kind.SCREEN, screenOff = off)
        }
    }
    fun answer(raw: String): String {
        // Japanese transcripts (Vosk JA writes its words space-separated) and
        // typed Japanese go down the Japanese path; everything else is English.
        if (raw.any { it in 'ぁ'..'ヿ' || it in '一'..'鿿' }) return answerJa(raw)
        val t = normalise(raw)
        return when {
            t.isBlank() -> "聞き取れませんでした。"
            CANCEL_TIMER.containsMatchIn(t) -> cancel(t)
            TIME_LEFT.containsMatchIn(t) && TIMERS_WORD.containsMatchIn(t) -> left()
            TIMER_WORD.containsMatchIn(t) || SET_FOR.containsMatchIn(t) -> timer(t)
            ALARM_WORD.containsMatchIn(t) -> alarm(t)
            DATE_ASK.containsMatchIn(t) ->
                "${SimpleDateFormat("M月d日（E）", Locale.JAPANESE).format(Date(now()))}です。"
            TIME_ASK.containsMatchIn(t) ->
                "${SimpleDateFormat("H:mm", Locale.JAPANESE).format(Date(now()))}です。"
            TOMORROW_WORD.containsMatchIn(t) && WEATHER_WORDS.containsMatchIn(t) -> tomorrowLine()
            WEATHER_WORDS_OUT.containsMatchIn(t) -> weatherLine()
            else -> "今は ${name()} に届きません。オフラインではタイマーとアラームの設定、時刻と天気の確認ができます。"
        }
    }

    private fun timer(t: String): String {
        val ms = duration(t) ?: return "タイマーはどのくらいの長さにしますか？"
        val label = TIMER_LABEL.find(t)?.groupValues?.get(1)
            ?.takeIf { l -> !DURATION_WORD.containsMatchIn(l) && NUMBER_WORD.find(l) == null }?.trim().orEmpty()
        return runCatching { timers.addTimer(ms, label) }.fold(
            onSuccess = { "${Timers.formatDuration(ms)}のタイマーをセットしました。" },
            onFailure = { it.message ?: "そのタイマーをセットできませんでした。" },
        )
    }

    private fun alarm(t: String): String {
        val time = clockTime(t) ?: return "アラームは何時にしますか？"
        return runCatching { timers.addAlarm(time, "アラーム", emptyList()) }.fold(
            onSuccess = { a -> "${SimpleDateFormat("H:mm", Locale.JAPANESE).format(Date(a.dueAtMs))} にアラームをセットしました。" },
            onFailure = { it.message ?: "そのアラームをセットできませんでした。" },
        )
    }

    private fun cancel(t: String): String {
        val kind = when {
            ALARMS_WORD.containsMatchIn(t) -> "alarm"
            else -> "timer"
        }
        return cancelKind(kind)
    }

    private fun cancelKind(kind: String): String {
        val n = timers.cancel("all", kind)
        if (timers.ringing.value.isNotEmpty()) timers.dismiss()
        val kindJa = if (kind == "alarm") "アラーム" else "タイマー"
        return if (n == 0) "キャンセルできる${kindJa}がありません。" else "${n}件の${kindJa}をキャンセルしました。"
    }

    private fun left(): String {
        val running = timers.items.value.filter { !it.isAlarm }
        if (running.isEmpty()) return "動いているタイマーはありません。"
        return running.joinToString(" ") { "${it.label}: あと ${Timers.formatDuration(it.dueAtMs - now())}。" }
    }

    private fun weatherLine(): String {
        val w = weather() ?: return "今は天気の情報がありません。"
        return "今は ${com.rusty.museecho.integrations.Weather.toC(w.tempF)} 度、${com.rusty.museecho.integrations.Weather.summaryJa(w.summary)}です。最高 ${com.rusty.museecho.integrations.Weather.toC(w.highF)} 度、最低 ${com.rusty.museecho.integrations.Weather.toC(w.lowF)} 度です。"
    }

    /**
     * Tomorrow's weather, from the same last fetch as [weatherLine]:
     * [com.rusty.museecho.integrations.WeatherNow] carries tomorrow's
     * summary and high/low. The fetch asks for two days, so the answer
     * is there even while Muse is unreachable; only a fetch that never
     * brought tomorrow (or no fetch at all) has nothing to say.
     */
    private fun tomorrowLine(): String {
        val w = weather() ?: return "今は天気の情報がありません。"
        if (w.tomorrowSummary.isBlank()) return "明日の天気の情報はまだありません。"
        val temps = listOfNotNull(
            w.tomorrowHighF?.let { "最高 ${com.rusty.museecho.integrations.Weather.toC(it)} 度" },
            w.tomorrowLowF?.let { "最低 ${com.rusty.museecho.integrations.Weather.toC(it)} 度" },
        ).joinToString("、")
        return "明日の天気は${com.rusty.museecho.integrations.Weather.summaryJa(w.tomorrowSummary)}です" +
            if (temps.isNotEmpty()) "。$temps です。" else "。"
    }

    // -- Japanese ---------------------------------------------------------------------------

    /**
     * The same command set for Japanese input. Vosk JA separates its words
     * with spaces ("タイマー 5 分") and typed Japanese has none, so matching
     * runs on the compacted text; numbers may be digits or kanji numerals.
     */
    private fun answerJa(raw: String): String {
        val t = normaliseJa(raw)
        val stop = t.contains("止めて") || t.contains("止める") || t.contains("キャンセル") ||
            t.contains("消して") || t.contains("取り消し")
        return when {
            t.isBlank() -> "聞き取れませんでした。"
            stop && (t.contains("アラーム") || t.contains("目覚まし")) -> cancelKind("alarm")
            stop && (t.contains("タイマー") || timers.ringing.value.isNotEmpty()) -> cancelKind("timer")
            // "Undo that" for the device commands below (timers keep the
            // cancel branches above, which win by coming first).
            OfflineUndo.isUndoPhrase(t) -> runUndo()
            // The user's own registered phrases run the same device
            // actions and win over the built-in device wording below.
            customMatch(t) != null -> runDeviceJa(customMatch(t)!!)
            // Device commands (page / volume / brightness) come before the
            // alarm and weather branches: "天気予報を開いて" is a page, not a
            // forecast question, and "アラームの音量を上げて" is the volume.
            deviceCommandJa(t) != null -> runDeviceJa(deviceCommandJa(t)!!)
            t.contains("タイマー") && (t.contains("あと") || t.contains("残り")) -> left()
            t.contains("アラーム") || t.contains("目覚まし") || t.contains("起こして") -> alarmJa(t)
            t.contains("タイマー") || (durationJa(t) != null && (t.contains("かけて") || t.contains("セット"))) -> timerJa(t)
            t.contains("何日") || t.contains("日付") || t.contains("曜日") ->
                "${SimpleDateFormat("M月d日（E）", Locale.JAPANESE).format(Date(now()))}です。"
            t.contains("何時") ->
                "${SimpleDateFormat("H:mm", Locale.JAPANESE).format(Date(now()))}です。"
            // Tomorrow before today: "明日の天気は" also contains 天気.
            t.contains("明日") && (t.contains("天気") || t.contains("気温") || t.contains("雨")) -> tomorrowLine()
            t.contains("天気") || t.contains("気温") || t.contains("雨") -> weatherLine()
            else -> "今は ${name()} に届きません。オフラインではタイマーとアラームの設定、時刻と天気の確認、ページ移動と音量・明るさの調整ができます。"
        }
    }

    /** The device command for a registered custom phrase in compact text [t], or null when none matches. */
    private fun customMatch(t: String): DeviceCommand? =
        CustomCommands.match(t, customCommands())?.let { CustomCommands.toDeviceCommand(it.action) }

    /** The inverse of the last device command run, for 「今のなし」. */
    @Volatile
    private var lastUndo: DeviceCommand? = null

    private fun runDeviceJa(cmd: DeviceCommand): String {
        val d = device ?: return "今はその操作ができません。"
        // Snapshot the inverse before anything changes, so undo restores
        // the level / page that was actually there (see OfflineUndo).
        val inverse = OfflineUndo.inverse(cmd, d.volumePercent(), d.brightnessPercent(), d.currentPageId())
        val result = executeDeviceJa(d, cmd)
        if (inverse != null) lastUndo = inverse
        return result
    }

    /** 「今のなし」: run the stored inverse once; it doesn't itself become undoable. */
    private fun runUndo(): String {
        val d = device ?: return "今はその操作ができません。"
        val inverse = lastUndo ?: return "戻すものがありません。"
        lastUndo = null
        return executeDeviceJa(d, inverse)
    }

    private fun executeDeviceJa(d: Device, cmd: DeviceCommand): String {
        return when (cmd.kind) {
            DeviceCommand.Kind.PAGE ->
                if (d.goToPage(cmd.pageId)) "${cmd.pageLabel}を開きました。" else "${cmd.pageLabel}のページは今は表示できません。"
            DeviceCommand.Kind.VOLUME -> when {
                cmd.mute -> {
                    d.setVolumePercent(0)
                    "音量をミュートにしました。"
                }
                cmd.absolute >= 0 -> "音量を${d.setVolumePercent(cmd.absolute)}%にしました。"
                else -> "音量を${d.adjustVolume(cmd.delta)}%にしました。"
            }
            DeviceCommand.Kind.BRIGHTNESS ->
                (if (cmd.absolute >= 0) d.setBrightnessPercent(cmd.absolute) else d.adjustBrightness(cmd.delta))
                    ?.let { "画面の明るさを${it}%にしました。" }
                    ?: "画面の明るさは変えられませんでした。"
            DeviceCommand.Kind.SCREEN ->
                if (d.setScreenOff(cmd.screenOff)) {
                    if (cmd.screenOff) "画面を消しました。タップするか、「画面をつけて」と言うと戻ります。"
                    else "画面をつけました。"
                } else {
                    "今はその操作ができません。"
                }
        }
    }

    private fun timerJa(t: String): String {
        val ms = durationJa(t) ?: return "タイマーはどのくらいの長さにしますか？"
        return runCatching { timers.addTimer(ms, "") }.fold(
            onSuccess = { "${Timers.formatDuration(ms)}のタイマーをセットしました。" },
            onFailure = { it.message ?: "そのタイマーをセットできませんでした。" },
        )
    }

    private fun alarmJa(t: String): String {
        val time = clockJa(t) ?: return "アラームは何時にしますか？"
        return runCatching { timers.addAlarm(time, "アラーム", emptyList()) }.fold(
            onSuccess = { a -> "${SimpleDateFormat("H:mm", Locale.JAPANESE).format(Date(a.dueAtMs))} にアラームをセットしました。" },
            onFailure = { it.message ?: "そのアラームをセットできませんでした。" },
        )
    }

    companion object {
        private val DURATION_WORD = Regex("""\b(seconds?|minutes?|hours?|mins?|secs?|hrs?)\b""")
        private val NUMBER_WORD = Regex("""\b(\d+|zero|one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve|thirteen|fourteen|fifteen|sixteen|seventeen|eighteen|nineteen|twenty|thirty|forty|fifty|sixty|seventy|eighty|ninety|hundred|a|an|half)\b""")

        // The English command-matching patterns, compiled once
        // (round-8 lightweighting): every transcribed utterance
        // runs the whole chain, and each used to rebuild its
        // patterns per call. Identical patterns, hoisted.
        private val CANCEL_TIMER = Regex("""\b(cancel|stop|delete|clear)\b.*\b(timers?|alarms?)\b""")
        private val TIME_LEFT = Regex("""\b(how (much|long)|time left|remaining)\b""")
        private val TIMERS_WORD = Regex("""\btimers?\b""")
        private val TIMER_WORD = Regex("""\btimer\b""")
        private val SET_FOR = Regex("""\b(set|start).*\bfor\b.*\b(seconds?|minutes?|hours?)\b""")
        private val ALARM_WORD = Regex("""\b(alarm|wake me)\b""")
        private val ALARMS_WORD = Regex("""\balarms?\b""")
        private val DATE_ASK = Regex("""\bwhat('?s| is) the (date|day)|what day|today's date\b""")
        private val TIME_ASK = Regex("""\b(what time|the time|time is it)\b""")
        private val TOMORROW_WORD = Regex("""\btomorrow\b""")
        private val WEATHER_WORDS = Regex("""\b(weather|temperature|rain)\b""")
        private val WEATHER_WORDS_OUT = Regex("""\b(weather|temperature|outside|rain)\b""")
        private val NON_WORD_CHARS = Regex("""[^a-z0-9: ]""")
        private val WS_RUN = Regex("""\s+""")
        private val JA_STRIP = Regex("""[\s、。？！・「」『』:：]""")
        private val NOON_WORD = Regex("""\bnoon\b""")
        private val MIDNIGHT_WORD = Regex("""\bmidnight\b""")
        private val CLOCK_HM = Regex("""\b(\d{1,2}):(\d{2})\s*(a ?m|p ?m)?\b""")
        private val AM_WORDS = Regex("""\b(a m|am|in the morning)\b""")
        private val PM_WORDS = Regex("""\b(p m|pm|in the (afternoon|evening)|tonight)\b""")
        private val TIMER_LABEL = Regex("""\b(?:for|called|named) (?:the |my )?([a-z ]+?)\s*$""")
        private val JA_DURATION = Regex("""(\d+|[$KANJI_NUM]+)(時間|秒|分)""")
        private val JA_CLOCK = Regex("""(午前|午後)?(\d+|[$KANJI_NUM]+)時(?:(\d+|[$KANJI_NUM]+)分|(半))?""")

        private val UNITS = mapOf(
            "zero" to 0, "one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5, "six" to 6, "seven" to 7,
            "eight" to 8, "nine" to 9, "ten" to 10, "eleven" to 11, "twelve" to 12, "thirteen" to 13,
            "fourteen" to 14, "fifteen" to 15, "sixteen" to 16, "seventeen" to 17, "eighteen" to 18, "nineteen" to 19,
        )
        private val TENS = mapOf(
            "twenty" to 20, "thirty" to 30, "forty" to 40, "fifty" to 50, "sixty" to 60, "seventy" to 70,
            "eighty" to 80, "ninety" to 90,
        )

        fun normalise(s: String) = s.lowercase(Locale.US).replace(NON_WORD_CHARS, " ")
            .replace(WS_RUN, " ").trim()

        /** Compact Japanese for matching: full-width digits to ASCII, spaces and punctuation gone. */
        fun normaliseJa(s: String): String = s
            .map { c -> if (c in '０'..'９') '0' + (c - '０') else c }.joinToString("")
            .replace(JA_STRIP, "")

        private const val KANJI_NUM = "一二三四五六七八九十百"

        /** 一, 十五, 二十五, 三百五… -> Int; null when [s] isn't a kanji numeral. */
        fun kanjiNumber(s: String): Int? {
            if (s.isEmpty()) return null
            val digits = mapOf('一' to 1, '二' to 2, '三' to 3, '四' to 4, '五' to 5, '六' to 6, '七' to 7, '八' to 8, '九' to 9)
            var section = 0
            var current = 0
            var used = false
            for (c in s) {
                when {
                    c in digits -> { current = digits.getValue(c); used = true }
                    c == '十' -> { section += (if (current == 0) 1 else current) * 10; current = 0; used = true }
                    c == '百' -> { section += (if (current == 0) 1 else current) * 100; current = 0; used = true }
                    else -> return null
                }
            }
            return if (used) section + current else null
        }

        private fun jaNumber(s: String): Int? = s.toIntOrNull() ?: kanjiNumber(s)

        /** Total of every "<number>秒/分/時間" in compact Japanese [t], plus "1時間半". */
        fun durationJa(t: String): Long? {
            var ms = 0L
            var found = false
            val re = JA_DURATION
            for (m in re.findAll(t)) {
                val n = jaNumber(m.groupValues[1]) ?: continue
                val factor = when (m.groupValues[2]) {
                    "秒" -> 1_000L
                    "分" -> 60_000L
                    else -> 3_600_000L
                }
                ms += n * factor
                found = true
                // "1時間半": a 半 right after 時間 adds thirty minutes.
                if (m.groupValues[2] == "時間" && t.getOrNull(m.range.last + 1) == '半') ms += 30 * 60_000L
            }
            return if (found && ms > 0) ms else null
        }

        private val OPEN_VERBS = listOf("開いて", "開く", "見せて", "表示して", "表示", "出して", "にして", "へ行って", "に行って", "戻って")

        /**
         * Japanese device commands on compact text ([normaliseJa] output):
         * page navigation ("天気予報を開いて"), volume ("音量を上げて",
         * "ミュート") and brightness ("明るくして"). Page ids match the ui
         * HomePage ids: 0 clock/home, 1 agenda, 3 forecast, 8 blob,
         * 9 neighbourhood. Null when the text is none of these.
         */
        fun deviceCommandJa(t: String): DeviceCommand? {
            // Pages first: "天気予報" also matches the weather question below.
            val page: Pair<Int, String>? = when {
                t.contains("天気予報") -> 3 to "天気予報"
                t.contains("カレンダー") || t.contains("予定表") -> 1 to "カレンダー"
                t.contains("ご近所") || t.contains("近所") -> 9 to "ご近所"
                t.contains("ブロブ") -> 8 to "ブロブ"
                t.contains("ホーム") || t.contains("時計") -> 0 to "ホーム"
                else -> null
            }
            if (page != null && OPEN_VERBS.any { t.contains(it) }) {
                return DeviceCommand.page(page.first, page.second)
            }
            if (t.contains("音量") || t.contains("ボリューム")) {
                return when {
                    t.contains("ミュート") || t.contains("消音") || t.contains("消して") || t.contains("ゼロにして") ->
                        DeviceCommand.mute()
                    t.contains("上げ") || t.contains("あげ") || t.contains("大きく") -> DeviceCommand.volume(20)
                    t.contains("下げ") || t.contains("さげ") || t.contains("小さく") -> DeviceCommand.volume(-20)
                    else -> null
                }
            }
            if (t.contains("ミュート") || t.contains("消音")) return DeviceCommand.mute()
            // The screen itself off / on — before brightness, so "画面を
            // 消して" isn't read as a brightness step.
            if (t.contains("画面") || t.contains("スクリーン")) {
                when {
                    t.contains("消して") || t.contains("消す") || t.contains("けして") ->
                        return DeviceCommand.screen(true)
                    t.contains("つけて") || t.contains("点けて") || t.contains("つける") || t.contains("点ける") ->
                        return DeviceCommand.screen(false)
                }
            }
            val brighter = t.contains("明るく") || (t.contains("明るさ") && (t.contains("上げ") || t.contains("あげ")))
            val darker = t.contains("暗く") || (t.contains("明るさ") && (t.contains("下げ") || t.contains("さげ")))
            if (brighter || darker) return DeviceCommand.brightness(if (brighter) 20 else -20)
            return null
        }

        /** "7時30分", "七時半", "午後6時", "午前6時45分" -> 24-hour "H:mm" Timers.addAlarm understands. */
        fun clockJa(t: String): String? {
            val m = JA_CLOCK.find(t) ?: return null
            var hour = jaNumber(m.groupValues[2]) ?: return null
            val minute = when {
                m.groupValues[4] == "半" -> 30
                m.groupValues[3].isNotEmpty() -> jaNumber(m.groupValues[3]) ?: return null
                else -> 0
            }
            when (m.groupValues[1]) {
                "午後" -> if (hour < 12) hour += 12
                "午前" -> if (hour == 12) hour = 0
            }
            if (hour !in 0..23 || minute !in 0..59) return null
            return "%d:%02d".format(hour, minute)
        }

        /** "twenty five" -> 25, "5" -> 5, "a"/"an" -> 1; reads from the start of [words]. Returns (value, words used). */
        fun number(words: List<String>): Pair<Int, Int>? {
            if (words.isEmpty()) return null
            words[0].toIntOrNull()?.let { return it to 1 }
            if (words[0] == "a" || words[0] == "an") return 1 to 1
            var total = 0
            var used = 0
            var i = 0
            while (i < words.size) {
                val w = words[i]
                when {
                    w in TENS && used == 0 -> { total += TENS.getValue(w); used++ }
                    w in UNITS && (used == 0 || (used == 1 && total % 10 == 0 && total >= 20)) -> { total += UNITS.getValue(w); used++ }
                    w == "hundred" && used > 0 -> { total *= 100; used++ }
                    else -> break
                }
                i++
            }
            return if (used == 0) null else total to used
        }

        /** Total of every "<number> <unit>" in [t], plus "half an hour" / "and a half". */
        fun duration(t: String): Long? {
            val words = t.split(' ')
            var ms = 0L
            var found = false
            var i = 0
            while (i < words.size) {
                if (words[i] == "half" && words.getOrNull(i + 1) in setOf("an", "a") && words.getOrNull(i + 2)?.startsWith("hour") == true) {
                    ms += 30 * 60_000L
                    found = true
                    i += 3
                    continue
                }
                val n = number(words.subList(i, words.size))
                if (n != null) {
                    // "two and a half minutes": the unit comes after "and a half".
                    val half = words.getOrNull(i + n.second) == "and" && words.getOrNull(i + n.second + 1) == "a" &&
                        words.getOrNull(i + n.second + 2) == "half"
                    val unitAt = i + n.second + if (half) 3 else 0
                    val unit = words.getOrNull(unitAt).orEmpty()
                    val factor = when {
                        unit.startsWith("sec") -> 1_000L
                        unit.startsWith("min") -> 60_000L
                        unit.startsWith("hour") || unit.startsWith("hr") -> 3_600_000L
                        else -> 0L
                    }
                    if (factor > 0) {
                        ms += n.first * factor + if (half) factor / 2 else 0
                        found = true
                        i = unitAt + 1
                        continue
                    }
                }
                i++
            }
            return if (found && ms > 0) ms else null
        }

        /** "seven thirty a m", "7:30 pm", "six", "noon" -> "7:30 am" style text Timers.parseTime understands. */
        fun clockTime(t: String): String? {
            if (NOON_WORD.containsMatchIn(t)) return "12:00 pm"
            if (MIDNIGHT_WORD.containsMatchIn(t)) return "12:00 am"
            CLOCK_HM.find(t)?.let { m ->
                return "${m.groupValues[1]}:${m.groupValues[2]}" + ampm(m.groupValues[3], t)
            }
            val after = t.substringAfter(" for ", t.substringAfter(" at ", t)).split(' ')
            val words = after.dropWhile { it !in UNITS && it !in TENS && it.toIntOrNull() == null }
            val hour = number(words.take(1))?.first ?: return null
            val rest = words.drop(1)
            val minute = when {
                // "a m" / "p m" are am/pm, not "a" = one minute.
                rest.firstOrNull() in setOf("a", "p") && rest.getOrNull(1) == "m" -> 0
                rest.firstOrNull() == "o" && rest.getOrNull(1) == "clock" -> 0
                rest.firstOrNull() == "oh" -> number(rest.drop(1))?.first ?: 0
                else -> number(rest)?.first?.takeIf { it < 60 } ?: 0
            }
            if (hour !in 0..23) return null
            return "%d:%02d".format(hour, minute) + ampm("", t)
        }

        private fun ampm(given: String, t: String): String {
            val g = given.replace(" ", "")
            return when {
                g == "am" || AM_WORDS.containsMatchIn(t) -> " am"
                g == "pm" || PM_WORDS.containsMatchIn(t) -> " pm"
                else -> ""
            }
        }
    }
}
