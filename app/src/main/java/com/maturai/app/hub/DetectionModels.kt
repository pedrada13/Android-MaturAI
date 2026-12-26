package com.maturai.app.hub

data class Detection(
    val x1: Float,
    val y1: Float,
    val x2: Float,
    val y2: Float,
    val confidence: Float,
    val classId: Int,
    val label: String
)

data class FrameItem(
    val atMs: Long,
    val width: Int,
    val height: Int,
    val jpegBytes: ByteArray
)

data class CameraStatusItem(
    val id: String,
    val online: Boolean,
    val width: Int,
    val height: Int,
    val detectMs: Double,
    val detectFps: Double,
    val detectionsCount: Int
)
