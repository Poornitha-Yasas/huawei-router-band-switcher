package rbs.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import org.jetbrains.compose.resources.Font
import rbs.res.Res
import rbs.res.inter_medium
import rbs.res.inter_regular
import rbs.res.jetbrains_mono_medium
import rbs.res.jetbrains_mono_regular
import rbs.res.space_grotesk_medium
import rbs.router.ThemeMode

val LocalCompact = staticCompositionLocalOf { false }

class Colors(
    val dark: Boolean,
    val Paper: Color,
    val PaperDeep: Color,
    val PaperPressed: Color,
    val Hairline: Color,
    val Ink: Color,
    val Ink2: Color,
    val Ink3: Color,
    val Disabled: Color,
    val Accent: Color,
    val AccentPressed: Color,
    val OnAccent: Color,
    val Alert: Color,
    val Scrim: Color,
)

object Palette {
    val Light = Colors(
        dark = false,
        Paper = Color(0xFFF4F1EA),
        PaperDeep = Color(0xFFEAE5D9),
        PaperPressed = Color(0xFFE0DACB),
        Hairline = Color(0xFFD6D0C2),
        Ink = Color(0xFF1A1A17),
        Ink2 = Color(0xFF55534B),
        Ink3 = Color(0xFF8C887D),
        Disabled = Color(0xFFB5B0A3),
        Accent = Color(0xFF1F5C45),
        AccentPressed = Color(0xFF17463A),
        OnAccent = Color(0xFFF4F1EA),
        Alert = Color(0xFF9E3B26),
        Scrim = Color(0x661A1A17),
    )

    val Dark = Colors(
        dark = true,
        Paper = Color(0xFF141513),
        PaperDeep = Color(0xFF1E1F1C),
        PaperPressed = Color(0xFF2A2B27),
        Hairline = Color(0xFF30312C),
        Ink = Color(0xFFEDEAE2),
        Ink2 = Color(0xFFB3AFA5),
        Ink3 = Color(0xFF7E7A71),
        Disabled = Color(0xFF4C4A45),
        Accent = Color(0xFF6DBB97),
        AccentPressed = Color(0xFF58A281),
        OnAccent = Color(0xFF10140F),
        Alert = Color(0xFFE0785F),
        Scrim = Color(0x99000000),
    )

    var current by mutableStateOf(Light)

    fun of(mode: ThemeMode, systemDark: Boolean): Colors = when (mode) {
        ThemeMode.LIGHT -> Light
        ThemeMode.DARK -> Dark
        ThemeMode.SYSTEM -> if (systemDark) Dark else Light
    }

    val Paper get() = current.Paper
    val PaperDeep get() = current.PaperDeep
    val PaperPressed get() = current.PaperPressed
    val Hairline get() = current.Hairline
    val Ink get() = current.Ink
    val Ink2 get() = current.Ink2
    val Ink3 get() = current.Ink3
    val Disabled get() = current.Disabled
    val Accent get() = current.Accent
    val AccentPressed get() = current.AccentPressed
    val OnAccent get() = current.OnAccent
    val Alert get() = current.Alert
    val Scrim get() = current.Scrim
}

class AppFonts(val display: FontFamily, val body: FontFamily, val mono: FontFamily)

val LocalFonts = staticCompositionLocalOf { AppFonts(FontFamily.SansSerif, FontFamily.Default, FontFamily.Monospace) }

@Composable
fun rememberAppFonts(): AppFonts = AppFonts(
    display = FontFamily(Font(Res.font.space_grotesk_medium, FontWeight.Medium)),
    body = FontFamily(Font(Res.font.inter_regular, FontWeight.Normal), Font(Res.font.inter_medium, FontWeight.Medium)),
    mono = FontFamily(Font(Res.font.jetbrains_mono_regular, FontWeight.Normal), Font(Res.font.jetbrains_mono_medium, FontWeight.Medium)),
)

@Composable
fun themeColors(mode: ThemeMode): Colors = Palette.of(mode, isSystemInDarkTheme())

@Composable
fun AppTheme(mode: ThemeMode = ThemeMode.SYSTEM, compact: Boolean = false, content: @Composable () -> Unit) {
    val c = themeColors(mode)
    if (Palette.current !== c) Palette.current = c
    val fonts = rememberAppFonts()
    val base = Typography()
    fun TextStyle.display() = copy(fontFamily = fonts.display, fontWeight = FontWeight.Medium)
    fun TextStyle.body() = copy(fontFamily = fonts.body)
    val typography = Typography(
        displayLarge = base.displayLarge.display(),
        displayMedium = base.displayMedium.display(),
        displaySmall = base.displaySmall.display(),
        headlineLarge = base.headlineLarge.display(),
        headlineMedium = base.headlineMedium.display(),
        headlineSmall = base.headlineSmall.display(),
        titleLarge = base.titleLarge.display(),
        titleMedium = base.titleMedium.display(),
        titleSmall = base.titleSmall.display(),
        bodyLarge = base.bodyLarge.body(),
        bodyMedium = base.bodyMedium.body(),
        bodySmall = base.bodySmall.body(),
        labelLarge = base.labelLarge.body(),
        labelMedium = base.labelMedium.body(),
        labelSmall = base.labelSmall.body(),
    )
    val scheme = if (c.dark) {
        darkColorScheme(
            primary = c.Accent, onPrimary = c.OnAccent, primaryContainer = c.PaperDeep, onPrimaryContainer = c.Ink,
            secondary = c.Ink2, background = c.Paper, onBackground = c.Ink, surface = c.Paper, onSurface = c.Ink,
            surfaceVariant = c.PaperDeep, onSurfaceVariant = c.Ink2, surfaceContainer = c.Paper,
            outline = c.Ink3, outlineVariant = c.Hairline, error = c.Alert, scrim = c.Scrim,
        )
    } else {
        lightColorScheme(
            primary = c.Accent, onPrimary = c.OnAccent, primaryContainer = c.PaperDeep, onPrimaryContainer = c.Ink,
            secondary = c.Ink2, background = c.Paper, onBackground = c.Ink, surface = c.Paper, onSurface = c.Ink,
            surfaceVariant = c.PaperDeep, onSurfaceVariant = c.Ink2, surfaceContainer = c.Paper,
            outline = c.Ink3, outlineVariant = c.Hairline, error = c.Alert, scrim = c.Scrim,
        )
    }
    val base0 = LocalDensity.current
    val density = if (compact) Density(base0.density * 0.9f, base0.fontScale * 0.95f) else base0
    CompositionLocalProvider(LocalFonts provides fonts, LocalDensity provides density, LocalCompact provides compact) {
        MaterialTheme(colorScheme = scheme, typography = typography, content = content)
    }
}
