package app.linkload.core.ytdlp

import app.linkload.core.model.Stage

/** Something that happened in yt-dlp's output. */
sealed interface YtDlpEvent {
    data class Progress(
        /** 0..1, or null if the total size is unknown. */
        val fraction: Float?,
        val downloadedBytes: Long?,
        val totalBytes: Long?,
        val speedBytesPerSec: Double?,
        val etaSeconds: Long?,
    ) : YtDlpEvent

    data class StageChanged(val stage: Stage) : YtDlpEvent
    data class Destination(val path: String) : YtDlpEvent
    data class PlaylistItem(val index: Int, val count: Int) : YtDlpEvent
    data class Error(val message: String) : YtDlpEvent
    data class Warning(val message: String) : YtDlpEvent
}

/**
 * Stateful line parser for yt-dlp output. Pure (no IO), one instance per process.
 *
 * @param clipDurationSeconds when downloading a section, yt-dlp hands the work to ffmpeg, which reports
 *   `time=HH:MM:SS.xx`; we turn that into a fraction of the clip length.
 * @param expectsMerge true when separate video and audio streams will be downloaded and merged.
 */
class YtDlpOutputParser(
    private val clipDurationSeconds: Double? = null,
    private val expectsMerge: Boolean = true,
    private val audioOnly: Boolean = false,
    private val live: Boolean = false,
) {
    private var destinationsInItem = 0

    private companion object {
        val DESTINATION = Regex("^\\[download] Destination: (.+)$")
        val ALREADY = Regex("^\\[download] (.+) has already been downloaded")
        val ITEM = Regex("^\\[download] Downloading (?:item|video) (\\d+) of (\\d+)")
        val MERGER = Regex("^\\[Merger] Merging formats into \"(.+)\"$")
        val FFMPEG_TIME = Regex("time=\\s*(\\d+):(\\d{2}):(\\d{2}(?:\\.\\d+)?)")
        val FFMPEG_SPEED = Regex("speed=\\s*([\\d.]+)x")
    }

    fun parse(rawLine: String): List<YtDlpEvent> {
        val line = rawLine.trimEnd()
        if (line.isEmpty()) return emptyList()

        if (line.startsWith(YtDlpCommandBuilder.PROGRESS_PREFIX)) return listOfNotNull(parseProgress(line))

        if (line.startsWith("ERROR:")) return listOf(YtDlpEvent.Error(line.removePrefix("ERROR:").trim()))
        if (line.startsWith("WARNING:")) return listOf(YtDlpEvent.Warning(line.removePrefix("WARNING:").trim()))

        ITEM.find(line)?.let { m ->
            destinationsInItem = 0
            return listOf(YtDlpEvent.PlaylistItem(m.groupValues[1].toInt(), m.groupValues[2].toInt()))
        }

        DESTINATION.find(line)?.let { m ->
            destinationsInItem++
            val stage = when {
                live -> Stage.RECORDING
                audioOnly -> Stage.DOWNLOADING_AUDIO
                clipDurationSeconds != null -> Stage.DOWNLOADING
                expectsMerge && destinationsInItem == 1 && looksLikeFormatFile(m.groupValues[1]) -> Stage.DOWNLOADING_VIDEO
                expectsMerge && destinationsInItem >= 2 -> Stage.DOWNLOADING_AUDIO
                else -> Stage.DOWNLOADING
            }
            return listOf(YtDlpEvent.Destination(m.groupValues[1]), YtDlpEvent.StageChanged(stage))
        }
        if (ALREADY.containsMatchIn(line)) return listOf(YtDlpEvent.StageChanged(Stage.FINALIZING))

        MERGER.find(line)?.let { return listOf(YtDlpEvent.StageChanged(Stage.MERGING)) }

        when {
            line.startsWith("[ExtractAudio]") -> return listOf(YtDlpEvent.StageChanged(Stage.EXTRACTING_AUDIO))
            line.startsWith("[VideoRemuxer]") || line.startsWith("[VideoConvertor]") ||
                line.startsWith("[FixupM3u8]") || line.startsWith("[FixupM4a]") ->
                return listOf(YtDlpEvent.StageChanged(Stage.CONVERTING))
            line.startsWith("[EmbedThumbnail]") || line.startsWith("[Metadata]") ||
                line.startsWith("[EmbedSubtitle]") || line.startsWith("[ThumbnailsConvertor]") ->
                return listOf(YtDlpEvent.StageChanged(Stage.EMBEDDING))
            line.startsWith("[MoveFiles]") -> return listOf(YtDlpEvent.StageChanged(Stage.FINALIZING))
        }

        // ffmpeg progress (sections / live recordings)
        if (clipDurationSeconds != null || live) {
            FFMPEG_TIME.find(line)?.let { m ->
                val t = m.groupValues[1].toDouble() * 3600 + m.groupValues[2].toDouble() * 60 + m.groupValues[3].toDouble()
                val fraction = clipDurationSeconds?.takeIf { it > 0 }?.let { (t / it).coerceIn(0.0, 1.0).toFloat() }
                val speedX = FFMPEG_SPEED.find(line)?.groupValues?.get(1)?.toDoubleOrNull()
                val eta = if (clipDurationSeconds != null && speedX != null && speedX > 0) {
                    ((clipDurationSeconds - t).coerceAtLeast(0.0) / speedX).toLong()
                } else null
                return listOf(YtDlpEvent.Progress(fraction, null, null, null, eta))
            }
        }
        return emptyList()
    }

    /** Separate video/audio streams are named `title [id].f137.mp4`. */
    private fun looksLikeFormatFile(path: String): Boolean = Regex("\\.f[0-9a-zA-Z_-]+\\.[a-z0-9]+$").containsMatchIn(path)

    private fun parseProgress(line: String): YtDlpEvent.Progress? {
        val parts = line.removePrefix(YtDlpCommandBuilder.PROGRESS_PREFIX).split('|')
        if (parts.size < 6) return null
        val status = parts[0]
        val downloaded = parts[1].toNum()?.toLong()
        val total = parts[2].toNum()?.toLong() ?: parts[3].toNum()?.toLong()
        val speed = parts[4].toNum()
        val eta = parts[5].toNum()?.toLong()
        val fraction = when {
            status == "finished" -> 1f
            downloaded != null && total != null && total > 0 -> (downloaded.toDouble() / total).coerceIn(0.0, 1.0).toFloat()
            else -> null
        }
        return YtDlpEvent.Progress(if (live) null else fraction, downloaded, total, speed, eta)
    }

    private fun String.toNum(): Double? = trim().takeIf { it != "NA" && it != "None" && it.isNotEmpty() }?.toDoubleOrNull()
}
