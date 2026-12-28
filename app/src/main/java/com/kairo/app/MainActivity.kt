package com.kairo.app

import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.ui.graphics.TransformOrigin
import com.kairo.app.ui.theme.KairoSheetOverlay
import com.kairo.app.ui.theme.KairoMotion
import android.Manifest
import android.app.PictureInPictureParams
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.Rational
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.kairo.app.core.KairoDevicePerformance
import com.kairo.app.model.ContinueMediaType
import com.kairo.app.model.KairoTab
import com.kairo.app.model.MangaChapter
import com.kairo.app.ui.KairoViewModel
import com.kairo.app.ui.components.KairoBottomNav
import com.kairo.app.ui.components.KairoHeader
import com.kairo.app.ui.components.KairoMiniPlayer
import com.kairo.app.ui.components.KairoToastPill
import com.kairo.app.ui.components.OfflineBanner
import com.kairo.app.ui.components.formatBytes
import com.kairo.app.ui.overlays.AnimeDetailOverlay
import com.kairo.app.ui.overlays.FullMusicPlayerOverlay
import com.kairo.app.ui.overlays.GoogleLoginOverlay
import com.kairo.app.ui.overlays.ImmersiveMangaReaderOverlay
import com.kairo.app.ui.overlays.MangaDetailOverlay
import com.kairo.app.ui.overlays.OmniSearchOverlay
import com.kairo.app.ui.overlays.SettingsOverlay
import com.kairo.app.ui.overlays.TomatoLoginOverlay
import com.kairo.app.ui.overlays.VideoPlayerOverlay
import com.kairo.app.ui.theme.KairoColors
import com.kairo.app.ui.theme.KairoTheme
import com.kairo.app.ui.theme.LocalKairoLowPower
import com.kairo.app.ui.views.CineDetailOverlay
import com.kairo.app.ui.views.CineTabView
import com.kairo.app.ui.views.HomeTabView
import com.kairo.app.ui.views.MusicArtistDetailOverlay
import com.kairo.app.ui.views.MusicHubTabView
import com.kairo.app.ui.views.MusicPlaylistDetailOverlay
import com.kairo.app.ui.views.OtakuHubTabView
import com.kairo.app.ui.views.PodcastShowDetailOverlay
import com.kairo.app.ui.views.YouTubeChannelDetailOverlay
import com.kairo.app.ui.views.YouTubeTabView
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val viewModel: KairoViewModel by viewModels()
    private val inPipMode = mutableStateOf(false)

    fun enterVideoPip() {
        if (viewModel.videoSession.value == null) return
        runCatching {
            val params = PictureInPictureParams.Builder()
                .setAspectRatio(Rational(16, 9))
                .build()
            enterPictureInPictureMode(params)
        }
    }

    override fun onStop() {
        super.onStop()
        (application as? KairoApplication)?.store?.flushPending()
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (viewModel.videoSession.value != null) {
            enterVideoPip()
        }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        inPipMode.value = isInPictureInPictureMode
        // Dismissing Android's floating PiP window moves lifecycle back to CREATED; close player to avoid orphan audio.
        if (!isInPictureInPictureMode && !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            viewModel.closeVideoPlayer()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            val context = LocalContext.current
            val isLowEndDevice = remember(context) { KairoDevicePerformance.isLowEndDevice(context) }
            val reduceMotion = remember(context) {
                runCatching {
                    Settings.Global.getFloat(
                        context.contentResolver,
                        Settings.Global.ANIMATOR_DURATION_SCALE,
                        1f,
                    ) == 0f
                }.getOrDefault(false)
            }
            val settings by viewModel.store.settings.collectAsState()
            val lowPower = settings.lowPowerMode || isLowEndDevice || reduceMotion
            KairoTheme(accent = settings.accent, lowPower = lowPower) {
                KairoRootScreen(
                    viewModel = viewModel,
                    isLowEndDevice = isLowEndDevice,
                    isInPipMode = inPipMode.value,
                    onEnterPip = { enterVideoPip() },
                )
            }
        }
    }
}

