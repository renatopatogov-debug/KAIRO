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
                        .clip(RoundedCornerShape(14.dp))
                        .background(KairoColors.Surface)
                        .border(1.dp, accent.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
                        .padding(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(width = 48.dp, height = 64.dp)
                            .clip(RoundedCornerShape(10.dp))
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
                                    fontSize = 12.sp,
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
                            fontSize = 12.sp,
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
                                .clip(RoundedCornerShape(14.dp))
                                .background(KairoColors.Surface)
                                .border(1.dp, KairoColors.ErrorBorder.copy(alpha = 0.55f), RoundedCornerShape(14.dp))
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
                                    fontSize = 12.sp,
                                    color = KairoColors.ErrorText,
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
                                .clip(RoundedCornerShape(14.dp))
                                .background(KairoColors.Surface)
                                .border(1.dp, KairoColors.Line, RoundedCornerShape(14.dp))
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
                                    fontSize = 12.sp,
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
                                    fontSize = 12.sp,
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
                                        .clip(RoundedCornerShape(10.dp))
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
                                    fontSize = 12.sp,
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
                                        .clip(RoundedCornerShape(10.dp))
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
                                    fontSize = 12.sp,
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
                                        .clip(RoundedCornerShape(10.dp))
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
                fontSize = 12.sp,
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
            .clip(RoundedCornerShape(14.dp))
            .background(KairoColors.Surface)
            .border(1.dp, KairoColors.Line, RoundedCornerShape(14.dp))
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
                fontSize = 12.sp,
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
