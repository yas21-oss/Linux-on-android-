package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

enum class ThemeMode(val label: String) {
  DARK("Dark"),
  LIGHT("Light"),
  SYSTEM("System"),
}

enum class AccentColor(val label: String, val swatchDark: Color, val swatchLight: Color) {
  TEAL("Cyan", TealPrimaryDark, TealPrimaryLight),
  AMBER("Amber", AmberPrimaryDark, AmberPrimaryLight),
  INDIGO("Indigo", IndigoPrimaryDark, IndigoPrimaryLight),
  EMERALD("Emerald", EmeraldPrimaryDark, EmeraldPrimaryLight),
}

enum class TerminalColorScheme(
  val label: String,
  val backgroundColor: Color,
  val textColor: Color,
  val promptColor: Color,
  val borderColor: Color,
) {
  CLASSIC_GREEN(
    label = "Classic Green",
    backgroundColor = TermClassicBg,
    textColor = TermClassicText,
    promptColor = TermClassicPrompt,
    borderColor = TermClassicBorder,
  ),
  SOLARIZED_DARK(
    label = "Solarized Dark",
    backgroundColor = TermSolarizedBg,
    textColor = TermSolarizedText,
    promptColor = TermSolarizedPrompt,
    borderColor = TermSolarizedBorder,
  ),
  DRACULA(
    label = "Dracula",
    backgroundColor = TermDraculaBg,
    textColor = TermDraculaText,
    promptColor = TermDraculaPrompt,
    borderColor = TermDraculaBorder,
  ),
  LIGHT(
    label = "Light",
    backgroundColor = TermLightBg,
    textColor = TermLightText,
    promptColor = TermLightPrompt,
    borderColor = TermLightBorder,
  ),
}

@Immutable
data class LinuxBoxExtendedColors(
  val runningText: Color,
  val runningContainer: Color,
  val stoppedText: Color,
  val stoppedContainer: Color,
  val warningText: Color,
  val warningContainer: Color,
  val terminalBackground: Color,
  val terminalText: Color,
  val terminalPrompt: Color,
)

val LocalLinuxBoxColors =
  staticCompositionLocalOf {
    LinuxBoxExtendedColors(
      runningText = StatusRunning,
      runningContainer = StatusRunningContainer,
      stoppedText = StatusStopped,
      stoppedContainer = StatusStoppedContainer,
      warningText = WarningMagenta,
      warningContainer = WarningContainerDark,
      terminalBackground = TerminalCanvas,
      terminalText = TerminalTextDefault,
      terminalPrompt = TerminalPromptAccent,
    )
  }

val LocalReduceEffects = staticCompositionLocalOf { false }

private val CyberShapes =
  Shapes(
    extraSmall = CutCornerShape(4.dp),
    small = CutCornerShape(8.dp),
    medium = CutCornerShape(10.dp),
    large = CutCornerShape(12.dp),
    extraLarge = CutCornerShape(14.dp),
  )

private fun buildDarkColorScheme(accentColor: AccentColor): ColorScheme {
  val (primary, onPrimary, primaryContainer, onPrimaryContainer) =
    when (accentColor) {
      AccentColor.TEAL ->
        listOf(TealPrimaryDark, TealOnPrimaryDark, TealContainerDark, TealOnContainerDark)
      AccentColor.AMBER ->
        listOf(AmberPrimaryDark, AmberOnPrimaryDark, AmberContainerDark, AmberOnContainerDark)
      AccentColor.INDIGO ->
        listOf(IndigoPrimaryDark, IndigoOnPrimaryDark, IndigoContainerDark, IndigoOnContainerDark)
      AccentColor.EMERALD ->
        listOf(
          EmeraldPrimaryDark,
          EmeraldOnPrimaryDark,
          EmeraldContainerDark,
          EmeraldOnContainerDark,
        )
    }
  return darkColorScheme(
    primary = primary,
    onPrimary = onPrimary,
    primaryContainer = primaryContainer,
    onPrimaryContainer = onPrimaryContainer,
    secondary = WarningMagenta,
    onSecondary = Color.White,
    secondaryContainer = WarningContainerDark,
    onSecondaryContainer = Color(0xFFFFB8E6),
    tertiary = WarningMagenta,
    onTertiary = Color.White,
    tertiaryContainer = WarningContainerDark,
    onTertiaryContainer = Color(0xFFFFB8E6),
    background = ObsidianCanvas,
    onBackground = DarkTextPrimary,
    surface = SlateSurface,
    onSurface = DarkTextPrimary,
    surfaceVariant = SlateSurfaceElevated,
    onSurfaceVariant = DarkTextSecondary,
    surfaceContainerLowest = ObsidianCanvas,
    surfaceContainerLow = SlateSurface,
    surfaceContainer = SlateSurfaceElevated,
    surfaceContainerHigh = SlateSurfaceHighest,
    outline = SlateOutline,
    outlineVariant = SlateOutlineSubtle,
    error = ErrorCrimson,
    onError = Color(0xFF28050A),
    errorContainer = ErrorContainerDark,
    onErrorContainer = Color(0xFFFFB4BC),
  )
}

