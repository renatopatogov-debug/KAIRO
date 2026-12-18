package com.kairo.app.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoStories
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.SmartDisplay
import androidx.compose.material.icons.outlined.AutoStories
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.SkipNext
import androidx.compose.material.icons.outlined.SmartDisplay
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.kairo.app.core.AudioSessionState
import com.kairo.app.core.OfflineTabPolicy
import com.kairo.app.core.PlaybackProgress
import com.kairo.app.model.KairoTab
import com.kairo.app.ui.theme.InterFamily
import com.kairo.app.ui.theme.JetBrainsMonoFamily
import com.kairo.app.ui.theme.KairoColors
import com.kairo.app.ui.theme.LocalKairoAccent
import com.kairo.app.ui.theme.LocalKairoLowPower
import com.kairo.app.ui.theme.SilkscreenFamily
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlin.math.abs

@Composable
fun KairoDotLogo(modifier: Modifier = Modifier) {
    val accent = LocalKairoAccent.current
    Canvas(modifier = modifier.size(16.dp)) {
        val step = size.minDimension / 3f
        val radius = step * 0.28f
        val pattern = arrayOf(
            intArrayOf(1, 0, 2),
            intArrayOf(1, 1, 0),
            intArrayOf(1, 0, 1),
        )
        for (r in 0..2) {
            for (c in 0..2) {
                val center = Offset(step * (c + 0.5f), step * (r + 0.5f))
                val color = when (pattern[r][c]) {
                    2 -> accent
                    1 -> KairoColors.Text
                    else -> KairoColors.Text.copy(alpha = 0.14f)
                }
                drawCircle(color = color, radius = radius, center = center)
            }
        }
    }
}

@Composable
fun KairoHeader(
    offlineMode: Boolean,
    hasAppUpdate: Boolean = false,
    onBrandClick: () -> Unit,
    onOfflineToggle: () -> Unit,
    onSearchClick: () -> Unit,
    onSettingsClick: () -> Unit,
) {
    val accent = LocalKairoAccent.current
    val lowPower = LocalKairoLowPower.current
    val knobOffset by animateDpAsState(
        targetValue = if (offlineMode) 22.dp else 0.dp,
        animationSpec = if (lowPower) snap() else tween(180),
        label = "offline_pill_knob",
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(KairoColors.Bg)
            .statusBarsPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                modifier = Modifier
                    .defaultMinSize(minWidth = 44.dp, minHeight = 44.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(onClick = onBrandClick)
                    .padding(vertical = 8.dp, horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                KairoDotLogo()
                Text(
                    text = "KAIRO",
                    fontFamily = SilkscreenFamily,
                    fontSize = 16.sp,
                    letterSpacing = 1.6.sp,
                    color = KairoColors.Text,
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // Hardware pill switch with state icon + TalkBack semantics:
                // Dark knob (left) = Online | Accent knob (right) = Offline
                Box(
                    modifier = Modifier
                        .defaultMinSize(minWidth = 52.dp, minHeight = 44.dp)
                        .clip(RoundedCornerShape(22.dp))
                        .semantics(mergeDescendants = true) {
                            role = Role.Switch
                            contentDescription = "Modo offline"
                            stateDescription = if (offlineMode) "Ativado" else "Desativado"
                        }
                        .clickable(onClick = onOfflineToggle),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .width(50.dp)
                            .height(28.dp)
                            .clip(CircleShape)
                            .background(if (offlineMode) accent.copy(alpha = 0.20f) else KairoColors.Surface)
                            .border(
                                width = 1.dp,
                                color = if (offlineMode) accent else KairoColors.LineStrong,
                                shape = CircleShape,
                            )
                            .padding(3.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        Icon(
                            imageVector = if (offlineMode) Icons.Outlined.CloudOff else Icons.Outlined.Wifi,
                            contentDescription = null,
                            tint = if (offlineMode) KairoColors.Text else KairoColors.Muted,
                            modifier = Modifier
                                .align(if (offlineMode) Alignment.CenterStart else Alignment.CenterEnd)
                                .padding(horizontal = 4.dp)
                                .size(12.dp),
                        )
                        Box(
                            modifier = Modifier
                                .offset(x = knobOffset)
                                .size(20.dp)
                                .clip(CircleShape)
                                .background(if (offlineMode) accent else Color(0xFF0A0A0D))
                                .border(
                                    width = 1.dp,
                                    color = if (offlineMode) accent else KairoColors.LineStrong,
                                    shape = CircleShape,
                                ),
                        )
                    }
                }

                // Busca Global (Omni-Search) — SPEC §3
                HeaderIconButton(onClick = onSearchClick) {
                    Icon(
                        imageVector = Icons.Outlined.Search,
                        contentDescription = "Busca Global",
                        tint = KairoColors.Text,
                        modifier = Modifier.size(18.dp),
                    )
                }

                HeaderIconButton(onClick = onSettingsClick) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Outlined.Settings,
                            contentDescription = if (hasAppUpdate) "Ajustes, atualização disponível" else "Ajustes",
                            tint = KairoColors.Text,
                            modifier = Modifier.size(18.dp),
                        )
                        if (hasAppUpdate) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .offset(x = 2.dp, y = (-2).dp)
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(KairoColors.SavedGreen),
                            )
                        }
                    }
                }
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(KairoColors.Line),
        )
    }
}

