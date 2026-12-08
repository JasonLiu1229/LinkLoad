package app.linkload.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class Platform(val displayName: String) {
    YOUTUBE("YouTube"),
    X("X"),
    TWITCH("Twitch"),
}

/** What a link points to. Refined for X posts once metadata is known (see [XPost.kind]). */
sealed interface LinkKind {
    data object Video : LinkKind
    data object Short : LinkKind
    /** YouTube `/live/{id}`: may be a running stream or a finished VOD. */
    data object YouTubeLive : LinkKind
    data object Playlist : LinkKind
    data class VideoInPlaylist(val playlistId: String) : LinkKind
    data object Post : LinkKind
    data object Vod : LinkKind
    data object Clip : LinkKind
    data object TwitchLive : LinkKind

    val label: String
        get() = when (this) {
            Video -> "Video"
            Short -> "Short"
            YouTubeLive -> "Live"
            Playlist -> "Playlist"
            is VideoInPlaylist -> "Video in playlist"
            Post -> "Post"
            Vod -> "VOD"
            Clip -> "Clip"
            TwitchLive -> "Live channel"
        }
}

data class DetectedLink(
    val platform: Platform,
    val kind: LinkKind,
    val canonicalUrl: String,
    val id: String,
    /** Start time in seconds (YouTube `t=`), kept from the original link. */
    val startSeconds: Int? = null,
    /** Author handle for X posts or channel for Twitch, when present in the URL. */
    val owner: String? = null,
)
