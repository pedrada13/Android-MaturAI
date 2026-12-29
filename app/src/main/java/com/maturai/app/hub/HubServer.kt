package com.maturai.app.hub

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URLDecoder
import java.util.ArrayDeque
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import javax.net.ssl.SSLContext

class HubServer(
    private val port: Int,
    private val outputFps: Int,
    private val delayMs: Int,
    private val detectFps: Int,
    private val debug: Boolean,
    private val detector: YoloDetector?,
    private val sslContext: SSLContext?
) {
    private val cameras = ConcurrentHashMap<String, CameraBuffer>()
    private val clientDebug = ArrayDeque<String>(500)
    private val camIdRegex = Regex("^[A-Za-z0-9_-]{1,32}$")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val clientPool = Executors.newCachedThreadPool()

    @Volatile private var running = false
    private var serverSocket: ServerSocket? = null

    fun start() {
        running = true
        val bindAddr = InetAddress.getByName("0.0.0.0")
        serverSocket = if (sslContext != null) {
            sslContext.serverSocketFactory.createServerSocket(port, 50, bindAddr)
        } else {
            ServerSocket(port, 50, bindAddr)
        }

        scope.launch {
            while (running) {
                try {
                    val socket = serverSocket?.accept() ?: break
                    clientPool.execute { handleSocket(socket) }
                } catch (_: Exception) {
                    if (!running) break
                }
            }
        }
    }

    fun stop() {
        running = false
        runCatching { serverSocket?.close() }
        scope.cancel()
        clientPool.shutdownNow()
        detector?.close()
    }

    fun snapshotCameras(): List<CameraStatusItem> {
        return cameras.entries.sortedBy { it.key }.map { (_, c) ->
            CameraStatusItem(
                id = c.camId,
                online = c.online(),
                width = c.width,
                height = c.height,
                detectMs = c.detectMs,
                detectFps = c.detectFps,
                detectionsCount = c.detections.size
            )
        }
    }

    private fun getOrCreateCamera(cid: String): CameraBuffer {
        return cameras.computeIfAbsent(cid) {
            CameraBuffer(it, delayMs.toLong(), outputFps)
        }
    }

    private fun ensureDetectLoop(cam: CameraBuffer) {
        if (detector == null || cam.detectJobActive) return
        cam.detectJobActive = true
        val intervalMs = (1000.0 / detectFps.coerceIn(1, 30)).toLong()
        scope.launch {
            var seen = -1L
            while (running) {
                val st = SystemClock.elapsedRealtime()
                try {
                    val frame = cam.latest()
                    if (frame != null && cam.received != seen) {
                        seen = cam.received
                        val (dets, ms) = detector.predict(frame.jpegBytes)
                        val now = SystemClock.elapsedRealtime()
                        val prev = cam.detectedAtMs
                        cam.detections = dets
                        cam.detectMs = ms
                        cam.detectedAtMs = now
                        if (prev > 0L) {
                            val v = 1000.0 / maxOf(1L, now - prev)
                            cam.detectFps = if (cam.detectFps == 0.0) v else cam.detectFps * 0.8 + v * 0.2
                        }
                    }
                } catch (_: Exception) {
                    // Evita derrubar o loop em frame corrompido
                }
                val spent = SystemClock.elapsedRealtime() - st
                delay(maxOf(1L, intervalMs - spent))
            }
            cam.detectJobActive = false
        }
    }

    private fun handleSocket(socket: Socket) {
        socket.use { s ->
            runCatching {
                s.soTimeout = 15_000
                s.tcpNoDelay = true
                val input = BufferedInputStream(s.getInputStream())
                val out = BufferedOutputStream(s.getOutputStream())

                while (running) {
                    val requestLine = try {
                        readAsciiLine(input)
                    } catch (_: SocketTimeoutException) {
                        null
                    } catch (_: EOFException) {
                        null
                    } ?: break

                    val parts = requestLine.split(" ")
                    if (parts.size < 2) break
                    val method = parts[0].uppercase()
                    val rawTarget = parts[1]
                    val httpVersion = if (parts.size >= 3) parts[2].uppercase() else "HTTP/1.1"

                    val qIdx = rawTarget.indexOf('?')
                    val path = if (qIdx >= 0) rawTarget.substring(0, qIdx) else rawTarget
                    val query = parseQuery(if (qIdx >= 0) rawTarget.substring(qIdx + 1) else "")

                    val headers = mutableMapOf<String, String>()
                    var headersComplete = true
                    while (true) {
                        val line = readAsciiLine(input)
                        if (line == null) {
                            headersComplete = false
                            break
                        }
                        if (line.isEmpty()) break
                        val colon = line.indexOf(':')
                        if (colon > 0) {
                            headers[line.substring(0, colon).trim().lowercase()] =
                                line.substring(colon + 1).trim()
                        }
                    }
                    if (!headersComplete) break

                    val connHeader = headers["connection"].orEmpty().lowercase()
                    val keepAlive = when {
                        connHeader.contains("close") -> false
                        httpVersion == "HTTP/1.0" -> connHeader.contains("keep-alive")
                        else -> true
                    }

                    if (method == "OPTIONS") {
                        writeResponse(out, 204, "No Content", "text/plain", ByteArray(0), keepAlive)
                        if (!keepAlive) break
                        continue
                    }

                    val contentLength = headers["content-length"]?.toIntOrNull() ?: 0
                    val maxBody = 6 * 1024 * 1024
                    if (contentLength > maxBody) {
                        writeText(out, 413, "Payload Too Large", "frame grande demais", keepAlive = false)
                        break
                    }
                    val body = if (contentLength > 0) readExact(input, contentLength) else ByteArray(0)

                    val stayOpen = route(method, path, query, headers, body, out, keepAlive)
                    if (!stayOpen) break
                }
            }
        }
    }

    private fun route(
        method: String,
        path: String,
        query: Map<String, String>,
        headers: Map<String, String>,
        body: ByteArray,
        out: BufferedOutputStream,
        keepAlive: Boolean
    ): Boolean {
        when {
            method == "GET" && path == "/" -> {
                val json = JSONObject()
                    .put("app", "MaturAI Hub (Kotlin)")
                    .put("status", "/api/status")
                    .put("health", "/api/health")
                writeJson(out, 200, "OK", json, keepAlive)
            }

            method == "GET" && path == "/api/health" -> {
                val onlineCount = cameras.values.count { it.online() }
                val json = JSONObject()
                    .put("ok", true)
                    .put("app", "maturai")
                    .put("runtime", "kotlin")
                    .put("port", port)
                    .put("yolo_loaded", detector != null)
                    .put("cameras_online", onlineCount)
                writeJson(out, 200, "OK", json, keepAlive)
            }

            method == "GET" && path == "/api/status" -> {
                val now = SystemClock.elapsedRealtime()
                val arr = JSONArray()
                for ((cid, c) in cameras.entries.sortedBy { it.key }) {
                    val obj = JSONObject()
                        .put("id", cid)
                        .put("online", c.online())
                        .put("age_ms", if (c.lastSeenMs > 0) now - c.lastSeenMs else JSONObject.NULL)
                        .put("width", c.width)
                        .put("height", c.height)
                        .put("received", c.received)
                        .put("buffered", c.bufferedCount())
                        .put("delay_ms", delayMs)
                        .put("output_fps", outputFps)
                        .put("detections", c.detections.size)
                        .put("detect_ms", Math.round(c.detectMs * 10.0) / 10.0)
                        .put("detect_fps", Math.round(c.detectFps * 10.0) / 10.0)
                    arr.put(obj)
                }
                writeJson(out, 200, "OK", JSONObject().put("cameras", arr), keepAlive)
            }

            method == "POST" && path.startsWith("/api/upload/") -> {
                val cid = URLDecoder.decode(path.removePrefix("/api/upload/"), "UTF-8").trim()
                if (!camIdRegex.matches(cid)) {
                    writeText(out, 400, "Bad Request", "camera_id invalido", keepAlive)
                    return keepAlive
                }
                if (body.isEmpty()) {
                    writeText(out, 400, "Bad Request", "frame vazio", keepAlive)
                    return keepAlive
                }
                var w = headers["x-camera-width"]?.toIntOrNull() ?: 0
                var h = headers["x-camera-height"]?.toIntOrNull() ?: 0
                val frameSeq = headers["x-frame-seq"]?.toLongOrNull() ?: 0L
                val streamSession = headers["x-stream-session"].orEmpty()
                if (w <= 0 || h <= 0) {
                    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(body, 0, body.size, opts)
                    w = opts.outWidth
                    h = opts.outHeight
                }
                val cam = getOrCreateCamera(cid)
                val rec = cam.pushFrame(body, w, h, frameSeq, streamSession)
                ensureDetectLoop(cam)
                val resp = JSONObject()
                    .put("ok", true)
                    .put("received", rec)
                    .put("detect_ms", Math.round(cam.detectMs * 10.0) / 10.0)
                writeJson(out, 200, "OK", resp, keepAlive)
            }

            method == "GET" && path.startsWith("/api/detections/") -> {
                val cid = URLDecoder.decode(path.removePrefix("/api/detections/"), "UTF-8")
                val c = cameras[cid]
                if (c == null) {
                    writeText(out, 404, "Not Found", "camera inexistente", keepAlive)
                    return keepAlive
                }
                val dets = JSONArray()
                for (d in c.detections) {
                    dets.put(
                        JSONObject()
                            .put("x1", d.x1.toDouble())
                            .put("y1", d.y1.toDouble())
                            .put("x2", d.x2.toDouble())
                            .put("y2", d.y2.toDouble())
                            .put("confidence", d.confidence.toDouble())
                            .put("class_id", d.classId)
                            .put("label", d.label)
                    )
                }
                val now = SystemClock.elapsedRealtime()
                val json = JSONObject()
                    .put("camera_id", cid)
                    .put("width", c.width)
                    .put("height", c.height)
                    .put("detections", dets)
                    .put("age_ms", if (c.detectedAtMs > 0) now - c.detectedAtMs else JSONObject.NULL)
                    .put("inference_ms", Math.round(c.detectMs * 10.0) / 10.0)
                    .put("detect_fps", Math.round(c.detectFps * 10.0) / 10.0)
                writeJson(out, 200, "OK", json, keepAlive)
            }

            method == "GET" && path.startsWith("/api/frame/") -> {
                val cid = URLDecoder.decode(path.removePrefix("/api/frame/"), "UTF-8")
                val frame = cameras[cid]?.choose()
                if (frame == null) {
                    writeText(out, 404, "Not Found", "sem frame", keepAlive)
                    return keepAlive
                }
                val reqQ = query["q"]?.toIntOrNull()
                val bytes = if (reqQ != null && reqQ in 35..95) {
                    reencodeJpeg(frame.jpegBytes, reqQ) ?: frame.jpegBytes
                } else {
                    frame.jpegBytes
                }
                writeResponse(out, 200, "OK", "image/jpeg", bytes, keepAlive)
            }

            method == "GET" && path.startsWith("/api/mjpeg/") -> {
                val cid = URLDecoder.decode(path.removePrefix("/api/mjpeg/"), "UTF-8")
                val cam = cameras[cid]
                if (cam == null) {
                    writeText(out, 404, "Not Found", "camera inexistente", keepAlive)
                    return keepAlive
                }
                streamMjpeg(cam, query, out)
                return false
            }

            method == "GET" && path == "/api/debug/config" -> {
                writeJson(out, 200, "OK", JSONObject().put("enabled", debug), keepAlive)
            }

            method == "POST" && path == "/api/debug/client" -> {
                if (!debug) {
                    writeText(out, 404, "Not Found", "debug desativado", keepAlive)
                    return keepAlive
                }
                val text = body.toString(Charsets.UTF_8)
                synchronized(clientDebug) {
                    if (clientDebug.size >= 500) clientDebug.removeFirst()
                    clientDebug.addLast(text)
                }
                writeJson(out, 200, "OK", JSONObject().put("ok", true), keepAlive)
            }

            method == "GET" && path == "/api/debug/dump" -> {
                val arr = JSONArray()
                synchronized(clientDebug) {
                    for (item in clientDebug) {
                        runCatching { JSONObject(item) }
                            .onSuccess { arr.put(it) }
                            .onFailure { arr.put(item) }
                    }
                }
                writeJson(out, 200, "OK", JSONObject().put("events", arr), keepAlive)
            }

            else -> writeText(out, 404, "Not Found", "rota nao encontrada", keepAlive)
        }
        return keepAlive
    }

    private fun streamMjpeg(
        cam: CameraBuffer,
        query: Map<String, String>,
        out: BufferedOutputStream
    ) {
        val fps = (query["fps"]?.toIntOrNull() ?: 5).coerceIn(1, 30)
        val initialQ = (query["q"]?.toIntOrNull() ?: 90).coerceIn(35, 95)
        val kbps = (query["bitrate_kbps"]?.toIntOrNull() ?: 1500).coerceIn(200, 20000)
        val targetBytes = maxOf(8000, (kbps * 1000 / 8) / fps)
        var currentQ = initialQ
        val intervalMs = (1000.0 / fps).toLong().coerceAtLeast(33L)

        val headers = buildString {
            append("HTTP/1.1 200 OK\r\n")
            append("Content-Type: multipart/x-mixed-replace; boundary=frame\r\n")
            append("Cache-Control: no-store\r\n")
            append("X-Accel-Buffering: no\r\n")
            append("Access-Control-Allow-Origin: *\r\n")
            append("Connection: close\r\n\r\n")
        }
        out.write(headers.toByteArray(Charsets.US_ASCII))
        out.flush()

        while (running) {
            val st = SystemClock.elapsedRealtime()
            val frame = cam.choose()
            if (frame != null) {
                val outBytes = if (currentQ >= 88 && frame.jpegBytes.size <= targetBytes * 1.12) {
                    frame.jpegBytes
                } else {
                    reencodeJpeg(frame.jpegBytes, currentQ) ?: frame.jpegBytes
                }
                val ratio = outBytes.size.toDouble() / targetBytes.toDouble()
                currentQ = when {
                    ratio > 1.12 -> (currentQ - 4).coerceAtLeast(35)
                    ratio < 0.85 -> (currentQ + 3).coerceAtMost(95)
                    else -> currentQ
                }

                val partHeader = "--frame\r\nContent-Type: image/jpeg\r\nContent-Length: ${outBytes.size}\r\n\r\n"
                try {
                    out.write(partHeader.toByteArray(Charsets.US_ASCII))
                    out.write(outBytes)
                    out.write("\r\n".toByteArray(Charsets.US_ASCII))
                    out.flush()
                } catch (_: Exception) {
                    break
                }
            }
            val spent = SystemClock.elapsedRealtime() - st
            val sleepMs = maxOf(5L, intervalMs - spent)
            try {
                Thread.sleep(sleepMs)
            } catch (_: InterruptedException) {
                break
            }
        }
    }

    private fun reencodeJpeg(src: ByteArray, quality: Int): ByteArray? {
        val bmp = BitmapFactory.decodeByteArray(src, 0, src.size) ?: return null
        return try {
            ByteArrayOutputStream().use { baos ->
                bmp.compress(Bitmap.CompressFormat.JPEG, quality.coerceIn(35, 95), baos)
                baos.toByteArray()
            }
        } finally {
            bmp.recycle()
        }
    }

    private fun writeJson(
        out: BufferedOutputStream,
        code: Int,
        reason: String,
        json: JSONObject,
        keepAlive: Boolean = false
    ) {
        writeResponse(out, code, reason, "application/json; charset=utf-8", json.toString().toByteArray(Charsets.UTF_8), keepAlive)
    }

    private fun writeText(
        out: BufferedOutputStream,
        code: Int,
        reason: String,
        text: String,
        keepAlive: Boolean = false
    ) {
        writeResponse(out, code, reason, "text/plain; charset=utf-8", text.toByteArray(Charsets.UTF_8), keepAlive)
    }

    private fun writeResponse(
        out: BufferedOutputStream,
        code: Int,
        reason: String,
        contentType: String,
        bytes: ByteArray,
        keepAlive: Boolean = false
    ) {
        val header = buildString {
            append("HTTP/1.1 $code $reason\r\n")
            append("Content-Type: $contentType\r\n")
            append("Content-Length: ${bytes.size}\r\n")
            append("Cache-Control: no-store\r\n")
            append("Access-Control-Allow-Origin: *\r\n")
            append("Access-Control-Allow-Methods: GET, POST, OPTIONS\r\n")
            append("Access-Control-Allow-Headers: Content-Type, X-Camera-Width, X-Camera-Height, X-Frame-Seq, X-Stream-Session\r\n")
            if (keepAlive) {
                append("Connection: keep-alive\r\n")
                append("Keep-Alive: timeout=15\r\n\r\n")
            } else {
                append("Connection: close\r\n\r\n")
            }
        }
        out.write(header.toByteArray(Charsets.US_ASCII))
        if (bytes.isNotEmpty()) out.write(bytes)
        out.flush()
    }

    private fun readAsciiLine(input: BufferedInputStream): String? {
        val baos = ByteArrayOutputStream()
        var b = input.read()
        if (b == -1) return null
        while (b != -1 && b != '\n'.code) {
            if (b != '\r'.code) baos.write(b)
            b = input.read()
        }
        return baos.toString(Charsets.US_ASCII.name())
    }

    private fun readExact(input: BufferedInputStream, length: Int): ByteArray {
        val buf = ByteArray(length)
        var offset = 0
        while (offset < length) {
            val read = input.read(buf, offset, length - offset)
            if (read == -1) throw EOFException("Corpo HTTP incompleto")
            offset += read
        }
        return buf
    }

    private fun parseQuery(qs: String): Map<String, String> {
        if (qs.isBlank()) return emptyMap()
        return qs.split('&').mapNotNull { pair ->
            val idx = pair.indexOf('=')
            if (idx <= 0) null
            else URLDecoder.decode(pair.substring(0, idx), "UTF-8") to
                URLDecoder.decode(pair.substring(idx + 1), "UTF-8")
        }.toMap()
    }
}
