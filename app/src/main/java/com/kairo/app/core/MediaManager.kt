package com.kairo.app.core

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.core.content.ContextCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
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
import kotlinx.coroutines.flow.first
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

    private val _progress = MutableStateFlow(PlaybackProgress())
    val progress: StateFlow<PlaybackProgress> = _progress.asStateFlow()

    @Volatile
    private var expandedPlayerVisible: Boolean = false

    private var controller: MediaController? = null
    private var resolveJob: Job? = null
    private var lyricsJob: Job? = null
    private var tickerJob: Job? = null
    private var preloadJob: Job? = null
    private var fadeJob: Job? = null
    private var preloadedTrackId: String? = null
    private var isFadingOut: Boolean = false
    private var retriedTrackId: String? = null
    private var lastSavedPodcastPosMs: Long = 0L

    init {
        connectService()
        scope.launch {
            store.isLibraryReady.first { it }
            if (!coordinator.state.hasTrack) {
                restoreLastTrack()
            }
        }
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
            val restored = coordinator.state.copy(isBuffering = false)
            _state.value = restored
            emitProgress(restored.positionMs, restored.durationMs)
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

                    @OptIn(UnstableApi::class)
                    override fun onTracksChanged(tracks: Tracks) {
                        syncPipelineFromTracks(tracks)
                    }

                    override fun onPlayerError(error: PlaybackException) {
                        val curTrack = coordinator.state.currentTrack
                        // Auto-refresh expired/IP-changed googlevideo URL once before surfacing error
                        if (curTrack != null && retriedTrackId != curTrack.id && !coordinator.state.isPlayingOfflineFile) {
                            retriedTrackId = curTrack.id
                            // Retoma do ponto onde parou (URL expirada após pausa longa, troca de rede etc.)
                            val resumeAtMs = controller?.currentPosition?.takeIf { it > 0L }
                                ?: _progress.value.positionMs
                            musicProvider.invalidateAudioCache(curTrack.id)
                            loadAndStartTrack(curTrack, initialPositionMs = resumeAtMs)
                        } else {
                            _state.value = coordinator.setError("Falha ao reproduzir áudio: ${error.errorCodeName}")
                        }
                    }
                })
                ensureTickerRunning()
            }
        }, ContextCompat.getMainExecutor(context))
    }

    fun setExpandedPlayerVisible(visible: Boolean) {
        if (expandedPlayerVisible == visible) return
        expandedPlayerVisible = visible
        if (visible) {
            controller?.let { ctrl ->
                emitProgress(
                    ctrl.currentPosition,
                    ctrl.duration.takeIf { it > 0L } ?: coordinator.state.durationMs,
                )
            }
        }
        ensureTickerRunning()
    }

    private fun isLowPowerActive(): Boolean {
        return store.settings.value.lowPowerMode || KairoDevicePerformance.isLowEndDevice(context)
    }

    private fun emitProgress(positionMs: Long, durationMs: Long) {
        val pos = positionMs.coerceAtLeast(0L)
        val dur = durationMs.coerceAtLeast(0L)
        val cur = _progress.value
        if (cur.positionMs != pos || cur.durationMs != dur) {
            _progress.value = PlaybackProgress(positionMs = pos, durationMs = dur)
        }
    }

    private fun ensureTickerRunning() {
        val st = coordinator.state
        val ctrl = controller
        val interval = LowRamPolicy.tickerIntervalMs(
            isPlaying = ctrl?.isPlaying == true || st.isPlaying,
            expandedPlayerVisible = expandedPlayerVisible,
            hasSleepTimer = st.sleepTimerEndsAtMs > 0L,
            lowPower = isLowPowerActive(),
        )
        if (interval == null) {
            tickerJob?.cancel()
            tickerJob = null
            return
        }
        if (tickerJob?.isActive == true) return
        startTicker()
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
                val ctrl = controller
                if (st.sleepTimerEndsAtMs > 0L && System.currentTimeMillis() >= st.sleepTimerEndsAtMs) {
                    ctrl?.pause()
                    coordinator.setSleepTimer(0, 0L)
                    syncMetrics()
                } else if (ctrl?.isPlaying == true) {
                    val pos = ctrl.currentPosition.coerceAtLeast(0L)
                    val dur = ctrl.duration.takeIf { it > 0L } ?: st.durationMs
                    emitProgress(pos, dur)
                    if (dur != st.durationMs) {
                        _state.value = coordinator.syncStatus(
                            isPlaying = true,
                            isBuffering = ctrl.playbackState == Player.STATE_BUFFERING && ctrl.playWhenReady,
                            durationMs = dur,
                        )
                    }
                    persistCurrentTrackProgress(force = false)
                    maybePreloadNextTrack()
                }
                val curSt = coordinator.state
                val interval = LowRamPolicy.tickerIntervalMs(
                    isPlaying = ctrl?.isPlaying == true || curSt.isPlaying,
                    expandedPlayerVisible = expandedPlayerVisible,
                    hasSleepTimer = curSt.sleepTimerEndsAtMs > 0L,
                    lowPower = isLowPowerActive(),
                ) ?: break
                delay(interval)
            }
            tickerJob = null
        }
    }

    private fun syncMetrics() {
        val ctrl = controller ?: return
        val buffering = ctrl.playbackState == Player.STATE_BUFFERING
        val effectivePlaying = !isFadingOut && (ctrl.isPlaying || (ctrl.playWhenReady && buffering))
        val pos = ctrl.currentPosition.coerceAtLeast(0L)
        val dur = ctrl.duration.takeIf { it > 0L } ?: coordinator.state.durationMs
        emitProgress(pos, dur)
        _state.value = coordinator.syncStatus(
            isPlaying = effectivePlaying,
            isBuffering = buffering && ctrl.playWhenReady,
            durationMs = dur,
        )
        ensureTickerRunning()
    }

    private fun maybePreloadNextTrack() {
        val ctrl = controller ?: return
        val dur = ctrl.duration
        if (dur <= 0L) return
        val remaining = dur - ctrl.currentPosition
        if (remaining !in 1L..25_000L) return
        val nextIdx = coordinator.peekNextIndex() ?: return
        val nextTrack = coordinator.state.queue.getOrNull(nextIdx) ?: return
        if (preloadedTrackId == nextTrack.id || !nextTrack.streamUrl.isNullOrBlank()) return
        preloadedTrackId = nextTrack.id
        preloadJob?.cancel()
        preloadJob = scope.launch {
            val offlineExists = store.library.value.downloadedAudio.any { it.trackId == nextTrack.id }
            if (offlineExists) return@launch
            val cfg = store.settings.value
            val effQuality = if (cfg.audioQuality == AudioQuality.HIFI && cfg.hifiWifiOnly && !isWifiProvider()) {
                AudioQuality.HIGH
            } else {
                cfg.audioQuality
            }
            runCatching {
                musicProvider.resolveAudioStream(
                    trackId = nextTrack.id,
                    customMusicEndpoint = cfg.musicEndpoint,
                    customYtEndpoint = cfg.youtubeEndpoint,
                    quality = effQuality,
                    trackTitle = nextTrack.title,
                    trackArtist = nextTrack.artist,
                    durationSec = nextTrack.durationSec,
                    jiosaavn320Enabled = cfg.jiosaavn320Enabled,
                )
            }
        }
    }
    private fun persistCurrentTrackProgress(force: Boolean, forceCompleted: Boolean = false) {
        val track = coordinator.state.currentTrack ?: return
        val ctrl = controller ?: return
        val dur = ctrl.duration.takeIf { it > 0L } ?: coordinator.state.durationMs
        val pos = if (forceCompleted && dur > 0L) dur else ctrl.currentPosition.coerceAtLeast(0L)
        if (!PodcastProgressPolicy.shouldPersistProgress(track.source, dur)) return
        // 15 s: cada gravação mexe na biblioteca (e redesenha a tela principal); pausar/fechar força.
        if (!force && kotlin.math.abs(pos - lastSavedPodcastPosMs) < 15_000L) return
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
        emitProgress(startMs, 0L)
        if (!track.source.equals("youtube", ignoreCase = true)) {
            store.saveOrLikeTrack(track, toggleLike = false)
            loadLyricsFor(track)
        } else {
            _state.value = coordinator.updateLyrics(emptyList(), loading = false)
        }
        loadAndStartTrack(track, startMs)
    }

    fun playQueueIndex(index: Int) {
        if (index !in coordinator.state.queue.indices) return
        persistCurrentTrackProgress(force = true)
        retriedTrackId = null
        _state.value = coordinator.selectQueueIndex(index)
        val track = coordinator.state.currentTrack ?: return
        val startMs = resolveResumeStartMs(track, 0L)
        emitProgress(startMs, 0L)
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

    fun playNextInQueue(track: MusicTrack) {
        val (nextState, shouldStart) = coordinator.enqueueNext(track)
        _state.value = nextState
        if (shouldStart) {
            playTracks(listOf(track), 0)
        }
    }

    fun enqueueTrack(track: MusicTrack) {
        val (nextState, shouldStart) = coordinator.enqueueLast(track)
        _state.value = nextState
        if (shouldStart) {
            playTracks(listOf(track), 0)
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
        val wantPlay = if (isFadingOut) true else !ctrl.playWhenReady
        val useFade = store.settings.value.softAudioFade
        fadeJob?.cancel()
        if (wantPlay) {
            isFadingOut = false
            if (ctrl.playbackState == Player.STATE_IDLE || ctrl.playbackState == Player.STATE_ENDED) {
                if (ctrl.playbackState == Player.STATE_ENDED) ctrl.seekTo(0L)
                ctrl.prepare()
            }
            if (useFade) {
                ctrl.volume = 0.08f
                ctrl.play()
                fadeJob = scope.launch {
                    try {
                        for (step in 1..6) {
                            ctrl.volume = (step / 6f).coerceIn(0f, 1f)
                            delay(24L)
                        }
                    } finally {
                        ctrl.volume = 1f
                    }
                }
            } else {
                ctrl.volume = 1f
                ctrl.play()
            }
        } else {
            persistCurrentTrackProgress(force = true)
            if (useFade) {
                isFadingOut = true
                fadeJob = scope.launch {
                    try {
                        for (step in 4 downTo 1) {
                            ctrl.volume = (step / 5f).coerceIn(0f, 1f)
                            delay(22L)
                        }
                        ctrl.pause()
                    } finally {
                        isFadingOut = false
                        ctrl.volume = 1f
                    }
                }
            } else {
                isFadingOut = false
                ctrl.pause()
            }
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
        emitProgress(startMs, 0L)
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
        emitProgress(startMs, 0L)
        store.setLastAudioTrackId(track.id)
        loadAndStartTrack(track, startMs)
        loadLyricsFor(track)
    }

    fun seekTo(positionMs: Long) {
        val clamped = positionMs.coerceAtLeast(0L)
        controller?.seekTo(clamped)
        val dur = (controller?.duration?.takeIf { it > 0L }) ?: coordinator.state.durationMs
        emitProgress(clamped, dur)
        _state.value = coordinator.syncStatus(
            isPlaying = controller?.isPlaying ?: coordinator.state.isPlaying,
            isBuffering = coordinator.state.isBuffering,
            durationMs = dur,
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
        ensureTickerRunning()
    }

    fun cyclePlaybackSpeed() {
        val steps = listOf(1.0f, 1.25f, 1.5f, 2.0f)
        val curIdx = steps.indexOfFirst { kotlin.math.abs(it - coordinator.state.playbackSpeed) < 0.05f }
            .coerceAtLeast(0)
        val nextSpeed = steps[(curIdx + 1) % steps.size]
        controller?.setPlaybackSpeed(nextSpeed)
        _state.value = coordinator.setPlaybackSpeed(nextSpeed)
    }

    fun seekRelative(deltaMs: Long) {
        val ctrl = controller ?: return
        val maxDur = ctrl.duration.takeIf { it > 0L } ?: coordinator.state.durationMs.coerceAtLeast(Long.MAX_VALUE / 2)
        val target = (ctrl.currentPosition + deltaMs).coerceIn(0L, maxDur)
        seekTo(target)
    }

    fun removeQueueIndex(index: Int) {
        val (nextState, removedCurrent) = coordinator.removeFromQueue(index)
        _state.value = nextState
        if (removedCurrent) {
            val nextTrack = nextState.currentTrack ?: return
            val startMs = resolveResumeStartMs(nextTrack, 0L)
            store.setLastAudioTrackId(nextTrack.id)
            loadAndStartTrack(nextTrack, startMs)
            loadLyricsFor(nextTrack)
        }
    }

    fun acquireVideoFocus(title: String, source: String) {
        persistCurrentTrackProgress(force = true)
        controller?.pause()
        _state.value = coordinator.acquireVideoFocus(title, source)
    }

    fun releaseVideoFocus() {
        _state.value = coordinator.releaseVideoFocus()
    }

    fun dismissBackgroundVideoTrack() {
        resolveJob?.cancel()
        fadeJob?.cancel()
        runCatching {
            controller?.pause()
            controller?.stop()
            controller?.clearMediaItems()
        }
        _state.value = coordinator.dismissBackgroundVideoTracks()
        emitProgress(0L, 0L)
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

            val cfgNow = store.settings.value
            val resolvedUrl: String?
            var resolvedMimeType: String? = null
            if (localFile != null) {
                resolvedUrl = Uri.fromFile(localFile).toString()
                val ext = localFile.extension.uppercase().ifBlank { "AUDIO" }
                _state.value = coordinator.updateStreamInfo(
                    codecLabel = "$ext · LOCAL",
                    sourceLabel = "KAIRO AUDIO · OFFLINE",
                    isOffline = true,
                    pipeline = AudioPipelineInfo(
                        sourceOrigin = "Armazenamento Local",
                        containerFormat = ext,
                        codec = ext,
                        bitrateKbps = if (ext == "FLAC") 1411 else 0,
                        sampleRateHz = if (ext == "FLAC") 44_100 else 48_000,
                        decoderName = if (ext == "FLAC") "libFLAC / Media3" else "Media3 ($ext)",
                        normalizeActive = cfgNow.normalizeAudio,
                    ),
                )
            } else if (!track.streamUrl.isNullOrBlank()) {
                resolvedUrl = track.streamUrl
                _state.value = coordinator.updateStreamInfo(
                    codecLabel = "STREAM · DIRECT",
                    sourceLabel = "KAIRO AUDIO · DIRECT",
                    isOffline = false,
                    pipeline = AudioPipelineInfo(
                        sourceOrigin = "Stream Direto",
                        containerFormat = "HTTP Audio",
                        codec = "AUTO",
                        bitrateKbps = 0,
                        decoderName = "Media3",
                        normalizeActive = cfgNow.normalizeAudio,
                    ),
                )
            } else {
                val cfg = cfgNow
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
                        durationSec = track.durationSec,
                        jiosaavn320Enabled = cfg.jiosaavn320Enabled,
                    )
                }.getOrNull()
                if (resolved != null) {
                    if (!resolved.inlineDashMpdXml.isNullOrBlank()) {
                        val mpdDir = File(context.cacheDir, "hifi_mpd").apply { mkdirs() }
                        val safeId = track.id.replace(Regex("[^A-Za-z0-9._-]"), "_")
                        val mpdFile = File(mpdDir, "track_$safeId.mpd")
                        mpdFile.writeText(resolved.inlineDashMpdXml, Charsets.UTF_8)
                        resolvedUrl = Uri.fromFile(mpdFile).toString()
                        resolvedMimeType = MimeTypes.APPLICATION_MPD
                    } else {
                        resolvedUrl = resolved.url
                        resolvedMimeType = resolved.mimeType
                    }
                    val sourceOrigin = when {
                        resolved.sourceLabel.contains("SAAVN", ignoreCase = true) -> "JioSaavn (Match exato)"
                        resolved.sourceLabel.contains("SOUNDCLOUD", ignoreCase = true) -> "SoundCloud (Reserva)"
                        resolved.sourceLabel.contains("ADD-ON", ignoreCase = true) -> "Add-on Lossless"
                        resolved.sourceLabel.contains("HIFI", ignoreCase = true) -> "Servidor Hi-Fi"
                        track.source.equals("youtube", ignoreCase = true) -> "YouTube Vídeo (2º plano)"
                        else -> "YouTube Music (InnerTube)"
                    }
                    val decoderHint = when {
                        resolved.codec.startsWith("FLAC", ignoreCase = true) -> "libFLAC (Media3)"
                        resolved.codec.contains("OPUS", ignoreCase = true) -> "Media3 Opus"
                        resolved.codec.contains("AAC", ignoreCase = true) -> "MediaCodec AAC"
                        else -> "Media3"
                    }
                    val containerHint = when {
                        resolved.mimeType.contains("flac", ignoreCase = true) -> "FLAC"
                        resolved.mimeType.contains("mp4", ignoreCase = true) -> "MP4 / M4A"
                        resolved.mimeType.contains("dash", ignoreCase = true) -> "MPEG-DASH"
                        resolved.mimeType.contains("mpegurl", ignoreCase = true) -> "HLS · AAC"
                        resolved.mimeType.contains("mpeg", ignoreCase = true) -> "MP3"
                        else -> "WebM"
                    }
                    _state.value = coordinator.updateStreamInfo(
                        codecLabel = resolved.codecBadge,
                        sourceLabel = if (track.source.equals("youtube", ignoreCase = true)) {
                            "VÍDEO · 2º PLANO"
                        } else {
                            resolved.sourceLabel
                        },
                        isOffline = false,
                        hifiFallbackNote = resolved.hifiFallbackNote,
                        pipeline = AudioPipelineInfo(
                            sourceOrigin = sourceOrigin,
                            containerFormat = containerHint,
                            codec = resolved.codec,
                            bitrateKbps = resolved.bitrateKbps,
                            sampleRateHz = if (resolved.sampleRateHz > 0) resolved.sampleRateHz else if (resolved.codec.startsWith("OPUS")) 48_000 else 44_100,
                            channels = 2,
                            decoderName = decoderHint,
                            normalizeActive = cfg.normalizeAudio,
                            isrc = resolved.isrc,
                        ),
                    )
                } else {
                    resolvedUrl = null
                }
            }

            if (resolvedUrl.isNullOrBlank()) {
                KairoDiagnosticLog.record("AUDIO", "Stream indisponível para '${track.title}' (${track.source})")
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
                .apply {
                    if (!resolvedMimeType.isNullOrBlank()) {
                        setMimeType(resolvedMimeType)
                    }
                }
                .setMediaMetadata(metadata)
                .build()

            fadeJob?.cancel()
            isFadingOut = false
            ctrl.volume = 1f
            ctrl.setPlaybackSpeed(coordinator.state.playbackSpeed)
            ctrl.setMediaItem(item, initialPositionMs.coerceAtLeast(0L))
            ctrl.prepare()
            ctrl.play()
        }
    }

    @OptIn(UnstableApi::class)
    private fun syncPipelineFromTracks(tracks: Tracks) {
        for (group in tracks.groups) {
            if (group.type != C.TRACK_TYPE_AUDIO || !group.isSelected) continue
            for (i in 0 until group.length) {
                if (!group.isTrackSelected(i)) continue
                val fmt = group.getTrackFormat(i)
                val mime = fmt.sampleMimeType.orEmpty().lowercase()
                val rawCodecs = fmt.codecs.orEmpty().uppercase()
                val cur = coordinator.state.pipeline
                val codecName = when {
                    mime.contains("flac") -> "FLAC"
                    mime.contains("opus") || rawCodecs.contains("OPUS") -> "OPUS"
                    mime.contains("mp4a") || rawCodecs.contains("MP4A") -> "AAC"
                    mime.contains("mpeg") -> "MP3"
                    else -> cur.codec
                }
                val container = when {
                    mime.contains("flac") -> "FLAC"
                    mime.contains("webm") -> "WebM"
                    mime.contains("mp4") -> "MP4 / M4A"
                    else -> cur.containerFormat
                }
                val decoder = when (codecName) {
                    "FLAC" -> "libFLAC (Media3)"
                    "OPUS" -> "Media3 Opus"
                    "AAC" -> "MediaCodec AAC"
                    "MP3" -> "MediaCodec MP3"
                    else -> cur.decoderName
                }
                val realBitrateKbps = if (fmt.bitrate > 0) (fmt.bitrate / 1000) else cur.bitrateKbps
                val realSr = if (fmt.sampleRate > 0) fmt.sampleRate else cur.sampleRateHz
                val realCh = if (fmt.channelCount > 0) fmt.channelCount else cur.channels
                val updatedBadge = if (realBitrateKbps > 0) "$codecName · ${realBitrateKbps}KBPS" else cur.codec
                _state.value = coordinator.updatePipeline(
                    pipeline = cur.copy(
                        containerFormat = container,
                        codec = codecName,
                        bitrateKbps = realBitrateKbps,
                        sampleRateHz = realSr,
                        channels = realCh,
                        decoderName = decoder,
                        normalizeActive = store.settings.value.normalizeAudio,
                    ),
                    updatedCodecLabel = if (coordinator.state.isPlayingOfflineFile) null else updatedBadge,
                )
                return
            }
        }
    }
}
