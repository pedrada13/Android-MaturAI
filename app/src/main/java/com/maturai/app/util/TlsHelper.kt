package com.maturai.app.util

import android.annotation.SuppressLint
import android.util.Base64
import okhttp3.OkHttpClient
import java.io.ByteArrayInputStream
import java.io.File
import java.security.KeyFactory
import java.security.KeyStore
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.cert.Certificate
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.PKCS8EncodedKeySpec
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

data class LoadedTls(
    val serverSslContext: SSLContext,
    val loopbackSslContext: SSLContext,
    val loopbackTrustManager: X509TrustManager
)

object TlsHelper {
    fun loadFromPem(certPath: String, keyPath: String): LoadedTls {
        val certBytes = File(certPath).readBytes()
        val keyText = File(keyPath).readText(Charsets.UTF_8)

        val cf = CertificateFactory.getInstance("X.509")
        val certs: List<Certificate> = cf.generateCertificates(ByteArrayInputStream(certBytes)).toList()
        require(certs.isNotEmpty()) { "Nenhum certificado X.509 válido em $certPath" }

        val privateKey = parsePrivateKey(keyText)
        val pass = CharArray(0)
        val ks = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null, null)
            setKeyEntry("maturai", privateKey, pass, certs.toTypedArray())
        }
        return buildContexts(ks, pass, certs.first() as X509Certificate)
    }

    fun loadFromPkcs12(p12Path: String, password: String): LoadedTls {
        val pass = password.toCharArray()
        val ks = KeyStore.getInstance("PKCS12")
        File(p12Path).inputStream().use { ks.load(it, pass) }
        val alias = ks.aliases().asSequence().firstOrNull { ks.isKeyEntry(it) }
            ?: error("Nenhuma chave privada encontrada no arquivo PKCS#12.")
        val leafCert = ks.getCertificate(alias) as X509Certificate
        return buildContexts(ks, pass, leafCert)
    }

    private fun parsePrivateKey(pem: String): PrivateKey {
        if (pem.contains("BEGIN EC PRIVATE KEY")) {
            throw IllegalArgumentException(
                "Chave em formato SEC1 (EC PRIVATE KEY). Converta para PKCS#8 com:\n" +
                    "openssl pkcs8 -topk8 -inform PEM -outform PEM -nocrypt -in chave.key -out chave_pkcs8.key"
            )
        }
        if (pem.contains("BEGIN RSA PRIVATE KEY")) {
            throw IllegalArgumentException(
                "Chave em formato PKCS#1 (RSA PRIVATE KEY). Converta para PKCS#8 com:\n" +
                    "openssl pkcs8 -topk8 -inform PEM -outform PEM -nocrypt -in chave.key -out chave_pkcs8.key"
            )
        }
        val clean = pem
            .replace("-----BEGIN PRIVATE KEY-----", "")
            .replace("-----END PRIVATE KEY-----", "")
            .replace(Regex("\\s+"), "")
        val der = Base64.decode(clean, Base64.DEFAULT)
        val spec = PKCS8EncodedKeySpec(der)

        return try {
            KeyFactory.getInstance("EC").generatePrivate(spec)
        } catch (_: Exception) {
            KeyFactory.getInstance("RSA").generatePrivate(spec)
        }
    }

    private fun buildContexts(ks: KeyStore, pass: CharArray, leafCert: X509Certificate): LoadedTls {
        val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply {
            init(ks, pass)
        }
        val serverCtx = SSLContext.getInstance("TLS").apply {
            init(kmf.keyManagers, null, null)
        }

        // Confiança restrita apenas ao próprio certificado para o Viewer local em 127.0.0.1
        val trustStore = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null, null)
            setCertificateEntry("self_hub", leafCert)
        }
        val tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply {
            init(trustStore)
        }
        val trustManager = tmf.trustManagers.filterIsInstance<X509TrustManager>().first()
        val loopbackCtx = SSLContext.getInstance("TLS").apply {
            init(null, arrayOf(trustManager), null)
        }

        return LoadedTls(serverCtx, loopbackCtx, trustManager)
    }

    /**
     * Cliente OkHttp que aceita qualquer certificado HTTPS (ex.: IP 100.x.x.x,
     * outro MagicDNS, certificado autoassinado ou expirado).
     * Usado apenas quando o usuário confirma continuar após o aviso de TLS.
     */
    @SuppressLint("CustomX509TrustManager", "TrustAllX509TrustManager")
    fun buildInsecureOkHttpClient(builder: OkHttpClient.Builder): OkHttpClient {
        val trustAll = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
        val sslCtx = SSLContext.getInstance("TLS").apply {
            init(null, arrayOf<TrustManager>(trustAll), SecureRandom())
        }
        return builder
            .sslSocketFactory(sslCtx.socketFactory, trustAll)
            .hostnameVerifier { _, _ -> true }
            .build()
    }
}