@Composable
private fun KairoRootScreen(
    viewModel: KairoViewModel,
    isLowEndDevice: Boolean = false,
    isInPipMode: Boolean = false,
    onEnterPip: () -> Unit = {},
) {
    val activeTab by viewModel.activeTab.collectAsState()
    val library by viewModel.store.library.collectAsState()
    val offlineMode by viewModel.offlineManager.offlineMode.collectAsState()
    val isOnline by viewModel.offlineManager.isOnline.collectAsState()
    val storageStats by viewModel.offlineManager.storageStats.collectAsState()
    val offlineCounts by viewModel.offlineCounts.collectAsState()
    val audioState by viewModel.mediaManager.state.collectAsState()
    val appUpdateState by viewModel.appUpdateManager.state.collectAsState()
    val settingsOpen by viewModel.settingsOpen.collectAsState()
    val googleLoginOpen by viewModel.googleLoginOpen.collectAsState()
    val tomatoLoginOpen by viewModel.tomatoLoginOpen.collectAsState()
    val omniSearchOpen by viewModel.omniSearchOpen.collectAsState()
    val selectedAnime by viewModel.selectedAnime.collectAsState()
    val selectedCine by viewModel.selectedCine.collectAsState()
    val selectedManga by viewModel.selectedManga.collectAsState()
    val videoSession by viewModel.videoSession.collectAsState()
    val readerSession by viewModel.readerSession.collectAsState()
    val musicPlayerOpen by viewModel.musicPlayerOpen.collectAsState()
    val activeMusicCollection by viewModel.activeMusicCollection.collectAsState()
    val selectedYouTubeChannel by viewModel.selectedYouTubeChannel.collectAsState()
    val selectedMusicArtist by viewModel.selectedMusicArtist.collectAsState()
    val selectedPodcastShow by viewModel.selectedPodcastShow.collectAsState()
    val lowPower = LocalKairoLowPower.current

    // Derived library lookup sets memoized outside overlay recompositions
    val likedTrackIds = remember(library.savedTracks) {
        library.savedTracks.filter { it.isLiked }.map { it.id }.toSet()
    }
    val downloadedAudioIds = remember(library.downloadedAudio) {
        library.downloadedAudio.map { it.trackId }.toSet()
    }

    // Scroll preservation per tab
    val homeListState = rememberLazyListState()
    val ytListState = rememberLazyListState()
    val animeGridState = rememberLazyGridState()
    val cineGridState = rememberLazyGridState()
    val mangaGridState = rememberLazyGridState()
    val musicListState = rememberLazyListState()
    val scope = rememberCoroutineScope()

    val hasMiniPlayer = audioState.hasTrack
    val hasFullscreenVideo = videoSession != null && videoSession?.isMinimized != true
    var miniPlayerHidden by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(hasMiniPlayer) {
        if (!hasMiniPlayer) miniPlayerHidden = false
    }
    val showMiniBar = hasMiniPlayer && readerSession == null && !hasFullscreenVideo && !musicPlayerOpen && !googleLoginOpen
    val miniPlayerVisible = showMiniBar && !miniPlayerHidden
    val navBottomInsetDp = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding().value.toInt().coerceAtLeast(12)
    val contentBottomPaddingDp = navBottomInsetDp + when {
        miniPlayerVisible -> 152
        showMiniBar && miniPlayerHidden -> 92
        else -> 76
    }
    val fullPlayerVisible = musicPlayerOpen && audioState.hasTrack && !hasFullscreenVideo && readerSession == null && !googleLoginOpen && !tomatoLoginOpen

    DisposableEffect(fullPlayerVisible) {
        viewModel.mediaManager.setExpandedPlayerVisible(fullPlayerVisible)
        onDispose {
            viewModel.mediaManager.setExpandedPlayerVisible(false)
        }
    }

    // System Back button handling across overlays
    val hasActiveOverlay = readerSession != null ||
        videoSession != null ||
        omniSearchOpen ||
        googleLoginOpen ||
        tomatoLoginOpen ||
        musicPlayerOpen ||
        activeMusicCollection != null ||
        selectedMusicArtist != null ||
        selectedYouTubeChannel != null ||
        selectedPodcastShow != null ||
        settingsOpen ||
        selectedAnime != null ||
        selectedCine != null ||
        selectedManga != null

    BackHandler(enabled = hasActiveOverlay || activeTab != KairoTab.HOME) {
        when {
            hasFullscreenVideo -> {
                if (videoSession?.error != null) viewModel.closeVideoPlayer()
                else viewModel.setVideoMinimized(true)
            }
            readerSession != null -> viewModel.closeMangaReader()
            fullPlayerVisible -> viewModel.closeMusicPlayer()
            tomatoLoginOpen -> viewModel.closeTomatoLogin()
            googleLoginOpen -> viewModel.closeGoogleLogin()
            musicPlayerOpen -> viewModel.closeMusicPlayer()
            settingsOpen -> viewModel.closeSettings()
            selectedManga != null -> viewModel.closeMangaDetail()
            selectedCine != null -> viewModel.closeCineDetail()
            selectedAnime != null -> viewModel.closeAnimeDetail()
            selectedPodcastShow != null -> viewModel.closePodcastShow()
            omniSearchOpen -> viewModel.closeOmniSearch()
            activeMusicCollection != null -> viewModel.closeMusicCollection()
            selectedYouTubeChannel != null -> viewModel.closeYouTubeChannel()
            selectedMusicArtist != null -> viewModel.closeMusicArtist()
            activeTab != KairoTab.HOME -> viewModel.goHome()
            videoSession != null -> viewModel.closeVideoPlayer()
        }
    }

    // Último ponto tocado (fração da tela): as fichas abrem a partir dele.
    val tapOrigin = remember { mutableStateOf(TransformOrigin.Center) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    if (size.width > 0 && size.height > 0) {
                        tapOrigin.value = TransformOrigin(
                            (down.position.x / size.width).coerceIn(0f, 1f),
                            (down.position.y / size.height).coerceIn(0f, 1f),
                        )
                    }
                }
            }
            .background(KairoColors.Bg),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            KairoHeader(
                offlineMode = offlineMode,
                hasAppUpdate = appUpdateState.hasUpdateBanner,
                onBrandClick = {
                    viewModel.goHome()
                    scope.launch { homeListState.animateScrollToItem(0) }
                },
                onOfflineToggle = { viewModel.toggleOfflineMode() },
                onSearchClick = { viewModel.openOmniSearch() },
                onSettingsClick = { viewModel.openSettings() },
            )

            if (offlineMode) {
                OfflineBanner(
                    usedFormatted = formatBytes(storageStats.usedBytes),
                    isNetworkOnline = isOnline,
                )
            }

            Box(modifier = Modifier.weight(1f)) {
                AnimatedContent(
                    targetState = activeTab,
                    transitionSpec = {
                        if (lowPower) {
                            EnterTransition.None togetherWith ExitTransition.None
                        } else {
                            (fadeIn(tween(KairoMotion.ENTER_MS, delayMillis = 40)) + scaleIn(
                                initialScale = 0.985f,
                                animationSpec = tween(KairoMotion.ENTER_MS, delayMillis = 40),
                            )).togetherWith(fadeOut(tween(KairoMotion.EXIT_MS)))
                        }
                    },
                    label = "root_tab_fade_through",
                ) { currentTab ->
                    when (currentTab) {
                        KairoTab.HOME -> HomeTabRoute(viewModel, homeListState, contentBottomPaddingDp)

                        KairoTab.YOUTUBE -> YouTubeTabRoute(viewModel, ytListState, contentBottomPaddingDp)

                        KairoTab.OTAKU -> OtakuTabRoute(viewModel, animeGridState, mangaGridState, contentBottomPaddingDp)

                        KairoTab.CINE -> CineTabRoute(viewModel, cineGridState, contentBottomPaddingDp)

                        KairoTab.MUSIC -> MusicTabRoute(viewModel, musicListState, contentBottomPaddingDp)
                    }
                }
            }
        }

        // Floating Mini-Player + Fixed 5-Tab Bottom Nav
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth(),
        ) {
            AnimatedVisibility(
                visible = miniPlayerVisible,
                enter = if (lowPower) EnterTransition.None else fadeIn(tween(KairoMotion.ENTER_MS)) + slideInVertically(tween(KairoMotion.ENTER_MS)) { it },
                exit = if (lowPower) ExitTransition.None else fadeOut(tween(KairoMotion.EXIT_MS)) + slideOutVertically(tween(KairoMotion.EXIT_MS)) { it },
            ) {
                KairoMiniPlayer(
                    audio = audioState,
                    onOpenMusic = { viewModel.openMusicPlayer() },
                    onTogglePlay = { viewModel.mediaManager.toggleAudio() },
                    onNext = { viewModel.mediaManager.nextTrack() },
                    progressFlow = viewModel.mediaManager.progress,
                    onReturnToVideo = { viewModel.restoreBackgroundVideoToForeground() },
                    onPrev = { viewModel.mediaManager.prevTrack() },
                    onCollapse = { miniPlayerHidden = true },
                )
            }
            KairoBottomNav(
                activeTab = activeTab,
                offlineMode = offlineMode,
                offlineCounts = offlineCounts,
                onTapTab = { viewModel.tapNav(it) },
                onOpenOmniSearch = { viewModel.openOmniSearch() },
                hasHiddenMiniPlayer = showMiniBar && miniPlayerHidden,
                onExpandMiniPlayer = { miniPlayerHidden = false },
            )
        }

        // Music Artist Detail Overlay (rendered beneath Playlist/Album detail so opening an album stacks cleanly)
        MusicArtistLayer(viewModel, lowPower, likedTrackIds, downloadedAudioIds)

        // YouTube Channel Detail Overlay
        YouTubeChannelLayer(viewModel, lowPower)

        // Music Playlist / Album Detail Overlay
        MusicCollectionLayer(viewModel, lowPower, likedTrackIds, downloadedAudioIds)

        // Busca Global (Omni-Search) — detalhes abertos a partir daqui ficam por cima
        OmniSearchLayer(viewModel, lowPower, downloadedAudioIds)

        // Podcast Show Detail Overlay
        PodcastShowLayer(viewModel, lowPower, likedTrackIds, downloadedAudioIds)

        // Detail Overlays (Anime & Manga)
        AnimeDetailLayer(viewModel, lowPower, tapOrigin)

        CineDetailLayer(viewModel, lowPower, tapOrigin)

        MangaDetailLayer(viewModel, lowPower, tapOrigin)

        // Minimal Settings Overlay
        SettingsLayer(viewModel, lowPower, isLowEndDevice)

        // Google Account Login WebView Overlay
        KairoFadeOverlay(visible = googleLoginOpen, lowPower = lowPower) {
            GoogleLoginOverlay(
                onLoginSuccess = { cookie -> viewModel.onGoogleLoginSuccess(cookie) },
                onClose = { viewModel.closeGoogleLogin() },
            )
        }

        // Tomato Account Login Overlay (hCaptcha + Auth v3 or Manual Token)
        TomatoLoginLayer(viewModel, lowPower)

        // Full Display Music Player Overlay (slides up from Mini-Player)
        FullPlayerLayer(viewModel, lowPower, fullPlayerVisible, likedTrackIds, downloadedAudioIds)

        // Immersive Fullscreen Overlays (Manga Reader & Video Player)
        MangaReaderLayer(viewModel)

        VideoPlayerLayer(viewModel, isInPipMode, onEnterPip)

        // Subtle Industrial Toast Feedback
        ToastLayer(viewModel, isInPipMode, hasMiniPlayer)
    }
}

