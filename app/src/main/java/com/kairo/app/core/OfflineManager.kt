package com.kairo.app.core

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.StatFs
import com.kairo.app.model.DownloadedAudioTrack
import com.kairo.app.model.DownloadedMangaChapter
import com.kairo.app.model.MangaChapter
import com.kairo.app.model.MusicTrack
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
    val cacheBytes: Long = 0L,
    val availableDeviceBytes: Long = 0L,
)

class OfflineManager(
    private val context: Context,
    private val store: KairoStore,
    private val http: KairoHttpClient,
    private val mangaProvider: MangaProvider,
    private val musicProvider: MusicProvider,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val offlineRoot = File(context.filesDir, "offline").apply { mkdirs() }
    private val mangaRoot = File(offlineRoot, "manga").apply { mkdirs() }
    private val audioRoot = File(offlineRoot, "audio").apply { mkdirs() }

    private val _isOnline = MutableStateFlow(checkCurrentNetwork())
    val isOnline: StateFlow<Boolean> = _isOnline.asStateFlow()

    private val _offlineMode = MutableStateFlow(!_isOnline.value)
    val offlineMode: StateFlow<Boolean> = _offlineMode.asStateFlow()

    private var userExplicitOffline = false

    private val _mangaProgress = MutableStateFlow<Map<String, ChapterDownloadProgress>>(emptyMap())
    val mangaProgress: StateFlow<Map<String, ChapterDownloadProgress>> = _mangaProgress.asStateFlow()

    private val _audioDownloadingIds = MutableStateFlow<Set<String>>(emptySet())
    val audioDownloadingIds: StateFlow<Set<String>> = _audioDownloadingIds.asStateFlow()

    private val _storageStats = MutableStateFlow(StorageStats())
    val storageStats: StateFlow<StorageStats> = _storageStats.asStateFlow()

    init {
        registerNetworkCallback()
        refreshStorageStats()
    }

    private fun checkCurrentNetwork(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return true
        val active = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(active) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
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
                        if (!userExplicitOffline) {
                            _offlineMode.value = false
                        }
                    }

                    override fun onLost(network: Network) {
                        val stillOnline = checkCurrentNetwork()
                        _isOnline.value = stillOnline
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

    fun refreshStorageStats() {
        scope.launch {
            val mangaBytes = dirSize(mangaRoot)
            val audioBytes = dirSize(audioRoot)
            val cacheBytes = dirSize(context.cacheDir)
            val stat = runCatching { StatFs(context.filesDir.absolutePath) }.getOrNull()
            val avail = stat?.availableBytes ?: 0L
            _storageStats.value = StorageStats(
                usedBytes = mangaBytes + audioBytes + cacheBytes,
                mangaBytes = mangaBytes,
                audioBytes = audioBytes,
                cacheBytes = cacheBytes,
                availableDeviceBytes = avail,
            )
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
    ) {
        if (_mangaProgress.value.containsKey(chapter.id)) return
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
                    ),
                )
                refreshStorageStats()
            } catch (_: Throwable) {
                // Keep partial pages for resume on retry
            } finally {
                clearMangaProgress(chapter.id)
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
    ) {
        val slice = chaptersAsc.drop(startIndex.coerceAtLeast(0)).take(count)
        slice.forEach { ch ->
            if (store.library.value.downloadedChapters.none { it.chapterId == ch.id }) {
                downloadMangaChapter(mangaId, mangaTitle, mangaCoverUrl, ch)
            }
        }
    }

    fun deleteMangaChapter(chapterId: String) {
        val entry = store.library.value.downloadedChapters.firstOrNull { it.chapterId == chapterId }
        entry?.localDir?.let { File(it).deleteRecursively() }
        store.removeDownloadedChapter(chapterId)
        refreshStorageStats()
    }

    fun downloadAudioTrack(track: MusicTrack) {
        if (_audioDownloadingIds.value.contains(track.id)) return
        scope.launch {
            _audioDownloadingIds.value = _audioDownloadingIds.value + track.id
            try {
                val cfg = store.settings.value
                val resolved = if (!track.streamUrl.isNullOrBlank()) {
                    null
                } else {
                    musicProvider.resolveAudioStream(
                        track.id,
                        cfg.musicEndpoint,
                        cfg.youtubeEndpoint,
                        cfg.audioQuality,
                    )
                }
                val url = track.streamUrl ?: resolved?.url ?: return@launch
                val headers = resolved?.headers ?: emptyMap()
                val bytes = http.getBytesDirect(url, headers = headers, timeoutMs = 30_000L)
                if (bytes.isEmpty()) return@launch
                val ext = if (resolved?.mimeType?.contains("webm", ignoreCase = true) == true) "webm" else "m4a"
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
            }
        }
    }

    fun deleteAudioTrack(trackId: String) {
        val entry = store.library.value.downloadedAudio.firstOrNull { it.trackId == trackId }
        entry?.localFilePath?.let { File(it).delete() }
        store.removeDownloadedAudio(trackId)
        refreshStorageStats()
    }

    fun clearHttpAndImageCaches() {
        scope.launch {
            context.cacheDir.listFiles()?.forEach { it.deleteRecursively() }
            http.cache.clear()
            refreshStorageStats()
        }
    }

    fun clearAllDownloads() {
        scope.launch {
            mangaRoot.deleteRecursively()
            audioRoot.deleteRecursively()
            mangaRoot.mkdirs()
            audioRoot.mkdirs()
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
}
