package com.kairo.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.kairo.app.model.KairoTab
import com.kairo.app.model.MangaChapter
import com.kairo.app.ui.KairoViewModel
import com.kairo.app.ui.components.KairoBottomNav
import com.kairo.app.ui.components.KairoHeader
import com.kairo.app.ui.components.KairoMiniPlayer
import com.kairo.app.ui.components.OfflineBanner
import com.kairo.app.ui.components.formatBytes
import com.kairo.app.ui.overlays.AnimeDetailOverlay
import com.kairo.app.ui.overlays.ImmersiveMangaReaderOverlay
import com.kairo.app.ui.overlays.MangaDetailOverlay
import com.kairo.app.ui.overlays.OmniSearchOverlay
import com.kairo.app.ui.overlays.SettingsOverlay
import com.kairo.app.ui.overlays.VideoPlayerOverlay
import com.kairo.app.ui.theme.KairoColors
import com.kairo.app.ui.theme.KairoTheme
import com.kairo.app.ui.views.AnimesTabView
import com.kairo.app.ui.views.HomeTabView
import com.kairo.app.ui.views.MangasTabView
import com.kairo.app.ui.views.MusicTabView
import com.kairo.app.ui.views.YouTubeTabView
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val viewModel: KairoViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            val settings by viewModel.store.settings.collectAsState()
            KairoTheme(accent = settings.accent) {
                KairoRootScreen(viewModel = viewModel)
            }
        }
    }
}

