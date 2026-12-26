package com.maturai.app.util

import android.app.ActivityManager
import android.content.Context
import android.os.Debug
import android.os.Process
import android.os.SystemClock

data class AppMetrics(
    val cpuPercent: Double = 0.0,
    val appRamMb: Double = 0.0,
    val deviceAvailRamMb: Double = 0.0,
    val deviceTotalRamMb: Double = 0.0
)

class AppMetricsMonitor(context: Context) {
    private val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
    private val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
    private var lastWallMs = SystemClock.elapsedRealtime()
    private var lastCpuMs = Process.getElapsedCpuTime()

    fun sample(): AppMetrics {
        val nowWall = SystemClock.elapsedRealtime()
        val nowCpu = Process.getElapsedCpuTime()
        val dWall = nowWall - lastWallMs
        val dCpu = nowCpu - lastCpuMs
        lastWallMs = nowWall
        lastCpuMs = nowCpu

        val cpuPct = if (dWall > 0) {
            ((dCpu.toDouble() / dWall) / cores * 100.0).coerceIn(0.0, 100.0)
        } else 0.0

        val memInfo = Debug.MemoryInfo()
        Debug.getMemoryInfo(memInfo)
        val appRamMb = memInfo.totalPss / 1024.0 // Inclui Kotlin + C++ (ONNX Runtime)

        val sys = ActivityManager.MemoryInfo()
        am.getMemoryInfo(sys)

        return AppMetrics(
            cpuPercent = cpuPct,
            appRamMb = appRamMb,
            deviceAvailRamMb = sys.availMem / (1024.0 * 1024.0),
            deviceTotalRamMb = sys.totalMem / (1024.0 * 1024.0)
        )
    }
}
