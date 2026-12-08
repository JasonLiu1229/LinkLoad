package app.linkload.ui.theme

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.linkload.core.model.Platform
import app.linkload.core.storage.ThemeMode

// ---------------------------------------------------------------- fonts (Inter, JetBrains Mono — SIL OFL)

private fun fontBytes(name: String): ByteArray =
    requireNotNull(object {}.javaClass.getResourceAsStream("/fonts/$name")) { "missing font $name" }.use { it.readBytes() }

val Inter: FontFamily by lazy {
    FontFamily(
        Font("Inter-Regular", fontBytes("inter_regular.ttf"), FontWeight.Normal),
        Font("Inter-Medium", fontBytes("inter_medium.ttf"), FontWeight.Medium),
        Font("Inter-SemiBold", fontBytes("inter_semibold.ttf"), FontWeight.SemiBold),
        Font("Inter-Bold", fontBytes("inter_bold.ttf"), FontWeight.Bold),
    )
}

val Mono: FontFamily by lazy { FontFamily(Font("JetBrainsMono-Regular", fontBytes("jetbrains_mono_regular.ttf"), FontWeight.Normal)) }

private fun typography(): Typography {
    val base = Typography()
    fun TextStyle.inter() = copy(fontFamily = Inter)
    return Typography(
        displayLarge = base.displayLarge.inter(),
        displayMedium = base.displayMedium.inter(),
        displaySmall = TextStyle(fontFamily = Inter, fontWeight = FontWeight.SemiBold, fontSize = 32.sp, lineHeight = 40.sp, letterSpacing = (-0.5).sp),
        headlineLarge = base.headlineLarge.inter(),
        headlineMedium = base.headlineMedium.inter(),
        headlineSmall = TextStyle(fontFamily = Inter, fontWeight = FontWeight.SemiBold, fontSize = 24.sp, lineHeight = 32.sp),
        titleLarge = TextStyle(fontFamily = Inter, fontWeight = FontWeight.SemiBold, fontSize = 20.sp, lineHeight = 28.sp),
        titleMedium = TextStyle(fontFamily = Inter, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, lineHeight = 24.sp),
        titleSmall = TextStyle(fontFamily = Inter, fontWeight = FontWeight.Medium, fontSize = 14.sp, lineHeight = 20.sp),
        bodyLarge = TextStyle(fontFamily = Inter, fontWeight = FontWeight.Normal, fontSize = 16.sp, lineHeight = 24.sp),
        bodyMedium = TextStyle(fontFamily = Inter, fontWeight = FontWeight.Normal, fontSize = 14.sp, lineHeight = 20.sp),
        bodySmall = TextStyle(fontFamily = Inter, fontWeight = FontWeight.Normal, fontSize = 12.sp, lineHeight = 16.sp),
        labelLarge = TextStyle(fontFamily = Inter, fontWeight = FontWeight.Medium, fontSize = 14.sp, lineHeight = 20.sp),
        labelMedium = TextStyle(fontFamily = Inter, fontWeight = FontWeight.Medium, fontSize = 12.sp, lineHeight = 16.sp),
        labelSmall = TextStyle(fontFamily = Inter, fontWeight = FontWeight.Medium, fontSize = 11.sp, lineHeight = 16.sp),
    )
}

// ---------------------------------------------------------------- colors (seed #7C5CFF), tuned for WCAG AA text contrast

