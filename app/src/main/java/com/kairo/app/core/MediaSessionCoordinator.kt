package com.kairo.app.core

import com.kairo.app.model.KairoTab
import com.kairo.app.model.MusicTrack

/**
 * Pure-Kotlin coordinator tested on JVM for audio focus exclusivity and queue state.
 * Mirrors SPEC_KAIRO.md §4 (MediaManager).
 */
data class AudioSessionState(
    val queue: List<MusicTrack> = emptyList(),
    val currentIndex: Int = -1,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val pausedByVideo: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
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
            activeVideoTitle = null,
            activeVideoSource = null,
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

    fun nextTrack(): AudioSessionState {
        if (state.queue.isEmpty()) return state
        val next = (state.currentIndex + 1) % state.queue.size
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

    fun syncPlaybackMetrics(isPlaying: Boolean, isBuffering: Boolean, positionMs: Long, durationMs: Long): AudioSessionState {
        state = state.copy(
            isPlaying = isPlaying,
            isBuffering = isBuffering,
            positionMs = positionMs.coerceAtLeast(0L),
            durationMs = durationMs.coerceAtLeast(0L),
        )
        return state
    }

    fun setError(message: String?): AudioSessionState {
        state = state.copy(isPlaying = false, isBuffering = false, error = message)
        return state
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
    ): Map<KairoTab, Int> = mapOf(
        KairoTab.YOUTUBE to offlineYoutubeCount,
        KairoTab.ANIMES to offlineAnimeCount,
        KairoTab.MANGAS to offlineMangaCount,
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
