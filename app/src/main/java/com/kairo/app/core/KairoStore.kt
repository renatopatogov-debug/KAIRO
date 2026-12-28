package com.kairo.app.core

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.kairo.app.model.AnimeAudioPref
import com.kairo.app.model.AudioQuality
import com.kairo.app.model.CachePreset
import com.kairo.app.model.ContinueItem
import com.kairo.app.model.ContinueMediaType
import com.kairo.app.model.DownloadedAnimeEpisode
import com.kairo.app.model.DownloadedCineEpisode
import com.kairo.app.model.DownloadedAudioTrack
import com.kairo.app.model.DownloadedMangaChapter
import com.kairo.app.model.FavoriteItem
import com.kairo.app.model.FollowedChannel
import com.kairo.app.model.KairoAccent
import com.kairo.app.model.KairoBackupEnvelope
import com.kairo.app.model.KairoBehaviorProfile
import com.kairo.app.model.KairoLibrarySnapshot
import com.kairo.app.model.KairoSettings
import com.kairo.app.model.KairoTab
import com.kairo.app.model.MangaReadingMode
import com.kairo.app.model.MusicPlaylist
import com.kairo.app.model.MusicTrack
import com.kairo.app.model.PodcastPlaybackProgress
import com.kairo.app.model.PodcastShow
import com.kairo.app.model.YouTubeProviderMode
import com.kairo.app.model.YouTubeVideo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileOutputStream

private val Context.kairoDataStore by preferencesDataStore(name = "kairo_settings")

/**
 * Pure JVM policy for resuming Podcast / long-form audio playback cleanly.
 */
object PodcastProgressPolicy {
    const val MIN_RESUME_MS = 3_000L
    const val LONG_AUDIO_THRESHOLD_MS = 15 * 60_000L
    const val COMPLETED_RATIO = 0.96

    fun shouldPersistProgress(trackSource: String, durationMs: Long): Boolean {
        if (trackSource.equals("youtube", ignoreCase = true)) return false
        return trackSource.equals("podcast", ignoreCase = true) || durationMs >= LONG_AUDIO_THRESHOLD_MS
    }

    fun isCompleted(positionMs: Long, durationMs: Long): Boolean {
        if (durationMs <= 0L) return false
        return positionMs >= (durationMs * COMPLETED_RATIO).toLong()
    }

    fun resolveResumePositionMs(savedPositionMs: Long, durationMs: Long): Long {
        if (savedPositionMs < MIN_RESUME_MS) return 0L
        if (isCompleted(savedPositionMs, durationMs)) return 0L
        return savedPositionMs
    }
}

data class LibraryBackupSummary(
    val favorites: Int,
    val channels: Int,
    val playlists: Int,
    val tracks: Int,
    val podcasts: Int,
)

/**
 * Política pura de mesclagem segura de backup `.json`:
 * importa biblioteca do usuário preservando downloads físicos existentes neste aparelho.
 */
object LibraryBackupPolicy {
    fun decodeBackupSnapshot(rawJson: String): KairoLibrarySnapshot? {
        val trimmed = rawJson.trim()
        if (trimmed.isEmpty()) return null
        return runCatching {
            KairoJson.decodeFromString(KairoBackupEnvelope.serializer(), trimmed).library
        }.getOrElse {
            runCatching { KairoJson.decodeFromString(KairoLibrarySnapshot.serializer(), trimmed) }.getOrNull()
        }
    }

