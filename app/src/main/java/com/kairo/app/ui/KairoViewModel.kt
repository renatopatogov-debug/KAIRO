package com.kairo.app.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.kairo.app.KairoApplication
import com.kairo.app.core.OfflineTabPolicy
import com.kairo.app.model.AnimeAudioPref
import com.kairo.app.model.AnimeEpisode
import com.kairo.app.model.AnimeItem
import com.kairo.app.model.ContinueItem
import com.kairo.app.model.ContinueMediaType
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
import com.kairo.app.model.YouTubeProviderMode
import com.kairo.app.model.YouTubeVideo
import com.kairo.app.providers.AnimeCategory
import com.kairo.app.providers.AnimeDetailData
import com.kairo.app.providers.MangaDetailData
import com.kairo.app.providers.MangaFilter
import com.kairo.app.providers.YouTubeParser
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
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

data class OmniSearchResult(
    val id: String,
    val tab: KairoTab,
    val badge: String,
    val title: String,
    val subtitle: String,
    val manga: MangaItem? = null,
    val anime: AnimeItem? = null,
    val ytVideo: YouTubeVideo? = null,
    val musicTrack: MusicTrack? = null,
)

class KairoViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as KairoApplication
    val store = app.store
    val offlineManager = app.offlineManager
    val mediaManager = app.mediaManager
    val httpClient = app.httpClient

    private val _activeTab = MutableStateFlow(KairoTab.HOME)
    val activeTab: StateFlow<KairoTab> = _activeTab.asStateFlow()

    private var lastNavTapTab: KairoTab? = null
    private var lastNavTapTime: Long = 0L

    // Overlays
    private val _searchOpen = MutableStateFlow(false)
    val searchOpen: StateFlow<Boolean> = _searchOpen.asStateFlow()

    private val _settingsOpen = MutableStateFlow(false)
    val settingsOpen: StateFlow<Boolean> = _settingsOpen.asStateFlow()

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

    // Tab Data: YouTube
    private val _ytFeed = MutableStateFlow<List<YouTubeVideo>>(emptyList())
    val ytFeed: StateFlow<List<YouTubeVideo>> = _ytFeed.asStateFlow()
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
    private val _musicLoading = MutableStateFlow(false)
    val musicLoading: StateFlow<Boolean> = _musicLoading.asStateFlow()

    // Omni Search
    private val _omniResults = MutableStateFlow<List<OmniSearchResult>>(emptyList())
    val omniResults: StateFlow<List<OmniSearchResult>> = _omniResults.asStateFlow()
    private val _omniSearching = MutableStateFlow(false)
    val omniSearching: StateFlow<Boolean> = _omniSearching.asStateFlow()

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
            }
        }
        loadInitialCatalogs()
    }

    private fun loadInitialCatalogs() {
        loadAnimeCatalog(resetCategory = false)
        loadAnimeCategories()
        loadMangaCatalog()
        refreshYouTubeFeeds()
    }

    /* ==================== Navigation & Microinteractions ==================== */

    fun tapNav(tab: KairoTab) {
        val now = System.currentTimeMillis()
        if (tab == _activeTab.value && lastNavTapTab == tab && (now - lastNavTapTime) < 350L) {
            lastNavTapTab = null
            lastNavTapTime = 0L
            openSearch()
            return
        }
        lastNavTapTab = tab
        lastNavTapTime = now
        _activeTab.value = tab
    }

    fun goHome() {
        _activeTab.value = KairoTab.HOME
    }

    fun toggleOfflineMode() {
        offlineManager.toggleOfflineMode()
    }

    fun openSearch() {
        _searchOpen.value = true
        runOmniSearch("")
    }

    fun closeSearch() {
        _searchOpen.value = false
    }

    fun openSettings() {
        offlineManager.refreshStorageStats()
        _settingsOpen.value = true
    }

    fun closeSettings() {
        _settingsOpen.value = false
    }

    /* ==================== YouTube ==================== */

    fun refreshYouTubeFeeds() {
        if (offlineManager.offlineMode.value) return
        val channels = store.library.value.followedChannels
        if (channels.isEmpty()) {
            _ytFeed.value = emptyList()
            return
        }
        viewModelScope.launch {
            _ytLoading.value = true
            val list = coroutineScope {
                channels.take(12).map { ch ->
                    async { app.youtubeProvider.fetchChannelFeed(ch.channelId).take(5) }
                }.awaitAll().flatten()
            }.sortedByDescending { it.publishedText }
            _ytFeed.value = list
            _ytLoading.value = false
        }
    }

    fun searchYouTube(query: String) {
        if (query.isBlank()) {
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
        viewModelScope.launch {
            _ytLoading.value = true
            val cfg = store.settings.value
            val res = runCatching {
                app.youtubeProvider.search(query, cfg.youtubeEndpoint, cfg.youtubeMode)
            }.getOrNull()
            _ytSearchResults.value = res?.videos ?: emptyList()
            _ytChannelResults.value = res?.channels ?: emptyList()
            _ytLoading.value = false
        }
    }

    fun followChannelByInput(input: String) {
        if (input.isBlank()) return
        viewModelScope.launch {
            _ytLoading.value = true
            val ch = app.youtubeProvider.resolveChannel(input, store.settings.value.youtubeEndpoint)
            if (ch != null) {
                store.toggleFollowChannel(ch)
                refreshYouTubeFeeds()
            }
            _ytLoading.value = false
        }
    }

    fun toggleFollowChannel(channel: FollowedChannel) {
        store.toggleFollowChannel(channel)
        refreshYouTubeFeeds()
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
            val streams = app.youtubeProvider.resolveVideoStreams(
                video.videoId,
                cfg.youtubeEndpoint,
                cfg.youtubeMode,
            )
            val cur = _videoSession.value ?: return@launch
            if (cur.ytVideo?.videoId == video.videoId) {
                _videoSession.value = if (streams.isEmpty()) {
                    cur.copy(isLoading = false, error = "Nenhum stream encontrado para este vídeo. Verifique a instância Piped/Invidious nos Ajustes.")
                } else {
                    cur.copy(streams = streams, isLoading = false, error = null)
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

    fun loadAnimeCatalog(categoryId: String? = _selectedAnimeCategoryId.value, resetCategory: Boolean = false) {
        if (offlineManager.offlineMode.value) return
        val cat = if (resetCategory) null else categoryId
        _selectedAnimeCategoryId.value = cat
        viewModelScope.launch {
            _animeLoading.value = true
            val pref = store.settings.value.animeAudioPref
            _animeCatalog.value = if (cat != null) {
                app.animeProvider.fetchByCategory(cat, 0, 24, pref)
            } else {
                app.animeProvider.fetchLatest(0, 24, pref)
            }
            _animeLoading.value = false
        }
    }

    fun setAnimeAudioPref(pref: AnimeAudioPref) {
        store.updateSettings { it.copy(animeAudioPref = pref) }
        loadAnimeCatalog()
    }

    fun searchAnimes(query: String) {
        if (query.isBlank()) {
            loadAnimeCatalog()
            return
        }
        viewModelScope.launch {
            _animeLoading.value = true
            _animeCatalog.value = app.animeProvider.searchAnimes(query, 24)
            _animeLoading.value = false
        }
    }

    fun openAnimeDetail(item: AnimeItem, upstreamTid: Int? = null) {
        _animeDetailLoading.value = true
        _selectedAnime.value = AnimeDetailData(item, emptyList(), emptyList())
        viewModelScope.launch {
            val detail = runCatching { app.animeProvider.fetchAnimeDetail(item, upstreamTid) }.getOrNull()
            if (detail != null) {
                _selectedAnime.value = detail
            }
            _animeDetailLoading.value = false
        }
    }

    fun closeAnimeDetail() {
        _selectedAnime.value = null
    }

    fun playAnimeEpisode(
        anime: AnimeItem,
        episode: AnimeEpisode,
        allEpisodes: List<AnimeEpisode>,
        initialPositionMs: Long = 0L,
    ) {
        mediaManager.acquireVideoFocus("${anime.title} · Ep. ${episode.number}", "ANIME")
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
            val streamsTask = async { app.animeProvider.resolveEpisodeStreams(anime, episode) }
            val skipTask = async {
                anime.malId?.let { malId -> app.animeProvider.aniSkip.fetchSkipTimes(malId, episode.number) }
            }
            val streams = streamsTask.await()
            val skips = skipTask.await()
            val cur = _videoSession.value ?: return@launch
            if (cur.animeEpisode?.id == episode.id) {
                _videoSession.value = if (streams.isEmpty()) {
                    cur.copy(isLoading = false, error = "Nenhuma fonte de vídeo disponível para este episódio.")
                } else {
                    cur.copy(streams = streams, skipTimes = skips, isLoading = false, error = null)
                }
            }
        }
    }

    fun selectVideoStream(index: Int) {
        val cur = _videoSession.value ?: return
        if (index in cur.streams.indices) {
            _videoSession.value = cur.copy(selectedStreamIdx = index)
        }
    }

    fun saveVideoProgress(positionMs: Long, durationMs: Long) {
        val cur = _videoSession.value ?: return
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

    fun closeVideoPlayer() {
        _videoSession.value = null
        mediaManager.releaseVideoFocus()
    }

    /* ==================== Mangas ==================== */

    fun loadMangaCatalog(filter: MangaFilter = _mangaFilter.value) {
        if (offlineManager.offlineMode.value) return
        _mangaFilter.value = filter
        viewModelScope.launch {
            _mangaLoading.value = true
            _mangaCatalog.value = app.mangaProvider.popularMangas(0, 24, filter)
            _mangaLoading.value = false
        }
    }

    fun searchMangas(query: String) {
        if (query.isBlank()) {
            loadMangaCatalog()
            return
        }
        viewModelScope.launch {
            _mangaLoading.value = true
            _mangaCatalog.value = app.mangaProvider.searchMangas(query, 0, 24, _mangaFilter.value.copy(sort = "relevance"))
            _mangaLoading.value = false
        }
    }

    fun openMangaDetail(manga: MangaItem, lang: String = "pt-br", forceSource: String? = null) {
        _mangaDetailLoading.value = true
        _selectedManga.value = MangaDetailData(
            manga = manga,
            author = null,
            chapters = emptyList(),
            source = forceSource ?: "mangadex",
            loadedLang = lang,
            langTotals = emptyMap(),
        )
        viewModelScope.launch {
            val detail = runCatching { app.mangaProvider.mangaDetail(manga.id, lang, forceSource) }.getOrNull()
            if (detail != null) {
                _selectedManga.value = detail
            }
            _mangaDetailLoading.value = false
        }
    }

    fun switchMangaLanguage(lang: String) {
        val cur = _selectedManga.value ?: return
        openMangaDetail(cur.manga, lang = lang, forceSource = null)
    }

    fun switchMangaKakaFallback() {
        val cur = _selectedManga.value ?: return
        openMangaDetail(cur.manga, lang = "en", forceSource = "kakamanga")
    }

    fun closeMangaDetail() {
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

    /* ==================== Music ==================== */

    fun searchMusic(query: String) {
        if (query.isBlank()) {
            _musicSearchResults.value = emptyList()
            return
        }
        viewModelScope.launch {
            _musicLoading.value = true
            val cfg = store.settings.value
            _musicSearchResults.value = app.musicProvider.searchMusic(query, cfg.musicEndpoint, cfg.youtubeEndpoint)
            _musicLoading.value = false
        }
    }

    /* ==================== Resume From Home ==================== */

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
                val anime = AnimeItem(
                    id = item.id.removePrefix("anime_"),
                    source = item.animeSource ?: "otakulogia",
                    upstreamCid = item.animeCid ?: 0,
                    sfhdSeriesId = item.animeSfhdSeriesId,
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
                    val exactEp = detail.episodes.firstOrNull { it.number == epNum } ?: ep
                    _videoSession.value = _videoSession.value?.let { cur ->
                        if (cur.anime?.id == anime.id) {
                            cur.copy(anime = detail.anime, animeEpisodesList = detail.episodes, animeEpisode = exactEp)
                        } else cur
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

    /* ==================== Omni-Search ==================== */

    fun runOmniSearch(query: String) {
        val q = query.trim()
        val offline = offlineManager.offlineMode.value
        val active = _activeTab.value
        val lib = store.library.value

        fun sortResults(list: List<OmniSearchResult>): List<OmniSearchResult> {
            return list.sortedByDescending { if (it.tab == active) 1 else 0 }
        }

        if (offline || q.isEmpty()) {
            val local = ArrayList<OmniSearchResult>()
            lib.downloadedChapters.distinctBy { it.mangaId }.forEach { d ->
                local.add(
                    OmniSearchResult(
                        id = "dl_m_${d.mangaId}",
                        tab = KairoTab.MANGAS,
                        badge = "OFFLINE · MANGÁ",
                        title = d.mangaTitle,
                        subtitle = d.label,
                        manga = MangaItem(id = d.mangaId, title = d.mangaTitle, coverUrl = d.mangaCoverUrl),
                    ),
                )
            }
            lib.downloadedAudio.forEach { d ->
                local.add(
                    OmniSearchResult(
                        id = "dl_a_${d.trackId}",
                        tab = KairoTab.MUSIC,
                        badge = "OFFLINE · ÁUDIO",
                        title = d.title,
                        subtitle = "${d.artist} · ${d.durationText}",
                        musicTrack = MusicTrack(d.trackId, d.title, d.artist, durationText = d.durationText, artworkUrl = d.artworkUrl),
                    ),
                )
            }
            if (!offline) {
                lib.favorites.forEach { f ->
                    local.add(
                        OmniSearchResult(
                            id = "fav_${f.id}",
                            tab = if (f.mediaType == ContinueMediaType.MANGA) KairoTab.MANGAS else KairoTab.ANIMES,
                            badge = if (f.mediaType == ContinueMediaType.MANGA) "MANGÁ" else "ANIME",
                            title = f.title,
                            subtitle = f.subtitle.ifBlank { "Favorito" },
                            manga = if (f.mediaType == ContinueMediaType.MANGA) MangaItem(f.id, f.title, coverUrl = f.coverUrl) else null,
                            anime = if (f.mediaType == ContinueMediaType.ANIME) {
                                AnimeItem(f.id, source = f.source ?: "otakulogia", upstreamCid = f.numericCid ?: 0, title = f.title, posterUrl = f.coverUrl)
                            } else null,
                        ),
                    )
                }
                lib.savedTracks.take(10).forEach { t ->
                    local.add(
                        OmniSearchResult(
                            id = "mu_${t.id}",
                            tab = KairoTab.MUSIC,
                            badge = "MÚSICA",
                            title = t.title,
                            subtitle = "${t.artist} · ${t.durationText}",
                            musicTrack = t,
                        ),
                    )
                }
            }
            val filtered = if (q.isEmpty()) local else local.filter {
                it.title.contains(q, ignoreCase = true) || it.subtitle.contains(q, ignoreCase = true)
            }
            _omniResults.value = sortResults(filtered.distinctBy { it.id })
            return
        }

        viewModelScope.launch {
            _omniSearching.value = true
            val cfg = store.settings.value
            val results = coroutineScope {
                val mangaTask = async {
                    runCatching { app.mangaProvider.searchMangas(q, 0, 8) }.getOrDefault(emptyList()).map { m ->
                        OmniSearchResult("m_${m.id}", KairoTab.MANGAS, "MANGÁ", m.title, m.status ?: "MangaDex", manga = m)
                    }
                }
                val animeTask = async {
                    runCatching { app.animeProvider.searchAnimes(q, 8) }.getOrDefault(emptyList()).map { a ->
                        OmniSearchResult("a_${a.id}", KairoTab.ANIMES, "ANIME", a.title, listOfNotNull(a.audioMix, a.year?.toString()).joinToString(" · "), anime = a)
                    }
                }
                val ytTask = async {
                    runCatching { app.youtubeProvider.search(q, cfg.youtubeEndpoint, cfg.youtubeMode).videos.take(8) }
                        .getOrDefault(emptyList())
                        .map { v ->
                            OmniSearchResult("y_${v.videoId}", KairoTab.YOUTUBE, "YOUTUBE", v.title, "${v.channel} · ${v.durationText}".trim(' ', '·'), ytVideo = v)
                        }
                }
                val musicTask = async {
                    runCatching { app.musicProvider.searchMusic(q, cfg.musicEndpoint, cfg.youtubeEndpoint).take(8) }
                        .getOrDefault(emptyList())
                        .map { t ->
                            OmniSearchResult("mu_${t.id}", KairoTab.MUSIC, "MÚSICA", t.title, "${t.artist} · ${t.durationText}", musicTrack = t)
                        }
                }
                listOf(mangaTask, animeTask, ytTask, musicTask).awaitAll().flatten()
            }
            _omniResults.value = sortResults(results)
            _omniSearching.value = false
        }
    }

    /* ==================== Settings Actions ==================== */

    fun setAccent(accent: KairoAccent) = store.updateSettings { it.copy(accent = accent) }
    fun setMangaReadingMode(mode: MangaReadingMode) = store.updateSettings { it.copy(mangaReadingMode = mode) }
    fun setUseDoh(enabled: Boolean) = store.updateSettings { it.copy(useDoh = enabled) }
    fun saveProviderSettings(ytUrl: String, ytMode: YouTubeProviderMode, musicUrl: String) {
        store.updateSettings {
            it.copy(
                youtubeEndpoint = ytUrl.trim().ifEmpty { "https://pipedapi.kavin.rocks" },
                youtubeMode = ytMode,
                musicEndpoint = musicUrl.trim(),
            )
        }
    }

    fun toggleFavoriteAnime(anime: AnimeItem) {
        store.toggleFavorite(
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
    }

    fun toggleFavoriteManga(manga: MangaItem) {
        store.toggleFavorite(
            FavoriteItem(
                id = manga.id,
                mediaType = ContinueMediaType.MANGA,
                title = manga.title,
                subtitle = manga.status ?: "Mangá",
                coverUrl = manga.coverUrl,
                source = "mangadex",
            ),
        )
    }
}
