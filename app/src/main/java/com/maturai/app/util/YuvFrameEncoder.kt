package com.maturai.app.util

import android.graphics.Bitmap
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.YuvImage
import android.util.Range
import androidx.camera.core.ImageProxy
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import kotlin.math.max
import kotlin.math.min

data class EncodedFrame(
    val jpeg: ByteArray,
    val width: Int,
    val height: Int
)

class FramePacer {
    private var nextDueNs: Long = 0L

    fun isDue(nowNs: Long, targetFps: Int): Boolean {
        val intervalNs = 1_000_000_000L / targetFps.coerceIn(1, 60)
        val toleranceNs = min(8_000_000L, intervalNs / 4L)
        if (nextDueNs == 0L || nowNs - nextDueNs > intervalNs * 2L) {
            return true
        }
        return nowNs + toleranceNs >= nextDueNs
    }

    fun markEmitted(nowNs: Long, targetFps: Int) {
        val intervalNs = 1_000_000_000L / targetFps.coerceIn(1, 60)
        nextDueNs = if (nextDueNs == 0L || nowNs - nextDueNs > intervalNs * 2L) {
            nowNs + intervalNs
        } else {
            max(nowNs - intervalNs, nextDueNs + intervalNs)
        }
    }

    fun shouldEmit(nowNs: Long, targetFps: Int): Boolean {
        if (!isDue(nowNs, targetFps)) return false
        markEmitted(nowNs, targetFps)
        return true
    }

    fun reset() {
        nextDueNs = 0L
    }
}

fun chooseTargetFpsPair(availableRanges: List<Pair<Int, Int>>, targetFps: Int): Pair<Int, Int>? {
    if (availableRanges.isEmpty()) return null
    val minUpper = max(15, targetFps)
    val candidates = availableRanges.filter { it.second >= minUpper }.ifEmpty {
        val maxUpper = availableRanges.maxOf { it.second }
        availableRanges.filter { it.second == maxUpper }
    }

    if (targetFps >= 20) {
        candidates.firstOrNull { it.first == targetFps && it.second == targetFps }?.let { return it }
        val covering = candidates.filter { it.second >= targetFps }
        if (covering.isNotEmpty()) {
            return covering.sortedWith(
                compareByDescending<Pair<Int, Int>> { if (it.first <= targetFps) it.first else -1 }
                    .thenBy { it.second }
                    .thenBy { it.first }
            ).first()
        }
        return candidates.maxWithOrNull(compareBy<Pair<Int, Int>> { it.second }.thenBy { it.first })
    }

    return candidates.sortedWith(
        compareBy<Pair<Int, Int>> { it.second }
            .thenByDescending { if (it.first <= minUpper) it.first else -1 }
            .thenBy { it.first }
    ).first()
}

fun chooseTargetFpsRange(availableRanges: Array<Range<Int>>?, targetFps: Int): Range<Int>? {
    if (availableRanges.isNullOrEmpty()) return null
    val pair = chooseTargetFpsPair(availableRanges.map { it.lower to it.upper }, targetFps) ?: return null
    return availableRanges.firstOrNull { it.lower == pair.first && it.upper == pair.second }
}

class YuvEncodeScratch {
    var nv21: ByteArray = ByteArray(0)
    var yLine: ByteArray = ByteArray(0)
    var uLine: ByteArray = ByteArray(0)
    var vLine: ByteArray = ByteArray(0)
    val baos: ByteArrayOutputStream = ByteArrayOutputStream(64 * 1024)

    fun ensureNv21(size: Int): ByteArray {
        if (nv21.size != size) nv21 = ByteArray(size)
        return nv21
    }

    fun ensureYLine(size: Int): ByteArray {
        if (yLine.size < size) yLine = ByteArray(size)
        return yLine
    }

    fun ensureULine(size: Int): ByteArray {
        if (uLine.size < size) uLine = ByteArray(size)
        return uLine
    }

