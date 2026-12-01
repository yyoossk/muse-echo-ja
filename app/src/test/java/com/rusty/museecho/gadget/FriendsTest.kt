package com.rusty.museecho.gadget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FriendsTest {
    @Test
    fun ticTacToeGamesAreLegal() {
        val rnd = java.util.Random(7)
        repeat(200) {
            val (moves, winner) = FriendsBrain.ticTacToe(rnd)
            assertEquals(moves.size, moves.distinct().size)
            assertTrue(moves.all { it in 0..8 })
            val b = CharArray(9) { ' ' }
            moves.forEachIndexed { i, c -> b[c] = if (i % 2 == 0) 'X' else 'O' }
            assertEquals(winner, FriendsBrain.winner(b))
            if (winner == null) assertEquals(9, moves.size)
        }
    }

    @Test
    fun rockPaperScissors() {
        assertEquals(1, FriendsBrain.rps(0, 2))  // rock beats scissors
        assertEquals(-1, FriendsBrain.rps(0, 1)) // rock loses to paper
        assertEquals(1, FriendsBrain.rps(2, 1))  // scissors beat paper
        assertEquals(0, FriendsBrain.rps(1, 1))
    }

    @Test
    fun chatFitsThePersonality() {
        val shy = Friend("a", "Moss", personality = Personality.SHY.name)
        assertEquals(false to "…こんにちは。👉👈", FriendsBrain.chat(shy, java.util.Random(1)).first())
        val withMemory = shy.copy(memories = listOf("the great cookie fight"))
        assertTrue((0 until 30).any { s -> FriendsBrain.chat(withMemory, java.util.Random(s.toLong())).any { "cookie fight" in it.second } })
    }

    @Test
    fun partyDays() {
        assertEquals("ハロウィン", FriendsBrain.holiday(java.time.LocalDate.of(2026, 10, 31)))
        assertNull(FriendsBrain.holiday(java.time.LocalDate.of(2026, 10, 12)))
    }

    @Test
    fun bondsAreSymmetric() {
        val d = FriendsData(friends = listOf(Friend("a", "Pip"), Friend("b", "Moss"), Friend("c", "Doze")),
            bonds = mapOf(FriendsBrain.pair("b", "a") to 40, FriendsBrain.pair("a", "c") to 5))
        assertEquals(40, d.bond("a", "b"))
        assertEquals(40, d.bond("b", "a"))
        assertEquals(listOf("Moss", "Doze"), d.buddies("a").map { it.first.name })
        assertTrue(d.buddies("b").map { it.first.name } == listOf("Pip"))
    }

    @Test
    fun whereaboutsMakeSense() {
        val f = Friend("x", "Pip", lastVisitMs = 0)
        val noon = 1_800_000_000_000L
        assertEquals(FriendsBrain.Where.VISITING, FriendsBrain.whereabouts(f, setOf("x"), noon, 12))
        assertEquals(FriendsBrain.Where.ASLEEP, FriendsBrain.whereabouts(f, emptySet(), noon, 2))
        val away = f.copy(lastVisitMs = noon - 5 * 86_400_000L, postcardMs = noon - 3_600_000L)
        assertEquals(FriendsBrain.Where.AWAY, FriendsBrain.whereabouts(away, emptySet(), noon, 12))
        val sleepy = f.copy(personality = Personality.SLEEPY.name)
        assertEquals(FriendsBrain.Where.ASLEEP, FriendsBrain.whereabouts(sleepy, emptySet(), noon, 14))
    }

    @Test
    fun hangoutLinesUseTheirVoice() {
        val moss = Friend("b", "Moss", personality = Personality.SHY.name)
        val pip = Friend("a", "Pip")
        assertTrue(FriendsBrain.hangoutLine(moss, pip, "クッションの砦を作った").startsWith("…Pip と クッションの砦を作った"))
        assertTrue(FriendsBrain.hangoutLine(pip, moss, "ピクニックをした").contains("Moss と ピクニックをした"))
    }

    @Test
    fun birthdays() {
        val b = FriendsBrain.randomBirthday(java.util.Random(3))
        assertTrue(Regex("\\d{2}-\\d{2}").matches(b))
        assertTrue(FriendsBrain.isBirthday(Friend("a", birthday = "10-12"), java.time.LocalDate.of(2026, 10, 12)))
    }

    @Test
    fun gardenGrows() {
        assertEquals(0, FriendsBrain.gardenStage(0, 0, 6))
        assertEquals(1, FriendsBrain.gardenStage(3, 0, 6))
        assertEquals(2, FriendsBrain.gardenStage(3, 3, 6))
        assertEquals(3, FriendsBrain.gardenStage(10, 0, 6))
        assertEquals(2, FriendsBrain.gardenStage(10, 0, 12), "no flowers in December")
    }

    private fun assertEquals(expected: Int, actual: Int, msg: String) = org.junit.Assert.assertEquals(msg, expected.toLong(), actual.toLong())

    @Test
    fun puffTakesTheWin() {
        val b = "OO XX    ".toCharArray()
        assertEquals(2, FriendsBrain.puffMove(b, java.util.Random(1)))
    }

    @Test
    fun outfitsSuitTheWeather() {
        val rnd = java.util.Random(1)
        assertEquals("SCARF", FriendsBrain.pickOutfit(listOf("SCARF", "BOW"), 45, "Cloudy", false, rnd))
        assertEquals("SUNGLASSES", FriendsBrain.pickOutfit(listOf("SUNGLASSES", "BOW"), 92, "Clear sky", false, rnd))
        assertEquals("PARTY_HAT", FriendsBrain.pickOutfit(listOf("PARTY_HAT", "SCARF"), 40, "Snow", true, rnd))
    }

    @Test
    fun practiceHasDiminishingReturns() {
        assertEquals(9, FriendsBrain.practiced(0, 0))
        assertEquals(7, FriendsBrain.practiced(0, 1))
        assertEquals(1, FriendsBrain.practiced(0, 5))
        assertEquals(100, FriendsBrain.practiced(98, 0))
    }

    @Test
    fun everyoneHasAClub() {
        Personality.entries.forEach { p ->
            val f = Friend("x", personality = p.name)
            assertTrue(FriendsBrain.clubOf(f) in FriendsBrain.Club.entries)
        }
    }

    @Test
    fun stickersAndScale() {
        val ids = FriendsBrain.STICKERS.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        assertTrue(FriendsBrain.STICKERS.all { it.who == "puff" || it.who == "you" })
        assertTrue(Friend("guest", scaleOverride = 0.45f).scale == 0.45f)
    }

    @Test
    fun starsAndFestivals() {
        assertEquals("満月", FriendsBrain.moonPhase(java.time.LocalDate.of(2024, 10, 17)).second)
        assertEquals("新月", FriendsBrain.moonPhase(java.time.LocalDate.of(2024, 10, 2)).second)
        assertEquals("オリオン座流星群", FriendsBrain.meteorShower(java.time.LocalDate.of(2026, 10, 21)))
        assertNull(FriendsBrain.meteorShower(java.time.LocalDate.of(2026, 10, 12)))
        assertEquals(FriendsBrain.Festival.FAIR, FriendsBrain.festival(java.time.LocalDate.of(2026, 10, 17), 12))
        assertEquals(FriendsBrain.Festival.FAIR, FriendsBrain.festival(java.time.LocalDate.of(2026, 10, 18), 12))
        assertNull(FriendsBrain.festival(java.time.LocalDate.of(2026, 10, 10), 12))
        assertEquals(FriendsBrain.Festival.PARADE, FriendsBrain.festival(java.time.LocalDate.of(2026, 12, 5), 18))
        assertNull(FriendsBrain.festival(java.time.LocalDate.of(2026, 12, 5), 12))
        assertTrue(FriendsBrain.lightsOut(Friend("a", personality = "SLEEPY")) < FriendsBrain.lightsOut(Friend("a", personality = "SPARKLY")))
        Personality.entries.forEach { assertTrue(FriendsBrain.presentFor(it).second.isNotBlank()) }
    }

    @Test
    fun boardAnniversariesCalendar() {
        assertEquals(11 to "ladder", FriendsBrain.snakesMove(1, 2))
        assertEquals(4 to "snake", FriendsBrain.snakesMove(10, 4))
        assertEquals(27 to null, FriendsBrain.snakesMove(27, 6))
        assertEquals(30 to null, FriendsBrain.snakesMove(27, 3))
        val zone = java.time.ZoneId.systemDefault()
        val met = java.time.LocalDate.of(2026, 1, 15).atStartOfDay(zone).toInstant().toEpochMilli()
        assertEquals("1か月", FriendsBrain.anniversary(met, java.time.LocalDate.of(2026, 2, 15)))
        assertEquals("6か月", FriendsBrain.anniversary(met, java.time.LocalDate.of(2026, 7, 15)))
        assertEquals("1年", FriendsBrain.anniversary(met, java.time.LocalDate.of(2027, 1, 15)))
        assertNull(FriendsBrain.anniversary(met, java.time.LocalDate.of(2026, 3, 15)))
        assertNull(FriendsBrain.anniversary(met, java.time.LocalDate.of(2026, 2, 16)))
        assertEquals("感謝祭", FriendsBrain.holiday(java.time.LocalDate.of(2026, 11, 26)))
        assertNull(FriendsBrain.holiday(java.time.LocalDate.of(2026, 11, 19)))
        assertEquals("🌧️", FriendsBrain.weatherDoodle("Light rain", 60))
        assertEquals(2, FriendsBrain.upgradeLevel(90))
        assertEquals(0, FriendsBrain.upgradeLevel(10))
    }
}
