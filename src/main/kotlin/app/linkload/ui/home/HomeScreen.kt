@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.linkload.ui.home

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkload.core.link.DetectionResult
import app.linkload.core.model.AudioFormat
import app.linkload.core.model.LinkKind
import app.linkload.core.model.MediaInfo
import app.linkload.core.model.OutputFormat
import app.linkload.core.model.Platform
import app.linkload.core.model.XPost
import app.linkload.core.model.XPostKind
import app.linkload.core.storage.HistoryEntry
import app.linkload.core.util.Format
import app.linkload.ui.components.ChoiceChips
import app.linkload.ui.components.ClipEditor
import app.linkload.ui.components.NetImage
import app.linkload.ui.components.PlatformBadge
import app.linkload.ui.components.ProcessingOptions
import app.linkload.ui.components.SectionLabel
import app.linkload.ui.components.SkeletonBox
import app.linkload.ui.components.TimelineFrames
import app.linkload.ui.components.TipIconButton
import app.linkload.ui.components.clickableRow
import app.linkload.ui.theme.AppColors
import app.linkload.ui.theme.AppIcons
import app.linkload.ui.theme.Corner
import app.linkload.ui.theme.LocalIsDark
import app.linkload.ui.theme.PageWidth
import app.linkload.ui.theme.PlatformColors
import app.linkload.ui.theme.Space

/** Room Home needs (without the navigation rail) for two columns: a window of about 1200 dp. */
private val TWO_COLUMNS_FROM = 1080.dp
private val WideContentWidth = 1400.dp
private val PanelWidth = 400.dp

private val QUALITY_STEPS = listOf(2160, 1440, 1080, 720, 480, 360)