@Composable
fun Modifier.kairoFocusRing(
    shape: Shape = RoundedCornerShape(10.dp),
    borderWidth: Dp = 2.dp,
): Modifier {
    var focused by remember { mutableStateOf(false) }
    val accent = LocalKairoAccent.current
    return this
        .onFocusChanged { focused = it.isFocused || it.hasFocus }
        .then(if (focused) Modifier.border(borderWidth, accent, shape) else Modifier)
}

@Composable
fun HeaderIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Box(
        modifier = modifier
            .size(44.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(KairoColors.Surface)
            .border(1.dp, KairoColors.Line, RoundedCornerShape(10.dp))
            .kairoFocusRing(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}

@Composable
fun OfflineBanner(usedFormatted: String, isNetworkOnline: Boolean) {
    val accent = LocalKairoAccent.current
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(KairoColors.Surface)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = if (isNetworkOnline) "MODO OFFLINE ATIVO" else "SEM REDE · OFFLINE AUTO",
                fontFamily = JetBrainsMonoFamily,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = KairoColors.Text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = "$usedFormatted em disco",
                fontFamily = JetBrainsMonoFamily,
                fontSize = 12.sp,
                color = KairoColors.Muted,
                maxLines = 1,
                softWrap = false,
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(accent),
        )
    }
}

@Composable
fun KairoBadge(
    text: String,
    hot: Boolean = false,
    saved: Boolean = false,
    error: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val accent = LocalKairoAccent.current
    val bg = when {
        error -> KairoColors.ErrorBg
        hot -> accent.copy(alpha = 0.16f)
        saved -> KairoColors.SavedBg
        else -> KairoColors.Surface2
    }
    val border = when {
        error -> KairoColors.ErrorBorder
        hot -> accent
        saved -> KairoColors.SavedBorder
        else -> KairoColors.Line
    }
    val fg = when {
        error -> KairoColors.ErrorText
        saved -> KairoColors.SavedGreen
        hot -> KairoColors.Text
        else -> KairoColors.Muted
    }
    Text(
        text = text.uppercase(),
        fontFamily = JetBrainsMonoFamily,
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        color = fg,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(6.dp))
            .padding(horizontal = 6.dp, vertical = 3.dp),
    )
}

@Composable
fun KairoSectionHeader(title: String, meta: String, modifier: Modifier = Modifier) {
    val fontScale = LocalDensity.current.fontScale.coerceAtLeast(1f)
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val effectiveDp = maxWidth.value / fontScale
        val charBudget = ((effectiveDp - 44f) / 8.5f).toInt().coerceAtLeast(0)
        val singleRowFits = meta.isNotBlank() &&
            effectiveDp >= 260f &&
            (title.length + meta.length) <= charBudget

        if (meta.isBlank()) {
            Text(
                text = title,
                fontFamily = InterFamily,
                fontWeight = FontWeight.SemiBold,
                fontSize = 15.sp,
                color = KairoColors.Text,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() },
            )
        } else if (singleRowFits) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                Text(
                    text = title,
                    fontFamily = InterFamily,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 15.sp,
                    color = KairoColors.Text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .semantics { heading() },
                )
                Text(
                    text = meta,
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 12.sp,
                    color = KairoColors.Muted,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        } else {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = title,
                    fontFamily = InterFamily,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 15.sp,
                    color = KairoColors.Text,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.semantics { heading() },
                )
                Text(
                    text = meta,
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 12.sp,
                    color = KairoColors.Muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
fun KairoProgressBar(percent: Int, modifier: Modifier = Modifier) {
    val accent = LocalKairoAccent.current
    val clamped = percent.coerceIn(0, 100) / 100f
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(3.dp)
            .clip(RoundedCornerShape(2.dp))
            .background(KairoColors.Line),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(clamped)
                .height(3.dp)
                .background(accent),
        )
    }
}