    fun ensureVLine(size: Int): ByteArray {
        if (vLine.size < size) vLine = ByteArray(size)
        return vLine
    }
}

private fun readPlaneRow(
    buf: ByteBuffer,
    rowStart: Int,
    neededBytes: Int,
    dst: ByteArray
): Int {
    val limit = buf.limit()
    if (rowStart >= limit) return 0
    val toRead = min(neededBytes, limit - rowStart)
    buf.position(rowStart)
    buf.get(dst, 0, toRead)
    return toRead
}

/**
 * Converts YUV_420_888 planes directly into a clockwise-rotated NV21 byte array stored in [scratch].
 * Returns `(outWidth, outHeight)`.
 */
fun yuv420PlanesToRotatedNv21(
    yBuf: ByteBuffer,
    yRowStride: Int,
    yPixelStride: Int,
    uBuf: ByteBuffer,
    uRowStride: Int,
    uPixelStride: Int,
    vBuf: ByteBuffer,
    vRowStride: Int,
    vPixelStride: Int,
    srcW: Int,
    srcH: Int,
    rotationDegrees: Int,
    scratch: YuvEncodeScratch
): Pair<Int, Int> {
    val rot = ((rotationDegrees % 360) + 360) % 360
    require(rot == 0 || rot == 90 || rot == 180 || rot == 270) {
        "Unsupported rotationDegrees: $rotationDegrees"
    }
    require(srcW > 0 && srcH > 0 && srcW % 2 == 0 && srcH % 2 == 0) {
        "Expected positive even dimensions, got ${srcW}x$srcH"
    }

    val outW = if (rot == 90 || rot == 270) srcH else srcW
    val outH = if (rot == 90 || rot == 270) srcW else srcH
    val ySize = outW * outH
    val nv21 = scratch.ensureNv21(ySize + ySize / 2)

    val ySrc = yBuf.duplicate()
    val uSrc = uBuf.duplicate()
    val vSrc = vBuf.duplicate()
    val yBase = ySrc.position()
    val uBase = uSrc.position()
    val vBase = vSrc.position()

    // Luma (Y) plane
    if (rot == 0 && yRowStride == srcW && yPixelStride == 1 && ySrc.limit() - yBase >= ySize) {
        ySrc.position(yBase)
        ySrc.get(nv21, 0, ySize)
    } else {
        val yRowBytesNeeded = (srcW - 1) * yPixelStride + 1
        val yLine = scratch.ensureYLine(yRowBytesNeeded)
        for (r in 0 until srcH) {
            readPlaneRow(ySrc, yBase + r * yRowStride, yRowBytesNeeded, yLine)
            when (rot) {
                0 -> {
                    val dstRow = r * outW
                    if (yPixelStride == 1) {
                        System.arraycopy(yLine, 0, nv21, dstRow, srcW)
                    } else {
                        for (c in 0 until srcW) {
                            nv21[dstRow + c] = yLine[c * yPixelStride]
                        }
                    }
                }
                90 -> {
                    val dstCol = outW - 1 - r
                    for (c in 0 until srcW) {
                        nv21[c * outW + dstCol] = yLine[c * yPixelStride]
                    }
                }
                180 -> {
                    val dstRow = (outH - 1 - r) * outW
                    for (c in 0 until srcW) {
                        nv21[dstRow + (outW - 1 - c)] = yLine[c * yPixelStride]
                    }
                }
                270 -> {
                    val dstCol = r
                    for (c in 0 until srcW) {
                        nv21[(outH - 1 - c) * outW + dstCol] = yLine[c * yPixelStride]
                    }
                }
            }
        }
    }

    // Chroma (NV21: V first, then U)
    val chromaW = srcW / 2
    val chromaH = srcH / 2
    val outChromaW = outW / 2
    val outChromaH = outH / 2
    val uRowBytesNeeded = (chromaW - 1) * uPixelStride + 1
    val vRowBytesNeeded = (chromaW - 1) * vPixelStride + 1
    val uLine = scratch.ensureULine(uRowBytesNeeded)
    val vLine = scratch.ensureVLine(vRowBytesNeeded)

    for (cr in 0 until chromaH) {
        readPlaneRow(uSrc, uBase + cr * uRowStride, uRowBytesNeeded, uLine)
        readPlaneRow(vSrc, vBase + cr * vRowStride, vRowBytesNeeded, vLine)
        when (rot) {
            0 -> {
                var dstOff = ySize + cr * outW
                for (cc in 0 until chromaW) {
                    nv21[dstOff] = vLine[cc * vPixelStride]
                    nv21[dstOff + 1] = uLine[cc * uPixelStride]
                    dstOff += 2
                }
            }
            90 -> {
                val dstCol = outChromaW - 1 - cr
                for (cc in 0 until chromaW) {
                    val dstOff = ySize + (cc * outChromaW + dstCol) * 2
                    nv21[dstOff] = vLine[cc * vPixelStride]
                    nv21[dstOff + 1] = uLine[cc * uPixelStride]
                }
            }
            180 -> {
                val dstRow = outChromaH - 1 - cr
                for (cc in 0 until chromaW) {
                    val dstCol = outChromaW - 1 - cc
                    val dstOff = ySize + (dstRow * outChromaW + dstCol) * 2
                    nv21[dstOff] = vLine[cc * vPixelStride]
                    nv21[dstOff + 1] = uLine[cc * uPixelStride]
                }
            }
            270 -> {
                val dstCol = cr
                for (cc in 0 until chromaW) {
                    val dstRow = outChromaH - 1 - cc
                    val dstOff = ySize + (dstRow * outChromaW + dstCol) * 2
                    nv21[dstOff] = vLine[cc * vPixelStride]
                    nv21[dstOff + 1] = uLine[cc * uPixelStride]
                }
            }
        }
    }

    return outW to outH
}