@Composable
fun HomeScreen(
    vm: HomeViewModel,
    destinationLabel: String,
    recent: List<HistoryEntry>,
    inputFocus: FocusRequester,
    onInputFocused: (Boolean) -> Unit,
    onDownload: (pickFolder: Boolean) -> Unit,
    onOpenCardEditor: (XPost) -> Unit,
    onPasteFromClipboard: () -> Unit,
    onOpenUrl: (String) -> Unit,
    onCopyText: (String) -> Unit,
    timelineFramesFor: (MediaInfo, kotlinx.coroutines.CoroutineScope) -> TimelineFrames?,
    onOpenRecent: (HistoryEntry) -> Unit,
    onShowAllRecent: () -> Unit,
    onHideRecent: () -> Unit,
    onOpenSignInSettings: () -> Unit,
    isSignedIn: (Platform) -> Boolean,
) {
    val s by vm.state.collectAsState()
    val pageScroll = rememberScrollState()
    val contentScroll = rememberScrollState()

    BoxWithConstraints(Modifier.fillMaxSize()) {
        // Two columns need a loaded link and the room for them.
        val columns = maxWidth >= TWO_COLUMNS_FROM && (s.loaded || s.preview is Preview.Loading)
        // The paste field must stay at the same place in this tree in every layout: if it were rebuilt when the layout
        // switches, it would lose keyboard focus in the middle of typing a link.
        Column(Modifier.fillMaxSize()) {
            Column(
                Modifier.weight(1f).fillMaxWidth()
                    .then(if (columns) Modifier else Modifier.verticalScroll(pageScroll))
                    .padding(horizontal = Space.xxl, vertical = Space.xl),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Column(
                    if (columns) Modifier.widthIn(max = WideContentWidth).fillMaxSize()
                    else Modifier.widthIn(max = PageWidth).fillMaxWidth().animateContentSize(),
                ) {
                    val idle = s.preview is Preview.None
                    AnimatedVisibility(idle, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
                        Column(Modifier.fillMaxWidth().padding(top = Space.xxxl, bottom = Space.xl), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("Paste a link to get started", style = MaterialTheme.typography.displaySmall, textAlign = TextAlign.Center)
                            Spacer(Modifier.height(Space.s))
                            Text(
                                "Videos, Shorts, Reels, playlists, posts, VODs and clips from YouTube, X, Twitch, Instagram and TikTok.",
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }

                    // ---- clipboard suggestion chip
                    AnimatedVisibility(s.clipboardSuggestion != null, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
                        val link = s.clipboardSuggestion
                        if (link != null) {
                            Row(Modifier.fillMaxWidth().padding(bottom = Space.m), horizontalArrangement = Arrangement.Center) {
                                Surface(shape = Corner.pill, color = MaterialTheme.colorScheme.secondaryContainer) {
                                    Row(Modifier.padding(start = Space.l, end = Space.xs), verticalAlignment = Alignment.CenterVertically) {
                                        Box(Modifier.size(8.dp).clip(CircleShape).background(PlatformColors.of(link.platform, LocalIsDark.current)))
                                        Spacer(Modifier.width(Space.s))
                                        Text("${link.platform.displayName} ${link.kind.label.lowercase()} link in your clipboard", style = MaterialTheme.typography.labelLarge)
                                        TextButton(onClick = vm::useSuggestion) { Text("Use it") }
                                        TipIconButton(AppIcons.Close, "Dismiss", vm::dismissSuggestion)
                                    }
                                }
                            }
                        }
                    }

                    PasteField(
                        value = s.input,
                        detection = s.detection,
                        focus = inputFocus,
                        onFocused = onInputFocused,
                        onChange = vm::onInputChange,
                        onPaste = onPasteFromClipboard,
                        onClear = vm::clear,
                        onSubmit = { if (s.canDownload) submit(s, onDownload, onOpenCardEditor) },
                    )
                    (s.detection as? DetectionResult.Failure)?.let {
                        Text(
                            it.message,
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(start = Space.xl, top = Space.s),
                        )
                    }

                    val igLink = s.link?.takeIf { it.platform == Platform.INSTAGRAM }
                    if (igLink != null && !isSignedIn(igLink.platform)) {
                        Spacer(Modifier.height(Space.m))
                        Surface(shape = Corner.medium, color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.fillMaxWidth()) {
                            Row(Modifier.padding(start = Space.l, end = Space.s, top = Space.xs, bottom = Space.xs), verticalAlignment = Alignment.CenterVertically) {
                                Icon(AppIcons.Info, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSecondaryContainer)
                                Spacer(Modifier.width(Space.m))
                                Text(
                                    "Instagram usually needs you signed in. Connect your account once in Accounts.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier = Modifier.weight(1f),
                                )
                                TextButton(onClick = onOpenSignInSettings) { Text("Connect") }
                            }
                        }
                    }

                    if (columns) {
                        Spacer(Modifier.height(Space.l))
                        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(Space.xl)) {
                            Column(
                                Modifier.weight(1f).fillMaxHeight().verticalScroll(contentScroll),
                                verticalArrangement = Arrangement.spacedBy(Space.l),
                            ) {
                                PreviewArea(s, vm, onOpenSignInSettings)
                                OptionsContent(OptionsPart.CONTENT, s, vm, onOpenUrl, onCopyText, timelineFramesFor)
                                if (recent.isNotEmpty()) {
                                    RecentStrip(recent, onOpenRecent, onShowAllRecent, onHideRecent, Modifier.padding(top = Space.s))
                                }
                            }
                            OptionsPanel(s) {
                                if (s.loaded) {
                                    Column(
                                        Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(Space.l),
                                        verticalArrangement = Arrangement.spacedBy(Space.l),
                                    ) {
                                        OptionsContent(OptionsPart.CHOICES, s, vm, onOpenUrl, onCopyText, timelineFramesFor)
                                    }
                                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                                    PanelActions(s, destinationLabel, onDownload, onOpenCardEditor)
                                } else {
                                    OptionsSkeleton()
                                }
                            }
                        }
                    } else {
                        Spacer(Modifier.height(Space.xl))
                        PreviewArea(s, vm, onOpenSignInSettings)
                        if (s.loaded) {
                            Spacer(Modifier.height(Space.l))
                            Column(verticalArrangement = Arrangement.spacedBy(Space.l)) {
                                OptionsContent(OptionsPart.ALL, s, vm, onOpenUrl, onCopyText, timelineFramesFor)
                            }
                        }
                        if (recent.isNotEmpty()) {
                            RecentStrip(recent, onOpenRecent, onShowAllRecent, onHideRecent, Modifier.padding(top = Space.xxxl))
                        }
                    }
                }
            }
            if (s.loaded && !columns) ActionBar(s, destinationLabel, onDownload, onOpenCardEditor)
        }
    }
}

@Composable
private fun PreviewArea(s: HomeState, vm: HomeViewModel, onOpenSignInSettings: () -> Unit) {
    AnimatedContent(
        targetState = s.preview,
        contentKey = { p -> p::class },
        transitionSpec = { fadeIn() togetherWith fadeOut() },
        label = "preview",
    ) { preview ->
        when (preview) {
            Preview.None -> Spacer(Modifier.height(0.dp))
            is Preview.Loading -> SkeletonPreview()
            is Preview.Failed -> PreviewError(preview, onRetry = vm::retryPreview, onOpenSignInSettings = onOpenSignInSettings)
            is Preview.Media -> MediaPreview(preview.link.kind, preview.info, preview.link.platform)
            is Preview.Post -> PostPreview(preview.post)
            is Preview.Gallery -> GalleryPreview(preview)
        }
    }
}

private fun submit(s: HomeState, onDownload: (Boolean) -> Unit, onOpenCardEditor: (XPost) -> Unit) {
    val p = s.preview
    if (p is Preview.Post && s.xMode == XMode.CARD) onOpenCardEditor(p.post) else onDownload(false)
}

// ---------------------------------------------------------------------------------- paste field

@Composable
private fun PasteField(
    value: String,
    detection: DetectionResult,
    focus: FocusRequester,
    onFocused: (Boolean) -> Unit,
    onChange: (String) -> Unit,
    onPaste: () -> Unit,
    onClear: () -> Unit,
    onSubmit: () -> Unit,
) {
    val link = (detection as? DetectionResult.Success)?.link
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        placeholder = { Text("Paste a YouTube, X, Twitch, Instagram or TikTok link") },
        singleLine = true,
        shape = Corner.extraLarge,
        textStyle = MaterialTheme.typography.bodyLarge,
        leadingIcon = {
            AnimatedContent(link?.platform, label = "badge") { platform ->
                if (platform != null) PlatformBadge(platform, Modifier.padding(start = Space.m, end = Space.s))
                else Icon(AppIcons.Link, null, Modifier.padding(start = Space.xs), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        trailingIcon = {
            // inside a text field, buttons would otherwise show its typing cursor
            Row(Modifier.padding(end = Space.s).pointerHoverIcon(PointerIcon.Default, overrideDescendants = true), verticalAlignment = Alignment.CenterVertically) {
                if (value.isNotEmpty()) TipIconButton(AppIcons.Close, "Clear (Esc)", onClear)
                FilledTonalButton(onClick = onPaste, shape = Corner.pill) {
                    Icon(AppIcons.Paste, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(Space.s))
                    Text("Paste")
                }
            }
        },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
        keyboardActions = KeyboardActions(onGo = { onSubmit() }),
        colors = OutlinedTextFieldDefaults.colors(
            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
            focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
            unfocusedBorderColor = MaterialTheme.colorScheme.outline,
        ),
        modifier = Modifier.fillMaxWidth().heightIn(min = 60.dp)
            .focusRequester(focus)
            .onFocusChanged { onFocused(it.isFocused) }
            .onPreviewKeyEvent { e ->
                when {
                    e.type != KeyEventType.KeyDown -> false
                    e.key == Key.Enter || e.key == Key.NumPadEnter -> { onSubmit(); true }
                    e.key == Key.Escape && value.isNotEmpty() -> { onClear(); true }
                    else -> false
                }
            },
    )
}

// ---------------------------------------------------------------------------------- previews

@Composable
private fun PreviewSurface(content: @Composable () -> Unit) {
    Surface(
        shape = Corner.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
        modifier = Modifier.fillMaxWidth(),
    ) { Box(Modifier.padding(Space.l)) { content() } }
}

@Composable
private fun SkeletonPreview() = PreviewSurface {
    Row {
        SkeletonBox(Modifier.width(256.dp).aspectRatio(16f / 9f), Corner.medium)
        Spacer(Modifier.width(Space.xl))
        Column(Modifier.weight(1f).padding(top = Space.xs)) {
            SkeletonBox(Modifier.width(80.dp).height(22.dp), Corner.pill)
            Spacer(Modifier.height(Space.m))
            SkeletonBox(Modifier.fillMaxWidth(0.9f).height(20.dp))
            Spacer(Modifier.height(Space.s))
            SkeletonBox(Modifier.fillMaxWidth(0.6f).height(20.dp))
            Spacer(Modifier.height(Space.l))
            SkeletonBox(Modifier.fillMaxWidth(0.4f).height(14.dp))
        }
    }
}

@Composable
private fun PreviewError(p: Preview.Failed, onRetry: () -> Unit, onOpenSignInSettings: () -> Unit) = PreviewSurface {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(AppIcons.Error, null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(28.dp))
        Spacer(Modifier.width(Space.m))
        Column(Modifier.weight(1f)) {
            Text(p.error.message, style = MaterialTheme.typography.titleSmall)
            p.error.details?.lineSequence()?.firstOrNull { it.isNotBlank() }?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        if (p.error.kind == app.linkload.core.model.ErrorKind.NEEDS_ACCOUNT || p.error.kind == app.linkload.core.model.ErrorKind.COOKIES) {
            TextButton(onClick = onOpenSignInSettings) { Text("Sign-in settings") }
            Spacer(Modifier.width(Space.xs))
        }
        OutlinedButton(onClick = onRetry) { Text("Retry") }
    }
}

@Composable
private fun MediaPreview(kind: LinkKind, info: MediaInfo, platform: Platform) = PreviewSurface {
    Row {
        Box(Modifier.width(256.dp).aspectRatio(16f / 9f).clip(Corner.medium)) {
            NetImage(info.thumbnail, Modifier.fillMaxSize())
            val badge = when {
                info.isLive -> "LIVE"
                info.playlist != null -> "${info.playlist.entries.size} videos"
                info.durationSeconds != null -> Format.duration(info.durationSeconds)
                else -> null
            }
            if (badge != null) {
                Surface(
                    color = if (info.isLive) AppColors.live else AppColors.overlay,
                    shape = Corner.small,
                    modifier = Modifier.align(Alignment.BottomEnd).padding(Space.s),
                ) {
                    Text(badge, color = AppColors.onOverlay, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(horizontal = Space.s, vertical = Space.xs))
                }
            }
        }
        Spacer(Modifier.width(Space.xl))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                PlatformBadge(platform)
                Spacer(Modifier.width(Space.s))
                Text(kind.label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(Space.s))
            Text(info.title, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            info.uploader?.let {
                Spacer(Modifier.height(Space.s))
                Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            val stats = listOfNotNull(
                info.viewCount?.let { "${Format.compactCount(it)} views" },
                info.likeCount?.let { "${Format.compactCount(it)} likes" },
            )
            if (stats.isNotEmpty()) {
                Spacer(Modifier.height(Space.xs))
                Text(stats.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun PostPreview(post: XPost) = PreviewSurface {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            NetImage(post.avatarUrl, Modifier.size(44.dp).clip(CircleShape))
            Spacer(Modifier.width(Space.m))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(post.authorName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (post.verified) {
                        Spacer(Modifier.width(Space.xs))
                        Icon(AppIcons.CheckCircle, "Verified", Modifier.size(16.dp), tint = AppColors.status.verified)
                    }
                }
                Text("@${post.authorHandle}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            PlatformBadge(Platform.X, label = when (post.kind) {
                XPostKind.VIDEO -> "Video post"
                XPostKind.IMAGES -> "${post.photos.size} image${if (post.photos.size == 1) "" else "s"}"
                XPostKind.GIF -> "GIF post"
                XPostKind.TEXT -> "Text post"
                XPostKind.MIXED -> "Media post"
            })
        }
        if (post.displayText.isNotBlank()) {
            Spacer(Modifier.height(Space.s))
            Text(post.displayText, style = MaterialTheme.typography.bodyLarge, maxLines = 6, overflow = TextOverflow.Ellipsis)
        }
        val thumbs = post.media.mapNotNull { it.thumbnailUrl ?: it.url.takeIf { _ -> it.type == app.linkload.core.model.XMediaType.PHOTO } }
        if (thumbs.isNotEmpty()) {
            Spacer(Modifier.height(Space.m))
            Row(horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                thumbs.take(4).forEach { NetImage(it, Modifier.weight(1f, fill = false).heightIn(max = 110.dp).aspectRatio(1.4f).clip(Corner.small)) }
            }
        }
        val stats = listOfNotNull(
            post.likes?.let { "${Format.compactCount(it)} likes" },
            post.reposts?.let { "${Format.compactCount(it)} reposts" },
            post.views?.let { "${Format.compactCount(it)} views" },
            post.createdAtEpoch?.let { Format.postDate(it) },
        )
        if (stats.isNotEmpty()) {
            Spacer(Modifier.height(Space.s))
            Text(stats.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

// ---------------------------------------------------------------------------------- options

/** Which options to show. [CONTENT] needs width (timeline, pictures, playlist items); [CHOICES] fit a narrow panel. */
private enum class OptionsPart(val content: Boolean, val choices: Boolean) {
    CONTENT(true, false), CHOICES(false, true), ALL(true, true)
}

@Composable
private fun OptionsContent(
    part: OptionsPart,
    s: HomeState,
    vm: HomeViewModel,
    onOpenUrl: (String) -> Unit,
    onCopyText: (String) -> Unit,
    timelineFramesFor: (MediaInfo, kotlinx.coroutines.CoroutineScope) -> TimelineFrames?,
) {
    when (val p = s.preview) {
        is Preview.Media -> MediaOptionsPanel(part, s, p, vm, onOpenUrl, timelineFramesFor)
        is Preview.Post -> PostOptionsPanel(part, s, p.post, vm, onCopyText)
        is Preview.Gallery -> GalleryOptionsPanel(part, s, p, vm)
        else -> Unit
    }
}

/** The card on the right in the two-column layout. */
@Composable
private fun OptionsPanel(s: HomeState, content: @Composable ColumnScope.() -> Unit) {
    // a new link starts at the top of its options
    androidx.compose.runtime.key(s.link?.canonicalUrl) {
        Surface(
            shape = Corner.large,
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
            modifier = Modifier.width(PanelWidth).fillMaxHeight(),
        ) { Column(content = content) }
    }
}

@Composable
private fun OptionsSkeleton() {
    Column(Modifier.padding(Space.l), verticalArrangement = Arrangement.spacedBy(Space.l)) {
        repeat(3) {
            SkeletonBox(Modifier.width(80.dp).height(16.dp))
            SkeletonBox(Modifier.fillMaxWidth().height(32.dp))
        }
    }
}

@Composable
private fun MediaOptionsPanel(
    part: OptionsPart,
    s: HomeState,
    p: Preview.Media,
    vm: HomeViewModel,
    onOpenUrl: (String) -> Unit,
    timelineFramesFor: (MediaInfo, kotlinx.coroutines.CoroutineScope) -> TimelineFrames?,
) {
    val o = s.options
    val info = p.info

    if (info.isLive) {
        if (!part.choices) return
        InfoBanner(
            AppIcons.Record,
            "This stream is live. LinkLoad records from now until you press Stop in Downloads, then saves an MP4.",
        )
        ProcessingOptions(o.processing, vm::setProcessing, canShrink = false)
        return
    }

    if (part.content) {
        if (p.link.kind == LinkKind.Slideshow || (p.link.platform == Platform.TIKTOK && !info.hasVideo)) {
            InfoBanner(
                AppIcons.Music,
                "This is a photo slideshow. Only its sound can be saved right now: the photo downloader (gallery-dl) isn't available" +
                    (if (app.linkload.core.platform.Os.isMac) ". Install it with: brew install gallery-dl" else "."),
            )
        }
        // playlist choices
        val kind = p.link.kind
        if (kind is LinkKind.VideoInPlaylist) {
            Column {
                SectionLabel("This link is part of a playlist")
                Spacer(Modifier.height(Space.s))
                ChoiceChips(listOf(false, true), o.playlist, { if (it) "Whole playlist" else "Just this video" }, vm::setWholePlaylist)
            }
        }
        info.playlist?.let { pl -> PlaylistPicker(s, pl, vm) }

        s.clipDuration?.let { duration ->
            // Created once per video; frames load lazily when the clip timeline is shown.
            val framesScope = androidx.compose.runtime.rememberCoroutineScope()
            val frames = androidx.compose.runtime.remember(p.info.id, p.link.canonicalUrl) { timelineFramesFor(p.info, framesScope) }
            ClipEditor(
                durationSeconds = duration,
                range = o.clip,
                onRangeChange = vm::setClip,
                preciseCuts = o.preciseCuts,
                onPreciseCutsChange = vm::setPreciseCuts,
                thumbnail = info.thumbnail,
                frames = frames,
                initialStart = p.link.startSeconds?.toDouble(),
                previewUrlAt = { sec -> previewUrl(p.link, sec) },
                onOpenUrl = onOpenUrl,
            )
        }
    }
    if (part.choices) {
        // format
        Column {
            SectionLabel("Format")
            Spacer(Modifier.height(Space.s))
            val formats = if (info.hasVideo) listOf(OutputFormat.MP4, OutputFormat.MOV, OutputFormat.AUDIO) else listOf(OutputFormat.AUDIO)
            ChoiceChips(formats, o.format, { it.label }, vm::setFormat)
        }

        if (o.format == OutputFormat.AUDIO) {
            AudioChoices(o.audioFormat, o.mp3Bitrate, vm)
        } else {
            Column {
                SectionLabel("Quality")
                Spacer(Modifier.height(Space.s))
                val available = if (info.playlist != null) QUALITY_STEPS
                else QUALITY_STEPS.filter { q -> info.availableHeights.any { it >= q } }.ifEmpty { info.availableHeights.take(1) }
                ChoiceChips(listOf<Int?>(null) + available, o.maxHeight, { h -> h?.let(::qualityLabel) ?: "Best" }, vm::setHeight)
            }
            if (o.format == OutputFormat.MOV && (o.maxHeight == null || o.maxHeight > 1080) && !o.maxCompatibility) {
                InfoBanner(AppIcons.Info, "Above 1080p, YouTube only offers VP9/AV1. Turn on “Maximum compatibility” under More if QuickTime can't play the file.")
            }
        }

        ProcessingOptions(o.processing, vm::setProcessing, canShrink = o.format != OutputFormat.AUDIO)

        // extras
        Column {
            // moved left by the button's own padding, so its text lines up with the labels above
            TextButton(onClick = vm::toggleMore, modifier = Modifier.offset(x = -Space.m)) {
                Text(if (s.showMore) "Fewer options" else "More options")
                Icon(if (s.showMore) AppIcons.ExpandLess else AppIcons.ExpandMore, null, Modifier.size(18.dp))
            }
            AnimatedVisibility(s.showMore, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
                Column(Modifier.padding(start = Space.s)) {
                    ToggleRow("Embed thumbnail as cover art", o.embedThumbnail, enabled = !o.processing.incognito && (o.format == OutputFormat.MP4 || (o.format == OutputFormat.AUDIO && o.audioFormat != AudioFormat.WAV))) { v ->
                        vm.updateOptions { it.copy(embedThumbnail = v) }
                    }
                    ToggleRow("Embed title, artist and date", o.embedMetadata, enabled = !o.processing.incognito) { v -> vm.updateOptions { it.copy(embedMetadata = v) } }
                    if (p.link.platform == Platform.YOUTUBE && s.options.clip == null) {
                        ToggleRow("Cut out sponsors, self-promo and \"subscribe\" reminders (SponsorBlock)", o.removeSponsors) { v ->
                            vm.updateOptions { it.copy(removeSponsors = v) }
                        }
                    }
                    if (p.link.platform == Platform.YOUTUBE && o.format == OutputFormat.MP4) {
                        ToggleRow("Download English subtitles", o.subtitles) { v -> vm.updateOptions { it.copy(subtitles = v) } }
                    }
                    if (o.format != OutputFormat.AUDIO) {
                        ToggleRow("Maximum compatibility (re-encode to H.264/AAC, slower)", o.maxCompatibility) { v -> vm.updateOptions { it.copy(maxCompatibility = v) } }
                    }
                }
            }
        }
    }
}

private fun qualityLabel(h: Int) = when (h) {
    2160 -> "4K"
    1440 -> "1440p"
    else -> "${h}p"
}

private fun previewUrl(link: app.linkload.core.model.DetectedLink, sec: Double): String? {
    val s = sec.toLong()
    return when {
        link.platform == Platform.YOUTUBE -> "https://www.youtube.com/watch?v=${link.id}&t=${s}s"
        link.kind == LinkKind.Vod -> "https://www.twitch.tv/videos/${link.id}?t=${s / 3600}h${(s % 3600) / 60}m${s % 60}s"
        else -> null
    }
}

@Composable
private fun AudioChoices(audio: AudioFormat, bitrate: Int, vm: HomeViewModel) {
    Column {
        SectionLabel("Audio format")
        Spacer(Modifier.height(Space.s))
        ChoiceChips(AudioFormat.entries.toList(), audio, { it.label }, vm::setAudioFormat)
    }
    if (audio == AudioFormat.MP3) {
        Column {
            SectionLabel("MP3 quality")
            Spacer(Modifier.height(Space.s))
            ChoiceChips(listOf(128, 192, 320), bitrate, { "$it kbps" }, vm::setBitrate)
        }
    }
}

@Composable
private fun PlaylistPicker(s: HomeState, pl: app.linkload.core.model.PlaylistInfo, vm: HomeViewModel) {
    val selected = s.playlistSelection
    val all = selected == null
    Column {
        SectionLabel("Playlist")
        Spacer(Modifier.height(Space.s))
        ChoiceChips(
            listOf(true, false), all,
            { if (it) "All ${pl.entries.size} videos" else "Choose videos" },
            vm::selectAllPlaylist,
        )
        AnimatedVisibility(!all) {
            Surface(
                shape = Corner.medium,
                color = MaterialTheme.colorScheme.surfaceContainer,
                modifier = Modifier.fillMaxWidth().padding(top = Space.s),
            ) {
                Column {
                    Row(Modifier.padding(horizontal = Space.m, vertical = Space.xs), verticalAlignment = Alignment.CenterVertically) {
                        Text("${selected?.size ?: pl.entries.size} of ${pl.entries.size} selected", style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                        TextButton(onClick = { vm.selectAllPlaylist(true) }) { Text("Select all") }
                    }
                    HorizontalDivider()
                    LazyColumn(Modifier.heightIn(max = 280.dp)) {
                        items(pl.entries, key = { it.index }) { e ->
                            val checked = selected == null || e.index in selected
                            Row(
                                Modifier.fillMaxWidth().clip(Corner.small).clickable { vm.togglePlaylistItem(e.index) }.padding(horizontal = Space.s, vertical = Space.xs),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(checked, onCheckedChange = { vm.togglePlaylistItem(e.index) })
                                Text("${e.index}.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(32.dp))
                                Text(e.title, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                e.durationSeconds?.let { Text(Format.duration(it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                                Spacer(Modifier.width(Space.s))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PostOptionsPanel(part: OptionsPart, s: HomeState, post: XPost, vm: HomeViewModel, onCopyText: (String) -> Unit) {
    val modes = buildList {
        if (post.videos.isNotEmpty() || post.gifs.isNotEmpty()) add(XMode.VIDEO)
        if (post.photos.isNotEmpty()) add(XMode.IMAGES)
        add(XMode.CARD)
    }
    if (part.choices) Column {
        SectionLabel("What do you want to save?")
        Spacer(Modifier.height(Space.s))
        ChoiceChips(modes, s.xMode, { if (it == XMode.VIDEO && post.videos.isEmpty()) "GIF" else it.label }, vm::setXMode)
    }
    when (s.xMode) {
        XMode.VIDEO -> if (part.choices) Column {
            SectionLabel("Format")
            Spacer(Modifier.height(Space.s))
            val formats = buildList {
                add(OutputFormat.MP4); add(OutputFormat.MOV); add(OutputFormat.AUDIO)
                if (post.gifs.isNotEmpty() || post.kind == XPostKind.GIF) add(OutputFormat.GIF)
            }
            ChoiceChips(formats, s.options.format, { it.label }, vm::setFormat)
            if (s.options.format == OutputFormat.AUDIO) {
                Spacer(Modifier.height(Space.m))
                AudioChoices(s.options.audioFormat, s.options.mp3Bitrate, vm)
            }
            Spacer(Modifier.height(Space.m))
            ProcessingOptions(s.options.processing, vm::setProcessing, canShrink = s.options.format != OutputFormat.AUDIO && s.options.format != OutputFormat.GIF)
        }
        XMode.IMAGES -> {
            if (part.content) Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SectionLabel("${s.selectedPhotos.size} of ${post.photos.size} images · original quality", Modifier.weight(1f))
                TextButton(onClick = { vm.selectAllPhotos(s.selectedPhotos.size != post.photos.size) }) {
                    Text(if (s.selectedPhotos.size == post.photos.size) "Select none" else "Select all")
                }
            }
            Spacer(Modifier.height(Space.s))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(Space.m)) {
                items(post.photos.indices.toList()) { i ->
                    val checked = i in s.selectedPhotos
                    Box(
                        Modifier.size(150.dp).clip(Corner.medium)
                            .border(if (checked) 3.dp else 1.dp, if (checked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant, Corner.medium)
                            .clickable { vm.togglePhoto(i) },
                    ) {
                        NetImage(post.photos[i].url, Modifier.fillMaxSize())
                        Checkbox(checked, { vm.togglePhoto(i) }, Modifier.align(Alignment.TopEnd))
                    }
                }
            }
            }
            if (part.choices) ProcessingOptions(s.options.processing, vm::setProcessing, canShrink = false)
        }
        XMode.CARD -> if (part.choices) Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Turn this post into a clean image card you can share. Pick a style and export a PNG.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            if (post.text.isNotBlank()) {
                AssistChip(onClick = { onCopyText(post.text) }, label = { Text("Copy text") }, leadingIcon = { Icon(AppIcons.Copy, null, Modifier.size(16.dp)) })
            }
        }
    }
}

@Composable
private fun ToggleRow(label: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.clickableRow(enabled) { onChange(!checked) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f),
            color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f))
        Switch(checked = checked && enabled, onCheckedChange = onChange, enabled = enabled)
    }
}

@Composable
fun InfoBanner(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String) {
    Surface(shape = Corner.medium, color = MaterialTheme.colorScheme.tertiaryContainer, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(Space.m), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = MaterialTheme.colorScheme.onTertiaryContainer, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(Space.m))
            Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onTertiaryContainer)
        }
    }
}

// ---------------------------------------------------------------------------------- actions & recent

/** Bottom of the options card in the two-column layout. */
@Composable
private fun PanelActions(s: HomeState, destinationLabel: String, onDownload: (Boolean) -> Unit, onOpenCardEditor: (XPost) -> Unit) {
    Column(Modifier.padding(Space.l), verticalArrangement = Arrangement.spacedBy(Space.s)) {
        Row(horizontalArrangement = Arrangement.spacedBy(Space.s)) {
            DownloadButton(s, onDownload, onOpenCardEditor, Modifier.weight(1f))
            if (!s.isPostCard) SaveToButton(s, onDownload)
        }
        if (!s.isPostCard) SavesTo(destinationLabel)
    }
}

/** Fixed bar under the page in the one-column layout, so Download never scrolls away. */
@Composable
private fun ActionBar(s: HomeState, destinationLabel: String, onDownload: (Boolean) -> Unit, onOpenCardEditor: (XPost) -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            Row(
                Modifier.padding(horizontal = Space.xxl, vertical = Space.m).widthIn(max = PageWidth).fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Space.m),
            ) {
                Column(Modifier.weight(1f)) {
                    Text(s.summary, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (!s.isPostCard) SavesTo(destinationLabel)
                }
                if (!s.isPostCard) SaveToButton(s, onDownload)
                DownloadButton(s, onDownload, onOpenCardEditor)
            }
        }
    }
}

@Composable
private fun DownloadButton(s: HomeState, onDownload: (Boolean) -> Unit, onOpenCardEditor: (XPost) -> Unit, modifier: Modifier = Modifier) {
    val p = s.preview
    val isLive = (p as? Preview.Media)?.info?.isLive == true
    Button(onClick = { submit(s, onDownload, onOpenCardEditor) }, enabled = s.canDownload, shape = Corner.medium, modifier = modifier.height(48.dp)) {
        if (s.starting) {
            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
        } else {
            Icon(if (s.isPostCard) AppIcons.Card else if (isLive) AppIcons.Record else AppIcons.Download, null, Modifier.size(20.dp))
        }
        Spacer(Modifier.width(Space.m))
        Text(
            when {
                s.isPostCard -> "Create post card"
                isLive -> "Start recording"
                s.options.clip != null -> "Download clip"
                p is Preview.Gallery -> "Download ${s.selectedItems.size} file${if (s.selectedItems.size == 1) "" else "s"}"
                else -> "Download"
            },
            style = MaterialTheme.typography.titleSmall,
            maxLines = 1,
        )
    }
}

@Composable
private fun SaveToButton(s: HomeState, onDownload: (Boolean) -> Unit) {
    OutlinedButton(onClick = { onDownload(true) }, enabled = s.canDownload, shape = Corner.medium, modifier = Modifier.height(48.dp)) {
        Icon(AppIcons.FolderOpen, null, Modifier.size(18.dp))
        Spacer(Modifier.width(Space.s))
        Text("Save to…", maxLines = 1)
    }
}

@Composable
private fun SavesTo(destinationLabel: String) {
    Text(
        "Saves to $destinationLabel",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun RecentStrip(recent: List<HistoryEntry>, onOpen: (HistoryEntry) -> Unit, onShowAll: () -> Unit, onHide: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Recent", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            TextButton(onClick = onHide) { Text("Hide") }
            TextButton(onClick = onShowAll) { Text("Show all") }
        }
        Spacer(Modifier.height(Space.s))
        // one row: as many as fit, at most five
        BoxWithConstraints {
            val slots = ((maxWidth + Space.m) / (140.dp + Space.m)).toInt().coerceIn(1, 5)
            Row(horizontalArrangement = Arrangement.spacedBy(Space.m)) {
                recent.take(slots).forEach { e ->
                    Surface(
                        onClick = { onOpen(e) },
                        shape = Corner.medium,
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.weight(1f),
                    ) {
                        Column {
                            NetImage(e.thumbnail, Modifier.fillMaxWidth().aspectRatio(16f / 9f))
                            Column(Modifier.padding(Space.s)) {
                                Text(e.title, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(e.formatLabel, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
                repeat(slots - recent.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

// ---------------------------------------------------------------------------------- photo posts (gallery-dl)

@Composable
private fun GalleryPreview(p: Preview.Gallery) = PreviewSurface {
    val info = p.info
    Row(verticalAlignment = Alignment.Top) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                PlatformBadge(p.link.platform)
                Spacer(Modifier.width(Space.s))
                val parts = listOfNotNull(
                    info.photos.size.takeIf { it > 0 }?.let { "$it photo${if (it == 1) "" else "s"}" },
                    info.videos.size.takeIf { it > 0 }?.let { "$it video${if (it == 1) "" else "s"}" },
                    info.items.count { it.type == app.linkload.core.gallery.GalleryItemType.AUDIO }.takeIf { it > 0 }?.let { "sound" },
                )
                Text(parts.joinToString(" · "), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            info.author?.let {
                Spacer(Modifier.height(Space.s))
                Text("@$it", style = MaterialTheme.typography.titleMedium)
            }
            info.caption?.takeIf { it.isNotBlank() }?.let {
                Spacer(Modifier.height(Space.s))
                Text(it, style = MaterialTheme.typography.bodyMedium, maxLines = 4, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun GalleryOptionsPanel(part: OptionsPart, s: HomeState, p: Preview.Gallery, vm: HomeViewModel) {
    val items = p.info.items
    val all = s.selectedItems.size == items.size
    if (part.content) Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SectionLabel("${s.selectedItems.size} of ${items.size} selected · original quality", Modifier.weight(1f))
            TextButton(onClick = { vm.selectAllItems(!all) }) { Text(if (all) "Select none" else "Select all") }
        }
        Spacer(Modifier.height(Space.s))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.m), verticalArrangement = Arrangement.spacedBy(Space.m)) {
            items.forEach { item ->
                val checked = item.index in s.selectedItems
                Box(
                    Modifier.size(140.dp).clip(Corner.medium)
                        .border(if (checked) 3.dp else 1.dp, if (checked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant, Corner.medium)
                        .clickable { vm.toggleItem(item.index) },
                ) {
                    when (item.type) {
                        app.linkload.core.gallery.GalleryItemType.PHOTO -> NetImage(item.url, Modifier.fillMaxSize())
                        app.linkload.core.gallery.GalleryItemType.VIDEO -> {
                            NetImage(item.thumbnail, Modifier.fillMaxSize())
                            Box(Modifier.align(Alignment.Center).size(40.dp).clip(CircleShape).background(AppColors.overlay), contentAlignment = Alignment.Center) {
                                Icon(AppIcons.Play, "Video", tint = AppColors.onOverlay, modifier = Modifier.size(24.dp))
                            }
                        }
                        app.linkload.core.gallery.GalleryItemType.AUDIO -> Box(
                            Modifier.fillMaxSize().background(MaterialTheme.colorScheme.secondaryContainer),
                            contentAlignment = Alignment.Center,
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Icon(AppIcons.Music, null, tint = MaterialTheme.colorScheme.onSecondaryContainer, modifier = Modifier.size(32.dp))
                                Text("Sound", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSecondaryContainer)
                            }
                        }
                    }
                    Checkbox(checked, { vm.toggleItem(item.index) }, Modifier.align(Alignment.TopEnd))
                    Surface(color = AppColors.overlay, shape = Corner.small, modifier = Modifier.align(Alignment.BottomStart).padding(Space.s)) {
                        Text("${item.index}", color = AppColors.onOverlay, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = Space.s, vertical = Space.xs))
                    }
                }
            }
        }
    }
    if (part.choices) ProcessingOptions(s.options.processing, vm::setProcessing, canShrink = p.info.videos.any { it.index in s.selectedItems })
}
