package app.linkload.core.media

import app.linkload.core.model.Processing
import app.linkload.core.model.ShrinkLevel
import app.linkload.core.model.Stage
import app.linkload.core.platform.Os
import app.linkload.core.process.ProcessEvent
import app.linkload.core.process.ProcessRunner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.slf4j.LoggerFactory
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID

/** File types the processor can handle, by extension. */
object MediaTypes {
    val VIDEO = setOf("mp4", "mov", "m4v", "mkv", "webm")
    val AUDIO = setOf("mp3", "m4a", "opus", "ogg", "wav", "flac", "aac")
    val IMAGE = setOf("jpg", "jpeg", "png", "webp", "gif")

    fun ext(p: Path): String = p.fileName.toString().substringAfterLast('.', "").lowercase()
    fun isVideo(p: Path) = ext(p) in VIDEO
}

/**
 * Shrinks and cleans finished files with ffmpeg. Never changes its input: results are written to a work folder.
 * A step that fails leaves the file as it was and says so in [Result.warning]; a download is never lost to it.
 */
class MediaProcessor {
    data class Result(
        /** A new file in the work folder, or the input itself when nothing changed. */
        val file: Path,
        val shrunk: Boolean = false,
        val cleaned: Boolean = false,
        /** Something the user should know, e.g. that tracking info couldn't be removed. */
        val warning: String? = null,
    )

    interface Listener {
        /** [fraction] is null while the length of the step isn't known. */
        fun onProgress(stage: Stage, fraction: Float?)
        fun onProcess(process: Process)
    }

    private val log = LoggerFactory.getLogger(MediaProcessor::class.java)

    /** One encode already uses every CPU core, so more at once would only slow each other down. */
    private val encoder = Semaphore(1)

    suspend fun process(input: Path, workDir: Path, p: Processing, ffmpeg: String, listener: Listener): Result {
        var file = input
        var shrunk = false
        var cleaned = false
        val warnings = mutableListOf<String>()

        if (p.shrink != ShrinkLevel.OFF && MediaTypes.isVideo(input)) {
            listener.onProgress(Stage.WAITING_TO_SHRINK, null)
            try {
                val out = encoder.withPermit { shrink(input.toAbsolutePath(), workDir, p, ffmpeg, listener) }
                if (out != null) { file = out; shrunk = true }
            } catch (e: CancellationException) {
                throw e
            } catch (e: TooLongException) {
                warnings += e.message!!
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                log.warn("shrink failed for {}", input, e)
                warnings += "Couldn't make it smaller, so the original size was kept."
            }
        }
        if (p.incognito) {
            listener.onProgress(Stage.CLEANING, null)
            try {
                file = clean(file.toAbsolutePath(), workDir, ffmpeg, listener)
                cleaned = true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                log.warn("clean failed for {}", input, e)
                warnings += "Couldn't remove the tracking info from this file."
            }
        }
        return Result(file, shrunk, cleaned, warnings.joinToString(" ").ifEmpty { null })
    }

