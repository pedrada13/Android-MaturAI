package com.maturai.app.data

data class AppConfig(
    // Conexão a servidor externo (MagicDNS Tailscale ou domínio/IP:porta)
    val serverAddress: String = "",
    val serverPort: String = "8443",

    // Configurações do Hub (equivalente aos argumentos do hub_2.py)
    val hubUseHttps: Boolean = true,
    val hubPort: Int = 8443,
    val hubFps: Int = 5,
    val hubDelayMs: Int = 180,
    val hubDetectFps: Int = 5,
    val hubImgSz: Int = 640,
    val hubConf: Float = 0.35f,
    val hubDebug: Boolean = false,
    val hubModelPath: String = "",
    val hubModelUrl: String = "",
    val hubLabelsPath: String = "",
    val hubCertPath: String = "",
    val hubKeyPath: String = "",
    val hubP12Path: String = "",
    val hubP12Password: String = "",
    val hubTailscaleHost: String = "",

    // Configurações da Câmera (equivalente ao localStorage do camera_2.html)
    val camId: String = "1",
    val camFps: Int = 5,
    val camRes: Int = 540,
    val camBitrate: Int = 700,
    val camAdaptive: Boolean = true,

    // Configurações do Viewer (equivalente ao localStorage do viewer_2.html)
    val viewerMode: String = "mjpeg", // "mjpeg" ou "snapshot"
    val viewerFps: Int = 5,
    val viewerBitrate: Int = 700,
    val viewerLastCam: String = "",

    // Tema visual (false = Menta claro, true = Escuro do HTML)
    val darkTheme: Boolean = false
)

object ServerUrlHelper {
    fun buildUrl(rawAddress: String, rawPort: String): String {
        val trimmed = rawAddress.trim().trimEnd('/')
        if (trimmed.isEmpty()) return ""

        val hasScheme = trimmed.startsWith("http://", true) || trimmed.startsWith("https://", true)
        val withScheme = if (hasScheme) trimmed else "https://$trimmed"

        val schemeEnd = withScheme.indexOf("://") + 3
        val authorityAndPath = withScheme.substring(schemeEnd)
        val slashIdx = authorityAndPath.indexOf('/')
        val authority = if (slashIdx >= 0) authorityAndPath.substring(0, slashIdx) else authorityAndPath
        val path = if (slashIdx >= 0) authorityAndPath.substring(slashIdx) else ""

        // Se o endereço já contém porta (ex: host:8443 ou [::1]:8443), mantém ela
        val hasPort = Regex(":\\d+$").containsMatchIn(authority)
        val portClean = rawPort.trim().filter { it.isDigit() }
        val finalAuthority = if (!hasPort && portClean.isNotEmpty()) "$authority:$portClean" else authority

        return withScheme.substring(0, schemeEnd) + finalAuthority + path.trimEnd('/')
    }
}
