package com.rusty.museecho.gadget

import java.io.EOFException
import java.io.IOException
import java.util.zip.ZipException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression: a wake-model zip that failed WHILE being extracted
 * (bad CRC, truncated entry) used to surface as a generic download
 * failure and — worse — the corrupt staged zip was kept, so once
 * its length matched the hosted zip's, every retry took the HTTP
 * 416 "already complete" path and failed extraction identically.
 * Extraction failures of the zip itself must now produce the
 * corrupt-zip verdict (which deletes the staged file and is a
 * [VerifyRetry] verification failure); anything else propagates.
 */
class WakeModelExtractionTest {
    @Test
    fun zipReadFailuresAreTheCorruptZipVerdict() {
        assertEquals(WakeModel.CORRUPT_ZIP_MESSAGE, WakeModel.extractionFailureMessage(ZipException("CRC error")))
        assertEquals(WakeModel.CORRUPT_ZIP_MESSAGE, WakeModel.extractionFailureMessage(ZipException("invalid CEN header")))
        assertEquals(WakeModel.CORRUPT_ZIP_MESSAGE, WakeModel.extractionFailureMessage(EOFException("unexpected end of file")))
    }

    @Test
    fun theVerdictIsAVerificationFailureSoOneFreshRetryHappens() {
        assertTrue(VerifyRetry.isVerificationFailure(WakeModel.CORRUPT_ZIP_MESSAGE))
        assertTrue(VerifyRetry.shouldRetry(WakeModel.CORRUPT_ZIP_MESSAGE, attempt = 0))
    }

    @Test
    fun otherFailuresAreNotTheZipsFault() {
        // A cancel during extraction must stay a cancel.
        assertNull(WakeModel.extractionFailureMessage(DownloadCancelledException()))
        // Disk / filesystem trouble is not a corrupt zip: it propagates
        // as the generic failure it always was, and the staged file is kept.
        assertNull(WakeModel.extractionFailureMessage(IOException("No space left on device")))
        assertNull(WakeModel.extractionFailureMessage(IllegalStateException("boom")))
    }
}
