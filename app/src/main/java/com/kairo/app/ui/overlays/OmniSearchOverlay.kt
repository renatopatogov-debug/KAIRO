package com.kairo.app.ui.overlays

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.kairo.app.model.AnimeItem
import com.kairo.app.model.CineItem
import com.kairo.app.model.ContinueItem
import com.kairo.app.model.ContinueMediaType
import com.kairo.app.model.DownloadedMangaChapter
import com.kairo.app.model.FavoriteItem
import com.kairo.app.model.KairoTab
import com.kairo.app.model.MangaItem
import com.kairo.app.model.MusicTrack
import com.kairo.app.model.YouTubeVideo
import com.kairo.app.ui.OmniSearchState
import com.kairo.app.ui.components.EmptyBox
import com.kairo.app.ui.components.KairoBadge
import com.kairo.app.ui.components.KairoSectionHeader
import com.kairo.app.ui.components.PosterArtCard
import com.kairo.app.ui.views.KairoActionChip
import com.kairo.app.ui.views.KairoFilterChip
import com.kairo.app.ui.theme.InterFamily
import com.kairo.app.ui.theme.JetBrainsMonoFamily
import com.kairo.app.ui.theme.KairoColors
import com.kairo.app.ui.theme.LocalKairoAccent
import com.kairo.app.ui.theme.LocalKairoAccentText
import com.kairo.app.ui.theme.SilkscreenFamily
import com.kairo.app.ui.views.KairoActionChip
import com.kairo.app.ui.views.KairoSearchBar
import com.kairo.app.ui.views.LoadingRow
import com.kairo.app.ui.views.TrackRowItem

/**
 * Busca Global (Omni-Search) — SPEC_KAIRO §3.
 * Overlay único pesquisando nos 4 módulos (YouTube, Animes, Mangás, Música)
 * + biblioteca local, priorizando os resultados da aba ativa no topo.
 * Consultas remotas rodam em paralelo com debounce; o Modo Offline restringe
 * automaticamente a busca à biblioteca local (downloads e histórico).
 */
private enum class OmniSection { LIBRARY, YOUTUBE, ANIMES, CINE, MANGAS, MUSIC }

private fun omniSectionOrder(
    activeTab: KairoTab,
    priorityScope: OmniSection? = null,
): List<OmniSection> {
    val base = listOf(
        OmniSection.LIBRARY,
        OmniSection.YOUTUBE,
        OmniSection.ANIMES,
        OmniSection.CINE,
        OmniSection.MANGAS,
        OmniSection.MUSIC,
    )
    if (priorityScope != null) {
        return listOf(priorityScope) + base.filter { it != priorityScope }
    }
    val active = when (activeTab) {
        KairoTab.YOUTUBE -> OmniSection.YOUTUBE
        KairoTab.OTAKU -> OmniSection.ANIMES
        KairoTab.CINE -> OmniSection.CINE
        KairoTab.MUSIC -> OmniSection.MUSIC
        KairoTab.HOME -> null
    } ?: return base
    return listOf(active, OmniSection.LIBRARY) + base.filter { it != active && it != OmniSection.LIBRARY }
}

