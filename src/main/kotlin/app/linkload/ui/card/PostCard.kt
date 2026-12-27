package app.linkload.ui.card

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.linkload.core.model.XMediaType
import app.linkload.core.model.XPost
import app.linkload.core.util.Format
import app.linkload.ui.theme.AppIcons
import app.linkload.ui.theme.Inter

enum class CardTheme(val label: String) { LIGHT("Light"), DIM("Dim"), BLACK("Black"), GRADIENT("Gradient") }

enum class CardAspect(val label: String, val ratio: Float?) { AUTO("Auto", null), SQUARE("1:1", 1f), PORTRAIT("4:5", 4f / 5f), WIDE("16:9", 16f / 9f) }

enum class CardPadding(val label: String, val dp: Dp) { S("S", 16.dp), M("M", 40.dp), L("L", 72.dp) }

data class GradientPreset(val name: String, val colors: List<Color>)

val GRADIENTS = listOf(
    GradientPreset("Violet", listOf(Color(0xFF7C5CFF), Color(0xFF40AAFF))),
    GradientPreset("Sunset", listOf(Color(0xFFFF7E5F), Color(0xFFFEB47B))),
    GradientPreset("Mint", listOf(Color(0xFF43E97B), Color(0xFF38F9D7))),
    GradientPreset("Night", listOf(Color(0xFF232526), Color(0xFF414345))),
    GradientPreset("Candy", listOf(Color(0xFFF953C6), Color(0xFFB91D73))),
)

data class CardStyle(
    val theme: CardTheme = CardTheme.GRADIENT,
    val gradient: GradientPreset = GRADIENTS.first(),
    /** Card surface on the gradient background. */
    val darkCardOnGradient: Boolean = false,
    val showStats: Boolean = true,
    val showDate: Boolean = true,
    val showMedia: Boolean = true,
    val roundAvatar: Boolean = true,
    val padding: CardPadding = CardPadding.M,
    val aspect: CardAspect = CardAspect.AUTO,
)

/** Everything the card needs, already loaded (the off-screen renderer draws a single frame). */
data class CardImages(
    val avatar: ImageBitmap?,
    val media: List<ImageBitmap>,
    val quoteAvatar: ImageBitmap?,
    val quoteMedia: ImageBitmap?,
)

private data class Palette(val bg: Brush, val card: Color, val text: Color, val sub: Color, val border: Color, val link: Color)

private val XBlue = Color(0xFF1D9BF0)

private fun palette(style: CardStyle): Palette = when (style.theme) {
    CardTheme.LIGHT -> Palette(Brush.linearGradient(listOf(Color(0xFFF2F3F5), Color(0xFFF2F3F5))), Color.White, Color(0xFF0F1419), Color(0xFF536471), Color(0xFFEFF3F4), XBlue)
    CardTheme.DIM -> Palette(Brush.linearGradient(listOf(Color(0xFF10171E), Color(0xFF10171E))), Color(0xFF15202B), Color(0xFFF7F9F9), Color(0xFF8B98A5), Color(0xFF38444D), XBlue)
    CardTheme.BLACK -> Palette(Brush.linearGradient(listOf(Color.Black, Color.Black)), Color.Black, Color(0xFFE7E9EA), Color(0xFF71767B), Color(0xFF2F3336), XBlue)
    CardTheme.GRADIENT -> {
        val bg = Brush.linearGradient(style.gradient.colors, start = Offset.Zero, end = Offset.Infinite)
        if (style.darkCardOnGradient) Palette(bg, Color(0xFF15202B), Color(0xFFF7F9F9), Color(0xFF8B98A5), Color(0xFF38444D), XBlue)
        else Palette(bg, Color.White, Color(0xFF0F1419), Color(0xFF536471), Color(0xFFEFF3F4), XBlue)
    }
}

/** Fixed logical width of the card canvas (exported at 2×). */
val CARD_WIDTH = 600.dp

/**
 * The shareable post card. Used both for the live preview and the off-screen PNG export, so they look identical.
 * @param fixedHeight when the aspect isn't Auto, the canvas height to fill (content is centered).
 */