@Composable
private fun HomeTabRoute(
    viewModel: KairoViewModel,
    homeListState: LazyListState,
    contentBottomPaddingDp: Int,
) {
    val library by viewModel.store.library.collectAsState()
    val offlineMode by viewModel.offlineManager.offlineMode.collectAsState()
    val activeDownloads by viewModel.offlineManager.activeDownloads.collectAsState()
    val failedDownloads by viewModel.offlineManager.failedDownloads.collectAsState()
    val audioState by viewModel.mediaManager.state.collectAsState()

    HomeTabView(
        listState = homeListState,
        library = library,
        offlineMode = offlineMode,
        activeDownloads = activeDownloads,
        failedDownloads = failedDownloads,
        audioState = audioState,
        onCancelDownload = { viewModel.offlineManager.cancelDownload(it) },
        onCancelAllDownloads = { viewModel.offlineManager.cancelAllDownloads() },
        onRetryFailedDownload = { viewModel.offlineManager.retryFailedDownload(it) },
        onDismissFailedDownload = { viewModel.offlineManager.dismissFailedDownload(it) },
        onResumeContinue = { viewModel.resumeContinueItem(it) },
        onRemoveContinue = { viewModel.removeContinueItem(it) },
        onClearContinueHistory = { viewModel.clearContinueHistory() },
        onOpenOfflineManga = { dl -> viewModel.openOfflineMangaDetail(dl) },
        onOpenOfflineAnime = { ep -> viewModel.openOfflineAnimeDetail(ep) },
        onOpenOfflineCine = { ep -> viewModel.openOfflineCineDetail(ep) },
        onDeleteOfflineChapter = { id -> viewModel.offlineManager.deleteMangaChapter(id) },
        onDeleteOfflineAnime = { id -> viewModel.offlineManager.deleteAnimeEpisode(id) },
        onDeleteOfflineCine = { id -> viewModel.offlineManager.deleteCineEpisode(id) },
        onPlayTrack = { tracks, idx -> viewModel.mediaManager.playTracks(tracks, idx) },
        onOpenFavorite = { fav -> viewModel.openFavoriteItem(fav) },
        onRemoveFavorite = { id -> viewModel.removeFavorite(id) },
        bottomPaddingDp = contentBottomPaddingDp,
        onExploreOtaku = { viewModel.tapNav(KairoTab.OTAKU) },
        onExploreMusic = { viewModel.tapNav(KairoTab.MUSIC) },
        onDisableOffline = { viewModel.toggleOfflineMode() },
    )
}

@Composable
private fun YouTubeTabRoute(
    viewModel: KairoViewModel,
    ytListState: LazyListState,
    contentBottomPaddingDp: Int,
) {
    val library by viewModel.store.library.collectAsState()
    val googleAccount by viewModel.googleAuth.state.collectAsState()
    val offlineMode by viewModel.offlineManager.offlineMode.collectAsState()
    val ytFeed by viewModel.ytFeed.collectAsState()
    val ytAccountHistory by viewModel.ytAccountHistory.collectAsState()
    val ytAccountWatchLater by viewModel.ytAccountWatchLater.collectAsState()
    val ytAccountLikedVideos by viewModel.ytAccountLikedVideos.collectAsState()
    val ytAccountChannels by viewModel.ytAccountChannels.collectAsState()
    val ytSearchResults by viewModel.ytSearchResults.collectAsState()
    val ytChannelResults by viewModel.ytChannelResults.collectAsState()
    val ytLoading by viewModel.ytLoading.collectAsState()
    val ytError by viewModel.ytError.collectAsState()

    YouTubeTabView(
        listState = ytListState,
        offlineMode = offlineMode,
        googleConnected = googleAccount.isConnected,
        library = library,
        feed = ytFeed,
        accountHistory = ytAccountHistory,
        accountWatchLater = ytAccountWatchLater,
        accountLikedVideos = ytAccountLikedVideos,
        accountChannels = ytAccountChannels,
        searchResults = ytSearchResults,
        channelResults = ytChannelResults,
        recentSearches = library.recentYouTubeSearches,
        isLoading = ytLoading,
        errorMessage = ytError,
        onRetrySearch = { viewModel.retryYouTubeSearch() },
        onSearch = { viewModel.searchYouTube(it) },
        onClearSearchHistory = { viewModel.clearSearchHistory("youtube") },
        onFollowInput = { viewModel.followChannelByInput(it) },
        onToggleFollow = { viewModel.toggleFollowChannel(it) },
        onOpenChannel = { viewModel.openYouTubeChannel(it) },
        onOpenChannelFromVideo = { viewModel.openYouTubeChannelFromVideo(it) },
        onToggleQueue = { viewModel.toggleYouTubeQueue(it) },
        onRefreshFeed = {
            if (googleAccount.isConnected) viewModel.syncGoogleAccount()
            else viewModel.refreshYouTubeFeeds()
        },
        onPlayVideo = { viewModel.playYouTubeVideo(it) },
        onRemoveYouTubeHistory = { viewModel.removeYouTubeHistoryItem(it) },
        onClearYouTubeHistory = { viewModel.clearYouTubeHistory() },
        onConnectGoogle = { viewModel.openGoogleLogin() },
        onDisableOffline = { viewModel.toggleOfflineMode() },
        bottomPaddingDp = contentBottomPaddingDp,
    )
}

@Composable
private fun OtakuTabRoute(
    viewModel: KairoViewModel,
    animeGridState: LazyGridState,
    mangaGridState: LazyGridState,
    contentBottomPaddingDp: Int,
) {
    val library by viewModel.store.library.collectAsState()
    val settings by viewModel.store.settings.collectAsState()
    val offlineMode by viewModel.offlineManager.offlineMode.collectAsState()
    val animeCatalog by viewModel.animeCatalog.collectAsState()
    val animeCategories by viewModel.animeCategories.collectAsState()
    val selectedAnimeCategory by viewModel.selectedAnimeCategoryId.collectAsState()
    val animeLoading by viewModel.animeLoading.collectAsState()
    val animeError by viewModel.animeError.collectAsState()
    val mangaCatalog by viewModel.mangaCatalog.collectAsState()
    val mangaFilter by viewModel.mangaFilter.collectAsState()
    val mangaLoading by viewModel.mangaLoading.collectAsState()
    val mangaError by viewModel.mangaError.collectAsState()
    val mangaSourceNotice by viewModel.mangaSourceNotice.collectAsState()

    OtakuHubTabView(
        animeGridState = animeGridState,
        mangaGridState = mangaGridState,
        offlineMode = offlineMode,
        settings = settings,
        library = library,
        animes = animeCatalog,
        animeCategories = animeCategories,
        selectedAnimeCategoryId = selectedAnimeCategory,
        animeLoading = animeLoading,
        animeError = animeError,
        onRetryAnimes = { viewModel.retryAnimes() },
        mangas = mangaCatalog,
        mangaFilter = mangaFilter,
        mangaLoading = mangaLoading,
        mangaError = mangaError,
        mangaSourceNotice = mangaSourceNotice,
        onRetryMangas = { viewModel.retryMangas() },
        onSelectAudioPref = { viewModel.setAnimeAudioPref(it) },
        onSelectAnimeCategory = { viewModel.loadAnimeCatalog(it, resetCategory = it == null, fromUser = true) },
        onSearchAnimes = { viewModel.searchAnimes(it) },
        onOpenAnime = { viewModel.openAnimeDetail(it) },
        onMangaFilterChange = { viewModel.loadMangaCatalog(it) },
        onSearchMangas = { viewModel.searchMangas(it) },
        onOpenManga = { viewModel.openMangaDetail(it) },
        onOpenDownloadedChapter = { dl -> viewModel.openOfflineMangaDetail(dl) },
        onOpenDownloadedAnime = { ep -> viewModel.openOfflineAnimeDetail(ep) },
        onDeleteDownloadedChapter = { id -> viewModel.offlineManager.deleteMangaChapter(id) },
        onDeleteDownloadedAnime = { id -> viewModel.offlineManager.deleteAnimeEpisode(id) },
        onRecoverAnimeCover = { viewModel.recoverAnimeCover(it) },
        onToggleFavoriteAnime = { viewModel.toggleFavoriteAnime(it) },
        onToggleFavoriteManga = { viewModel.toggleFavoriteManga(it) },
        onDisableOffline = { viewModel.toggleOfflineMode() },
        bottomPaddingDp = contentBottomPaddingDp,
    )
}

