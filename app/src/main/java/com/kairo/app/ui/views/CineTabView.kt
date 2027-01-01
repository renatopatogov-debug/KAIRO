@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.kairo.app.ui.views

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Favorite
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import java.util.Locale
import com.kairo.app.model.CineCategory
import com.kairo.app.providers.CinemetaFallback
import com.kairo.app.model.CineDetailData
import com.kairo.app.model.CineEpisode
import com.kairo.app.model.CineItem
import com.kairo.app.model.DownloadedCineEpisode
import com.kairo.app.ui.components.EmptyBox
import com.kairo.app.ui.components.KairoBadge
import com.kairo.app.ui.components.KairoConfirmDialog
import com.kairo.app.ui.components.KairoPullRefreshContainer
import com.kairo.app.ui.components.KairoSectionHeader
import com.kairo.app.ui.components.PosterArtCard
import com.kairo.app.ui.components.formatBytes
import com.kairo.app.ui.theme.InterFamily
import com.kairo.app.ui.theme.JetBrainsMonoFamily
import com.kairo.app.ui.theme.KairoColors
import com.kairo.app.ui.theme.LocalKairoAccent
import com.kairo.app.ui.theme.LocalKairoAccentText
import com.kairo.app.ui.theme.LocalKairoLowPower
import com.kairo.app.ui.theme.LocalKairoOnAccent
import kotlinx.coroutines.launch

@Composable
fun CineTabView(
    gridState: LazyGridState,
    offlineMode: Boolean,
    items: List<CineItem>,
    downloadedCine: List<DownloadedCineEpisode> = emptyList(),
    categories: List<CineCategory>,
    selectedCategoryId: String,
    isLoading: Boolean,
    errorMessage: String? = null,
    onRetry: () -> Unit = {},
    onSelectCategory: (String) -> Unit,
    onSearch: (String) -> Unit,
    onOpenItem: (CineItem) -> Unit,
    onOpenDownloadedCine: (DownloadedCineEpisode) -> Unit = {},
    onDeleteDownloadedCine: (String) -> Unit = {},
    favoriteIds: Set<String> = emptySet(),
    onToggleFavorite: (CineItem) -> Unit = {},
    onDisableOffline: (() -> Unit)? = null,
    bottomPaddingDp: Int,
) {
    var query by rememberSaveable { mutableStateOf("") }
    val focus = LocalFocusManager.current
    val lowPower = LocalKairoLowPower.current

    KairoPullRefreshContainer(
        enabled = !offlineMode,
        isRefreshing = isLoading && items.isNotEmpty(),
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
                    title = "Cine",
                    meta = "filmes, séries, doramas & desenhos",
                )
                if (!offlineMode) {
                    KairoSearchBar(
                        value = query,
                        onValueChange = { query = it },
                        placeholder = "Buscar filmes, séries, doramas...",
                        onSubmit = {
                            focus.clearFocus()
                            onSearch(query)
                        },
                    )
                    if (categories.isNotEmpty()) {
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            categories.forEach { cat ->
                                KairoFilterChip(
                                    label = cat.name,
                                    selected = selectedCategoryId == cat.id,
                                    onClick = {
                                        query = ""
                                        onSelectCategory(cat.id)
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }

        if (offlineMode) {
            if (downloadedCine.isEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    EmptyBox(
                        message = "Nenhum filme ou série salvo em cache offline.",
                        actionLabel = if (onDisableOffline != null) "DESATIVAR MODO OFFLINE" else null,
                        onAction = onDisableOffline,
                    )
                }
            } else {
                val groupedCine = downloadedCine.groupBy { it.cineId }.values.toList()
                items(groupedCine, key = { it.first().cineId }, contentType = { "cine_offline_card" }) { group ->
                    val ep = group.first()
                    val totalBytes = group.sumOf { it.sizeBytes }
                    val subtitleText = if (ep.isMovie && group.size == 1) {
                        "${ep.label} · ${formatBytes(totalBytes)}"
                    } else {
                        "${group.size} ${if (group.size == 1) "episódio" else "episódios"} · ${formatBytes(totalBytes)}"
                    }
                    var confirmDelete by remember { mutableStateOf(false) }
                    if (confirmDelete) {
                        KairoConfirmDialog(
                            title = "Remover download?",
                            message = "Apagar ${group.size} ${if (group.size == 1) "item" else "itens"} de \"${ep.cineTitle}\" (${formatBytes(totalBytes)})?",
                            confirmLabel = "APAGAR",
                            onConfirm = { group.forEach { onDeleteDownloadedCine(it.episodeId) } },
                            onDismiss = { confirmDelete = false },
                        )
                    }
                    Box {
                        PosterArtCard(
                            title = ep.cineTitle,
                            subtitle = subtitleText,
                            imageUrl = ep.coverUrl,
                            topLeftBadge = "OFFLINE",
                            topLeftSaved = true,
                            bottomLeftBadge = ep.audioType ?: if (ep.isMovie) "FILME" else "SÉRIE",
                            onClick = { onOpenDownloadedCine(ep) },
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
                                    contentDescription = "Remover download",
                                    tint = Color.White,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    }
                }
            }
            return@LazyVerticalGrid
        }

        if (isLoading && items.isEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                LoadingRow("Carregando catálogo de Cine...")
            }
        } else if (items.isEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                EmptyBox(
                    message = errorMessage ?: "Nenhum título encontrado em Cine para esta busca/categoria.",
                    actionLabel = "TENTAR NOVAMENTE",
                    onAction = onRetry,
                )
            }
        } else {
            items(items, key = { it.id }, contentType = { "cine_poster_card" }) { item ->
                val sub = listOfNotNull(
                    // Na listagem "filme" é só um palpite pelo endereço (há séries que parecem filme),
                    // então o cartão só afirma o tipo quando é série.
                    if (item.isMovie) null else "Série",
                    item.audioLabel,
                    item.year?.toString(),
                ).joinToString(" · ")
                PosterArtCard(
                    title = item.title,
                    subtitle = sub,
                    imageUrl = item.posterUrl,
                    topLeftBadge = item.audioLabel,
                    topLeftHot = false,
                    bottomLeftBadge = item.quality,
                    isFavorite = favoriteIds.contains(item.id),
                    onClick = { onOpenItem(item) },
                    onLongClick = { onToggleFavorite(item) },
                    modifier = if (lowPower) Modifier else Modifier.animateItem(),
                )
            }
        }
    }
    }
}