@Composable
fun PostCard(post: XPost, images: CardImages, style: CardStyle, modifier: Modifier = Modifier, fixedHeight: Dp? = null) {
    val p = palette(style)
    val outer = if (fixedHeight != null) modifier.width(CARD_WIDTH).height(fixedHeight) else modifier.width(CARD_WIDTH)
    Box(outer.background(p.bg).padding(style.padding.dp), contentAlignment = Alignment.Center) {
        val floating = style.theme == CardTheme.GRADIENT || style.padding != CardPadding.S
        val cardShape = RoundedCornerShape(if (floating) 20.dp else 0.dp)
        Column(
            Modifier.fillMaxWidth()
                .then(if (style.theme == CardTheme.GRADIENT) Modifier.shadow(24.dp, cardShape, ambientColor = Color.Black.copy(alpha = 0.25f), spotColor = Color.Black.copy(alpha = 0.35f)) else Modifier)
                .clip(cardShape)
                .background(p.card)
                .then(if (style.theme != CardTheme.GRADIENT) Modifier.border(1.dp, p.border, cardShape) else Modifier)
                .padding(20.dp),
        ) {
            Header(post, images.avatar, p, style.roundAvatar, avatarSize = 48.dp)
            if (post.displayText.isNotBlank()) {
                Spacer(Modifier.height(12.dp))
                Text(linkify(post.displayText, p.link), style = TextStyle(fontFamily = Inter, fontSize = 17.sp, lineHeight = 24.sp, color = p.text))
            }
            if (style.showMedia && images.media.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                MediaGrid(images.media, post, p.border)
            }
            post.quote?.let { q ->
                Spacer(Modifier.height(12.dp))
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).border(1.dp, p.border, RoundedCornerShape(16.dp)).padding(12.dp)) {
                    Header(q, images.quoteAvatar, p, style.roundAvatar, avatarSize = 22.dp, compact = true)
                    if (q.text.isNotBlank()) {
                        Spacer(Modifier.height(6.dp))
                        Text(linkify(q.text, p.link), style = TextStyle(fontFamily = Inter, fontSize = 15.sp, lineHeight = 20.sp, color = p.text), maxLines = 6, overflow = TextOverflow.Ellipsis)
                    }
                    if (style.showMedia && images.quoteMedia != null) {
                        Spacer(Modifier.height(8.dp))
                        Image(images.quoteMedia, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(12.dp)))
                    }
                }
            }
            if (style.showDate && post.createdAtEpoch != null) {
                Spacer(Modifier.height(14.dp))
                Text(Format.postDate(post.createdAtEpoch), style = TextStyle(fontFamily = Inter, fontSize = 15.sp, color = p.sub))
            }
            if (style.showStats && listOf(post.replies, post.reposts, post.likes, post.views).any { it != null }) {
                Spacer(Modifier.height(12.dp))
                Box(Modifier.fillMaxWidth().height(1.dp).background(p.border))
                Spacer(Modifier.height(12.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Stat(AppIcons.Reply, post.replies, p)
                    Stat(AppIcons.Repost, post.reposts, p)
                    Stat(AppIcons.Heart, post.likes, p)
                    Stat(AppIcons.Views, post.views, p)
                }
            }
        }
    }
}

@Composable
private fun Header(post: XPost, avatar: ImageBitmap?, p: Palette, round: Boolean, avatarSize: Dp, compact: Boolean = false) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        val shape = if (round) CircleShape else RoundedCornerShape(avatarSize / 5)
        Box(Modifier.size(avatarSize).clip(shape).background(p.border)) {
            avatar?.let { Image(it, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
        }
        Spacer(Modifier.width(if (compact) 6.dp else 12.dp))
        if (compact) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(post.authorName, style = TextStyle(fontFamily = Inter, fontWeight = FontWeight.Bold, fontSize = 15.sp, color = p.text), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                if (post.verified) { Spacer(Modifier.width(3.dp)); VerifiedBadge(16.dp) }
                Spacer(Modifier.width(4.dp))
                Text("@${post.authorHandle}", style = TextStyle(fontFamily = Inter, fontSize = 15.sp, color = p.sub), maxLines = 1)
            }
        } else {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(post.authorName, style = TextStyle(fontFamily = Inter, fontWeight = FontWeight.Bold, fontSize = 16.sp, color = p.text), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (post.verified) { Spacer(Modifier.width(4.dp)); VerifiedBadge(18.dp) }
                }
                Text("@${post.authorHandle}", style = TextStyle(fontFamily = Inter, fontSize = 15.sp, color = p.sub))
            }
        }
    }
}

