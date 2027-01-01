package com.kairo.app.ui

import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.sync.Semaphore
import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.kairo.app.providers.mangaStatusPt
import com.kairo.app.BuildConfig
import com.kairo.app.KairoApplication
import com.kairo.app.core.HttpException
import com.kairo.app.core.KairoDiagnosticLog
import com.kairo.app.core.KairoReleaseMonitor
import com.kairo.app.core.KairoSourceHealth
import com.kairo.app.core.KairoSourceMessages
import com.kairo.app.core.OfflineTabPolicy
import com.kairo.app.core.ReleaseAlertPolicy
import com.kairo.app.core.SourceHealthResult
import com.kairo.app.model.AnimeAudioPref
import com.kairo.app.model.AnimeEpisode
import com.kairo.app.model.AnimeItem
import com.kairo.app.model.AnimeSeason
import com.kairo.app.model.AudioQuality
import com.kairo.app.model.CachePreset
import com.kairo.app.model.CineCategory
import com.kairo.app.model.CineDetailData
import com.kairo.app.model.CineEpisode
import com.kairo.app.model.CineItem
import com.kairo.app.model.ContinueItem
import com.kairo.app.model.ContinueMediaType
import com.kairo.app.model.DownloadedAnimeEpisode
import com.kairo.app.model.DownloadedCineEpisode
import com.kairo.app.model.DownloadedMangaChapter
import com.kairo.app.model.FavoriteItem
import com.kairo.app.model.FollowedChannel
import com.kairo.app.model.HifiDiagnosticResult
import com.kairo.app.model.KairoAccent
import com.kairo.app.model.KairoTab
import com.kairo.app.model.MangaChapter
import com.kairo.app.model.MangaItem
import com.kairo.app.model.MangaReadingMode
import com.kairo.app.model.MusicAlbumSummary
import com.kairo.app.model.MusicArtistDetail
import com.kairo.app.model.MusicArtistSummary
import com.kairo.app.model.MusicSearchFilter
import com.kairo.app.model.MusicTrack
import com.kairo.app.model.PodcastEpisode
import com.kairo.app.model.PodcastShow
import com.kairo.app.model.SkipTimes
import com.kairo.app.model.VideoStreamCandidate
import com.kairo.app.model.YouTubeChannelDetail
import com.kairo.app.model.YouTubeVideo
import com.kairo.app.providers.AnimeCategory
import com.kairo.app.providers.AnimeDetailData
import com.kairo.app.providers.AnimeProvider
import com.kairo.app.providers.CinemetaFallback
import com.kairo.app.providers.CloudMusicPlaylist
import com.kairo.app.providers.MangaDetailData
import com.kairo.app.providers.TomatoParser
import com.kairo.app.providers.MangaFilter
import com.kairo.app.providers.MangaProvider
import com.kairo.app.providers.PlutoTvSource
import com.kairo.app.providers.YouTubeMovieMatcher
import com.kairo.app.providers.RedeCanaisParser
import com.kairo.app.providers.WpMangaHelper
import com.kairo.app.providers.YouTubeParser
import com.kairo.app.providers.YouTubeQualityPolicy
import com.kairo.app.ui.views.MusicCollectionCard
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import java.io.File

/**
 * Ao retomar pela Home o player abre só com o episódio salvo; a lista completa chega depois.
 * O episódio que já está tocando nunca é trocado (trocar o id parava o player e deixava a tela preta).
 */
object ResumeEpisodeList {
    /** Lista nova para o episódio [playing], ou `null` quando ela não o contém. */
    fun <T> merge(
        fetched: List<T>,
        playing: T,
        hasStoredId: Boolean,
        idOf: (T) -> String,
        numberOf: (T) -> Int,
    ): List<T>? {
        if (fetched.any { idOf(it) == idOf(playing) }) return fetched
        // Itens antigos sem id salvo usam um id provisório: aí vale casar pelo número.
        if (hasStoredId || fetched.none { numberOf(it) == numberOf(playing) }) return null
        return fetched.map { if (numberOf(it) == numberOf(playing)) playing else it }
    }
}

data class VideoPlayerSession(
    val mediaType: ContinueMediaType, // ANIME, YOUTUBE or CINE
    val title: String,
    val sourceBadge: String,
    val streams: List<VideoStreamCandidate>,
    val selectedStreamIdx: Int = 0,
    val initialPositionMs: Long = 0L,
    val skipTimes: SkipTimes? = null,
    // Context for saving progress & Next EP
    val anime: AnimeItem? = null,
    val animeEpisode: AnimeEpisode? = null,
    val animeEpisodesList: List<AnimeEpisode> = emptyList(),
    val cineItem: CineItem? = null,
    val cineEpisode: CineEpisode? = null,
    val cineEpisodesList: List<CineEpisode> = emptyList(),
    val ytVideo: YouTubeVideo? = null,
    val isLoading: Boolean = false,
    val isMinimized: Boolean = false,
    val failoverAttempted: Boolean = false,
    val error: String? = null,
    /** Cine: página para o usuário abrir e passar pela verificação do site (última reserva). */
    val verifyPageUrl: String? = null,
)

data class MangaReaderSession(
    val mangaId: String,
    val mangaTitle: String,
    val mangaCoverUrl: String?,
    val chapter: MangaChapter,
    val allChaptersAsc: List<MangaChapter>,
    val onlinePages: List<String> = emptyList(),
    val offlineFiles: List<File> = emptyList(),
    val currentPage: Int = 0,
    val isLoading: Boolean = true,
    val error: String? = null,
)

/**
 * Estado da Busca Global (Omni-Search). Dedicado e NÃO sobrescreve os
 * estados de busca por aba, permitindo consulta paralela sem poluir as abas.
 */
data class OmniSearchState(
    val query: String = "",
    val isLoading: Boolean = false,
    val remoteError: String? = null,
    val continueItems: List<ContinueItem> = emptyList(),
    val favorites: List<FavoriteItem> = emptyList(),
    val savedTracks: List<MusicTrack> = emptyList(),
    val downloadedChapters: List<DownloadedMangaChapter> = emptyList(),
    val youtube: List<YouTubeVideo> = emptyList(),
    val animes: List<AnimeItem> = emptyList(),
    val cine: List<CineItem> = emptyList(),
    val mangas: List<MangaItem> = emptyList(),
    val music: List<MusicTrack> = emptyList(),
)

class KairoViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as KairoApplication
    val store = app.store
    val googleAuth = app.googleAuth
    val tomatoAuth = app.tomatoAuth
    val tidalAuth = app.tidalAuth
    val offlineManager = app.offlineManager
    val mediaManager = app.mediaManager
    val appUpdateManager = app.appUpdateManager
    val httpClient = app.httpClient

    private val _activeTab = MutableStateFlow(KairoTab.HOME)
    val activeTab: StateFlow<KairoTab> = _activeTab.asStateFlow()

    // Overlays
    private val _settingsOpen = MutableStateFlow(false)
    val settingsOpen: StateFlow<Boolean> = _settingsOpen.asStateFlow()

    private val _googleLoginOpen = MutableStateFlow(false)
    val googleLoginOpen: StateFlow<Boolean> = _googleLoginOpen.asStateFlow()

    private val _tomatoLoginOpen = MutableStateFlow(false)
    val tomatoLoginOpen: StateFlow<Boolean> = _tomatoLoginOpen.asStateFlow()
    private val _tomatoAuthBusy = MutableStateFlow(false)
    val tomatoAuthBusy: StateFlow<Boolean> = _tomatoAuthBusy.asStateFlow()
    private val _tomatoAuthMessage = MutableStateFlow<String?>(null)
    val tomatoAuthMessage: StateFlow<String?> = _tomatoAuthMessage.asStateFlow()

    // Omni-Search (Busca Global)
    private val _omniSearchOpen = MutableStateFlow(false)
    val omniSearchOpen: StateFlow<Boolean> = _omniSearchOpen.asStateFlow()

    private val _omniResults = MutableStateFlow(OmniSearchState())
    val omniResults: StateFlow<OmniSearchState> = _omniResults.asStateFlow()

    private val _selectedAnime = MutableStateFlow<AnimeDetailData?>(null)
    val selectedAnime: StateFlow<AnimeDetailData?> = _selectedAnime.asStateFlow()

    private val _animeDetailError = MutableStateFlow<String?>(null)
    val animeDetailError: StateFlow<String?> = _animeDetailError.asStateFlow()

    private val _animeDetailLoading = MutableStateFlow(false)
    val animeDetailLoading: StateFlow<Boolean> = _animeDetailLoading.asStateFlow()

    private val _selectedCine = MutableStateFlow<CineDetailData?>(null)
    val selectedCine: StateFlow<CineDetailData?> = _selectedCine.asStateFlow()
    private val _cineDetailError = MutableStateFlow<String?>(null)
    val cineDetailError: StateFlow<String?> = _cineDetailError.asStateFlow()
    private val _cineDetailLoading = MutableStateFlow(false)
    val cineDetailLoading: StateFlow<Boolean> = _cineDetailLoading.asStateFlow()

    private val _selectedManga = MutableStateFlow<MangaDetailData?>(null)
    val selectedManga: StateFlow<MangaDetailData?> = _selectedManga.asStateFlow()

    private val _mangaDetailError = MutableStateFlow<String?>(null)
    val mangaDetailError: StateFlow<String?> = _mangaDetailError.asStateFlow()

    private val _mangaDetailLoading = MutableStateFlow(false)
    val mangaDetailLoading: StateFlow<Boolean> = _mangaDetailLoading.asStateFlow()

    private val _videoSession = MutableStateFlow<VideoPlayerSession?>(null)
    val videoSession: StateFlow<VideoPlayerSession?> = _videoSession.asStateFlow()

    private val _backgroundVideo = MutableStateFlow<YouTubeVideo?>(null)

    private val _readerSession = MutableStateFlow<MangaReaderSession?>(null)
    val readerSession: StateFlow<MangaReaderSession?> = _readerSession.asStateFlow()

    private val _musicPlayerOpen = MutableStateFlow(false)
    val musicPlayerOpen: StateFlow<Boolean> = _musicPlayerOpen.asStateFlow()

    private val _activeMusicCollection = MutableStateFlow<MusicCollectionCard?>(null)
    val activeMusicCollection: StateFlow<MusicCollectionCard?> = _activeMusicCollection.asStateFlow()

    private val _musicCollectionLoading = MutableStateFlow(false)
    val musicCollectionLoading: StateFlow<Boolean> = _musicCollectionLoading.asStateFlow()

    // Tab Data: YouTube
    private val _ytFeed = MutableStateFlow<List<YouTubeVideo>>(emptyList())
    val ytFeed: StateFlow<List<YouTubeVideo>> = _ytFeed.asStateFlow()
    private val _ytAccountHistory = MutableStateFlow<List<YouTubeVideo>>(emptyList())
    val ytAccountHistory: StateFlow<List<YouTubeVideo>> = _ytAccountHistory.asStateFlow()
    private val _ytAccountWatchLater = MutableStateFlow<List<YouTubeVideo>>(emptyList())
    val ytAccountWatchLater: StateFlow<List<YouTubeVideo>> = _ytAccountWatchLater.asStateFlow()
    private val _ytAccountLikedVideos = MutableStateFlow<List<YouTubeVideo>>(emptyList())
    val ytAccountLikedVideos: StateFlow<List<YouTubeVideo>> = _ytAccountLikedVideos.asStateFlow()
    private val _ytAccountChannels = MutableStateFlow<List<FollowedChannel>>(emptyList())
    val ytAccountChannels: StateFlow<List<FollowedChannel>> = _ytAccountChannels.asStateFlow()
    private val _ytSearchResults = MutableStateFlow<List<YouTubeVideo>>(emptyList())
    val ytSearchResults: StateFlow<List<YouTubeVideo>> = _ytSearchResults.asStateFlow()
    private val _ytChannelResults = MutableStateFlow<List<FollowedChannel>>(emptyList())
    val ytChannelResults: StateFlow<List<FollowedChannel>> = _ytChannelResults.asStateFlow()
    private val _ytLoading = MutableStateFlow(false)
    val ytLoading: StateFlow<Boolean> = _ytLoading.asStateFlow()
    private val _ytError = MutableStateFlow<String?>(null)
    val ytError: StateFlow<String?> = _ytError.asStateFlow()
    private val _selectedYouTubeChannel = MutableStateFlow<YouTubeChannelDetail?>(null)
    val selectedYouTubeChannel: StateFlow<YouTubeChannelDetail?> = _selectedYouTubeChannel.asStateFlow()
    private val _ytChannelLoading = MutableStateFlow(false)
    val ytChannelLoading: StateFlow<Boolean> = _ytChannelLoading.asStateFlow()

    // Tab Data: Animes
    private val _animeCatalog = MutableStateFlow<List<AnimeItem>>(emptyList())
    val animeCatalog: StateFlow<List<AnimeItem>> = _animeCatalog.asStateFlow()
    private val _animeCategories = MutableStateFlow<List<AnimeCategory>>(emptyList())
    val animeCategories: StateFlow<List<AnimeCategory>> = _animeCategories.asStateFlow()
    private val _selectedAnimeCategoryId = MutableStateFlow<String?>(null)
    val selectedAnimeCategoryId: StateFlow<String?> = _selectedAnimeCategoryId.asStateFlow()
    private val _animeLoading = MutableStateFlow(false)
    val animeLoading: StateFlow<Boolean> = _animeLoading.asStateFlow()
    private val _animeError = MutableStateFlow<String?>(null)
    val animeError: StateFlow<String?> = _animeError.asStateFlow()

    // Tab Data: Cine (Filmes & Séries via RedeCanais)
    private val _cineCatalog = MutableStateFlow<List<CineItem>>(emptyList())
    val cineCatalog: StateFlow<List<CineItem>> = _cineCatalog.asStateFlow()
    val cineCategories: List<CineCategory> = RedeCanaisParser.CATEGORIES + PlutoTvSource.CATEGORY
    private val _selectedCineCategoryId = MutableStateFlow("all")
    val selectedCineCategoryId: StateFlow<String> = _selectedCineCategoryId.asStateFlow()
    private val _cineLoading = MutableStateFlow(false)
    val cineLoading: StateFlow<Boolean> = _cineLoading.asStateFlow()
    private val _cineError = MutableStateFlow<String?>(null)
    val cineError: StateFlow<String?> = _cineError.asStateFlow()

    // Tab Data: Mangas
    private val _mangaCatalog = MutableStateFlow<List<MangaItem>>(emptyList())
    val mangaCatalog: StateFlow<List<MangaItem>> = _mangaCatalog.asStateFlow()
    private val _mangaFilter = MutableStateFlow(MangaFilter())
    val mangaFilter: StateFlow<MangaFilter> = _mangaFilter.asStateFlow()
    private val _mangaLoading = MutableStateFlow(false)
    val mangaLoading: StateFlow<Boolean> = _mangaLoading.asStateFlow()
    private val _mangaError = MutableStateFlow<String?>(null)
    val mangaError: StateFlow<String?> = _mangaError.asStateFlow()

    private var lastYtSearchQuery: String = ""
    private var lastAnimeSearchQuery: String = ""
    private var lastCineSearchQuery: String = ""
    private var lastMangaSearchQuery: String = ""
    private var lastAnimeDetailTarget: Pair<AnimeItem, Int?>? = null
    private var lastCineDetailTarget: CineItem? = null
    private var lastMangaDetailTarget: Triple<MangaItem, String, String?>? = null

    // Tab Data: Music
    private val _musicSearchFilter = MutableStateFlow(MusicSearchFilter.ALL)
    val musicSearchFilter: StateFlow<MusicSearchFilter> = _musicSearchFilter.asStateFlow()
    private val _musicSearchResults = MutableStateFlow<List<MusicTrack>>(emptyList())
    val musicSearchResults: StateFlow<List<MusicTrack>> = _musicSearchResults.asStateFlow()
    private val _musicArtistResults = MutableStateFlow<List<MusicArtistSummary>>(emptyList())
    val musicArtistResults: StateFlow<List<MusicArtistSummary>> = _musicArtistResults.asStateFlow()
    private val _musicAlbumResults = MutableStateFlow<List<MusicAlbumSummary>>(emptyList())
    val musicAlbumResults: StateFlow<List<MusicAlbumSummary>> = _musicAlbumResults.asStateFlow()
    private val _selectedMusicArtist = MutableStateFlow<MusicArtistDetail?>(null)
    val selectedMusicArtist: StateFlow<MusicArtistDetail?> = _selectedMusicArtist.asStateFlow()
    private val _musicArtistLoading = MutableStateFlow(false)
    val musicArtistLoading: StateFlow<Boolean> = _musicArtistLoading.asStateFlow()
    private val _musicCloudPlaylists = MutableStateFlow<List<CloudMusicPlaylist>>(emptyList())
    val musicCloudPlaylists: StateFlow<List<CloudMusicPlaylist>> = _musicCloudPlaylists.asStateFlow()
    private val _musicAccountLikedTracks = MutableStateFlow<List<MusicTrack>>(emptyList())
    val musicAccountLikedTracks: StateFlow<List<MusicTrack>> = _musicAccountLikedTracks.asStateFlow()
    private val _musicLoading = MutableStateFlow(false)
    val musicLoading: StateFlow<Boolean> = _musicLoading.asStateFlow()
    private val _musicImportingPlaylist = MutableStateFlow(false)
    val musicImportingPlaylist: StateFlow<Boolean> = _musicImportingPlaylist.asStateFlow()

    // Podcasts (YouTube Music WEB_REMIX)
    private val _podcastEpisodes = MutableStateFlow<List<PodcastEpisode>>(emptyList())
    val podcastEpisodes: StateFlow<List<PodcastEpisode>> = _podcastEpisodes.asStateFlow()
    private val _podcastShows = MutableStateFlow<List<PodcastShow>>(emptyList())
    val podcastShows: StateFlow<List<PodcastShow>> = _podcastShows.asStateFlow()
    private val _podcastSearchShows = MutableStateFlow<List<PodcastShow>>(emptyList())
    val podcastSearchShows: StateFlow<List<PodcastShow>> = _podcastSearchShows.asStateFlow()
    private val _podcastSearchEpisodes = MutableStateFlow<List<PodcastEpisode>>(emptyList())
    val podcastSearchEpisodes: StateFlow<List<PodcastEpisode>> = _podcastSearchEpisodes.asStateFlow()
    private val _podcastLoading = MutableStateFlow(false)
    val podcastLoading: StateFlow<Boolean> = _podcastLoading.asStateFlow()
    private val _selectedPodcastShow = MutableStateFlow<Pair<PodcastShow, List<PodcastEpisode>>?>(null)
    val selectedPodcastShow: StateFlow<Pair<PodcastShow, List<PodcastEpisode>>?> = _selectedPodcastShow.asStateFlow()
    private val _podcastDetailLoading = MutableStateFlow(false)
    val podcastDetailLoading: StateFlow<Boolean> = _podcastDetailLoading.asStateFlow()

    // Offline nav counts
    private val _offlineCounts = MutableStateFlow<Map<KairoTab, Int>>(emptyMap())
    val offlineCounts: StateFlow<Map<KairoTab, Int>> = _offlineCounts.asStateFlow()

    private val _releaseCheckStatus = MutableStateFlow<String?>(null)
    val releaseCheckStatus: StateFlow<String?> = _releaseCheckStatus.asStateFlow()

    private val _hifiTestResult = MutableStateFlow<HifiDiagnosticResult?>(null)
    val hifiTestResult: StateFlow<HifiDiagnosticResult?> = _hifiTestResult.asStateFlow()
    private val _hifiTesting = MutableStateFlow(false)
    val hifiTesting: StateFlow<Boolean> = _hifiTesting.asStateFlow()

    private val sourceHealthChecker by lazy {
        KairoSourceHealth(app.youtubeProvider, app.musicProvider, app.cineProvider, app.mangaProvider, app.animeProvider)
    }
    private val _sourceHealth = MutableStateFlow<List<SourceHealthResult>>(emptyList())
    val sourceHealth: StateFlow<List<SourceHealthResult>> = _sourceHealth.asStateFlow()
    private val _sourceHealthRunning = MutableStateFlow(false)
    val sourceHealthRunning: StateFlow<Boolean> = _sourceHealthRunning.asStateFlow()

    private val _toastMessage = MutableStateFlow<String?>(null)
    val toastMessage: StateFlow<String?> = _toastMessage.asStateFlow()
    private val _toastIsError = MutableStateFlow(false)
    val toastIsError: StateFlow<Boolean> = _toastIsError.asStateFlow()

    private var releaseCheckJob: Job? = null
    private var toastJob: Job? = null
    private var initialWarmupJob: Job? = null

    // Só a resposta do pedido mais recente vale: sem cancelar, uma busca ou detalhe antigo que chega
    // atrasado sobrescreve o novo (ou reabre uma tela que o usuário já fechou).
    private var ytFeedJob: Job? = null
    private var ytSearchJob: Job? = null
    private var googleSyncJob: Job? = null
    private var animeListJob: Job? = null
    private var animeDetailJob: Job? = null
    private var mangaListJob: Job? = null
    private var mangaDetailJob: Job? = null
    private var cineListJob: Job? = null
    private var cineDetailJob: Job? = null
    private var cineEnrichJob: Job? = null
    private var musicSearchJob: Job? = null
    private var wasOfflineMode: Boolean? = null
    private var ytInitialHydrated = false
    private val animeCoverRecoveryAttempted = HashSet<String>()

    fun showToast(message: String, persistent: Boolean = false) {
        val clean = message.trim()
        if (clean.isEmpty()) return
        toastJob?.cancel()
        val looksLikeError = persistent ||
            clean.contains("erro", ignoreCase = true) ||
            clean.contains("falha", ignoreCase = true) ||
            clean.contains("inválido", ignoreCase = true) ||
            clean.contains("não encontrado", ignoreCase = true) ||
            clean.contains("conecte-se", ignoreCase = true)
        _toastIsError.value = looksLikeError
        _toastMessage.value = clean
        if (!looksLikeError) {
            toastJob = viewModelScope.launch {
                delay(2_400L)
                if (_toastMessage.value == clean) {
                    _toastMessage.value = null
                    _toastIsError.value = false
                }
            }
        }
    }

    fun dismissToast() {
        toastJob?.cancel()
        _toastMessage.value = null
        _toastIsError.value = false
    }

    fun recordSearchHistory(scope: String, query: String) {
        store.addSearchHistory(scope, query)
    }

    fun clearSearchHistory(scope: String) {
        store.clearSearchHistory(scope)
        showToast("Histórico de busca limpo")
    }

    init {
        viewModelScope.launch {
            combine(store.library, offlineManager.offlineMode) { lib, isOffline ->
                val counts = OfflineTabPolicy.tabCounts(
                    offlineYoutubeCount = 0,
                    offlineAnimeCount = lib.downloadedAnimes.map { it.animeId }.distinct().size,
                    offlineMangaCount = lib.downloadedChapters.map { it.mangaId }.distinct().size,
                    offlineMusicCount = lib.downloadedAudio.size,
                    offlineCineCount = lib.downloadedCine.map { it.cineId }.distinct().size,
                )
                counts to isOffline
            }.collect { (counts, isOffline) ->
                _offlineCounts.value = counts
                val redirected = OfflineTabPolicy.redirectTabIfEmpty(isOffline, _activeTab.value, counts)
                if (redirected != _activeTab.value) {
                    _activeTab.value = redirected
                }
                val prevOffline = wasOfflineMode
                wasOfflineMode = isOffline
                if (!isOffline && !ytInitialHydrated && _ytFeed.value.isEmpty() && !_ytLoading.value &&
                    (googleAuth.state.value.isConnected || store.library.value.followedChannels.isNotEmpty())
                ) {
                    ytInitialHydrated = true
                    if (googleAuth.state.value.isConnected) syncGoogleAccount() else refreshYouTubeFeeds()
                }
                // Auto-hydrate catalogs when coming back online if they were empty during offline launch
                if (prevOffline == true && !isOffline) {
                    loadInitialCatalogs()
                }
            }
        }
        viewModelScope.launch {
            offlineManager.downloadNotice.collect { msg ->
                showToast(msg)
            }
        }
        loadInitialCatalogs()
    }

    private fun loadInitialCatalogs() {
        if (offlineManager.offlineMode.value) return
        if (googleAuth.state.value.isConnected) {
            ytInitialHydrated = true
            syncGoogleAccount()
        } else if (store.library.value.followedChannels.isNotEmpty()) {
            ytInitialHydrated = true
            refreshYouTubeFeeds()
        }
        initialWarmupJob?.cancel()
        initialWarmupJob = viewModelScope.launch {
            delay(350L)
            if (offlineManager.offlineMode.value) return@launch
            if (_animeCatalog.value.isEmpty() && !_animeLoading.value) loadAnimeCatalog(resetCategory = false)
            if (_animeCategories.value.isEmpty()) loadAnimeCategories()

            delay(550L)
            if (offlineManager.offlineMode.value) return@launch
            if (_mangaCatalog.value.isEmpty() && !_mangaLoading.value) loadMangaCatalog()

            delay(550L)
            if (offlineManager.offlineMode.value) return@launch
            if (_cineCatalog.value.isEmpty() && !_cineLoading.value) loadCineCatalog()

            delay(750L)
            appUpdateManager.checkForUpdates(silent = true)

            delay(1_200L)
            checkFavoriteReleases(manual = false)

            delay(400L)
            triggerSmartBehaviorWarmup()
        }
    }

    private fun triggerSmartBehaviorWarmup() {
        val cfg = store.settings.value
        val lib = store.library.value
        val isOffline = offlineManager.offlineMode.value
        val isWifi = offlineManager.isWifi.value
        app.smartPrefetcher.prefetchCovers(
            continueCovers = lib.continueItems.map { it.coverUrl },
            favoriteCovers = lib.favorites.map { it.coverUrl },
            catalogCovers = _cineCatalog.value.take(12).map { it.posterUrl } + _animeCatalog.value.take(12).map { it.posterUrl },
            settings = cfg,
            offlineMode = isOffline,
            isWifi = isWifi,
        )
        app.smartPrefetcher.warmupContinueDetails(
            library = lib,
            settings = cfg,
            offlineMode = isOffline,
            isWifi = isWifi,
        )
        app.smartPrefetcher.warmupPredictedHabitTab(
            settings = cfg,
            offlineMode = isOffline,
            isWifi = isWifi,
        ) { topTab, prefCat ->
            when (topTab) {
                // Cine fica de fora: raspar o RedeCanais em segundo plano aumenta o risco do bloqueio
                // anti-robô da Cloudflare, que derruba justamente o vídeo que o usuário quer ver.
                KairoTab.CINE -> Unit
                KairoTab.OTAKU -> if (!prefCat.isNullOrBlank() && prefCat != _selectedAnimeCategoryId.value) {
                    val items = app.animeProvider.fetchByCategory(prefCat, 0, 24, cfg.animeAudioPref)
                    app.smartPrefetcher.prefetchCovers(
                        catalogCovers = items.map { it.posterUrl },
                        settings = store.settings.value,
                        offlineMode = offlineManager.offlineMode.value,
                        isWifi = offlineManager.isWifi.value,
                    )
                }
                else -> Unit
            }
        }
    }

    /* ==================== Navigation & Overlays ==================== */

    fun tapNav(tab: KairoTab) {
        _activeTab.value = tab
        if (tab != KairoTab.HOME) {
            store.recordTabHabit(tab, java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY))
        }
        if (offlineManager.offlineMode.value) return
        when (tab) {
            KairoTab.OTAKU -> {
                if (_animeCatalog.value.isEmpty() && !_animeLoading.value) loadAnimeCatalog(resetCategory = false)
                if (_animeCategories.value.isEmpty()) loadAnimeCategories()
                if (_mangaCatalog.value.isEmpty() && !_mangaLoading.value) loadMangaCatalog()
            }
            KairoTab.CINE -> {
                if (_cineCatalog.value.isEmpty() && !_cineLoading.value) loadCineCatalog()
            }
            KairoTab.YOUTUBE -> {
                if (_ytFeed.value.isEmpty() && !_ytLoading.value &&
                    (googleAuth.state.value.isConnected || store.library.value.followedChannels.isNotEmpty())
                ) {
                    if (googleAuth.state.value.isConnected) syncGoogleAccount() else refreshYouTubeFeeds()
                }
            }
            else -> Unit
        }
    }

    fun goHome() {
        _activeTab.value = KairoTab.HOME
    }

    fun toggleOfflineMode() {
        offlineManager.toggleOfflineMode()
    }

    fun openSettings() {
        offlineManager.refreshStorageStats()
        _settingsOpen.value = true
    }

    fun closeSettings() {
        _settingsOpen.value = false
    }

    fun openGoogleLogin() {
        _googleLoginOpen.value = true
    }

    fun closeGoogleLogin() {
        _googleLoginOpen.value = false
    }

    fun onGoogleLoginSuccess(cookieHeader: String) {
        _googleLoginOpen.value = false
        googleAuth.saveSession(cookieHeader) {
            viewModelScope.launch { syncGoogleAccount() }
        }
    }

    fun disconnectGoogle() {
        googleSyncJob?.cancel()
        ytFeedJob?.cancel()
        googleAuth.signOut()
        _ytAccountHistory.value = emptyList()
        _ytAccountWatchLater.value = emptyList()
        _ytAccountLikedVideos.value = emptyList()
        _ytAccountChannels.value = emptyList()
        _musicCloudPlaylists.value = emptyList()
        _musicAccountLikedTracks.value = emptyList()
        refreshYouTubeFeeds()
    }

    fun openTomatoLogin() {
        _tomatoAuthMessage.value = null
        _tomatoLoginOpen.value = true
    }

    fun closeTomatoLogin() {
        _tomatoLoginOpen.value = false
    }

    fun submitTomatoV3Login(email: String, password: String, hcaptchaToken: String) {
        if (_tomatoAuthBusy.value) return
        viewModelScope.launch {
            _tomatoAuthBusy.value = true
            _tomatoAuthMessage.value = null
            val res = tomatoAuth.loginWithV3(email, password, hcaptchaToken)
            _tomatoAuthMessage.value = res.message
            _tomatoAuthBusy.value = false
            if (res.ok) {
                _tomatoLoginOpen.value = false
                showToast(res.message)
                retryAnimes()
            }
        }
    }

    fun submitTomatoManualToken(token: String) {
        if (_tomatoAuthBusy.value) return
        viewModelScope.launch {
            _tomatoAuthBusy.value = true
            _tomatoAuthMessage.value = null
            val res = tomatoAuth.connectManualToken(token)
            _tomatoAuthMessage.value = res.message
            _tomatoAuthBusy.value = false
            if (res.ok) {
                _tomatoLoginOpen.value = false
                showToast(res.message)
                retryAnimes()
            }
        }
    }

    fun testTomatoConnection() {
        if (_tomatoAuthBusy.value) return
        viewModelScope.launch {
            _tomatoAuthBusy.value = true
            val res = tomatoAuth.testSession()
            _tomatoAuthMessage.value = res.message
            _tomatoAuthBusy.value = false
            showToast(res.message)
        }
    }

    fun disconnectTomato() {
        tomatoAuth.signOut()
        _tomatoAuthMessage.value = null
        showToast("Conta Tomato desconectada")
    }

    fun syncGoogleAccount() {
        if (offlineManager.offlineMode.value) return
        val cookie = googleAuth.state.value.cookieHeader
        if (cookie.isBlank()) return
        refreshYouTubeFeeds()
        googleSyncJob?.cancel()
        googleSyncJob = viewModelScope.launch {
            coroutineScope {
                val histTask = async { runCatching { app.youtubeProvider.fetchAccountHistory(cookie) }.getOrDefault(emptyList()) }
                val wlTask = async { runCatching { app.youtubeProvider.fetchAccountWatchLater(cookie) }.getOrDefault(emptyList()) }
                val likedVideosTask = async { runCatching { app.youtubeProvider.fetchAccountLikedVideos(cookie) }.getOrDefault(emptyList()) }
                val channelsTask = async { runCatching { app.youtubeProvider.fetchAccountSubscribedChannels(cookie) }.getOrDefault(emptyList()) }
                val plTask = async { runCatching { app.musicProvider.fetchAccountPlaylists(cookie) }.getOrDefault(emptyList()) }
                val likedTask = async { runCatching { app.musicProvider.fetchAccountLikedSongs(cookie) }.getOrDefault(emptyList()) }
                listOf(histTask, wlTask, likedVideosTask, channelsTask, plTask, likedTask).joinAll()
                // As tarefas engolem o cancelamento (runCatching): sem isto, sair da conta repovoava as listas.
                ensureActive()
                _ytAccountHistory.value = histTask.await()
                _ytAccountWatchLater.value = wlTask.await()
                _ytAccountLikedVideos.value = likedVideosTask.await()
                _ytAccountChannels.value = channelsTask.await()
                _musicCloudPlaylists.value = plTask.await()
                _musicAccountLikedTracks.value = likedTask.await()
            }
        }
    }

    fun openMusicPlayer() {
        if (mediaManager.state.value.hasTrack) {
            _musicPlayerOpen.value = true
        }
    }

    fun closeMusicPlayer() {
        _musicPlayerOpen.value = false
    }

    /* ==================== Omni-Search (Busca Global) ==================== */

    private var omniJob: Job? = null

    fun openOmniSearch() {
        _omniSearchOpen.value = true
    }

    fun closeOmniSearch() {
        omniJob?.cancel()
        _omniSearchOpen.value = false
        _omniResults.value = OmniSearchState()
    }

    /**
     * Busca paralela nos 4 módulos + biblioteca local (SPEC §3).
     * A biblioteca é instantânea (local-first); os provedores remotos rodam
     * em paralelo e são ignorados por completo no Modo Offline.
     */
    fun runOmniSearch(query: String) {
        omniJob?.cancel()
        val q = query.trim()
        if (q.isEmpty()) {
            _omniResults.value = OmniSearchState()
            return
        }
        omniJob = viewModelScope.launch {
            // Debounce leve para não disparar rede a cada tecla
            delay(280)
            val lib = store.library.value
            val needle = q.lowercase()
            fun hit(vararg texts: String?): Boolean = texts.any { it?.lowercase()?.contains(needle) == true }
            val local = OmniSearchState(
                query = q,
                continueItems = lib.continueItems.filter { hit(it.title, it.subtitle) },
                favorites = lib.favorites.filter { hit(it.title, it.subtitle) },
                savedTracks = lib.savedTracks.filter { hit(it.title, it.artist) },
                downloadedChapters = lib.downloadedChapters.filter { hit(it.mangaTitle, it.chapterNumber, it.label) },
                isLoading = !offlineManager.offlineMode.value,
            )
            _omniResults.value = local
            if (offlineManager.offlineMode.value) return@launch

            val cfg = store.settings.value
            coroutineScope {
                var hadRemoteFailure = false
                val ytTask = async {
                    runCatching { app.youtubeProvider.search(q, cfg.youtubeEndpoint, cfg.youtubeMode) }
                        .onFailure { hadRemoteFailure = true; KairoDiagnosticLog.record("OMNI", "Erro YouTube '$q'", it) }
                        .getOrNull()
                }
                val animeTask = async {
                    runCatching { app.animeProvider.searchAnimes(q, 12) }
                        .onFailure { hadRemoteFailure = true; KairoDiagnosticLog.record("OMNI", "Erro Animes '$q'", it) }
                        .getOrDefault(emptyList())
                }
                val cineTask = async {
                    runCatching { app.cineProvider.search(q, cfg.redecanaisEndpoint, 12) }
                        .onFailure { hadRemoteFailure = true; KairoDiagnosticLog.record("OMNI", "Erro Cine '$q'", it) }
                        .getOrDefault(emptyList())
                }
                val mangaTask = async {
                    runCatching { app.mangaProvider.searchMangas(q, 0, 12) }
                        .onFailure { hadRemoteFailure = true; KairoDiagnosticLog.record("OMNI", "Erro Mangás '$q'", it) }
                        .getOrDefault(emptyList())
                }
                val musicTask = async {
                    runCatching { app.musicProvider.searchMusic(q, cfg.musicEndpoint, cfg.youtubeEndpoint) }
                        .onFailure { hadRemoteFailure = true; KairoDiagnosticLog.record("OMNI", "Erro Música '$q'", it) }
                        .getOrDefault(emptyList())
                }
                val yt = ytTask.await()
                val an = animeTask.await()
                val ci = cineTask.await()
                val mg = mangaTask.await()
                val mu = musicTask.await()
                if (yt == null) hadRemoteFailure = true
                val cur = _omniResults.value
                if (cur.query == q) {
                    val allRemoteEmpty = yt?.videos.isNullOrEmpty() && an.isEmpty() && ci.isEmpty() && mg.isEmpty() && mu.isEmpty()
                    _omniResults.value = cur.copy(
                        isLoading = false,
                        remoteError = if (hadRemoteFailure && allRemoteEmpty) {
                            "Falha na busca remota. Verifique sua conexão e tente novamente."
                        } else null,
                        youtube = yt?.videos ?: emptyList(),
                        animes = an,
                        cine = ci,
                        mangas = mg,
                        music = mu,
                    )
                }
            }
        }
    }

    /* ==================== YouTube ==================== */

    fun refreshYouTubeFeeds() {
        if (offlineManager.offlineMode.value) return
        val channels = store.library.value.followedChannels
        val cookie = googleAuth.state.value.cookieHeader
        ytFeedJob?.cancel()
        if (channels.isEmpty() && cookie.isBlank()) {
            _ytFeed.value = emptyList()
            _ytLoading.value = false
            return
        }
        ytFeedJob = viewModelScope.launch {
            _ytLoading.value = true
            val list = coroutineScope {
                val googleTask = async {
                    if (cookie.isNotBlank()) {
                        runCatching { app.youtubeProvider.fetchAccountSubscriptions(cookie) }.getOrDefault(emptyList())
                    } else emptyList()
                }
                val rssTask = async {
                    // Até 40 canais, 6 por vez, para não disparar dezenas de requisições juntas.
                    val gate = Semaphore(6)
                    channels.take(40).map { ch ->
                        async {
                            gate.withPermit {
                                runCatching { app.youtubeProvider.fetchChannelFeed(ch.channelId).take(5) }
                                    .getOrDefault(emptyList())
                            }
                        }
                    }.awaitAll().flatten().sortedByDescending { it.publishedText }
                }
                (googleTask.await() + rssTask.await()).distinctBy { it.videoId }
            }
            ensureActive()
            _ytFeed.value = list
            _ytLoading.value = false
        }
    }

    fun searchYouTube(query: String) {
        lastYtSearchQuery = query.trim()
        if (ytSearchJob?.isActive == true) _ytLoading.value = false
        ytSearchJob?.cancel()
        if (query.isBlank()) {
            _ytError.value = null
            _ytSearchResults.value = emptyList()
            _ytChannelResults.value = emptyList()
            return
        }
        // Direct video URL/ID shortcut
        val directId = YouTubeParser.extractVideoId(query)
        if (directId != null && query.contains("http", ignoreCase = true)) {
            playYouTubeVideo(
                YouTubeVideo(
                    videoId = directId,
                    title = "Vídeo $directId",
                    channel = "YouTube",
                    thumbnailUrl = "https://i.ytimg.com/vi/$directId/hqdefault.jpg",
                ),
            )
            return
        }
        ytSearchJob = viewModelScope.launch {
            _ytLoading.value = true
            _ytError.value = null
            val cfg = store.settings.value
            val res = runCatching {
                app.youtubeProvider.search(query, cfg.youtubeEndpoint, cfg.youtubeMode)
            }.onFailure { t ->
                KairoDiagnosticLog.record("YT", "Falha na busca '$query'", t)
            }.getOrNull()
            ensureActive()
            _ytSearchResults.value = res?.videos ?: emptyList()
            _ytChannelResults.value = res?.channels ?: emptyList()
            _ytError.value = if (res == null) "Falha ao buscar no YouTube. Verifique a conexão." else null
            _ytLoading.value = false
            store.addSearchHistory("youtube", query)
        }
    }

    fun retryYouTubeSearch() {
        if (lastYtSearchQuery.isNotBlank()) {
            searchYouTube(lastYtSearchQuery)
        } else {
            refreshYouTubeFeeds()
        }
    }

    fun followChannelByInput(input: String) {
        if (input.isBlank()) return
        viewModelScope.launch {
            _ytLoading.value = true
            val ch = runCatching { app.youtubeProvider.resolveChannel(input, store.settings.value.youtubeEndpoint) }
                .getOrNull()
            if (ch != null) {
                val followed = store.toggleFollowChannel(ch)
                refreshYouTubeFeeds()
                showToast(if (followed) "Seguindo ${ch.name}" else "Deixou de seguir ${ch.name}")
            } else {
                showToast("Canal não encontrado")
            }
            _ytLoading.value = false
        }
    }

    fun toggleFollowChannel(channel: FollowedChannel) {
        val followed = store.toggleFollowChannel(channel)
        refreshYouTubeFeeds()
        showToast(if (followed) "Seguindo ${channel.name}" else "Deixou de seguir ${channel.name}")
    }

    fun toggleYouTubeQueue(video: YouTubeVideo) {
        val queued = store.toggleYouTubeQueue(video)
        showToast(if (queued) "Vídeo adicionado à fila" else "Vídeo removido da fila")
    }

    fun openYouTubeChannel(channel: FollowedChannel) {
        _selectedYouTubeChannel.value = YouTubeChannelDetail(channel = channel)
        _ytChannelLoading.value = true
        viewModelScope.launch {
            val resolvedChannel = if (channel.channelId.startsWith("UC")) {
                channel
            } else {
                runCatching {
                    app.youtubeProvider.resolveChannel(channel.handle ?: channel.name, store.settings.value.youtubeEndpoint)
                }.getOrNull() ?: channel
            }
            val detail = runCatching { app.youtubeProvider.fetchChannelDetail(resolvedChannel) }
                .getOrElse { YouTubeChannelDetail(channel = resolvedChannel) }
            if (_selectedYouTubeChannel.value?.channel?.channelId == channel.channelId) {
                _selectedYouTubeChannel.value = detail
            }
            _ytChannelLoading.value = false
        }
    }

    fun openYouTubeChannelFromVideo(video: YouTubeVideo) {
        val cid = video.channelId?.takeIf { it.startsWith("UC") }
        val ch = FollowedChannel(
            channelId = cid ?: video.channel,
            name = video.channel,
        )
        openYouTubeChannel(ch)
    }

    fun closeYouTubeChannel() {
        _selectedYouTubeChannel.value = null
    }

    fun playYouTubeVideo(video: YouTubeVideo, initialPosMs: Long = video.lastPositionMs) {
        mediaManager.acquireVideoFocus(video.title, "YOUTUBE")
        _videoSession.value = VideoPlayerSession(
            mediaType = ContinueMediaType.YOUTUBE,
            title = video.title,
            sourceBadge = "YOUTUBE · ${video.channel}",
            streams = emptyList(),
            initialPositionMs = initialPosMs,
            ytVideo = video,
            isLoading = true,
        )
        viewModelScope.launch {
            val cfg = store.settings.value
            val streams = runCatching {
                app.youtubeProvider.resolveVideoStreams(video.videoId, cfg.youtubeEndpoint, cfg.youtubeMode)
            }.onFailure { t -> KairoDiagnosticLog.record("YT", "Falha ao resolver ${video.videoId}", t) }
                .getOrDefault(emptyList())
            val cur = _videoSession.value ?: return@launch
            if (cur.ytVideo?.videoId == video.videoId) {
                val defaultIdx = YouTubeQualityPolicy.selectDefaultVideoIndex(streams, cfg.videoDataSaver)
                _videoSession.value = if (streams.isEmpty()) {
                    KairoDiagnosticLog.record("YT", "Sem streams para ${video.videoId}")
                    val reason = runCatching { app.youtubeProvider.unavailableReason(video.videoId) }.getOrNull()
                    cur.copy(
                        isLoading = false,
                        error = reason?.let { "O YouTube informou: $it" }
                            ?: "Não foi possível obter este vídeo agora. Tente de novo; se persistir, configure uma instância Piped/Invidious nos Ajustes.",
                    )
                } else {
                    cur.copy(streams = streams, selectedStreamIdx = defaultIdx, isLoading = false, error = null)
                }
            }
            store.recordYouTubeHistory(video, initialPosMs, video.progressPercent)
        }
    }

    /* ==================== Animes ==================== */

    private fun loadAnimeCategories() {
        viewModelScope.launch {
            _animeCategories.value = app.animeProvider.fetchCategories()
        }
    }

    fun loadAnimeCatalog(
        categoryId: String? = _selectedAnimeCategoryId.value,
        resetCategory: Boolean = false,
        fromUser: Boolean = false,
    ) {
        if (offlineManager.offlineMode.value) return
        val cat = if (resetCategory) null else categoryId
        _selectedAnimeCategoryId.value = cat
        if (fromUser && !cat.isNullOrBlank()) {
            store.recordCategoryHabit("anime", cat)
        }
        lastAnimeSearchQuery = ""
        animeListJob?.cancel()
        animeListJob = viewModelScope.launch {
            _animeLoading.value = true
            _animeError.value = null
            val pref = store.settings.value.animeAudioPref
            val result = runCatching {
                if (cat != null) app.animeProvider.fetchByCategory(cat, 0, 24, pref)
                else app.animeProvider.fetchLatest(0, 24, pref)
            }.onFailure { t ->
                KairoDiagnosticLog.record("ANIME", "Erro ao carregar catálogo", t)
            }
            ensureActive()
            val list = result.getOrDefault(emptyList())
            _animeCatalog.value = list
            _animeError.value = if (result.isFailure || (cat == null && list.isEmpty())) {
                "Não foi possível carregar animes agora. Toque para tentar novamente."
            } else null
            _animeLoading.value = false
            app.smartPrefetcher.prefetchCovers(
                catalogCovers = list.map { it.posterUrl },
                settings = store.settings.value,
                offlineMode = offlineManager.offlineMode.value,
                isWifi = offlineManager.isWifi.value,
            )
        }
    }

    fun setAnimeAudioPref(pref: AnimeAudioPref) {
        store.updateSettings { it.copy(animeAudioPref = pref) }
        loadAnimeCatalog()
    }

    fun searchAnimes(query: String) {
        lastAnimeSearchQuery = query.trim()
        if (query.isBlank()) {
            loadAnimeCatalog()
            return
        }
        animeListJob?.cancel()
        animeListJob = viewModelScope.launch {
            _animeLoading.value = true
            _animeError.value = null
            val result = runCatching { app.animeProvider.searchAnimes(query, 24) }
                .onFailure { t -> KairoDiagnosticLog.record("ANIME", "Erro busca '$query'", t) }
            ensureActive()
            val list = result.getOrDefault(emptyList())
            _animeCatalog.value = list
            _animeError.value = if (result.isFailure) "Falha ao buscar animes. Tente novamente." else null
            _animeLoading.value = false
        }
    }

    fun retryAnimes() {
        if (lastAnimeSearchQuery.isNotBlank()) searchAnimes(lastAnimeSearchQuery)
        else loadAnimeCatalog()
    }

    fun recoverAnimeCover(anime: AnimeItem) {
        if (offlineManager.offlineMode.value) return
        if (!animeCoverRecoveryAttempted.add(anime.id)) return
        viewModelScope.launch {
            val recovered = runCatching {
                app.animeProvider.resolveCoverFallback(anime.title, anime.titleEn)
            }.getOrNull()
            if (!recovered.isNullOrBlank() && recovered != anime.posterUrl) {
                patchAnimePosterInState(anime.id, recovered)
            }
        }
    }

    private fun patchAnimePosterInState(animeId: String, posterUrl: String) {
        if (posterUrl.isBlank()) return
        val curCatalog = _animeCatalog.value
        if (curCatalog.any { it.id == animeId && it.posterUrl != posterUrl }) {
            _animeCatalog.value = curCatalog.map {
                if (it.id == animeId) it.copy(posterUrl = posterUrl) else it
            }
        }
        val curOmni = _omniResults.value
        if (curOmni.animes.any { it.id == animeId && it.posterUrl != posterUrl }) {
            _omniResults.value = curOmni.copy(
                animes = curOmni.animes.map {
                    if (it.id == animeId) it.copy(posterUrl = posterUrl) else it
                },
            )
        }
        val curSelected = _selectedAnime.value
        if (curSelected != null && curSelected.anime.id == animeId && curSelected.anime.posterUrl != posterUrl) {
            _selectedAnime.value = curSelected.copy(
                anime = curSelected.anime.copy(posterUrl = posterUrl),
            )
        }
    }

    fun openOfflineAnimeDetail(entry: DownloadedAnimeEpisode) {
        val episodes = store.library.value.downloadedAnimes
            .filter { it.animeId == entry.animeId }
            .sortedBy { it.episodeNumber }
            .map { d ->
                AnimeEpisode(
                    id = d.episodeId,
                    number = d.episodeNumber,
                    title = d.label.substringAfter("· ", "").takeIf { it.isNotBlank() },
                    audioType = d.audioType,
                )
            }
        val id = entry.animeId
        val inferredSource = when {
            id.startsWith("sfhd_") -> "sfhd"
            id.startsWith("af_") -> "animefire"
            id.startsWith("atvs_") -> "animestvs"
            TomatoParser.isTomatoAnimeId(id) -> "tomato"
            else -> "otakulogia"
        }
        val inferredCid = if (inferredSource == "otakulogia") {
            id.removePrefix("otk_").toIntOrNull() ?: 0
        } else {
            0
        }
        val anime = AnimeItem(
            id = id,
            source = inferredSource,
            upstreamCid = inferredCid,
            sfhdSeriesId = AnimeProvider.restoreSeriesId(id, inferredSource),
            title = entry.animeTitle,
            titleEn = entry.titleEn,
            year = entry.year,
            status = entry.status,
            synopsis = entry.synopsis,
            posterUrl = entry.coverUrl,
            audioMix = entry.audioType,
            score = entry.score,
            genres = entry.genres,
        )
        lastAnimeDetailTarget = anime to null
        animeDetailJob?.cancel()
        _animeDetailLoading.value = false
        _animeDetailError.value = null
        _selectedAnime.value = AnimeDetailData(
            anime = anime,
            seasons = emptyList(),
            episodes = episodes,
        )
    }

    fun openAnimeDetail(item: AnimeItem, upstreamTid: Int? = null) {
        if (offlineManager.offlineMode.value) {
            val cached = store.library.value.downloadedAnimes.firstOrNull { it.animeId == item.id }
            if (cached != null) {
                openOfflineAnimeDetail(cached)
                return
            }
        }
        lastAnimeDetailTarget = item to upstreamTid
        _animeDetailLoading.value = true
        _animeDetailError.value = null
        val prev = _selectedAnime.value
        _selectedAnime.value = if (prev != null && prev.anime.id == item.id && upstreamTid != null) {
            prev.copy(selectedSeasonTid = upstreamTid)
        } else {
            AnimeDetailData(item, emptyList(), emptyList(), selectedSeasonTid = upstreamTid)
        }
        animeDetailJob?.cancel()
        animeDetailJob = viewModelScope.launch {
            val res = runCatching { app.animeProvider.fetchAnimeDetail(item, upstreamTid) }
                .onFailure { t -> KairoDiagnosticLog.record("ANIME", "Falha detalhe '${item.id}'", t) }
            ensureActive()
            val detail = res.getOrNull()
            if (detail != null) {
                _selectedAnime.value = detail
                detail.anime.posterUrl?.takeIf { it.isNotBlank() && it != item.posterUrl }?.let { resolvedCover ->
                    patchAnimePosterInState(detail.anime.id, resolvedCover)
                }
                _animeDetailError.value = if (detail.episodes.isEmpty()) "Nenhum episódio retornado por esta fonte." else null
                detail.episodes.maxByOrNull { it.number }?.let { ep ->
                    store.updateKnownContentMarkers(mapOf("anime:${detail.anime.id}" to "ep:${ep.number}"))
                }
            } else {
                _animeDetailError.value = "Falha de rede ao carregar este anime."
            }
            _animeDetailLoading.value = false
            // Stage 2 (non-blocking): enrich PT-BR episode titles (ani.zip) + recommendations
            if (detail != null) {
                val enriched = runCatching { app.animeProvider.fetchAnimeDetailExtras(detail) }.getOrNull()
                ensureActive()
                if (enriched != null && _selectedAnime.value?.anime?.id == detail.anime.id) {
                    _selectedAnime.value = enriched
                    app.smartPrefetcher.prefetchCovers(
                        catalogCovers = enriched.recommendations.map { it.posterUrl },
                        settings = store.settings.value,
                        offlineMode = offlineManager.offlineMode.value,
                        isWifi = offlineManager.isWifi.value,
                    )
                }
            }
        }
    }

    fun retryAnimeDetail() {
        val target = lastAnimeDetailTarget ?: return
        openAnimeDetail(target.first, target.second)
    }

    fun selectAnimeSeason(season: AnimeSeason) {
        val cur = _selectedAnime.value ?: return
        val seriesId = season.targetSeriesId
        if (!seriesId.isNullOrBlank()) {
            openAnimeDetail(cur.anime.copy(source = "sfhd", sfhdSeriesId = seriesId), upstreamTid = season.upstreamTid)
        } else {
            openAnimeDetail(cur.anime, upstreamTid = season.upstreamTid)
        }
    }

    fun deleteOfflineAnimeEpisode(episodeId: String) {
        offlineManager.deleteAnimeEpisode(episodeId)
        if (offlineManager.offlineMode.value) {
            _selectedAnime.value = _selectedAnime.value?.let { cur ->
                val remaining = cur.episodes.filterNot { it.id == episodeId }
                if (remaining.isEmpty()) null else cur.copy(episodes = remaining)
            }
        }
    }

    fun deleteOfflineCineEpisode(episodeId: String) {
        offlineManager.deleteCineEpisode(episodeId)
        if (offlineManager.offlineMode.value) {
            _selectedCine.value = _selectedCine.value?.let { cur ->
                val remaining = cur.episodes.filterNot { it.id == episodeId }
                if (remaining.isEmpty()) null else cur.copy(episodes = remaining)
            }
        }
    }

    fun deleteOfflineMangaChapters(chapterIds: List<String>) {
        val removeSet = chapterIds.toSet()
        offlineManager.deleteMangaChapters(chapterIds)
        if (offlineManager.offlineMode.value) {
            _selectedManga.value = _selectedManga.value?.let { cur ->
                val remaining = cur.chapters.filterNot { removeSet.contains(it.id) }
                if (remaining.isEmpty()) null else cur.copy(chapters = remaining)
            }
        }
    }

    fun closeAnimeDetail() {
        animeDetailJob?.cancel()
        _animeDetailLoading.value = false
        _selectedAnime.value = null
    }

    fun openOfflineAnimeEpisode(entry: DownloadedAnimeEpisode, initialPositionMs: Long = 0L) {
        val animeEpisodes = store.library.value.downloadedAnimes
            .filter { it.animeId == entry.animeId }
            .sortedBy { it.episodeNumber }
            .map { d ->
                AnimeEpisode(
                    id = d.episodeId,
                    number = d.episodeNumber,
                    title = d.label.substringAfter("· ", "").takeIf { it.isNotBlank() },
                    audioType = d.audioType,
                )
            }
        val anime = AnimeItem(
            id = entry.animeId,
            title = entry.animeTitle,
            posterUrl = entry.coverUrl,
            audioMix = entry.audioType,
        )
        val ep = animeEpisodes.firstOrNull { it.id == entry.episodeId } ?: AnimeEpisode(
            id = entry.episodeId,
            number = entry.episodeNumber,
            title = entry.label.substringAfter("· ", "").takeIf { it.isNotBlank() },
            audioType = entry.audioType,
        )
        playAnimeEpisode(anime, ep, animeEpisodes, initialPositionMs)
    }

    fun playAnimeEpisode(
        anime: AnimeItem,
        episode: AnimeEpisode,
        allEpisodes: List<AnimeEpisode>,
        initialPositionMs: Long = 0L,
    ) {
        mediaManager.acquireVideoFocus("${anime.title} · Ep. ${episode.number}", "ANIME")
        val cachedEntry = store.library.value.downloadedAnimes.firstOrNull { it.episodeId == episode.id }
        if (cachedEntry != null) {
            val subText = cachedEntry.subtitlePath?.let(::File)
                ?.takeIf { it.exists() }
                ?.let { runCatching { it.readText(Charsets.UTF_8) }.getOrNull() }
            val offlineCand = VideoStreamCandidate(
                label = "OFFLINE · KAIRO CACHE",
                provider = "offline_cache",
                url = cachedEntry.streamUrl,
                headers = cachedEntry.referer?.let { mapOf("Referer" to it) } ?: emptyMap(),
                isHls = cachedEntry.isHls,
                subtitleVttText = subText,
                cacheKey = if (cachedEntry.isHls) null else cachedEntry.cacheKey,
            )
            _videoSession.value = VideoPlayerSession(
                mediaType = ContinueMediaType.ANIME,
                title = "${anime.title} — Ep. ${episode.number}",
                sourceBadge = "ANIME · OFFLINE",
                streams = listOf(offlineCand),
                initialPositionMs = initialPositionMs,
                anime = anime,
                animeEpisode = episode,
                animeEpisodesList = allEpisodes,
                isLoading = false,
            )
            return
        }
        if (offlineManager.offlineMode.value) {
            _videoSession.value = VideoPlayerSession(
                mediaType = ContinueMediaType.ANIME,
                title = "${anime.title} — Ep. ${episode.number}",
                sourceBadge = "ANIME · OFFLINE",
                streams = emptyList(),
                initialPositionMs = initialPositionMs,
                anime = anime,
                animeEpisode = episode,
                animeEpisodesList = allEpisodes,
                isLoading = false,
                error = "Episódio não salvo no cache offline.",
            )
            return
        }
        _videoSession.value = VideoPlayerSession(
            mediaType = ContinueMediaType.ANIME,
            title = "${anime.title} — Ep. ${episode.number}",
            sourceBadge = "ANIME · ${episode.audioType ?: anime.audioMix ?: "HLS"}",
            streams = emptyList(),
            initialPositionMs = initialPositionMs,
            anime = anime,
            animeEpisode = episode,
            animeEpisodesList = allEpisodes,
            isLoading = true,
        )
        viewModelScope.launch {
            // Start playback as soon as primary streams resolve (0ms for direct Otakulogia URLs)
            val streams = runCatching { app.animeProvider.resolveEpisodeStreams(anime, episode) }
                .onFailure { t -> KairoDiagnosticLog.record("ANIME", "Falha ao resolver '${anime.title}' Ep.${episode.number}", t) }
                .getOrDefault(emptyList())
            val cur = _videoSession.value ?: return@launch
            if (cur.animeEpisode?.id == episode.id) {
                _videoSession.value = if (streams.isEmpty()) {
                    KairoDiagnosticLog.record("ANIME", "Sem streams (${anime.source}) para '${anime.title}' Ep.${episode.number}")
                    cur.copy(isLoading = false, error = "Nenhuma fonte de vídeo disponível para este episódio.")
                } else {
                    cur.copy(streams = streams, isLoading = false, error = null)
                }
            }
        }
        // Load AniSkip intervals asynchronously without delaying video startup
        anime.malId?.let { malId ->
            viewModelScope.launch {
                val skips = runCatching { app.animeProvider.aniSkip.fetchSkipTimes(malId, episode.number) }.getOrNull()
                val cur = _videoSession.value ?: return@launch
                if (skips != null && cur.animeEpisode?.id == episode.id) {
                    _videoSession.value = cur.copy(skipTimes = skips)
                }
            }
        }
    }

    fun requestVideoFailoverStreams() {
        when (_videoSession.value?.mediaType) {
            ContinueMediaType.ANIME -> requestAnimeFailoverStreams()
            ContinueMediaType.CINE -> requestCineFailoverStreams()
            else -> Unit
        }
    }

    fun requestCineFailoverStreams() {
        val cur = _videoSession.value ?: return
        val item = cur.cineItem ?: return
        val ep = cur.cineEpisode ?: return
        if (cur.failoverAttempted) return
        if (offlineManager.offlineMode.value) {
            _videoSession.value = cur.copy(
                failoverAttempted = true,
                isLoading = false,
                error = "Modo offline ativo: falha ao reproduzir o arquivo salvo.",
            )
            return
        }
        _videoSession.value = cur.copy(failoverAttempted = true, isLoading = true, error = null)
        viewModelScope.launch {
            val cfg = store.settings.value
            val triedUrls = cur.streams.map { it.url }.toSet()
            val (extra, resolvedImdb) = runCatching {
                app.cineProvider.resolveFallbackStreams(
                    pageUrl = ep.pageUrl,
                    audioPref = cfg.animeAudioPref,
                    imdbId = item.imdbId,
                    isMovie = item.isMovie,
                    seasonNumber = ep.seasonNumber,
                    episodeNumber = ep.number,
                    title = item.title,
                    originalTitle = item.originalTitle,
                    year = item.year,
                    excludeUrls = triedUrls,
                )
            }.onFailure { t ->
                if (t is CancellationException) throw t
                KairoDiagnosticLog.record("CINE", "Falha failover '${item.title}'", t)
            }.getOrDefault(emptyList<VideoStreamCandidate>() to item.imdbId)

            val effectiveImdb = resolvedImdb ?: item.imdbId
            val updatedItem = if (effectiveImdb != null && item.imdbId == null) item.copy(imdbId = effectiveImdb) else item

            val withYouTube = extra.ifEmpty {
                runCatching { resolveCineViaYouTube(updatedItem, ep) }
                    .onFailure { if (it is CancellationException) throw it }
                    .getOrNull().orEmpty()
            }

            val latest = _videoSession.value ?: return@launch
            if (latest.mediaType != ContinueMediaType.CINE || latest.cineEpisode?.id != ep.id) return@launch

            val fresh = withYouTube.filterNot { e -> latest.streams.any { it.url == e.url } }
            if (fresh.isNotEmpty()) {
                val combined = latest.streams + fresh
                val firstNewIdx = latest.streams.size.coerceAtMost(combined.lastIndex)
                KairoDiagnosticLog.record("CINE", "Failover de reprodução ativado para '${updatedItem.title}' (${fresh.first().label})")
                _videoSession.value = latest.copy(
                    cineItem = updatedItem,
                    streams = combined,
                    selectedStreamIdx = firstNewIdx,
                    failoverAttempted = true,
                    error = null,
                    isLoading = false,
                )
                viewModelScope.launch {
                    val verifyUrl = runCatching {
                        app.cineProvider.verificationPageUrl(
                            pageUrl = ep.pageUrl,
                            imdbId = effectiveImdb,
                            isMovie = updatedItem.isMovie,
                            season = ep.seasonNumber,
                            episode = ep.number,
                            title = updatedItem.title,
                            originalTitle = updatedItem.originalTitle,
                            year = updatedItem.year,
                        )
                    }.getOrNull() ?: return@launch
                    _videoSession.value = _videoSession.value?.let { s ->
                        if (s.mediaType == ContinueMediaType.CINE && s.cineEpisode?.id == ep.id && s.verifyPageUrl == null) {
                            s.copy(verifyPageUrl = verifyUrl)
                        } else s
                    }
                }
            } else {
                val verifyUrl = runCatching {
                    app.cineProvider.verificationPageUrl(
                        pageUrl = ep.pageUrl,
                        imdbId = effectiveImdb,
                        isMovie = updatedItem.isMovie,
                        season = ep.seasonNumber,
                        episode = ep.number,
                        title = updatedItem.title,
                        originalTitle = updatedItem.originalTitle,
                        year = updatedItem.year,
                    )
                }.getOrNull()
                KairoDiagnosticLog.record("CINE", "Failover vazio para '${updatedItem.title}' (imdb=${effectiveImdb ?: "null"})")
                _videoSession.value = latest.copy(
                    cineItem = updatedItem,
                    failoverAttempted = true,
                    isLoading = false,
                    verifyPageUrl = verifyUrl,
                    error = if (verifyUrl != null) {
                        "O servidor principal falhou e as fontes automáticas não têm este título. Dá para tentar pelos servidores com verificação."
                    } else {
                        "O servidor principal falhou e nenhuma fonte alternativa tem este título agora."
                    },
                )
            }
        }
    }

    fun requestAnimeFailoverStreams() {
        val cur = _videoSession.value ?: return
        val anime = cur.anime ?: return
        val ep = cur.animeEpisode ?: return
        if (cur.failoverAttempted) return
        if (offlineManager.offlineMode.value) {
            _videoSession.value = cur.copy(
                failoverAttempted = true,
                isLoading = false,
                error = "Modo offline ativo: falha ao reproduzir o episódio salvo.",
            )
            return
        }
        _videoSession.value = cur.copy(failoverAttempted = true, isLoading = true, error = null)
        viewModelScope.launch {
            val extra = runCatching { app.animeProvider.resolveFailoverStreams(anime, ep) }.getOrDefault(emptyList())
            val latest = _videoSession.value ?: return@launch
            if (latest.animeEpisode?.id != ep.id) return@launch
            val fresh = extra.filterNot { e -> latest.streams.any { it.url == e.url } }
            if (fresh.isNotEmpty()) {
                val combined = latest.streams + fresh
                val firstNewIdx = latest.streams.size.coerceAtMost(combined.lastIndex)
                _videoSession.value = latest.copy(
                    streams = combined,
                    selectedStreamIdx = firstNewIdx,
                    failoverAttempted = true,
                    error = null,
                    isLoading = false,
                )
            } else {
                KairoDiagnosticLog.record("ANIME", "Failover vazio para '${anime.title}' Ep.${ep.number}")
                _videoSession.value = latest.copy(
                    failoverAttempted = true,
                    isLoading = false,
                    error = "Nenhuma fonte alternativa disponível para este episódio.",
                )
            }
        }
    }

    private suspend fun resolveCineViaYouTube(item: CineItem, episode: CineEpisode): List<VideoStreamCandidate> {
        if (PlutoTvSource.isPlutoPage(episode.pageUrl)) return emptyList()
        val cfg = store.settings.value
        val titles = RedeCanaisParser.imdbLookupQueries(item.title, item.originalTitle)
        if (titles.isEmpty()) return emptyList()
        for (query in YouTubeMovieMatcher.queries(titles, item.year, item.isMovie, episode.seasonNumber, episode.number)) {
            val videos = app.youtubeProvider.search(query, cfg.youtubeEndpoint, cfg.youtubeMode).videos
            val pick = YouTubeMovieMatcher.pick(
                videos = videos,
                titles = titles,
                year = item.year,
                isMovie = item.isMovie,
                runtimeMinutes = if (item.isMovie) item.runtimeMinutes else null,
                season = episode.seasonNumber,
                episode = episode.number,
            ) ?: continue
            val streams = app.youtubeProvider.resolveVideoStreams(pick.videoId, cfg.youtubeEndpoint, cfg.youtubeMode)
            if (streams.isEmpty()) continue
            KairoDiagnosticLog.record("CINE", "'${item.title}' tocando pelo YouTube ('${pick.title}' · ${pick.channel})")
            val idx = YouTubeQualityPolicy.selectDefaultVideoIndex(streams, cfg.videoDataSaver)
            val best = streams.getOrNull(idx) ?: streams.first()
            return (listOf(best) + streams.filter { it !== best }).map { it.copy(label = "YouTube · ${it.label}") }
        }
        return emptyList()
    }

    /** Vídeo liberado depois que o usuário passou pela verificação do site no navegador interno. */
    fun onVerifiedStream(candidate: VideoStreamCandidate) {
        val cur = _videoSession.value ?: return
        if (cur.mediaType != ContinueMediaType.CINE) return
        KairoDiagnosticLog.record("CINE", "Vídeo liberado via verificação manual · '${cur.title}'")
        _videoSession.value = cur.copy(
            streams = listOf(candidate),
            selectedStreamIdx = 0,
            isLoading = false,
            error = null,
            verifyPageUrl = null,
        )
    }

    fun selectVideoStream(index: Int) {
        val cur = _videoSession.value ?: return
        if (index in cur.streams.indices) {
            _videoSession.value = cur.copy(selectedStreamIdx = index)
        }
    }

    /** [session] vem do player: ao fechar ou trocar de episódio, a sessão atual já não é a que estava tocando. */
    fun saveVideoProgress(positionMs: Long, durationMs: Long, session: VideoPlayerSession? = _videoSession.value) {
        val cur = session ?: return
        val pct = if (durationMs > 0) ((positionMs * 100) / durationMs).toInt().coerceIn(0, 100) else 0
        if (cur.mediaType == ContinueMediaType.ANIME && cur.anime != null && cur.animeEpisode != null) {
            val a = cur.anime
            val ep = cur.animeEpisode
            store.upsertContinue(
                ContinueItem(
                    id = "anime_${a.id}",
                    mediaType = ContinueMediaType.ANIME,
                    title = a.title,
                    subtitle = "Ep. ${"%02d".format(ep.number)} · ${ep.audioType ?: a.audioMix ?: "LEG"}",
                    coverUrl = a.posterUrl,
                    progressPercent = pct,
                    animeSource = a.source,
                    animeCid = a.upstreamCid,
                    animeSfhdSeriesId = a.sfhdSeriesId,
                    animeEpisodeNumber = ep.number,
                    animeEpisodeId = ep.id,
                    animeMalId = a.malId,
                    animeAudioPref = ep.audioType ?: a.audioMix,
                    videoPositionMs = positionMs,
                    videoDurationMs = durationMs,
                ),
            )
        } else if (cur.mediaType == ContinueMediaType.CINE && cur.cineItem != null && cur.cineEpisode != null) {
            val c = cur.cineItem
            val ep = cur.cineEpisode
            val sub = if (c.isMovie) {
                listOfNotNull("Filme", c.quality).joinToString(" · ")
            } else {
                "T${ep.seasonNumber} · Ep. ${"%02d".format(ep.number)}"
            }
            store.upsertContinue(
                ContinueItem(
                    id = "cine_${c.id}",
                    mediaType = ContinueMediaType.CINE,
                    title = c.title,
                    subtitle = sub,
                    coverUrl = c.posterUrl,
                    progressPercent = pct,
                    cineId = c.id,
                    cinePageUrl = c.pageUrl,
                    cineIsMovie = c.isMovie,
                    cineEpisodeNumber = ep.number,
                    cineEpisodeId = ep.id,
                    cineEpisodeTitle = ep.title,
                    cineEpisodeUrl = ep.pageUrl,
                    cineSeasonNumber = ep.seasonNumber,
                    cineImdbId = c.imdbId,
                    videoPositionMs = positionMs,
                    videoDurationMs = durationMs,
                ),
            )
        } else if (cur.mediaType == ContinueMediaType.YOUTUBE && cur.ytVideo != null) {
            val y = cur.ytVideo
            store.recordYouTubeHistory(y, positionMs, pct)
            store.upsertContinue(
                ContinueItem(
                    id = "yt_${y.videoId}",
                    mediaType = ContinueMediaType.YOUTUBE,
                    title = y.title,
                    subtitle = "${y.channel} · ${y.durationText}".trim(' ', '·'),
                    coverUrl = y.thumbnailUrl,
                    progressPercent = pct,
                    ytVideoId = y.videoId,
                    ytChannel = y.channel,
                    videoPositionMs = positionMs,
                    videoDurationMs = durationMs,
                ),
            )
        }
    }

    fun setVideoMinimized(minimized: Boolean) {
        val cur = _videoSession.value ?: return
        if (cur.isMinimized != minimized) {
            _videoSession.value = cur.copy(isMinimized = minimized)
        }
    }

    fun closeVideoPlayer() {
        _videoSession.value = null
        mediaManager.releaseVideoFocus()
    }

    fun moveYouTubeVideoToBackgroundAudio(positionMs: Long, durationMs: Long = 0L) {
        val cur = _videoSession.value ?: return
        val yt = cur.ytVideo ?: return
        saveVideoProgress(positionMs, durationMs)
        _backgroundVideo.value = yt
        _videoSession.value = null
        mediaManager.playSingleTrack(
            track = com.kairo.app.model.MusicTrack(
                id = yt.videoId,
                title = yt.title,
                artist = yt.channel,
                durationText = yt.durationText,
                durationSec = yt.durationSec,
                artworkUrl = yt.thumbnailUrl,
                source = "youtube",
            ),
            initialPositionMs = positionMs,
        )
    }

    fun restoreBackgroundVideoToForeground() {
        val track = mediaManager.state.value.currentTrack
        val livePosMs = mediaManager.progress.value.positionMs
            .takeIf { it > 0L }
            ?: mediaManager.state.value.positionMs
        val video = _backgroundVideo.value?.takeIf { track == null || it.videoId == track.id }
            ?: track?.takeIf { it.source.equals("youtube", ignoreCase = true) }?.let { t ->
                YouTubeVideo(
                    videoId = t.id,
                    title = t.title,
                    channel = t.artist,
                    thumbnailUrl = t.artworkUrl,
                    durationText = t.durationText,
                    durationSec = t.durationSec,
                    lastPositionMs = livePosMs,
                )
            }
            ?: return
        _backgroundVideo.value = null
        _musicPlayerOpen.value = false
        mediaManager.dismissBackgroundVideoTrack()
        playYouTubeVideo(video, initialPosMs = livePosMs)
    }

    /* ==================== Mangas ==================== */

    fun loadMangaCatalog(filter: MangaFilter = _mangaFilter.value) {
        if (offlineManager.offlineMode.value) return
        _mangaFilter.value = filter
        lastMangaSearchQuery = ""
        mangaListJob?.cancel()
        mangaListJob = viewModelScope.launch {
            _mangaLoading.value = true
            _mangaError.value = null
            val res = runCatching { app.mangaProvider.popularMangas(0, 24, filter) }
                .onFailure { t -> KairoDiagnosticLog.record("MANGA", "Erro ao carregar catálogo", t) }
            ensureActive()
            val list = res.getOrDefault(emptyList())
            _mangaCatalog.value = list
            _mangaError.value = if (res.isFailure || (filter.status == null && filter.demographic == null && list.isEmpty())) {
                if (app.mangaProvider.isMangaDexBlocked()) {
                    "O MangaDex está pedindo verificação anti-bot e não abre pelo app agora. Tente a busca ou volte mais tarde."
                } else {
                    "Falha ao carregar catálogo de mangás. Toque para tentar novamente."
                }
            } else null
            _mangaLoading.value = false
            app.smartPrefetcher.prefetchCovers(
                catalogCovers = list.map { it.coverUrl },
                settings = store.settings.value,
                offlineMode = offlineManager.offlineMode.value,
                isWifi = offlineManager.isWifi.value,
            )
        }
    }

    fun searchMangas(query: String) {
        lastMangaSearchQuery = query.trim()
        if (query.isBlank()) {
            loadMangaCatalog()
            return
        }
        mangaListJob?.cancel()
        mangaListJob = viewModelScope.launch {
            _mangaLoading.value = true
            _mangaError.value = null
            val res = runCatching { app.mangaProvider.searchMangas(query, 0, 24, _mangaFilter.value.copy(sort = "relevance")) }
                .onFailure { t -> KairoDiagnosticLog.record("MANGA", "Erro busca '$query'", t) }
            ensureActive()
            _mangaCatalog.value = res.getOrDefault(emptyList())
            _mangaError.value = if (res.isFailure) "Falha ao buscar mangás. Tente novamente." else null
            _mangaLoading.value = false
        }
    }

    /** Aviso "fonte indisponível" do MangaDex (bloqueio/limite), ou null quando está normal. */
    val mangaSourceNotice: StateFlow<String?> = httpClient.cooldowns.issues
        .map { issues ->
            issues.values.firstOrNull { it.host.endsWith("mangadex.org") }?.let { KairoSourceMessages.userMessage(it) }
        }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    fun retryMangas() {
        // Tentar de novo pedido pelo usuário: libera a pausa e faz uma requisição.
        httpClient.cooldowns.clear(MangaProvider.MD_HOST)
        if (lastMangaSearchQuery.isNotBlank()) searchMangas(lastMangaSearchQuery)
        else loadMangaCatalog()
    }

    fun openOfflineMangaDetail(entry: DownloadedMangaChapter) {
        val chapters = store.library.value.downloadedChapters
            .filter { it.mangaId == entry.mangaId }
            .sortedByDescending { it.chapterNumber?.toDoubleOrNull() ?: 0.0 }
            .map { d ->
                MangaChapter(
                    id = d.chapterId,
                    number = d.chapterNumber,
                    title = d.label.substringAfter("· ", "").takeIf { it.isNotBlank() },
                    lang = d.lang,
                    pagesCount = d.pageCount,
                    source = "offline",
                )
            }
        val manga = MangaItem(
            id = entry.mangaId,
            title = entry.mangaTitle,
            altTitlePtBr = entry.altTitlePtBr,
            description = entry.description,
            year = entry.year,
            status = entry.status,
            tags = entry.tags,
            coverUrl = entry.mangaCoverUrl,
        )
        lastMangaDetailTarget = Triple(manga, entry.lang, null)
        mangaDetailJob?.cancel()
        _mangaDetailLoading.value = false
        _mangaDetailError.value = null
        _selectedManga.value = MangaDetailData(
            manga = manga,
            author = null,
            chapters = chapters,
            source = "offline",
            loadedLang = entry.lang,
            langTotals = mapOf(entry.lang to chapters.size),
        )
    }

    fun openMangaDetail(manga: MangaItem, lang: String = "pt-br", forceSource: String? = null) {
        if (offlineManager.offlineMode.value) {
            val cached = store.library.value.downloadedChapters.firstOrNull { it.mangaId == manga.id }
            if (cached != null) {
                openOfflineMangaDetail(cached)
                return
            }
        }
        lastMangaDetailTarget = Triple(manga, lang, forceSource)
        _mangaDetailLoading.value = true
        _mangaDetailError.value = null
        _selectedManga.value = MangaDetailData(
            manga = manga,
            author = null,
            chapters = emptyList(),
            source = forceSource ?: "mangadex",
            loadedLang = lang,
            langTotals = emptyMap(),
        )
        mangaDetailJob?.cancel()
        mangaDetailJob = viewModelScope.launch {
            val res = runCatching { app.mangaProvider.mangaDetail(manga.id, lang, forceSource) }
                .onFailure { t -> KairoDiagnosticLog.record("MANGA", "Falha detalhe '${manga.id}' ($lang/${forceSource ?: "auto"})", t) }
            ensureActive()
            val detail = res.getOrNull()
            if (detail != null) {
                _selectedManga.value = detail
                val latest = detail.chapters.maxByOrNull { it.number?.toDoubleOrNull() ?: -1.0 } ?: detail.chapters.lastOrNull()
                if (latest != null) {
                    store.updateKnownContentMarkers(mapOf("manga:${detail.manga.id}" to (latest.number ?: latest.id)))
                }
            } else {
                _mangaDetailError.value = "Falha ao carregar capítulos desta obra."
            }
            _mangaDetailLoading.value = false
            // Stage 2 (non-blocking): load all language totals, fallback cover & recommendations
            if (detail != null) {
                val enriched = runCatching { app.mangaProvider.fetchMangaDetailExtras(detail) }.getOrNull()
                ensureActive()
                if (enriched != null && _selectedManga.value?.manga?.id == detail.manga.id) {
                    _selectedManga.value = enriched
                    app.smartPrefetcher.prefetchCovers(
                        catalogCovers = enriched.recommendations.map { it.coverUrl },
                        settings = store.settings.value,
                        offlineMode = offlineManager.offlineMode.value,
                        isWifi = offlineManager.isWifi.value,
                    )
                }
            }
        }
    }

    fun retryMangaDetail() {
        val target = lastMangaDetailTarget ?: return
        openMangaDetail(target.first, target.second, target.third)
    }

    fun switchMangaLanguage(lang: String) {
        val cur = _selectedManga.value ?: return
        openMangaDetail(cur.manga, lang = lang, forceSource = null)
    }

    fun switchMangaSource(source: String) {
        val cur = _selectedManga.value ?: return
        val lang = if (source == "kakamanga") "en" else "pt-br"
        openMangaDetail(cur.manga, lang = lang, forceSource = source)
    }

    fun closeMangaDetail() {
        mangaDetailJob?.cancel()
        _mangaDetailLoading.value = false
        _selectedManga.value = null
    }

    fun openMangaReader(
        mangaId: String,
        mangaTitle: String,
        mangaCoverUrl: String?,
        chapter: MangaChapter,
        allChaptersAsc: List<MangaChapter>,
        startPage: Int = 0,
    ) {
        val localFiles = offlineManager.getOfflineMangaPages(chapter.id)
        if (localFiles != null) {
            _readerSession.value = MangaReaderSession(
                mangaId = mangaId,
                mangaTitle = mangaTitle,
                mangaCoverUrl = mangaCoverUrl,
                chapter = chapter,
                allChaptersAsc = allChaptersAsc,
                offlineFiles = localFiles,
                currentPage = startPage.coerceIn(0, (localFiles.size - 1).coerceAtLeast(0)),
                isLoading = false,
            )
            saveMangaProgress(mangaId, mangaTitle, mangaCoverUrl, chapter, startPage, localFiles.size)
            return
        }

        _readerSession.value = MangaReaderSession(
            mangaId = mangaId,
            mangaTitle = mangaTitle,
            mangaCoverUrl = mangaCoverUrl,
            chapter = chapter,
            allChaptersAsc = allChaptersAsc,
            currentPage = startPage,
            isLoading = true,
        )
        viewModelScope.launch {
            val pages = runCatching { app.mangaProvider.chapterPages(chapter.id) }.getOrDefault(emptyList())
            val cur = _readerSession.value ?: return@launch
            if (cur.chapter.id == chapter.id) {
                _readerSession.value = if (pages.isEmpty()) {
                    cur.copy(isLoading = false, error = "Não foi possível carregar as páginas deste capítulo.")
                } else {
                    val safePage = startPage.coerceIn(0, pages.lastIndex)
                    saveMangaProgress(mangaId, mangaTitle, mangaCoverUrl, chapter, safePage, pages.size)
                    cur.copy(onlinePages = pages, currentPage = safePage, isLoading = false)
                }
            }
        }
    }

    fun updateReaderPage(pageIndex: Int) {
        val cur = _readerSession.value ?: return
        val total = cur.offlineFiles.size.takeIf { it > 0 } ?: cur.onlinePages.size
        if (total <= 0) return
        val clamped = pageIndex.coerceIn(0, total - 1)
        if (clamped != cur.currentPage) {
            _readerSession.value = cur.copy(currentPage = clamped)
            saveMangaProgress(cur.mangaId, cur.mangaTitle, cur.mangaCoverUrl, cur.chapter, clamped, total)
        }
    }

    private fun saveMangaProgress(
        mangaId: String,
        mangaTitle: String,
        mangaCoverUrl: String?,
        chapter: MangaChapter,
        pageIndex: Int,
        totalPages: Int,
    ) {
        val pct = if (totalPages > 0) (((pageIndex + 1) * 100) / totalPages).coerceIn(1, 100) else 0
        val chLabel = chapter.number?.let { "Cap. $it" } ?: "Cap."
        store.upsertContinue(
            ContinueItem(
                id = "manga_$mangaId",
                mediaType = ContinueMediaType.MANGA,
                title = mangaTitle,
                subtitle = "$chLabel · Pág ${pageIndex + 1}/$totalPages",
                coverUrl = mangaCoverUrl,
                progressPercent = pct,
                mangaId = mangaId,
                mangaSource = chapter.source,
                mangaChapterId = chapter.id,
                mangaChapterNumber = chapter.number,
                mangaPageIndex = pageIndex,
                mangaTotalPages = totalPages,
                mangaLang = chapter.lang,
            ),
        )
    }

    fun closeMangaReader() {
        _readerSession.value = null
    }

    /* ==================== Music & Playlists ==================== */

    fun setMusicSearchFilter(filter: MusicSearchFilter, activeQuery: String) {
        _musicSearchFilter.value = filter
        if (activeQuery.isNotBlank()) {
            searchMusic(activeQuery, filter)
        }
    }

    fun searchMusic(query: String, filter: MusicSearchFilter = _musicSearchFilter.value) {
        musicSearchJob?.cancel()
        if (query.isBlank()) {
            _musicLoading.value = false
            _musicSearchResults.value = emptyList()
            _musicArtistResults.value = emptyList()
            _musicAlbumResults.value = emptyList()
            return
        }
        musicSearchJob = viewModelScope.launch {
            _musicLoading.value = true
            val cfg = store.settings.value
            val bundle = runCatching {
                app.musicProvider.searchMusicRich(query, filter, cfg.musicEndpoint, cfg.youtubeEndpoint)
            }.getOrNull()
            ensureActive()
            _musicSearchResults.value = bundle?.tracks ?: emptyList()
            _musicArtistResults.value = bundle?.artists ?: emptyList()
            _musicAlbumResults.value = bundle?.albums ?: emptyList()
            _musicLoading.value = false
            store.addSearchHistory("music", query)
        }
    }

    fun openMusicArtist(
        artistIdOrName: String,
        fallbackName: String = "",
        fallbackThumb: String? = null,
    ) {
        val clean = artistIdOrName.trim()
        if (clean.isBlank()) return
        val displayTitle = fallbackName.ifBlank { if (clean.startsWith("UC")) "Artista" else clean }
        _selectedMusicArtist.value = MusicArtistDetail(
            browseId = clean,
            name = displayTitle,
            avatarUrl = fallbackThumb,
        )
        _musicArtistLoading.value = true
        viewModelScope.launch {
            val detail = runCatching {
                app.musicProvider.fetchArtistDetail(clean, displayTitle, fallbackThumb)
            }.getOrNull()
            if (_selectedMusicArtist.value?.browseId == clean) {
                if (detail != null) {
                    _selectedMusicArtist.value = detail
                } else {
                    // Fallback: search artist tracks so artist screen never feels broken
                    val cfg = store.settings.value
                    val fallbackTracks = runCatching {
                        app.musicProvider.searchMusic(displayTitle, cfg.musicEndpoint, cfg.youtubeEndpoint)
                    }.getOrDefault(emptyList())
                    _selectedMusicArtist.value = _selectedMusicArtist.value?.copy(topTracks = fallbackTracks)
                }
            }
            _musicArtistLoading.value = false
        }
    }

    fun closeMusicArtist() {
        _selectedMusicArtist.value = null
    }

    fun openMusicAlbum(album: MusicAlbumSummary) {
        val card = MusicCollectionCard(
            id = "album_${album.browseId}",
            title = album.title,
            tag = "ÁLBUM",
            sourceLabel = "YT MUSIC",
            coverUrls = listOfNotNull(album.thumbnailUrl),
            tracks = emptyList(),
            isOfflineReady = false,
            cloudBrowseId = album.browseId,
            subtitleOverride = listOfNotNull(
                album.artist.takeIf { it.isNotBlank() },
                album.yearText.takeIf { it.isNotBlank() },
            ).joinToString(" · ").ifBlank { null },
        )
        openMusicCollection(card)
    }

    fun playNextMusicTrack(track: MusicTrack) {
        mediaManager.playNextInQueue(track)
        showToast("Tocar a seguir: ${track.title}")
    }

    fun enqueueMusicTrack(track: MusicTrack) {
        mediaManager.enqueueTrack(track)
        showToast("Adicionado à fila: ${track.title}")
    }

    fun toggleLikeTrack(track: MusicTrack) {
        val wasLiked = store.library.value.savedTracks.any { it.id == track.id && it.isLiked }
        store.saveOrLikeTrack(track, toggleLike = true)
        showToast(if (wasLiked) "Removido das curtidas" else "Curtida salva")
    }

    fun downloadMusicTrack(track: MusicTrack) {
        offlineManager.downloadAudioTrack(track)
        showToast("Download offline iniciado")
    }

    fun addMusicTrackToPlaylist(playlistId: String, track: MusicTrack) {
        store.addTrackToPlaylist(playlistId, track)
        showToast("Adicionado à playlist")
    }

    fun playMusicTracks(tracks: List<MusicTrack>, startIndex: Int, enableShuffle: Boolean = false) {
        if (tracks.isEmpty()) return
        if (enableShuffle && !mediaManager.state.value.shuffleEnabled) {
            mediaManager.toggleShuffle()
        }
        mediaManager.playTracks(tracks, startIndex)
    }

    fun openMusicCollection(card: MusicCollectionCard) {
        _activeMusicCollection.value = card
        val browseId = card.cloudBrowseId ?: return
        if (card.tracks.isNotEmpty()) return
        viewModelScope.launch {
            _musicCollectionLoading.value = true
            val cookie = googleAuth.state.value.cookieHeader
            val fallbackArtist = card.subtitleOverride?.substringBefore(" ·")?.takeIf { card.tag == "ÁLBUM" }
            val (_, tracks) = runCatching {
                app.musicProvider.fetchPlaylistTracks(browseId, cookie, fallbackArtist = fallbackArtist)
            }.getOrDefault(null to emptyList())
            val cur = _activeMusicCollection.value
            if (cur?.id == card.id) {
                _activeMusicCollection.value = cur.copy(
                    tracks = tracks,
                    coverUrls = tracks.mapNotNull { it.artworkUrl }.distinct().take(4).ifEmpty { cur.coverUrls },
                )
            }
            _musicCollectionLoading.value = false
        }
    }

    fun closeMusicCollection() {
        _activeMusicCollection.value = null
    }

    fun quickPlayMusicCollection(card: MusicCollectionCard) {
        if (card.tracks.isNotEmpty()) {
            mediaManager.playTracks(card.tracks, 0)
            return
        }
        val browseId = card.cloudBrowseId ?: return
        viewModelScope.launch {
            val cookie = googleAuth.state.value.cookieHeader
            val (_, tracks) = runCatching {
                app.musicProvider.fetchPlaylistTracks(browseId, cookie)
            }.getOrDefault(null to emptyList())
            if (tracks.isNotEmpty()) {
                mediaManager.playTracks(tracks, 0)
            }
        }
    }

    fun importMusicPlaylistFromUrl(customName: String, url: String) {
        if (url.isBlank()) return
        viewModelScope.launch {
            _musicImportingPlaylist.value = true
            val cookie = googleAuth.state.value.cookieHeader
            val (fetchedTitle, tracks) = runCatching {
                app.musicProvider.fetchPlaylistTracks(url, cookie)
            }.getOrDefault(null to emptyList())
            val finalName = customName.trim().ifBlank { fetchedTitle ?: "Playlist Importada" }
            if (tracks.isNotEmpty()) {
                store.createPlaylistWithTracks(finalName, tracks)
                showToast("Playlist \"$finalName\" importada (${tracks.size} faixas)")
            } else {
                store.createPlaylist(finalName)
                showToast("Playlist \"$finalName\" criada")
            }
            _musicImportingPlaylist.value = false
        }
    }

    fun downloadPlaylistOffline(tracks: List<MusicTrack>) {
        tracks.forEach { tr ->
            if (store.library.value.downloadedAudio.none { it.trackId == tr.id }) {
                offlineManager.downloadAudioTrack(tr)
            }
        }
    }

    fun loadPodcastHome(force: Boolean = false) {
        if (offlineManager.offlineMode.value) return
        if (!force && (_podcastEpisodes.value.isNotEmpty() || _podcastShows.value.isNotEmpty())) return
        viewModelScope.launch {
            _podcastLoading.value = true
            val (eps, shows) = runCatching { app.musicProvider.fetchPodcastHome() }
                .getOrDefault(emptyList<PodcastEpisode>() to emptyList())
            _podcastEpisodes.value = eps
            _podcastShows.value = shows
            _podcastLoading.value = false
        }
    }

    fun searchPodcasts(query: String) {
        if (query.isBlank()) {
            _podcastSearchShows.value = emptyList()
            _podcastSearchEpisodes.value = emptyList()
            return
        }
        viewModelScope.launch {
            _podcastLoading.value = true
            val (shows, eps) = runCatching { app.musicProvider.searchPodcasts(query) }
                .getOrDefault(emptyList<PodcastShow>() to emptyList())
            _podcastSearchShows.value = shows
            _podcastSearchEpisodes.value = eps
            _podcastLoading.value = false
        }
    }

    fun openPodcastShow(show: PodcastShow) {
        _selectedPodcastShow.value = show to emptyList()
        _podcastDetailLoading.value = true
        viewModelScope.launch {
            val res = runCatching { app.musicProvider.fetchPodcastShow(show.browseId, show) }
                .getOrDefault(show to emptyList())
            if (_selectedPodcastShow.value?.first?.browseId == show.browseId) {
                _selectedPodcastShow.value = res
            }
            res.second.firstOrNull()?.let { latest ->
                store.updateKnownContentMarkers(mapOf("podcast:${show.browseId}" to "pod:${latest.videoId}"))
            }
            _podcastDetailLoading.value = false
        }
    }

    fun closePodcastShow() {
        _selectedPodcastShow.value = null
    }

    fun toggleSubscribePodcast(show: PodcastShow) {
        store.toggleSubscribePodcast(show)
    }

    fun playPodcastEpisodes(episodes: List<PodcastEpisode>, startIndex: Int) {
        if (episodes.isEmpty()) return
        mediaManager.playTracks(episodes.map { it.toMusicTrack() }, startIndex)
    }

    private fun isWebDetailUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val path = url.trim().lowercase().substringBefore('?')
        return path.startsWith("http") &&
            !path.endsWith(".mp4") &&
            !path.endsWith(".m3u8") &&
            !path.endsWith(".mkv")
    }

    fun openFavoriteItem(fav: FavoriteItem) {
        val offline = offlineManager.offlineMode.value
        val lib = store.library.value
        when (fav.mediaType) {
            ContinueMediaType.MANGA -> {
                if (offline) {
                    val dl = lib.downloadedChapters.firstOrNull { it.mangaId == fav.id }
                    if (dl != null) {
                        openOfflineMangaDetail(dl)
                    } else {
                        showToast("Nenhum capítulo offline salvo para este título.")
                    }
                    return
                }
                openMangaDetail(MangaItem(id = fav.id, title = fav.title, coverUrl = fav.coverUrl))
            }
            ContinueMediaType.ANIME -> {
                if (offline) {
                    val ep = lib.downloadedAnimes.firstOrNull { it.animeId == fav.id }
                    if (ep != null) {
                        openOfflineAnimeDetail(ep)
                    } else {
                        showToast("Nenhum episódio offline salvo para este anime.")
                    }
                    return
                }
                openAnimeDetail(
                    AnimeItem(
                        id = fav.id,
                        source = fav.source ?: "otakulogia",
                        upstreamCid = fav.numericCid ?: 0,
                        sfhdSeriesId = AnimeProvider.restoreSeriesId(fav.id, fav.source),
                        title = fav.title,
                        posterUrl = fav.coverUrl,
                    ),
                )
            }
            ContinueMediaType.CINE -> {
                val offlineEp = lib.downloadedCine.firstOrNull { it.cineId == fav.id }
                if (offline) {
                    if (offlineEp != null) {
                        openOfflineCineDetail(offlineEp)
                    } else {
                        showToast("Nenhum arquivo offline salvo para este título.")
                    }
                    return
                }
                val url = fav.pageUrl?.takeIf(::isWebDetailUrl)
                    ?: lib.continueItems.firstOrNull { it.cineId == fav.id }?.cinePageUrl?.takeIf(::isWebDetailUrl)
                if (url.isNullOrBlank()) {
                    if (offlineEp != null) {
                        openOfflineCineDetail(offlineEp)
                    } else {
                        showToast("Abra este título pela aba Cine para atualizar o link.")
                    }
                    return
                }
                openCineDetail(
                    CineItem(
                        id = fav.id,
                        title = fav.title,
                        pageUrl = url,
                        posterUrl = fav.coverUrl,
                        isMovie = fav.isMovie,
                    ),
                )
            }
            ContinueMediaType.YOUTUBE -> Unit
        }
    }

    fun removeFavorite(id: String) {
        store.removeFavorite(id)
        showToast("Removido dos Favoritos")
    }

    /* ==================== Resume From Home ==================== */

    fun removeContinueItem(id: String) {
        store.removeContinue(id)
    }

    fun clearContinueHistory() {
        store.clearContinueHistory()
        showToast("Histórico limpo")
    }

    fun removeYouTubeHistoryItem(videoId: String) {
        store.removeYouTubeHistory(videoId)
        _ytAccountHistory.value = _ytAccountHistory.value.filterNot { it.videoId == videoId }
    }

    fun clearYouTubeHistory() {
        val visibleAccountIds = _ytAccountHistory.value.map { it.videoId }
        store.clearYouTubeHistory(visibleAccountIds)
        _ytAccountHistory.value = emptyList()
        showToast("Histórico do YouTube limpo")
    }

    fun resumeContinueItem(item: ContinueItem) {
        when (item.mediaType) {
            ContinueMediaType.MANGA -> {
                val mid = item.mangaId ?: return
                val chId = item.mangaChapterId ?: return
                val ch = MangaChapter(
                    id = chId,
                    number = item.mangaChapterNumber,
                    lang = item.mangaLang ?: "pt-br",
                    pagesCount = item.mangaTotalPages,
                    source = item.mangaSource ?: "mangadex",
                )
                openMangaReader(
                    mangaId = mid,
                    mangaTitle = item.title,
                    mangaCoverUrl = item.coverUrl,
                    chapter = ch,
                    allChaptersAsc = listOf(ch),
                    startPage = item.mangaPageIndex,
                )
                // Load full chapter list in background if online so Next/Prev chapter works!
                if (!offlineManager.offlineMode.value) {
                    viewModelScope.launch {
                        val detail = runCatching {
                            app.mangaProvider.mangaDetail(mid, item.mangaLang ?: "pt-br", item.mangaSource)
                        }.getOrNull() ?: return@launch
                        val asc = detail.chapters.reversed()
                        _readerSession.value = _readerSession.value?.let { cur ->
                            if (cur.mangaId == mid) cur.copy(allChaptersAsc = asc) else cur
                        }
                    }
                }
            }
            ContinueMediaType.ANIME -> {
                val epId = item.animeEpisodeId
                val offlineEp = epId?.let { id -> store.library.value.downloadedAnimes.firstOrNull { it.episodeId == id } }
                if (offlineEp != null && offlineManager.offlineMode.value) {
                    openOfflineAnimeEpisode(offlineEp, initialPositionMs = item.videoPositionMs)
                    return
                }
                val rawAnimeId = item.id.removePrefix("anime_")
                val anime = AnimeItem(
                    id = rawAnimeId,
                    source = item.animeSource ?: "otakulogia",
                    upstreamCid = item.animeCid ?: 0,
                    sfhdSeriesId = AnimeProvider.restoreSeriesId(rawAnimeId, item.animeSource, item.animeSfhdSeriesId),
                    title = item.title,
                    posterUrl = item.coverUrl,
                    audioMix = item.animeAudioPref,
                    malId = item.animeMalId,
                )
                val epNum = item.animeEpisodeNumber ?: 1
                val ep = AnimeEpisode(
                    id = item.animeEpisodeId ?: "ep_$epNum",
                    number = epNum,
                    audioType = item.animeAudioPref,
                )
                playAnimeEpisode(anime, ep, listOf(ep), initialPositionMs = item.videoPositionMs)
                viewModelScope.launch {
                    val detail = runCatching { app.animeProvider.fetchAnimeDetail(anime) }.getOrNull() ?: return@launch
                    _videoSession.value = _videoSession.value?.let { cur ->
                        val playing = cur.animeEpisode
                        if (cur.anime?.id != anime.id || playing == null) return@let cur
                        val episodes = ResumeEpisodeList.merge(
                            detail.episodes, playing, hasStoredId = item.animeEpisodeId != null,
                            idOf = { it.id }, numberOf = { it.number },
                        )
                        cur.copy(
                            anime = detail.anime,
                            animeEpisode = detail.episodes.firstOrNull { it.id == playing.id } ?: playing,
                            animeEpisodesList = episodes ?: cur.animeEpisodesList,
                        )
                    }
                }
            }
            ContinueMediaType.CINE -> {
                val url = item.cinePageUrl ?: return
                val rawCineId = item.cineId ?: item.id.removePrefix("cine_")
                val cine = CineItem(
                    id = rawCineId,
                    title = item.title,
                    pageUrl = url,
                    posterUrl = item.coverUrl,
                    isMovie = item.cineIsMovie,
                    imdbId = item.cineImdbId,
                )
                val epUrl = item.cineEpisodeUrl ?: url
                val epNum = item.cineEpisodeNumber ?: 1
                val ep = CineEpisode(
                    id = item.cineEpisodeId ?: "${rawCineId}_ep_$epNum",
                    seasonNumber = item.cineSeasonNumber ?: 1,
                    number = epNum,
                    title = item.cineEpisodeTitle,
                    pageUrl = epUrl,
                )
                playCineEpisode(cine, ep, listOf(ep), initialPositionMs = item.videoPositionMs)
                if (!item.cineIsMovie && !offlineManager.offlineMode.value) {
                    viewModelScope.launch {
                        val detail = runCatching {
                            app.cineProvider.fetchDetail(cine, store.settings.value.redecanaisEndpoint)
                        }.getOrNull() ?: return@launch
                        _videoSession.value = _videoSession.value?.let { cur ->
                            val playing = cur.cineEpisode
                            if (cur.cineItem?.id != cine.id || playing == null) return@let cur
                            val episodes = ResumeEpisodeList.merge(
                                detail.episodes, playing, hasStoredId = item.cineEpisodeId != null,
                                idOf = { it.id }, numberOf = { it.number },
                            )
                            cur.copy(
                                cineItem = detail.item.copy(
                                    imdbId = detail.item.imdbId ?: cur.cineItem?.imdbId,
                                    originalTitle = detail.item.originalTitle ?: cur.cineItem?.originalTitle,
                                    year = detail.item.year ?: cur.cineItem?.year,
                                ),
                                cineEpisode = detail.episodes.firstOrNull { it.id == playing.id } ?: playing,
                                cineEpisodesList = episodes ?: cur.cineEpisodesList,
                            )
                        }
                    }
                }
            }
            ContinueMediaType.YOUTUBE -> {
                val vid = item.ytVideoId ?: return
                playYouTubeVideo(
                    YouTubeVideo(
                        videoId = vid,
                        title = item.title,
                        channel = item.ytChannel ?: "YouTube",
                        thumbnailUrl = item.coverUrl,
                        lastPositionMs = item.videoPositionMs,
                        progressPercent = item.progressPercent,
                    ),
                    initialPosMs = item.videoPositionMs,
                )
            }
        }
    }

    /* ==================== Settings Actions ==================== */

    fun setAccent(accent: KairoAccent) = store.updateSettings { it.copy(accent = accent) }
    fun setMangaReadingMode(mode: MangaReadingMode) = store.updateSettings { it.copy(mangaReadingMode = mode) }

    fun setAudioQuality(quality: AudioQuality) {
        store.updateSettings { it.copy(audioQuality = quality) }
        mediaManager.state.value.currentTrack?.let { app.musicProvider.invalidateAudioCache(it.id) }
    }

    fun setHifiWifiOnly(enabled: Boolean) = store.updateSettings { it.copy(hifiWifiOnly = enabled) }
    fun setJiosaavn320Enabled(enabled: Boolean) {
        store.updateSettings { it.copy(jiosaavn320Enabled = enabled) }
        mediaManager.state.value.currentTrack?.let { app.musicProvider.invalidateAudioCache(it.id) }
    }
    fun setMusicEndpoint(endpoint: String) {
        store.updateSettings { it.copy(musicEndpoint = endpoint.trim()) }
        _hifiTestResult.value = null
        mediaManager.state.value.currentTrack?.let { app.musicProvider.invalidateAudioCache(it.id) }
        showToast(if (endpoint.isBlank()) "Servidor HiFi definido para automático" else "Servidor HiFi salvo")
    }

    fun checkSourceHealth() {
        if (_sourceHealthRunning.value) return
        if (offlineManager.offlineMode.value) {
            showToast("Modo offline ativo: conecte-se à internet para verificar as fontes")
            return
        }
        viewModelScope.launch {
            _sourceHealthRunning.value = true
            val cfg = store.settings.value
            val results = runCatching {
                sourceHealthChecker.checkAll(cfg.redecanaisEndpoint, cfg.musicEndpoint)
            }.getOrElse { t ->
                if (t is CancellationException) throw t
                KairoDiagnosticLog.record("HEALTH", "Falha ao verificar fontes", t)
                emptyList()
            }
            _sourceHealth.value = results
            _sourceHealthRunning.value = false
            val down = results.count { !it.ok }
            if (results.isNotEmpty()) {
                showToast(if (down == 0) "Todas as fontes respondendo" else "$down fonte(s) com problema · veja em Diagnóstico")
            }
        }
    }

    fun testHifiConnection(endpointInput: String) {
        if (_hifiTesting.value) return
        viewModelScope.launch {
            _hifiTesting.value = true
            val res = runCatching { app.musicProvider.testHifiConnection(endpointInput) }
                .getOrElse {
                    HifiDiagnosticResult(
                        ok = false,
                        endpointLabel = "HiFi",
                        message = "Falha inesperada ao testar conexão HiFi.",
                    )
                }
            _hifiTestResult.value = res
            _hifiTesting.value = false
        }
    }
    fun setCachePreset(preset: CachePreset) {
        store.updateSettings { it.copy(cachePreset = preset) }
        offlineManager.runSmartCacheMaintenance(force = false)
    }

    fun setAutoSmartCacheClean(enabled: Boolean) = store.updateSettings { it.copy(autoSmartCacheClean = enabled) }
    fun setSmartPrefetchEnabled(enabled: Boolean) {
        store.updateSettings { it.copy(smartPrefetchEnabled = enabled) }
        if (!enabled) app.smartPrefetcher.invalidateSession()
    }
    fun setVideoDownloadsWifiOnly(enabled: Boolean) = store.updateSettings { it.copy(videoDownloadsWifiOnly = enabled) }
    fun optimizeCacheNow() {
        offlineManager.runSmartCacheMaintenance(force = true) { freedBytes ->
            viewModelScope.launch {
                val mb = freedBytes / (1024L * 1024L)
                showToast(if (mb >= 1L) "Cache otimizado · $mb MB liberados" else "Cache otimizado")
            }
        }
    }
    fun clearHttpAndImageCaches() {
        offlineManager.clearHttpAndImageCaches {
            app.smartPrefetcher.invalidateSession()
            viewModelScope.launch { showToast("Cache temporário limpo") }
        }
    }
    fun setNormalizeAudio(enabled: Boolean) = store.updateSettings { it.copy(normalizeAudio = enabled) }
    fun setSoftAudioFade(enabled: Boolean) = store.updateSettings { it.copy(softAudioFade = enabled) }
    fun setLowPowerMode(enabled: Boolean) = store.updateSettings { it.copy(lowPowerMode = enabled) }

    fun saveCurrentQueueAsPlaylist() {
        val queue = mediaManager.state.value.queue
        if (queue.isEmpty()) return
        store.createPlaylistWithTracks("Fila · ${queue.size} faixas", queue)
        showToast("Fila salva como playlist (${queue.size} faixas)")
    }

    fun setVideoDataSaver(enabled: Boolean) = store.updateSettings { it.copy(videoDataSaver = enabled) }
    fun setAutoSkipIntro(enabled: Boolean) = store.updateSettings { it.copy(autoSkipIntro = enabled) }
    fun setShowCastButton(enabled: Boolean) = store.updateSettings { it.copy(showCastButton = enabled) }
    fun setUseDoh(enabled: Boolean) {
        store.updateSettings { it.copy(useDoh = enabled) }
        httpClient.clearDnsCache()
        app.cineProvider.resetSessionHost()
    }

    fun setPreferIpv4(enabled: Boolean) {
        store.updateSettings { it.copy(preferIpv4 = enabled) }
        httpClient.clearDnsCache()
    }

    fun setRedeCanaisEndpoint(endpoint: String) {
        val cleaned = endpoint.trim()
        val normalized = if (cleaned.isBlank()) "" else RedeCanaisParser.normalizeBaseUrl(cleaned)
        store.updateSettings { it.copy(redecanaisEndpoint = normalized) }
        httpClient.cache.clear()
        app.cineProvider.resetSessionHost()
        showToast(if (normalized.isBlank()) "Domínio RedeCanais padrão restaurado" else "Domínio RedeCanais salvo: $normalized")
        if (_activeTab.value == KairoTab.CINE || _cineCatalog.value.isNotEmpty()) {
            loadCineCatalog()
        }
    }

    private fun cineFailureMessage(err: Throwable?, fallback: String): String {
        val root = generateSequence(err) { it.cause }.lastOrNull() ?: err
        return when {
            root is java.net.UnknownHostException ->
                "Domínio do RedeCanais bloqueado ou indisponível no DNS atual. Ative o DNS Cloudflare (DoH) nos Ajustes ou informe um espelho."
            err is HttpException && (err.code == 403 || err.code == 503) ->
                "O RedeCanais bloqueou temporariamente o acesso (HTTP ${err.code} / Cloudflare). Aguarde um instante, troque de rede ou configure outro espelho nos Ajustes."
            root is java.net.SocketTimeoutException ->
                "O RedeCanais demorou para responder (timeout). Toque em Tentar Novamente."
            else -> fallback
        }
    }

    /* ==================== Cine (Filmes & Séries · RedeCanais) ==================== */

    fun loadCineCatalog(categoryId: String = _selectedCineCategoryId.value, fromUser: Boolean = false) {
        if (offlineManager.offlineMode.value) return
        val cat = cineCategories.firstOrNull { it.id == categoryId } ?: cineCategories.first()
        _selectedCineCategoryId.value = cat.id
        if (fromUser) {
            store.recordCategoryHabit("cine", cat.id)
        }
        lastCineSearchQuery = ""
        cineListJob?.cancel()
        cineListJob = viewModelScope.launch {
            _cineLoading.value = true
            _cineError.value = null
            val endpoint = store.settings.value.redecanaisEndpoint
            val res = runCatching { app.cineProvider.loadCatalog(cat, endpoint) }
                .onFailure { t -> KairoDiagnosticLog.record("CINE", "Erro catálogo '${cat.id}'", t) }
            ensureActive()
            val list = res.getOrDefault(emptyList())
            _cineCatalog.value = list
            _cineError.value = if (res.isFailure || list.isEmpty()) {
                cineFailureMessage(res.exceptionOrNull(), "Não foi possível carregar o catálogo do RedeCanais agora.")
            } else null
            noticeCineFallbackOnce(list)
            _cineLoading.value = false
            app.smartPrefetcher.prefetchCovers(
                catalogCovers = list.map { it.posterUrl },
                settings = store.settings.value,
                offlineMode = offlineManager.offlineMode.value,
                isWifi = offlineManager.isWifi.value,
            )
        }
    }

    fun searchCine(query: String) {
        lastCineSearchQuery = query.trim()
        if (query.isBlank()) {
            loadCineCatalog()
            return
        }
        if (offlineManager.offlineMode.value) return
        cineListJob?.cancel()
        cineListJob = viewModelScope.launch {
            _cineLoading.value = true
            _cineError.value = null
            val endpoint = store.settings.value.redecanaisEndpoint
            val res = runCatching { app.cineProvider.search(query, endpoint, 24) }
                .onFailure { t -> KairoDiagnosticLog.record("CINE", "Erro busca '$query'", t) }
            ensureActive()
            val list = res.getOrDefault(emptyList())
            _cineCatalog.value = list
            _cineError.value = if (res.isFailure) {
                cineFailureMessage(res.exceptionOrNull(), "Falha ao buscar títulos no RedeCanais. Tente novamente.")
            } else null
            noticeCineFallbackOnce(list)
            _cineLoading.value = false
        }
    }

    private var cineFallbackNoticeShown = false

    /** Avisa uma vez por sessão que os títulos vieram do catálogo alternativo (Cinemeta + Plenoflu). */
    private fun noticeCineFallbackOnce(list: List<CineItem>) {
        if (cineFallbackNoticeShown) return
        if (list.none { CinemetaFallback.isCinemetaItem(it.id) }) return
        cineFallbackNoticeShown = true
        showToast("Exibindo títulos do catálogo alternativo (fonte reserva)")
    }

    fun retryCine() {
        if (lastCineSearchQuery.isNotBlank()) searchCine(lastCineSearchQuery)
        else loadCineCatalog()
    }

    fun openOfflineCineDetail(entry: DownloadedCineEpisode) {
        val entries = store.library.value.downloadedCine
            .filter { it.cineId == entry.cineId }
            .sortedWith(compareBy({ it.seasonNumber }, { it.episodeNumber }))
        val episodes = entries.map { d ->
            CineEpisode(
                id = d.episodeId,
                seasonNumber = d.seasonNumber,
                number = d.episodeNumber,
                title = d.label.substringAfter("· ", "").takeIf { it.isNotBlank() },
                pageUrl = d.streamUrl,
                audioType = d.audioType,
            )
        }
        val seasons = episodes
            .map { it.seasonNumber }
            .distinct()
            .sorted()
            .map { s -> com.kairo.app.model.CineSeason(number = s, name = "Temporada $s") }
        val lib = store.library.value
        val knownPageUrl = lib.continueItems
            .firstOrNull { it.cineId == entry.cineId }
            ?.cinePageUrl
            ?.takeIf(::isWebDetailUrl)
            ?: lib.favorites.firstOrNull { it.id == entry.cineId }?.pageUrl?.takeIf(::isWebDetailUrl)
            ?: entry.streamUrl
        val cineItem = CineItem(
            id = entry.cineId,
            title = entry.cineTitle,
            originalTitle = entry.originalTitle,
            pageUrl = knownPageUrl,
            posterUrl = entry.coverUrl,
            isMovie = entry.isMovie,
            year = entry.year,
            audioLabel = entry.audioType,
            quality = entry.quality,
            runtimeMinutes = entry.runtimeMinutes,
            rating = entry.rating,
            synopsis = entry.synopsis,
            genres = entry.genres,
            director = entry.director,
            castSummary = entry.castSummary,
            imdbId = entry.imdbId,
        )
        lastCineDetailTarget = cineItem
        cineDetailJob?.cancel()
        _cineDetailLoading.value = false
        _cineDetailError.value = null
        _selectedCine.value = CineDetailData(
            item = cineItem,
            seasons = seasons,
            episodes = episodes,
            isMetadataEnriched = true,
        )
    }

    fun openCineDetail(item: CineItem) {
        if (offlineManager.offlineMode.value) {
            val cached = store.library.value.downloadedCine.firstOrNull { it.cineId == item.id }
            if (cached != null) {
                openOfflineCineDetail(cached)
                return
            }
        }
        lastCineDetailTarget = item
        _cineDetailLoading.value = true
        _cineDetailError.value = null
        _selectedCine.value = CineDetailData(item)
        cineDetailJob?.cancel()
        cineEnrichJob?.cancel()
        cineDetailJob = viewModelScope.launch {
            val endpoint = store.settings.value.redecanaisEndpoint
            // Estágio 1 (rápido): carrega página e libera botão Assistir/episódios sem esperar sinopse/IMDb.
            val res = runCatching { app.cineProvider.fetchDetail(item, endpoint, enrichMetadata = false) }
                .onFailure { t -> KairoDiagnosticLog.record("CINE", "Erro detalhe '${item.id}'", t) }
            ensureActive()
            val detail = res.getOrNull()
            if (detail != null) {
                // Só desvia para Otaku quando a página não tem o que tocar aqui:
                // uma série com episódios abre no Cine mesmo marcada como anime.
                if (detail.isAnimeTagged && detail.episodes.isEmpty()) {
                    _selectedCine.value = null
                    _cineDetailError.value = null
                    showToast("Este título é um Anime — abrindo em Otaku")
                    tapNav(KairoTab.OTAKU)
                    searchAnimes(detail.item.title)
                } else {
                    _selectedCine.value = detail
                    _cineDetailError.value = if (detail.episodes.isEmpty()) {
                        "Nenhum vídeo ou episódio encontrado nesta página."
                    } else null
                    app.smartPrefetcher.prefetchCovers(
                        catalogCovers = detail.recommendations.map { it.posterUrl },
                        settings = store.settings.value,
                        offlineMode = offlineManager.offlineMode.value,
                        isWifi = offlineManager.isWifi.value,
                    )
                    // Estágio 2 (background não-bloqueante): enriquece sinopse PT-BR, nota e imdbId.
                    if (!detail.isMetadataEnriched) {
                        cineEnrichJob = viewModelScope.launch {
                            val enriched = runCatching {
                                app.cineProvider.enrichDetail(detail, endpoint)
                            }.onFailure { if (it is CancellationException) throw it }.getOrNull()
                                ?: return@launch
                            ensureActive()
                            if (_selectedCine.value?.item?.id == detail.item.id) {
                                _selectedCine.value = enriched
                            }
                            // Se o usuário já clicou em Assistir antes do estágio 2 terminar,
                            // propaga imdbId/título original para a sessão ativa do player.
                            _videoSession.value = _videoSession.value?.let { s ->
                                if (s.mediaType == ContinueMediaType.CINE && s.cineItem?.id == detail.item.id) {
                                    val curItem = s.cineItem
                                    s.copy(
                                        cineItem = curItem.copy(
                                            imdbId = curItem.imdbId ?: enriched.item.imdbId,
                                            originalTitle = curItem.originalTitle ?: enriched.item.originalTitle,
                                            year = curItem.year ?: enriched.item.year,
                                            runtimeMinutes = curItem.runtimeMinutes ?: enriched.item.runtimeMinutes,
                                        ),
                                    )
                                } else s
                            }
                        }
                    }
                }
            } else {
                _cineDetailError.value = cineFailureMessage(res.exceptionOrNull(), "Falha ao carregar detalhes do RedeCanais.")
            }
            _cineDetailLoading.value = false
        }
    }

    fun retryCineDetail() {
        lastCineDetailTarget?.let { openCineDetail(it) }
    }

    fun closeCineDetail() {
        cineDetailJob?.cancel()
        cineEnrichJob?.cancel()
        _cineDetailLoading.value = false
        _selectedCine.value = null
    }

    fun openOfflineCineEpisode(entry: DownloadedCineEpisode, initialPositionMs: Long = 0L) {
        val cineEpisodes = store.library.value.downloadedCine
            .filter { it.cineId == entry.cineId }
            .sortedWith(compareBy({ it.seasonNumber }, { it.episodeNumber }))
            .map { d ->
                CineEpisode(
                    id = d.episodeId,
                    seasonNumber = d.seasonNumber,
                    number = d.episodeNumber,
                    title = d.label.substringAfter("· ", "").takeIf { it.isNotBlank() },
                    pageUrl = d.streamUrl,
                    audioType = d.audioType,
                )
            }
        val cine = CineItem(
            id = entry.cineId,
            title = entry.cineTitle,
            pageUrl = entry.streamUrl,
            posterUrl = entry.coverUrl,
            isMovie = entry.isMovie,
            audioLabel = entry.audioType,
        )
        val ep = cineEpisodes.firstOrNull { it.id == entry.episodeId } ?: CineEpisode(
            id = entry.episodeId,
            seasonNumber = entry.seasonNumber,
            number = entry.episodeNumber,
            title = entry.label.substringAfter("· ", "").takeIf { it.isNotBlank() },
            pageUrl = entry.streamUrl,
            audioType = entry.audioType,
        )
        playCineEpisode(cine, ep, cineEpisodes, initialPositionMs)
    }

    fun playCineEpisode(
        item: CineItem,
        episode: CineEpisode,
        allEpisodes: List<CineEpisode>,
        initialPositionMs: Long = 0L,
    ) {
        val sessionTitle = if (item.isMovie) {
            item.title
        } else {
            "${item.title} — T${episode.seasonNumber}:E${"%02d".format(episode.number)}"
        }
        val cachedEntry = store.library.value.downloadedCine.firstOrNull { it.episodeId == episode.id }
        if (cachedEntry != null) {
            mediaManager.acquireVideoFocus(sessionTitle, "CINE")
            val subText = cachedEntry.subtitlePath?.let(::File)
                ?.takeIf { it.exists() }
                ?.let { runCatching { it.readText(Charsets.UTF_8) }.getOrNull() }
            val offlineCand = VideoStreamCandidate(
                label = "OFFLINE · KAIRO CACHE",
                provider = "offline_cache",
                url = cachedEntry.streamUrl,
                headers = cachedEntry.referer?.let { mapOf("Referer" to it) } ?: emptyMap(),
                isHls = cachedEntry.isHls,
                subtitleVttText = subText,
                cacheKey = cachedEntry.cacheKey,
            )
            _videoSession.value = VideoPlayerSession(
                mediaType = ContinueMediaType.CINE,
                title = sessionTitle,
                sourceBadge = "OFFLINE · CINE",
                streams = listOf(offlineCand),
                initialPositionMs = initialPositionMs,
                cineItem = item,
                cineEpisode = episode,
                cineEpisodesList = allEpisodes,
                isLoading = false,
            )
            return
        }
        if (offlineManager.offlineMode.value) {
            showToast("Modo offline ativo: conecte-se à internet para assistir")
            return
        }
        val badge = listOfNotNull(
            "CINE",
            episode.audioType ?: item.audioLabel,
            item.quality,
        ).joinToString(" · ")
        mediaManager.acquireVideoFocus(sessionTitle, "CINE")
        _videoSession.value = VideoPlayerSession(
            mediaType = ContinueMediaType.CINE,
            title = sessionTitle,
            sourceBadge = badge,
            streams = emptyList(),
            initialPositionMs = initialPositionMs,
            cineItem = item,
            cineEpisode = episode,
            cineEpisodesList = allEpisodes,
            isLoading = true,
        )
        viewModelScope.launch {
            val cfg = store.settings.value
            val res = runCatching {
                app.cineProvider.resolveStreamCandidates(
                    pageUrl = episode.pageUrl,
                    endpointOverride = cfg.redecanaisEndpoint,
                    audioPref = cfg.animeAudioPref,
                    imdbId = item.imdbId,
                    isMovie = item.isMovie,
                    seasonNumber = episode.seasonNumber,
                    episodeNumber = episode.number,
                    title = item.title,
                    originalTitle = item.originalTitle,
                    year = item.year,
                )
            }.onFailure { t ->
                KairoDiagnosticLog.record("CINE", "Falha stream '${item.title}'", t)
            }
            val streams = res.getOrDefault(emptyList()).ifEmpty {
                // Penúltima reserva: filme/episódio inteiro publicado no YouTube.
                runCatching { resolveCineViaYouTube(item, episode) }
                    .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
                    .getOrNull().orEmpty()
            }
            val cur = _videoSession.value ?: return@launch
            if (cur.mediaType == ContinueMediaType.CINE && cur.cineEpisode?.id == episode.id) {
                _videoSession.value = if (streams.isEmpty()) {
                    val verifyUrl = app.cineProvider.verificationPageUrl(
                        pageUrl = episode.pageUrl,
                        imdbId = item.imdbId,
                        isMovie = item.isMovie,
                        season = episode.seasonNumber,
                        episode = episode.number,
                        title = item.title,
                        originalTitle = item.originalTitle,
                        year = item.year,
                    )
                    cur.copy(
                        isLoading = false,
                        error = if (verifyUrl != null) {
                            "As fontes automáticas não têm este título. Dá para tentar pelos servidores com verificação."
                        } else {
                            "Nenhuma fonte tem este título no momento. Tente de novo mais tarde ou escolha outro."
                        },
                        verifyPageUrl = verifyUrl,
                    )
                } else {
                    cur.copy(streams = streams, isLoading = false, error = null)
                }
            }
        }
    }

    fun toggleFavoriteCine(item: CineItem) {
        val lib = store.library.value
        val cleanPageUrl = item.pageUrl.takeIf(::isWebDetailUrl)
            ?: lib.continueItems.firstOrNull { it.cineId == item.id }?.cinePageUrl?.takeIf(::isWebDetailUrl)
            ?: lib.favorites.firstOrNull { it.id == item.id }?.pageUrl?.takeIf(::isWebDetailUrl)
            ?: item.pageUrl
        val added = store.toggleFavorite(
            FavoriteItem(
                id = item.id,
                mediaType = ContinueMediaType.CINE,
                title = item.title,
                subtitle = listOfNotNull(
                    if (item.isMovie) "Filme" else "Série",
                    item.audioLabel,
                    item.year?.toString(),
                ).joinToString(" · "),
                coverUrl = item.posterUrl,
                source = "redecanais",
                pageUrl = cleanPageUrl,
                isMovie = item.isMovie,
            ),
        )
        showToast(if (added) "Adicionado aos Favoritos" else "Removido dos Favoritos")
    }
    fun setNotifyNewReleases(enabled: Boolean) {
        store.updateSettings { it.copy(notifyNewReleases = enabled) }
        KairoReleaseMonitor.syncBackgroundSchedule(app, enabled)
    }

    fun exportLibraryBackupJson(): String = store.exportBackupJson(BuildConfig.VERSION_NAME)

    fun importLibraryBackupJson(rawJson: String): Boolean {
        val summary = store.importBackupJson(rawJson)
        return if (summary != null) {
            showToast("Backup restaurado · ${summary.favorites} favs · ${summary.playlists} playlists")
            true
        } else {
            showToast("Arquivo de backup inválido", persistent = true)
            false
        }
    }

    fun checkFavoriteReleases(manual: Boolean = false) {
        if (releaseCheckJob?.isActive == true) return
        if (!manual && (!store.settings.value.notifyNewReleases || offlineManager.offlineMode.value)) return

        releaseCheckJob = viewModelScope.launch {
            if (manual) _releaseCheckStatus.value = "Verificando favoritos e podcasts..."
            val res = KairoReleaseMonitor.checkAll(
                store = store,
                animeProvider = app.animeProvider,
                mangaProvider = app.mangaProvider,
                musicProvider = app.musicProvider,
                notifications = app.notifications,
            )
            if (manual) {
                _releaseCheckStatus.value = when {
                    res.targetsChecked == 0 -> "Favorite animes/mangás ou siga podcasts para receber alertas."
                    res.alertsCount == 0 -> "Tudo em dia (${res.targetsChecked} itens verificados)."
                    else -> "${res.alertsCount} novidade(s) encontrada(s)!"
                }
            }
        }
    }

    fun toggleFavoriteAnime(anime: AnimeItem) {
        val added = store.toggleFavorite(
            FavoriteItem(
                id = anime.id,
                mediaType = ContinueMediaType.ANIME,
                title = anime.title,
                subtitle = listOfNotNull(anime.audioMix, anime.year?.toString()).joinToString(" · "),
                coverUrl = anime.posterUrl,
                source = anime.source,
                numericCid = anime.upstreamCid,
            ),
        )
        showToast(if (added) "Adicionado aos Favoritos" else "Removido dos Favoritos")
    }

    fun toggleFavoriteManga(manga: MangaItem) {
        val added = store.toggleFavorite(
            FavoriteItem(
                id = manga.id,
                mediaType = ContinueMediaType.MANGA,
                title = manga.title,
                subtitle = mangaStatusPt(manga.status) ?: "Mangá",
                coverUrl = manga.coverUrl,
                source = _selectedManga.value?.takeIf { it.manga.id == manga.id }?.source
                    ?: WpMangaHelper.parseItemId(manga.id)?.first?.sourceId
                    ?: "mangadex",
            ),
        )
        showToast(if (added) "Adicionado aos Favoritos" else "Removido dos Favoritos")
    }
}
