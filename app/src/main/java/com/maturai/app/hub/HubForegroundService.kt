package com.maturai.app.hub

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.maturai.app.MainActivity
import com.maturai.app.data.ConfigStore
import com.maturai.app.util.LoadedTls
import com.maturai.app.util.TlsHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit

data class HubRuntimeState(
    val running: Boolean = false,
    val starting: Boolean = false,
    val scheme: String = "https",
    val port: Int = 8443,
    val localUrl: String = "",
    val publicHint: String = "",
    val yoloLoaded: Boolean = false,
    val error: String = "",
    val camerasOnline: Int = 0,
    val lastDetectMs: Double = 0.0,
    val lastDetectFps: Double = 0.0
)

object HubStateHolder {
    private val _state = MutableStateFlow(HubRuntimeState())
    val state: StateFlow<HubRuntimeState> = _state

    @Volatile var loadedTls: LoadedTls? = null

    fun update(block: (HubRuntimeState) -> HubRuntimeState) {
        _state.value = block(_state.value)
    }

    /** Cliente seguro para o Viewer local falar com 127.0.0.1 mesmo usando cert MagicDNS */
    fun loopbackOkHttpClient(): OkHttpClient {
        val builder = OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.SECONDS) // streaming MJPEG
        val tls = loadedTls
        if (tls != null) {
            builder.sslSocketFactory(tls.loopbackSslContext.socketFactory, tls.loopbackTrustManager)
            builder.hostnameVerifier { host, _ -> host == "127.0.0.1" || host == "localhost" }
        }
        return builder.build()
    }
}

class HubForegroundService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var server: HubServer? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var statsJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }

        createChannel()
        val notif = buildNotification("Iniciando servidor MaturAI...")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceCompat.startForeground(
                this,
                NOTIF_ID,
                notif,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(NOTIF_ID, notif)
        }

        if (server == null) {
            startHub()
        }
        return START_STICKY
    }

    /** Android 15+ (API 35+): encerra com segurança se o tempo limite de dataSync for atingido. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        stopSelf()
    }

    private fun startHub() {
        val cfg = ConfigStore(this).load()
        val scheme = if (cfg.hubUseHttps) "https" else "http"
        val hostHint = cfg.hubTailscaleHost.trim().ifEmpty { "<ip-tailscale>" }

        HubStateHolder.update {
            HubRuntimeState(
                running = false,
                starting = true,
                scheme = scheme,
                port = cfg.hubPort,
                localUrl = "$scheme://127.0.0.1:${cfg.hubPort}",
                publicHint = "$scheme://$hostHint:${cfg.hubPort}"
            )
        }

        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "MaturAI:HubLock").apply {
            setReferenceCounted(false)
            runCatching { acquire() }
        }

        scope.launch {
            try {
                val tls = if (cfg.hubUseHttps) {
                    when {
                        cfg.hubP12Path.isNotBlank() && File(cfg.hubP12Path).exists() ->
                            TlsHelper.loadFromPkcs12(cfg.hubP12Path, cfg.hubP12Password)
                        cfg.hubCertPath.isNotBlank() && cfg.hubKeyPath.isNotBlank() &&
                            File(cfg.hubCertPath).exists() && File(cfg.hubKeyPath).exists() ->
                            TlsHelper.loadFromPem(cfg.hubCertPath, cfg.hubKeyPath)
                        else -> error("HTTPS ativado, mas nenhum certificado (.crt+.key ou .p12) foi importado.")
                    }
                } else null

                HubStateHolder.loadedTls = tls

                val detector = if (cfg.hubModelPath.isNotBlank() && File(cfg.hubModelPath).exists()) {
                    YoloDetector(
                        modelPath = cfg.hubModelPath,
                        labelsPath = cfg.hubLabelsPath,
                        imgSzFallback = cfg.hubImgSz,
                        confThreshold = cfg.hubConf
                    )
                } else null

                val srv = HubServer(
                    port = cfg.hubPort,
                    outputFps = cfg.hubFps,
                    delayMs = cfg.hubDelayMs,
                    detectFps = cfg.hubDetectFps,
                    debug = cfg.hubDebug,
                    detector = detector,
                    sslContext = tls?.serverSslContext
                )
                srv.start()
                server = srv

                HubStateHolder.update {
                    it.copy(
                        starting = false,
                        running = true,
                        yoloLoaded = detector != null,
                        error = ""
                    )
                }
                updateNotification("Ativo em $scheme://0.0.0.0:${cfg.hubPort}")

                statsJob = launch {
                    while (server != null) {
                        val cams = srv.snapshotCameras()
                        val online = cams.filter { it.online }
                        val avgMs = online.map { it.detectMs }.filter { it > 0 }.average().takeIf { !it.isNaN() } ?: 0.0
                        val avgFps = online.map { it.detectFps }.filter { it > 0 }.average().takeIf { !it.isNaN() } ?: 0.0
                        HubStateHolder.update {
                            it.copy(
                                camerasOnline = online.size,
                                lastDetectMs = avgMs,
                                lastDetectFps = avgFps
                            )
                        }
                        delay(1500L)
                    }
                }
            } catch (e: Exception) {
                HubStateHolder.loadedTls = null
                HubStateHolder.update {
                    it.copy(
                        starting = false,
                        running = false,
                        error = e.message ?: "Erro ao iniciar o Hub."
                    )
                }
                updateNotification("Erro no Hub: ${e.message}")
            }
        }
    }

    override fun onDestroy() {
        statsJob?.cancel()
        server?.stop()
        server = null
        HubStateHolder.loadedTls = null
        HubStateHolder.update { it.copy(running = false, starting = false) }
        runCatching { if (wakeLock?.isHeld == true) wakeLock?.release() }
        scope.cancel()
        super.onDestroy()
    }

    private fun createChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val ch = NotificationChannel(CHANNEL_ID, "MaturAI Hub", NotificationManager.IMPORTANCE_LOW)
        nm.createNotificationChannel(ch)
    }

    private fun buildNotification(text: String): Notification {
        val openPi = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        val stopPi = PendingIntent.getService(
            this,
            1,
            Intent(this, HubForegroundService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("MaturAI Servidor (Hub)")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentIntent(openPi)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Parar", stopPi)
            .setOngoing(true)
            .build()
    }

    private fun updateNotification(text: String) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIF_ID, buildNotification(text))
    }

    companion object {
        private const val CHANNEL_ID = "maturai_hub_ch"
        private const val NOTIF_ID = 1001
        private const val ACTION_STOP = "com.maturai.app.STOP_HUB"

        fun start(context: Context) {
            val intent = Intent(context, HubForegroundService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, HubForegroundService::class.java)
            context.stopService(intent)
        }
    }
}
