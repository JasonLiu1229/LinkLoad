package app.linkload.core.media

import app.linkload.core.model.ShrinkLevel

/** ffmpeg arguments for shrinking and cleaning. Pure: no IO, unit-tested. */
object FfmpegCommands {

    /** How to hit a file size: bitrates and the resolution that still looks reasonable at them. */
    data class FitPlan(val videoKbps: Int, val audioKbps: Int, val shortSide: Int)

    /** Below this the picture is unusable, so we'd rather say it doesn't fit. */
    private const val MIN_VIDEO_KBPS = 50

    /** Null when the video is too long to fit [targetBytes] at a watchable quality. */
    fun planFit(targetBytes: Long, durationSeconds: Double, hasAudio: Boolean, hevc: Boolean): FitPlan? {
        if (durationSeconds <= 0) return null
        // 4% headroom for the container and rate control
        val total = targetBytes * 8 * 0.96 / 1000 / durationSeconds
        val audio = when {
            !hasAudio -> 0
            total >= 1500 -> 128
            total >= 700 -> 96
            total >= 300 -> 64
            else -> 32
        }
        val video = (total - audio).toInt()
        if (video < MIN_VIDEO_KBPS) return null
        val h264Equivalent = if (hevc) video * 1.5 else video.toDouble()
        val side = when {
            h264Equivalent >= 9000 -> 2160
            h264Equivalent >= 2500 -> 1080
            h264Equivalent >= 1100 -> 720
            h264Equivalent >= 450 -> 480
            h264Equivalent >= 220 -> 360
            else -> 240
        }
        return FitPlan(video, audio, side)
    }

    /**
     * One-pass, quality-based shrink ([ShrinkLevel.BALANCED] / [ShrinkLevel.SMALL]).
     * Metadata, chapters, cover art and subtitles are kept; removing them is Incognito's job.
     */
    fun shrinkArgs(ffmpeg: String, input: String, output: String, probe: MediaProbe, level: ShrinkLevel, hevc: Boolean): List<String> = buildList {
        val small = level == ShrinkLevel.SMALL
        val h265 = hevc || probe.isHdr
        addAll(head(ffmpeg, input))
        addAll(listOf("-map", "0:V:0", "-map", "0:a?", "-map", "0:s?"))
        probe.coverIndex?.let { addAll(listOf("-map", "0:$it")) }
        addAll(videoCodec(h265, probe.isHdr))
        addAll(listOf("-crf:v:0", if (h265) (if (small) "31" else "28") else (if (small) "30" else "28")))
        if (h265) addAll(listOf("-x265-params", "log-level=error"))
        addAll(listOf("-filter:v:0", scaleFilter(if (small) 720 else null)))
        if (small) addAll(listOf("-fpsmax:v:0", "30"))
        addAll(audio(probe, if (small) 96 else 128))
        addAll(listOf("-c:s", "mov_text"))
        if (probe.coverIndex != null) addAll(listOf("-c:v:1", "copy", "-disposition:v:1", "attached_pic"))
        addAll(listOf("-movflags", "+faststart", output))
    }

    /**
     * Two-pass encode to a size. Run pass 1, then pass 2, from the same working directory: the stats file is given
     * as a bare name because x265 can't parse a Windows path ("C:\…") in its parameter list.
     */
    fun fitArgs(ffmpeg: String, input: String, output: String, probe: MediaProbe, plan: FitPlan, hevc: Boolean, pass: Int, statsName: String): List<String> = buildList {
        val h265 = hevc || probe.isHdr
        addAll(head(ffmpeg, input))
        addAll(listOf("-map", "0:V:0"))
        if (pass == 2) addAll(listOf("-map", "0:a:0?"))
        addAll(videoCodec(h265, probe.isHdr))
        addAll(listOf("-b:v:0", "${plan.videoKbps}k"))
        if (h265) addAll(listOf("-x265-params", "log-level=error:pass=$pass:stats=$statsName"))
        else addAll(listOf("-pass", "$pass", "-passlogfile", statsName))
        addAll(listOf("-filter:v:0", scaleFilter(plan.shortSide), "-fpsmax:v:0", "30"))
        if (pass == 1) {
            addAll(listOf("-an", "-f", "null", "-"))
        } else {
            addAll(audio(probe, plan.audioKbps))
            addAll(listOf("-movflags", "+faststart", output))
        }
    }

    /**
     * Copies picture and sound untouched and leaves everything else behind: tags, chapters, cover art, data tracks,
     * unknown boxes, and (H.264) SEI messages, where encoders and sites can hide text inside the video stream itself.
     * HEVC keeps its SEI because HDR needs it.
     */
    fun cleanArgs(ffmpeg: String, input: String, output: String, probe: MediaProbe): List<String> = buildList {
        addAll(listOf(ffmpeg, "-hide_banner", "-loglevel", "error", "-nostdin", "-y", "-i", input))
        // capital V = video without cover art
        addAll(listOf("-map", "0:V?", "-map", "0:a?", "-map", "0:s?", "-dn"))
        addAll(listOf("-map_metadata", "-1", "-map_chapters", "-1", "-c", "copy"))
        if (probe.videoCodec == "h264") addAll(listOf("-bsf:v", "filter_units=remove_types=6"))
        // don't write ffmpeg's version into the new file
        addAll(listOf("-fflags", "+bitexact", "-flags:v", "+bitexact", "-flags:a", "+bitexact"))
        when (output.substringAfterLast('.').lowercase()) {
            "mp4", "m4a", "m4v", "mov" -> addAll(listOf("-movflags", "+faststart"))
            "mp3" -> addAll(listOf("-id3v2_version", "0", "-write_id3v1", "0"))
        }
        add(output)
    }

    /** Fraction 0..1 for a line of `-progress` output, or null for other lines. */
    fun progress(line: String, durationSeconds: Double): Float? {
        val us = line.removePrefix("out_time_us=").takeIf { it != line }?.trim()?.toLongOrNull() ?: return null
        return (us / 1_000_000.0 / durationSeconds).toFloat().coerceIn(0f, 1f)
    }

    private fun head(ffmpeg: String, input: String) =
        listOf(ffmpeg, "-hide_banner", "-loglevel", "error", "-nostdin", "-y", "-nostats", "-progress", "pipe:1", "-i", input)

    private fun videoCodec(h265: Boolean, hdr: Boolean): List<String> =
        if (h265) listOf("-c:v:0", "libx265", "-preset:v:0", "medium", "-tag:v:0", "hvc1", "-pix_fmt:v:0", if (hdr) "yuv420p10le" else "yuv420p")
        else listOf("-c:v:0", "libx264", "-preset:v:0", "medium", "-pix_fmt:v:0", "yuv420p")

    /** Copies AAC that is already small: re-encoding it would only lose quality. */
    private fun audio(probe: MediaProbe, kbps: Int): List<String> {
        val current = probe.audioKbps
        return if (probe.audioCodec == "aac" && current != null && current <= kbps * 1.1) listOf("-c:a", "copy")
        else listOf("-c:a", "aac", "-b:a", "${kbps}k", "-ac", "2")
    }

    /** Limits the shorter side, so 720 means the same for landscape and portrait. Never enlarges; sizes stay even. */
    private fun scaleFilter(shortSide: Int?): String {
        val s = shortSide ?: 100_000
        return "scale=w='if(gt(iw,ih),-2,trunc(min($s,iw)/2)*2)':h='if(gt(iw,ih),trunc(min($s,ih)/2)*2,-2)'"
    }
}
