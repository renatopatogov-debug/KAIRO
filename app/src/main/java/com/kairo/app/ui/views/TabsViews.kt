package com.kairo.app.ui.views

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
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil3.compose.AsyncImage
import com.kairo.app.core.ActiveDownloadItem
import com.kairo.app.core.AudioSessionState
import com.kairo.app.core.FailedDownloadItem
import com.kairo.app.core.FavoritePolicy
import com.kairo.app.model.AnimeAudioPref
import com.kairo.app.model.AnimeItem
import com.kairo.app.model.ContinueItem
import com.kairo.app.model.ContinueMediaType
import com.kairo.app.model.DownloadedAnimeEpisode
import com.kairo.app.model.DownloadedCineEpisode
import com.kairo.app.model.DownloadedMangaChapter
import com.kairo.app.model.FavoriteItem
import com.kairo.app.model.FollowedChannel
import com.kairo.app.model.KairoLibrarySnapshot
import com.kairo.app.model.KairoSettings
import com.kairo.app.model.MangaItem
import com.kairo.app.model.MusicTrack
import com.kairo.app.model.YouTubeChannelDetail
import com.kairo.app.model.YouTubeVideo
import com.kairo.app.providers.AnimeCategory
import com.kairo.app.providers.MangaFilter
import com.kairo.app.ui.components.EmptyBox
import com.kairo.app.ui.components.KairoBadge
import com.kairo.app.ui.components.KairoConfirmDialog
import com.kairo.app.ui.components.KairoProgressBar
import com.kairo.app.ui.components.KairoPullRefreshContainer
import com.kairo.app.ui.components.KairoSectionHeader
import com.kairo.app.ui.components.PosterArtCard
import com.kairo.app.ui.components.formatBytes
import com.kairo.app.ui.components.kairoFocusRing
import com.kairo.app.ui.theme.InterFamily
import com.kairo.app.ui.theme.JetBrainsMonoFamily
import com.kairo.app.ui.theme.KairoColors
import com.kairo.app.ui.theme.LocalKairoAccent
import com.kairo.app.ui.theme.LocalKairoAccentText
import com.kairo.app.ui.theme.LocalKairoLowPower
import kotlinx.coroutines.launch

/* ============================================================================
   1. HOME TAB (Continuar de onde parou + Áudio Rápido + Offline Agregado)
   ============================================================================ */

