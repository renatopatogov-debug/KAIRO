@file:OptIn(ExperimentalLayoutApi::class)

package com.kairo.app.ui.overlays

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Favorite
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.kairo.app.BuildConfig
import com.kairo.app.core.AppUpdateState
import com.kairo.app.core.AppUpdateStatus
import com.kairo.app.core.ChapterDownloadProgress
import com.kairo.app.core.GoogleAccountState
import com.kairo.app.core.KairoCrashReporter
import com.kairo.app.core.KairoDiagnosticLog
import com.kairo.app.core.StorageStats
import com.kairo.app.core.TomatoAccountState
import com.kairo.app.model.AnimeAudioPref
import com.kairo.app.model.AnimeEpisode
import com.kairo.app.model.AnimeItem
import com.kairo.app.model.AnimeSeason
import com.kairo.app.model.AudioQuality
import com.kairo.app.model.CachePreset
import com.kairo.app.model.HifiDiagnosticResult
import com.kairo.app.model.KairoAccent
import com.kairo.app.model.KairoLibrarySnapshot
import com.kairo.app.model.KairoSettings
import com.kairo.app.model.MangaChapter
import com.kairo.app.model.MangaItem
import com.kairo.app.model.MangaReadingMode
import com.kairo.app.providers.AnimeDetailData
import com.kairo.app.providers.MangaDetailData
import com.kairo.app.providers.MangaProvider
import com.kairo.app.ui.components.EmptyBox
import com.kairo.app.ui.components.KairoBadge
import com.kairo.app.ui.components.KairoConfirmDialog
import com.kairo.app.ui.components.KairoProgressBar
import com.kairo.app.ui.components.KairoSectionHeader
import com.kairo.app.ui.components.formatBytes
import com.kairo.app.ui.theme.InterFamily
import com.kairo.app.ui.theme.JetBrainsMonoFamily
import com.kairo.app.ui.theme.KairoColors
import com.kairo.app.ui.theme.LocalKairoAccent
import com.kairo.app.ui.theme.LocalKairoAccentText
import com.kairo.app.ui.theme.SilkscreenFamily
import com.kairo.app.ui.views.KairoActionChip
import com.kairo.app.ui.views.KairoFilterChip
import com.kairo.app.ui.views.KairoSearchBar
import com.kairo.app.ui.views.LoadingRow

/* ============================================================================
   SETTINGS OVERLAY (Minimalista · Zero Infra · Switch Inteligente Automático)
   ============================================================================ */

