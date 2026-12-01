package com.rusty.museecho.ui

import androidx.camera.core.CameraState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QrCameraAttemptTest {

    @Test
    fun candidatesBackFirstThenFront() {
        assertEquals(
            listOf(QrCameraFacing.BACK, QrCameraFacing.FRONT),
            qrCameraCandidates(hasBack = true, hasFront = true),
        )
    }

    @Test
    fun candidatesFrontOnly() {
        assertEquals(
            listOf(QrCameraFacing.FRONT),
            qrCameraCandidates(hasBack = false, hasFront = true),
        )
    }

    @Test
    fun candidatesBackOnly() {
        assertEquals(
            listOf(QrCameraFacing.BACK),
            qrCameraCandidates(hasBack = true, hasFront = false),
        )
    }

    @Test
    fun candidatesNone() {
        assertEquals(
            emptyList<QrCameraFacing>(),
            qrCameraCandidates(hasBack = false, hasFront = false),
        )
    }

    @Test
    fun errorKindNames() {
        assertEquals("STREAM_CONFIG", cameraErrorKindName(CameraState.ERROR_STREAM_CONFIG))
        assertEquals("CAMERA_IN_USE", cameraErrorKindName(CameraState.ERROR_CAMERA_IN_USE))
        assertEquals("MAX_CAMERAS_IN_USE", cameraErrorKindName(CameraState.ERROR_MAX_CAMERAS_IN_USE))
        assertEquals(
            "OTHER_RECOVERABLE_ERROR",
            cameraErrorKindName(CameraState.ERROR_OTHER_RECOVERABLE_ERROR),
        )
        assertEquals("CAMERA_DISABLED", cameraErrorKindName(CameraState.ERROR_CAMERA_DISABLED))
        assertEquals("CAMERA_FATAL_ERROR", cameraErrorKindName(CameraState.ERROR_CAMERA_FATAL_ERROR))
        assertEquals(
            "DO_NOT_DISTURB_MODE_ENABLED",
            cameraErrorKindName(CameraState.ERROR_DO_NOT_DISTURB_MODE_ENABLED),
        )
        assertEquals("UNKNOWN(999)", cameraErrorKindName(999))
    }

    @Test
    fun recoverableErrorsAreRetried() {
        assertTrue(isRecoverableCameraError(CameraState.ERROR_CAMERA_IN_USE))
        assertTrue(isRecoverableCameraError(CameraState.ERROR_MAX_CAMERAS_IN_USE))
        assertTrue(isRecoverableCameraError(CameraState.ERROR_OTHER_RECOVERABLE_ERROR))
        assertFalse(isRecoverableCameraError(CameraState.ERROR_STREAM_CONFIG))
        assertFalse(isRecoverableCameraError(CameraState.ERROR_CAMERA_FATAL_ERROR))
        assertFalse(isRecoverableCameraError(CameraState.ERROR_CAMERA_DISABLED))
        assertFalse(isRecoverableCameraError(CameraState.ERROR_DO_NOT_DISTURB_MODE_ENABLED))
    }
}