@Composable
fun KairoMiniPlayer(
    audio: AudioSessionState,
    onOpenMusic: () -> Unit,
    onTogglePlay: () -> Unit,
    onNext: () -> Unit,
    modifier: Modifier = Modifier,
    progressFlow: StateFlow<PlaybackProgress>? = null,
    onReturnToVideo: (() -> Unit)? = null,
    onPrev: (() -> Unit)? = null,
    onCollapse: (() -> Unit)? = null,
) {
    val track = audio.currentTrack ?: return
    val isBackgroundVideo = track.source.equals("youtube", ignoreCase = true)
    val accent = LocalKairoAccent.current
    val lowPower = LocalKairoLowPower.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val dragY = remember { Animatable(0f) }
    val dragX = remember { Animatable(0f) }
    val collapseThresholdPx = with(density) { 36.dp.toPx() }
    val maxDragDownPx = with(density) { 120.dp.toPx() }
    val swipeThresholdPx = with(density) { 56.dp.toPx() }

    val angle = if (audio.isPlaying && !lowPower) {
        val transition = rememberInfiniteTransition(label = "disc")
        val anim by transition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 5000, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "disc_angle",
        )
        anim
    } else {
        0f
    }

    val shortCodec = audio.codecLabel.substringBefore(" · ").ifBlank { "ÁUDIO" }
    val codecPill = if (audio.hifiFallbackNote != null) "$shortCodec · Padrão" else shortCodec

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .graphicsLayer {
                if (!lowPower) {
                    translationY = dragY.value
                    translationX = dragX.value
                    alpha = (1f - (dragY.value / (maxDragDownPx * 1.4f))).coerceIn(0.45f, 1f)
                }
            }
            .then(
                if (onCollapse != null) {
                    Modifier.pointerInput(onCollapse, lowPower) {
                        var accY = 0f
                        detectVerticalDragGestures(
                            onDragStart = {
                                accY = 0f
                                if (!lowPower) scope.launch { dragY.stop() }
                            },
                            onVerticalDrag = { _, dragAmount ->
                                accY = (accY + dragAmount).coerceIn(0f, maxDragDownPx)
                                if (!lowPower) {
                                    scope.launch { dragY.snapTo(accY) }
                                }
                            },
                            onDragEnd = {
                                val current = if (lowPower) accY else dragY.value
                                if (current >= collapseThresholdPx) {
                                    // Não volta para 0 antes de esconder: o "pulo" de volta ao topo seguido
                                    // da saída deixava o gesto travado. A saída continua de onde o dedo soltou;
                                    // ao reaparecer o componente é recriado com dragY = 0.
                                    onCollapse()
                                } else if (!lowPower) {
                                    scope.launch {
                                        dragY.animateTo(
                                            0f,
                                            spring(
                                                dampingRatio = Spring.DampingRatioNoBouncy,
                                                stiffness = Spring.StiffnessMedium,
                                            ),
                                        )
                                    }
                                }
                                accY = 0f
                            },
                            onDragCancel = {
                                accY = 0f
                                scope.launch {
                                    if (lowPower) dragY.snapTo(0f)
                                    else dragY.animateTo(0f, spring(stiffness = Spring.StiffnessMedium))
                                }
                            },
                        )
                    }
                } else {
                    Modifier
                },
            )
            .pointerInput(onPrev, onNext, lowPower) {
                var accX = 0f
                detectHorizontalDragGestures(
                    onDragStart = {
                        accX = 0f
                        if (!lowPower) scope.launch { dragX.stop() }
                    },
                    onHorizontalDrag = { _, dragAmount ->
                        accX = (accX + dragAmount).coerceIn(-swipeThresholdPx * 1.4f, swipeThresholdPx * 1.4f)
                        if (!lowPower) {
                            scope.launch { dragX.snapTo(accX * 0.45f) }
                        }
                    },
                    onDragEnd = {
                        if (accX <= -swipeThresholdPx) {
                            onNext()
                        } else if (accX >= swipeThresholdPx && onPrev != null) {
                            onPrev()
                        }
                        accX = 0f
                        scope.launch {
                            if (lowPower) dragX.snapTo(0f)
                            else dragX.animateTo(0f, spring(stiffness = Spring.StiffnessMedium))
                        }
                    },
                    onDragCancel = {
                        accX = 0f
                        scope.launch {
                            if (lowPower) dragX.snapTo(0f)
                            else dragX.animateTo(0f, spring(stiffness = Spring.StiffnessMedium))
                        }
                    },
                )
            }
            .clip(RoundedCornerShape(14.dp))
            .background(KairoColors.Surface.copy(alpha = 0.96f))
            .border(1.dp, KairoColors.LineStrong, RoundedCornerShape(14.dp))
            .clickable(onClick = onOpenMusic),
    ) {
        if (onCollapse != null) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 5.dp),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .width(28.dp)
                        .height(2.5.dp)
                        .clip(RoundedCornerShape(99.dp))
                        .background(KairoColors.LineStrong),
                )
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // Spinning dot-disc
            Canvas(modifier = Modifier.size(34.dp)) {
                val rot = if (audio.isPlaying) angle else 0f
                rotate(rot) {
                    drawCircle(
                        color = KairoColors.LineStrong,
                        radius = size.minDimension / 2f - 1.dp.toPx(),
                        style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.2.dp.toPx()),
                    )
                    drawCircle(
                        color = KairoColors.Muted,
                        radius = 2.dp.toPx(),
                        center = Offset(size.width / 2f, 4.dp.toPx()),
                    )
                }
                drawCircle(color = accent, radius = 5.dp.toPx())
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = track.title,
                    fontFamily = InterFamily,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.sp,
                    color = KairoColors.Text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val status = when {
                    audio.error != null -> "ERRO"
                    audio.isBuffering -> "CARREGANDO"
                    isBackgroundVideo && audio.isPlaying -> "VÍDEO · 2º PLANO"
                    audio.isPlaying -> "TOCANDO"
                    audio.pausedByVideo -> "PAUSADO (VÍDEO)"
                    isBackgroundVideo -> "VÍDEO PAUSADO"
                    else -> "PAUSADO"
                }
                Text(
                    text = "${track.artist} · $status · $codecPill",
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 12.sp,
                    color = KairoColors.Muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                if (isBackgroundVideo && onReturnToVideo != null) {
                    Box(
                        modifier = Modifier
                            .defaultMinSize(minWidth = 44.dp, minHeight = 44.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(accent.copy(alpha = 0.18f))
                            .border(1.dp, accent, RoundedCornerShape(10.dp))
                            .clickable(onClick = onReturnToVideo)
                            .padding(horizontal = 10.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "VÍDEO",
                            fontFamily = JetBrainsMonoFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            color = KairoColors.Text,
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .defaultMinSize(minWidth = 44.dp, minHeight = 44.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(KairoColors.Text)
                        .semantics {
                            role = Role.Button
                            contentDescription = if (audio.isPlaying) "Pausar áudio" else "Reproduzir áudio"
                        }
                        .clickable(onClick = onTogglePlay)
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = if (audio.isPlaying) "PAUSE" else "PLAY",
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
                        .clickable(onClick = onNext),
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
        // Thin live track progress bar isolated in its own composable to avoid parent recompositions
        MiniPlayerProgressBar(
            progressFlow = progressFlow,
            fallbackAudio = audio,
            accent = accent,
        )
    }
}

@Composable
private fun MiniPlayerProgressBar(
    progressFlow: StateFlow<PlaybackProgress>?,
    fallbackAudio: AudioSessionState,
    accent: Color,
) {
    val liveProgress = if (progressFlow != null) progressFlow.collectAsState().value else null
    val positionMs = liveProgress?.positionMs ?: fallbackAudio.positionMs
    val durationMs = liveProgress?.durationMs?.takeIf { it > 0L } ?: fallbackAudio.durationMs
    val progressFraction = if (durationMs > 0L) {
        (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(2.dp)
            .background(KairoColors.Line),
    ) {
        if (progressFraction > 0f) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(progressFraction)
                    .height(2.dp)
                    .background(accent),
            )
        }
    }
}

@Composable
fun KairoBottomNav(
    activeTab: KairoTab,
    offlineMode: Boolean,
    offlineCounts: Map<KairoTab, Int>,
    onTapTab: (KairoTab) -> Unit,
    onOpenOmniSearch: () -> Unit,
    hasHiddenMiniPlayer: Boolean = false,
    onExpandMiniPlayer: (() -> Unit)? = null,
) {
    val accent = LocalKairoAccent.current
    val density = LocalDensity.current
    val pullThresholdPx = with(density) { 28.dp.toPx() }
    var lastTapTab by remember { mutableStateOf<KairoTab?>(null) }
    var lastTapTimeMs by remember { mutableLongStateOf(0L) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(KairoColors.Bg)
            .then(
                if (hasHiddenMiniPlayer && onExpandMiniPlayer != null) {
                    Modifier.pointerInput(hasHiddenMiniPlayer, onExpandMiniPlayer) {
                        var pullUpAcc = 0f
                        detectVerticalDragGestures(
                            onDragStart = { pullUpAcc = 0f },
                            onVerticalDrag = { _, dragAmount ->
                                if (dragAmount < 0f) {
                                    pullUpAcc += abs(dragAmount)
                                    if (pullUpAcc >= pullThresholdPx) {
                                        pullUpAcc = 0f
                                        onExpandMiniPlayer()
                                    }
                                }
                            },
                            onDragEnd = { pullUpAcc = 0f },
                            onDragCancel = { pullUpAcc = 0f },
                        )
                    }
                } else {
                    Modifier
                },
            )
            .navigationBarsPadding(),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(KairoColors.Line),
        )
        if (hasHiddenMiniPlayer && onExpandMiniPlayer != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onExpandMiniPlayer)
                    .semantics {
                        role = Role.Button
                        contentDescription = "Puxar ou tocar para mostrar o miniplayer"
                    }
                    .padding(top = 5.dp, bottom = 2.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .width(34.dp)
                        .height(3.dp)
                        .clip(RoundedCornerShape(99.dp))
                        .background(accent.copy(alpha = 0.85f)),
                )
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 6.dp),
        ) {
            KairoTab.entries.forEach { tab ->
                val isActive = tab == activeTab
                val dimmed = OfflineTabPolicy.isTabDimmed(offlineMode, tab, offlineCounts)
                val count = offlineCounts[tab] ?: 0
                val icon = tabIcon(tab, isActive)

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 56.dp)
                        .alpha(if (dimmed) 0.35f else 1f)
                        .semantics(mergeDescendants = true) {
                            role = Role.Tab
                            selected = isActive
                            if (offlineMode && tab != KairoTab.HOME) {
                                stateDescription = if (count > 0) "$count itens offline" else "Sem itens offline"
                            }
                        }
                        .kairoFocusRing(RoundedCornerShape(10.dp))
                        .clickable {
                            val now = System.currentTimeMillis()
                            if (isActive && tab == lastTapTab && now - lastTapTimeMs < 400L) {
                                // Toque duplo apenas na aba já ativa abre a Busca Global (SPEC §3)
                                lastTapTab = null
                                lastTapTimeMs = 0L
                                onOpenOmniSearch()
                            } else {
                                lastTapTab = if (isActive) tab else null
                                lastTapTimeMs = if (isActive) now else 0L
                                onTapTab(tab)
                            }
                        }
                        .padding(vertical = 4.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    if (isActive) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .width(20.dp)
                                .height(2.dp)
                                .background(accent, RoundedCornerShape(2.dp)),
                        )
                    }
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            tint = if (isActive) KairoColors.Text else KairoColors.Muted,
                            modifier = Modifier.size(19.dp),
                        )
                        Text(
                            text = tab.label,
                            fontFamily = InterFamily,
                            fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Medium,
                            fontSize = 12.sp,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                            color = if (isActive) KairoColors.Text else KairoColors.Muted,
                        )
                    }
                    if (offlineMode && count > 0 && tab != KairoTab.HOME) {
                        Text(
                            text = count.toString(),
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 12.sp,
                            color = KairoColors.Text,
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(top = 2.dp, end = 10.dp)
                                .clip(CircleShape)
                                .background(KairoColors.Surface2)
                                .border(1.dp, accent, CircleShape)
                                .padding(horizontal = 4.dp),
                        )
                    }
                }
            }
        }
    }
}

