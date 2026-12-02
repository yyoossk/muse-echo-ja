package com.rusty.museecho.gadget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelCheckTest {
    private val required = listOf("am", "graph", "conf", "ivector")

    @Test
    fun completeFolderIsFine() {
        val present = setOf("am", "graph", "conf", "ivector", "README")
        assertEquals(emptyList<String>(), ModelCheck.missing(present, required))
        assertFalse(ModelCheck.isCorrupt(present, required))
    }

    @Test
    fun partialFolderIsCorruptAndNamesWhatsMissing() {
        val present = setOf("am", "graph")
        assertEquals(listOf("conf", "ivector"), ModelCheck.missing(present, required))
        assertTrue(ModelCheck.isCorrupt(present, required))
    }

    @Test
    fun absentFolderIsNotCorrupt() {
        assertEquals(required, ModelCheck.missing(emptySet(), required))
        assertFalse(ModelCheck.isCorrupt(emptySet(), required))
    }

    @Test
    fun fingerprintIsStableForTheSameState() {
        val parts = listOf(Triple("am", 100L, 7L), Triple("graph", 50L, 9L))
        assertEquals(ModelCheck.fingerprint(parts), ModelCheck.fingerprint(parts.reversed()))
    }

    @Test
    fun fingerprintChangesWhenAPartChanges() {
        val base = listOf(Triple("am", 100L, 7L), Triple("graph", 50L, 9L))
        val resized = listOf(Triple("am", 101L, 7L), Triple("graph", 50L, 9L))
        val retimed = listOf(Triple("am", 100L, 8L), Triple("graph", 50L, 9L))
        val removed = listOf(Triple("am", 100L, 7L), Triple("graph", -1L, -1L))
        assertFalse(ModelCheck.fingerprint(base) == ModelCheck.fingerprint(resized))
        assertFalse(ModelCheck.fingerprint(base) == ModelCheck.fingerprint(retimed))
        assertFalse(ModelCheck.fingerprint(base) == ModelCheck.fingerprint(removed))
    }
}