@Composable
fun CineDetailOverlay(
    detail: CineDetailData,
    isLoading: Boolean,
    errorMessage: String? = null,
    isFavorite: Boolean,
    onRetry: () -> Unit = {},
    onToggleFavorite: () -> Unit,
    onPlayEpisode: (CineEpisode) -> Unit,
    downloadedEpisodeIds: Set<String> = emptySet(),
    downloadingProgress: Map<String, Int> = emptyMap(),
    onDownloadEpisode: (CineEpisode) -> Unit = {},
    onDeleteDownloadedEpisode: (String) -> Unit = {},
    onOpenRec: (CineItem) -> Unit,
    onClose: () -> Unit,
) {
    val accent = LocalKairoAccent.current
    val accentText = LocalKairoAccentText.current
    val onAccent = LocalKairoOnAccent.current
    val item = detail.item
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var synopsisExpanded by remember(item.id) { mutableStateOf(false) }
    var selectedSeasonNum by remember(item.id, detail.seasons.size) {
        mutableIntStateOf(detail.seasons.firstOrNull()?.number ?: 1)
    }
    var audioFilter by remember(item.id) { mutableStateOf<String?>(null) }
    var ascending by remember(item.id) { mutableStateOf(true) }
    var selectedBucket by remember(item.id, selectedSeasonNum, audioFilter, ascending) { mutableIntStateOf(0) }

    LaunchedEffect(item.id) {
        listState.scrollToItem(0)
    }

    val seasonEpisodes = remember(detail.episodes, selectedSeasonNum, detail.seasons.size) {
        if (detail.seasons.size <= 1) detail.episodes
        else detail.episodes.filter { it.seasonNumber == selectedSeasonNum }
    }
    val availableAudios = remember(seasonEpisodes) {
        seasonEpisodes.mapNotNull { it.audioType?.uppercase() }.distinct()
    }
    val orderedEpisodes = remember(seasonEpisodes, audioFilter, ascending) {
        val base = audioFilter?.let { af ->
            seasonEpisodes.filter { it.audioType.equals(af, ignoreCase = true) }
        } ?: seasonEpisodes
        if (ascending) base else base.reversed()
    }
    val bucketSize = 50
    val safeBucket = selectedBucket.coerceIn(0, ((orderedEpisodes.size - 1) / bucketSize).coerceAtLeast(0))
    val visibleEpisodes = remember(orderedEpisodes, safeBucket) {
        if (orderedEpisodes.size <= bucketSize) orderedEpisodes
        else orderedEpisodes.drop(safeBucket * bucketSize).take(bucketSize)
    }

    val seasonsBlockCount = if (!item.isMovie && detail.seasons.size > 1) 1 else 0
    val episodesHeaderIndex = 2 + seasonsBlockCount
    val episodesBlockCount = when {
        isLoading && detail.episodes.isEmpty() -> 1
        visibleEpisodes.isEmpty() -> 1
        !item.isMovie -> visibleEpisodes.size
        else -> 0
    }
    val episodesSectionIndex = if (!item.isMovie) episodesHeaderIndex else 2
    val recsSectionIndex = 2 + seasonsBlockCount + (if (!item.isMovie) 1 else 0) + episodesBlockCount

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
            KairoBadge(if (item.isMovie) "CINE · FILME" else "CINE · SÉRIE", hot = true)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(KairoColors.Surface)
                        .border(1.dp, KairoColors.Line, RoundedCornerShape(10.dp))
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

        // Quick section index bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            KairoActionChip("FICHA & SINOPSE") {
                scope.launch { listState.animateScrollToItem(1) }
            }
            if (!item.isMovie) {
                KairoActionChip("EPISÓDIOS (${orderedEpisodes.size})") {
                    scope.launch { listState.animateScrollToItem(episodesSectionIndex) }
                }
            }
            if (detail.recommendations.isNotEmpty()) {
                KairoActionChip("RELACIONADOS (${detail.recommendations.size})") {
                    scope.launch { listState.animateScrollToItem(recsSectionIndex) }
                }
            }
        }

        LazyColumn(
            state = listState,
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
                        if (!item.posterUrl.isNullOrBlank()) {
                            AsyncImage(
                                model = item.posterUrl,
                                contentDescription = item.title,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = item.title,
                            fontFamily = InterFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 18.sp,
                            color = KairoColors.Text,
                        )
                        if (!item.originalTitle.isNullOrBlank() && !item.originalTitle.equals(item.title, ignoreCase = true)) {
                            Text(
                                text = item.originalTitle,
                                fontFamily = InterFamily,
                                fontSize = 12.sp,
                                color = KairoColors.Muted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        val meta = listOfNotNull(
                            item.year?.toString(),
                            item.audioLabel,
                            item.quality,
                            item.runtimeMinutes?.let { if (item.isMovie) "${it}m" else "${it}m/ep" },
                            item.rating?.let { "★ ${String.format(Locale.ROOT, "%.1f", it)}" },
                        ).joinToString(" · ")
                        if (meta.isNotEmpty()) {
                            Text(meta, fontFamily = JetBrainsMonoFamily, fontSize = 12.sp, color = KairoColors.Muted)
                        }
                        if (item.genres.isNotEmpty()) {
                            Text(
                                text = item.genres.map { CinemetaFallback.genrePt(it) }.distinct().take(4).joinToString(" · "),
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 12.sp,
                                color = accentText,
                            )
                        }
                        if (item.isMovie && detail.episodes.isNotEmpty()) {
                            val movieEp = detail.episodes.first()
                            val isSaved = downloadedEpisodeIds.contains(movieEp.id)
                            val dlPct = downloadingProgress[movieEp.id]
                            Spacer(modifier = Modifier.height(4.dp))
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Row(
                                    modifier = Modifier
                                        .defaultMinSize(minWidth = 44.dp, minHeight = 44.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(accent)
                                        .clickable { onPlayEpisode(movieEp) }
                                        .padding(horizontal = 14.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.PlayArrow,
                                        contentDescription = "Assistir",
                                        tint = onAccent,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Text(
                                        text = "ASSISTIR AGORA",
                                        fontFamily = JetBrainsMonoFamily,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 12.sp,
                                        color = onAccent,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .size(44.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(if (isSaved) KairoColors.SavedBg else KairoColors.Surface)
                                        .border(
                                            1.dp,
                                            if (isSaved) KairoColors.SavedGreen else KairoColors.LineStrong,
                                            RoundedCornerShape(10.dp),
                                        )
                                        .clickable(enabled = dlPct == null) {
                                            if (isSaved) onDeleteDownloadedEpisode(movieEp.id)
                                            else onDownloadEpisode(movieEp)
                                        },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    when {
                                        dlPct != null -> CircularProgressIndicator(
                                            progress = { (dlPct / 100f).coerceIn(0.05f, 1f) },
                                            color = accent,
                                            strokeWidth = 2.dp,
                                            modifier = Modifier.size(18.dp),
                                        )
                                        isSaved -> Icon(
                                            imageVector = Icons.Outlined.Check,
                                            contentDescription = "Remover download",
                                            tint = KairoColors.SavedGreen,
                                            modifier = Modifier.size(18.dp),
                                        )
                                        else -> Icon(
                                            imageVector = Icons.Outlined.Download,
                                            contentDescription = "Baixar offline",
                                            tint = KairoColors.Text,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    KairoSectionHeader("Sinopse & Ficha Técnica", item.imdbId ?: "Cine")
                    val synopsisText = item.synopsis?.trim()
                    if (!synopsisText.isNullOrBlank()) {
                        Text(
                            text = synopsisText,
                            fontFamily = InterFamily,
                            fontSize = 13.sp,
                            lineHeight = 19.sp,
                            color = KairoColors.Muted,
                            maxLines = if (synopsisExpanded) Int.MAX_VALUE else 4,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (synopsisText.length > 200) {
                            Box(
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 44.dp, minHeight = 44.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .clickable { synopsisExpanded = !synopsisExpanded }
                                    .padding(horizontal = 4.dp),
                                contentAlignment = Alignment.CenterStart,
                            ) {
                                Text(
                                    text = if (synopsisExpanded) "VER MENOS" else "VER MAIS",
                                    fontFamily = JetBrainsMonoFamily,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 12.sp,
                                    color = accentText,
                                )
                            }
                        }
                    } else if (!isLoading) {
                        Text(
                            text = "Sinopse indisponível para este título no momento.",
                            fontFamily = InterFamily,
                            fontSize = 12.sp,
                            color = KairoColors.Muted,
                        )
                    }

                    val detailsRows = buildList<Pair<String, String>> {
                        add("Formato" to if (item.isMovie) "Filme" else if (detail.seasons.size > 1) "Série (${detail.seasons.size} temporadas)" else "Série")
                        item.originalTitle?.takeIf { it.isNotBlank() && !it.equals(item.title, ignoreCase = true) }
                            ?.let { add("Original" to it) }
                        item.year?.let { add("Ano" to it.toString()) }
                        item.runtimeMinutes?.let { add("Duração" to if (item.isMovie) "$it min" else "$it min / ep") }
                        item.rating?.let { add("Avaliação" to "★ ${String.format(Locale.ROOT, "%.1f", it)}") }
                        listOfNotNull(item.audioLabel, item.quality).takeIf { it.isNotEmpty() }
                            ?.let { add("Versão" to it.joinToString(" · ")) }
                        if (item.platforms.isNotEmpty()) add("Catálogo" to item.platforms.joinToString(", "))
                        if (item.genres.isNotEmpty()) add("Gêneros" to item.genres.map { CinemetaFallback.genrePt(it) }.distinct().joinToString(" · "))
                        item.director?.takeIf { it.isNotBlank() }?.let { add("Direção" to it) }
                        item.castSummary?.takeIf { it.isNotBlank() }?.let { add("Elenco" to it) }
                    }
                    val largeFontScale = LocalDensity.current.fontScale >= 1.3f
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(KairoColors.Surface)
                            .border(1.dp, KairoColors.Line, RoundedCornerShape(10.dp))
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(if (largeFontScale) 10.dp else 6.dp),
                    ) {
                        detailsRows.forEach { (label, value) ->
                            if (largeFontScale) {
                                Column(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    Text(
                                        text = label.uppercase(),
                                        fontFamily = JetBrainsMonoFamily,
                                        fontSize = 12.sp,
                                        color = KairoColors.Muted,
                                    )
                                    Text(
                                        text = value,
                                        fontFamily = InterFamily,
                                        fontSize = 13.sp,
                                        color = KairoColors.Text,
                                    )
                                }
                            } else {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    verticalAlignment = Alignment.Top,
                                ) {
                                    Text(
                                        text = label.uppercase(),
                                        fontFamily = JetBrainsMonoFamily,
                                        fontSize = 12.sp,
                                        color = KairoColors.Muted,
                                        modifier = Modifier.width(92.dp),
                                    )
                                    Text(
                                        text = value,
                                        fontFamily = InterFamily,
                                        fontSize = 12.sp,
                                        color = KairoColors.Text,
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (!item.isMovie && detail.seasons.size > 1) {
                item {
                    KairoSectionHeader("Temporadas", "${detail.seasons.size} disponíveis")
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        detail.seasons.forEach { season ->
                            KairoFilterChip(
                                label = season.name,
                                selected = selectedSeasonNum == season.number,
                                onClick = { selectedSeasonNum = season.number },
                            )
                        }
                    }
                }
            }

            if (!item.isMovie) {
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
                            if (seasonEpisodes.size > 1) {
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
                            val numBuckets = (orderedEpisodes.size + bucketSize - 1) / bucketSize
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                repeat(numBuckets) { bIdx ->
                                    val start = bIdx * bucketSize + 1
                                    val end = ((bIdx + 1) * bucketSize).coerceAtMost(orderedEpisodes.size)
                                    KairoFilterChip(
                                        label = "$start–$end",
                                        selected = safeBucket == bIdx,
                                        onClick = { selectedBucket = bIdx },
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (isLoading && detail.episodes.isEmpty()) {
                item { LoadingRow("Carregando detalhes do RedeCanais...") }
            } else if (visibleEpisodes.isEmpty()) {
                item {
                    EmptyBox(
                        message = errorMessage ?: "Nenhum vídeo disponível nesta página.",
                        actionLabel = "TENTAR NOVAMENTE",
                        onAction = onRetry,
                    )
                }
            } else if (!item.isMovie) {
                items(visibleEpisodes, key = { it.id }, contentType = { "cine_episode_row" }) { ep ->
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
                                    "T${ep.seasonNumber}",
                                    ep.audioType ?: item.audioLabel,
                                    "MP4",
                                ).joinToString(" · "),
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 12.sp,
                                color = KairoColors.Muted,
                            )
                        }
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            val isSaved = downloadedEpisodeIds.contains(ep.id)
                            val dlPct = downloadingProgress[ep.id]
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (isSaved) KairoColors.SavedBg else KairoColors.Bg)
                                    .border(
                                        1.dp,
                                        if (isSaved) KairoColors.SavedGreen else KairoColors.LineStrong,
                                        RoundedCornerShape(10.dp),
                                    )
                                    .clickable(enabled = dlPct == null) {
                                        if (isSaved) onDeleteDownloadedEpisode(ep.id)
                                        else onDownloadEpisode(ep)
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                when {
                                    dlPct != null -> CircularProgressIndicator(
                                        progress = { (dlPct / 100f).coerceIn(0.05f, 1f) },
                                        color = accent,
                                        strokeWidth = 2.dp,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    isSaved -> Icon(
                                        imageVector = Icons.Outlined.Check,
                                        contentDescription = "Remover download",
                                        tint = KairoColors.SavedGreen,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    else -> Icon(
                                        imageVector = Icons.Outlined.Download,
                                        contentDescription = "Baixar episódio",
                                        tint = KairoColors.Text,
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                            }
                            KairoBadge("PLAY", hot = false)
                        }
                    }
                }
            }

            if (detail.recommendations.isNotEmpty()) {
                item {
                    KairoSectionHeader("Relacionados", "${detail.recommendations.size}")
                    Spacer(modifier = Modifier.height(8.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(detail.recommendations, key = { it.id }, contentType = { "cine_rec_card" }) { rec ->
                            Box(modifier = Modifier.width(120.dp)) {
                                PosterArtCard(
                                    title = rec.title,
                                    subtitle = rec.year?.toString() ?: "Cine",
                                    imageUrl = rec.posterUrl,
                                    topLeftBadge = rec.audioLabel,
                                    onClick = { onOpenRec(rec) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