fun encodeImageProxyToJpeg(
    image: ImageProxy,
    quality: Int,
    scratch: YuvEncodeScratch
): EncodedFrame {
    val clampedQ = quality.coerceIn(30, 95)
    val rot = ((image.imageInfo.rotationDegrees % 360) + 360) % 360
    if (
        image.format == ImageFormat.YUV_420_888 &&
        image.width % 2 == 0 &&
        image.height % 2 == 0 &&
        (rot == 0 || rot == 90 || rot == 180 || rot == 270)
    ) {
        val planes = image.planes
        val (outW, outH) = yuv420PlanesToRotatedNv21(
            yBuf = planes[0].buffer,
            yRowStride = planes[0].rowStride,
            yPixelStride = planes[0].pixelStride,
            uBuf = planes[1].buffer,
            uRowStride = planes[1].rowStride,
            uPixelStride = planes[1].pixelStride,
            vBuf = planes[2].buffer,
            vRowStride = planes[2].rowStride,
            vPixelStride = planes[2].pixelStride,
            srcW = image.width,
            srcH = image.height,
            rotationDegrees = rot,
            scratch = scratch
        )
        scratch.baos.reset()
        val yuv = YuvImage(scratch.nv21, ImageFormat.NV21, outW, outH, null)
        yuv.compressToJpeg(Rect(0, 0, outW, outH), clampedQ, scratch.baos)
        return EncodedFrame(scratch.baos.toByteArray(), outW, outH)
    }

    // Fallback for non-YUV formats or odd dimensions
    var bmp = image.toBitmap()
    if (rot != 0) {
        val m = Matrix().apply { postRotate(rot.toFloat()) }
        val rotated = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
        bmp.recycle()
        bmp = rotated
    }
    val frameW = bmp.width
    val frameH = bmp.height
    scratch.baos.reset()
    bmp.compress(Bitmap.CompressFormat.JPEG, clampedQ, scratch.baos)
    bmp.recycle()
    return EncodedFrame(scratch.baos.toByteArray(), frameW, frameH)
}
