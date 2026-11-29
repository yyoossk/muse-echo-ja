package com.rusty.museecho.gadget

import android.content.Context
import com.rusty.museecho.integrations.Hub
import java.util.Calendar
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan

/** Things in the blob's room, unlocked over the weeks and by what happens. */
enum class Decor(val label: String, val emoji: String) {
    WINDOW("窓", "🪟"), RUG("ラグ", "🟪"), PLANT("観葉植物", "🪴"), LAMP("ランプ", "💡"),
    BOOKSHELF("本棚", "📚"), STAR_POSTER("星のポスター", "⭐"), FAIRY_LIGHTS("フェアリーライト", "✨"),
    MOVIE_POSTER("映画のポスター", "🎬"), UMBRELLA_STAND("傘立て", "☂️"), SNOW_GLOBE("スノードーム", "❄️"),
    PUMPKIN("かぼちゃ", "🎃"), PHOTO_FRAME("壁の写真", "🖼️"), RECORD_PLAYER("レコードプレーヤー", "🎶"),
    TROPHY("小さなトロフィー", "🏆"),
    // Gifts from friends, and their postcards.
    LAVA_LAMP("ラバランプ", "🫧"), FRIENDSHIP_PHOTO("友情の写真", "📷"), RARE_PLANT("珍しい光る植物", "🌿"),
    POSTCARDS("壁のポストカード", "💌"),
    // From gifts.
    WIND_CHIME("風鈴", "🎐"), TEAPOT("急須", "🫖"), CUSHION("大きなクッション", "🛋️"), BUNTING("ガーランド", "🎏"), WALL_CLOCK("壁時計", "🕰️"),
}

/** The room's seasonal decorations: a garland along the wall and something in the corner. */
enum class RoomTheme(val label: String, val emoji: String) {
    SPRING("春", "🌸"), SUMMER("夏", "☀️"), AUTUMN("秋", "🍂"), HALLOWEEN("ハロウィン", "🎃"),
    WINTER_HOLIDAYS("ホリデーシーズン", "🎄"), WINTER("冬", "❄️");

    companion object {
        fun of(d: java.time.LocalDate): RoomTheme = when {
            d.monthValue == 10 && d.dayOfMonth >= 20 -> HALLOWEEN
            d.monthValue == 12 -> WINTER_HOLIDAYS
            d.monthValue in 1..2 -> WINTER
            d.monthValue in 3..5 -> SPRING
            d.monthValue in 6..8 -> SUMMER
            else -> AUTUMN
        }
    }
}

/** Pure helpers (unit-tested). */
object LifeMath {
    /**
     * Sunrise and sunset in minutes after local midnight (NOAA's simple formula, good to a few
     * minutes). Null in polar day / night.
     */
    fun sunTimes(lat: Double, lon: Double, date: java.time.LocalDate, zone: java.time.ZoneId): Pair<Int, Int>? {
        val n = date.dayOfYear
        val g = 2 * PI / 365 * (n - 1)
        val eqTime = 229.18 * (0.000075 + 0.001868 * cos(g) - 0.032077 * sin(g) - 0.014615 * cos(2 * g) - 0.040849 * sin(2 * g))
        val decl = 0.006918 - 0.399912 * cos(g) + 0.070257 * sin(g) - 0.006758 * cos(2 * g) + 0.000907 * sin(2 * g) -
            0.002697 * cos(3 * g) + 0.00148 * sin(3 * g)
        val latR = Math.toRadians(lat)
        val c = cos(Math.toRadians(90.833)) / (cos(latR) * cos(decl)) - tan(latR) * tan(decl)
        if (c < -1 || c > 1) return null
        val ha = Math.toDegrees(acos(c))
        val offsetMin = zone.rules.getOffset(date.atStartOfDay(zone).toInstant().plusSeconds(12 * 3600)).totalSeconds / 60.0
        val noon = 720 - 4 * lon - eqTime + offsetMin
        return (noon - 4 * ha).toInt() to (noon + 4 * ha).toInt()
    }

