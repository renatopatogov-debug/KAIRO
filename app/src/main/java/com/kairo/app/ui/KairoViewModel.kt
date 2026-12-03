package com.kairo.app.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.kairo.app.KairoApplication
import com.kairo.app.core.OfflineTabPolicy
import com.kairo.app.model.AnimeAudioPref
import com.kairo.app.model.AnimeEpisode
import com.kairo.app.model.AnimeItem
import com.kairo.app.model.AnimeSeason
import com.kairo.app.model.ContinueItem
import com.kairo.app.model.ContinueMediaType
import com.kairo.app.model.DownloadedMangaChapter
import com.kairo.app.model.FavoriteItem
import com.kairo.app.model.FollowedChannel
import com.kairo.app.model.KairoAccent
import com.kairo.app.model.KairoTab
import com.kairo.app.model.MangaChapter
import com.kairo.app.model.MangaItem
import com.kairo.app.model.MangaReadingMode
import com.kairo.app.model.MusicTrack
import com.kairo.app.model.SkipTimes
import com.kairo.app.model.VideoStreamCandidate
import com.kairo.app.model.YouTubeVideo
import com.kairo.app.providers.AnimeCategory
import com.kairo.app.providers.AnimeDetailData
import com.kairo.app.providers.CloudMusicPlaylist
import com.kairo.app.providers.MangaDetailData
import com.kairo.app.providers.MangaFilter
import com.kairo.app.providers.YouTubeParser
import com.kairo.app.ui.views.MusicCollectionCard
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import java.io.File

