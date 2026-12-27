package app.linkload.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import app.linkload.core.model.ClipRange
import app.linkload.core.util.Format
import app.linkload.ui.theme.AppIcons
import app.linkload.ui.theme.Corner
import app.linkload.ui.theme.Mono
import app.linkload.ui.theme.Space
import java.awt.Cursor
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private const val MIN_CLIP = 1.0

private enum class DragTarget { START, END, RANGE }

/**
 * Clip a YouTube/Twitch video: drag the two handles (or the selected range) on a filmstrip timeline,
 * type exact times, or nudge by ±1 s. Only the selected section is downloaded.
 *
 * @param range null when clipping is off.
 * @param previewUrlAt link to the source at a given second (opens in the browser), or null if not supported.
 */
@Composable
fun ClipEditor(
    durationSeconds: Double,
    range: ClipRange?,
    onRangeChange: (ClipRange?) -> Unit,
    preciseCuts: Boolean,
    onPreciseCutsChange: (Boolean) -> Unit,
    thumbnail: String?,
    /** Real frames for the timeline (YouTube storyboards / Twitch frame grabs); null = repeat the thumbnail. */
    frames: TimelineFrames?,
    initialStart: Double?,
    previewUrlAt: ((Double) -> String?)?,
    onOpenUrl: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val enabled = range != null
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = Corner.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
    ) {
        Column(Modifier.padding(Space.l)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(AppIcons.Cut, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(Space.m))
                Column(Modifier.weight(1f)) {
                    Text("Clip", style = MaterialTheme.typography.titleSmall)
                    Text(
                        if (enabled) "Only ${Format.duration(range!!.length.roundToInt().toLong())} will be downloaded"
                        else "Download only part of the video",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = enabled,
                    onCheckedChange = { on ->
                        onRangeChange(if (on) defaultRange(durationSeconds, initialStart) else null)
                    },
                )
            }

            AnimatedVisibility(visible = enabled, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
                val r = range ?: defaultRange(durationSeconds, initialStart)
                Column {
                    Spacer(Modifier.height(Space.l))
                    Timeline(durationSeconds, r, thumbnail, frames) { onRangeChange(it) }
                    Spacer(Modifier.height(Space.s))
                    TimeTicks(durationSeconds)
                    Spacer(Modifier.height(Space.m))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.m)) {
                        TimeField("Start", r.start, Modifier.weight(1f),
                            onNudge = { d -> onRangeChange(clampStart(r, r.start + d, durationSeconds)) },
                        ) { v -> onRangeChange(clampStart(r, v, durationSeconds)) }
                        TimeField("End", r.end, Modifier.weight(1f),
                            onNudge = { d -> onRangeChange(clampEnd(r, r.end + d, durationSeconds)) },
                        ) { v -> onRangeChange(clampEnd(r, v, durationSeconds)) }
                        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(96.dp)) {
                            Text("Length", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(Format.clipTime(r.length), style = MaterialTheme.typography.titleMedium, fontFamily = Mono)
                        }
                    }
                    Spacer(Modifier.height(Space.s))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = preciseCuts, onCheckedChange = onPreciseCutsChange)
                        Column(Modifier.weight(1f)) {
                            Text("Exact cut points", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                if (preciseCuts) "Cuts on the exact frame (slower, re-encodes the edges)." else "Faster, but may start a few seconds early.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        val url = previewUrlAt?.invoke(r.start)
                        if (url != null) {
                            TextButton(onClick = { onOpenUrl(url) }) {
                                Icon(AppIcons.OpenInNew, null, Modifier.size(16.dp))
                                Spacer(Modifier.width(Space.s))
                                Text("Preview start in browser")
                            }
                        }
                        TextButton(onClick = { onRangeChange(ClipRange(0.0, durationSeconds)) }) { Text("Reset") }
                    }
                }
            }
        }
    }
}

private fun defaultRange(duration: Double, initialStart: Double?): ClipRange {
    val start = (initialStart ?: 0.0).coerceIn(0.0, max(0.0, duration - MIN_CLIP))
    val defaultLen = when {
        duration <= 60 -> duration
        else -> min(30.0, duration - start)
    }
    val end = if (initialStart == null && duration <= 60) duration else min(duration, start + max(MIN_CLIP, defaultLen))
    return ClipRange(start, max(end, start + MIN_CLIP).coerceAtMost(duration))
}

private fun clampStart(r: ClipRange, value: Double, duration: Double): ClipRange {
    val s = value.coerceIn(0.0, r.end - MIN_CLIP)
    return ClipRange(round1(s), r.end).takeIf { duration > 0 } ?: r
}

