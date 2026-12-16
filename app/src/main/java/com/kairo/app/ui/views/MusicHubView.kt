package com.kairo.app.ui.views

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Favorite
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Shuffle
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.kairo.app.core.AudioSessionState
import com.kairo.app.core.PlaybackProgress
import com.kairo.app.model.KairoLibrarySnapshot
import com.kairo.app.model.MusicAlbumSummary
import com.kairo.app.model.MusicArtistDetail
import com.kairo.app.model.MusicArtistSummary
import com.kairo.app.model.MusicSearchFilter
import com.kairo.app.model.MusicTrack
import com.kairo.app.model.PodcastEpisode
import com.kairo.app.model.PodcastPlaybackProgress
import com.kairo.app.model.PodcastShow
import com.kairo.app.providers.CloudMusicPlaylist
import com.kairo.app.ui.components.EmptyBox
import com.kairo.app.ui.components.KairoConfirmDialog
import com.kairo.app.ui.components.KairoMiniPlayer
import com.kairo.app.ui.components.KairoSectionHeader
import com.kairo.app.ui.theme.InterFamily
import com.kairo.app.ui.theme.JetBrainsMonoFamily
import com.kairo.app.ui.theme.KairoColors
import com.kairo.app.ui.theme.LocalKairoAccent
import com.kairo.app.ui.theme.LocalKairoAccentText
import com.kairo.app.ui.theme.SilkscreenFamily
import kotlinx.coroutines.flow.StateFlow

data class MusicCollectionCard(
    val id: String,
    val title: String,
    val tag: String,
    val sourceLabel: String,
    val coverUrls: List<String>,
    val tracks: List<MusicTrack>,
    val isOfflineReady: Boolean,
    val cloudBrowseId: String? = null,
    val localPlaylistId: String? = null,
    val subtitleOverride: String? = null,
)