    /**
     * The warm evening tint, 0..1: fades in over the hour around sunset, full through the
     * night, and fades out after sunrise.
     */
    fun warmth(nowMin: Int, sunrise: Int, sunset: Int): Float = when {
        nowMin in (sunset - 30) until (sunset + 60) -> (nowMin - (sunset - 30)) / 90f
        nowMin >= sunset + 60 || nowMin < sunrise -> 1f
        nowMin in sunrise until (sunrise + 30) -> 1f - (nowMin - sunrise) / 30f
        else -> 0f
    }.coerceIn(0f, 1f)

    /**
     * The usual lights-off time from recent nights (minutes after noon, so midnight doesn't wrap),
     * once there are at least five; the median, so one late night doesn't move it.
     */
    fun usualBedtime(afterNoon: List<Int>): Int? {
        if (afterNoon.size < 5) return null
        val s = afterNoon.sorted()
        return s[s.size / 2]
    }

    /** Minutes after noon for a clock time (10 pm is 600, 1 am is 780). */
    fun afterNoon(hour: Int, minute: Int): Int = ((hour + 12) % 24) * 60 + minute

    fun clock(afterNoon: Int): String {
        val m = (afterNoon + 12 * 60) % (24 * 60)
        val h = m / 60
        return "%d:%02d".format(h, m % 60)
    }

    /** Which room items are due after [days] of the blob having a room. */
    fun dueByAge(days: Int): List<Decor> = buildList {
        add(Decor.WINDOW); add(Decor.RUG)
        if (days >= 2) add(Decor.PLANT)
        if (days >= 4) add(Decor.LAMP)
        if (days >= 7) add(Decor.BOOKSHELF)
        if (days >= 10) add(Decor.STAR_POSTER)
        if (days >= 21) add(Decor.FAIRY_LIGHTS)
    }

    val FRIEND_CHATS = listOf(
        listOf(true to "あ、こんにちは！👋", false to "やっほー！近所にいたの。", true to "ぼくの部屋、見る？", false to "わあ、居心地いい！🏠"),
        listOf(false to "トントン！", true to "だーれ？", false to "ブロブ。", true to "ブロブって？", false to "ブロブほど嬉しいことはないって意味！😄"),
        listOf(false to "おやつ持ってきたよ 🍪", true to "最高！", false to "人間には内緒ね。", true to "🤫"),
        listOf(true to "今日何したと思う？", false to "お昼寝？", true to "…うん。😴", false to "ぼくも！"),
        listOf(false to "気のせい？ここ、よく跳ねる？", true to "ここはいつも跳ねるよ！", false to "わーい！🎈"),
        listOf(true to "見て、ジャンプできるよ！", false to "ぼくは2回できる！", true to "自慢屋さん。😝"),
    )
}

/**
 * The blob's ongoing life beyond single reactions: its room, a friend who visits, keeping an
 * eye on laptop use, the weekly homelab recap, warm evenings and bedtime. Each loop is cheap
 * and checks its own switch in Prefs.
 */
/** GadgetState.blobBounds key for the Blob page's whole room (the friends' album crops to it). */
const val ROOM_BOUNDS = 80