    /** Null when the result wouldn't be smaller. */
    private suspend fun shrink(input: Path, workDir: Path, p: Processing, ffmpeg: String, listener: Listener): Path? {
        val probe = probe(input, ffmpeg)
        if (!probe.hasVideo) return null
        val before = Files.size(input)
        val out = workDir.resolve("shrunk-${UUID.randomUUID()}.${if (MediaTypes.ext(input) == "mov") "mov" else "mp4"}")
        val duration = probe.durationSeconds ?: throw IOException("unknown duration")
        listener.onProgress(Stage.SHRINKING, 0f)

        if (p.shrink == ShrinkLevel.FIT) {
            val limit = p.targetMb * 1_000_000L
            if (before <= limit) return null
            var plan = FfmpegCommands.planFit(limit, duration, probe.hasAudio, p.hevc)
            // Rate control can overshoot on short or busy videos: aim lower, twice at most.
            repeat(3) {
                val current = plan ?: throw TooLongException("Too long to fit under ${p.targetMb} MB, so the original size was kept.")
                val stats = "stats-${UUID.randomUUID()}"
                for (pass in 1..2) {
                    val args = FfmpegCommands.fitArgs(ffmpeg, input.toString(), out.toString(), probe, current, p.hevc, pass, stats)
                    encode(args, workDir, duration, listener) { f -> (pass - 1 + f) / 2 }
                }
                val size = Files.size(out)
                if (size <= limit) return out
                plan = current.copy(videoKbps = (current.videoKbps * (limit.toDouble() / size) * 0.95).toInt()).takeIf { it.videoKbps >= 20 }
            }
            throw IOException("still over the limit after three tries")
        }

        encode(FfmpegCommands.shrinkArgs(ffmpeg, input.toString(), out.toString(), probe, p.shrink, p.hevc), workDir, duration, listener) { it }
        // Already well compressed: saving next to nothing isn't worth the quality loss.
        if (Files.size(out) > before * 0.95) {
            Files.deleteIfExists(out)
            return null
        }
        return out
    }

    private suspend fun encode(args: List<String>, workDir: Path, duration: Double, listener: Listener, overall: (Float) -> Float) {
        val errors = ArrayDeque<String>()
        var exit = -1
        ProcessRunner.stream(args, workDir.toFile()).collect { ev ->
            when (ev) {
                is ProcessEvent.Started -> listener.onProcess(ev.process)
                is ProcessEvent.Exited -> exit = ev.code
                is ProcessEvent.Line ->
                    if (ev.stderr) { errors.addLast(ev.text); if (errors.size > 20) errors.removeFirst() }
                    else FfmpegCommands.progress(ev.text, duration)?.let { listener.onProgress(Stage.SHRINKING, overall(it)) }
            }
        }
        if (exit != 0) throw IOException("ffmpeg exited with $exit: ${errors.joinToString("\n")}")
    }

    private suspend fun clean(input: Path, workDir: Path, ffmpeg: String, listener: Listener): Path {
        val ext = MediaTypes.ext(input)
        val out = workDir.resolve("clean-${UUID.randomUUID()}.$ext")
        when (ext) {
            in MediaTypes.IMAGE -> Files.write(out, ImageCleaner.clean(Files.readAllBytes(input)) ?: throw IOException("unsupported image"))
            in MediaTypes.VIDEO, in MediaTypes.AUDIO -> {
                val args = FfmpegCommands.cleanArgs(ffmpeg, input.toString(), out.toString(), probe(input, ffmpeg))
                var exit = -1
                val errors = mutableListOf<String>()
                ProcessRunner.stream(args, workDir.toFile()).collect { ev ->
                    when (ev) {
                        is ProcessEvent.Started -> listener.onProcess(ev.process)
                        is ProcessEvent.Exited -> exit = ev.code
                        is ProcessEvent.Line -> if (errors.size < 20) errors += ev.text
                    }
                }
                if (exit != 0) throw IOException("ffmpeg exited with $exit: ${errors.joinToString("\n")}")
                // Don't take ffmpeg's word for it: read the result back.
                val left = probe(out, ffmpeg).identifyingTags
                if (left.isNotEmpty()) throw IOException("still in the file: $left")
            }
            else -> throw IOException("unsupported type .$ext")
        }
        return out
    }

    private suspend fun probe(file: Path, ffmpeg: String): MediaProbe {
        val sibling = Path.of(ffmpeg).resolveSibling("ffprobe" + Os.exe)
        val r = ProcessRunner.run(MediaProbe.args(if (Files.exists(sibling)) sibling.toString() else "ffprobe", file.toString()), timeoutMs = 60_000)
        return MediaProbe.parse(r.stdout) ?: throw IOException("ffprobe couldn't read the file: ${r.stderr.take(300)}")
    }

    private class TooLongException(message: String) : Exception(message)
}
