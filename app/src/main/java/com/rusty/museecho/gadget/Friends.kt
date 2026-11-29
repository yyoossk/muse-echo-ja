package com.rusty.museecho.gadget

import java.io.File
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** How a friend behaves: how it talks and moves, and how big it is. */
enum class Personality(val label: String, val scale: Float, val blurb: String) {
    BOUNCY("元気いっぱい", 1.0f, "always hopping, talks a lot"),
    SHY("恥ずかしがり", 0.9f, "quiet, blushes, warms up slowly"),
    SLEEPY("眠たがり", 1.25f, "big, slow and yawny"),
    SPARKLY("キラキラ", 1.0f, "glittery and a bit dramatic"),
    TINY("ちっちゃい", 0.7f, "very small, very brave"),
}

/** One of the blob's friends. Named (with a little bio) by Pixel when it first visits. */
@Serializable
data class Friend(
    val id: String,
    val name: String = "",
    val bio: String = "",
    val personality: String = Personality.BOUNCY.name,
    val color: Long = 0xFFFF9EC7,
    val closeness: Int = 0,
    val visits: Int = 0,
    val lastVisitMs: Long = 0,
    val metMs: Long = 0,
    /** Activity name to times played (the favourite is the most played game). */
    val played: Map<String, Int> = emptyMap(),
    val wins: Int = 0,
    val losses: Int = 0,
    /** Little moments to bring up later ("the time the ball bonked you"). */
    val memories: List<String> = emptyList(),
    /** Last time it sent a postcard (once per absence). */
    val postcardMs: Long = 0,
    /** Its birthday, "MM-dd" (a party at the blob's that day). */
    val birthday: String = "",
    /** Talent shows won. */
    val trophies: Int = 0,
    /** A visiting relative's own size (0 = the personality's). */
    val scaleOverride: Float = 0f,
) {
    val p get() = Personality.entries.firstOrNull { it.name == personality } ?: Personality.BOUNCY
    val scale get() = if (scaleOverride > 0f) scaleOverride else p.scale
    val shownName get() = name.ifBlank { "新しい友だち" }
    fun favourite(): String? = played.filterKeys { it in FriendsBrain.GAMES }.maxByOrNull { it.value }?.key
}

/** A friend's own diary: what it thought of a visit, in its voice. */
@Serializable
data class FriendDiaryEntry(val friendId: String, val date: String, val text: String, val atMs: Long)

/** Something two friends did together off-screen ("Moss and Doze built a pillow fort"). */
@Serializable
data class Happening(val date: String, val ids: List<String>, val text: String, val told: Boolean = false)

/** A letter from a friend, written by Pixel in its voice; kept in the blob's mailbox. */
@Serializable
data class Letter(val friendId: String, val date: String, val text: String, val atMs: Long, val read: Boolean = false,
    /** The blob's own reply, sent to [friendId] (rather than a letter from them). */
    val fromBlob: Boolean = false)

/** One panel of the daily comic: who's in it, how they look, where, and what's said. */
@Serializable
data class Panel(val who: List<String>, val mood: String = "happy", val prop: String = "", val place: String = "room",
    val speech: String = "", val caption: String = "")

/** One step of a multi-day story: who says it, and the line. */
@Serializable
data class StoryBeat(val who: String, val line: String)

/** A little story that plays out over several days, a chapter a day, in visits, letters and comics. */
@Serializable
data class Storyline(val title: String, val cast: List<String>, val chapters: List<StoryBeat>, val at: Int = 0,
    val started: String = "", val lastPlayed: String = "") {
    val done get() = at >= chapters.size
    val next get() = chapters.getOrNull(at)
}

@Serializable
data class Fortune(val date: String, val text: String)

@Serializable
data class MailFromRusty(val text: String, val sentMs: Long, val arrive: String, val delivered: Boolean = false,
    val deliveredMs: Long = 0, val replied: Boolean = false)

@Serializable
data class TriviaStats(val played: Int = 0, val bestScore: Int = 0, val streak: Int = 0, val bestStreak: Int = 0,
    val rounds: List<TriviaRound> = emptyList())

@Serializable
data class TriviaRound(val date: String, val theme: String, val score: Int)

/** A treasure hunt: a friend hid something behind a room item (a Decor name), with Pixel's riddle. */
@Serializable
data class Treasure(val item: String, val riddle: String, val friendId: String, val date: String, val found: Boolean = false, val wrong: Int = 0)

/** Puff's pen pal: a blob far away (Pixel made it up), who writes now and then. */
@Serializable
data class PenPal(val name: String, val place: String, val bio: String, val color: Long = 0xFF7FC8D8)

/** A book on Puff's shelf: what it was, a one-line review, who read it, when. */
@Serializable
data class Book(val title: String, val review: String, val reader: String, val date: String)

/** What Puff dreamed overnight, written up in the morning. */
@Serializable
data class Dream(val date: String, val text: String)

/** One story in the Sunday paper. */
@Serializable
data class Article(val title: String, val text: String)

/** "The Blob Gazette": the week in the neighbourhood, every Sunday (or a special year-in-review edition). */
@Serializable
data class Gazette(val date: String, val headline: String, val articles: List<Article>, val weather: String = "",
    /** Friends-album pictures (file names) to show with a review edition. */
    val photos: List<String> = emptyList())

/** The evening comic strip about the blob's day (three panels, written by Pixel). */
@Serializable
data class Comic(val date: String, val title: String, val panels: List<Panel>)

/** Something Puff and a friend baked (Pixel's recipe; [real] when it's one Rusty could actually make). */
@Serializable
data class Recipe(val title: String, val ingredients: List<String>, val steps: List<String>, val cooks: String, val date: String, val real: Boolean = false)

/** A card Puff and its friends made Rusty for a holiday (shown on the home page on the day). */
@Serializable
data class HolidayCard(val holiday: String, val date: String, val text: String, val from: String)