private fun buildLightColorScheme(accentColor: AccentColor): ColorScheme {
  val (primary, onPrimary, primaryContainer, onPrimaryContainer) =
    when (accentColor) {
      AccentColor.TEAL ->
        listOf(TealPrimaryLight, TealOnPrimaryLight, TealContainerLight, TealOnContainerLight)
      AccentColor.AMBER ->
        listOf(AmberPrimaryLight, AmberOnPrimaryLight, AmberContainerLight, AmberOnContainerLight)
      AccentColor.INDIGO ->
        listOf(
          IndigoPrimaryLight,
          IndigoOnPrimaryLight,
          IndigoContainerLight,
          IndigoOnContainerLight,
        )
      AccentColor.EMERALD ->
        listOf(
          EmeraldPrimaryLight,
          EmeraldOnPrimaryLight,
          EmeraldContainerLight,
          EmeraldOnContainerLight,
        )
    }
  return lightColorScheme(
    primary = primary,
    onPrimary = onPrimary,
    primaryContainer = primaryContainer,
    onPrimaryContainer = onPrimaryContainer,
    secondary = WarningMagentaLight,
    onSecondary = Color.White,
    secondaryContainer = WarningContainerLight,
    onSecondaryContainer = Color(0xFF56073C),
    tertiary = WarningMagentaLight,
    onTertiary = Color.White,
    tertiaryContainer = WarningContainerLight,
    onTertiaryContainer = Color(0xFF56073C),
    background = LightCanvas,
    onBackground = LightTextPrimary,
    surface = LightSurface,
    onSurface = LightTextPrimary,
    surfaceVariant = LightSurfaceElevated,
    onSurfaceVariant = LightTextSecondary,
    surfaceContainerLowest = LightSurface,
    surfaceContainerLow = LightSurfaceElevated,
    surfaceContainer = LightSurfaceElevated,
    surfaceContainerHigh = LightSurfaceHighest,
    outline = LightOutline,
    error = ErrorCrimsonLight,
    onError = Color.White,
  )
}

@Composable
fun LinuxBoxTheme(
  themeMode: ThemeMode = ThemeMode.DARK,
  accentColor: AccentColor = AccentColor.TEAL,
  reduceEffects: Boolean = false,
  content: @Composable () -> Unit,
) {
  val useDark =
    when (themeMode) {
      ThemeMode.DARK -> true
      ThemeMode.LIGHT -> false
      ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }

  val colorScheme =
    if (useDark) buildDarkColorScheme(accentColor) else buildLightColorScheme(accentColor)

  val extendedColors =
    LinuxBoxExtendedColors(
      runningText = if (useDark) StatusRunning else EmeraldPrimaryLight,
      runningContainer = if (useDark) StatusRunningContainer else EmeraldContainerLight,
      stoppedText = if (useDark) StatusStopped else LightTextSecondary,
      stoppedContainer = if (useDark) StatusStoppedContainer else LightSurfaceElevated,
      warningText = if (useDark) WarningMagenta else WarningMagentaLight,
      warningContainer = if (useDark) WarningContainerDark else WarningContainerLight,
      terminalBackground = TerminalCanvas,
      terminalText = TerminalTextDefault,
      terminalPrompt = if (useDark) accentColor.swatchDark else accentColor.swatchLight,
    )

  CompositionLocalProvider(
    LocalLayoutDirection provides LayoutDirection.Ltr,
    LocalLinuxBoxColors provides extendedColors,
    LocalReduceEffects provides reduceEffects,
  ) {
    MaterialTheme(
      colorScheme = colorScheme,
      typography = LinuxBoxTypography,
      shapes = CyberShapes,
      content = content,
    )
  }
}