private fun clampEnd(r: ClipRange, value: Double, duration: Double): ClipRange {
    val e = value.coerceIn(r.start + MIN_CLIP, duration)
    return ClipRange(r.start, round1(e))
}

/** Snap to tenths of a second; dragging finer than that is meaningless for video. */
private fun round1(v: Double) = (v * 10).roundToInt() / 10.0

/**
 * Left edges of the start and end handles. They are centered on the cut points, but never overlap: a 30 s clip of a
 * long video is only a few pixels wide, and both handles have to stay visible and grabbable.
 */
internal fun handleLefts(startX: Float, endX: Float, width: Float, handle: Float, gap: Float): Pair<Float, Float> {
    val step = handle + gap
    val end = (endX - handle / 2).coerceIn(step.coerceAtMost(width - handle), width - handle)
    val start = (startX - handle / 2).coerceIn(0f, (width - handle - step).coerceAtLeast(0f))
    return if (end - start >= step) start to end
    else (start + step).let { e -> if (e <= width - handle) start to e else (width - handle - step) to (width - handle) }
}

@Composable
private fun Timeline(duration: Double, range: ClipRange, thumbnail: String?, frames: TimelineFrames?, onChange: (ClipRange) -> Unit) {
    val primary = MaterialTheme.colorScheme.primary
    val onPrimary = MaterialTheme.colorScheme.onPrimary
    val scrim = Color.Black.copy(alpha = 0.55f)
    val density = LocalDensity.current
    val handleWidthPx = with(density) { 14.dp.toPx() }
    val hitSlopPx = with(density) { 18.dp.toPx() }
    val handleGapPx = with(density) { 2.dp.toPx() }
    val latestRange by rememberUpdatedState(range)
    val latestOnChange by rememberUpdatedState(onChange)
    var dragging by remember { mutableStateOf<DragTarget?>(null) }
    var hoverX by remember { mutableStateOf<Float?>(null) }

    BoxWithConstraints(
        Modifier.fillMaxWidth().height(64.dp)
            .clip(Corner.medium)
            .pointerHoverIcon(PointerIcon(Cursor.getPredefinedCursor(Cursor.E_RESIZE_CURSOR))),
    ) {
        val widthPx = constraints.maxWidth.toFloat()
        val heightPx = constraints.maxHeight.toFloat()
        fun toX(sec: Double) = (sec / duration * widthPx).toFloat()
        fun toSec(x: Float) = (x / widthPx * duration).coerceIn(0.0, duration)

        // Filmstrip slots, roughly 16:9 each.
        val slots = max(1, (widthPx / (heightPx * 16f / 9f)).roundToInt())
        val slotTimes = remember(slots, duration) { (0 until slots).map { (it + 0.5) / slots * duration } }
        LaunchedEffect(frames, slotTimes) { frames?.prefetch(slotTimes) }

        // Thumbnail underneath: shown until real frames arrive (or when there are none).
        val thumbFrames = max(1, (widthPx / with(density) { 110.dp.toPx() }).toInt())
        Row(Modifier.fillMaxSize()) {
            repeat(thumbFrames) {
                NetImage(thumbnail, Modifier.weight(1f).fillMaxSize(), contentScale = ContentScale.Crop)
            }
        }

        Canvas(
            Modifier.fillMaxSize()
                .pointerInput(Unit) {
                    // Track the mouse for the hover preview (doesn't consume events).
                    awaitPointerEventScope {
                        while (true) {
                            val e = awaitPointerEvent()
                            when (e.type) {
                                PointerEventType.Move, PointerEventType.Enter -> hoverX = e.changes.firstOrNull()?.position?.x
                                PointerEventType.Exit -> hoverX = null
                                else -> Unit
                            }
                        }
                    }
                }
                .pointerInput(duration, widthPx) {
                    detectTapGestures { pos ->
                        // Tap moves the nearest handle there.
                        val r = latestRange
                        val sec = toSec(pos.x)
                        latestOnChange(
                            if (abs(sec - r.start) <= abs(sec - r.end)) clampStart(r, sec, duration) else clampEnd(r, sec, duration),
                        )
                    }
                }
                .pointerInput(duration, widthPx) {
                    var grabOffsetSec = 0.0
                    detectDragGestures(
                        onDragStart = { pos ->
                            val r = latestRange
                            // where the handles are drawn, which isn't exactly the cut points on very short clips
                            val (sl, el) = handleLefts(toX(r.start), toX(r.end), widthPx, handleWidthPx, handleGapPx)
                            val sx = sl + handleWidthPx / 2; val ex = el + handleWidthPx / 2
                            dragging = when {
                                abs(pos.x - sx) <= hitSlopPx && abs(pos.x - sx) <= abs(pos.x - ex) -> DragTarget.START
                                abs(pos.x - ex) <= hitSlopPx -> DragTarget.END
                                pos.x in sx..ex -> DragTarget.RANGE
                                pos.x < sx -> DragTarget.START
                                else -> DragTarget.END
                            }
                            // keep the distance to the cut point, so grabbing a handle doesn't move it
                            grabOffsetSec = toSec(pos.x) - (if (dragging == DragTarget.END) r.end else r.start)
                        },
                        onDragEnd = { dragging = null },
                        onDragCancel = { dragging = null },
                        onDrag = { change, _ ->
                            change.consume()
                            val r = latestRange
                            val sec = change.position.x / widthPx * duration - grabOffsetSec
                            val next = when (dragging) {
                                DragTarget.START -> clampStart(r, sec, duration)
                                DragTarget.END -> clampEnd(r, sec, duration)
                                DragTarget.RANGE -> {
                                    val len = r.length
                                    val s = sec.coerceIn(0.0, duration - len)
                                    ClipRange(round1(s), round1(s + len).coerceAtMost(duration))
                                }
                                null -> r
                            }
                            latestOnChange(next)
                        },
                    )
                },
        ) {
            // real frames (reading frameAt subscribes to loads, so this redraws as sheets arrive)
            if (frames != null) {
                val slotW = size.width / slots
                for ((i, t) in slotTimes.withIndex()) {
                    val f = frames.frameAt(t) ?: continue
                    val x0 = (i * slotW).roundToInt()
                    val x1 = ((i + 1) * slotW).roundToInt()
                    drawFrameCropped(f, IntOffset(x0, 0), IntSize(x1 - x0, size.height.roundToInt()))
                }
            }
            val sx = toX(range.start)
            val ex = toX(range.end)
            // dim outside the selection
            drawRect(scrim, Offset.Zero, Size(sx, size.height))
            drawRect(scrim, Offset(ex, 0f), Size(size.width - ex, size.height))
            // selection frame
            val stroke = 3.dp.toPx()
            drawRoundRect(primary, Offset(sx, stroke / 2), Size(ex - sx, size.height - stroke), CornerRadius(6.dp.toPx()), style = Stroke(stroke))
            // handles
            val hw = handleWidthPx
            val active = dragging
            val (startLeft, endLeft) = handleLefts(sx, ex, size.width, hw, handleGapPx)
            for ((left, target) in listOf(startLeft to DragTarget.START, endLeft to DragTarget.END)) {
                val grow = if (active == target) 1.5f else 0f
                drawRoundRect(primary, Offset(left - grow, 0f), Size(hw + grow * 2, size.height), CornerRadius(5.dp.toPx()))
                val gripH = size.height * 0.36f
                drawLine(onPrimary, Offset(left + hw / 2, (size.height - gripH) / 2), Offset(left + hw / 2, (size.height + gripH) / 2), strokeWidth = 2.dp.toPx())
            }
            // hover marker
            val hx = hoverX
            if (active == null && hx != null) {
                drawLine(Color.White.copy(alpha = 0.85f), Offset(hx, 0f), Offset(hx, size.height), strokeWidth = 1.5.dp.toPx())
            }
        }

        // Frame preview above the timeline: the handle being dragged, or the spot under the mouse.
        val previewTime: Double? = when (dragging) {
            DragTarget.START, DragTarget.RANGE -> range.start
            DragTarget.END -> range.end
            null -> hoverX?.let { toSec(it) }
        }
        if (previewTime != null) {
            FramePreview(previewTime, toX(previewTime), widthPx, frames)
        }
    }
}

