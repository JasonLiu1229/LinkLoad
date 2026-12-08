package app.linkload.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Checkbox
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
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import app.linkload.core.model.ClipRange
import app.linkload.core.util.Format
import app.linkload.ui.theme.AppIcons
import app.linkload.ui.theme.Mono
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
    initialStart: Double?,
    previewUrlAt: ((Double) -> String?)?,
    onOpenUrl: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val enabled = range != null
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(AppIcons.Cut, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(10.dp))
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
                    Spacer(Modifier.height(16.dp))
                    Timeline(durationSeconds, r, thumbnail) { onRangeChange(it) }
                    Spacer(Modifier.height(6.dp))
                    TimeTicks(durationSeconds)
                    Spacer(Modifier.height(14.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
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
                    Spacer(Modifier.height(8.dp))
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
                                Spacer(Modifier.width(6.dp))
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

@Composable
private fun Timeline(duration: Double, range: ClipRange, thumbnail: String?, onChange: (ClipRange) -> Unit) {
    val primary = MaterialTheme.colorScheme.primary
    val onPrimary = MaterialTheme.colorScheme.onPrimary
    val scrim = Color.Black.copy(alpha = 0.55f)
    val density = LocalDensity.current
    val handleWidthPx = with(density) { 14.dp.toPx() }
    val hitSlopPx = with(density) { 18.dp.toPx() }
    val latestRange by rememberUpdatedState(range)
    val latestOnChange by rememberUpdatedState(onChange)
    var dragging by remember { mutableStateOf<DragTarget?>(null) }
    val hover = remember { MutableInteractionSource() }
    val hovered by hover.collectIsHoveredAsState()

    BoxWithConstraints(
        Modifier.fillMaxWidth().height(64.dp)
            .clip(RoundedCornerShape(12.dp))
            .hoverable(hover)
            .pointerHoverIcon(PointerIcon(Cursor.getPredefinedCursor(Cursor.E_RESIZE_CURSOR))),
    ) {
        val widthPx = constraints.maxWidth.toFloat()
        fun toX(sec: Double) = (sec / duration * widthPx).toFloat()
        fun toSec(x: Float) = (x / widthPx * duration).coerceIn(0.0, duration)

        // Filmstrip: the thumbnail repeated across the track.
        val frames = max(1, (widthPx / with(density) { 110.dp.toPx() }).toInt())
        Row(Modifier.fillMaxSize()) {
            repeat(frames) {
                NetImage(thumbnail, Modifier.weight(1f).fillMaxSize(), contentScale = ContentScale.Crop)
            }
        }

        Canvas(
            Modifier.fillMaxSize()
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
                            val sx = toX(r.start); val ex = toX(r.end)
                            dragging = when {
                                abs(pos.x - sx) <= hitSlopPx && abs(pos.x - sx) <= abs(pos.x - ex) -> DragTarget.START
                                abs(pos.x - ex) <= hitSlopPx -> DragTarget.END
                                pos.x in sx..ex -> DragTarget.RANGE
                                pos.x < sx -> DragTarget.START
                                else -> DragTarget.END
                            }
                            grabOffsetSec = toSec(pos.x) - r.start
                        },
                        onDragEnd = { dragging = null },
                        onDragCancel = { dragging = null },
                        onDrag = { change, _ ->
                            change.consume()
                            val r = latestRange
                            val sec = toSec(change.position.x)
                            val next = when (dragging) {
                                DragTarget.START -> clampStart(r, sec, duration)
                                DragTarget.END -> clampEnd(r, sec, duration)
                                DragTarget.RANGE -> {
                                    val len = r.length
                                    val s = (sec - grabOffsetSec).coerceIn(0.0, duration - len)
                                    ClipRange(round1(s), round1(s + len).coerceAtMost(duration))
                                }
                                null -> r
                            }
                            latestOnChange(next)
                        },
                    )
                },
        ) {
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
            for ((x, target) in listOf(sx to DragTarget.START, ex to DragTarget.END)) {
                val left = (if (target == DragTarget.START) x - hw / 2 else x - hw / 2).coerceIn(0f, size.width - hw)
                val grow = if (active == target || hovered) 1f else 0f
                drawRoundRect(primary, Offset(left - grow, 0f), Size(hw + grow * 2, size.height), CornerRadius(5.dp.toPx()))
                val gripH = size.height * 0.36f
                drawLine(onPrimary, Offset(left + hw / 2, (size.height - gripH) / 2), Offset(left + hw / 2, (size.height + gripH) / 2), strokeWidth = 2.dp.toPx())
            }
        }

        // floating time labels above the handles while dragging
        if (dragging != null) {
            val label = when (dragging) {
                DragTarget.START -> Format.clipTime(range.start)
                DragTarget.END -> Format.clipTime(range.end)
                else -> Format.clipTime(range.start) + " – " + Format.clipTime(range.end)
            }
            val x = when (dragging) {
                DragTarget.END -> toX(range.end)
                else -> toX(range.start)
            }
            val xDp = with(density) { x.toDp() }
            Box(Modifier.padding(start = (xDp - 30.dp).coerceAtLeast(4.dp), top = 4.dp)) {
                Surface(shape = RoundedCornerShape(6.dp), color = MaterialTheme.colorScheme.inverseSurface) {
                    Text(label, Modifier.padding(horizontal = 6.dp, vertical = 2.dp), style = MaterialTheme.typography.labelSmall,
                        fontFamily = Mono, color = MaterialTheme.colorScheme.inverseOnSurface)
                }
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
