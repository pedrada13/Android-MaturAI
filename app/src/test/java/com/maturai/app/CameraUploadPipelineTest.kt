package com.maturai.app

import com.maturai.app.hub.CameraBuffer
import com.maturai.app.util.FramePacer
import com.maturai.app.util.YuvEncodeScratch
import com.maturai.app.util.chooseTargetFpsPair
import com.maturai.app.util.yuv420PlanesToRotatedNv21
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer

class CameraUploadPipelineTest {

    @Test
    fun framePacer_handles30HzSensorWithJitter() {
        val jitterMs = intArrayOf(0, -2, 2, -1, 1, -2, 0, 2, -1, 1)
        val targets = mapOf(
            5 to 4..6,
            10 to 9..11,
            15 to 14..16,
            24 to 22..26,
            30 to 28..31
        )
        for ((targetFps, expectedRange) in targets) {
            val pacer = FramePacer()
            var emitted = 0
            // Simulate 1 second (30 sensor frames) starting at t = 1s
            for (frameIdx in 0 until 30) {
                val baseMs = 1000L + (frameIdx * 1000L) / 30L
                val tickNs = (baseMs + jitterMs[frameIdx % jitterMs.size]) * 1_000_000L
                if (pacer.shouldEmit(tickNs, targetFps)) {
                    emitted++
                }
            }
            assertTrue(
                "Target $targetFps FPS emitted $emitted frames, expected $expectedRange",
                emitted in expectedRange
            )
        }
    }

    @Test
    fun framePacer_resetsAfterLongGapOrResetCall() {
        val pacer = FramePacer()
        assertTrue(pacer.shouldEmit(1_000_000_000L, 10))
        // Immediately next tick should not emit
        assertEquals(false, pacer.shouldEmit(1_010_000_000L, 10))
        // Reset allows immediate emission
        pacer.reset()
        assertTrue(pacer.shouldEmit(1_020_000_000L, 10))
        // Large gap (> 2 intervals) also emits immediately
        assertTrue(pacer.shouldEmit(2_000_000_000L, 10))
    }

    @Test
    fun yuv420PlanesToRotatedNv21_supportsAllRotationsAndPaddedTruncatedLastRow() {
        // 4x2 source image:
        // Y:
        //   [ 10, 11, 12, 13 ]
        //   [ 20, 21, 22, 23 ]
        // Chroma (2x1):
        //   U: [ 100, 101 ]
        //   V: [ 200, 201 ]
        val srcW = 4
        val srcH = 2

        // Test both planar (pixelStride=1) and semi-planar (pixelStride=2) with padded rowStride
        // and truncated last row (buffer ends right after the last valid pixel, NOT full rowStride).
        for (chromaPixelStride in listOf(1, 2)) {
            val yRowStride = 6 // 2 bytes padding on row 0; row 1 truncated at 4 bytes
            val yBytes = byteArrayOf(
                10, 11, 12, 13, 99, 99,
                20, 21, 22, 23
            )
            val uRowStride = if (chromaPixelStride == 1) 4 else 6
            val vRowStride = uRowStride
            // Last row truncated right after the final valid sample
            val uBytes = if (chromaPixelStride == 1) {
                byteArrayOf(100, 101)
            } else {
                byteArrayOf(100, 77, 101)
            }
            val vBytes = if (chromaPixelStride == 1) {
                byteArrayOf(200.toByte(), 201.toByte())
            } else {
                byteArrayOf(200.toByte(), 88, 201.toByte())
            }

            val scratch = YuvEncodeScratch()

            // 0° CW -> 4x2
            val (w0, h0) = yuv420PlanesToRotatedNv21(
                ByteBuffer.wrap(yBytes), yRowStride, 1,
                ByteBuffer.wrap(uBytes), uRowStride, chromaPixelStride,
                ByteBuffer.wrap(vBytes), vRowStride, chromaPixelStride,
                srcW, srcH, 0, scratch
            )
            assertEquals(4, w0)
            assertEquals(2, h0)
            assertBytes(
                expected = intArrayOf(
                    10, 11, 12, 13,
                    20, 21, 22, 23,
                    200, 100, 201, 101 // NV21: V, U
                ),
                actual = scratch.nv21,
                label = "rot=0, pStride=$chromaPixelStride"
            )

            // 90° CW -> 2x4
            val (w90, h90) = yuv420PlanesToRotatedNv21(
                ByteBuffer.wrap(yBytes), yRowStride, 1,
                ByteBuffer.wrap(uBytes), uRowStride, chromaPixelStride,
                ByteBuffer.wrap(vBytes), vRowStride, chromaPixelStride,
                srcW, srcH, 90, scratch
            )
            assertEquals(2, w90)
            assertEquals(4, h90)
            assertBytes(
                expected = intArrayOf(
                    20, 10,
                    21, 11,
                    22, 12,
                    23, 13,
                    200, 100, 201, 101
                ),
                actual = scratch.nv21,
                label = "rot=90, pStride=$chromaPixelStride"
            )

            // 180° CW -> 4x2
            val (w180, h180) = yuv420PlanesToRotatedNv21(
                ByteBuffer.wrap(yBytes), yRowStride, 1,
                ByteBuffer.wrap(uBytes), uRowStride, chromaPixelStride,
                ByteBuffer.wrap(vBytes), vRowStride, chromaPixelStride,
                srcW, srcH, 180, scratch
            )
            assertEquals(4, w180)
            assertEquals(2, h180)
            assertBytes(
                expected = intArrayOf(
                    23, 22, 21, 20,
                    13, 12, 11, 10,
                    201, 101, 200, 100
                ),
                actual = scratch.nv21,
                label = "rot=180, pStride=$chromaPixelStride"
            )

            // 270° CW -> 2x4
            val (w270, h270) = yuv420PlanesToRotatedNv21(
                ByteBuffer.wrap(yBytes), yRowStride, 1,
                ByteBuffer.wrap(uBytes), uRowStride, chromaPixelStride,
                ByteBuffer.wrap(vBytes), vRowStride, chromaPixelStride,
                srcW, srcH, 270, scratch
            )
            assertEquals(2, w270)
            assertEquals(4, h270)
            assertBytes(
                expected = intArrayOf(
                    13, 23,
                    12, 22,
                    11, 21,
                    10, 20,
                    201, 101, 200, 100
                ),
                actual = scratch.nv21,
                label = "rot=270, pStride=$chromaPixelStride"
            )
        }
    }

