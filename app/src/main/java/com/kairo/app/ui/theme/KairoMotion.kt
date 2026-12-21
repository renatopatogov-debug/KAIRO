package com.kairo.app.ui.theme

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.FloatState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay

/** Tempos e curvas de animação do app, num lugar só. */
object KairoMotion {
    /** Saídas: o que vai embora sai rápido. */
    const val EXIT_MS = 130

    /** Entradas e trocas de estado. */
    const val ENTER_MS = 180

    /** Superfícies grandes (player em tela cheia). */
    const val SHEET_MS = 260

    /** Mola única para o que volta ao lugar depois de um gesto. */
    fun <T> gesture(): SpringSpec<T> = spring(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = Spring.StiffnessMediumLow,
    )
}

/** Intervalo dos giros decorativos (~15 quadros/s). */
private const val DECOR_FRAME_MS = 66L

/**
 * Ângulo (0..[range]) de um movimento decorativo contínuo. Avança em passos, em vez de a cada quadro
 * da tela, para não prender o painel na taxa máxima, e para quando o app não está em primeiro plano.
 * Leia o valor só dentro do desenho (Canvas/graphicsLayer) para não recompor nada.
 */
@Composable
fun rememberKairoLoop(running: Boolean, periodMs: Int, range: Float = 360f): FloatState {
    val value = remember { mutableFloatStateOf(0f) }
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(running, periodMs, range, owner) {
        if (!running) return@LaunchedEffect
        val step = range * DECOR_FRAME_MS / periodMs
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                delay(DECOR_FRAME_MS)
                value.floatValue = (value.floatValue + step) % range
            }
        }
    }
    return value
}

/**
 * Painel que sobe de baixo. O conteúdo é montado fora da tela antes de o movimento começar, para o
 * custo da primeira composição não virar um salto no meio da subida.
 */
@Composable
fun KairoSheetOverlay(visible: Boolean, lowPower: Boolean, content: @Composable () -> Unit) {
    val offset = remember { Animatable(if (visible) 0f else 1f) }
    var mounted by remember { mutableStateOf(visible) }
    LaunchedEffect(visible, lowPower) {
        if (visible) {
            mounted = true
            if (lowPower) {
                offset.snapTo(0f)
            } else {
                // Dois quadros: um compõe o conteúdo, outro o desenha.
                withFrameNanos { }
                withFrameNanos { }
                offset.animateTo(0f, tween(KairoMotion.SHEET_MS))
            }
        } else if (mounted) {
            if (!lowPower) offset.animateTo(1f, tween(KairoMotion.ENTER_MS))
            offset.snapTo(1f)
            mounted = false
        }
    }
    if (mounted) {
        Box(Modifier.graphicsLayer { translationY = offset.value * size.height }) {
            content()
        }
    }
}
