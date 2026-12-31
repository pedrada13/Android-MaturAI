package com.maturai.app

import com.maturai.app.ui.CamIcons
import com.maturai.app.util.CameraConnectionState
import com.maturai.app.util.CameraConnectionTracker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CameraConnectionTrackerTest {

    @Test
    fun connectedTransitionsToReconnectingOnFailure() {
        val tracker = CameraConnectionTracker(disconnectTimeoutMs = 30_000L)
        assertEquals(CameraConnectionState.CONNECTED, tracker.onUploadSuccess(1_000L))
        assertEquals(CameraConnectionState.RECONNECTING, tracker.onUploadFailure(2_000L, isHttpError = false))
        assertEquals(CameraConnectionState.CONNECTED, tracker.onUploadSuccess(3_000L))
        assertEquals(CameraConnectionState.RECONNECTING, tracker.onHeartbeatFailure(4_000L))
    }

    @Test
    fun recoveryBeforeTimeoutResetsWindowForNextFailure() {
        val tracker = CameraConnectionTracker(disconnectTimeoutMs = 30_000L)
        tracker.resetForStreaming(0L)
        assertEquals(CameraConnectionState.RECONNECTING, tracker.onHeartbeatFailure(25_000L))
        assertEquals(CameraConnectionState.CONNECTED, tracker.onHeartbeatSuccess(26_000L))
        assertNull(tracker.remainingUntilDisconnectMs(27_000L))

        // New failure starts a fresh 30s countdown
        assertEquals(CameraConnectionState.RECONNECTING, tracker.onUploadFailure(30_000L, isHttpError = false))
        assertEquals(CameraConnectionState.RECONNECTING, tracker.evaluate(59_999L))
        assertEquals(1L, tracker.remainingUntilDisconnectMs(59_999L))
        assertEquals(CameraConnectionState.DISCONNECTED, tracker.evaluate(60_000L))
    }

    @Test
    fun transitionsToDisconnectedAt30SecondsViaFailuresAndEvaluate() {
        val tracker = CameraConnectionTracker(disconnectTimeoutMs = 30_000L)
        tracker.onUploadSuccess(1_000L)
        assertEquals(CameraConnectionState.RECONNECTING, tracker.onHeartbeatFailure(5_000L))
        assertEquals(CameraConnectionState.RECONNECTING, tracker.onUploadFailure(34_999L, isHttpError = false))
        assertEquals(CameraConnectionState.DISCONNECTED, tracker.onUploadFailure(35_000L, isHttpError = false))
        assertNull(tracker.remainingUntilDisconnectMs(35_000L))

        val evalTracker = CameraConnectionTracker(disconnectTimeoutMs = 30_000L)
        evalTracker.resetForStreaming(10_000L)
        assertEquals(CameraConnectionState.RECONNECTING, evalTracker.evaluate(39_999L))
        assertEquals(CameraConnectionState.DISCONNECTED, evalTracker.evaluate(40_000L))
    }

    @Test
    fun recoversFromDisconnectedToConnectedOnSuccess() {
        val tracker = CameraConnectionTracker(disconnectTimeoutMs = 30_000L)
        tracker.resetForStreaming(0L)
        assertEquals(CameraConnectionState.DISCONNECTED, tracker.evaluate(30_000L))
        assertEquals(CameraConnectionState.CONNECTED, tracker.onHeartbeatSuccess(35_000L))

        assertEquals(CameraConnectionState.RECONNECTING, tracker.onUploadFailure(40_000L, isHttpError = false))
        assertEquals(CameraConnectionState.DISCONNECTED, tracker.onHeartbeatFailure(70_000L))
        assertEquals(CameraConnectionState.CONNECTED, tracker.onUploadSuccess(75_000L))
    }

    @Test
    fun httpUploadErrorIsNotMaskedByHeartbeatUntilUploadSucceeds() {
        val tracker = CameraConnectionTracker(disconnectTimeoutMs = 30_000L)
        tracker.onUploadSuccess(0L)
        assertEquals(CameraConnectionState.RECONNECTING, tracker.onUploadFailure(1_000L, isHttpError = true))
        // Healthy heartbeat alone does not clear active upload HTTP error
        assertEquals(CameraConnectionState.RECONNECTING, tracker.onHeartbeatSuccess(10_000L))
        assertEquals(CameraConnectionState.DISCONNECTED, tracker.onHeartbeatSuccess(31_000L))
        // Upload succeeding clears the HTTP error and recovers to CONNECTED
        assertEquals(CameraConnectionState.CONNECTED, tracker.onUploadSuccess(35_000L))
        assertEquals(CameraConnectionState.CONNECTED, tracker.onHeartbeatSuccess(45_000L))
    }

    @Test
    fun camIconsClampingAndIdParsing() {
        assertEquals(R.drawable.ic_cam_1, CamIcons.forCamera(0))
        assertEquals(R.drawable.ic_cam_1, CamIcons.forCamera(1))
        assertEquals(R.drawable.ic_cam_5, CamIcons.forCamera(5))
        assertEquals(R.drawable.ic_cam_10, CamIcons.forCamera(10))
        assertEquals(R.drawable.ic_cam_10, CamIcons.forCamera(99))

        assertEquals(R.drawable.ic_cam_1, CamIcons.forCameraIdOrNull("1"))
        assertEquals(R.drawable.ic_cam_1, CamIcons.forCameraIdOrNull("01"))
        assertEquals(R.drawable.ic_cam_5, CamIcons.forCameraIdOrNull("cam5"))
        assertEquals(R.drawable.ic_cam_5, CamIcons.forCameraIdOrNull("CAM-5"))
        assertEquals(R.drawable.ic_cam_5, CamIcons.forCameraIdOrNull("cam_5"))
        assertEquals(R.drawable.ic_cam_5, CamIcons.forCameraIdOrNull("cam 5"))
        assertEquals(R.drawable.ic_cam_10, CamIcons.forCameraIdOrNull("10"))
        assertNull(CamIcons.forCameraIdOrNull("0"))
        assertNull(CamIcons.forCameraIdOrNull("11"))
        assertNull(CamIcons.forCameraIdOrNull("portao"))
    }
}