@Composable
fun MusicHubTabView(
    listState: LazyListState,
    offlineMode: Boolean,
    googleConnected: Boolean,
    library: KairoLibrarySnapshot,
    cloudPlaylists: List<CloudMusicPlaylist>,
    accountLikedTracks: List<MusicTrack>,
    searchResults: List<MusicTrack>,
    artistResults: List<MusicArtistSummary> = emptyList(),
    albumResults: List<MusicAlbumSummary> = emptyList(),
    searchFilter: MusicSearchFilter = MusicSearchFilter.ALL,
    recentSearches: List<String> = emptyList(),
    audioState: AudioSessionState,
    downloadingIds: Set<String>,
    isLoading: Boolean,
    isImportingPlaylist: Boolean,
    podcastEpisodes: List<PodcastEpisode> = emptyList(),
    podcastShows: List<PodcastShow> = emptyList(),
    podcastSearchShows: List<PodcastShow> = emptyList(),
    podcastSearchEpisodes: List<PodcastEpisode> = emptyList(),
    podcastLoading: Boolean = false,
    onSearch: (String) -> Unit,
    onSelectSearchFilter: (MusicSearchFilter, String) -> Unit = { _, _ -> },
    onClearSearchHistory: () -> Unit = {},
    onOpenArtist: (MusicArtistSummary) -> Unit = {},
    onOpenArtistByTrack: (MusicTrack) -> Unit = {},
    onOpenAlbum: (MusicAlbumSummary) -> Unit = {},
    onPlayNextTrack: (MusicTrack) -> Unit = {},
    onEnqueueTrack: (MusicTrack) -> Unit = {},
    onLoadPodcasts: () -> Unit = {},
    onSearchPodcasts: (String) -> Unit = {},
    onOpenPodcastShow: (PodcastShow) -> Unit = {},
    onPlayPodcastEpisodes: (List<PodcastEpisode>, Int) -> Unit = { _, _ -> },
    onPlayTracks: (List<MusicTrack>, Int, Boolean) -> Unit,
    onOpenCollection: (MusicCollectionCard) -> Unit,
    onQuickPlayCollection: (MusicCollectionCard) -> Unit,
    onToggleLike: (MusicTrack) -> Unit,
    onDownloadTrack: (MusicTrack) -> Unit,
    onDeleteOfflineTrack: (String) -> Unit,
    onCreateLocalPlaylist: (String) -> Unit,
    onImportPlaylistUrl: (name: String, url: String) -> Unit,
    onAddToPlaylist: (String, MusicTrack) -> Unit,
    onConnectGoogle: () -> Unit,
    bottomPaddingDp: Int,
) {
    // 0: Hub, 1: Playlists, 2: Podcasts, 3: Offline (busca fica fixa no topo!)
    var subTab by rememberSaveable { mutableIntStateOf(0) }
    var query by rememberSaveable { mutableStateOf("") }
    var submittedMusicQuery by rememberSaveable { mutableStateOf("") }
    var submittedPodcastQuery by rememberSaveable { mutableStateOf("") }
    var createModalOpen by remember { mutableStateOf(false) }
    var playlistPickerTrack by remember { mutableStateOf<MusicTrack?>(null) }
    val focus = LocalFocusManager.current
    val accent = LocalKairoAccent.current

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
    val downloadedIds = remember(library.downloadedAudio) {
        library.downloadedAudio.map { it.trackId }.toSet()
    }

    val likedTracks = remember(library.savedTracks, accountLikedTracks) {
        val localLiked = library.savedTracks.filter { it.isLiked }
        (localLiked + accountLikedTracks).distinctBy { it.id }
    }

    val collections = remember(library.playlists, library.savedTracks, offlineTracks, likedTracks, cloudPlaylists, downloadedIds, offlineMode) {
        val list = ArrayList<MusicCollectionCard>()

        // 1. Virtual "Curtidas"
        if (!offlineMode || likedTracks.any { downloadedIds.contains(it.id) }) {
            val filteredLiked = if (offlineMode) likedTracks.filter { downloadedIds.contains(it.id) } else likedTracks
            list.add(
                MusicCollectionCard(
                    id = "virtual_liked",
                    title = "Curtidas",
                    tag = "FAVORITAS",
                    sourceLabel = if (accountLikedTracks.isNotEmpty()) "GOOGLE · LOCAL" else "LOCAL · KAIRO",
                    coverUrls = filteredLiked.mapNotNull { it.artworkUrl }.distinct().take(4),
                    tracks = filteredLiked,
                    isOfflineReady = filteredLiked.isNotEmpty() && filteredLiked.all { downloadedIds.contains(it.id) },
                ),
            )
        }

        // 2. Virtual "Offline"
        list.add(
            MusicCollectionCard(
                id = "virtual_offline",
                title = "Baixadas Offline",
                tag = "OFFLINE",
                sourceLabel = "DISCO LOCAL",
                coverUrls = offlineTracks.mapNotNull { it.artworkUrl }.distinct().take(4),
                tracks = offlineTracks,
                isOfflineReady = offlineTracks.isNotEmpty(),
            ),
        )

        // 3. Local User Playlists
        library.playlists.forEach { pl ->
            val plTracks = pl.trackIds.mapNotNull { tid ->
                library.savedTracks.find { it.id == tid }
                    ?: offlineTracks.find { it.id == tid }
            }
            val visibleTracks = if (offlineMode) plTracks.filter { downloadedIds.contains(it.id) } else plTracks
            if (!offlineMode || visibleTracks.isNotEmpty()) {
                list.add(
                    MusicCollectionCard(
                        id = pl.id,
                        title = pl.name,
                        tag = "LOCAL",
                        sourceLabel = "LOCAL · KAIRO",
                        coverUrls = visibleTracks.mapNotNull { it.artworkUrl }.distinct().take(4),
                        tracks = visibleTracks,
                        isOfflineReady = visibleTracks.isNotEmpty() && visibleTracks.all { downloadedIds.contains(it.id) },
                        localPlaylistId = pl.id,
                    ),
                )
            }
        }

        // 4. Google YT Music Cloud Playlists
        if (!offlineMode) {
            cloudPlaylists.forEach { cp ->
                list.add(
                    MusicCollectionCard(
                        id = cp.id,
                        title = cp.title,
                        tag = "YT MUSIC",
                        sourceLabel = "GOOGLE · SYNC",
                        coverUrls = listOfNotNull(cp.artworkUrl),
                        tracks = emptyList(),
                        isOfflineReady = false,
                        cloudBrowseId = cp.browseId,
                        subtitleOverride = cp.subtitle,
                    ),
                )
            }
        }

        list
    }

    val effectiveTab = if (offlineMode) 3 else subTab
    val showingMusicSearch = !offlineMode && effectiveTab != 2 && submittedMusicQuery.isNotBlank()

    LaunchedEffect(effectiveTab, offlineMode) {
        if (!offlineMode && effectiveTab == 2) {
            onLoadPodcasts()
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 14.dp, bottom = bottomPaddingDp.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            // Header + Busca Fixa + Pill Sub-tabs (sem "Buscar" embaixo!)
            item {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            verticalAlignment = Alignment.Bottom,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = "Música",
                                fontFamily = InterFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 20.sp,
                                color = KairoColors.Text,
                            )
                            Text(
                                text = when {
                                    offlineMode -> "OFFLINE"
                                    googleConnected -> "GOOGLE SYNC"
                                    else -> "LOCAL · DIRECT"
                                },
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 11.sp,
                                color = if (googleConnected && !offlineMode) KairoColors.SavedGreen else KairoColors.Muted,
                            )
                        }

                        if (!offlineMode) {
                            KairoActionChip(
                                label = "+ NOVA",
                                accentActive = true,
                                onClick = { createModalOpen = true },
                            )
                        }
                    }

                    if (!offlineMode) {
                        KairoSearchBar(
                            value = query,
                            onValueChange = {
                                query = it
                                if (it.isBlank()) {
                                    submittedMusicQuery = ""
                                    submittedPodcastQuery = ""
                                    onSearch("")
                                    onSearchPodcasts("")
                                }
                            },
                            placeholder = if (effectiveTab == 2) {
                                "Buscar em Podcasts (programas e episódios)..."
                            } else {
                                "Buscar em Música (faixas, artistas, álbuns)..."
                            },
                            onSubmit = {
                                focus.clearFocus()
                                val clean = query.trim()
                                if (effectiveTab == 2) {
                                    submittedPodcastQuery = clean
                                    onSearchPodcasts(clean)
                                } else {
                                    submittedMusicQuery = clean
                                    onSearch(clean)
                                }
                            },
                        )
                        Text(
                            text = if (effectiveTab == 2) {
                                "ESCOPO ATIVO · PODCASTS"
                            } else {
                                "ESCOPO ATIVO · MÚSICA, ARTISTAS & ÁLBUNS"
                            },
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 11.sp,
                            color = KairoColors.Muted,
                        )
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(7.dp),
                        ) {
                            listOf("Hub", "Playlists", "Podcasts", "Offline").forEachIndexed { idx, label ->
                                MusicPillTab(
                                    label = label,
                                    selected = subTab == idx && !showingMusicSearch,
                                    onClick = {
                                        subTab = idx
                                        if (idx != 2) submittedMusicQuery = ""
                                    },
                                )
                            }
                        }
                        if (recentSearches.isNotEmpty() && !showingMusicSearch && effectiveTab != 2) {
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
                                            submittedMusicQuery = term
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
                }
            }

            if (showingMusicSearch) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(modifier = Modifier.weight(1f)) {
                                KairoSectionHeader("Resultados", "\"$submittedMusicQuery\"")
                            }
                            KairoActionChip("× LIMPAR") {
                                query = ""
                                submittedMusicQuery = ""
                                onSearch("")
                            }
                        }
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(7.dp),
                        ) {
                            MusicSearchFilter.entries.forEach { f ->
                                KairoFilterChip(
                                    label = f.label,
                                    selected = searchFilter == f,
                                    onClick = { onSelectSearchFilter(f, submittedMusicQuery) },
                                )
                            }
                        }
                    }
                }
                if (isLoading) {
                    item { LoadingRow("Buscando músicas, artistas e álbuns...") }
                } else if (searchResults.isEmpty() && artistResults.isEmpty() && albumResults.isEmpty()) {
                    item { EmptyBox("Nenhum resultado para \"$submittedMusicQuery\".") }
                } else {
                    if (artistResults.isNotEmpty()) {
                        item {
                            KairoSectionHeader("Artistas", "${artistResults.size}")
                        }
                        item {
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                items(artistResults, key = { it.browseId }, contentType = { "artist_card" }) { artist ->
                                    Column(
                                        modifier = Modifier
                                            .width(116.dp)
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(KairoColors.Surface)
                                            .border(1.dp, KairoColors.Line, RoundedCornerShape(12.dp))
                                            .clickable { onOpenArtist(artist) }
                                            .padding(10.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(7.dp),
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(72.dp)
                                                .clip(CircleShape)
                                                .background(KairoColors.Skeleton)
                                                .border(1.dp, KairoColors.LineStrong, CircleShape),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            if (!artist.thumbnailUrl.isNullOrBlank()) {
                                                AsyncImage(
                                                    model = artist.thumbnailUrl,
                                                    contentDescription = artist.name,
                                                    contentScale = ContentScale.Crop,
                                                    modifier = Modifier.fillMaxSize(),
                                                )
                                            } else {
                                                Text(
                                                    text = artist.name.take(2).uppercase(),
                                                    fontFamily = JetBrainsMonoFamily,
                                                    fontWeight = FontWeight.Bold,
                                                    fontSize = 14.sp,
                                                    color = KairoColors.Muted,
                                                )
                                            }
                                        }
                                        Text(
                                            text = artist.name,
                                            fontFamily = InterFamily,
                                            fontWeight = FontWeight.SemiBold,
                                            fontSize = 12.sp,
                                            color = KairoColors.Text,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = artist.subtitle,
                                            fontFamily = JetBrainsMonoFamily,
                                            fontSize = 11.sp,
                                            color = KairoColors.Muted,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                    }
                    if (albumResults.isNotEmpty()) {
                        item {
                            KairoSectionHeader("Álbuns", "${albumResults.size}")
                        }
                        item {
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                items(albumResults, key = { it.browseId }, contentType = { "album_card" }) { album ->
                                    Column(
                                        modifier = Modifier
                                            .width(126.dp)
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(KairoColors.Surface)
                                            .border(1.dp, KairoColors.Line, RoundedCornerShape(10.dp))
                                            .clickable { onOpenAlbum(album) }
                                            .padding(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .aspectRatio(1f)
                                                .clip(RoundedCornerShape(8.dp))
                                                .background(KairoColors.Skeleton),
                                        ) {
                                            if (!album.thumbnailUrl.isNullOrBlank()) {
                                                AsyncImage(
                                                    model = album.thumbnailUrl,
                                                    contentDescription = album.title,
                                                    contentScale = ContentScale.Crop,
                                                    modifier = Modifier.fillMaxSize(),
                                                )
                                            }
                                        }
                                        Text(
                                            text = album.title,
                                            fontFamily = InterFamily,
                                            fontWeight = FontWeight.SemiBold,
                                            fontSize = 12.sp,
                                            color = KairoColors.Text,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = listOfNotNull(album.artist.takeIf { it.isNotBlank() }, album.yearText.takeIf { it.isNotBlank() }).joinToString(" · "),
                                            fontFamily = JetBrainsMonoFamily,
                                            fontSize = 11.sp,
                                            color = KairoColors.Muted,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                    }
                    if (searchResults.isNotEmpty()) {
                        item {
                            KairoSectionHeader("Faixas", "${searchResults.size}")
                        }
                        itemsIndexed(searchResults, key = { idx, t -> "${t.id}_$idx" }, contentType = { _, _ -> "track_row" }) { idx, track ->
                            val isOff = downloadedIds.contains(track.id)
                            val isLiked = library.savedTracks.any { it.id == track.id && it.isLiked }
                            MusicRichTrackRow(
                                index = idx + 1,
                                track = track,
                                isCurrent = audioState.currentTrack?.id == track.id,
                                isOffline = isOff,
                                isDownloading = downloadingIds.contains(track.id),
                                isLiked = isLiked,
                                onPlay = { onPlayTracks(searchResults, idx, false) },
                                onToggleLike = { onToggleLike(track) },
                                onDownloadOrDelete = {
                                    if (isOff) onDeleteOfflineTrack(track.id) else onDownloadTrack(track)
                                },
                                onAddToPlaylist = if (library.playlists.isNotEmpty()) {
                                    { playlistPickerTrack = track }
                                } else null,
                                onPlayNext = { onPlayNextTrack(track) },
                                onEnqueue = { onEnqueueTrack(track) },
                                onOpenArtist = { onOpenArtistByTrack(track) },
                            )
                        }
                    }
                }
            } else when (effectiveTab) {
                0 -> {
                    // 1. DECK FIXADO (Acesso Rápido 2x2)
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            KairoSectionHeader("Acesso Rápido", "fixados")
                            val pinned = collections.take(4)
                            Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                                pinned.chunked(2).forEach { rowItems ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(9.dp),
                                    ) {
                                        rowItems.forEach { card ->
                                            PinnedDeckCard(
                                                card = card,
                                                onClick = { onOpenCollection(card) },
                                                modifier = Modifier.weight(1f),
                                            )
                                        }
                                        if (rowItems.size == 1) {
                                            Spacer(modifier = Modifier.weight(1f))
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Optional subtle Google Connect prompt if not connected and few playlists
                    if (!googleConnected && cloudPlaylists.isEmpty()) {
                        item {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(KairoColors.Surface)
                                    .border(1.dp, KairoColors.Line, RoundedCornerShape(10.dp))
                                    .clickable(onClick = onConnectGoogle)
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Sincronizar YouTube Music",
                                        fontFamily = InterFamily,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 13.sp,
                                        color = KairoColors.Text,
                                    )
                                    Text(
                                        text = "Traga suas playlists e curtidas da conta Google",
                                        fontFamily = InterFamily,
                                        fontSize = 11.sp,
                                        color = KairoColors.Muted,
                                    )
                                }
                                Spacer(modifier = Modifier.width(8.dp))
                                KairoActionChip("CONECTAR", onClick = onConnectGoogle)
                            }
                        }
                    }

                    // 2. PLAYLISTS (Grade 2x2 Cartuchos sem repetir o Acesso Rápido)
                    val extraCollections = collections.drop(4)
                    if (extraCollections.isNotEmpty()) {
                        item {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                KairoSectionHeader("Playlists", "${extraCollections.size} coleções")
                                Column(verticalArrangement = Arrangement.spacedBy(11.dp)) {
                                    extraCollections.chunked(2).forEach { rowItems ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(11.dp),
                                    ) {
                                        rowItems.forEach { card ->
                                            PlaylistCartridgeCard(
                                                card = card,
                                                onOpen = { onOpenCollection(card) },
                                                onQuickPlay = { onQuickPlayCollection(card) },
                                                modifier = Modifier.weight(1f),
                                            )
                                        }
                                        if (rowItems.size == 1) {
                                            Spacer(modifier = Modifier.weight(1f))
                                        }
                                    }
                                }
                            }
                        }
                    }
                    }

                    // 3. RECENTES (Carrossel horizontal de capas)
                    if (library.savedTracks.isNotEmpty()) {
                        item {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                KairoSectionHeader("Em Rotação", "recentes")
                                val recents = library.savedTracks.take(10)
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(11.dp)) {
                                    itemsIndexed(recents, key = { idx, t -> "${t.id}_$idx" }, contentType = { _, _ -> "recent_track_card" }) { idx, track ->
                                        RecentTrackSquareCard(
                                            track = track,
                                            isCurrent = audioState.currentTrack?.id == track.id,
                                            onClick = { onPlayTracks(recents, idx, false) },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                1 -> {
                    // Full Playlists Grid
                    item {
                        KairoSectionHeader("Todas as Playlists", "${collections.size} coleções")
                    }
                    items(
                        items = collections.chunked(2),
                        key = { row -> row.joinToString("_") { it.id } },
                        contentType = { "playlist_row" },
                    ) { rowItems ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(11.dp),
                        ) {
                            rowItems.forEach { card ->
                                PlaylistCartridgeCard(
                                    card = card,
                                    onOpen = { onOpenCollection(card) },
                                    onQuickPlay = { onQuickPlayCollection(card) },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            if (rowItems.size == 1) {
                                Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }

                2 -> {
                    // Podcasts (YouTube Music WEB_REMIX, estilo Opentune)
                    val topics = listOf("Tecnologia", "Comédia", "Notícias", "Jogos", "Ciência", "História", "Negócios")
                    item {
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            topics.forEach { topic ->
                                KairoFilterChip(
                                    label = topic,
                                    selected = submittedPodcastQuery.equals(topic, ignoreCase = true),
                                    onClick = {
                                        query = topic
                                        submittedPodcastQuery = topic
                                        onSearchPodcasts(topic)
                                    },
                                )
                            }
                        }
                    }

                    if (submittedPodcastQuery.isNotBlank()) {
                        item {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(modifier = Modifier.weight(1f)) {
                                    KairoSectionHeader("Podcasts", "\"$submittedPodcastQuery\"")
                                }
                                KairoActionChip("× LIMPAR") {
                                    query = ""
                                    submittedPodcastQuery = ""
                                    onSearchPodcasts("")
                                }
                            }
                        }
                    }

                    if (podcastLoading) {
                        item { LoadingRow("Carregando podcasts...") }
                    }

                    val activeShows = if (submittedPodcastQuery.isNotBlank()) podcastSearchShows else podcastShows
                    val activeEpisodes = if (submittedPodcastQuery.isNotBlank()) podcastSearchEpisodes else podcastEpisodes

                    if (submittedPodcastQuery.isBlank() && library.subscribedPodcasts.isNotEmpty()) {
                        item {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                KairoSectionHeader("Seguindo", "${library.subscribedPodcasts.size} programas")
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(11.dp)) {
                                    items(library.subscribedPodcasts, key = { it.browseId }, contentType = { "podcast_show_card" }) { show ->
                                        PodcastShowSquareCard(show = show, onClick = { onOpenPodcastShow(show) })
                                    }
                                }
                            }
                        }
                    }

                    if (activeShows.isNotEmpty()) {
                        item {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                KairoSectionHeader(
                                    title = if (submittedPodcastQuery.isNotBlank()) "Programas encontrados" else "Programas em Alta",
                                    meta = "${activeShows.size}",
                                )
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(11.dp)) {
                                    items(activeShows, key = { it.browseId }, contentType = { "podcast_show_card" }) { show ->
                                        PodcastShowSquareCard(show = show, onClick = { onOpenPodcastShow(show) })
                                    }
                                }
                            }
                        }
                    }

                    if (activeEpisodes.isNotEmpty()) {
                        item {
                            KairoSectionHeader(
                                title = if (submittedPodcastQuery.isNotBlank()) "Episódios encontrados" else "Episódios Populares",
                                meta = "${activeEpisodes.size}",
                            )
                        }
                        itemsIndexed(activeEpisodes, key = { idx, ep -> "${ep.videoId}_$idx" }, contentType = { _, _ -> "podcast_episode_row" }) { idx, ep ->
                            val track = ep.toMusicTrack()
                            val isOff = downloadedIds.contains(ep.videoId)
                            val isLiked = library.savedTracks.any { it.id == ep.videoId && it.isLiked }
                            val prog = library.podcastProgress[ep.videoId]
                            val resumeText = prog?.takeIf { it.positionMs >= 3_000L }?.let {
                                "Retomar ${formatShortDuration(it.positionMs)}"
                            }
                            MusicRichTrackRow(
                                index = idx + 1,
                                track = track,
                                isCurrent = audioState.currentTrack?.id == ep.videoId,
                                isOffline = isOff,
                                isDownloading = downloadingIds.contains(ep.videoId),
                                isLiked = isLiked,
                                resumeLabel = resumeText,
                                onPlay = { onPlayPodcastEpisodes(activeEpisodes, idx) },
                                onToggleLike = { onToggleLike(track) },
                                onDownloadOrDelete = {
                                    if (isOff) onDeleteOfflineTrack(ep.videoId) else onDownloadTrack(track)
                                },
                                onAddToPlaylist = null,
                            )
                        }
                    } else if (!podcastLoading) {
                        item {
                            EmptyBox(
                                if (submittedPodcastQuery.isNotBlank()) {
                                    "Nenhum podcast encontrado para \"$submittedPodcastQuery\"."
                                } else {
                                    "Toque em um tópico ou use a busca fixa acima para explorar podcasts."
                                },
                            )
                        }
                    }
                }

                else -> {
                    // 3: Offline Tracks
                    item {
                        KairoSectionHeader("Faixas Offline", "${offlineTracks.size} no aparelho")
                    }
                    if (offlineTracks.isEmpty()) {
                        item {
                            EmptyBox("Nenhuma música baixada ainda. Toque em ↓ em qualquer faixa ou playlist para ouvir sem internet.")
                        }
                    } else {
                        itemsIndexed(offlineTracks, key = { idx, t -> "${t.id}_$idx" }, contentType = { _, _ -> "track_row" }) { idx, track ->
                            MusicRichTrackRow(
                                index = idx + 1,
                                track = track,
                                isCurrent = audioState.currentTrack?.id == track.id,
                                isOffline = true,
                                isDownloading = false,
                                isLiked = library.savedTracks.any { it.id == track.id && it.isLiked },
                                onPlay = { onPlayTracks(offlineTracks, idx, false) },
                                onToggleLike = { onToggleLike(track) },
                                onDownloadOrDelete = { onDeleteOfflineTrack(track.id) },
                                onAddToPlaylist = null,
                            )
                        }
                    }
                }
            }
        }

        // Modal "+ NOVA / IMPORTAR PLAYLIST"
        if (createModalOpen) {
            CreateOrImportPlaylistModal(
                isImporting = isImportingPlaylist,
                onCreateLocal = { name ->
                    onCreateLocalPlaylist(name)
                    createModalOpen = false
                },
                onImportUrl = { name, url ->
                    onImportPlaylistUrl(name, url)
                    createModalOpen = false
                },
                onDismiss = { createModalOpen = false },
            )
        }

        // Inline Add-to-Playlist Picker
        playlistPickerTrack?.let { track ->
            BackHandler { playlistPickerTrack = null }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.82f))
                    .clickable { playlistPickerTrack = null },
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth(0.86f)
                        .clip(RoundedCornerShape(14.dp))
                        .background(KairoColors.Surface)
                        .border(1.dp, KairoColors.LineStrong, RoundedCornerShape(14.dp))
                        .pointerInput(Unit) { detectTapGestures {} }
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Adicionar à Playlist",
                            fontFamily = InterFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp,
                            color = KairoColors.Text,
                            modifier = Modifier.weight(1f),
                        )
                        KairoActionChip("FECHAR") { playlistPickerTrack = null }
                    }
                    Text(track.title, fontFamily = JetBrainsMonoFamily, fontSize = 11.sp, color = KairoColors.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    library.playlists.forEach { pl ->
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 44.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(KairoColors.Surface2)
                                .border(1.dp, KairoColors.Line, RoundedCornerShape(8.dp))
                                .clickable {
                                    onAddToPlaylist(pl.id, track)
                                    playlistPickerTrack = null
                                }
                                .padding(12.dp),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            Text(pl.name, fontFamily = InterFamily, fontSize = 14.sp, color = KairoColors.Text)
                        }
                    }
                }
            }
        }
    }
}

