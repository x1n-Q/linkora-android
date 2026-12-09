package top.linkora.mobile.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

@Immutable
data class LinkoraPalette(
    val isDark: Boolean,
    val canvas: Color,
    val surface: Color,
    val surfaceElevated: Color,
    val actionSurface: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val border: Color,
    val borderStrong: Color,
    val brand: Color,
    val brandButton: Color,
    val onBrandButton: Color,
    val brandSoft: Color,
    val brandOnSoft: Color,
    val success: Color,
    val successSoft: Color,
    val successBorder: Color,
    val warning: Color,
    val warningSoft: Color,
    val warningBorder: Color,
    val danger: Color,
    val dangerSoft: Color,
    val dangerBorder: Color,
    val disabledSurface: Color,
    val disabledText: Color,
    val consoleBg: Color,
    val consoleText: Color,
)

val LinkoraLightPalette = LinkoraPalette(
    isDark = false,
    canvas = WarmPaper,
    surface = PaperRaised,
    surfaceElevated = PaperRaised,
    actionSurface = ActionSurface,
    textPrimary = Charcoal,
    textSecondary = MutedText,
    border = PaleStone,
    borderStrong = StrongBorder,
    brand = Oxblood,
    brandButton = Oxblood,
    onBrandButton = WarmPaper,
    brandSoft = OxbloodSoft,
    brandOnSoft = OxbloodDark,
    success = DustyOlive,
    successSoft = SuccessSoftLight,
    successBorder = SuccessBorderLight,
    warning = WarningLight,
    warningSoft = WarningSoftLight,
    warningBorder = WarningBorderLight,
    danger = DangerLight,
    dangerSoft = DangerSoftLight,
    dangerBorder = DangerBorderLight,
    disabledSurface = DisabledSurface,
    disabledText = DisabledText,
    consoleBg = ConsoleBgLight,
    consoleText = ConsoleTextLight,
)

val LinkoraDarkPalette = LinkoraPalette(
    isDark = true,
    canvas = DarkCanvas,
    surface = DarkSurface,
    surfaceElevated = DarkElevated,
    actionSurface = DarkActionSurface,
    textPrimary = DarkInk,
    textSecondary = DarkMutedText,
    border = DarkBorder,
    borderStrong = DarkStrongBorder,
    brand = DarkOxblood,
    brandButton = DarkOxbloodButton,
    onBrandButton = DarkOnOxbloodButton,
    brandSoft = DarkOxbloodSoft,
    brandOnSoft = DarkOxbloodOnSoft,
    success = DarkSuccess,
    successSoft = DarkSuccessSoft,
    successBorder = DarkSuccessBorder,
    warning = DarkWarning,
    warningSoft = DarkWarningSoft,
    warningBorder = DarkWarningBorder,
    danger = DarkDanger,
    dangerSoft = DarkDangerSoft,
    dangerBorder = DarkDangerBorder,
    disabledSurface = DarkDisabledSurface,
    disabledText = DarkDisabledText,
    consoleBg = ConsoleBgDark,
    consoleText = ConsoleTextDark,
)

val LocalLinkoraPalette = staticCompositionLocalOf { LinkoraLightPalette }

private val LinkoraLightColorScheme = lightColorScheme(
    primary = Oxblood,
    onPrimary = WarmPaper,
    primaryContainer = OxbloodSoft,
    onPrimaryContainer = OxbloodDark,
    secondary = DustyOlive,
    onSecondary = WarmPaper,
    secondaryContainer = SuccessSoftLight,
    onSecondaryContainer = DustyOlive,
    background = WarmPaper,
    onBackground = Charcoal,
    surface = PaperRaised,
    onSurface = Charcoal,
    surfaceVariant = ActionSurface,
    onSurfaceVariant = MutedText,
    outline = StrongBorder,
    outlineVariant = PaleStone,
    error = DangerLight,
    onError = WarmPaper,
    errorContainer = DangerSoftLight,
    onErrorContainer = DangerLight,
)

private val LinkoraDarkColorScheme = darkColorScheme(
    primary = DarkOxbloodButton,
    onPrimary = DarkOnOxbloodButton,
    primaryContainer = DarkOxbloodSoft,
    onPrimaryContainer = DarkOxbloodOnSoft,
    secondary = DarkSuccess,
    onSecondary = DarkCanvas,
    secondaryContainer = DarkSuccessSoft,
    onSecondaryContainer = DarkSuccess,
    background = DarkCanvas,
    onBackground = DarkInk,
    surface = DarkSurface,
    onSurface = DarkInk,
    surfaceVariant = DarkActionSurface,
    onSurfaceVariant = DarkMutedText,
    outline = DarkStrongBorder,
    outlineVariant = DarkBorder,
    error = DarkDanger,
    onError = DarkCanvas,
    errorContainer = DarkDangerSoft,
    onErrorContainer = DarkDanger,
)

private val LinkoraShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(6.dp),
    medium = RoundedCornerShape(8.dp),
    large = RoundedCornerShape(8.dp),
    extraLarge = RoundedCornerShape(8.dp),
)

object LinkoraTheme {
    val colors: LinkoraPalette
        @Composable
        @ReadOnlyComposable
        get() = LocalLinkoraPalette.current
}

@Composable
fun LinkoraTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val palette = if (darkTheme) LinkoraDarkPalette else LinkoraLightPalette
    val colorScheme = if (darkTheme) LinkoraDarkColorScheme else LinkoraLightColorScheme
    CompositionLocalProvider(LocalLinkoraPalette provides palette) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = LinkoraTypography,
            shapes = LinkoraShapes,
            content = content,
        )
    }
}
