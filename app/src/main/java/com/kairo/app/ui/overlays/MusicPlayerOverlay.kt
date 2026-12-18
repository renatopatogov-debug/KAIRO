package com.kairo.app.ui.overlays

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Favorite
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Repeat
import androidx.compose.material.icons.outlined.RepeatOne
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Shuffle
import androidx.compose.material.icons.outlined.SkipNext
import androidx.compose.material.icons.outlined.SkipPrevious
import androidx.compose.material.icons.outlined.SmartDisplay
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import coil3.compose.AsyncImage
import com.kairo.app.core.AudioPipelineInfo
import com.kairo.app.core.AudioRepeatMode
import com.kairo.app.core.AudioSessionState
import com.kairo.app.core.PlaybackProgress
import com.kairo.app.model.KairoAccent
import com.kairo.app.model.MusicTrack
import com.kairo.app.providers.LrcParser
import com.kairo.app.providers.LyricLine
import com.kairo.app.providers.YouTubeParser
import com.kairo.app.ui.theme.InterFamily
import com.kairo.app.ui.theme.JetBrainsMonoFamily
import com.kairo.app.ui.theme.KairoColors
import com.kairo.app.ui.theme.LocalKairoAccent
import com.kairo.app.ui.theme.LocalKairoAccentText
import com.kairo.app.ui.theme.LocalKairoLowPower
import com.kairo.app.ui.theme.LocalKairoOnAccent
import com.kairo.app.ui.theme.SilkscreenFamily
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlin.math.sin

private enum class MusicStageMode {
    COVER,
    LYRICS,
    QUEUE,
}

