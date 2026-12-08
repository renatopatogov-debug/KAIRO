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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Favorite
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.kairo.app.model.CineCategory
import com.kairo.app.model.CineDetailData
import com.kairo.app.model.CineEpisode
import com.kairo.app.model.CineItem
import com.kairo.app.ui.components.EmptyBox
import com.kairo.app.ui.components.KairoBadge
import com.kairo.app.ui.components.KairoSectionHeader
import com.kairo.app.ui.components.PosterArtCard
import com.kairo.app.ui.theme.InterFamily
import com.kairo.app.ui.theme.JetBrainsMonoFamily
import com.kairo.app.ui.theme.KairoColors
import com.kairo.app.ui.theme.LocalKairoAccent

@Composable
fun CineTabView(
    gridState: LazyGridState,
    offlineMode: Boolean,
    items: List<CineItem>,
    categories: List<CineCategory>,
    selectedCategoryId: String,
    isLoading: Boolean,
    errorMessage: String? = null,
    onRetry: () -> Unit = {},
    onSelectCategory: (String) -> Unit,
    onSearch: (String) -> Unit,
    onOpenItem: (CineItem) -> Unit,
    bottomPaddingDp: Int,
) {
    var query by rememberSaveable { mutableStateOf("") }
    val focus = LocalFocusManager.current

    LazyVerticalGrid(
        state = gridState,
        columns = GridCells.Fixed(2),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = bottomPaddingDp.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(span = { GridItemSpan(2) }) {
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
            item(span = { GridItemSpan(2) }) {
                EmptyBox("Modo offline ativo. Conecte-se à internet para navegar em Cine.")
            }
            return@LazyVerticalGrid
        }

        if (isLoading && items.isEmpty()) {
            item(span = { GridItemSpan(2) }) {
                LoadingRow("Carregando catálogo de Cine...")
            }
        } else if (items.isEmpty()) {
            item(span = { GridItemSpan(2) }) {
                EmptyBox(
                    message = errorMessage ?: "Nenhum título encontrado em Cine para esta busca/categoria.",
                    actionLabel = "TENTAR NOVAMENTE",
                    onAction = onRetry,
                )
            }
        } else {
            items(items, key = { it.id }, contentType = { "cine_poster_card" }) { item ->
                val sub = listOfNotNull(
                    if (item.isMovie) "Filme" else "Série",
                    item.audioLabel,
                    item.year?.toString(),
                ).joinToString(" · ")
                PosterArtCard(
                    title = item.title,
                    subtitle = sub,
                    imageUrl = item.posterUrl,
                    topLeftBadge = item.audioLabel,
                    topLeftHot = item.audioLabel == "DUB",
                    bottomLeftBadge = item.quality,
                    onClick = { onOpenItem(item) },
                )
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
    onOpenRec: (CineItem) -> Unit,
    onClose: () -> Unit,
) {
    val accent = LocalKairoAccent.current
    val item = detail.item
    var selectedSeasonNum by remember(item.id, detail.seasons.size) {
        mutableIntStateOf(detail.seasons.firstOrNull()?.number ?: 1)
    }
    var audioFilter by remember(item.id) { mutableStateOf<String?>(null) }
    var ascending by remember(item.id) { mutableStateOf(true) }
    var selectedBucket by remember(item.id, selectedSeasonNum, audioFilter, ascending) { mutableIntStateOf(0) }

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
                        val meta = listOfNotNull(
                            item.year?.toString(),
                            item.audioLabel,
                            item.quality,
                        ).joinToString(" · ")
                        if (meta.isNotEmpty()) {
                            Text(meta, fontFamily = JetBrainsMonoFamily, fontSize = 11.sp, color = KairoColors.Muted)
                        }
                        if (item.genres.isNotEmpty()) {
                            Text(
                                text = item.genres.take(4).joinToString(" · "),
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 10.sp,
                                color = accent,
                            )
                        }
                        if (item.isMovie && detail.episodes.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(4.dp))
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(accent)
                                    .clickable { onPlayEpisode(detail.episodes.first()) }
                                    .padding(horizontal = 14.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.PlayArrow,
                                    contentDescription = "Assistir",
                                    tint = KairoColors.Text,
                                    modifier = Modifier.size(16.dp),
                                )
                                Text(
                                    text = "ASSISTIR AGORA",
                                    fontFamily = JetBrainsMonoFamily,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 11.sp,
                                    color = KairoColors.Text,
                                )
                            }
                        }
                    }
                }
            }

            if (!item.synopsis.isNullOrBlank()) {
                item {
                    Text(
                        text = item.synopsis,
                        fontFamily = InterFamily,
                        fontSize = 13.sp,
                        lineHeight = 19.sp,
                        color = KairoColors.Muted,
                    )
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
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "Episódios (${orderedEpisodes.size})",
                                fontFamily = InterFamily,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 15.sp,
                                color = KairoColors.Text,
                            )
                            if (seasonEpisodes.size > 1) {
                                KairoActionChip(if (ascending) "↑ EP. 1" else "↓ RECENTES") {
                                    ascending = !ascending
                                }
                            }
                        }
                        if (availableAudios.size > 1) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
                                fontSize = 11.sp,
                                color = KairoColors.Muted,
                            )
                        }
                        KairoBadge("PLAY", hot = ep.audioType == "DUB")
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