/** Draws [f] into the destination rect, cropping to fill it (like ContentScale.Crop). */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawFrameCropped(f: FrameRef, dstOffset: IntOffset, dstSize: IntSize) {
    if (dstSize.width <= 0 || dstSize.height <= 0) return
    val dstAspect = dstSize.width.toFloat() / dstSize.height
    val srcAspect = f.srcSize.width.toFloat() / f.srcSize.height
    var so = f.srcOffset
    var ss = f.srcSize
    if (srcAspect > dstAspect) {
        val w = (f.srcSize.height * dstAspect).roundToInt().coerceAtLeast(1)
        so = IntOffset(f.srcOffset.x + (f.srcSize.width - w) / 2, f.srcOffset.y); ss = IntSize(w, f.srcSize.height)
    } else if (srcAspect < dstAspect) {
        val h = (f.srcSize.width / dstAspect).roundToInt().coerceAtLeast(1)
        so = IntOffset(f.srcOffset.x, f.srcOffset.y + (f.srcSize.height - h) / 2); ss = IntSize(f.srcSize.width, h)
    }
    drawImage(f.image, srcOffset = so, srcSize = ss, dstOffset = dstOffset, dstSize = dstSize, filterQuality = FilterQuality.Medium)
}

@Composable
private fun FramePreview(time: Double, anchorX: Float, trackWidthPx: Float, frames: TimelineFrames?) {
    val density = LocalDensity.current
    val wDp = 192.dp
    val hDp = 108.dp
    val wPx = with(density) { wDp.toPx() }
    val totalHPx = with(density) { (hDp + 30.dp).toPx() }
    // Ask for the sheet covering this time (rounded so we don't spam requests while the mouse moves).
    val bucket = (time / 2).roundToInt()
    LaunchedEffect(frames, bucket) { frames?.prefetch(listOf(time)) }
    val frame = frames?.frameAt(time)
    val x = (anchorX - wPx / 2).coerceIn(0f, max(0f, trackWidthPx - wPx)).roundToInt()

    Popup(alignment = Alignment.TopStart, offset = IntOffset(x, -totalHPx.roundToInt())) {
        Surface(shape = Corner.small, color = MaterialTheme.colorScheme.inverseSurface, shadowElevation = 6.dp) {
            Column(Modifier.padding(Space.xs), horizontalAlignment = Alignment.CenterHorizontally) {
                if (frames != null) {
                    Box(Modifier.size(wDp, hDp).clip(Corner.small).background(Color.Black)) {
                        if (frame != null) {
                            Canvas(Modifier.fillMaxSize()) {
                                drawFrameCropped(frame, IntOffset.Zero, IntSize(size.width.roundToInt(), size.height.roundToInt()))
                            }
                        } else {
                            CircularProgressIndicator(Modifier.align(Alignment.Center).size(20.dp), strokeWidth = 2.dp, color = Color.White)
                        }
                    }
                }
                Text(
                    (if (frames?.isCoarse == true) "≈ " else "") + Format.clipTime(time),
                    Modifier.padding(horizontal = Space.s, vertical = Space.xs),
                    style = MaterialTheme.typography.labelMedium,
                    fontFamily = Mono,
                    color = MaterialTheme.colorScheme.inverseOnSurface,
                )
            }
        }
    }
}

