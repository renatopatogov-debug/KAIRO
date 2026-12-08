package com.kairo.app.core

import com.kairo.app.model.KairoTab
import com.kairo.app.model.MusicTrack
import com.kairo.app.providers.LyricLine

enum class AudioRepeatMode {
    OFF,
    ALL,
    ONE,
}

/**
 * Pure-Kotlin coordinator tested on JVM for audio focus exclusivity and queue state.
 * Mirrors SPEC_KAIRO.md §4 (MediaManager).
 */
data class PlaybackProgress(
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
)

data class AudioPipelineInfo(
    val sourceOrigin: String = "YouTube",
    val containerFormat: String = "WebM",
    val codec: String = "OPUS",
    val bitrateKbps: Int = 160,
    val sampleRateHz: Int = 48_000,
    val channels: Int = 2,
    val decoderName: String = "Media3 Opus",
    val normalizeActive: Boolean = false,
    val isrc: String? = null,
)

data class AudioSessionState(
    val queue: List<MusicTrack> = emptyList(),
    val currentIndex: Int = -1,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val pausedByVideo: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val shuffleEnabled: Boolean = false,
    val repeatMode: AudioRepeatMode = AudioRepeatMode.OFF,
    val playbackSpeed: Float = 1.0f,
    val sleepTimerMinutes: Int = 0, // 0 = off, 15, 30, 60
    val sleepTimerEndsAtMs: Long = 0L,
    val codecLabel: String = "OPUS · 160KBPS",
    val sourceLabel: String = "KAIRO AUDIO · DIRECT",
    val hifiFallbackNote: String? = null,
    val isPlayingOfflineFile: Boolean = false,
    val pipeline: AudioPipelineInfo = AudioPipelineInfo(),
    val lyrics: List<LyricLine> = emptyList(),
    val lyricsLoading: Boolean = false,
    val activeVideoTitle: String? = null,
    val activeVideoSource: String? = null,
    val error: String? = null,
) {
    val currentTrack: MusicTrack?
        get() = queue.getOrNull(currentIndex)

    val hasTrack: Boolean
        get() = currentTrack != null
}

class MediaSessionCoordinator {
    var state = AudioSessionState()
        private set

    fun setQueueAndPlay(tracks: List<MusicTrack>, startIndex: Int): AudioSessionState {
        if (tracks.isEmpty()) return state
        val clamped = startIndex.coerceIn(0, tracks.lastIndex)
        state = state.copy(
            queue = tracks,
            currentIndex = clamped,
            isPlaying = true,
            isBuffering = true,
            pausedByVideo = false,
            positionMs = 0L,
            activeVideoTitle = null,
            activeVideoSource = null,
            hifiFallbackNote = null,
            error = null,
        )
        return state
    }

    fun selectQueueIndex(index: Int): AudioSessionState {
        if (index !in state.queue.indices) return state
        state = state.copy(
            currentIndex = index,
            isPlaying = true,
            isBuffering = true,
            pausedByVideo = false,
            positionMs = 0L,
            hifiFallbackNote = null,
            error = null,
        )
        return state
    }

    fun togglePlayPause(): AudioSessionState {
        if (!state.hasTrack) return state
        val nextPlaying = !state.isPlaying
        state = state.copy(
            isPlaying = nextPlaying,
            pausedByVideo = if (nextPlaying) false else state.pausedByVideo,
        )
        return state
    }

    fun setPlayingState(playing: Boolean): AudioSessionState {
        if (!state.hasTrack) return state
        state = state.copy(
            isPlaying = playing,
            pausedByVideo = if (playing) false else state.pausedByVideo,
        )
        return state
    }

    fun toggleShuffle(): AudioSessionState {
        state = state.copy(shuffleEnabled = !state.shuffleEnabled)
        return state
    }

    fun cycleRepeatMode(): AudioSessionState {
        val next = when (state.repeatMode) {
            AudioRepeatMode.OFF -> AudioRepeatMode.ALL
            AudioRepeatMode.ALL -> AudioRepeatMode.ONE
            AudioRepeatMode.ONE -> AudioRepeatMode.OFF
        }
        state = state.copy(repeatMode = next)
        return state
    }

    fun setSleepTimer(minutes: Int, nowMs: Long): AudioSessionState {
        val endsAt = if (minutes > 0) nowMs + minutes * 60_000L else 0L
        state = state.copy(sleepTimerMinutes = minutes, sleepTimerEndsAtMs = endsAt)
        return state
    }

