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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.File
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap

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
    val cineBytes: Long = 0L,
    val cacheBytes: Long = 0L,
    val imageCacheBytes: Long = 0L,
    val httpCacheBytes: Long = 0L,
    val updatesCacheBytes: Long = 0L,
    val otherCacheBytes: Long = 0L,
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
    val statusText: String = "Na fila",
    val startedAtMs: Long = System.currentTimeMillis(),
)

data class FailedDownloadItem(
    val id: String,
    val kind: String,
    val title: String,
    val subtitle: String,
    val coverUrl: String? = null,
    val errorReason: String,
    val failedAtMs: Long = System.currentTimeMillis(),
)

/**
 * Pure JVM policy for download queue limits, Wi-Fi protection, disk thresholds, and error mapping.
 */
object DownloadQueuePolicy {
    private const val MIN_VIDEO_FREE_BYTES = 180L * 1024L * 1024L
    private const val MIN_LIGHT_FREE_BYTES = 25L * 1024L * 1024L

    fun hasMinimumStorage(availableBytes: Long, isVideo: Boolean): Boolean {
        if (availableBytes <= 0L) return true
        val req = if (isVideo) MIN_VIDEO_FREE_BYTES else MIN_LIGHT_FREE_BYTES
        return availableBytes >= req
    }

    fun shouldBlockForWifiOnly(wifiOnlyEnabled: Boolean, isWifi: Boolean, isOnline: Boolean): Boolean {
        return wifiOnlyEnabled && isOnline && !isWifi
    }

    fun userFriendlyError(t: Throwable): String {
        if (t is HttpException) {
            return when (t.code) {
                403 -> "Acesso bloqueado (HTTP 403)"
                404 -> "Conteúdo não encontrado (404)"
                429 -> "Muitas requisições (429)"
                in 500..599 -> "Servidor instável (${t.code})"
                else -> "Erro HTTP ${t.code}"
            }
        }
        return when (t) {
            is SocketTimeoutException -> "Tempo limite esgotado"
            is UnknownHostException, is ConnectException -> "Falha de conexão"
            else -> t.message?.takeIf { it.isNotBlank() && it.length <= 64 } ?: "Falha no download"
        }
    }

    fun isTransientFailure(t: Throwable): Boolean {
        if (t is HttpException) return t.code in listOf(408, 429, 500, 502, 503, 504)
        return t is SocketTimeoutException || t is IOException
    }
}

/**
 * Pure JVM policy deciding when automatic cache pruning / low-space protection should run.
 */
private const val STARTUP_MAINTENANCE_DELAY_MS = 8_000L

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

