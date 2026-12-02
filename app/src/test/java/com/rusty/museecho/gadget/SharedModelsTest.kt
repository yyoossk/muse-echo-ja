package com.rusty.museecho.gadget

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

/** Round-5: the shared model folder's resolution rules (see SharedModels). */
class SharedModelsTest {
    private val priv = File("/data/app/private/model")
    private val shared = File("/sdcard/MuseEchoModels/model")

    @Test
    fun completeSharedCopyWinsForReading() {
        assertEquals(shared, SharedModels.resolveDir(priv, shared) { true })
    }

    @Test
    fun incompleteSharedCopyFallsBackToPrivate() {
        assertEquals(priv, SharedModels.resolveDir(priv, shared) { false })
    }

    @Test
    fun noSharedFolderFallsBackToPrivate() {
        assertEquals(priv, SharedModels.resolveDir(priv, null) { true })
    }

    @Test
    fun downloadsInstallToSharedWhenUsable() {
        assertEquals(shared, SharedModels.installDir(priv, shared, sharedUsable = true))
    }

    @Test
    fun downloadsInstallToPrivateWhenSharedUnusable() {
        assertEquals(priv, SharedModels.installDir(priv, shared, sharedUsable = false))
        assertEquals(priv, SharedModels.installDir(priv, null, sharedUsable = true))
    }
}
