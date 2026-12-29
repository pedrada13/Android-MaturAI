package com.maturai.app.hub

import android.os.SystemClock
import java.util.ArrayDeque

class CameraBuffer(
    val camId: String,
    private val delayMs: Long = 180L,
    fps: Int = 5,
    seconds: Int = 2,
    private val nowMs: () -> Long = { SystemClock.elapsedRealtime() }
) {
    private val maxLen = maxOf(60, fps * seconds)
    private val frames = ArrayDeque<FrameItem>(maxLen)
    private var lastSeq: Long = 0L
    private var lastSession: String = ""

    @Volatile var lastSeenMs: Long = 0L
    @Volatile var width: Int = 0
    @Volatile var height: Int = 0
    @Volatile var received: Long = 0L

    @Volatile var detections: List<Detection> = emptyList()
    @Volatile var detectedAtMs: Long = 0L
    @Volatile var detectMs: Double = 0.0
    @Volatile var detectFps: Double = 0.0

    @Volatile var detectJobActive: Boolean = false

    fun pushFrame(
        jpegBytes: ByteArray,
        w: Int,
        h: Int,
        seq: Long = 0L,
        session: String = ""
    ): Long {
        val now = nowMs()
        synchronized(this) {
            if (seq > 0L) {
                if ((session.isNotBlank() && session != lastSession) || (lastSeenMs > 0L && now - lastSeenMs > 1500L)) {
                    lastSeq = 0L
                    lastSession = session
                }
                if (seq <= lastSeq) {
                    return received
                }
                lastSeq = seq
                if (session.isNotBlank()) lastSession = session
            }
            if (frames.size >= maxLen) frames.removeFirst()
            frames.addLast(FrameItem(now, w, h, jpegBytes))
            width = w
            height = h
            lastSeenMs = now
            received += 1
            return received
        }
    }

    /** Equivalente a CameraBuffer.choose() do hub.py */
    fun choose(): FrameItem? {
        synchronized(this) {
            if (frames.isEmpty()) return null
            val target = nowMs() - delayMs
            var chosen = frames.last
            for (item in frames) {
                if (item.atMs <= target) chosen = item else break
            }
            return chosen
        }
    }

    fun latest(): FrameItem? {
        synchronized(this) {
            return if (frames.isEmpty()) null else frames.last
        }
    }

    fun bufferedCount(): Int {
        synchronized(this) { return frames.size }
    }

    fun online(): Boolean {
        val last = lastSeenMs
        return last > 0L && (nowMs() - last) < 4000L
    }
}