    fun mergeSnapshots(
        current: KairoLibrarySnapshot,
        imported: KairoLibrarySnapshot,
    ): KairoLibrarySnapshot {
        val mergedContinue = (current.continueItems + imported.continueItems)
            .sortedByDescending { it.updatedAtMs }
            .distinctBy { it.id }
            .take(30)
        val mergedFavorites = (current.favorites + imported.favorites).distinctBy { it.id }
        val mergedChannels = (current.followedChannels + imported.followedChannels).distinctBy { it.channelId }
        val mergedQueue = (current.youtubeQueue + imported.youtubeQueue).distinctBy { it.videoId }
        val mergedYtHist = (current.youtubeHistory + imported.youtubeHistory).distinctBy { it.videoId }.take(50)
        val mergedHiddenYt = (current.hiddenYtHistoryIds + imported.hiddenYtHistoryIds).distinct().take(250)
        val mergedTracks = (current.savedTracks + imported.savedTracks).distinctBy { it.id }
        val mergedPlaylists = (current.playlists + imported.playlists).distinctBy { it.id }
        val mergedPodcasts = (current.subscribedPodcasts + imported.subscribedPodcasts).distinctBy { it.browseId }
        val mergedPodProgress = imported.podcastProgress + current.podcastProgress
        val mergedMarkers = imported.knownContentMarkers + current.knownContentMarkers

        return current.copy(
            continueItems = mergedContinue,
            favorites = mergedFavorites,
            followedChannels = mergedChannels,
            youtubeQueue = mergedQueue,
            youtubeHistory = mergedYtHist,
            hiddenYtHistoryIds = mergedHiddenYt,
            savedTracks = mergedTracks,
            playlists = mergedPlaylists,
            subscribedPodcasts = mergedPodcasts,
            // Downloads físicos pertencem apenas a este aparelho; nunca sobrescrever caminhos locais.
            downloadedChapters = current.downloadedChapters,
            downloadedAudio = current.downloadedAudio,
            downloadedAnimes = current.downloadedAnimes,
            downloadedCine = current.downloadedCine,
            podcastProgress = mergedPodProgress,
            // Hábitos locais nunca são sobrescritos por backup importado de outro aparelho.
            behaviorProfile = current.behaviorProfile,
            knownContentMarkers = mergedMarkers,
        )
    }
}

/**
 * Pure JVM helpers for filtering Favorites, detecting offline readiness, and reading continue labels.
 */
object FavoritePolicy {
    fun hasOfflineDownload(fav: FavoriteItem, library: KairoLibrarySnapshot): Boolean = when (fav.mediaType) {
        ContinueMediaType.MANGA -> library.downloadedChapters.any { it.mangaId == fav.id }
        ContinueMediaType.ANIME -> library.downloadedAnimes.any { it.animeId == fav.id }
        ContinueMediaType.CINE -> library.downloadedCine.any { it.cineId == fav.id }
        ContinueMediaType.YOUTUBE -> false
    }

    fun continueProgressLabel(fav: FavoriteItem, library: KairoLibrarySnapshot): String? {
        val cont = library.continueItems.firstOrNull { c ->
            when (fav.mediaType) {
                ContinueMediaType.MANGA -> c.mangaId == fav.id
                ContinueMediaType.ANIME -> c.mediaType == ContinueMediaType.ANIME && (
                    c.id.removePrefix("anime_") == fav.id ||
                        (fav.numericCid != null && fav.numericCid > 0 && c.animeCid == fav.numericCid)
                    )
                ContinueMediaType.CINE -> c.cineId == fav.id
                ContinueMediaType.YOUTUBE -> false
            }
        } ?: return null
        return when (fav.mediaType) {
            ContinueMediaType.MANGA -> cont.mangaChapterNumber?.let { "Cap. $it" }
                ?: cont.subtitle.takeIf { it.isNotBlank() }
            ContinueMediaType.ANIME -> cont.animeEpisodeNumber?.let { "Ep. $it" }
                ?: cont.subtitle.takeIf { it.isNotBlank() }
            ContinueMediaType.CINE -> if (cont.progressPercent > 0) "${cont.progressPercent}%" else cont.subtitle.takeIf { it.isNotBlank() }
            ContinueMediaType.YOUTUBE -> null
        }
    }

    fun filterFavorites(
        library: KairoLibrarySnapshot,
        filterType: ContinueMediaType? = null,
        query: String = "",
        offlineMode: Boolean = false,
    ): List<FavoriteItem> {
        val q = query.trim().lowercase()
        return library.favorites.filter { fav ->
            (!offlineMode || hasOfflineDownload(fav, library)) &&
                (filterType == null || fav.mediaType == filterType) &&
                (q.isEmpty() || fav.title.lowercase().contains(q) || fav.subtitle.lowercase().contains(q))
        }
    }
}

/**
 * Limite da lista de faixas salvas. Curtidas, faixas de playlists e baixadas nunca saem:
 * cortar só pela ordem apagava músicas das playlists do usuário.
 */
object SavedTracksPolicy {
    const val MAX_TRACKS = 400

    fun trim(tracks: List<MusicTrack>, protectedIds: Set<String>, max: Int = MAX_TRACKS): List<MusicTrack> {
        if (tracks.size <= max) return tracks
        var room = (max - tracks.count { it.isLiked || it.id in protectedIds }).coerceAtLeast(0)
        return tracks.filter { it.isLiked || it.id in protectedIds || room-- > 0 }
    }

    fun protectedIds(library: KairoLibrarySnapshot): Set<String> = buildSet {
        library.playlists.forEach { addAll(it.trackIds) }
        library.downloadedAudio.forEach { add(it.trackId) }
    }
}

