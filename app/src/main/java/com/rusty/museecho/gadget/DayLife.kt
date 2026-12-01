package com.rusty.museecho.gadget

import java.io.File
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** What happened today, for the blob's diary. Kept small; starts over each day. */
@Serializable
data class DayFacts(
    val date: String = "",
    val talks: Int = 0,
    val timers: Int = 0,
    val pokes: Int = 0,
    val nudges: Int = 0,
    val tvMinutes: Int = 0,
    /** Short "9:41 pm lights went off" style notes, oldest first. */
    val events: List<String> = emptyList(),
    val musicMinutes: Int = 0,
    val friendVisits: Int = 0,
    val friendTaps: Int = 0,
    /** Everything with a time, for the settings page's timeline. */
    val marks: List<DayMark> = emptyList(),
)

/** One moment on today's timeline: minutes after midnight, what kind, and a few words. */
@Serializable
data class DayMark(val min: Int, val kind: String, val label: String = "")

object DayLog {
    private val json = Json { ignoreUnknownKeys = true }
    private var file: File? = null
    @Volatile
    private var facts = DayFacts()
    /** The day before (what it dreams about after midnight). */
    @Volatile
    var yesterday = DayFacts()
        private set

    fun init(f: File) {
        file = f
        facts = runCatching { json.decodeFromString(DayFacts.serializer(), f.readText()) }.getOrDefault(DayFacts())
        yesterday = runCatching { json.decodeFromString(DayFacts.serializer(), File(f.path + ".prev").readText()) }.getOrDefault(DayFacts())
    }

    private fun nowMin(): Int {
        val c = java.util.Calendar.getInstance()
        return c.get(java.util.Calendar.HOUR_OF_DAY) * 60 + c.get(java.util.Calendar.MINUTE)
    }

    private fun DayFacts.mark(kind: String, label: String = "") = copy(marks = (marks + DayMark(nowMin(), kind, label.take(60))).takeLast(300))

    private fun todayDate() = java.time.LocalDate.now().toString()

    @Synchronized
    private fun update(change: (DayFacts) -> DayFacts) {
        val base = facts.takeIf { it.date == todayDate() } ?: run {
            // A new day: keep the old one for tonight's dreams.
            if (facts.date.isNotEmpty()) {
                yesterday = facts
                runCatching { file?.let { File(it.path + ".prev").writeText(json.encodeToString(DayFacts.serializer(), facts)) } }
            }
            DayFacts(date = todayDate())
        }
        facts = change(base)
        runCatching { file?.writeText(json.encodeToString(DayFacts.serializer(), facts)) }
    }

    fun talked() = update { it.copy(talks = it.talks + 1).mark("talk") }
    fun timerRang() = update { it.copy(timers = it.timers + 1).mark("timer") }
    fun poked() = update { it.copy(pokes = it.pokes + 1).mark("poke") }
    fun nudged() = update { it.copy(nudges = it.nudges + 1).mark("nudge") }
    fun tvMinute() = update { it.copy(tvMinutes = it.tvMinutes + 1) }
    /** A friend visit, described ("Sprout came over for tic-tac-toe (Sprout won)"), for the diary and the timeline. */
    fun friendVisited(what: String) {
        val t = java.text.SimpleDateFormat("H:mm", java.util.Locale.JAPANESE).format(java.util.Date())
        update { it.copy(friendVisits = it.friendVisits + 1, events = (it.events + "$t $what").takeLast(20)).mark("friend", what) }
    }

    fun friendTapped(name: String) = update { it.copy(friendTaps = it.friendTaps + 1).mark("friend_tap", name) }
    fun musicMinute() = update { it.copy(musicMinutes = it.musicMinutes + 1) }
    fun mark(kind: String, label: String = "") = update { it.mark(kind, label) }

    /** A diary-worthy moment ([what]), also on the timeline as [kind]. */
    fun event(what: String, kind: String = "event") {
        val t = java.text.SimpleDateFormat("H:mm", java.util.Locale.JAPANESE).format(java.util.Date())
        update { it.copy(events = (it.events + "$t $what").takeLast(20)).mark(kind, what) }
    }

    /** The day it dreams about: yesterday until noon, today after. */
    fun dreamDay(): DayFacts = if (java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY) < 12) yesterday else today()

    fun today(): DayFacts = facts.takeIf { it.date == todayDate() } ?: DayFacts(date = todayDate())

    /** "3 h 10 min" / "25 min". */
    fun awayFor(ms: Long): String {
        val min = (ms / 60_000).toInt()
        return if (min >= 60) "${min / 60}時間${min % 60}分" else "${min}分"
    }
}