/** Generic blue verification seal (scalloped circle with a check), drawn in code. */
@Composable
private fun VerifiedBadge(size: Dp) {
    Canvas(Modifier.size(size)) {
        val r = this.size.minDimension / 2
        val c = center
        val path = Path()
        val points = 16
        for (i in 0..points) {
            val a = Math.PI * 2 * i / points
            val rr = if (i % 2 == 0) r else r * 0.86f
            val pt = Offset(c.x + (rr * kotlin.math.cos(a)).toFloat(), c.y + (rr * kotlin.math.sin(a)).toFloat())
            if (i == 0) path.moveTo(pt.x, pt.y) else path.lineTo(pt.x, pt.y)
        }
        path.close()
        drawPath(path, XBlue)
        val check = Path().apply {
            moveTo(c.x - r * 0.38f, c.y + r * 0.02f)
            lineTo(c.x - r * 0.1f, c.y + r * 0.3f)
            lineTo(c.x + r * 0.42f, c.y - r * 0.28f)
        }
        drawPath(check, Color.White, style = Stroke(width = r * 0.22f, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

@Composable
private fun Stat(icon: ImageVector, value: Long?, p: Palette) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = p.sub, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text(value?.let { Format.compactCount(it) } ?: "–", style = TextStyle(fontFamily = Inter, fontSize = 14.sp, color = p.sub))
    }
}

/** X-style media grid: 1 full, 2 side by side, 3 = big + 2 stacked, 4 = 2×2. */
@Composable
private fun MediaGrid(media: List<ImageBitmap>, post: XPost, border: Color) {
    val shape = RoundedCornerShape(16.dp)
    val gap = 2.dp
    val m = media.take(4)
    val first = post.media.firstOrNull()
    val singleRatio = if (m.size == 1) {
        val w = first?.width ?: m[0].width
        val h = first?.height ?: m[0].height
        (w.toFloat() / h.coerceAtLeast(1)).coerceIn(0.75f, 2f)
    } else 16f / 9f
    Box(Modifier.fillMaxWidth().aspectRatio(singleRatio).clip(shape).border(1.dp, border, shape)) {
        @Composable
        fun Img(b: ImageBitmap, mod: Modifier) = Image(b, null, contentScale = ContentScale.Crop, modifier = mod)
        when (m.size) {
            1 -> Img(m[0], Modifier.fillMaxSize())
            2 -> Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                Img(m[0], Modifier.weight(1f).fillMaxHeight()); Img(m[1], Modifier.weight(1f).fillMaxHeight())
            }
            3 -> Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                Img(m[0], Modifier.weight(1f).fillMaxHeight())
                Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(gap)) {
                    Img(m[1], Modifier.weight(1f).fillMaxWidth()); Img(m[2], Modifier.weight(1f).fillMaxWidth())
                }
            }
            else -> Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(gap)) {
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(gap)) {
                    Img(m[0], Modifier.weight(1f).fillMaxHeight()); Img(m[1], Modifier.weight(1f).fillMaxHeight())
                }
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(gap)) {
                    Img(m[2], Modifier.weight(1f).fillMaxHeight()); Img(m[3], Modifier.weight(1f).fillMaxHeight())
                }
            }
        }
        if (post.media.firstOrNull()?.type == XMediaType.VIDEO || post.media.firstOrNull()?.type == XMediaType.GIF) {
            Box(Modifier.align(Alignment.Center).size(56.dp).clip(CircleShape).background(XBlue), contentAlignment = Alignment.Center) {
                Icon(AppIcons.Play, null, tint = Color.White, modifier = Modifier.size(32.dp))
            }
        }
    }
}

private val TOKEN = Regex("(https?://\\S+)|(@[A-Za-z0-9_]{1,15})|(#[\\p{L}\\p{N}_]+)|(\\$[A-Za-z]{1,6}\\b)")

/** Colors links, @mentions, #hashtags and \$cashtags like X does. */
fun linkify(text: String, color: Color): AnnotatedString = buildAnnotatedString {
    var last = 0
    for (m in TOKEN.findAll(text)) {
        append(text.substring(last, m.range.first))
        var token = m.value
        if (m.groups[1] != null) {
            // show links without scheme, trimmed like X
            token = token.removePrefix("https://").removePrefix("http://").removePrefix("www.")
            if (token.length > 32) token = token.take(30) + "…"
        }
        withStyle(SpanStyle(color = color)) { append(token) }
        last = m.range.last + 1
    }
    append(text.substring(last))
}
