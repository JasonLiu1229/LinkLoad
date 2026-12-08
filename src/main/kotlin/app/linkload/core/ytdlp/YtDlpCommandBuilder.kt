package app.linkload.core.ytdlp

import app.linkload.core.model.AudioFormat
import app.linkload.core.model.DetectedLink
import app.linkload.core.model.LinkKind
import app.linkload.core.model.MediaOptions
import app.linkload.core.model.OutputFormat
import app.linkload.core.util.FileNames
import app.linkload.core.util.Format

/** Where the external tools live. */
data class ToolPaths(
    val ytDlp: String,
    /** Directory holding ffmpeg + ffprobe, or null to let yt-dlp search PATH. */
    val ffmpegDir: String?,
    val ffmpeg: String,
    /** Path to deno, or null to let yt-dlp search PATH. */
    val deno: String?,
)

/**
 * Turns user choices into yt-dlp arguments. Pure: no IO, fully unit-tested.
 * Arguments are always returned as a list, never a shell string.
 */
object YtDlpCommandBuilder {

    const val PROGRESS_PREFIX = "LLPROG|"
    const val PROGRESS_TEMPLATE =
        "download:${PROGRESS_PREFIX}%(progress.status)s|%(progress.downloaded_bytes)s|%(progress.total_bytes)s|" +
            "%(progress.total_bytes_estimate)s|%(progress.speed)s|%(progress.eta)s"

    const val DEFAULT_TEMPLATE = "%(title).150B [%(id)s].%(ext)s"

    data class Input(
        val link: DetectedLink,
        val options: MediaOptions,
        val destinationDir: String,
        val tools: ToolPaths,
        /** File yt-dlp appends final paths to (`--print-to-file after_move:filepath`). */
        val outputListFile: String,
        val isWindows: Boolean,
        val filenameTemplate: String = DEFAULT_TEMPLATE,
        val playlistTitle: String? = null,
    )

    fun metadataArgs(link: DetectedLink, tools: ToolPaths): List<String> = buildList {
        add(tools.ytDlp)
        addAll(commonEngineArgs(tools))
        add("-J")
        add("--no-warnings")
        if (link.kind == LinkKind.Playlist) add("--flat-playlist") else add("--no-playlist")
        add(urlFor(link, wholePlaylist = link.kind == LinkKind.Playlist))
    }

    fun downloadArgs(input: Input): List<String> {
        val o = input.options
        val link = input.link
        val wholePlaylist = o.playlist && (link.kind == LinkKind.Playlist || link.kind is LinkKind.VideoInPlaylist)
        // Clips and live recordings only make sense for a single item.
        val clip = o.clip?.takeIf { !wholePlaylist && !o.liveRecording }

        return buildList {
            add(input.tools.ytDlp)
            addAll(commonEngineArgs(input.tools))
            addAll(listOf("--newline", "--no-colors", "--progress", "--progress-template", PROGRESS_TEMPLATE))
            addAll(listOf("--print-to-file", "after_move:filepath", input.outputListFile))
            add("--no-mtime")
            if (input.isWindows) add("--windows-filenames")

            // ---- output template
            val template = buildTemplate(input, wholePlaylist, clip)
            addAll(listOf("-P", input.destinationDir, "-o", template))

            // ---- playlist handling
            if (wholePlaylist) {
                add("--yes-playlist")
                o.playlistItems?.takeIf { it.isNotEmpty() }?.let { items ->
                    addAll(listOf("--playlist-items", items.sorted().distinct().joinToString(",")))
                }
            } else {
                add("--no-playlist")
            }

            // ---- format selection + conversion
            when (o.format) {
                OutputFormat.AUDIO -> addAll(audioArgs(o))
                OutputFormat.MP4 -> addAll(mp4Args(o))
                OutputFormat.MOV -> addAll(movArgs(o))
                // GIF: download a small MP4, the download manager converts it with ffmpeg afterwards.
                OutputFormat.GIF -> addAll(listOf("-f", videoSelector(o.maxHeight ?: 720), "--merge-output-format", "mp4"))
            }

            // ---- extras
            val canEmbedThumb = when (o.format) {
                OutputFormat.MP4 -> true
                OutputFormat.AUDIO -> o.audioFormat != AudioFormat.WAV
                else -> false
            }
            if (o.embedThumbnail && canEmbedThumb && !o.liveRecording) add("--embed-thumbnail")
            if (o.embedMetadata && o.format != OutputFormat.GIF) add("--embed-metadata")
            if (o.subtitles && o.format == OutputFormat.MP4 && !o.liveRecording) {
                addAll(listOf("--write-subs", "--sub-langs", "en.*,en", "--embed-subs", "--convert-subs", "srt"))
            }

            // ---- clip
            if (clip != null) {
                addAll(listOf("--download-sections", "*${Format.sectionSeconds(clip.start)}-${Format.sectionSeconds(clip.end)}"))
                if (o.preciseCuts) add("--force-keyframes-at-cuts")
            }

            // ---- live
            if (o.liveRecording) {
                add("--no-live-from-start")
                // MPEG-TS survives being stopped mid-way; we remux to MP4 after stopping.
                add("--hls-use-mpegts")
                add("--no-part")
            }

            add("--")
            add(urlFor(link, wholePlaylist))
        }
    }

