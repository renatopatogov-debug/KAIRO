package com.kairo.app.ui.overlays

import android.annotation.SuppressLint
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.kairo.app.core.TomatoAuthHelper
import com.kairo.app.ui.theme.InterFamily
import com.kairo.app.ui.theme.JetBrainsMonoFamily
import com.kairo.app.ui.theme.KairoColors
import com.kairo.app.ui.theme.LocalKairoAccent
import com.kairo.app.ui.theme.SilkscreenFamily
import com.kairo.app.ui.views.KairoActionChip
import com.kairo.app.ui.views.KairoFilterChip

/**
 * Tela para conectar conta Tomato no KAIRO:
 * - Modo 1: E-mail + Senha + hCaptcha oficial visível (auth v3 com refresh automático).
 * - Modo 2: Colar Token Manual validado via `/tokenlogin/`.
 * Todas as credenciais ficam armazenadas criptografadas apenas localmente no KairoSecretVault.
 */
@SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
@Composable
fun TomatoLoginOverlay(
    isBusy: Boolean,
    statusMessage: String?,
    onSubmitV3Login: (email: String, password: String, hcaptchaToken: String) -> Unit,
    onSubmitManualToken: (token: String) -> Unit,
    onClose: () -> Unit,
) {
    val accent = LocalKairoAccent.current
    var modeIdx by remember { mutableIntStateOf(0) } // 0 = v3 Login + hCaptcha, 1 = Token Manual
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var captchaToken by remember { mutableStateOf("") }
    var manualToken by remember { mutableStateOf("") }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedTextColor = KairoColors.Text,
        unfocusedTextColor = KairoColors.Text,
        focusedBorderColor = accent,
        unfocusedBorderColor = KairoColors.LineStrong,
        cursorColor = accent,
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(KairoColors.Bg)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Conta Tomato",
                    fontFamily = InterFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 20.sp,
                    color = KairoColors.Text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "Opcional · Animes & Mangás · criptografado no aparelho",
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 12.sp,
                    color = KairoColors.Muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            KairoActionChip("FECHAR", onClick = onClose)
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(KairoColors.Line),
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                KairoFilterChip(
                    label = "Login + hCaptcha",
                    selected = modeIdx == 0,
                    onClick = { modeIdx = 0 },
                )
                KairoFilterChip(
                    label = "Token Manual",
                    selected = modeIdx == 1,
                    onClick = { modeIdx = 1 },
                )
            }

            if (!statusMessage.isNullOrBlank()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(KairoColors.Surface2)
                        .border(1.dp, accent.copy(alpha = 0.6f), RoundedCornerShape(10.dp))
                        .padding(10.dp),
                ) {
                    Text(
                        text = statusMessage,
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 12.sp,
                        color = KairoColors.Text,
                    )
                }
            }

            if (modeIdx == 0) {
                Text(
                    text = "Entre com sua conta Tomato. Resolva o hCaptcha oficial abaixo para gerar o token v3 (renovado automaticamente a cada 30 min sem novo captcha).",
                    fontFamily = InterFamily,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    color = KairoColors.Muted,
                )

                OutlinedTextField(
                    value = email,
                    onValueChange = { email = it },
                    label = { Text("E-mail da conta Tomato", fontSize = 12.sp) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Email,
                        imeAction = ImeAction.Next,
                    ),
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth(),
                )

                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("Senha", fontSize = 12.sp) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        imeAction = ImeAction.Done,
                    ),
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth(),
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (captchaToken.isNotBlank()) "hCaptcha validado!" else "Verificação hCaptcha",
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 12.sp,
                        color = if (captchaToken.isNotBlank()) KairoColors.SavedGreen else KairoColors.Muted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    KairoActionChip("RECARREGAR CAPTCHA") {
                        captchaToken = ""
                        webViewRef?.reload()
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(140.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(KairoColors.Surface)
                        .border(1.dp, KairoColors.Line, RoundedCornerShape(10.dp)),
                ) {
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { ctx ->
                            WebView(ctx).apply {
                                layoutParams = ViewGroup.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                )
                                settings.javaScriptEnabled = true
                                settings.domStorageEnabled = true
                                setBackgroundColor(android.graphics.Color.parseColor("#0D0D10"))
                                addJavascriptInterface(
                                    object {
                                        @JavascriptInterface
                                        fun onToken(tok: String) {
                                            post { captchaToken = tok }
                                        }

                                        @JavascriptInterface
                                        fun onExpired() {
                                            post { captchaToken = "" }
                                        }
                                    },
                                    "KairoCaptcha",
                                )
                                webViewClient = WebViewClient()
                                val html = buildHcaptchaHtml(TomatoAuthHelper.HCAPTCHA_SITEKEY)
                                loadDataWithBaseURL(
                                    "https://tomatoanimes.com/",
                                    html,
                                    "text/html",
                                    "UTF-8",
                                    null,
                                )
                                webViewRef = this
                            }
                        },
                    )
                }

                val canSubmit = !isBusy && email.isNotBlank() && password.isNotBlank() && captchaToken.isNotBlank()
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 46.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (canSubmit) KairoColors.Text else KairoColors.Surface2)
                        .clickable(enabled = canSubmit) {
                            onSubmitV3Login(email, password, captchaToken)
                        }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    if (isBusy) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), color = accent, strokeWidth = 2.dp)
                    } else {
                        Text(
                            text = "CONECTAR COM TOMATO",
                            fontFamily = JetBrainsMonoFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            color = if (canSubmit) KairoColors.Bg else KairoColors.Muted,
                        )
                    }
                }
            } else {
                Text(
                    text = "Se você já capturou o Bearer token da Tomato (ex.: na extensão Mihon/Aniyomi ou proxy local), cole abaixo para validar em /tokenlogin/ e salvar no cofre local.",
                    fontFamily = InterFamily,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    color = KairoColors.Muted,
                )

                OutlinedTextField(
                    value = manualToken,
                    onValueChange = { manualToken = it },
                    label = { Text("Token Bearer Tomato", fontSize = 12.sp) },
                    maxLines = 4,
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth(),
                )

                Spacer(modifier = Modifier.height(4.dp))
                val canValidate = !isBusy && manualToken.trim().length >= 16
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 46.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (canValidate) KairoColors.Text else KairoColors.Surface2)
                        .clickable(enabled = canValidate) {
                            onSubmitManualToken(manualToken)
                        }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    if (isBusy) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), color = accent, strokeWidth = 2.dp)
                    } else {
                        Text(
                            text = "VALIDAR & SALVAR TOKEN",
                            fontFamily = JetBrainsMonoFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            color = if (canValidate) KairoColors.Bg else KairoColors.Muted,
                        )
                    }
                }
            }
        }
    }
}

private fun buildHcaptchaHtml(siteKey: String): String = """
    <!DOCTYPE html>
    <html>
    <head>
      <meta name="viewport" content="width=device-width, initial-scale=1.0">
      <script src="https://js.hcaptcha.com/1/api.js" async defer></script>
      <style>
        html, body {
          margin: 0;
          padding: 0;
          background: #0D0D10;
          height: 100%;
          display: flex;
          align-items: center;
          justify-content: center;
        }
      </style>
      <script>
        function onSolved(token) {
          if (window.KairoCaptcha) window.KairoCaptcha.onToken(token);
        }
        function onExpired() {
          if (window.KairoCaptcha) window.KairoCaptcha.onExpired();
        }
      </script>
    </head>
    <body>
      <div class="h-captcha"
           data-sitekey="$siteKey"
           data-theme="dark"
           data-callback="onSolved"
           data-expired-callback="onExpired"
           data-error-callback="onExpired"></div>
    </body>
    </html>
""".trimIndent()