/** A constellation Puff and a friend made up while stargazing. */
@Serializable
data class Constellation(val name: String, val shape: String, val by: String, val date: String)

/** A new house going up on the street (a week from [startDate]); [friendId] once someone's moved in. */
@Serializable
data class Building(val startDate: String, val friendId: String = "", val welcomed: Boolean = false)

/** A postcard from a friend who's been away a while (pinned on the room's wall). */
@Serializable
data class Postcard(val friendId: String, val text: String, val date: String)

@Serializable
data class FriendsData(
    val friends: List<Friend> = emptyList(),
    val diary: List<FriendDiaryEntry> = emptyList(),
    val postcards: List<Postcard> = emptyList(),
    /** Activity names done today per friend id ("2026-10-11|id" -> list), for the diaries. */
    val today: Map<String, List<String>> = emptyMap(),
    /** How close two friends are with each other ("idA|idB", ids sorted) 0..100. */
    val bonds: Map<String, Int> = emptyMap(),
    val happenings: List<Happening> = emptyList(),
    val letters: List<Letter> = emptyList(),
    val comics: List<Comic> = emptyList(),
    val story: Storyline? = null,
    val pastStories: List<String> = emptyList(),
    /** A friend Puff cheered up, who should write to say thanks (its id). */
    val owesThanks: String? = null,
    val dreams: List<Dream> = emptyList(),
    val gazettes: List<Gazette> = emptyList(),
    /** Outfits Puff owns (Accessory names), and what it's wearing today ("date|NAME"). */
    val wardrobe: List<String> = listOf("FLOWER", "BOW"),
    val outfit: String = "",
    /** Tricks Puff is learning: name to skill 0..100, and practice counts per day ("date|trick" to n). */
    val tricks: Map<String, Int> = emptyMap(),
    val practice: Map<String, Int> = emptyMap(),
    val treasure: Treasure? = null,
    val penpal: PenPal? = null,
    val books: List<Book> = emptyList(),
    /** Stickers earned: id to the date. */
    val stickers: Map<String, String> = emptyMap(),
    val recipes: List<Recipe> = emptyList(),
    val constellations: List<Constellation> = emptyList(),
    val building: Building? = null,
    /** Years Puff's had its birthday party ("2026"). */
    val puffBirthdays: List<String> = emptyList(),
    val cards: List<HolidayCard> = emptyList(),
    /** Puff's collections cabinet: collectible id to the date it was found. */
    val collection: Map<String, String> = emptyMap(),
    /** The weather calendar: date to "weather emoji|mood emoji". */
    val weatherDays: Map<String, String> = emptyMap(),
    /** Snakes and ladders wins, by name. */
    val boardWins: Map<String, Int> = emptyMap(),
    /** The house upgrade each friend has (id to level 1-2), so each is announced once. */
    val upgrades: Map<String, Int> = emptyMap(),
    /** The fortune-cookie jar, newest last. */
    val fortunes: List<Fortune> = emptyList(),
    /** Letters Rusty wrote Puff from the phone, on their way (they arrive the next day) and answered. */
    val mail: List<MailFromRusty> = emptyList(),
    val trivia: TriviaStats = TriviaStats(),
    /** The month ("2026-10") whose costume has arrived. */
    val costumeMonth: String = "",
) {
    fun bond(a: String, b: String) = bonds[FriendsBrain.pair(a, b)] ?: 0

    /** [id]'s closest friends among the others, closest first (only real bonds). */
    fun buddies(id: String): List<Pair<Friend, Int>> = friends.filter { it.id != id }
        .map { it to bond(id, it.id) }.filter { it.second > 0 }.sortedByDescending { it.second }
}

/** The friends, their diaries and postcards, in one small JSON file. */
class FriendsStore(private val file: File) {
    private val json = Json { ignoreUnknownKeys = true }

    @Volatile
    var data: FriendsData = runCatching { json.decodeFromString(FriendsData.serializer(), file.readText()) }.getOrDefault(FriendsData())
        private set

    @Synchronized
    fun update(change: (FriendsData) -> FriendsData): FriendsData {
        data = change(data)
        runCatching { file.writeText(json.encodeToString(FriendsData.serializer(), data)) }
        GadgetState.setFriends(data)
        return data
    }

    fun friend(id: String) = data.friends.firstOrNull { it.id == id }

    fun edit(id: String, change: (Friend) -> Friend) = update { d -> d.copy(friends = d.friends.map { if (it.id == id) change(it) else it }) }
}

/** The pure parts: lines, games, names (unit-tested). */
object FriendsBrain {
    val GAMES = setOf("tictactoe", "rps", "catch", "hideseek", "tag")

    /** Everything a visit can be. */
    val ACTIVITIES = listOf("chat", "tag", "nap", "tictactoe", "rps", "catch", "dance", "movie", "tea", "sleepover",
        "hideseek", "story", "party", "comfort", "gift", "redecorate", "birthday", "trickortreat", "snowball", "sad", "treasure", "bookclub", "danceclub", "gardenclub", "groupphoto", "cheerrusty", "puffbirthday", "stargazing", "welcome",
        "boardgame", "firstsnow")

    fun pair(a: String, b: String) = if (a < b) "$a|$b" else "$b|$a"

    /** Things friends get up to together when the blob isn't watching (past tense, after "A and B"). */
    val HANGOUTS = listOf("クッションの砦を作った", "庭でピクニックをした", "水たまりで跳ね回った", "星を眺めた",
        "カタツムリと競争した（カタツムリの勝ち）", "いびつなクッキーを焼いた", "毛布のマントを作り合った", "にらめっこをした",
        "すごく滑らかな小石を見つけた", "靴下の引き出しで迷子になった", "3時間かくれんぼをした",
        "バケツで月を捕まえようとした")

