package com.maturai.app.ui

import android.app.Activity
import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.os.SystemClock
import android.util.Size
import android.view.Surface
import android.view.WindowManager
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2CameraControl
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.CaptureRequestOptions
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.maturai.app.R
import com.maturai.app.data.AppConfig
import com.maturai.app.util.CameraConnectionState
import com.maturai.app.util.CameraConnectionTracker
import com.maturai.app.util.FramePacer
import com.maturai.app.util.TlsHelper
import com.maturai.app.util.YuvEncodeScratch
import com.maturai.app.util.chooseTargetFpsRange
import com.maturai.app.util.encodeImageProxyToJpeg
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private const val MAX_IN_FLIGHT_UPLOADS = 4
private const val HEARTBEAT_CONNECTED_INTERVAL_MS = 10_000L
private const val HEARTBEAT_RECOVERY_INTERVAL_MS = 5_000L
private const val DISCONNECT_TIMEOUT_MS = 30_000L
private val CAM_FPS_LIST = listOf(5, 10, 15, 24, 30)
private val CAM_RES_MAP = linkedMapOf(
    360 to (640 to 360),
    540 to (960 to 540),
    720 to (1280 to 720),
    1080 to (1920 to 1080),
    1440 to (2560 to 1440)
)

internal enum class CameraFacing {
    BACK,
    FRONT,
    EXTERNAL,
    UNKNOWN
}

internal data class CamDevice(
    val id: String,
    val facing: CameraFacing
)

private class CamRuntimeHolder(
    @Volatile var streaming: Boolean = false,
    @Volatile var camId: String = "1",
    @Volatile var streamSession: String = UUID.randomUUID().toString(),
    @Volatile var fps: Int = 5,
    @Volatile var bitrateKbps: Int = 700,
    @Volatile var adaptive: Boolean = true,
    @Volatile var level: Float = 1f,
    @Volatile var goodStreak: Int = 0,
    @Volatile var jpegQuality: Int = 85,
    @Volatile var lastStatsResetMs: Long = 0L,
    val statsLock: Any = Any(),
    var sentFramesWindow: Int = 0,
    var sentBytesWindow: Long = 0L,
    var rttSumWindow: Long = 0L,
    var rttCountWindow: Int = 0,
    var httpErrorsWindow: Int = 0,
    var droppedBusyWindow: Int = 0,
    var lastEncodeMs: Long = 0L
) {
    fun resetWindow(nowMs: Long = SystemClock.elapsedRealtime()) {
        synchronized(statsLock) {
            sentFramesWindow = 0
            sentBytesWindow = 0L
            rttSumWindow = 0L
            rttCountWindow = 0
            httpErrorsWindow = 0
            droppedBusyWindow = 0
            lastEncodeMs = 0L
            lastStatsResetMs = nowMs
        }
    }
}

