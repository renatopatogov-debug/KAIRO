package com.kairo.app.ui.overlays

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Favorite
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.kairo.app.core.ChapterDownloadProgress
import com.kairo.app.core.StorageStats
import com.kairo.app.model.AnimeEpisode
import com.kairo.app.model.AnimeItem
import com.kairo.app.model.KairoAccent
import com.kairo.app.model.KairoLibrarySnapshot
import com.kairo.app.model.KairoSettings
import com.kairo.app.model.KairoTab
import com.kairo.app.model.MangaChapter
import com.kairo.app.model.MangaItem
import com.kairo.app.model.MangaReadingMode
import com.kairo.app.model.YouTubeProviderMode
import com.kairo.app.providers.AnimeDetailData
import com.kairo.app.providers.MangaDetailData
import com.kairo.app.providers.MangaProvider
import com.kairo.app.ui.OmniSearchResult
import com.kairo.app.ui.components.EmptyBox
import com.kairo.app.ui.components.KairoBadge
import com.kairo.app.ui.components.KairoProgressBar
import com.kairo.app.ui.components.KairoSectionHeader
import com.kairo.app.ui.components.formatBytes
import com.kairo.app.ui.theme.InterFamily
import com.kairo.app.ui.theme.JetBrainsMonoFamily
import com.kairo.app.ui.theme.KairoColors
import com.kairo.app.ui.theme.LocalKairoAccent
import com.kairo.app.ui.theme.SilkscreenFamily
import com.kairo.app.ui.views.KairoActionChip
import com.kairo.app.ui.views.KairoFilterChip
import com.kairo.app.ui.views.KairoSearchBar
import com.kairo.app.ui.views.LoadingRow

/* ============================================================================
   OMNI-SEARCH OVERLAY (Contextual · Prioriza aba ativa no topo)
   ============================================================================ */

@Composable
fun OmniSearchOverlay(
    activeTab: KairoTab,
    results: List<OmniSearchResult>,
    isSearching: Boolean,
    onQueryChange: (String) -> Unit,
    onSelectResult: (OmniSearchResult) -> Unit,
    onClose: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(KairoColors.Bg.copy(alpha = 0.96f))
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            KairoSearchBar(
                value = query,
                onValueChange = {
                    query = it
                    onQueryChange(it)
                },
                placeholder = "Buscar em tudo...",
                onSubmit = { onQueryChange(query) },
                modifier = Modifier
                    .weight(1f)
                    .focusRequester(focusRequester),
            )
            KairoActionChip("ESC", onClick = onClose)
        }

        Text(
            text = "PRIORIZANDO ABA ATUAL: ${activeTab.label.uppercase()}",
            fontFamily = JetBrainsMonoFamily,
            fontSize = 10.sp,
            color = KairoColors.Muted,
        )

        if (isSearching) {
            LoadingRow("Buscando nos 4 módulos...")
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (results.isEmpty() && !isSearching) {
                item {
                    EmptyBox("Nenhum item encontrado.")
                }
            } else {
                items(results, key = { it.id }) { res ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(KairoColors.Surface)
                            .border(1.dp, KairoColors.Line, RoundedCornerShape(10.dp))
                            .clickable {
                                onClose()
                                onSelectResult(res)
                            }
                            .padding(horizontal = 12.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = res.title,
                                fontFamily = InterFamily,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 14.sp,
                                color = KairoColors.Text,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = res.subtitle,
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 11.sp,
                                color = KairoColors.Muted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        KairoBadge(res.badge, hot = res.tab == activeTab)
                    }
                }
            }
        }
    }
}

/* ============================================================================
   SETTINGS & PROVIDER ENDPOINTS OVERLAY
   ============================================================================ */