    /** What a friend blurts out about an adventure, in its own voice ([other] did it with them). */
    fun hangoutLine(f: Friend, other: Friend, what: String): String = when {
        other.p == Personality.SLEEPY && rndOf(what) == 0 -> "${other.shownName} がまたうちで寝ちゃった！😴"
        f.p == Personality.SPARKLY -> "聞いて、${other.shownName} と ${what}んだ。最高だった！✨"
        f.p == Personality.SHY -> "…${other.shownName} と ${what}よ。楽しかった。☺️"
        f.p == Personality.TINY -> "${other.shownName} と ${what}！！勇気を出した！💪"
        f.p == Personality.SLEEPY -> "*あくび* ${other.shownName} と ${what}… それからお昼寝した。"
        else -> "聞いて！${other.shownName} と ${what}！🎉"
    }

    private fun rndOf(s: String) = s.length % 2

    fun letterPrompt(f: Friend, others: List<Friend>, recent: List<String>, blobName: String = "Blob", lastReply: String? = null): String =
        "Write a short letter (3 to 5 sentences, cute and in character) from ${f.name}, a ${f.p.label} little blob " +
            "(${f.p.blurb}; ${f.bio}), to its friend $blobName, the blob who lives on my Echo Show. " +
            (if (others.isNotEmpty()) "Its other friends are ${others.joinToString { it.name }}. " else "") +
            (if (recent.isNotEmpty()) "Things that happened lately: ${recent.joinToString("; ")}. " else "") +
            (lastReply?.let { "$blobName's last letter to ${f.name} said: \"$it\" so answer it. " } ?: "") +
            "Write the letter in Japanese. Start with \"$blobName へ、\" and sign it from ${f.name}. Reply with only the letter: no commands, and don't change anything on any device."

    fun replyPrompt(blobName: String, f: Friend, letter: String): String =
        "You are $blobName, the little blob that lives on my Echo Show (your on-screen face). Your friend ${f.name} " +
            "(a ${f.p.label} blob; ${f.bio}) sent you this letter:\n\"$letter\"\n" +
            "Write a short, warm reply in Japanese (3 to 4 sentences, cute, in your own voice) answering what it said. " +
            "Start with \"${f.name} へ、\" and sign it from $blobName. Reply with only the letter: no commands, and don't change anything on any device."

    fun blobNamePrompt(friends: List<Friend>): String =
        "The little animated blob on my Echo Show (your on-screen face, the one with the room and the friends" +
            (if (friends.isNotEmpty()) " ${friends.joinToString { it.name }}" else "") +
            ") needs a name of its own. Pick a short, cute one-word name that's different from its friends' names and from your own. " +
            "Reply in exactly this format and nothing else (no commands, don't change any device):\nNAME: the name"

    fun parseBlobName(reply: String): String? =
        Regex("""(?im)^\W*name\W*:\s*(.+)$""").find(reply)?.groupValues?.get(1)?.trim()?.trim('*', '"', ' ', '.', '!')
            ?.split(Regex("\\s+"))?.firstOrNull()?.takeIf { it.length in 2..16 }?.replaceFirstChar { it.uppercase() }

    /** A birthday for a new friend: any day of the year ("MM-dd"). */
    fun randomBirthday(rnd: java.util.Random): String {
        val d = java.time.LocalDate.of(2026, 1, 1).plusDays(rnd.nextInt(365).toLong())
        return "%02d-%02d".format(d.monthValue, d.dayOfMonth)
    }

    fun isBirthday(f: Friend, date: java.time.LocalDate) = f.birthday == "%02d-%02d".format(date.monthValue, date.dayOfMonth)

    /** What each personality does at the talent show (a few lines, in order). */
    fun talentAct(f: Friend): List<String> = when (f.p) {
        Personality.BOUNCY -> listOf("🎤 ぼくの芸は… 跳ねる歌！", "♪ ぴょんぴょん、ららら ♪", "♪ ぴょーん！♪ 🎉")
        Personality.SHY -> listOf("…あの。手品をします。🪄", "（帽子から小石を取り出す）", "じゃーん… ☺️")
        Personality.SLEEPY -> listOf("ぼくの特技は… *あくび*…", "…合図で眠ること。😴", "すー…（決まった）")
        Personality.SPARKLY -> listOf("目を見張って！✨", "（ラメの雲の中で回る）💫", "ありがとう、ありがとう！👑")
        Personality.TINY -> listOf("見てて！！💪", "（小さなバク宙をする）", "着地成功！！🏅")
    }

    val COMIC_MOODS = setOf("happy", "sleepy", "surprised", "sad", "curious", "wink", "worried", "neutral")
    val COMIC_PROPS = setOf("", "umbrella", "coffee", "letter", "gift", "cake", "star", "heart", "note", "hourglass", "balloon", "package", "sunglasses")
    val COMIC_PLACES = setOf("room", "window", "neighbourhood", "night", "outside")
    enum class Where(val label: String) { HOME("家にいる"), OUT("外出中"), AWAY("旅行中"), VISITING("訪問中"), ASLEEP("寝てる") }

    /** Where a friend is right now, for the neighbourhood: a little routine of its own, steady within the hour. */
    fun whereabouts(f: Friend, visiting: Set<String>, nowMs: Long, hour: Int): Where = when {
        f.id in visiting -> Where.VISITING
        f.postcardMs > f.lastVisitMs && nowMs - f.postcardMs < 2 * 86_400_000L -> Where.AWAY
        hour >= 23 || hour < 7 -> Where.ASLEEP
        f.p == Personality.SLEEPY -> if (hour in 13..15) Where.ASLEEP else Where.HOME
        ((f.id.hashCode() + nowMs / 3_600_000L) % 3).toInt() == 0 -> Where.OUT
        else -> Where.HOME
    }