@Composable
fun FullMusicPlayerOverlay(
    audio: AudioSessionState,
    accentChoice: KairoAccent,
    likedTrackIds: Set<String>,
    downloadedTrackIds: Set<String>,
    downloadingTrackIds: Set<String>,
    onTogglePlay: () -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onSeek: (Long) -> Unit,
    onToggleShuffle: () -> Unit,
    onCycleRepeat: () -> Unit,
    onCycleSleepTimer: () -> Unit,
    onCycleSpeed: () -> Unit = {},
    onSeekRelative: (Long) -> Unit = {},
    onSelectQueueIndex: (Int) -> Unit,
    onRemoveQueueIndex: (Int) -> Unit = {},
    onSaveQueueAsPlaylist: () -> Unit = {},
    onOpenArtist: ((MusicTrack) -> Unit)? = null,
    onToggleLike: (MusicTrack) -> Unit,
    onDownloadTrack: (MusicTrack) -> Unit,
    onDeleteOfflineTrack: (String) -> Unit,
    onCollapse: () -> Unit,
    progressFlow: StateFlow<PlaybackProgress>? = null,
    onReturnToVideo: (() -> Unit)? = null,
) {
    val track = audio.currentTrack ?: return
    val isBackgroundVideo = track.source.equals("youtube", ignoreCase = true)
    val accent = LocalKairoAccent.current
    val onAccent = LocalKairoOnAccent.current
    val accentText = LocalKairoAccentText.current
    val lowPower = LocalKairoLowPower.current
    val context = LocalContext.current
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()

    var stageMode by remember { mutableStateOf(MusicStageMode.COVER) }
    var pipelineOpen by remember { mutableStateOf(false) }
    val dragOffsetY = remember { Animatable(0f) }
    val collapseThresholdPx = with(density) { 120.dp.toPx() }
    val maxDragPx = with(density) { 420.dp.toPx() }

    val isLiked = likedTrackIds.contains(track.id)
    val isDownloaded = downloadedTrackIds.contains(track.id)
    val isDownloading = downloadingTrackIds.contains(track.id)

    var outputDetail by remember { mutableStateOf(detectAudioOutputDetail(context)) }
    DisposableEffect(context) {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        val callback = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
                outputDetail = detectAudioOutputDetail(context)
            }

            override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
                outputDetail = detectAudioOutputDetail(context)
            }
        }
        am?.registerAudioDeviceCallback(callback, null)
        onDispose { am?.unregisterAudioDeviceCallback(callback) }
    }
    val outputDeviceLabel = outputDetail.first

    val totalDurationMs = remember(audio.durationMs, track.durationSec, track.durationText) {
        when {
            audio.durationMs > 0L -> audio.durationMs
            track.durationSec > 0L -> track.durationSec * 1000L
            else -> parseDurationTextMs(track.durationText)
        }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer {
                if (!lowPower) {
                    translationY = dragOffsetY.value
                    alpha = (1f - (dragOffsetY.value / (maxDragPx * 1.6f))).coerceIn(0.65f, 1f)
                }
            }
            .background(KairoColors.Bg),
    ) {
    val compactHeight = maxHeight < 580.dp
    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .then(if (compactHeight) Modifier.verticalScroll(rememberScrollState()) else Modifier)
            .padding(horizontal = 20.dp, vertical = 10.dp),
        verticalArrangement = if (compactHeight) Arrangement.spacedBy(10.dp) else Arrangement.SpaceBetween,
    ) {
        // 1. TOP ZONE: Drag Handle + Top Bar
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .pointerInput(lowPower) {
                    var accY = 0f
                    detectVerticalDragGestures(
                        onDragStart = {
                            accY = 0f
                            if (!lowPower) scope.launch { dragOffsetY.stop() }
                        },
                        onDragEnd = {
                            val dist = if (lowPower) accY else dragOffsetY.value
                            if (dist > collapseThresholdPx) {
                                onCollapse()
                            } else if (!lowPower) {
                                scope.launch {
                                    dragOffsetY.animateTo(
                                        0f,
                                        spring(
                                            dampingRatio = Spring.DampingRatioNoBouncy,
                                            stiffness = Spring.StiffnessMediumLow,
                                        ),
                                    )
                                }
                            }
                            accY = 0f
                        },
                        onDragCancel = {
                            accY = 0f
                            scope.launch {
                                if (lowPower) dragOffsetY.snapTo(0f)
                                else dragOffsetY.animateTo(0f, spring(stiffness = Spring.StiffnessMediumLow))
                            }
                        },
                        onVerticalDrag = { _, dragAmount ->
                            accY = (accY + dragAmount).coerceIn(0f, maxDragPx)
                            if (!lowPower) {
                                scope.launch { dragOffsetY.snapTo(accY) }
                            }
                        },
                    )
                },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // Subtle drag handle
            Box(
                modifier = Modifier
                    .width(36.dp)
                    .height(3.dp)
                    .clip(RoundedCornerShape(99.dp))
                    .background(KairoColors.LineStrong),
            )
            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PlayerIconButton(
                    onClick = onCollapse,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.KeyboardArrowDown,
                        contentDescription = "Recolher player",
                        tint = KairoColors.Text,
                        modifier = Modifier.size(22.dp),
                    )
                }

                // Source & Real Codec Pill (tapping opens live Audio Pipeline)
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 44.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { pipelineOpen = true }
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(accent),
                        )
                        Text(
                            text = if (isDownloaded || audio.isPlayingOfflineFile) {
                                "KAIRO AUDIO · LOCAL"
                            } else {
                                audio.sourceLabel
                            },
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 12.sp,
                            letterSpacing = 0.8.sp,
                            color = KairoColors.Muted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    val accentTag = if (accentChoice == KairoAccent.RED) "RED" else "ORG"
                    Text(
                        text = "${audio.codecLabel} · $accentTag · PIPELINE",
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 12.sp,
                        color = KairoColors.Text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!audio.hifiFallbackNote.isNullOrBlank()) {
                        Text(
                            text = audio.hifiFallbackNote,
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 12.sp,
                            color = accentText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                // Sleep Timer button (cycles OFF -> 15M -> 30M -> 60M)
                PlayerIconButton(
                    active = audio.sleepTimerMinutes > 0,
                    onClick = onCycleSleepTimer,
                ) {
                    if (audio.sleepTimerMinutes > 0) {
                        Text(
                            text = "${audio.sleepTimerMinutes}M",
                            fontFamily = JetBrainsMonoFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            color = KairoColors.Text,
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Outlined.Schedule,
                            contentDescription = "Timer de sono",
                            tint = KairoColors.Text,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        }

        // 2. CENTRAL STAGE (Responsive weight(1f) -> Cover | Synced Lyrics | Queue)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (compactHeight) Modifier.height(220.dp) else Modifier.weight(1f))
                .padding(vertical = 12.dp),
            contentAlignment = Alignment.Center,
        ) {
            when (stageMode) {
                MusicStageMode.COVER -> CoverStage(
                    track = track,
                    trackIndex = audio.currentIndex,
                    queueSize = audio.queue.size,
                    isPlaying = audio.isPlaying,
                    isOffline = isDownloaded || audio.isPlayingOfflineFile,
                    onSwipePrev = {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onPrev()
                    },
                    onSwipeNext = {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onNext()
                    },
                )

                MusicStageMode.LYRICS -> LyricsStage(
                    lyrics = audio.lyrics,
                    isLoading = audio.lyricsLoading,
                    positionMs = audio.positionMs,
                    progressFlow = progressFlow,
                    onSeekToLine = onSeek,
                )

                MusicStageMode.QUEUE -> QueueStage(
                    queue = audio.queue,
                    currentIndex = audio.currentIndex,
                    downloadedTrackIds = downloadedTrackIds,
                    onSelectIndex = onSelectQueueIndex,
                    onRemoveIndex = onRemoveQueueIndex,
                    onSaveQueueAsPlaylist = onSaveQueueAsPlaylist,
                )
            }
        }

        // 3. LOWER THUMB ZONE: Metadata + Tactile Ruler Scrubber + Transport + Bottom Dock
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // Track Metadata + Quick Actions (Offline Download + Favorite)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = track.title,
                        fontFamily = InterFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 20.sp,
                        letterSpacing = (-0.4).sp,
                        color = KairoColors.Text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Box(
                        modifier = if (audio.error == null && onOpenArtist != null && track.artist.isNotBlank()) {
                            Modifier
                                .defaultMinSize(minWidth = 44.dp, minHeight = 44.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .clickable { onOpenArtist(track) }
                        } else {
                            Modifier
                        },
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        Text(
                            text = audio.error ?: if (onOpenArtist != null && track.artist.isNotBlank()) {
                                "${track.artist} ›"
                            } else {
                                track.artist
                            },
                            fontFamily = InterFamily,
                            fontSize = 14.sp,
                            color = if (audio.error != null) KairoColors.ErrorText else KairoColors.Muted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                Spacer(modifier = Modifier.width(12.dp))

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PlayerIconButton(
                        active = isDownloaded,
                        onClick = {
                            if (isDownloaded) onDeleteOfflineTrack(track.id)
                            else if (!isDownloading) onDownloadTrack(track)
                        },
                    ) {
                        when {
                            isDownloading -> CircularProgressIndicator(
                                color = accent,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(16.dp),
                            )
                            isDownloaded -> Icon(
                                imageVector = Icons.Outlined.Check,
                                contentDescription = "Salvo offline",
                                tint = KairoColors.Text,
                                modifier = Modifier.size(18.dp),
                            )
                            else -> Icon(
                                imageVector = Icons.Outlined.Download,
                                contentDescription = "Salvar offline",
                                tint = KairoColors.Text,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }

                    PlayerIconButton(
                        active = isLiked,
                        onClick = { onToggleLike(track) },
                    ) {
                        Icon(
                            imageVector = if (isLiked) Icons.Outlined.Favorite else Icons.Outlined.FavoriteBorder,
                            contentDescription = "Favoritar",
                            tint = if (isLiked) accent else KairoColors.Text,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }

            if (isBackgroundVideo && onReturnToVideo != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 44.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(accent.copy(alpha = 0.16f))
                        .border(1.dp, accent, RoundedCornerShape(10.dp))
                        .clickable { onReturnToVideo() }
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.SmartDisplay,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "VOLTAR PARA O VÍDEO (1º PLANO)",
                        fontFamily = JetBrainsMonoFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp,
                        letterSpacing = 0.5.sp,
                        color = KairoColors.Text,
                    )
                }
            }

            val isLongFormOrPodcast = !isBackgroundVideo &&
                (track.source.equals("podcast", ignoreCase = true) || totalDurationMs >= 15 * 60_000L)
            if (isLongFormOrPodcast || isBackgroundVideo) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ModeDockButton(
                        label = "-15s",
                        active = false,
                        heightDp = 44,
                        onClick = { onSeekRelative(-15_000L) },
                        modifier = Modifier.weight(1f),
                    )
                    ModeDockButton(
                        label = "${audio.playbackSpeed}x",
                        active = audio.playbackSpeed > 1.05f,
                        heightDp = 44,
                        onClick = onCycleSpeed,
                        modifier = Modifier.weight(1f),
                    )
                    ModeDockButton(
                        label = "+30s",
                        active = false,
                        heightDp = 44,
                        onClick = { onSeekRelative(30_000L) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            // Tactile Ruler Scrubber (Teenage Engineering aesthetic)
            TactileRulerScrubber(
                positionMs = audio.positionMs,
                durationMs = totalDurationMs,
                trackDurationSec = track.durationSec,
                trackDurationText = track.durationText,
                progressFlow = progressFlow,
                onSeek = onSeek,
            )

            // Transport Controls (Thumb Zone)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TransportIconButton(
                    toggled = audio.shuffleEnabled,
                    onClick = onToggleShuffle,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Shuffle,
                        contentDescription = "Aleatório",
                        tint = if (audio.shuffleEnabled) accent else KairoColors.Muted,
                        modifier = Modifier.size(20.dp),
                    )
                }

                TransportIconButton(
                    onClick = onPrev,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.SkipPrevious,
                        contentDescription = "Anterior",
                        tint = KairoColors.Text,
                        modifier = Modifier.size(26.dp),
                    )
                }

                // Industrial Squircle Play/Pause (72x72dp, 22dp radius)
                val playBg by animateColorAsState(
                    targetValue = if (audio.isPlaying) KairoColors.Text else accent,
                    animationSpec = tween(220),
                    label = "play_bg",
                )
                val playFg by animateColorAsState(
                    targetValue = if (audio.isPlaying) KairoColors.Bg else onAccent,
                    animationSpec = tween(220),
                    label = "play_fg",
                )
                Box(
                    modifier = Modifier
                        .size(72.dp)
                        .clip(RoundedCornerShape(22.dp))
                        .background(playBg)
                        .clickable(onClick = onTogglePlay),
                    contentAlignment = Alignment.Center,
                ) {
                    if (audio.isBuffering) {
                        CircularProgressIndicator(
                            color = playFg.copy(alpha = 0.45f),
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(54.dp),
                        )
                    }
                    Crossfade(
                        targetState = audio.isPlaying,
                        animationSpec = if (lowPower) snap() else tween(180),
                        label = "play_pause_icon",
                    ) { playing ->
                        Icon(
                            imageVector = if (playing) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                            contentDescription = if (playing) "Pausar" else "Reproduzir",
                            tint = playFg,
                            modifier = Modifier.size(32.dp),
                        )
                    }
                }

                TransportIconButton(
                    onClick = onNext,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.SkipNext,
                        contentDescription = "Próxima",
                        tint = KairoColors.Text,
                        modifier = Modifier.size(26.dp),
                    )
                }

                val repeatActive = audio.repeatMode != AudioRepeatMode.OFF
                TransportIconButton(
                    toggled = repeatActive,
                    onClick = onCycleRepeat,
                ) {
                    Icon(
                        imageVector = if (audio.repeatMode == AudioRepeatMode.ONE) {
                            Icons.Outlined.RepeatOne
                        } else {
                            Icons.Outlined.Repeat
                        },
                        contentDescription = "Repetir",
                        tint = if (repeatActive) accent else KairoColors.Muted,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }

            // Bottom Dock: LETRA · Output Chip · FILA
            Column(modifier = Modifier.fillMaxWidth()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(KairoColors.Line),
                )
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ModeDockButton(
                        label = "LETRA",
                        active = stageMode == MusicStageMode.LYRICS,
                        hasIndicatorDot = audio.lyrics.isNotEmpty() && stageMode != MusicStageMode.LYRICS,
                        onClick = {
                            stageMode = if (stageMode == MusicStageMode.LYRICS) {
                                MusicStageMode.COVER
                            } else {
                                MusicStageMode.LYRICS
                            }
                        },
                        modifier = Modifier.weight(1f),
                    )

                    Row(
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .defaultMinSize(minWidth = 44.dp, minHeight = 44.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { pipelineOpen = true }
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(5.dp)
                                .clip(CircleShape)
                                .background(KairoColors.SavedGreen),
                        )
                        Text(
                            text = outputDeviceLabel,
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 12.sp,
                            color = KairoColors.Muted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    ModeDockButton(
                        label = "FILA",
                        active = stageMode == MusicStageMode.QUEUE,
                        onClick = {
                            stageMode = if (stageMode == MusicStageMode.QUEUE) {
                                MusicStageMode.COVER
                            } else {
                                MusicStageMode.QUEUE
                            }
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
    }

    if (pipelineOpen) {
        AudioPipelineDialog(
            pipeline = audio.pipeline,
            fallbackNote = audio.hifiFallbackNote,
            outputShortLabel = outputDetail.first,
            outputDeviceName = outputDetail.second,
            outputRoute = outputDetail.third,
            accent = accent,
            onDismiss = { pipelineOpen = false },
        )
    }
}

@Composable
private fun AudioPipelineDialog(
    pipeline: AudioPipelineInfo,
    fallbackNote: String?,
    outputShortLabel: String,
    outputDeviceName: String,
    outputRoute: String,
    accent: Color,
    onDismiss: () -> Unit,
) {
    val srKhz = if (pipeline.sampleRateHz > 0) "${"%.1f".format(java.util.Locale.US, pipeline.sampleRateHz / 1000.0)} kHz" else "Auto"
    val resampleNote = when {
        pipeline.sampleRateHz in 1..47_999 -> "$srKhz → 48.0 kHz (AudioTrack resampler)"
        pipeline.sampleRateHz == 48_000 -> "48.0 kHz nativo (sem reamostragem)"
        pipeline.sampleRateHz > 48_000 -> "$srKhz → Mixer Android"
        else -> "Padrão do sistema"
    }
    val resamplerStatus = if (pipeline.sampleRateHz == 48_000) "Nativo (48 kHz)" else "Ativo (AudioTrack)"

    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(KairoColors.Surface)
                .border(1.dp, KairoColors.LineStrong, RoundedCornerShape(14.dp))
                .verticalScroll(rememberScrollState())
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "Audio Pipeline",
                    fontFamily = InterFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 18.sp,
                    color = KairoColors.Text,
                )
                Text(
                    text = "Caminho real do sinal · Media3 ao dispositivo de saída",
                    fontFamily = InterFamily,
                    fontSize = 12.sp,
                    color = KairoColors.Muted,
                )
            }

            PipelineStageCard(
                stage = "Detalhes da faixa",
                accent = accent,
                rows = buildList {
                    add("Fonte" to pipeline.sourceOrigin)
                    add("Formato" to "${pipeline.codec} (${pipeline.containerFormat})")
                    if (pipeline.bitrateKbps > 0) add("Bitrate" to "${pipeline.bitrateKbps} kbps")
                    add("Sample Rate" to srKhz)
                    add("Canais" to if (pipeline.channels == 2) "Stereo (2ch)" else "${pipeline.channels}ch")
                    pipeline.isrc?.takeIf { it.isNotBlank() }?.let { add("ISRC (Deezer)" to it) }
                },
            )
            PipelineStageCard(
                stage = "DECODER",
                accent = accent,
                rows = listOf(
                    "Decoder" to pipeline.decoderName,
                    "PCM" to "AudioTrack ($srKhz)",
                ),
            )
            PipelineStageCard(
                stage = "RESAMPLER / MIXER",
                accent = accent,
                rows = listOf(
                    "Taxa I/O" to resampleNote,
                    "Estado" to resamplerStatus,
                ),
            )
            PipelineStageCard(
                stage = "DSP",
                accent = accent,
                rows = listOf(
                    "Cadeia DSP" to if (pipeline.normalizeActive) "LoudnessEnhancer (+3.5 dB)" else "Bypassed (Flat)",
                ),
            )
            PipelineStageCard(
                stage = "SAÍDA (OUTPUT)",
                accent = KairoColors.SavedGreen,
                rows = listOf(
                    "Dispositivo" to outputDeviceName,
                    "Rota" to "$outputRoute ($outputShortLabel)",
                ),
            )

            if (!fallbackNote.isNullOrBlank()) {
                Text(
                    text = fallbackNote,
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 12.sp,
                    color = LocalKairoAccentText.current,
                )
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 44.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(accent)
                    .clickable(onClick = onDismiss)
                    .padding(vertical = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "FECHAR",
                    fontFamily = JetBrainsMonoFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp,
                    color = LocalKairoOnAccent.current,
                )
            }
        }
    }
}

@Composable
private fun PipelineStageCard(
    stage: String,
    accent: Color,
    rows: List<Pair<String, String>>,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(KairoColors.Bg)
            .border(1.dp, KairoColors.Line, RoundedCornerShape(10.dp))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(accent),
            )
            Text(
                text = stage,
                fontFamily = JetBrainsMonoFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 12.sp,
                color = KairoColors.Muted,
                letterSpacing = 0.8.sp,
            )
        }
        rows.forEach { (k, v) ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Text(
                    text = k,
                    fontFamily = InterFamily,
                    fontSize = 12.sp,
                    color = KairoColors.Muted,
                )
                Text(
                    text = v,
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 12.sp,
                    color = KairoColors.Text,
                    textAlign = TextAlign.End,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun CoverStage(
    track: MusicTrack,
    trackIndex: Int,
    queueSize: Int,
    isPlaying: Boolean,
    isOffline: Boolean,
    onSwipePrev: () -> Unit = {},
    onSwipeNext: () -> Unit = {},
) {
    val accent = LocalKairoAccent.current
    val lowPower = LocalKairoLowPower.current
    val showVinylCanvas = track.artworkUrl.isNullOrBlank()
    var coverSwipeDragX by remember { mutableFloatStateOf(0f) }
    val coverScale = if (lowPower) {
        1f
    } else {
        animateFloatAsState(
            targetValue = if (isPlaying) 1f else 0.94f,
            animationSpec = tween(250),
            label = "cover_scale",
        ).value
    }
    val coverAlpha = if (lowPower) {
        if (isPlaying) 1f else 0.88f
    } else {
        animateFloatAsState(
            targetValue = if (isPlaying) 1f else 0.84f,
            animationSpec = tween(200),
            label = "cover_alpha",
        ).value
    }
    val spinAngle = if (showVinylCanvas && isPlaying && !lowPower) {
        val infiniteTransition = rememberInfiniteTransition(label = "vinyl")
        val anim by infiniteTransition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 16_000, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "vinyl_angle",
        )
        anim
    } else {
        0f
    }
    val eqPhase = if (isPlaying && !lowPower) {
        val infiniteTransition = rememberInfiniteTransition(label = "eq")
        val anim by infiniteTransition.animateFloat(
            initialValue = 0f,
            targetValue = (Math.PI * 2).toFloat(),
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1200, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "eq_phase",
        )
        anim
    } else {
        0f
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(track.id, queueSize) {
                if (queueSize <= 1) return@pointerInput
                detectHorizontalDragGestures(
                    onDragStart = { coverSwipeDragX = 0f },
                    onHorizontalDrag = { _, dragAmount -> coverSwipeDragX += dragAmount },
                    onDragEnd = {
                        if (coverSwipeDragX < -90f) onSwipeNext()
                        else if (coverSwipeDragX > 90f) onSwipePrev()
                        coverSwipeDragX = 0f
                    },
                    onDragCancel = { coverSwipeDragX = 0f },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        val squareSize = min(this.maxWidth, this.maxHeight).coerceAtMost(340.dp)
        Box(
            modifier = Modifier
                .size(squareSize)
                .scale(coverScale)
                .alpha(coverAlpha)
                .clip(RoundedCornerShape(14.dp))
                .background(Color(0xFF09090B))
                .border(1.dp, KairoColors.LineStrong, RoundedCornerShape(14.dp)),
        ) {
            // Real album/track artwork when available; procedural grid + vinyl only when artwork is missing
            if (!showVinylCanvas) {
                AsyncImage(
                    model = track.artworkUrl,
                    contentDescription = track.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
                // Subtle top & bottom gradient scrim so HUD badges remain crisp over bright covers
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                0.0f to Color.Black.copy(alpha = 0.55f),
                                0.25f to Color.Transparent,
                                0.75f to Color.Transparent,
                                1.0f to Color.Black.copy(alpha = 0.65f),
                            ),
                        ),
                )
            } else {
                // Procedural industrial grid + accent glow background (only when no artwork overlays it)
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val step = 18.dp.toPx()
                    val gridColor = Color.White.copy(alpha = 0.03f)
                    var x = step
                    while (x < size.width) {
                        drawLine(gridColor, Offset(x, 0f), Offset(x, size.height), strokeWidth = 1f)
                        x += step
                    }
                    var y = step
                    while (y < size.height) {
                        drawLine(gridColor, Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
                        y += step
                    }
                    drawRect(
                        brush = Brush.radialGradient(
                            colors = listOf(accent.copy(alpha = 0.24f), Color.Transparent),
                            center = Offset(size.width * 0.72f, size.height * 0.30f),
                            radius = size.minDimension * 0.55f,
                        ),
                    )
                }
                // Industrial vinyl emblem when no artwork URL is present
                Canvas(
                    modifier = Modifier
                        .size(120.dp)
                        .align(Alignment.Center),
                ) {
                    val rot = if (isPlaying) spinAngle else 0f
                    rotate(rot) {
                        drawCircle(
                            color = Color.White.copy(alpha = 0.24f),
                            radius = size.minDimension / 2f,
                            style = Stroke(
                                width = 1.2.dp.toPx(),
                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f)),
                            ),
                        )
                        drawCircle(
                            color = Color.White.copy(alpha = 0.14f),
                            radius = 29.dp.toPx(),
                            style = Stroke(width = 1.dp.toPx()),
                        )
                    }
                    drawCircle(
                        color = accent.copy(alpha = 0.30f),
                        radius = 16.dp.toPx(),
                    )
                    drawCircle(
                        color = accent,
                        radius = 8.dp.toPx(),
                    )
                }
            }

            // Top HUD row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val trkLabel = "TRK %02d/%02d".format(
                    (trackIndex + 1).coerceAtLeast(1),
                    queueSize.coerceAtLeast(1),
                )
                Text(
                    text = trkLabel,
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 12.sp,
                    color = KairoColors.Text.copy(alpha = 0.82f),
                )
                Text(
                    text = if (isOffline) "OFFLINE OK" else "STREAMING",
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 12.sp,
                    color = if (isOffline) KairoColors.SavedGreen else KairoColors.Text.copy(alpha = 0.82f),
                )
            }

            // Bottom HUD row (animated 5-bar equalizer)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier.height(14.dp),
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(2.5.dp),
                ) {
                    val offsets = floatArrayOf(0.0f, 1.3f, 2.5f, 3.8f, 5.1f)
                    offsets.forEachIndexed { idx, offset ->
                        val frac = when {
                            isPlaying && !lowPower -> ((sin(eqPhase + offset) + 1f) * 0.5f).coerceIn(0.22f, 1f)
                            isPlaying -> 0.42f + (idx % 3) * 0.18f
                            else -> 0.22f
                        }
                        Box(
                            modifier = Modifier
                                .width(2.5.dp)
                                .height((14f * frac).dp)
                                .clip(RoundedCornerShape(1.dp))
                                .background(accent),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LyricsStage(
    lyrics: List<LyricLine>,
    isLoading: Boolean,
    positionMs: Long,
    progressFlow: StateFlow<PlaybackProgress>? = null,
    onSeekToLine: (Long) -> Unit,
) {
    val accent = LocalKairoAccent.current
    val listState = rememberLazyListState()
    val livePositionMs = if (progressFlow != null) progressFlow.collectAsState().value.positionMs else positionMs
    val activeIdx = remember(lyrics, livePositionMs) {
        LrcParser.activeLineIndex(lyrics, livePositionMs)
    }

    LaunchedEffect(activeIdx) {
        if (activeIdx >= 0 && activeIdx < lyrics.size) {
            listState.animateScrollToItem((activeIdx - 2).coerceAtLeast(0))
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(14.dp))
            .background(KairoColors.Surface)
            .border(1.dp, KairoColors.Line, RoundedCornerShape(14.dp))
            .padding(16.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "LETRA SINCRONIZADA",
                fontFamily = JetBrainsMonoFamily,
                fontSize = 12.sp,
                letterSpacing = 0.8.sp,
                color = KairoColors.Muted,
            )
            Text(
                text = if ((lyrics.firstOrNull()?.timeMs ?: -1L) >= 0L) "TOQUE PARA PULAR" else "LRCLIB",
                fontFamily = JetBrainsMonoFamily,
                fontSize = 12.sp,
                color = KairoColors.Muted,
            )
        }
        Spacer(modifier = Modifier.height(12.dp))

        when {
            isLoading -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = accent, strokeWidth = 2.dp, modifier = Modifier.size(24.dp))
                }
            }
            lyrics.isEmpty() -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = "Letra sincronizada não disponível para esta faixa.",
                        fontFamily = InterFamily,
                        fontSize = 13.sp,
                        color = KairoColors.Muted,
                    )
                }
            }
            else -> {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    itemsIndexed(
                        items = lyrics,
                        key = { idx, line -> "${idx}_${line.timeMs}" },
                        contentType = { _, _ -> "lyric_line" },
                    ) { idx, line ->
                        val isActive = idx == activeIdx
                        val isPast = activeIdx >= 0 && idx < activeIdx
                        val textColor = when {
                            isActive -> KairoColors.Text
                            isPast -> KairoColors.LyricsPast
                            else -> KairoColors.Muted
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .offset(x = if (isActive) 4.dp else 0.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .clickable(enabled = line.timeMs >= 0L) {
                                    if (line.timeMs >= 0L) onSeekToLine(line.timeMs)
                                }
                                .padding(vertical = 4.dp, horizontal = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (isActive) {
                                Box(
                                    modifier = Modifier
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(accent),
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                            }
                            Text(
                                text = line.text,
                                fontFamily = InterFamily,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 17.sp,
                                lineHeight = 24.sp,
                                color = textColor,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun QueueStage(
    queue: List<MusicTrack>,
    currentIndex: Int,
    downloadedTrackIds: Set<String>,
    onSelectIndex: (Int) -> Unit,
    onRemoveIndex: (Int) -> Unit = {},
    onSaveQueueAsPlaylist: () -> Unit = {},
) {
    val accent = LocalKairoAccent.current
    val accentText = LocalKairoAccentText.current
    var savedFeedback by remember(queue.size) { mutableStateOf(false) }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(14.dp))
            .background(KairoColors.Surface)
            .border(1.dp, KairoColors.Line, RoundedCornerShape(14.dp))
            .padding(16.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "A SEGUIR NA FILA · ${queue.size}",
                fontFamily = JetBrainsMonoFamily,
                fontSize = 12.sp,
                letterSpacing = 0.8.sp,
                color = KairoColors.Muted,
            )
            if (queue.isNotEmpty()) {
                Box(
                    modifier = Modifier
                        .defaultMinSize(minWidth = 44.dp, minHeight = 44.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable {
                            if (!savedFeedback) {
                                savedFeedback = true
                                onSaveQueueAsPlaylist()
                            }
                        }
                        .padding(horizontal = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = if (savedFeedback) "PLAYLIST SALVA ✓" else "+ SALVAR FILA",
                        fontFamily = JetBrainsMonoFamily,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 12.sp,
                        color = if (savedFeedback) KairoColors.SavedGreen else accentText,
                    )
                }
            }
        }
        Spacer(modifier = Modifier.height(10.dp))

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            itemsIndexed(
                items = queue,
                key = { idx, t -> "${t.id}_$idx" },
                contentType = { _, _ -> "queue_track" },
            ) { idx, item ->
                val isCurrent = idx == currentIndex
                val isOffline = downloadedTrackIds.contains(item.id)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (isCurrent) accent.copy(alpha = 0.16f) else Color.Transparent)
                        .border(
                            1.dp,
                            if (isCurrent) accent else Color.Transparent,
                            RoundedCornerShape(10.dp),
                        )
                        .clickable { onSelectIndex(idx) }
                        .padding(horizontal = 10.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = item.title,
                            fontFamily = InterFamily,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp,
                            color = KairoColors.Text,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = if (isOffline) "${item.artist} · Offline" else item.artist,
                            fontFamily = InterFamily,
                            fontSize = 12.sp,
                            color = KairoColors.Muted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = item.durationText.ifBlank { "--:--" },
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 12.sp,
                            color = KairoColors.Muted,
                        )
                        if (queue.size > 1) {
                            Box(
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { onRemoveIndex(idx) },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Close,
                                    contentDescription = "Remover da fila",
                                    tint = KairoColors.Muted,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TactileRulerScrubber(
    positionMs: Long,
    durationMs: Long,
    trackDurationSec: Long = 0L,
    trackDurationText: String = "",
    progressFlow: StateFlow<PlaybackProgress>? = null,
    onSeek: (Long) -> Unit,
) {
    val accent = LocalKairoAccent.current
    val haptics = LocalHapticFeedback.current
    var isDragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }

    val liveProgress = if (progressFlow != null) progressFlow.collectAsState().value else null
    val activePositionMs = liveProgress?.positionMs ?: positionMs
    val rawDurationMs = liveProgress?.durationMs?.takeIf { it > 0L } ?: durationMs
    val activeDurationMs = remember(rawDurationMs, trackDurationSec, trackDurationText) {
        when {
            rawDurationMs > 0L -> rawDurationMs
            trackDurationSec > 0L -> trackDurationSec * 1000L
            else -> parseDurationTextMs(trackDurationText)
        }
    }

    val safeDuration = activeDurationMs.coerceAtLeast(1L)
    val liveFraction = (activePositionMs.toFloat() / safeDuration.toFloat()).coerceIn(0f, 1f)
    val displayedFraction = if (isDragging) dragFraction else liveFraction
    val displayedPosMs = if (isDragging) (dragFraction * safeDuration).toLong() else activePositionMs

    Column(modifier = Modifier.fillMaxWidth()) {
        val posText = YouTubeParser.formatDuration(displayedPosMs / 1000L).ifEmpty { "00:00" }
        val durText = if (activeDurationMs > 0L) {
            YouTubeParser.formatDuration(activeDurationMs / 1000L).ifEmpty { "00:00" }
        } else {
            "desconhecido"
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(44.dp)
                .semantics {
                    contentDescription = "Progresso da faixa"
                    stateDescription = "$posText de $durText"
                    progressBarRangeInfo = ProgressBarRangeInfo(displayedFraction, 0f..1f)
                    if (activeDurationMs > 0L) {
                        setProgress { target ->
                            val clamped = target.coerceIn(0f, 1f)
                            onSeek((clamped * safeDuration).toLong())
                            true
                        }
                    }
                }
                .pointerInput(activeDurationMs) {
                    detectTapGestures { offset ->
                        val frac = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onSeek((frac * safeDuration).toLong())
                    }
                }
                .pointerInput(activeDurationMs) {
                    detectHorizontalDragGestures(
                        onDragStart = { offset ->
                            isDragging = true
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            dragFraction = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                        },
                        onHorizontalDrag = { change, _ ->
                            dragFraction = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                        },
                        onDragEnd = {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onSeek((dragFraction * safeDuration).toLong())
                            isDragging = false
                        },
                        onDragCancel = {
                            isDragging = false
                        },
                    )
                },
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val centerY = size.height / 2f
                // Ruler ticks (Teenage Engineering style)
                val tickStep = 9.dp.toPx()
                val tickTop = 14.dp.toPx()
                val tickBottom = size.height - 14.dp.toPx()
                var x = 0f
                while (x <= size.width) {
                    drawLine(
                        color = KairoColors.LineStrong.copy(alpha = 0.7f),
                        start = Offset(x, tickTop),
                        end = Offset(x, tickBottom),
                        strokeWidth = 1.dp.toPx(),
                    )
                    x += tickStep
                }

                // Background rail
                val trackH = 4.dp.toPx()
                drawRoundRect(
                    color = KairoColors.Line,
                    topLeft = Offset(0f, centerY - trackH / 2f),
                    size = Size(size.width, trackH),
                    cornerRadius = CornerRadius(2.dp.toPx()),
                )

                // Accent fill
                val fillW = (size.width * displayedFraction).coerceIn(0f, size.width)
                drawRoundRect(
                    color = accent,
                    topLeft = Offset(0f, centerY - trackH / 2f),
                    size = Size(fillW, trackH),
                    cornerRadius = CornerRadius(2.dp.toPx()),
                )

                // Tactile vertical needle (4x18dp white)
                val needleW = 4.dp.toPx()
                val needleH = 18.dp.toPx()
                val needleX = (fillW - needleW / 2f).coerceIn(0f, size.width - needleW)
                drawRoundRect(
                    color = KairoColors.Text,
                    topLeft = Offset(needleX, centerY - needleH / 2f),
                    size = Size(needleW, needleH),
                    cornerRadius = CornerRadius(2.dp.toPx()),
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = YouTubeParser.formatDuration(displayedPosMs / 1000L).ifEmpty { "00:00" },
                fontFamily = JetBrainsMonoFamily,
                fontSize = 12.sp,
                color = KairoColors.Muted,
            )
            Text(
                text = if (activeDurationMs > 0L) {
                    YouTubeParser.formatDuration(activeDurationMs / 1000L).ifEmpty { "00:00" }
                } else {
                    "--:--"
                },
                fontFamily = JetBrainsMonoFamily,
                fontSize = 12.sp,
                color = KairoColors.Muted,
            )
        }
    }
}

@Composable
private fun PlayerIconButton(
    active: Boolean = false,
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    val accent = LocalKairoAccent.current
    Box(
        modifier = Modifier
            .size(44.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (active) accent.copy(alpha = 0.16f) else KairoColors.Surface)
            .border(1.dp, if (active) accent else KairoColors.Line, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}

@Composable
private fun TransportIconButton(
    toggled: Boolean = false,
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    val accent = LocalKairoAccent.current
    Box(
        modifier = Modifier
            .size(48.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(if (toggled) accent.copy(alpha = 0.16f) else Color.Transparent)
            .border(
                1.dp,
                if (toggled) accent.copy(alpha = 0.45f) else Color.Transparent,
                RoundedCornerShape(14.dp),
            )
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}

@Composable
private fun ModeDockButton(
    label: String,
    active: Boolean,
    hasIndicatorDot: Boolean = false,
    heightDp: Int = 44,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .defaultMinSize(minHeight = heightDp.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (active) KairoColors.Text else KairoColors.Surface)
            .border(1.dp, if (active) KairoColors.Text else KairoColors.Line, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            if (hasIndicatorDot) {
                Box(
                    modifier = Modifier
                        .size(5.dp)
                        .clip(CircleShape)
                        .background(KairoColors.SavedGreen),
                )
            }
            Text(
                text = label,
                fontFamily = JetBrainsMonoFamily,
                fontWeight = FontWeight.SemiBold,
                fontSize = 12.sp,
                letterSpacing = 0.6.sp,
                color = if (active) KairoColors.Bg else KairoColors.Muted,
            )
        }
    }
}

private fun detectAudioOutputDetail(context: Context): Triple<String, String, String> {
    return runCatching {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return Triple("ALTO-FALANTE", "Alto-falante", "Device Speaker")
        val outputs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        val usb = outputs.firstOrNull {
            it.type == AudioDeviceInfo.TYPE_USB_HEADSET || it.type == AudioDeviceInfo.TYPE_USB_DEVICE
        }
        if (usb != null) {
            val devName = usb.productName?.toString()?.trim()?.takeIf { it.isNotEmpty() } ?: "USB Audio DAC"
            return Triple("USB-C DAC", devName, "USB Class Audio")
        }
        val bt = outputs.firstOrNull {
            it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO
        }
        if (bt != null) {
            val devName = bt.productName?.toString()?.trim()?.takeIf { it.isNotEmpty() } ?: "Dispositivo Bluetooth"
            return Triple("BT · AUDIO", devName, "Bluetooth A2DP")
        }
        val wired = outputs.firstOrNull {
            it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET || it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES
        }
        if (wired != null) {
            val devName = wired.productName?.toString()?.trim()?.takeIf { it.isNotEmpty() } ?: "Fone com fio"
            return Triple("FONE · P2", devName, "Wired Audio")
        }
        Triple("ALTO-FALANTE", "Alto-falante interno", "Device Speaker")
    }.getOrDefault(Triple("ALTO-FALANTE", "Alto-falante interno", "Device Speaker"))
}

private fun parseDurationTextMs(text: String): Long {
    val parts = text.trim().split(":").mapNotNull { it.toLongOrNull() }
    return when (parts.size) {
        2 -> (parts[0] * 60L + parts[1]) * 1000L
        3 -> (parts[0] * 3600L + parts[1] * 60L + parts[2]) * 1000L
        else -> 0L
    }
}