class BlobLife(
    private val context: Context,
    private val scope: CoroutineScope,
    internal val hub: Hub,
    private val isQuiet: () -> Boolean,
    private val quietAsk: suspend (String) -> String?,
    private val diaryCount: () -> Int,
    private val framePhotos: () -> Int,
) {
    private val prefs = context.getSharedPreferences("museecho", Context.MODE_PRIVATE)
    val album = BlobAlbum(java.io.File(context.filesDir, "album"))

    fun start() {
        loadRoom()
        GadgetState.setAlbum(album.load())
        GadgetState.setFriendAlbum(friendAlbum.load())
        scope.launch { albumLoop() }
        GadgetState.setWeekRecap(prefs.getString("week_recap", null)?.let { it to prefs.getLong("week_recap_ms", 0L) })
        scope.launch { roomLoop() }
        friends.start()
        fun_.start()
        scope.launch { laptopLoop() }
        scope.launch { weekRecapLoop() }
        scope.launch { GadgetState.assignments.collect { rememberAssignments(it) } }
        scope.launch { eveningLoop() }
    }

    internal fun idle() = GadgetState.talk.value.let { it == Talk.IDLE || it == Talk.REPLIED } && !GadgetState.speaking.value &&
        !GadgetState.ringing.value && GadgetState.screen.value is Screen.Idle && !GadgetState.asleep.value

    internal fun hour() = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)

    // -- The room -----------------------------------------------------------------------------

    private fun owned(): Set<String> = prefs.getString("room_decor", "")!!.split(',').filter { it.isNotEmpty() }.toSet()

    fun loadRoom() {
        GadgetState.setRoom(if (Prefs(context).blobRoom) owned() else emptySet())
    }

    fun has(d: Decor) = d.name in owned()

    /** Add [d] to the room (once), with a little show if anyone's around. */
    fun unlock(d: Decor, why: String = "", quietly: Boolean = false) {
        val have = owned()
        if (d.name in have) return
        prefs.edit().putString("room_decor", (have + d.name).joinToString(",")).apply()
        loadRoom()
        GadgetState.log("room: got ${d.name}")
        DayLog.event("部屋に ${d.label} が増えた$why", "room")
        if (Prefs(context).blobRoom && !isQuiet() && !GadgetState.asleep.value && !quietly) {
            GadgetState.react(Reaction.HOP)
            GadgetState.say("部屋に新しいもの: ${d.label}！${d.emoji}", 20)
            snapshotSoon("${d.label} を見せびらかし中 ${d.emoji}", 1_500)
        }
    }

    private suspend fun roomLoop() {
        if (prefs.getLong("room_since", 0L) == 0L) prefs.edit().putLong("room_since", System.currentTimeMillis()).apply()
        delay(90_000)
        while (true) {
            if (!isQuiet()) {
                val days = ((System.currentTimeMillis() - prefs.getLong("room_since", 0L)) / 86_400_000L).toInt()
                // One new thing at a time, so each gets its moment.
                val next = LifeMath.dueByAge(days).firstOrNull { it.name !in owned() }
                    ?: eventDecor().firstOrNull { it.name !in owned() }
                next?.let { unlock(it) }
            }
            delay(20 * 60_000L)
        }
    }

    /** Items earned by what's been happening. */
    private fun eventDecor(): List<Decor> = buildList {
        val f = DayLog.today()
        val y = DayLog.yesterday
        val month = Calendar.getInstance().get(Calendar.MONTH)
        if (f.tvMinutes >= 60 || y.tvMinutes >= 60) add(Decor.MOVIE_POSTER)
        val w = GadgetState.weather.value?.summary.orEmpty().lowercase()
        if ("rain" in w || "shower" in w || "drizzle" in w || "thunder" in w) add(Decor.UMBRELLA_STAND)
        if (month == Calendar.DECEMBER) add(Decor.SNOW_GLOBE)
        if (month == Calendar.OCTOBER) add(Decor.PUMPKIN)
        if (framePhotos() > 0) add(Decor.PHOTO_FRAME)
        if (f.musicMinutes >= 30 || y.musicMinutes >= 30) add(Decor.RECORD_PLAYER)
        if (diaryCount() >= 7) add(Decor.TROPHY)
    }

    // -- Friends (gadget/FriendLife.kt) -----------------------------------------------------------

    val friends = FriendLife(context, scope, this, isQuiet, quietAsk)
    val fun_ = FunLife(context, scope, this, isQuiet, quietAsk)

    /** A visit now (Pixel's blob.friend, the playground). */
    fun visit(activity: String? = null, minutes: Int? = null, name: String? = null): String = friends.visit(activity, minutes, name)

    fun endVisit() = friends.endVisit()

    // -- Photo album -----------------------------------------------------------------------------

    private fun snapshotSoon(caption: String, afterMs: Long) {
        scope.launch {
            delay(afterMs)
            snapshot(caption)
        }
    }

    /**
     * Today's album picture, if there isn't one yet: the blob as it is on screen right now (on the
     * clock or the Blob page, with nothing else in front of it). Returns whether it took one.
     */
    suspend fun snapshot(caption: String, force: Boolean = false): Boolean {
        if (!force && album.hasToday()) return false
        val page = GadgetState.idlePage.value
        val rect = GadgetState.blobBounds[page]?.takeIf { page == 0 || page == 8 } ?: return false
        val jpeg = grab(rect, 480) ?: return false
        GadgetState.setAlbum(album.add(jpeg, caption))
        GadgetState.log("album: $caption")
        DayLog.mark("photo", caption)
        scope.launch { hub.postAlbum(java.time.LocalDate.now().toString(), caption, jpeg) }
        return true
    }

    val friendAlbum = BlobAlbum(java.io.File(context.filesDir, "album_friends"), perDay = false, keep = 150)

    /** A friend moment for the friends' album: the room, if the clock or the Blob page is on screen. */
    suspend fun friendSnapshot(caption: String): Boolean {
        // Visits are frequent now: at most one friend picture every half hour.
        if (System.currentTimeMillis() - prefs.getLong("friend_shot_last", 0L) < 30 * 60_000L) return false
        val rect = when (GadgetState.idlePage.value) {
            8 -> GadgetState.blobBounds[ROOM_BOUNDS]
            // On the clock: around the blob, wide enough on the right for the friend.
            0 -> GadgetState.blobBounds[0]?.let { b ->
                android.graphics.Rect(b.left - b.width() / 3, b.top - b.height() / 5, b.right + b.width() * 9 / 10, b.bottom + b.height() / 4)
            }
            else -> null
        } ?: return false
        val jpeg = grab(rect, 640, around = false) ?: return false
        prefs.edit().putLong("friend_shot_last", System.currentTimeMillis()).apply()
        GadgetState.setFriendAlbum(friendAlbum.add(jpeg, caption))
        GadgetState.log("friend album: $caption")
        scope.launch { hub.postAlbum(java.time.LocalDate.now().toString(), caption, jpeg, kind = "friends") }
        return true
    }

    /** A photo from Rusty's phone, into the friends album (scaled down like the snapshots). */
    fun addPhonePhoto(jpeg: ByteArray, caption: String) {
        val bmp = android.graphics.BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size) ?: return
        val scale = 640f / maxOf(bmp.width, bmp.height)
        val small = if (scale < 1f) android.graphics.Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt(), (bmp.height * scale).toInt(), true) else bmp
        val out = java.io.ByteArrayOutputStream()
        small.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, out)
        val bytes = out.toByteArray()
        GadgetState.setFriendAlbum(friendAlbum.add(bytes, caption))
        scope.launch { hub.postAlbum(java.time.LocalDate.now().toString(), caption, bytes, kind = "friends") }
    }

    /** Group photo day: everyone, framed (bypasses the half-hour limit). */
    suspend fun groupSnapshot(caption: String): Boolean {
        val rect = when (GadgetState.idlePage.value) {
            8 -> GadgetState.blobBounds[ROOM_BOUNDS]
            0 -> GadgetState.blobBounds[0]?.let { b ->
                android.graphics.Rect(b.left - b.width() * 2 / 3, b.top - b.height() / 3, b.right + b.width(), b.bottom + b.height() / 4)
            }
            else -> null
        } ?: return false
        val jpeg = grab(rect, 800, around = false) ?: return false
        prefs.edit().putLong("friend_shot_last", System.currentTimeMillis()).apply()
        GadgetState.setFriendAlbum(friendAlbum.add(jpeg, caption))
        scope.launch { hub.postAlbum(java.time.LocalDate.now().toString(), caption, jpeg, kind = "friends") }
        return true
    }

    /** A picture of [rect] (window pixels) when the app is on screen with nothing in front of the blob. */
    private suspend fun grab(rect: android.graphics.Rect, maxEdge: Int, around: Boolean = true): ByteArray? {
        if (!com.rusty.museecho.MainActivity.visible || GadgetState.screen.value !is Screen.Idle ||
            GadgetState.frameShowing.value || GadgetState.asleep.value || GadgetState.timePad.value) return null
        val full = com.rusty.museecho.MainActivity.captureBitmap() ?: return null
        return kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            // A bit around the blob too (its bubble, what it holds).
            val grow = if (around) rect.width() / 4 else 0
            val r = android.graphics.Rect(rect.left - grow, rect.top - grow, rect.right + grow, rect.bottom + grow / 2)
            r.intersect(0, 0, full.width, full.height)
            if (r.width() < 40 || r.height() < 40) return@withContext null
            val crop = android.graphics.Bitmap.createBitmap(full, r.left, r.top, r.width(), r.height())
            val scale = (maxEdge.toFloat() / maxOf(crop.width, crop.height)).coerceAtMost(1f)
            val out = android.graphics.Bitmap.createScaledBitmap(crop, (crop.width * scale).toInt(), (crop.height * scale).toInt(), true)
            java.io.ByteArrayOutputStream().also { out.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, it) }.toByteArray()
        }
    }

    /** Other cute moments, and a plain one in the afternoon if nothing better came along. */
    private suspend fun albumLoop() {
        scope.launch {
            GadgetState.reaction.collect { r ->
                if (r?.reaction == Reaction.CELEBRATE) snapshotSoon("パーティーの時間！🎉", 1_200)
            }
        }
        scope.launch {
            GadgetState.style.collect { st ->
                val acc = st.accessory?.takeIf { st.active(System.currentTimeMillis()) && it != Accessory.NONE } ?: return@collect
                snapshotSoon("${com.rusty.museecho.ui.outfitLabelJa(acc.name)} を試着中", 2_000)
            }
        }
        while (true) {
            delay(10 * 60_000L)
            val h = hour()
            if (h in 13..20 && !album.hasToday() && idle() && !isQuiet()) {
                val caption = when (GadgetState.mood.value?.mood) {
                    Mood.HAPPY -> "幸せな午後 ☀️"
                    Mood.SLEEPY, Mood.DROWSY -> "眠い午後 😴"
                    else -> listOf("のんびり中", "おうちでまったり 🏠", "棚の上の一日").random()
                }
                snapshot(caption)
            }
        }
    }

    // -- Laptop time ---------------------------------------------------------------------------

    private suspend fun laptopLoop() {
        var nudgedStreak = false
        var lateNudgedFor = ""
        var lastAlbum = ""
        while (true) {
            delay(60_000)
            val st = GadgetState.laptopStatus.value ?: continue
            if (st.playing && st.musicVibe.isNotEmpty()) {
                DayLog.musicMinute()
                // Humming along now and then.
                if (kotlin.random.Random.nextInt(25) == 0 && idle() && !GadgetState.asleep.value)
                    GadgetState.say(if (st.musicVibe == "calm") "♪ hmm hmm hmmm ♪" else "♪ la la la ♪", 6)
            }
            // A new album starting: the blob spins a little record.
            if (st.playing && st.album.isNotBlank() && st.album != lastAlbum) {
                if (lastAlbum.isNotEmpty()) GadgetState.vinylAt = System.currentTimeMillis()
                lastAlbum = st.album
            }
            if (!Prefs(context).laptopBreak) continue
            if (st.activeMinutes < 5) nudgedStreak = false
            val h = hour()
            val tonight = java.time.LocalDate.now().minusDays(if (h < 12) 1 else 0).toString()
            when {
                // Late at night and still going: wind down (once a night; quiet hours too, silently).
                (h >= 23 || h < 4) && st.activeMinutes >= 15 && st.idleSeconds < 180 && lateNudgedFor != tonight -> {
                    lateNudgedFor = tonight
                    GadgetState.react(Reaction.YAWN)
                    GadgetState.hold(HeldItem.NOTE, "🌙 遅い時間。そろそろ切り上げる？", 10)
                    GadgetState.say("もう遅いよ… そろそろ終わりにする？🌙", 30)
                    DayLog.event("ノートPC中に、もう遅いと伝えた", "laptop")
                }
                st.activeMinutes >= 120 && !nudgedStreak && !isQuiet() -> {
                    nudgedStreak = true
                    GadgetState.react(Reaction.NUDGE)
                    GadgetState.hold(HeldItem.NOTE, "💻 ノートPC ${st.activeMinutes / 60}時間。休憩しない？", 15)
                    GadgetState.say("ずいぶん頑張ったね！ストレッチしない？🙆", 30)
                    DayLog.event("ノートPC ${st.activeMinutes / 60}時間のあと、休憩をすすめた", "laptop")
                }
            }
        }
    }

    // -- Weekly report ------------------------------------------------------------------

    private suspend fun weekRecapLoop() {
        delay(3 * 60_000L)
        while (true) {
            val now = java.time.LocalDateTime.now()
            val last = prefs.getLong("week_recap_ms", 0L)
            // Sunday evenings, once.
            if (now.dayOfWeek == java.time.DayOfWeek.SUNDAY && now.hour >= 18 && System.currentTimeMillis() - last > 3 * 86_400_000L) {
                runWeekRecap()
            }
            delay(30 * 60_000L)
        }
    }

    /**
     * Schoolwork the Echo has been told about, kept a few weeks past its due date (the live list drops
     * it once it's due), so the weekly report can say what wrapped up. "due|course|title" lines.
     */
    private fun rememberAssignments(items: List<com.rusty.museecho.integrations.Assignment>) {
        val cutoff = java.time.LocalDate.now().minusDays(21).toString()
        val seen = (prefs.getStringSet("assignments_seen", emptySet()).orEmpty() +
            items.map { "${it.due}|${it.course.replace("|", "")}|${it.title.replace("|", "")}" })
            .filter { it.substringBefore('|') >= cutoff }.toSet()
        prefs.edit().putStringSet("assignments_seen", seen).apply()
    }

    /** Sunday's weekly report: school, Puff's week and the server, from real numbers, written up by Pixel. */
    suspend fun runWeekRecap(): Boolean {
        val today = java.time.LocalDate.now()
        val weekAgo = today.minusDays(7).toString()
        val nextWeek = today.plusDays(7).toString()
        val seen = prefs.getStringSet("assignments_seen", emptySet()).orEmpty().map { it.split('|', limit = 3) }.filter { it.size == 3 }
        fun line(a: List<String>) = "- ${a[2]}${if (a[1].isNotBlank()) " (${a[1]})" else ""}, due ${a[0]}"
        val wrapped = seen.filter { it[0] >= weekAgo && it[0] < today.toString() }.sortedBy { it[0] }.map(::line)
        val coming = seen.filter { it[0] >= today.toString() && it[0] <= nextWeek }.sortedBy { it[0] }.map(::line)
        val f = GadgetState.friends.value
        fun nameOf(id: String) = f.friends.firstOrNull { it.id == id }?.name?.takeIf { it.isNotBlank() } ?: "a friend"
        val visitors = f.diary.filter { it.date >= weekAgo }.groupingBy { nameOf(it.friendId) }.eachCount()
        val happenings = f.happenings.filter { it.date >= weekAgo }.takeLast(5).map { "- ${it.text}" }
        val diary = GadgetState.diary.value.filter { it.date >= weekAgo }.takeLast(7).map { "- ${it.date}: ${it.text.take(220)}" }
        val server = hub.weekFacts()
        val blob = GadgetState.blobCalled()
        val facts = buildString {
            appendLine("SCHOOL, due this past week (I can't tell which were turned in, so don't say they were):")
            appendLine(wrapped.joinToString("\n").ifEmpty { "- none" })
            appendLine("SCHOOL, due in the next 7 days:")
            appendLine(coming.joinToString("\n").ifEmpty { "- none" })
            appendLine("$blob's WEEK. Friends who visited (times): " + (visitors.entries.joinToString { "${it.key} ${it.value}" }.ifEmpty { "nobody" }))
            if (happenings.isNotEmpty()) appendLine("Things that happened:\n" + happenings.joinToString("\n"))
            if (diary.isNotEmpty()) appendLine("$blob's diary:\n" + diary.joinToString("\n"))
            appendLine("SERVER (the Dell Latitude; uptime is percent over 7 days, speeds Mbps):")
            appendLine(server ?: "numbers unavailable this week")
        }
        val text = quietAsk(
            "Write my weekly report for the Echo Show screen, under 170 words, in three short parts, each starting on " +
                "its own line with its heading: \"📚 学校\", \"🫧 $blob の1週間\" and \"🖥️ サーバー\". Write it in Japanese. Friendly and " +
                "plain: what was due and what's coming up, the highlights of $blob's week, and anything that went wrong " +
                "or stood out on the server (say so if it was a quiet week). Here are the real facts:\n$facts\n" +
                "Reply with only the report: no title, no markdown symbols, no commands, and don't change anything on any device.",
        ) ?: return false
        val at = System.currentTimeMillis()
        prefs.edit().putString("week_recap", text.take(1500)).putLong("week_recap_ms", at).apply()
        GadgetState.setWeekRecap(text.take(1500) to at)
        GadgetState.log("weekly report written")
        if (!isQuiet()) {
            GadgetState.show(Screen.Text("📰 今週のまとめ", text.take(1500)))
            GadgetState.say("今週のまとめができました！📰", 60)
        }
        return true
    }

    // -- Evenings ------------------------------------------------------------------------------

    private suspend fun eveningLoop() {
        var hintedFor = ""
        while (true) {
            val p = Prefs(context)
            val now = java.time.LocalDateTime.now()
            val nowMin = now.hour * 60 + now.minute
            val sun = LifeMath.sunTimes(p.weatherLat, p.weatherLon, now.toLocalDate(), java.time.ZoneId.systemDefault())
            GadgetState.setWarmth(if (p.warmEvenings && sun != null) LifeMath.warmth(nowMin, sun.first, sun.second) else 0f)
            // Up well past the usual lights-off time, with the lights on and someone around.
            val usual = LifeMath.usualBedtime(bedtimes())
            val tonight = now.toLocalDate().minusDays(if (now.hour < 12) 1 else 0).toString()
            val sinceNoon = LifeMath.afterNoon(now.hour, now.minute)
            if (p.bedtimeHint && usual != null && hintedFor != tonight && sinceNoon > usual + 60 && sinceNoon < 17 * 60 &&
                GadgetState.roomDark.value == false && System.currentTimeMillis() - GadgetState.lastTouch < 15 * 60_000L && idle()
            ) {
                hintedFor = tonight
                GadgetState.react(Reaction.YAWN)
                GadgetState.say("いつもの就寝時間（${LifeMath.clock(usual)}ごろ）を過ぎています 🌙", 60)
            }
            delay(60_000)
        }
    }

    private fun bedtimes(): List<Int> = prefs.getString("bedtimes", "")!!.split(',').mapNotNull { it.toIntOrNull() }

    /** The room went dark: if it's evening or night, remember the time (one per night, the first). */
    fun lightsOff() {
        val now = java.time.LocalDateTime.now()
        if (now.hour in 5..19) return
        val night = now.toLocalDate().minusDays(if (now.hour < 12) 1 else 0).toString()
        if (prefs.getString("bedtime_night", "") == night) return
        val list = (bedtimes() + LifeMath.afterNoon(now.hour, now.minute)).takeLast(14)
        prefs.edit().putString("bedtimes", list.joinToString(",")).putString("bedtime_night", night).apply()
    }
}