    fun storyPrompt(blobName: String, friends: List<Friend>, past: List<String>): String =
        "Start a little story that will play out over 4 or 5 days for $blobName (the blob on my Echo Show) and its friends " +
            friends.joinToString { "${it.name} (${it.p.label}: ${it.bio})" } + ". Something small and cute with a goal, e.g. a climb, a show, " +
            "a lost thing, a building project, a surprise. " + (if (past.isNotEmpty()) "Earlier stories (don't repeat): ${past.joinToString()}. " else "") +
            "Write the TITLE and chapter lines in Japanese. Pick 1 to 3 of the friends as the cast. One chapter a day; each chapter is ONE short line (under 60 characters) said by a cast member " +
            "(or by $blobName), moving the story on; the last chapter wraps it up happily. Reply in exactly this format and nothing else " +
            "(no commands, don't change any device):\nTITLE: the title\nCAST: names, comma separated\nCHAPTER: who | the line\n(4 or 5 CHAPTER lines)"

    fun parseStory(reply: String, date: String): Storyline? {
        val title = Regex("""(?im)^\W*title\W*:\s*(.+)$""").find(reply)?.groupValues?.get(1)?.trim()?.trim('*', '"') ?: return null
        val cast = Regex("""(?im)^\W*cast\W*:\s*(.+)$""").find(reply)?.groupValues?.get(1)?.split(",")?.map { it.trim().trim('*') }
            ?.filter { it.isNotEmpty() }.orEmpty()
        val beats = Regex("""(?im)^\W*chapter(?:\s*\d)?\W*:\s*(.+)$""").findAll(reply).mapNotNull { m ->
            val parts = m.groupValues[1].split("|", limit = 2).map { it.trim().trim('*', '"') }
            if (parts.size == 2 && parts[1].isNotEmpty()) StoryBeat(parts[0], parts[1].take(120)) else null
        }.take(6).toList()
        return if (beats.size >= 3 && cast.isNotEmpty()) Storyline(title.take(60), cast.take(3), beats, 0, date) else null
    }
    /** Why a friend might turn up sad (Puff cheers it up). */
    fun sadReason(f: Friend, rnd: java.util.Random): String = when (f.p) {
        Personality.SHY -> listOf("お気に入りの小石をなくした… 🥺", "リボンを笑われた… 😢")
        Personality.SLEEPY -> listOf("怖い夢を見た… 😟", "全然眠れなかった… 😩")
        Personality.SPARKLY -> listOf("ラメが切れた！！😭", "新しいキラキラに誰も気づいてくれない… 😔")
        Personality.TINY -> listOf("一番上の棚に届かなかった… 😞", "ハトに意地悪された… 😢")
        Personality.BOUNCY -> listOf("跳びすぎて頭をぶつけた… 🤕", "ピクニックが雨だった… 🌧️")
    }.let { it[rnd.nextInt(it.size)] }

    /** Things Puff can bring home from the market (and get as gifts). */
    val MARKET = listOf(Decor.WIND_CHIME, Decor.TEAPOT, Decor.CUSHION, Decor.BUNTING, Decor.WALL_CLOCK)

    /** The window-box garden's stage from its age in days (rain counts double). */
    fun gardenStage(days: Int, rainyDays: Int, month: Int): Int {
        val grown = days + rainyDays
        val stage = when { grown < 2 -> 0; grown < 5 -> 1; grown < 9 -> 2; else -> 3 }
        // Flowers only in the growing season (March to October); otherwise just leaves.
        return if (stage == 3 && month !in 3..10) 2 else stage
    }

    val TRICKS = listOf("spin" to "スピン 🌀", "juggle" to "ジャグリング 🤹", "backflip" to "バク宙 🤸", "playdead" to "死んだふり 💤", "wave" to "素敵な手振り 👋")

    /** One practice: skill goes up, less with every go the same day (about five good goes a day). */
    fun practiced(skill: Int, todaysGoes: Int): Int = (skill + maxOf(1, 9 - todaysGoes * 2)).coerceAtMost(100)

    fun trickLevel(skill: Int) = when { skill >= 90 -> "完璧"; skill >= 60 -> "上手"; skill >= 30 -> "もう少し"; else -> "よろよろ" }

    /** The outfit Puff picks for the day from what it owns: the weather first, then a special day, then its mood. */
    fun pickOutfit(owned: List<String>, tempF: Int?, summary: String, specialDay: Boolean, rnd: java.util.Random): String? {
        fun has(a: String) = a in owned
        val s = summary.lowercase()
        return when {
            specialDay && has("PARTY_HAT") -> "PARTY_HAT"
            tempF != null && tempF <= 55 && has("SCARF") -> "SCARF"
            tempF != null && tempF >= 85 && ("clear" in s || "sun" in s || "partly" in s) && has("SUNGLASSES") -> "SUNGLASSES"
            else -> owned.filter { it !in setOf("SCARF", "SUNGLASSES", "POPCORN", "HEADPHONES", "SNORKEL", "EARMUFFS") }.randomOrNull()?.takeIf { rnd.nextInt(4) > 0 }
        }
    }
    /** The clubs: which a friend belongs to, and when each meets (day of week, hours). */
    enum class Club(val label: String, val emoji: String, val day: java.time.DayOfWeek, val hours: IntRange) {
        BOOK("読書クラブ", "📚", java.time.DayOfWeek.TUESDAY, 16..19),
        DANCE("ダンスクラブ", "💃", java.time.DayOfWeek.THURSDAY, 17..20),
        GARDEN("ガーデンクラブ", "🌻", java.time.DayOfWeek.SUNDAY, 10..13),
    }

    fun clubOf(f: Friend): Club = when (f.p) {
        Personality.SHY, Personality.SLEEPY -> if (f.p == Personality.SHY) Club.BOOK else Club.GARDEN
        Personality.BOUNCY, Personality.SPARKLY -> Club.DANCE
        Personality.TINY -> Club.GARDEN
    }

