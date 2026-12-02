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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Favorite
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.PlaylistAdd
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.kairo.app.core.AudioSessionState
import com.kairo.app.model.AnimeAudioPref
import com.kairo.app.model.AnimeItem
import com.kairo.app.model.ContinueItem
import com.kairo.app.model.ContinueMediaType
import com.kairo.app.model.DownloadedMangaChapter
import com.kairo.app.model.FollowedChannel
import com.kairo.app.model.KairoLibrarySnapshot
import com.kairo.app.model.KairoSettings
import com.kairo.app.model.MangaItem
import com.kairo.app.model.MusicTrack
import com.kairo.app.model.YouTubeVideo
import com.kairo.app.providers.AnimeCategory
import com.kairo.app.providers.MangaFilter
import com.kairo.app.ui.components.EmptyBox
import com.kairo.app.ui.components.KairoBadge
import com.kairo.app.ui.components.KairoProgressBar
import com.kairo.app.ui.components.KairoSectionHeader
import com.kairo.app.ui.components.PosterArtCard
import com.kairo.app.ui.components.formatBytes
import com.kairo.app.ui.theme.InterFamily
import com.kairo.app.ui.theme.JetBrainsMonoFamily
import com.kairo.app.ui.theme.KairoColors
import com.kairo.app.ui.theme.LocalKairoAccent

/* ============================================================================
   1. HOME TAB (Continuar de onde parou + Áudio Rápido + Offline Agregado)
   ============================================================================ */

