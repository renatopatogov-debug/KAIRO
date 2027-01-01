@file:kotlin.OptIn(ExperimentalLayoutApi::class)

package com.kairo.app.ui.overlays

import android.os.SystemClock
import com.kairo.app.ui.theme.KairoMotion
import android.app.Activity
import android.content.Intent
import android.content.pm.ActivityInfo
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import android.view.ViewGroup
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Cast
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Forward10
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PictureInPictureAlt
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Replay10
import androidx.compose.material.icons.outlined.ScreenRotation
import androidx.compose.material.icons.outlined.SkipNext
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import com.kairo.app.KairoApplication
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.ui.PlayerView
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import com.kairo.app.core.AudioSessionState
import com.kairo.app.core.KairoHttpClient
import com.kairo.app.core.KairoYoutubeDataSource
import com.kairo.app.model.AnimeEpisode
import com.kairo.app.model.CineEpisode
import com.kairo.app.model.ContinueMediaType
import com.kairo.app.model.MangaChapter
import com.kairo.app.model.MangaReadingMode
import com.kairo.app.model.VideoStreamCandidate
import com.kairo.app.providers.YouTubeParser
import com.kairo.app.ui.MangaReaderSession
import com.kairo.app.ui.VideoPlayerSession
import com.kairo.app.ui.components.EmptyBox
import com.kairo.app.ui.components.KairoBadge
import com.kairo.app.ui.components.KairoSectionHeader
import com.kairo.app.ui.theme.InterFamily
import com.kairo.app.ui.theme.JetBrainsMonoFamily
import com.kairo.app.ui.theme.KairoColors
import com.kairo.app.ui.theme.LocalKairoAccent
import com.kairo.app.ui.theme.LocalKairoAccentText
import com.kairo.app.ui.theme.LocalKairoLowPower
import com.kairo.app.ui.theme.LocalKairoOnAccent
import com.kairo.app.ui.views.KairoActionChip
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import java.io.File