    /** Room items a treasure can hide behind, with their spot (x from the blob's centre, height above the floor, in room units). */
    val HIDING_SPOTS = mapOf(
        Decor.PLANT to (-118f to 22f), Decor.LAMP to (120f to 60f), Decor.BOOKSHELF to (-143f to 45f), Decor.RUG to (0f to 2f),
        Decor.WINDOW to (-98f to 182f), Decor.RECORD_PLAYER to (-83f to 10f), Decor.CUSHION to (-130f to 4f),
        Decor.LAVA_LAMP to (78f to 20f), Decor.UMBRELLA_STAND to (96f to 20f), Decor.RARE_PLANT to (-142f to 25f),
        Decor.TEAPOT to (-143f to 88f), Decor.WALL_CLOCK to (30f to 232f),
    )

    fun riddlePrompt(item: String, hider: String): String =
        "$hider (a little blob) hid a treasure in the room of my Echo Show's blob, behind or under its $item. " +
            "Write a short, cute riddle in Japanese (one or two lines, under 60 characters) whose answer is the $item, without saying the word. " +
            "Reply with only the riddle: no commands, and don't change anything on any device."

    fun askPrompt(blobName: String, facts: List<String>): String =
        "The owner just asked $blobName (the little blob on my Echo Show, your on-screen face) how it's doing. Answer in Japanese, in $blobName's own voice: " +
            "2 or 3 short, warm sentences, first person, based on these real things:\n" + facts.joinToString("\n") { "- $it" } +
            "\nReply with only the answer: no commands, and don't change anything on any device."

    const val PENPAL_ID = "penpal"

    fun penpalPrompt(blobName: String): String =
        "Invent a pen pal for $blobName (the little blob on my Echo Show): another little blob who lives somewhere far away and very " +
            "different (a real place, e.g. a snowy village in Iceland, a rainforest in Brazil, a lighthouse in Japan). " +
            "Write PLACE and BIO in Japanese. Reply in exactly this format and nothing else (no commands, don't change any device):\nNAME: one word\nPLACE: where it lives\nBIO: two sentences about it"

    fun parsePenpal(reply: String): PenPal? {
        fun f(k: String) = Regex("""(?im)^\W*$k\W*:\s*(.+)$""").find(reply)?.groupValues?.get(1)?.trim()?.trim('*', '"')?.trim()
        val name = f("name")?.split(Regex("\\s+"))?.firstOrNull()?.trim('.', ',', '!')?.takeIf { it.length in 2..16 } ?: return null
        val place = f("place")?.takeIf { it.isNotBlank() } ?: return null
        return PenPal(name.replaceFirstChar { it.uppercase() }, place.take(60), f("bio").orEmpty().take(300))
    }

    fun penpalLetterPrompt(p: PenPal, blobName: String, lastReply: String?, birthday: Boolean = false): String =
        (if (birthday) "It's $blobName's birthday, and ${p.name} is posting it a parcel with a little present from ${p.place}: say what's in it. " else "") +
        "Write a short letter (3 to 5 sentences, cute) from ${p.name}, a little blob who lives in ${p.place} (${p.bio}), to its pen pal " +
            "$blobName, the blob on my Echo Show. Describe a little moment from its life there (the season, the food, the weather, what it did). " +
            (lastReply?.let { "$blobName's last letter said: \"$it\" so answer it. " } ?: "") +
            "Write the letter in Japanese. Start with \"$blobName へ、\" and sign it from ${p.name}. Reply with only the letter: no commands, and don't change anything on any device."

    fun bookPrompt(reader: String, others: List<String>): String =
        "$reader (a little blob) just read a tiny book. Invent a cute book title a blob would read (" +
            (if (others.isNotEmpty()) "not one of: ${others.joinToString()}; " else "") +
            "e.g. \"The Puddle Who Wanted to Be a Lake\") and a one-line review in $reader's voice, both in Japanese. Reply in exactly this format " +
            "and nothing else (no commands, don't change any device):\nTITLE: the title\nREVIEW: one line"

    fun parseBook(reply: String, reader: String, date: String): Book? {
        fun f(k: String) = Regex("""(?im)^\W*$k\W*:\s*(.+)$""").find(reply)?.groupValues?.get(1)?.trim()?.trim('*', '"')?.trim()
        val title = f("title")?.takeIf { it.isNotBlank() } ?: return null
        return Book(title.take(70), f("review").orEmpty().take(160), reader, date)
    }

    /** The sticker book: id, emoji, title, and who earns it ("puff" or "you"). */
    data class Sticker(val id: String, val emoji: String, val title: String, val who: String)

    val STICKERS = listOf(
        Sticker("first_friend_visit", "👯", "初めての友だち訪問", "puff"),
        Sticker("group_photo", "📸", "初めての集合写真", "puff"),
        Sticker("all_friends_one_day", "🎉", "1日に全員集合", "puff"),
        Sticker("first_letter", "💌", "初めての手紙", "puff"),
        Sticker("first_reply", "📮", "返事を書いた", "puff"),
        Sticker("penpal", "🌍", "遠くのペンフレンド", "puff"),
        Sticker("story_done", "📖", "冒険を完走", "puff"),
        Sticker("three_stories", "📚", "冒険3つ", "puff"),
        Sticker("snowball", "❄️", "初めての雪合戦", "puff"),
        Sticker("talent_vote", "🎭", "特技大会の審査員", "you"),
        Sticker("treasure_1", "🗺️", "宝物を見つけた", "you"),
        Sticker("treasure_10", "💎", "宝物10個", "you"),
        Sticker("trick_master", "🤸", "特技を完璧に教えた", "you"),
        Sticker("practice_5", "🏋️", "特技を5日練習", "you"),
        Sticker("games_10", "🎮", "ブロブに10回勝った", "you"),
        Sticker("gifts_5", "🎁", "ブロブに5回プレゼント", "you"),
        Sticker("garden_bloom", "🌸", "庭が満開", "puff"),
        Sticker("books_5", "📕", "本を5冊読んだ", "puff"),
        Sticker("diary_7", "📔", "日記1週間", "puff"),
    )

    // -- Snakes and ladders (30 squares) --------------------------------------------------------

    val LADDERS = mapOf(3 to 11, 8 to 16, 19 to 27)
    val SNAKES = mapOf(14 to 4, 22 to 12, 28 to 17)