@OptIn(ExperimentalCamera2Interop::class)
@Composable
fun CameraScreen(
    serverUrl: String,
    initialConfig: AppConfig,
    hasCameraPermission: Boolean,
    allowInsecureTls: Boolean = false,
    onRequestCameraPermission: () -> Unit,
    onSaveConfig: (AppConfig) -> Unit,
    onBack: () -> Unit
) {
    val ctx = LocalContext.current
    val view = LocalView.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var cfg by remember { mutableStateOf(initialConfig) }
    var camIdInput by remember { mutableStateOf(cfg.camId) }
    var showSetup by remember { mutableStateOf(true) }
    var showMenu by remember { mutableStateOf(false) }
    var dimmed by remember { mutableStateOf(false) }
    val connectionTracker = remember { CameraConnectionTracker(DISCONNECT_TIMEOUT_MS) }
    var connectionState by remember { mutableStateOf(CameraConnectionState.RECONNECTING) }
    val lastPublishedState = remember { AtomicReference(CameraConnectionState.RECONNECTING) }
    var statsText by remember { mutableStateOf("") }
    var errorText by remember { mutableStateOf("") }

    var devices by remember { mutableStateOf(listCameraDevices(ctx)) }
    var selectedDeviceId by remember { mutableStateOf(devices.firstOrNull()?.id ?: "") }
    var currentFps by remember { mutableIntStateOf(cfg.camFps) }
    var currentRes by remember { mutableIntStateOf(cfg.camRes) }
    var currentBitrate by remember { mutableFloatStateOf(cfg.camBitrate.toFloat()) }
    var adaptive by remember { mutableStateOf(cfg.camAdaptive) }

    val runtime = remember {
        CamRuntimeHolder(
            camId = cfg.camId,
            fps = cfg.camFps,
            bitrateKbps = cfg.camBitrate,
            adaptive = cfg.camAdaptive
        )
    }

    val httpClient = remember(allowInsecureTls) {
        val builder = OkHttpClient.Builder()
            .connectTimeout(4, TimeUnit.SECONDS)
            .writeTimeout(5, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .connectionPool(ConnectionPool(6, 60, TimeUnit.SECONDS))
            .dispatcher(
                Dispatcher().apply {
                    maxRequests = 16
                    maxRequestsPerHost = 6
                }
            )
        if (allowInsecureTls) TlsHelper.buildInsecureOkHttpClient(builder)
        else builder.build()
    }
    val uploadExecutor = remember { Executors.newFixedThreadPool(MAX_IN_FLIGHT_UPLOADS) }
    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }
    val inFlight = remember { AtomicInteger(0) }
    val frameSeq = remember { AtomicLong(0L) }
    val pacer = remember { FramePacer() }
    val encodeScratch = remember { YuvEncodeScratch() }
    val mainExecutor = remember(ctx) { ContextCompat.getMainExecutor(ctx) }
    var activeCamera by remember { mutableStateOf<Camera?>(null) }
    var activeAnalysis by remember { mutableStateOf<ImageAnalysis?>(null) }
    val orientation = LocalConfiguration.current.orientation
    val previewView = remember {
        PreviewView(ctx).apply {
            // COMPATIBLE garante que o overlay "Escurecer" fique por cima da câmera
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
    }

    val heartbeatClient = remember(httpClient) {
        httpClient.newBuilder()
            .connectTimeout(3, TimeUnit.SECONDS)
            .readTimeout(3, TimeUnit.SECONDS)
            .callTimeout(4, TimeUnit.SECONDS)
            .build()
    }

    fun publishConnectionState(next: CameraConnectionState) {
        if (lastPublishedState.getAndSet(next) != next) {
            mainExecutor.execute { connectionState = connectionTracker.currentState() }
        }
    }

    // Mantém tela acesa (equivalente a navigator.wakeLock)
    DisposableEffect(Unit) {
        val window = (ctx as? Activity)?.window
        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose {
            runtime.streaming = false
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            uploadExecutor.shutdownNow()
            analysisExecutor.shutdownNow()
        }
    }

    // Tela cheia / oculta barras do sistema enquanto estiver escurecida
    DisposableEffect(dimmed, view) {
        val window = (ctx as? Activity)?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        if (dimmed) {
            controller?.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller?.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            controller?.show(WindowInsetsCompat.Type.systemBars())
        }
        onDispose {
            if (dimmed) {
                controller?.show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    LaunchedEffect(hasCameraPermission) {
        if (!hasCameraPermission) onRequestCameraPermission()
    }

    LaunchedEffect(showSetup, serverUrl, allowInsecureTls) {
        if (showSetup) return@LaunchedEffect
        var useStatusFallback = false
        while (isActive) {
            val ok = withContext(Dispatchers.IO) {
                fun ping(path: String): Int? = try {
                    val req = Request.Builder().url("$serverUrl$path").get().build()
                    heartbeatClient.newCall(req).execute().use { res -> res.code }
                } catch (_: Exception) {
                    null
                }

                val primaryPath = if (useStatusFallback) "/api/status" else "/api/health"
                var code = ping(primaryPath)
                if (!useStatusFallback && code == 404) {
                    useStatusFallback = true
                    code = ping("/api/status")
                }
                code != null && code in 200..299
            }

            val nowMs = SystemClock.elapsedRealtime()
            val nextState = if (ok) {
                connectionTracker.onHeartbeatSuccess(nowMs)
            } else {
                connectionTracker.onHeartbeatFailure(nowMs)
            }
            publishConnectionState(nextState)

            when (nextState) {
                CameraConnectionState.CONNECTED -> delay(HEARTBEAT_CONNECTED_INTERVAL_MS)
                CameraConnectionState.DISCONNECTED -> delay(HEARTBEAT_RECOVERY_INTERVAL_MS)
                CameraConnectionState.RECONNECTING -> {
                    val remaining = connectionTracker.remainingUntilDisconnectMs(SystemClock.elapsedRealtime())
                    if (remaining != null && remaining in 1 until HEARTBEAT_RECOVERY_INTERVAL_MS) {
                        delay(remaining)
                        publishConnectionState(connectionTracker.evaluate(SystemClock.elapsedRealtime()))
                        delay(HEARTBEAT_RECOVERY_INTERVAL_MS - remaining)
                    } else {
                        delay(HEARTBEAT_RECOVERY_INTERVAL_MS)
                    }
                }
            }
        }
    }

    LaunchedEffect(selectedDeviceId, currentRes, hasCameraPermission) {
        if (!hasCameraPermission) return@LaunchedEffect
        val future = ProcessCameraProvider.getInstance(ctx)
        future.addListener({
            val provider = future.get()
            val providerDevices = orderCameraDevicesBackFirst(
                provider.availableCameraInfos.mapNotNull { info ->
                    runCatching {
                        val cam2 = Camera2CameraInfo.from(info)
                        CamDevice(
                            id = cam2.cameraId,
                            facing = cam2.getCameraCharacteristic(CameraCharacteristics.LENS_FACING).toCameraFacing()
                        )
                    }.getOrNull()
                }
            )
            if (providerDevices.isNotEmpty() && providerDevices != devices) {
                devices = providerDevices
                if (selectedDeviceId.isNotBlank() && providerDevices.none { it.id == selectedDeviceId }) {
                    selectedDeviceId = providerDevices.first().id
                    return@addListener
                }
            }
            val (w, h) = CAM_RES_MAP[currentRes] ?: (960 to 540)
            val resSelector = ResolutionSelector.Builder()
                .setResolutionStrategy(
                    ResolutionStrategy(
                        Size(w, h),
                        ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER
                    )
                )
                .build()

            val preview = Preview.Builder()
                .setResolutionSelector(resSelector)
                .build()
                .also { it.surfaceProvider = previewView.surfaceProvider }

            val analysis = ImageAnalysis.Builder()
                .setResolutionSelector(resSelector)
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()

            analysis.setAnalyzer(analysisExecutor) { image ->
                var slotAcquired = false
                try {
                    if (!runtime.streaming) return@setAnalyzer
                    val targetFps = max(3, (runtime.fps * runtime.level).roundToInt())
                    val nowNs = SystemClock.elapsedRealtimeNanos()
                    if (!pacer.isDue(nowNs, targetFps)) return@setAnalyzer

                    while (true) {
                        val cur = inFlight.get()
                        if (cur >= MAX_IN_FLIGHT_UPLOADS) {
                            synchronized(runtime.statsLock) { runtime.droppedBusyWindow++ }
                            return@setAnalyzer
                        }
                        if (inFlight.compareAndSet(cur, cur + 1)) {
                            slotAcquired = true
                            break
                        }
                    }
                    pacer.markEmitted(nowNs, targetFps)

                    val encodeStart = SystemClock.elapsedRealtime()
                    val encoded = encodeImageProxyToJpeg(image, runtime.jpegQuality, encodeScratch)
                    val encodeMs = SystemClock.elapsedRealtime() - encodeStart

                    val targetBrKbps = max(250, (runtime.bitrateKbps * runtime.level).roundToInt())
                    val targetBytes = max(4000, (targetBrKbps * 1000 / 8) / targetFps)
                    val ratio = encoded.jpeg.size.toDouble() / targetBytes.toDouble()
                    if (ratio > 1.15) runtime.jpegQuality = max(30, runtime.jpegQuality - 5)
                    else if (ratio < 0.78) runtime.jpegQuality = min(95, runtime.jpegQuality + 3)

                    val seq = frameSeq.incrementAndGet()
                    val session = runtime.streamSession
                    val camIdSnapshot = runtime.camId
                    val frameW = encoded.width
                    val frameH = encoded.height
                    val jpeg = encoded.jpeg
                    val intervalMs = 1000L / targetFps

                    try {
                        uploadExecutor.execute {
                            val sendStart = SystemClock.elapsedRealtime()
                            try {
                                val req = Request.Builder()
                                    .url("$serverUrl/api/upload/$camIdSnapshot")
                                    .addHeader("X-Camera-Width", frameW.toString())
                                    .addHeader("X-Camera-Height", frameH.toString())
                                    .addHeader("X-Frame-Seq", seq.toString())
                                    .addHeader("X-Stream-Session", session)
                                    .post(jpeg.toRequestBody("image/jpeg".toMediaType()))
                                    .build()
                                httpClient.newCall(req).execute().use { res ->
                                    val nowMs = SystemClock.elapsedRealtime()
                                    val rtt = nowMs - sendStart
                                    if (res.isSuccessful) {
                                        publishConnectionState(connectionTracker.onUploadSuccess(nowMs))
                                    } else {
                                        publishConnectionState(connectionTracker.onUploadFailure(nowMs, isHttpError = true))
                                    }
                                    var statsSnapshot: String? = null
                                    synchronized(runtime.statsLock) {
                                        if (res.isSuccessful) {
                                            runtime.sentFramesWindow += 1
                                            runtime.sentBytesWindow += jpeg.size
                                            runtime.rttSumWindow += rtt
                                            runtime.rttCountWindow += 1
                                            runtime.lastEncodeMs = encodeMs
                                        } else {
                                            runtime.httpErrorsWindow += 1
                                        }
                                        val elapsed = max(1L, nowMs - runtime.lastStatsResetMs)
                                        if (elapsed >= 1200L) {
                                            val sent = runtime.sentFramesWindow
                                            val bytes = runtime.sentBytesWindow
                                            val rttAvg = if (runtime.rttCountWindow > 0) {
                                                runtime.rttSumWindow / runtime.rttCountWindow
                                            } else rtt
                                            val errs = runtime.httpErrorsWindow
                                            val drops = runtime.droppedBusyWindow
                                            val encMs = runtime.lastEncodeMs

                                            if (runtime.adaptive) {
                                                if (errs > 2 || rttAvg > 450 || (drops > sent && rttAvg > 250)) {
                                                    runtime.level = max(0.35f, runtime.level * 0.78f)
                                                    runtime.goodStreak = 0
                                                } else if (errs == 0 && rttAvg < 250 && drops <= 1) {
                                                    runtime.goodStreak++
                                                    if (runtime.goodStreak >= 3 && runtime.level < 1f) {
                                                        runtime.level = min(1f, runtime.level + 0.12f)
                                                        runtime.goodStreak = 0
                                                    }
                                                }
                                            }
                                            val lim = when {
                                                encMs > intervalMs * 0.85 -> "cpu"
                                                rttAvg > 350 || drops > max(2, sent / 2) -> "rede"
                                                else -> "nada"
                                            }
                                            val fpsReal = (sent * 1000.0 / elapsed).roundToInt()
                                            val kbpsReal = bytes * 8.0 / elapsed
                                            statsSnapshot = formatCameraStats(
                                                frameW = frameW,
                                                frameH = frameH,
                                                fpsReal = fpsReal,
                                                kbpsReal = kbpsReal,
                                                levelPercent = (runtime.level * 100).roundToInt(),
                                                limiter = lim
                                            )
                                            runtime.sentFramesWindow = 0
                                            runtime.sentBytesWindow = 0L
                                            runtime.rttSumWindow = 0L
                                            runtime.rttCountWindow = 0
                                            runtime.httpErrorsWindow = 0
                                            runtime.droppedBusyWindow = 0
                                            runtime.lastStatsResetMs = nowMs
                                        }
                                    }
                                    statsSnapshot?.let { text ->
                                        mainExecutor.execute { statsText = text }
                                    }
                                }
                            } catch (_: Exception) {
                                synchronized(runtime.statsLock) { runtime.httpErrorsWindow += 1 }
                                publishConnectionState(
                                    connectionTracker.onUploadFailure(
                                        SystemClock.elapsedRealtime(),
                                        isHttpError = false
                                    )
                                )
                            } finally {
                                inFlight.decrementAndGet()
                            }
                        }
                        slotAcquired = false // Ownership transferred to uploadExecutor task
                    } catch (_: RejectedExecutionException) {
                        // Executor shutting down
                    }
                } catch (_: Exception) {
                    // Skip failed frame without breaking analyzer
                } finally {
                    if (slotAcquired) inFlight.decrementAndGet()
                    image.close()
                }
            }

            val selector = if (selectedDeviceId.isNotBlank()) {
                CameraSelector.Builder()
                    .addCameraFilter { infos ->
                        val exact = infos.filter { Camera2CameraInfo.from(it).cameraId == selectedDeviceId }
                        exact.ifEmpty { infos }
                    }
                    .build()
            } else {
                CameraSelector.DEFAULT_BACK_CAMERA
            }

            runCatching {
                provider.unbindAll()
                val boundCamera = provider.bindToLifecycle(lifecycleOwner, selector, preview, analysis)
                activeCamera = boundCamera
                activeAnalysis = analysis
            }.onFailure {
                errorText = "Erro ao abrir câmera: ${it.message}"
            }
        }, ContextCompat.getMainExecutor(ctx))
    }

    LaunchedEffect(activeCamera, currentFps) {
        val cam = activeCamera ?: return@LaunchedEffect
        runCatching {
            val ranges = Camera2CameraInfo.from(cam.cameraInfo)
                .getCameraCharacteristic(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
            val chosen = chooseTargetFpsRange(ranges, currentFps) ?: return@runCatching
            Camera2CameraControl.from(cam.cameraControl).setCaptureRequestOptions(
                CaptureRequestOptions.Builder()
                    .setCaptureRequestOption(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, chosen)
                    .build()
            )
        }
    }

    LaunchedEffect(activeAnalysis, orientation) {
        val analysis = activeAnalysis ?: return@LaunchedEffect
        analysis.targetRotation = view.display?.rotation ?: Surface.ROTATION_0
    }

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())

        // Topo (Voltar + estatísticas centralizadas + pill de status)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .systemBarsPadding()
                .padding(horizontal = 16.dp, vertical = 14.dp)
                .align(Alignment.TopCenter),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            CameraBackButton(onClick = onBack)
            Box(
                modifier = Modifier.weight(1f),
                contentAlignment = Alignment.Center
            ) {
                if (statsText.isNotBlank()) {
                    Surface(
                        color = MaturControlBg,
                        shape = RoundedCornerShape(20.dp),
                        border = BorderStroke(1.dp, MaturBorder)
                    ) {
                        Text(
                            statsText,
                            color = MaturText,
                            fontSize = 11.sp,
                            lineHeight = 13.sp,
                            textAlign = TextAlign.Center,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }
            }
            CameraStatusPill(
                camId = cfg.camId,
                connectionState = connectionState
            )
        }

        // Controles inferiores (trocar câmera, qualidade, escurecer)
        val isLightTheme = MaterialTheme.colorScheme.background.luminance() > 0.5f
        val camBtnColors = ButtonDefaults.outlinedButtonColors(
            containerColor = MaturControlBg,
            contentColor = MaturText
        )
        val camBtnBorder = BorderStroke(1.dp, MaturBorder)
        val compactIconPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp)
        val switchButton: @Composable (Modifier) -> Unit = { slotModifier ->
            OutlinedButton(
                onClick = { selectedDeviceId = nextCameraDeviceId(devices, selectedDeviceId) },
                colors = camBtnColors,
                border = camBtnBorder,
                contentPadding = compactIconPadding,
                modifier = slotModifier.width(56.dp).height(40.dp)
            ) {
                Image(
                    painter = painterResource(
                        if (isLightTheme) R.drawable.ic_switch_camera_black else R.drawable.ic_switch_camera_white
                    ),
                    contentDescription = "Trocar câmera",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.size(22.dp)
                )
            }
        }
        val qualityButton: @Composable (Modifier) -> Unit = { slotModifier ->
            OutlinedButton(
                onClick = { showMenu = !showMenu },
                colors = if (showMenu) {
                    ButtonDefaults.outlinedButtonColors(
                        containerColor = MaturGreen.copy(alpha = 0.70f),
                        contentColor = MaturOnPrimary
                    )
                } else camBtnColors,
                border = if (showMenu) BorderStroke(1.dp, MaturGreen) else camBtnBorder,
                contentPadding = compactIconPadding,
                modifier = slotModifier.width(56.dp).height(40.dp)
            ) {
                Image(
                    painter = painterResource(
                        if (isLightTheme) R.drawable.ic_quality_black else R.drawable.ic_quality_white
                    ),
                    contentDescription = "Qualidade",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.size(22.dp)
                )
            }
        }
        val dimButton: @Composable (Modifier) -> Unit = { slotModifier ->
            OutlinedButton(
                onClick = {
                    showMenu = false
                    dimmed = true
                },
                colors = camBtnColors,
                border = camBtnBorder,
                contentPadding = compactIconPadding,
                modifier = slotModifier.width(56.dp).height(40.dp)
            ) {
                Image(
                    painter = painterResource(
                        if (isLightTheme) R.drawable.ic_battery_plus_black else R.drawable.ic_battery_plus_white
                    ),
                    contentDescription = "Escurecer",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.size(width = 26.dp, height = 18.dp)
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .systemBarsPadding()
                .padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalAlignment = Alignment.CenterVertically
        ) {
            switchButton(Modifier)
            qualityButton(Modifier)
            dimButton(Modifier)
        }

        // Menu Qualidade
        if (showMenu) {
            Surface(
                color = MaturMenuBg,
                shape = RoundedCornerShape(22.dp),
                border = BorderStroke(1.dp, MaturCardBorder),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .systemBarsPadding()
                    .padding(start = 16.dp, end = 16.dp, bottom = 68.dp)
                    .widthIn(max = 360.dp)
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Perfil máximo da transmissão", fontWeight = FontWeight.Bold, color = MaturText)
                    Text("FPS alvo: $currentFps FPS", color = MaturMuted, fontSize = 12.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        CAM_FPS_LIST.forEach { f ->
                            SelectChip("$f", currentFps == f) {
                                currentFps = f
                                runtime.fps = f
                                runtime.level = 1f
                                runtime.goodStreak = 0
                                pacer.reset()
                                runtime.resetWindow()
                                cfg = cfg.copy(camFps = f)
                                onSaveConfig(cfg)
                            }
                        }
                    }
                    Text("Resolução: ${currentRes}p", color = MaturMuted, fontSize = 12.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        CAM_RES_MAP.keys.forEach { r ->
                            SelectChip("${r}p", currentRes == r) {
                                currentRes = r
                                runtime.level = 1f
                                runtime.goodStreak = 0
                                pacer.reset()
                                runtime.resetWindow()
                                cfg = cfg.copy(camRes = r)
                                onSaveConfig(cfg)
                            }
                        }
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            "Bitrate máximo: ${formatBitrate(currentBitrate.roundToInt())}",
                            color = MaturMuted,
                            fontSize = 12.sp
                        )
                        Slider(
                            value = currentBitrate,
                            onValueChange = { currentBitrate = it },
                            onValueChangeFinished = {
                                val br = (currentBitrate / 100f).roundToInt() * 100
                                runtime.bitrateKbps = br
                                runtime.level = 1f
                                runtime.goodStreak = 0
                                pacer.reset()
                                runtime.resetWindow()
                                cfg = cfg.copy(camBitrate = br)
                                onSaveConfig(cfg)
                            },
                            valueRange = 300f..8000f,
                            colors = maturSliderColors()
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("300 Kbps", color = MaturMuted, fontSize = 11.sp)
                            Text("8 Mbps", color = MaturMuted, fontSize = 11.sp)
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Estabilização automática", color = MaturText, fontSize = 13.sp)
                        Switch(checked = adaptive, onCheckedChange = {
                            adaptive = it
                            runtime.adaptive = it
                            runtime.level = 1f
                            cfg = cfg.copy(camAdaptive = it)
                            onSaveConfig(cfg)
                        })
                    }
                    Text(
                        "Reduz bitrate e FPS somente quando detectar perdas ou RTT alto e volta gradualmente até o perfil escolhido.",
                        fontSize = 11.sp,
                        color = MaturMuted
                    )
                }
            }
        }

        // Setup inicial da câmera (ID + Transmitir)
        if (showSetup) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaturSetupOverlayBg)
                    .padding(24.dp),
                contentAlignment = Alignment.Center
            ) {
                Surface(
                    color = MaturCard,
                    shape = RoundedCornerShape(22.dp),
                    border = BorderStroke(1.dp, MaturCardBorder),
                    modifier = Modifier.widthIn(max = 420.dp)
                ) {
                    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("Câmera MaturAI", fontSize = 22.sp, fontWeight = FontWeight.Black, color = MaturText)
                        Text("Destino: $serverUrl", fontSize = 12.sp, color = MaturMuted)
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(
                                value = camIdInput,
                                onValueChange = { camIdInput = it; errorText = "" },
                                label = { Text("ID da câmera") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            Button(
                                onClick = {
                                    val clean = camIdInput.trim()
                                    if (!Regex("^[A-Za-z0-9_-]{1,32}$").matches(clean)) {
                                        errorText = "ID inválido (use letras, números, - ou _)."
                                        return@Button
                                    }
                                    if (!hasCameraPermission) {
                                        errorText = "Conceda permissão de câmera primeiro."
                                        onRequestCameraPermission()
                                        return@Button
                                    }
                                    runtime.camId = clean
                                    runtime.streamSession = UUID.randomUUID().toString()
                                    runtime.level = 1f
                                    runtime.goodStreak = 0
                                    frameSeq.set(0L)
                                    pacer.reset()
                                    runtime.resetWindow()
                                    runtime.streaming = true
                                    cfg = cfg.copy(camId = clean)
                                    onSaveConfig(cfg)
                                    publishConnectionState(
                                        connectionTracker.resetForStreaming(SystemClock.elapsedRealtime())
                                    )
                                    showSetup = false
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = MaturGreen, contentColor = MaturOnPrimary)
                            ) {
                                Text("Transmitir", fontWeight = FontWeight.Bold)
                            }
                        }
                        if (errorText.isNotBlank()) Text(errorText, color = MaturDanger, fontSize = 12.sp)
                    }
                }
            }
        }

        // Overlay "Escurecer" (equivalente a brightness(.02))
        if (dimmed) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xFA000000))
                    .clickable(
                        indication = null,
                        interactionSource = remember { MutableInteractionSource() }
                    ) { dimmed = false },
                contentAlignment = Alignment.Center
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = cfg.camId,
                        color = Color(0x33FFFFFF),
                        fontSize = if (cfg.camId.length <= 3) 120.sp else 56.sp,
                        fontWeight = FontWeight.Black,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "Toque para clarear",
                        color = Color(0x33FFFFFF),
                        fontSize = 12.sp,
                        textAlign = TextAlign.Center
                    )
                    if (statsText.isNotBlank()) {
                        Text(
                            text = statsText,
                            color = Color(0x33FFFFFF),
                            fontSize = 11.sp,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun CameraBackButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isLightTheme = MaterialTheme.colorScheme.background.luminance() > 0.5f
    OutlinedButton(
        onClick = onClick,
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = MaturControlBg,
            contentColor = MaturText
        ),
        border = BorderStroke(1.dp, MaturBorder),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
        modifier = modifier.width(56.dp).height(40.dp)
    ) {
        Image(
            painter = painterResource(
                if (isLightTheme) R.drawable.ic_back_black else R.drawable.ic_back_white
            ),
            contentDescription = "Voltar",
            contentScale = ContentScale.Fit,
            modifier = Modifier.size(20.dp)
        )
    }
}

