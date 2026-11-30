package com.rusty.museecho.integrations

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PrefecturesTest {
    @Test
    fun allFortySevenPrefectures() {
        assertEquals(47, Prefectures.ALL.size)
        assertEquals(47, Prefectures.ALL.map { it.name }.distinct().size)
        assertEquals("北海道", Prefectures.ALL.first().name)
        assertEquals("沖縄県", Prefectures.ALL.last().name)
    }

    @Test
    fun coordinatesAreInJapan() {
        for (p in Prefectures.ALL) {
            assertTrue("${p.name} lat", p.lat in 24.0..46.0)
            assertTrue("${p.name} lon", p.lon in 122.0..154.0)
            assertTrue("${p.name} capital", p.capital.isNotBlank())
        }
    }

    @Test
    fun byNameFindsTheCapital() {
        val tokyo = Prefectures.byName("東京都")!!
        assertEquals("新宿区", tokyo.capital)
        assertEquals(35.6896, tokyo.lat, 1e-9)
        assertEquals(139.6917, tokyo.lon, 1e-9)
        assertNull(Prefectures.byName("東京"))
        assertNull(Prefectures.byName(""))
    }

    @Test
    fun matchRoundTripsEveryCapital() {
        for (p in Prefectures.ALL) {
            assertEquals(p, Prefectures.match(p.lat, p.lon))
        }
        // The upstream default (Jacksonville, FL) matches nothing.
        assertNull(Prefectures.match(30.3322, -81.6557))
    }
}