@Composable
fun HomeTabView(
    listState: LazyListState,
    library: KairoLibrarySnapshot,
    offlineMode: Boolean,
    audioState: AudioSessionState,
    onResumeContinue: (ContinueItem) -> Unit,
    onOpenOfflineManga: (DownloadedMangaChapter) -> Unit,
    onPlayTrack: (List<MusicTrack>, Int) -> Unit,
    onOpenTabCatalog: () -> Unit,
    bottomPaddingDp: Int,
) {
    val accent = LocalKairoAccent.current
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

    val continueVisible = remember(library.continueItems, offlineMode, downloadedMangaMap) {
        if (!offlineMode) {
            library.continueItems
        } else {
            library.continueItems.filter { item ->
                item.mediaType == ContinueMediaType.MANGA &&
                    item.mangaChapterId != null &&
                    library.downloadedChapters.any { it.chapterId == item.mangaChapterId }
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
        item {
            KairoSectionHeader(
                title = if (offlineMode) "Disponível Offline" else "Continuar de onde parou",
                meta = "toque duplo na aba = busca",
            )
            Spacer(modifier = Modifier.height(10.dp))

            if (continueVisible.isNotEmpty()) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(continueVisible, key = { it.id }) { item ->
                        val isSavedOffline = item.mangaChapterId != null &&
                            library.downloadedChapters.any { it.chapterId == item.mangaChapterId }
                        ContinueResumeCard(
                            item = item,
                            isOffline = isSavedOffline,
                            onClick = { onResumeContinue(item) },
                        )
                    }
                }
            } else if (offlineMode && library.downloadedChapters.isNotEmpty()) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(library.downloadedChapters, key = { it.chapterId }) { ch ->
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
                            KairoBadge("LER", saved = true)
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

        if (!offlineMode && library.favorites.isNotEmpty()) {
            item {
                KairoSectionHeader(
                    title = "Favoritos",
                    meta = "${library.favorites.size} itens",
                )
                Spacer(modifier = Modifier.height(10.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(library.favorites.take(10), key = { it.id }) { fav ->
                        Box(
                            modifier = Modifier
                                .width(120.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(KairoColors.Surface)
                                .border(1.dp, KairoColors.Line, RoundedCornerShape(10.dp))
                                .clickable { onOpenTabCatalog() },
                        ) {
                            Column {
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
                                        text = if (fav.mediaType == ContinueMediaType.MANGA) "MANGÁ" else "ANIME",
                                        hot = true,
                                        modifier = Modifier.padding(6.dp),
                                    )
                                }
                                Text(
                                    text = fav.title,
                                    fontFamily = InterFamily,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 12.sp,
                                    color = KairoColors.Text,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(8.dp),
                                )
                            }
                        }
                    }
                }
            }
        }

        item {
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "KAIRO // LOCAL-FIRST AMOLED",
                fontFamily = JetBrainsMonoFamily,
                fontSize = 10.sp,
                color = accent.copy(alpha = 0.75f),
            )
        }
    }
}

@Composable
private fun ContinueResumeCard(
    item: ContinueItem,
    isOffline: Boolean,
    onClick: () -> Unit,
) {
    val label = when (item.mediaType) {
        ContinueMediaType.MANGA -> "MANGÁ"
        ContinueMediaType.ANIME -> "ANIME"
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
            if (isOffline) {
                KairoBadge("OFFLINE", saved = true)
            } else {
                KairoBadge("${item.progressPercent}%")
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
   2. YOUTUBE TAB (Zero Algoritmo · Inscritos RSS + Fila + Busca/Adapter)
   ============================================================================ */

@Composable
fun YouTubeTabView(
    listState: LazyListState,
    offlineMode: Boolean,
    library: KairoLibrarySnapshot,
    feed: List<YouTubeVideo>,
    searchResults: List<YouTubeVideo>,
    channelResults: List<FollowedChannel>,
    isLoading: Boolean,
    onSearch: (String) -> Unit,
    onFollowInput: (String) -> Unit,
    onToggleFollow: (FollowedChannel) -> Unit,
    onToggleQueue: (YouTubeVideo) -> Unit,
    onRefreshFeed: () -> Unit,
    onPlayVideo: (YouTubeVideo) -> Unit,
    bottomPaddingDp: Int,
) {
    var subTab by rememberSaveable { mutableIntStateOf(0) } // 0: Inscritos, 1: Fila, 2: Buscar
    var query by rememberSaveable { mutableStateOf("") }
    val focus = LocalFocusManager.current
    val accent = LocalKairoAccent.current

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = bottomPaddingDp.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            KairoSectionHeader(
                title = "YouTube",
                meta = "sem algoritmo · adapter nativo",
            )
            Spacer(modifier = Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("Inscritos", "Fila (${library.youtubeQueue.size})", "Buscar").forEachIndexed { idx, label ->
                    KairoFilterChip(
                        label = label,
                        selected = subTab == idx,
                        onClick = { subTab = idx },
                    )
                }
                Spacer(modifier = Modifier.weight(1f))
                if (subTab == 0 && !offlineMode) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(KairoColors.Surface)
                            .border(1.dp, KairoColors.Line, RoundedCornerShape(8.dp))
                            .clickable(onClick = onRefreshFeed),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Refresh,
                            contentDescription = "Atualizar inscritos",
                            tint = KairoColors.Text,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }
        }

        if (offlineMode) {
            item {
                EmptyBox("Streaming de vídeos do YouTube requer conexão. Desative o Modo Offline no topo para assistir ou buscar.")
            }
            return@LazyColumn
        }

        if (subTab == 2) {
            item {
                KairoSearchBar(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = "Buscar vídeos, canais ou colar URL...",
                    onSubmit = {
                        focus.clearFocus()
                        onSearch(query)
                    },
                )
            }
            if (isLoading) {
                item { LoadingRow("Consultando InnerTube / Piped...") }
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
                                    .padding(12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(ch.name, fontFamily = InterFamily, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = KairoColors.Text)
                                    Text(ch.handle ?: ch.channelId, fontFamily = JetBrainsMonoFamily, fontSize = 11.sp, color = KairoColors.Muted)
                                }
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
            items(searchResults, key = { it.videoId }) { video ->
                val inQueue = library.youtubeQueue.any { it.videoId == video.videoId }
                YouTubeVideoCard(
                    video = video,
                    inQueue = inQueue,
                    onPlay = { onPlayVideo(video) },
                    onToggleQueue = { onToggleQueue(video) },
                )
            }
        } else if (subTab == 1) {
            if (library.youtubeQueue.isEmpty()) {
                item {
                    EmptyBox("Sua Fila pessoal está vazia. Adicione vídeos pela aba Buscar para assistir no seu ritmo.")
                }
            } else {
                items(library.youtubeQueue, key = { it.videoId }) { video ->
                    YouTubeVideoCard(
                        video = video,
                        inQueue = true,
                        onPlay = { onPlayVideo(video) },
                        onToggleQueue = { onToggleQueue(video) },
                    )
                }
            }
        } else {
            // Inscritos (RSS Atom)
            if (library.followedChannels.isEmpty()) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        EmptyBox("Nenhum canal acompanhado ainda. Busque um canal na aba Buscar ou cole o link/ID (UC...) abaixo:")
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
                item {
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        library.followedChannels.forEach { ch ->
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(KairoColors.Surface)
                                    .border(1.dp, KairoColors.Line, RoundedCornerShape(8.dp))
                                    .clickable { onToggleFollow(ch) }
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(ch.name, fontFamily = JetBrainsMonoFamily, fontSize = 11.sp, color = KairoColors.Text)
                                Text("×", fontFamily = JetBrainsMonoFamily, fontSize = 12.sp, color = accent)
                            }
                        }
                    }
                }
                if (isLoading) {
                    item { LoadingRow("Sincronizando feeds RSS dos canais...") }
                }
                if (feed.isEmpty() && !isLoading) {
                    item { EmptyBox("Sem vídeos recentes nos feeds RSS. Toque em Atualizar.") }
                } else {
                    items(feed, key = { it.videoId }) { video ->
                        val inQueue = library.youtubeQueue.any { it.videoId == video.videoId }
                        YouTubeVideoCard(
                            video = video,
                            inQueue = inQueue,
                            onPlay = { onPlayVideo(video) },
                            onToggleQueue = { onToggleQueue(video) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun YouTubeVideoCard(
    video: YouTubeVideo,
    inQueue: Boolean,
    onPlay: () -> Unit,
    onToggleQueue: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(KairoColors.Surface)
            .border(1.dp, KairoColors.Line, RoundedCornerShape(12.dp))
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
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = listOfNotNull(video.channel, video.publishedText.takeIf { it.isNotBlank() }).joinToString(" · "),
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 11.sp,
                    color = KairoColors.Muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Box(
                modifier = Modifier
                    .size(40.dp)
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
        }
    }
}

/* ============================================================================
   3. ANIMES TAB (Otakulogia + AniList + animesfhd + Filtros Dub/Leg & Gênero)
   ============================================================================ */

@Composable
fun AnimesTabView(
    gridState: LazyGridState,
    offlineMode: Boolean,
    settings: KairoSettings,
    animes: List<AnimeItem>,
    categories: List<AnimeCategory>,
    selectedCategoryId: String?,
    isLoading: Boolean,
    onSelectAudioPref: (AnimeAudioPref) -> Unit,
    onSelectCategory: (String?) -> Unit,
    onSearch: (String) -> Unit,
    onOpenAnime: (AnimeItem) -> Unit,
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
                    title = "Animes",
                    meta = "Otakulogia + AniList + HLS",
                )
                if (!offlineMode) {
                    KairoSearchBar(
                        value = query,
                        onValueChange = { query = it },
                        placeholder = "Buscar animes (Otakulogia + SFHD)...",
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
            item(span = { GridItemSpan(2) }) {
                EmptyBox("Nenhum episódio de anime salvo offline. Desative o Modo Offline no topo para navegar no catálogo.")
            }
            return@LazyVerticalGrid
        }

        if (isLoading && animes.isEmpty()) {
            item(span = { GridItemSpan(2) }) {
                LoadingRow("Carregando catálogo de animes...")
            }
        } else if (animes.isEmpty()) {
            item(span = { GridItemSpan(2) }) {
                EmptyBox("Nenhum anime encontrado.")
            }
        } else {
            items(animes, key = { it.id }) { anime ->
                PosterArtCard(
                    title = anime.title,
                    subtitle = listOfNotNull(anime.audioMix, anime.year?.toString(), anime.status)
                        .joinToString(" · ")
                        .ifBlank { anime.source.uppercase() },
                    imageUrl = anime.posterUrl,
                    topLeftBadge = if (anime.hasNewEpisode) "NOVO EP" else (anime.audioMix ?: "ANIME"),
                    topLeftHot = anime.hasNewEpisode,
                    bottomLeftBadge = anime.score?.let { "★ ${it}%" },
                    onClick = { onOpenAnime(anime) },
                )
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
    onFilterChange: (MangaFilter) -> Unit,
    onSearch: (String) -> Unit,
    onOpenManga: (MangaItem) -> Unit,
    onOpenDownloadedChapter: (DownloadedMangaChapter) -> Unit,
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
                    title = "Mangás",
                    meta = if (offlineMode) "offline · armazenamento local" else "MangaDex + KakaManga",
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
                            placeholder = "Buscar mangás no MangaDex...",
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
                item(span = { GridItemSpan(2) }) {
                    EmptyBox("Nenhum capítulo baixado para leitura offline.")
                }
            } else {
                items(library.downloadedChapters, key = { it.chapterId }) { dl ->
                    PosterArtCard(
                        title = dl.mangaTitle,
                        subtitle = "${dl.label} · ${formatBytes(dl.sizeBytes)}",
                        imageUrl = dl.mangaCoverUrl,
                        topLeftBadge = "OFFLINE",
                        topLeftSaved = true,
                        bottomLeftBadge = "${dl.pageCount} PÁGS",
                        onClick = { onOpenDownloadedChapter(dl) },
                    )
                }
            }
            return@LazyVerticalGrid
        }

        val displayed = if (subTab == 1) readingMangas else catalog
        if (isLoading && displayed.isEmpty()) {
            item(span = { GridItemSpan(2) }) { LoadingRow("Carregando mangás...") }
        } else if (displayed.isEmpty()) {
            item(span = { GridItemSpan(2) }) {
                EmptyBox(
                    if (subTab == 1) "Você ainda não começou nenhum mangá." else "Nenhum mangá encontrado.",
                )
            }
        } else {
            items(displayed, key = { it.id }) { manga ->
                val hasOffline = library.downloadedChapters.any { it.mangaId == manga.id }
                PosterArtCard(
                    title = manga.title,
                    subtitle = manga.status ?: (manga.year?.toString() ?: "MangaDex"),
                    imageUrl = manga.coverUrl,
                    topLeftBadge = if (hasOffline) "OFFLINE" else "ONLINE",
                    topLeftSaved = hasOffline,
                    bottomLeftBadge = manga.lastChapter?.let { "CAP $it" },
                    onClick = { onOpenManga(manga) },
                )
            }
        }
    }
}

/* ============================================================================
   5. MUSIC TAB (Playlists, Salvas, Buscar Metrolist / Vivi / InnerTube)
   ============================================================================ */

@Composable
fun MusicTabView(
    listState: LazyListState,
    offlineMode: Boolean,
    library: KairoLibrarySnapshot,
    searchResults: List<MusicTrack>,
    audioState: AudioSessionState,
    downloadingIds: Set<String>,
    isLoading: Boolean,
    onSearch: (String) -> Unit,
    onPlayTracks: (List<MusicTrack>, Int) -> Unit,
    onToggleLike: (MusicTrack) -> Unit,
    onDownloadTrack: (MusicTrack) -> Unit,
    onDeleteOfflineTrack: (String) -> Unit,
    onCreatePlaylist: (String) -> Unit,
    onAddToPlaylist: (String, MusicTrack) -> Unit,
    onDeletePlaylist: (String) -> Unit,
    bottomPaddingDp: Int,
) {
    var subTab by rememberSaveable { mutableIntStateOf(0) } // 0: Biblioteca/Offline, 1: Playlists, 2: Buscar
    var query by rememberSaveable { mutableStateOf("") }
    var newPlaylistName by rememberSaveable { mutableStateOf("") }
    var playlistPickerTrack by remember { mutableStateOf<MusicTrack?>(null) }
    val focus = LocalFocusManager.current

    val offlineTracks = remember(library.downloadedAudio) {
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

    val displayedLibrary = remember(library.savedTracks, offlineTracks, offlineMode) {
        if (offlineMode) offlineTracks else library.savedTracks
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = bottomPaddingDp.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            KairoSectionHeader(
                title = "Música",
                meta = "Metrolist / Vivi / InnerTube",
            )
            Spacer(modifier = Modifier.height(10.dp))
            if (!offlineMode) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    KairoFilterChip("Biblioteca (${displayedLibrary.size})", selected = subTab == 0) { subTab = 0 }
                    KairoFilterChip("Playlists (${library.playlists.size})", selected = subTab == 1) { subTab = 1 }
                    KairoFilterChip("Buscar", selected = subTab == 2) { subTab = 2 }
                }
            }
        }

        if (offlineMode || subTab == 0) {
            if (displayedLibrary.isEmpty()) {
                item {
                    EmptyBox(
                        if (offlineMode) {
                            "Nenhuma faixa baixada offline."
                        } else {
                            "Sua biblioteca está vazia. Vá em Buscar para tocar ou baixar faixas."
                        },
                    )
                }
            } else {
                itemsIndexed(displayedLibrary, key = { _, t -> t.id }) { idx, track ->
                    val isOff = library.downloadedAudio.any { it.trackId == track.id }
                    TrackRowDetailed(
                        index = idx + 1,
                        track = track,
                        isCurrent = audioState.currentTrack?.id == track.id,
                        isOffline = isOff,
                        isDownloading = downloadingIds.contains(track.id),
                        onPlay = { onPlayTracks(displayedLibrary, idx) },
                        onToggleLike = { onToggleLike(track) },
                        onDownloadOrDelete = {
                            if (isOff) onDeleteOfflineTrack(track.id) else onDownloadTrack(track)
                        },
                        onAddToPlaylist = if (!offlineMode && library.playlists.isNotEmpty()) {
                            { playlistPickerTrack = track }
                        } else null,
                    )
                }
            }
        } else if (subTab == 1) {
            item {
                KairoSearchBar(
                    value = newPlaylistName,
                    onValueChange = { newPlaylistName = it },
                    placeholder = "Nome da nova playlist...",
                    onSubmit = {
                        focus.clearFocus()
                        onCreatePlaylist(newPlaylistName)
                        newPlaylistName = ""
                    },
                )
            }
            if (library.playlists.isEmpty()) {
                item { EmptyBox("Crie uma playlist acima para organizar suas faixas favoritas.") }
            } else {
                items(library.playlists, key = { it.id }) { pl ->
                    val tracks = pl.trackIds.mapNotNull { tid -> library.savedTracks.find { it.id == tid } }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(KairoColors.Surface)
                            .border(1.dp, KairoColors.Line, RoundedCornerShape(12.dp))
                            .clickable(enabled = tracks.isNotEmpty()) { onPlayTracks(tracks, 0) }
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column {
                                Text(pl.name, fontFamily = InterFamily, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = KairoColors.Text)
                                Text("${tracks.size} faixas · toque para tocar", fontFamily = JetBrainsMonoFamily, fontSize = 11.sp, color = KairoColors.Muted)
                            }
                            Icon(
                                imageVector = Icons.Outlined.DeleteOutline,
                                contentDescription = "Remover playlist",
                                tint = KairoColors.Muted,
                                modifier = Modifier
                                    .size(22.dp)
                                    .clickable { onDeletePlaylist(pl.id) },
                            )
                        }
                    }
                }
            }
        } else {
            item {
                KairoSearchBar(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = "Buscar músicas, artistas, OSTs...",
                    onSubmit = {
                        focus.clearFocus()
                        onSearch(query)
                    },
                )
            }
            if (isLoading) {
                item { LoadingRow("Buscando em YT Music / Endpoint configurado...") }
            } else if (searchResults.isEmpty() && query.isNotBlank()) {
                item { EmptyBox("Nenhum resultado encontrado para \"$query\".") }
            } else {
                itemsIndexed(searchResults, key = { _, t -> t.id }) { idx, track ->
                    val isOff = library.downloadedAudio.any { it.trackId == track.id }
                    TrackRowDetailed(
                        index = idx + 1,
                        track = track,
                        isCurrent = audioState.currentTrack?.id == track.id,
                        isOffline = isOff,
                        isDownloading = downloadingIds.contains(track.id),
                        onPlay = { onPlayTracks(searchResults, idx) },
                        onToggleLike = { onToggleLike(track) },
                        onDownloadOrDelete = {
                            if (isOff) onDeleteOfflineTrack(track.id) else onDownloadTrack(track)
                        },
                        onAddToPlaylist = if (library.playlists.isNotEmpty()) {
                            { playlistPickerTrack = track }
                        } else null,
                    )
                }
            }
        }
    }

    // Playlist picker inline dialog
    playlistPickerTrack?.let { track ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.8f))
                .clickable { playlistPickerTrack = null },
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth(0.86f)
                    .clip(RoundedCornerShape(14.dp))
                    .background(KairoColors.Surface)
                    .border(1.dp, KairoColors.LineStrong, RoundedCornerShape(14.dp))
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("Adicionar à Playlist", fontFamily = InterFamily, fontWeight = FontWeight.Bold, fontSize = 15.sp, color = KairoColors.Text)
                Text(track.title, fontFamily = JetBrainsMonoFamily, fontSize = 11.sp, color = KairoColors.Muted, maxLines = 1)
                library.playlists.forEach { pl ->
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(KairoColors.Surface2)
                            .border(1.dp, KairoColors.Line, RoundedCornerShape(8.dp))
                            .clickable {
                                onAddToPlaylist(pl.id, track)
                                playlistPickerTrack = null
                            }
                            .padding(12.dp),
                    ) {
                        Text(pl.name, fontFamily = InterFamily, fontSize = 14.sp, color = KairoColors.Text)
                    }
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
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(if (isCurrent) accent.copy(alpha = 0.14f) else KairoColors.Surface)
            .border(1.dp, if (isCurrent) accent else KairoColors.Line, RoundedCornerShape(10.dp))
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
            color = if (isCurrent) accent else KairoColors.Muted,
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
private fun TrackRowDetailed(
    index: Int,
    track: MusicTrack,
    isCurrent: Boolean,
    isOffline: Boolean,
    isDownloading: Boolean,
    onPlay: () -> Unit,
    onToggleLike: () -> Unit,
    onDownloadOrDelete: () -> Unit,
    onAddToPlaylist: (() -> Unit)?,
) {
    val accent = LocalKairoAccent.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(if (isCurrent) accent.copy(alpha = 0.14f) else KairoColors.Surface)
            .border(1.dp, if (isCurrent) accent else KairoColors.Line, RoundedCornerShape(10.dp))
            .clickable(onClick = onPlay)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = "%02d".format(index),
            fontFamily = JetBrainsMonoFamily,
            fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal,
            fontSize = 12.sp,
            color = if (isCurrent) accent else KairoColors.Muted,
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
                text = "${track.artist} · ${track.durationText}" + if (isOffline) " · Offline" else "",
                fontFamily = JetBrainsMonoFamily,
                fontSize = 11.sp,
                color = KairoColors.Muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(
            imageVector = if (track.isLiked) Icons.Outlined.Favorite else Icons.Outlined.FavoriteBorder,
            contentDescription = "Curtir",
            tint = if (track.isLiked) accent else KairoColors.Muted,
            modifier = Modifier
                .size(22.dp)
                .clickable(onClick = onToggleLike),
        )
        if (onAddToPlaylist != null) {
            Icon(
                imageVector = Icons.Outlined.PlaylistAdd,
                contentDescription = "Playlist",
                tint = KairoColors.Muted,
                modifier = Modifier
                    .size(22.dp)
                    .clickable(onClick = onAddToPlaylist),
            )
        }
        if (isDownloading) {
            CircularProgressIndicator(modifier = Modifier.size(18.dp), color = accent, strokeWidth = 2.dp)
        } else {
            Icon(
                imageVector = if (isOffline) Icons.Outlined.Check else Icons.Outlined.Download,
                contentDescription = "Offline",
                tint = if (isOffline) KairoColors.SavedGreen else KairoColors.Muted,
                modifier = Modifier
                    .size(22.dp)
                    .clickable(onClick = onDownloadOrDelete),
            )
        }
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
    onClick: () -> Unit,
) {
    val accent = LocalKairoAccent.current
    Box(
        modifier = Modifier
            .height(36.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(if (selected) accent.copy(alpha = 0.16f) else KairoColors.Surface)
            .border(1.dp, if (selected) accent else KairoColors.Line, RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            fontFamily = JetBrainsMonoFamily,
            fontSize = 11.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) KairoColors.Text else KairoColors.Muted,
        )
    }
}

@Composable
fun KairoActionChip(
    label: String,
    accentActive: Boolean = false,
    onClick: () -> Unit,
) {
    val accent = LocalKairoAccent.current
    Box(
        modifier = Modifier
            .height(36.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(if (accentActive) accent.copy(alpha = 0.16f) else KairoColors.Surface2)
            .border(1.dp, if (accentActive) accent else KairoColors.LineStrong, RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            fontFamily = JetBrainsMonoFamily,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            color = KairoColors.Text,
        )
    }
}

@Composable
fun LoadingRow(text: String) {
    val accent = LocalKairoAccent.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 20.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircularProgressIndicator(modifier = Modifier.size(18.dp), color = accent, strokeWidth = 2.dp)
        Spacer(modifier = Modifier.width(10.dp))
        Text(text, fontFamily = JetBrainsMonoFamily, fontSize = 12.sp, color = KairoColors.Muted)
    }
}
