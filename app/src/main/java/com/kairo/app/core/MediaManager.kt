package com.kairo.app.core

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.kairo.app.model.AudioQuality
import com.kairo.app.model.MusicTrack
import com.kairo.app.providers.MusicProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import kotlin.random.Random

class MediaManager(
    private val context: Context,
    private val store: KairoStore,
    private val musicProvider: MusicProvider,
    private val isWifiProvider: () -> Boolean = { true },
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val coordinator = MediaSessionCoordinator()

    private val _state = MutableStateFlow(AudioSessionState())
    val state: StateFlow<AudioSessionState> = _state.asStateFlow()

    private var controller: MediaController? = null
    private var resolveJob: Job? = null
    private var lyricsJob: Job? = null
    private var tickerJob: Job? = null
    private var retriedTrackId: String? = null
    private var lastSavedPodcastPosMs: Long = 0L

    init {
        connectService()
        restoreLastTrack()
    }

    private fun restoreLastTrack() {
        val lib = store.library.value
        val tracks = lib.savedTracks
        if (tracks.isNotEmpty()) {
            val idx = lib.lastAudioTrackId?.let { id ->
                tracks.indexOfFirst { it.id == id }.takeIf { it >= 0 }
            } ?: 0
            coordinator.setQueueAndPlay(tracks, idx)
            coordinator.togglePlayPause() // Start paused on cold launch
            val track = coordinator.state.currentTrack
            val isOffline = track != null && lib.downloadedAudio.any { it.trackId == track.id }
            coordinator.updateStreamInfo(
                codecLabel = if (isOffline) "LOCAL · OFFLINE" else "OPUS · 160KBPS",
                sourceLabel = if (isOffline) "KAIRO AUDIO · LOCAL" else "KAIRO AUDIO · DIRECT",
                isOffline = isOffline,
            )
            val savedEntry = track?.let { lib.podcastProgress[it.id] }
            val resumeMs = if (track != null && savedEntry != null) {
                PodcastProgressPolicy.resolveResumePositionMs(savedEntry.positionMs, savedEntry.durationMs)
            } else {
                0L
            }
            if (resumeMs > 0L && savedEntry != null) {
                coordinator.syncPlaybackMetrics(
                    isPlaying = false,
                    isBuffering = false,
                    positionMs = resumeMs,
                    durationMs = savedEntry.durationMs,
                )
            }
            _state.value = coordinator.state.copy(isBuffering = false)
            if (track != null) loadLyricsFor(track)
        }
    }

    private fun connectService() {
        val token = SessionToken(context, ComponentName(context, KairoAudioService::class.java))
        val future = MediaController.Builder(context, token).buildAsync()
        future.addListener({
            runCatching {
                val ctrl = future.get()
                controller = ctrl
                ctrl.addListener(object : Player.Listener {
                    override fun onIsPlayingChanged(isPlaying: Boolean) {
                        syncMetrics()
                    }

                    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                        syncMetrics()
                    }

                    override fun onPlaybackStateChanged(playbackState: Int) {
                        if (playbackState == Player.STATE_ENDED) {
                            persistCurrentTrackProgress(force = true, forceCompleted = true)
                            handleTrackEnded()
                        } else {
                            syncMetrics()
                        }
                    }

                    override fun onPlayerError(error: PlaybackException) {
                        val curTrack = coordinator.state.currentTrack
                        // Auto-refresh expired/IP-changed googlevideo URL once before surfacing error
                        if (curTrack != null && retriedTrackId != curTrack.id && !coordinator.state.isPlayingOfflineFile) {
                            retriedTrackId = curTrack.id
                            musicProvider.invalidateAudioCache(curTrack.id)
                            loadAndStartTrack(curTrack)
                        } else {
                            _state.value = coordinator.setError("Falha ao reproduzir áudio: ${error.errorCodeName}")
                        }
                    }
                })
                startTicker()
            }
        }, ContextCompat.getMainExecutor(context))
    }

    private fun handleTrackEnded() {
        when (coordinator.state.repeatMode) {
            AudioRepeatMode.ONE -> {
                controller?.seekTo(0L)
                controller?.play()
                syncMetrics()
            }
            AudioRepeatMode.ALL -> nextTrack()
            AudioRepeatMode.OFF -> {
                val st = coordinator.state
                if (st.shuffleEnabled || st.currentIndex + 1 < st.queue.size) {
                    nextTrack()
                } else {
                    controller?.pause()
                    controller?.seekTo(0L)
                    syncMetrics()
                }
            }
        }
    }

    private fun startTicker() {
        tickerJob?.cancel()
        tickerJob = scope.launch {
            while (isActive) {
                val st = coordinator.state
                if (st.sleepTimerEndsAtMs > 0L && System.currentTimeMillis() >= st.sleepTimerEndsAtMs) {
                    controller?.pause()
                    coordinator.setSleepTimer(0, 0L)
                    syncMetrics()
                } else if (controller?.isPlaying == true) {
                    syncMetrics()
                    persistCurrentTrackProgress(force = false)
                }
                delay(500)
            }
        }
    }

    private fun syncMetrics() {
        val ctrl = controller ?: return
        val buffering = ctrl.playbackState == Player.STATE_BUFFERING
        val effectivePlaying = ctrl.isPlaying || (ctrl.playWhenReady && buffering)
        _state.value = coordinator.syncPlaybackMetrics(
            isPlaying = effectivePlaying,
            isBuffering = buffering && ctrl.playWhenReady,
            positionMs = ctrl.currentPosition,
            durationMs = ctrl.duration.takeIf { it > 0 } ?: 0L,
        )
    }

    private fun persistCurrentTrackProgress(force: Boolean, forceCompleted: Boolean = false) {
        val track = coordinator.state.currentTrack ?: return
        val ctrl = controller ?: return
        val dur = ctrl.duration.takeIf { it > 0L } ?: coordinator.state.durationMs
        val pos = if (forceCompleted && dur > 0L) dur else ctrl.currentPosition.coerceAtLeast(0L)
        if (!PodcastProgressPolicy.shouldPersistProgress(track.source, dur)) return
        if (!force && kotlin.math.abs(pos - lastSavedPodcastPosMs) < 5_000L) return
        lastSavedPodcastPosMs = pos
        store.savePodcastProgress(track.id, pos, dur)
    }

    private fun resolveResumeStartMs(track: MusicTrack, explicitInitialMs: Long): Long {
        if (explicitInitialMs > 0L) return explicitInitialMs
        return store.getPodcastResumePositionMs(track.id)
    }

    fun playTracks(tracks: List<MusicTrack>, startIndex: Int, initialPositionMs: Long = 0L) {
        if (tracks.isEmpty()) return
        persistCurrentTrackProgress(force = true)
        retriedTrackId = null
        _state.value = coordinator.setQueueAndPlay(tracks, startIndex)
        val track = coordinator.state.currentTrack ?: return
        val startMs = resolveResumeStartMs(track, initialPositionMs)
        store.saveOrLikeTrack(track, toggleLike = false)
        loadAndStartTrack(track, startMs)
        loadLyricsFor(track)
    }

    fun playQueueIndex(index: Int) {
        if (index !in coordinator.state.queue.indices) return
        persistCurrentTrackProgress(force = true)
        retriedTrackId = null
        _state.value = coordinator.selectQueueIndex(index)
        val track = coordinator.state.currentTrack ?: return
        val startMs = resolveResumeStartMs(track, 0L)
        store.setLastAudioTrackId(track.id)
        loadAndStartTrack(track, startMs)
        loadLyricsFor(track)
    }

    fun playSingleTrack(track: MusicTrack, initialPositionMs: Long = 0L) {
        val existingQueue = _state.value.queue
        val idx = existingQueue.indexOfFirst { it.id == track.id }
        if (idx >= 0) {
            playTracks(existingQueue, idx, initialPositionMs)
        } else {
            val newQueue = listOf(track) + existingQueue
            playTracks(newQueue, 0, initialPositionMs)
        }
    }

    fun toggleAudio() {
        val cur = coordinator.state
        val track = cur.currentTrack ?: return
        val ctrl = controller
        if (ctrl == null || ctrl.mediaItemCount == 0) {
            retriedTrackId = null
            val startMs = resolveResumeStartMs(track, cur.positionMs)
            _state.value = coordinator.setQueueAndPlay(cur.queue, cur.currentIndex)
            loadAndStartTrack(track, startMs)
            if (cur.lyrics.isEmpty() && !cur.lyricsLoading) loadLyricsFor(track)
            return
        }
        val wantPlay = !ctrl.playWhenReady
        if (wantPlay) {
            if (ctrl.playbackState == Player.STATE_IDLE || ctrl.playbackState == Player.STATE_ENDED) {
                if (ctrl.playbackState == Player.STATE_ENDED) ctrl.seekTo(0L)
                ctrl.prepare()
            }
            ctrl.play()
        } else {
            ctrl.pause()
            persistCurrentTrackProgress(force = true)
        }
        _state.value = coordinator.setPlayingState(wantPlay)
    }

    fun nextTrack() {
        if (coordinator.state.queue.isEmpty()) return
        persistCurrentTrackProgress(force = true)
        retriedTrackId = null
        _state.value = coordinator.nextTrack { size -> Random.nextInt(size) }
        val track = coordinator.state.currentTrack ?: return
        val startMs = resolveResumeStartMs(track, 0L)
        store.setLastAudioTrackId(track.id)
        loadAndStartTrack(track, startMs)
        loadLyricsFor(track)
    }

    fun prevTrack() {
        val ctrl = controller
        // Standard music player behavior: if > 3s into track, restart current track first
        if (ctrl != null && ctrl.currentPosition > 3_500L) {
            ctrl.seekTo(0L)
            syncMetrics()
            persistCurrentTrackProgress(force = true)
            return
        }
        if (coordinator.state.queue.isEmpty()) return
        persistCurrentTrackProgress(force = true)
        retriedTrackId = null
        _state.value = coordinator.prevTrack()
        val track = coordinator.state.currentTrack ?: return
        val startMs = resolveResumeStartMs(track, 0L)
        store.setLastAudioTrackId(track.id)
        loadAndStartTrack(track, startMs)
        loadLyricsFor(track)
    }

    fun seekTo(positionMs: Long) {
        val clamped = positionMs.coerceAtLeast(0L)
        controller?.seekTo(clamped)
        _state.value = coordinator.syncPlaybackMetrics(
            isPlaying = controller?.isPlaying ?: coordinator.state.isPlaying,
            isBuffering = coordinator.state.isBuffering,
            positionMs = clamped,
            durationMs = (controller?.duration?.takeIf { it > 0L }) ?: coordinator.state.durationMs,
        )
        persistCurrentTrackProgress(force = true)
    }

    fun toggleShuffle() {
        _state.value = coordinator.toggleShuffle()
    }

    fun cycleRepeatMode() {
        _state.value = coordinator.cycleRepeatMode()
    }

    fun cycleSleepTimer() {
        val steps = listOf(0, 15, 30, 60)
        val curIdx = steps.indexOf(coordinator.state.sleepTimerMinutes).coerceAtLeast(0)
        val nextMinutes = steps[(curIdx + 1) % steps.size]
        _state.value = coordinator.setSleepTimer(nextMinutes, System.currentTimeMillis())
    }

    fun acquireVideoFocus(title: String, source: String) {
        persistCurrentTrackProgress(force = true)
        controller?.pause()
        _state.value = coordinator.acquireVideoFocus(title, source)
    }

    fun releaseVideoFocus() {
        _state.value = coordinator.releaseVideoFocus()
    }

    private fun loadLyricsFor(track: MusicTrack) {
        lyricsJob?.cancel()
        _state.value = coordinator.updateLyrics(emptyList(), loading = true)
        lyricsJob = scope.launch {
            val lines = runCatching {
                musicProvider.fetchSyncedLyrics(track.title, track.artist)
            }.getOrDefault(emptyList())
            if (coordinator.state.currentTrack?.id == track.id) {
                _state.value = coordinator.updateLyrics(lines, loading = false)
            }
        }
    }

    private fun loadAndStartTrack(track: MusicTrack, initialPositionMs: Long = 0L) {
        resolveJob?.cancel()
        resolveJob = scope.launch {
            val offlineEntry = store.library.value.downloadedAudio.firstOrNull { it.trackId == track.id }
            val localFile = offlineEntry?.localFilePath?.let(::File)?.takeIf { it.exists() && it.length() > 0 }

            val resolvedUrl: String?
            if (localFile != null) {
                resolvedUrl = Uri.fromFile(localFile).toString()
                val ext = localFile.extension.uppercase().ifBlank { "AUDIO" }
                _state.value = coordinator.updateStreamInfo(
                    codecLabel = "$ext · LOCAL",
                    sourceLabel = "KAIRO AUDIO · OFFLINE",
                    isOffline = true,
                )
            } else if (!track.streamUrl.isNullOrBlank()) {
                resolvedUrl = track.streamUrl
                _state.value = coordinator.updateStreamInfo(
                    codecLabel = "STREAM · DIRECT",
                    sourceLabel = "KAIRO AUDIO · DIRECT",
                    isOffline = false,
                )
            } else {
                val cfg = store.settings.value
                val effectiveQuality = if (cfg.audioQuality == AudioQuality.HIFI && cfg.hifiWifiOnly && !isWifiProvider()) {
                    AudioQuality.HIGH
                } else {
                    cfg.audioQuality
                }
                val resolved = runCatching {
                    musicProvider.resolveAudioStream(
                        trackId = track.id,
                        customMusicEndpoint = cfg.musicEndpoint,
                        customYtEndpoint = cfg.youtubeEndpoint,
                        quality = effectiveQuality,
                        trackTitle = track.title,
                        trackArtist = track.artist,
                    )
                }.getOrNull()
                resolvedUrl = resolved?.url
                if (resolved != null) {
                    _state.value = coordinator.updateStreamInfo(
                        codecLabel = resolved.codecBadge,
                        sourceLabel = resolved.sourceLabel,
                        isOffline = false,
                    )
                }
            }

            if (resolvedUrl.isNullOrBlank()) {
                _state.value = coordinator.setError("Stream de áudio indisponível")
                return@launch
            }

            val ctrl = controller
            if (ctrl == null) {
                _state.value = coordinator.setError("Serviço de áudio ainda inicializando")
                return@launch
            }

            val metadata = MediaMetadata.Builder()
                .setTitle(track.title)
                .setArtist(track.artist)
                .setAlbumTitle(track.album ?: "KAIRO Audio")
                .setArtworkUri(track.artworkUrl?.let(Uri::parse))
                .build()

            val item = MediaItem.Builder()
                .setMediaId(track.id)
                .setUri(resolvedUrl)
                .setMediaMetadata(metadata)
                .build()

            ctrl.setMediaItem(item, initialPositionMs.coerceAtLeast(0L))
            ctrl.prepare()
            ctrl.play()
        }
    }
}
