package com.kairo.app.core

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.Uri
import android.os.StatFs
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.datasource.cache.NoOpCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.hls.offline.HlsDownloader
import coil3.SingletonImageLoader
import com.kairo.app.model.AnimeEpisode
import com.kairo.app.model.AnimeItem
import com.kairo.app.model.AudioQuality
import com.kairo.app.model.CachePreset
import com.kairo.app.model.CineEpisode
import com.kairo.app.model.CineItem
import com.kairo.app.model.DownloadedAnimeEpisode
import com.kairo.app.model.DownloadedAudioTrack
import com.kairo.app.model.DownloadedCineEpisode
import com.kairo.app.model.DownloadedMangaChapter
import com.kairo.app.model.MangaChapter
import com.kairo.app.model.MangaItem
import com.kairo.app.model.MusicTrack
import com.kairo.app.model.VideoStreamCandidate
import com.kairo.app.providers.AnimeProvider
import com.kairo.app.providers.CineProvider
import com.kairo.app.providers.MangaProvider
import com.kairo.app.providers.MusicProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.File

data class ChapterDownloadProgress(
    val chapterId: String,
    val done: Int,
    val total: Int,
    val indeterminate: Boolean = false,
)

data class StorageStats(
    val usedBytes: Long = 0L,
    val mangaBytes: Long = 0L,
    val audioBytes: Long = 0L,
    val animeBytes: Long = 0L,
    val cacheBytes: Long = 0L,
    val imageCacheBytes: Long = 0L,
    val httpCacheBytes: Long = 0L,
    val updatesCacheBytes: Long = 0L,
    val availableDeviceBytes: Long = 0L,
)

/**
 * Pure JVM policy for deterministic anime offline cache keys & stream selection.
 */
object AnimeOfflinePolicy {
    fun cacheKeyForEpisode(episodeId: String): String {
        val safe = episodeId.trim().replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "ep" }
        return "kairo_ep_$safe"
    }

    fun selectDownloadCandidate(
        streams: List<VideoStreamCandidate>,
        preferDataSaver: Boolean,
    ): VideoStreamCandidate? {
        if (streams.isEmpty()) return null
        if (preferDataSaver) {
            return streams.firstOrNull { !it.isHls && it.label.contains("SD", ignoreCase = true) }
                ?: streams.firstOrNull { it.label.contains("SD", ignoreCase = true) || it.label.contains("480") }
                ?: streams.lastOrNull { !it.isHls }
                ?: streams.last()
        }
        return streams.firstOrNull { !it.isHls && !it.label.contains("SD", ignoreCase = true) }
            ?: streams.firstOrNull { !it.isHls }
            ?: streams.first()
    }
}

object CineOfflinePolicy {
    fun cacheKeyForEpisode(episodeId: String): String =
        "cine_${episodeId.hashCode().toUInt().toString(16)}"
}

data class ActiveDownloadItem(
    val id: String,
    val kind: String,
    val title: String,
    val subtitle: String,
    val coverUrl: String? = null,
    val progressPercent: Int? = null,
    val startedAtMs: Long = System.currentTimeMillis(),
)

/**
 * Pure JVM policy deciding when automatic cache pruning / low-space protection should run.
 */
object SmartCachePolicy {
    const val LOW_DEVICE_FREE_BYTES = 500L * 1024L * 1024L
    const val LOW_STORAGE_MIN_CACHE_BYTES = 24L * 1024L * 1024L
    const val STALE_TEMP_AGE_MS = 24L * 60L * 60L * 1000L

    fun budgetBytes(preset: CachePreset): Long =
        (preset.imageMaxMb.toLong() + preset.httpMaxMb.toLong()) * 1024L * 1024L

    fun shouldAutoPrune(
        cacheBytes: Long,
        availableDeviceBytes: Long,
        preset: CachePreset,
        autoCleanEnabled: Boolean,
    ): Boolean {
        if (!autoCleanEnabled) return false
        if (availableDeviceBytes in 1L until LOW_DEVICE_FREE_BYTES && cacheBytes > LOW_STORAGE_MIN_CACHE_BYTES) {
            return true
        }
        val softLimit = (budgetBytes(preset) * 1.15).toLong()
        return cacheBytes > softLimit
    }
}

