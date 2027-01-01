package com.kairo.app.model

import kotlinx.serialization.Serializable

enum class KairoTab(val label: String) {
    OTAKU("Otaku"),
    CINE("Cine"),
    HOME("Início"),
    YOUTUBE("YouTube"),
    MUSIC("Música"),
}

@Serializable
enum class KairoAccent(val label: String, val hex: Long) {
    RED("Nothing Red", 0xFFD71921),
    ORANGE("Industrial Orange", 0xFFFF5500),
}

@Serializable
enum class MangaReadingMode(val label: String) {
    WEBTOON("Webtoon Vertical"),
    RTL("Mangá (RTL)"),
    LTR("Ocidental (LTR)"),
}

@Serializable
enum class AnimeAudioPref(val label: String, val apiValue: String?) {
    ALL("Todos", null),
    LEG("LEG", "LEG"),
    DUB("DUB", "DUB"),
}

@Serializable
enum class YouTubeProviderMode(val label: String) {
    AUTO("Auto (InnerTube Direto)"),
    INNERTUBE("InnerTube Nativo"),
    PIPED("Piped Custom"),
    INVIDIOUS("Invidious Custom"),
}

@Serializable
enum class AudioQuality(val label: String, val maxBitrateBps: Long?) {
    HIFI("HiFi (FLAC · Servidor)", null),
    HIGH("Auto · Padrão (OPUS/AAC)", null),
    BALANCED("Equilibrada (~128 kbps)", 135_000L),
    DATA_SAVER("Economia (<=64 kbps)", 72_000L),
}

@Serializable
enum class CachePreset(val label: String, val imageMaxMb: Int, val httpMaxMb: Int) {
    COMPACT("Compacto · 80 MB", 60, 20),
    BALANCED("Padrão · 190 MB", 150, 40),
    GENEROUS("Amplo · 360 MB", 300, 60),
}

@Serializable
enum class ContinueMediaType {
    MANGA,
    ANIME,
    YOUTUBE,
    CINE,
}

@Serializable
data class ContinueItem(
    val id: String,
    val mediaType: ContinueMediaType,
    val title: String,
    val subtitle: String,
    val coverUrl: String? = null,
    val progressPercent: Int = 0,
    val updatedAtMs: Long = 0L,
    // Anime fields
    val animeSource: String? = null, // "otakulogia" | "sfhd"
    val animeCid: Int? = null,
    val animeSfhdSeriesId: String? = null,
    val animeEpisodeNumber: Int? = null,
    val animeEpisodeId: String? = null,
    val animeMalId: Int? = null,
    val animeAudioPref: String? = null,
    val videoPositionMs: Long = 0L,
    val videoDurationMs: Long = 0L,
    // Manga fields
    val mangaId: String? = null,
    val mangaSource: String? = null, // "mangadex" | "kakamanga"
    val mangaChapterId: String? = null,
    val mangaChapterNumber: String? = null,
    val mangaPageIndex: Int = 0,
    val mangaTotalPages: Int = 0,
    val mangaLang: String? = null,
    // YouTube fields
    val ytVideoId: String? = null,
    val ytChannel: String? = null,
    // Cine (Filmes & Séries) fields
    val cineId: String? = null,
    val cinePageUrl: String? = null,
    val cineIsMovie: Boolean = false,
    val cineEpisodeNumber: Int? = null,
    val cineEpisodeId: String? = null,
    val cineEpisodeTitle: String? = null,
    val cineEpisodeUrl: String? = null,
    val cineSeasonNumber: Int? = null,
    val cineImdbId: String? = null,
)

@Serializable
data class FavoriteItem(
    val id: String,
    val mediaType: ContinueMediaType,
    val title: String,
    val subtitle: String = "",
    val coverUrl: String? = null,
    val source: String? = null,
    val numericCid: Int? = null,
    val pageUrl: String? = null,
    val isMovie: Boolean = false,
    val addedAtMs: Long = 0L,
)

@Serializable
data class FollowedChannel(
    val channelId: String,
    val name: String,
    val handle: String? = null,
    val avatarUrl: String? = null,
    val addedAtMs: Long = 0L,
)

@Serializable
data class YouTubeVideo(
    val videoId: String,
    val title: String,
    val channel: String,
    val channelId: String? = null,
    val durationText: String = "",
    val durationSec: Long = 0L,
    val thumbnailUrl: String? = null,
    val publishedText: String = "",
    val lastPositionMs: Long = 0L,
    val progressPercent: Int = 0,
    val inQueue: Boolean = false,
)

