package app.linkload.ui.components

import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import app.linkload.core.model.MediaInfo
import app.linkload.core.model.Storyboard
import app.linkload.core.preview.FrameGrabber
import app.linkload.core.preview.PreviewImages
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlin.math.abs

/** A frame to draw: an image and the part of it that shows the frame (storyboards pack many frames in one image). */
data class FrameRef(val image: ImageBitmap, val srcOffset: IntOffset, val srcSize: IntSize)

/**
 * Real video frames for the clip timeline.
 * - YouTube: storyboard sprite sheets, loaded lazily per sheet.
 * - Others with a direct stream (Twitch): a fixed set of frames grabbed with ffmpeg.
 * Loaded images live in snapshot state, so composables reading [frameAt] redraw as frames arrive.
 */
class TimelineFrames private constructor(
    private val scope: CoroutineScope,
    private val duration: Double,
    private val storyboard: Storyboard?,
    private val streamUrl: String?,
    private val ffmpeg: String?,
) {
    /** True when frames are approximate (nearest of a few grabbed frames). */
    val isCoarse: Boolean get() = storyboard == null

    private val sheets = mutableStateMapOf<Int, ImageBitmap>()
    private val requestedSheets = mutableSetOf<Int>()
    private val sheetPermits = Semaphore(4)

    private val grabbed = mutableStateMapOf<Double, ImageBitmap>()
    private var grabStarted = false

    fun frameAt(t: Double): FrameRef? {
        val sb = storyboard
        if (sb != null) {
            val tile = sb.tileAt(t) ?: return null
            val img = sheets[tile.fragment] ?: return null
            return FrameRef(img, IntOffset(tile.column * sb.tileWidth, tile.row * sb.tileHeight), IntSize(sb.tileWidth, sb.tileHeight))
        }
        if (grabbed.isEmpty()) return null
        val nearest = grabbed.keys.minByOrNull { abs(it - t) } ?: return null
        val img = grabbed[nearest] ?: return null
        return FrameRef(img, IntOffset.Zero, IntSize(img.width, img.height))
    }

    /** Starts loading what's needed to show [times]. Cheap to call repeatedly. */
    fun prefetch(times: List<Double>) {
        val sb = storyboard
        if (sb != null) {
            times.mapNotNull { sb.tileAt(it)?.fragment }.distinct().forEach { i ->
                synchronized(requestedSheets) { if (!requestedSheets.add(i)) return@forEach }
                scope.launch {
                    sheetPermits.withPermit {
                        runCatching { decode(PreviewImages.fetch(sb.fragments[i].url)) }
                            .onSuccess { sheets[i] = it }
                            .onFailure { synchronized(requestedSheets) { requestedSheets.remove(i) } }
                    }
                }
            }
            return
        }
        if (grabStarted || streamUrl == null || ffmpeg == null) return
        grabStarted = true
        // Grab a fixed, evenly spaced set once; previews use the nearest one.
        val count = 12
        val spots = (0 until count).map { (it + 0.5) / count * duration }
        scope.launch {
            // Streams start loading in parallel; show each frame as soon as it's ready.
            spots.chunked(3).forEach { batch ->
                val got = FrameGrabber.grab(ffmpeg, streamUrl, batch)
                for ((t, bytes) in got) runCatching { decode(bytes) }.onSuccess { grabbed[t] = it }
            }
        }
    }

    private suspend fun decode(bytes: ByteArray): ImageBitmap = withContext(Dispatchers.Default) {
        org.jetbrains.skia.Image.makeFromEncoded(bytes).toComposeImageBitmap()
    }

    companion object {
        /** Null when the source has neither storyboards nor a grabbable stream (the thumbnail filmstrip is used then). */
        fun create(info: MediaInfo, scope: CoroutineScope, ffmpeg: String?): TimelineFrames? {
            val duration = info.durationSeconds?.toDouble() ?: return null
            return when {
                info.storyboard != null -> TimelineFrames(scope, duration, info.storyboard, null, null)
                info.previewStreamUrl != null && ffmpeg != null -> TimelineFrames(scope, duration, null, info.previewStreamUrl, ffmpeg)
                else -> null
            }
        }
    }
}
