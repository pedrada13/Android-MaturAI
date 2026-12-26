package com.maturai.app.hub

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.RectF
import android.os.SystemClock
import java.io.File
import java.nio.FloatBuffer
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

class YoloDetector(
    modelPath: String,
    labelsPath: String = "",
    imgSzFallback: Int = 640,
    private val confThreshold: Float = 0.35f,
    private val iouThreshold: Float = 0.45f
) : AutoCloseable {

    private val env: OrtEnvironment = OrtEnvironment.getEnvironment()
    private val session: OrtSession
    private val inputName: String
    val inputW: Int
    val inputH: Int
    private val labels: Map<Int, String>
    private val lock = Any()

    // Buffers reaproveitados para reduzir consumo de RAM e GC (importante no Android 9+)
    private val pixels: IntArray
    private val floatData: FloatArray
    private val letterboxBitmap: Bitmap
    private val letterboxCanvas: Canvas

    init {
        val modelFile = File(modelPath)
        require(modelFile.exists()) { "Modelo ONNX não encontrado: $modelPath" }

        val opts = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(max(1, Runtime.getRuntime().availableProcessors() / 2))
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
        }
        session = env.createSession(modelPath, opts)
        inputName = session.inputNames.first()

        val info = session.inputInfo[inputName]?.info as? TensorInfo
        val shape = info?.shape
        if (shape != null && shape.size == 4 && shape[2] > 0 && shape[3] > 0) {
            inputH = shape[2].toInt()
            inputW = shape[3].toInt()
        } else {
            inputH = imgSzFallback
            inputW = imgSzFallback
        }

        labels = loadLabels(labelsPath, session)
        pixels = IntArray(inputW * inputH)
        floatData = FloatArray(3 * inputW * inputH)
        letterboxBitmap = Bitmap.createBitmap(inputW, inputH, Bitmap.Config.ARGB_8888)
        letterboxCanvas = Canvas(letterboxBitmap)
    }

    private fun loadLabels(labelsPath: String, session: OrtSession): Map<Int, String> {
        if (labelsPath.isNotBlank()) {
            val f = File(labelsPath)
            if (f.exists()) {
                val map = mutableMapOf<Int, String>()
                f.readLines(Charsets.UTF_8)
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .forEachIndexed { idx, name -> map[idx] = name }
                if (map.isNotEmpty()) return map
            }
        }
        // Tenta ler metadados "names" salvos pelo Ultralytics no ONNX
        val rawMeta = runCatching { session.metadata.customMetadata["names"] }.getOrNull().orEmpty()
        val parsed = mutableMapOf<Int, String>()
        Regex("""(\d+)\s*:\s*['"]([^'"]+)['"]""").findAll(rawMeta).forEach { m ->
            val id = m.groupValues[1].toIntOrNull()
            val name = m.groupValues[2]
            if (id != null) parsed[id] = name
        }
        return parsed
    }

    fun predict(jpegBytes: ByteArray): Pair<List<Detection>, Double> {
        val startNs = SystemClock.elapsedRealtimeNanos()
        val src = BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size)
            ?: return emptyList<Detection>() to 0.0

        val detections = try {
            synchronized(lock) {
                val srcW = src.width
                val srcH = src.height
                if (srcW <= 0 || srcH <= 0) return emptyList<Detection>() to 0.0

                val scale = min(inputW.toFloat() / srcW, inputH.toFloat() / srcH)
                val newW = (srcW * scale).roundToInt()
                val newH = (srcH * scale).roundToInt()
                val padX = (inputW - newW) / 2f
                val padY = (inputH - newH) / 2f

                letterboxCanvas.drawColor(Color.rgb(114, 114, 114))
                letterboxCanvas.drawBitmap(src, null, RectF(padX, padY, padX + newW, padY + newH), null)
                letterboxBitmap.getPixels(pixels, 0, inputW, 0, 0, inputW, inputH)

                val plane = inputW * inputH
                for (i in 0 until plane) {
                    val p = pixels[i]
                    floatData[i] = ((p shr 16) and 0xFF) / 255f             // R
                    floatData[i + plane] = ((p shr 8) and 0xFF) / 255f      // G
                    floatData[i + 2 * plane] = (p and 0xFF) / 255f          // B
                }

                val shape = longArrayOf(1L, 3L, inputH.toLong(), inputW.toLong())
                OnnxTensor.createTensor(env, FloatBuffer.wrap(floatData), shape).use { tensor ->
                    session.run(mapOf(inputName to tensor)).use { result ->
                        @Suppress("UNCHECKED_CAST")
                        val raw = result[0].value as Array<Array<FloatArray>>
                        decodeYoloV8(raw[0], srcW, srcH, scale, padX, padY)
                    }
                }
            }
        } finally {
            src.recycle()
        }

        val elapsedMs = (SystemClock.elapsedRealtimeNanos() - startNs) / 1_000_000.0
        return detections to elapsedMs
    }

    private fun decodeYoloV8(
        mat: Array<FloatArray>,
        srcW: Int,
        srcH: Int,
        scale: Float,
        padX: Float,
        padY: Float
    ): List<Detection> {
        if (mat.isEmpty() || mat[0].isEmpty()) return emptyList()
        val d1 = mat.size
        val d2 = mat[0].size
        val transposed = d1 > d2 // true se formato [1, N, 4+C]
        val channels = if (transposed) d2 else d1
        val numBoxes = if (transposed) d1 else d2
        val numClasses = channels - 4
        if (numClasses <= 0) return emptyList()

        val candidates = ArrayList<Detection>()
        for (i in 0 until numBoxes) {
            var bestScore = 0f
            var bestClass = 0
            for (c in 0 until numClasses) {
                val score = if (transposed) mat[i][4 + c] else mat[4 + c][i]
                if (score > bestScore) {
                    bestScore = score
                    bestClass = c
                }
            }
            if (bestScore < confThreshold) continue

            val cx = if (transposed) mat[i][0] else mat[0][i]
            val cy = if (transposed) mat[i][1] else mat[1][i]
            val bw = if (transposed) mat[i][2] else mat[2][i]
            val bh = if (transposed) mat[i][3] else mat[3][i]

            val x1 = (((cx - bw / 2f) - padX) / scale / srcW).coerceIn(0f, 1f)
            val y1 = (((cy - bh / 2f) - padY) / scale / srcH).coerceIn(0f, 1f)
            val x2 = (((cx + bw / 2f) - padX) / scale / srcW).coerceIn(0f, 1f)
            val y2 = (((cy + bh / 2f) - padY) / scale / srcH).coerceIn(0f, 1f)
            if (x2 <= x1 || y2 <= y1) continue

            candidates.add(
                Detection(
                    x1 = x1,
                    y1 = y1,
                    x2 = x2,
                    y2 = y2,
                    confidence = bestScore,
                    classId = bestClass,
                    label = labels[bestClass] ?: "objeto"
                )
            )
        }
        return nms(candidates)
    }

    private fun nms(items: List<Detection>): List<Detection> {
        val sorted = items.sortedByDescending { it.confidence }
        val kept = ArrayList<Detection>()
        for (cand in sorted) {
            var drop = false
            for (k in kept) {
                if (k.classId == cand.classId && iou(k, cand) > iouThreshold) {
                    drop = true
                    break
                }
            }
            if (!drop) {
                kept.add(cand)
                if (kept.size >= 100) break
            }
        }
        return kept
    }

    private fun iou(a: Detection, b: Detection): Float {
        val ix1 = max(a.x1, b.x1)
        val iy1 = max(a.y1, b.y1)
        val ix2 = min(a.x2, b.x2)
        val iy2 = min(a.y2, b.y2)
        val iw = max(0f, ix2 - ix1)
        val ih = max(0f, iy2 - iy1)
        val inter = iw * ih
        val areaA = (a.x2 - a.x1) * (a.y2 - a.y1)
        val areaB = (b.x2 - b.x1) * (b.y2 - b.y1)
        val union = areaA + areaB - inter
        return if (union <= 0f) 0f else inter / union
    }

    override fun close() {
        synchronized(lock) {
            runCatching { session.close() }
            runCatching { letterboxBitmap.recycle() }
        }
    }
}
