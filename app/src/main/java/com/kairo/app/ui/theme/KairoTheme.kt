package com.kairo.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.kairo.app.R
import com.kairo.app.model.KairoAccent

object KairoColors {
    val Bg = Color(0xFF000000)
    val Surface = Color(0xFF0B0B0D)
    val Surface2 = Color(0xFF141418)
    val Line = Color(0xFF1E1E24)
    val LineStrong = Color(0xFF32323B)
    val Text = Color(0xFFF4F4F6)
    val Muted = Color(0xFF84848F)
    val Skeleton = Color(0xFF0F0F12)
    val AccentRed = Color(0xFFD71921)
    val AccentOrange = Color(0xFFFF5500)
    val SavedGreen = Color(0xFF8EE0AD)
    val SavedBorder = Color(0xFF2F5E42)
    val SavedBg = Color(0x2E2F5E42)
}

val InterFamily = FontFamily(
    Font(R.font.inter_regular, FontWeight.Normal),
    Font(R.font.inter_medium, FontWeight.Medium),
    Font(R.font.inter_semibold, FontWeight.SemiBold),
    Font(R.font.inter_bold, FontWeight.Bold),
)

val JetBrainsMonoFamily = FontFamily(
    Font(R.font.jetbrains_mono_regular, FontWeight.Normal),
    Font(R.font.jetbrains_mono_medium, FontWeight.Medium),
    Font(R.font.jetbrains_mono_semibold, FontWeight.SemiBold),
)

val SilkscreenFamily = FontFamily(
    Font(R.font.silkscreen_regular, FontWeight.Normal),
    Font(R.font.silkscreen_bold, FontWeight.Bold),
)

val LocalKairoAccent = staticCompositionLocalOf { KairoColors.AccentRed }
val LocalKairoLowPower = staticCompositionLocalOf { false }

private val KairoTypography = Typography(
    titleLarge = TextStyle(fontFamily = InterFamily, fontWeight = FontWeight.Bold, fontSize = 18.sp),
    titleMedium = TextStyle(fontFamily = InterFamily, fontWeight = FontWeight.SemiBold, fontSize = 15.sp),
    titleSmall = TextStyle(fontFamily = InterFamily, fontWeight = FontWeight.SemiBold, fontSize = 14.sp),
    bodyLarge = TextStyle(fontFamily = InterFamily, fontWeight = FontWeight.Normal, fontSize = 14.sp),
    bodyMedium = TextStyle(fontFamily = InterFamily, fontWeight = FontWeight.Normal, fontSize = 13.sp),
    bodySmall = TextStyle(fontFamily = InterFamily, fontWeight = FontWeight.Normal, fontSize = 12.sp),
    labelMedium = TextStyle(fontFamily = JetBrainsMonoFamily, fontWeight = FontWeight.Medium, fontSize = 11.sp),
    labelSmall = TextStyle(fontFamily = JetBrainsMonoFamily, fontWeight = FontWeight.SemiBold, fontSize = 10.sp),
)

@Composable
fun KairoTheme(
    accent: KairoAccent = KairoAccent.RED,
    lowPower: Boolean = false,
    content: @Composable () -> Unit,
) {
    val accentColor = Color(accent.hex)
    val scheme = darkColorScheme(
        primary = accentColor,
        onPrimary = KairoColors.Text,
        background = KairoColors.Bg,
        onBackground = KairoColors.Text,
        surface = KairoColors.Surface,
        onSurface = KairoColors.Text,
        surfaceVariant = KairoColors.Surface2,
        onSurfaceVariant = KairoColors.Muted,
        outline = KairoColors.Line,
        outlineVariant = KairoColors.LineStrong,
    )
    CompositionLocalProvider(
        LocalKairoAccent provides accentColor,
        LocalKairoLowPower provides lowPower,
    ) {
        MaterialTheme(
            colorScheme = scheme,
            typography = KairoTypography,
            content = content,
        )
    }
}