/* ============================================================================
   TELA INTERNA DA PLAYLIST (Hero Mosaico + Tocar / Aleatório / Baixar + Filtro)
   ============================================================================ */

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MusicPlaylistDetailOverlay(
    collection: MusicCollectionCard,
    isLoading: Boolean,
    audioState: AudioSessionState,
    likedIds: Set<String>,
    downloadedIds: Set<String>,
    downloadingIds: Set<String>,
    onPlayTracks: (List<MusicTrack>, Int, Boolean) -> Unit,
    onToggleLike: (MusicTrack) -> Unit,
    onDownloadTrack: (MusicTrack) -> Unit,
    onDeleteOfflineTrack: (String) -> Unit,
    onDownloadAllOffline: (List<MusicTrack>) -> Unit,
    onDeleteLocalPlaylist: ((String) -> Unit)?,
    onPlayNextTrack: ((MusicTrack) -> Unit)? = null,
    onEnqueueTrack: ((MusicTrack) -> Unit)? = null,
    onOpenArtistByTrack: ((MusicTrack) -> Unit)? = null,
    onOpenMusicPlayer: () -> Unit,
    onToggleMiniPlay: () -> Unit,
    onNextMiniTrack: () -> Unit,
    onClose: () -> Unit,
    progressFlow: StateFlow<PlaybackProgress>? = null,
) {
    var filterQuery by rememberSaveable(collection.id) { mutableStateOf("") }
    var confirmDeletePlaylist by remember(collection.id) { mutableStateOf(false) }
    var confirmRemoveDownloads by remember(collection.id) { mutableStateOf(false) }
    val accent = LocalKairoAccent.current

    val filteredTracks = remember(collection.tracks, filterQuery) {
        val q = filterQuery.trim().lowercase()
        if (q.isEmpty()) collection.tracks
        else collection.tracks.filter {
            it.title.lowercase().contains(q) || it.artist.lowercase().contains(q)
        }
    }

    val allDownloaded = collection.tracks.isNotEmpty() && collection.tracks.all { downloadedIds.contains(it.id) }
    val downloadedCount = collection.tracks.count { downloadedIds.contains(it.id) }
    val anyDownloaded = downloadedCount > 0

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(KairoColors.Bg)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
        // Sticky Top Nav
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            KairoActionChip("← VOLTAR", onClick = onClose)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = collection.sourceLabel,
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 11.sp,
                    color = KairoColors.Muted,
                )
                if (onDeleteLocalPlaylist != null && collection.localPlaylistId != null) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { confirmDeletePlaylist = true },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.DeleteOutline,
                            contentDescription = "Excluir playlist",
                            tint = KairoColors.Muted,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
        }
        Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(KairoColors.Line))

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 110.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Hero
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PlaylistMosaicCover(
                        coverUrls = collection.coverUrls,
                        fallbackLabel = collection.title.take(2).uppercase(),
                        size = 104.dp,
                    )
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = collection.tag,
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 11.sp,
                            letterSpacing = 0.8.sp,
                            color = LocalKairoAccentText.current,
                        )
                        Text(
                            text = collection.title,
                            fontFamily = InterFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 20.sp,
                            lineHeight = 24.sp,
                            color = KairoColors.Text,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "${collection.tracks.size} faixas · ${if (allDownloaded) "Disponível offline" else "Streaming"}",
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 11.sp,
                            color = KairoColors.Muted,
                        )
                    }
                }
            }

            // Actions bar: Play | Shuffle | Download All
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 44.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(KairoColors.Text)
                            .clickable(enabled = collection.tracks.isNotEmpty()) {
                                onPlayTracks(collection.tracks, 0, false)
                            }
                            .padding(horizontal = 10.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Outlined.PlayArrow, null, tint = KairoColors.Bg, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("TOCAR", fontFamily = JetBrainsMonoFamily, fontWeight = FontWeight.Bold, fontSize = 12.sp, color = KairoColors.Bg)
                    }

                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 44.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(KairoColors.Surface)
                            .border(1.dp, KairoColors.LineStrong, RoundedCornerShape(10.dp))
                            .clickable(enabled = collection.tracks.isNotEmpty()) {
                                val pick = (collection.tracks.indices).random()
                                onPlayTracks(collection.tracks, pick, true)
                            }
                            .padding(horizontal = 10.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Outlined.Shuffle, null, tint = KairoColors.Text, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("ALEATÓRIO", fontFamily = JetBrainsMonoFamily, fontWeight = FontWeight.SemiBold, fontSize = 12.sp, color = KairoColors.Text)
                    }

                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (allDownloaded) KairoColors.SavedBg else KairoColors.Surface)
                            .border(
                                1.dp,
                                if (allDownloaded) KairoColors.SavedGreen else KairoColors.LineStrong,
                                RoundedCornerShape(10.dp),
                            )
                            .combinedClickable(
                                enabled = collection.tracks.isNotEmpty(),
                                onClick = {
                                    if (!allDownloaded) onDownloadAllOffline(collection.tracks)
                                },
                                onLongClick = {
                                    if (anyDownloaded) confirmRemoveDownloads = true
                                },
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = if (allDownloaded) Icons.Outlined.Check else Icons.Outlined.Download,
                            contentDescription = "Baixar playlist offline",
                            tint = if (allDownloaded) KairoColors.SavedGreen else KairoColors.Text,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }

            // Inline Filter
            if (collection.tracks.size > 3) {
                item {
                    KairoSearchBar(
                        value = filterQuery,
                        onValueChange = { filterQuery = it },
                        placeholder = "Filtrar faixa ou artista nesta playlist...",
                        onSubmit = {},
                    )
                }
            }

            if (isLoading && collection.tracks.isEmpty()) {
                item { LoadingRow("Carregando faixas da playlist...") }
            } else if (filteredTracks.isEmpty()) {
                item { EmptyBox("Nenhuma faixa encontrada nesta playlist.") }
            } else {
                itemsIndexed(filteredTracks, key = { idx, t -> "${t.id}_$idx" }, contentType = { _, _ -> "track_row" }) { idx, track ->
                    val isOff = downloadedIds.contains(track.id)
                    MusicRichTrackRow(
                        index = idx + 1,
                        track = track,
                        isCurrent = audioState.currentTrack?.id == track.id,
                        isOffline = isOff,
                        isDownloading = downloadingIds.contains(track.id),
                        isLiked = likedIds.contains(track.id),
                        onPlay = { onPlayTracks(filteredTracks, idx, false) },
                        onToggleLike = { onToggleLike(track) },
                        onDownloadOrDelete = {
                            if (isOff) onDeleteOfflineTrack(track.id) else onDownloadTrack(track)
                        },
                        onAddToPlaylist = null,
                        onPlayNext = onPlayNextTrack?.let { cb -> { cb(track) } },
                        onEnqueue = onEnqueueTrack?.let { cb -> { cb(track) } },
                        onOpenArtist = onOpenArtistByTrack?.let { cb -> { cb(track) } },
                    )
                }
            }
        }
        }

        if (audioState.hasTrack) {
            KairoMiniPlayer(
                audio = audioState,
                onOpenMusic = onOpenMusicPlayer,
                onTogglePlay = onToggleMiniPlay,
                onNext = onNextMiniTrack,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 8.dp),
                progressFlow = progressFlow,
            )
        }

        if (confirmDeletePlaylist && onDeleteLocalPlaylist != null && collection.localPlaylistId != null) {
            KairoConfirmDialog(
                title = "Excluir playlist?",
                message = "A playlist \"${collection.title}\" será removida permanentemente.",
                confirmLabel = "Excluir",
                onConfirm = {
                    onDeleteLocalPlaylist(collection.localPlaylistId)
                    onClose()
                },
                onDismiss = { confirmDeletePlaylist = false },
            )
        }

        if (confirmRemoveDownloads) {
            KairoConfirmDialog(
                title = "Remover downloads da playlist?",
                message = "Remover $downloadedCount faixa(s) baixada(s) de \"${collection.title}\" do armazenamento offline?",
                confirmLabel = "Remover",
                onConfirm = {
                    collection.tracks.forEach { tr ->
                        if (downloadedIds.contains(tr.id)) {
                            onDeleteOfflineTrack(tr.id)
                        }
                    }
                    confirmRemoveDownloads = false
                },
                onDismiss = { confirmRemoveDownloads = false },
            )
        }
    }
}