private val LightColors = lightColorScheme(
    primary = Color(0xFF5B3FE0),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE6DEFF),
    onPrimaryContainer = Color(0xFF1B0063),
    secondary = Color(0xFF5E5C71),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE4E0F9),
    onSecondaryContainer = Color(0xFF1B1A2C),
    tertiary = Color(0xFF0B6A8A),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFC3E8FF),
    onTertiaryContainer = Color(0xFF001E2C),
    error = Color(0xFFBA1A1A),
    onError = Color.White,
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),
    background = Color(0xFFFBF8FF),
    onBackground = Color(0xFF1C1B20),
    surface = Color(0xFFFBF8FF),
    onSurface = Color(0xFF1C1B20),
    surfaceVariant = Color(0xFFE5E0EC),
    onSurfaceVariant = Color(0xFF48454F),
    outline = Color(0xFF79757F),
    outlineVariant = Color(0xFFCAC4D0),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF6F2FA),
    surfaceContainer = Color(0xFFF0ECF4),
    surfaceContainerHigh = Color(0xFFEAE6EF),
    surfaceContainerHighest = Color(0xFFE5E1E9),
    inverseSurface = Color(0xFF313036),
    inverseOnSurface = Color(0xFFF3EFF7),
    inversePrimary = Color(0xFFC9BFFF),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFC9BFFF),
    onPrimary = Color(0xFF2E0F9A),
    primaryContainer = Color(0xFF4529C8),
    onPrimaryContainer = Color(0xFFE6DEFF),
    secondary = Color(0xFFC8C3DC),
    onSecondary = Color(0xFF302E41),
    secondaryContainer = Color(0xFF474458),
    onSecondaryContainer = Color(0xFFE4E0F9),
    tertiary = Color(0xFF7DD0F5),
    onTertiary = Color(0xFF003549),
    tertiaryContainer = Color(0xFF004D68),
    onTertiaryContainer = Color(0xFFC3E8FF),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    background = Color(0xFF131218),
    onBackground = Color(0xFFE5E1E9),
    surface = Color(0xFF131218),
    onSurface = Color(0xFFE5E1E9),
    surfaceVariant = Color(0xFF48454F),
    onSurfaceVariant = Color(0xFFCAC4D0),
    outline = Color(0xFF938F99),
    outlineVariant = Color(0xFF48454F),
    surfaceContainerLowest = Color(0xFF0E0D13),
    surfaceContainerLow = Color(0xFF1C1B20),
    surfaceContainer = Color(0xFF201F25),
    surfaceContainerHigh = Color(0xFF2A292F),
    surfaceContainerHighest = Color(0xFF35343A),
    inverseSurface = Color(0xFFE5E1E9),
    inverseOnSurface = Color(0xFF313036),
    inversePrimary = Color(0xFF5B3FE0),
)

/** Brand accents, used only on small source badges. */
object PlatformColors {
    val YouTube = Color(0xFFFF0033)
    val Twitch = Color(0xFF9146FF)
    val Instagram = Color(0xFFE1306C)
    val TikTok = Color(0xFFFE2C55)
    fun x(dark: Boolean) = if (dark) Color(0xFFE7E9EA) else Color(0xFF0F1419)

    fun of(platform: Platform, dark: Boolean): Color = when (platform) {
        Platform.YOUTUBE -> YouTube
        Platform.TWITCH -> Twitch
        Platform.X -> x(dark)
        Platform.INSTAGRAM -> Instagram
        Platform.TIKTOK -> TikTok
    }
}

val LocalIsDark = staticCompositionLocalOf { false }

val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),   // buttons
    medium = RoundedCornerShape(16.dp),  // cards
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp), // paste field
)

@Composable
fun isDark(mode: ThemeMode): Boolean = when (mode) {
    ThemeMode.SYSTEM -> isSystemInDarkTheme()
    ThemeMode.LIGHT -> false
    ThemeMode.DARK -> true
}

@Composable
fun AppTheme(dark: Boolean, content: @Composable () -> Unit) {
    val target = if (dark) DarkColors else LightColors
    androidx.compose.runtime.CompositionLocalProvider(LocalIsDark provides dark) {
        MaterialTheme(
            colorScheme = animated(target),
            typography = typography(),
            shapes = AppShapes,
            content = content,
        )
    }
}

/** Crossfades the main roles when switching light/dark. */
@Composable
private fun animated(t: ColorScheme): ColorScheme {
    @Composable
    fun a(c: Color): State<Color> = animateColorAsState(c, tween(250))
    return t.copy(
        primary = a(t.primary).value,
        onPrimary = a(t.onPrimary).value,
        primaryContainer = a(t.primaryContainer).value,
        onPrimaryContainer = a(t.onPrimaryContainer).value,
        secondaryContainer = a(t.secondaryContainer).value,
        onSecondaryContainer = a(t.onSecondaryContainer).value,
        background = a(t.background).value,
        onBackground = a(t.onBackground).value,
        surface = a(t.surface).value,
        onSurface = a(t.onSurface).value,
        surfaceVariant = a(t.surfaceVariant).value,
        onSurfaceVariant = a(t.onSurfaceVariant).value,
        outline = a(t.outline).value,
        outlineVariant = a(t.outlineVariant).value,
        surfaceContainerLowest = a(t.surfaceContainerLowest).value,
        surfaceContainerLow = a(t.surfaceContainerLow).value,
        surfaceContainer = a(t.surfaceContainer).value,
        surfaceContainerHigh = a(t.surfaceContainerHigh).value,
        surfaceContainerHighest = a(t.surfaceContainerHighest).value,
    )
}
