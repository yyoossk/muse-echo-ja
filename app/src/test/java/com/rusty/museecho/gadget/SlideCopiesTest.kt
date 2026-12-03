package com.rusty.museecho.gadget

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Round-5: slideshow pre-downscaled copy naming (see SlideCopies). */
class SlideCopiesTest {
    @Test
    fun nameIsStableForTheSameFileState() {
        val f = File("/photos/a.jpg")
        assertEquals(SlideCopies.copyName(f), SlideCopies.copyName(f))
    }

    @Test
    fun nameChangesWithThePath() {
        assertNotEquals(
            SlideCopies.copyName(File("/photos/a.jpg")),
            SlideCopies.copyName(File("/photos/b.jpg")),
        )
    }

    @Test
    fun nameIsAWebPFileName() {
        // Round 8: the copies are WebP now (see SlideCopies.formatFor).
        val n = SlideCopies.copyName(File("/photos/a.jpg"))
        assertTrue(n.endsWith(".webp"))
        assertEquals(24 + 5, n.length)
    }

    @Test
    fun copyFileLivesUnderTheCopiesFolder() {
        val cache = File("/cache")
        val f = SlideCopies.copyFile(cache, File("/photos/a.jpg"))
        assertEquals(File(cache, SlideCopies.DIR_NAME), f.parentFile)
    }
}