    /** Where a token lands from [pos] with [roll], and what happened ("ladder", "snake" or null). Over 30 doesn't move. */
    fun snakesMove(pos: Int, roll: Int): Pair<Int, String?> {
        val to = pos + roll
        if (to > 30) return pos to null
        LADDERS[to]?.let { return it to "ladder" }
        SNAKES[to]?.let { return it to "snake" }
        return to to null
    }

    // -- Letters to Rusty, anniversaries, the pet show, cards, the weather calendar ---------------

    fun letterToRustyPrompt(blobName: String, facts: List<String>): String =
        "Write a short, warm letter in Japanese (4 to 6 sentences) from $blobName, the little blob on my Echo Show, to me (the owner) about its week. " +
            "Things that happened this week: ${facts.joinToString("; ")}. Start with \"あなたへ、\" and sign it from $blobName. " +
            "Reply with only the letter: no commands, and don't change anything on any device."

    /** Today's friendship milestone with someone met at [metMs], if any ("1 month", "6 months", "1 year"…). */
    fun anniversary(metMs: Long, today: java.time.LocalDate): String? {
        if (metMs <= 0) return null
        val met = java.time.Instant.ofEpochMilli(metMs).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
        if (!today.isAfter(met)) return null
        val months = java.time.temporal.ChronoUnit.MONTHS.between(met, today)
        if (met.plusMonths(months) != today) return null
        return when {
            months == 1L -> "1か月"
            months == 6L -> "6か月"
            months > 0 && months % 12 == 0L -> "${months / 12}年"
            else -> null
        }
    }

    val PET_SHOW_CATEGORIES = listOf("Shiniest shell", "Fastest snail", "Fluffiest", "Best trick", "Sleepiest", "Best dressed", "Most splashy")

    fun cardPrompt(holiday: String, blobName: String, friends: List<String>): String =
        "$blobName and its friends ${friends.joinToString()} (little blobs on my Echo Show) made me (the owner) a card for $holiday. " +
            "Write what's inside it in Japanese: 2 or 3 short, sweet sentences. Reply with only the card's message: no commands, and don't change any device."

    /** A doodle for the day's weather. */
    fun weatherDoodle(summary: String?, tempF: Int?): String {
        val s = summary.orEmpty().lowercase()
        return when {
            "thunder" in s -> "⛈️"
            "snow" in s -> "❄️"
            "rain" in s || "drizzle" in s || "shower" in s -> "🌧️"
            "fog" in s || "mist" in s -> "🌫️"
            "overcast" in s -> "☁️"
            "cloud" in s -> "⛅"
            (tempF ?: 0) >= 85 -> "🥵"
            else -> "☀️"
        }
    }

    /** As friends get closer, their houses grow: level 1 at 60 closeness, level 2 at 85. */
    fun upgradeLevel(closeness: Int) = when { closeness >= 85 -> 2; closeness >= 60 -> 1; else -> 0 }

    fun upgradeName(p: Personality, level: Int): String = when (p) {
        Personality.BOUNCY -> if (level >= 2) "滑り台付きツリーハウス" else "ツリーハウス"
        Personality.SPARKLY -> if (level >= 2) "ミラーボール付きディスコバルコニー" else "ディスコバルコニー"
        Personality.SLEEPY -> if (level >= 2) "星ランプ付きハンモックポーチ" else "ハンモックポーチ"
        Personality.SHY -> if (level >= 2) "苔いっぱいの屋上温室" else "小さな屋上庭園"
        Personality.TINY -> if (level >= 2) "旗付きの小さな見張り台" else "小さな見張り台"
    }

    /** What each kind of friend gives Puff on its birthday. */
    fun presentFor(p: Personality): Pair<String, String> = when (p) {
        Personality.BOUNCY -> "⚽" to "超よく跳ねるボール"
        Personality.SHY -> "🌿" to "瓶の中の小さな苔庭"
        Personality.SLEEPY -> "🛏️" to "一番ふわふわの枕"
        Personality.SPARKLY -> "✨" to "ラメの瓶"
        Personality.TINY -> "🎩" to "とってもとっても小さな帽子"
    }
    fun constellationPrompt(by: String, blobName: String, taken: List<String>): String =
        "$blobName and $by (little blobs) are stargazing and make up a new constellation. Write NAME and SHAPE in Japanese. " +
            (if (taken.isNotEmpty()) "Not one of: ${taken.joinToString()}. " else "") +
            "Reply in exactly this format and nothing else (no commands, don't change any device):\nNAME: a cute name\nSHAPE: what it looks like, one short line"

    fun parseConstellation(reply: String, by: String, date: String): Constellation? {
        fun f(k: String) = Regex("""(?im)^\W*$k\W*:\s*(.+)$""").find(reply)?.groupValues?.get(1)?.trim()?.trim('*', '"')?.trim()
        val name = f("name")?.takeIf { it.isNotBlank() } ?: return null
        return Constellation(name.take(40), f("shape").orEmpty().take(120), by, date)
    }

    /** The moon's age in days (0 = new, ~14.8 = full) on [date], and a word and emoji for it. */
    fun moonAge(date: java.time.LocalDate): Double {
        val ref = java.time.LocalDate.of(2000, 1, 6) // a new moon
        val days = java.time.temporal.ChronoUnit.DAYS.between(ref, date) + 0.5
        return ((days % 29.530588853) + 29.530588853) % 29.530588853
    }

    fun moonPhase(date: java.time.LocalDate): Pair<String, String> = moonAge(date).let { a ->
        when {
            a < 1.85 || a >= 27.68 -> "🌑" to "新月"
            a < 5.54 -> "🌒" to "三日月"
            a < 9.23 -> "🌓" to "上弦の月"
            a < 12.92 -> "🌔" to "満ちゆく月"
            a < 16.61 -> "🌕" to "満月"
            a < 20.30 -> "🌖" to "欠けゆく月"
            a < 23.99 -> "🌗" to "下弦の月"
            else -> "🌘" to "有明月"
        }
    }

