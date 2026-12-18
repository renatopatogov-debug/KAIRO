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
import com.kairo.app.providers.CinemetaFallback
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
                            Text(meta, fontFamily = JetBrainsMonoFamily, fontSize = 12.sp, color = KairoColors.Muted)
                        }
                        if (anime.genres.isNotEmpty()) {
                            Text(anime.genres.map { CinemetaFallback.genrePt(it) }.distinct().take(4).joinToString(" · "), fontFamily = JetBrainsMonoFamily, fontSize = 12.sp, color = accentText)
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
                                fontSize = 12.sp,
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
                                        fontSize = 12.sp,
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
                                            .clip(RoundedCornerShape(10.dp))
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
                                            .clip(RoundedCornerShape(10.dp))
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
