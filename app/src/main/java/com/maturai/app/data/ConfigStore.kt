package com.maturai.app.data

import android.content.Context
import android.net.Uri
import java.io.File

class ConfigStore(private val context: Context) {
    private val prefs = context.getSharedPreferences("maturai_cfg", Context.MODE_PRIVATE)

    fun load(): AppConfig = AppConfig(
        serverAddress = prefs.getString("serverAddress", "") ?: "",
        serverPort = prefs.getString("serverPort", "8443") ?: "8443",
        hubUseHttps = prefs.getBoolean("hubUseHttps", true),
        hubPort = prefs.getInt("hubPort", 8443),
        hubFps = prefs.getInt("hubFps", 5),
        hubDelayMs = prefs.getInt("hubDelayMs", 180),
        hubDetectFps = prefs.getInt("hubDetectFps", 5),
        hubImgSz = prefs.getInt("hubImgSz", 640),
        hubConf = prefs.getFloat("hubConf", 0.35f),
        hubDebug = prefs.getBoolean("hubDebug", false),
        hubModelPath = prefs.getString("hubModelPath", "") ?: "",
        hubModelUrl = prefs.getString("hubModelUrl", "") ?: "",
        hubLabelsPath = prefs.getString("hubLabelsPath", "") ?: "",
        hubCertPath = prefs.getString("hubCertPath", "") ?: "",
        hubKeyPath = prefs.getString("hubKeyPath", "") ?: "",
        hubP12Path = prefs.getString("hubP12Path", "") ?: "",
        hubP12Password = prefs.getString("hubP12Password", "") ?: "",
        hubTailscaleHost = prefs.getString("hubTailscaleHost", "") ?: "",
        camId = prefs.getString("camId", "1") ?: "1",
        camFps = prefs.getInt("camFps", 5),
        camRes = prefs.getInt("camRes", 540),
        camBitrate = prefs.getInt("camBitrate", 700),
        camAdaptive = prefs.getBoolean("camAdaptive", true),
        viewerMode = prefs.getString("viewerMode", "mjpeg") ?: "mjpeg",
        viewerFps = prefs.getInt("viewerFps", 5),
        viewerBitrate = prefs.getInt("viewerBitrate", 700),
        viewerLastCam = prefs.getString("viewerLastCam", "") ?: "",
        darkTheme = prefs.getBoolean("darkTheme", false)
    )

    fun save(c: AppConfig) {
        prefs.edit()
            .putString("serverAddress", c.serverAddress)
            .putString("serverPort", c.serverPort)
            .putBoolean("hubUseHttps", c.hubUseHttps)
            .putInt("hubPort", c.hubPort)
            .putInt("hubFps", c.hubFps)
            .putInt("hubDelayMs", c.hubDelayMs)
            .putInt("hubDetectFps", c.hubDetectFps)
            .putInt("hubImgSz", c.hubImgSz)
            .putFloat("hubConf", c.hubConf)
            .putBoolean("hubDebug", c.hubDebug)
            .putString("hubModelPath", c.hubModelPath)
            .putString("hubModelUrl", c.hubModelUrl)
            .putString("hubLabelsPath", c.hubLabelsPath)
            .putString("hubCertPath", c.hubCertPath)
            .putString("hubKeyPath", c.hubKeyPath)
            .putString("hubP12Path", c.hubP12Path)
            .putString("hubP12Password", c.hubP12Password)
            .putString("hubTailscaleHost", c.hubTailscaleHost)
            .putString("camId", c.camId)
            .putInt("camFps", c.camFps)
            .putInt("camRes", c.camRes)
            .putInt("camBitrate", c.camBitrate)
            .putBoolean("camAdaptive", c.camAdaptive)
            .putString("viewerMode", c.viewerMode)
            .putInt("viewerFps", c.viewerFps)
            .putInt("viewerBitrate", c.viewerBitrate)
            .putString("viewerLastCam", c.viewerLastCam)
            .putBoolean("darkTheme", c.darkTheme)
            .apply()
    }

    fun assetsDir(): File = File(context.filesDir, "maturai_assets").apply { mkdirs() }

    /** Copia arquivo selecionado pelo usuário (modelo/labels/cert/key) para pasta interna do app. */
    fun importUri(uri: Uri, targetName: String): String {
        val dst = File(assetsDir(), targetName)
        context.contentResolver.openInputStream(uri)?.use { input ->
            dst.outputStream().use { output -> input.copyTo(output) }
        } ?: error("Não foi possível ler o arquivo selecionado.")
        return dst.absolutePath
    }
}
