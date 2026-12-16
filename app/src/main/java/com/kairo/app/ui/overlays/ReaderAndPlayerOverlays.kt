@file:kotlin.OptIn(ExperimentalLayoutApi::class)

package com.kairo.app.ui.overlays

import android.app.Activity
import android.content.pm.ActivityInfo
import android.net.Uri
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
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Forward10
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PictureInPictureAlt
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Replay10
import androidx.compose.material.icons.outlined.ScreenRotation
import androidx.compose.material.icons.outlined.SkipNext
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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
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
import kotlinx.coroutines.isActive
import java.io.File

/* ============================================================================
   1. LEITOR IMERSIVO DE MANGÁ (Esconde barras + HUD ao toque + Áudio Inline)
   ============================================================================ */

@Composable
fun ImmersiveMangaReaderOverlay(
    session: MangaReaderSession,
    readingMode: MangaReadingMode,
    audioState: AudioSessionState,
    onChangeReadingMode: (MangaReadingMode) -> Unit,
    onPageChange: (Int) -> Unit,
    onOpenChapter: (MangaChapter) -> Unit,
    onToggleAudio: () -> Unit,
    onNextAudioTrack: () -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val accent = LocalKairoAccent.current

    var hudVisible by remember { mutableStateOf(false) }
    var chapterDrawerOpen by remember { mutableStateOf(false) }

    val pageModels: List<Any> = remember(session.offlineFiles, session.onlinePages) {
        if (session.offlineFiles.isNotEmpty()) session.offlineFiles else session.onlinePages
    }
    val totalPages = pageModels.size

    // Hide Android status/nav bars in immersive mode
    DisposableEffect(hudVisible) {
        val window = (context as? Activity)?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, it.decorView) }
        controller?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (!hudVisible) {
            controller?.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            controller?.show(WindowInsetsCompat.Type.systemBars())
        }
        onDispose {
            controller?.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    // Silent prefetch of next 3 online pages via Coil
    LaunchedEffect(session.currentPage, session.onlinePages) {
        if (session.onlinePages.isNotEmpty()) {
            val loader = SingletonImageLoader.get(context)
            for (offset in 1..3) {
                val target = session.currentPage + offset
                val url = session.onlinePages.getOrNull(target) ?: continue
                loader.enqueue(ImageRequest.Builder(context).data(url).build())
            }
        }
    }

    val currentIdxInAsc = remember(session.chapter.id, session.allChaptersAsc) {
        session.allChaptersAsc.indexOfFirst { it.id == session.chapter.id }
    }
    val prevChapter = session.allChaptersAsc.getOrNull(currentIdxInAsc - 1)
    val nextChapter = session.allChaptersAsc.getOrNull(currentIdxInAsc + 1)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(KairoColors.Bg),
    ) {
        when {
            session.isLoading -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = accent)
                }
            }
            session.error != null || totalPages == 0 -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        EmptyBox(session.error ?: "Nenhuma página disponível para este capítulo.")
                        KairoActionChip("FECHAR", onClick = onClose)
                    }
                }
            }
            readingMode == MangaReadingMode.WEBTOON -> {
                val listState = rememberLazyListState(initialFirstVisibleItemIndex = session.currentPage.coerceIn(0, (totalPages - 1).coerceAtLeast(0)))
                LaunchedEffect(listState) {
                    snapshotFlow { listState.firstVisibleItemIndex }
                        .collect { idx -> onPageChange(idx) }
                }
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(Unit) {
                            detectTapGestures(onTap = { hudVisible = !hudVisible })
                        },
                ) {
                    itemsIndexed(
                        items = pageModels,
                        key = { idx, _ -> "page_$idx" },
                        contentType = { _, _ -> "manga_page" },
                    ) { idx, model ->
                        AsyncImage(
                            model = model,
                            contentDescription = "Página ${idx + 1}",
                            contentScale = ContentScale.FillWidth,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
            else -> {
                val pagerState = rememberPagerState(
                    initialPage = session.currentPage.coerceIn(0, (totalPages - 1).coerceAtLeast(0)),
                    pageCount = { totalPages },
                )
                LaunchedEffect(pagerState) {
                    snapshotFlow { pagerState.currentPage }
                        .collect { idx -> onPageChange(idx) }
                }
                LaunchedEffect(session.currentPage) {
                    if (pagerState.currentPage != session.currentPage && session.currentPage in 0 until totalPages) {
                        pagerState.scrollToPage(session.currentPage)
                    }
                }
                HorizontalPager(
                    state = pagerState,
                    reverseLayout = readingMode == MangaReadingMode.RTL,
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(Unit) {
                            detectTapGestures(onTap = { hudVisible = !hudVisible })
                        },
                ) { pageIdx ->
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        AsyncImage(
                            model = pageModels[pageIdx],
                            contentDescription = "Página ${pageIdx + 1}",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
        }

        // Top HUD (hidden until center tap)
        if (hudVisible) {
            Column(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .background(KairoColors.Bg.copy(alpha = 0.92f))
                    .statusBarsPadding(),
            ) {
                val modeChipLabel = when (readingMode) {
                    MangaReadingMode.WEBTOON -> "WEBTOON ▾"
                    MangaReadingMode.RTL -> "RTL ▾"
                    MangaReadingMode.LTR -> "LTR ▾"
                }
                var readingModeMenuExpanded by remember { mutableStateOf(false) }
                val chText = session.chapter.number?.let { "CAP $it" } ?: "CAP"
                AdaptiveHudHeader(
                    wideThresholdDp = 460.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    titleContent = {
                        Text(
                            text = session.mangaTitle,
                            fontFamily = InterFamily,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp,
                            color = KairoColors.Text,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "$chText · PÁG ${session.currentPage + 1}/${totalPages.coerceAtLeast(1)}",
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 11.sp,
                            color = KairoColors.Muted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    utilityContent = {
                        if (session.allChaptersAsc.size > 1) {
                            KairoActionChip("CAPS (${session.allChaptersAsc.size})") {
                                chapterDrawerOpen = true
                            }
                        }
                        Box {
                            KairoActionChip(
                                label = modeChipLabel,
                                onClick = { readingModeMenuExpanded = true },
                            )
                            DropdownMenu(
                                expanded = readingModeMenuExpanded,
                                onDismissRequest = { readingModeMenuExpanded = false },
                                containerColor = KairoColors.Surface2,
                            ) {
                                listOf(
                                    MangaReadingMode.WEBTOON to "Webtoon (rolagem vertical)",
                                    MangaReadingMode.RTL to "Mangá (direita → esquerda)",
                                    MangaReadingMode.LTR to "OCIDENTAL (esquerda → direita)",
                                ).forEach { (mode, label) ->
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                text = label,
                                                fontFamily = InterFamily,
                                                fontSize = 13.sp,
                                                fontWeight = if (readingMode == mode) FontWeight.Bold else FontWeight.Normal,
                                                color = if (readingMode == mode) LocalKairoAccentText.current else KairoColors.Text,
                                            )
                                        },
                                        onClick = {
                                            readingModeMenuExpanded = false
                                            onChangeReadingMode(mode)
                                        },
                                    )
                                }
                            }
                        }
                    },
                    onClose = onClose,
                )
                Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(KairoColors.Line))
            }

            // Bottom HUD with inline music control strip + page slider
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(KairoColors.Bg.copy(alpha = 0.94f))
                    .navigationBarsPadding(),
            ) {
                Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(KairoColors.Line))
                Column(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    // Inline Music Strip (control audio without leaving chapter)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(KairoColors.Surface)
                            .border(1.dp, KairoColors.Line, RoundedCornerShape(8.dp))
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val trackLabel = audioState.currentTrack?.let { "♫ ${it.title} — ${it.artist}" }
                            ?: "♫ Desligado"
                        Text(
                            text = trackLabel,
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 11.sp,
                            color = KairoColors.Text,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Box(
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 44.dp, minHeight = 44.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(KairoColors.Text)
                                    .semantics {
                                        role = Role.Button
                                        contentDescription = if (audioState.isPlaying) "Pausar música" else "Reproduzir música"
                                    }
                                    .clickable(enabled = audioState.hasTrack, onClick = onToggleAudio)
                                    .padding(horizontal = 12.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = if (audioState.isPlaying) "PAUSE" else "PLAY",
                                    fontFamily = JetBrainsMonoFamily,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 11.sp,
                                    color = KairoColors.Bg,
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(KairoColors.Surface2)
                                    .border(1.dp, KairoColors.Line, RoundedCornerShape(8.dp))
                                    .clickable(enabled = audioState.queue.size > 1, onClick = onNextAudioTrack),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.SkipNext,
                                    contentDescription = "Próxima faixa",
                                    tint = KairoColors.Text,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }

                    if (totalPages > 1) {
                        val maxIdx = (totalPages - 1).toFloat()
                        Slider(
                            value = session.currentPage.toFloat().coerceIn(0f, maxIdx),
                            onValueChange = { v -> onPageChange(v.toInt()) },
                            valueRange = 0f..maxIdx,
                            colors = SliderDefaults.colors(
                                thumbColor = accent,
                                activeTrackColor = accent,
                                inactiveTrackColor = KairoColors.LineStrong,
                            ),
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (prevChapter != null) {
                            KairoActionChip("« ANT", onClick = { onOpenChapter(prevChapter) })
                        } else {
                            Spacer(modifier = Modifier.width(64.dp))
                        }
                        Text(
                            text = if (session.offlineFiles.isNotEmpty()) "OFFLINE LOCAL" else "PRÓX. PÁGINAS EM CACHE",
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 11.sp,
                            color = KairoColors.Muted,
                        )
                        if (nextChapter != null) {
                            KairoActionChip("PRÓX »", accentActive = true, onClick = { onOpenChapter(nextChapter) })
                        } else {
                            Spacer(modifier = Modifier.width(64.dp))
                        }
                    }
                }
            }
        }

        if (chapterDrawerOpen && session.allChaptersAsc.isNotEmpty()) {
            val chaptersDesc = remember(session.allChaptersAsc) { session.allChaptersAsc.reversed() }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(KairoColors.Bg.copy(alpha = 0.82f))
                    .clickable { chapterDrawerOpen = false },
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
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(modifier = Modifier.weight(1f)) {
                            KairoSectionHeader("Capítulos", "${chaptersDesc.size} disponíveis")
                        }
                        KairoActionChip("FECHAR") { chapterDrawerOpen = false }
                    }
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(chaptersDesc, key = { it.id }, contentType = { "reader_chapter" }) { ch ->
                            val isCurrent = ch.id == session.chapter.id
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (isCurrent) accent.copy(alpha = 0.16f) else KairoColors.Surface)
                                    .border(1.dp, if (isCurrent) accent else KairoColors.Line, RoundedCornerShape(10.dp))
                                    .clickable {
                                        chapterDrawerOpen = false
                                        onOpenChapter(ch)
                                    }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = (ch.number?.let { "Cap. $it" } ?: "Capítulo") +
                                            (ch.title?.takeIf { it.isNotBlank() }?.let { " — $it" } ?: ""),
                                        fontFamily = InterFamily,
                                        fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Medium,
                                        fontSize = 13.sp,
                                        color = KairoColors.Text,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = listOfNotNull(ch.group, ch.lang.uppercase()).joinToString(" · "),
                                        fontFamily = JetBrainsMonoFamily,
                                        fontSize = 11.sp,
                                        color = KairoColors.Muted,
                                    )
                                }
                                if (isCurrent) KairoBadge("ATUAL", hot = true)
                            }
                        }
                    }
                }
            }
        }
    }
}

