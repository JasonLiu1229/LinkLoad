package app.linkload.core.model

import kotlinx.serialization.Serializable
import java.nio.file.Path

@Serializable
enum class OutputFormat(val label: String) {
    MP4("MP4"),
    MOV("MOV"),
    AUDIO("Audio only"),
    GIF("GIF"),
}

@Serializable
enum class AudioFormat(val label: String, val ext: String) {
    MP3("MP3", "mp3"),
    M4A("M4A", "m4a"),
    OPUS("Opus", "opus"),
    WAV("WAV", "wav"),
}

/** Options for anything handed to yt-dlp. */
data class MediaOptions(
    val format: OutputFormat = OutputFormat.MP4,
    /** Max video height, or null for best. */
    val maxHeight: Int? = null,
    val audioFormat: AudioFormat = AudioFormat.MP3,
    /** MP3 bitrate in kbps. */
    val mp3Bitrate: Int = 320,
    val embedThumbnail: Boolean = true,
    val embedMetadata: Boolean = true,
    val subtitles: Boolean = false,
    /** Re-encode to H.264/AAC if the merged result isn't already compatible. */
    val maxCompatibility: Boolean = false,
    /** Whole playlist. When false and the link is a playlist, only [playlistItems] are fetched. */
    val playlist: Boolean = false,
    /** 1-based items to download from a playlist, or null for all. */
    val playlistItems: List<Int>? = null,
    /** Twitch / YouTube live: record from now until stopped. */
    val liveRecording: Boolean = false,
    /** Clip: only download [clip.start, clip.end] seconds. Null = whole video. */
    val clip: ClipRange? = null,
    /** Cut exactly at the chosen times (re-encodes around cut points). Otherwise snaps to keyframes. */
    val preciseCuts: Boolean = true,
    /** YouTube: remove sponsor segments via SponsorBlock. */
    val removeSponsors: Boolean = false,
    /** Shrinking and Incognito, applied after the download. */
    val processing: Processing = Processing(),
)

data class ClipRange(val start: Double, val end: Double) {
    init {
        require(start >= 0 && end > start) { "Invalid clip range $start..$end" }
    }

    val length: Double get() = end - start
}

/** Everything the download manager knows how to run. */
sealed interface DownloadRequest {
    val title: String
    val thumbnail: String?
    val sourceUrl: String
    val platform: Platform
    val processing: Processing

    data class YtDlp(
        val link: DetectedLink,
        override val title: String,
        override val thumbnail: String?,
        val options: MediaOptions,
        /** Playlist title, used as a subfolder name. */
        val playlistTitle: String? = null,
    ) : DownloadRequest {
        override val sourceUrl: String get() = link.canonicalUrl
        override val platform: Platform get() = link.platform
        /** Sound and GIFs have nothing to shrink; a recording can be hours long, so it's shrunk from the Library instead. */
        override val processing: Processing
            get() = options.processing.copy(
                shrink = if (options.format == OutputFormat.AUDIO || options.format == OutputFormat.GIF || options.liveRecording) ShrinkLevel.OFF
                else options.processing.shrink,
                // "Maximum compatibility" promises H.264
                hevc = options.processing.hevc && !options.maxCompatibility,
            )
    }

    /** Photos/videos of a post fetched with gallery-dl (Instagram photos & carousels, TikTok slides). */
    data class Gallery(
        val link: DetectedLink,
        /** URL handed to gallery-dl (canonical, or resolved from a short link). */
        val url: String,
        override val title: String,
        override val thumbnail: String?,
        /** 1-based items to fetch, or null for all. */
        val indices: List<Int>?,
        val itemCount: Int,
        override val processing: Processing = Processing(),
    ) : DownloadRequest {
        override val sourceUrl: String get() = url
        override val platform: Platform get() = link.platform
    }

    data class XImages(
        val post: XPost,
        /** Photos to download (subset of post.photos). */
        val photos: List<XMedia>,
        override val processing: Processing = Processing(),
    ) : DownloadRequest {
        override val title: String get() = "@${post.authorHandle} · ${photos.size} image${if (photos.size == 1) "" else "s"}"
        override val thumbnail: String? get() = photos.firstOrNull()?.url
        override val sourceUrl: String get() = post.url
        override val platform: Platform get() = Platform.X
    }

    /** Shrink or clean files that are already in the library. The originals stay; results are saved next to them. */
    data class LocalFiles(
        val files: List<Path>,
        override val title: String,
        override val thumbnail: String?,
        override val sourceUrl: String,
        override val platform: Platform,
        override val processing: Processing,
    ) : DownloadRequest
}

enum class JobState { QUEUED, RUNNING, COMPLETED, FAILED, CANCELLED }

enum class Stage(val label: String) {
    QUEUED("Waiting in queue"),
    FETCHING_INFO("Fetching info…"),
    DOWNLOADING("Downloading…"),
    DOWNLOADING_VIDEO("Downloading video…"),
    DOWNLOADING_AUDIO("Downloading audio…"),
    DOWNLOADING_IMAGES("Downloading images…"),
    RECORDING("Recording live stream…"),
    UPLOADING("Uploading to Google Drive…"),
    MERGING("Merging video and audio…"),
    CONVERTING("Converting…"),
    EXTRACTING_AUDIO("Extracting audio…"),
    EMBEDDING("Adding cover art and info…"),
    WAITING_TO_SHRINK("Waiting for another video to finish shrinking…"),
    SHRINKING("Making it smaller…"),
    CLEANING("Removing tracking info…"),
    FINALIZING("Finishing up…"),
    DONE("Done"),
}

data class UserError(
    val kind: ErrorKind,
    val message: String,
    val details: String? = null,
)

enum class ErrorKind {
    UNSUPPORTED_LINK,
    PRIVATE_OR_REMOVED,
    NEEDS_ACCOUNT,
    GEO_BLOCKED,
    RATE_LIMITED,
    LIVE_NOT_STARTED,
    DISK,
    TOOLS_MISSING,
    NETWORK,
    /** A post with images only (Instagram photo posts, TikTok slides). */
    NO_VIDEO,
    /** Reading the browser's sign-in cookies failed. */
    COOKIES,
    /** The engine needs an update to handle this site. */
    ENGINE_OUTDATED,
    UNKNOWN,
}

data class DownloadJob(
    val id: String,
    val request: DownloadRequest,
    val destinationDir: Path,
    val state: JobState = JobState.QUEUED,
    /** 0..1, or null when indeterminate. */
    val progress: Float? = null,
    val speed: String? = null,
    val eta: String? = null,
    val stage: Stage = Stage.QUEUED,
    /** e.g. "Item 3 of 12" for playlists. */
    val subLabel: String? = null,
    val outputFiles: List<Path> = emptyList(),
    val error: UserError? = null,
    /** Outcome of shrinking, e.g. "24.0 MB → 9.6 MB (60% smaller)". */
    val note: String? = null,
    /** The file was saved, but a step the user asked for didn't work. */
    val warning: String? = null,
    val log: List<String> = emptyList(),
    val createdAt: Long = System.currentTimeMillis(),
) {
    val isActive: Boolean get() = state == JobState.QUEUED || state == JobState.RUNNING
    val isLive: Boolean get() = (request as? DownloadRequest.YtDlp)?.options?.liveRecording == true
}