@Composable
internal fun CameraStatusPill(
    camId: String,
    connectionState: CameraConnectionState,
    modifier: Modifier = Modifier
) {
    val isLightTheme = MaterialTheme.colorScheme.background.luminance() > 0.5f
    val iconTint = if (isLightTheme) Color.Black else Color.White
    val dotColor = when (connectionState) {
        CameraConnectionState.CONNECTED -> MaturStatusConnected
        CameraConnectionState.RECONNECTING -> MaturStatusWarning
        CameraConnectionState.DISCONNECTED -> MaturStatusDisconnected
    }
    val statusLabel = when (connectionState) {
        CameraConnectionState.CONNECTED -> "conectada"
        CameraConnectionState.RECONNECTING -> "reconectando"
        CameraConnectionState.DISCONNECTED -> "desconectada"
    }
    val iconRes = CamIcons.forCameraIdOrNull(camId)

    Surface(
        color = MaturPillBg,
        shape = RoundedCornerShape(20.dp),
        border = BorderStroke(1.dp, MaturBorder),
        modifier = modifier.height(40.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(9.dp)
                    .background(dotColor, CircleShape)
            )
            if (iconRes != null) {
                Icon(
                    painter = painterResource(iconRes),
                    contentDescription = "Câmera $camId $statusLabel",
                    tint = iconTint,
                    modifier = Modifier.size(26.dp)
                )
            } else {
                Text(
                    text = camId,
                    color = iconTint,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 96.dp)
                )
            }
        }
    }
}

