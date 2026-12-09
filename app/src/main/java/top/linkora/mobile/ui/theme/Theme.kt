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
    primaryContainer = ColorTokens.OxbloodSoft,
    onPrimaryContainer = OxbloodDark,
    secondary = DustyOlive,
    onSecondary = Charcoal,
    background = WarmPaper,
    onBackground = Charcoal,
    surface = PaperRaised,
    onSurface = Charcoal,
    surfaceVariant = ColorTokens.PaperMuted,
    onSurfaceVariant = MutedText,
    outline = StrongBorder,
    outlineVariant = PaleStone,
)

private object ColorTokens {
    val OxbloodSoft = androidx.compose.ui.graphics.Color(0xFFF5E9EA)
    val PaperMuted = androidx.compose.ui.graphics.Color(0xFFF0F2EF)
}

private val LinkoraShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(6.dp),
    medium = RoundedCornerShape(8.dp),
    large = RoundedCornerShape(8.dp),
    extraLarge = RoundedCornerShape(8.dp),
)

@Composable
fun LinkoraTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = LinkoraColorScheme,
        typography = LinkoraTypography,
        shapes = LinkoraShapes,
        content = content,
    )
}
