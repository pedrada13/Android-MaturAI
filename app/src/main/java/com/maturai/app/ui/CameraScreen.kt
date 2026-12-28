package com.maturai.app.ui

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Matrix
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.SystemClock
import android.util.Size
import android.view.WindowManager
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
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
import com.maturai.app.data.AppConfig
import com.maturai.app.util.TlsHelper
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayOutputStream
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private val CAM_FPS_LIST = listOf(5, 10, 15, 24, 30)
private val CAM_RES_MAP = linkedMapOf(
    360 to (640 to 360),
    540 to (960 to 540),
    720 to (1280 to 720),
    1080 to (1920 to 1080),
    1440 to (2560 to 1440)
)

private data class CamDevice(val id: String, val label: String)

private class CamRuntimeHolder(
    @Volatile var streaming: Boolean = false,
    @Volatile var camId: String = "1",
    @Volatile var fps: Int = 5,
    @Volatile var bitrateKbps: Int = 700,
    @Volatile var adaptive: Boolean = true,
    @Volatile var level: Float = 1f,
    @Volatile var goodStreak: Int = 0,
    @Volatile var lossCount: Int = 0,
    @Volatile var jpegQuality: Int = 85,
    @Volatile var lastSentMs: Long = 0L,
    @Volatile var lastStatsResetMs: Long = 0L,
    @Volatile var sentFramesWindow: Int = 0,
    @Volatile var sentBytesWindow: Long = 0L
)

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
    val isPortrait = LocalConfiguration.current.orientation == Configuration.ORIENTATION_PORTRAIT
    val lifecycleOwner = LocalLifecycleOwner.current

    var cfg by remember { mutableStateOf(initialConfig) }
    var camIdInput by remember { mutableStateOf(cfg.camId) }
    var showSetup by remember { mutableStateOf(true) }
    var showMenu by remember { mutableStateOf(false) }
    var showDeviceMenu by remember { mutableStateOf(false) }
    var dimmed by remember { mutableStateOf(false) }
    var stateText by remember { mutableStateOf("desconectada") }
    var statsText by remember { mutableStateOf("") }
    var errorText by remember { mutableStateOf("") }

    val devices = remember { listCameraDevices(ctx) }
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
        if (allowInsecureTls) TlsHelper.buildInsecureOkHttpClient(builder)
        else builder.build()
    }
    val uploadExecutor = remember { Executors.newSingleThreadExecutor() }
    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }
    val uploading = remember { AtomicBoolean(false) }
    val previewView = remember {
        PreviewView(ctx).apply {
            // COMPATIBLE garante que o overlay "Escurecer" fique por cima da câmera
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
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

    LaunchedEffect(selectedDeviceId, currentRes, hasCameraPermission) {
        if (!hasCameraPermission) return@LaunchedEffect
        val future = ProcessCameraProvider.getInstance(ctx)
        future.addListener({
            val provider = future.get()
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
                try {
                    if (!runtime.streaming) return@setAnalyzer
                    val now = SystemClock.elapsedRealtime()
                    val targetFps = max(3, (runtime.fps * runtime.level).roundToInt())
                    val intervalMs = 1000L / targetFps
                    if (now - runtime.lastSentMs < intervalMs) return@setAnalyzer

                    if (!uploading.compareAndSet(false, true)) {
                        runtime.lossCount++
                        return@setAnalyzer
                    }
                    runtime.lastSentMs = now

                    val encodeStart = SystemClock.elapsedRealtime()
                    var bmp = image.toBitmap()
                    val rot = image.imageInfo.rotationDegrees
                    if (rot != 0) {
                        val m = Matrix().apply { postRotate(rot.toFloat()) }
                        val rotated = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
                        bmp.recycle()
                        bmp = rotated
                    }
                    val frameW = bmp.width
                    val frameH = bmp.height
                    val targetBrKbps = max(250, (runtime.bitrateKbps * runtime.level).roundToInt())
                    val targetBytes = max(4000, (targetBrKbps * 1000 / 8) / targetFps)
                    val baos = ByteArrayOutputStream()
                    bmp.compress(Bitmap.CompressFormat.JPEG, runtime.jpegQuality, baos)
                    bmp.recycle()
                    val jpeg = baos.toByteArray()
                    val encodeMs = SystemClock.elapsedRealtime() - encodeStart

                    val ratio = jpeg.size.toDouble() / targetBytes.toDouble()
                    if (ratio > 1.15) runtime.jpegQuality = max(30, runtime.jpegQuality - 5)
                    else if (ratio < 0.78) runtime.jpegQuality = min(95, runtime.jpegQuality + 3)

                    uploadExecutor.execute {
                        val sendStart = SystemClock.elapsedRealtime()
                        try {
                            val req = Request.Builder()
                                .url("$serverUrl/api/upload/${runtime.camId}")
                                .addHeader("X-Camera-Width", frameW.toString())
                                .addHeader("X-Camera-Height", frameH.toString())
                                .post(jpeg.toRequestBody("image/jpeg".toMediaType()))
                                .build()
                            httpClient.newCall(req).execute().use { res ->
                                val rtt = SystemClock.elapsedRealtime() - sendStart
                                if (res.isSuccessful) {
                                    stateText = "conectada · cam ${runtime.camId}"
                                    runtime.sentFramesWindow += 1
                                    runtime.sentBytesWindow += jpeg.size
                                    if (runtime.adaptive) {
                                        if (runtime.lossCount > 2 || rtt > 350) {
                                            runtime.level = max(0.35f, runtime.level * 0.78f)
                                            runtime.goodStreak = 0
                                            runtime.lossCount = 0
                                        } else if (rtt < 180) {
                                            runtime.goodStreak++
                                            if (runtime.goodStreak >= 4 && runtime.level < 1f) {
                                                runtime.level = min(1f, runtime.level + 0.1f)
                                                runtime.goodStreak = 0
                                            }
                                        }
                                    }
                                    val lim = when {
                                        encodeMs > intervalMs * 0.85 -> "cpu"
                                        rtt > 350 -> "bandwidth"
                                        else -> "none"
                                    }
                                    val elapsed = max(1L, SystemClock.elapsedRealtime() - runtime.lastStatsResetMs)
                                    if (elapsed >= 1200L) {
                                        val fpsReal = (runtime.sentFramesWindow * 1000.0 / elapsed).roundToInt()
                                        val kbpsReal = (runtime.sentBytesWindow * 8.0 / elapsed).roundToInt()
                                        statsText = "${frameW}×${frameH} · $fpsReal fps · $kbpsReal Kbps · RTT $rtt ms · ${(runtime.level * 100).roundToInt()}% · lim:$lim"
                                        runtime.sentFramesWindow = 0
                                        runtime.sentBytesWindow = 0
                                        runtime.lastStatsResetMs = SystemClock.elapsedRealtime()
                                    }
                                } else {
                                    runtime.lossCount++
                                    stateText = "HTTP ${res.code} · reconectando"
                                }
                            }
                        } catch (_: Exception) {
                            runtime.lossCount++
                            stateText = "reconectando..."
                        } finally {
                            uploading.set(false)
                        }
                    }
                } catch (_: Exception) {
                    uploading.set(false)
                } finally {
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
                provider.bindToLifecycle(lifecycleOwner, selector, preview, analysis)
            }.onFailure {
                errorText = "Erro ao abrir câmera: ${it.message}"
            }
        }, ContextCompat.getMainExecutor(ctx))
    }

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())

        // Topo (brand + pill de status)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .systemBarsPadding()
                .padding(horizontal = 16.dp, vertical = 14.dp)
                .align(Alignment.TopCenter),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(
                    onClick = onBack,
                    colors = ButtonDefaults.outlinedButtonColors(containerColor = Color(0xE8F8F7F2), contentColor = MaturText),
                    border = BorderStroke(1.dp, MaturBorder)
                ) { Text("Voltar", color = MaturText, fontSize = 12.sp) }
                Surface(color = Color(0xD9F8F7F2), shape = RoundedCornerShape(10.dp)) {
                    Text(
                        "MaturAI",
                        fontWeight = FontWeight.Black,
                        color = MaturText,
                        fontSize = 16.sp,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }
            Surface(color = Color(0xE8DFF3EA), shape = RoundedCornerShape(14.dp), border = BorderStroke(1.dp, MaturBorder)) {
                Text(
                    stateText,
                    color = if (stateText.startsWith("conectada")) MaturGreen else MaturText,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                )
            }
        }

        // Controles inferiores (equivalente à barra .bottom do camera.html)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .systemBarsPadding()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (statsText.isNotBlank()) {
                Surface(color = Color(0xD9F8F7F2), shape = RoundedCornerShape(8.dp)) {
                    Text(
                        statsText,
                        color = MaturText,
                        fontSize = 11.sp,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }
            val buttonModifier: (Modifier) -> Modifier = { base ->
                if (isPortrait) base.fillMaxWidth() else base
            }
            val camBtnColors = ButtonDefaults.outlinedButtonColors(
                containerColor = Color(0xE8F8F7F2),
                contentColor = MaturText
            )
            val camBtnBorder = BorderStroke(1.dp, MaturBorder)
            val deviceButton: @Composable (Modifier) -> Unit = { slotModifier ->
                Box(modifier = slotModifier) {
                    OutlinedButton(
                        onClick = { showDeviceMenu = true },
                        colors = camBtnColors,
                        border = camBtnBorder,
                        modifier = buttonModifier(Modifier)
                    ) {
                        Text(
                            devices.firstOrNull { it.id == selectedDeviceId }?.label ?: "Lente",
                            color = MaturText,
                            fontSize = 12.sp,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    DropdownMenu(expanded = showDeviceMenu, onDismissRequest = { showDeviceMenu = false }) {
                        devices.forEach { d ->
                            DropdownMenuItem(
                                text = { Text(d.label) },
                                onClick = {
                                    selectedDeviceId = d.id
                                    showDeviceMenu = false
                                }
                            )
                        }
                    }
                }
            }
            val switchButton: @Composable (Modifier) -> Unit = { slotModifier ->
                OutlinedButton(
                    onClick = {
                        if (devices.isNotEmpty()) {
                            val idx = devices.indexOfFirst { it.id == selectedDeviceId }
                            selectedDeviceId = devices[(idx + 1) % devices.size].id
                        }
                    },
                    colors = camBtnColors,
                    border = camBtnBorder,
                    modifier = slotModifier
                ) {
                    Text(
                        "Trocar",
                        color = MaturText,
                        fontSize = 12.sp,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            val qualityButton: @Composable (Modifier) -> Unit = { slotModifier ->
                OutlinedButton(
                    onClick = { showMenu = !showMenu },
                    colors = if (showMenu) {
                        ButtonDefaults.outlinedButtonColors(
                            containerColor = MaturGreen,
                            contentColor = MaturOnPrimary
                        )
                    } else camBtnColors,
                    border = if (showMenu) BorderStroke(1.dp, MaturGreen) else camBtnBorder,
                    modifier = slotModifier
                ) {
                    Text(
                        "Qualidade",
                        color = if (showMenu) MaturOnPrimary else MaturText,
                        fontSize = 12.sp,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            val dimButton: @Composable (Modifier) -> Unit = { slotModifier ->
                OutlinedButton(
                    onClick = {
                        showMenu = false
                        showDeviceMenu = false
                        dimmed = true
                    },
                    colors = camBtnColors,
                    border = camBtnBorder,
                    modifier = slotModifier
                ) {
                    Text(
                        "Escurecer",
                        color = MaturText,
                        fontSize = 12.sp,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (isPortrait) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        deviceButton(Modifier.weight(1f))
                        switchButton(Modifier.weight(1f))
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        qualityButton(Modifier.weight(1f))
                        dimButton(Modifier.weight(1f))
                    }
                }
            } else {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    deviceButton(Modifier)
                    switchButton(Modifier)
                    qualityButton(Modifier)
                    dimButton(Modifier)
                }
            }
        }

        // Menu Qualidade
        if (showMenu) {
            Surface(
                color = Color(0xF5F8F7F2),
                shape = RoundedCornerShape(22.dp),
                border = BorderStroke(1.dp, MaturBorder),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .systemBarsPadding()
                    .padding(start = 16.dp, end = 16.dp, bottom = if (isPortrait) 144.dp else 84.dp)
                    .widthIn(max = 360.dp)
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Perfil máximo da transmissão", fontWeight = FontWeight.Bold, color = MaturText)
                    Text("FPS: $currentFps FPS", color = MaturMuted, fontSize = 12.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        CAM_FPS_LIST.forEach { f ->
                            SelectChip("$f", currentFps == f) {
                                currentFps = f
                                runtime.fps = f
                                runtime.level = 1f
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
                                cfg = cfg.copy(camRes = r)
                                onSaveConfig(cfg)
                            }
                        }
                    }
                    Text("Bitrate máximo: ${formatBitrate(currentBitrate.roundToInt())}", color = MaturMuted, fontSize = 12.sp)
                    Slider(
                        value = currentBitrate,
                        onValueChange = { currentBitrate = it },
                        onValueChangeFinished = {
                            val br = (currentBitrate / 100f).roundToInt() * 100
                            runtime.bitrateKbps = br
                            runtime.level = 1f
                            cfg = cfg.copy(camBitrate = br)
                            onSaveConfig(cfg)
                        },
                        valueRange = 300f..8000f
                    )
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
                    .background(Color(0xE8F8F7F2))
                    .padding(24.dp),
                contentAlignment = Alignment.Center
            ) {
                Surface(
                    color = MaturCard,
                    shape = RoundedCornerShape(22.dp),
                    border = BorderStroke(1.dp, MaturBorder),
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
                                    runtime.lastStatsResetMs = SystemClock.elapsedRealtime()
                                    runtime.streaming = true
                                    cfg = cfg.copy(camId = clean)
                                    onSaveConfig(cfg)
                                    stateText = "conectando..."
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

private fun formatBitrate(kbps: Int): String =
    if (kbps >= 1000) String.format(Locale.US, "%.1f Mbps", kbps / 1000.0) else "$kbps Kbps"

private fun listCameraDevices(context: Context): List<CamDevice> {
    val cm = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
    return runCatching {
        cm.cameraIdList.mapIndexed { idx, id ->
            val chars = cm.getCameraCharacteristics(id)
            val facing = when (chars.get(CameraCharacteristics.LENS_FACING)) {
                CameraCharacteristics.LENS_FACING_BACK -> "Traseira"
                CameraCharacteristics.LENS_FACING_FRONT -> "Frontal"
                CameraCharacteristics.LENS_FACING_EXTERNAL -> "Externa"
                else -> "Câmera"
            }
            CamDevice(id, "$facing ${idx + 1}")
        }
    }.getOrDefault(emptyList())
}