    /** A meteor shower near its peak (within a day) on [date], if any. */
    fun meteorShower(date: java.time.LocalDate): String? = listOf(
        "01-03" to "しぶんぎ座流星群", "04-22" to "こと座流星群", "05-06" to "みずがめ座η流星群", "08-12" to "ペルセウス座流星群",
        "10-21" to "オリオン座流星群", "11-17" to "しし座流星群", "12-14" to "ふたご座流星群",
    ).firstOrNull { (md, _) ->
        val peak = java.time.MonthDay.parse("--$md").atYear(date.year)
        kotlin.math.abs(java.time.temporal.ChronoUnit.DAYS.between(peak, date)) <= 1
    }?.second

    /** Souvenirs Puff brings back for Rusty from a trip. */
    val SOUVENIRS = listOf("🐚" to "ピカピカの貝殻", "🌸" to "押し花", "🖍️" to "あなたの絵", "🪨" to "幸運の小石",
        "⭐" to "紙の星", "🍪" to "クッキー（一口だけかじった）", "🔑" to "小さな謎の鍵", "🍂" to "完璧な葉っぱ")

    /** The street's festivals: the harvest fair (third weekend of October) and the winter lights parade (December Saturday evenings). */
    enum class Festival(val label: String) { FAIR("🍎 今日は収穫祭！"), PARADE("🏮 今夜は冬のイルミネーションパレード！") }

    fun festival(date: java.time.LocalDate, hour: Int): Festival? {
        val firstSat = date.withDayOfMonth(1).with(java.time.temporal.TemporalAdjusters.nextOrSame(java.time.DayOfWeek.SATURDAY))
        val fairSat = firstSat.plusWeeks(2)
        return when {
            date.monthValue == 10 && (date == fairSat || date == fairSat.plusDays(1)) && hour in 10..18 -> Festival.FAIR
            date.monthValue == 12 && date.dayOfWeek == java.time.DayOfWeek.SATURDAY && date.dayOfMonth <= 24 && hour in 17..21 -> Festival.PARADE
            else -> null
        }
    }

    /** When a friend's light goes out at night (minutes after 9pm): sleepy ones first, sparkly ones last. */
    fun lightsOut(f: Friend): Int = when (f.p) {
        Personality.SLEEPY -> 15
        Personality.TINY -> 45
        Personality.SHY -> 75
        Personality.BOUNCY -> 105
        Personality.SPARKLY -> 150
    } + (f.id.hashCode() and 0x7fffffff) % 25
    fun activityLabel(a: String) = when (a) {
        "tictactoe" -> "三目並べ"
        "rps" -> "じゃんけん"
        "hideseek" -> "かくれんぼ"
        "tea" -> "お茶の時間"
        "movie" -> "映画の夜"
        "dance" -> "ダンスパーティー"
        "story" -> "お話の時間"
        "party" -> "パーティー"
        "comfort" -> "励まし訪問"
        "gift" -> "プレゼント"
        "redecorate" -> "模様替え"
        "sleepover" -> "お泊まり"
        "birthday" -> "誕生日パーティー"
        "trickortreat" -> "トリック・オア・トリート"
        "snowball" -> "雪合戦"
        "sad" -> "元気づけチャット"
        "treasure" -> "宝探し"
        "bookclub" -> "読書クラブ"
        "danceclub" -> "ダンスクラブ"
        "gardenclub" -> "ガーデンクラブ"
        "groupphoto" -> "集合写真の日"
        "cheerrusty" -> "あなたを励ます"
        "puffbirthday" -> "サプライズ誕生日パーティー"
        "stargazing" -> "星空観察"
        "welcome" -> "歓迎バスケット"
        "boardgame" -> "すごろく"
        "firstsnow" -> "初雪"
        "nap" -> "お昼寝"
        else -> a
    }

    /** Colours friends get (one each, in turn). */
    val COLORS = listOf(0xFFFF9EC7, 0xFF7FE0A8, 0xFFFFC266, 0xFF9AB8FF, 0xFFFF8A65, 0xFFC79BFF)

    fun namePrompt(f: Friend, others: List<Friend>): String = buildString {
        append("The little blob on my Echo Show has a new friend who visits it: another blob, ")
        append("${f.p.label} (${f.p.blurb}), coloured ${colorName(f.color)}. ")
        if (others.isNotEmpty()) append("Its other friends are already called ${others.joinToString { it.name }}, so pick something different. ")
        append("Give it a short, cute name (one word) and a two-sentence bio in Japanese about who it is and what it likes. ")
        append("Reply in exactly this format and nothing else (no commands, don't change any device):\nNAME: the name\nBIO: the bio")
    }

    fun parseName(reply: String): Pair<String, String>? {
        fun field(k: String) = Regex("""(?im)^\W*$k\W*:\s*(.+)$""").find(reply)?.groupValues?.get(1)?.trim()?.trim('*', '"', ' ')
        val name = field("name")?.split(Regex("\\s+"))?.firstOrNull()?.trim('.', ',', '!')?.takeIf { it.length in 2..16 } ?: return null
        val bio = field("bio")?.takeIf { it.isNotEmpty() } ?: return null
        return name.replaceFirstChar { it.uppercase() } to bio.take(300)
    }
    fun colorName(c: Long) = when (c) {
        0xFFFF9EC7 -> "pink"
        0xFF7FE0A8 -> "mint green"
        0xFFFFC266 -> "golden yellow"
        0xFF9AB8FF -> "periwinkle blue"
        0xFFFF8A65 -> "coral orange"
        0xFFC79BFF -> "lavender"
        else -> "pastel"
    }

