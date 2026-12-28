package com.maturai.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog

@Composable
fun TailscaleGuideDialog(
    magicDnsHost: String,
    onDismiss: () -> Unit
) {
    val ctx = LocalContext.current
    val host = magicDnsHost.trim().ifEmpty { "meu-celular.sua-tailnet.ts.net" }
    val cmdCert = "tailscale cert $host"
    val cmdPkcs8 = "openssl pkcs8 -topk8 -inform PEM -outform PEM -nocrypt -in $host.key -out ${host}_pkcs8.key"

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            color = MaturCard,
            shape = RoundedCornerShape(20.dp),
            border = BorderStroke(1.dp, MaturBorder),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .padding(18.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("Guia Tailscale + HTTPS (MagicDNS)", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = MaturText)

                StepText(
                    "1. Criar conta e conectar",
                    "Crie uma conta gratuita em tailscale.com, instale o app Tailscale no aparelho Hub e nos aparelhos Câmera/Viewer, e faça login em todos na mesma conta (tailnet)."
                )
                StepText(
                    "2. Ativar MagicDNS e HTTPS",
                    "No painel web (Admin Console → aba DNS), ative MagicDNS e clique em Enable HTTPS Certificates. O nome do aparelho ficará no formato:\n$host"
                )
                StepText(
                    "3. Emitir o certificado (.crt e .key)",
                    "O app oficial do Tailscale no Android cria o túnel VPN, mas não exporta os arquivos .crt/.key. Emita o certificado usando um ambiente com CLI tailscaled (ex.: Termux/PC) para o domínio MagicDNS da máquina:"
                )

                CodeCopyBox(ctx, cmdCert)

                StepText(
                    "4. Converter chave para PKCS#8 (se necessário)",
                    "Se o arquivo .key começar com BEGIN EC PRIVATE KEY (padrão do Tailscale), converta antes de importar no APK:"
                )

                CodeCopyBox(ctx, cmdPkcs8)

                StepText(
                    "Alternativa rápida",
                    "Se apenas APKs Android (sem navegador Chrome) acessarem este Hub dentro da tailnet, o próprio túnel Tailscale já criptografa a rede via WireGuard — você pode desmarcar 'Usar HTTPS (TLS)' no modo teste e usar http://<IP-ou-MagicDNS>:8443."
                )

                Text(
                    "Lembrete: certificados Tailscale expiram a cada ~90 dias e precisarão ser reimportados após renovação.",
                    fontSize = 12.sp,
                    color = MaturWarn
                )

                Button(
                    onClick = onDismiss,
                    colors = ButtonDefaults.buttonColors(containerColor = MaturGreen, contentColor = MaturOnPrimary),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Fechar", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun StepText(title: String, body: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = MaturGreen)
        Text(body, fontSize = 13.sp, color = MaturText, lineHeight = 18.sp)
    }
}

@Composable
private fun CodeCopyBox(ctx: Context, command: String) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaturBg, RoundedCornerShape(10.dp))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(command, fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = MaturGreen)
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            OutlinedButton(
                onClick = {
                    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("comando", command))
                    Toast.makeText(ctx, "Comando copiado", Toast.LENGTH_SHORT).show()
                }
            ) {
                Text("Copiar", fontSize = 11.sp, color = MaturText)
            }
        }
    }
}