@Composable
private fun TimeTicks(duration: Double) {
    Row(Modifier.fillMaxWidth()) {
        val steps = 4
        for (i in 0..steps) {
            Text(
                Format.duration((duration * i / steps).roundToInt().toLong()),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontFamily = Mono,
                modifier = Modifier.weight(1f),
                textAlign = when (i) {
                    0 -> androidx.compose.ui.text.style.TextAlign.Start
                    steps -> androidx.compose.ui.text.style.TextAlign.End
                    else -> androidx.compose.ui.text.style.TextAlign.Center
                },
            )
        }
    }
}

/** mm:ss.s field that commits on Enter or focus loss, with ±1 s nudge buttons. */
@Composable
private fun TimeField(label: String, value: Double, modifier: Modifier, onNudge: (Double) -> Unit, onCommit: (Double) -> Unit) {
    var text by remember { mutableStateOf(Format.clipTime(value)) }
    var focused by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    LaunchedEffect(value) { if (!focused) { text = Format.clipTime(value); error = false } }

    fun commit() {
        val parsed = Format.parseClipTime(text)
        if (parsed == null) {
            error = true
        } else {
            error = false
            onCommit(parsed)
        }
    }

    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        TipIconButton(AppIcons.Remove, "$label −1 s", { onNudge(-1.0) })
        OutlinedTextField(
            value = text,
            onValueChange = { text = it; error = false },
            label = { Text(label) },
            singleLine = true,
            isError = error,
            textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = Mono, fontWeight = FontWeight.Medium),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { commit() }),
            modifier = Modifier.weight(1f)
                .onFocusChanged { st ->
                    if (focused && !st.isFocused) commit()
                    focused = st.isFocused
                }
                .onPreviewKeyEvent { e ->
                    if (e.type == KeyEventType.KeyDown && e.key == Key.Enter) { commit(); true } else false
                },
        )
        TipIconButton(AppIcons.Add, "$label +1 s", { onNudge(1.0) })
    }
}
