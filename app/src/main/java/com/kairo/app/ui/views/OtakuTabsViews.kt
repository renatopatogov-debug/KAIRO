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
import com.kairo.app.providers.mangaStatusPt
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
    mangaSourceNotice: String? = null,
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
                        .clip(RoundedCornerShape(6.dp))
                        .background(if (active) accent.copy(alpha = 0.18f) else Color.Transparent)
                        .border(
                            1.dp,
                            if (active) accent else Color.Transparent,
                            RoundedCornerShape(6.dp),
                        )
                        .kairoFocusRing(RoundedCornerShape(6.dp))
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
                        fontSize = 12.sp,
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
                    sourceNotice = mangaSourceNotice,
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
                        sourceNotice = mangaSourceNotice,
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
                    var confirmDelete by remember { mutableStateOf(false) }
                    if (confirmDelete) {
                        KairoConfirmDialog(
                            title = "Remover download?",
                            message = "Apagar ${group.size} ${if (group.size == 1) "episódio" else "episódios"} de \"${ep.animeTitle}\" (${formatBytes(totalBytes)})?",
                            confirmLabel = "APAGAR",
                            onConfirm = { group.forEach { onDeleteDownloadedAnime(it.episodeId) } },
                            onDismiss = { confirmDelete = false },
                        )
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
                                .clickable { confirmDelete = true },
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
                    // Cabem ~19 caracteres: o status (quando há) vale mais que o ano, que está na ficha.
                    subtitle = listOfNotNull(anime.audioMix, anime.status ?: anime.year?.toString())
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

/** Aviso discreto de "fonte indisponível" (bloqueio/limite), com botão para tentar de novo. */
@Composable
private fun SourceNoticeRow(message: String, onRetry: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(KairoColors.Surface)
            .border(1.dp, KairoColors.Line, RoundedCornerShape(10.dp))
            .padding(12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = message,
            modifier = Modifier.weight(1f),
            fontFamily = InterFamily,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            color = KairoColors.Muted,
        )
        Spacer(modifier = Modifier.width(8.dp))
        KairoActionChip("TENTAR", onClick = onRetry)
    }
}

@Composable
fun MangasTabView(
    gridState: LazyGridState,
    offlineMode: Boolean,
    library: KairoLibrarySnapshot,
    catalog: List<MangaItem>,
    filter: MangaFilter,
    isLoading: Boolean,
    errorMessage: String? = null,
    sourceNotice: String? = null,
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
            .filter { it.mediaType == ContinueMediaType.MANGA }
            .mapNotNull { item ->
                val mangaId = item.mangaId ?: return@mapNotNull null
                item to mangaId
            }
            .map { (entry, mangaId) ->
                MangaItem(
                    id = mangaId,
                    title = entry.title,
                    coverUrl = entry.coverUrl,
                    status = entry.subtitle,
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
                    var confirmDelete by remember { mutableStateOf(false) }
                    if (confirmDelete) {
                        KairoConfirmDialog(
                            title = "Remover download?",
                            message = "Apagar ${group.size} ${if (group.size == 1) "capítulo" else "capítulos"} de \"${dl.mangaTitle}\" (${formatBytes(totalBytes)})?",
                            confirmLabel = "APAGAR",
                            onConfirm = { group.forEach { onDeleteDownloadedChapter(it.chapterId) } },
                            onDismiss = { confirmDelete = false },
                        )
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
                                .clickable { confirmDelete = true },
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
        if (subTab == 0 && sourceNotice != null) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                SourceNoticeRow(message = sourceNotice, onRetry = onRetry)
            }
        }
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
                    subtitle = mangaStatusPt(manga.status) ?: (manga.year?.toString() ?: "MangaDex"),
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