/** Guarda uma cópia da biblioteca que não pôde ser lida, antes que a próxima gravação a substitua. */
fun preserveUnreadableSnapshot(snapshot: File, nowMs: Long = System.currentTimeMillis()): File? {
    if (!snapshot.exists() || snapshot.length() == 0L) return null
    val backup = File(snapshot.parentFile, "${snapshot.nameWithoutExtension}.corrupt-$nowMs.${snapshot.extension}")
    return runCatching { snapshot.copyTo(backup, overwrite = false) }.getOrNull()
}

class KairoStore(private val context: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val snapshotFile = File(context.filesDir, "kairo_library_v1.json")
    private val writeLock = Any()
    /** Só a gravação em disco usa esta trava; a interface nunca espera por ela. */
    private val PERSIST_DEBOUNCE_MS = 700L
    private val fileLock = Any()
    private val persistSignals = Channel<Unit>(Channel.CONFLATED)

    @Volatile
    private var snapshotLoaded = false

    private val _library = MutableStateFlow(KairoLibrarySnapshot())
    val library: StateFlow<KairoLibrarySnapshot> = _library.asStateFlow()

    private val _isLibraryReady = MutableStateFlow(false)
    val isLibraryReady: StateFlow<Boolean> = _isLibraryReady.asStateFlow()

    private val _settings = MutableStateFlow(KairoSettings())
    val settings: StateFlow<KairoSettings> = _settings.asStateFlow()

    private object Keys {
        val ACCENT = stringPreferencesKey("accent")
        val YT_ENDPOINT = stringPreferencesKey("yt_endpoint")
        val YT_MODE = stringPreferencesKey("yt_mode")
        val MUSIC_ENDPOINT = stringPreferencesKey("music_endpoint")
        val REDECANAIS_ENDPOINT = stringPreferencesKey("redecanais_endpoint")
        val USE_DOH = booleanPreferencesKey("use_doh")
        val PREFER_IPV4 = booleanPreferencesKey("prefer_ipv4")
        val MANGA_MODE = stringPreferencesKey("manga_mode")
        val ANIME_AUDIO = stringPreferencesKey("anime_audio")
        val AUDIO_QUALITY = stringPreferencesKey("audio_quality")
        val HIFI_WIFI_ONLY = booleanPreferencesKey("hifi_wifi_only")
        val JIOSAAVN_320_ENABLED = booleanPreferencesKey("jiosaavn_320_enabled")
        val VIDEO_DATA_SAVER = booleanPreferencesKey("video_data_saver")
        val AUTO_SKIP_INTRO = booleanPreferencesKey("auto_skip_intro")
        val SHOW_CAST_BUTTON = booleanPreferencesKey("show_cast_button")
        val NOTIFY_NEW_RELEASES = booleanPreferencesKey("notify_new_releases")
        val CACHE_PRESET = stringPreferencesKey("cache_preset")
        val AUTO_SMART_CACHE_CLEAN = booleanPreferencesKey("auto_smart_cache_clean")
        val SMART_PREFETCH_ENABLED = booleanPreferencesKey("smart_prefetch_enabled")
        val VIDEO_DOWNLOADS_WIFI_ONLY = booleanPreferencesKey("video_downloads_wifi_only")
        val NORMALIZE_AUDIO = booleanPreferencesKey("normalize_audio")
        val SOFT_AUDIO_FADE = booleanPreferencesKey("soft_audio_fade")
        val LOW_POWER_MODE = booleanPreferencesKey("low_power_mode")
    }

    init {
        scope.launch {
            ensureSnapshotLoadedLocked()
            val prefs = context.kairoDataStore.data.first()
            _settings.value = KairoSettings(
                accent = prefs[Keys.ACCENT]?.let { runCatching { KairoAccent.valueOf(it) }.getOrNull() }
                    ?: KairoAccent.RED,
                youtubeEndpoint = prefs[Keys.YT_ENDPOINT]?.trim().orEmpty(),
                youtubeMode = prefs[Keys.YT_MODE]?.let { runCatching { YouTubeProviderMode.valueOf(it) }.getOrNull() }
                    ?: YouTubeProviderMode.AUTO,
                musicEndpoint = prefs[Keys.MUSIC_ENDPOINT]?.trim().orEmpty(),
                redecanaisEndpoint = prefs[Keys.REDECANAIS_ENDPOINT]?.trim().orEmpty(),
                useDoh = prefs[Keys.USE_DOH] ?: true,
                preferIpv4 = prefs[Keys.PREFER_IPV4] ?: true,
                mangaReadingMode = prefs[Keys.MANGA_MODE]?.let { runCatching { MangaReadingMode.valueOf(it) }.getOrNull() }
                    ?: MangaReadingMode.WEBTOON,
                animeAudioPref = prefs[Keys.ANIME_AUDIO]?.let { runCatching { AnimeAudioPref.valueOf(it) }.getOrNull() }
                    ?: AnimeAudioPref.ALL,
                audioQuality = prefs[Keys.AUDIO_QUALITY]?.let { runCatching { AudioQuality.valueOf(it) }.getOrNull() }
                    ?: AudioQuality.HIGH,
                hifiWifiOnly = prefs[Keys.HIFI_WIFI_ONLY] ?: true,
                jiosaavn320Enabled = prefs[Keys.JIOSAAVN_320_ENABLED] ?: true,
                videoDataSaver = prefs[Keys.VIDEO_DATA_SAVER] ?: false,
                autoSkipIntro = prefs[Keys.AUTO_SKIP_INTRO] ?: false,
                showCastButton = prefs[Keys.SHOW_CAST_BUTTON] ?: false,
                notifyNewReleases = prefs[Keys.NOTIFY_NEW_RELEASES] ?: true,
                cachePreset = prefs[Keys.CACHE_PRESET]?.let { runCatching { CachePreset.valueOf(it) }.getOrNull() }
                    ?: CachePreset.BALANCED,
                autoSmartCacheClean = prefs[Keys.AUTO_SMART_CACHE_CLEAN] ?: true,
                smartPrefetchEnabled = prefs[Keys.SMART_PREFETCH_ENABLED] ?: true,
                videoDownloadsWifiOnly = prefs[Keys.VIDEO_DOWNLOADS_WIFI_ONLY] ?: false,
                normalizeAudio = prefs[Keys.NORMALIZE_AUDIO] ?: false,
                softAudioFade = prefs[Keys.SOFT_AUDIO_FADE] ?: true,
                lowPowerMode = prefs[Keys.LOW_POWER_MODE] ?: false,
            )
        }
        scope.launch {
            for (signal in persistSignals) {
                // Junta rajadas (progresso a cada 5 s, % de download, vários toques) numa gravação só.
                delay(PERSIST_DEBOUNCE_MS)
                writeLatestSnapshot()
            }
        }
    }

    private fun ensureSnapshotLoadedLocked() {
        if (snapshotLoaded) return
        synchronized(writeLock) {
            if (!snapshotLoaded) {
                _library.value = loadInitialSnapshot()
                snapshotLoaded = true
                _isLibraryReady.value = true
            }
        }
    }

    private fun loadInitialSnapshot(): KairoLibrarySnapshot {
        if (!snapshotFile.exists()) return KairoLibrarySnapshot()
        return try {
            val text = snapshotFile.readText(Charsets.UTF_8)
            KairoJson.decodeFromString<KairoLibrarySnapshot>(text)
        } catch (t: Throwable) {
            val backup = preserveUnreadableSnapshot(snapshotFile)
            KairoDiagnosticLog.record("STORE", "Falha ao ler snapshot local; cópia: ${backup?.name ?: "não criada"}", t)
            KairoLibrarySnapshot()
        }
    }

    /** Grava já o que estiver pendente (app indo para segundo plano). */
    fun flushPending() {
        if (!snapshotLoaded) return
        scope.launch { writeLatestSnapshot() }
    }

    private fun writeLatestSnapshot() {
        synchronized(fileLock) {
            // Lê dentro da trava de arquivo (nunca grava uma versão mais velha por cima da nova), mas
            // fora da trava da interface: a biblioteca é imutável, então serializar não bloqueia a UI.
            val latest = _library.value
            runCatching {
                val json = KairoJson.encodeToString(KairoLibrarySnapshot.serializer(), latest)
                val tmp = File(context.filesDir, "kairo_library_v1.tmp")
                FileOutputStream(tmp).use { out ->
                    out.write(json.toByteArray(Charsets.UTF_8))
                    // Garante os bytes no disco antes do rename: sem isso, queda de energia deixa o arquivo vazio.
                    out.fd.sync()
                }
                if (!tmp.renameTo(snapshotFile)) {
                    tmp.copyTo(snapshotFile, overwrite = true)
                    tmp.delete()
                }
            }.onFailure { t ->
                KairoDiagnosticLog.record("STORE", "Falha ao gravar snapshot local", t)
            }
        }
    }

    private fun updateLibrary(transform: (KairoLibrarySnapshot) -> KairoLibrarySnapshot) {
        synchronized(writeLock) {
            ensureSnapshotLoadedLocked()
            _library.value = transform(_library.value)
        }
        persistSignals.trySend(Unit)
    }

    fun updateSettings(transform: (KairoSettings) -> KairoSettings) {
        val next = transform(_settings.value)
        _settings.value = next
        scope.launch {
            context.kairoDataStore.edit { prefs ->
                prefs[Keys.ACCENT] = next.accent.name
                prefs[Keys.YT_ENDPOINT] = next.youtubeEndpoint.trim()
                prefs[Keys.YT_MODE] = next.youtubeMode.name
                prefs[Keys.MUSIC_ENDPOINT] = next.musicEndpoint.trim()
                prefs[Keys.REDECANAIS_ENDPOINT] = next.redecanaisEndpoint.trim()
                prefs[Keys.USE_DOH] = next.useDoh
                prefs[Keys.PREFER_IPV4] = next.preferIpv4
                prefs[Keys.MANGA_MODE] = next.mangaReadingMode.name
                prefs[Keys.ANIME_AUDIO] = next.animeAudioPref.name
                prefs[Keys.AUDIO_QUALITY] = next.audioQuality.name
                prefs[Keys.HIFI_WIFI_ONLY] = next.hifiWifiOnly
                prefs[Keys.JIOSAAVN_320_ENABLED] = next.jiosaavn320Enabled
                prefs[Keys.VIDEO_DATA_SAVER] = next.videoDataSaver
                prefs[Keys.AUTO_SKIP_INTRO] = next.autoSkipIntro
                prefs[Keys.SHOW_CAST_BUTTON] = next.showCastButton
                prefs[Keys.NOTIFY_NEW_RELEASES] = next.notifyNewReleases
                prefs[Keys.CACHE_PRESET] = next.cachePreset.name
                prefs[Keys.AUTO_SMART_CACHE_CLEAN] = next.autoSmartCacheClean
                prefs[Keys.SMART_PREFETCH_ENABLED] = next.smartPrefetchEnabled
                prefs[Keys.VIDEO_DOWNLOADS_WIFI_ONLY] = next.videoDownloadsWifiOnly
                prefs[Keys.NORMALIZE_AUDIO] = next.normalizeAudio
                prefs[Keys.SOFT_AUDIO_FADE] = next.softAudioFade
                prefs[Keys.LOW_POWER_MODE] = next.lowPowerMode
            }
        }
    }

    /* ---------- Continue Watching / Reading ---------- */

    fun upsertContinue(item: ContinueItem) {
        updateLibrary { cur ->
            val filtered = cur.continueItems.filterNot { it.id == item.id }
            val next = (listOf(item.copy(updatedAtMs = System.currentTimeMillis())) + filtered).take(30)
            cur.copy(continueItems = next)
        }
    }

    fun removeContinue(id: String) {
        updateLibrary { cur ->
            cur.copy(continueItems = cur.continueItems.filterNot { it.id == id })
        }
    }

    fun clearContinueHistory() {
        updateLibrary { cur ->
            cur.copy(continueItems = emptyList())
        }
    }

    /* ---------- Favorites ---------- */

    fun toggleFavorite(item: FavoriteItem): Boolean {
        var added = false
        updateLibrary { cur ->
            val exists = cur.favorites.any { it.id == item.id }
            val next = if (exists) {
                added = false
                cur.favorites.filterNot { it.id == item.id }
            } else {
                added = true
                listOf(item.copy(addedAtMs = System.currentTimeMillis())) + cur.favorites
            }
            cur.copy(favorites = next)
        }
        return added
    }

    fun isFavorite(id: String): Boolean = _library.value.favorites.any { it.id == id }

    fun removeFavorite(id: String) {
        updateLibrary { cur ->
            cur.copy(favorites = cur.favorites.filterNot { it.id == id })
        }
    }

    /* ---------- YouTube Queue / Channels / History ---------- */

    fun toggleFollowChannel(channel: FollowedChannel): Boolean {
        var followed = false
        updateLibrary { cur ->
            val exists = cur.followedChannels.any { it.channelId == channel.channelId }
            val next = if (exists) {
                followed = false
                cur.followedChannels.filterNot { it.channelId == channel.channelId }
            } else {
                followed = true
                listOf(channel.copy(addedAtMs = System.currentTimeMillis())) + cur.followedChannels
            }
            cur.copy(followedChannels = next)
        }
        return followed
    }

    fun toggleYouTubeQueue(video: YouTubeVideo): Boolean {
        var queued = false
        updateLibrary { cur ->
            val exists = cur.youtubeQueue.any { it.videoId == video.videoId }
            val next = if (exists) {
                queued = false
                cur.youtubeQueue.filterNot { it.videoId == video.videoId }
            } else {
                queued = true
                listOf(video.copy(inQueue = true)) + cur.youtubeQueue
            }
            cur.copy(youtubeQueue = next)
        }
        return queued
    }

    fun recordYouTubeHistory(video: YouTubeVideo, positionMs: Long = video.lastPositionMs, progressPercent: Int = video.progressPercent) {
        updateLibrary { cur ->
            val updated = video.copy(lastPositionMs = positionMs, progressPercent = progressPercent)
            val hist = (listOf(updated) + cur.youtubeHistory.filterNot { it.videoId == video.videoId }).take(50)
            val queue = cur.youtubeQueue.map { if (it.videoId == video.videoId) updated.copy(inQueue = true) else it }
            val hidden = cur.hiddenYtHistoryIds.filterNot { it == video.videoId }
            cur.copy(youtubeHistory = hist, youtubeQueue = queue, hiddenYtHistoryIds = hidden)
        }
    }

    fun removeYouTubeHistory(videoId: String) {
        updateLibrary { cur ->
            val hidden = (listOf(videoId) + cur.hiddenYtHistoryIds.filterNot { it == videoId }).take(250)
            cur.copy(
                youtubeHistory = cur.youtubeHistory.filterNot { it.videoId == videoId },
                hiddenYtHistoryIds = hidden,
            )
        }
    }

    fun clearYouTubeHistory(accountVideoIds: List<String> = emptyList()) {
        updateLibrary { cur ->
            val removedIds = (cur.youtubeHistory.map { it.videoId } + accountVideoIds)
            val hidden = (removedIds + cur.hiddenYtHistoryIds).distinct().take(250)
            cur.copy(youtubeHistory = emptyList(), hiddenYtHistoryIds = hidden)
        }
    }

    /* ---------- Music Library & Playlists ---------- */

    fun saveOrLikeTrack(track: MusicTrack, toggleLike: Boolean = false) {
        updateLibrary { cur ->
            val existing = cur.savedTracks.find { it.id == track.id }
            val nextLiked = if (toggleLike) !(existing?.isLiked ?: track.isLiked) else (existing?.isLiked ?: track.isLiked)
            val merged = track.copy(isLiked = nextLiked)
            val rest = cur.savedTracks.filterNot { it.id == track.id }
            val saved = SavedTracksPolicy.trim(listOf(merged) + rest, SavedTracksPolicy.protectedIds(cur) + track.id)
            cur.copy(savedTracks = saved, lastAudioTrackId = track.id)
        }
    }

    fun setLastAudioTrackId(trackId: String) {
        updateLibrary { it.copy(lastAudioTrackId = trackId) }
    }

    fun createPlaylist(name: String, initialTrackId: String? = null) {
        val clean = name.trim()
        if (clean.isEmpty()) return
        val pl = MusicPlaylist(
            id = "pl_${System.currentTimeMillis()}",
            name = clean,
            trackIds = initialTrackId?.let { listOf(it) } ?: emptyList(),
            createdAtMs = System.currentTimeMillis(),
        )
        updateLibrary { cur -> cur.copy(playlists = listOf(pl) + cur.playlists) }
    }

    fun createPlaylistWithTracks(name: String, tracks: List<MusicTrack>) {
        val clean = name.trim().ifBlank { "Playlist Importada" }
        updateLibrary { cur ->
            val existingById = cur.savedTracks.associateBy { it.id }.toMutableMap()
            tracks.forEach { t ->
                val prev = existingById[t.id]
                existingById[t.id] = if (prev != null) t.copy(isLiked = prev.isLiked) else t
            }
            val newIds = tracks.mapTo(HashSet()) { it.id }
            val mergedSaved = SavedTracksPolicy.trim(
                (tracks.mapNotNull { existingById[it.id] } + cur.savedTracks.filterNot { it.id in newIds })
                    .distinctBy { it.id },
                SavedTracksPolicy.protectedIds(cur) + newIds,
            )
            val pl = MusicPlaylist(
                id = "pl_${System.currentTimeMillis()}",
                name = clean,
                trackIds = tracks.map { it.id }.distinct(),
                createdAtMs = System.currentTimeMillis(),
            )
            cur.copy(
                savedTracks = mergedSaved,
                playlists = listOf(pl) + cur.playlists,
            )
        }
    }

    fun addTrackToPlaylist(playlistId: String, track: MusicTrack) {
        saveOrLikeTrack(track, toggleLike = false)
        updateLibrary { cur ->
            cur.copy(
                playlists = cur.playlists.map { pl ->
                    if (pl.id == playlistId && !pl.trackIds.contains(track.id)) {
                        pl.copy(trackIds = pl.trackIds + track.id)
                    } else {
                        pl
                    }
                },
            )
        }
    }

    fun deletePlaylist(playlistId: String) {
        updateLibrary { cur ->
            cur.copy(playlists = cur.playlists.filterNot { it.id == playlistId })
        }
    }

    fun toggleSubscribePodcast(show: PodcastShow) {
        updateLibrary { cur ->
            val exists = cur.subscribedPodcasts.any { it.browseId == show.browseId }
            val next = if (exists) {
                cur.subscribedPodcasts.filterNot { it.browseId == show.browseId }
            } else {
                listOf(show.copy(description = null)) + cur.subscribedPodcasts
            }
            cur.copy(subscribedPodcasts = next)
        }
    }

    /* ---------- Offline Entries ---------- */

    fun saveDownloadedChapter(chapter: DownloadedMangaChapter) {
        updateLibrary { cur ->
            val next = listOf(chapter) + cur.downloadedChapters.filterNot { it.chapterId == chapter.chapterId }
            cur.copy(downloadedChapters = next)
        }
    }

    fun removeDownloadedChapter(chapterId: String) {
        updateLibrary { cur ->
            cur.copy(downloadedChapters = cur.downloadedChapters.filterNot { it.chapterId == chapterId })
        }
    }

    fun saveDownloadedAudio(track: DownloadedAudioTrack) {
        updateLibrary { cur ->
            val next = listOf(track) + cur.downloadedAudio.filterNot { it.trackId == track.trackId }
            cur.copy(downloadedAudio = next)
        }
    }

    fun removeDownloadedAudio(trackId: String) {
        updateLibrary { cur ->
            cur.copy(downloadedAudio = cur.downloadedAudio.filterNot { it.trackId == trackId })
        }
    }

    fun saveDownloadedAnime(episode: DownloadedAnimeEpisode) {
        updateLibrary { cur ->
            val next = listOf(episode) + cur.downloadedAnimes.filterNot { it.episodeId == episode.episodeId }
            cur.copy(downloadedAnimes = next)
        }
    }

    fun removeDownloadedAnime(episodeId: String) {
        updateLibrary { cur ->
            cur.copy(downloadedAnimes = cur.downloadedAnimes.filterNot { it.episodeId == episodeId })
        }
    }

    fun clearDownloadedChaptersMetadata() {
        updateLibrary { it.copy(downloadedChapters = emptyList()) }
    }

    fun clearDownloadedAudioMetadata() {
        updateLibrary { it.copy(downloadedAudio = emptyList()) }
    }

    fun clearDownloadedAnimesMetadata() {
        updateLibrary { it.copy(downloadedAnimes = emptyList()) }
    }

    fun saveDownloadedCine(episode: DownloadedCineEpisode) {
        updateLibrary { cur ->
            val next = listOf(episode) + cur.downloadedCine.filterNot { it.episodeId == episode.episodeId }
            cur.copy(downloadedCine = next)
        }
    }

    fun removeDownloadedCine(episodeId: String) {
        updateLibrary { cur ->
            cur.copy(downloadedCine = cur.downloadedCine.filterNot { it.episodeId == episodeId })
        }
    }

    fun clearDownloadedCineMetadata() {
        updateLibrary { it.copy(downloadedCine = emptyList()) }
    }

    fun clearAllDownloadsMetadata() {
        updateLibrary { cur ->
            cur.copy(
                downloadedChapters = emptyList(),
                downloadedAudio = emptyList(),
                downloadedAnimes = emptyList(),
                downloadedCine = emptyList(),
            )
        }
    }

    fun getMangaProgress(mangaId: String): ContinueItem? =
        _library.value.continueItems.firstOrNull {
            it.mediaType == ContinueMediaType.MANGA && it.mangaId == mangaId
        }

    /* ---------- Podcast Progress & Release Alert Markers ---------- */

    fun savePodcastProgress(trackId: String, positionMs: Long, durationMs: Long) {
        if (trackId.isBlank()) return
        updateLibrary { cur ->
            val nextMap = cur.podcastProgress.toMutableMap()
            if (PodcastProgressPolicy.isCompleted(positionMs, durationMs)) {
                nextMap.remove(trackId)
            } else if (positionMs >= PodcastProgressPolicy.MIN_RESUME_MS) {
                nextMap[trackId] = PodcastPlaybackProgress(
                    positionMs = positionMs,
                    durationMs = durationMs.coerceAtLeast(0L),
                    updatedAtMs = System.currentTimeMillis(),
                )
                if (nextMap.size > 120) {
                    val oldestKey = nextMap.entries.minByOrNull { it.value.updatedAtMs }?.key
                    if (oldestKey != null) nextMap.remove(oldestKey)
                }
            }
            cur.copy(podcastProgress = nextMap)
        }
    }

    fun getPodcastResumePositionMs(trackId: String): Long {
        val entry = _library.value.podcastProgress[trackId] ?: return 0L
        return PodcastProgressPolicy.resolveResumePositionMs(entry.positionMs, entry.durationMs)
    }

    fun updateKnownContentMarkers(updates: Map<String, String>) {
        if (updates.isEmpty()) return
        updateLibrary { cur ->
            val merged = cur.knownContentMarkers.toMutableMap().apply { putAll(updates) }
            cur.copy(knownContentMarkers = merged)
        }
    }

    /* ---------- Search History ---------- */

    fun addSearchHistory(scope: String, query: String) {
        val clean = query.trim()
        if (clean.length < 2) return
        updateLibrary { cur ->
            fun push(list: List<String>): List<String> =
                (listOf(clean) + list.filterNot { it.equals(clean, ignoreCase = true) }).take(8)
            when (scope) {
                "music" -> cur.copy(recentMusicSearches = push(cur.recentMusicSearches))
                "youtube" -> cur.copy(recentYouTubeSearches = push(cur.recentYouTubeSearches))
                "omni" -> cur.copy(recentOmniSearches = push(cur.recentOmniSearches))
                else -> cur
            }
        }
    }

    fun clearSearchHistory(scope: String) {
        updateLibrary { cur ->
            when (scope) {
                "music" -> cur.copy(recentMusicSearches = emptyList())
                "youtube" -> cur.copy(recentYouTubeSearches = emptyList())
                "omni" -> cur.copy(recentOmniSearches = emptyList())
                else -> cur
            }
        }
    }

    /* ---------- Backup & Restore (.json) ---------- */

    fun recordTabHabit(tab: KairoTab, hour24: Int) {
        val now = System.currentTimeMillis()
        updateLibrary { cur ->
            cur.copy(
                behaviorProfile = KairoBehaviorPolicy.recordTabOpen(cur.behaviorProfile, tab, hour24, now),
            )
        }
    }

    fun recordCategoryHabit(scopeName: String, categoryId: String) {
        val now = System.currentTimeMillis()
        updateLibrary { cur ->
            cur.copy(
                behaviorProfile = KairoBehaviorPolicy.recordCategoryOpen(cur.behaviorProfile, scopeName, categoryId, now),
            )
        }
    }

    fun resetBehaviorProfile() {
        updateLibrary { cur ->
            cur.copy(behaviorProfile = KairoBehaviorProfile())
        }
    }

    fun exportBackupJson(appVersion: String): String {
        val snap = synchronized(writeLock) {
            ensureSnapshotLoadedLocked()
            _library.value
        }
        val cleanSnap = snap.copy(
            downloadedChapters = emptyList(),
            downloadedAudio = emptyList(),
            downloadedAnimes = emptyList(),
            downloadedCine = emptyList(),
            behaviorProfile = KairoBehaviorProfile(),
        )
        val envelope = KairoBackupEnvelope(
            formatVersion = 1,
            exportedAtMs = System.currentTimeMillis(),
            appVersion = appVersion,
            library = cleanSnap,
        )
        return KairoJson.encodeToString(KairoBackupEnvelope.serializer(), envelope)
    }

    fun importBackupJson(rawJson: String): LibraryBackupSummary? {
        val imported = LibraryBackupPolicy.decodeBackupSnapshot(rawJson) ?: return null
        updateLibrary { cur -> LibraryBackupPolicy.mergeSnapshots(cur, imported) }
        return LibraryBackupSummary(
            favorites = imported.favorites.size,
            channels = imported.followedChannels.size,
            playlists = imported.playlists.size,
            tracks = imported.savedTracks.size,
            podcasts = imported.subscribedPodcasts.size,
        )
    }
}
