package com.rusty.museecho.update

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReleaseTagTest {
    @Test
    fun newerTagIsNewer() {
        assertTrue(ReleaseTag.isNewer("20261129-1100", "20261129-1029"))
        assertTrue(ReleaseTag.isNewer("20261130-0001", "20261129-2359"))
        assertTrue(ReleaseTag.isNewer("20270101-0000", "20261129-1100"))
    }

    @Test
    fun sameOrOlderTagIsNotNewer() {
        assertFalse(ReleaseTag.isNewer("20261129-1100", "20261129-1100"))
        assertFalse(ReleaseTag.isNewer("20261129-1029", "20261129-1100"))
        assertFalse(ReleaseTag.isNewer("20261128-2359", "20261129-0000"))
    }

    @Test
    fun devBuildIsOfferedAnyRealTag() {
        assertTrue(ReleaseTag.isNewer("20261129-1100", "dev"))
        assertTrue(ReleaseTag.isNewer("20261129-1100", ""))
        assertTrue(ReleaseTag.isNewer("20261129-1100", "0.3.2"))
    }

    @Test
    fun nonTagLatestIsNeverNewer() {
        assertFalse(ReleaseTag.isNewer("dev", "20261129-1029"))
        assertFalse(ReleaseTag.isNewer("v1.2.3", "20261129-1029"))
        assertFalse(ReleaseTag.isNewer("", "dev"))
        assertFalse(ReleaseTag.isNewer("20261129", "20261129-1029"))
    }

    @Test
    fun whitespaceIsTolerated() {
        assertTrue(ReleaseTag.isNewer(" 20261129-1100 ", "20261129-1029"))
        assertTrue(ReleaseTag.isTag("20261129-1100"))
        assertFalse(ReleaseTag.isTag("20261129-11000"))
    }
}