@Composable
private fun CineTabRoute(
    viewModel: KairoViewModel,
    cineGridState: LazyGridState,
    contentBottomPaddingDp: Int,
) {
    val library by viewModel.store.library.collectAsState()
    val offlineMode by viewModel.offlineManager.offlineMode.collectAsState()
    val cineCatalog by viewModel.cineCatalog.collectAsState()
    val cineCategories = viewModel.cineCategories
    val selectedCineCategory by viewModel.selectedCineCategoryId.collectAsState()
    val cineLoading by viewModel.cineLoading.collectAsState()
    val cineError by viewModel.cineError.collectAsState()
    val favoriteIds = remember(library.favorites) {
        library.favorites.map { it.id }.toSet()
    }

    CineTabView(
        gridState = cineGridState,
        offlineMode = offlineMode,
        items = cineCatalog,
        downloadedCine = library.downloadedCine,
        categories = cineCategories,
        selectedCategoryId = selectedCineCategory,
        isLoading = cineLoading,
        errorMessage = cineError,
        onRetry = { viewModel.retryCine() },
        onSelectCategory = { viewModel.loadCineCatalog(it, fromUser = true) },
        onSearch = { viewModel.searchCine(it) },
        onOpenItem = { viewModel.openCineDetail(it) },
        onOpenDownloadedCine = { ep -> viewModel.openOfflineCineDetail(ep) },
        onDeleteDownloadedCine = { id -> viewModel.offlineManager.deleteCineEpisode(id) },
        favoriteIds = favoriteIds,
        onToggleFavorite = { viewModel.toggleFavoriteCine(it) },
        onDisableOffline = { viewModel.toggleOfflineMode() },
        bottomPaddingDp = contentBottomPaddingDp,
    )
}

@Composable
private fun MusicTabRoute(
    viewModel: KairoViewModel,
    musicListState: LazyListState,
    contentBottomPaddingDp: Int,
) {
    val library by viewModel.store.library.collectAsState()
    val googleAccount by viewModel.googleAuth.state.collectAsState()
    val offlineMode by viewModel.offlineManager.offlineMode.collectAsState()
    val audioDownloadingIds by viewModel.offlineManager.audioDownloadingIds.collectAsState()
    val audioState by viewModel.mediaManager.state.collectAsState()
    val musicSearchFilter by viewModel.musicSearchFilter.collectAsState()
    val musicSearchResults by viewModel.musicSearchResults.collectAsState()
    val musicArtistResults by viewModel.musicArtistResults.collectAsState()
    val musicAlbumResults by viewModel.musicAlbumResults.collectAsState()
    val musicCloudPlaylists by viewModel.musicCloudPlaylists.collectAsState()
    val musicAccountLikedTracks by viewModel.musicAccountLikedTracks.collectAsState()
    val musicLoading by viewModel.musicLoading.collectAsState()
    val musicImportingPlaylist by viewModel.musicImportingPlaylist.collectAsState()
    val podcastEpisodes by viewModel.podcastEpisodes.collectAsState()
    val podcastShows by viewModel.podcastShows.collectAsState()
    val podcastSearchShows by viewModel.podcastSearchShows.collectAsState()
    val podcastSearchEpisodes by viewModel.podcastSearchEpisodes.collectAsState()
    val podcastLoading by viewModel.podcastLoading.collectAsState()

    MusicHubTabView(
        listState = musicListState,
        offlineMode = offlineMode,
        googleConnected = googleAccount.isConnected,
        library = library,
        cloudPlaylists = musicCloudPlaylists,
        accountLikedTracks = musicAccountLikedTracks,
        searchResults = musicSearchResults,
        artistResults = musicArtistResults,
        albumResults = musicAlbumResults,
        searchFilter = musicSearchFilter,
        recentSearches = library.recentMusicSearches,
        audioState = audioState,
        downloadingIds = audioDownloadingIds,
        isLoading = musicLoading,
        isImportingPlaylist = musicImportingPlaylist,
        podcastEpisodes = podcastEpisodes,
        podcastShows = podcastShows,
        podcastSearchShows = podcastSearchShows,
        podcastSearchEpisodes = podcastSearchEpisodes,
        podcastLoading = podcastLoading,
        onSearch = { viewModel.searchMusic(it) },
        onSelectSearchFilter = { f, q -> viewModel.setMusicSearchFilter(f, q) },
        onClearSearchHistory = { viewModel.clearSearchHistory("music") },
        onOpenArtist = { a -> viewModel.openMusicArtist(a.browseId, a.name, a.thumbnailUrl) },
        onOpenArtistByTrack = { tr ->
            viewModel.openMusicArtist(tr.artistBrowseId ?: tr.artist, tr.artist, tr.artworkUrl)
        },
        onOpenAlbum = { alb -> viewModel.openMusicAlbum(alb) },
        onPlayNextTrack = { viewModel.playNextMusicTrack(it) },
        onEnqueueTrack = { viewModel.enqueueMusicTrack(it) },
        onLoadPodcasts = { viewModel.loadPodcastHome() },
        onSearchPodcasts = { viewModel.searchPodcasts(it) },
        onOpenPodcastShow = { viewModel.openPodcastShow(it) },
        onPlayPodcastEpisodes = { eps, idx -> viewModel.playPodcastEpisodes(eps, idx) },
        onPlayTracks = { list, idx, shuf -> viewModel.playMusicTracks(list, idx, shuf) },
        onOpenCollection = { viewModel.openMusicCollection(it) },
        onQuickPlayCollection = { viewModel.quickPlayMusicCollection(it) },
        onToggleLike = { viewModel.toggleLikeTrack(it) },
        onDownloadTrack = { viewModel.downloadMusicTrack(it) },
        onDeleteOfflineTrack = { viewModel.offlineManager.deleteAudioTrack(it) },
        onCreateLocalPlaylist = { viewModel.store.createPlaylist(it) },
        onImportPlaylistUrl = { name, url -> viewModel.importMusicPlaylistFromUrl(name, url) },
        onAddToPlaylist = { plId, tr -> viewModel.addMusicTrackToPlaylist(plId, tr) },
        onConnectGoogle = { viewModel.openGoogleLogin() },
        bottomPaddingDp = contentBottomPaddingDp,
    )
}