private fun tabIcon(tab: KairoTab, isActive: Boolean): ImageVector = when (tab) {
    KairoTab.OTAKU -> if (isActive) Icons.Filled.AutoStories else Icons.Outlined.AutoStories
    KairoTab.CINE -> if (isActive) Icons.Filled.Movie else Icons.Outlined.Movie
    KairoTab.HOME -> if (isActive) Icons.Filled.Home else Icons.Outlined.Home
    KairoTab.YOUTUBE -> if (isActive) Icons.Filled.SmartDisplay else Icons.Outlined.SmartDisplay
    KairoTab.MUSIC -> if (isActive) Icons.Filled.MusicNote else Icons.Outlined.MusicNote
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PosterArtCard(
    title: String,
    subtitle: String,
    imageUrl: String?,
    topLeftBadge: String? = null,
    topLeftHot: Boolean = false,
    topLeftSaved: Boolean = false,
    bottomLeftBadge: String? = null,
    isFavorite: Boolean = false,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    onImageError: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val lowPower = LocalKairoLowPower.current
    val imageRequest = remember(imageUrl, lowPower, context) {
        imageUrl?.takeIf { it.isNotBlank() }?.let { url ->
            ImageRequest.Builder(context)
                .data(url)
                .size(360, 480)
                .crossfade(!lowPower)
                .build()
        }
    }
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(KairoColors.Surface)
            .border(1.dp, KairoColors.Line, RoundedCornerShape(14.dp))
            .kairoFocusRing(RoundedCornerShape(14.dp))
            .then(
                if (onLongClick != null) {
                    Modifier.combinedClickable(
                        onClick = onClick,
                        onLongClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            onLongClick()
                        },
                    )
                } else {
                    Modifier.clickable(onClick = onClick)
                },
            ),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(3f / 4f)
                .background(
                    Brush.linearGradient(
                        listOf(Color(0xFF17171D), Color(0xFF09090B)),
                    ),
                ),
        ) {
            var imageLoadFailed by remember(imageUrl) { mutableStateOf(false) }
            if (imageRequest != null && !imageLoadFailed) {
                AsyncImage(
                    model = imageRequest,
                    contentDescription = title,
                    contentScale = ContentScale.Crop,
                    onError = {
                        imageLoadFailed = true
                        onImageError?.invoke()
                    },
                    modifier = Modifier.fillMaxSize(),
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                listOf(
                                    Color.Black.copy(alpha = 0.25f),
                                    Color.Transparent,
                                    Color.Black.copy(alpha = 0.65f),
                                ),
                            ),
                        ),
                )
            } else {
                val initials = title.trim().split(Regex("\\s+"))
                    .filter { it.isNotBlank() }
                    .take(2)
                    .joinToString("") { it.take(1).uppercase() }
                    .ifBlank { "K" }
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = initials,
                        fontFamily = JetBrainsMonoFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 22.sp,
                        color = KairoColors.Muted.copy(alpha = 0.55f),
                    )
                }
            }
            if (!topLeftBadge.isNullOrBlank()) {
                KairoBadge(
                    text = topLeftBadge,
                    hot = topLeftHot,
                    saved = topLeftSaved,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(8.dp),
                )
            }
            if (isFavorite) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(8.dp)
                        .size(24.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.68f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Filled.Favorite,
                        contentDescription = "Favorito",
                        tint = LocalKairoAccent.current,
                        modifier = Modifier.size(13.dp),
                    )
                }
            }
        }
        Column(modifier = Modifier.padding(10.dp)) {
            Text(
                text = title,
                fontFamily = InterFamily,
                fontWeight = FontWeight.SemiBold,
                fontSize = 13.sp,
                lineHeight = 16.sp,
                color = KairoColors.Text,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(modifier = Modifier.height(3.dp))
            Text(
                text = subtitle,
                fontFamily = JetBrainsMonoFamily,
                fontSize = 12.sp,
                color = KairoColors.Muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!bottomLeftBadge.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(6.dp))
                KairoBadge(text = bottomLeftBadge)
            }
        }
    }
}