data class VideoPlayerSession(
    val mediaType: ContinueMediaType, // ANIME or YOUTUBE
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
    val ytVideo: YouTubeVideo? = null,
    val isLoading: Boolean = false,
    val error: String? = null,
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
 * Estado da Busca Global (Omni-Search). É dedicado e NÃO sobrescreve os
 * estados de busca por aba (catálogo de animes/mangás, busca de YouTube etc.),
 * permitindo uma consulta paralela sem poluir as abas.
 */
data class OmniSearchState(
    val query: String = "",
    val isLoading: Boolean = false,
    val continueItems: List<ContinueItem> = emptyList(),
    val favorites: List<FavoriteItem> = emptyList(),
    val savedTracks: List<MusicTrack> = emptyList(),
    val downloadedChapters: List<DownloadedMangaChapter> = emptyList(),
    val youtube: List<YouTubeVideo> = emptyList(),
    val animes: List<AnimeItem> = emptyList(),
    val mangas: List<MangaItem> = emptyList(),
    val music: List<MusicTrack> = emptyList(),
)

class KairoViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as KairoApplication
    val store = app.store
    val googleAuth = app.googleAuth
    val offlineManager = app.offlineManager
    val mediaManager = app.mediaManager
    val httpClient = app.httpClient

    private val _activeTab = MutableStateFlow(KairoTab.HOME)
    val activeTab: StateFlow<KairoTab> = _activeTab.asStateFlow()

    // Overlays
    private val _settingsOpen = MutableStateFlow(false)
    val settingsOpen: StateFlow<Boolean> = _settingsOpen.asStateFlow()

    private val _googleLoginOpen = MutableStateFlow(false)
    val googleLoginOpen: StateFlow<Boolean> = _googleLoginOpen.asStateFlow()

    // Omni-Search (Busca Global)
    private val _omniSearchOpen = MutableStateFlow(false)
    val omniSearchOpen: StateFlow<Boolean> = _omniSearchOpen.asStateFlow()

    private val _omniResults = MutableStateFlow(OmniSearchState())
    val omniResults: StateFlow<OmniSearchState> = _omniResults.asStateFlow()

    private val _selectedAnime = MutableStateFlow<AnimeDetailData?>(null)
    val selectedAnime: StateFlow<AnimeDetailData?> = _selectedAnime.asStateFlow()

    private val _animeDetailLoading = MutableStateFlow(false)
    val animeDetailLoading: StateFlow<Boolean> = _animeDetailLoading.asStateFlow()

    private val _selectedManga = MutableStateFlow<MangaDetailData?>(null)
    val selectedManga: StateFlow<MangaDetailData?> = _selectedManga.asStateFlow()

    private val _mangaDetailLoading = MutableStateFlow(false)
    val mangaDetailLoading: StateFlow<Boolean> = _mangaDetailLoading.asStateFlow()

    private val _videoSession = MutableStateFlow<VideoPlayerSession?>(null)
    val videoSession: StateFlow<VideoPlayerSession?> = _videoSession.asStateFlow()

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
    private val _ytSearchResults = MutableStateFlow<List<YouTubeVideo>>(emptyList())
    val ytSearchResults: StateFlow<List<YouTubeVideo>> = _ytSearchResults.asStateFlow()
    private val _ytChannelResults = MutableStateFlow<List<FollowedChannel>>(emptyList())
    val ytChannelResults: StateFlow<List<FollowedChannel>> = _ytChannelResults.asStateFlow()
    private val _ytLoading = MutableStateFlow(false)
    val ytLoading: StateFlow<Boolean> = _ytLoading.asStateFlow()

    // Tab Data: Animes
    private val _animeCatalog = MutableStateFlow<List<AnimeItem>>(emptyList())
    val animeCatalog: StateFlow<List<AnimeItem>> = _animeCatalog.asStateFlow()
    private val _animeCategories = MutableStateFlow<List<AnimeCategory>>(emptyList())
    val animeCategories: StateFlow<List<AnimeCategory>> = _animeCategories.asStateFlow()
    private val _selectedAnimeCategoryId = MutableStateFlow<String?>(null)
    val selectedAnimeCategoryId: StateFlow<String?> = _selectedAnimeCategoryId.asStateFlow()
    private val _animeLoading = MutableStateFlow(false)
    val animeLoading: StateFlow<Boolean> = _animeLoading.asStateFlow()

    // Tab Data: Mangas
    private val _mangaCatalog = MutableStateFlow<List<MangaItem>>(emptyList())
    val mangaCatalog: StateFlow<List<MangaItem>> = _mangaCatalog.asStateFlow()
    private val _mangaFilter = MutableStateFlow(MangaFilter())
    val mangaFilter: StateFlow<MangaFilter> = _mangaFilter.asStateFlow()
    private val _mangaLoading = MutableStateFlow(false)
    val mangaLoading: StateFlow<Boolean> = _mangaLoading.asStateFlow()

    // Tab Data: Music
    private val _musicSearchResults = MutableStateFlow<List<MusicTrack>>(emptyList())
    val musicSearchResults: StateFlow<List<MusicTrack>> = _musicSearchResults.asStateFlow()
    private val _musicCloudPlaylists = MutableStateFlow<List<CloudMusicPlaylist>>(emptyList())
    val musicCloudPlaylists: StateFlow<List<CloudMusicPlaylist>> = _musicCloudPlaylists.asStateFlow()
    private val _musicAccountLikedTracks = MutableStateFlow<List<MusicTrack>>(emptyList())
    val musicAccountLikedTracks: StateFlow<List<MusicTrack>> = _musicAccountLikedTracks.asStateFlow()
    private val _musicLoading = MutableStateFlow(false)
    val musicLoading: StateFlow<Boolean> = _musicLoading.asStateFlow()
    private val _musicImportingPlaylist = MutableStateFlow(false)
    val musicImportingPlaylist: StateFlow<Boolean> = _musicImportingPlaylist.asStateFlow()

    // Offline nav counts
    private val _offlineCounts = MutableStateFlow<Map<KairoTab, Int>>(emptyMap())
    val offlineCounts: StateFlow<Map<KairoTab, Int>> = _offlineCounts.asStateFlow()

    init {
        viewModelScope.launch {
            combine(store.library, offlineManager.offlineMode) { lib, isOffline ->
                val counts = OfflineTabPolicy.tabCounts(
                    offlineYoutubeCount = 0,
                    offlineAnimeCount = 0,
                    offlineMangaCount = lib.downloadedChapters.map { it.mangaId }.distinct().size,
                    offlineMusicCount = lib.downloadedAudio.size,
                )
                counts to isOffline
            }.collect { (counts, isOffline) ->
                _offlineCounts.value = counts
                val redirected = OfflineTabPolicy.redirectTabIfEmpty(isOffline, _activeTab.value, counts)
                if (redirected != _activeTab.value) {
                    _activeTab.value = redirected
                }
                // Auto-hydrate catalogs when coming back online if they were empty during offline launch
                if (!isOffline) {
                    if (_animeCatalog.value.isEmpty() && !_animeLoading.value) loadAnimeCatalog(resetCategory = false)
                    if (_animeCategories.value.isEmpty()) loadAnimeCategories()
                    if (_mangaCatalog.value.isEmpty() && !_mangaLoading.value) loadMangaCatalog()
                    if (_ytFeed.value.isEmpty() && !_ytLoading.value &&
                        (googleAuth.state.value.isConnected || store.library.value.followedChannels.isNotEmpty())
                    ) {
                        if (googleAuth.state.value.isConnected) syncGoogleAccount() else refreshYouTubeFeeds()
                    }
                }
            }
        }
        loadInitialCatalogs()
    }

    private fun loadInitialCatalogs() {
        loadAnimeCatalog(resetCategory = false)
        loadAnimeCategories()
        loadMangaCatalog()
        refreshYouTubeFeeds()
        if (googleAuth.state.value.isConnected) {
            syncGoogleAccount()
        }
    }

    /* ==================== Navigation & Overlays ==================== */

    fun tapNav(tab: KairoTab) {
        _activeTab.value = tab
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
        googleAuth.signOut()
        _ytAccountHistory.value = emptyList()
        _ytAccountWatchLater.value = emptyList()
        _musicCloudPlaylists.value = emptyList()
        _musicAccountLikedTracks.value = emptyList()
        refreshYouTubeFeeds()
    }

    fun syncGoogleAccount() {
        if (offlineManager.offlineMode.value) return
        val cookie = googleAuth.state.value.cookieHeader
        if (cookie.isBlank()) return
        refreshYouTubeFeeds()
        viewModelScope.launch {
            coroutineScope {
                val histTask = async { runCatching { app.youtubeProvider.fetchAccountHistory(cookie) }.getOrDefault(emptyList()) }
                val wlTask = async { runCatching { app.youtubeProvider.fetchAccountWatchLater(cookie) }.getOrDefault(emptyList()) }
                val plTask = async { runCatching { app.musicProvider.fetchAccountPlaylists(cookie) }.getOrDefault(emptyList()) }
                val likedTask = async { runCatching { app.musicProvider.fetchAccountLikedSongs(cookie) }.getOrDefault(emptyList()) }
                _ytAccountHistory.value = histTask.await()
                _ytAccountWatchLater.value = wlTask.await()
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
                val ytTask = async {
                    runCatching { app.youtubeProvider.search(q, cfg.youtubeEndpoint, cfg.youtubeMode) }.getOrNull()
                }
                val animeTask = async {
                    runCatching { app.animeProvider.searchAnimes(q, 12) }.getOrDefault(emptyList())
                }
                val mangaTask = async {
                    runCatching { app.mangaProvider.searchMangas(q, 0, 12) }.getOrDefault(emptyList())
                }
                val musicTask = async {
                    runCatching { app.musicProvider.searchMusic(q, cfg.musicEndpoint, cfg.youtubeEndpoint) }.getOrDefault(emptyList())
                }
                val yt = ytTask.await()
                val cur = _omniResults.value
                if (cur.query == q) {
                    _omniResults.value = cur.copy(
                        isLoading = false,
                        youtube = yt?.videos ?: emptyList(),
                        animes = animeTask.await(),
                        mangas = mangaTask.await(),
                        music = musicTask.await(),
                    )
                }
            }
        }
    }

    /* ==================== YouTube ==================== */