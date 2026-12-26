package com.maturai.app.hub

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit

data class ModelDownloadResult(
    val file: File,
    val bytesDownloaded: Long
)

/**
 * Baixa o modelo YOLO (.onnx recomendado para ARM64 via ONNX Runtime, ou outro formato leve)
 * e opcionalmente o arquivo labels.txt a partir de uma URL direta (HTTPS/HTTP).
 *
 * Para converter seu modelo PyTorch (.pt) para ONNX leve antes de hospedar:
 *   yolo export model=best.pt format=onnx imgsz=640 simplify=True
 */
object ModelDownloader {
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    suspend fun downloadModel(
        url: String,
        targetDir: File,
        fileName: String = "yolov8n.onnx",
        onProgress: (percent: Int, downloadedBytes: Long, totalBytes: Long) -> Unit = { _, _, _ -> }
    ): Result<ModelDownloadResult> = downloadToFile(
        url = url,
        targetDir = targetDir,
        fileName = fileName,
        minExpectedBytes = 1024L,
        onProgress = onProgress
    )

    suspend fun downloadLabels(
        url: String,
        targetDir: File,
        fileName: String = "labels.txt"
    ): Result<ModelDownloadResult> = downloadToFile(
        url = url,
        targetDir = targetDir,
        fileName = fileName,
        minExpectedBytes = 1L
    )

    private suspend fun downloadToFile(
        url: String,
        targetDir: File,
        fileName: String,
        minExpectedBytes: Long,
        onProgress: (percent: Int, downloadedBytes: Long, totalBytes: Long) -> Unit = { _, _, _ -> }
    ): Result<ModelDownloadResult> = withContext(Dispatchers.IO) {
        val cleanUrl = url.trim()
        if (!cleanUrl.startsWith("https://", ignoreCase = true) &&
            !cleanUrl.startsWith("http://", ignoreCase = true)
        ) {
            return@withContext Result.failure(
                IllegalArgumentException("Informe uma URL válida começando com https:// ou http://")
            )
        }

        targetDir.mkdirs()
        val finalFile = File(targetDir, fileName)
        val partFile = File(targetDir, "$fileName.part")
        if (partFile.exists()) partFile.delete()

        try {
            val request = Request.Builder()
                .url(cleanUrl)
                .header("User-Agent", "MaturAI-Android/1.0")
                .get()
                .build()

            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return@withContext Result.failure(
                        IllegalStateException("Falha no download (HTTP ${response.code}).")
                    )
                }
                val body = response.body
                    ?: return@withContext Result.failure(IllegalStateException("Resposta vazia do servidor."))

                val totalBytes = body.contentLength()
                var downloaded = 0L
                var lastReportedPct = -1

                body.byteStream().use { input ->
                    partFile.outputStream().use { output ->
                        val buffer = ByteArray(16 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read == -1) break
                            output.write(buffer, 0, read)
                            downloaded += read

                            val pct = if (totalBytes > 0L) {
                                ((downloaded * 100L) / totalBytes).toInt().coerceIn(0, 100)
                            } else {
                                -1
                            }
                            if (pct != lastReportedPct || totalBytes <= 0L) {
                                lastReportedPct = pct
                                onProgress(pct, downloaded, totalBytes)
                            }
                        }
                        output.flush()
                    }
                }

                if (downloaded < minExpectedBytes) {
                    partFile.delete()
                    return@withContext Result.failure(
                        IllegalStateException("Arquivo baixado é muito pequeno ou inválido ($downloaded bytes).")
                    )
                }

                if (finalFile.exists()) finalFile.delete()
                if (!partFile.renameTo(finalFile)) {
                    partFile.copyTo(finalFile, overwrite = true)
                    partFile.delete()
                }

                onProgress(100, downloaded, downloaded)
                Result.success(ModelDownloadResult(finalFile, downloaded))
            }
        } catch (e: Exception) {
            runCatching { if (partFile.exists()) partFile.delete() }
            Result.failure(Exception("Erro ao baixar arquivo: ${e.message ?: "falha desconhecida"}"))
        }
    }
}