@Composable
fun HomeTabView(
    listState: LazyListState,
    library: KairoLibrarySnapshot,
    offlineMode: Boolean,
    activeDownloads: List<ActiveDownloadItem> = emptyList(),
    failedDownloads: List<FailedDownloadItem> = emptyList(),
    audioState: AudioSessionState,
    onCancelDownload: (String) -> Unit = {},
    onCancelAllDownloads: () -> Unit = {},
    onRetryFailedDownload: (String) -> Unit = {},
    onDismissFailedDownload: (String) -> Unit = {},
    onResumeContinue: (ContinueItem) -> Unit,
    onRemoveContinue: (String) -> Unit = {},
    onClearContinueHistory: () -> Unit = {},
    onOpenOfflineManga: (DownloadedMangaChapter) -> Unit,
    onOpenOfflineAnime: (DownloadedAnimeEpisode) -> Unit = {},
    onOpenOfflineCine: (DownloadedCineEpisode) -> Unit = {},
    onDeleteOfflineChapter: (String) -> Unit = {},
    onDeleteOfflineAnime: (String) -> Unit = {},
    onDeleteOfflineCine: (String) -> Unit = {},
    onPlayTrack: (List<MusicTrack>, Int) -> Unit,
    onOpenFavorite: (FavoriteItem) -> Unit,
    onRemoveFavorite: (String) -> Unit = {},
    bottomPaddingDp: Int,
    onExploreOtaku: () -> Unit = {},
    onExploreMusic: () -> Unit = {},
    onDisableOffline: (() -> Unit)? = null,
) {
    val accent = LocalKairoAccent.current
    val accentText = LocalKairoAccentText.current
    var confirmClearContinue by remember { mutableStateOf(false) }
    var favTypeFilter by rememberSaveable { mutableStateOf<ContinueMediaType?>(null) }
    var showAllFavorites by rememberSaveable { mutableStateOf(false) }
    val visibleFavoritesPool = remember(
        library.favorites,
        library.downloadedChapters,
        library.downloadedAnimes,
        library.downloadedCine,
        offlineMode,
    ) {
        FavoritePolicy.filterFavorites(library, filterType = null, offlineMode = offlineMode)
    }
    val activeFavFilter = favTypeFilter?.takeIf { type ->
        visibleFavoritesPool.any { it.mediaType == type }
    }
    val filteredFavorites = remember(visibleFavoritesPool, activeFavFilter) {
        if (activeFavFilter == null) visibleFavoritesPool
        else visibleFavoritesPool.filter { it.mediaType == activeFavFilter }
    }
    val downloadedMangaMap = remember(library.downloadedChapters) {
        library.downloadedChapters.groupBy { it.mangaId }
    }
    val downloadedAudioTracks = remember(library.downloadedAudio) {
        library.downloadedAudio.map { d ->
            MusicTrack(
                id = d.trackId,
                title = d.title,
                artist = d.artist,
                durationText = d.durationText,
                artworkUrl = d.artworkUrl,
                source = "offline",
            )
        }
    }

    val continueVisible = remember(library.continueItems, offlineMode, library.downloadedChapters, library.downloadedAnimes, library.downloadedCine) {
        if (!offlineMode) {
            library.continueItems
        } else {
            library.continueItems.filter { item ->
                (item.mediaType == ContinueMediaType.MANGA &&
                    item.mangaChapterId != null &&
                    library.downloadedChapters.any { it.chapterId == item.mangaChapterId }) ||
                    (item.mediaType == ContinueMediaType.ANIME &&
                        item.animeEpisodeId != null &&
                        library.downloadedAnimes.any { it.episodeId == item.animeEpisodeId }) ||
                    (item.mediaType == ContinueMediaType.CINE &&
                        item.cineEpisodeId != null &&
                        library.downloadedCine.any { it.episodeId == item.cineEpisodeId })
            }
        }
    }

    val quickTracks = remember(library.savedTracks, downloadedAudioTracks, offlineMode) {
        if (offlineMode) downloadedAudioTracks else library.savedTracks.take(4)
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = bottomPaddingDp.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        if (activeDownloads.isNotEmpty()) {
            item(key = "active_downloads_header") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(modifier = Modifier.weight(1f)) {
                        KairoSectionHeader(
                            title = "Baixando Agora",
                            meta = "${activeDownloads.size} em segundo plano",
                        )
                    }
                    if (activeDownloads.size >= 2) {
                        Spacer(modifier = Modifier.width(8.dp))
                        KairoActionChip("CANCELAR TODOS", onClick = onCancelAllDownloads)
                    }
                }
            }
            items(activeDownloads, key = { "act_${it.id}" }, contentType = { "active_download_card" }) { dl ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(KairoColors.Surface)
                        .border(1.dp, accent.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
                        .padding(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(width = 48.dp, height = 64.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(KairoColors.Bg),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (!dl.coverUrl.isNullOrBlank()) {
                            AsyncImage(
                                model = dl.coverUrl,
                                contentDescription = dl.title,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                        } else {
                            CircularProgressIndicator(
                                color = accent,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            KairoBadge(dl.kind, hot = true)
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = dl.progressPercent?.let { "$it%" } ?: dl.statusText,
                                    fontFamily = JetBrainsMonoFamily,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 11.sp,
                                    color = accentText,
                                )
                                Box(
                                    modifier = Modifier
                                        .size(32.dp)
                                        .clip(CircleShape)
                                        .clickable { onCancelDownload(dl.id) },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(24.dp)
                                            .clip(CircleShape)
                                            .background(KairoColors.Bg)
                                            .border(1.dp, KairoColors.LineStrong, CircleShape),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.Close,
                                            contentDescription = "Cancelar download",
                                            tint = KairoColors.Muted,
                                            modifier = Modifier.size(13.dp),
                                        )
                                    }
                                }
                            }
                        }
                        Text(
                            text = dl.title,
                            fontFamily = InterFamily,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp,
                            color = KairoColors.Text,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = dl.subtitle,
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 11.sp,
                            color = KairoColors.Muted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val pct = dl.progressPercent
                        if (pct != null) {
                            LinearProgressIndicator(
                                progress = { (pct / 100f).coerceIn(0f, 1f) },
                                color = accent,
                                trackColor = KairoColors.Line,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(4.dp)
                                    .clip(RoundedCornerShape(2.dp)),
                            )
                        } else {
                            LinearProgressIndicator(
                                color = accent,
                                trackColor = KairoColors.Line,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(4.dp)
                                    .clip(RoundedCornerShape(2.dp)),
                            )
                        }
                    }
                }
            }
        }

        if (failedDownloads.isNotEmpty()) {
            item(key = "failed_downloads_preview") {
                KairoSectionHeader(
                    title = "Falha no Download",
                    meta = "${failedDownloads.size} pendente(s)",
                )
                Spacer(modifier = Modifier.height(10.dp))
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    failedDownloads.forEach { f ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(KairoColors.Surface)
                                .border(1.dp, Color(0xFFCF6679).copy(alpha = 0.55f), RoundedCornerShape(12.dp))
                                .padding(12.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                KairoBadge(f.kind, hot = false)
                                Text(
                                    text = f.title,
                                    fontFamily = InterFamily,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 13.sp,
                                    color = KairoColors.Text,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "${f.subtitle} · ${f.errorReason}",
                                    fontFamily = JetBrainsMonoFamily,
                                    fontSize = 11.sp,
                                    color = Color(0xFFCF6679),
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            KairoActionChip("TENTAR", onClick = { onRetryFailedDownload(f.id) })
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(CircleShape)
                                    .clickable { onDismissFailedDownload(f.id) },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Close,
                                    contentDescription = "Dispensar erro",
                                    tint = KairoColors.Muted,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    }
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(modifier = Modifier.weight(1f)) {
                    KairoSectionHeader(
                        title = if (offlineMode) "Disponível Offline" else "Continuar de onde parou",
                        meta = if (offlineMode) "armazenamento local" else "${continueVisible.size} recentes",
                    )
                }
                if (!offlineMode && continueVisible.isNotEmpty()) {
                    Spacer(modifier = Modifier.width(8.dp))
                    KairoActionChip("APAGAR TUDO") { confirmClearContinue = true }
                }
            }
            Spacer(modifier = Modifier.height(10.dp))

            if (continueVisible.isNotEmpty()) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(continueVisible, key = { it.id }, contentType = { "continue_card" }) { item ->
                        val isSavedOffline = (item.mangaChapterId != null &&
                            library.downloadedChapters.any { it.chapterId == item.mangaChapterId }) ||
                            (item.animeEpisodeId != null &&
                                library.downloadedAnimes.any { it.episodeId == item.animeEpisodeId }) ||
                            (item.cineEpisodeId != null &&
                                library.downloadedCine.any { it.episodeId == item.cineEpisodeId })
                        ContinueResumeCard(
                            item = item,
                            isOffline = isSavedOffline,
                            onClick = { onResumeContinue(item) },
                            onRemove = if (!offlineMode) ({ onRemoveContinue(item.id) }) else null,
                        )
                    }
                }
            } else if (offlineMode && library.downloadedChapters.isNotEmpty()) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(library.downloadedChapters, key = { it.chapterId }, contentType = { "offline_chapter_card" }) { ch ->
                        Column(
                            modifier = Modifier
                                .width(220.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(KairoColors.Surface)
                                .border(1.dp, KairoColors.Line, RoundedCornerShape(12.dp))
                                .clickable { onOpenOfflineManga(ch) }
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                KairoBadge("MANGÁ", hot = true)
                                KairoBadge("OFFLINE", saved = true)
                            }
                            Column {
                                Text(
                                    text = ch.mangaTitle,
                                    fontFamily = InterFamily,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 14.sp,
                                    color = KairoColors.Text,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "${ch.label} · ${formatBytes(ch.sizeBytes)}",
                                    fontFamily = JetBrainsMonoFamily,
                                    fontSize = 11.sp,
                                    color = KairoColors.Muted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            KairoProgressBar(100)
                        }
                    }
                }
            } else {
                EmptyBox(
                    message = if (offlineMode) {
                        "Nenhum capítulo de mangá ou faixa baixada offline ainda."
                    } else {
                        "Seu histórico local aparecerá aqui assim que você assistir um vídeo/anime ou ler um capítulo de mangá."
                    },
                    actionLabel = if (offlineMode && onDisableOffline != null) {
                        "DESATIVAR MODO OFFLINE"
                    } else if (!offlineMode) {
                        "EXPLORAR OTAKU"
                    } else {
                        null
                    },
                    onAction = if (offlineMode) onDisableOffline else onExploreOtaku,
                )
            }
        }

        if (offlineMode && downloadedMangaMap.isNotEmpty()) {
            item {
                KairoSectionHeader(
                    title = "Capítulos Baixados",
                    meta = "${library.downloadedChapters.size} salvos",
                )
                Spacer(modifier = Modifier.height(10.dp))
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    library.downloadedChapters.forEach { ch ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(KairoColors.Surface)
                                .border(1.dp, KairoColors.Line, RoundedCornerShape(10.dp))
                                .clickable { onOpenOfflineManga(ch) }
                                .padding(12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = ch.mangaTitle,
                                    fontFamily = InterFamily,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 14.sp,
                                    color = KairoColors.Text,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "${ch.label} · ${ch.pageCount} págs · ${formatBytes(ch.sizeBytes)}",
                                    fontFamily = JetBrainsMonoFamily,
                                    fontSize = 11.sp,
                                    color = KairoColors.Muted,
                                )
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                KairoBadge("LER", saved = true)
                                Box(
                                    modifier = Modifier
                                        .size(44.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { onDeleteOfflineChapter(ch.chapterId) },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.DeleteOutline,
                                        contentDescription = "Remover capítulo offline",
                                        tint = KairoColors.Muted,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        if (offlineMode && library.downloadedAnimes.isNotEmpty()) {
            item {
                KairoSectionHeader(
                    title = "Animes em Cache Offline",
                    meta = "${library.downloadedAnimes.size} episódios",
                )
                Spacer(modifier = Modifier.height(10.dp))
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    library.downloadedAnimes.forEach { ep ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(KairoColors.Surface)
                                .border(1.dp, KairoColors.Line, RoundedCornerShape(10.dp))
                                .clickable { onOpenOfflineAnime(ep) }
                                .padding(12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = ep.animeTitle,
                                    fontFamily = InterFamily,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 14.sp,
                                    color = KairoColors.Text,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "${ep.label} · ${formatBytes(ep.sizeBytes)}",
                                    fontFamily = JetBrainsMonoFamily,
                                    fontSize = 11.sp,
                                    color = KairoColors.Muted,
                                )
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                KairoBadge("ASSISTIR", saved = true)
                                Box(
                                    modifier = Modifier
                                        .size(44.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { onDeleteOfflineAnime(ep.episodeId) },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.DeleteOutline,
                                        contentDescription = "Remover episódio offline",
                                        tint = KairoColors.Muted,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        if (offlineMode && library.downloadedCine.isNotEmpty()) {
            item {
                KairoSectionHeader(
                    title = "Cine em Cache Offline",
                    meta = "${library.downloadedCine.size} itens",
                )
                Spacer(modifier = Modifier.height(10.dp))
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    library.downloadedCine.forEach { ep ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(KairoColors.Surface)
                                .border(1.dp, KairoColors.Line, RoundedCornerShape(10.dp))
                                .clickable { onOpenOfflineCine(ep) }
                                .padding(12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = ep.cineTitle,
                                    fontFamily = InterFamily,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 14.sp,
                                    color = KairoColors.Text,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "${ep.label} · ${formatBytes(ep.sizeBytes)}",
                                    fontFamily = JetBrainsMonoFamily,
                                    fontSize = 11.sp,
                                    color = KairoColors.Muted,
                                )
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                KairoBadge("ASSISTIR", saved = true)
                                Box(
                                    modifier = Modifier
                                        .size(44.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { onDeleteOfflineCine(ep.episodeId) },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.DeleteOutline,
                                        contentDescription = "Remover item offline",
                                        tint = KairoColors.Muted,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        item {
            KairoSectionHeader(
                title = "Áudio Rápido",
                meta = "${quickTracks.size} faixas",
            )
            Spacer(modifier = Modifier.height(10.dp))
            if (quickTracks.isEmpty()) {
                EmptyBox(
                    message = if (offlineMode) {
                        "Nenhuma música salva para reprodução offline."
                    } else {
                        "Busque e reproduza faixas na aba Música para acesso rápido aqui."
                    },
                    actionLabel = if (offlineMode && onDisableOffline != null) {
                        "DESATIVAR MODO OFFLINE"
                    } else if (!offlineMode) {
                        "ABRIR MÚSICA"
                    } else {
                        null
                    },
                    onAction = if (offlineMode) onDisableOffline else onExploreMusic,
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    quickTracks.forEachIndexed { idx, track ->
                        val isPlayingThis = audioState.currentTrack?.id == track.id
                        TrackRowItem(
                            indexText = "▶",
                            track = track,
                            isCurrent = isPlayingThis,
                            isOffline = library.downloadedAudio.any { it.trackId == track.id },
                            onClick = { onPlayTrack(quickTracks, idx) },
                        )
                    }
                }
            }
        }

        if (visibleFavoritesPool.isNotEmpty()) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(modifier = Modifier.weight(1f)) {
                        KairoSectionHeader(
                            title = if (offlineMode) "Favoritos offline" else "Favoritos",
                            meta = if (filteredFavorites.size != visibleFavoritesPool.size) {
                                "${filteredFavorites.size}/${visibleFavoritesPool.size} itens"
                            } else {
                                "${visibleFavoritesPool.size} itens"
                            },
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    KairoActionChip("VER TODOS") { showAllFavorites = true }
                }
                val animeCount = visibleFavoritesPool.count { it.mediaType == ContinueMediaType.ANIME }
                val cineCount = visibleFavoritesPool.count { it.mediaType == ContinueMediaType.CINE }
                val mangaCount = visibleFavoritesPool.count { it.mediaType == ContinueMediaType.MANGA }
                val availableTypes = listOfNotNull(
                    ContinueMediaType.ANIME.takeIf { animeCount > 0 }?.let { it to "Animes ($animeCount)" },
                    ContinueMediaType.CINE.takeIf { cineCount > 0 }?.let { it to "Cine ($cineCount)" },
                    ContinueMediaType.MANGA.takeIf { mangaCount > 0 }?.let { it to "Mangás ($mangaCount)" },
                )
                if (availableTypes.size > 1) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        KairoFilterChip(
                            label = "Todos (${visibleFavoritesPool.size})",
                            selected = activeFavFilter == null,
                            onClick = { favTypeFilter = null },
                        )
                        availableTypes.forEach { (type, label) ->
                            KairoFilterChip(
                                label = label,
                                selected = activeFavFilter == type,
                                onClick = { favTypeFilter = if (activeFavFilter == type) null else type },
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(filteredFavorites, key = { it.id }, contentType = { "favorite_card" }) { fav ->
                        FavoritePosterCard(
                            fav = fav,
                            hasOffline = FavoritePolicy.hasOfflineDownload(fav, library),
                            progressLabel = FavoritePolicy.continueProgressLabel(fav, library),
                            onClick = { onOpenFavorite(fav) },
                            onRemove = { onRemoveFavorite(fav.id) },
                            modifier = Modifier.width(126.dp),
                        )
                    }
                }
            }
        }

        item {
            Spacer(modifier = Modifier.height(4.dp))
        }
    }

    if (confirmClearContinue) {
        KairoConfirmDialog(
            title = "Apagar histórico?",
            message = "Remover todos os ${continueVisible.size} itens de \"Continuar de onde parou\"?",
            confirmLabel = "Apagar tudo",
            onConfirm = {
                onClearContinueHistory()
                confirmClearContinue = false
            },
            onDismiss = { confirmClearContinue = false },
        )
    }

    if (showAllFavorites) {
        AllFavoritesModal(
            library = library,
            offlineMode = offlineMode,
            initialFilter = activeFavFilter,
            onDismiss = { showAllFavorites = false },
            onOpenFavorite = { fav ->
                showAllFavorites = false
                onOpenFavorite(fav)
            },
            onRemoveFavorite = onRemoveFavorite,
        )
    }
}

@Composable
private fun FavoritePosterCard(
    fav: FavoriteItem,
    hasOffline: Boolean,
    progressLabel: String?,
    onClick: () -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val favBadge = when (fav.mediaType) {
        ContinueMediaType.MANGA -> "MANGÁ"
        ContinueMediaType.ANIME -> "ANIME"
        ContinueMediaType.CINE -> "CINE"
        ContinueMediaType.YOUTUBE -> "YOUTUBE"
    }
    val subLabel = progressLabel ?: when {
        hasOffline -> "Disponível offline"
        fav.mediaType == ContinueMediaType.CINE -> if (fav.isMovie) "Filme" else "Série"
        fav.mediaType == ContinueMediaType.ANIME -> "Anime"
        fav.mediaType == ContinueMediaType.MANGA -> "Mangá"
        else -> "Favorito"
    }
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(KairoColors.Surface)
            .border(1.dp, KairoColors.Line, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(3f / 4f)
                .background(KairoColors.Skeleton),
        ) {
            if (!fav.coverUrl.isNullOrBlank()) {
                AsyncImage(
                    model = fav.coverUrl,
                    contentDescription = fav.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            KairoBadge(
                text = favBadge,
                hot = fav.mediaType != ContinueMediaType.YOUTUBE,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(6.dp),
            )
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .size(34.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onRemove),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(24.dp)
                        .clip(CircleShape)
                        .background(Color(0xCC0D0E12))
                        .border(1.dp, KairoColors.LineStrong, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = "Remover ${fav.title} dos favoritos",
                        tint = KairoColors.Text,
                        modifier = Modifier.size(12.dp),
                    )
                }
            }
            if (hasOffline) {
                KairoBadge(
                    text = "OFFLINE",
                    saved = true,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(6.dp),
                )
            }
        }
        Column(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = fav.title,
                fontFamily = InterFamily,
                fontWeight = FontWeight.SemiBold,
                fontSize = 12.sp,
                color = KairoColors.Text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subLabel,
                fontFamily = JetBrainsMonoFamily,
                fontSize = 10.sp,
                color = if (progressLabel != null) KairoColors.Text.copy(alpha = 0.78f) else KairoColors.Muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun AllFavoritesModal(
    library: KairoLibrarySnapshot,
    offlineMode: Boolean,
    initialFilter: ContinueMediaType?,
    onDismiss: () -> Unit,
    onOpenFavorite: (FavoriteItem) -> Unit,
    onRemoveFavorite: (String) -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var filterType by rememberSaveable { mutableStateOf(initialFilter) }
    var offlineOnly by rememberSaveable { mutableStateOf(offlineMode) }
    val focus = LocalFocusManager.current
    val hasAnyOfflineFavorite = remember(
        library.favorites,
        library.downloadedChapters,
        library.downloadedAnimes,
        library.downloadedCine,
    ) {
        library.favorites.any { FavoritePolicy.hasOfflineDownload(it, library) }
    }
    val effectiveOfflineOnly = offlineOnly && hasAnyOfflineFavorite
    val basePool = remember(
        library.favorites,
        library.downloadedChapters,
        library.downloadedAnimes,
        library.downloadedCine,
        offlineMode,
        effectiveOfflineOnly,
    ) {
        FavoritePolicy.filterFavorites(
            library = library,
            filterType = null,
            query = "",
            offlineMode = offlineMode || effectiveOfflineOnly,
        )
    }
    val effectiveFilter = filterType?.takeIf { type -> basePool.any { it.mediaType == type } }
    val displayed = remember(
        library.favorites,
        library.downloadedChapters,
        library.downloadedAnimes,
        library.downloadedCine,
        effectiveFilter,
        query,
        offlineMode,
        effectiveOfflineOnly,
    ) {
        FavoritePolicy.filterFavorites(
            library = library,
            filterType = effectiveFilter,
            query = query,
            offlineMode = offlineMode || effectiveOfflineOnly,
        )
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(KairoColors.Bg)
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(modifier = Modifier.weight(1f)) {
                    KairoSectionHeader(
                        title = if (offlineMode) "Favoritos offline" else "Todos os Favoritos",
                        meta = "${displayed.size} exibidos",
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                KairoActionChip("FECHAR", onClick = onDismiss)
            }

            KairoSearchBar(
                value = query,
                onValueChange = { query = it },
                placeholder = "Buscar nos favoritos...",
                onSubmit = { focus.clearFocus() },
            )

            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                KairoFilterChip(
                    label = "Todos (${basePool.size})",
                    selected = effectiveFilter == null,
                    onClick = { filterType = null },
                )
                val animeCount = basePool.count { it.mediaType == ContinueMediaType.ANIME }
                val cineCount = basePool.count { it.mediaType == ContinueMediaType.CINE }
                val mangaCount = basePool.count { it.mediaType == ContinueMediaType.MANGA }
                if (animeCount > 0) {
                    KairoFilterChip(
                        label = "Animes ($animeCount)",
                        selected = effectiveFilter == ContinueMediaType.ANIME,
                        onClick = {
                            filterType = if (effectiveFilter == ContinueMediaType.ANIME) null else ContinueMediaType.ANIME
                        },
                    )
                }
                if (cineCount > 0) {
                    KairoFilterChip(
                        label = "Cine ($cineCount)",
                        selected = effectiveFilter == ContinueMediaType.CINE,
                        onClick = {
                            filterType = if (effectiveFilter == ContinueMediaType.CINE) null else ContinueMediaType.CINE
                        },
                    )
                }
                if (mangaCount > 0) {
                    KairoFilterChip(
                        label = "Mangás ($mangaCount)",
                        selected = effectiveFilter == ContinueMediaType.MANGA,
                        onClick = {
                            filterType = if (effectiveFilter == ContinueMediaType.MANGA) null else ContinueMediaType.MANGA
                        },
                    )
                }
                if (!offlineMode && hasAnyOfflineFavorite) {
                    KairoFilterChip(
                        label = "Offline",
                        selected = effectiveOfflineOnly,
                        onClick = { offlineOnly = !effectiveOfflineOnly },
                    )
                }
            }

            if (displayed.isEmpty()) {
                EmptyBox(
                    when {
                        query.isNotBlank() -> "Nenhum favorito encontrado para \"$query\"."
                        offlineMode -> "Nenhum favorito possui episódios ou capítulos salvos offline."
                        library.favorites.isEmpty() -> "Você ainda não adicionou nenhum favorito."
                        else -> "Nenhum favorito nessa categoria."
                    },
                )
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(140.dp),
                    modifier = Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(bottom = 16.dp),
                ) {
                    items(displayed, key = { it.id }, contentType = { "favorite_modal_card" }) { fav ->
                        FavoritePosterCard(
                            fav = fav,
                            hasOffline = FavoritePolicy.hasOfflineDownload(fav, library),
                            progressLabel = FavoritePolicy.continueProgressLabel(fav, library),
                            onClick = { onOpenFavorite(fav) },
                            onRemove = { onRemoveFavorite(fav.id) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ContinueResumeCard(
    item: ContinueItem,
    isOffline: Boolean,
    onClick: () -> Unit,
    onRemove: (() -> Unit)? = null,
) {
    val label = when (item.mediaType) {
        ContinueMediaType.MANGA -> "MANGÁ"
        ContinueMediaType.ANIME -> "ANIME"
        ContinueMediaType.CINE -> "CINE"
        ContinueMediaType.YOUTUBE -> "YOUTUBE"
    }
    Column(
        modifier = Modifier
            .width(228.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(KairoColors.Surface)
            .border(1.dp, KairoColors.Line, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            KairoBadge(label, hot = item.mediaType != ContinueMediaType.YOUTUBE)
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (isOffline) {
                    KairoBadge("OFFLINE", saved = true)
                } else {
                    KairoBadge("${item.progressPercent}%")
                }
                if (onRemove != null) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .clickable(onClick = onRemove),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .background(KairoColors.Bg)
                                .border(1.dp, KairoColors.LineStrong, CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Close,
                                contentDescription = "Remover do histórico",
                                tint = KairoColors.Muted,
                                modifier = Modifier.size(13.dp),
                            )
                        }
                    }
                }
            }
        }
        Column {
            Text(
                text = item.title,
                fontFamily = InterFamily,
                fontWeight = FontWeight.SemiBold,
                fontSize = 14.sp,
                lineHeight = 18.sp,
                color = KairoColors.Text,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = item.subtitle,
                fontFamily = JetBrainsMonoFamily,
                fontSize = 11.sp,
                color = KairoColors.Muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        KairoProgressBar(item.progressPercent)
    }
}

/* ============================================================================
   2. YOUTUBE TAB (Conta Google + RSS Inscritos + Histórico + Fila + Busca)
   ============================================================================ */

@Composable
fun YouTubeTabView(
    listState: LazyListState,
    offlineMode: Boolean,
    googleConnected: Boolean,
    library: KairoLibrarySnapshot,
    feed: List<YouTubeVideo>,
    accountHistory: List<YouTubeVideo>,
    accountWatchLater: List<YouTubeVideo>,
    accountLikedVideos: List<YouTubeVideo> = emptyList(),
    accountChannels: List<FollowedChannel> = emptyList(),
    searchResults: List<YouTubeVideo>,
    channelResults: List<FollowedChannel>,
    recentSearches: List<String> = emptyList(),
    isLoading: Boolean,
    errorMessage: String? = null,
    onRetrySearch: () -> Unit = {},
    onSearch: (String) -> Unit,
    onClearSearchHistory: () -> Unit = {},
    onFollowInput: (String) -> Unit,
    onToggleFollow: (FollowedChannel) -> Unit,
    onOpenChannel: (FollowedChannel) -> Unit = {},
    onOpenChannelFromVideo: (YouTubeVideo) -> Unit = {},
    onToggleQueue: (YouTubeVideo) -> Unit,
    onRefreshFeed: () -> Unit,
    onPlayVideo: (YouTubeVideo) -> Unit,
    onRemoveYouTubeHistory: (String) -> Unit = {},
    onClearYouTubeHistory: () -> Unit = {},
    onConnectGoogle: () -> Unit,
    onDisableOffline: (() -> Unit)? = null,
    bottomPaddingDp: Int,
) {
    // 0: Buscar (first & always accessible via top search bar), 1: Inscritos, 2: Histórico, 3: Fila
    var subTab by rememberSaveable {
        mutableIntStateOf(if (googleConnected || library.followedChannels.isNotEmpty()) 1 else 0)
    }
    val effectiveSubTab = if (subTab == 4 && !googleConnected && accountLikedVideos.isEmpty()) 1 else subTab
    var query by rememberSaveable { mutableStateOf("") }
    var confirmClearYtHistory by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val accent = LocalKairoAccent.current
    val accentText = LocalKairoAccentText.current
    var confirmClearContinue by remember { mutableStateOf(false) }

    val combinedHistory = remember(accountHistory, library.youtubeHistory, library.hiddenYtHistoryIds) {
        val hiddenSet = library.hiddenYtHistoryIds.toSet()
        (accountHistory + library.youtubeHistory)
            .filterNot { hiddenSet.contains(it.videoId) }
            .distinctBy { it.videoId }
    }
    val combinedQueue = remember(library.youtubeQueue, accountWatchLater) {
        (library.youtubeQueue + accountWatchLater).distinctBy { it.videoId }
    }
    val localChannelIds = remember(library.followedChannels) {
        library.followedChannels.map { it.channelId }.toSet()
    }
    val combinedChannels = remember(library.followedChannels, accountChannels) {
        (library.followedChannels + accountChannels).distinctBy { it.channelId }
    }
    val lowPower = LocalKairoLowPower.current

    KairoPullRefreshContainer(
        enabled = !offlineMode,
        isRefreshing = isLoading && (feed.isNotEmpty() || searchResults.isNotEmpty() || accountLikedVideos.isNotEmpty()),
        onRefresh = { if (effectiveSubTab == 0 && query.isNotBlank()) onRetrySearch() else onRefreshFeed() },
    ) {
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = bottomPaddingDp.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(modifier = Modifier.weight(1f)) {
                        KairoSectionHeader(
                            title = "YouTube",
                            meta = if (googleConnected) "conta google conectada" else "sem algoritmo",
                        )
                    }
                    if (!offlineMode) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(KairoColors.Surface)
                                .border(1.dp, KairoColors.Line, RoundedCornerShape(8.dp))
                                .clickable(onClick = onRefreshFeed),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Refresh,
                                contentDescription = "Atualizar",
                                tint = KairoColors.Text,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
                if (!offlineMode) {
                    KairoSearchBar(
                        value = query,
                        onValueChange = { query = it },
                        placeholder = "Buscar vídeos, canais ou colar link...",
                        onSubmit = {
                            focus.clearFocus()
                            subTab = 0
                            onSearch(query)
                        },
                    )
                }
                val ytSubTabs = buildList {
                    add(0 to "Buscar")
                    add(1 to if (combinedChannels.isNotEmpty()) "Inscritos (${combinedChannels.size})" else "Inscritos")
                    add(2 to "Histórico")
                    add(3 to "Fila (${combinedQueue.size})")
                    if (googleConnected || accountLikedVideos.isNotEmpty()) {
                        add(4 to "Curtidos (${accountLikedVideos.size})")
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ytSubTabs.forEach { (idx, label) ->
                        KairoFilterChip(
                            label = label,
                            selected = effectiveSubTab == idx,
                            onClick = { subTab = idx },
                        )
                    }
                }
            }
        }

        if (offlineMode) {
            item {
                EmptyBox(
                    message = "Vídeos do YouTube requerem conexão. Desative o modo offline para assistir ou buscar.",
                    actionLabel = if (onDisableOffline != null) "DESATIVAR MODO OFFLINE" else null,
                    onAction = onDisableOffline,
                )
            }
            return@LazyColumn
        }

        when (effectiveSubTab) {
            0 -> {
                if (recentSearches.isNotEmpty() && searchResults.isEmpty() && channelResults.isEmpty() && !isLoading) {
                    item {
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "RECENTES:",
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 11.sp,
                                color = KairoColors.Muted,
                            )
                            recentSearches.forEach { term ->
                                KairoFilterChip(
                                    label = term,
                                    selected = false,
                                    onClick = {
                                        query = term
                                        onSearch(term)
                                    },
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(KairoColors.Surface2)
                                    .border(1.dp, KairoColors.LineStrong, RoundedCornerShape(8.dp))
                                    .clickable(onClick = onClearSearchHistory),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Close,
                                    contentDescription = "Limpar histórico de busca",
                                    tint = KairoColors.Text,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }
                if (isLoading) {
                    item { LoadingRow("Buscando vídeos...") }
                }
                if (channelResults.isNotEmpty()) {
                    item {
                        KairoSectionHeader("Canais Encontrados", "${channelResults.size}")
                        Spacer(modifier = Modifier.height(8.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            channelResults.forEach { ch ->
                                val isFollowed = library.followedChannels.any { it.channelId == ch.channelId }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(KairoColors.Surface)
                                        .border(1.dp, KairoColors.Line, RoundedCornerShape(10.dp))
                                        .clickable { onOpenChannel(ch) }
                                        .padding(12.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(ch.name, fontFamily = InterFamily, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = KairoColors.Text)
                                        Text("${ch.handle ?: ch.channelId} · abrir canal ›", fontFamily = JetBrainsMonoFamily, fontSize = 11.sp, color = KairoColors.Muted)
                                    }
                                    Spacer(modifier = Modifier.width(8.dp))
                                    KairoActionChip(
                                        label = if (isFollowed) "SEGUINDO" else "+ SEGUIR",
                                        accentActive = isFollowed,
                                        onClick = { onToggleFollow(ch) },
                                    )
                                }
                            }
                        }
                    }
                }
                if (!isLoading && searchResults.isEmpty() && channelResults.isEmpty()) {
                    item {
                        EmptyBox(
                            message = errorMessage ?: "Digite na barra acima para buscar vídeos, canais ou colar um link do YouTube.",
                            actionLabel = if (errorMessage != null) "TENTAR NOVAMENTE" else null,
                            onAction = onRetrySearch,
                        )
                    }
                }
                items(searchResults, key = { it.videoId }, contentType = { "yt_video_card" }) { video ->
                    val inQueue = library.youtubeQueue.any { it.videoId == video.videoId }
                    YouTubeVideoCard(
                        video = video,
                        inQueue = inQueue,
                        onPlay = { onPlayVideo(video) },
                        onToggleQueue = { onToggleQueue(video) },
                        onOpenChannel = { onOpenChannelFromVideo(video) },
                    )
                }
            }

            3 -> {
                if (combinedQueue.isEmpty()) {
                    item {
                        EmptyBox(
                            message = "Sua Fila / Assistir Mais Tarde está vazia. Adicione vídeos na busca ou conecte sua Conta Google.",
                            actionLabel = "BUSCAR VÍDEOS",
                            onAction = { subTab = 0 },
                        )
                    }
                } else {
                    items(combinedQueue, key = { it.videoId }, contentType = { "yt_video_card" }) { video ->
                        YouTubeVideoCard(
                            video = video,
                            inQueue = true,
                            onPlay = { onPlayVideo(video) },
                            onToggleQueue = { onToggleQueue(video) },
                            onOpenChannel = { onOpenChannelFromVideo(video) },
                        )
                    }
                }
            }

            2 -> {
                if (!googleConnected) {
                    item {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(KairoColors.Surface)
                                .border(1.dp, KairoColors.Line, RoundedCornerShape(10.dp))
                                .clickable(onClick = onConnectGoogle)
                                .padding(12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Histórico da Conta Google", fontFamily = InterFamily, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = KairoColors.Text)
                                Text("Conecte para trazer seu histórico do YouTube", fontFamily = InterFamily, fontSize = 11.sp, color = KairoColors.Muted)
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            KairoActionChip("CONECTAR", onClick = onConnectGoogle)
                        }
                    }
                }
                if (combinedHistory.isEmpty()) {
                    item {
                        EmptyBox(
                            message = "Nenhum vídeo no histórico ainda.",
                            actionLabel = "BUSCAR VÍDEOS",
                            onAction = { subTab = 0 },
                        )
                    }
                } else {
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "${combinedHistory.size} vídeo(s) no histórico",
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 11.sp,
                                color = KairoColors.Muted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            KairoActionChip("APAGAR TUDO") { confirmClearYtHistory = true }
                        }
                    }
                    items(combinedHistory, key = { it.videoId }, contentType = { "yt_video_card" }) { video ->
                        val inQueue = library.youtubeQueue.any { it.videoId == video.videoId }
                        YouTubeVideoCard(
                            video = video,
                            inQueue = inQueue,
                            onPlay = { onPlayVideo(video) },
                            onToggleQueue = { onToggleQueue(video) },
                            onOpenChannel = { onOpenChannelFromVideo(video) },
                            onRemove = { onRemoveYouTubeHistory(video.videoId) },
                        )
                    }
                }
            }

            4 -> {
                if (isLoading && accountLikedVideos.isEmpty()) {
                    item { LoadingRow("Sincronizando vídeos curtidos...") }
                } else if (accountLikedVideos.isEmpty()) {
                    item {
                        EmptyBox(
                            message = "Nenhum vídeo curtido encontrado na conta Google.",
                            actionLabel = "SINCRONIZAR",
                            onAction = onRefreshFeed,
                        )
                    }
                } else {
                    items(accountLikedVideos, key = { it.videoId }, contentType = { "yt_video_card" }) { video ->
                        val inQueue = library.youtubeQueue.any { it.videoId == video.videoId }
                        YouTubeVideoCard(
                            video = video,
                            inQueue = inQueue,
                            onPlay = { onPlayVideo(video) },
                            onToggleQueue = { onToggleQueue(video) },
                            onOpenChannel = { onOpenChannelFromVideo(video) },
                        )
                    }
                }
            }

            else -> {
                // Inscritos (Conta Google + canais RSS locais)
                if (!googleConnected && combinedChannels.isEmpty()) {
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(KairoColors.Surface)
                                    .border(1.dp, KairoColors.Line, RoundedCornerShape(10.dp))
                                    .clickable(onClick = onConnectGoogle)
                                    .padding(12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Conectar Conta Google", fontFamily = InterFamily, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = KairoColors.Text)
                                    Text("Sincronize inscrições, histórico e Assistir Mais Tarde", fontFamily = InterFamily, fontSize = 11.sp, color = KairoColors.Muted)
                                }
                                Spacer(modifier = Modifier.width(8.dp))
                                KairoActionChip("ENTRAR", accentActive = true, onClick = onConnectGoogle)
                            }
                            EmptyBox("Ou acompanhe canais sem login colando o nome, @handle ou link abaixo:")
                            var chInput by remember { mutableStateOf("") }
                            KairoSearchBar(
                                value = chInput,
                                onValueChange = { chInput = it },
                                placeholder = "Nome, @handle ou URL do canal...",
                                onSubmit = {
                                    focus.clearFocus()
                                    onFollowInput(chInput)
                                    chInput = ""
                                },
                            )
                        }
                    }
                } else {
                    if (combinedChannels.isNotEmpty()) {
                        item {
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                combinedChannels.forEach { ch ->
                                    val isLocalChannel = localChannelIds.contains(ch.channelId)
                                    Row(
                                        modifier = Modifier
                                            .defaultMinSize(minHeight = 44.dp)
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(KairoColors.Surface)
                                            .border(1.dp, KairoColors.Line, RoundedCornerShape(8.dp))
                                            .padding(start = 10.dp, end = if (isLocalChannel) 2.dp else 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .defaultMinSize(minHeight = 44.dp)
                                                .kairoFocusRing(RoundedCornerShape(6.dp))
                                                .clickable { onOpenChannel(ch) }
                                                .padding(horizontal = 4.dp),
                                            contentAlignment = Alignment.CenterStart,
                                        ) {
                                            Text(
                                                text = "${ch.name} ›",
                                                fontFamily = JetBrainsMonoFamily,
                                                fontSize = 11.sp,
                                                color = KairoColors.Text,
                                            )
                                        }
                                        if (isLocalChannel) {
                                            Box(
                                                modifier = Modifier
                                                    .size(44.dp)
                                                    .clip(RoundedCornerShape(6.dp))
                                                    .kairoFocusRing(RoundedCornerShape(6.dp))
                                                    .clickable { onToggleFollow(ch) },
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Outlined.Close,
                                                    contentDescription = "Deixar de seguir ${ch.name}",
                                                    tint = accentText,
                                                    modifier = Modifier.size(16.dp),
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (isLoading) {
                        item { LoadingRow("Sincronizando inscrições...") }
                    }
                    if (feed.isEmpty() && !isLoading) {
                        item {
                            EmptyBox(
                                message = "Nenhum vídeo recente encontrado. Toque para atualizar.",
                                actionLabel = "ATUALIZAR",
                                onAction = onRefreshFeed,
                            )
                        }
                    } else {
                        items(feed, key = { it.videoId }, contentType = { "yt_video_card" }) { video ->
                            val inQueue = library.youtubeQueue.any { it.videoId == video.videoId }
                            YouTubeVideoCard(
                                video = video,
                                inQueue = inQueue,
                                onPlay = { onPlayVideo(video) },
                                onToggleQueue = { onToggleQueue(video) },
                                onOpenChannel = { onOpenChannelFromVideo(video) },
                                modifier = if (lowPower) Modifier else Modifier.animateItem(),
                            )
                        }
                    }
                }
            }
        }
    }
    }

    if (confirmClearYtHistory) {
        KairoConfirmDialog(
            title = "Apagar histórico do YouTube?",
            message = "Remover todos os ${combinedHistory.size} vídeos do histórico?",
            confirmLabel = "Apagar tudo",
            onConfirm = {
                onClearYouTubeHistory()
                confirmClearYtHistory = false
            },
            onDismiss = { confirmClearYtHistory = false },
        )
    }
}

@Composable
private fun YouTubeVideoCard(
    video: YouTubeVideo,
    inQueue: Boolean,
    onPlay: () -> Unit,
    onToggleQueue: () -> Unit,
    onOpenChannel: (() -> Unit)? = null,
    onRemove: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    var menuExpanded by remember { mutableStateOf(false) }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(KairoColors.Surface)
            .border(1.dp, KairoColors.Line, RoundedCornerShape(12.dp))
            .kairoFocusRing(RoundedCornerShape(12.dp))
            .clickable(onClick = onPlay),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .background(Brush.linearGradient(listOf(Color(0xFF16181F), Color(0xFF08080A)))),
        ) {
            if (!video.thumbnailUrl.isNullOrBlank()) {
                AsyncImage(
                    model = video.thumbnailUrl,
                    contentDescription = video.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            if (onRemove != null) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .size(44.dp)
                        .clickable(onClick = onRemove),
                    contentAlignment = Alignment.TopEnd,
                ) {
                    Box(
                        modifier = Modifier
                            .padding(8.dp)
                            .size(28.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.72f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Close,
                            contentDescription = "Remover do histórico",
                            tint = Color.White,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }
            Row(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.78f))))
                    .padding(10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                KairoBadge(
                    text = if (inQueue) "NA FILA" else "YOUTUBE",
                    hot = inQueue,
                )
                if (video.durationText.isNotBlank()) {
                    KairoBadge(video.durationText)
                }
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Top,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = video.title,
                    fontFamily = InterFamily,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.sp,
                    lineHeight = 18.sp,
                    color = KairoColors.Text,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(modifier = Modifier.height(2.dp))
                Box(
                    modifier = if (onOpenChannel != null) {
                        Modifier
                            .defaultMinSize(minWidth = 44.dp, minHeight = 44.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .clickable(onClick = onOpenChannel)
                    } else {
                        Modifier
                    },
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Text(
                        text = listOfNotNull(
                            video.channel.takeIf { it.isNotBlank() }?.let { if (onOpenChannel != null) "$it ›" else it },
                            video.publishedText.takeIf { it.isNotBlank() },
                        ).joinToString(" · "),
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 11.sp,
                        color = KairoColors.Muted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(modifier = Modifier.width(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(KairoColors.Surface2)
                        .border(1.dp, KairoColors.Line, RoundedCornerShape(8.dp))
                        .clickable(onClick = onToggleQueue),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (inQueue) Icons.Outlined.Check else Icons.Outlined.Add,
                        contentDescription = "Fila",
                        tint = KairoColors.Text,
                        modifier = Modifier.size(18.dp),
                    )
                }
                Box {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { menuExpanded = true },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.MoreVert,
                            contentDescription = "Mais ações",
                            tint = KairoColors.Muted,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false },
                        modifier = Modifier.background(KairoColors.Surface2),
                    ) {
                        DropdownMenuItem(
                            text = { Text("Assistir agora", fontFamily = InterFamily, fontSize = 13.sp, color = KairoColors.Text) },
                            onClick = {
                                menuExpanded = false
                                onPlay()
                            },
                        )
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = if (inQueue) "Remover da fila" else "Adicionar à fila",
                                    fontFamily = InterFamily,
                                    fontSize = 13.sp,
                                    color = KairoColors.Text,
                                )
                            },
                            onClick = {
                                menuExpanded = false
                                onToggleQueue()
                            },
                        )
                        if (onOpenChannel != null) {
                            DropdownMenuItem(
                                text = { Text("Abrir canal", fontFamily = InterFamily, fontSize = 13.sp, color = KairoColors.Text) },
                                onClick = {
                                    menuExpanded = false
                                    onOpenChannel()
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

/* ============================================================================
   3. OTAKU HUB TAB (Tela Integrada: ANIMES | MANGÁS em seletor segmentado)
   ============================================================================ */

@Composable
fun OtakuHubTabView(
    animeGridState: LazyGridState,
    mangaGridState: LazyGridState,
    offlineMode: Boolean,
    settings: KairoSettings,
    library: KairoLibrarySnapshot,
    animes: List<AnimeItem>,
    animeCategories: List<AnimeCategory>,
    selectedAnimeCategoryId: String?,
    animeLoading: Boolean,
    animeError: String? = null,
    onRetryAnimes: () -> Unit = {},
    mangas: List<MangaItem>,
    mangaFilter: MangaFilter,
    mangaLoading: Boolean,
    mangaError: String? = null,
    onRetryMangas: () -> Unit = {},
    onSelectAudioPref: (AnimeAudioPref) -> Unit,
    onSelectAnimeCategory: (String?) -> Unit,
    onSearchAnimes: (String) -> Unit,
    onOpenAnime: (AnimeItem) -> Unit,
    onMangaFilterChange: (MangaFilter) -> Unit,
    onSearchMangas: (String) -> Unit,
    onOpenManga: (MangaItem) -> Unit,
    onOpenDownloadedChapter: (DownloadedMangaChapter) -> Unit,
    onOpenDownloadedAnime: (DownloadedAnimeEpisode) -> Unit = {},
    onDeleteDownloadedChapter: (String) -> Unit = {},
    onDeleteDownloadedAnime: (String) -> Unit = {},
    onRecoverAnimeCover: (AnimeItem) -> Unit = {},
    onToggleFavoriteAnime: (AnimeItem) -> Unit = {},
    onToggleFavoriteManga: (MangaItem) -> Unit = {},
    onDisableOffline: (() -> Unit)? = null,
    bottomPaddingDp: Int,
) {
    val favoriteIds = remember(library.favorites) { library.favorites.map { it.id }.toSet() }
    // 0: Animes, 1: Mangás
    var section by rememberSaveable { mutableIntStateOf(0) }
    val effectiveSection = if (offlineMode) {
        when {
            section == 0 && library.downloadedAnimes.isNotEmpty() -> 0
            section == 1 && library.downloadedChapters.isNotEmpty() -> 1
            library.downloadedAnimes.isNotEmpty() && library.downloadedChapters.isEmpty() -> 0
            else -> 1
        }
    } else {
        section
    }
    val accent = LocalKairoAccent.current
    val lowPower = LocalKairoLowPower.current
    val scope = rememberCoroutineScope()
    val pagerState = rememberPagerState(initialPage = effectiveSection, pageCount = { 2 })
    val activeHeaderIdx = if (offlineMode) effectiveSection else pagerState.currentPage

    Column(modifier = Modifier.fillMaxSize()) {
        // Unified Segmented Switcher: [ ANIMES | MANGÁS ]
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(KairoColors.Surface)
                .border(1.dp, KairoColors.Line, RoundedCornerShape(10.dp))
                .padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            listOf("ANIMES", "MANGÁS").forEachIndexed { idx, label ->
                val active = activeHeaderIdx == idx
                val tabEnabled = !offlineMode ||
                    (idx == 0 && library.downloadedAnimes.isNotEmpty()) ||
                    (idx == 1 && library.downloadedChapters.isNotEmpty())
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 44.dp)
                        .clip(RoundedCornerShape(7.dp))
                        .background(if (active) accent.copy(alpha = 0.18f) else Color.Transparent)
                        .border(
                            1.dp,
                            if (active) accent else Color.Transparent,
                            RoundedCornerShape(7.dp),
                        )
                        .kairoFocusRing(RoundedCornerShape(7.dp))
                        .clickable(enabled = tabEnabled) {
                            section = idx
                            if (!offlineMode) {
                                scope.launch {
                                    if (lowPower) pagerState.scrollToPage(idx)
                                    else pagerState.animateScrollToPage(idx)
                                }
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = label,
                        fontFamily = JetBrainsMonoFamily,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                        fontSize = 11.sp,
                        letterSpacing = 0.8.sp,
                        color = if (active) KairoColors.Text else KairoColors.Muted,
                    )
                }
            }
        }

        if (offlineMode) {
            if (effectiveSection == 0) {
                AnimesTabView(
                    gridState = animeGridState,
                    offlineMode = offlineMode,
                    settings = settings,
                    animes = animes,
                    downloadedAnimes = library.downloadedAnimes,
                    categories = animeCategories,
                    selectedCategoryId = selectedAnimeCategoryId,
                    isLoading = animeLoading,
                    errorMessage = animeError,
                    onRetry = onRetryAnimes,
                    onSelectAudioPref = onSelectAudioPref,
                    onSelectCategory = onSelectAnimeCategory,
                    onSearch = onSearchAnimes,
                    onOpenAnime = onOpenAnime,
                    onOpenDownloadedAnime = onOpenDownloadedAnime,
                    onDeleteDownloadedAnime = onDeleteDownloadedAnime,
                    onRecoverCover = onRecoverAnimeCover,
                    favoriteIds = favoriteIds,
                    onToggleFavorite = onToggleFavoriteAnime,
                    onDisableOffline = onDisableOffline,
                    bottomPaddingDp = bottomPaddingDp,
                )
            } else {
                MangasTabView(
                    gridState = mangaGridState,
                    offlineMode = offlineMode,
                    library = library,
                    catalog = mangas,
                    filter = mangaFilter,
                    isLoading = mangaLoading,
                    errorMessage = mangaError,
                    onRetry = onRetryMangas,
                    onFilterChange = onMangaFilterChange,
                    onSearch = onSearchMangas,
                    onOpenManga = onOpenManga,
                    onOpenDownloadedChapter = onOpenDownloadedChapter,
                    onDeleteDownloadedChapter = onDeleteDownloadedChapter,
                    favoriteIds = favoriteIds,
                    onToggleFavorite = onToggleFavoriteManga,
                    onDisableOffline = onDisableOffline,
                    bottomPaddingDp = bottomPaddingDp,
                )
            }
        } else {
            HorizontalPager(
                state = pagerState,
                beyondViewportPageCount = 0,
                modifier = Modifier.fillMaxSize(),
            ) { page ->
                if (page == 0) {
                    AnimesTabView(
                        gridState = animeGridState,
                        offlineMode = offlineMode,
                        settings = settings,
                        animes = animes,
                        downloadedAnimes = library.downloadedAnimes,
                        categories = animeCategories,
                        selectedCategoryId = selectedAnimeCategoryId,
                        isLoading = animeLoading,
                        errorMessage = animeError,
                        onRetry = onRetryAnimes,
                        onSelectAudioPref = onSelectAudioPref,
                        onSelectCategory = onSelectAnimeCategory,
                        onSearch = onSearchAnimes,
                        onOpenAnime = onOpenAnime,
                        onOpenDownloadedAnime = onOpenDownloadedAnime,
                        onDeleteDownloadedAnime = onDeleteDownloadedAnime,
                        onRecoverCover = onRecoverAnimeCover,
                        favoriteIds = favoriteIds,
                        onToggleFavorite = onToggleFavoriteAnime,
                        onDisableOffline = onDisableOffline,
                        bottomPaddingDp = bottomPaddingDp,
                    )
                } else {
                    MangasTabView(
                        gridState = mangaGridState,
                        offlineMode = offlineMode,
                        library = library,
                        catalog = mangas,
                        filter = mangaFilter,
                        isLoading = mangaLoading,
                        errorMessage = mangaError,
                        onRetry = onRetryMangas,
                        onFilterChange = onMangaFilterChange,
                        onSearch = onSearchMangas,
                        onOpenManga = onOpenManga,
                        onOpenDownloadedChapter = onOpenDownloadedChapter,
                        onDeleteDownloadedChapter = onDeleteDownloadedChapter,
                        favoriteIds = favoriteIds,
                        onToggleFavorite = onToggleFavoriteManga,
                        onDisableOffline = onDisableOffline,
                        bottomPaddingDp = bottomPaddingDp,
                    )
                }
            }
        }
    }
}

@Composable
fun AnimesTabView(
    gridState: LazyGridState,
    offlineMode: Boolean,
    settings: KairoSettings,
    animes: List<AnimeItem>,
    downloadedAnimes: List<DownloadedAnimeEpisode> = emptyList(),
    categories: List<AnimeCategory>,
    selectedCategoryId: String?,
    isLoading: Boolean,
    errorMessage: String? = null,
    onRetry: () -> Unit = {},
    onSelectAudioPref: (AnimeAudioPref) -> Unit,
    onSelectCategory: (String?) -> Unit,
    onSearch: (String) -> Unit,
    onOpenAnime: (AnimeItem) -> Unit,
    onOpenDownloadedAnime: (DownloadedAnimeEpisode) -> Unit = {},
    onDeleteDownloadedAnime: (String) -> Unit = {},
    onRecoverCover: (AnimeItem) -> Unit = {},
    favoriteIds: Set<String> = emptySet(),
    onToggleFavorite: (AnimeItem) -> Unit = {},
    onDisableOffline: (() -> Unit)? = null,
    bottomPaddingDp: Int,
) {
    var query by rememberSaveable { mutableStateOf("") }
    val focus = LocalFocusManager.current
    val lowPower = LocalKairoLowPower.current

    KairoPullRefreshContainer(
        enabled = !offlineMode,
        isRefreshing = isLoading && animes.isNotEmpty(),
        onRefresh = onRetry,
    ) {
    LazyVerticalGrid(
        state = gridState,
        columns = GridCells.Adaptive(156.dp),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = bottomPaddingDp.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                KairoSectionHeader(
                    title = "Animes",
                    meta = "catálogo em tempo real",
                )
                if (!offlineMode) {
                    KairoSearchBar(
                        value = query,
                        onValueChange = { query = it },
                        placeholder = "Buscar animes...",
                        onSubmit = {
                            focus.clearFocus()
                            onSearch(query)
                        },
                    )
                    // Audio Filter (Todos / LEG / DUB)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AnimeAudioPref.entries.forEach { pref ->
                            KairoFilterChip(
                                label = pref.label,
                                selected = settings.animeAudioPref == pref,
                                onClick = { onSelectAudioPref(pref) },
                            )
                        }
                    }
                    // Categories
                    if (categories.isNotEmpty()) {
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            KairoFilterChip(
                                label = "Recentes",
                                selected = selectedCategoryId == null,
                                onClick = { onSelectCategory(null) },
                            )
                            categories.take(16).forEach { cat ->
                                KairoFilterChip(
                                    label = cat.name,
                                    selected = selectedCategoryId == cat.id,
                                    onClick = { onSelectCategory(cat.id) },
                                )
                            }
                        }
                    }
                }
            }
        }

        if (offlineMode) {
            if (downloadedAnimes.isEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    EmptyBox(
                        message = "Nenhum episódio de anime salvo em cache offline.",
                        actionLabel = if (onDisableOffline != null) "DESATIVAR MODO OFFLINE" else null,
                        onAction = onDisableOffline,
                    )
                }
            } else {
                val groupedAnimes = downloadedAnimes.groupBy { it.animeId }.values.toList()
                items(groupedAnimes, key = { it.first().animeId }, contentType = { "poster_card" }) { group ->
                    val ep = group.first()
                    val totalBytes = group.sumOf { it.sizeBytes }
                    val subtitleText = if (group.size == 1) {
                        "${ep.label} · ${formatBytes(totalBytes)}"
                    } else {
                        "${group.size} episódios · ${formatBytes(totalBytes)}"
                    }
                    Box {
                        PosterArtCard(
                            title = ep.animeTitle,
                            subtitle = subtitleText,
                            imageUrl = ep.coverUrl,
                            topLeftBadge = "OFFLINE",
                            topLeftSaved = true,
                            bottomLeftBadge = ep.audioType ?: "CACHE",
                            onClick = { onOpenDownloadedAnime(ep) },
                        )
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .size(44.dp)
                                .clickable { group.forEach { onDeleteDownloadedAnime(it.episodeId) } },
                            contentAlignment = Alignment.TopEnd,
                        ) {
                            Box(
                                modifier = Modifier
                                    .padding(6.dp)
                                    .size(28.dp)
                                    .clip(CircleShape)
                                    .background(Color.Black.copy(alpha = 0.72f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.DeleteOutline,
                                    contentDescription = "Remover anime offline",
                                    tint = KairoColors.Text,
                                    modifier = Modifier.size(15.dp),
                                )
                            }
                        }
                    }
                }
            }
            return@LazyVerticalGrid
        }

        if (isLoading && animes.isEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                LoadingRow("Carregando catálogo de animes...")
            }
        } else if (animes.isEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                EmptyBox(
                    message = errorMessage ?: "Nenhum anime encontrado.",
                    actionLabel = "TENTAR NOVAMENTE",
                    onAction = onRetry,
                )
            }
        } else {
            items(animes, key = { it.id }, contentType = { "poster_card" }) { anime ->
                PosterArtCard(
                    title = anime.title,
                    subtitle = listOfNotNull(anime.audioMix, anime.year?.toString(), anime.status)
                        .joinToString(" · ")
                        .ifBlank { anime.source.uppercase() },
                    imageUrl = anime.posterUrl,
                    topLeftBadge = if (anime.hasNewEpisode) "NOVO EP" else (anime.audioMix ?: "ANIME"),
                    topLeftHot = anime.hasNewEpisode,
                    bottomLeftBadge = anime.score?.let { "★ ${it}%" },
                    isFavorite = favoriteIds.contains(anime.id),
                    onClick = { onOpenAnime(anime) },
                    onLongClick = { onToggleFavorite(anime) },
                    onImageError = { onRecoverCover(anime) },
                    modifier = if (lowPower) Modifier else Modifier.animateItem(),
                )
            }
        }
    }
    }
}

/* ============================================================================
   4. MANGAS TAB (Abas internas: Lendo / Catálogo + MangaDex Filtros + Offline)
   ============================================================================ */

@Composable
fun MangasTabView(
    gridState: LazyGridState,
    offlineMode: Boolean,
    library: KairoLibrarySnapshot,
    catalog: List<MangaItem>,
    filter: MangaFilter,
    isLoading: Boolean,
    errorMessage: String? = null,
    onRetry: () -> Unit = {},
    onFilterChange: (MangaFilter) -> Unit,
    onSearch: (String) -> Unit,
    onOpenManga: (MangaItem) -> Unit,
    onOpenDownloadedChapter: (DownloadedMangaChapter) -> Unit,
    onDeleteDownloadedChapter: (String) -> Unit = {},
    favoriteIds: Set<String> = emptySet(),
    onToggleFavorite: (MangaItem) -> Unit = {},
    onDisableOffline: (() -> Unit)? = null,
    bottomPaddingDp: Int,
) {
    var subTab by rememberSaveable { mutableIntStateOf(0) } // 0: Catálogo, 1: Lendo / Offline
    var query by rememberSaveable { mutableStateOf("") }
    val focus = LocalFocusManager.current

    val readingMangas = remember(library.continueItems, library.downloadedChapters) {
        val fromContinue = library.continueItems
            .filter { it.mediaType == ContinueMediaType.MANGA && it.mangaId != null }
            .map {
                MangaItem(
                    id = it.mangaId!!,
                    title = it.title,
                    coverUrl = it.coverUrl,
                    status = it.subtitle,
                )
            }
        val fromDownloads = library.downloadedChapters
            .distinctBy { it.mangaId }
            .map {
                MangaItem(
                    id = it.mangaId,
                    title = it.mangaTitle,
                    coverUrl = it.mangaCoverUrl,
                    status = "OFFLINE · ${it.label}",
                )
            }
        (fromContinue + fromDownloads).distinctBy { it.id }
    }
    val lowPower = LocalKairoLowPower.current

    KairoPullRefreshContainer(
        enabled = !offlineMode,
        isRefreshing = isLoading && catalog.isNotEmpty(),
        onRefresh = onRetry,
    ) {
    LazyVerticalGrid(
        state = gridState,
        columns = GridCells.Adaptive(156.dp),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = bottomPaddingDp.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                KairoSectionHeader(
                    title = "Mangás",
                    meta = if (offlineMode) "armazenamento local" else "catálogo & leitura",
                )
                if (!offlineMode) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        KairoFilterChip("Catálogo", selected = subTab == 0) { subTab = 0 }
                        KairoFilterChip("Lendo (${readingMangas.size})", selected = subTab == 1) { subTab = 1 }
                    }
                    if (subTab == 0) {
                        KairoSearchBar(
                            value = query,
                            onValueChange = { query = it },
                            placeholder = "Buscar mangás...",
                            onSubmit = {
                                focus.clearFocus()
                                onSearch(query)
                            },
                        )
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            listOf("followed" to "Populares", "latest" to "Recentes", "rating" to "Nota").forEach { (k, label) ->
                                KairoFilterChip(
                                    label = label,
                                    selected = filter.sort == k,
                                    onClick = { onFilterChange(filter.copy(sort = k)) },
                                )
                            }
                            listOf("ongoing" to "Em dia", "completed" to "Completo").forEach { (k, label) ->
                                KairoFilterChip(
                                    label = label,
                                    selected = filter.status == k,
                                    onClick = {
                                        val next = if (filter.status == k) null else k
                                        onFilterChange(filter.copy(status = next))
                                    },
                                )
                            }
                            listOf("shounen" to "Shounen", "seinen" to "Seinen", "shoujo" to "Shoujo").forEach { (k, label) ->
                                KairoFilterChip(
                                    label = label,
                                    selected = filter.demographic == k,
                                    onClick = {
                                        val next = if (filter.demographic == k) null else k
                                        onFilterChange(filter.copy(demographic = next))
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }

        if (offlineMode) {
            if (library.downloadedChapters.isEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    EmptyBox(
                        message = "Nenhum capítulo baixado para leitura offline.",
                        actionLabel = if (onDisableOffline != null) "DESATIVAR MODO OFFLINE" else null,
                        onAction = onDisableOffline,
                    )
                }
            } else {
                val groupedMangas = library.downloadedChapters.groupBy { it.mangaId }.values.toList()
                items(groupedMangas, key = { it.first().mangaId }, contentType = { "poster_card" }) { group ->
                    val dl = group.first()
                    val totalBytes = group.sumOf { it.sizeBytes }
                    val totalPages = group.sumOf { it.pageCount }
                    val subtitleText = if (group.size == 1) {
                        "${dl.label} · ${formatBytes(totalBytes)}"
                    } else {
                        "${group.size} capítulos · ${formatBytes(totalBytes)}"
                    }
                    Box {
                        PosterArtCard(
                            title = dl.mangaTitle,
                            subtitle = subtitleText,
                            imageUrl = dl.mangaCoverUrl,
                            topLeftBadge = "OFFLINE",
                            topLeftSaved = true,
                            bottomLeftBadge = "$totalPages PÁGS",
                            onClick = { onOpenDownloadedChapter(dl) },
                        )
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .size(44.dp)
                                .clickable { group.forEach { onDeleteDownloadedChapter(it.chapterId) } },
                            contentAlignment = Alignment.TopEnd,
                        ) {
                            Box(
                                modifier = Modifier
                                    .padding(6.dp)
                                    .size(28.dp)
                                    .clip(CircleShape)
                                    .background(Color.Black.copy(alpha = 0.72f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.DeleteOutline,
                                    contentDescription = "Remover mangá offline",
                                    tint = KairoColors.Text,
                                    modifier = Modifier.size(15.dp),
                                )
                            }
                        }
                    }
                }
            }
            return@LazyVerticalGrid
        }

        val displayed = if (subTab == 1) readingMangas else catalog
        if (isLoading && displayed.isEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }) { LoadingRow("Carregando mangás...") }
        } else if (displayed.isEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                EmptyBox(
                    message = if (subTab == 1) {
                        "Você ainda não começou nenhum mangá."
                    } else {
                        errorMessage ?: "Nenhum mangá encontrado."
                    },
                    actionLabel = if (subTab != 1) "TENTAR NOVAMENTE" else null,
                    onAction = onRetry,
                )
            }
        } else {
            items(displayed, key = { it.id }, contentType = { "poster_card" }) { manga ->
                val hasOffline = library.downloadedChapters.any { it.mangaId == manga.id }
                PosterArtCard(
                    title = manga.title,
                    subtitle = manga.status ?: (manga.year?.toString() ?: "MangaDex"),
                    imageUrl = manga.coverUrl,
                    topLeftBadge = if (hasOffline) "OFFLINE" else "ONLINE",
                    topLeftSaved = hasOffline,
                    bottomLeftBadge = manga.lastChapter?.let { "CAP $it" },
                    isFavorite = favoriteIds.contains(manga.id),
                    onClick = { onOpenManga(manga) },
                    onLongClick = { onToggleFavorite(manga) },
                    modifier = if (lowPower) Modifier else Modifier.animateItem(),
                )
            }
        }
    }
    }
}

/* ============================================================================
   Shared Tab Controls
   ============================================================================ */

@Composable
fun TrackRowItem(
    indexText: String,
    track: MusicTrack,
    isCurrent: Boolean,
    isOffline: Boolean,
    onClick: () -> Unit,
) {
    val accent = LocalKairoAccent.current
    val accentText = LocalKairoAccentText.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(if (isCurrent) accent.copy(alpha = 0.14f) else KairoColors.Surface)
            .border(1.dp, if (isCurrent) accent else KairoColors.Line, RoundedCornerShape(10.dp))
            .kairoFocusRing(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = indexText,
            fontFamily = JetBrainsMonoFamily,
            fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal,
            fontSize = 12.sp,
            color = if (isCurrent) accentText else KairoColors.Muted,
            modifier = Modifier.width(24.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = track.title,
                fontFamily = InterFamily,
                fontWeight = FontWeight.SemiBold,
                fontSize = 14.sp,
                color = KairoColors.Text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = if (isOffline) "${track.artist} · Offline" else track.artist,
                fontFamily = InterFamily,
                fontSize = 12.sp,
                color = KairoColors.Muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            text = track.durationText,
            fontFamily = JetBrainsMonoFamily,
            fontSize = 11.sp,
            color = KairoColors.Muted,
        )
    }
}

@Composable
fun KairoSearchBar(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    onSubmit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val accent = LocalKairoAccent.current
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        placeholder = {
            Text(
                text = placeholder,
                fontFamily = InterFamily,
                fontSize = 13.sp,
                color = KairoColors.Muted,
            )
        },
        trailingIcon = if (value.isNotEmpty()) {
            {
                IconButton(onClick = { onValueChange("") }) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = "Limpar texto",
                        tint = KairoColors.Muted,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        } else null,
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { onSubmit() }),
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
        modifier = modifier.fillMaxWidth(),
    )
}

@Composable
fun KairoFilterChip(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val accent = LocalKairoAccent.current
    Box(
        modifier = modifier
            .defaultMinSize(minWidth = 44.dp, minHeight = 44.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(if (selected) accent.copy(alpha = 0.16f) else KairoColors.Surface)
            .border(1.dp, if (selected) accent else KairoColors.Line, RoundedCornerShape(8.dp))
            .kairoFocusRing(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            fontFamily = JetBrainsMonoFamily,
            fontSize = 11.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) KairoColors.Text else KairoColors.Muted,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun KairoActionChip(
    label: String,
    accentActive: Boolean = false,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val accent = LocalKairoAccent.current
    Box(
        modifier = modifier
            .defaultMinSize(minWidth = 44.dp, minHeight = 44.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(if (accentActive) accent.copy(alpha = 0.16f) else KairoColors.Surface2)
            .border(1.dp, if (accentActive) accent else KairoColors.LineStrong, RoundedCornerShape(8.dp))
            .kairoFocusRing(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            fontFamily = JetBrainsMonoFamily,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            color = KairoColors.Text,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun LoadingRow(text: String) {
    val accent = LocalKairoAccent.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircularProgressIndicator(modifier = Modifier.size(18.dp), color = accent, strokeWidth = 2.dp)
            Spacer(modifier = Modifier.width(10.dp))
            Text(text, fontFamily = JetBrainsMonoFamily, fontSize = 12.sp, color = KairoColors.Muted)
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            repeat(2) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(160.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(KairoColors.Skeleton),
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.75f)
                            .height(12.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(KairoColors.Skeleton),
                    )
                }
            }
        }
    }
}

@Composable
fun YouTubeChannelDetailOverlay(
    detail: YouTubeChannelDetail,
    isLoading: Boolean,
    isFollowed: Boolean,
    queueVideoIds: Set<String>,
    onToggleFollow: () -> Unit,
    onPlayVideo: (YouTubeVideo) -> Unit,
    onToggleQueue: (YouTubeVideo) -> Unit,
    onClose: () -> Unit,
) {
    val accent = LocalKairoAccent.current
    val accentText = LocalKairoAccentText.current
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
            KairoActionChip("← VOLTAR", onClick = onClose)
            KairoActionChip(
                label = if (isFollowed) "SEGUINDO" else "+ SEGUIR",
                accentActive = isFollowed,
                onClick = onToggleFollow,
            )
        }
        Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(KairoColors.Line))

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (!detail.bannerUrl.isNullOrBlank()) {
                        AsyncImage(
                            model = detail.bannerUrl,
                            contentDescription = detail.channel.name,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(92.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .border(1.dp, KairoColors.Line, RoundedCornerShape(10.dp)),
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(68.dp)
                                .clip(CircleShape)
                                .background(KairoColors.Skeleton)
                                .border(1.dp, KairoColors.LineStrong, CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (!detail.channel.avatarUrl.isNullOrBlank()) {
                                AsyncImage(
                                    model = detail.channel.avatarUrl,
                                    contentDescription = detail.channel.name,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            } else {
                                Text(
                                    text = detail.channel.name.take(2).uppercase(),
                                    fontFamily = JetBrainsMonoFamily,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 18.sp,
                                    color = KairoColors.Muted,
                                )
                            }
                        }
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text("CANAL YOUTUBE", fontFamily = JetBrainsMonoFamily, fontSize = 11.sp, color = accentText)
                            Text(
                                text = detail.channel.name,
                                fontFamily = InterFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 19.sp,
                                color = KairoColors.Text,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            val subMeta = listOfNotNull(
                                detail.channel.handle?.takeIf { it.isNotBlank() },
                                detail.subscriberText.takeIf { it.isNotBlank() },
                            ).joinToString(" · ")
                            if (subMeta.isNotBlank()) {
                                Text(
                                    text = subMeta,
                                    fontFamily = JetBrainsMonoFamily,
                                    fontSize = 11.sp,
                                    color = KairoColors.Muted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                    if (detail.description.isNotBlank()) {
                        Text(
                            text = detail.description,
                            fontFamily = InterFamily,
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                            color = KairoColors.Muted,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            item {
                KairoSectionHeader("Vídeos Recentes", "${detail.videos.size}")
            }

            if (isLoading && detail.videos.isEmpty()) {
                item { LoadingRow("Carregando vídeos do canal...") }
            } else if (detail.videos.isEmpty()) {
                item { EmptyBox("Nenhum vídeo público retornado para este canal.") }
            } else {
                items(detail.videos, key = { it.videoId }, contentType = { "yt_video_card" }) { video ->
                    YouTubeVideoCard(
                        video = video,
                        inQueue = queueVideoIds.contains(video.videoId),
                        onPlay = { onPlayVideo(video) },
                        onToggleQueue = { onToggleQueue(video) },
                    )
                }
            }
        }
    }
}