@kotlin.OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KairoPullRefreshContainer(
    enabled: Boolean,
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    if (enabled) {
        PullToRefreshBox(
            isRefreshing = isRefreshing,
            onRefresh = onRefresh,
            modifier = modifier.fillMaxSize(),
        ) {
            content()
        }
    } else {
        Box(modifier = modifier.fillMaxSize()) {
            content()
        }
    }
}

@Composable
fun EmptyBox(
    message: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val accent = LocalKairoAccent.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .border(1.dp, KairoColors.LineStrong, RoundedCornerShape(14.dp))
            .background(KairoColors.Bg)
            .padding(horizontal = 16.dp, vertical = 22.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = message,
            fontFamily = InterFamily,
            fontSize = 13.sp,
            color = KairoColors.Muted,
        )
        if (!actionLabel.isNullOrBlank() && onAction != null) {
            Box(
                modifier = Modifier
                    .defaultMinSize(minWidth = 44.dp, minHeight = 44.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(accent.copy(alpha = 0.16f))
                    .border(1.dp, accent, RoundedCornerShape(10.dp))
                    .clickable(onClick = onAction)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = actionLabel,
                    fontFamily = JetBrainsMonoFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp,
                    color = KairoColors.Text,
                )
            }
        }
    }
}

fun formatBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 MB"
    val mb = bytes / (1024.0 * 1024.0)
    return if (mb >= 1024.0) {
        "%.1f GB".format(mb / 1024.0)
    } else {
        "%.0f MB".format(mb)
    }
}

