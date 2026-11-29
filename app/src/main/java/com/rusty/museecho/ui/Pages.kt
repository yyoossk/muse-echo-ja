package com.rusty.museecho.ui

/**
 * The pages you swipe to from the clock, in their default order. The clock itself always comes
 * first; the rest can be reordered and hidden (Setup > Pages, or the laptop settings page).
 */
enum class HomePage(val id: Int, val label: String) {
    AGENDA(1, "予定"),
    FORECAST(3, "天気予報"),
    BLOB(8, "ブロブ"),
    NEIGHBOURHOOD(9, "ご近所"),
    TV(4, "TVリモコン"),
    LAPTOP(5, "ノートPC"),
    SPOTIFY(7, "Spotify"),
    HOMELAB(2, "ホームラボ"),
    ;

    companion object {
        /** [saved] names in the chosen order; anything missing (new pages) goes at its default place. */
        fun ordered(saved: List<String>): List<HomePage> {
            val known = saved.mapNotNull { n -> entries.firstOrNull { it.name == n } }.distinct()
            val missing = entries.filter { it !in known }
            val out = known.toMutableList()
            missing.forEach { m -> out.add(entries.indexOf(m).coerceAtMost(out.size), m) }
            return out
        }
    }
}