@OptIn(UnstableApi::class)
@Composable
fun VideoPlayerOverlay(
    session: VideoPlayerSession,
    httpClient: KairoHttpClient,
    isInPipMode: Boolean = false,
    externalAudioPlaying: Boolean = false,
    autoSkipIntro: Boolean = false,
    showCastButton: Boolean = false,
    onToggleMinimize: ((Boolean) -> Unit)? = null,
    onAcquireAudioFocus: (() -> Unit)? = null,
    onEnterPip: (() -> Unit)? = null,
    onMoveToBackground: ((positionMs: Long, durationMs: Long) -> Unit)? = null,
    onSelectStream: (Int) -> Unit,
    onRequestFailover: () -> Unit = {},
    onSaveProgress: (positionMs: Long, durationMs: Long, session: VideoPlayerSession) -> Unit,
    /** Sessão atual do ViewModel: avisa o fechamento mesmo com a interface parada (PiP dispensado). */
    sessionState: StateFlow<VideoPlayerSession?>? = null,
    onPlayNextEpisode: (AnimeEpisode) -> Unit,
    onPlayNextCineEpisode: (CineEpisode) -> Unit = {},
    onVerifiedStream: (VideoStreamCandidate) -> Unit = {},
    onClose: () -> Unit,
) {
    var verifyDialogUrl by remember { mutableStateOf<String?>(null) }
    var castDialogOpen by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val activity = context as? Activity
    val accent = LocalKairoAccent.current
    val onAccent = LocalKairoOnAccent.current
    val lowPower = LocalKairoLowPower.current
    val animeCache = remember(context) {
        (context.applicationContext as? KairoApplication)?.offlineManager?.getAnimeSimpleCache()
    }

    val isMiniInApp = session.isMinimized && !isInPipMode
    var hudVisible by remember { mutableStateOf(true) }
    var lastTapAt by remember { mutableStateOf(0L) }
    var hudBeforeTap by remember { mutableStateOf(true) }
    var episodeDrawerOpen by remember { mutableStateOf(false) }
    var isLandscape by remember { mutableStateOf(false) }
    var speedIdx by remember { mutableIntStateOf(0) }
    val speeds = listOf(1.0f, 1.25f, 1.5f, 2.0f)

    var isPlaying by remember { mutableStateOf(false) }
    var isBuffering by remember { mutableStateOf(true) }

    var positionMs by remember { mutableLongStateOf(session.initialPositionMs) }
    var pendingResumeMs by remember { mutableLongStateOf(session.initialPositionMs) }
    var durationMs by remember { mutableLongStateOf(0L) }
    var playerError by remember { mutableStateOf<String?>(null) }
    var lastAutoSkippedSegment by remember(session.animeEpisode?.id) { mutableStateOf<String?>(null) }

    var miniOffsetX by remember { mutableFloatStateOf(-1f) }
    var miniOffsetY by remember { mutableFloatStateOf(-1f) }
    var isDraggingMini by remember { mutableStateOf(false) }
    var seekFeedbackLabel by remember { mutableStateOf<String?>(null) }
    var seekFeedbackRight by remember { mutableStateOf(false) }
    var seekFeedbackSeq by remember { mutableIntStateOf(0) }

    LaunchedEffect(seekFeedbackSeq) {
        if (seekFeedbackSeq > 0) {
            delay(650L)
            seekFeedbackLabel = null
        }
    }

    val currentSession by rememberUpdatedState(session)
    val currentOnSelectStream by rememberUpdatedState(onSelectStream)
    val currentOnRequestFailover by rememberUpdatedState(onRequestFailover)
    val currentOnToggleMinimize by rememberUpdatedState(onToggleMinimize)
    val currentOnAcquireAudioFocus by rememberUpdatedState(onAcquireAudioFocus)
    val currentExternalAudioPlaying by rememberUpdatedState(externalAudioPlaying)
    val activeCandidate = session.streams.getOrNull(session.selectedStreamIdx)

    val exoPlayer = remember {
        ExoPlayer.Builder(context)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                    .build(),
                true,
            )
            // Fone desconectado ou Bluetooth desligado: pausa em vez de sair no alto-falante.
            .setHandleAudioBecomingNoisy(true)
            .build()
    }

    // Saiu do app ou apagou a tela: pausa. A janelinha visível não passa por ON_STOP, só a tela apagada.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, exoPlayer) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) exoPlayer.pause()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // O vídeo é desenhado numa superfície própria (sem PlayerView), então nada impedia o Android
    // de apagar a tela no meio do filme. Mantém acesa só enquanto toca (ou carrega para tocar);
    // pausado, a tela volta a apagar no tempo normal do aparelho.
    val hostView = LocalView.current
    val keepAwake = isPlaying || (isBuffering && exoPlayer.playWhenReady)
    DisposableEffect(hostView, keepAwake) {
        hostView.keepScreenOn = keepAwake
        onDispose { hostView.keepScreenOn = false }
    }

    // Sessão cuja mídia está carregada no player. Ao fechar ou trocar de episódio a sessão da tela já
    // é outra (ou nenhuma), então o progresso precisa ser gravado em nome desta.
    var loadedSession by remember { mutableStateOf<VideoPlayerSession?>(null) }
    val currentOnSaveProgress by rememberUpdatedState(onSaveProgress)
    val saveProgress: () -> Unit = save@{
        val loaded = loadedSession ?: return@save
        val latest = currentSession
        val sameMedia = latest.animeEpisode?.id == loaded.animeEpisode?.id &&
            latest.cineEpisode?.id == loaded.cineEpisode?.id &&
            latest.ytVideo?.videoId == loaded.ytVideo?.videoId
        val duration = exoPlayer.duration
        // Sem duração (ainda carregando) gravar apagaria o ponto salvo com zero.
        if (duration > 0L) {
            currentOnSaveProgress(exoPlayer.currentPosition.coerceAtLeast(0L), duration, if (sameMedia) latest else loaded)
        }
    }

    // O Compose não recompõe com a Activity parada, então o onDispose só viria ao voltar ao app e o
    // áudio continuaria tocando depois de dispensar a janela flutuante.
    LaunchedEffect(exoPlayer, sessionState) {
        val flow = sessionState ?: return@LaunchedEffect
        flow.first { it == null }
        saveProgress()
        exoPlayer.pause()
    }

    // Lifecycle cleanup on true exit only (stays alive across fullscreen <-> in-app PiP transitions)
    DisposableEffect(Unit) {
        val window = activity?.window
        val insets = window?.let { WindowCompat.getInsetsController(it, it.decorView) }
        onDispose {
            saveProgress()
            exoPlayer.release()
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            insets?.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    DisposableEffect(isMiniInApp, isInPipMode) {
        val window = activity?.window
        val insets = window?.let { WindowCompat.getInsetsController(it, it.decorView) }
        if (isMiniInApp) {
            insets?.show(WindowInsetsCompat.Type.systemBars())
        } else {
            insets?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            insets?.hide(WindowInsetsCompat.Type.systemBars())
        }
        onDispose { }
    }

    LaunchedEffect(isLandscape, isMiniInApp) {
        activity?.requestedOrientation = when {
            isMiniInApp -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            isLandscape -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            else -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    LaunchedEffect(externalAudioPlaying) {
        if (externalAudioPlaying && exoPlayer.isPlaying) {
            exoPlayer.pause()
        }
    }

    // Reset player when switching to a different episode/video
    LaunchedEffect(session.animeEpisode?.id, session.cineEpisode?.id, session.ytVideo?.videoId) {
        saveProgress()
        castDialogOpen = false
        loadedSession = null
        exoPlayer.stop()
        exoPlayer.clearMediaItems()
        positionMs = session.initialPositionMs
        pendingResumeMs = session.initialPositionMs
        durationMs = 0L
        playerError = null
    }

    LaunchedEffect(isInPipMode, isMiniInApp) {
        if (isInPipMode || isMiniInApp) {
            castDialogOpen = false
        }
    }

    // Load active stream candidate into ExoPlayer
    LaunchedEffect(activeCandidate?.url, activeCandidate?.audioUrl, activeCandidate?.subtitleVttText) {
        val cand = activeCandidate ?: return@LaunchedEffect
        playerError = null
        isBuffering = true

        // YouTube MUST use directOkHttp + KairoYoutubeDataSource (chunked range + client UA); Anime uses okHttp + offline SimpleCache
        val dataSourceFactory: androidx.media3.datasource.DataSource.Factory =
            if (session.mediaType == ContinueMediaType.YOUTUBE || isYouTubeMediaUrl(cand.url)) {
                // Inclui a reserva do Cine que toca um filme publicado no YouTube.
                KairoYoutubeDataSource.Factory(httpClient.directOkHttp, cand.headers)
            } else {
                val httpFactory = OkHttpDataSource.Factory(httpClient.okHttp).apply {
                    if (cand.headers.isNotEmpty()) setDefaultRequestProperties(cand.headers)
                }
                if ((session.mediaType == ContinueMediaType.ANIME || session.mediaType == ContinueMediaType.CINE) && animeCache != null) {
                    CacheDataSource.Factory()
                        .setCache(animeCache)
                        .setUpstreamDataSourceFactory(httpFactory)
                        .setCacheWriteDataSinkFactory(null)
                } else {
                    httpFactory
                }
            }
        val mediaSourceFactory = DefaultMediaSourceFactory(dataSourceFactory)

        val subConfigs = cand.subtitleVttText?.let { vtt ->
            runCatching {
                val subFile = File(context.cacheDir, "kairo_active_sub.vtt")
                subFile.writeText(vtt, Charsets.UTF_8)
                listOf(
                    MediaItem.SubtitleConfiguration.Builder(Uri.fromFile(subFile))
                        .setMimeType(MimeTypes.TEXT_VTT)
                        .setLanguage("pt")
                        .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                        .build(),
                )
            }.getOrDefault(emptyList())
        } ?: emptyList()

        val videoItem = MediaItem.Builder()
            .setUri(cand.url)
            .apply {
                if (cand.isHls) setMimeType(MimeTypes.APPLICATION_M3U8)
                if (!cand.cacheKey.isNullOrBlank()) setCustomCacheKey(cand.cacheKey)
                if (subConfigs.isNotEmpty()) setSubtitleConfigurations(subConfigs)
            }
            .build()

        // Trocar de qualidade/servidor continua de onde está, mesmo que o usuário tenha voltado o vídeo.
        val startPosMs = pendingResumeMs.coerceAtLeast(0L)
        if (!cand.audioUrl.isNullOrBlank()) {
            val videoSource = mediaSourceFactory.createMediaSource(videoItem)
            val audioSource = mediaSourceFactory.createMediaSource(MediaItem.fromUri(cand.audioUrl))
            exoPlayer.setMediaSource(MergingMediaSource(videoSource, audioSource), startPosMs)
        } else {
            exoPlayer.setMediaSource(mediaSourceFactory.createMediaSource(videoItem), startPosMs)
        }

        exoPlayer.prepare()
        // O vídeo pode terminar de resolver já com o app fora da tela; aí não começa sozinho.
        exoPlayer.playWhenReady = lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        loadedSession = session
    }

    DisposableEffect(exoPlayer) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                isBuffering = playbackState == Player.STATE_BUFFERING
                if (playbackState == Player.STATE_READY) {
                    durationMs = exoPlayer.duration.coerceAtLeast(0L)
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                val latest = currentSession
                // Auto failover to next stream if available, or lazily fetch failover streams for Anime/Cine
                if (latest.selectedStreamIdx + 1 < latest.streams.size) {
                    currentOnSelectStream(latest.selectedStreamIdx + 1)
                } else if ((latest.mediaType == ContinueMediaType.ANIME || latest.mediaType == ContinueMediaType.CINE) && !latest.failoverAttempted) {
                    currentOnRequestFailover()
                } else {
                    playerError = "Falha na reprodução (${error.errorCodeName})"
                }
            }
        }
        exoPlayer.addListener(listener)
        onDispose { exoPlayer.removeListener(listener) }
    }

    // Ticker for progress bar, AniSkip check & periodic save
    LaunchedEffect(exoPlayer) {
        var tickCount = 0
        var wasPlaying = exoPlayer.isPlaying
        while (isActive) {
            val curPos = exoPlayer.currentPosition.coerceAtLeast(0L)
            positionMs = curPos
            if (curPos > 1_000L) {
                pendingResumeMs = curPos
            }
            durationMs = exoPlayer.duration.coerceAtLeast(0L)
            tickCount++
            // Salvar mexe na biblioteca, o que redesenha a tela principal atrás do player: a cada
            // 15 s basta, e na hora em que o vídeo é pausado (fechar também salva, no onDispose).
            val playingNow = exoPlayer.isPlaying
            val justPaused = wasPlaying && !playingNow
            wasPlaying = playingNow
            if (durationMs > 0L && (tickCount % 30 == 0 || justPaused)) {
                saveProgress()
            }
            delay(500)
        }
    }

    // derivedStateOf: a posição muda a cada 500 ms, mas o player só se redesenha quando o botão
    // de pular aparece ou some (antes a tela inteira se refazia duas vezes por segundo).
    val currentSkipTimes by rememberUpdatedState(session.skipTimes)
    val activeSkip by remember {
        derivedStateOf {
            val posSec = positionMs / 1000.0
            val skips = currentSkipTimes ?: return@derivedStateOf null
            when {
            skips.op != null && posSec in skips.op.startTimeSec..skips.op.endTimeSec ->
                "PULAR ABERTURA →" to (skips.op.endTimeSec * 1000L).toLong()
            skips.ed != null && posSec in skips.ed.startTimeSec..skips.ed.endTimeSec ->
                "PULAR ENCERRAMENTO →" to (skips.ed.endTimeSec * 1000L).toLong()
                else -> null
            }
        }
    }

    LaunchedEffect(autoSkipIntro, activeSkip?.first, isInPipMode) {
        val skip = activeSkip
        if (autoSkipIntro && !isInPipMode && skip != null && lastAutoSkippedSegment != skip.first) {
            lastAutoSkippedSegment = skip.first
            exoPlayer.seekTo(skip.second)
        }
    }

    val nextEpisode = remember(session.animeEpisode?.id, session.animeEpisodesList) {
        val curEp = session.animeEpisode ?: return@remember null
        val idx = session.animeEpisodesList.indexOfFirst { it.id == curEp.id }
        if (idx < 0) null else session.animeEpisodesList.getOrNull(idx + 1)
    }

    val nextCineEpisode = remember(session.cineEpisode?.id, session.cineEpisodesList) {
        val curEp = session.cineEpisode ?: return@remember null
        val idx = session.cineEpisodesList.indexOfFirst { it.id == curEp.id }
        if (idx < 0) null else session.cineEpisodesList.getOrNull(idx + 1)
    }

    val err = session.error ?: playerError

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val miniWidthDp = 212.dp
        val miniHeightDp = 119.dp
        val miniWPx = with(density) { miniWidthDp.toPx() }
        val miniHPx = with(density) { miniHeightDp.toPx() }
        val marginPx = with(density) { 12.dp.toPx() }
        val topMarginPx = with(density) { 56.dp.toPx() }
        val bottomMarginPx = with(density) { 142.dp.toPx() }
        val minX = marginPx
        val maxX = (constraints.maxWidth.toFloat() - miniWPx - marginPx).coerceAtLeast(minX)
        val minY = topMarginPx
        val maxY = (constraints.maxHeight.toFloat() - miniHPx - bottomMarginPx).coerceAtLeast(minY)
        val resolvedXTarget = (if (miniOffsetX < 0f) maxX else miniOffsetX).coerceIn(minX, maxX)
        val resolvedYTarget = (if (miniOffsetY < 0f) maxY else miniOffsetY).coerceIn(minY, maxY)
        val animX by animateFloatAsState(
            targetValue = resolvedXTarget,
            animationSpec = if (lowPower || isDraggingMini) snap() else spring(
                dampingRatio = Spring.DampingRatioNoBouncy,
                stiffness = Spring.StiffnessMediumLow,
            ),
            label = "mini_video_x",
        )
        val animY by animateFloatAsState(
            targetValue = resolvedYTarget,
            animationSpec = if (lowPower || isDraggingMini) snap() else spring(
                dampingRatio = Spring.DampingRatioNoBouncy,
                stiffness = Spring.StiffnessMediumLow,
            ),
            label = "mini_video_y",
        )

        val surfaceModifier = if (isMiniInApp) {
            Modifier
                .offset { IntOffset(animX.roundToInt(), animY.roundToInt()) }
                .width(miniWidthDp)
                .height(miniHeightDp)
                .shadow(14.dp, RoundedCornerShape(14.dp))
                .clip(RoundedCornerShape(14.dp))
                .background(Color.Black)
                .border(1.dp, accent.copy(alpha = 0.75f), RoundedCornerShape(14.dp))
                .pointerInput(minX, maxX, minY, maxY) {
                    detectDragGestures(
                        onDragStart = { isDraggingMini = true },
                        onDragEnd = {
                            isDraggingMini = false
                            val curX = (if (miniOffsetX < 0f) maxX else miniOffsetX).coerceIn(minX, maxX)
                            val midX = (minX + maxX) / 2f
                            miniOffsetX = if (curX < midX) minX else maxX
                        },
                        onDragCancel = { isDraggingMini = false },
                        onDrag = { change, dragAmount ->
                            change.consume()
                            val curX = if (miniOffsetX < 0f) maxX else miniOffsetX
                            val curY = if (miniOffsetY < 0f) maxY else miniOffsetY
                            miniOffsetX = (curX + dragAmount.x).coerceIn(minX, maxX)
                            miniOffsetY = (curY + dragAmount.y).coerceIn(minY, maxY)
                        },
                    )
                }
                .clickable { currentOnToggleMinimize?.invoke(false) }
        } else {
            Modifier
                .fillMaxSize()
                .background(KairoColors.Bg)
                .pointerInput(Unit) {
                    // Sem onDoubleTap: ele faria todo toque simples esperar ~300 ms. O toque responde na
                    // hora e, se vier o segundo, desfaz a troca dos controles e avança/volta 10 s.
                    detectTapGestures(
                        onTap = { offset ->
                            val now = SystemClock.uptimeMillis()
                            if (now - lastTapAt > viewConfiguration.doubleTapTimeoutMillis) {
                                lastTapAt = now
                                hudBeforeTap = hudVisible
                                hudVisible = !hudVisible
                                return@detectTapGestures
                            }
                            lastTapAt = 0L
                            hudVisible = hudBeforeTap
                            val isRight = offset.x > size.width / 2f
                            val delta = if (isRight) 10_000L else -10_000L
                            exoPlayer.seekTo((exoPlayer.currentPosition + delta).coerceAtLeast(0L))
                            seekFeedbackRight = isRight
                            seekFeedbackLabel = if (isRight) "+10s" else "-10s"
                            seekFeedbackSeq += 1
                        },
                    )
                }
        }

        // Video Surface (morphs cleanly between Fullscreen, System PiP & Draggable In-App Mini)
        Box(
            modifier = surfaceModifier,
            contentAlignment = Alignment.Center,
        ) {
            AndroidView(
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        useController = false
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT,
                        )
                        player = exoPlayer
                    }
                },
                modifier = if (isMiniInApp || isLandscape || isInPipMode) {
                    Modifier.fillMaxSize()
                } else {
                    Modifier.fillMaxWidth().aspectRatio(16f / 9f)
                },
            )

            if (err == null && (session.isLoading || isBuffering)) {
                CircularProgressIndicator(
                    color = accent,
                    modifier = if (isMiniInApp) Modifier.size(22.dp) else Modifier,
                    strokeWidth = if (isMiniInApp) 2.dp else 3.dp,
                )
            }

            if (isMiniInApp) {
                Row(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Top,
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clickable {
                                if (exoPlayer.isPlaying) {
                                    exoPlayer.pause()
                                } else {
                                    if (currentExternalAudioPlaying) currentOnAcquireAudioFocus?.invoke()
                                    exoPlayer.play()
                                }
                            }
                            .padding(6.dp),
                        contentAlignment = Alignment.TopStart,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(KairoColors.Bg.copy(alpha = 0.78f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = if (isPlaying) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                                contentDescription = if (isPlaying) "Pausar" else "Reproduzir",
                                tint = KairoColors.Text,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clickable { onClose() }
                            .padding(6.dp),
                        contentAlignment = Alignment.TopEnd,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(KairoColors.Bg.copy(alpha = 0.78f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Close,
                                contentDescription = "Fechar mini-player",
                                tint = KairoColors.Text,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }

                MiniProgressLine(
                    position = { positionMs },
                    duration = { durationMs },
                    color = accent,
                    modifier = Modifier.align(Alignment.BottomStart),
                )
            }
        }

        // Error or message overlay (fullscreen/system PiP only)
        if (!isMiniInApp && err != null) {
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                EmptyBox(err)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (session.streams.isNotEmpty()) {
                        KairoActionChip("TENTAR NOVAMENTE") {
                            onSelectStream(session.selectedStreamIdx.coerceIn(0, session.streams.lastIndex))
                        }
                    }
                    if (session.streams.size > 1) {
                        val nextIdx = (session.selectedStreamIdx + 1) % session.streams.size
                        val nextLabel = session.streams.getOrNull(nextIdx)?.label ?: "outra"
                        KairoActionChip("TROCAR FONTE ($nextLabel)", accentActive = true) {
                            onSelectStream(nextIdx)
                        }
                    }
                    session.verifyPageUrl?.let { url ->
                        KairoActionChip("ABRIR COM VERIFICAÇÃO", accentActive = true) { verifyDialogUrl = url }
                    }
                    KairoActionChip("FECHAR", onClick = onClose)
                }
            }
        }

        verifyDialogUrl?.let { url ->
            VerifiedPlayerDialog(
                pageUrl = url,
                referer = "https://boraassistir.com/",
                onCaptured = { cand ->
                    verifyDialogUrl = null
                    onVerifiedStream(cand)
                },
                onDismiss = { verifyDialogUrl = null },
            )
        }

        if (castDialogOpen && !isInPipMode && !isMiniInApp) {
            val streamUrl = activeCandidate?.url.orEmpty()
            val isHttpStream = streamUrl.startsWith("https://", ignoreCase = true) ||
                streamUrl.startsWith("http://", ignoreCase = true)
            val hasSeparateAudio = !activeCandidate?.audioUrl.isNullOrBlank()
            val requiresCustomHeaders = activeCandidate?.headers?.isNotEmpty() == true
            val canOpenExternal = err == null && !session.isLoading && isHttpStream && !hasSeparateAudio
            AlertDialog(
                onDismissRequest = { castDialogOpen = false },
                containerColor = KairoColors.Surface,
                titleContentColor = KairoColors.Text,
                textContentColor = KairoColors.Muted,
                shape = RoundedCornerShape(14.dp),
                title = {
                    Text(
                        text = "TRANSMITIR PARA TV",
                        fontFamily = JetBrainsMonoFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        color = KairoColors.Text,
                    )
                },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = "Espelhe a tela do aparelho ou envie o vídeo atual para um app de TV/player externo (VLC, Web Video Cast, Kodi).",
                            fontFamily = InterFamily,
                            fontSize = 13.sp,
                            color = KairoColors.Muted,
                        )
                        if (isHttpStream && hasSeparateAudio && err == null && !session.isLoading) {
                            Text(
                                text = "Este vídeo separa áudio e imagem; para manter o som na TV, use o espelhamento de tela abaixo.",
                                fontFamily = InterFamily,
                                fontSize = 12.sp,
                                color = KairoColors.Muted,
                            )
                        } else if (canOpenExternal && requiresCustomHeaders) {
                            Text(
                                text = "Esta fonte usa cabeçalhos próprios; se o app externo não carregar, use o espelhamento de tela.",
                                fontFamily = InterFamily,
                                fontSize = 12.sp,
                                color = KairoColors.Muted,
                            )
                        }
                        KairoActionChip(
                            label = "ESPELHAR TELA / TV",
                            accentActive = true,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            castDialogOpen = false
                            val castIntent = Intent(Settings.ACTION_CAST_SETTINGS).apply {
                                if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            }
                            val openedCast = runCatching {
                                context.startActivity(castIntent)
                            }.isSuccess
                            if (!openedCast) {
                                val displayIntent = Intent(Settings.ACTION_DISPLAY_SETTINGS).apply {
                                    if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                }
                                val openedDisplay = runCatching {
                                    context.startActivity(displayIntent)
                                }.isSuccess
                                if (!openedDisplay) {
                                    Toast.makeText(
                                        context,
                                        "Ajustes de transmissão não disponíveis neste aparelho.",
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                }
                            }
                        }
                        if (canOpenExternal) {
                            KairoActionChip(
                                label = "ABRIR EM APP EXTERNO",
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                castDialogOpen = false
                                val mime = if (activeCandidate?.isHls == true ||
                                    streamUrl.contains(".m3u8", ignoreCase = true)
                                ) {
                                    "application/x-mpegURL"
                                } else {
                                    "video/*"
                                }
                                val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                                    setDataAndType(Uri.parse(streamUrl), mime)
                                    putExtra("title", session.title)
                                }
                                val chooser = Intent.createChooser(viewIntent, "Transmitir / abrir vídeo com").apply {
                                    if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                }
                                runCatching {
                                    context.startActivity(chooser)
                                }.onSuccess {
                                    exoPlayer.pause()
                                }.onFailure {
                                    Toast.makeText(
                                        context,
                                        "Nenhum app externo compatível encontrado.",
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                }
                            }
                        }
                    }
                },
                confirmButton = {
                    KairoActionChip("FECHAR") { castDialogOpen = false }
                },
            )
        }

        // AniSkip floating chip (hidden when compact PiP or mini window is active)
        val skipChip = activeSkip
        if (skipChip != null && !isInPipMode && !isMiniInApp) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 18.dp, bottom = 110.dp)
                    .defaultMinSize(minWidth = 44.dp, minHeight = 44.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(accent)
                    .clickable { exoPlayer.seekTo(skipChip.second) }
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = skipChip.first,
                    fontFamily = JetBrainsMonoFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp,
                    color = onAccent,
                )
            }
        }

        // Double-tap seek visual pill (-10s / +10s)
        AnimatedVisibility(
            visible = !isMiniInApp && !isInPipMode && seekFeedbackLabel != null,
            enter = if (lowPower) EnterTransition.None else fadeIn(tween(KairoMotion.EXIT_MS)),
            exit = if (lowPower) ExitTransition.None else fadeOut(tween(KairoMotion.ENTER_MS)),
            modifier = Modifier
                .align(if (seekFeedbackRight) Alignment.CenterEnd else Alignment.CenterStart)
                .padding(horizontal = 36.dp),
        ) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(99.dp))
                    .background(KairoColors.Bg.copy(alpha = 0.78f))
                    .border(1.dp, KairoColors.LineStrong, RoundedCornerShape(99.dp))
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
                Text(
                    text = seekFeedbackLabel.orEmpty(),
                    fontFamily = JetBrainsMonoFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                    color = KairoColors.Text,
                )
            }
        }

        // Top & Bottom Controls HUD (hidden cleanly when Android PiP floating window is active)
        AnimatedVisibility(
            visible = hudVisible && !isInPipMode && !isMiniInApp,
            enter = if (lowPower) EnterTransition.None else fadeIn(tween(KairoMotion.EXIT_MS)),
            exit = if (lowPower) ExitTransition.None else fadeOut(tween(KairoMotion.EXIT_MS)),
            modifier = Modifier.fillMaxSize(),
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
            AdaptiveHudHeader(
                wideThresholdDp = if (showCastButton) 540.dp else 480.dp,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .background(KairoColors.Bg.copy(alpha = 0.85f))
                    .statusBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                titleContent = {
                    KairoBadge(session.sourceBadge, hot = true)
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = session.title,
                        fontFamily = InterFamily,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp,
                        color = KairoColors.Text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                utilityContent = {
                    if (session.mediaType == ContinueMediaType.YOUTUBE && onMoveToBackground != null) {
                        KairoActionChip("ÁUDIO 2º PLANO") {
                            onMoveToBackground(
                                exoPlayer.currentPosition.coerceAtLeast(0L),
                                exoPlayer.duration.coerceAtLeast(0L),
                            )
                        }
                    }
                    if (onToggleMinimize != null) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(KairoColors.Surface2)
                                .border(1.dp, KairoColors.LineStrong, RoundedCornerShape(10.dp))
                                .clickable { onToggleMinimize(true) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.KeyboardArrowDown,
                                contentDescription = "Miniplayer no app",
                                tint = KairoColors.Text,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                    if (showCastButton) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(KairoColors.Surface2)
                                .border(1.dp, KairoColors.LineStrong, RoundedCornerShape(10.dp))
                                .clickable { castDialogOpen = true },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Cast,
                                contentDescription = "Transmitir para TV",
                                tint = KairoColors.Text,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                    if (onEnterPip != null) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(KairoColors.Surface2)
                                .border(1.dp, KairoColors.LineStrong, RoundedCornerShape(10.dp))
                                .clickable { onEnterPip() },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.PictureInPictureAlt,
                                contentDescription = "Janela flutuante (PiP)",
                                tint = KairoColors.Text,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(KairoColors.Surface2)
                            .border(1.dp, KairoColors.LineStrong, RoundedCornerShape(10.dp))
                            .clickable { isLandscape = !isLandscape },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.ScreenRotation,
                            contentDescription = "Girar tela",
                            tint = KairoColors.Text,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                },
                onClose = onClose,
            )

            // Com erro, play central e barra de tempo não fazem sentido e cobriam a mensagem.
            if (err == null) {
            // Center Play/Pause
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(62.dp)
                    .clip(RoundedCornerShape(31.dp))
                    .background(KairoColors.Bg.copy(alpha = 0.72f))
                    .border(1.dp, KairoColors.LineStrong, RoundedCornerShape(31.dp))
                    .clickable {
                        if (exoPlayer.isPlaying) exoPlayer.pause() else exoPlayer.play()
                    },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = if (isPlaying) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                    contentDescription = "Play/Pause",
                    tint = KairoColors.Text,
                    modifier = Modifier.size(30.dp),
                )
            }

            // Bottom HUD
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(KairoColors.Bg.copy(alpha = 0.88f))
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                var scrubMs by remember { mutableStateOf<Long?>(null) }
                VideoSeekBar(
                    position = { scrubMs ?: positionMs },
                    duration = { durationMs },
                    accent = accent,
                    onScrub = { scrubMs = it },
                    onSeek = {
                        exoPlayer.seekTo(it)
                        positionMs = it
                        pendingResumeMs = it
                        scrubMs = null
                    },
                )

                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    VideoTimeLabel(position = { scrubMs ?: positionMs }, duration = { durationMs })

                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        // Explicit -10s / +10s seek buttons for accessible & one-handed HUD control
                        Box(
                            modifier = Modifier
                                .defaultMinSize(minWidth = 44.dp, minHeight = 44.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(KairoColors.Surface2)
                                .border(1.dp, KairoColors.LineStrong, RoundedCornerShape(10.dp))
                                .clickable {
                                    exoPlayer.seekTo((exoPlayer.currentPosition - 10_000L).coerceAtLeast(0L))
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Replay10,
                                contentDescription = "Voltar 10 segundos",
                                tint = KairoColors.Text,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        Box(
                            modifier = Modifier
                                .defaultMinSize(minWidth = 44.dp, minHeight = 44.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(KairoColors.Surface2)
                                .border(1.dp, KairoColors.LineStrong, RoundedCornerShape(10.dp))
                                .clickable {
                                    val maxPos = exoPlayer.duration.takeIf { it > 0L } ?: Long.MAX_VALUE
                                    exoPlayer.seekTo((exoPlayer.currentPosition + 10_000L).coerceAtMost(maxPos))
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Forward10,
                                contentDescription = "Avançar 10 segundos",
                                tint = KairoColors.Text,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        // Speed menu
                        var speedMenuExpanded by remember { mutableStateOf(false) }
                        Box {
                            KairoActionChip("${speeds[speedIdx]}x ▾") {
                                speedMenuExpanded = true
                            }
                            DropdownMenu(
                                expanded = speedMenuExpanded,
                                onDismissRequest = { speedMenuExpanded = false },
                                containerColor = KairoColors.Surface2,
                            ) {
                                speeds.forEachIndexed { idx, spd ->
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                text = "${spd}x",
                                                fontFamily = JetBrainsMonoFamily,
                                                fontSize = 13.sp,
                                                fontWeight = if (speedIdx == idx) FontWeight.Bold else FontWeight.Normal,
                                                color = if (speedIdx == idx) LocalKairoAccentText.current else KairoColors.Text,
                                            )
                                        },
                                        onClick = {
                                            speedMenuExpanded = false
                                            speedIdx = idx
                                            exoPlayer.playbackParameters = PlaybackParameters(spd)
                                        },
                                    )
                                }
                            }
                        }
                        // Source/Quality menu
                        if (session.streams.size > 1 && activeCandidate != null) {
                            var streamMenuExpanded by remember { mutableStateOf(false) }
                            Box {
                                KairoActionChip("${activeCandidate.label} ▾") {
                                    streamMenuExpanded = true
                                }
                                DropdownMenu(
                                    expanded = streamMenuExpanded,
                                    onDismissRequest = { streamMenuExpanded = false },
                                    containerColor = KairoColors.Surface2,
                                ) {
                                    session.streams.forEachIndexed { idx, candidate ->
                                        DropdownMenuItem(
                                            text = {
                                                Text(
                                                    text = candidate.label,
                                                    fontFamily = JetBrainsMonoFamily,
                                                    fontSize = 13.sp,
                                                    fontWeight = if (idx == session.selectedStreamIdx) FontWeight.Bold else FontWeight.Normal,
                                                    color = if (idx == session.selectedStreamIdx) LocalKairoAccentText.current else KairoColors.Text,
                                                )
                                            },
                                            onClick = {
                                                streamMenuExpanded = false
                                                onSelectStream(idx)
                                            },
                                        )
                                    }
                                }
                            }
                        }
                        // Episode list drawer
                        if (session.animeEpisodesList.size > 1 || session.cineEpisodesList.size > 1) {
                            KairoActionChip("EPISÓDIOS") {
                                episodeDrawerOpen = true
                            }
                        }
                        // Next Episode
                        if (nextEpisode != null) {
                            KairoActionChip("PRÓX EP", accentActive = true) {
                                onPlayNextEpisode(nextEpisode)
                            }
                        } else if (nextCineEpisode != null) {
                            KairoActionChip("PRÓX EP", accentActive = true) {
                                onPlayNextCineEpisode(nextCineEpisode)
                            }
                        }
                    }
                }
            }
            } // fim: só sem erro
            }
        }

        if (episodeDrawerOpen && (session.animeEpisodesList.isNotEmpty() || session.cineEpisodesList.isNotEmpty()) && !isMiniInApp) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(KairoColors.Bg.copy(alpha = 0.82f))
                    .clickable { episodeDrawerOpen = false },
            ) {
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .fillMaxHeight(0.68f)
                        .clip(RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp))
                        .background(KairoColors.Bg)
                        .border(1.dp, KairoColors.Line, RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp))
                        .clickable(enabled = false) {}
                        .navigationBarsPadding()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    val isCineDrawer = session.mediaType == ContinueMediaType.CINE && session.cineEpisodesList.isNotEmpty()
                    val drawerCount = if (isCineDrawer) session.cineEpisodesList.size else session.animeEpisodesList.size
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(modifier = Modifier.weight(1f)) {
                            KairoSectionHeader("Episódios", "$drawerCount disponíveis")
                        }
                        KairoActionChip("FECHAR") { episodeDrawerOpen = false }
                    }
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (isCineDrawer) {
                            items(session.cineEpisodesList, key = { it.id }, contentType = { "player_cine_episode" }) { ep ->
                                val cleanTitle = ep.title?.takeIf { it.isNotBlank() }
                                val rowTitle = if (cleanTitle != null) {
                                    "T${ep.seasonNumber} · Ep. ${"%02d".format(ep.number)} · $cleanTitle"
                                } else {
                                    "T${ep.seasonNumber} · Episódio ${"%02d".format(ep.number)}"
                                }
                                PlayerDrawerEpisodeRow(
                                    titleText = rowTitle,
                                    subtitleText = ep.audioType ?: "MP4",
                                    isCurrent = ep.id == session.cineEpisode?.id,
                                    onClick = {
                                        episodeDrawerOpen = false
                                        onPlayNextCineEpisode(ep)
                                    },
                                )
                            }
                        } else {
                            items(session.animeEpisodesList, key = { it.id }, contentType = { "player_episode" }) { ep ->
                                val cleanTitle = ep.title?.takeIf { it.isNotBlank() }
                                val rowTitle = if (cleanTitle != null) {
                                    "Ep. ${"%02d".format(ep.number)} · $cleanTitle"
                                } else {
                                    "Episódio ${"%02d".format(ep.number)}"
                                }
                                PlayerDrawerEpisodeRow(
                                    titleText = rowTitle,
                                    subtitleText = ep.audioType ?: "HLS",
                                    isCurrent = ep.id == session.animeEpisode?.id,
                                    onClick = {
                                        episodeDrawerOpen = false
                                        onPlayNextEpisode(ep)
                                    },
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
internal fun AdaptiveHudHeader(
    wideThresholdDp: Dp,
    titleContent: @Composable () -> Unit,
    utilityContent: @Composable () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier = modifier) {
        if (maxWidth >= wideThresholdDp) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    titleContent()
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    utilityContent()
                    KairoActionChip("FECHAR", onClick = onClose)
                }
            }
        } else {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        titleContent()
                    }
                    KairoActionChip("FECHAR", onClick = onClose)
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    utilityContent()
                }
            }
        }
    }
}

