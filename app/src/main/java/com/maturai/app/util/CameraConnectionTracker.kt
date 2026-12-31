package com.maturai.app.util

enum class CameraConnectionState {
    CONNECTED,
    RECONNECTING,
    DISCONNECTED
}

class CameraConnectionTracker(
    private val disconnectTimeoutMs: Long = 30_000L
) {
    private val lock = Any()
    private var state: CameraConnectionState = CameraConnectionState.RECONNECTING
    private var disconnectedSinceMs: Long? = null
    private var hasActiveUploadHttpError: Boolean = false

    fun currentState(): CameraConnectionState = synchronized(lock) { state }

    fun resetForStreaming(nowMs: Long): CameraConnectionState = synchronized(lock) {
        disconnectedSinceMs = nowMs
        hasActiveUploadHttpError = false
        state = CameraConnectionState.RECONNECTING
        state
    }

    fun onUploadSuccess(nowMs: Long): CameraConnectionState = synchronized(lock) {
        disconnectedSinceMs = null
        hasActiveUploadHttpError = false
        state = CameraConnectionState.CONNECTED
        state
    }

    fun onUploadFailure(nowMs: Long, isHttpError: Boolean): CameraConnectionState = synchronized(lock) {
        if (disconnectedSinceMs == null) {
            disconnectedSinceMs = nowMs
        }
        if (isHttpError) {
            hasActiveUploadHttpError = true
        }
        evaluateLocked(nowMs)
    }

    fun onHeartbeatSuccess(nowMs: Long): CameraConnectionState = synchronized(lock) {
        if (hasActiveUploadHttpError) {
            evaluateLocked(nowMs)
        } else {
            disconnectedSinceMs = null
            state = CameraConnectionState.CONNECTED
            state
        }
    }

    fun onHeartbeatFailure(nowMs: Long): CameraConnectionState = synchronized(lock) {
        if (disconnectedSinceMs == null) {
            disconnectedSinceMs = nowMs
        }
        evaluateLocked(nowMs)
    }

    fun evaluate(nowMs: Long): CameraConnectionState = synchronized(lock) {
        evaluateLocked(nowMs)
    }

    fun remainingUntilDisconnectMs(nowMs: Long): Long? = synchronized(lock) {
        val since = disconnectedSinceMs ?: return null
        if (state == CameraConnectionState.DISCONNECTED) return null
        (disconnectTimeoutMs - (nowMs - since)).coerceAtLeast(0L)
    }

    private fun evaluateLocked(nowMs: Long): CameraConnectionState {
        val since = disconnectedSinceMs
        state = if (since != null && nowMs - since >= disconnectTimeoutMs) {
            CameraConnectionState.DISCONNECTED
        } else {
            CameraConnectionState.RECONNECTING
        }
        return state
    }
}
