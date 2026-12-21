package com.kairo.app.ui.views

import com.kairo.app.providers.YouTubeParser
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
                                .clip(RoundedCornerShape(10.dp))
                                .background(KairoColors.Surface)
                                .border(1.dp, KairoColors.Line, RoundedCornerShape(10.dp))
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
                        onValueChange = {
                            query = it
                            if (it.isEmpty()) onSearch("")
                        },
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
                                fontSize = 12.sp,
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
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(KairoColors.Surface2)
                                    .border(1.dp, KairoColors.LineStrong, RoundedCornerShape(10.dp))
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
                                        Text("${ch.handle ?: ch.channelId} · abrir canal ›", fontFamily = JetBrainsMonoFamily, fontSize = 12.sp, color = KairoColors.Muted)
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
                                Text("Conecte para trazer seu histórico do YouTube", fontFamily = InterFamily, fontSize = 12.sp, color = KairoColors.Muted)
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
                                fontSize = 12.sp,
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
                                    Text("Sincronize inscrições, histórico e Assistir Mais Tarde", fontFamily = InterFamily, fontSize = 12.sp, color = KairoColors.Muted)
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
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(KairoColors.Surface)
                                            .border(1.dp, KairoColors.Line, RoundedCornerShape(10.dp))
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
                                                fontSize = 12.sp,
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
            .clip(RoundedCornerShape(14.dp))
            .background(KairoColors.Surface)
            .border(1.dp, KairoColors.Line, RoundedCornerShape(14.dp))
            .kairoFocusRing(RoundedCornerShape(14.dp))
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
            // Barra de "continuar de onde parou".
            if (video.progressPercent in 1..99) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth(video.progressPercent / 100f)
                        .height(3.dp)
                        .background(LocalKairoAccent.current),
                )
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
                            YouTubeParser.friendlyPublished(video.publishedText).takeIf { it.isNotBlank() },
                        ).joinToString(" · "),
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 12.sp,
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
                        .clip(RoundedCornerShape(10.dp))
                        .background(KairoColors.Surface2)
                        .border(1.dp, KairoColors.Line, RoundedCornerShape(10.dp))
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
                            .clip(RoundedCornerShape(10.dp))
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
                            Text("CANAL YOUTUBE", fontFamily = JetBrainsMonoFamily, fontSize = 12.sp, color = accentText)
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
                                    fontSize = 12.sp,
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
