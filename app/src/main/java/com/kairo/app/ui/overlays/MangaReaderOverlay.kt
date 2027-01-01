@file:kotlin.OptIn(ExperimentalLayoutApi::class)

package com.kairo.app.ui.overlays

import android.app.Activity
import android.content.pm.ActivityInfo
import android.net.Uri
import android.view.ViewGroup
import androidx.annotation.OptIn
import android.view.WindowManager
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
import androidx.compose.runtime.mutableStateMapOf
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
import androidx.compose.ui.platform.LocalConfiguration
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
import coil3.size.Precision
import coil3.size.Scale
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

/**
 * Regras do modo Webtoon (rolagem vertical).
 *
 * Coil 3.0.x não limita o tamanho do bitmap: dentro de uma LazyColumn a altura é ilimitada e
 * cada tira longa seria decodificada na altura total (dezenas de MB, acima do limite de textura
 * da GPU), o que trava a rolagem rápida e deixa páginas em branco. Por isso cada página é
 * decodificada no máximo em largura da tela × [MAX_DECODE_HEIGHT_PX] e ocupa uma altura
 * reservada (proporção conhecida ou estimada) antes mesmo de carregar.
 */
internal object WebtoonPagePolicy {
    /** Proporção largura/altura usada antes da primeira página carregar (página retrato). */
    const val PLACEHOLDER_RATIO = 0.7f

    /** Altura máxima decodificada; 4096 px cabe no limite de textura de qualquer GPU Android. */
    const val MAX_DECODE_HEIGHT_PX = 4096

    private const val MIN_RATIO = 0.02f
    private const val MAX_RATIO = 4f

    /** Proporção largura/altura válida para `Modifier.aspectRatio`, ou `null` se inválida. */
    fun ratioOf(width: Int, height: Int): Float? {
        if (width <= 0 || height <= 0) return null
        return (width.toFloat() / height.toFloat()).coerceIn(MIN_RATIO, MAX_RATIO)
    }
}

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
    // Página pedida pela barra: no modo contínuo a lista precisa rolar até ela.
    var sliderSeekPage by remember { mutableStateOf<Int?>(null) }

    val pageModels: List<Any> = remember(session.offlineFiles, session.onlinePages) {
        if (session.offlineFiles.isNotEmpty()) session.offlineFiles else session.onlinePages
    }
    val totalPages = pageModels.size

    // Webtoon: proporção real de cada página (após carregar) e estimativa para as demais,
    // para que nenhuma página tenha altura zero durante uma rolagem rápida.
    val webtoonRatios = remember(pageModels) { mutableStateMapOf<Int, Float>() }
    var webtoonTypicalRatio by remember(pageModels) { mutableFloatStateOf(WebtoonPagePolicy.PLACEHOLDER_RATIO) }
    val screenWidthPx = with(LocalDensity.current) { LocalConfiguration.current.screenWidthDp.dp.roundToPx() }
        .coerceAtLeast(1)

    // Ler é ficar parado olhando: sem isto a tela apaga no meio da página. Usa a flag da janela
    // para não disputar o keepScreenOn da View com o player de vídeo minimizado.
    DisposableEffect(Unit) {
        val window = (context as? Activity)?.window
        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }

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
                LaunchedEffect(listState, sliderSeekPage) {
                    sliderSeekPage?.let {
                        listState.scrollToItem(it)
                        // Só limpa depois de rolar: num toque na barra o pedido sumia antes.
                        sliderSeekPage = null
                    }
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
                        val ratio = webtoonRatios[idx] ?: webtoonTypicalRatio
                        val request = remember(model, screenWidthPx) {
                            ImageRequest.Builder(context)
                                .data(model)
                                .size(screenWidthPx, WebtoonPagePolicy.MAX_DECODE_HEIGHT_PX)
                                .scale(Scale.FIT)
                                .precision(Precision.INEXACT)
                                .build()
                        }
                        AsyncImage(
                            model = request,
                            contentDescription = "Página ${idx + 1}",
                            contentScale = ContentScale.FillWidth,
                            onSuccess = { state ->
                                val img = state.result.image
                                WebtoonPagePolicy.ratioOf(img.width, img.height)?.let { r ->
                                    if (webtoonRatios[idx] != r) webtoonRatios[idx] = r
                                    webtoonTypicalRatio = r
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(ratio),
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
                            fontSize = 12.sp,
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
                            .clip(RoundedCornerShape(10.dp))
                            .background(KairoColors.Surface)
                            .border(1.dp, KairoColors.Line, RoundedCornerShape(10.dp))
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val trackLabel = audioState.currentTrack?.let { "♫ ${it.title} — ${it.artist}" }
                            ?: "♫ Desligado"
                        Text(
                            text = trackLabel,
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 12.sp,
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
                                    .clip(RoundedCornerShape(10.dp))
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
                                    fontSize = 12.sp,
                                    color = KairoColors.Bg,
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(KairoColors.Surface2)
                                    .border(1.dp, KairoColors.Line, RoundedCornerShape(10.dp))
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
                            onValueChange = { v ->
                                if (readingMode == MangaReadingMode.WEBTOON) sliderSeekPage = v.toInt()
                                onPageChange(v.toInt())
                            },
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
                            fontSize = 12.sp,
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
                                        fontSize = 12.sp,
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
