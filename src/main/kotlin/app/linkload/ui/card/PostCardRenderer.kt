package app.linkload.ui.card

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.linkload.core.model.XMediaType
import app.linkload.core.model.XPost
import app.linkload.core.util.FileNames
import app.linkload.core.x.XService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO
import kotlin.math.ceil
import kotlin.math.max

/**
 * Renders [PostCard] off-screen to a PNG at 2× (PLAN §5.6). All images are loaded beforehand because the scene
 * renders a single frame.
 */
object PostCardRenderer {

    const val SCALE = 2f

    /** Fetches avatar + media (video/GIF posts use their thumbnail) as bitmaps. Missing images are skipped. */
    suspend fun loadImages(post: XPost, x: XService): CardImages = coroutineScope {
        suspend fun load(url: String?): ImageBitmap? = url?.let {
            runCatching { decode(x.fetchImage(it)) }.getOrNull()
        }
        val avatar = async { load(post.avatarUrl) }
        val media = post.media.take(4).map { m ->
            async { load(if (m.type == XMediaType.PHOTO) m.url else m.thumbnailUrl) }
        }
        val qAvatar = async { load(post.quote?.avatarUrl) }
        val qMedia = async {
            val q = post.quote?.media?.firstOrNull()
            load(if (q?.type == XMediaType.PHOTO) q.url else q?.thumbnailUrl)
        }
        CardImages(avatar.await(), media.awaitAll().filterNotNull(), qAvatar.await(), qMedia.await())
    }

    fun decode(bytes: ByteArray): ImageBitmap = org.jetbrains.skia.Image.makeFromEncoded(bytes).toComposeImageBitmap()

    /** Height (dp) the card naturally needs for [style] at [CARD_WIDTH]. */
    @OptIn(ExperimentalComposeUiApi::class)
    fun measureHeightDp(post: XPost, images: CardImages, style: CardStyle): Float {
        var measuredPx = 0
        val widthPx = ceil(CARD_WIDTH.value).toInt()
        val scene = ImageComposeScene(width = widthPx, height = 8000, density = Density(1f)) {
            Box(Modifier.wrapContentHeight(Alignment.Top, unbounded = true).onSizeChanged { measuredPx = it.height }) {
                PostCard(post, images, style.copy(aspect = CardAspect.AUTO))
            }
        }
        try {
            scene.render()
        } finally {
            scene.close()
        }
        return measuredPx.toFloat()
    }

    /** Final canvas height in dp, honoring the chosen aspect ratio (never cropping content). */
    fun canvasHeightDp(post: XPost, images: CardImages, style: CardStyle): Float {
        val natural = measureHeightDp(post, images, style)
        val ratio = style.aspect.ratio ?: return natural
        val wanted = CARD_WIDTH.value / ratio
        return max(natural, wanted)
    }

    /** Renders to a PNG file and returns its path. */
    @OptIn(ExperimentalComposeUiApi::class)
    suspend fun exportPng(post: XPost, images: CardImages, style: CardStyle, dir: Path): Path = withContext(Dispatchers.Default) {
        val heightDp = canvasHeightDp(post, images, style)
        val wPx = ceil(CARD_WIDTH.value * SCALE).toInt()
        val hPx = ceil(heightDp * SCALE).toInt()
        val scene = ImageComposeScene(width = wPx, height = hPx, density = Density(SCALE)) {
            PostCard(post, images, style, fixedHeight = heightDp.dp)
        }
        val awt = try {
            scene.render().toComposeImageBitmap().toAwtImage()
        } finally {
            scene.close()
        }
        withContext(Dispatchers.IO) {
            Files.createDirectories(dir)
            val target = FileNames.unique(dir, FileNames.sanitize("${post.authorHandle}_${post.id}_card"), "png")
            ImageIO.write(awt, "png", target.toFile())
            target
        }
    }
}