    /** Engine flags shared by metadata and download calls. */
    private fun commonEngineArgs(tools: ToolPaths): List<String> = buildList {
        add("--ignore-config")
        add("--encoding"); add("utf-8")
        tools.ffmpegDir?.let { add("--ffmpeg-location"); add(it) }
        tools.deno?.let { add("--js-runtimes"); add("deno:$it") }
    }

    fun urlFor(link: DetectedLink, wholePlaylist: Boolean): String = when (val k = link.kind) {
        is LinkKind.VideoInPlaylist ->
            if (wholePlaylist) "https://www.youtube.com/playlist?list=${k.playlistId}"
            else "https://www.youtube.com/watch?v=${link.id}"
        else -> link.canonicalUrl
    }

    private fun buildTemplate(input: Input, wholePlaylist: Boolean, clip: app.linkload.core.model.ClipRange?): String {
        val base = input.filenameTemplate.ifBlank { DEFAULT_TEMPLATE }
        return when {
            wholePlaylist -> {
                val folder = input.playlistTitle?.let { FileNames.sanitize(it, 100).replace("%", "%%") }
                    ?: "%(playlist_title).100B"
                "$folder/%(playlist_index)03d - %(title).150B [%(id)s].%(ext)s"
            }
            clip != null -> {
                val suffix = " (clip ${Format.clipLabel(clip.start)}-${Format.clipLabel(clip.end)})"
                insertBeforeExt(base, suffix)
            }
            input.options.liveRecording -> insertBeforeExt(base, " (recorded %(epoch>%Y-%m-%d %H-%M)s)")
            else -> base
        }
    }

    private fun insertBeforeExt(template: String, suffix: String): String {
        val marker = ".%(ext)s"
        return if (template.endsWith(marker)) template.removeSuffix(marker) + suffix + marker
        else template + suffix
    }

    /** Video+audio selector preferring H.264/AAC (plays everywhere), falling back to anything. */
    internal fun videoSelector(maxHeight: Int?): String {
        val h = maxHeight?.let { "[height<=$it]" } ?: ""
        return "bv*$h[vcodec^=avc1]+ba[acodec^=mp4a]/bv*$h+ba/b$h/bv*+ba/b"
    }

    private fun mp4Args(o: MediaOptions): List<String> = buildList {
        addAll(listOf("-f", videoSelector(o.maxHeight)))
        if (o.maxCompatibility) {
            // Merge to MKV first so the converter always runs, then force H.264/AAC in MP4.
            addAll(listOf("--merge-output-format", "mkv", "--recode-video", "mp4"))
            addAll(listOf("--postprocessor-args", "VideoConvertor:$H264_AAC"))
        } else {
            addAll(listOf("--merge-output-format", "mp4"))
        }
    }

    private fun movArgs(o: MediaOptions): List<String> = buildList {
        addAll(listOf("-f", videoSelector(o.maxHeight)))
        if (o.maxCompatibility) {
            addAll(listOf("--merge-output-format", "mkv", "--recode-video", "mov"))
            addAll(listOf("--postprocessor-args", "VideoConvertor:$H264_AAC"))
        } else {
            addAll(listOf("--merge-output-format", "mp4", "--remux-video", "mov"))
        }
    }

    private fun audioArgs(o: MediaOptions): List<String> = buildList {
        addAll(listOf("-f", "ba/b", "-x", "--audio-format", o.audioFormat.ext))
        val quality = if (o.audioFormat == AudioFormat.MP3) "${o.mp3Bitrate}K" else "0"
        addAll(listOf("--audio-quality", quality))
    }

    private const val H264_AAC = "-c:v libx264 -preset veryfast -crf 20 -pix_fmt yuv420p -c:a aac -b:a 192k -movflags +faststart"
}