@Composable
private fun MusicArtistLayer(
    viewModel: KairoViewModel,
    lowPower: Boolean,
    likedTrackIds: Set<String>,
    downloadedAudioIds: Set<String>,
) {
    val audioDownloadingIds by viewModel.offlineManager.audioDownloadingIds.collectAsState()
    val audioState by viewModel.mediaManager.state.collectAsState()
    val selectedMusicArtist by viewModel.selectedMusicArtist.collectAsState()
    val musicArtistLoading by viewModel.musicArtistLoading.collectAsState()

    KairoFadeModelOverlay(model = selectedMusicArtist, lowPower = lowPower) { artist ->
        MusicArtistDetailOverlay(
            artist = artist,
            isLoading = musicArtistLoading,
            audioState = audioState,
            likedIds = likedTrackIds,
            downloadedIds = downloadedAudioIds,
            downloadingIds = audioDownloadingIds,
            onPlayTracks = { tracks, idx, shuf -> viewModel.playMusicTracks(tracks, idx, shuf) },
            onPlayNextTrack = { viewModel.playNextMusicTrack(it) },
            onEnqueueTrack = { viewModel.enqueueMusicTrack(it) },
            onOpenAlbum = { viewModel.openMusicAlbum(it) },
            onToggleLike = { viewModel.toggleLikeTrack(it) },
            onDownloadTrack = { viewModel.downloadMusicTrack(it) },
            onDeleteOfflineTrack = { viewModel.offlineManager.deleteAudioTrack(it) },
            onOpenMusicPlayer = { viewModel.openMusicPlayer() },
            onToggleMiniPlay = { viewModel.mediaManager.toggleAudio() },
            onNextMiniTrack = { viewModel.mediaManager.nextTrack() },
            onClose = { viewModel.closeMusicArtist() },
            progressFlow = viewModel.mediaManager.progress,
        )
    }
}

@Composable
private fun YouTubeChannelLayer(
    viewModel: KairoViewModel,
    lowPower: Boolean,
) {
    val library by viewModel.store.library.collectAsState()
    val selectedYouTubeChannel by viewModel.selectedYouTubeChannel.collectAsState()
    val ytChannelLoading by viewModel.ytChannelLoading.collectAsState()
    val youtubeQueueIds = remember(library.youtubeQueue) {
        library.youtubeQueue.map { it.videoId }.toSet()
    }

    KairoFadeModelOverlay(model = selectedYouTubeChannel, lowPower = lowPower) { detail ->
        val followed = library.followedChannels.any { it.channelId == detail.channel.channelId }
        YouTubeChannelDetailOverlay(
            detail = detail,
            isLoading = ytChannelLoading,
            isFollowed = followed,
            queueVideoIds = youtubeQueueIds,
            onToggleFollow = { viewModel.toggleFollowChannel(detail.channel) },
            onPlayVideo = { viewModel.playYouTubeVideo(it) },
            onToggleQueue = { viewModel.toggleYouTubeQueue(it) },
            onClose = { viewModel.closeYouTubeChannel() },
        )
    }
}

@Composable
private fun MusicCollectionLayer(
    viewModel: KairoViewModel,
    lowPower: Boolean,
    likedTrackIds: Set<String>,
    downloadedAudioIds: Set<String>,
) {
    val audioDownloadingIds by viewModel.offlineManager.audioDownloadingIds.collectAsState()
    val audioState by viewModel.mediaManager.state.collectAsState()
    val activeMusicCollection by viewModel.activeMusicCollection.collectAsState()
    val musicCollectionLoading by viewModel.musicCollectionLoading.collectAsState()

    KairoFadeModelOverlay(model = activeMusicCollection, lowPower = lowPower) { col ->
        MusicPlaylistDetailOverlay(
            collection = col,
            isLoading = musicCollectionLoading,
            audioState = audioState,
            likedIds = likedTrackIds,
            downloadedIds = downloadedAudioIds,
            downloadingIds = audioDownloadingIds,
            onPlayTracks = { tracks, idx, shuf -> viewModel.playMusicTracks(tracks, idx, shuf) },
            onToggleLike = { viewModel.toggleLikeTrack(it) },
            onDownloadTrack = { viewModel.downloadMusicTrack(it) },
            onDeleteOfflineTrack = { viewModel.offlineManager.deleteAudioTrack(it) },
            onDownloadAllOffline = { tracks -> viewModel.downloadPlaylistOffline(tracks) },
            onDeleteLocalPlaylist = if (col.localPlaylistId != null) {
                { id -> viewModel.store.deletePlaylist(id) }
            } else null,
            onPlayNextTrack = { viewModel.playNextMusicTrack(it) },
            onEnqueueTrack = { viewModel.enqueueMusicTrack(it) },
            onOpenArtistByTrack = { tr ->
                viewModel.closeMusicCollection()
                viewModel.openMusicArtist(tr.artistBrowseId ?: tr.artist, tr.artist, tr.artworkUrl)
            },
            onOpenMusicPlayer = { viewModel.openMusicPlayer() },
            onToggleMiniPlay = { viewModel.mediaManager.toggleAudio() },
            onNextMiniTrack = { viewModel.mediaManager.nextTrack() },
            onClose = { viewModel.closeMusicCollection() },
            progressFlow = viewModel.mediaManager.progress,
        )
    }
}

@Composable
private fun OmniSearchLayer(
    viewModel: KairoViewModel,
    lowPower: Boolean,
    downloadedAudioIds: Set<String>,
) {
    val activeTab by viewModel.activeTab.collectAsState()
    val library by viewModel.store.library.collectAsState()
    val offlineMode by viewModel.offlineManager.offlineMode.collectAsState()
    val audioState by viewModel.mediaManager.state.collectAsState()
    val omniSearchOpen by viewModel.omniSearchOpen.collectAsState()
    val omniResults by viewModel.omniResults.collectAsState()

    KairoFadeOverlay(visible = omniSearchOpen, lowPower = lowPower) {
        OmniSearchOverlay(
            state = omniResults,
            activeTab = activeTab,
            offlineMode = offlineMode,
            currentTrackId = audioState.currentTrack?.id,
            downloadedAudioIds = downloadedAudioIds,
            recentSearches = library.recentOmniSearches,
            onQueryChange = { viewModel.runOmniSearch(it) },
            onRetry = { viewModel.runOmniSearch(it) },
            onRecordHistory = { viewModel.recordSearchHistory("omni", it) },
            onClearHistory = { viewModel.clearSearchHistory("omni") },
            onResumeContinue = { viewModel.resumeContinueItem(it) },
            onOpenFavorite = { viewModel.openFavoriteItem(it) },
            onOpenDownloadedManga = { dl ->
                val ch = MangaChapter(
                    id = dl.chapterId,
                    number = dl.chapterNumber,
                    lang = dl.lang,
                    pagesCount = dl.pageCount,
                )
                viewModel.openMangaReader(dl.mangaId, dl.mangaTitle, dl.mangaCoverUrl, ch, listOf(ch))
            },
            onPlayTrack = { tracks, idx -> viewModel.mediaManager.playTracks(tracks, idx) },
            onPlayVideo = { viewModel.playYouTubeVideo(it) },
            onOpenAnime = { viewModel.openAnimeDetail(it) },
            onRecoverAnimeCover = { viewModel.recoverAnimeCover(it) },
            onOpenCine = { viewModel.openCineDetail(it) },
            onOpenManga = { viewModel.openMangaDetail(it) },
            onClose = { viewModel.closeOmniSearch() },
        )
    }
}

