package com.maturai.app.util

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException

data class VerifyResult(
    val url: String,
    val serverKind: String, // "kotlin" ou "python"
    val allowInsecureTls: Boolean = false,
    val tlsWarning: String? = null
)

object ServerVerifier {
    private val strictClient = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .build()

    private val insecureClient = TlsHelper.buildInsecureOkHttpClient(
        OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
    )

    suspend fun verify(cleanUrl: String): Result<VerifyResult> = withContext(Dispatchers.IO) {
        if (cleanUrl.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Informe um endereço válido."))
        }

        try {
            probe(strictClient, cleanUrl)
        } catch (_: UnknownHostException) {
            Result.failure(Exception("Endereço/MagicDNS não encontrado. Confirme se o Tailscale está conectado."))
        } catch (_: ConnectException) {
            Result.failure(Exception("Conexão recusada. Verifique se o Hub está aberto e a porta está correta."))
        } catch (_: SocketTimeoutException) {
            Result.failure(Exception("Tempo esgotado. Verifique a rede Tailscale ou a porta do servidor."))
        } catch (_: SSLPeerUnverifiedException) {
            tryInsecureFallback(
                cleanUrl = cleanUrl,
                warning = "O certificado HTTPS não corresponde a este endereço (comum ao usar IP ou outro MagicDNS).",
                originalError = "Certificado não corresponde ao endereço informado."
            )
        } catch (_: SSLHandshakeException) {
            tryInsecureFallback(
                cleanUrl = cleanUrl,
                warning = "O certificado HTTPS não pôde ser validado pelo sistema (autoassinado, expirado ou cadeia incompleta).",
                originalError = "Falha TLS/HTTPS. Verifique se o certificado é válido para este domínio MagicDNS."
            )
        } catch (e: Exception) {
            Result.failure(Exception("Falha ao verificar servidor: ${e.message ?: "erro desconhecido"}"))
        }
    }

    private fun tryInsecureFallback(
        cleanUrl: String,
        warning: String,
        originalError: String
    ): Result<VerifyResult> {
        return try {
            val res = probe(insecureClient, cleanUrl).getOrThrow()
            Result.success(res.copy(allowInsecureTls = true, tlsWarning = warning))
        } catch (_: Exception) {
            Result.failure(Exception(originalError))
        }
    }

    // Tenta /api/health (Hub Kotlin/Python novo) e faz fallback para /api/status (hub.py Python)
    private fun probe(client: OkHttpClient, cleanUrl: String): Result<VerifyResult> {
        val healthReq = Request.Builder().url("$cleanUrl/api/health").get().build()
        client.newCall(healthReq).execute().use { res ->
            if (res.isSuccessful) {
                val body = res.body?.string().orEmpty()
                if (body.contains("maturai", ignoreCase = true) || body.contains("cameras_online")) {
                    val kind = if (body.contains("\"python\"", ignoreCase = true)) "python" else "kotlin"
                    return Result.success(VerifyResult(cleanUrl, kind))
                }
            }
        }

        val statusReq = Request.Builder().url("$cleanUrl/api/status").get().build()
        client.newCall(statusReq).execute().use { res ->
            if (!res.isSuccessful) {
                return Result.failure(IllegalStateException("Servidor respondeu HTTP ${res.code}."))
            }
            val body = res.body?.string().orEmpty()
            if (!body.contains("\"cameras\"")) {
                return Result.failure(
                    IllegalStateException("Endereço acessível, mas não parece ser um Hub MaturAI.")
                )
            }
            return Result.success(VerifyResult(cleanUrl, "python"))
        }
    }
}
