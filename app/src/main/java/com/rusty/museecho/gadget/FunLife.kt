package com.rusty.museecho.gadget

import android.content.Context
import java.time.LocalDate
import java.time.LocalDateTime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

/**
 * The playful extras around Puff: fortune cookies (from the local jar), letters Rusty posts from
 * the phone (by mail truck, the next day) and the monthly costume. Everything here is local:
 * nothing is ever asked of Muse.
 */
class FunLife(
    private val context: Context,
    private val scope: CoroutineScope,
    private val life: BlobLife,
    private val isQuiet: () -> Boolean,
) {
    private val store get() = life.friends.store
    private val prefs = context.getSharedPreferences("museecho", Context.MODE_PRIVATE)
    private val rnd = java.util.Random()

    fun start() {
        scope.launch { mailLoop() }
        scope.launch { costumeLoop() }
    }

    private fun today() = LocalDate.now().toString()
    private fun free() = GadgetState.friend.value == null && GadgetState.trip.value == null

    // -- Fortune cookies ----------------------------------------------------------------------------

    /** Crack one open now: Puff holds it up and reads the slip. One is kept ready so it's instant. */
    fun fortune(): String {
        val text = prefs.getString("fortune_next", null)?.takeIf { it.isNotBlank() } ?: LOCAL_FORTUNES.random()
        prefs.edit().remove("fortune_next").apply()
        store.update { it.copy(fortunes = (it.fortunes + Fortune(today(), text)).takeLast(60)) }
        GadgetState.react(Reaction.HOP)
        GadgetState.hold(HeldItem.FORTUNE, "🥠 $text", 2)
        GadgetState.say("🥠 パリッ！「$text」", 15)
        DayLog.event("フォーチュンクッキーを開けた: 「$text」", "fortune")
        return text
    }

    /** A letter Rusty wrote in the phone app: it's posted, and arrives by mail truck tomorrow morning. */
    fun letterFromRusty(text: String) {
        val clean = text.trim().take(1000).takeIf { it.isNotEmpty() } ?: return
        store.update { it.copy(mail = (it.mail + MailFromRusty(clean, System.currentTimeMillis(), LocalDate.now().plusDays(1).toString())).takeLast(20)) }
        DayLog.event("あなたが手紙を出した（明日届く）", "mail")
    }

    private suspend fun mailLoop() {
        delay(2 * 60_000L)
        while (true) {
            store.data.mail.firstOrNull { !it.delivered && it.arrive <= today() }?.let { m ->
                if (life.hour() >= 9 && !isQuiet() && life.idle() && free()) deliver(m)
            }
            delay(5 * 60_000L)
        }
    }

    private suspend fun deliver(m: MailFromRusty) {
        GadgetState.mailTruckAt = System.currentTimeMillis()
        GadgetState.log("Rusty から手紙が届きました")
        delay(2_800) // the truck pulls up
        GadgetState.react(Reaction.HOP)
        GadgetState.hold(HeldItem.LETTER, "💌 あなたからの手紙", 30)
        GadgetState.say("郵便トラックだ！手紙… あなたから！！💌", 12)
        val now = System.currentTimeMillis()
        store.update { d ->
            d.copy(mail = d.mail.map { if (it.sentMs == m.sentMs) it.copy(delivered = true, deliveredMs = now) else it },
                letters = (d.letters + Letter("rusty", today(), m.text, now, read = true)).takeLast(80))
        }
        DayLog.event("あなたからの手紙が郵便で届いた", "mail")
    }

    /** A new costume for the month arrives in a box, and Puff tries it on. */
    private suspend fun costumeLoop() {
        delay(3 * 60_000L)
        while (true) {
            val d = LocalDate.now()
            val month = d.toString().take(7)
            if (store.data.costumeMonth != month && !isQuiet() && life.hour() in 8..20 && life.idle() && free()) {
                val c = COSTUMES.getValue(d.monthValue)
                life.friends.addOutfit(c)
                store.update { it.copy(costumeMonth = month) }
                GadgetState.react(Reaction.CELEBRATE)
                GadgetState.hold(HeldItem.PACKAGE, "📦 今月の衣装！", 3)
                GadgetState.say("箱だ！今月の衣装: ${costumeLabel(c)}！✨", 15)
                DayLog.event("今月の衣装をもらった: ${costumeLabel(c)}", "wardrobe")
                delay(5_000)
                life.friends.wearToday(c)
            }
            delay(30 * 60_000L)
        }
    }

    companion object {
        /** A new costume each month (added to the closet on the first day Puff's up). */
        val COSTUMES = mapOf(1 to "EARMUFFS", 2 to "HEART_GLASSES", 3 to "CLOVER_HAT", 4 to "BUNNY_EARS", 5 to "FLOWER_CROWN",
            6 to "SUNHAT", 7 to "STAR_GLASSES", 8 to "SNORKEL", 9 to "GRAD_CAP", 10 to "SCARECROW_HAT", 11 to "LEAF_CROWN", 12 to "ANTLERS")

        fun costumeLabel(name: String) = com.rusty.museecho.ui.outfitLabelJa(name)

        /** Emoji for each outfit (the Wardrobe tab and the phone's closet). */
        val OUTFIT_EMOJI = mapOf("PARTY_HAT" to "🎉", "SANTA_HAT" to "🎅", "WITCH_HAT" to "🧙", "SUNGLASSES" to "😎", "SCARF" to "🧣",
            "HEADPHONES" to "🎧", "CROWN" to "👑", "BOW" to "🎀", "FLOWER" to "🌸", "POPCORN" to "🍿",
            "EARMUFFS" to "❄️", "HEART_GLASSES" to "💘", "CLOVER_HAT" to "☘️", "BUNNY_EARS" to "🐰", "FLOWER_CROWN" to "💐",
            "SUNHAT" to "👒", "STAR_GLASSES" to "🎆", "SNORKEL" to "🤿", "GRAD_CAP" to "🎓", "SCARECROW_HAT" to "🌾",
            "LEAF_CROWN" to "🍂", "ANTLERS" to "🦌")

        private val LOCAL_FORTUNES = listOf(
            "今日の小さな親切は、大きな笑顔になって返ってきます。",
            "なくしたものが見つかります。たぶん靴下。",
            "今日はおやつにぴったりの日です。",
            "今この瞬間、誰かがあなたのことを優しく思っています。",
            "次のお昼寝は伝説級になります。",
            "大きなことが来ます。小さくてかわいいことも。",
            "助けて！フォーチュンクッキー工場に閉じ込められた！（冗談です）",
            "一番いいことはこれから。トッピング付きかも。",
            "あなたは思うより勇敢で、知るより居心地がいい。",
            "思いがけないところで驚きが待っています。",
        )
    }
}