class OfflineManager(
    private val context: Context,
    private val store: KairoStore,
    private val http: KairoHttpClient,
    private val mangaProvider: MangaProvider,
    private val musicProvider: MusicProvider,
    private val animeProvider: AnimeProvider,
    private val cineProvider: CineProvider? = null,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val offlineRoot = File(context.filesDir, "offline").apply { mkdirs() }
    private val mangaRoot = File(offlineRoot, "manga").apply { mkdirs() }
    private val audioRoot = File(offlineRoot, "audio").apply { mkdirs() }
    private val animeCacheRoot = File(offlineRoot, "anime_cache").apply { mkdirs() }
    private val animeSubsRoot = File(offlineRoot, "anime_subs").apply { mkdirs() }
    private val cineSubsRoot = File(offlineRoot, "cine_subs").apply { mkdirs() }
    private val animeCacheLock = Any()

    @Volatile
    private var animeCacheInstance: Any? = null

    @OptIn(UnstableApi::class)
    fun getAnimeSimpleCache(): SimpleCache {
        val existing = animeCacheInstance as? SimpleCache
        if (existing != null) return existing
        return synchronized(animeCacheLock) {
            (animeCacheInstance as? SimpleCache) ?: SimpleCache(
                animeCacheRoot,
                NoOpCacheEvictor(),
                StandaloneDatabaseProvider(context.applicationContext),
            ).also { animeCacheInstance = it }
        }
    }

    private val _isOnline = MutableStateFlow(checkCurrentNetwork())
    val isOnline: StateFlow<Boolean> = _isOnline.asStateFlow()

    private val _isWifi = MutableStateFlow(checkCurrentWifi())
    val isWifi: StateFlow<Boolean> = _isWifi.asStateFlow()

    private val _offlineMode = MutableStateFlow(!_isOnline.value)
    val offlineMode: StateFlow<Boolean> = _offlineMode.asStateFlow()

    private var userExplicitOffline = false

    private val _mangaProgress = MutableStateFlow<Map<String, ChapterDownloadProgress>>(emptyMap())
    val mangaProgress: StateFlow<Map<String, ChapterDownloadProgress>> = _mangaProgress.asStateFlow()

    private val _audioDownloadingIds = MutableStateFlow<Set<String>>(emptySet())
    val audioDownloadingIds: StateFlow<Set<String>> = _audioDownloadingIds.asStateFlow()

    private val _animeDownloadingProgress = MutableStateFlow<Map<String, Int>>(emptyMap())
    val animeDownloadingProgress: StateFlow<Map<String, Int>> = _animeDownloadingProgress.asStateFlow()

    private val _cineDownloadingProgress = MutableStateFlow<Map<String, Int>>(emptyMap())
    val cineDownloadingProgress: StateFlow<Map<String, Int>> = _cineDownloadingProgress.asStateFlow()

    private val _activeDownloads = MutableStateFlow<List<ActiveDownloadItem>>(emptyList())
    val activeDownloads: StateFlow<List<ActiveDownloadItem>> = _activeDownloads.asStateFlow()

    private val activeDownloadsLock = Any()

    @Volatile
    private var lastServiceSyncAtMs: Long = 0L

    @Volatile
    private var lastServiceSyncKey: String = ""

    private val _storageStats = MutableStateFlow(StorageStats())
    val storageStats: StateFlow<StorageStats> = _storageStats.asStateFlow()

    init {
        registerNetworkCallback()
        runSmartCacheMaintenance(force = false)
    }

    private fun checkCurrentNetwork(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return true
        val active = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(active) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    private fun checkCurrentWifi(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val active = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(active) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
    }

    private fun registerNetworkCallback() {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        val req = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        runCatching {
            cm.registerNetworkCallback(
                req,
                object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) {
                        _isOnline.value = true
                        _isWifi.value = checkCurrentWifi()
                        if (!userExplicitOffline) {
                            _offlineMode.value = false
                        }
                    }

                    override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                        _isWifi.value = networkCapabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                            networkCapabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
                    }

                    override fun onLost(network: Network) {
                        val stillOnline = checkCurrentNetwork()
                        _isOnline.value = stillOnline
                        _isWifi.value = checkCurrentWifi()
                        if (!stillOnline) {
                            _offlineMode.value = true
                        }
                    }
                },
            )
        }
    }

    fun toggleOfflineMode(force: Boolean? = null) {
        val next = force ?: !_offlineMode.value
        userExplicitOffline = next
        _offlineMode.value = next
    }

    private fun computeStorageStats(): StorageStats {
        val mangaBytes = dirSize(mangaRoot)
        val audioBytes = dirSize(audioRoot)
        val animeBytes = dirSize(animeCacheRoot) + dirSize(animeSubsRoot)
        val imageCacheBytes = dirSize(File(context.cacheDir, "image_cache"))
        val httpCacheBytes = dirSize(File(context.cacheDir, "http_cache"))
        val updatesCacheBytes = dirSize(File(context.cacheDir, "updates"))
        val totalCacheBytes = dirSize(context.cacheDir)
        val stat = runCatching { StatFs(context.filesDir.absolutePath) }.getOrNull()
        val avail = stat?.availableBytes ?: 0L
        return StorageStats(
            usedBytes = mangaBytes + audioBytes + animeBytes + totalCacheBytes,
            mangaBytes = mangaBytes,
            audioBytes = audioBytes,
            animeBytes = animeBytes,
            cacheBytes = totalCacheBytes,
            imageCacheBytes = imageCacheBytes,
            httpCacheBytes = httpCacheBytes,
            updatesCacheBytes = updatesCacheBytes,
            availableDeviceBytes = avail,
        )
    }

    fun refreshStorageStats() {
        scope.launch {
            _storageStats.value = computeStorageStats()
        }
    }

    private fun dirSize(dir: File): Long {
        if (!dir.exists()) return 0L
        var sum = 0L
        dir.walkTopDown().forEach { f ->
            if (f.isFile) sum += f.length()
        }
        return sum
    }

    fun getOfflineMangaPages(chapterId: String): List<File>? {
        val entry = store.library.value.downloadedChapters.firstOrNull { it.chapterId == chapterId } ?: return null
        val dir = File(entry.localDir)
        if (!dir.exists()) return null
        val files = dir.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".img") }
            ?.sortedBy { it.nameWithoutExtension.toIntOrNull() ?: 0 }
            ?: return null
        return files.takeIf { it.isNotEmpty() }
    }

    fun downloadMangaChapter(
        mangaId: String,
        mangaTitle: String,
        mangaCoverUrl: String?,
        chapter: MangaChapter,
        manga: MangaItem? = null,
    ) {
        if (_mangaProgress.value.containsKey(chapter.id)) return
        val chapNumLabel = chapter.number?.let { "Cap. $it" } ?: "Capítulo"
        val dlKey = "manga:${chapter.id}"
        upsertActiveDownload(
            ActiveDownloadItem(
                id = dlKey,
                kind = "MANGÁ",
                title = mangaTitle,
                subtitle = chapNumLabel,
                coverUrl = mangaCoverUrl,
                progressPercent = null,
            ),
        )
        scope.launch {
            updateMangaProgress(ChapterDownloadProgress(chapter.id, 0, chapter.pagesCount, indeterminate = true))
            try {
                val pages = mangaProvider.chapterPages(chapter.id)
                if (pages.isEmpty()) {
                    clearMangaProgress(chapter.id)
                    return@launch
                }
                val safeDirName = chapter.id.replace(Regex("[^a-zA-Z0-9._-]"), "_")
                val dir = File(mangaRoot, safeDirName).apply { mkdirs() }
                val sem = Semaphore(3)
                var done = 0
                var totalBytes = 0L
                val lock = Any()

                updateMangaProgress(ChapterDownloadProgress(chapter.id, 0, pages.size, indeterminate = false))

                coroutineScope {
                    pages.mapIndexed { index, url ->
                        async {
                            sem.withPermit {
                                val target = File(dir, "%04d.img".format(index))
                                val bytes = if (target.exists() && target.length() > 0) {
                                    target.length()
                                } else {
                                    val data = http.getBytes(url, timeoutMs = 12_000L)
                                    if (data.isNotEmpty()) {
                                        target.writeBytes(data)
                                        data.size.toLong()
                                    } else {
                                        0L
                                    }
                                }
                                synchronized(lock) {
                                    done++
                                    totalBytes += bytes
                                    updateMangaProgress(
                                        ChapterDownloadProgress(chapter.id, done, pages.size, indeterminate = false),
                                    )
                                    val pct = if (pages.isNotEmpty()) ((done * 100) / pages.size).coerceIn(0, 99) else 0
                                    updateActiveDownloadProgress(dlKey, pct, "$chapNumLabel ($done/${pages.size} págs)")
                                }
                            }
                        }
                    }.awaitAll()
                }

                val label = buildString {
                    append(chapter.number?.let { "Cap. $it" } ?: "Capítulo")
                    if (!chapter.title.isNullOrBlank()) append(" — ${chapter.title}")
                }
                store.saveDownloadedChapter(
                    DownloadedMangaChapter(
                        chapterId = chapter.id,
                        mangaId = mangaId,
                        mangaTitle = mangaTitle,
                        mangaCoverUrl = mangaCoverUrl,
                        chapterNumber = chapter.number,
                        label = label,
                        lang = chapter.lang,
                        pageCount = pages.size,
                        sizeBytes = totalBytes,
                        downloadedAtMs = System.currentTimeMillis(),
                        localDir = dir.absolutePath,
                        altTitlePtBr = manga?.altTitlePtBr,
                        description = manga?.description,
                        year = manga?.year,
                        status = manga?.status,
                        tags = manga?.tags ?: emptyList(),
                    ),
                )
                refreshStorageStats()
            } catch (_: Throwable) {
                // Keep partial pages for resume on retry
            } finally {
                clearMangaProgress(chapter.id)
                removeActiveDownload(dlKey)
            }
        }
    }

    fun downloadNextChapters(
        mangaId: String,
        mangaTitle: String,
        mangaCoverUrl: String?,
        chaptersAsc: List<MangaChapter>,
        startIndex: Int,
        count: Int = 5,
        manga: MangaItem? = null,
    ) {
        val slice = chaptersAsc.drop(startIndex.coerceAtLeast(0)).take(count)
        slice.forEach { ch ->
            if (store.library.value.downloadedChapters.none { it.chapterId == ch.id }) {
                downloadMangaChapter(mangaId, mangaTitle, mangaCoverUrl, ch, manga)
            }
        }
    }

    fun deleteMangaChapter(chapterId: String) {
        val entry = store.library.value.downloadedChapters.firstOrNull { it.chapterId == chapterId }
        entry?.localDir?.let { File(it).deleteRecursively() }
        store.removeDownloadedChapter(chapterId)
        refreshStorageStats()
    }

    fun deleteMangaChapters(chapterIds: List<String>) {
        if (chapterIds.isEmpty()) return
        val targets = store.library.value.downloadedChapters.filter { it.chapterId in chapterIds }
        targets.forEach { entry ->
            File(entry.localDir).deleteRecursively()
            store.removeDownloadedChapter(entry.chapterId)
        }
        refreshStorageStats()
    }

    @OptIn(UnstableApi::class)
    private fun animeWriteDataSourceFactory(referer: String?): CacheDataSource.Factory {
        val upstream = OkHttpDataSource.Factory(http.okHttp).apply {
            if (!referer.isNullOrBlank()) {
                setDefaultRequestProperties(mapOf("Referer" to referer))
            }
        }
        return CacheDataSource.Factory()
            .setCache(getAnimeSimpleCache())
            .setUpstreamDataSourceFactory(upstream)
    }

    @OptIn(UnstableApi::class)
    fun downloadAnimeEpisode(anime: AnimeItem, episode: AnimeEpisode) {
        if (_animeDownloadingProgress.value.containsKey(episode.id)) return
        val cleanTitle = episode.title?.takeIf { it.isNotBlank() }
        val epLabel = if (cleanTitle != null) {
            "Ep. ${"%02d".format(episode.number)} · $cleanTitle"
        } else {
            "Episódio ${"%02d".format(episode.number)}"
        }
        val dlKey = "anime:${episode.id}"
        upsertActiveDownload(
            ActiveDownloadItem(
                id = dlKey,
                kind = "ANIME",
                title = anime.title,
                subtitle = epLabel,
                coverUrl = anime.posterUrl,
                progressPercent = null,
            ),
        )
        scope.launch {
            _animeDownloadingProgress.value = _animeDownloadingProgress.value + (episode.id to 0)
            try {
                var streams = animeProvider.resolveEpisodeStreams(anime, episode)
                if (streams.isEmpty()) {
                    streams = animeProvider.resolveFailoverStreams(anime, episode)
                }
                val cand = AnimeOfflinePolicy.selectDownloadCandidate(
                    streams = streams,
                    preferDataSaver = store.settings.value.videoDataSaver,
                ) ?: return@launch

                val cacheKey = AnimeOfflinePolicy.cacheKeyForEpisode(episode.id)
                val referer = cand.headers["Referer"] ?: cand.headers["referer"]
                val cacheDsFactory = animeWriteDataSourceFactory(referer)

                val subPath = cand.subtitleVttText?.takeIf { it.isNotBlank() }?.let { vtt ->
                    val subFile = File(animeSubsRoot, "$cacheKey.vtt")
                    subFile.writeText(vtt, Charsets.UTF_8)
                    subFile.absolutePath
                }

                var cachedBytes = 0L
                if (cand.isHls) {
                    val mediaItem = MediaItem.Builder()
                        .setUri(cand.url)
                        .build()
                    val hlsDownloader = HlsDownloader(mediaItem, cacheDsFactory)
                    hlsDownloader.download { contentLength, bytesDownloaded, percentDownloaded ->
                        cachedBytes = bytesDownloaded
                        val pct = percentDownloaded.takeIf { !it.isNaN() && it >= 0f }
                            ?.toInt()?.coerceIn(0, 99)
                            ?: if (contentLength > 0L) ((bytesDownloaded * 100L) / contentLength).toInt().coerceIn(0, 99) else 0
                        _animeDownloadingProgress.value = _animeDownloadingProgress.value + (episode.id to pct)
                        updateActiveDownloadProgress(dlKey, pct)
                    }
                } else {
                    val dataSpec = DataSpec.Builder()
                        .setUri(Uri.parse(cand.url))
                        .setKey(cacheKey)
                        .build()
                    val ds = cacheDsFactory.createDataSource()
                    val writer = CacheWriter(ds, dataSpec, null) { reqLen, bytesCached, _ ->
                        cachedBytes = bytesCached
                        if (reqLen > 0L) {
                            val pct = ((bytesCached * 100L) / reqLen).toInt().coerceIn(0, 99)
                            _animeDownloadingProgress.value = _animeDownloadingProgress.value + (episode.id to pct)
                            updateActiveDownloadProgress(dlKey, pct)
                        }
                    }
                    writer.cache()
                }

                val animeAudioLabel = if (cleanTitle != null) {
                    "Ep. ${"%02d".format(episode.number)} · $cleanTitle"
                } else {
                    "Episódio ${"%02d".format(episode.number)}"
                }
                store.saveDownloadedAnime(
                    DownloadedAnimeEpisode(
                        episodeId = episode.id,
                        animeId = anime.id,
                        animeTitle = anime.title,
                        coverUrl = anime.posterUrl,
                        episodeNumber = episode.number,
                        label = animeAudioLabel,
                        audioType = episode.audioType ?: anime.audioMix,
                        streamUrl = cand.url,
                        isHls = cand.isHls,
                        referer = referer,
                        subtitlePath = subPath,
                        cacheKey = cacheKey,
                        sizeBytes = cachedBytes,
                        downloadedAtMs = System.currentTimeMillis(),
                        titleEn = anime.titleEn,
                        year = anime.year,
                        status = anime.status,
                        synopsis = anime.synopsis,
                        score = anime.score,
                        genres = anime.genres,
                    ),
                )
                refreshStorageStats()
            } catch (_: Throwable) {
            } finally {
                _animeDownloadingProgress.value = _animeDownloadingProgress.value - episode.id
                removeActiveDownload(dlKey)
            }
        }
    }

    @OptIn(UnstableApi::class)
    fun deleteAnimeEpisode(episodeId: String) {
        val entry = store.library.value.downloadedAnimes.firstOrNull { it.episodeId == episodeId }
        scope.launch {
            if (entry != null) {
                if (entry.isHls) {
                    runCatching {
                        HlsDownloader(
                            MediaItem.fromUri(entry.streamUrl),
                            animeWriteDataSourceFactory(entry.referer),
                        ).remove()
                    }
                }
                runCatching { getAnimeSimpleCache().removeResource(entry.cacheKey) }
                entry.subtitlePath?.let { File(it).delete() }
            }
            store.removeDownloadedAnime(episodeId)
            refreshStorageStats()
        }
    }

    @OptIn(UnstableApi::class)
    fun downloadCineEpisode(item: CineItem, episode: CineEpisode) {
        val provider = cineProvider ?: return
        if (_cineDownloadingProgress.value.containsKey(episode.id)) return
        val cineEpLabel = if (item.isMovie) {
            "Filme Completo"
        } else {
            val cleanTitle = episode.title?.takeIf { it.isNotBlank() }
            if (cleanTitle != null) {
                "T${episode.seasonNumber}:E${"%02d".format(episode.number)} · $cleanTitle"
            } else {
                "T${episode.seasonNumber} · Episódio ${"%02d".format(episode.number)}"
            }
        }
        val dlKey = "cine:${episode.id}"
        upsertActiveDownload(
            ActiveDownloadItem(
                id = dlKey,
                kind = if (item.isMovie) "CINE · FILME" else "CINE · SÉRIE",
                title = item.title,
                subtitle = cineEpLabel,
                coverUrl = item.posterUrl,
                progressPercent = null,
            ),
        )
        scope.launch {
            _cineDownloadingProgress.value = _cineDownloadingProgress.value + (episode.id to 0)
            try {
                val cfg = store.settings.value
                val streams = provider.resolveStreamCandidates(
                    pageUrl = episode.pageUrl,
                    endpointOverride = cfg.redecanaisEndpoint,
                    audioPref = cfg.animeAudioPref,
                    imdbId = item.imdbId,
                    isMovie = item.isMovie,
                    seasonNumber = episode.seasonNumber,
                    episodeNumber = episode.number,
                )
                val cand = AnimeOfflinePolicy.selectDownloadCandidate(
                    streams = streams,
                    preferDataSaver = cfg.videoDataSaver,
                ) ?: return@launch

                val cacheKey = CineOfflinePolicy.cacheKeyForEpisode(episode.id)
                val referer = cand.headers["Referer"] ?: cand.headers["referer"]
                val cacheDsFactory = animeWriteDataSourceFactory(referer)

                val subPath = cand.subtitleVttText?.takeIf { it.isNotBlank() }?.let { vtt ->
                    val subFile = File(cineSubsRoot, "$cacheKey.vtt")
                    subFile.writeText(vtt, Charsets.UTF_8)
                    subFile.absolutePath
                }

                var cachedBytes = 0L
                if (cand.isHls) {
                    val mediaItem = MediaItem.Builder()
                        .setUri(cand.url)
                        .build()
                    val hlsDownloader = HlsDownloader(mediaItem, cacheDsFactory)
                    hlsDownloader.download { contentLength, bytesDownloaded, percentDownloaded ->
                        cachedBytes = bytesDownloaded
                        val pct = percentDownloaded.takeIf { !it.isNaN() && it >= 0f }
                            ?.toInt()?.coerceIn(0, 99)
                            ?: if (contentLength > 0L) ((bytesDownloaded * 100L) / contentLength).toInt().coerceIn(0, 99) else 0
                        _cineDownloadingProgress.value = _cineDownloadingProgress.value + (episode.id to pct)
                        updateActiveDownloadProgress(dlKey, pct)
                    }
                } else {
                    val dataSpec = DataSpec.Builder()
                        .setUri(Uri.parse(cand.url))
                        .setKey(cacheKey)
                        .build()
                    val ds = cacheDsFactory.createDataSource()
                    val writer = CacheWriter(ds, dataSpec, null) { reqLen, bytesCached, _ ->
                        cachedBytes = bytesCached
                        if (reqLen > 0L) {
                            val pct = ((bytesCached * 100L) / reqLen).toInt().coerceIn(0, 99)
                            _cineDownloadingProgress.value = _cineDownloadingProgress.value + (episode.id to pct)
                            updateActiveDownloadProgress(dlKey, pct)
                        }
                    }
                    writer.cache()
                }

                store.saveDownloadedCine(
                    DownloadedCineEpisode(
                        episodeId = episode.id,
                        cineId = item.id,
                        cineTitle = item.title,
                        coverUrl = item.posterUrl,
                        isMovie = item.isMovie,
                        seasonNumber = episode.seasonNumber,
                        episodeNumber = episode.number,
                        label = cineEpLabel,
                        audioType = episode.audioType ?: item.audioLabel,
                        streamUrl = cand.url,
                        isHls = cand.isHls,
                        referer = referer,
                        subtitlePath = subPath,
                        cacheKey = cacheKey,
                        sizeBytes = cachedBytes,
                        downloadedAtMs = System.currentTimeMillis(),
                        originalTitle = item.originalTitle,
                        year = item.year,
                        quality = item.quality,
                        runtimeMinutes = item.runtimeMinutes,
                        rating = item.rating,
                        synopsis = item.synopsis,
                        genres = item.genres,
                        director = item.director,
                        castSummary = item.castSummary,
                        imdbId = item.imdbId,
                    ),
                )
                refreshStorageStats()
            } catch (_: Throwable) {
            } finally {
                _cineDownloadingProgress.value = _cineDownloadingProgress.value - episode.id
                removeActiveDownload(dlKey)
            }
        }
    }

    @OptIn(UnstableApi::class)
    fun deleteCineEpisode(episodeId: String) {
        val entry = store.library.value.downloadedCine.firstOrNull { it.episodeId == episodeId }
        scope.launch {
            if (entry != null) {
                if (entry.isHls) {
                    runCatching {
                        HlsDownloader(
                            MediaItem.fromUri(entry.streamUrl),
                            animeWriteDataSourceFactory(entry.referer),
                        ).remove()
                    }
                }
                runCatching { getAnimeSimpleCache().removeResource(entry.cacheKey) }
                entry.subtitlePath?.let { File(it).delete() }
            }
            store.removeDownloadedCine(episodeId)
            refreshStorageStats()
        }
    }

    fun downloadAudioTrack(track: MusicTrack) {
        if (_audioDownloadingIds.value.contains(track.id)) return
        val dlKey = "audio:${track.id}"
        upsertActiveDownload(
            ActiveDownloadItem(
                id = dlKey,
                kind = "MÚSICA",
                title = track.title,
                subtitle = track.artist,
                coverUrl = track.artworkUrl,
                progressPercent = null,
            ),
        )
        scope.launch {
            _audioDownloadingIds.value = _audioDownloadingIds.value + track.id
            try {
                val cfg = store.settings.value
                val effectiveQuality = if (cfg.audioQuality == AudioQuality.HIFI && cfg.hifiWifiOnly && !_isWifi.value) {
                    AudioQuality.HIGH
                } else {
                    cfg.audioQuality
                }
                val resolved = if (!track.streamUrl.isNullOrBlank()) {
                    null
                } else {
                    musicProvider.resolveAudioStream(
                        trackId = track.id,
                        customMusicEndpoint = cfg.musicEndpoint,
                        customYtEndpoint = cfg.youtubeEndpoint,
                        quality = effectiveQuality,
                        trackTitle = track.title,
                        trackArtist = track.artist,
                        preferSingleFileBts = true,
                        durationSec = track.durationSec,
                        jiosaavn320Enabled = cfg.jiosaavn320Enabled,
                    )
                }
                val url = track.streamUrl ?: resolved?.url ?: return@launch
                val headers = resolved?.headers ?: emptyMap()
                val bytes = http.getBytesDirect(url, headers = headers, timeoutMs = 30_000L)
                if (bytes.isEmpty()) return@launch
                val ext = when {
                    resolved?.mimeType?.contains("flac", ignoreCase = true) == true -> "flac"
                    resolved?.mimeType?.contains("webm", ignoreCase = true) == true -> "webm"
                    else -> "m4a"
                }
                val safeId = track.id.replace(Regex("[^a-zA-Z0-9._-]"), "_")
                val outFile = File(audioRoot, "$safeId.$ext")
                outFile.writeBytes(bytes)
                store.saveDownloadedAudio(
                    DownloadedAudioTrack(
                        trackId = track.id,
                        title = track.title,
                        artist = track.artist,
                        durationText = track.durationText,
                        artworkUrl = track.artworkUrl,
                        localFilePath = outFile.absolutePath,
                        sizeBytes = bytes.size.toLong(),
                        downloadedAtMs = System.currentTimeMillis(),
                    ),
                )
                refreshStorageStats()
            } catch (_: Throwable) {
            } finally {
                _audioDownloadingIds.value = _audioDownloadingIds.value - track.id
                removeActiveDownload(dlKey)
            }
        }
    }

    fun deleteAudioTrack(trackId: String) {
        val entry = store.library.value.downloadedAudio.firstOrNull { it.trackId == trackId }
        entry?.localFilePath?.let { File(it).delete() }
        store.removeDownloadedAudio(trackId)
        refreshStorageStats()
    }

    /**
     * Limpeza e manutenção inteligente de cache sem corromper journals ativos do OkHttp/Coil:
     * usa as APIs oficiais de evicção em memória/disco e remove apenas temporários órfãos.
     */
    fun runSmartCacheMaintenance(force: Boolean = false) {
        scope.launch {
            val now = System.currentTimeMillis()
            cleanStaleTempFiles(now, removeAllUpdates = false)

            val stats = computeStorageStats()
            val cfg = store.settings.value
            val nonUpdateCacheBytes = (stats.cacheBytes - stats.updatesCacheBytes).coerceAtLeast(0L)
            if (force || SmartCachePolicy.shouldAutoPrune(
                    cacheBytes = nonUpdateCacheBytes,
                    availableDeviceBytes = stats.availableDeviceBytes,
                    preset = cfg.cachePreset,
                    autoCleanEnabled = cfg.autoSmartCacheClean,
                )
            ) {
                evictManagedCaches(clearCoilDisk = force || stats.imageCacheBytes > cfg.cachePreset.imageMaxMb.toLong() * 1024L * 1024L)
            }
            _storageStats.value = computeStorageStats()
        }
    }

    fun clearHttpAndImageCaches() {
        scope.launch {
            evictManagedCaches(clearCoilDisk = true)
            cleanStaleTempFiles(System.currentTimeMillis(), removeAllUpdates = true)
            _storageStats.value = computeStorageStats()
        }
    }

    private fun evictManagedCaches(clearCoilDisk: Boolean) {
        http.cache.clear()
        runCatching { http.okHttp.cache?.evictAll() }
        runCatching {
            val loader = SingletonImageLoader.get(context)
            loader.memoryCache?.clear()
            if (clearCoilDisk) {
                loader.diskCache?.clear()
            }
        }
    }

    private fun cleanStaleTempFiles(nowMs: Long, removeAllUpdates: Boolean) {
        val updatesDir = File(context.cacheDir, "updates")
        if (updatesDir.exists()) {
            updatesDir.listFiles()?.forEach { f ->
                val isStaleTemp = f.name.endsWith(".part") && (nowMs - f.lastModified() > SmartCachePolicy.STALE_TEMP_AGE_MS)
                val isOldApk = f.name.endsWith(".apk") && (nowMs - f.lastModified() > SmartCachePolicy.STALE_TEMP_AGE_MS)
                if (removeAllUpdates || isStaleTemp || isOldApk) {
                    f.delete()
                }
            }
        }
        context.cacheDir.listFiles()?.forEach { f ->
            if (f.isFile && (f.name.endsWith(".tmp") || f.name.endsWith(".part"))) {
                f.delete()
            }
        }
        val mpdDir = File(context.cacheDir, "hifi_mpd")
        if (mpdDir.exists()) {
            mpdDir.listFiles()?.forEach { f ->
                if (removeAllUpdates || nowMs - f.lastModified() > SmartCachePolicy.STALE_TEMP_AGE_MS) {
                    f.delete()
                }
            }
        }
    }

    fun clearMangaDownloads() {
        scope.launch {
            mangaRoot.deleteRecursively()
            mangaRoot.mkdirs()
            store.clearDownloadedChaptersMetadata()
            refreshStorageStats()
        }
    }

    fun clearAudioDownloads() {
        scope.launch {
            audioRoot.deleteRecursively()
            audioRoot.mkdirs()
            store.clearDownloadedAudioMetadata()
            refreshStorageStats()
        }
    }

    @OptIn(UnstableApi::class)
    fun clearAnimeDownloads() {
        scope.launch {
            val entries = store.library.value.downloadedAnimes
            entries.forEach { entry ->
                if (entry.isHls) {
                    runCatching {
                        HlsDownloader(
                            MediaItem.fromUri(entry.streamUrl),
                            animeWriteDataSourceFactory(entry.referer),
                        ).remove()
                    }
                }
                runCatching { getAnimeSimpleCache().removeResource(entry.cacheKey) }
                entry.subtitlePath?.let { File(it).delete() }
            }
            animeSubsRoot.deleteRecursively()
            animeSubsRoot.mkdirs()
            store.clearDownloadedAnimesMetadata()
            refreshStorageStats()
        }
    }

    @OptIn(UnstableApi::class)
    fun clearCineDownloads() {
        scope.launch {
            val entries = store.library.value.downloadedCine
            entries.forEach { entry ->
                if (entry.isHls) {
                    runCatching {
                        HlsDownloader(
                            MediaItem.fromUri(entry.streamUrl),
                            animeWriteDataSourceFactory(entry.referer),
                        ).remove()
                    }
                }
                runCatching { getAnimeSimpleCache().removeResource(entry.cacheKey) }
                entry.subtitlePath?.let { File(it).delete() }
            }
            cineSubsRoot.deleteRecursively()
            cineSubsRoot.mkdirs()
            store.clearDownloadedCineMetadata()
            refreshStorageStats()
        }
    }

    @OptIn(UnstableApi::class)
    fun clearAllDownloads() {
        scope.launch {
            mangaRoot.deleteRecursively()
            audioRoot.deleteRecursively()
            mangaRoot.mkdirs()
            audioRoot.mkdirs()
            val animeEntries = store.library.value.downloadedAnimes
            animeEntries.forEach { entry ->
                if (entry.isHls) {
                    runCatching {
                        HlsDownloader(
                            MediaItem.fromUri(entry.streamUrl),
                            animeWriteDataSourceFactory(entry.referer),
                        ).remove()
                    }
                }
                runCatching { getAnimeSimpleCache().removeResource(entry.cacheKey) }
                entry.subtitlePath?.let { File(it).delete() }
            }
            animeSubsRoot.deleteRecursively()
            animeSubsRoot.mkdirs()
            val cineEntries = store.library.value.downloadedCine
            cineEntries.forEach { entry ->
                if (entry.isHls) {
                    runCatching {
                        HlsDownloader(
                            MediaItem.fromUri(entry.streamUrl),
                            animeWriteDataSourceFactory(entry.referer),
                        ).remove()
                    }
                }
                runCatching { getAnimeSimpleCache().removeResource(entry.cacheKey) }
                entry.subtitlePath?.let { File(it).delete() }
            }
            cineSubsRoot.deleteRecursively()
            cineSubsRoot.mkdirs()
            store.clearAllDownloadsMetadata()
            refreshStorageStats()
        }
    }

    private fun updateMangaProgress(p: ChapterDownloadProgress) {
        _mangaProgress.value = _mangaProgress.value + (p.chapterId to p)
    }

    private fun clearMangaProgress(chapterId: String) {
        _mangaProgress.value = _mangaProgress.value - chapterId
    }

    private fun upsertActiveDownload(item: ActiveDownloadItem) {
        val (wasEmpty, next) = synchronized(activeDownloadsLock) {
            val existing = _activeDownloads.value
            val idx = existing.indexOfFirst { it.id == item.id }
            val updated = if (idx >= 0) {
                existing.toMutableList().apply { set(idx, item) }
            } else {
                existing + item
            }
            _activeDownloads.value = updated
            (existing.isEmpty()) to updated
        }
        syncServiceThrottled(next, force = wasEmpty)
    }

    private fun updateActiveDownloadProgress(id: String, pct: Int, subtitle: String? = null) {
        val next = synchronized(activeDownloadsLock) {
            val existing = _activeDownloads.value
            val idx = existing.indexOfFirst { it.id == id }
            if (idx < 0) return
            val cur = existing[idx]
            val cleanPct = pct.coerceIn(0, 100)
            if (cur.progressPercent == cleanPct && (subtitle == null || cur.subtitle == subtitle)) return
            val updated = existing.toMutableList().apply {
                set(idx, cur.copy(progressPercent = cleanPct, subtitle = subtitle ?: cur.subtitle))
            }
            _activeDownloads.value = updated
            updated
        }
        syncServiceThrottled(next, force = false)
    }

    private fun removeActiveDownload(id: String) {
        val next = synchronized(activeDownloadsLock) {
            val updated = _activeDownloads.value.filterNot { it.id == id }
            _activeDownloads.value = updated
            updated
        }
        syncServiceThrottled(next, force = true)
    }

    private fun syncServiceThrottled(items: List<ActiveDownloadItem>, force: Boolean) {
        val key = if (items.isEmpty()) "empty" else items.joinToString("|") { "${it.id}:${it.progressPercent ?: -1}" }
        val now = System.currentTimeMillis()
        if (!force && key == lastServiceSyncKey) return
        if (!force && items.isNotEmpty() && (now - lastServiceSyncAtMs) < 850L) return
        lastServiceSyncKey = key
        lastServiceSyncAtMs = now
        KairoDownloadService.sync(context, items)
    }
}