@Composable
fun OmniSearchOverlay(
    state: OmniSearchState,
    activeTab: KairoTab,
    offlineMode: Boolean,
    currentTrackId: String?,
    downloadedAudioIds: Set<String>,
    recentSearches: List<String> = emptyList(),
    onQueryChange: (String) -> Unit,
    onRetry: (String) -> Unit = {},
    onRecordHistory: (String) -> Unit = {},
    onClearHistory: () -> Unit = {},
    onResumeContinue: (ContinueItem) -> Unit,
    onOpenFavorite: (FavoriteItem) -> Unit,
    onOpenDownloadedManga: (DownloadedMangaChapter) -> Unit,
    onPlayTrack: (List<MusicTrack>, Int) -> Unit,
    onPlayVideo: (YouTubeVideo) -> Unit,
    onOpenAnime: (AnimeItem) -> Unit,
    onRecoverAnimeCover: (AnimeItem) -> Unit = {},
    onOpenCine: (CineItem) -> Unit = {},
    onOpenManga: (MangaItem) -> Unit,
    onClose: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var priorityScope by remember { mutableStateOf<OmniSection?>(null) }
    val focus = LocalFocusManager.current
    val searchFocus = remember { FocusRequester() }
    val accent = LocalKairoAccent.current
    val accentText = LocalKairoAccentText.current

    // Foco automático no teclado ao abrir (toque duplo na aba ativa / ícone do header)
    LaunchedEffect(Unit) { searchFocus.requestFocus() }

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
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Busca Global",
                    fontFamily = InterFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 20.sp,
                    color = KairoColors.Text,
                )
                Text(
                    text = if (offlineMode) "modo offline · apenas biblioteca local" else "5 módulos + biblioteca local · sem algoritmo",
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 12.sp,
                    color = KairoColors.Muted,
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            KairoActionChip("FECHAR", onClick = {
                focus.clearFocus()
                onClose()
            })
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(KairoColors.Line),
        )

        KairoSearchBar(
            value = query,
            onValueChange = {
                query = it
                onQueryChange(it)
            },
            placeholder = "Buscar em YouTube, Animes, Cine, Mangás, Música...",
            onSubmit = {
                focus.clearFocus()
                onRecordHistory(query)
            },
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp)
                .focusRequester(searchFocus),
        )

        val libraryCount = state.continueItems.size + state.favorites.size +
            state.savedTracks.size + state.downloadedChapters.size
        val scopeOptions = listOf(
            null to "Tudo",
            OmniSection.MUSIC to "Música",
            OmniSection.ANIMES to "Animes",
            OmniSection.MANGAS to "Mangás",
            OmniSection.CINE to "Cine",
            OmniSection.YOUTUBE to "YouTube",
            OmniSection.LIBRARY to "Biblioteca",
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, bottom = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            scopeOptions.forEach { (section, baseLabel) ->
                val count = if (query.isBlank() || section == null) {
                    0
                } else {
                    when (section) {
                        OmniSection.MUSIC -> state.music.size
                        OmniSection.ANIMES -> state.animes.size
                        OmniSection.MANGAS -> state.mangas.size
                        OmniSection.CINE -> state.cine.size
                        OmniSection.YOUTUBE -> state.youtube.size
                        OmniSection.LIBRARY -> libraryCount
                    }
                }
                val label = if (count > 0) "$baseLabel ($count)" else baseLabel
                KairoFilterChip(
                    label = label,
                    selected = priorityScope == section,
                    onClick = {
                        priorityScope = if (section != null && priorityScope == section) null else section
                    },
                )
            }
        }

        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (query.isBlank()) {
                if (recentSearches.isNotEmpty()) {
                    item(key = "recent_omni") {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(modifier = Modifier.weight(1f)) {
                                    KairoSectionHeader("Buscas recentes", "${recentSearches.size}")
                                }
                                Spacer(modifier = Modifier.width(8.dp))
                                KairoActionChip("× LIMPAR", onClick = onClearHistory)
                            }
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(7.dp),
                            ) {
                                recentSearches.forEach { term ->
                                    KairoFilterChip(
                                        label = term,
                                        selected = false,
                                        onClick = {
                                            query = term
                                            onQueryChange(term)
                                            onRecordHistory(term)
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
                item(key = "hints") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(
                            OmniSection.YOUTUBE to "YOUTUBE · vídeos, canais e fila pessoal",
                            OmniSection.ANIMES to "ANIMES · Otakulogia + AnimesTVS + AnimeFire + animesfhd",
                            OmniSection.CINE to "CINE · filmes, séries, doramas e desenhos (RedeCanais)",
                            OmniSection.MANGAS to "MANGÁS · MangaDex + MangaLivre / MangaLer + KakaManga",
                            OmniSection.MUSIC to "MÚSICA · YT Music + Metrolist / Vivi / FastAPI",
                            OmniSection.LIBRARY to "BIBLIOTECA · favoritos, histórico e downloads",
                        ).forEach { (section, line) ->
                            val isSelected = priorityScope == section
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(KairoColors.Surface)
                                    .border(
                                        width = 1.dp,
                                        color = if (isSelected) accent else KairoColors.Line,
                                        shape = RoundedCornerShape(10.dp),
                                    )
                                    .clickable {
                                        priorityScope = if (isSelected) null else section
                                    }
                                    .padding(horizontal = 12.dp, vertical = 12.dp),
                            ) {
                                Text(
                                    text = line,
                                    fontFamily = JetBrainsMonoFamily,
                                    fontSize = 12.sp,
                                    color = if (isSelected) KairoColors.Text else KairoColors.Muted,
                                )
                            }
                        }
                        Text(
                            text = "DICA // toque em um módulo acima para priorizá-lo no topo",
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 12.sp,
                            color = accentText,
                        )
                    }
                }
                return@LazyColumn
            }

            if (state.isLoading) {
                item(key = "loading") {
                    LoadingRow("Consultando YouTube, Animes, Cine, Mangás e Música...")
                }
            }

            omniSectionOrder(activeTab, priorityScope).forEach { section ->
                when (section) {
                    OmniSection.LIBRARY -> {
                        if (state.continueItems.isNotEmpty()) {
                            item(key = "cont_head") {
                                KairoSectionHeader("Continuar de onde parou", "local · ${state.continueItems.size}")
                            }
                            items(state.continueItems.take(6), key = { "cont_${it.id}" }, contentType = { "omni_lib_row" }) { item ->
                                OmniLibraryRow(
                                    label = item.mediaType.name,
                                    hot = item.mediaType != ContinueMediaType.YOUTUBE,
                                    saved = false,
                                    title = item.title,
                                    subtitle = item.subtitle,
                                    onClick = { onResumeContinue(item) },
                                )
                            }
                        }
                        if (state.favorites.isNotEmpty()) {
                            item(key = "fav_head") {
                                KairoSectionHeader("Favoritos", "local · ${state.favorites.size}")
                            }
                            items(state.favorites.take(6), key = { "fav_${it.id}" }, contentType = { "omni_lib_row" }) { fav ->
                                OmniLibraryRow(
                                    label = fav.mediaType.name,
                                    hot = fav.mediaType != ContinueMediaType.YOUTUBE,
                                    saved = false,
                                    title = fav.title,
                                    subtitle = fav.subtitle.ifBlank { "Favorito" },
                                    onClick = { onOpenFavorite(fav) },
                                )
                            }
                        }
                        if (state.downloadedChapters.isNotEmpty()) {
                            item(key = "dl_head") {
                                KairoSectionHeader("Capítulos Offline", "downloads · ${state.downloadedChapters.size}")
                            }
                            items(state.downloadedChapters.take(8), key = { "dl_${it.chapterId}" }, contentType = { "omni_lib_row" }) { dl ->
                                OmniLibraryRow(
                                    label = "OFFLINE",
                                    hot = false,
                                    saved = true,
                                    title = dl.mangaTitle,
                                    subtitle = "${dl.label} · ${dl.pageCount} págs",
                                    onClick = { onOpenDownloadedManga(dl) },
                                )
                            }
                        }
                        if (state.savedTracks.isNotEmpty()) {
                            item(key = "st_head") {
                                KairoSectionHeader("Músicas Salvas", "local · ${state.savedTracks.size}")
                            }
                            itemsIndexed(state.savedTracks.take(8), key = { idx, tr -> "st_${tr.id}_$idx" }, contentType = { _, _ -> "omni_track_row" }) { idx, track ->
                                TrackRowItem(
                                    indexText = "${idx + 1}",
                                    track = track,
                                    isCurrent = track.id == currentTrackId,
                                    isOffline = downloadedAudioIds.contains(track.id),
                                    onClick = { onPlayTrack(state.savedTracks, idx) },
                                )
                            }
                        }
                    }

                    OmniSection.YOUTUBE -> {
                        if (state.youtube.isNotEmpty()) {
                            item(key = "yt_head") {
                                KairoSectionHeader("YouTube", "${state.youtube.size} vídeos")
                            }
                            items(state.youtube.take(8), key = { "yt_${it.videoId}" }, contentType = { "omni_video_row" }) { video ->
                                OmniVideoRow(video = video, onPlay = { onPlayVideo(video) })
                            }
                        }
                    }

                    OmniSection.ANIMES -> {
                        if (state.animes.isNotEmpty()) {
                            item(key = "an_head") {
                                KairoSectionHeader("Animes", "${state.animes.size} resultados")
                            }
                            item(key = "an_row") {
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    items(state.animes.take(12), key = { "anp_${it.id}" }, contentType = { "omni_poster_card" }) { anime ->
                                        Box(modifier = Modifier.width(118.dp)) {
                                            PosterArtCard(
                                                title = anime.title,
                                                subtitle = listOfNotNull(anime.audioMix, anime.year?.toString())
                                                    .joinToString(" · ")
                                                    .ifBlank { "ANIME" },
                                                imageUrl = anime.posterUrl,
                                                topLeftBadge = if (anime.hasNewEpisode) "NOVO EP" else null,
                                                topLeftHot = anime.hasNewEpisode,
                                                onClick = { onOpenAnime(anime) },
                                                onImageError = { onRecoverAnimeCover(anime) },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    OmniSection.CINE -> {
                        if (state.cine.isNotEmpty()) {
                            item(key = "ci_head") {
                                KairoSectionHeader("Cine", "${state.cine.size} resultados")
                            }
                            item(key = "ci_row") {
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    items(state.cine.take(12), key = { "cip_${it.id}" }, contentType = { "omni_poster_card" }) { cineItem ->
                                        Box(modifier = Modifier.width(118.dp)) {
                                            PosterArtCard(
                                                title = cineItem.title,
                                                subtitle = listOfNotNull(
                                                    if (cineItem.isMovie) "Filme" else "Série",
                                                    cineItem.audioLabel,
                                                    cineItem.year?.toString(),
                                                ).joinToString(" · "),
                                                imageUrl = cineItem.posterUrl,
                                                topLeftBadge = cineItem.audioLabel,
                                                topLeftHot = false,
                                                bottomLeftBadge = cineItem.quality,
                                                onClick = { onOpenCine(cineItem) },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    OmniSection.MANGAS -> {
                        if (state.mangas.isNotEmpty()) {
                            item(key = "mg_head") {
                                KairoSectionHeader("Mangás", "${state.mangas.size} resultados")
                            }
                            item(key = "mg_row") {
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    items(state.mangas.take(12), key = { "mgp_${it.id}" }, contentType = { "omni_poster_card" }) { manga ->
                                        Box(modifier = Modifier.width(118.dp)) {
                                            PosterArtCard(
                                                title = manga.title,
                                                subtitle = manga.year?.toString() ?: "MangaDex",
                                                imageUrl = manga.coverUrl,
                                                topLeftBadge = "MANGÁ",
                                                onClick = { onOpenManga(manga) },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    OmniSection.MUSIC -> {
                        if (state.music.isNotEmpty()) {
                            item(key = "mu_head") {
                                KairoSectionHeader("Música", "${state.music.size} faixas")
                            }
                            itemsIndexed(state.music.take(10), key = { idx, tr -> "mu_${tr.id}_$idx" }, contentType = { _, _ -> "omni_track_row" }) { idx, track ->
                                TrackRowItem(
                                    indexText = "${idx + 1}",
                                    track = track,
                                    isCurrent = track.id == currentTrackId,
                                    isOffline = downloadedAudioIds.contains(track.id),
                                    onClick = { onPlayTrack(state.music, idx) },
                                )
                            }
                        }
                    }
                }
            }

            val nothingRemote = !state.isLoading &&
                state.youtube.isEmpty() && state.animes.isEmpty() && state.cine.isEmpty() &&
                state.mangas.isEmpty() && state.music.isEmpty()
            val nothingLibrary = state.continueItems.isEmpty() &&
                state.favorites.isEmpty() && state.savedTracks.isEmpty() &&
                state.downloadedChapters.isEmpty()
            if (nothingRemote && nothingLibrary) {
                item(key = "none") {
                    EmptyBox(
                        message = state.remoteError ?: "Nada encontrado para \"${state.query}\".",
                        actionLabel = if (state.remoteError != null) "TENTAR NOVAMENTE" else null,
                        onAction = { onRetry(state.query) },
                    )
                }
            }
        }
    }
}

@Composable
private fun OmniLibraryRow(
    label: String,
    hot: Boolean,
    saved: Boolean,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(KairoColors.Surface)
            .border(1.dp, KairoColors.Line, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 11.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                fontFamily = InterFamily,
                fontWeight = FontWeight.SemiBold,
                fontSize = 14.sp,
                color = KairoColors.Text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                fontFamily = JetBrainsMonoFamily,
                fontSize = 12.sp,
                color = KairoColors.Muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(modifier = Modifier.width(8.dp))
        KairoBadge(label, hot = hot, saved = saved)
    }
}

@Composable
private fun OmniVideoRow(video: YouTubeVideo, onPlay: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(KairoColors.Surface)
            .border(1.dp, KairoColors.Line, RoundedCornerShape(10.dp))
            .clickable(onClick = onPlay)
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .width(104.dp)
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(6.dp))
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
            if (video.durationText.isNotBlank()) {
                Text(
                    text = video.durationText,
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 12.sp,
                    color = KairoColors.Text,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(4.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color.Black.copy(alpha = 0.72f))
                        .padding(horizontal = 4.dp, vertical = 1.dp),
                )
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = video.title,
                fontFamily = InterFamily,
                fontWeight = FontWeight.SemiBold,
                fontSize = 13.sp,
                lineHeight = 17.sp,
                color = KairoColors.Text,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = video.channel,
                fontFamily = JetBrainsMonoFamily,
                fontSize = 12.sp,
                color = KairoColors.Muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