    fun updateStreamInfo(
        codecLabel: String,
        sourceLabel: String,
        isOffline: Boolean,
        hifiFallbackNote: String? = null,
        pipeline: AudioPipelineInfo? = null,
    ): AudioSessionState {
        state = state.copy(
            codecLabel = codecLabel,
            sourceLabel = sourceLabel,
            isPlayingOfflineFile = isOffline,
            hifiFallbackNote = hifiFallbackNote,
            pipeline = pipeline ?: state.pipeline,
        )
        return state
    }

    fun updatePipeline(pipeline: AudioPipelineInfo, updatedCodecLabel: String? = null): AudioSessionState {
        state = state.copy(
            pipeline = pipeline,
            codecLabel = updatedCodecLabel ?: state.codecLabel,
        )
        return state
    }

    fun updateLyrics(lyrics: List<LyricLine>, loading: Boolean): AudioSessionState {
        state = state.copy(lyrics = lyrics, lyricsLoading = loading)
        return state
    }

    fun nextTrack(randomIndexProvider: ((Int) -> Int)? = null): AudioSessionState {
        if (state.queue.isEmpty()) return state
        val next = if (state.shuffleEnabled && state.queue.size > 1) {
            val pick = randomIndexProvider?.invoke(state.queue.size)
                ?: ((state.currentIndex + 1) % state.queue.size)
            if (pick == state.currentIndex) (pick + 1) % state.queue.size else pick.coerceIn(0, state.queue.lastIndex)
        } else {
            (state.currentIndex + 1) % state.queue.size
        }
        state = state.copy(
            currentIndex = next,
            isPlaying = true,
            isBuffering = true,
            pausedByVideo = false,
            positionMs = 0L,
            error = null,
        )
        return state
    }

    fun prevTrack(): AudioSessionState {
        if (state.queue.isEmpty()) return state
        val prev = if (state.currentIndex <= 0) state.queue.lastIndex else state.currentIndex - 1
        state = state.copy(
            currentIndex = prev,
            isPlaying = true,
            isBuffering = true,
            pausedByVideo = false,
            positionMs = 0L,
            error = null,
        )
        return state
    }

    /**
     * Exclusividade de áudio: ao iniciar vídeo (YouTube ou Anime), pausa a música
     * preservando fila e posição atual e marca `pausedByVideo = true`.
     */
    fun acquireVideoFocus(title: String, source: String): AudioSessionState {
        val shouldPauseMusic = state.isPlaying
        state = state.copy(
            isPlaying = false,
            pausedByVideo = shouldPauseMusic || state.pausedByVideo,
            activeVideoTitle = title,
            activeVideoSource = source,
        )
        return state
    }

    fun releaseVideoFocus(): AudioSessionState {
        state = state.copy(
            activeVideoTitle = null,
            activeVideoSource = null,
        )
        return state
    }

    /** Remove faixas temporárias de vídeo em 2º plano (`source == "youtube"`) ao retornar para o player de vídeo. */
    fun dismissBackgroundVideoTracks(): AudioSessionState {
        val hadYoutube = state.queue.any { it.source.equals("youtube", ignoreCase = true) }
        if (!hadYoutube) return state
        val remaining = state.queue.filterNot { it.source.equals("youtube", ignoreCase = true) }
        if (remaining.isEmpty()) {
            state = state.copy(
                queue = emptyList(),
                currentIndex = -1,
                isPlaying = false,
                isBuffering = false,
                pausedByVideo = false,
                positionMs = 0L,
                durationMs = 0L,
                error = null,
            )
        } else {
            val prevId = state.currentTrack?.id
            val nextIdx = remaining.indexOfFirst { it.id == prevId }.takeIf { it >= 0 } ?: 0
            state = state.copy(
                queue = remaining,
                currentIndex = nextIdx,
                isPlaying = false,
                isBuffering = false,
            )
        }
        return state
    }

    fun syncPlaybackMetrics(isPlaying: Boolean, isBuffering: Boolean, positionMs: Long, durationMs: Long): AudioSessionState {
        state = state.copy(
            isPlaying = isPlaying,
            isBuffering = isBuffering,
            positionMs = positionMs.coerceAtLeast(0L),
            durationMs = durationMs.coerceAtLeast(0L),
        )
        return state
    }