@Composable
private fun PodcastShowLayer(
    viewModel: KairoViewModel,
    lowPower: Boolean,
    likedTrackIds: Set<String>,
    downloadedAudioIds: Set<String>,
) {
    val library by viewModel.store.library.collectAsState()
    val audioDownloadingIds by viewModel.offlineManager.audioDownloadingIds.collectAsState()
    val audioState by viewModel.mediaManager.state.collectAsState()
    val selectedPodcastShow by viewModel.selectedPodcastShow.collectAsState()
    val podcastDetailLoading by viewModel.podcastDetailLoading.collectAsState()

    KairoFadeModelOverlay(model = selectedPodcastShow, lowPower = lowPower) { (show, episodes) ->
        PodcastShowDetailOverlay(
            show = show,
            episodes = episodes,
            isLoading = podcastDetailLoading,
            isSubscribed = library.subscribedPodcasts.any { it.browseId == show.browseId },
            audioState = audioState,
            likedIds = likedTrackIds,
            downloadedIds = downloadedAudioIds,
            downloadingIds = audioDownloadingIds,
            podcastProgress = library.podcastProgress,
            onToggleSubscribe = { viewModel.toggleSubscribePodcast(show) },
            onPlayEpisodes = { eps, idx -> viewModel.playPodcastEpisodes(eps, idx) },
            onToggleLike = { viewModel.store.saveOrLikeTrack(it, toggleLike = true) },
            onDownloadTrack = { viewModel.offlineManager.downloadAudioTrack(it) },
            onDeleteOfflineTrack = { viewModel.offlineManager.deleteAudioTrack(it) },
            onClose = { viewModel.closePodcastShow() },
        )
    }
}

@Composable
private fun AnimeDetailLayer(
    viewModel: KairoViewModel,
    lowPower: Boolean,
    tapOrigin: State<TransformOrigin>,
) {
    val library by viewModel.store.library.collectAsState()
    val animeDownloadProgress by viewModel.offlineManager.animeDownloadingProgress.collectAsState()
    val selectedAnime by viewModel.selectedAnime.collectAsState()
    val animeDetailLoading by viewModel.animeDetailLoading.collectAsState()
    val animeDetailError by viewModel.animeDetailError.collectAsState()
    val downloadedAnimeEpIds = remember(library.downloadedAnimes) {
        library.downloadedAnimes.map { it.episodeId }.toSet()
    }

    KairoFadeModelOverlay(model = selectedAnime, lowPower = lowPower, origin = tapOrigin.value) { detail ->
        AnimeDetailOverlay(
            detail = detail,
            isLoading = animeDetailLoading,
            errorMessage = animeDetailError,
            isFavorite = library.favorites.any { it.id == detail.anime.id },
            downloadedEpisodeIds = downloadedAnimeEpIds,
            downloadProgress = animeDownloadProgress,
            onRetry = { viewModel.retryAnimeDetail() },
            onToggleFavorite = { viewModel.toggleFavoriteAnime(detail.anime) },
            onSelectSeason = { season -> viewModel.selectAnimeSeason(season) },
            onPlayEpisode = { ep -> viewModel.playAnimeEpisode(detail.anime, ep, detail.episodes) },
            onDownloadEpisode = { ep -> viewModel.offlineManager.downloadAnimeEpisode(detail.anime, ep) },
            onDeleteOfflineEpisode = { epId -> viewModel.deleteOfflineAnimeEpisode(epId) },
            onOpenRec = { rec -> viewModel.openAnimeDetail(rec) },
            onClose = { viewModel.closeAnimeDetail() },
        )
    }
}

@Composable
private fun CineDetailLayer(
    viewModel: KairoViewModel,
    lowPower: Boolean,
    tapOrigin: State<TransformOrigin>,
) {
    val library by viewModel.store.library.collectAsState()
    val cineDownloadProgress by viewModel.offlineManager.cineDownloadingProgress.collectAsState()
    val selectedCine by viewModel.selectedCine.collectAsState()
    val cineDetailLoading by viewModel.cineDetailLoading.collectAsState()
    val cineDetailError by viewModel.cineDetailError.collectAsState()
    val downloadedCineEpIds = remember(library.downloadedCine) {
        library.downloadedCine.map { it.episodeId }.toSet()
    }

    KairoFadeModelOverlay(model = selectedCine, lowPower = lowPower, origin = tapOrigin.value) { detail ->
        CineDetailOverlay(
            detail = detail,
            isLoading = cineDetailLoading,
            errorMessage = cineDetailError,
            isFavorite = library.favorites.any { it.id == detail.item.id },
            onRetry = { viewModel.retryCineDetail() },
            onToggleFavorite = { viewModel.toggleFavoriteCine(detail.item) },
            onPlayEpisode = { ep -> viewModel.playCineEpisode(detail.item, ep, detail.episodes) },
            downloadedEpisodeIds = downloadedCineEpIds,
            downloadingProgress = cineDownloadProgress,
            onDownloadEpisode = { ep -> viewModel.offlineManager.downloadCineEpisode(detail.item, ep) },
            onDeleteDownloadedEpisode = { epId -> viewModel.deleteOfflineCineEpisode(epId) },
            onOpenRec = { rec -> viewModel.openCineDetail(rec) },
            onClose = { viewModel.closeCineDetail() },
        )
    }
}

@Composable
private fun MangaDetailLayer(
    viewModel: KairoViewModel,
    lowPower: Boolean,
    tapOrigin: State<TransformOrigin>,
) {
    val library by viewModel.store.library.collectAsState()
    val mangaProgress by viewModel.offlineManager.mangaProgress.collectAsState()
    val selectedManga by viewModel.selectedManga.collectAsState()
    val mangaDetailLoading by viewModel.mangaDetailLoading.collectAsState()
    val mangaDetailError by viewModel.mangaDetailError.collectAsState()
    val downloadedMangaIds = remember(library.downloadedChapters) {
        library.downloadedChapters.map { it.chapterId }.toSet()
    }

    KairoFadeModelOverlay(model = selectedManga, lowPower = lowPower, origin = tapOrigin.value) { detail ->
        MangaDetailOverlay(
            detail = detail,
            isLoading = mangaDetailLoading,
            errorMessage = mangaDetailError,
            isFavorite = library.favorites.any { it.id == detail.manga.id },
            downloadedChapterIds = downloadedMangaIds,
            downloadProgress = mangaProgress,
            onRetry = { viewModel.retryMangaDetail() },
            onToggleFavorite = { viewModel.toggleFavoriteManga(detail.manga) },
            onSwitchLang = { lang -> viewModel.switchMangaLanguage(lang) },
            onSwitchSource = { source -> viewModel.switchMangaSource(source) },
            onOpenChapter = { ch, asc ->
                val savedProg = viewModel.store.getMangaProgress(detail.manga.id)
                val startPage = if (savedProg?.mangaChapterId == ch.id) savedProg.mangaPageIndex else 0
                viewModel.openMangaReader(detail.manga.id, detail.manga.title, detail.manga.coverUrl, ch, asc, startPage)
            },
            onDownloadChapter = { ch ->
                viewModel.offlineManager.downloadMangaChapter(detail.manga.id, detail.manga.title, detail.manga.coverUrl, ch, detail.manga)
            },
            onDownloadNext5 = { asc ->
                val savedId = viewModel.store.getMangaProgress(detail.manga.id)?.mangaChapterId
                val idxAfterRead = savedId?.let { id -> asc.indexOfFirst { it.id == id } }?.takeIf { it >= 0 }?.plus(1)
                val firstUnreadIdx = asc.indexOfFirst { !downloadedMangaIds.contains(it.id) }.coerceAtLeast(0)
                val startIdx = idxAfterRead ?: firstUnreadIdx
                viewModel.offlineManager.downloadNextChapters(detail.manga.id, detail.manga.title, detail.manga.coverUrl, asc, startIdx, 5, detail.manga)
            },
            onDeleteChapter = { id -> viewModel.deleteOfflineMangaChapters(listOf(id)) },
            onDeleteMangaOfflineChapters = { ids -> viewModel.deleteOfflineMangaChapters(ids) },
            onOpenRec = { rec -> viewModel.openMangaDetail(rec) },
            onClose = { viewModel.closeMangaDetail() },
        )
    }
}

