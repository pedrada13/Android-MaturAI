package com.maturai.app

import com.maturai.app.ui.CamDevice
import com.maturai.app.ui.CameraFacing
import com.maturai.app.ui.formatCameraStats
import com.maturai.app.ui.nextCameraDeviceId
import com.maturai.app.ui.orderCameraDevicesBackFirst
import org.junit.Assert.assertEquals
import org.junit.Test

class CameraScreenHelpersTest {

    @Test
    fun formatCameraStats_usesMbpsWithoutRttAndNadaLimiter() {
        val text = formatCameraStats(
            frameW = 480,
            frameH = 640,
            fpsReal = 16,
            kbpsReal = 4834.0,
            levelPercent = 100,
            limiter = "nada"
        )
        assertEquals("480×640 · 16 fps · 4,8 M/s · 100% · lim:nada", text)
    }

    @Test
    fun formatCameraStats_roundsSubMegabitValuesToOneDecimal() {
        assertEquals(
            "640×480 · 10 fps · 0,8 M/s · 100% · lim:nada",
            formatCameraStats(640, 480, 10, 800.0, 100, "nada")
        )
        assertEquals(
            "640×480 · 10 fps · 0,8 M/s · 100% · lim:nada",
            formatCameraStats(640, 480, 10, 780.0, 100, "nada")
        )
    }

    @Test
    fun formatCameraStats_clampsNegativeAndZeroBitrateAndPreservesLimiters() {
        assertEquals(
            "320×240 · 5 fps · 0,0 M/s · 50% · lim:cpu",
            formatCameraStats(320, 240, 5, 0.0, 50, "cpu")
        )
        assertEquals(
            "320×240 · 5 fps · 0,0 M/s · 50% · lim:rede",
            formatCameraStats(320, 240, 5, -120.0, 50, "rede")
        )
    }

    @Test
    fun orderCameraDevicesBackFirst_sortsByFacingAndPreservesRelativeOrder() {
        val interleaved = listOf(
            CamDevice("0", CameraFacing.BACK),
            CamDevice("1", CameraFacing.FRONT),
            CamDevice("2", CameraFacing.BACK),
            CamDevice("3", CameraFacing.BACK),
            CamDevice("4", CameraFacing.EXTERNAL),
            CamDevice("5", CameraFacing.UNKNOWN)
        )
        assertEquals(
            listOf(
                CamDevice("0", CameraFacing.BACK),
                CamDevice("2", CameraFacing.BACK),
                CamDevice("3", CameraFacing.BACK),
                CamDevice("1", CameraFacing.FRONT),
                CamDevice("4", CameraFacing.EXTERNAL),
                CamDevice("5", CameraFacing.UNKNOWN)
            ),
            orderCameraDevicesBackFirst(interleaved)
        )

        val frontFirst = listOf(
            CamDevice("0", CameraFacing.FRONT),
            CamDevice("1", CameraFacing.BACK),
            CamDevice("2", CameraFacing.BACK)
        )
        assertEquals(
            listOf(
                CamDevice("1", CameraFacing.BACK),
                CamDevice("2", CameraFacing.BACK),
                CamDevice("0", CameraFacing.FRONT)
            ),
            orderCameraDevicesBackFirst(frontFirst)
        )

        val allUnknown = listOf(
            CamDevice("a", CameraFacing.UNKNOWN),
            CamDevice("b", CameraFacing.UNKNOWN),
            CamDevice("c", CameraFacing.UNKNOWN)
        )
        assertEquals(allUnknown, orderCameraDevicesBackFirst(allUnknown))
    }

    @Test
    fun nextCameraDeviceId_cyclesRearCamerasFirstThenFrontAndHandlesEdgeCases() {
        val ordered = orderCameraDevicesBackFirst(
            listOf(
                CamDevice("front-1", CameraFacing.FRONT),
                CamDevice("back-0", CameraFacing.BACK),
                CamDevice("back-2", CameraFacing.BACK)
            )
        )
        assertEquals("back-2", nextCameraDeviceId(ordered, "back-0"))
        assertEquals("front-1", nextCameraDeviceId(ordered, "back-2"))
        assertEquals("back-0", nextCameraDeviceId(ordered, "front-1"))

        assertEquals("keep", nextCameraDeviceId(emptyList(), "keep"))
        assertEquals("back-0", nextCameraDeviceId(ordered, "missing"))

        val single = listOf(CamDevice("only", CameraFacing.BACK))
        assertEquals("only", nextCameraDeviceId(single, "only"))
    }
}
