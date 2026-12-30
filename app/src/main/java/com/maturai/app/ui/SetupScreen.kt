package com.maturai.app.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.maturai.app.R
import com.maturai.app.data.AppConfig
import com.maturai.app.data.ConfigStore
import com.maturai.app.data.ServerUrlHelper
import com.maturai.app.hub.ModelDownloader
import com.maturai.app.util.BatteryHelper
import com.maturai.app.util.ServerVerifier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun SetupScreen(
    initialConfig: AppConfig,
    hasCameraPermission: Boolean,
    isIgnoringBattery: Boolean,
    isDarkTheme: Boolean,
    onToggleTheme: () -> Unit,
    onRequestCameraPermission: () -> Unit,
    onRequestBatteryExemption: () -> Unit,
    onRequestNotificationsIfNeeded: () -> Unit,
    onSaveConfig: (AppConfig) -> Unit,
    onOpenCamera: (String, Boolean) -> Unit,
    onOpenViewer: (String, Boolean) -> Unit,
    onStartHub: (AppConfig) -> Unit
) {
    val ctx = LocalContext.current
    val store = remember { ConfigStore(ctx) }
    val scope = rememberCoroutineScope()

    var cfg by remember { mutableStateOf(initialConfig) }
    var hubPortText by remember { mutableStateOf(cfg.hubPort.toString()) }
    var hubFpsText by remember { mutableStateOf(cfg.hubFps.toString()) }
    var hubDelayText by remember { mutableStateOf(cfg.hubDelayMs.toString()) }
    var hubDetectFpsText by remember { mutableStateOf(cfg.hubDetectFps.toString()) }
    var hubImgSzText by remember { mutableStateOf(cfg.hubImgSz.toString()) }
    var hubConfText by remember { mutableStateOf(cfg.hubConf.toString()) }

    var verifying by remember { mutableStateOf(false) }
    var verifyError by remember { mutableStateOf("") }
    var verifiedUrl by remember { mutableStateOf<String?>(null) }
    var verifiedKind by remember { mutableStateOf("") }
    var verifiedInsecure by remember { mutableStateOf(false) }
    var verifiedTlsWarning by remember { mutableStateOf<String?>(null) }
    var showRoleDialog by remember { mutableStateOf(false) }
    var showTailscaleGuide by remember { mutableStateOf(false) }
    var hubError by remember { mutableStateOf("") }
    var importInfo by remember { mutableStateOf("") }

    var downloadingModel by remember { mutableStateOf(false) }
    var downloadProgress by remember { mutableIntStateOf(0) }
    var downloadStatus by remember { mutableStateOf("") }

    fun importFile(uri: Uri?, fileName: String, onDone: (String) -> Unit) {
        if (uri == null) return
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching { store.importUri(uri, fileName) }
            }
            res.onSuccess { path ->
                onDone(path)
                importInfo = "Arquivo importado: $fileName"
                hubError = ""
            }.onFailure {
                hubError = "Falha ao importar $fileName: ${it.message}"
            }
        }
    }

    val pickModel = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        importFile(uri, "yolov8n.onnx") {
            cfg = cfg.copy(hubModelPath = it)
            onSaveConfig(cfg)
        }
    }
    val pickLabels = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        importFile(uri, "labels.txt") {
            cfg = cfg.copy(hubLabelsPath = it)
            onSaveConfig(cfg)
        }
    }
    val pickCert = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        importFile(uri, "hub.crt") {
            cfg = cfg.copy(hubCertPath = it)
            onSaveConfig(cfg)
        }
    }
    val pickKey = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        importFile(uri, "hub.key") {
            cfg = cfg.copy(hubKeyPath = it)
            onSaveConfig(cfg)
        }
    }
    val pickP12 = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        importFile(uri, "hub.p12") {
            cfg = cfg.copy(hubP12Path = it)
            onSaveConfig(cfg)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaturBg)
            .systemBarsPadding()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("MaturAI", fontSize = 26.sp, fontWeight = FontWeight.Black, color = MaturText)
                Surface(
                    color = MaturCard,
                    shape = CircleShape,
                    border = BorderStroke(1.dp, MaturCardBorder)
                ) {
                    IconButton(
                        onClick = onToggleTheme,
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            painter = painterResource(
                                if (isDarkTheme) R.drawable.ic_theme_sun else R.drawable.ic_theme_moon
                            ),
                            contentDescription = if (isDarkTheme) {
                                "Mudar para tema Menta"
                            } else {
                                "Mudar para tema Escuro"
                            },
                            tint = MaturMuted,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
            Text(
                "Escolha se este aparelho será Câmera, Visualizador (viewer) ou Hub (o servidor) com o modelo de IA local.",
                fontSize = 13.sp,
                color = MaturMuted
            )
        }

        // Card de permissões (Câmera + Bateria opcional)
        SectionCard("Permissões do Android") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Câmera", fontWeight = FontWeight.Bold, color = MaturText)
                    Text(
                        if (hasCameraPermission) "Permitida" else "Necessária apenas no modo Câmera",
                        fontSize = 12.sp,
                        color = if (hasCameraPermission) MaturGreen else MaturMuted
                    )
                }
                if (!hasCameraPermission) {
                    OutlinedButton(onClick = onRequestCameraPermission) {
                        Text("Permitir", color = MaturGreen)
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            val battOk = isIgnoringBattery || BatteryHelper.isIgnoringBatteryOptimizations(ctx)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Parar otimização de bateria (opcional)", fontWeight = FontWeight.Bold, color = MaturText)
                    Text(
                        if (battOk) "Otimização desativada para este app" else "Evita que o Android encerre o Hub ou a Câmera",
                        fontSize = 12.sp,
                        color = if (battOk) MaturGreen else MaturMuted
                    )
                }
                if (!battOk) {
                    OutlinedButton(onClick = onRequestBatteryExemption) {
                        Text("Desligar", color = MaturGreen)
                    }
                }
            }
        }

        // Card 1 — Conectar a um servidor existente
        SectionCard("1. Conectar a um Hub Existente (Tailscale ou Internet)") {
            OutlinedTextField(
                value = cfg.serverAddress,
                onValueChange = { cfg = cfg.copy(serverAddress = it); verifyError = "" },
                label = { Text("Endereço / MagicDNS / Site") },
                placeholder = { Text("Ex.: hub.tailxxxx.ts.net ou https://meusite.com") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = cfg.serverPort,
                onValueChange = { cfg = cfg.copy(serverPort = it.filter(Char::isDigit)); verifyError = "" },
                label = { Text("Porta") },
                placeholder = { Text("8443") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            if (verifyError.isNotBlank()) {
                Text(verifyError, fontSize = 12.sp, color = MaturDanger)
            }
            Button(
                onClick = {
                    val url = ServerUrlHelper.buildUrl(cfg.serverAddress, cfg.serverPort)
                    onSaveConfig(cfg)
                    verifyError = ""
                    verifying = true
                    scope.launch {
                        val res = ServerVerifier.verify(url)
                        verifying = false
                        res.onSuccess { ok ->
                            verifiedUrl = ok.url
                            verifiedKind = ok.serverKind
                            verifiedInsecure = ok.allowInsecureTls
                            verifiedTlsWarning = ok.tlsWarning
                            showRoleDialog = true
                        }.onFailure { err ->
                            verifyError = err.message ?: "Servidor inacessível."
                        }
                    }
                },
                enabled = !verifying,
                colors = ButtonDefaults.buttonColors(containerColor = MaturGreen, contentColor = MaturOnPrimary),
                modifier = Modifier.fillMaxWidth()
            ) {
                if (verifying) {
                    CircularProgressIndicator(strokeWidth = 2.dp, color = MaturOnPrimary, modifier = Modifier.height(18.dp))
                } else {
                    Text("Verificar servidor e conectar", fontWeight = FontWeight.Bold)
                }
            }
        }

        // Card 2 — Este celular será o próprio servidor (Hub + YOLOv8n)
        SectionCard("2. Usar ESTE Aparelho como Hub (Servidor + YOLOv8n)") {
            Text(
                "No modo Hub, o app inicia o servidor em segundo plano e abre direto o painel Viewer + RAM/CPU (não pergunta se quer ser Câmera).",
                fontSize = 12.sp,
                color = MaturMuted
            )

            OutlinedButton(
                onClick = { showTailscaleGuide = true },
                border = BorderStroke(1.dp, MaturGreen),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Guia: Tailscale + Certificado HTTPS MagicDNS", color = MaturGreen)
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = hubPortText,
                    onValueChange = { hubPortText = it.filter(Char::isDigit) },
                    label = { Text("Porta") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = hubFpsText,
                    onValueChange = { hubFpsText = it.filter(Char::isDigit) },
                    label = { Text("FPS Hub") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = hubDelayText,
                    onValueChange = { hubDelayText = it.filter(Char::isDigit) },
                    label = { Text("Delay ms") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = hubDetectFpsText,
                    onValueChange = { hubDetectFpsText = it.filter(Char::isDigit) },
                    label = { Text("Detect FPS") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = hubImgSzText,
                    onValueChange = { hubImgSzText = it.filter(Char::isDigit) },
                    label = { Text("imgsz") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = hubConfText,
                    onValueChange = { hubConfText = it },
                    label = { Text("Confiança") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
            }

            OutlinedTextField(
                value = cfg.hubTailscaleHost,
                onValueChange = { cfg = cfg.copy(hubTailscaleHost = it.trim()) },
                label = { Text("MagicDNS deste celular (opcional, p/ exibir e copiar)") },
                placeholder = { Text("a52.sua-tailnet.ts.net") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Usar HTTPS (TLS)", color = MaturText, fontWeight = FontWeight.SemiBold)
                Switch(
                    checked = cfg.hubUseHttps,
                    onCheckedChange = { cfg = cfg.copy(hubUseHttps = it) }
                )
            }

            if (cfg.hubUseHttps) {
                Text(
                    "Importe .crt/.pem + .key (PKCS#8) OU um arquivo .p12/.pfx:",
                    fontSize = 12.sp,
                    color = MaturMuted
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(onClick = { pickCert.launch(arrayOf("*/*")) }, modifier = Modifier.weight(1f)) {
                        Text(if (cfg.hubCertPath.isNotBlank()) "Cert ✓" else "Importar .crt", fontSize = 12.sp)
                    }
                    OutlinedButton(onClick = { pickKey.launch(arrayOf("*/*")) }, modifier = Modifier.weight(1f)) {
                        Text(if (cfg.hubKeyPath.isNotBlank()) "Key ✓" else "Importar .key", fontSize = 12.sp)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(onClick = { pickP12.launch(arrayOf("*/*")) }, modifier = Modifier.weight(1f)) {
                        Text(if (cfg.hubP12Path.isNotBlank()) "P12 ✓" else "Ou .p12/.pfx", fontSize = 12.sp)
                    }
                    OutlinedTextField(
                        value = cfg.hubP12Password,
                        onValueChange = { cfg = cfg.copy(hubP12Password = it) },
                        label = { Text("Senha .p12 (opc.)") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            Text(
                "Modelo YOLO (.onnx recomendado p/ ARM64): importe localmente ou baixe por URL direta.",
                fontSize = 12.sp,
                color = MaturMuted
            )
            OutlinedTextField(
                value = cfg.hubModelUrl,
                onValueChange = { cfg = cfg.copy(hubModelUrl = it.trim()) },
                label = { Text("URL direta do modelo (.onnx)") },
                placeholder = { Text("https://.../best.onnx") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedButton(
                onClick = {
                    val url = cfg.hubModelUrl.trim()
                    if (url.isBlank()) {
                        hubError = "Informe a URL direta do arquivo .onnx."
                        return@OutlinedButton
                    }
                    hubError = ""
                    downloadStatus = "Iniciando download..."
                    downloadProgress = 0
                    downloadingModel = true
                    onSaveConfig(cfg)
                    scope.launch {
                        val res = ModelDownloader.downloadModel(
                            url = url,
                            targetDir = store.assetsDir(),
                            fileName = "yolov8n.onnx"
                        ) { pct, downBytes, totalBytes ->
                            downloadProgress = pct
                            val downMb = downBytes / (1024.0 * 1024.0)
                            downloadStatus = if (totalBytes > 0L) {
                                val totalMb = totalBytes / (1024.0 * 1024.0)
                                "Baixando: $pct% (%.1f / %.1f MB)".format(downMb, totalMb)
                            } else {
                                "Baixando: %.1f MB".format(downMb)
                            }
                        }
                        downloadingModel = false
                        res.onSuccess { ok ->
                            val updated = cfg.copy(hubModelPath = ok.file.absolutePath)
                            cfg = updated
                            onSaveConfig(updated)
                            val mb = ok.bytesDownloaded / (1024.0 * 1024.0)
                            importInfo = "Modelo baixado: %.1f MB".format(mb)
                            downloadStatus = ""
                        }.onFailure { err ->
                            hubError = err.message ?: "Falha ao baixar o modelo."
                            downloadStatus = ""
                        }
                    }
                },
                enabled = !downloadingModel,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(if (downloadingModel) "Baixando modelo..." else "Baixar modelo YOLO (.onnx)", color = MaturGreen)
            }
            if (downloadingModel) {
                if (downloadProgress in 0..100) {
                    LinearProgressIndicator(
                        progress = { downloadProgress / 100f },
                        color = MaturGreen,
                        modifier = Modifier.fillMaxWidth()
                    )
                } else {
                    LinearProgressIndicator(color = MaturGreen, modifier = Modifier.fillMaxWidth())
                }
                if (downloadStatus.isNotBlank()) {
                    Text(downloadStatus, fontSize = 11.sp, color = MaturMuted)
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(onClick = { pickModel.launch(arrayOf("*/*")) }, modifier = Modifier.weight(1f)) {
                    Text(if (cfg.hubModelPath.isNotBlank()) "ONNX ✓" else "Modelo .onnx", fontSize = 12.sp)
                }
                OutlinedButton(onClick = { pickLabels.launch(arrayOf("text/*", "*/*")) }, modifier = Modifier.weight(1f)) {
                    Text(if (cfg.hubLabelsPath.isNotBlank()) "Labels ✓" else "labels.txt (opc.)", fontSize = 12.sp)
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Modo debug (/api/debug/*)", color = MaturText)
                Switch(
                    checked = cfg.hubDebug,
                    onCheckedChange = { cfg = cfg.copy(hubDebug = it) }
                )
            }

            if (importInfo.isNotBlank()) Text(importInfo, fontSize = 12.sp, color = MaturGreen)
            if (hubError.isNotBlank()) Text(hubError, fontSize = 12.sp, color = MaturDanger)

            Button(
                onClick = {
                    val hasPem = cfg.hubCertPath.isNotBlank() && File(cfg.hubCertPath).exists() &&
                        cfg.hubKeyPath.isNotBlank() && File(cfg.hubKeyPath).exists()
                    val hasP12 = cfg.hubP12Path.isNotBlank() && File(cfg.hubP12Path).exists()
                    if (cfg.hubUseHttps && !hasPem && !hasP12) {
                        hubError = "Importe (.crt + .key) ou .p12, ou desative 'Usar HTTPS (TLS)' para teste na tailnet."
                        return@Button
                    }
                    val updated = cfg.copy(
                        hubPort = (hubPortText.toIntOrNull() ?: 8443).coerceIn(1024, 65535),
                        hubFps = (hubFpsText.toIntOrNull() ?: 5).coerceIn(1, 30),
                        hubDelayMs = (hubDelayText.toIntOrNull() ?: 180).coerceIn(0, 2000),
                        hubDetectFps = (hubDetectFpsText.toIntOrNull() ?: 5).coerceIn(1, 30),
                        hubImgSz = (hubImgSzText.toIntOrNull() ?: 640).coerceIn(160, 1280),
                        hubConf = (hubConfText.replace(',', '.').toFloatOrNull() ?: 0.35f).coerceIn(0.05f, 0.99f)
                    )
                    cfg = updated
                    hubError = ""
                    onRequestNotificationsIfNeeded()
                    onSaveConfig(updated)
                    onStartHub(updated)
                },
                colors = ButtonDefaults.buttonColors(containerColor = MaturGreen, contentColor = MaturOnPrimary),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Iniciar Hub neste aparelho", fontWeight = FontWeight.Bold)
            }
        }
    }

    if (showTailscaleGuide) {
        TailscaleGuideDialog(
            magicDnsHost = cfg.hubTailscaleHost,
            onDismiss = { showTailscaleGuide = false }
        )
    }

    if (showRoleDialog && verifiedUrl != null) {
        val target = verifiedUrl!!
        val tlsWarn = verifiedTlsWarning
        val insecure = verifiedInsecure
        AlertDialog(
            onDismissRequest = { showRoleDialog = false },
            containerColor = MaturCard,
            title = {
                Text(
                    if (tlsWarn == null) "Servidor acessível!" else "Servidor acessível (aviso TLS)",
                    color = if (tlsWarn == null) MaturGreen else MaturWarn,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Conectado em:\n$target\n(${if (verifiedKind == "python") "hub.py Python" else "Hub Kotlin"})",
                        color = MaturText,
                        fontSize = 14.sp
                    )
                    if (tlsWarn != null) {
                        Surface(
                            color = MaturWarnBg,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, MaturWarnBorder)
                        ) {
                            Text(
                                "⚠ $tlsWarn\n\nVocê pode continuar mesmo assim — a câmera e o viewer funcionarão normalmente sobre HTTPS.",
                                color = MaturWarnText,
                                fontSize = 12.sp,
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                    }
                    Text(
                        "Como deseja usar ESTE aparelho?",
                        color = MaturText,
                        fontSize = 14.sp
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showRoleDialog = false
                        onOpenViewer(target, insecure)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaturGreen, contentColor = MaturOnPrimary)
                ) { Text("Viewer") }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TextButton(onClick = { showRoleDialog = false }) { Text("Cancelar", color = MaturMuted) }
                    OutlinedButton(onClick = {
                        showRoleDialog = false
                        onRequestCameraPermission()
                        onOpenCamera(target, insecure)
                    }) { Text("Câmera", color = MaturGreen) }
                }
            }
        )
    }
}

@Composable
private fun SectionCard(title: String, content: @Composable () -> Unit) {
    Surface(
        color = MaturCard,
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.dp, MaturCardBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(title, fontWeight = FontWeight.Bold, fontSize = 15.sp, color = MaturText)
            content()
        }
    }
}
