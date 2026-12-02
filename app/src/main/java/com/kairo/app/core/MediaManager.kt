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

class MediaManager(
    private val context: Context,
    private val store: KairoStore,
    private val musicProvider: MusicProvider,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val coordinator = MediaSessionCoordinator()

    private val _state = MutableStateFlow(AudioSessionState())
    val state: StateFlow<AudioSessionState> = _state.asStateFlow()

    private var controller: MediaController? = null
    private var resolveJob: Job? = null
    private var tickerJob: Job? = null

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
            _state.value = coordinator.state.copy(isBuffering = false)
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

                    override fun onPlaybackStateChanged(playbackState: Int) {
                        if (playbackState == Player.STATE_ENDED) {
                            nextTrack()
                        } else {
                            syncMetrics()
                        }
                    }

                    override fun onPlayerError(error: PlaybackException) {
                        _state.value = coordinator.setError("Falha ao reproduzir áudio: ${error.errorCodeName}")
                    }
                })
                startTicker()
            }
        }, ContextCompat.getMainExecutor(context))
    }

    private fun startTicker() {
        tickerJob?.cancel()
        tickerJob = scope.launch {
            while (isActive) {
                if (controller?.isPlaying == true) {
                    syncMetrics()
                }
                delay(500)
            }
        }
    }

    private fun syncMetrics() {
        val ctrl = controller ?: return
        val buffering = ctrl.playbackState == Player.STATE_BUFFERING
        _state.value = coordinator.syncPlaybackMetrics(
            isPlaying = ctrl.isPlaying,
            isBuffering = buffering,
            positionMs = ctrl.currentPosition,
            durationMs = ctrl.duration.takeIf { it > 0 } ?: 0L,
        )
    }

    fun playTracks(tracks: List<MusicTrack>, startIndex: Int) {
        if (tracks.isEmpty()) return
        _state.value = coordinator.setQueueAndPlay(tracks, startIndex)
        val track = coordinator.state.currentTrack ?: return
        store.saveOrLikeTrack(track, toggleLike = false)
        loadAndStartTrack(track)
    }

    fun playSingleTrack(track: MusicTrack) {
        val existingQueue = _state.value.queue
        val idx = existingQueue.indexOfFirst { it.id == track.id }
        if (idx >= 0) {
            playTracks(existingQueue, idx)
        } else {
            val newQueue = listOf(track) + existingQueue
            playTracks(newQueue, 0)
        }
    }

    fun toggleAudio() {
        val cur = coordinator.state
        val track = cur.currentTrack ?: return
        val ctrl = controller
        if (ctrl == null || ctrl.mediaItemCount == 0) {
            _state.value = coordinator.setQueueAndPlay(cur.queue, cur.currentIndex)
            loadAndStartTrack(track)
            return
        }
        if (ctrl.isPlaying) {
            ctrl.pause()
        } else {
            ctrl.play()
        }
        _state.value = coordinator.togglePlayPause()
    }

    fun nextTrack() {
        if (coordinator.state.queue.isEmpty()) return
        _state.value = coordinator.nextTrack()
        val track = coordinator.state.currentTrack ?: return
        store.setLastAudioTrackId(track.id)
        loadAndStartTrack(track)
    }

    fun prevTrack() {
        if (coordinator.state.queue.isEmpty()) return
        _state.value = coordinator.prevTrack()
        val track = coordinator.state.currentTrack ?: return
        store.setLastAudioTrackId(track.id)
        loadAndStartTrack(track)
    }

    fun seekTo(positionMs: Long) {
        controller?.seekTo(positionMs.coerceAtLeast(0L))
        syncMetrics()
    }

    fun acquireVideoFocus(title: String, source: String) {
        controller?.pause()
        _state.value = coordinator.acquireVideoFocus(title, source)
    }

    fun releaseVideoFocus() {
        _state.value = coordinator.releaseVideoFocus()
    }

    private fun loadAndStartTrack(track: MusicTrack) {
        resolveJob?.cancel()
        resolveJob = scope.launch {
            val offlineEntry = store.library.value.downloadedAudio.firstOrNull { it.trackId == track.id }
            val localFile = offlineEntry?.localFilePath?.let(::File)?.takeIf { it.exists() && it.length() > 0 }

            val resolvedUrl = if (localFile != null) {
                Uri.fromFile(localFile).toString()
            } else {
                track.streamUrl ?: runCatching {
                    val cfg = store.settings.value
                    musicProvider.resolveAudioStreamUrl(track.id, cfg.musicEndpoint, cfg.youtubeEndpoint)
                }.getOrNull()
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

            ctrl.setMediaItem(item)
            ctrl.prepare()
            ctrl.play()
        }
    }
}
