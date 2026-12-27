package app.linkload.ui.card

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import app.linkload.core.model.XPost
import app.linkload.core.x.XService
import app.linkload.ui.components.ChoiceChips
import app.linkload.ui.components.SectionLabel
import app.linkload.ui.components.TipIconButton
import app.linkload.ui.theme.AppIcons
import app.linkload.ui.theme.Corner
import app.linkload.ui.theme.Space
import java.nio.file.Path
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Live-preview editor for the post card. The preview uses the same [PostCard] composable as the export.
 */
@Composable
fun PostCardEditor(
    post: XPost,
    x: XService,
    destination: Path,
    onExported: (Path) -> Unit,
    onError: (String) -> Unit,
    onClose: () -> Unit,
) {
    var style by remember { mutableStateOf(CardStyle()) }
    var images by remember { mutableStateOf<CardImages?>(null) }
    var exporting by remember { mutableStateOf(false) }
    var previewHeight by remember { mutableStateOf<Float?>(null) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(post.id) { images = PostCardRenderer.loadImages(post, x) }
    LaunchedEffect(images, style) {
        val imgs = images ?: return@LaunchedEffect
        previewHeight = if (style.aspect == CardAspect.AUTO) null
        else withContext(Dispatchers.Default) { PostCardRenderer.canvasHeightDp(post, imgs, style) }
    }

    Row(Modifier.widthIn(max = 1100.dp).fillMaxWidth().heightIn(max = 760.dp).fillMaxHeight()) {
        // ---- preview
        Box(
            Modifier.weight(1f).fillMaxHeight()
                .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                .verticalScroll(rememberScrollState())
                .padding(Space.xl),
            contentAlignment = Alignment.TopCenter,
        ) {
            val imgs = images
            if (imgs == null) {
                Column(Modifier.fillMaxWidth().padding(top = 200.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator()
                    Spacer(Modifier.height(Space.m))
                    Text("Loading images…", style = MaterialTheme.typography.bodyMedium)
                }
            } else {
                BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                    // Shrink the 600 dp card to fit narrow windows; the export is always full size.
                    val fit = (maxWidth / CARD_WIDTH).coerceAtMost(1f)
                    val cardHeight = previewHeight
                    Box(
                        Modifier.requiredWidth(CARD_WIDTH)
                            .graphicsLayer(scaleX = fit, scaleY = fit, transformOrigin = TransformOrigin(0.5f, 0f))
                            .clip(Corner.small),
                    ) {
                        PostCard(post, imgs, style, fixedHeight = cardHeight?.dp)
                    }
                }
            }
        }

        // ---- controls
        Column(Modifier.width(360.dp).fillMaxHeight().padding(Space.xl)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Post card", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                TipIconButton(AppIcons.Close, "Close (Esc)", onClose)
            }
            Spacer(Modifier.height(Space.m))
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Space.l)) {
                Column {
                    SectionLabel("Style")
                    Spacer(Modifier.height(Space.s))
                    ChoiceChips(CardTheme.entries.toList(), style.theme, { it.label }, { style = style.copy(theme = it) })
                }
                if (style.theme == CardTheme.GRADIENT) {
                    Column {
                        SectionLabel("Background")
                        Spacer(Modifier.height(Space.s))
                        Row(horizontalArrangement = Arrangement.spacedBy(Space.m)) {
                            GRADIENTS.forEach { g ->
                                val selected = g == style.gradient
                                Box(
                                    Modifier.size(36.dp).clip(CircleShape)
                                        .background(Brush.linearGradient(g.colors))
                                        .border(if (selected) 3.dp else 0.dp, MaterialTheme.colorScheme.primary, CircleShape)
                                        .clickable { style = style.copy(gradient = g) },
                                )
                            }
                        }
                        Spacer(Modifier.height(Space.s))
                        Toggle("Dark card", style.darkCardOnGradient) { style = style.copy(darkCardOnGradient = it) }
                    }
                }
                Column {
                    SectionLabel("Aspect ratio")
                    Spacer(Modifier.height(Space.s))
                    ChoiceChips(CardAspect.entries.toList(), style.aspect, { it.label }, { style = style.copy(aspect = it) })
                }
                Column {
                    SectionLabel("Padding")
                    Spacer(Modifier.height(Space.s))
                    ChoiceChips(CardPadding.entries.toList(), style.padding, { it.label }, { style = style.copy(padding = it) })
                }
                HorizontalDivider()
                Toggle("Show likes, reposts and views", style.showStats) { style = style.copy(showStats = it) }
                Toggle("Show date", style.showDate) { style = style.copy(showDate = it) }
                if (post.media.isNotEmpty() || post.quote?.media?.isNotEmpty() == true) {
                    Toggle("Show media", style.showMedia) { style = style.copy(showMedia = it) }
                }
                Toggle("Round avatar", style.roundAvatar) { style = style.copy(roundAvatar = it) }
            }
            Spacer(Modifier.height(Space.l))
            Text("Exports a 1200 px wide PNG to your download folder.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(Space.s))
            Row(horizontalArrangement = Arrangement.spacedBy(Space.m)) {
                OutlinedButton(onClick = onClose, shape = Corner.medium) { Text("Cancel") }
                Button(
                    onClick = onClick@{
                        val imgs = images ?: return@onClick
                        exporting = true
                        scope.launch {
                            try {
                                onExported(PostCardRenderer.exportPng(post, imgs, style, destination))
                            } catch (e: Exception) {
                                onError("Couldn't save the image: ${e.message}")
                            } finally {
                                exporting = false
                            }
                        }
                    },
                    enabled = images != null && !exporting,
                    shape = Corner.medium,
                    modifier = Modifier.weight(1f),
                ) {
                    if (exporting) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                    else Icon(AppIcons.Download, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(Space.s))
                    Text("Export PNG")
                }
            }
        }
    }
}

@Composable
private fun Toggle(label: String, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!value) }, verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Switch(value, onChange)
    }
}