@Composable
fun SettingsOverlay(
    settings: KairoSettings,
    library: KairoLibrarySnapshot,
    storageStats: StorageStats,
    onSetAccent: (KairoAccent) -> Unit,
    onSetReadingMode: (MangaReadingMode) -> Unit,
    onSetDoh: (Boolean) -> Unit,
    onSaveProviders: (ytUrl: String, ytMode: YouTubeProviderMode, musicUrl: String) -> Unit,
    onClearCache: () -> Unit,
    onClearDownloads: () -> Unit,
    onDeleteChapter: (String) -> Unit,
    onClose: () -> Unit,
) {
    var ytUrl by remember(settings.youtubeEndpoint) { mutableStateOf(settings.youtubeEndpoint) }
    var ytMode by remember(settings.youtubeMode) { mutableStateOf(settings.youtubeMode) }
    var musicUrl by remember(settings.musicEndpoint) { mutableStateOf(settings.musicEndpoint) }
    val accent = LocalKairoAccent.current

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(KairoColors.Bg.copy(alpha = 0.96f))
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "AJUSTES // KAIRO",
                fontFamily = SilkscreenFamily,
                fontSize = 15.sp,
                color = KairoColors.Text,
            )
            KairoActionChip("FECHAR", onClick = onClose)
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                SettingGroup("COR DE DESTAQUE (AMOLED FIXO)") {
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
                }
            }

            item {
                SettingGroup("MODO DE LEITURA PADRÃO (MANGÁS)") {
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
                }
            }

            item {
                SettingGroup("PROVEDORES YOUTUBE & MÚSICA") {
                    Text(
                        text = "Modo YouTube",
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 11.sp,
                        color = KairoColors.Muted,
                    )
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        YouTubeProviderMode.entries.forEach { m ->
                            KairoFilterChip(
                                label = m.label,
                                selected = ytMode == m,
                                onClick = { ytMode = m },
                            )
                        }
                    }
                    Text(
                        text = "Endpoint Piped / Invidious",
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 11.sp,
                        color = KairoColors.Muted,
                    )
                    KairoSearchBar(
                        value = ytUrl,
                        onValueChange = { ytUrl = it },
                        placeholder = "https://pipedapi.kavin.rocks",
                        onSubmit = { onSaveProviders(ytUrl, ytMode, musicUrl) },
                    )
                    Text(
                        text = "Endpoint Música (Metrolist / Vivi / FastAPI)",
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 11.sp,
                        color = KairoColors.Muted,
                    )
                    KairoSearchBar(
                        value = musicUrl,
                        onValueChange = { musicUrl = it },
                        placeholder = "http://localhost:8000/api/music",
                        onSubmit = { onSaveProviders(ytUrl, ytMode, musicUrl) },
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(44.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(KairoColors.Text)
                            .clickable {
                                onSaveProviders(ytUrl, ytMode, musicUrl)
                                onClose()
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "SALVAR ENDPOINTS",
                            fontFamily = JetBrainsMonoFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            color = KairoColors.Bg,
                        )
                    }
                }
            }

            item {
                SettingGroup("REDE & CONTORNO DNS (MANGADEX)") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "DNS-over-HTTPS (Cloudflare 1.1.1.1)",
                                fontFamily = InterFamily,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 13.sp,
                                color = KairoColors.Text,
                            )
                            Text(
                                text = "Contorna bloqueios de operadoras no MangaDex e fontes de anime.",
                                fontFamily = InterFamily,
                                fontSize = 11.sp,
                                color = KairoColors.Muted,
                            )
                        }
                        Switch(
                            checked = settings.useDoh,
                            onCheckedChange = onSetDoh,
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = KairoColors.Text,
                                checkedTrackColor = accent,
                            ),
                        )
                    }
                }
            }

            item {
                SettingGroup("ARMAZENAMENTO LOCAL (OFFLINE)") {
                    val totalPool = (storageStats.usedBytes + storageStats.availableDeviceBytes).coerceAtLeast(1L)
                    val pct = ((storageStats.usedBytes * 100) / totalPool).toInt().coerceIn(2, 100)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("Mangás Offline", fontFamily = JetBrainsMonoFamily, fontSize = 11.sp, color = KairoColors.Muted)
                        Text(formatBytes(storageStats.mangaBytes), fontFamily = JetBrainsMonoFamily, fontSize = 11.sp, color = KairoColors.Text)
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("Músicas Offline", fontFamily = JetBrainsMonoFamily, fontSize = 11.sp, color = KairoColors.Muted)
                        Text(formatBytes(storageStats.audioBytes), fontFamily = JetBrainsMonoFamily, fontSize = 11.sp, color = KairoColors.Text)
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("Cache HTTP / Capas", fontFamily = JetBrainsMonoFamily, fontSize = 11.sp, color = KairoColors.Muted)
                        Text(formatBytes(storageStats.cacheBytes), fontFamily = JetBrainsMonoFamily, fontSize = 11.sp, color = KairoColors.Text)
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("Livre no aparelho", fontFamily = JetBrainsMonoFamily, fontSize = 11.sp, color = KairoColors.Muted)
                        Text(formatBytes(storageStats.availableDeviceBytes), fontFamily = JetBrainsMonoFamily, fontSize = 11.sp, color = KairoColors.SavedGreen)
                    }
                    KairoProgressBar(pct)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(modifier = Modifier.weight(1f)) {
                            KairoActionChip("LIMPAR CACHE", onClick = onClearCache)
                        }
                        Box(modifier = Modifier.weight(1f)) {
                            KairoActionChip("APAGAR OFFLINE", accentActive = true, onClick = onClearDownloads)
                        }
                    }
                }
            }

            if (library.downloadedChapters.isNotEmpty()) {
                item {
                    SettingGroup("CAPÍTULOS OFFLINE (${library.downloadedChapters.size})") {
                        library.downloadedChapters.forEach { ch ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(ch.mangaTitle, fontFamily = InterFamily, fontSize = 13.sp, color = KairoColors.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text("${ch.label} · ${formatBytes(ch.sizeBytes)}", fontFamily = JetBrainsMonoFamily, fontSize = 10.sp, color = KairoColors.Muted)
                                }
                                Icon(
                                    imageVector = Icons.Outlined.DeleteOutline,
                                    contentDescription = "Apagar",
                                    tint = KairoColors.Muted,
                                    modifier = Modifier
                                        .size(22.dp)
                                        .clickable { onDeleteChapter(ch.chapterId) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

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
fun AnimeDetailOverlay(
    detail: AnimeDetailData,
    isLoading: Boolean,
    isFavorite: Boolean,
    onToggleFavorite: () -> Unit,
    onSelectSeason: (Int) -> Unit,
    onPlayEpisode: (AnimeEpisode) -> Unit,
    onOpenRec: (AnimeItem) -> Unit,
    onClose: () -> Unit,
) {
    val accent = LocalKairoAccent.current
    val anime = detail.anime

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
                        .size(40.dp)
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
                            Text(anime.genres.take(4).joinToString(" · "), fontFamily = JetBrainsMonoFamily, fontSize = 10.sp, color = accent)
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

            if (detail.seasons.size > 1) {
                item {
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        detail.seasons.forEach { s ->
                            KairoFilterChip(
                                label = s.name,
                                selected = false,
                                onClick = { onSelectSeason(s.upstreamTid) },
                            )
                        }
                    }
                }
            }

            item {
                KairoSectionHeader("Episódios", "${detail.episodes.size} disponíveis")
            }

            if (isLoading && detail.episodes.isEmpty()) {
                item { LoadingRow("Carregando episódios e AniList...") }
            } else if (detail.episodes.isEmpty()) {
                item { EmptyBox("Nenhum episódio listado nesta fonte.") }
            } else {
                items(detail.episodes, key = { it.id }) { ep ->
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
                            Text(
                                text = "Episódio ${"%02d".format(ep.number)}" + (ep.title?.let { " · $it" } ?: ""),
                                fontFamily = InterFamily,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 14.sp,
                                color = KairoColors.Text,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = ep.audioType ?: anime.audioMix ?: "HLS",
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 11.sp,
                                color = KairoColors.Muted,
                            )
                        }
                        KairoBadge("PLAY", hot = true)
                    }
                }
            }

            if (detail.recommendations.isNotEmpty()) {
                item {
                    KairoSectionHeader("Recomendações", "AniList")
                    Spacer(modifier = Modifier.height(8.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(detail.recommendations, key = { it.id }) { rec ->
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
   MANGA DETAIL OVERLAY (Idiomas + KakaManga Fallback + Baixar Offline)
   ============================================================================ */

@Composable
fun MangaDetailOverlay(
    detail: MangaDetailData,
    isLoading: Boolean,
    isFavorite: Boolean,
    downloadedChapterIds: Set<String>,
    downloadProgress: Map<String, ChapterDownloadProgress>,
    onToggleFavorite: () -> Unit,
    onSwitchLang: (String) -> Unit,
    onSwitchKakaFallback: () -> Unit,
    onOpenChapter: (MangaChapter, List<MangaChapter>) -> Unit,
    onDownloadChapter: (MangaChapter) -> Unit,
    onDownloadNext5: (List<MangaChapter>) -> Unit,
    onOpenRec: (MangaItem) -> Unit,
    onClose: () -> Unit,
) {
    val accent = LocalKairoAccent.current
    val manga = detail.manga
    val chaptersAsc = remember(detail.chapters) { detail.chapters.reversed() }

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
                        .size(40.dp)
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
                            Text(manga.tags.take(4).joinToString(" · "), fontFamily = JetBrainsMonoFamily, fontSize = 10.sp, color = accent)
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
                    KairoFilterChip(
                        label = "KakaManga (2ª Fonte)",
                        selected = detail.source == "kakamanga",
                        onClick = onSwitchKakaFallback,
                    )
                }
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Capítulos (${detail.chapters.size})",
                        fontFamily = InterFamily,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 15.sp,
                        color = KairoColors.Text,
                    )
                    if (chaptersAsc.isNotEmpty()) {
                        KairoActionChip("BAIXAR PRÓX. 5", onClick = { onDownloadNext5(chaptersAsc) })
                    }
                }
            }

            if (isLoading && detail.chapters.isEmpty()) {
                item { LoadingRow("Carregando capítulos...") }
            } else if (detail.chapters.isEmpty()) {
                item { EmptyBox("Nenhum capítulo encontrado neste idioma. Experimente trocar para EN ou KakaManga.") }
            } else {
                items(detail.chapters, key = { it.id }) { ch ->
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
                                fontSize = 10.sp,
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
                                    fontSize = 10.sp,
                                    color = accent,
                                )
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), color = accent, strokeWidth = 2.dp)
                            }
                        } else {
                            Icon(
                                imageVector = if (isOff) Icons.Outlined.Check else Icons.Outlined.Download,
                                contentDescription = "Baixar capítulo",
                                tint = if (isOff) KairoColors.SavedGreen else KairoColors.Muted,
                                modifier = Modifier
                                    .size(22.dp)
                                    .clickable { if (!isOff) onDownloadChapter(ch) },
                            )
                        }
                    }
                }
            }

            if (detail.recommendations.isNotEmpty()) {
                item {
                    KairoSectionHeader("Relacionados", "AniList → MangaDex")
                    Spacer(modifier = Modifier.height(8.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(detail.recommendations, key = { it.id }) { rec ->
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
}