@Composable
private fun KairoRootScreen(viewModel: KairoViewModel) {
    val activeTab by viewModel.activeTab.collectAsState()
    val library by viewModel.store.library.collectAsState()
    val settings by viewModel.store.settings.collectAsState()
    val offlineMode by viewModel.offlineManager.offlineMode.collectAsState()
    val isOnline by viewModel.offlineManager.isOnline.collectAsState()
    val storageStats by viewModel.offlineManager.storageStats.collectAsState()
    val offlineCounts by viewModel.offlineCounts.collectAsState()
    val mangaProgress by viewModel.offlineManager.mangaProgress.collectAsState()
    val audioDownloadingIds by viewModel.offlineManager.audioDownloadingIds.collectAsState()
    val audioState by viewModel.mediaManager.state.collectAsState()

    val searchOpen by viewModel.searchOpen.collectAsState()
    val settingsOpen by viewModel.settingsOpen.collectAsState()
    val selectedAnime by viewModel.selectedAnime.collectAsState()
    val animeDetailLoading by viewModel.animeDetailLoading.collectAsState()
    val selectedManga by viewModel.selectedManga.collectAsState()
    val mangaDetailLoading by viewModel.mangaDetailLoading.collectAsState()
    val videoSession by viewModel.videoSession.collectAsState()
    val readerSession by viewModel.readerSession.collectAsState()

    val ytFeed by viewModel.ytFeed.collectAsState()
    val ytSearchResults by viewModel.ytSearchResults.collectAsState()
    val ytChannelResults by viewModel.ytChannelResults.collectAsState()
    val ytLoading by viewModel.ytLoading.collectAsState()

    val animeCatalog by viewModel.animeCatalog.collectAsState()
    val animeCategories by viewModel.animeCategories.collectAsState()
    val selectedAnimeCategory by viewModel.selectedAnimeCategoryId.collectAsState()
    val animeLoading by viewModel.animeLoading.collectAsState()

    val mangaCatalog by viewModel.mangaCatalog.collectAsState()
    val mangaFilter by viewModel.mangaFilter.collectAsState()
    val mangaLoading by viewModel.mangaLoading.collectAsState()

    val musicSearchResults by viewModel.musicSearchResults.collectAsState()
    val musicLoading by viewModel.musicLoading.collectAsState()

    val omniResults by viewModel.omniResults.collectAsState()
    val omniSearching by viewModel.omniSearching.collectAsState()

    // Scroll preservation per tab
    val homeListState = rememberLazyListState()
    val ytListState = rememberLazyListState()
    val animeGridState = rememberLazyGridState()
    val mangaGridState = rememberLazyGridState()
    val musicListState = rememberLazyListState()
    val scope = rememberCoroutineScope()

    val hasMiniPlayer = audioState.hasTrack
    val contentBottomPaddingDp = if (hasMiniPlayer) 168 else 96

    // System Back button handling across overlays
    val hasActiveOverlay = readerSession != null ||
        videoSession != null ||
        settingsOpen ||
        searchOpen ||
        selectedAnime != null ||
        selectedManga != null

    BackHandler(enabled = hasActiveOverlay || activeTab != KairoTab.HOME) {
        when {
            videoSession != null -> viewModel.closeVideoPlayer()
            readerSession != null -> viewModel.closeMangaReader()
            settingsOpen -> viewModel.closeSettings()
            searchOpen -> viewModel.closeSearch()
            selectedAnime != null -> viewModel.closeAnimeDetail()
            selectedManga != null -> viewModel.closeMangaDetail()
            activeTab != KairoTab.HOME -> viewModel.goHome()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(KairoColors.Bg),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            KairoHeader(
                offlineMode = offlineMode,
                onBrandClick = {
                    viewModel.goHome()
                    scope.launch { homeListState.animateScrollToItem(0) }
                },
                onSearchClick = { viewModel.openSearch() },
                onOfflineToggle = { viewModel.toggleOfflineMode() },
                onSettingsClick = { viewModel.openSettings() },
            )

            if (offlineMode) {
                OfflineBanner(
                    usedFormatted = formatBytes(storageStats.usedBytes),
                    isNetworkOnline = isOnline,
                )
            }

            Box(modifier = Modifier.weight(1f)) {
                when (activeTab) {
                    KairoTab.HOME -> HomeTabView(
                        listState = homeListState,
                        library = library,
                        offlineMode = offlineMode,
                        audioState = audioState,
                        onResumeContinue = { viewModel.resumeContinueItem(it) },
                        onOpenOfflineManga = { dl ->
                            val ch = MangaChapter(
                                id = dl.chapterId,
                                number = dl.chapterNumber,
                                lang = dl.lang,
                                pagesCount = dl.pageCount,
                            )
                            viewModel.openMangaReader(dl.mangaId, dl.mangaTitle, dl.mangaCoverUrl, ch, listOf(ch))
                        },
                        onPlayTrack = { tracks, idx -> viewModel.mediaManager.playTracks(tracks, idx) },
                        onOpenTabCatalog = { viewModel.tapNav(KairoTab.MANGAS) },
                        bottomPaddingDp = contentBottomPaddingDp,
                    )

                    KairoTab.YOUTUBE -> YouTubeTabView(
                        listState = ytListState,
                        offlineMode = offlineMode,
                        library = library,
                        feed = ytFeed,
                        searchResults = ytSearchResults,
                        channelResults = ytChannelResults,
                        isLoading = ytLoading,
                        onSearch = { viewModel.searchYouTube(it) },
                        onFollowInput = { viewModel.followChannelByInput(it) },
                        onToggleFollow = { viewModel.toggleFollowChannel(it) },
                        onToggleQueue = { viewModel.store.toggleYouTubeQueue(it) },
                        onRefreshFeed = { viewModel.refreshYouTubeFeeds() },
                        onPlayVideo = { viewModel.playYouTubeVideo(it) },
                        bottomPaddingDp = contentBottomPaddingDp,
                    )

                    KairoTab.ANIMES -> AnimesTabView(
                        gridState = animeGridState,
                        offlineMode = offlineMode,
                        settings = settings,
                        animes = animeCatalog,
                        categories = animeCategories,
                        selectedCategoryId = selectedAnimeCategory,
                        isLoading = animeLoading,
                        onSelectAudioPref = { viewModel.setAnimeAudioPref(it) },
                        onSelectCategory = { viewModel.loadAnimeCatalog(it, resetCategory = it == null) },
                        onSearch = { viewModel.searchAnimes(it) },
                        onOpenAnime = { viewModel.openAnimeDetail(it) },
                        bottomPaddingDp = contentBottomPaddingDp,
                    )

                    KairoTab.MANGAS -> MangasTabView(
                        gridState = mangaGridState,
                        offlineMode = offlineMode,
                        library = library,
                        catalog = mangaCatalog,
                        filter = mangaFilter,
                        isLoading = mangaLoading,
                        onFilterChange = { viewModel.loadMangaCatalog(it) },
                        onSearch = { viewModel.searchMangas(it) },
                        onOpenManga = { viewModel.openMangaDetail(it) },
                        onOpenDownloadedChapter = { dl ->
                            val ch = MangaChapter(
                                id = dl.chapterId,
                                number = dl.chapterNumber,
                                lang = dl.lang,
                                pagesCount = dl.pageCount,
                            )
                            viewModel.openMangaReader(dl.mangaId, dl.mangaTitle, dl.mangaCoverUrl, ch, listOf(ch))
                        },
                        bottomPaddingDp = contentBottomPaddingDp,
                    )

                    KairoTab.MUSIC -> MusicTabView(
                        listState = musicListState,
                        offlineMode = offlineMode,
                        library = library,
                        searchResults = musicSearchResults,
                        audioState = audioState,
                        downloadingIds = audioDownloadingIds,
                        isLoading = musicLoading,
                        onSearch = { viewModel.searchMusic(it) },
                        onPlayTracks = { list, idx -> viewModel.mediaManager.playTracks(list, idx) },
                        onToggleLike = { viewModel.store.saveOrLikeTrack(it, toggleLike = true) },
                        onDownloadTrack = { viewModel.offlineManager.downloadAudioTrack(it) },
                        onDeleteOfflineTrack = { viewModel.offlineManager.deleteAudioTrack(it) },
                        onCreatePlaylist = { viewModel.store.createPlaylist(it) },
                        onAddToPlaylist = { plId, tr -> viewModel.store.addTrackToPlaylist(plId, tr) },
                        onDeletePlaylist = { viewModel.store.deletePlaylist(it) },
                        bottomPaddingDp = contentBottomPaddingDp,
                    )
                }
            }
        }

        // Floating Mini-Player + Fixed Bottom Nav
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth(),
        ) {
            if (hasMiniPlayer && readerSession == null && videoSession == null) {
                KairoMiniPlayer(
                    audio = audioState,
                    onOpenMusic = { viewModel.tapNav(KairoTab.MUSIC) },
                    onTogglePlay = { viewModel.mediaManager.toggleAudio() },
                    onNext = { viewModel.mediaManager.nextTrack() },
                )
            }
            KairoBottomNav(
                activeTab = activeTab,
                offlineMode = offlineMode,
                offlineCounts = offlineCounts,
                onTapTab = { viewModel.tapNav(it) },
            )
        }

        // Detail Overlays
        selectedAnime?.let { detail ->
            AnimeDetailOverlay(
                detail = detail,
                isLoading = animeDetailLoading,
                isFavorite = library.favorites.any { it.id == detail.anime.id },
                onToggleFavorite = { viewModel.toggleFavoriteAnime(detail.anime) },
                onSelectSeason = { tid -> viewModel.openAnimeDetail(detail.anime, upstreamTid = tid) },
                onPlayEpisode = { ep -> viewModel.playAnimeEpisode(detail.anime, ep, detail.episodes) },
                onOpenRec = { rec -> viewModel.openAnimeDetail(rec) },
                onClose = { viewModel.closeAnimeDetail() },
            )
        }

        selectedManga?.let { detail ->
            val downloadedIds = library.downloadedChapters.map { it.chapterId }.toSet()
            MangaDetailOverlay(
                detail = detail,
                isLoading = mangaDetailLoading,
                isFavorite = library.favorites.any { it.id == detail.manga.id },
                downloadedChapterIds = downloadedIds,
                downloadProgress = mangaProgress,
                onToggleFavorite = { viewModel.toggleFavoriteManga(detail.manga) },
                onSwitchLang = { lang -> viewModel.switchMangaLanguage(lang) },
                onSwitchKakaFallback = { viewModel.switchMangaKakaFallback() },
                onOpenChapter = { ch, asc ->
                    val savedProg = viewModel.store.getMangaProgress(detail.manga.id)
                    val startPage = if (savedProg?.mangaChapterId == ch.id) savedProg.mangaPageIndex else 0
                    viewModel.openMangaReader(detail.manga.id, detail.manga.title, detail.manga.coverUrl, ch, asc, startPage)
                },
                onDownloadChapter = { ch ->
                    viewModel.offlineManager.downloadMangaChapter(detail.manga.id, detail.manga.title, detail.manga.coverUrl, ch)
                },
                onDownloadNext5 = { asc ->
                    val savedId = viewModel.store.getMangaProgress(detail.manga.id)?.mangaChapterId
                    val idxAfterRead = savedId?.let { id -> asc.indexOfFirst { it.id == id } }?.takeIf { it >= 0 }?.plus(1)
                    val firstUnreadIdx = asc.indexOfFirst { !downloadedIds.contains(it.id) }.coerceAtLeast(0)
                    val startIdx = idxAfterRead ?: firstUnreadIdx
                    viewModel.offlineManager.downloadNextChapters(detail.manga.id, detail.manga.title, detail.manga.coverUrl, asc, startIdx, 5)
                },
                onOpenRec = { rec -> viewModel.openMangaDetail(rec) },
                onClose = { viewModel.closeMangaDetail() },
            )
        }

        // Utility Overlays
        if (searchOpen) {
            OmniSearchOverlay(
                activeTab = activeTab,
                results = omniResults,
                isSearching = omniSearching,
                onQueryChange = { viewModel.runOmniSearch(it) },
                onSelectResult = { res ->
                    when {
                        res.manga != null -> viewModel.openMangaDetail(res.manga)
                        res.anime != null -> viewModel.openAnimeDetail(res.anime)
                        res.ytVideo != null -> viewModel.playYouTubeVideo(res.ytVideo)
                        res.musicTrack != null -> viewModel.mediaManager.playSingleTrack(res.musicTrack)
                    }
                },
                onClose = { viewModel.closeSearch() },
            )
        }

        if (settingsOpen) {
            SettingsOverlay(
                settings = settings,
                library = library,
                storageStats = storageStats,
                onSetAccent = { viewModel.setAccent(it) },
                onSetReadingMode = { viewModel.setMangaReadingMode(it) },
                onSetDoh = { viewModel.setUseDoh(it) },
                onSaveProviders = { ytUrl, ytMode, musicUrl ->
                    viewModel.saveProviderSettings(ytUrl, ytMode, musicUrl)
                },
                onClearCache = { viewModel.offlineManager.clearHttpAndImageCaches() },
                onClearDownloads = { viewModel.offlineManager.clearAllDownloads() },
                onDeleteChapter = { id -> viewModel.offlineManager.deleteMangaChapter(id) },
                onClose = { viewModel.closeSettings() },
            )
        }

        // Immersive Fullscreen Overlays (Manga Reader & Video Player)
        readerSession?.let { session ->
            androidx.compose.runtime.key(session.chapter.id) {
                ImmersiveMangaReaderOverlay(
                    session = session,
                    readingMode = settings.mangaReadingMode,
                    audioState = audioState,
                    onChangeReadingMode = { viewModel.setMangaReadingMode(it) },
                    onPageChange = { viewModel.updateReaderPage(it) },
                    onOpenChapter = { ch ->
                        viewModel.openMangaReader(session.mangaId, session.mangaTitle, session.mangaCoverUrl, ch, session.allChaptersAsc, 0)
                    },
                    onToggleAudio = { viewModel.mediaManager.toggleAudio() },
                    onNextAudioTrack = { viewModel.mediaManager.nextTrack() },
                    onClose = { viewModel.closeMangaReader() },
                )
            }
        }

        videoSession?.let { session ->
            VideoPlayerOverlay(
                session = session,
                httpClient = viewModel.httpClient,
                onSelectStream = { viewModel.selectVideoStream(it) },
                onSaveProgress = { pos, dur -> viewModel.saveVideoProgress(pos, dur) },
                onPlayNextEpisode = { nextEp ->
                    session.anime?.let { anime ->
                        viewModel.playAnimeEpisode(anime, nextEp, session.animeEpisodesList)
                    }
                },
                onClose = { viewModel.closeVideoPlayer() },
            )
        }
    }
}