@Composable
private fun PlayerDrawerEpisodeRow(
    titleText: String,
    subtitleText: String,
    isCurrent: Boolean,
    onClick: () -> Unit,
) {
    val accent = LocalKairoAccent.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(if (isCurrent) accent.copy(alpha = 0.16f) else KairoColors.Surface)
            .border(1.dp, if (isCurrent) accent else KairoColors.Line, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = titleText,
                fontFamily = InterFamily,
                fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Medium,
                fontSize = 13.sp,
                color = KairoColors.Text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitleText,
                fontFamily = JetBrainsMonoFamily,
                fontSize = 12.sp,
                color = KairoColors.Muted,
            )
        }
        KairoBadge(if (isCurrent) "REPRODUZINDO" else "PLAY", hot = isCurrent)
    }
}

private fun isYouTubeMediaUrl(url: String): Boolean {
    val host = runCatching { java.net.URI(url).host }.getOrNull()?.lowercase() ?: return false
    return host.endsWith("googlevideo.com") || host.endsWith("youtube.com")
}

// Os três abaixo leem a posição por lambda: só eles se redesenham a cada atualização do player.

@Composable
private fun MiniProgressLine(position: () -> Long, duration: () -> Long, color: Color, modifier: Modifier = Modifier) {
    val dur = duration()
    val fraction = if (dur > 0L) (position().toFloat() / dur.toFloat()).coerceIn(0f, 1f) else 0f
    if (fraction > 0f) {
        Box(
            modifier = modifier
                .fillMaxWidth(fraction)
                .height(2.dp)
                .background(color),
        )
    }
}

