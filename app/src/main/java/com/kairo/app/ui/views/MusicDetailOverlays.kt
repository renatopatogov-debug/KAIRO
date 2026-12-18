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
                    fontSize = 12.sp,
                    color = KairoColors.Muted,
                )
                if (onDeleteLocalPlaylist != null && collection.localPlaylistId != null) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(10.dp))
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
                            fontSize = 12.sp,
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
                            fontSize = 12.sp,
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
                            .clip(RoundedCornerShape(14.dp))
                            .background(KairoColors.Skeleton)
                            .border(1.dp, KairoColors.LineStrong, RoundedCornerShape(14.dp)),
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
                        Text("PODCAST", fontFamily = JetBrainsMonoFamily, fontSize = 12.sp, color = LocalKairoAccentText.current)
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
                                fontSize = 12.sp,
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
                            Text("ARTISTA", fontFamily = JetBrainsMonoFamily, fontSize = 12.sp, color = LocalKairoAccentText.current)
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
                                    fontSize = 12.sp,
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
                                            .clip(RoundedCornerShape(10.dp))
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
                                            fontSize = 12.sp,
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