/* ============================================================================
   2. PLAYER DE VÍDEO NATIVO (Media3 ExoPlayer · HLS/DASH/MP4 · AniSkip)
   ============================================================================ */

@OptIn(UnstableApi::class)
@Composable
fun VideoPlayerOverlay(
    session: VideoPlayerSession,
    httpClient: KairoHttpClient,
    isInPipMode: Boolean = false,
    externalAudioPlaying: Boolean = false,
    autoSkipIntro: Boolean = false,
    onToggleMinimize: ((Boolean) -> Unit)? = null,
    onAcquireAudioFocus: (() -> Unit)? = null,
    onEnterPip: (() -> Unit)? = null,
    onMoveToBackground: ((positionMs: Long, durationMs: Long) -> Unit)? = null,
    onSelectStream: (Int) -> Unit,
    onRequestFailover: () -> Unit = {},
    onSaveProgress: (positionMs: Long, durationMs: Long) -> Unit,
    onPlayNextEpisode: (AnimeEpisode) -> Unit,
    onPlayNextCineEpisode: (CineEpisode) -> Unit = {},
    onClose: () -> Unit,
) {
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
            .build()
    }

    // Lifecycle cleanup on true exit only (stays alive across fullscreen <-> in-app PiP transitions)
    DisposableEffect(Unit) {
        val window = activity?.window
        val insets = window?.let { WindowCompat.getInsetsController(it, it.decorView) }
        onDispose {
            onSaveProgress(exoPlayer.currentPosition.coerceAtLeast(0L), exoPlayer.duration.coerceAtLeast(0L))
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
        exoPlayer.stop()
        exoPlayer.clearMediaItems()
        positionMs = session.initialPositionMs
        pendingResumeMs = session.initialPositionMs
        durationMs = 0L
        playerError = null
    }

    // Load active stream candidate into ExoPlayer
    LaunchedEffect(activeCandidate?.url, activeCandidate?.audioUrl, activeCandidate?.subtitleVttText) {
        val cand = activeCandidate ?: return@LaunchedEffect
        playerError = null
        isBuffering = true

        // YouTube MUST use directOkHttp + KairoYoutubeDataSource (chunked range + client UA); Anime uses okHttp + offline SimpleCache
        val dataSourceFactory: androidx.media3.datasource.DataSource.Factory =
            if (session.mediaType == ContinueMediaType.YOUTUBE) {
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

        val startPosMs = pendingResumeMs.coerceAtLeast(session.initialPositionMs).coerceAtLeast(0L)
        if (!cand.audioUrl.isNullOrBlank()) {
            val videoSource = mediaSourceFactory.createMediaSource(videoItem)
            val audioSource = mediaSourceFactory.createMediaSource(MediaItem.fromUri(cand.audioUrl))
            exoPlayer.setMediaSource(MergingMediaSource(videoSource, audioSource), startPosMs)
        } else {
            exoPlayer.setMediaSource(mediaSourceFactory.createMediaSource(videoItem), startPosMs)
        }

        exoPlayer.prepare()
        exoPlayer.playWhenReady = true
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
                // Auto failover to next stream if available, or lazily fetch SFHD failover for Anime
                if (latest.selectedStreamIdx + 1 < latest.streams.size) {
                    currentOnSelectStream(latest.selectedStreamIdx + 1)
                } else if (latest.mediaType == ContinueMediaType.ANIME && !latest.failoverAttempted) {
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
        while (isActive) {
            val curPos = exoPlayer.currentPosition.coerceAtLeast(0L)
            positionMs = curPos
            if (curPos > 1_000L) {
                pendingResumeMs = curPos
            }
            durationMs = exoPlayer.duration.coerceAtLeast(0L)
            tickCount++
            if (tickCount % 10 == 0 && durationMs > 0L) {
                onSaveProgress(positionMs, durationMs)
            }
            delay(500)
        }
    }

    val posSec = positionMs / 1000.0
    val activeSkip = remember(posSec, session.skipTimes) {
        val skips = session.skipTimes ?: return@remember null
        when {
            skips.op != null && posSec in skips.op.startTimeSec..skips.op.endTimeSec ->
                "PULAR ABERTURA →" to (skips.op.endTimeSec * 1000L).toLong()
            skips.ed != null && posSec in skips.ed.startTimeSec..skips.ed.endTimeSec ->
                "PULAR ENCERRAMENTO →" to (skips.ed.endTimeSec * 1000L).toLong()
            else -> null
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
        session.animeEpisodesList.getOrNull(idx + 1)
    }

    val nextCineEpisode = remember(session.cineEpisode?.id, session.cineEpisodesList) {
        val curEp = session.cineEpisode ?: return@remember null
        val idx = session.cineEpisodesList.indexOfFirst { it.id == curEp.id }
        session.cineEpisodesList.getOrNull(idx + 1)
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
                .shadow(14.dp, RoundedCornerShape(12.dp))
                .clip(RoundedCornerShape(12.dp))
                .background(Color.Black)
                .border(1.dp, accent.copy(alpha = 0.75f), RoundedCornerShape(12.dp))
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
                    detectTapGestures(
                        onTap = { hudVisible = !hudVisible },
                        onDoubleTap = { offset ->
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

                val miniProgress = if (durationMs > 0L) (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f
                if (miniProgress > 0f) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .fillMaxWidth(miniProgress)
                            .height(2.dp)
                            .background(accent),
                    )
                }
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
                    KairoActionChip("FECHAR", onClick = onClose)
                }
            }
        }

        // AniSkip floating chip (hidden when compact PiP or mini window is active)
        if (activeSkip != null && !isInPipMode && !isMiniInApp) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 18.dp, bottom = 110.dp)
                    .defaultMinSize(minWidth = 44.dp, minHeight = 44.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(accent)
                    .clickable { exoPlayer.seekTo(activeSkip.second) }
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = activeSkip.first,
                    fontFamily = JetBrainsMonoFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 11.sp,
                    color = onAccent,
                )
            }
        }

        // Double-tap seek visual pill (-10s / +10s)
        AnimatedVisibility(
            visible = !isMiniInApp && !isInPipMode && seekFeedbackLabel != null,
            enter = if (lowPower) EnterTransition.None else fadeIn(tween(110)),
            exit = if (lowPower) ExitTransition.None else fadeOut(tween(180)),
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
            enter = if (lowPower) EnterTransition.None else fadeIn(tween(140)),
            exit = if (lowPower) ExitTransition.None else fadeOut(tween(120)),
            modifier = Modifier.fillMaxSize(),
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
            AdaptiveHudHeader(
                wideThresholdDp = 480.dp,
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
                                .clip(RoundedCornerShape(8.dp))
                                .background(KairoColors.Surface2)
                                .border(1.dp, KairoColors.LineStrong, RoundedCornerShape(8.dp))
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
                    if (onEnterPip != null) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(KairoColors.Surface2)
                                .border(1.dp, KairoColors.LineStrong, RoundedCornerShape(8.dp))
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
                            .clip(RoundedCornerShape(8.dp))
                            .background(KairoColors.Surface2)
                            .border(1.dp, KairoColors.LineStrong, RoundedCornerShape(8.dp))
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
                if (durationMs > 0L) {
                    Slider(
                        value = positionMs.toFloat().coerceIn(0f, durationMs.toFloat()),
                        onValueChange = { exoPlayer.seekTo(it.toLong()) },
                        valueRange = 0f..durationMs.toFloat(),
                        colors = SliderDefaults.colors(
                            thumbColor = accent,
                            activeTrackColor = accent,
                            inactiveTrackColor = KairoColors.LineStrong,
                        ),
                    )
                }

                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "${YouTubeParser.formatDuration(positionMs / 1000L).ifEmpty { "00:00" }} / ${YouTubeParser.formatDuration(durationMs / 1000L).ifEmpty { "--:--" }}",
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 11.sp,
                        color = KairoColors.Muted,
                    )

                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        // Explicit -10s / +10s seek buttons for accessible & one-handed HUD control
                        Box(
                            modifier = Modifier
                                .defaultMinSize(minWidth = 44.dp, minHeight = 44.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(KairoColors.Surface2)
                                .border(1.dp, KairoColors.LineStrong, RoundedCornerShape(8.dp))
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
                                .clip(RoundedCornerShape(8.dp))
                                .background(KairoColors.Surface2)
                                .border(1.dp, KairoColors.LineStrong, RoundedCornerShape(8.dp))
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
private fun AdaptiveHudHeader(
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
                fontSize = 11.sp,
                color = KairoColors.Muted,
            )
        }
        KairoBadge(if (isCurrent) "REPRODUZINDO" else "PLAY", hot = isCurrent)
    }
}