@Composable
private fun SettingsLayer(
    viewModel: KairoViewModel,
    lowPower: Boolean,
    isLowEndDevice: Boolean,
) {
    val library by viewModel.store.library.collectAsState()
    val settings by viewModel.store.settings.collectAsState()
    val googleAccount by viewModel.googleAuth.state.collectAsState()
    val tomatoAccount by viewModel.tomatoAuth.state.collectAsState()
    val storageStats by viewModel.offlineManager.storageStats.collectAsState()
    val appUpdateState by viewModel.appUpdateManager.state.collectAsState()
    val releaseCheckStatus by viewModel.releaseCheckStatus.collectAsState()
    val context = LocalContext.current
    val settingsOpen by viewModel.settingsOpen.collectAsState()
    val tomatoAuthBusy by viewModel.tomatoAuthBusy.collectAsState()
    val hifiTestResult by viewModel.hifiTestResult.collectAsState()
    val hifiTesting by viewModel.hifiTesting.collectAsState()
    val sourceHealth by viewModel.sourceHealth.collectAsState()
    val sourceHealthRunning by viewModel.sourceHealthRunning.collectAsState()

    val notifPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        viewModel.setNotifyNewReleases(granted)
        if (granted) viewModel.checkFavoriteReleases(manual = true)
    }

    val exportBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri != null) {
            runCatching {
                val json = viewModel.exportLibraryBackupJson()
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(json.toByteArray(Charsets.UTF_8))
                }
            }.onSuccess {
                viewModel.showToast("Backup exportado com sucesso")
            }.onFailure {
                viewModel.showToast("Falha ao salvar backup")
            }
        }
    }

    val importBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.openInputStream(uri)?.use { inp ->
                    inp.bufferedReader(Charsets.UTF_8).readText()
                }
            }.getOrNull()?.let { raw ->
                viewModel.importLibraryBackupJson(raw)
            } ?: viewModel.showToast("Não foi possível ler o arquivo")
        }
    }

    KairoFadeOverlay(visible = settingsOpen, lowPower = lowPower) {
        SettingsOverlay(
            settings = settings,
            googleAccount = googleAccount,
            tomatoAccount = tomatoAccount,
            tomatoAuthBusy = tomatoAuthBusy,
            tidalAuth = viewModel.tidalAuth,
            appUpdate = appUpdateState,
            releaseCheckStatus = releaseCheckStatus,
            hifiTestResult = hifiTestResult,
            hifiTesting = hifiTesting,
            sourceHealth = sourceHealth,
            sourceHealthRunning = sourceHealthRunning,
            onCheckSourceHealth = { viewModel.checkSourceHealth() },
            library = library,
            storageStats = storageStats,
            onConnectGoogle = { viewModel.openGoogleLogin() },
            onSyncGoogle = { viewModel.syncGoogleAccount() },
            onDisconnectGoogle = { viewModel.disconnectGoogle() },
            onConnectTomato = { viewModel.openTomatoLogin() },
            onTestTomato = { viewModel.testTomatoConnection() },
            onDisconnectTomato = { viewModel.disconnectTomato() },
            onCheckAppUpdate = { viewModel.appUpdateManager.checkForUpdates(silent = false) },
            onDownloadAndInstallUpdate = { viewModel.appUpdateManager.downloadAndInstall() },
            onInstallDownloadedUpdate = { viewModel.appUpdateManager.installDownloadedApk() },
            onSetAudioQuality = { viewModel.setAudioQuality(it) },
            onSetHifiWifiOnly = { viewModel.setHifiWifiOnly(it) },
            onSetJiosaavn320Enabled = { viewModel.setJiosaavn320Enabled(it) },
            onSetMusicEndpoint = { viewModel.setMusicEndpoint(it) },
            onTestHifiConnection = { viewModel.testHifiConnection(it) },
            onSetNormalizeAudio = { viewModel.setNormalizeAudio(it) },
            onSetSoftAudioFade = { viewModel.setSoftAudioFade(it) },
            onSetCachePreset = { viewModel.setCachePreset(it) },
            onSetAutoSmartCacheClean = { viewModel.setAutoSmartCacheClean(it) },
            onSetSmartPrefetchEnabled = { viewModel.setSmartPrefetchEnabled(it) },
            onSetVideoDownloadsWifiOnly = { viewModel.setVideoDownloadsWifiOnly(it) },
            onOptimizeCache = { viewModel.optimizeCacheNow() },
            onSetVideoDataSaver = { viewModel.setVideoDataSaver(it) },
            onSetAutoSkipIntro = { viewModel.setAutoSkipIntro(it) },
            onSetShowCastButton = { viewModel.setShowCastButton(it) },
            onSetAnimeAudioPref = { viewModel.setAnimeAudioPref(it) },
            onSetNotifyNewReleases = { enabled ->
                if (enabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                ) {
                    notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    viewModel.setNotifyNewReleases(enabled)
                }
            },
            onCheckFavoriteReleases = { viewModel.checkFavoriteReleases(manual = true) },
            onSetUseDoh = { viewModel.setUseDoh(it) },
            onSetPreferIpv4 = { viewModel.setPreferIpv4(it) },
            onSetRedeCanaisEndpoint = { viewModel.setRedeCanaisEndpoint(it) },
            onSetAccent = { viewModel.setAccent(it) },
            onSetReadingMode = { viewModel.setMangaReadingMode(it) },
            onClearCache = { viewModel.clearHttpAndImageCaches() },
            onClearDownloads = { viewModel.offlineManager.clearAllDownloads() },
            onClearMangaDownloads = { viewModel.offlineManager.clearMangaDownloads() },
            onClearAudioDownloads = { viewModel.offlineManager.clearAudioDownloads() },
            onClearAnimeDownloads = { viewModel.offlineManager.clearAnimeDownloads() },
            onClearCineDownloads = { viewModel.offlineManager.clearCineDownloads() },
            onDeleteChapter = { id -> viewModel.offlineManager.deleteMangaChapter(id) },
            onDeleteAnimeEpisode = { id -> viewModel.offlineManager.deleteAnimeEpisode(id) },
            onDeleteCineEpisode = { id -> viewModel.offlineManager.deleteCineEpisode(id) },
            onClose = { viewModel.closeSettings() },
            isLowEndDevice = isLowEndDevice,
            onSetLowPowerMode = { viewModel.setLowPowerMode(it) },
            onShowToast = { viewModel.showToast(it) },
            onExportLibraryBackup = {
                exportBackupLauncher.launch("kairo-backup-v${BuildConfig.VERSION_NAME}.json")
            },
            onImportLibraryBackup = {
                importBackupLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
            },
        )
    }
}

@Composable
private fun TomatoLoginLayer(
    viewModel: KairoViewModel,
    lowPower: Boolean,
) {
    val tomatoLoginOpen by viewModel.tomatoLoginOpen.collectAsState()
    val tomatoAuthBusy by viewModel.tomatoAuthBusy.collectAsState()
    val tomatoAuthMessage by viewModel.tomatoAuthMessage.collectAsState()

    KairoFadeOverlay(visible = tomatoLoginOpen, lowPower = lowPower) {
        TomatoLoginOverlay(
            isBusy = tomatoAuthBusy,
            statusMessage = tomatoAuthMessage,
            onSubmitV3Login = { email, pass, cap -> viewModel.submitTomatoV3Login(email, pass, cap) },
            onSubmitManualToken = { tok -> viewModel.submitTomatoManualToken(tok) },
            onClose = { viewModel.closeTomatoLogin() },
        )
    }
}