@Serializable
data class AnimeItem(
    val id: String,
    val source: String = "otakulogia", // "otakulogia" | "sfhd" | "anilist"
    val upstreamCid: Int = 0,
    val sfhdSeriesId: String? = null,
    val title: String,
    val titleEn: String? = null,
    val year: Int? = null,
    val status: String? = null,
    val synopsis: String? = null,
    val posterUrl: String? = null,
    val bannerUrl: String? = null,
    val audioMix: String? = null,
    val hasNewEpisode: Boolean = false,
    val score: Int? = null,
    val genres: List<String> = emptyList(),
    val malId: Int? = null,
    val anilistId: Int? = null,
)

@Serializable
data class AnimeSeason(
    val id: String,
    val upstreamTid: Int = 0,
    val name: String,
    val audioType: String? = null,
    val year: Int? = null,
    val targetSeriesId: String? = null,
)

@Serializable
data class AnimeEpisode(
    val id: String,
    val number: Int,
    val title: String? = null,
    val description: String? = null,
    val thumbnailUrl: String? = null,
    val audioType: String? = null,
    val videoUrlFhd: String? = null,
    val videoUrl: String? = null,
    val videoUrlSd: String? = null,
    val sfhdEpisodeId: String? = null,
    val isNew: Boolean = false,
)

@Serializable
data class VideoStreamCandidate(
    val label: String,
    val provider: String,
    val url: String,
    val audioUrl: String? = null,
    val headers: Map<String, String> = emptyMap(),
    val isHls: Boolean = false,
    val subtitleVttText: String? = null,
    val cacheKey: String? = null,
)

@Serializable
data class SkipInterval(
    val startTimeSec: Double,
    val endTimeSec: Double,
)

@Serializable
data class SkipTimes(
    val op: SkipInterval? = null,
    val ed: SkipInterval? = null,
)

@Serializable
data class CineCategory(
    val id: String,
    val name: String,
    val path: String,
)

@Serializable
data class CineItem(
    val id: String,
    val title: String,
    val pageUrl: String,
    val posterUrl: String? = null,
    val year: Int? = null,
    val audioLabel: String? = null,
    val quality: String? = null,
    val isMovie: Boolean = false,
    val synopsis: String? = null,
    val genres: List<String> = emptyList(),
    val originalTitle: String? = null,
    val runtimeMinutes: Int? = null,
    val castSummary: String? = null,
    val director: String? = null,
    val rating: Double? = null,
    val platforms: List<String> = emptyList(),
    val imdbId: String? = null,
)

@Serializable
data class CineSeason(
    val number: Int,
    val name: String,
)

@Serializable
data class CineEpisode(
    val id: String,
    val seasonNumber: Int,
    val number: Int,
    val title: String? = null,
    val pageUrl: String,
    val audioType: String? = null,
)

data class CineDetailData(
    val item: CineItem,
    val seasons: List<CineSeason> = emptyList(),
    val episodes: List<CineEpisode> = emptyList(),
    val recommendations: List<CineItem> = emptyList(),
    val isAnimeTagged: Boolean = false,
    val isMetadataEnriched: Boolean = false,
)

@Serializable
data class MangaItem(
    val id: String,
    val title: String,
    val altTitlePtBr: String? = null,
    val altTitleEn: String? = null,
    val description: String? = null,
    val year: Int? = null,
    val status: String? = null,
    val tags: List<String> = emptyList(),
    val coverUrl: String? = null,
    val originalLanguage: String? = null,
    val lastChapter: String? = null,
    val anilistId: Int? = null,
)

@Serializable
data class MangaChapter(
    val id: String,
    val number: String? = null,
    val title: String? = null,
    val lang: String = "pt-br",
    val pagesCount: Int = 0,
    val group: String? = null,
    val publishAt: String = "",
    val source: String = "mangadex",
)

@Serializable
data class MusicTrack(
    val id: String,
    val title: String,
    val artist: String,
    val artistBrowseId: String? = null,
    val album: String? = null,
    val durationText: String = "00:00",
    val durationSec: Long = 0L,
    val artworkUrl: String? = null,
    val streamUrl: String? = null,
    val source: String = "innertube",
    val isLiked: Boolean = false,
)

