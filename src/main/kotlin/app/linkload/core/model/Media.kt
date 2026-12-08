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
)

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