/* ============================================================================
   UI Building Blocks for Music Hub
   ============================================================================ */

@Composable
private fun MusicPillTab(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .defaultMinSize(minWidth = 44.dp, minHeight = 44.dp)
            .clip(CircleShape)
            .background(if (selected) KairoColors.Text else KairoColors.Surface)
            .border(1.dp, if (selected) KairoColors.Text else KairoColors.Line, CircleShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            fontFamily = InterFamily,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            fontSize = 12.sp,
            color = if (selected) KairoColors.Bg else KairoColors.Muted,
        )
    }
}

@Composable
private fun PinnedDeckCard(
    card: MusicCollectionCard,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(KairoColors.Surface)
            .border(1.dp, KairoColors.Line, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        PlaylistMosaicCover(
            coverUrls = card.coverUrls,
            fallbackLabel = card.title.take(2).uppercase(),
            size = 44.dp,
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = card.title,
                fontFamily = InterFamily,
                fontWeight = FontWeight.SemiBold,
                fontSize = 13.sp,
                color = KairoColors.Text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(modifier = Modifier.height(2.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                if (card.isOfflineReady) {
                    Box(
                        modifier = Modifier
                            .size(5.dp)
                            .clip(CircleShape)
                            .background(KairoColors.SavedGreen),
                    )
                }
                Text(
                    text = card.subtitleOverride ?: "${card.tracks.size} faixas",
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 11.sp,
                    color = KairoColors.Muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun PlaylistCartridgeCard(
    card: MusicCollectionCard,
    onOpen: () -> Unit,
    onQuickPlay: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(KairoColors.Surface)
            .border(1.dp, KairoColors.Line, RoundedCornerShape(12.dp))
            .clickable(onClick = onOpen)
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(8.dp))
                .border(1.dp, KairoColors.Line, RoundedCornerShape(8.dp)),
        ) {
            PlaylistMosaicFill(
                coverUrls = card.coverUrls,
                fallbackLabel = card.title.take(2).uppercase(),
            )

            // Top-right floating badge
            Row(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(7.dp)
                    .clip(RoundedCornerShape(5.dp))
                    .background(Color.Black.copy(alpha = 0.82f))
                    .border(1.dp, KairoColors.LineStrong, RoundedCornerShape(5.dp))
                    .padding(horizontal = 6.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (card.isOfflineReady) {
                    Box(modifier = Modifier.size(5.dp).clip(CircleShape).background(KairoColors.SavedGreen))
                }
                Text(
                    text = if (card.isOfflineReady) "OFFLINE" else card.tag,
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 11.sp,
                    color = KairoColors.Text,
                )
            }

            // Bottom-right quick play FAB
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(6.dp)
                    .size(44.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color.Black.copy(alpha = 0.86f))
                    .border(1.dp, KairoColors.LineStrong, RoundedCornerShape(10.dp))
                    .clickable(onClick = onQuickPlay),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Outlined.PlayArrow,
                    contentDescription = "Tocar playlist",
                    tint = KairoColors.Text,
                    modifier = Modifier.size(20.dp),
                )
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                text = card.title,
                fontFamily = InterFamily,
                fontWeight = FontWeight.SemiBold,
                fontSize = 14.sp,
                color = KairoColors.Text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = card.subtitleOverride?.uppercase() ?: "${card.tracks.size} FAIXAS · ${card.sourceLabel}",
                fontFamily = JetBrainsMonoFamily,
                fontSize = 11.sp,
                color = KairoColors.Muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun PlaylistMosaicCover(
    coverUrls: List<String>,
    fallbackLabel: String,
    size: Dp,
) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(8.dp))
            .border(1.dp, KairoColors.LineStrong, RoundedCornerShape(8.dp)),
    ) {
        PlaylistMosaicFill(coverUrls = coverUrls, fallbackLabel = fallbackLabel)
    }
}

@Composable
private fun PlaylistMosaicFill(
    coverUrls: List<String>,
    fallbackLabel: String,
) {
    val palette = listOf(Color(0xFF231316), Color(0xFF15151B), Color(0xFF1D1A18), Color(0xFF10131A))
    when {
        coverUrls.size >= 4 -> {
            Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Row(modifier = Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(1.dp)) {
                    AsyncImage(model = coverUrls[0], contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.weight(1f).fillMaxSize())
                    AsyncImage(model = coverUrls[1], contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.weight(1f).fillMaxSize())
                }
                Row(modifier = Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(1.dp)) {
                    AsyncImage(model = coverUrls[2], contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.weight(1f).fillMaxSize())
                    AsyncImage(model = coverUrls[3], contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.weight(1f).fillMaxSize())
                }
            }
        }
        coverUrls.isNotEmpty() -> {
            AsyncImage(
                model = coverUrls.first(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
        else -> {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Row(modifier = Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(1.dp)) {
                        Box(modifier = Modifier.weight(1f).fillMaxSize().background(palette[0]))
                        Box(modifier = Modifier.weight(1f).fillMaxSize().background(palette[1]))
                    }
                    Row(modifier = Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(1.dp)) {
                        Box(modifier = Modifier.weight(1f).fillMaxSize().background(palette[2]))
                        Box(modifier = Modifier.weight(1f).fillMaxSize().background(palette[3]))
                    }
                }
                Text(
                    text = fallbackLabel,
                    fontFamily = JetBrainsMonoFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                    color = KairoColors.Text.copy(alpha = 0.78f),
                )
            }
        }
    }
}

@Composable
private fun RecentTrackSquareCard(
    track: MusicTrack,
    isCurrent: Boolean,
    onClick: () -> Unit,
) {
    val accent = LocalKairoAccent.current
    Column(
        modifier = Modifier
            .width(126.dp)
            .clickable(onClick = onClick),
    ) {
        Box(
            modifier = Modifier
                .size(126.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(KairoColors.Surface)
                .border(1.dp, if (isCurrent) accent else KairoColors.Line, RoundedCornerShape(10.dp)),
            contentAlignment = Alignment.Center,
        ) {
            if (!track.artworkUrl.isNullOrBlank()) {
                AsyncImage(
                    model = track.artworkUrl,
                    contentDescription = track.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Text(
                    text = track.title.take(2).uppercase(),
                    fontFamily = JetBrainsMonoFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp,
                    color = KairoColors.Muted,
                )
            }
        }
        Spacer(modifier = Modifier.height(7.dp))
        Text(
            text = track.title,
            fontFamily = InterFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = 13.sp,
            color = if (isCurrent) LocalKairoAccentText.current else KairoColors.Text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = track.artist,
            fontFamily = InterFamily,
            fontSize = 11.sp,
            color = KairoColors.Muted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private fun formatShortDuration(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val mins = totalSec / 60L
    val secs = totalSec % 60L
    return "%d:%02d".format(mins, secs)
}

@Composable
private fun MusicRichTrackRow(
    index: Int,
    track: MusicTrack,
    isCurrent: Boolean,
    isOffline: Boolean,
    isDownloading: Boolean,
    isLiked: Boolean,
    resumeLabel: String? = null,
    onPlay: () -> Unit,
    onToggleLike: () -> Unit,
    onDownloadOrDelete: () -> Unit,
    onAddToPlaylist: (() -> Unit)?,
    onPlayNext: (() -> Unit)? = null,
    onEnqueue: (() -> Unit)? = null,
    onOpenArtist: (() -> Unit)? = null,
) {
    val accent = LocalKairoAccent.current
    var menuExpanded by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(if (isCurrent) accent.copy(alpha = 0.14f) else KairoColors.Surface)
            .border(1.dp, if (isCurrent) accent else KairoColors.Line, RoundedCornerShape(10.dp))
            .clickable(onClick = onPlay)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .size(42.dp)
                .clip(RoundedCornerShape(7.dp))
                .background(KairoColors.Surface2)
                .border(1.dp, KairoColors.Line, RoundedCornerShape(7.dp)),
            contentAlignment = Alignment.Center,
        ) {
            if (!track.artworkUrl.isNullOrBlank()) {
                AsyncImage(
                    model = track.artworkUrl,
                    contentDescription = track.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else if (isCurrent) {
                Icon(
                    imageVector = Icons.Outlined.GraphicEq,
                    contentDescription = "Reproduzindo agora",
                    tint = LocalKairoAccentText.current,
                    modifier = Modifier.size(16.dp),
                )
            } else {
                Text(
                    text = "%02d".format(index),
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 11.sp,
                    color = KairoColors.Muted,
                )
            }
        }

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
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                if (isOffline) {
                    Box(modifier = Modifier.size(5.dp).clip(CircleShape).background(KairoColors.SavedGreen))
                }
                if (isLiked) {
                    Icon(
                        imageVector = Icons.Outlined.Favorite,
                        contentDescription = "Curtida",
                        tint = LocalKairoAccentText.current,
                        modifier = Modifier.size(11.dp),
                    )
                }
                Text(
                    text = "${track.artist} · ${track.durationText}",
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 11.sp,
                    color = KairoColors.Muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (!resumeLabel.isNullOrBlank()) {
                    Text(
                        text = "· $resumeLabel",
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 11.sp,
                        color = KairoColors.SavedGreen,
                        maxLines = 1,
                    )
                }
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(enabled = !isDownloading, onClick = onDownloadOrDelete),
                contentAlignment = Alignment.Center,
            ) {
                if (isDownloading) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), color = accent, strokeWidth = 2.dp)
                } else {
                    Icon(
                        imageVector = if (isOffline) Icons.Outlined.Check else Icons.Outlined.Download,
                        contentDescription = if (isOffline) "Remover do offline" else "Baixar offline",
                        tint = if (isOffline) KairoColors.SavedGreen else KairoColors.Muted,
                        modifier = Modifier.size(20.dp),
                    )
                }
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
                        modifier = Modifier.size(20.dp),
                    )
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                    modifier = Modifier.background(KairoColors.Surface2),
                ) {
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = if (isLiked) "Remover das curtidas" else "Curtir",
                                fontFamily = InterFamily,
                                fontSize = 13.sp,
                                color = KairoColors.Text,
                            )
                        },
                        onClick = {
                            menuExpanded = false
                            onToggleLike()
                        },
                    )
                    if (onPlayNext != null) {
                        DropdownMenuItem(
                            text = { Text("Tocar a seguir", fontFamily = InterFamily, fontSize = 13.sp, color = KairoColors.Text) },
                            onClick = {
                                menuExpanded = false
                                onPlayNext()
                            },
                        )
                    }
                    if (onEnqueue != null) {
                        DropdownMenuItem(
                            text = { Text("Adicionar à fila", fontFamily = InterFamily, fontSize = 13.sp, color = KairoColors.Text) },
                            onClick = {
                                menuExpanded = false
                                onEnqueue()
                            },
                        )
                    }
                    if (onOpenArtist != null && track.artist.isNotBlank()) {
                        DropdownMenuItem(
                            text = { Text("Ir para o Artista", fontFamily = InterFamily, fontSize = 13.sp, color = KairoColors.Text) },
                            onClick = {
                                menuExpanded = false
                                onOpenArtist()
                            },
                        )
                    }
                    if (onAddToPlaylist != null) {
                        DropdownMenuItem(
                            text = { Text("Adicionar à playlist", fontFamily = InterFamily, fontSize = 13.sp, color = KairoColors.Text) },
                            onClick = {
                                menuExpanded = false
                                onAddToPlaylist()
                            },
                        )
                    }
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = if (isOffline) "Remover do offline" else "Baixar offline",
                                fontFamily = InterFamily,
                                fontSize = 13.sp,
                                color = KairoColors.Text,
                            )
                        },
                        onClick = {
                            menuExpanded = false
                            onDownloadOrDelete()
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun CreateOrImportPlaylistModal(
    isImporting: Boolean,
    onCreateLocal: (String) -> Unit,
    onImportUrl: (name: String, url: String) -> Unit,
    onDismiss: () -> Unit,
) {
    var modeIdx by remember { mutableIntStateOf(0) } // 0 = Criar local, 1 = Importar URL
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var validationError by remember { mutableStateOf<String?>(null) }

    BackHandler(onBack = onDismiss)

    val submitAction: () -> Unit = {
        if (modeIdx == 0) {
            val cleanName = name.trim()
            if (cleanName.isEmpty()) {
                validationError = "Informe um nome para a playlist."
            } else {
                validationError = null
                onCreateLocal(cleanName)
            }
        } else {
            val cleanUrl = url.trim()
            val validUrl = cleanUrl.startsWith("http://") || cleanUrl.startsWith("https://")
            if (!validUrl) {
                validationError = "Cole uma URL válida começando com https://."
            } else {
                validationError = null
                onImportUrl(name.trim(), cleanUrl)
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.86f))
            .clickable(onClick = onDismiss),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp))
                .background(KairoColors.Surface)
                .border(1.dp, KairoColors.LineStrong, RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp))
                .pointerInput(Unit) { detectTapGestures {} }
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 16.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = "NOVA PLAYLIST",
                fontFamily = InterFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 18.sp,
                color = KairoColors.Text,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                KairoFilterChip(
                    label = "Criar local",
                    selected = modeIdx == 0,
                    onClick = {
                        modeIdx = 0
                        validationError = null
                    },
                )
                KairoFilterChip(
                    label = "Importar por URL",
                    selected = modeIdx == 1,
                    onClick = {
                        modeIdx = 1
                        validationError = null
                    },
                )
            }
            if (modeIdx == 0) {
                Text(
                    text = "NOME DA PLAYLIST LOCAL",
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 11.sp,
                    color = KairoColors.Muted,
                )
                KairoSearchBar(
                    value = name,
                    onValueChange = {
                        name = it
                        validationError = null
                    },
                    placeholder = "Ex: Madrugada / Mangá Lo-Fi...",
                    onSubmit = submitAction,
                )
            } else {
                Text(
                    text = "URL DO SPOTIFY OU YOUTUBE MUSIC",
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 11.sp,
                    color = KairoColors.Muted,
                )
                KairoSearchBar(
                    value = url,
                    onValueChange = {
                        url = it
                        validationError = null
                    },
                    placeholder = "https://open.spotify.com/playlist/... ou music.youtube.com/...",
                    onSubmit = submitAction,
                )
                KairoSearchBar(
                    value = name,
                    onValueChange = { name = it },
                    placeholder = "Nome opcional (padrão da URL)",
                    onSubmit = submitAction,
                )
            }
            validationError?.let { err ->
                Text(
                    text = err,
                    fontFamily = InterFamily,
                    fontSize = 12.sp,
                    color = KairoColors.ErrorText,
                )
            }
            Spacer(modifier = Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 44.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(KairoColors.Surface2)
                        .border(1.dp, KairoColors.LineStrong, RoundedCornerShape(10.dp))
                        .clickable(onClick = onDismiss)
                        .padding(horizontal = 10.dp, vertical = 10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("CANCELAR", fontFamily = JetBrainsMonoFamily, fontWeight = FontWeight.SemiBold, fontSize = 12.sp, color = KairoColors.Text)
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 44.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(KairoColors.Text)
                        .clickable(enabled = !isImporting, onClick = submitAction)
                        .padding(horizontal = 10.dp, vertical = 10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = if (isImporting) "IMPORTANDO..." else if (modeIdx == 0) "CRIAR" else "IMPORTAR",
                        fontFamily = JetBrainsMonoFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp,
                        color = KairoColors.Bg,
                    )
                }
            }
        }
    }
}

