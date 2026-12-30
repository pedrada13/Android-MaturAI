package com.maturai.app.ui

import android.graphics.BitmapFactory
import android.graphics.Paint
import android.graphics.Typeface
import android.os.SystemClock
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.maturai.app.data.AppConfig
import com.maturai.app.hub.Detection
import com.maturai.app.hub.HubStateHolder
import com.maturai.app.util.AppMetrics
import com.maturai.app.util.AppMetricsMonitor
import com.maturai.app.util.TlsHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private val VIEWER_FPS_LIST = listOf(5, 10, 15, 24, 30)

private data class OnlineCam(val id: String, val width: Int, val height: Int)

@Composable
fun ViewerScreen(
    serverUrl: String,
    isHubMode: Boolean,
    initialConfig: AppConfig,
    allowInsecureTls: Boolean = false,
    onSaveConfig: (AppConfig) -> Unit,
    onStopHubAndExit: () -> Unit,
    onBack: () -> Unit
) {
    val ctx = LocalContext.current
    val hubState by HubStateHolder.state.collectAsState()
    val effectiveUrl = if (isHubMode && hubState.localUrl.isNotBlank()) hubState.localUrl else serverUrl

    var cfg by remember { mutableStateOf(initialConfig) }
    var onlineCams by remember { mutableStateOf<List<OnlineCam>>(emptyList()) }
    var selectedCamId by remember { mutableStateOf<String?>(null) }
    var mode by remember { mutableStateOf(cfg.viewerMode.ifBlank { "mjpeg" }) }
    var fps by remember { mutableIntStateOf(cfg.viewerFps) }
    var bitrate by remember { mutableFloatStateOf(cfg.viewerBitrate.toFloat()) }
    var showCamMenu by remember { mutableStateOf(false) }
    var showQuality by remember { mutableStateOf(false) }

    var stateText by remember { mutableStateOf("—") }
    var statsText by remember { mutableStateOf("") }
    var currentFrame by remember { mutableStateOf<ImageBitmap?>(null) }
    var detections by remember { mutableStateOf<List<Detection>>(emptyList()) }
    var detSrcW by remember { mutableIntStateOf(0) }
    var detSrcH by remember { mutableIntStateOf(0) }

    var debugEnabled by remember { mutableStateOf(false) }
    val debugLines = remember { mutableStateListOf<String>() }
    var metrics by remember { mutableStateOf(AppMetrics()) }

    val monitor = remember { AppMetricsMonitor(ctx) }
    val httpClient = remember(isHubMode, hubState.running, allowInsecureTls) {
        if (isHubMode) HubStateHolder.loopbackOkHttpClient()
        else {
            val builder = OkHttpClient.Builder()
                .connectTimeout(5, TimeUnit.SECONDS)
                .readTimeout(0, TimeUnit.SECONDS)
            if (allowInsecureTls) TlsHelper.buildInsecureOkHttpClient(builder)
            else builder.build()
        }
    }

    fun addDebug(event: String) {
        if (!debugEnabled) return
        val ts = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
        debugLines.add("$ts $event")
        if (debugLines.size > 120) debugLines.removeAt(0)
    }

    // Monitor de RAM e CPU do próprio app (a cada 1,5 s)
    LaunchedEffect(Unit) {
        while (isActive) {
            metrics = monitor.sample()
            delay(1500L)
        }
    }

    // Verifica /api/debug/config
    LaunchedEffect(effectiveUrl, hubState.running) {
        if (isHubMode && !hubState.running) return@LaunchedEffect
        withContext(Dispatchers.IO) {
            runCatching {
                val req = Request.Builder().url("$effectiveUrl/api/debug/config").get().build()
                httpClient.newCall(req).execute().use { res ->
                    if (res.isSuccessful) {
                        debugEnabled = JSONObject(res.body?.string().orEmpty()).optBoolean("enabled", false)
                    }
                }
            }
        }
    }

    // Polling de câmeras online em /api/status (a cada 3 s)
    LaunchedEffect(effectiveUrl, hubState.running) {
        while (isActive) {
            if (isHubMode && !hubState.running) {
                stateText = if (hubState.error.isNotBlank()) "erro no hub" else "iniciando hub..."
                delay(800L)
                continue
            }
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val req = Request.Builder().url("$effectiveUrl/api/status").get().build()
                    httpClient.newCall(req).execute().use { res ->
                        if (!res.isSuccessful) error("HTTP ${res.code}")
                        val json = JSONObject(res.body?.string().orEmpty())
                        val arr = json.optJSONArray("cameras")
                        val list = mutableListOf<OnlineCam>()
                        if (arr != null) {
                            for (i in 0 until arr.length()) {
                                val c = arr.getJSONObject(i)
                                if (c.optBoolean("online", false)) {
                                    list.add(OnlineCam(c.getString("id"), c.optInt("width"), c.optInt("height")))
                                }
                            }
                        }
                        list
                    }
                }
            }
            result.onSuccess { list ->
                onlineCams = list
                if (list.isEmpty()) {
                    selectedCamId = null
                    currentFrame = null
                    detections = emptyList()
                    stateText = "aguardando câmera"
                    statsText = ""
                } else if (selectedCamId == null || list.none { it.id == selectedCamId }) {
                    selectedCamId = list.first().id
                }
            }.onFailure { err ->
                stateText = "hub indisponível"
                addDebug("status.error ${err.message}")
            }
            delay(3000L)
        }
    }

    // Polling de detecções (/api/detections/{cam_id})
    LaunchedEffect(effectiveUrl, selectedCamId, fps) {
        val cid = selectedCamId ?: return@LaunchedEffect
        val enc = URLEncoder.encode(cid, "UTF-8")
        val period = max(150L, (1000.0 / fps).roundToInt().toLong())
        while (isActive) {
            withContext(Dispatchers.IO) {
                runCatching {
                    val req = Request.Builder().url("$effectiveUrl/api/detections/$enc").get().build()
                    httpClient.newCall(req).execute().use { res ->
                        if (res.isSuccessful) {
                            val d = JSONObject(res.body?.string().orEmpty())
                            val w = d.optInt("width")
                            val h = d.optInt("height")
                            val arr = d.optJSONArray("detections")
                            val parsed = mutableListOf<Detection>()
                            if (arr != null) {
                                for (i in 0 until arr.length()) {
                                    val o = arr.getJSONObject(i)
                                    parsed.add(
                                        Detection(
                                            x1 = o.optDouble("x1").toFloat(),
                                            y1 = o.optDouble("y1").toFloat(),
                                            x2 = o.optDouble("x2").toFloat(),
                                            y2 = o.optDouble("y2").toFloat(),
                                            confidence = o.optDouble("confidence").toFloat(),
                                            classId = o.optInt("class_id"),
                                            label = o.optString("label", "objeto")
                                        )
                                    )
                                }
                            }
                            Triple(w, h, parsed)
                        } else null
                    }
                }.getOrNull()
            }?.let { (w, h, list) ->
                detSrcW = w
                detSrcH = h
                detections = list
            }
            delay(period)
        }
    }

    // Recebimento de vídeo: MJPEG streaming ou Snapshot polling (com backoff 3s -> 30s)
    LaunchedEffect(effectiveUrl, selectedCamId, mode, fps, bitrate) {
        val cid = selectedCamId ?: return@LaunchedEffect
        val enc = URLEncoder.encode(cid, "UTF-8")
        val brInt = bitrate.roundToInt()
        var backoffMs = 3000L

        while (isActive) {
            try {
                if (mode == "mjpeg") {
                    val url = "$effectiveUrl/api/mjpeg/$enc?fps=$fps&bitrate_kbps=$brInt&q=92&_=${System.currentTimeMillis()}"
                    addDebug("mjpeg.start $url")
                    withContext(Dispatchers.IO) {
                        val req = Request.Builder().url(url).get().build()
                        httpClient.newCall(req).execute().use { res ->
                            if (!res.isSuccessful) error("MJPEG HTTP ${res.code}")
                            backoffMs = 3000L
                            val input = BufferedInputStream(res.body!!.byteStream())
                            var winStart = SystemClock.elapsedRealtime()
                            var winFrames = 0
                            var winBytes = 0L

                            while (isActive) {
                                val line = readAsciiLine(input) ?: break
                                if (!line.startsWith("--")) continue
                                var contentLen = -1
                                while (true) {
                                    val h = readAsciiLine(input) ?: return@use
                                    if (h.isEmpty()) break
                                    if (h.startsWith("content-length:", ignoreCase = true)) {
                                        contentLen = h.substringAfter(':').trim().toIntOrNull() ?: -1
                                    }
                                }
                                if (contentLen <= 0 || contentLen > 10 * 1024 * 1024) continue
                                val jpg = readExact(input, contentLen)
                                val bmp = BitmapFactory.decodeByteArray(jpg, 0, jpg.size) ?: continue
                                currentFrame = bmp.asImageBitmap()
                                stateText = "MJPEG · $fps fps"
                                winFrames++
                                winBytes += jpg.size
                                val dt = SystemClock.elapsedRealtime() - winStart
                                if (dt >= 1500L) {
                                    val realFps = (winFrames * 1000.0 / dt).roundToInt()
                                    val realKbps = (winBytes * 8.0 / dt).roundToInt()
                                    statsText = "${bmp.width}×${bmp.height} · $realFps fps · ${formatBr(realKbps)}"
                                    winStart = SystemClock.elapsedRealtime()
                                    winFrames = 0
                                    winBytes = 0L
                                }
                            }
                        }
                    }
                } else {
                    val period = max(100L, (1000.0 / fps).roundToInt().toLong())
                    withContext(Dispatchers.IO) {
                        val req = Request.Builder().url("$effectiveUrl/api/frame/$enc?_=${System.currentTimeMillis()}").get().build()
                        httpClient.newCall(req).execute().use { res ->
                            if (!res.isSuccessful) error("Frame HTTP ${res.code}")
                            val jpg = res.body?.bytes() ?: error("vazio")
                            val bmp = BitmapFactory.decodeByteArray(jpg, 0, jpg.size) ?: error("jpeg inválido")
                            backoffMs = 3000L
                            currentFrame = bmp.asImageBitmap()
                            stateText = "SNAP · $fps fps"
                            statsText = "${bmp.width}×${bmp.height} · ${(jpg.size / 1024)} KB/frame"
                        }
                    }
                    delay(period)
                    continue
                }
            } catch (e: Exception) {
                stateText = "reconectando..."
                addDebug("stream.error ${e.message}")
            }
            delay(backoffMs)
            backoffMs = min(30_000L, backoffMs * 2)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaturBg)
            .systemBarsPadding()
    ) {
        // Header compacto (sem status esmagado na lateral)
        CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    "MaturAI",
                    fontWeight = FontWeight.Black,
                    color = MaturText,
                    fontSize = 15.sp,
                    maxLines = 1,
                    softWrap = false
                )

                Box {
                    OutlinedButton(
                        onClick = { showCamMenu = true },
                        modifier = Modifier.height(34.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp)
                    ) {
                        val cur = onlineCams.firstOrNull { it.id == selectedCamId }
                        Text(
                            cur?.id ?: "—",
                            color = MaturText,
                            fontSize = 12.sp,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    DropdownMenu(expanded = showCamMenu, onDismissRequest = { showCamMenu = false }) {
                        onlineCams.forEach { c ->
                            DropdownMenuItem(
                                text = { Text("${c.id}${if (c.width > 0) " · ${c.width}×${c.height}" else ""}") },
                                onClick = {
                                    selectedCamId = c.id
                                    cfg = cfg.copy(viewerLastCam = c.id)
                                    onSaveConfig(cfg)
                                    showCamMenu = false
                                }
                            )
                        }
                    }
                }

                OutlinedButton(
                    onClick = {
                        mode = if (mode == "mjpeg") "snapshot" else "mjpeg"
                        cfg = cfg.copy(viewerMode = mode)
                        onSaveConfig(cfg)
                    },
                    modifier = Modifier.height(34.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp)
                ) {
                    Text(
                        if (mode == "mjpeg") "SNAP" else "MJPEG",
                        color = MaturText,
                        fontSize = 12.sp,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                OutlinedButton(
                    onClick = { showQuality = !showQuality },
                    modifier = Modifier.height(34.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp)
                ) {
                    Text(
                        "Qualidade",
                        color = if (showQuality) MaturGreen else MaturText,
                        fontSize = 12.sp,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        // Painel verde claro: RAM/CPU do app (PT-BR) + status do stream + status do Hub
        val metricsText = String.format(
            PtBrLocale,
            "CPU %.1f%% · App %.0f MB · Livre %.1f / %.1f GB",
            metrics.cpuPercent,
            metrics.appRamMb,
            metrics.deviceAvailRamMb / 1024.0,
            metrics.deviceTotalRamMb / 1024.0
        )
        val isStreamingState = stateText.contains("MJPEG") || stateText.contains("SNAP")
        val streamStatusText = if (statsText.isNotBlank() && isStreamingState) {
            val prefix = if (mode == "mjpeg") "MJPEG" else "SNAP"
            "$prefix · $statsText"
        } else {
            stateText
        }

        Surface(
            color = MaturCard,
            border = BorderStroke(1.dp, MaturBorder),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    @OptIn(ExperimentalLayoutApi::class)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(1.dp)
                    ) {
                        Text(
                            metricsText,
                            fontSize = 11.sp,
                            lineHeight = 14.sp,
                            color = MaturText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            streamStatusText,
                            fontSize = 11.sp,
                            lineHeight = 14.sp,
                            color = if (isStreamingState) MaturGreen else MaturMuted,
                            fontWeight = if (isStreamingState) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (isHubMode) {
                        val info = if (hubState.error.isNotBlank()) {
                            "Erro Hub: ${hubState.error}"
                        } else {
                            "HUB ${hubState.publicHint} · YOLO: ${if (hubState.yoloLoaded) "ON" else "sem .onnx"} · ${String.format(PtBrLocale, "%.1f", hubState.lastDetectMs)} ms · ${String.format(PtBrLocale, "%.1f", hubState.lastDetectFps)} fps · ${hubState.camerasOnline} cam(s)"
                        }
                        Text(
                            info,
                            fontSize = 10.sp,
                            lineHeight = 13.sp,
                            color = if (hubState.error.isNotBlank()) MaturDanger else MaturGreen,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
                    OutlinedButton(
                        onClick = { if (isHubMode) onStopHubAndExit() else onBack() },
                        modifier = Modifier.height(32.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp)
                    ) {
                        Text(
                            if (isHubMode) "Parar Hub" else "Sair",
                            fontSize = 11.sp,
                            color = if (isHubMode) MaturDanger else MaturMuted,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }
        }

        // Área principal do vídeo + overlay Canvas com bounding boxes
        Box(modifier = Modifier.fillMaxWidth().weight(1f).background(MaturVideoBg)) {
            val frame = currentFrame
            if (frame != null) {
                Image(
                    bitmap = frame,
                    contentDescription = "Stream MaturAI",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Text(
                    "Nenhuma câmera online ainda.",
                    color = Color(0xFFB8C7C0),
                    modifier = Modifier.align(Alignment.Center)
                )
            }

            // Overlay Canvas com a mesma matemática de drawOverlay() do viewer.html
            Canvas(modifier = Modifier.fillMaxSize()) {
                val srcW = detSrcW.toFloat()
                val srcH = detSrcH.toFloat()
                if (srcW <= 0f || srcH <= 0f) return@Canvas

                val scale = min(size.width / srcW, size.height / srcH)
                val ox = (size.width - srcW * scale) / 2f
                val oy = (size.height - srcH * scale) / 2f

                val greenColor = MaturGreen
                val labelBgColor = android.graphics.Color.rgb(
                    (greenColor.red * 255f).roundToInt(),
                    (greenColor.green * 255f).roundToInt(),
                    (greenColor.blue * 255f).roundToInt()
                )
                val labelFgColor = MaturOnPrimary
                val labelTextColor = android.graphics.Color.rgb(
                    (labelFgColor.red * 255f).roundToInt(),
                    (labelFgColor.green * 255f).roundToInt(),
                    (labelFgColor.blue * 255f).roundToInt()
                )
                val bgPaint = Paint().apply {
                    color = labelBgColor
                    style = Paint.Style.FILL
                }
                val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = labelTextColor
                    textSize = 30f
                    typeface = Typeface.DEFAULT_BOLD
                }

                for (d in detections) {
                    val x = ox + d.x1 * srcW * scale
                    val y = oy + d.y1 * srcH * scale
                    val bw = (d.x2 - d.x1) * srcW * scale
                    val bh = (d.y2 - d.y1) * srcH * scale
                    drawRect(
                        color = MaturGreen,
                        topLeft = Offset(x, y),
                        size = Size(bw, bh),
                        style = Stroke(width = 4f)
                    )
                    val label = "${d.label} ${(d.confidence * 100f).roundToInt()}%"
                    val tw = textPaint.measureText(label)
                    val tagTop = max(0f, y - 36f)
                    drawContext.canvas.nativeCanvas.drawRect(x, tagTop, x + tw + 16f, tagTop + 36f, bgPaint)
                    drawContext.canvas.nativeCanvas.drawText(label, x + 8f, tagTop + 27f, textPaint)
                }
            }

            // Menu Qualidade
            if (showQuality) {
                Surface(
                    color = MaturMenuBg,
                    shape = RoundedCornerShape(18.dp),
                    border = BorderStroke(1.dp, MaturCardBorder),
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(12.dp)
                        .widthIn(max = 320.dp)
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Qualidade do recebimento", fontWeight = FontWeight.Bold, color = MaturText)
                        Text("FPS alvo: $fps FPS", color = MaturMuted, fontSize = 12.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            VIEWER_FPS_LIST.forEach { f ->
                                Surface(
                                    color = if (fps == f) MaturGreen else MaturCard,
                                    shape = RoundedCornerShape(10.dp),
                                    border = BorderStroke(1.dp, if (fps == f) MaturGreen else MaturBorder),
                                    modifier = Modifier.clickable {
                                        fps = f
                                        cfg = cfg.copy(viewerFps = f)
                                        onSaveConfig(cfg)
                                    }
                                ) {
                                    Text(
                                        "$f",
                                        color = if (fps == f) MaturOnPrimary else MaturText,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                    )
                                }
                            }
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                "Bitrate alvo: ${formatBr(bitrate.roundToInt())}",
                                color = MaturMuted,
                                fontSize = 12.sp
                            )
                            Slider(
                                value = bitrate,
                                onValueChange = { bitrate = it },
                                onValueChangeFinished = {
                                    val br = (bitrate / 500f).roundToInt() * 500
                                    bitrate = br.toFloat()
                                    cfg = cfg.copy(viewerBitrate = br)
                                    onSaveConfig(cfg)
                                },
                                valueRange = 500f..20000f,
                                colors = maturSliderColors()
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("0,5 Mbps", color = MaturMuted, fontSize = 11.sp)
                                Text("20 Mbps", color = MaturMuted, fontSize = 11.sp)
                            }
                        }
                        Text(
                            "No MJPEG, o hub busca a qualidade JPEG (35–95) que cabe no bitrate alvo.",
                            fontSize = 11.sp,
                            color = MaturMuted
                        )
                    }
                }
            }

            // DebugBox (equivalente ao <pre id="debugBox"> do viewer.html)
            if (debugEnabled) {
                Surface(
                    color = MaturDebugBg,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, MaturDebugBorder),
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(10.dp)
                        .widthIn(max = 360.dp)
                        .heightIn(max = 180.dp)
                ) {
                    Text(
                        debugLines.joinToString("\n").ifBlank { "debug ativo..." },
                        color = MaturDebugText,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp,
                        modifier = Modifier
                            .padding(8.dp)
                            .verticalScroll(rememberScrollState())
                    )
                }
            }
        }
    }
}

private fun formatBr(kbps: Int): String =
    if (kbps >= 500) String.format(PtBrLocale, "%.1f Mbps", kbps / 1000.0) else "$kbps Kbps"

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
    val out = ByteArray(length)
    var off = 0
    while (off < length) {
        val n = input.read(out, off, length - off)
        if (n == -1) break
        off += n
    }
    return out
}