enum class MusicSearchFilter(val label: String) {
    ALL("Tudo"),
    SONGS("Músicas"),
    ARTISTS("Artistas"),
    ALBUMS("Álbuns"),
}

@Serializable
data class MusicArtistSummary(
    val browseId: String,
    val name: String,
    val subtitle: String = "",
    val thumbnailUrl: String? = null,
)

@Serializable
data class MusicAlbumSummary(
    val browseId: String,
    val title: String,
    val artist: String = "",
    val artistBrowseId: String? = null,
    val yearText: String = "",
    val thumbnailUrl: String? = null,
)

data class MusicSearchBundle(
    val tracks: List<MusicTrack> = emptyList(),
    val artists: List<MusicArtistSummary> = emptyList(),
    val albums: List<MusicAlbumSummary> = emptyList(),
)

data class MusicArtistDetail(
    val browseId: String,
    val name: String,
    val subtitle: String = "",
    val description: String? = null,
    val avatarUrl: String? = null,
    val topTracks: List<MusicTrack> = emptyList(),
    val albums: List<MusicAlbumSummary> = emptyList(),
)

data class YouTubeChannelDetail(
    val channel: FollowedChannel,
    val bannerUrl: String? = null,
    val subscriberText: String = "",
    val description: String = "",
    val videos: List<YouTubeVideo> = emptyList(),
)

data class HifiDiagnosticResult(
    val ok: Boolean,
    val endpointLabel: String,
    val message: String,
    val codec: String? = null,
    val latencyMs: Long = 0L,
)

@Serializable
data class MusicPlaylist(
    val id: String,
    val name: String,
    val trackIds: List<String> = emptyList(),
    val createdAtMs: Long = 0L,
)

@Serializable
data class PodcastShow(
    val browseId: String,
    val title: String,
    val author: String = "",
    val thumbnailUrl: String? = null,
    val description: String? = null,
)

@Serializable
data class PodcastEpisode(
    val videoId: String,
    val title: String,
    val showTitle: String = "",
    val showBrowseId: String? = null,
    val thumbnailUrl: String? = null,
    val durationText: String = "",
    val published: String = "",
) {
    fun toMusicTrack(): MusicTrack = MusicTrack(
        id = videoId,
        title = title,
        artist = showTitle.ifBlank { "Podcast" },
        album = published.takeIf { it.isNotBlank() },
        durationText = durationText.ifBlank { "00:00" },
        artworkUrl = thumbnailUrl,
        source = "podcast",
    )
}

@Serializable
data class DownloadedMangaChapter(
    val chapterId: String,
    val mangaId: String,
    val mangaTitle: String,
    val mangaCoverUrl: String? = null,
    val chapterNumber: String? = null,
    val label: String,
    val lang: String = "pt-br",
    val pageCount: Int = 0,
    val sizeBytes: Long = 0L,
    val downloadedAtMs: Long = 0L,
    val localDir: String,
    val altTitlePtBr: String? = null,
    val description: String? = null,
    val year: Int? = null,
    val status: String? = null,
    val tags: List<String> = emptyList(),
)

@Serializable
data class DownloadedAnimeEpisode(
    val episodeId: String,
    val animeId: String,
    val animeTitle: String,
    val coverUrl: String? = null,
    val episodeNumber: Int = 1,
    val label: String,
    val audioType: String? = null,
    val streamUrl: String,
    val isHls: Boolean = false,
    val referer: String? = null,
    val subtitlePath: String? = null,
    val cacheKey: String,
    val sizeBytes: Long = 0L,
    val downloadedAtMs: Long = 0L,
    val titleEn: String? = null,
    val year: Int? = null,
    val status: String? = null,
    val synopsis: String? = null,
    val score: Int? = null,
    val genres: List<String> = emptyList(),
)

@Serializable
data class DownloadedCineEpisode(
    val episodeId: String,
    val cineId: String,
    val cineTitle: String,
    val coverUrl: String? = null,
    val isMovie: Boolean = false,
    val seasonNumber: Int = 1,
    val episodeNumber: Int = 1,
    val label: String,
    val audioType: String? = null,
    val streamUrl: String,
    val isHls: Boolean = false,
    val referer: String? = null,
    val subtitlePath: String? = null,
    val cacheKey: String,
    val sizeBytes: Long = 0L,
    val downloadedAtMs: Long = 0L,
    val originalTitle: String? = null,
    val year: Int? = null,
    val quality: String? = null,
    val runtimeMinutes: Int? = null,
    val rating: Double? = null,
    val synopsis: String? = null,
    val genres: List<String> = emptyList(),
    val director: String? = null,
    val castSummary: String? = null,
    val imdbId: String? = null,
)