    @Test
    fun chooseTargetFpsPair_selectsBestCamera2Range() {
        val typicalRanges = listOf(
            7 to 30,
            15 to 15,
            15 to 30,
            24 to 24,
            24 to 30,
            30 to 30
        )
        assertEquals(30 to 30, chooseTargetFpsPair(typicalRanges, 30))
        assertEquals(24 to 24, chooseTargetFpsPair(typicalRanges, 24))
        assertEquals(15 to 15, chooseTargetFpsPair(typicalRanges, 15))
        assertEquals(15 to 15, chooseTargetFpsPair(typicalRanges, 10))
        assertEquals(15 to 15, chooseTargetFpsPair(typicalRanges, 5))

        // Without fixed 24 or 30 ranges, pick highest lower <= targetFps with upper >= targetFps
        val variableOnly = listOf(7 to 30, 15 to 30, 24 to 30)
        assertEquals(24 to 30, chooseTargetFpsPair(variableOnly, 30))
        assertEquals(24 to 30, chooseTargetFpsPair(variableOnly, 24))
        assertEquals(15 to 30, chooseTargetFpsPair(variableOnly, 10))

        // Empty list returns null
        assertEquals(null, chooseTargetFpsPair(emptyList(), 30))
    }

    @Test
    fun cameraBuffer_dropsOutOfOrderAndResetsOnNewSessionOrIdleGap() {
        var now = 1000L
        val buf = CameraBuffer(camId = "1", delayMs = 0L, fps = 30, seconds = 2, nowMs = { now })

        // First frame seq=1 accepted
        assertEquals(1L, buf.pushFrame(byteArrayOf(1), 640, 480, seq = 1L, session = "s1"))
        // Newer frame seq=3 arrives before seq=2 -> accepted
        now += 33L
        assertEquals(2L, buf.pushFrame(byteArrayOf(3), 640, 480, seq = 3L, session = "s1"))
        assertEquals(3.toByte(), buf.latest()?.jpegBytes?.first())

        // Stale frame seq=2 arrives late in same session -> dropped
        now += 5L
        assertEquals(2L, buf.pushFrame(byteArrayOf(2), 640, 480, seq = 2L, session = "s1"))
        assertEquals(3.toByte(), buf.latest()?.jpegBytes?.first())

        // Duplicate seq=3 in same session -> dropped
        assertEquals(2L, buf.pushFrame(byteArrayOf(99), 640, 480, seq = 3L, session = "s1"))
        assertEquals(3.toByte(), buf.latest()?.jpegBytes?.first())

        // New session resets seq -> seq=1 accepted
        now += 33L
        assertEquals(3L, buf.pushFrame(byteArrayOf(10), 640, 480, seq = 1L, session = "s2"))
        assertEquals(10.toByte(), buf.latest()?.jpegBytes?.first())

        // Idle gap > 1500ms in same session also resets seq -> seq=1 accepted
        now += 2000L
        assertEquals(4L, buf.pushFrame(byteArrayOf(20), 640, 480, seq = 1L, session = "s2"))
        assertEquals(20.toByte(), buf.latest()?.jpegBytes?.first())
    }

    private fun assertBytes(expected: IntArray, actual: ByteArray, label: String) {
        assertEquals("$label: length mismatch", expected.size, actual.size)
        for (i in expected.indices) {
            assertEquals("$label: byte mismatch at index $i", expected[i], actual[i].toInt() and 0xFF)
        }
    }
}