@Composable
private fun PodcastShowSquareCard(
    show: PodcastShow,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .width(126.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(KairoColors.Surface)
            .border(1.dp, KairoColors.Line, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(8.dp))
                .background(KairoColors.Skeleton),
        ) {
            if (!show.thumbnailUrl.isNullOrBlank()) {
                AsyncImage(
                    model = show.thumbnailUrl,
                    contentDescription = show.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        Text(
            text = show.title,
            fontFamily = InterFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = 12.sp,
            color = KairoColors.Text,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (show.author.isNotBlank()) {
            Text(
                text = show.author,
                fontFamily = JetBrainsMonoFamily,
                fontSize = 11.sp,
                color = KairoColors.Muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
fun PodcastShowDetailOverlay(
    show: PodcastShow,
    episodes: List<PodcastEpisode>,
    isLoading: Boolean,
    isSubscribed: Boolean,
    audioState: AudioSessionState,
    likedIds: Set<String>,
    downloadedIds: Set<String>,
    downloadingIds: Set<String>,
    podcastProgress: Map<String, PodcastPlaybackProgress> = emptyMap(),
    onToggleSubscribe: () -> Unit,
    onPlayEpisodes: (List<PodcastEpisode>, Int) -> Unit,
    onToggleLike: (MusicTrack) -> Unit,
    onDownloadTrack: (MusicTrack) -> Unit,
    onDeleteOfflineTrack: (String) -> Unit,
    onClose: () -> Unit,
) {
    val accent = LocalKairoAccent.current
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
                label = if (isSubscribed) "SEGUINDO" else "+ SEGUIR",
                accentActive = isSubscribed,
                onClick = onToggleSubscribe,
            )
        }
        Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(KairoColors.Line))

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(96.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(KairoColors.Skeleton)
                            .border(1.dp, KairoColors.LineStrong, RoundedCornerShape(12.dp)),
                    ) {
                        if (!show.thumbnailUrl.isNullOrBlank()) {
                            AsyncImage(
                                model = show.thumbnailUrl,
                                contentDescription = show.title,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("PODCAST", fontFamily = JetBrainsMonoFamily, fontSize = 11.sp, color = LocalKairoAccentText.current)
                        Text(
                            text = show.title,
                            fontFamily = InterFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 18.sp,
                            color = KairoColors.Text,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (show.author.isNotBlank()) {
                            Text(
                                text = show.author,
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 11.sp,
                                color = KairoColors.Muted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
            if (!show.description.isNullOrBlank()) {
                item {
                    Text(
                        text = show.description,
                        fontFamily = InterFamily,
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                        color = KairoColors.Muted,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            item {
                KairoSectionHeader("Episódios", "${episodes.size} disponíveis")
            }
            if (isLoading && episodes.isEmpty()) {
                item { LoadingRow("Carregando episódios do podcast...") }
            } else if (episodes.isEmpty()) {
                item { EmptyBox("Nenhum episódio listado para este programa.") }
            } else {
                itemsIndexed(episodes, key = { idx, ep -> "${ep.videoId}_$idx" }, contentType = { _, _ -> "podcast_episode_row" }) { idx, ep ->
                    val track = ep.toMusicTrack()
                    val isOff = downloadedIds.contains(ep.videoId)
                    val resumeText = podcastProgress[ep.videoId]?.takeIf { it.positionMs >= 3_000L }?.let {
                        "Retomar ${formatShortDuration(it.positionMs)}"
                    }
                    MusicRichTrackRow(
                        index = idx + 1,
                        track = track,
                        isCurrent = audioState.currentTrack?.id == ep.videoId,
                        isOffline = isOff,
                        isDownloading = downloadingIds.contains(ep.videoId),
                        isLiked = likedIds.contains(ep.videoId),
                        resumeLabel = resumeText,
                        onPlay = { onPlayEpisodes(episodes, idx) },
                        onToggleLike = { onToggleLike(track) },
                        onDownloadOrDelete = {
                            if (isOff) onDeleteOfflineTrack(ep.videoId) else onDownloadTrack(track)
                        },
                        onAddToPlaylist = null,
                    )
                }
            }
        }
    }
}

@Composable
fun MusicArtistDetailOverlay(
    artist: MusicArtistDetail,
    isLoading: Boolean,
    audioState: AudioSessionState,
    likedIds: Set<String>,
    downloadedIds: Set<String>,
    downloadingIds: Set<String>,
    onPlayTracks: (List<MusicTrack>, Int, Boolean) -> Unit,
    onPlayNextTrack: (MusicTrack) -> Unit,
    onEnqueueTrack: (MusicTrack) -> Unit,
    onOpenAlbum: (MusicAlbumSummary) -> Unit,
    onToggleLike: (MusicTrack) -> Unit,
    onDownloadTrack: (MusicTrack) -> Unit,
    onDeleteOfflineTrack: (String) -> Unit,
    onOpenMusicPlayer: () -> Unit,
    onToggleMiniPlay: () -> Unit,
    onNextMiniTrack: () -> Unit,
    onClose: () -> Unit,
    progressFlow: StateFlow<PlaybackProgress>? = null,
) {
    val accent = LocalKairoAccent.current
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(KairoColors.Bg)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                KairoActionChip("← VOLTAR", onClick = onClose)
                if (artist.topTracks.isNotEmpty()) {
                    KairoActionChip("▶ TOCAR TOP", accentActive = true) {
                        onPlayTracks(artist.topTracks, 0, false)
                    }
                }
            }
            Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(KairoColors.Line))

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 110.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(92.dp)
                                .clip(CircleShape)
                                .background(KairoColors.Skeleton)
                                .border(1.dp, KairoColors.LineStrong, CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (!artist.avatarUrl.isNullOrBlank()) {
                                AsyncImage(
                                    model = artist.avatarUrl,
                                    contentDescription = artist.name,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            } else {
                                Text(
                                    text = artist.name.take(2).uppercase(),
                                    fontFamily = JetBrainsMonoFamily,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 22.sp,
                                    color = KairoColors.Muted,
                                )
                            }
                        }
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("ARTISTA", fontFamily = JetBrainsMonoFamily, fontSize = 11.sp, color = LocalKairoAccentText.current)
                            Text(
                                text = artist.name,
                                fontFamily = InterFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 20.sp,
                                color = KairoColors.Text,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (artist.subtitle.isNotBlank()) {
                                Text(
                                    text = artist.subtitle,
                                    fontFamily = JetBrainsMonoFamily,
                                    fontSize = 11.sp,
                                    color = KairoColors.Muted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }

                if (!artist.description.isNullOrBlank()) {
                    item {
                        Text(
                            text = artist.description,
                            fontFamily = InterFamily,
                            fontSize = 12.sp,
                            lineHeight = 18.sp,
                            color = KairoColors.Muted,
                            maxLines = 4,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                if (isLoading && artist.topTracks.isEmpty() && artist.albums.isEmpty()) {
                    item { LoadingRow("Carregando discografia do artista...") }
                }

                if (artist.topTracks.isNotEmpty()) {
                    item {
                        KairoSectionHeader("Músicas Populares", "${artist.topTracks.size}")
                    }
                    itemsIndexed(artist.topTracks, key = { idx, t -> "${t.id}_$idx" }, contentType = { _, _ -> "track_row" }) { idx, track ->
                        val isOff = downloadedIds.contains(track.id)
                        MusicRichTrackRow(
                            index = idx + 1,
                            track = track,
                            isCurrent = audioState.currentTrack?.id == track.id,
                            isOffline = isOff,
                            isDownloading = downloadingIds.contains(track.id),
                            isLiked = likedIds.contains(track.id),
                            onPlay = { onPlayTracks(artist.topTracks, idx, false) },
                            onToggleLike = { onToggleLike(track) },
                            onDownloadOrDelete = {
                                if (isOff) onDeleteOfflineTrack(track.id) else onDownloadTrack(track)
                            },
                            onAddToPlaylist = null,
                            onPlayNext = { onPlayNextTrack(track) },
                            onEnqueue = { onEnqueueTrack(track) },
                        )
                    }
                }

                if (artist.albums.isNotEmpty()) {
                    item {
                        KairoSectionHeader("Álbuns & Singles", "${artist.albums.size}")
                    }
                    item {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            items(artist.albums, key = { it.browseId }, contentType = { "album_card" }) { album ->
                                Column(
                                    modifier = Modifier
                                        .width(126.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(KairoColors.Surface)
                                        .border(1.dp, KairoColors.Line, RoundedCornerShape(10.dp))
                                        .clickable { onOpenAlbum(album) }
                                        .padding(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .aspectRatio(1f)
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(KairoColors.Skeleton),
                                    ) {
                                        if (!album.thumbnailUrl.isNullOrBlank()) {
                                            AsyncImage(
                                                model = album.thumbnailUrl,
                                                contentDescription = album.title,
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier.fillMaxSize(),
                                            )
                                        }
                                    }
                                    Text(
                                        text = album.title,
                                        fontFamily = InterFamily,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 12.sp,
                                        color = KairoColors.Text,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (album.yearText.isNotBlank()) {
                                        Text(
                                            text = album.yearText,
                                            fontFamily = JetBrainsMonoFamily,
                                            fontSize = 11.sp,
                                            color = KairoColors.Muted,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        if (audioState.hasTrack) {
            KairoMiniPlayer(
                audio = audioState,
                onOpenMusic = onOpenMusicPlayer,
                onTogglePlay = onToggleMiniPlay,
                onNext = onNextMiniTrack,
                modifier = Modifier.align(Alignment.BottomCenter),
                progressFlow = progressFlow,
            )
        }
    }
}