@Composable
private fun SelectChip(label: String, active: Boolean, onClick: () -> Unit) {
    Surface(
        color = if (active) MaturGreen else MaturCard,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, if (active) MaturGreen else MaturBorder),
        modifier = Modifier.clickable(onClick = onClick)
    ) {
        Text(
            label,
            color = if (active) MaturOnPrimary else MaturText,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
        )
    }
}

private fun Int?.toCameraFacing(): CameraFacing = when (this) {
    CameraCharacteristics.LENS_FACING_BACK -> CameraFacing.BACK
    CameraCharacteristics.LENS_FACING_FRONT -> CameraFacing.FRONT
    CameraCharacteristics.LENS_FACING_EXTERNAL -> CameraFacing.EXTERNAL
    else -> CameraFacing.UNKNOWN
}

internal fun orderCameraDevicesBackFirst(devices: List<CamDevice>): List<CamDevice> =
    devices.sortedBy { it.facing.ordinal }

internal fun nextCameraDeviceId(devices: List<CamDevice>, currentId: String): String {
    if (devices.isEmpty()) return currentId
    val idx = devices.indexOfFirst { it.id == currentId }
    return devices[(idx + 1) % devices.size].id
}

internal fun formatCameraStats(
    frameW: Int,
    frameH: Int,
    fpsReal: Int,
    kbpsReal: Double,
    levelPercent: Int,
    limiter: String
): String {
    val mbps = max(0.0, kbpsReal) / 1000.0
    val rateText = String.format(PtBrLocale, "%.1f M/s", mbps)
    return "${frameW}×${frameH} · $fpsReal fps · $rateText · ${levelPercent}% · lim:$limiter"
}

private fun formatBitrate(kbps: Int): String =
    if (kbps >= 1000) String.format(PtBrLocale, "%.1f Mbps", kbps / 1000.0) else "$kbps Kbps"

private fun listCameraDevices(context: Context): List<CamDevice> {
    val cm = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
    return runCatching {
        val raw = cm.cameraIdList.map { id ->
            val facing = runCatching {
                cm.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING)
            }.getOrNull().toCameraFacing()
            CamDevice(id = id, facing = facing)
        }
        orderCameraDevicesBackFirst(raw)
    }.getOrDefault(emptyList())
}