@Composable
fun SettingsOverlay(
    settings: KairoSettings,
    googleAccount: GoogleAccountState,
    tomatoAccount: TomatoAccountState = TomatoAccountState(),
    tomatoAuthBusy: Boolean = false,
    appUpdate: AppUpdateState,
    releaseCheckStatus: String?,
    hifiTestResult: HifiDiagnosticResult? = null,
    hifiTesting: Boolean = false,
    library: KairoLibrarySnapshot,
    storageStats: StorageStats,
    onConnectGoogle: () -> Unit,
    onSyncGoogle: () -> Unit,
    onDisconnectGoogle: () -> Unit,
    onConnectTomato: () -> Unit = {},
    onTestTomato: () -> Unit = {},
    onDisconnectTomato: () -> Unit = {},
    onCheckAppUpdate: () -> Unit,
    onDownloadAndInstallUpdate: () -> Unit,
    onInstallDownloadedUpdate: () -> Unit,
    onSetAudioQuality: (AudioQuality) -> Unit,
    onSetHifiWifiOnly: (Boolean) -> Unit,
    onSetJiosaavn320Enabled: (Boolean) -> Unit = {},
    onSetMusicEndpoint: (String) -> Unit,
    onTestHifiConnection: (String) -> Unit = {},
    onSetNormalizeAudio: (Boolean) -> Unit,
    onSetSoftAudioFade: (Boolean) -> Unit,
    onSetCachePreset: (CachePreset) -> Unit,
    onSetAutoSmartCacheClean: (Boolean) -> Unit,
    onSetSmartPrefetchEnabled: (Boolean) -> Unit = {},
    onSetVideoDownloadsWifiOnly: (Boolean) -> Unit = {},
    onOptimizeCache: () -> Unit,
    onSetVideoDataSaver: (Boolean) -> Unit,
    onSetAutoSkipIntro: (Boolean) -> Unit,
    onSetAnimeAudioPref: (AnimeAudioPref) -> Unit,
    onSetNotifyNewReleases: (Boolean) -> Unit,
    onCheckFavoriteReleases: () -> Unit,
    onSetUseDoh: (Boolean) -> Unit,
    onSetPreferIpv4: (Boolean) -> Unit = {},
    onSetRedeCanaisEndpoint: (String) -> Unit = {},
    onSetAccent: (KairoAccent) -> Unit,
    onSetReadingMode: (MangaReadingMode) -> Unit,
    onClearCache: () -> Unit,
    onClearDownloads: () -> Unit,
    onClearMangaDownloads: () -> Unit = {},
    onClearAudioDownloads: () -> Unit = {},
    onClearAnimeDownloads: () -> Unit = {},
    onClearCineDownloads: () -> Unit = {},
    onDeleteChapter: (String) -> Unit,
    onDeleteAnimeEpisode: (String) -> Unit = {},
    onDeleteCineEpisode: (String) -> Unit = {},
    onClose: () -> Unit,
    isLowEndDevice: Boolean = false,
    onSetLowPowerMode: (Boolean) -> Unit = {},
    onShowToast: (String) -> Unit = {},
    onExportLibraryBackup: () -> Unit = {},
    onImportLibraryBackup: () -> Unit = {},
) {
    val accent = LocalKairoAccent.current
    val context = LocalContext.current
    var diagTick by remember { mutableIntStateOf(0) }
    var showLogPreview by remember { mutableStateOf(false) }
    val diagLines = remember(diagTick) { KairoDiagnosticLog.snapshotLines() }
    val hasSavedCrash = remember(diagTick) { KairoCrashReporter.hasSavedCrash(context) }
    var pendingConfirm by remember { mutableStateOf<PendingConfirmAction?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(KairoColors.Bg.copy(alpha = 0.98f))
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Ajustes",
                fontFamily = InterFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 20.sp,
                color = KairoColors.Text,
            )
            KairoActionChip("FECHAR", onClick = onClose)
        }
        Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(KairoColors.Line))

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // 1. Conta Google (YouTube & YT Music)
            item {
                SettingGroup("CONTA GOOGLE · YOUTUBE & MÚSICA") {
                    if (googleAccount.isConnected) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(36.dp)
                                        .clip(CircleShape)
                                        .background(KairoColors.Surface2)
                                        .border(1.dp, KairoColors.SavedGreen, CircleShape),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (!googleAccount.avatarUrl.isNullOrBlank()) {
                                        AsyncImage(
                                            model = googleAccount.avatarUrl,
                                            contentDescription = googleAccount.displayLabel,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize(),
                                        )
                                    } else {
                                        Text(
                                            text = googleAccount.displayLabel.take(1).uppercase(),
                                            fontFamily = JetBrainsMonoFamily,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 13.sp,
                                            color = KairoColors.Text,
                                        )
                                    }
                                }
                                Column {
                                    Text(
                                        text = googleAccount.displayLabel,
                                        fontFamily = InterFamily,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 14.sp,
                                        color = KairoColors.Text,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = googleAccount.accountHandle ?: "Sessão local ativa",
                                        fontFamily = JetBrainsMonoFamily,
                                        fontSize = 11.sp,
                                        color = KairoColors.SavedGreen,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            KairoActionChip("SINCRONIZAR", modifier = Modifier.weight(1f), onClick = onSyncGoogle)
                            KairoActionChip("DESCONECTAR", accentActive = true, modifier = Modifier.weight(1f)) {
                                pendingConfirm = PendingConfirmAction(
                                    title = "Desconectar conta Google?",
                                    message = "Isso remove a sincronização de histórico, inscrições e playlists da nuvem neste aparelho.",
                                    confirmLabel = "Desconectar",
                                    onConfirm = onDisconnectGoogle,
                                )
                            }
                        }
                    } else {
                        Text(
                            text = "Conecte para sincronizar inscrições, histórico de vídeos e suas playlists do YouTube Music. A sessão fica salva apenas no seu aparelho.",
                            fontFamily = InterFamily,
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                            color = KairoColors.Muted,
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 44.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(KairoColors.Text)
                                .clickable(onClick = onConnectGoogle)
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "CONECTAR CONTA GOOGLE",
                                fontFamily = JetBrainsMonoFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp,
                                color = KairoColors.Bg,
                            )
                        }
                    }
                }
            }

            // 1b. Conta Tomato (Animes & Mangás · Opcional)
            item {
                SettingGroup("CONTA TOMATO · ANIMES & MANGÁS (OPCIONAL)") {
                    if (tomatoAccount.isConnected) {
                        val isSuspended = tomatoAccount.isSuspended()
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = tomatoAccount.displayLabel,
                                    fontFamily = InterFamily,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 14.sp,
                                    color = KairoColors.Text,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                val modeLabel = if (tomatoAccount.mode == "v3") "Auth v3 · auto-refresh" else "Token Manual"
                                Text(
                                    text = if (isSuspended) "Suspenso 24h (status_code 12 · fallback ativo)" else "$modeLabel · sessão criptografada",
                                    fontFamily = JetBrainsMonoFamily,
                                    fontSize = 11.sp,
                                    color = if (isSuspended) KairoColors.ErrorText else KairoColors.SavedGreen,
                                )
                            }
                            if (isSuspended) {
                                KairoBadge("SUSPENSÃO 24H", error = true)
                            }
                        }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            KairoActionChip(
                                label = if (tomatoAuthBusy) "TESTANDO..." else "TESTAR",
                                onClick = { if (!tomatoAuthBusy) onTestTomato() },
                            )
                            KairoActionChip("TROCAR CONTA", onClick = onConnectTomato)
                            KairoActionChip("SAIR", accentActive = true) {
                                pendingConfirm = PendingConfirmAction(
                                    title = "Desconectar conta Tomato?",
                                    message = "As credenciais salvas neste aparelho serão removidas.",
                                    confirmLabel = "Sair da conta",
                                    onConfirm = onDisconnectTomato,
                                )
                            }
                        }
                    } else {
                        Text(
                            text = "Conecte sua própria conta Tomato (login com hCaptcha ou token manual) para liberar buscas e fontes extras em Animes e Mangás.",
                            fontFamily = InterFamily,
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                            color = KairoColors.Muted,
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 44.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(KairoColors.Surface2)
                                .border(1.dp, KairoColors.LineStrong, RoundedCornerShape(10.dp))
                                .clickable(onClick = onConnectTomato),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "CONECTAR CONTA TOMATO",
                                fontFamily = JetBrainsMonoFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp,
                                color = KairoColors.Text,
                            )
                        }
                    }
                }
            }

            // 2. Atualizações do App (GitHub Releases)
            item {
                SettingGroup("ATUALIZAÇÕES DO APP") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Versão atual · v${appUpdate.currentVersionName}",
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 11.sp,
                            color = KairoColors.Text,
                        )
                        when (appUpdate.status) {
                            AppUpdateStatus.AVAILABLE,
                            AppUpdateStatus.READY_TO_INSTALL,
                            AppUpdateStatus.NEEDS_INSTALL_PERMISSION -> {
                                KairoBadge(
                                    text = "NOVA · v${appUpdate.availableUpdate?.versionName.orEmpty()}",
                                    saved = true,
                                )
                            }
                            AppUpdateStatus.UP_TO_DATE -> {
                                KairoBadge(text = "ATUALIZADO", saved = true)
                            }
                            AppUpdateStatus.ERROR -> {
                                KairoBadge(text = "ERRO", error = true)
                            }
                            else -> Unit
                        }
                    }

                    when (appUpdate.status) {
                        AppUpdateStatus.CHECKING -> {
                            Text(
                                text = "Consultando GitHub Releases...",
                                fontFamily = InterFamily,
                                fontSize = 12.sp,
                                color = KairoColors.Muted,
                            )
                            KairoActionChip("VERIFICANDO...", onClick = {})
                        }

                        AppUpdateStatus.AVAILABLE -> {
                            val info = appUpdate.availableUpdate
                            if (info != null) {
                                val sizeLabel = if (info.assetSizeBytes > 0L) " · ${formatBytes(info.assetSizeBytes)}" else ""
                                Text(
                                    text = "${info.releaseName}$sizeLabel",
                                    fontFamily = InterFamily,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 13.sp,
                                    color = KairoColors.Text,
                                )
                                if (info.notes.isNotBlank()) {
                                    Text(
                                        text = info.notes,
                                        fontFamily = InterFamily,
                                        fontSize = 12.sp,
                                        lineHeight = 17.sp,
                                        color = KairoColors.Muted,
                                        maxLines = 4,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .defaultMinSize(minHeight = 44.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(KairoColors.Text)
                                        .clickable(onClick = onDownloadAndInstallUpdate)
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = "BAIXAR E INSTALAR v${info.versionName}",
                                        fontFamily = JetBrainsMonoFamily,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 12.sp,
                                        color = KairoColors.Bg,
                                    )
                                }
                            }
                        }

                        AppUpdateStatus.DOWNLOADING -> {
                            val progressLabel = if (appUpdate.totalBytes > 0L) {
                                "${formatBytes(appUpdate.downloadedBytes)} / ${formatBytes(appUpdate.totalBytes)} (${appUpdate.progressPercent}%)"
                            } else {
                                "${formatBytes(appUpdate.downloadedBytes)} baixados"
                            }
                            Text(
                                text = "Baixando atualização · $progressLabel",
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 11.sp,
                                color = KairoColors.Text,
                            )
                            KairoProgressBar(appUpdate.progressPercent.coerceAtLeast(4))
                        }

                        AppUpdateStatus.READY_TO_INSTALL -> {
                            Text(
                                text = "APK baixado e pronto para instalar.",
                                fontFamily = InterFamily,
                                fontSize = 12.sp,
                                color = KairoColors.SavedGreen,
                            )
                            KairoActionChip(
                                label = "INSTALAR AGORA",
                                accentActive = true,
                                onClick = onInstallDownloadedUpdate,
                            )
                        }

                        AppUpdateStatus.NEEDS_INSTALL_PERMISSION -> {
                            Text(
                                text = "Ative \"Permitir desta fonte\" nas configurações do Android para concluir a instalação do KAIRO.",
                                fontFamily = InterFamily,
                                fontSize = 12.sp,
                                lineHeight = 17.sp,
                                color = KairoColors.Muted,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Box(modifier = Modifier.weight(1f)) {
                                    KairoActionChip(
                                        label = "PERMITIR / INSTALAR",
                                        accentActive = true,
                                        onClick = onInstallDownloadedUpdate,
                                    )
                                }
                                Box(modifier = Modifier.weight(1f)) {
                                    KairoActionChip("REVERIFICAR", onClick = onCheckAppUpdate)
                                }
                            }
                        }

                        AppUpdateStatus.ERROR -> {
                            Text(
                                text = appUpdate.errorMessage ?: "Erro ao verificar atualizações.",
                                fontFamily = InterFamily,
                                fontSize = 12.sp,
                                color = KairoColors.ErrorText,
                            )
                            KairoActionChip("TENTAR NOVAMENTE", onClick = onCheckAppUpdate)
                        }

                        AppUpdateStatus.UP_TO_DATE,
                        AppUpdateStatus.IDLE -> {
                            Text(
                                text = if (appUpdate.status == AppUpdateStatus.UP_TO_DATE) {
                                    "Você já está usando a versão mais recente."
                                } else {
                                    "Verifica novas versões assinadas direto no GitHub Releases."
                                },
                                fontFamily = InterFamily,
                                fontSize = 12.sp,
                                color = KairoColors.Muted,
                            )
                            KairoActionChip("VERIFICAR ATUALIZAÇÕES", onClick = onCheckAppUpdate)
                        }
                    }
                }
            }

            // 3. Qualidade & Economia de Dados
            item {
                SettingGroup("QUALIDADE & ECONOMIA DE DADOS") {
                    Text(
                        text = "Qualidade do áudio (Música e Podcasts)",
                        fontFamily = InterFamily,
                        fontSize = 12.sp,
                        color = KairoColors.Muted,
                    )
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        AudioQuality.entries.forEach { q ->
                            KairoFilterChip(
                                label = q.label,
                                selected = settings.audioQuality == q,
                                onClick = { onSetAudioQuality(q) },
                            )
                        }
                    }
                    if (settings.audioQuality == AudioQuality.HIFI) {
                        var endpointDraft by remember(settings.musicEndpoint) { mutableStateOf(settings.musicEndpoint) }
                        var hifiUrlError by remember(settings.musicEndpoint) { mutableStateOf<String?>(null) }
                        val submitHiFiEndpoint: () -> Unit = {
                            val trimmed = endpointDraft.trim()
                            val valid = trimmed.isEmpty() || trimmed.startsWith("http://") || trimmed.startsWith("https://")
                            if (!valid) {
                                hifiUrlError = "Informe uma URL começando com http:// ou https://."
                            } else {
                                hifiUrlError = null
                                onSetMusicEndpoint(trimmed)
                            }
                        }
                        Text(
                            text = "Servidor HiFi / OpenSubsonic (Opcional)",
                            fontFamily = InterFamily,
                            fontWeight = FontWeight.Medium,
                            fontSize = 12.sp,
                            color = KairoColors.Text,
                        )
                        KairoSearchBar(
                            value = endpointDraft,
                            onValueChange = {
                                endpointDraft = it
                                hifiUrlError = null
                            },
                            placeholder = "Auto ou https://seu-hifi.vercel.app",
                            onSubmit = submitHiFiEndpoint,
                        )
                        hifiUrlError?.let { err ->
                            Text(
                                text = err,
                                fontFamily = InterFamily,
                                fontSize = 12.sp,
                                color = KairoColors.ErrorText,
                            )
                        }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            KairoActionChip("SALVAR URL", accentActive = true, onClick = submitHiFiEndpoint)
                            KairoActionChip(if (hifiTesting) "TESTANDO..." else "TESTAR HIFI") {
                                val trimmed = endpointDraft.trim()
                                val valid = trimmed.isEmpty() || trimmed.startsWith("http://") || trimmed.startsWith("https://")
                                if (!valid) {
                                    hifiUrlError = "Informe uma URL começando com http:// ou https://."
                                } else if (!hifiTesting) {
                                    hifiUrlError = null
                                    onTestHifiConnection(trimmed)
                                }
                            }
                            if (endpointDraft.isNotBlank() || settings.musicEndpoint.isNotBlank()) {
                                KairoActionChip("LIMPAR E USAR AUTOMÁTICO") {
                                    endpointDraft = ""
                                    hifiUrlError = null
                                    onSetMusicEndpoint("")
                                }
                            }
                        }
                        if (hifiTestResult != null) {
                            Text(
                                text = hifiTestResult.message,
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 11.sp,
                                color = if (hifiTestResult.ok) KairoColors.SavedGreen else KairoColors.ErrorText,
                            )
                        } else {
                            Text(
                                text = "Compatível com add-ons Opentune/BitChord (/manifest.json), hifi-api e OpenSubsonic. Se ausente ou sem match, cai para Saavn 320k / YouTube.",
                                fontFamily = InterFamily,
                                fontSize = 11.sp,
                                color = KairoColors.Muted,
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "HiFi apenas no Wi-Fi",
                                    fontFamily = InterFamily,
                                    fontWeight = FontWeight.Medium,
                                    fontSize = 13.sp,
                                    color = KairoColors.Text,
                                )
                                Text(
                                    text = "No 4G/5G alterna para OPUS automaticamente (fallback seguro)",
                                    fontFamily = InterFamily,
                                    fontSize = 11.sp,
                                    color = KairoColors.Muted,
                                )
                            }
                            KairoFilterChip(
                                label = if (settings.hifiWifiOnly) "SÓ WI-FI" else "SEMPRE",
                                selected = settings.hifiWifiOnly,
                                onClick = { onSetHifiWifiOnly(!settings.hifiWifiOnly) },
                            )
                        }
                    }
                    if (settings.audioQuality == AudioQuality.HIFI || settings.audioQuality == AudioQuality.HIGH) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Upgrade AAC 320 kbps (JioSaavn)",
                                    fontFamily = InterFamily,
                                    fontWeight = FontWeight.Medium,
                                    fontSize = 13.sp,
                                    color = KairoColors.Text,
                                )
                                Text(
                                    text = "Usa AAC 320k quando bater título, artista e duração exatos; senão toca YouTube",
                                    fontFamily = InterFamily,
                                    fontSize = 11.sp,
                                    color = KairoColors.Muted,
                                )
                            }
                            KairoFilterChip(
                                label = if (settings.jiosaavn320Enabled) "ATIVO" else "OFF",
                                selected = settings.jiosaavn320Enabled,
                                onClick = { onSetJiosaavn320Enabled(!settings.jiosaavn320Enabled) },
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Economia de dados em vídeos",
                                fontFamily = InterFamily,
                                fontWeight = FontWeight.Medium,
                                fontSize = 13.sp,
                                color = KairoColors.Text,
                            )
                            Text(
                                text = "Prioriza até 480p ao abrir vídeos no YouTube",
                                fontFamily = InterFamily,
                                fontSize = 11.sp,
                                color = KairoColors.Muted,
                            )
                        }
                        KairoFilterChip(
                            label = if (settings.videoDataSaver) "ATIVO · 480p" else "DESATIVADO",
                            selected = settings.videoDataSaver,
                            onClick = { onSetVideoDataSaver(!settings.videoDataSaver) },
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Normalização de volume",
                                fontFamily = InterFamily,
                                fontWeight = FontWeight.Medium,
                                fontSize = 13.sp,
                                color = KairoColors.Text,
                            )
                            Text(
                                text = "Equilibra faixas baixas entre YT Music e HiFi",
                                fontFamily = InterFamily,
                                fontSize = 11.sp,
                                color = KairoColors.Muted,
                            )
                        }
                        KairoFilterChip(
                            label = if (settings.normalizeAudio) "ATIVO" else "DESATIVADO",
                            selected = settings.normalizeAudio,
                            onClick = { onSetNormalizeAudio(!settings.normalizeAudio) },
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Fade suave no Play/Pause",
                                fontFamily = InterFamily,
                                fontWeight = FontWeight.Medium,
                                fontSize = 13.sp,
                                color = KairoColors.Text,
                            )
                            Text(
                                text = "Transição de volume gradual sem corte brusco",
                                fontFamily = InterFamily,
                                fontSize = 11.sp,
                                color = KairoColors.Muted,
                            )
                        }
                        KairoFilterChip(
                            label = if (settings.softAudioFade) "ATIVO" else "INSTANTÂNEO",
                            selected = settings.softAudioFade,
                            onClick = { onSetSoftAudioFade(!settings.softAudioFade) },
                        )
                    }
                }
            }

            // 4. Aparência & Desempenho
            item {
                SettingGroup("APARÊNCIA & DESEMPENHO") {
                    Text(
                        text = "Cor de destaque",
                        fontFamily = InterFamily,
                        fontSize = 12.sp,
                        color = KairoColors.Muted,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        KairoAccent.entries.forEach { opt ->
                            Box(modifier = Modifier.weight(1f)) {
                                KairoFilterChip(
                                    label = "● ${opt.label}",
                                    selected = settings.accent == opt,
                                    onClick = { onSetAccent(opt) },
                                )
                            }
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Modo Leve (aparelhos fracos)",
                                fontFamily = InterFamily,
                                fontWeight = FontWeight.Medium,
                                fontSize = 13.sp,
                                color = KairoColors.Text,
                            )
                            Text(
                                text = if (isLowEndDevice) {
                                    "Ativo automaticamente neste aparelho (RAM reduzida)"
                                } else {
                                    "Desativa animações contínuas e reduz cache de imagens"
                                },
                                fontFamily = InterFamily,
                                fontSize = 11.sp,
                                color = KairoColors.Muted,
                            )
                        }
                        KairoFilterChip(
                            label = when {
                                settings.lowPowerMode -> "FORÇADO"
                                isLowEndDevice -> "AUTO"
                                else -> "DESATIVADO"
                            },
                            selected = settings.lowPowerMode || isLowEndDevice,
                            onClick = { onSetLowPowerMode(!settings.lowPowerMode) },
                        )
                    }
                }
            }

            // 5. Experiência de Animes & Mangás
            item {
                SettingGroup("ANIMES & MANGÁS") {
                    Text(
                        text = "Leitura de Mangá",
                        fontFamily = InterFamily,
                        fontSize = 12.sp,
                        color = KairoColors.Muted,
                    )
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        MangaReadingMode.entries.forEach { mode ->
                            KairoFilterChip(
                                label = mode.label,
                                selected = settings.mangaReadingMode == mode,
                                onClick = { onSetReadingMode(mode) },
                            )
                        }
                    }
                    Text(
                        text = "Áudio padrão (Animes)",
                        fontFamily = InterFamily,
                        fontSize = 12.sp,
                        color = KairoColors.Muted,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AnimeAudioPref.entries.forEach { pref ->
                            Box(modifier = Modifier.weight(1f)) {
                                KairoFilterChip(
                                    label = pref.label,
                                    selected = settings.animeAudioPref == pref,
                                    onClick = { onSetAnimeAudioPref(pref) },
                                )
                            }
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Pular abertura automático (AniSkip)",
                                fontFamily = InterFamily,
                                fontWeight = FontWeight.Medium,
                                fontSize = 13.sp,
                                color = KairoColors.Text,
                            )
                            Text(
                                text = "Pula OP/ED automaticamente quando disponível",
                                fontFamily = InterFamily,
                                fontSize = 11.sp,
                                color = KairoColors.Muted,
                            )
                        }
                        KairoFilterChip(
                            label = if (settings.autoSkipIntro) "ATIVO" else "MANUAL",
                            selected = settings.autoSkipIntro,
                            onClick = { onSetAutoSkipIntro(!settings.autoSkipIntro) },
                        )
                    }
                }
            }

            // 6. Alertas & Rede
            item {
                SettingGroup("ALERTAS & REDE") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Alertas de novos episódios/capítulos",
                                fontFamily = InterFamily,
                                fontWeight = FontWeight.Medium,
                                fontSize = 13.sp,
                                color = KairoColors.Text,
                            )
                            Text(
                                text = "Monitora seus animes, mangás e podcasts favoritos",
                                fontFamily = InterFamily,
                                fontSize = 11.sp,
                                color = KairoColors.Muted,
                            )
                        }
                        KairoFilterChip(
                            label = if (settings.notifyNewReleases) "ATIVADO" else "DESATIVADO",
                            selected = settings.notifyNewReleases,
                            onClick = { onSetNotifyNewReleases(!settings.notifyNewReleases) },
                        )
                    }
                    if (!releaseCheckStatus.isNullOrBlank()) {
                        Text(
                            text = releaseCheckStatus,
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 11.sp,
                            color = KairoColors.SavedGreen,
                        )
                    }
                    KairoActionChip("VERIFICAR NOVIDADES AGORA", onClick = onCheckFavoriteReleases)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "DNS-over-HTTPS (Cloudflare 1.1.1.1)",
                                fontFamily = InterFamily,
                                fontWeight = FontWeight.Medium,
                                fontSize = 13.sp,
                                color = KairoColors.Text,
                            )
                            Text(
                                text = "Ativa DoH em MangaDex e Cine (RedeCanais); YouTube segue direto",
                                fontFamily = InterFamily,
                                fontSize = 11.sp,
                                color = KairoColors.Muted,
                            )
                        }
                        KairoFilterChip(
                            label = if (settings.useDoh) "ATIVO" else "DIRETO",
                            selected = settings.useDoh,
                            onClick = { onSetUseDoh(!settings.useDoh) },
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Preferir IPv4 (Áudio & Vídeo)",
                                fontFamily = InterFamily,
                                fontWeight = FontWeight.Medium,
                                fontSize = 13.sp,
                                color = KairoColors.Text,
                            )
                            Text(
                                text = "Prioriza rotas IPv4 para evitar travamentos e 403 no YouTube/Música",
                                fontFamily = InterFamily,
                                fontSize = 11.sp,
                                color = KairoColors.Muted,
                            )
                        }
                        KairoFilterChip(
                            label = if (settings.preferIpv4) "ATIVO" else "SISTEMA",
                            selected = settings.preferIpv4,
                            onClick = { onSetPreferIpv4(!settings.preferIpv4) },
                        )
                    }
                    var rcEndpointDraft by remember(settings.redecanaisEndpoint) {
                        mutableStateOf(settings.redecanaisEndpoint)
                    }
                    var rcUrlError by remember(settings.redecanaisEndpoint) { mutableStateOf<String?>(null) }
                    val submitRedeCanais: () -> Unit = {
                        val trimmed = rcEndpointDraft.trim()
                        val valid = trimmed.isEmpty() || trimmed.startsWith("http://") || trimmed.startsWith("https://")
                        if (!valid) {
                            rcUrlError = "Informe uma URL começando com http:// ou https://."
                        } else {
                            rcUrlError = null
                            onSetRedeCanaisEndpoint(trimmed)
                        }
                    }
                    Text(
                        text = "Domínio RedeCanais (aba Cine)",
                        fontFamily = InterFamily,
                        fontWeight = FontWeight.Medium,
                        fontSize = 13.sp,
                        color = KairoColors.Text,
                    )
                    Text(
                        text = "Opcional: atualize aqui caso o domínio mude (padrão https://www.redecanais.ca)",
                        fontFamily = InterFamily,
                        fontSize = 11.sp,
                        color = KairoColors.Muted,
                    )
                    KairoSearchBar(
                        value = rcEndpointDraft,
                        onValueChange = {
                            rcEndpointDraft = it
                            rcUrlError = null
                        },
                        placeholder = "https://www.redecanais.ca",
                        onSubmit = submitRedeCanais,
                    )
                    rcUrlError?.let { err ->
                        Text(
                            text = err,
                            fontFamily = InterFamily,
                            fontSize = 12.sp,
                            color = KairoColors.ErrorText,
                        )
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        KairoActionChip("SALVAR DOMÍNIO", onClick = submitRedeCanais)
                        if (rcEndpointDraft.isNotBlank() || settings.redecanaisEndpoint.isNotBlank()) {
                            KairoActionChip("RESTAURAR PADRÃO") {
                                rcEndpointDraft = ""
                                rcUrlError = null
                                onSetRedeCanaisEndpoint("")
                            }
                        }
                    }
                }
            }

            // 7. Armazenamento Offline & Cache Inteligente
            item {
                SettingGroup("ARMAZENAMENTO & CACHE INTELIGENTE") {
                    val totalPool = (storageStats.usedBytes + storageStats.availableDeviceBytes).coerceAtLeast(1L)
                    val pct = ((storageStats.usedBytes * 100) / totalPool).toInt().coerceIn(2, 100)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "Usado · ${formatBytes(storageStats.usedBytes)}",
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 11.sp,
                            color = KairoColors.Text,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = "Livre · ${formatBytes(storageStats.availableDeviceBytes)}",
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 11.sp,
                            color = KairoColors.SavedGreen,
                            maxLines = 1,
                        )
                    }
                    KairoProgressBar(pct)
                    Text(
                        text = "Mangás ${formatBytes(storageStats.mangaBytes)} · Animes ${formatBytes(storageStats.animeBytes)} · Cine ${formatBytes(storageStats.cineBytes)} · Áudio ${formatBytes(storageStats.audioBytes)}",
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 11.sp,
                        color = KairoColors.Muted,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "Cache · Imagens ${formatBytes(storageStats.imageCacheBytes)} · HTTP ${formatBytes(storageStats.httpCacheBytes)} · Outros ${formatBytes(storageStats.otherCacheBytes)} · Updates ${formatBytes(storageStats.updatesCacheBytes)}",
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 11.sp,
                        color = KairoColors.Muted,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "Limite do Cache Inteligente",
                        fontFamily = InterFamily,
                        fontSize = 12.sp,
                        color = KairoColors.Muted,
                    )
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        CachePreset.entries.forEach { preset ->
                            KairoFilterChip(
                                label = preset.label,
                                selected = settings.cachePreset == preset,
                                onClick = { onSetCachePreset(preset) },
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Limpeza inteligente automática",
                                fontFamily = InterFamily,
                                fontWeight = FontWeight.Medium,
                                fontSize = 13.sp,
                                color = KairoColors.Text,
                            )
                            Text(
                                text = "Poda cache se ultrapassar o limite ou espaço < 500 MB",
                                fontFamily = InterFamily,
                                fontSize = 11.sp,
                                color = KairoColors.Muted,
                            )
                        }
                        KairoFilterChip(
                            label = if (settings.autoSmartCacheClean) "ATIVA" else "MANUAL",
                            selected = settings.autoSmartCacheClean,
                            onClick = { onSetAutoSmartCacheClean(!settings.autoSmartCacheClean) },
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Pré-carregamento inteligente",
                                fontFamily = InterFamily,
                                fontWeight = FontWeight.Medium,
                                fontSize = 13.sp,
                                color = KairoColors.Text,
                            )
                            Text(
                                text = "Antecipa capas e detalhes favoritos em Wi-Fi com base no uso local",
                                fontFamily = InterFamily,
                                fontSize = 11.sp,
                                color = KairoColors.Muted,
                            )
                        }
                        KairoFilterChip(
                            label = if (settings.smartPrefetchEnabled) "ATIVO" else "DESATIVADO",
                            selected = settings.smartPrefetchEnabled,
                            onClick = { onSetSmartPrefetchEnabled(!settings.smartPrefetchEnabled) },
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Downloads de vídeo só no Wi-Fi",
                                fontFamily = InterFamily,
                                fontWeight = FontWeight.Medium,
                                fontSize = 13.sp,
                                color = KairoColors.Text,
                            )
                            Text(
                                text = "Protege seus dados móveis ao baixar filmes, séries e animes",
                                fontFamily = InterFamily,
                                fontSize = 11.sp,
                                color = KairoColors.Muted,
                            )
                        }
                        KairoFilterChip(
                            label = if (settings.videoDownloadsWifiOnly) "SÓ WI-FI" else "SEMPRE",
                            selected = settings.videoDownloadsWifiOnly,
                            onClick = { onSetVideoDownloadsWifiOnly(!settings.videoDownloadsWifiOnly) },
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        KairoActionChip("OTIMIZAR CACHE", modifier = Modifier.weight(1f), onClick = onOptimizeCache)
                        KairoActionChip("LIMPAR CACHE", modifier = Modifier.weight(1f), onClick = onClearCache)
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        KairoActionChip("APAGAR MANGÁS") {
                            pendingConfirm = PendingConfirmAction(
                                title = "Apagar mangás offline?",
                                message = "Todos os capítulos baixados (${formatBytes(storageStats.mangaBytes)}) serão removidos do aparelho.",
                                confirmLabel = "Apagar mangás",
                                onConfirm = onClearMangaDownloads,
                            )
                        }
                        KairoActionChip("APAGAR ANIMES") {
                            pendingConfirm = PendingConfirmAction(
                                title = "Apagar animes offline?",
                                message = "Todos os episódios salvos em cache (${formatBytes(storageStats.animeBytes)}) serão removidos do aparelho.",
                                confirmLabel = "Apagar animes",
                                onConfirm = onClearAnimeDownloads,
                            )
                        }
                        KairoActionChip("APAGAR CINE") {
                            pendingConfirm = PendingConfirmAction(
                                title = "Apagar filmes e séries offline?",
                                message = "Todos os filmes e episódios de séries salvos (${formatBytes(storageStats.cineBytes)}) serão removidos do aparelho.",
                                confirmLabel = "Apagar cine",
                                onConfirm = onClearCineDownloads,
                            )
                        }
                        KairoActionChip("APAGAR MÚSICAS") {
                            pendingConfirm = PendingConfirmAction(
                                title = "Apagar músicas offline?",
                                message = "Todas as faixas e podcasts baixados (${formatBytes(storageStats.audioBytes)}) serão removidos do aparelho.",
                                confirmLabel = "Apagar músicas",
                                onConfirm = onClearAudioDownloads,
                            )
                        }
                    }
                    KairoActionChip("APAGAR TODOS OS DOWNLOADS", accentActive = true) {
                        pendingConfirm = PendingConfirmAction(
                            title = "Apagar todos os downloads?",
                            message = "Todos os mangás, animes, filmes/séries e músicas salvos offline (${formatBytes(storageStats.usedBytes)}) serão removidos permanentemente.",
                            confirmLabel = "Apagar tudo",
                            onConfirm = onClearDownloads,
                        )
                    }
                }
            }

            if (library.downloadedAnimes.isNotEmpty()) {
                item {
                    SettingGroup("ANIMES EM CACHE OFFLINE (${library.downloadedAnimes.size})") {
                        library.downloadedAnimes.forEach { ep ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(ep.animeTitle, fontFamily = InterFamily, fontSize = 13.sp, color = KairoColors.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text("${ep.label} · ${formatBytes(ep.sizeBytes)}", fontFamily = JetBrainsMonoFamily, fontSize = 11.sp, color = KairoColors.Muted)
                                }
                                Box(
                                    modifier = Modifier
                                        .size(44.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { onDeleteAnimeEpisode(ep.episodeId) },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.DeleteOutline,
                                        contentDescription = "Remover episódio",
                                        tint = KairoColors.Muted,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (library.downloadedCine.isNotEmpty()) {
                item {
                    SettingGroup("CINE EM CACHE OFFLINE (${library.downloadedCine.size})") {
                        library.downloadedCine.forEach { ep ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(ep.cineTitle, fontFamily = InterFamily, fontSize = 13.sp, color = KairoColors.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text("${ep.label} · ${formatBytes(ep.sizeBytes)}", fontFamily = JetBrainsMonoFamily, fontSize = 11.sp, color = KairoColors.Muted)
                                }
                                Box(
                                    modifier = Modifier
                                        .size(44.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { onDeleteCineEpisode(ep.episodeId) },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.DeleteOutline,
                                        contentDescription = "Remover item",
                                        tint = KairoColors.Muted,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (library.downloadedChapters.isNotEmpty()) {
                item {
                    SettingGroup("CAPÍTULOS BAIXADOS (${library.downloadedChapters.size})") {
                        library.downloadedChapters.forEach { ch ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(ch.mangaTitle, fontFamily = InterFamily, fontSize = 13.sp, color = KairoColors.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text("${ch.label} · ${formatBytes(ch.sizeBytes)}", fontFamily = JetBrainsMonoFamily, fontSize = 11.sp, color = KairoColors.Muted)
                                }
                                Box(
                                    modifier = Modifier
                                        .size(44.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { onDeleteChapter(ch.chapterId) },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.DeleteOutline,
                                        contentDescription = "Apagar",
                                        tint = KairoColors.Muted,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 8. Backup & Restauração da Biblioteca (.json)
            item {
                SettingGroup("BACKUP DA BIBLIOTECA (.JSON)") {
                    Text(
                        text = "${library.favorites.size} favoritos · ${library.followedChannels.size} canais · ${library.playlists.size} playlists · ${library.savedTracks.size} faixas",
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 11.sp,
                        color = KairoColors.Muted,
                    )
                    Text(
                        text = "Exporte seus favoritos, playlists e histórico para trocar de aparelho sem perder nada (downloads offline ficam apenas no aparelho atual).",
                        fontFamily = InterFamily,
                        fontSize = 11.sp,
                        lineHeight = 16.sp,
                        color = KairoColors.Muted,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(modifier = Modifier.weight(1f)) {
                            KairoActionChip("EXPORTAR BACKUP", onClick = onExportLibraryBackup)
                        }
                        Box(modifier = Modifier.weight(1f)) {
                            KairoActionChip("RESTAURAR BACKUP", accentActive = true, onClick = onImportLibraryBackup)
                        }
                    }
                }
            }

            // 9. Diagnóstico Local (Zero Telemetria)
            item {
                SettingGroup("DIAGNÓSTICO LOCAL (ZERO TELEMETRIA)") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "${diagLines.size} eventos registrados nesta sessão",
                                fontFamily = InterFamily,
                                fontSize = 12.sp,
                                color = KairoColors.Text,
                            )
                            Text(
                                text = if (hasSavedCrash) {
                                    "Último crash salvo localmente (pronto para exportar)"
                                } else {
                                    "Nenhum crash salvo · segredos filtrados automaticamente"
                                },
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 11.sp,
                                color = if (hasSavedCrash) KairoColors.ErrorText else KairoColors.Muted,
                            )
                        }
                        KairoFilterChip(
                            label = if (showLogPreview) "OCULTAR" else "VER LOG",
                            selected = showLogPreview,
                            onClick = {
                                diagTick++
                                showLogPreview = !showLogPreview
                            },
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(modifier = Modifier.weight(1f)) {
                            KairoActionChip("COPIAR LOG") {
                                diagTick++
                                val report = KairoCrashReporter.buildFullReport(
                                    context,
                                    BuildConfig.VERSION_NAME,
                                    BuildConfig.VERSION_CODE,
                                )
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                cm?.setPrimaryClip(ClipData.newPlainText("KAIRO Log", report))
                                onShowToast("Log local copiado")
                            }
                        }
                        Box(modifier = Modifier.weight(1f)) {
                            KairoActionChip("COMPARTILHAR") {
                                diagTick++
                                val report = KairoCrashReporter.buildFullReport(
                                    context,
                                    BuildConfig.VERSION_NAME,
                                    BuildConfig.VERSION_CODE,
                                )
                                val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_SUBJECT, "KAIRO v${BuildConfig.VERSION_NAME} Diagnóstico")
                                    putExtra(Intent.EXTRA_TEXT, report)
                                }
                                runCatching {
                                    context.startActivity(Intent.createChooser(sendIntent, "Exportar log local do KAIRO"))
                                }
                            }
                        }
                        Box(modifier = Modifier.weight(0.75f)) {
                            KairoActionChip("LIMPAR") {
                                KairoCrashReporter.clearAll(context)
                                diagTick++
                                showLogPreview = false
                                onShowToast("Log local limpo")
                            }
                        }
                    }
                    if (showLogPreview) {
                        val previewText = KairoCrashReporter.buildFullReport(
                            context,
                            BuildConfig.VERSION_NAME,
                            BuildConfig.VERSION_CODE,
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(KairoColors.Bg)
                                .border(1.dp, KairoColors.Line, RoundedCornerShape(8.dp))
                                .padding(10.dp),
                        ) {
                            Text(
                                text = previewText.takeLast(2000),
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 11.sp,
                                lineHeight = 15.sp,
                                color = KairoColors.Muted,
                            )
                        }
                    }
                }
            }
        }
    }

    pendingConfirm?.let { action ->
        KairoConfirmDialog(
            title = action.title,
            message = action.message,
            confirmLabel = action.confirmLabel,
            onConfirm = action.onConfirm,
            onDismiss = { pendingConfirm = null },
        )
    }
}

private data class PendingConfirmAction(
    val title: String,
    val message: String,
    val confirmLabel: String,
    val onConfirm: () -> Unit,
)

@Composable
private fun SettingGroup(title: String, content: @Composable () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(KairoColors.Surface)
            .border(1.dp, KairoColors.Line, RoundedCornerShape(12.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = title,
            fontFamily = JetBrainsMonoFamily,
            fontSize = 11.sp,
            color = KairoColors.Muted,
        )
        content()
    }
}

/* ============================================================================
   ANIME DETAIL OVERLAY
   ============================================================================ */

@Composable
private fun ChapterBucketRow(
    totalCount: Int,
    bucketSize: Int,
    selectedBucket: Int,
    onSelect: (Int) -> Unit,
) {
    val numBuckets = (totalCount + bucketSize - 1) / bucketSize
    if (numBuckets <= 1) return
    Row(
        modifier = Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        repeat(numBuckets) { bIdx ->
            val start = bIdx * bucketSize + 1
            val end = ((bIdx + 1) * bucketSize).coerceAtMost(totalCount)
            KairoFilterChip(
                label = "$start–$end",
                selected = selectedBucket == bIdx,
                onClick = { onSelect(bIdx) },
            )
        }
    }
}

@Composable
fun AnimeDetailOverlay(
    detail: AnimeDetailData,
    isLoading: Boolean,
    errorMessage: String? = null,
    isFavorite: Boolean,
    downloadedEpisodeIds: Set<String> = emptySet(),
    downloadProgress: Map<String, Int> = emptyMap(),
    onRetry: () -> Unit = {},
    onToggleFavorite: () -> Unit,
    onSelectSeason: (AnimeSeason) -> Unit,
    onPlayEpisode: (AnimeEpisode) -> Unit,
    onDownloadEpisode: (AnimeEpisode) -> Unit = {},
    onDeleteOfflineEpisode: (String) -> Unit = {},
    onOpenRec: (AnimeItem) -> Unit,
    onClose: () -> Unit,
) {
    val accent = LocalKairoAccent.current
    val accentText = LocalKairoAccentText.current
    val anime = detail.anime
    var audioFilter by remember(anime.id, detail.selectedSeasonTid) { mutableStateOf<String?>(null) }
    var ascending by remember(anime.id) { mutableStateOf(true) }
    var selectedBucket by remember(anime.id, detail.selectedSeasonTid, audioFilter, ascending) { mutableIntStateOf(0) }

    val availableAudios = remember(detail.episodes) {
        detail.episodes.mapNotNull { it.audioType?.uppercase() }.distinct()
    }
    val orderedEpisodes = remember(detail.episodes, audioFilter, ascending) {
        val base = audioFilter?.let { af ->
            detail.episodes.filter { it.audioType.equals(af, ignoreCase = true) }
        } ?: detail.episodes
        if (ascending) base else base.reversed()
    }
    val bucketSize = 50
    val safeBucket = selectedBucket.coerceIn(0, ((orderedEpisodes.size - 1) / bucketSize).coerceAtLeast(0))
    val visibleEpisodes = remember(orderedEpisodes, safeBucket) {
        if (orderedEpisodes.size <= bucketSize) {
            orderedEpisodes
        } else {
            orderedEpisodes.drop(safeBucket * bucketSize).take(bucketSize)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(KairoColors.Bg)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            KairoBadge("ANIME · ${anime.source.uppercase()}", hot = true)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(KairoColors.Surface)
                        .border(1.dp, KairoColors.Line, RoundedCornerShape(8.dp))
                        .clickable(onClick = onToggleFavorite),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (isFavorite) Icons.Outlined.Favorite else Icons.Outlined.FavoriteBorder,
                        contentDescription = "Favoritar",
                        tint = if (isFavorite) accent else KairoColors.Text,
                        modifier = Modifier.size(18.dp),
                    )
                }
                KairoActionChip("FECHAR", onClick = onClose)
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Box(
                        modifier = Modifier
                            .width(110.dp)
                            .aspectRatio(3f / 4f)
                            .clip(RoundedCornerShape(10.dp))
                            .background(KairoColors.Skeleton)
                            .border(1.dp, KairoColors.Line, RoundedCornerShape(10.dp)),
                    ) {
                        if (!anime.posterUrl.isNullOrBlank()) {
                            AsyncImage(
                                model = anime.posterUrl,
                                contentDescription = anime.title,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(anime.title, fontFamily = InterFamily, fontWeight = FontWeight.Bold, fontSize = 18.sp, color = KairoColors.Text)
                        val meta = listOfNotNull(
                            anime.year?.toString(),
                            anime.audioMix,
                            anime.score?.let { "AniList $it%" },
                        ).joinToString(" · ")
                        if (meta.isNotEmpty()) {
                            Text(meta, fontFamily = JetBrainsMonoFamily, fontSize = 11.sp, color = KairoColors.Muted)
                        }
                        if (anime.genres.isNotEmpty()) {
                            Text(anime.genres.take(4).joinToString(" · "), fontFamily = JetBrainsMonoFamily, fontSize = 11.sp, color = accentText)
                        }
                    }
                }
            }

            if (!anime.synopsis.isNullOrBlank()) {
                item {
                    Text(
                        text = anime.synopsis,
                        fontFamily = InterFamily,
                        fontSize = 13.sp,
                        lineHeight = 19.sp,
                        color = KairoColors.Muted,
                    )
                }
            }

            if (detail.seasons.isNotEmpty()) {
                item {
                    KairoSectionHeader("Temporadas", "${detail.seasons.size} disponíveis")
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        detail.seasons.forEach { s ->
                            val isSelected = (detail.selectedSeasonTid != null && s.upstreamTid == detail.selectedSeasonTid) ||
                                (!s.targetSeriesId.isNullOrBlank() && s.targetSeriesId == anime.sfhdSeriesId) ||
                                (detail.seasons.size == 1 && detail.selectedSeasonTid == null)
                            KairoFilterChip(
                                label = s.name,
                                selected = isSelected,
                                onClick = { onSelectSeason(s) },
                            )
                        }
                    }
                }
            }

            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Episódios (${orderedEpisodes.size})",
                            fontFamily = InterFamily,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 15.sp,
                            color = KairoColors.Text,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (detail.episodes.size > 1) {
                            KairoActionChip(if (ascending) "↑ EP. 1" else "↓ RECENTES") {
                                ascending = !ascending
                            }
                        }
                    }
                    if (availableAudios.size > 1) {
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            KairoFilterChip("Todos", selected = audioFilter == null) { audioFilter = null }
                            availableAudios.forEach { aud ->
                                KairoFilterChip(aud, selected = audioFilter == aud) {
                                    audioFilter = if (audioFilter == aud) null else aud
                                }
                            }
                        }
                    }
                    if (orderedEpisodes.size > bucketSize) {
                        ChapterBucketRow(
                            totalCount = orderedEpisodes.size,
                            bucketSize = bucketSize,
                            selectedBucket = safeBucket,
                            onSelect = { selectedBucket = it },
                        )
                    }
                }
            }

            if (isLoading && detail.episodes.isEmpty()) {
                item { LoadingRow("Carregando episódios e AniList...") }
            } else if (visibleEpisodes.isEmpty()) {
                item {
                    EmptyBox(
                        message = errorMessage ?: "Nenhum episódio listado nesta fonte.",
                        actionLabel = "TENTAR NOVAMENTE",
                        onAction = onRetry,
                    )
                }
            } else {
                items(visibleEpisodes, key = { it.id }, contentType = { "anime_episode_row" }) { ep ->
                    val isEpOffline = downloadedEpisodeIds.contains(ep.id)
                    val epProg = downloadProgress[ep.id]
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(KairoColors.Surface)
                            .border(1.dp, KairoColors.Line, RoundedCornerShape(10.dp))
                            .clickable { onPlayEpisode(ep) }
                            .padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            val titlePart = ep.title?.takeIf { it.isNotBlank() }
                            Text(
                                text = "Ep. ${"%02d".format(ep.number)}" + (titlePart?.let { " · $it" } ?: ""),
                                fontFamily = InterFamily,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 14.sp,
                                color = KairoColors.Text,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = listOfNotNull(
                                    ep.audioType ?: anime.audioMix ?: "HLS",
                                    if (isEpOffline) "CACHE OFFLINE" else null,
                                ).joinToString(" · "),
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 11.sp,
                                color = if (isEpOffline) KairoColors.SavedGreen else KairoColors.Muted,
                            )
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            when {
                                epProg != null -> {
                                    Text(
                                        text = if (epProg > 0) "${epProg}%" else "...",
                                        fontFamily = JetBrainsMonoFamily,
                                        fontSize = 11.sp,
                                        color = accentText,
                                    )
                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), color = accent, strokeWidth = 2.dp)
                                }
                                isEpOffline -> {
                                    Icon(
                                        imageVector = Icons.Outlined.Check,
                                        contentDescription = "Em cache offline",
                                        tint = KairoColors.SavedGreen,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Box(
                                        modifier = Modifier
                                            .size(44.dp)
                                            .clip(RoundedCornerShape(8.dp))
                                            .clickable { onDeleteOfflineEpisode(ep.id) },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.DeleteOutline,
                                            contentDescription = "Remover cache offline",
                                            tint = KairoColors.Muted,
                                            modifier = Modifier.size(20.dp),
                                        )
                                    }
                                }
                                else -> {
                                    Box(
                                        modifier = Modifier
                                            .size(44.dp)
                                            .clip(RoundedCornerShape(8.dp))
                                            .clickable { onDownloadEpisode(ep) },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.Download,
                                            contentDescription = "Salvar episódio offline",
                                            tint = KairoColors.Muted,
                                            modifier = Modifier.size(20.dp),
                                        )
                                    }
                                }
                            }
                            KairoBadge("PLAY", hot = true)
                        }
                    }
                }
            }

            if (detail.recommendations.isNotEmpty()) {
                item {
                    KairoSectionHeader("Recomendações", "AniList")
                    Spacer(modifier = Modifier.height(8.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(detail.recommendations, key = { it.id }, contentType = { "rec_card" }) { rec ->
                            Box(
                                modifier = Modifier
                                    .width(120.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(KairoColors.Surface)
                                    .border(1.dp, KairoColors.Line, RoundedCornerShape(10.dp))
                                    .clickable { onOpenRec(rec) },
                            ) {
                                Column {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .aspectRatio(3f / 4f)
                                            .background(KairoColors.Skeleton),
                                    ) {
                                        if (!rec.posterUrl.isNullOrBlank()) {
                                            AsyncImage(model = rec.posterUrl, contentDescription = rec.title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                                        }
                                    }
                                    Text(rec.title, fontFamily = InterFamily, fontSize = 12.sp, color = KairoColors.Text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(8.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/* ============================================================================
   MANGA DETAIL OVERLAY (Idiomas + Fontes PT-BR/Fallback + Baixar Offline)
   ============================================================================ */

@Composable
fun MangaDetailOverlay(
    detail: MangaDetailData,
    isLoading: Boolean,
    errorMessage: String? = null,
    isFavorite: Boolean,
    downloadedChapterIds: Set<String>,
    downloadProgress: Map<String, ChapterDownloadProgress>,
    onRetry: () -> Unit = {},
    onToggleFavorite: () -> Unit,
    onSwitchLang: (String) -> Unit,
    onSwitchSource: (String) -> Unit,
    onOpenChapter: (MangaChapter, List<MangaChapter>) -> Unit,
    onDownloadChapter: (MangaChapter) -> Unit,
    onDownloadNext5: (List<MangaChapter>) -> Unit,
    onDeleteChapter: (String) -> Unit = {},
    onDeleteMangaOfflineChapters: (List<String>) -> Unit = {},
    onOpenRec: (MangaItem) -> Unit,
    onClose: () -> Unit,
) {
    val accent = LocalKairoAccent.current
    val accentText = LocalKairoAccentText.current
    val focus = LocalFocusManager.current
    val manga = detail.manga
    val chaptersAsc = remember(detail.chapters) { detail.chapters.reversed() }
    var sortAsc by remember(manga.id, detail.source, detail.loadedLang) { mutableStateOf(false) }
    var chapterQuery by remember(manga.id, detail.source, detail.loadedLang) { mutableStateOf("") }
    var selectedBucket by remember(manga.id, detail.source, detail.loadedLang, sortAsc) { mutableIntStateOf(0) }
    var confirmClearChapters by remember(manga.id) { mutableStateOf<List<String>?>(null) }

    val orderedChapters = remember(detail.chapters, chaptersAsc, sortAsc, chapterQuery) {
        val base = if (sortAsc) chaptersAsc else detail.chapters
        val q = chapterQuery.trim()
        if (q.isEmpty()) {
            base
        } else {
            base.filter { ch ->
                ch.number?.contains(q, ignoreCase = true) == true ||
                    ch.title?.contains(q, ignoreCase = true) == true
            }
        }
    }
    val chBucketSize = 50
    val safeChBucket = selectedBucket.coerceIn(0, ((orderedChapters.size - 1) / chBucketSize).coerceAtLeast(0))
    val visibleChapters = remember(orderedChapters, safeChBucket, chapterQuery) {
        if (chapterQuery.isNotBlank() || orderedChapters.size <= chBucketSize) {
            orderedChapters
        } else {
            orderedChapters.drop(safeChBucket * chBucketSize).take(chBucketSize)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(KairoColors.Bg)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            KairoBadge("MANGÁ · ${detail.source.uppercase()}", hot = true)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(KairoColors.Surface)
                        .border(1.dp, KairoColors.Line, RoundedCornerShape(8.dp))
                        .clickable(onClick = onToggleFavorite),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (isFavorite) Icons.Outlined.Favorite else Icons.Outlined.FavoriteBorder,
                        contentDescription = "Favoritar",
                        tint = if (isFavorite) accent else KairoColors.Text,
                        modifier = Modifier.size(18.dp),
                    )
                }
                KairoActionChip("FECHAR", onClick = onClose)
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Box(
                        modifier = Modifier
                            .width(110.dp)
                            .aspectRatio(3f / 4f)
                            .clip(RoundedCornerShape(10.dp))
                            .background(KairoColors.Skeleton)
                            .border(1.dp, KairoColors.Line, RoundedCornerShape(10.dp)),
                    ) {
                        if (!manga.coverUrl.isNullOrBlank()) {
                            AsyncImage(
                                model = manga.coverUrl,
                                contentDescription = manga.title,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(manga.title, fontFamily = InterFamily, fontWeight = FontWeight.Bold, fontSize = 18.sp, color = KairoColors.Text)
                        val meta = listOfNotNull(detail.author, manga.status, manga.year?.toString()).joinToString(" · ")
                        if (meta.isNotEmpty()) {
                            Text(meta, fontFamily = JetBrainsMonoFamily, fontSize = 11.sp, color = KairoColors.Muted)
                        }
                        if (manga.tags.isNotEmpty()) {
                            Text(manga.tags.take(4).joinToString(" · "), fontFamily = JetBrainsMonoFamily, fontSize = 11.sp, color = accentText)
                        }
                    }
                }
            }

            if (!manga.description.isNullOrBlank()) {
                item {
                    Text(
                        text = manga.description,
                        fontFamily = InterFamily,
                        fontSize = 13.sp,
                        lineHeight = 19.sp,
                        color = KairoColors.Muted,
                        maxLines = 5,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            item {
                KairoSectionHeader("Idioma & Fonte", "trocar catálogo / scan")
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    MangaProvider.LANG_PRIORITY.forEach { lang ->
                        val count = detail.langTotals[lang]
                        val label = lang.uppercase() + (count?.let { " ($it)" } ?: "")
                        KairoFilterChip(
                            label = label,
                            selected = detail.source == "mangadex" && detail.loadedLang == lang,
                            onClick = { onSwitchLang(lang) },
                        )
                    }
                    val kakaLabel = "KakaManga" + (detail.kakaAvailableCount?.let { " ($it)" } ?: " (Alt)")
                    listOf(
                        "tomato" to "Tomato",
                        "mangalivre" to "MangaLivre",
                        "mangaler" to "MangaLer",
                        "kakamanga" to kakaLabel,
                    ).forEach { (srcId, srcLabel) ->
                        KairoFilterChip(
                            label = srcLabel,
                            selected = detail.source == srcId,
                            onClick = { onSwitchSource(srcId) },
                        )
                    }
                }
            }

            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val largeFontScale = LocalDensity.current.fontScale >= 1.3f
                    val offlineChapterIdsHere = detail.chapters
                        .map { it.id }
                        .filter { downloadedChapterIds.contains(it) }
                    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                        val stackHeader = largeFontScale || maxWidth < 380.dp
                        if (stackHeader) {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = "Capítulos (${orderedChapters.size})",
                                    fontFamily = InterFamily,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 15.sp,
                                    color = KairoColors.Text,
                                )
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    if (detail.chapters.size > 1) {
                                        KairoActionChip(if (sortAsc) "↑ CAP. 1" else "↓ RECENTES") {
                                            sortAsc = !sortAsc
                                        }
                                    }
                                    if (chaptersAsc.isNotEmpty()) {
                                        KairoActionChip("BAIXAR 5", onClick = { onDownloadNext5(chaptersAsc) })
                                    }
                                    if (offlineChapterIdsHere.isNotEmpty()) {
                                        KairoActionChip(
                                            label = "LIMPAR (${offlineChapterIdsHere.size})",
                                            onClick = { confirmClearChapters = offlineChapterIdsHere },
                                        )
                                    }
                                }
                            }
                        } else {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "Capítulos (${orderedChapters.size})",
                                    fontFamily = InterFamily,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 15.sp,
                                    color = KairoColors.Text,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    if (detail.chapters.size > 1) {
                                        KairoActionChip(if (sortAsc) "↑ CAP. 1" else "↓ RECENTES") {
                                            sortAsc = !sortAsc
                                        }
                                    }
                                    if (chaptersAsc.isNotEmpty()) {
                                        KairoActionChip("BAIXAR 5", onClick = { onDownloadNext5(chaptersAsc) })
                                    }
                                    if (offlineChapterIdsHere.isNotEmpty()) {
                                        KairoActionChip(
                                            label = "LIMPAR (${offlineChapterIdsHere.size})",
                                            onClick = { confirmClearChapters = offlineChapterIdsHere },
                                        )
                                    }
                                }
                            }
                        }
                    }
                    if (detail.chapters.size > 12) {
                        KairoSearchBar(
                            value = chapterQuery,
                            onValueChange = { chapterQuery = it },
                            placeholder = "Ir para capítulo (ex: 120)...",
                            onSubmit = { focus.clearFocus() },
                        )
                    }
                    if (chapterQuery.isBlank() && orderedChapters.size > chBucketSize) {
                        ChapterBucketRow(
                            totalCount = orderedChapters.size,
                            bucketSize = chBucketSize,
                            selectedBucket = safeChBucket,
                            onSelect = { selectedBucket = it },
                        )
                    }
                }
            }

            if (isLoading && detail.chapters.isEmpty()) {
                item { LoadingRow("Carregando capítulos...") }
            } else if (visibleChapters.isEmpty()) {
                item {
                    EmptyBox(
                        message = errorMessage ?: "Nenhum capítulo encontrado neste filtro/idioma. Experimente trocar o idioma ou testar MangaLivre, MangaLer ou KakaManga.",
                        actionLabel = "TENTAR NOVAMENTE",
                        onAction = onRetry,
                    )
                }
            } else {
                items(visibleChapters, key = { it.id }, contentType = { "manga_chapter_row" }) { ch ->
                    val isOff = downloadedChapterIds.contains(ch.id)
                    val prog = downloadProgress[ch.id]
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(KairoColors.Surface)
                            .border(1.dp, KairoColors.Line, RoundedCornerShape(10.dp))
                            .clickable { onOpenChapter(ch, chaptersAsc) }
                            .padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = (ch.number?.let { "Cap. $it" } ?: "Capítulo") +
                                    (ch.title?.takeIf { it.isNotBlank() }?.let { " — $it" } ?: ""),
                                fontFamily = InterFamily,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 14.sp,
                                color = KairoColors.Text,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = listOfNotNull(ch.group, ch.lang.uppercase(), if (isOff) "OFFLINE" else null)
                                    .joinToString(" · "),
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 11.sp,
                                color = if (isOff) KairoColors.SavedGreen else KairoColors.Muted,
                                maxLines = 1,
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        if (prog != null) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    text = if (prog.indeterminate) "..." else "${prog.done}/${prog.total}",
                                    fontFamily = JetBrainsMonoFamily,
                                    fontSize = 11.sp,
                                    color = accentText,
                                )
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), color = accent, strokeWidth = 2.dp)
                            }
                        } else if (isOff) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Check,
                                    contentDescription = "Salvo offline",
                                    tint = KairoColors.SavedGreen,
                                    modifier = Modifier.size(18.dp),
                                )
                                Box(
                                    modifier = Modifier
                                        .size(44.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { onDeleteChapter(ch.id) },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.DeleteOutline,
                                        contentDescription = "Remover download",
                                        tint = KairoColors.Muted,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                            }
                        } else {
                            Box(
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { onDownloadChapter(ch) },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Download,
                                    contentDescription = "Baixar capítulo",
                                    tint = KairoColors.Muted,
                                    modifier = Modifier.size(22.dp),
                                )
                            }
                        }
                    }
                }
            }

            if (detail.recommendations.isNotEmpty()) {
                item {
                    KairoSectionHeader("Relacionados", "AniList → MangaDex")
                    Spacer(modifier = Modifier.height(8.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(detail.recommendations, key = { it.id }, contentType = { "rec_card" }) { rec ->
                            Box(
                                modifier = Modifier
                                    .width(116.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(KairoColors.Surface)
                                    .border(1.dp, KairoColors.Line, RoundedCornerShape(10.dp))
                                    .clickable { onOpenRec(rec) },
                            ) {
                                Column {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .aspectRatio(3f / 4f)
                                            .background(KairoColors.Skeleton),
                                    ) {
                                        if (!rec.coverUrl.isNullOrBlank()) {
                                            AsyncImage(model = rec.coverUrl, contentDescription = rec.title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                                        }
                                    }
                                    Text(rec.title, fontFamily = InterFamily, fontSize = 12.sp, color = KairoColors.Text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(8.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    confirmClearChapters?.let { ids ->
        KairoConfirmDialog(
            title = "Remover ${ids.size} capítulo(s) offline?",
            message = "Os capítulos baixados de ${manga.title} serão apagados deste aparelho.",
            confirmLabel = "Remover",
            onConfirm = { onDeleteMangaOfflineChapters(ids) },
            onDismiss = { confirmClearChapters = null },
        )
    }
}