@Serializable
data class DownloadedAudioTrack(
    val trackId: String,
    val title: String,
    val artist: String,
    val durationText: String,
    val artworkUrl: String? = null,
    val localFilePath: String,
    val sizeBytes: Long = 0L,
    val downloadedAtMs: Long = 0L,
)

@Serializable
data class PodcastPlaybackProgress(
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val updatedAtMs: Long = 0L,
) {
    val progressPercent: Int
        get() = if (durationMs > 0L) ((positionMs * 100L) / durationMs).toInt().coerceIn(0, 100) else 0
}

@Serializable
data class KairoBehaviorProfile(
    val tabOpens: Map<String, Int> = emptyMap(),
    val tabRecencyMs: Map<String, Long> = emptyMap(),
    val categoryOpens: Map<String, Int> = emptyMap(),
    val timeBucketTabOpens: Map<String, Int> = emptyMap(),
    val lastUpdatedMs: Long = 0L,
)

@Serializable
data class KairoSettings(
    val accent: KairoAccent = KairoAccent.RED,
    val youtubeEndpoint: String = "",
    val youtubeMode: YouTubeProviderMode = YouTubeProviderMode.AUTO,
    val musicEndpoint: String = "",
    val redecanaisEndpoint: String = "",
    val useDoh: Boolean = true,
    val preferIpv4: Boolean = true,
    val mangaReadingMode: MangaReadingMode = MangaReadingMode.WEBTOON,
    val animeAudioPref: AnimeAudioPref = AnimeAudioPref.ALL,
    val audioQuality: AudioQuality = AudioQuality.HIGH,
    val hifiWifiOnly: Boolean = true,
    val jiosaavn320Enabled: Boolean = true,
    val videoDataSaver: Boolean = false,
    val autoSkipIntro: Boolean = false,
    val showCastButton: Boolean = false,
    val notifyNewReleases: Boolean = true,
    val cachePreset: CachePreset = CachePreset.BALANCED,
    val autoSmartCacheClean: Boolean = true,
    val smartPrefetchEnabled: Boolean = true,
    val videoDownloadsWifiOnly: Boolean = false,
    val normalizeAudio: Boolean = false,
    val softAudioFade: Boolean = true,
    val lowPowerMode: Boolean = false,
)

@Serializable
data class KairoLibrarySnapshot(
    val continueItems: List<ContinueItem> = emptyList(),
    val favorites: List<FavoriteItem> = emptyList(),
    val followedChannels: List<FollowedChannel> = emptyList(),
    val youtubeQueue: List<YouTubeVideo> = emptyList(),
    val youtubeHistory: List<YouTubeVideo> = emptyList(),
    val hiddenYtHistoryIds: List<String> = emptyList(),
    val savedTracks: List<MusicTrack> = emptyList(),
    val playlists: List<MusicPlaylist> = emptyList(),
    val subscribedPodcasts: List<PodcastShow> = emptyList(),
    val downloadedChapters: List<DownloadedMangaChapter> = emptyList(),
    val downloadedAudio: List<DownloadedAudioTrack> = emptyList(),
    val downloadedAnimes: List<DownloadedAnimeEpisode> = emptyList(),
    val downloadedCine: List<DownloadedCineEpisode> = emptyList(),
    val lastAudioTrackId: String? = null,
    val podcastProgress: Map<String, PodcastPlaybackProgress> = emptyMap(),
    val knownContentMarkers: Map<String, String> = emptyMap(),
    val recentMusicSearches: List<String> = emptyList(),
    val recentYouTubeSearches: List<String> = emptyList(),
    val recentOmniSearches: List<String> = emptyList(),
    val behaviorProfile: KairoBehaviorProfile = KairoBehaviorProfile(),
)

@Serializable
data class KairoBackupEnvelope(
    val formatVersion: Int = 1,
    val exportedAtMs: Long = 0L,
    val appVersion: String = "",
    val library: KairoLibrarySnapshot,
)
