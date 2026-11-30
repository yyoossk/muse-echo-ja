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
}
