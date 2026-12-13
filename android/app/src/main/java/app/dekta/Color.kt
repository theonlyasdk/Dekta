package app.dekta

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver

@Immutable
data class DektaColorTokens(
    val background: Color,
    val surface: Color,
    val surfacePressed: Color,
    val outline: Color,
    val onSurface: Color,
    val onSurfaceVariant: Color,
    val accent: Color,
    val accentContainer: Color,
    val onAccent: Color,
    val warning: Color,
    val danger: Color,
)

private val LightAccent = Color(0xFF2B6BE4)
private val LightSurface = Color(0xFFFFFFFF)
private val DarkAccent = Color(0xFF7AA7FF)
private val DarkSurface = Color(0xFF1F1F21)

val LightDektaTokens = DektaColorTokens(
    background = Color(0xFFF3F4F6),
    surface = LightSurface,
    surfacePressed = Color(0xFFE8EAEE),
    outline = Color(0xFFD9DBDF),
    onSurface = Color(0xFF1B1C1F),
    onSurfaceVariant = Color(0xFF5F6368),
    accent = LightAccent,
    accentContainer = LightAccent.copy(alpha = 0.14f).compositeOver(LightSurface),
    onAccent = Color(0xFFFFFFFF),
    warning = Color(0xFFB26A00),
    danger = Color(0xFFD93025),
)

val DarkDektaTokens = DektaColorTokens(
    background = Color(0xFF0F0F10),
    surface = DarkSurface,
    surfacePressed = Color(0xFF2A2A2D),
    outline = Color(0xFF3A3A3C),
    onSurface = Color(0xFFECECEC),
    onSurfaceVariant = Color(0xFFA6A6A8),
    accent = DarkAccent,
    accentContainer = DarkAccent.copy(alpha = 0.14f).compositeOver(DarkSurface),
    onAccent = Color(0xFF0B1F44),
    warning = Color(0xFFF2B35B),
    danger = Color(0xFFF28B82),
)

val LocalDektaColors = staticCompositionLocalOf { DarkDektaTokens }

const val WARNING_THRESHOLD = 0.80f
const val DANGER_THRESHOLD = 0.90f

fun utilizationColor(fraction: Float, tokens: DektaColorTokens, accent: Color = tokens.accent): Color = when {
    fraction >= DANGER_THRESHOLD -> tokens.danger
    fraction >= WARNING_THRESHOLD -> tokens.warning
    else -> accent
}

internal val DektaLightColorScheme = lightColorScheme(
    primary = LightDektaTokens.accent,
    onPrimary = LightDektaTokens.onAccent,
    primaryContainer = LightDektaTokens.accentContainer,
    onPrimaryContainer = LightDektaTokens.accent,
    secondary = LightDektaTokens.onSurfaceVariant,
    onSecondary = LightDektaTokens.surface,
    secondaryContainer = LightDektaTokens.accentContainer,
    onSecondaryContainer = LightDektaTokens.onSurface,
    tertiary = LightDektaTokens.accent,
    onTertiary = LightDektaTokens.onAccent,
    tertiaryContainer = LightDektaTokens.accentContainer,
    onTertiaryContainer = LightDektaTokens.accent,
    error = LightDektaTokens.danger,
    onError = Color(0xFFFFFFFF),
    errorContainer = LightDektaTokens.danger.copy(alpha = 0.14f).compositeOver(LightDektaTokens.surface),
    onErrorContainer = LightDektaTokens.danger,
    background = LightDektaTokens.background,
    onBackground = LightDektaTokens.onSurface,
    surface = LightDektaTokens.surface,
    onSurface = LightDektaTokens.onSurface,
    surfaceVariant = LightDektaTokens.surfacePressed,
    onSurfaceVariant = LightDektaTokens.onSurfaceVariant,
    surfaceContainerLowest = LightDektaTokens.background,
    surfaceContainerLow = LightDektaTokens.surface,
    surfaceContainer = LightDektaTokens.surface,
    surfaceContainerHigh = LightDektaTokens.surface,
    surfaceContainerHighest = LightDektaTokens.surfacePressed,
    outline = LightDektaTokens.outline,
    outlineVariant = LightDektaTokens.outline,
)

internal val DektaDarkColorScheme = darkColorScheme(
    primary = DarkDektaTokens.accent,
    onPrimary = DarkDektaTokens.onAccent,
    primaryContainer = DarkDektaTokens.accentContainer,
    onPrimaryContainer = DarkDektaTokens.accent,
    secondary = DarkDektaTokens.onSurfaceVariant,
    onSecondary = DarkDektaTokens.surface,
    secondaryContainer = DarkDektaTokens.accentContainer,
    onSecondaryContainer = DarkDektaTokens.onSurface,
    tertiary = DarkDektaTokens.accent,
    onTertiary = DarkDektaTokens.onAccent,
    tertiaryContainer = DarkDektaTokens.accentContainer,
    onTertiaryContainer = DarkDektaTokens.accent,
    error = DarkDektaTokens.danger,
    onError = Color(0xFF4F0006),
    errorContainer = DarkDektaTokens.danger.copy(alpha = 0.14f).compositeOver(DarkDektaTokens.surface),
    onErrorContainer = DarkDektaTokens.danger,
    background = DarkDektaTokens.background,
    onBackground = DarkDektaTokens.onSurface,
    surface = DarkDektaTokens.surface,
    onSurface = DarkDektaTokens.onSurface,
    surfaceVariant = DarkDektaTokens.surfacePressed,
    onSurfaceVariant = DarkDektaTokens.onSurfaceVariant,
    surfaceContainerLowest = DarkDektaTokens.background,
    surfaceContainerLow = DarkDektaTokens.surface,
    surfaceContainer = DarkDektaTokens.surface,
    surfaceContainerHigh = DarkDektaTokens.surface,
    surfaceContainerHighest = DarkDektaTokens.surfacePressed,
    outline = DarkDektaTokens.outline,
    outlineVariant = DarkDektaTokens.outline,
)
