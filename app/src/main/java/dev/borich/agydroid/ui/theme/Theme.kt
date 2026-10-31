package dev.borich.agydroid.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import dev.borich.agydroid.settings.AppTheme

// Drift Shell RS Design System Palette (from drift-shell-rs DESIGN.md)
val DriftBg = Color(0xFF0A0B0E)       // panel: deep graphite, 0.97 opacity
val DriftCard = Color(0xFF13151A)     // card: panels, buttons, cards
val DriftCardHi = Color(0xFF191C24)   // card_hi: nested cards, active segments
val DriftBorder = Color(0xFF23262E)   // line: 1px crisp borders
val DriftText = Color(0xFFE8EAF0)     // text: primary white/silver
val DriftMuted = Color(0xFF7E8594)    // muted: secondary labels, hints
val DriftAccent = Color(0xFF7AA2F7)   // accent: nordic blue accent
val DriftOnAccent = Color(0xFF0A0B0E) // on_accent: dark text on accent
val DriftDanger = Color(0xFFDC4646)   // danger: red for errors/stops

// Theme mapping: Drift Shell RS defaults
val BgDark = DriftBg
val SurfaceDark = DriftCard
val SurfaceVariantDark = DriftCardHi
val BorderDark = DriftBorder

// Light Theme colors
val BgLight = Color(0xFFF4F5F8)
val SurfaceLight = Color(0xFFFFFFFF)
val SurfaceVariantLight = Color(0xFFE8EBF2)
val BorderLight = Color(0xFFD3D7E3)

val GeminiBlue = DriftAccent
val GeminiPurple = Color(0xFFBB9AF7)
val GeminiCyan = DriftAccent
val GeminiAmber = Color(0xFFE0AF68)

val TextPrimary = DriftText
val TextSecondary = DriftMuted
val TextMuted = DriftMuted

val TextPrimaryLight = Color(0xFF0F172A)
val TextSecondaryLight = Color(0xFF475569)
val TextMutedLight = Color(0xFF94A3B8)

val GeminiGradient = Brush.horizontalGradient(
    colors = listOf(DriftAccent, Color(0xFFBB9AF7), DriftAccent)
)

val DarkColorScheme = darkColorScheme(
    primary = DriftAccent,
    secondary = DriftCardHi,
    tertiary = DriftAccent,
    background = DriftBg,
    surface = DriftCard,
    surfaceVariant = DriftCardHi,
    onPrimary = DriftOnAccent,
    onSecondary = DriftText,
    onBackground = DriftText,
    onSurface = DriftText,
    outline = DriftBorder
)

val LightColorScheme = lightColorScheme(
    primary = GeminiBlue,
    secondary = GeminiPurple,
    tertiary = GeminiCyan,
    background = BgLight,
    surface = SurfaceLight,
    surfaceVariant = SurfaceVariantLight,
    onPrimary = Color.White,
    onSecondary = Color.White,
    onBackground = TextPrimaryLight,
    onSurface = TextPrimaryLight,
    outline = BorderLight
)

data class AppColors(
    val bg: Color,
    val surface: Color,
    val surfaceVariant: Color,
    val border: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val isDark: Boolean
)

val LocalAppColors = staticCompositionLocalOf {
    AppColors(
        bg = BgDark,
        surface = SurfaceDark,
        surfaceVariant = SurfaceVariantDark,
        border = BorderDark,
        textPrimary = TextPrimary,
        textSecondary = TextSecondary,
        textMuted = TextMuted,
        isDark = true
    )
}

@Composable
fun AgyDroidTheme(
    appTheme: AppTheme = AppTheme.DARK,
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    val isDark = when (appTheme) {
        AppTheme.DARK -> true
        AppTheme.LIGHT -> false
        AppTheme.SYSTEM -> isSystemInDarkTheme()
    }

    val context = LocalContext.current
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            if (isDark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        isDark -> DarkColorScheme
        else -> LightColorScheme
    }

    val appColors = if (isDark) {
        AppColors(
            bg = colorScheme.background,
            surface = colorScheme.surface,
            surfaceVariant = colorScheme.surfaceVariant,
            border = colorScheme.outline,
            textPrimary = colorScheme.onBackground,
            textSecondary = TextSecondary,
            textMuted = TextMuted,
            isDark = true
        )
    } else {
        AppColors(
            bg = colorScheme.background,
            surface = colorScheme.surface,
            surfaceVariant = colorScheme.surfaceVariant,
            border = colorScheme.outline,
            textPrimary = colorScheme.onBackground,
            textSecondary = TextSecondaryLight,
            textMuted = TextMutedLight,
            isDark = false
        )
    }

    CompositionLocalProvider(
        LocalAppColors provides appColors
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            content = content
        )
    }
}
