package app.linkload.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * The only spacing values used in the app (padding, gaps, margins). Sizes of things (icons, thumbnails) are not spacing.
 *
 * xs/s: inside a component · m/l: between components · xl/xxl: between sections · xxxl: around the page's main content
 */
object Space {
    val xs = 4.dp
    val s = 8.dp
    val m = 12.dp
    val l = 16.dp
    val xl = 24.dp
    val xxl = 32.dp
    val xxxl = 48.dp
}

/** The only corner shapes used in the app. */
object Corner {
    /** Chips, badges, thumbnails, tooltips. */
    val small = RoundedCornerShape(8.dp)
    /** Buttons, banners, toasts. */
    val medium = RoundedCornerShape(12.dp)
    /** Cards. */
    val large = RoundedCornerShape(16.dp)
    /** Dialogs and the paste field. */
    val extraLarge = RoundedCornerShape(28.dp)
    /** Status pills and progress bars. */
    val pill = RoundedCornerShape(50)
}

/** Reading width shared by Home, Settings and Accounts. Library and Downloads use the full window. */
val PageWidth = 880.dp

/** Meanings Material has no role for. Text and icons keep at least 4.5:1 contrast on the app's surfaces. */
data class StatusColors(val success: Color, val error: Color, val verified: Color)

object AppColors {
    private val light = StatusColors(success = Color(0xFF1B7A4E), error = Color(0xFFBA1A1A), verified = Color(0xFF0A6EB4))
    private val dark = StatusColors(success = Color(0xFF4CC38A), error = Color(0xFFFFB4AB), verified = Color(0xFF4DB3F5))

    val status: StatusColors @Composable @ReadOnlyComposable get() = if (LocalIsDark.current) dark else light

    /** For toasts, whose background is the opposite of the theme. */
    val statusOnInverse: StatusColors @Composable @ReadOnlyComposable get() = if (LocalIsDark.current) light else dark

    /** Labels on top of pictures: the same in both themes because the picture is. */
    val overlay = Color.Black.copy(alpha = 0.7f)
    val onOverlay = Color.White
    val live = Color(0xFFC62828)

    /** Behind dialogs. */
    val scrim = Color.Black.copy(alpha = 0.45f)
}