@Composable
private fun FullPlayerLayer(
    viewModel: KairoViewModel,
    lowPower: Boolean,
    fullPlayerVisible: Boolean,
    likedTrackIds: Set<String>,
    downloadedAudioIds: Set<String>,
) {
    val settings by viewModel.store.settings.collectAsState()
    val audioDownloadingIds by viewModel.offlineManager.audioDownloadingIds.collectAsState()
    val audioState by viewModel.mediaManager.state.collectAsState()

    KairoSheetOverlay(visible = fullPlayerVisible, lowPower = lowPower) {
        FullMusicPlayerOverlay(
            audio = audioState,
            accentChoice = settings.accent,
            likedTrackIds = likedTrackIds,
            downloadedTrackIds = downloadedAudioIds,
            downloadingTrackIds = audioDownloadingIds,
            onTogglePlay = { viewModel.mediaManager.toggleAudio() },
            onPrev = { viewModel.mediaManager.prevTrack() },
            onNext = { viewModel.mediaManager.nextTrack() },
            onSeek = { viewModel.mediaManager.seekTo(it) },
            onToggleShuffle = { viewModel.mediaManager.toggleShuffle() },
            onCycleRepeat = { viewModel.mediaManager.cycleRepeatMode() },
            onCycleSleepTimer = { viewModel.mediaManager.cycleSleepTimer() },
            onCycleSpeed = { viewModel.mediaManager.cyclePlaybackSpeed() },
            onSeekRelative = { viewModel.mediaManager.seekRelative(it) },
            onSelectQueueIndex = { viewModel.mediaManager.playQueueIndex(it) },
            onRemoveQueueIndex = { viewModel.mediaManager.removeQueueIndex(it) },
            onSaveQueueAsPlaylist = { viewModel.saveCurrentQueueAsPlaylist() },
            onOpenArtist = { tr ->
                viewModel.closeMusicPlayer()
                viewModel.openMusicArtist(tr.artistBrowseId ?: tr.artist, tr.artist, tr.artworkUrl)
            },
            onToggleLike = { viewModel.toggleLikeTrack(it) },
            onDownloadTrack = { viewModel.downloadMusicTrack(it) },
            onDeleteOfflineTrack = { viewModel.offlineManager.deleteAudioTrack(it) },
            onCollapse = { viewModel.closeMusicPlayer() },
            progressFlow = viewModel.mediaManager.progress,
            onReturnToVideo = { viewModel.restoreBackgroundVideoToForeground() },
        )
    }
}

@Composable
private fun MangaReaderLayer(
    viewModel: KairoViewModel,
) {
    val settings by viewModel.store.settings.collectAsState()
    val audioState by viewModel.mediaManager.state.collectAsState()
    val readerSession by viewModel.readerSession.collectAsState()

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
}

@Composable
private fun VideoPlayerLayer(
    viewModel: KairoViewModel,
    isInPipMode: Boolean,
    onEnterPip: () -> Unit,
) {
    val settings by viewModel.store.settings.collectAsState()
    val audioState by viewModel.mediaManager.state.collectAsState()
    val videoSession by viewModel.videoSession.collectAsState()

    videoSession?.let { session ->
        VideoPlayerOverlay(
            session = session,
            httpClient = viewModel.httpClient,
            isInPipMode = isInPipMode,
            externalAudioPlaying = audioState.isPlaying,
            autoSkipIntro = settings.autoSkipIntro,
            showCastButton = settings.showCastButton,
            onToggleMinimize = { minimized -> viewModel.setVideoMinimized(minimized) },
            onAcquireAudioFocus = {
                viewModel.mediaManager.acquireVideoFocus(
                    session.title,
                    when (session.mediaType) {
                        ContinueMediaType.ANIME -> "ANIME"
                        ContinueMediaType.CINE -> "CINE"
                        else -> "YOUTUBE"
                    },
                )
            },
            onEnterPip = onEnterPip,
            onMoveToBackground = { posMs, durMs -> viewModel.moveYouTubeVideoToBackgroundAudio(posMs, durMs) },
            onSelectStream = { viewModel.selectVideoStream(it) },
            onRequestFailover = { viewModel.requestAnimeFailoverStreams() },
            onSaveProgress = { pos, dur, played -> viewModel.saveVideoProgress(pos, dur, played) },
            sessionState = viewModel.videoSession,
            onVerifiedStream = { viewModel.onVerifiedStream(it) },
            onPlayNextEpisode = { nextEp ->
                session.anime?.let { anime ->
                    viewModel.playAnimeEpisode(anime, nextEp, session.animeEpisodesList)
                }
            },
            onPlayNextCineEpisode = { nextEp ->
                session.cineItem?.let { cineItem ->
                    viewModel.playCineEpisode(cineItem, nextEp, session.cineEpisodesList)
                }
            },
            onClose = { viewModel.closeVideoPlayer() },
        )
    }
}

@Composable
private fun BoxScope.ToastLayer(
    viewModel: KairoViewModel,
    isInPipMode: Boolean,
    hasMiniPlayer: Boolean,
) {
    val musicPlayerOpen by viewModel.musicPlayerOpen.collectAsState()
    val toastMessage by viewModel.toastMessage.collectAsState()
    val toastIsError by viewModel.toastIsError.collectAsState()

    AnimatedVisibility(
        visible = !toastMessage.isNullOrBlank() && !isInPipMode,
        enter = fadeIn() + slideInVertically(initialOffsetY = { it / 2 }),
        exit = fadeOut() + slideOutVertically(targetOffsetY = { it / 2 }),
        modifier = Modifier
            .align(Alignment.BottomCenter)
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = if (hasMiniPlayer && !musicPlayerOpen) 136.dp else 72.dp),
    ) {
        KairoToastPill(
            message = toastMessage,
            onDismiss = { viewModel.dismissToast() },
            isError = toastIsError,
        )
    }
}

@Composable
private fun KairoFadeOverlay(
    visible: Boolean,
    lowPower: Boolean,
    content: @Composable () -> Unit,
) {
    AnimatedVisibility(
        visible = visible,
        enter = if (lowPower) EnterTransition.None else fadeIn(tween(KairoMotion.ENTER_MS)),
        exit = if (lowPower) ExitTransition.None else fadeOut(tween(KairoMotion.EXIT_MS)),
    ) {
        content()
    }
}

@Composable
private fun <T> KairoFadeModelOverlay(
    model: T?,
    lowPower: Boolean,
    origin: TransformOrigin? = null,
    content: @Composable (T) -> Unit,
) {
    val lastNonNull = remember { mutableStateOf(model) }
    if (model != null) {
        lastNonNull.value = model
    }
    AnimatedVisibility(
        visible = model != null,
        // Com origem, a ficha "cresce" do ponto tocado (a capa); sem origem, só esmaece.
        enter = when {
            lowPower -> EnterTransition.None
            origin == null -> fadeIn(tween(KairoMotion.ENTER_MS))
            else -> fadeIn(tween(KairoMotion.ENTER_MS)) +
                scaleIn(tween(KairoMotion.SHEET_MS), initialScale = 0.86f, transformOrigin = origin)
        },
        exit = if (lowPower) ExitTransition.None else fadeOut(tween(KairoMotion.EXIT_MS)),
    ) {
        lastNonNull.value?.let { content(it) }
    }
}