    fun syncStatus(isPlaying: Boolean, isBuffering: Boolean, durationMs: Long = state.durationMs): AudioSessionState {
        val nextDuration = durationMs.coerceAtLeast(0L)
        if (state.isPlaying == isPlaying && state.isBuffering == isBuffering && state.durationMs == nextDuration) {
            return state
        }
        state = state.copy(
            isPlaying = isPlaying,
            isBuffering = isBuffering,
            durationMs = nextDuration,
        )
        return state
    }

    fun setError(message: String?): AudioSessionState {
        state = state.copy(isPlaying = false, isBuffering = false, error = message)
        return state
    }

    fun setPlaybackSpeed(speed: Float): AudioSessionState {
        state = state.copy(playbackSpeed = speed.coerceIn(0.5f, 2.5f))
        return state
    }

    fun peekNextIndex(randomIndexProvider: ((Int) -> Int)? = null): Int? {
        if (state.queue.isEmpty() || state.repeatMode == AudioRepeatMode.ONE) return null
        if (state.shuffleEnabled && state.queue.size > 1) {
            val pick = randomIndexProvider?.invoke(state.queue.size)
                ?: ((state.currentIndex + 1) % state.queue.size)
            return if (pick == state.currentIndex) (pick + 1) % state.queue.size else pick.coerceIn(0, state.queue.lastIndex)
        }
        val next = state.currentIndex + 1
        return if (next < state.queue.size) {
            next
        } else if (state.repeatMode == AudioRepeatMode.ALL && state.queue.isNotEmpty()) {
            0
        } else {
            null
        }
    }

    fun removeFromQueue(index: Int): Pair<AudioSessionState, Boolean> {
        if (index !in state.queue.indices || state.queue.size <= 1) return state to false
        val newQueue = state.queue.toMutableList().apply { removeAt(index) }
        val removedCurrent = index == state.currentIndex
        val nextIndex = when {
            index < state.currentIndex -> state.currentIndex - 1
            removedCurrent -> state.currentIndex.coerceAtMost(newQueue.lastIndex)
            else -> state.currentIndex
        }
        state = state.copy(
            queue = newQueue,
            currentIndex = nextIndex,
        )
        return state to removedCurrent
    }

    fun enqueueNext(track: MusicTrack): Pair<AudioSessionState, Boolean> {
        if (state.queue.isEmpty() || state.currentIndex !in state.queue.indices) {
            return setQueueAndPlay(listOf(track), 0) to true
        }
        val currentId = state.currentTrack?.id
        if (currentId == track.id) return state to false
        val filtered = state.queue.filterNot { it.id == track.id }.toMutableList()
        val curIdx = filtered.indexOfFirst { it.id == currentId }.coerceAtLeast(0)
        val insertAt = (curIdx + 1).coerceIn(0, filtered.size)
        filtered.add(insertAt, track)
        state = state.copy(queue = filtered, currentIndex = curIdx)
        return state to false
    }

    fun enqueueLast(track: MusicTrack): Pair<AudioSessionState, Boolean> {
        if (state.queue.isEmpty() || state.currentIndex !in state.queue.indices) {
            return setQueueAndPlay(listOf(track), 0) to true
        }
        if (state.queue.any { it.id == track.id }) return state to false
        state = state.copy(queue = state.queue + track)
        return state to false
    }
}

/**
 * Pure-Kotlin offline navigation calculator tested on JVM.
 * Implements Smart Offline rules from SPEC_KAIRO.md §3.
 */
object OfflineTabPolicy {
    fun tabCounts(
        offlineYoutubeCount: Int,
        offlineAnimeCount: Int,
        offlineMangaCount: Int,
        offlineMusicCount: Int,
        offlineCineCount: Int = 0,
    ): Map<KairoTab, Int> = mapOf(
        KairoTab.YOUTUBE to offlineYoutubeCount,
        KairoTab.OTAKU to (offlineAnimeCount + offlineMangaCount),
        KairoTab.CINE to offlineCineCount,
        KairoTab.MUSIC to offlineMusicCount,
    )

    fun isTabDimmed(offlineEnabled: Boolean, tab: KairoTab, counts: Map<KairoTab, Int>): Boolean {
        if (!offlineEnabled || tab == KairoTab.HOME) return false
        return (counts[tab] ?: 0) == 0
    }

    fun redirectTabIfEmpty(
        offlineEnabled: Boolean,
        activeTab: KairoTab,
        counts: Map<KairoTab, Int>,
    ): KairoTab {
        if (!offlineEnabled || activeTab == KairoTab.HOME) return activeTab
        return if ((counts[activeTab] ?: 0) == 0) KairoTab.HOME else activeTab
    }
}
