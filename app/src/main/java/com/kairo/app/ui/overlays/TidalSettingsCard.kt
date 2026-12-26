package com.kairo.app.ui.overlays

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kairo.app.providers.TidalAuthManager
import com.kairo.app.providers.TidalDeviceAuth
import com.kairo.app.providers.TidalPollResult
import com.kairo.app.ui.theme.InterFamily
import com.kairo.app.ui.theme.JetBrainsMonoFamily
import com.kairo.app.ui.theme.KairoColors
import com.kairo.app.ui.theme.LocalKairoAccent
import com.kairo.app.ui.views.KairoActionChip
import com.kairo.app.ui.views.KairoSearchBar
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TidalSettingsCard(tidalAuth: TidalAuthManager?) {
    if (tidalAuth == null) return
    val context = LocalContext.current
    val accent = LocalKairoAccent.current
    val state by tidalAuth.state.collectAsState()
    val scope = rememberCoroutineScope()

    var clientId by remember(state.clientLabel) { mutableStateOf(tidalAuth.currentClientId()) }
    var clientSecret by remember { mutableStateOf("") }
    var status by remember { mutableStateOf<String?>(null) }
    var statusIsError by remember { mutableStateOf(false) }
    var statusIsOk by remember { mutableStateOf(false) }
    var pendingDevice by remember { mutableStateOf<TidalDeviceAuth?>(null) }
    var busy by remember { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = when {
                state.isConnected -> "TIDAL conectado (${state.countryCode}) · reserva final de áudio"
                state.isConfigured -> "Credenciais salvas (${state.clientLabel}) · pronto para conectar"
                else -> "Reserva final de áudio (fallback). Conecte sua conta TIDAL (developer.tidal.com)."
            },
            fontFamily = InterFamily,
            fontSize = 12.sp,
            color = if (state.isConnected) KairoColors.SavedGreen else KairoColors.Muted,
        )
        KairoSearchBar(
            value = clientId,
            onValueChange = { clientId = it },
            placeholder = "Client ID (developer.tidal.com)",
            onSubmit = {},
        )
        OutlinedTextField(
            value = clientSecret,
            onValueChange = { clientSecret = it },
            placeholder = {
                Text(
                    text = if (state.isConfigured) "Client Secret salvo · digite para trocar" else "Client Secret",
                    fontFamily = InterFamily,
                    fontSize = 13.sp,
                    color = KairoColors.Muted,
                )
            },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            shape = RoundedCornerShape(10.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = accent,
                unfocusedBorderColor = KairoColors.LineStrong,
                focusedContainerColor = KairoColors.Surface,
                unfocusedContainerColor = KairoColors.Surface,
                focusedTextColor = KairoColors.Text,
                unfocusedTextColor = KairoColors.Text,
                cursorColor = accent,
            ),
            modifier = Modifier.fillMaxWidth(),
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            KairoActionChip("SALVAR CREDENCIAIS", accentActive = true) {
                if (busy) return@KairoActionChip
                if (clientId.isBlank() || clientSecret.isBlank()) {
                    status = "Informe Client ID e Client Secret."
                    statusIsError = true
                    statusIsOk = false
                    return@KairoActionChip
                }
                val saved = tidalAuth.saveCredentials(clientId, clientSecret)
                if (saved) {
                    clientSecret = ""
                    status = "Credenciais salvas no cofre do aparelho."
                    statusIsError = false
                    statusIsOk = true
                } else {
                    status = "Não foi possível salvar no cofre criptografado do aparelho."
                    statusIsError = true
                    statusIsOk = false
                }
            }
            if (state.isConfigured) {
                KairoActionChip(if (busy) "AGUARDANDO..." else "CONECTAR TIDAL") {
                    if (busy) return@KairoActionChip
                    scope.launch {
                        busy = true
                        statusIsError = false
                        statusIsOk = false
                        try {
                            val device = tidalAuth.startDeviceAuth()
                            if (device == null) {
                                status = "Não foi possível iniciar o device flow. Confira Client ID."
                                statusIsError = true
                                return@launch
                            }
                            pendingDevice = device
                            status = "Abra e aprove no navegador · código ${device.userCode}"
                            if (device.verificationUrl.startsWith("https://")) {
                                runCatching {
                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(device.verificationUrl)))
                                }
                            }
                            var interval = (device.intervalSec * 1000L).coerceAtLeast(3_000L)
                            var done = false
                            while (System.currentTimeMillis() < device.expiresAtMs && !done) {
                                delay(interval)
                                when (val r = tidalAuth.pollDeviceAuth(device.deviceCode)) {
                                    is TidalPollResult.Done -> {
                                        status = "TIDAL conectado (${r.session.countryCode})."
                                        statusIsOk = true
                                        done = true
                                    }
                                    is TidalPollResult.SlowDown -> interval = (interval + 2_000L).coerceAtMost(20_000L)
                                    is TidalPollResult.Expired -> {
                                        status = "Código expirou. Conecte novamente."
                                        statusIsError = true
                                        done = true
                                    }
                                    is TidalPollResult.Denied -> {
                                        status = "Autorização negada no site do TIDAL."
                                        statusIsError = true
                                        done = true
                                    }
                                    is TidalPollResult.Error -> {
                                        status = r.message
                                        statusIsError = true
                                        done = true
                                    }
                                    TidalPollResult.Pending -> Unit
                                }
                            }
                            if (!done) {
                                status = "Tempo esgotado sem confirmação no site do TIDAL."
                                statusIsError = true
                            }
                        } finally {
                            pendingDevice = null
                            busy = false
                        }
                    }
                }
            }
            if (state.isConnected) {
                KairoActionChip("TESTAR TIDAL") {
                    if (busy) return@KairoActionChip
                    scope.launch {
                        busy = true
                        try {
                            val result = tidalAuth.testConnection()
                            status = result.message
                            statusIsOk = result.ok
                            statusIsError = !result.ok
                        } finally {
                            pendingDevice = null
                            busy = false
                        }
                    }
                }
                KairoActionChip("DESCONECTAR") {
                    if (busy) return@KairoActionChip
                    tidalAuth.signOut()
                    status = "TIDAL desconectado (a cadeia volta a terminar no SoundCloud)."
                    statusIsError = false
                    statusIsOk = false
                }
            }
            if (state.isConfigured) {
                KairoActionChip("APAGAR CREDENCIAIS") {
                    if (busy) return@KairoActionChip
                    tidalAuth.clearCredentials()
                    clientId = ""
                    clientSecret = ""
                    status = "Credenciais TIDAL removidas do aparelho."
                    statusIsError = false
                    statusIsOk = false
                }
            }
        }
        pendingDevice?.let { device ->
            KairoActionChip("ABRIR LINK TIDAL (${device.userCode})", accentActive = true) {
                if (device.verificationUrl.startsWith("https://")) {
                    runCatching {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(device.verificationUrl)))
                    }
                }
            }
        }
        status?.let {
            Text(
                text = it,
                fontFamily = JetBrainsMonoFamily,
                fontSize = 12.sp,
                color = when {
                    statusIsOk -> KairoColors.SavedGreen
                    statusIsError -> KairoColors.ErrorText
                    else -> KairoColors.Text
                },
            )
        }
    }
}