@Composable
private fun VideoSeekBar(
    position: () -> Long,
    duration: () -> Long,
    accent: Color,
    onScrub: (Long) -> Unit,
    onSeek: (Long) -> Unit,
) {
    val dur = duration()
    if (dur <= 0L) return
    // Arrastar só move o marcador; o salto acontece uma vez, ao soltar (ou no toque direto na barra).
    var target by remember { mutableLongStateOf(0L) }
    Slider(
        value = position().toFloat().coerceIn(0f, dur.toFloat()),
        onValueChange = {
            target = it.toLong()
            onScrub(target)
        },
        onValueChangeFinished = { onSeek(target) },
        valueRange = 0f..dur.toFloat(),
        colors = SliderDefaults.colors(
            thumbColor = accent,
            activeTrackColor = accent,
            inactiveTrackColor = KairoColors.LineStrong,
        ),
    )
}

@Composable
private fun VideoTimeLabel(position: () -> Long, duration: () -> Long) {
    Text(
        text = "${YouTubeParser.formatDuration(position() / 1000L).ifEmpty { "00:00" }} / ${YouTubeParser.formatDuration(duration() / 1000L).ifEmpty { "--:--" }}",
        fontFamily = JetBrainsMonoFamily,
        fontSize = 12.sp,
        color = KairoColors.Muted,
    )
}