    fun friendDiaryPrompt(f: Friend, did: List<String>, blobName: String = "the blob", alsoToday: List<String> = emptyList()): String =
        "Write a short diary entry (2 to 4 sentences, first person, cute and in character) for ${f.name}, a ${f.p.label} " +
            "little blob (${f.p.blurb}; ${f.bio}) who visited its friend $blobName on my Echo Show today. Write the diary in Japanese. " +
            "Today they did: ${did.joinToString { activityLabel(it) }}. " +
            (f.memories.lastOrNull()?.let { "Something memorable: $it. " } ?: "") +
            (if (alsoToday.isNotEmpty()) "Also today: ${alsoToday.joinToString("; ")}. " else "") +
            "Reply with only the diary text: no title, no commands, and don't change anything on any device."

    /** A tic-tac-toe game played out: the moves in order (cell 0..8, X first) and the winner ('X', 'O' or null for a draw). */
    fun ticTacToe(rnd: java.util.Random): Pair<List<Int>, Char?> {
        val board = CharArray(9) { ' ' }
        val moves = mutableListOf<Int>()
        var turn = 'X'
        while (true) {
            val free = (0 until 9).filter { board[it] == ' ' }
            if (free.isEmpty()) return moves to null
            // Take a win if there is one, else block, else anywhere (a little sloppy on purpose).
            val pick = free.firstOrNull { wins(board, it, turn) && rnd.nextInt(4) > 0 }
                ?: free.firstOrNull { wins(board, it, if (turn == 'X') 'O' else 'X') && rnd.nextInt(3) > 0 }
                ?: free[rnd.nextInt(free.size)]
            board[pick] = turn
            moves += pick
            if (winner(board) != null) return moves to turn
            turn = if (turn == 'X') 'O' else 'X'
        }
    }

    private val LINES = listOf(listOf(0, 1, 2), listOf(3, 4, 5), listOf(6, 7, 8), listOf(0, 3, 6), listOf(1, 4, 7), listOf(2, 5, 8), listOf(0, 4, 8), listOf(2, 4, 6))

    fun winner(b: CharArray): Char? = LINES.firstOrNull { (a, c, d) -> b[a] != ' ' && b[a] == b[c] && b[a] == b[d] }?.let { b[it[0]] }

    private fun wins(b: CharArray, cell: Int, who: Char): Boolean {
        val copy = b.copyOf()
        copy[cell] = who
        return winner(copy) == who
    }

    /** Puff's tic-tac-toe move as O: win if it can, block you, else the middle or anywhere (a bit beatable). */
    fun puffMove(b: CharArray, rnd: java.util.Random): Int {
        val free = (0 until 9).filter { b[it] == ' ' }
        return free.firstOrNull { wins(b, it, 'O') }
            ?: free.firstOrNull { wins(b, it, 'X') && rnd.nextInt(5) > 0 }
            ?: (if (4 in free && rnd.nextBoolean()) 4 else null)
            ?: free[rnd.nextInt(free.size)]
    }

    /** Rock-paper-scissors: 1 if [a] beats [b], -1 if it loses, 0 for a tie (0 rock, 1 paper, 2 scissors). */
    fun rps(a: Int, b: Int): Int = when ((a - b + 3) % 3) { 0 -> 0; 1 -> 1; else -> -1 }

    val RPS_EMOJI = listOf("✊", "✋", "✌️")

    /** Chat lines: (true = the blob, false = the friend), adjusted to the friend's personality. */
    fun chat(f: Friend, rnd: java.util.Random): List<Pair<Boolean, String>> {
        val base = LifeMath.FRIEND_CHATS[rnd.nextInt(LifeMath.FRIEND_CHATS.size)]
        val opener = when (f.p) {
            Personality.SHY -> false to "…こんにちは。👉👈"
            Personality.SLEEPY -> false to "*あくび* …あ、こんにちは。😪"
            Personality.SPARKLY -> false to "ダーリン！✨ 来たわよ！"
            Personality.TINY -> false to "こんにちは！！（ここだよ！）👋"
            Personality.BOUNCY -> false to "やっほーやっほーやっほー！🎈"
        }
        // Now and then they bring up something from before.
        val memory = f.memories.takeIf { it.isNotEmpty() && rnd.nextInt(3) == 0 }?.let { m ->
            listOf(true to "$m のこと覚えてる？😂", false to "忘れるわけない！🤣")
        }.orEmpty()
        return listOf(opener) + base.drop(1) + memory
    }

    val STORY = listOf("むかしむかし…", "…とても丸いブロブがいました…", "…棚の上に住んでいました…", "…月に行くのが夢でした…",
        "…だから跳んで、跳んで…", "…ずっと上まで…", "…月が「こんにちは」と言いました。🌙", "おしまい。💤")

    val MAKE_UP = listOf(true to "…ごめんね。分け合える？🥺", false to "半分こ！🍪 友だち？", true to "大親友。💛")

    val POSTCARDS = listOf("ビーチからこんにちは！🏖️ 砂があちこちに入る。", "山から挨拶！🏔️ ここは肌寒い。",
        "冷蔵庫のいとこを訪問中。🧊 寒っ！", "図書館からこんにちは！📚 しーっ。", "船の上！⛵ ちょっと船酔い。",
        "星空の下でキャンプ！⭐ 一緒だったらいいのに。", "パン屋さんにいます。🥐 内緒だよ。", "月からこんにちは！🌙（うそ）")

    val GIFTS = listOf(Decor.LAVA_LAMP, Decor.FRIENDSHIP_PHOTO, Decor.RARE_PLANT)

    /** Today's holiday, if any (a party day). */
    fun holiday(date: java.time.LocalDate): String? = when (date.monthValue to date.dayOfMonth) {
        1 to 1 -> "元日"
        2 to 14 -> "バレンタインデー"
        7 to 4 -> "独立記念日"
        10 to 31 -> "ハロウィン"
        12 to 25 -> "クリスマス"
        else -> if (date.monthValue == 11 && date.dayOfWeek == java.time.DayOfWeek.THURSDAY && (date.dayOfMonth - 1) / 7 == 3) "感謝祭" else null
    }
}