/** Grava num arquivo temporário e renomeia: um download interrompido nunca fica com cara de completo. */
fun writeFileAtomically(target: File, data: ByteArray) {
    val part = File(target.parentFile, "${target.name}.part")
    try {
        part.writeBytes(data)
        if (!part.renameTo(target)) part.copyTo(target, overwrite = true)
    } finally {
        part.delete()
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

    private val _failedDownloads = MutableStateFlow<List<FailedDownloadItem>>(emptyList())
    val failedDownloads: StateFlow<List<FailedDownloadItem>> = _failedDownloads.asStateFlow()

    private val _downloadNotice = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val downloadNotice: SharedFlow<String> = _downloadNotice.asSharedFlow()

    private val activeDownloadsLock = Any()
    private val videoQueueSem = Semaphore(2)
    private val audioQueueSem = Semaphore(3)
    private val mangaQueueSem = Semaphore(2)
    private val activeJobs = ConcurrentHashMap<String, Job>()
    private val activeCancelHooks = ConcurrentHashMap<String, () -> Unit>()
    private val canceledKeys = ConcurrentHashMap.newKeySet<String>()
    private val retryHooks = ConcurrentHashMap<String, () -> Unit>()

    @Volatile
    private var lastServiceSyncAtMs: Long = 0L

    @Volatile
    private var lastServiceSyncKey: String = ""

    @Volatile
    private var lastNoticeText: String = ""

    @Volatile
    private var lastNoticeAtMs: Long = 0L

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
        val lib = store.library.value
        val mangaBytes = dirSize(mangaRoot)
        val audioBytes = dirSize(audioRoot)
        val totalVideoCacheBytes = dirSize(animeCacheRoot)
        val cineMetaBytes = lib.downloadedCine.sumOf { it.sizeBytes }.coerceAtMost(totalVideoCacheBytes)
        val cineBytes = cineMetaBytes + dirSize(cineSubsRoot)
        val animeBytes = (totalVideoCacheBytes - cineMetaBytes).coerceAtLeast(0L) + dirSize(animeSubsRoot)
        val imageCacheBytes = dirSize(File(context.cacheDir, "image_cache"))
        val httpCacheBytes = dirSize(File(context.cacheDir, "http_cache"))
        val updatesCacheBytes = dirSize(File(context.cacheDir, "updates"))
        val totalCacheBytes = dirSize(context.cacheDir)
        val otherCacheBytes = (totalCacheBytes - imageCacheBytes - httpCacheBytes - updatesCacheBytes).coerceAtLeast(0L)
        val stat = runCatching { StatFs(context.filesDir.absolutePath) }.getOrNull()
        val avail = stat?.availableBytes ?: 0L
        return StorageStats(
            usedBytes = mangaBytes + audioBytes + animeBytes + cineBytes + totalCacheBytes,
            mangaBytes = mangaBytes,
            audioBytes = audioBytes,
            animeBytes = animeBytes,
            cineBytes = cineBytes,
            cacheBytes = totalCacheBytes,
            imageCacheBytes = imageCacheBytes,
            httpCacheBytes = httpCacheBytes,
            updatesCacheBytes = updatesCacheBytes,
            otherCacheBytes = otherCacheBytes,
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
        val dlKey = "manga:${chapter.id}"
        if (activeJobs[dlKey]?.isActive == true) return
        val chapNumLabel = chapter.number?.let { "Cap. $it" } ?: "Capítulo"
        val preflightError = checkPreflight(isVideo = false)
        if (preflightError != null) {
            emitDownloadNotice(preflightError)
            recordFailure(
                FailedDownloadItem(dlKey, "MANGÁ", mangaTitle, chapNumLabel, mangaCoverUrl, preflightError),
                retryAction = { downloadMangaChapter(mangaId, mangaTitle, mangaCoverUrl, chapter, manga) },
            )
            return
        }
        dismissFailedDownload(dlKey)
        canceledKeys.remove(dlKey)
        updateMangaProgress(ChapterDownloadProgress(chapter.id, 0, chapter.pagesCount, indeterminate = true))
        upsertActiveDownload(
            ActiveDownloadItem(
                id = dlKey,
                kind = "MANGÁ",
                title = mangaTitle,
                subtitle = chapNumLabel,
                coverUrl = mangaCoverUrl,
                progressPercent = null,
                statusText = "Na fila",
            ),
        )
        val job = scope.launch {
            val self = coroutineContext[Job]
            try {
                mangaQueueSem.withPermit {
                    coroutineContext.ensureActive()
                    updateActiveDownloadStatus(dlKey, "Buscando páginas...")
                    val pages = withRetry { mangaProvider.chapterPages(chapter.id) }
                    if (pages.isEmpty()) throw IllegalStateException("Páginas indisponíveis")

                    val safeDirName = chapter.id.replace(Regex("[^a-zA-Z0-9._-]"), "_")
                    val dir = File(mangaRoot, safeDirName).apply { mkdirs() }
                    val sem = Semaphore(3)
                    var done = 0
                    var totalBytes = 0L
                    val lock = Any()

                    updateMangaProgress(ChapterDownloadProgress(chapter.id, 0, pages.size, indeterminate = false))
                    updateActiveDownloadProgress(dlKey, 0, "$chapNumLabel (0/${pages.size} págs)", "Baixando...")

                    coroutineScope {
                        pages.mapIndexed { index, url ->
                            async {
                                sem.withPermit {
                                    coroutineContext.ensureActive()
                                    val target = File(dir, "%04d.img".format(index))
                                    val bytes = if (target.exists() && target.length() > 0) {
                                        target.length()
                                    } else {
                                        val data = withRetry { http.getBytes(url, timeoutMs = 12_000L) }
                                        if (data.isEmpty()) throw IllegalStateException("Página ${index + 1} veio vazia")
                                        writeFileAtomically(target, data)
                                        data.size.toLong()
                                    }
                                    synchronized(lock) {
                                        done++
                                        totalBytes += bytes
                                        updateMangaProgress(
                                            ChapterDownloadProgress(chapter.id, done, pages.size, indeterminate = false),
                                        )
                                        val pct = if (pages.isNotEmpty()) ((done * 100) / pages.size).coerceIn(0, 99) else 0
                                        updateActiveDownloadProgress(dlKey, pct, "$chapNumLabel ($done/${pages.size} págs)", "Baixando...")
                                    }
                                }
                            }
                        }.awaitAll()
                    }
                    if (totalBytes <= 0L) throw IllegalStateException("Nenhuma página baixada")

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
                }
            } catch (t: Throwable) {
                if (t is CancellationException || self?.isCancelled == true || canceledKeys.contains(dlKey)) {
                    // Canceled intentionally by user
                } else {
                    val reason = DownloadQueuePolicy.userFriendlyError(t)
                    recordFailure(
                        FailedDownloadItem(dlKey, "MANGÁ", mangaTitle, chapNumLabel, mangaCoverUrl, reason),
                        retryAction = { downloadMangaChapter(mangaId, mangaTitle, mangaCoverUrl, chapter, manga) },
                    )
                }
            } finally {
                // Cancelado e reiniciado: o estado passou a ser do download novo.
                if (ownsDownload(dlKey, self)) {
                    activeJobs.remove(dlKey)
                    activeCancelHooks.remove(dlKey)
                    canceledKeys.remove(dlKey)
                    clearMangaProgress(chapter.id)
                    removeActiveDownload(dlKey)
                }
            }
        }
        activeJobs[dlKey] = job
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
    private suspend fun downloadVideoToCache(
        dlKey: String,
        cand: VideoStreamCandidate,
        cacheKey: String,
        referer: String?,
        onPercent: (Int) -> Unit,
    ): Long {
        val cacheDsFactory = animeWriteDataSourceFactory(referer)
        var cachedBytes = 0L
        if (cand.isHls) {
            val mediaItem = MediaItem.Builder().setUri(cand.url).build()
            val hlsDownloader = HlsDownloader(mediaItem, cacheDsFactory)
            activeCancelHooks[dlKey] = { runCatching { hlsDownloader.cancel() } }
            hlsDownloader.download { contentLength, bytesDownloaded, percentDownloaded ->
                if (canceledKeys.contains(dlKey)) throw CancellationException("Download cancelado")
                cachedBytes = bytesDownloaded
                val pct = percentDownloaded.takeIf { !it.isNaN() && it >= 0f }
                    ?.toInt()?.coerceIn(0, 99)
                    ?: if (contentLength > 0L) ((bytesDownloaded * 100L) / contentLength).toInt().coerceIn(0, 99) else 0
                onPercent(pct)
            }
        } else {
            val dataSpec = DataSpec.Builder()
                .setUri(Uri.parse(cand.url))
                .setKey(cacheKey)
                .build()
            val ds = cacheDsFactory.createDataSource()
            val writer = CacheWriter(ds, dataSpec, null) { reqLen, bytesCached, _ ->
                if (canceledKeys.contains(dlKey)) throw CancellationException("Download cancelado")
                cachedBytes = bytesCached
                if (reqLen > 0L) {
                    onPercent(((bytesCached * 100L) / reqLen).toInt().coerceIn(0, 99))
                }
            }
            activeCancelHooks[dlKey] = { runCatching { writer.cancel() } }
            writer.cache()
        }
        return cachedBytes
    }

    @OptIn(UnstableApi::class)
    fun downloadAnimeEpisode(anime: AnimeItem, episode: AnimeEpisode) {
        if (_animeDownloadingProgress.value.containsKey(episode.id)) return
        val dlKey = "anime:${episode.id}"
        if (activeJobs[dlKey]?.isActive == true) return
        val cleanTitle = episode.title?.takeIf { it.isNotBlank() }
        val epLabel = if (cleanTitle != null) {
            "Ep. ${"%02d".format(episode.number)} · $cleanTitle"
        } else {
            "Episódio ${"%02d".format(episode.number)}"
        }
        val preflightError = checkPreflight(isVideo = true)
        if (preflightError != null) {
            emitDownloadNotice(preflightError)
            recordFailure(
                FailedDownloadItem(dlKey, "ANIME", anime.title, epLabel, anime.posterUrl, preflightError),
                retryAction = { downloadAnimeEpisode(anime, episode) },
            )
            return
        }
        dismissFailedDownload(dlKey)
        canceledKeys.remove(dlKey)
        _animeDownloadingProgress.update { it + (episode.id to 0) }
        upsertActiveDownload(
            ActiveDownloadItem(
                id = dlKey,
                kind = "ANIME",
                title = anime.title,
                subtitle = epLabel,
                coverUrl = anime.posterUrl,
                progressPercent = null,
                statusText = "Na fila",
            ),
        )
        val job = scope.launch {
            val self = coroutineContext[Job]
            var cacheKey: String? = null
            var subPath: String? = null
            try {
                videoQueueSem.withPermit {
                    coroutineContext.ensureActive()
                    updateActiveDownloadStatus(dlKey, "Resolvendo stream...")
                    var streams = withRetry { animeProvider.resolveEpisodeStreams(anime, episode) }
                    if (streams.isEmpty()) {
                        streams = withRetry { animeProvider.resolveFailoverStreams(anime, episode) }
                    }
                    val cand = AnimeOfflinePolicy.selectDownloadCandidate(
                        streams = streams,
                        preferDataSaver = store.settings.value.videoDataSaver,
                    ) ?: throw IllegalStateException("Stream indisponível")

                    val key = AnimeOfflinePolicy.cacheKeyForEpisode(episode.id)
                    cacheKey = key
                    val referer = cand.headers["Referer"] ?: cand.headers["referer"]
                    subPath = cand.subtitleVttText?.takeIf { it.isNotBlank() }?.let { vtt ->
                        val subFile = File(animeSubsRoot, "$key.vtt")
                        subFile.writeText(vtt, Charsets.UTF_8)
                        subFile.absolutePath
                    }

                    updateActiveDownloadProgress(dlKey, 0, epLabel, "Baixando...")
                    val cachedBytes = downloadVideoToCache(dlKey, cand, key, referer) { pct ->
                        _animeDownloadingProgress.update { it + (episode.id to pct) }
                        updateActiveDownloadProgress(dlKey, pct, epLabel, "Baixando...")
                    }

                    store.saveDownloadedAnime(
                        DownloadedAnimeEpisode(
                            episodeId = episode.id,
                            animeId = anime.id,
                            animeTitle = anime.title,
                            coverUrl = anime.posterUrl,
                            episodeNumber = episode.number,
                            label = epLabel,
                            audioType = episode.audioType ?: anime.audioMix,
                            streamUrl = cand.url,
                            isHls = cand.isHls,
                            referer = referer,
                            subtitlePath = subPath,
                            cacheKey = key,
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
                }
            } catch (t: Throwable) {
                if (t is CancellationException || self?.isCancelled == true || canceledKeys.contains(dlKey)) {
                    if (ownsDownload(dlKey, self)) {
                        cacheKey?.let { k -> runCatching { getAnimeSimpleCache().removeResource(k) } }
                        subPath?.let { p -> runCatching { File(p).delete() } }
                    }
                } else {
                    val reason = DownloadQueuePolicy.userFriendlyError(t)
                    recordFailure(
                        FailedDownloadItem(dlKey, "ANIME", anime.title, epLabel, anime.posterUrl, reason),
                        retryAction = { downloadAnimeEpisode(anime, episode) },
                    )
                }
            } finally {
                // Cancelado e reiniciado: o estado passou a ser do download novo.
                if (ownsDownload(dlKey, self)) {
                    activeJobs.remove(dlKey)
                    activeCancelHooks.remove(dlKey)
                    canceledKeys.remove(dlKey)
                    _animeDownloadingProgress.update { it - episode.id }
                    removeActiveDownload(dlKey)
                }
            }
        }
        activeJobs[dlKey] = job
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
        val dlKey = "cine:${episode.id}"
        if (activeJobs[dlKey]?.isActive == true) return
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
        val kindLabel = if (item.isMovie) "CINE · FILME" else "CINE · SÉRIE"
        val preflightError = checkPreflight(isVideo = true)
        if (preflightError != null) {
            emitDownloadNotice(preflightError)
            recordFailure(
                FailedDownloadItem(dlKey, kindLabel, item.title, cineEpLabel, item.posterUrl, preflightError),
                retryAction = { downloadCineEpisode(item, episode) },
            )
            return
        }
        dismissFailedDownload(dlKey)
        canceledKeys.remove(dlKey)
        _cineDownloadingProgress.update { it + (episode.id to 0) }
        upsertActiveDownload(
            ActiveDownloadItem(
                id = dlKey,
                kind = kindLabel,
                title = item.title,
                subtitle = cineEpLabel,
                coverUrl = item.posterUrl,
                progressPercent = null,
                statusText = "Na fila",
            ),
        )
        val job = scope.launch {
            val self = coroutineContext[Job]
            var cacheKey: String? = null
            var subPath: String? = null
            try {
                videoQueueSem.withPermit {
                    coroutineContext.ensureActive()
                    updateActiveDownloadStatus(dlKey, "Resolvendo stream...")
                    val cfg = store.settings.value
                    val streams = withRetry {
                        provider.resolveStreamCandidates(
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
                    }
                    var cand = AnimeOfflinePolicy.selectDownloadCandidate(
                        streams = streams,
                        preferDataSaver = cfg.videoDataSaver,
                    ) ?: throw IllegalStateException("Stream indisponível")

                    val key = CineOfflinePolicy.cacheKeyForEpisode(episode.id)
                    cacheKey = key
                    var referer = cand.headers["Referer"] ?: cand.headers["referer"]
                    subPath = cand.subtitleVttText?.takeIf { it.isNotBlank() }?.let { vtt ->
                        val subFile = File(cineSubsRoot, "$key.vtt")
                        subFile.writeText(vtt, Charsets.UTF_8)
                        subFile.absolutePath
                    }

                    var resolvedImdbId = item.imdbId
                    updateActiveDownloadProgress(dlKey, 0, cineEpLabel, "Baixando...")
                    val cachedBytes = try {
                        downloadVideoToCache(dlKey, cand, key, referer) { pct ->
                            _cineDownloadingProgress.update { it + (episode.id to pct) }
                            updateActiveDownloadProgress(dlKey, pct, cineEpLabel, "Baixando...")
                        }
                    } catch (primaryErr: Throwable) {
                        if (primaryErr is CancellationException || self?.isCancelled == true || canceledKeys.contains(dlKey)) {
                            throw primaryErr
                        }
                        updateActiveDownloadStatus(dlKey, "Tentando fonte reserva...")
                        val (fbStreams, fbImdbId) = provider.resolveFallbackStreams(
                            pageUrl = episode.pageUrl,
                            audioPref = cfg.animeAudioPref,
                            imdbId = item.imdbId,
                            isMovie = item.isMovie,
                            seasonNumber = episode.seasonNumber,
                            episodeNumber = episode.number,
                            title = item.title,
                            originalTitle = item.originalTitle,
                            year = item.year,
                            excludeUrls = streams.map { it.url }.toSet(),
                        )
                        if (resolvedImdbId == null && !fbImdbId.isNullOrBlank()) {
                            resolvedImdbId = fbImdbId
                        }
                        val fbCand = AnimeOfflinePolicy.selectDownloadCandidate(
                            streams = fbStreams,
                            preferDataSaver = cfg.videoDataSaver,
                        ) ?: throw primaryErr
                        runCatching { getAnimeSimpleCache().removeResource(key) }
                        cand = fbCand
                        referer = cand.headers["Referer"] ?: cand.headers["referer"]
                        updateActiveDownloadProgress(dlKey, 0, cineEpLabel, "Baixando (reserva)...")
                        downloadVideoToCache(dlKey, cand, key, referer) { pct ->
                            _cineDownloadingProgress.update { it + (episode.id to pct) }
                            updateActiveDownloadProgress(dlKey, pct, cineEpLabel, "Baixando (reserva)...")
                        }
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
                            cacheKey = key,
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
                            imdbId = resolvedImdbId,
                        ),
                    )
                    refreshStorageStats()
                }
            } catch (t: Throwable) {
                if (t is CancellationException || self?.isCancelled == true || canceledKeys.contains(dlKey)) {
                    if (ownsDownload(dlKey, self)) {
                        cacheKey?.let { k -> runCatching { getAnimeSimpleCache().removeResource(k) } }
                        subPath?.let { p -> runCatching { File(p).delete() } }
                    }
                } else {
                    val reason = DownloadQueuePolicy.userFriendlyError(t)
                    recordFailure(
                        FailedDownloadItem(dlKey, kindLabel, item.title, cineEpLabel, item.posterUrl, reason),
                        retryAction = { downloadCineEpisode(item, episode) },
                    )
                }
            } finally {
                // Cancelado e reiniciado: o estado passou a ser do download novo.
                if (ownsDownload(dlKey, self)) {
                    activeJobs.remove(dlKey)
                    activeCancelHooks.remove(dlKey)
                    canceledKeys.remove(dlKey)
                    _cineDownloadingProgress.update { it - episode.id }
                    removeActiveDownload(dlKey)
                }
            }
        }
        activeJobs[dlKey] = job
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
        if (activeJobs[dlKey]?.isActive == true) return
        val preflightError = checkPreflight(isVideo = false)
        if (preflightError != null) {
            emitDownloadNotice(preflightError)
            recordFailure(
                FailedDownloadItem(dlKey, "MÚSICA", track.title, track.artist, track.artworkUrl, preflightError),
                retryAction = { downloadAudioTrack(track) },
            )
            return
        }
        dismissFailedDownload(dlKey)
        canceledKeys.remove(dlKey)
        _audioDownloadingIds.update { it + track.id }
        upsertActiveDownload(
            ActiveDownloadItem(
                id = dlKey,
                kind = "MÚSICA",
                title = track.title,
                subtitle = track.artist,
                coverUrl = track.artworkUrl,
                progressPercent = null,
                statusText = "Na fila",
            ),
        )
        val job = scope.launch {
            val self = coroutineContext[Job]
            var tmpOutFile: File? = null
            try {
                audioQueueSem.withPermit {
                    coroutineContext.ensureActive()
                    updateActiveDownloadStatus(dlKey, "Buscando áudio...")
                    val cfg = store.settings.value
                    val effectiveQuality = if (cfg.audioQuality == AudioQuality.HIFI && cfg.hifiWifiOnly && !_isWifi.value) {
                        AudioQuality.HIGH
                    } else {
                        cfg.audioQuality
                    }
                    val resolved = if (!track.streamUrl.isNullOrBlank()) {
                        null
                    } else {
                        withRetry {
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
                    }
                    val url = track.streamUrl ?: resolved?.url ?: throw IllegalStateException("Áudio indisponível")
                    val headers = resolved?.headers ?: emptyMap()
                    updateActiveDownloadProgress(dlKey, 0, track.artist, "Baixando...")
                    val bytes = withRetry {
                        http.getBytesDirect(url, headers = headers, timeoutMs = 30_000L) { downloaded, total ->
                            if (total > 0L) {
                                val pct = ((downloaded * 100L) / total).toInt().coerceIn(0, 99)
                                updateActiveDownloadProgress(dlKey, pct, track.artist, "Baixando...")
                            }
                        }
                    }
                    if (bytes.isEmpty()) throw IllegalStateException("Arquivo de áudio vazio")
                    val ext = when {
                        resolved?.mimeType?.contains("flac", ignoreCase = true) == true -> "flac"
                        resolved?.mimeType?.contains("webm", ignoreCase = true) == true -> "webm"
                        else -> "m4a"
                    }
                    val safeId = track.id.replace(Regex("[^a-zA-Z0-9._-]"), "_")
                    val outFile = File(audioRoot, "$safeId.$ext")
                    writeFileAtomically(outFile, bytes)
                    tmpOutFile = outFile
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
                }
            } catch (t: Throwable) {
                if (t is CancellationException || self?.isCancelled == true || canceledKeys.contains(dlKey)) {
                    tmpOutFile?.let { runCatching { it.delete() } }
                } else {
                    val reason = DownloadQueuePolicy.userFriendlyError(t)
                    recordFailure(
                        FailedDownloadItem(dlKey, "MÚSICA", track.title, track.artist, track.artworkUrl, reason),
                        retryAction = { downloadAudioTrack(track) },
                    )
                }
            } finally {
                // Cancelado e reiniciado: o estado passou a ser do download novo.
                if (ownsDownload(dlKey, self)) {
                    activeJobs.remove(dlKey)
                    activeCancelHooks.remove(dlKey)
                    canceledKeys.remove(dlKey)
                    _audioDownloadingIds.update { it - track.id }
                    removeActiveDownload(dlKey)
                }
            }
        }
        activeJobs[dlKey] = job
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
    fun runSmartCacheMaintenance(force: Boolean = false, onComplete: ((freedBytes: Long) -> Unit)? = null) {
        scope.launch {
            // Na abertura do app a manutenção espera: as primeiras telas e capas têm prioridade de disco.
            if (!force) delay(STARTUP_MAINTENANCE_DELAY_MS)
            val before = computeStorageStats()
            val now = System.currentTimeMillis()
            cleanStaleTempFiles(now, removeAllUpdates = false)
            if (force || store.settings.value.autoSmartCacheClean) {
                cleanOrphanOfflineFiles(now)
            }

            val cleanedFiles = force || store.settings.value.autoSmartCacheClean
            val stats = if (cleanedFiles) computeStorageStats() else before
            val cfg = store.settings.value
            val nonUpdateCacheBytes = (stats.cacheBytes - stats.updatesCacheBytes).coerceAtLeast(0L)
            val lowDisk = stats.availableDeviceBytes in 1L until SmartCachePolicy.LOW_DEVICE_FREE_BYTES
            val imageSoftLimit = (cfg.cachePreset.imageMaxMb.toLong() * 1024L * 1024L * 1.4).toLong()
            val httpLimit = cfg.cachePreset.httpMaxMb.toLong() * 1024L * 1024L
            val prune = force || SmartCachePolicy.shouldAutoPrune(
                    cacheBytes = nonUpdateCacheBytes,
                    availableDeviceBytes = stats.availableDeviceBytes,
                    preset = cfg.cachePreset,
                    autoCleanEnabled = cfg.autoSmartCacheClean,
                )
            if (prune) {
                val protected = KairoBehaviorPolicy.protectedCachePrefixes(store.library.value)
                evictManagedCaches(
                    clearAllMemory = false,
                    protectedPrefixes = protected,
                    // OkHttp e Coil já respeitam o próprio limite de disco (LRU): apagar tudo só quando
                    // o aparelho está sem espaço, senão as capas somem e voltam a ser baixadas.
                    clearOkHttpDisk = force || lowDisk || stats.httpCacheBytes > httpLimit * 2,
                    clearCoilDisk = lowDisk || stats.imageCacheBytes > imageSoftLimit * 2,
                )
            }
            val after = if (prune) computeStorageStats() else stats
            _storageStats.value = after
            onComplete?.invoke((before.usedBytes - after.usedBytes).coerceAtLeast(0L))
        }
    }

    fun clearHttpAndImageCaches(onComplete: (() -> Unit)? = null) {
        scope.launch {
            evictManagedCaches(
                clearAllMemory = true,
                protectedPrefixes = emptySet(),
                clearOkHttpDisk = true,
                clearCoilDisk = true,
            )
            cleanStaleTempFiles(System.currentTimeMillis(), removeAllUpdates = true)
            _storageStats.value = computeStorageStats()
            onComplete?.invoke()
        }
    }

    private fun evictManagedCaches(
        clearAllMemory: Boolean,
        protectedPrefixes: Set<String>,
        clearOkHttpDisk: Boolean,
        clearCoilDisk: Boolean,
    ) {
        if (clearAllMemory) {
            http.cache.clear()
        } else {
            http.cache.evictColdEntries(protectedPrefixes)
        }
        if (clearOkHttpDisk) {
            runCatching { http.okHttp.cache?.evictAll() }
        }
        runCatching {
            val loader = SingletonImageLoader.get(context)
            // A memória só é limpa a pedido do usuário: limpar por causa do disco fazia as capas
            // da tela piscarem e recarregarem.
            if (clearAllMemory) {
                loader.memoryCache?.clear()
            }
            if (clearCoilDisk) {
                loader.diskCache?.clear()
            }
        }
    }

    @OptIn(UnstableApi::class)
    private fun cleanOrphanOfflineFiles(nowMs: Long) {
        val minAgeMs = 60 * 60_000L
        val lib = store.library.value

        val validMangaDirs = lib.downloadedChapters.map { File(it.localDir).name }.toSet()
        val activeMangaDirs = _mangaProgress.value.keys.map { it.replace(Regex("[^a-zA-Z0-9._-]"), "_") }.toSet()
        mangaRoot.listFiles()?.forEach { f ->
            if (f.isDirectory && f.name !in validMangaDirs && f.name !in activeMangaDirs && (nowMs - f.lastModified() > minAgeMs)) {
                f.deleteRecursively()
            }
        }

        val validAudioFiles = lib.downloadedAudio.map { File(it.localFilePath).name }.toSet()
        val activeAudioPrefixes = _audioDownloadingIds.value.map { it.replace(Regex("[^a-zA-Z0-9._-]"), "_") }.toSet()
        audioRoot.listFiles()?.forEach { f ->
            val active = activeAudioPrefixes.any { f.name.startsWith("$it.") }
            if (f.isFile && f.name !in validAudioFiles && !active && (nowMs - f.lastModified() > minAgeMs)) {
                f.delete()
            }
        }

        val validAnimeSubs = buildSet {
            lib.downloadedAnimes.mapNotNullTo(this) { it.subtitlePath?.let { p -> File(p).name } }
            _animeDownloadingProgress.value.keys.forEach { add("${AnimeOfflinePolicy.cacheKeyForEpisode(it)}.vtt") }
        }
        animeSubsRoot.listFiles()?.forEach { f ->
            if (f.isFile && f.name !in validAnimeSubs && (nowMs - f.lastModified() > minAgeMs)) {
                f.delete()
            }
        }

        val validCineSubs = buildSet {
            lib.downloadedCine.mapNotNullTo(this) { it.subtitlePath?.let { p -> File(p).name } }
            _cineDownloadingProgress.value.keys.forEach { add("${CineOfflinePolicy.cacheKeyForEpisode(it)}.vtt") }
        }
        cineSubsRoot.listFiles()?.forEach { f ->
            if (f.isFile && f.name !in validCineSubs && (nowMs - f.lastModified() > minAgeMs)) {
                f.delete()
            }
        }

        // Remove only orphaned progressive MP4 cache keys (preserve HLS segment URLs)
        if ((animeCacheRoot.listFiles()?.isNotEmpty() == true)) {
            val validKeys = buildSet {
                lib.downloadedAnimes.forEach { add(it.cacheKey) }
                lib.downloadedCine.forEach { add(it.cacheKey) }
                _animeDownloadingProgress.value.keys.forEach { add(AnimeOfflinePolicy.cacheKeyForEpisode(it)) }
                _cineDownloadingProgress.value.keys.forEach { add(CineOfflinePolicy.cacheKeyForEpisode(it)) }
            }
            runCatching {
                val cache = getAnimeSimpleCache()
                cache.keys.toList().forEach { key ->
                    val isManagedProgressive = key.startsWith("kairo_ep_") || key.startsWith("cine_")
                    if (isManagedProgressive && key !in validKeys) {
                        cache.removeResource(key)
                    }
                }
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

    private fun cancelDownloadsByPrefix(prefix: String) {
        val keys = (_activeDownloads.value.map { it.id } + activeJobs.keys.toList())
            .filter { it.startsWith(prefix) }
            .distinct()
        keys.forEach { cancelDownload(it) }
        _failedDownloads.update { current -> current.filterNot { it.id.startsWith(prefix) } }
        retryHooks.keys.filter { it.startsWith(prefix) }.forEach { retryHooks.remove(it) }
    }

    fun clearMangaDownloads() {
        cancelDownloadsByPrefix("manga:")
        scope.launch {
            mangaRoot.deleteRecursively()
            mangaRoot.mkdirs()
            store.clearDownloadedChaptersMetadata()
            refreshStorageStats()
        }
    }

    fun clearAudioDownloads() {
        cancelDownloadsByPrefix("audio:")
        scope.launch {
            audioRoot.deleteRecursively()
            audioRoot.mkdirs()
            store.clearDownloadedAudioMetadata()
            refreshStorageStats()
        }
    }

    @OptIn(UnstableApi::class)
    fun clearAnimeDownloads() {
        cancelDownloadsByPrefix("anime:")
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
        cancelDownloadsByPrefix("cine:")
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
        cancelAllDownloads()
        _failedDownloads.value = emptyList()
        retryHooks.clear()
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

    private fun ownsDownload(dlKey: String, job: Job?): Boolean = activeJobs[dlKey].let { it == null || it === job }

    private fun updateMangaProgress(p: ChapterDownloadProgress) {
        _mangaProgress.update { it + (p.chapterId to p) }
    }

    private fun clearMangaProgress(chapterId: String) {
        _mangaProgress.update { it - chapterId }
    }

    fun cancelDownload(dlKey: String) {
        canceledKeys.add(dlKey)
        activeCancelHooks.remove(dlKey)?.invoke()
        activeJobs.remove(dlKey)?.cancel()
        removeActiveDownload(dlKey)
        when {
            dlKey.startsWith("manga:") -> clearMangaProgress(dlKey.removePrefix("manga:"))
            dlKey.startsWith("anime:") -> _animeDownloadingProgress.update { it - dlKey.removePrefix("anime:") }
            dlKey.startsWith("cine:") -> _cineDownloadingProgress.update { it - dlKey.removePrefix("cine:") }
            dlKey.startsWith("audio:") -> _audioDownloadingIds.update { it - dlKey.removePrefix("audio:") }
        }
    }

    fun cancelAllDownloads() {
        val keys = _activeDownloads.value.map { it.id } + activeJobs.keys.toList()
        keys.distinct().forEach { cancelDownload(it) }
        emitDownloadNotice("Downloads cancelados")
    }

    fun retryFailedDownload(dlKey: String) {
        _failedDownloads.update { current -> current.filterNot { it.id == dlKey } }
        retryHooks.remove(dlKey)?.invoke()
    }

    fun dismissFailedDownload(dlKey: String) {
        _failedDownloads.update { current -> current.filterNot { it.id == dlKey } }
        retryHooks.remove(dlKey)
    }

    private fun checkPreflight(isVideo: Boolean): String? {
        if (!_isOnline.value) return "Sem conexão com a internet"
        if (isVideo && DownloadQueuePolicy.shouldBlockForWifiOnly(
                wifiOnlyEnabled = store.settings.value.videoDownloadsWifiOnly,
                isWifi = _isWifi.value,
                isOnline = _isOnline.value,
            )
        ) {
            return "Downloads de vídeo só no Wi-Fi (ative nas Configurações)"
        }
        val avail = runCatching { StatFs(context.filesDir.absolutePath).availableBytes }.getOrDefault(0L)
        if (!DownloadQueuePolicy.hasMinimumStorage(avail, isVideo)) {
            return "Espaço livre insuficiente para download"
        }
        return null
    }

    private suspend fun <T> withRetry(retries: Int = 1, block: suspend () -> T): T {
        var attempt = 0
        while (true) {
            kotlin.coroutines.coroutineContext.ensureActive()
            try {
                return block()
            } catch (t: Throwable) {
                kotlin.coroutines.coroutineContext.ensureActive()
                if (t is CancellationException) throw t
                if (attempt >= retries || !DownloadQueuePolicy.isTransientFailure(t)) throw t
                attempt++
                delay(900L)
            }
        }
    }

    private fun emitDownloadNotice(msg: String) {
        val now = System.currentTimeMillis()
        if (msg == lastNoticeText && (now - lastNoticeAtMs) < 2_500L) return
        lastNoticeText = msg
        lastNoticeAtMs = now
        _downloadNotice.tryEmit(msg)
    }

    private fun recordFailure(item: FailedDownloadItem, retryAction: () -> Unit) {
        retryHooks[item.id] = retryAction
        _failedDownloads.update { current -> (listOf(item) + current.filterNot { it.id == item.id }).take(15) }
    }

    private fun upsertActiveDownload(item: ActiveDownloadItem) {
        val wasEmpty = synchronized(activeDownloadsLock) {
            val existing = _activeDownloads.value
            val idx = existing.indexOfFirst { it.id == item.id }
            val updated = if (idx >= 0) {
                existing.toMutableList().apply { set(idx, item) }
            } else {
                existing + item
            }
            _activeDownloads.value = updated
            existing.isEmpty()
        }
        syncServiceThrottled(force = wasEmpty)
    }

    private fun updateActiveDownloadStatus(id: String, statusText: String) {
        synchronized(activeDownloadsLock) {
            val existing = _activeDownloads.value
            val idx = existing.indexOfFirst { it.id == id }
            if (idx < 0) return
            val cur = existing[idx]
            if (cur.statusText == statusText) return
            val updated = existing.toMutableList().apply { set(idx, cur.copy(statusText = statusText)) }
            _activeDownloads.value = updated
        }
        syncServiceThrottled(force = false)
    }

    private fun updateActiveDownloadProgress(id: String, pct: Int, subtitle: String? = null, statusText: String? = null) {
        synchronized(activeDownloadsLock) {
            val existing = _activeDownloads.value
            val idx = existing.indexOfFirst { it.id == id }
            if (idx < 0) return
            val cur = existing[idx]
            val cleanPct = pct.coerceIn(0, 100)
            if (cur.progressPercent == cleanPct &&
                (subtitle == null || cur.subtitle == subtitle) &&
                (statusText == null || cur.statusText == statusText)
            ) {
                return
            }
            val updated = existing.toMutableList().apply {
                set(
                    idx,
                    cur.copy(
                        progressPercent = cleanPct,
                        subtitle = subtitle ?: cur.subtitle,
                        statusText = statusText ?: cur.statusText,
                    ),
                )
            }
            _activeDownloads.value = updated
        }
        syncServiceThrottled(force = false)
    }

    private fun removeActiveDownload(id: String) {
        synchronized(activeDownloadsLock) {
            val updated = _activeDownloads.value.filterNot { it.id == id }
            _activeDownloads.value = updated
        }
        syncServiceThrottled(force = true)
    }

    private fun syncServiceThrottled(force: Boolean) {
        synchronized(activeDownloadsLock) { syncServiceLocked(force) }
    }

    private fun syncServiceLocked(force: Boolean) {
        // Lê aqui dentro: enviar uma lista antiga depois da remoção deixava a notificação presa.
        val items = _activeDownloads.value
        val key = if (items.isEmpty()) "empty" else items.joinToString("|") { "${it.id}:${it.progressPercent ?: -1}" }
        val now = System.currentTimeMillis()
        if (!force && key == lastServiceSyncKey) return
        if (!force && items.isNotEmpty() && (now - lastServiceSyncAtMs) < 850L) return
        lastServiceSyncKey = key
        lastServiceSyncAtMs = now
        KairoDownloadService.sync(context, items)
    }
}