@Composable
fun KairoToastPill(
    message: String?,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    isError: Boolean = false,
) {
    if (message.isNullOrBlank()) return
    val accent = if (isError) KairoColors.ErrorText else LocalKairoAccent.current
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(KairoColors.Surface2.copy(alpha = 0.96f))
            .border(1.dp, accent.copy(alpha = 0.7f), RoundedCornerShape(10.dp))
            .clickable(onClick = onDismiss)
            .padding(horizontal = 14.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(accent),
        )
        Text(
            text = message,
            fontFamily = JetBrainsMonoFamily,
            fontSize = 12.sp,
            color = KairoColors.Text,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        if (isError) {
            Text(
                text = "FECHAR",
                fontFamily = JetBrainsMonoFamily,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = KairoColors.ErrorText,
            )
        }
    }
}

@Composable
fun KairoConfirmDialog(
    title: String,
    message: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = KairoColors.Surface,
        titleContentColor = KairoColors.Text,
        textContentColor = KairoColors.Muted,
        shape = RoundedCornerShape(14.dp),
        title = {
            Text(
                text = title,
                fontFamily = InterFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 17.sp,
                color = KairoColors.Text,
            )
        },
        text = {
            Text(
                text = message,
                fontFamily = InterFamily,
                fontSize = 14.sp,
                lineHeight = 20.sp,
                color = KairoColors.Muted,
            )
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onDismiss()
                    onConfirm()
                },
                colors = ButtonDefaults.textButtonColors(
                    containerColor = KairoColors.ErrorBg,
                    contentColor = KairoColors.ErrorText,
                ),
                modifier = Modifier.defaultMinSize(minWidth = 44.dp, minHeight = 44.dp),
            ) {
                Text(
                    text = confirmLabel,
                    fontFamily = JetBrainsMonoFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp,
                )
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                colors = ButtonDefaults.textButtonColors(
                    contentColor = KairoColors.Text,
                ),
                modifier = Modifier.defaultMinSize(minWidth = 44.dp, minHeight = 44.dp),
            ) {
                Text(
                    text = "Cancelar",
                    fontFamily = JetBrainsMonoFamily,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 12.sp,
                )
            }
        },
    )
}
