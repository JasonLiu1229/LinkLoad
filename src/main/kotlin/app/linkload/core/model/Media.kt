package app.linkload.core.model

/** Metadata for a yt-dlp supported link (video, playlist, VOD, clip, live). */
data class MediaInfo(
    val id: String,
    val title: String,
    val uploader: String?,
    val durationSeconds: Long?,
    val thumbnail: String?,
    val viewCount: Long?,
    val likeCount: Long?,
    /** Distinct video heights available, highest first. Empty for audio-only sources. */
    val availableHeights: List<Int>,
    val hasVideo: Boolean,
    val hasAudio: Boolean,
    val isLive: Boolean,
    val webpageUrl: String?,
    val playlist: PlaylistInfo? = null,
    /** YouTube scrub-preview sprite sheets, used for the clip timeline. */
    val storyboard: Storyboard? = null,
    /** Lowest-quality direct stream (e.g. Twitch HLS) for grabbing timeline frames with ffmpeg. */
    val previewStreamUrl: String? = null,
)

data class StoryboardFragment(val url: String, val durationSeconds: Double)

/**
 * Sprite sheets of small frames (yt-dlp "sb*" formats). Each fragment image is a [columns]×[rows] grid of
 * [tileWidth]×[tileHeight] tiles, one tile every [intervalSeconds].
 */
data class Storyboard(
    val tileWidth: Int,
    val tileHeight: Int,
    val rows: Int,
    val columns: Int,
    val intervalSeconds: Double,
    val fragments: List<StoryboardFragment>,
) {
    data class Tile(val fragment: Int, val column: Int, val row: Int)

    /** The tile showing time [t] (seconds), or null if there are no fragments. */
    fun tileAt(t: Double): Tile? {
        if (fragments.isEmpty() || rows <= 0 || columns <= 0 || intervalSeconds <= 0) return null
        val perSheet = rows * columns
        var start = 0.0
        for ((i, f) in fragments.withIndex()) {
            val tiles = kotlin.math.ceil(f.durationSeconds / intervalSeconds).toInt().coerceIn(1, perSheet)
            if (t < start + f.durationSeconds || i == fragments.lastIndex) {
                val local = kotlin.math.floor((t - start).coerceAtLeast(0.0) / intervalSeconds).toInt().coerceIn(0, tiles - 1)
                return Tile(i, local % columns, local / columns)
            }
            start += f.durationSeconds
        }
        return null
    }
}

data class PlaylistInfo(
    val title: String,
    val entries: List<PlaylistEntry>,
)

data class PlaylistEntry(
    /** 1-based index as yt-dlp's `--playlist-items` expects. */
    val index: Int,
    val id: String,
    val title: String,
    val durationSeconds: Long?,
    val url: String?,
    val thumbnail: String?,
)

enum class XMediaType { PHOTO, VIDEO, GIF }

data class XMedia(
    val type: XMediaType,
    val url: String,
    val thumbnailUrl: String?,
    val width: Int?,
    val height: Int?,
)

enum class XPostKind { VIDEO, IMAGES, GIF, TEXT, MIXED }

data class XPost(
    val id: String,
    val url: String,
    val text: String,
    val authorName: String,
    val authorHandle: String,
    val avatarUrl: String?,
    val verified: Boolean,
    /** Unix epoch seconds, if known. */
    val createdAtEpoch: Long?,
    val likes: Long?,
    val reposts: Long?,
    val replies: Long?,
    val views: Long?,
    val media: List<XMedia>,
    val quote: XPost? = null,
) {
    /** The text without the t.co link X adds at the end for the post's own photo or video. */
    val displayText: String
        get() = if (media.isEmpty() && quote == null) text.trim() else text.replace(Regex("(\\s*https://t\\.co/\\w+)+\\s*$"), "").trim()

    val photos: List<XMedia> get() = media.filter { it.type == XMediaType.PHOTO }
    val videos: List<XMedia> get() = media.filter { it.type == XMediaType.VIDEO }
    val gifs: List<XMedia> get() = media.filter { it.type == XMediaType.GIF }

    val kind: XPostKind
        get() {
            val hasPhotos = photos.isNotEmpty()
            val hasVideos = videos.isNotEmpty()
            val hasGifs = gifs.isNotEmpty()
            val count = listOf(hasPhotos, hasVideos, hasGifs).count { it }
            return when {
                count == 0 -> XPostKind.TEXT
                count > 1 -> XPostKind.MIXED
                hasVideos -> XPostKind.VIDEO
                hasGifs -> XPostKind.GIF
                else -> XPostKind.IMAGES
            }
        }
}
